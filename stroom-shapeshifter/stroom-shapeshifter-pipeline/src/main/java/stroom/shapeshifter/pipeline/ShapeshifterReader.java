/*
 * Copyright 2016-2026 Crown Copyright
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package stroom.shapeshifter.pipeline;

import stroom.data.store.api.SegmentInputStream;
import stroom.pipeline.errorhandler.ErrorHandlerAdaptor;
import stroom.pipeline.xml.converter.AbstractParser;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.OutputSink;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.CharacterSink;
import stroom.shapeshifter.engine.output.SaxEventSink;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.text.EncodingSniffer;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.util.io.PreviewInputStream;
import stroom.util.logging.LambdaLogger;
import stroom.util.logging.LambdaLoggerFactory;
import stroom.util.shared.Severity;

import org.xml.sax.ContentHandler;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.Locator;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.LocatorImpl;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/// A Shapeshifter configuration as a pipeline parser: bytes in, SAX events out.
///
/// The configuration runs straight into a sink that delivers as it goes (designs 22 and 24): a
/// structured configuration's elements as element events, a text configuration's output as
/// `characters` events, one per emitter write. Nothing is held and nothing is re-parsed. A
/// text configuration produces a document of characters and no elements — what `TextWriter`
/// consumes — and anything downstream that needs XML says so in its own terms (D42: the refusal
/// is the consumer's).
///
/// The engine's own [Message]s — a template that did not match, content nothing consumed
/// — are the configuration speaking about the *input*, and are reported with their severity
/// after the events, because the run collects them and the events cannot wait. The document
/// locator the content handler receives is not a parser's: every event carries the input position
/// of the innermost running match at the moment it was made ([InputLocations]), so stepping
/// and indicators point at the record that produced it.
///
/// The input is streamed through the engine's window (design 23), never read whole. Every run is
/// handed a stored part where it lies, where the processor hands one over (design 51 step 1e), and
/// otherwise the input read once in order; where the project seeks in an input read once
/// ([CompiledProject#seeks()]), it is copied by the parser to Stroom's temporary directory up to
/// `stroom.shapeshifter.spillLimit` ([InputCopy], step 1b). It is the feed's
/// bytes as they are when the pipeline hands the element a byte stream, so the configuration's
/// `source.encoding` is real; or, when a reader element upstream has already decoded it,
/// characters encoded to UTF-8 as they are read, which are read as UTF-8 whatever the
/// configuration declares, since its declaration describes the feed's bytes as stored.
public class ShapeshifterReader extends AbstractParser {

    private static final LambdaLogger LOGGER = LambdaLoggerFactory.getLogger(ShapeshifterReader.class);

    private static final int EXCERPT_LENGTH = 200;
    private static final Locator UNLOCATED = unlocated();

    private final CompiledProjects compiled;
    // Design 26: what this document's run makes reachable to its functions, and how it is run; a
    // reader outside a pipeline reaches nothing but the JDK's temporary directory to copy its
    // input to (design 51 step 1b), and an element sets its own
    private Services services = CopyPlace.ALONE;
    private RunMode mode = RunMode.NORMAL;

    public ShapeshifterReader(final CompiledProjects compiled) {
        this.compiled = Objects.requireNonNull(compiled, "compiled");
    }

    /// What the run's functions may reach through their context — the element's holders, in a pipeline.
    public void setServices(final Services services) {
        this.services = Objects.requireNonNull(services, "services");
    }

    /// How the run is used; [RunMode#PREVIEW] does not call impure functions.
    public void setMode(final RunMode mode) {
        this.mode = Objects.requireNonNull(mode, "mode");
    }

    /// The configurations this parser runs, one per reading (design 32 §4.1).
    public CompiledProjects compiled() {
        return compiled;
    }

    @Override
    public void parse(final InputSource input) throws IOException, SAXException {
        // Design 23: the input is streamed through the engine's window, never read whole, a stream
        // copied where the project seeks in it (design 51 step 1b) — a byte stream as it is, a reader
        // encoded to UTF-8 as it is read. A project that reads a binary format anywhere (Q-S5) is
        // handed only the bytes as stored.
        final InputStream stream = streamOf(input);
        final Chosen chosen = input.getByteStream() != null
                ? choose(stream, input.getEncoding())
                : chooseUtf8(stream);
        reportAll(chosen.said(), null);
        if (!chosen.project().readsBytes()) {
            checkEncoding(input, chosen.project().encoding());
        } else if (input.getByteStream() == null) {
            // A binary file decoded as text and encoded again is other bytes, which would be
            // reported as no file of its format at all, with nothing to say why
            report(new Message(stroom.shapeshifter.config.Severity.FATAL,
                    "The configuration reads a binary format, which only the feed's bytes as stored hold, "
                    + "but a reader element before this parser has decoded them as text: take the reader "
                    + "element out of the pipeline"));
            // An empty document, as a run that fails still writes one, so that what follows the
            // parser is not left waiting for one, and says nothing to hide why
            final ContentHandler handler = getContentHandler();
            if (handler != null) {
                handler.startDocument();
                handler.endDocument();
            }
            return;
        }
        parseLive(chosen, storedPart(input.getByteStream()));
    }

    /// The part of Stroom's store the input is, as a source that seeks, where the processor hands
    /// the part over as stored (design 50 phase 5, Q-T2): its preview wrapped round the part's
    /// segment stream, the segments the task processes included, and nothing between it and the
    /// parser. A reader element, a filter's image or anything else is read once in order.
    ///
    /// Asked for every run (design 51 step 1e): a run through the window reads the part in order
    /// as it would read any input, and a stream root's document reads it where it lies. Either way
    /// its events are located from their offsets ([LineIndex]), which counts what the run reads in
    /// order as it passes and reads the part itself only for an offset ahead of the run, so no
    /// longer keeps a text run from the part.
    ///
    /// @param input the parser's byte stream, or null where it was handed characters
    /// @return the part as a source, or empty where the input is no stored part that seeks, or
    ///         the store cannot say how long the part is, when it is read in order as before
    static Optional<StreamSource> storedPart(final InputStream input) {
        if (input instanceof final PreviewInputStream preview
            && preview.getPreviewedInputStream() instanceof final SegmentInputStream part) {
            try {
                return StoreSource.of(part);
            } catch (final UncheckedIOException e) {
                LOGGER.debug("The stored part's length cannot be read, so it is read in order", e);
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /// The model this stream should run under, and the stream with nothing taken from it.
    ///
    /// @param project the configuration compiled for the reading the input turned out to be in
    /// @param stream  the same input, buffered so that sniffing it consumed nothing
    /// @param said    what the choice has to say: that `auto` fell back to UTF-8 over bytes that
    ///                are not, or nothing
    record Chosen(CompiledProject project, InputStream stream, List<Message> said) {

    }

    /// Settle the reading of the feed's bytes as stored before the model is chosen (design 32
    /// §4.1).
    ///
    /// A parser is handed out before any byte exists, so this is the first moment an encoding
    /// can be known. A byte-order mark wins; then the configuration's declaration, since an author
    /// who has said what the feed is should not be second-guessed; then, where it declares `auto`,
    /// an encoding other than UTF-8 that Stroom declares for the feed; and otherwise the head of
    /// the stream is sniffed.
    ///
    /// **Nothing is consumed.** The stream is buffered and marked, the window read, and the
    /// stream reset, so the engine sees the input from its first byte exactly as before.
    ///
    /// @param input the bytes
    /// @param feed  the encoding Stroom declares the feed in, as the input source names it, or null
    /// @return the model compiled for the reading, and the stream with nothing taken from it
    /// @throws IOException where the stream's head cannot be read
    Chosen choose(final InputStream input, final String feed) throws IOException {
        final InputStream buffered = input.markSupported()
                ? input
                : new BufferedInputStream(input, EncodingSniffer.WINDOW + 1);
        buffered.mark(EncodingSniffer.WINDOW + 1);
        try {
            final List<Message> said = new ArrayList<>();
            return new Chosen(compiled.forEncoding(reading(buffered, feed, said)), buffered, List.copyOf(said));
        } finally {
            buffered.reset();
        }
    }

    /// The model for text the parser is handed as UTF-8 it did not read from the feed: a reader
    /// element's characters, encoded as they are read, or a filter's image of the events it is
    /// handed. Their encoding is known, so nothing is sniffed, and the configuration's declaration,
    /// which describes the feed's bytes as stored, does not apply to them.
    ///
    /// @param input the UTF-8
    /// @return the model compiled for UTF-8, and the stream as it is
    Chosen chooseUtf8(final InputStream input) {
        return new Chosen(compiled.forEncoding(Encoding.UTF_8), input, List.of());
    }

    /// The reading this stream should be compiled for, taking as little of it as will answer.
    ///
    /// **How much is read matters as much as what is decided.** The engine streams its
    /// input and never holds it whole (design 23), and pulling a window up front to sniff would
    /// break that for every run — including the ones that did not need sniffing at all. So:
    /// - **Four bytes** settle whether there is a byte-order mark, which is the longest one
    ///       there is plus a byte. A mark outranks the declaration — "the input is better evidence"
    ///       — and now the whole graph follows it, where before only progressive steps could.
    /// - **A declaration** answers without reading any more. An author who has said what
    ///       the feed is has already paid for this, and their run should not.
    /// - **A project that reads binary** is read as its bytes as stored, and nothing is sniffed.
    /// - **The feed's encoding**, as Stroom declares it, answers next where the configuration
    ///       declares `auto` and it is not UTF-8: it is what Stroom's own parsers read the feed by.
    ///       UTF-8 is no answer, because Stroom declares it for every feed that declares nothing.
    /// - **Only an undeclared, unmarked stream** costs a window, because only it has a
    ///       question left. Even then it is one read of what is readily there rather than a block
    ///       until the window fills, which a slow producer — the filter's pipe — would feel. Where
    ///       the window is not UTF-8 and nothing tells which single-byte encoding it is, it is read
    ///       as UTF-8 all the same, and that is said, once (design 53 W2).
    private Encoding reading(final InputStream buffered, final String feed, final List<Message> said)
            throws IOException {
        final byte[] head = new byte[4];
        final int got = Math.max(0, buffered.readNBytes(head, 0, head.length));
        final Encoding.ByteOrderMark mark = Encoding.detectByteOrderMark(head);
        if (mark != null && mark.length() <= got) {
            return mark.encoding();
        }
        final String declared = compiled.project().source().encoding();
        final Encoding named = declared == null ? null : Encoding.fromLabel(declared);
        if (named != null && named != Encoding.AUTO) {
            return named;
        }
        // A project that reads its input as a binary format reads the bytes as stored, which no
        // encoding describes: sniffed, a binary file's bytes would be taken for some encoding's
        // and decoded for it (design 50 3f's review)
        if (compiled.forEncoding(Encoding.UTF_8).readsBytes()) {
            return Encoding.UTF_8;
        }
        // One this engine does not know, or this runtime has no charset for, is no answer, and
        // the stream is sniffed as an undeclared one is. Nor is UTF-8: Stroom declares it for a
        // feed that sets no encoding and for every stream type but raw, so it may say nothing, and
        // a sniff still finds UTF-8 where the bytes are UTF-8 (design 50's encoding review)
        final Encoding fed = feed == null ? null : Encoding.fromLabel(feed);
        if (fed != null && !fed.isUtf8Compatible() && fed.isAvailable()) {
            return fed;
        }
        // No multi-byte candidates, and that is a gap rather than a decision. The sniffer can
        // recognise Shift_JIS, EUC-JP, GBK, GB18030, Big5 and EUC-KR by their byte grammars, but
        // which of them a feed might carry is a deployment's knowledge and there is nowhere in
        // the source configuration to say it — passing all six would be worse than passing none,
        // because their grammars overlap and the answer would be right by luck (design 32 §5).
        final byte[] window = new byte[EncodingSniffer.WINDOW];
        System.arraycopy(head, 0, window, 0, got);
        final int more = got < window.length
                ? Math.max(0, buffered.read(window, got, window.length - got))
                : 0;
        final Encoding sniffed = EncodingSniffer.sniff(window, got + more, Encoding.UTF_8).encoding();
        final int invalid = sniffed == Encoding.UTF_8 ? EncodingSniffer.firstInvalidUtf8(window, got + more) : -1;
        if (invalid >= 0) {
            said.add(new Message(stroom.shapeshifter.config.Severity.WARNING, String.format(
                    "The input is not UTF-8 (byte 0x%02X at offset %d is not) and nothing "
                    + "says what it is, so it is read as UTF-8: what is not UTF-8 in it does not read as the "
                    + "characters it was written as. Declare the input's encoding in source.encoding.",
                    window[invalid] & 0xFF, invalid)));
        }
        return sniffed;
    }

    /// The configuration runs straight into a sink that delivers as it goes: the event sink for a
    /// structured configuration (design 22 phase 2), the character sink for a text one (design 24)
    /// — no serialisation, no re-parse, no held output, and each event located live from the
    /// innermost running match. The engine's messages come after the events, because the run
    /// collects them and the events cannot wait. A text run has no root to end its document, so
    /// the sink is told when the run is over.
    private void parseLive(final Chosen chosen, final Optional<StreamSource> stored) throws SAXException {
        final ContentHandler target = getContentHandler();
        if (target == null) {
            throw new SAXException("No content handler set");
        }
        final InputLocations locations = new InputLocations();
        final LineIndex lines = LineIndex.of(chosen.project());
        locations.bound(lines);
        reportAll(runInto(chosen.project(), stored.orElseGet(() -> StreamSource.forward(chosen.stream())), lines,
                locations, new LiveLocatingHandler(target, locations, lines)), locations);
    }

    /// Run the configuration over the window, delivering to the handler as it goes — the sink by
    /// the configuration's currency — and say what the engine said. Shared with the filter, whose
    /// worker runs this and whose pipeline thread delivers (design 24 phase 2). A text run has no
    /// root to end its document, so the sink is told when the run is over; a refusal of that end
    /// is the run's last message, in the words the engine uses for a refusal mid-run, rather than
    /// an exception that would carry the messages away with it (phase 1 audit).
    List<Message> runInto(final CompiledProject compiled,
                          final InputStream input,
                          final LineIndex lines,
                          final InputLocations locations,
                          final ContentHandler handler) {
        return runInto(compiled, StreamSource.forward(input), lines, locations, handler);
    }

    // The run over its input, the lines locating its events from their offsets (design 51 steps
    // 1d, 1e): counted as the run reads its input, whether read once in order or from a source
    // that seeks, and over a source that seeks read by the index itself only for an offset ahead
    // of the run. Where the project seeks in an input read once in order, the run is handed it
    // copied to a file (step 1b), which the index watches as it watches a stored part: the copy is
    // not counted as it is made. One that cannot be copied is not run, and the document is empty.
    private List<Message> runInto(final CompiledProject compiled,
                                  final StreamSource input,
                                  final LineIndex lines,
                                  final InputLocations locations,
                                  final ContentHandler handler) {
        final InputCopy copy = new InputCopy(CopyPlace.in(services));
        final List<Message> messages = new ArrayList<>();
        try {
            final StreamSource seekable = copy.seekable(compiled, input);
            if (seekable == null) {
                // Not run, so the warnings the run says first are said here, ahead of why
                messages.addAll(compiled.warnings());
                messages.addAll(copy.said());
                emptyDocument(handler, messages);
            } else {
                messages.addAll(copy.said());
                messages.addAll(run(compiled, lines.reading(seekable), lines, locations, handler));
            }
        } finally {
            // What the index has open on the copy closed before the copy is deleted
            lines.close();
            copy.close();
        }
        messages.addAll(copy.said());
        return messages;
    }

    // A run that was not made still hands on a document, empty, so that what follows the parser is
    // not left waiting for one; a refusal of it is the last message
    private static void emptyDocument(final ContentHandler handler, final List<Message> messages) {
        try {
            handler.startDocument();
            handler.endDocument();
        } catch (final SAXException e) {
            messages.add(new Message(stroom.shapeshifter.config.Severity.FATAL, "Output structure: "
                                                                                + e.getMessage()));
        }
    }

    // The run itself, over a source it can read as the project reads it
    private List<Message> run(final CompiledProject compiled,
                              final StreamSource input,
                              final LineIndex lines,
                              final InputLocations locations,
                              final ContentHandler handler) {
        // This run's own service: where an offset is, over the same line index that locates
        // the events (design 26 phase 3).
        final RunLocations runLocations = new RunLocations(lines);
        final Services run = type -> type == RunLocations.class ? runLocations : services.lookup(type);
        // Each sink is told when the run is over, however it ended: a text run has no root to end
        // its document, and a structured run stopped by a FATAL left its elements open, which the
        // sink closes so that what follows is handed a whole document (design 53 W3)
        if (compiled.structured()) {
            final SaxEventSink sink = new SaxEventSink(handler);
            return ended(Shapeshifter.run(compiled, input, sink, locations, mode, run), sink::end);
        }
        final CharacterSink sink = new CharacterSink(handler);
        return ended(Shapeshifter.run(compiled, input, sink, locations, mode, run), sink::end);
    }

    // The run's messages, its sink ended after it; a structure the sink cannot end is the run's
    // last message
    private static List<Message> ended(final List<Message> said, final Runnable end) {
        List<Message> messages = said;
        try {
            end.run();
        } catch (final OutputSink.StructureException e) {
            messages = new ArrayList<>(messages);
            messages.add(new Message(stroom.shapeshifter.config.Severity.FATAL,
                    "Output structure: " + e.getMessage()));
        }
        return messages;
    }

    /// A byte stream arrives with the feed's declared encoding, and the configuration declares
    /// the encoding it reads bytes by. When both are known and differ, the bytes will be read
    /// wrongly and nothing downstream will say why — so this does, once, as a warning: the
    /// configuration is the authority, unless the stream's byte-order mark outranked it, and the
    /// operator is told which was used. A binary format's bytes are read by no encoding, so it is
    /// never asked.
    private void checkEncoding(final InputSource input, final Encoding used) throws SAXException {
        if (input.getByteStream() == null || input.getEncoding() == null) {
            return;
        }
        final String declared = compiled.project().source().encoding();
        if (declared == null || declared.equalsIgnoreCase("auto")) {
            return;
        }
        final Charset feed;
        final Charset configuration;
        try {
            feed = Charset.forName(input.getEncoding());
            configuration = Charset.forName(declared);
        } catch (final IllegalArgumentException unknownCharset) {
            return;
        }
        if (!feed.equals(configuration)) {
            final String outcome = configuration.equals(used.charset())
                    ? "the configuration is used"
                    : "the stream's byte-order mark, " + used.label() + ", is used";
            report(new Message(stroom.shapeshifter.config.Severity.WARNING,
                    "The feed is declared " + feed.name() + " but the configuration reads its bytes as "
                    + configuration.name() + " (source.encoding); " + outcome));
        }
    }

    /// Say what the engine said, each message at the place in the input it is about where the run
    /// placed it (design 53 W3).
    ///
    /// @param messages  what the run said
    /// @param locations where it placed them, or null where it placed none
    void reportAll(final List<Message> messages, final InputLocations locations) throws SAXException {
        for (final Message message : messages) {
            report(message, locations == null ? InputLocations.Position.NONE : locations.positionOf(message));
        }
    }

    /// A locator whose position is set by whoever forwards the events.
    static final class LiveLocator implements Locator {

        private InputLocations.Position position = InputLocations.Position.NONE;

        void at(final InputLocations.Position position) {
            this.position = position;
        }

        @Override
        public int getLineNumber() {
            return position.line();
        }

        @Override
        public int getColumnNumber() {
            return position.column();
        }

        @Override
        public String getPublicId() {
            return null;
        }

        @Override
        public String getSystemId() {
            return null;
        }
    }

    /// Forwards the event sink's events as they are emitted, each located from the innermost
    /// running match at that moment — which, under the deferred start tag, is the match whose
    /// emission forced the tag (design 21 phase 4's rule, the same in this currency).
    static final class LiveLocatingHandler implements ContentHandler {

        private final ContentHandler target;
        private final InputLocations locations;
        private final InputLocations.Lines lines;
        private final LiveLocator locator = new LiveLocator();
        private boolean located;

        LiveLocatingHandler(final ContentHandler target, final InputLocations locations,
                            final InputLocations.Lines lines) {
            this.target = target;
            this.locations = locations;
            this.lines = lines;
        }

        private void locate() {
            if (!located) {
                target.setDocumentLocator(locator);
                located = true;
            }
            locator.at(locations.currentPosition(lines));
        }

        @Override
        public void setDocumentLocator(final Locator ignored) {
        }

        @Override
        public void startDocument() throws SAXException {
            locate();
            target.startDocument();
        }

        @Override
        public void endDocument() throws SAXException {
            locate();
            target.endDocument();
        }

        @Override
        public void startPrefixMapping(final String prefix, final String uri) throws SAXException {
            locate();
            target.startPrefixMapping(prefix, uri);
        }

        @Override
        public void endPrefixMapping(final String prefix) throws SAXException {
            locate();
            target.endPrefixMapping(prefix);
        }

        @Override
        public void startElement(final String uri, final String localName, final String qName,
                                 final org.xml.sax.Attributes atts) throws SAXException {
            locate();
            target.startElement(uri, localName, qName, atts);
        }

        @Override
        public void endElement(final String uri, final String localName, final String qName) throws SAXException {
            locate();
            target.endElement(uri, localName, qName);
        }

        @Override
        public void characters(final char[] ch, final int start, final int length) throws SAXException {
            locate();
            target.characters(ch, start, length);
        }

        @Override
        public void ignorableWhitespace(final char[] ch, final int start, final int length) throws SAXException {
            locate();
            target.ignorableWhitespace(ch, start, length);
        }

        @Override
        public void processingInstruction(final String piTarget, final String data) throws SAXException {
            locate();
            target.processingInstruction(piTarget, data);
        }

        @Override
        public void skippedEntity(final String name) throws SAXException {
            locate();
            target.skippedEntity(name);
        }
    }

    /// Rewrites the parser's errors into the output's terms before handing them on.
    ///
    /// The parser reports a line and column in the generated text. Passed on as they are, the
    /// pipeline would show them as input positions, which they are not. So the message says where
    /// the position is and quotes the line, and the location handed on is unknown.
    private final class OutputErrorHandler implements ErrorHandler {

        private final byte[] output;
        private boolean reportedFatal;

        private OutputErrorHandler(final byte[] output) {
            this.output = output;
        }

        @Override
        public void warning(final SAXParseException exception) throws SAXException {
            final ErrorHandler handler = getErrorHandler();
            if (handler != null) {
                handler.warning(rewrite(exception));
            }
        }

        @Override
        public void error(final SAXParseException exception) throws SAXException {
            final ErrorHandler handler = getErrorHandler();
            if (handler != null) {
                handler.error(rewrite(exception));
            }
        }

        @Override
        public void fatalError(final SAXParseException exception) throws SAXException {
            reportedFatal = true;
            final ErrorHandler handler = getErrorHandler();
            if (handler != null) {
                handler.fatalError(rewrite(exception));
            }
        }

        private SAXParseException rewrite(final SAXParseException exception) {
            final int line = exception.getLineNumber();
            final int column = exception.getColumnNumber();
            final StringBuilder text = new StringBuilder()
                    .append("The configuration's output is not well-formed XML: ")
                    .append(exception.getMessage())
                    .append(" — at line ").append(line).append(", column ").append(column)
                    .append(" of the output, not the input");
            final String excerpt = line(line);
            if (excerpt != null) {
                text.append(". Output line ").append(line).append(": ").append(excerpt);
            }
            return new SAXParseException(text.toString(), null, null, -1, -1, exception);
        }

        private String line(final int number) {
            if (number < 1) {
                return null;
            }
            final String[] lines = new String(output, StandardCharsets.UTF_8).split("\n", -1);
            if (number > lines.length) {
                return null;
            }
            final String line = lines[number - 1].strip();
            return line.length() <= EXCERPT_LENGTH
                    ? line
                    : line.substring(0, EXCERPT_LENGTH) + "…";
        }
    }

    // -----------------------------------------------------------------------------------
    // The engine's messages
    // -----------------------------------------------------------------------------------

    private void report(final Message message) throws SAXException {
        report(message, InputLocations.Position.NONE);
    }

    private void report(final Message message, final InputLocations.Position position) throws SAXException {
        final ErrorHandler handler = getErrorHandler();
        if (handler == null) {
            return;
        }
        if (handler instanceof final ErrorHandlerAdaptor adaptor) {
            // The pipeline's handler can take a severity directly, as DS3 relies on.
            adaptor.log(severity(message.severity()), located(position), message.text(), null);
            return;
        }
        final SAXParseException exception = new SAXParseException(message.text(), null, null,
                position.line(), position.column());
        switch (message.severity()) {
            case INFO, WARNING -> handler.warning(exception);
            case ERROR -> handler.error(exception);
            case FATAL -> handler.fatalError(exception);
        }
    }

    private static Severity severity(final stroom.shapeshifter.config.Severity severity) {
        return switch (severity) {
            case INFO -> Severity.INFO;
            case WARNING -> Severity.WARNING;
            case ERROR -> Severity.ERROR;
            case FATAL -> Severity.FATAL_ERROR;
        };
    }

    // -----------------------------------------------------------------------------------
    // The input's bytes
    // -----------------------------------------------------------------------------------

    /// The input as a stream of bytes. A byte stream is the feed itself, with the configuration's
    /// own `source.encoding` to read it by; a character stream was decoded upstream by a
    /// reader element and is encoded to UTF-8 as it is read, never held.
    private static InputStream streamOf(final InputSource input) throws SAXException {
        final InputStream byteStream = input.getByteStream();
        if (byteStream != null) {
            return byteStream;
        }
        final Reader characterStream = input.getCharacterStream();
        if (characterStream != null) {
            return new ReaderBytes(characterStream);
        }
        throw new SAXException("The input source carries neither bytes nor characters");
    }

    /// A reader as a UTF-8 byte stream, encoded a chunk at a time.
    static final class ReaderBytes extends InputStream {

        private final Reader reader;
        private final char[] chars = new char[4096];
        private byte[] bytes = new byte[0];
        private int at;

        ReaderBytes(final Reader reader) {
            this.reader = reader;
        }

        @Override
        public int read() throws IOException {
            if (at == bytes.length && !fill()) {
                return -1;
            }
            return bytes[at++] & 0xFF;
        }

        @Override
        public int read(final byte[] into, final int offset, final int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            if (at == bytes.length && !fill()) {
                return -1;
            }
            final int n = Math.min(length, bytes.length - at);
            System.arraycopy(bytes, at, into, offset, n);
            at += n;
            return n;
        }

        private char held;
        private boolean holding;

        private boolean fill() throws IOException {
            int from = 0;
            if (holding) {
                // A high surrogate ended the last chunk; its pair is the first thing in this one.
                chars[0] = held;
                from = 1;
                holding = false;
            }
            int n;
            do {
                n = reader.read(chars, from, chars.length - from);
            } while (n == 0);
            int length = from + Math.max(n, 0);
            if (n < 0 && length == 0) {
                return false;
            }
            if (n >= 0 && length > 0 && Character.isHighSurrogate(chars[length - 1])) {
                held = chars[length - 1];
                holding = true;
                length--;
            }
            bytes = new String(chars, 0, length).getBytes(StandardCharsets.UTF_8);
            at = 0;
            return bytes.length > 0 || fill();
        }

        @Override
        public void close() throws IOException {
            reader.close();
        }
    }

    // A message's place as a locator, or the unlocated one where it has none
    private static Locator located(final InputLocations.Position position) {
        if (position.line() < 0) {
            return UNLOCATED;
        }
        final LocatorImpl locator = new LocatorImpl();
        locator.setLineNumber(position.line());
        locator.setColumnNumber(position.column());
        return locator;
    }

    private static Locator unlocated() {
        final LocatorImpl locator = new LocatorImpl();
        locator.setLineNumber(-1);
        locator.setColumnNumber(-1);
        return locator;
    }
}
