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

package stroom.shapeshifter.pipeline.run;

import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.pipeline.EventRecorder;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXParseException;
import org.xml.sax.XMLReader;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// The pool, and where the reading is chosen (design 32 §4.1).
///
/// A parser is handed out before any byte of the input exists, so the encoding cannot be
/// settled where the parser is made. It is settled when a stream arrives, and the pool holds one
/// compiled model per reading a feed turns out to need.
class TestCompiledProjects {

    private static Project project(final String encoding) {
        return ProjectReader.read("""
                {"name": "t", "version": 5,
                 "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "%s"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                   "match": "source", "body": [{"text": "x"}]}]}
                """.formatted(encoding));
    }

    @Test
    void nothingIsCompiledUntilAReadingIsAskedFor() {
        // The factory used to compile in its constructor, so a configuration that was never
        // parsed with still paid for compiling.
        final CompiledProjects pool = new CompiledProjects(project("auto"), FunctionRegistry.EMPTY,
                FormatRegistry.EMPTY);
        assertThat(pool.size()).isZero();
    }

    @Test
    void oneModelPerReading() {
        final CompiledProjects pool = new CompiledProjects(project("auto"), FunctionRegistry.EMPTY,
                FormatRegistry.EMPTY);
        assertThat(pool.forEncoding(Encoding.UTF_8)).isSameAs(pool.forEncoding(Encoding.UTF_8));
        assertThat(pool.size()).isEqualTo(1);

        assertThat(pool.forEncoding(Encoding.LATIN_1)).isNotSameAs(pool.forEncoding(Encoding.UTF_8));
        assertThat(pool.size()).isEqualTo(2);
        assertThat(pool.forEncoding(Encoding.LATIN_1).encoding()).isEqualTo(Encoding.LATIN_1);
    }

    @Test
    void declaredReadingIsNotSecondGuessed() throws Exception {
        // An author who has said what the feed is should be believed, whatever the bytes look
        // like. These bytes are valid UTF-8 and the declaration says otherwise.
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("iso-8859-1")).getParser();
        assertThat(reader.choose(stream("née"), null).project().encoding()).isEqualTo(Encoding.LATIN_1);
    }

    @Test
    void undeclaredReadingIsSniffedFromTheStream() throws Exception {
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("auto")).getParser();
        assertThat(reader.choose(stream("plain ascii"), null).project().encoding())
                .isEqualTo(Encoding.UTF_8);
    }

    @Test
    void markOutranksTheDeclaration() throws Exception {
        // "The input is better evidence than the declaration" — the engine's rule since before
        // design 32, and it survives phase 4. What changed is where it is applied: before the
        // graph is compiled, so the regexes and delimiters follow the mark too. Only progressive
        // steps ever did, which is the asymmetry design 32 §2 exists to close.
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("iso-8859-1")).getParser();
        assertThat(reader.choose(marked(0xEF, 0xBB, 0xBF), null).project().encoding())
                .isEqualTo(Encoding.UTF_8);
    }

    @Test
    void transcodeFamilyMarkBecomesATranscodeRatherThanARefusal() throws Exception {
        // A UTF-16 mark used to stop the run: the regex library has no lowering for it, and the
        // message told the author to declare it so the stream would be transcoded whole. Settling
        // the encoding first does that for them — the graph is compiled to read UTF-8 and knows
        // what it transcodes from.
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("auto")).getParser();
        final var chosen = reader.choose(marked(0xFF, 0xFE), null).project();
        assertThat(chosen.transcodeFrom()).isEqualTo(Encoding.UTF_16LE);
        assertThat(chosen.encoding()).isEqualTo(Encoding.UTF_8);
    }

    @Test
    void autoReadsTheEncodingStroomDeclaresForTheFeed() throws Exception {
        // Stroom knows a feed's encoding and its own parsers read by it; sniffed instead, a
        // windows-1252 feed was taken for UTF-8 and every accented letter lost
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("auto")).getParser();
        assertThat(reader.choose(stream("caf\u00e9", "windows-1252"), "windows-1252").project().encoding())
                .isEqualTo(Encoding.WINDOWS_1252);
    }

    @Test
    void theDeclarationOutranksTheFeedsEncoding() throws Exception {
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("iso-8859-1")).getParser();
        assertThat(reader.choose(stream("plain ascii"), "UTF-8").project().encoding())
                .isEqualTo(Encoding.LATIN_1);
    }

    @Test
    void aMarkOutranksTheFeedsEncoding() throws Exception {
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("auto")).getParser();
        assertThat(reader.choose(marked(0xEF, 0xBB, 0xBF), "windows-1252").project().encoding())
                .isEqualTo(Encoding.UTF_8);
    }

    @Test
    void aFeedEncodingNotKnownHereIsNoAnswerAndTheStreamIsSniffed() throws Exception {
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("auto")).getParser();
        // UTF-16 is transcoded to UTF-8 whole, so the model is UTF-8's and says what it reads from
        assertThat(reader.choose(utf16le("plain ascii"), "no-such-charset").project().transcodeFrom())
                .isEqualTo(Encoding.UTF_16LE);
    }

    @Test
    void stroomsUtf8IsNoAnswerSinceItDeclaresItForEveryFeedThatDeclaresNothing() throws Exception {
        // Taken as an answer, a feed with no encoding set would never be sniffed, and unmarked
        // UTF-16 would be read as UTF-8 with a zero between every letter
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("auto")).getParser();
        // UTF-16 is transcoded to UTF-8 whole, so the model is UTF-8's and says what it reads from
        assertThat(reader.choose(utf16le("plain ascii"), "UTF-8").project().transcodeFrom())
                .isEqualTo(Encoding.UTF_16LE);
    }

    @Test
    void theMismatchWarningSaysTheConfigurationIsUsedWhenItIs() throws Exception {
        final InputSource source = new InputSource(stream("caf\u00e9\n", "windows-1252"));
        source.setEncoding("UTF-8");
        assertThat(warnings("windows-1252", source))
                .singleElement(InstanceOfAssertFactories.STRING)
                .endsWith("the configuration is used");
    }

    @Test
    void theMismatchWarningSaysAMarkIsUsedWhenItOutranksTheConfiguration() throws Exception {
        // It said the configuration was used, when the mark had decided and it was not
        final InputSource source = new InputSource(new ByteArrayInputStream(
                "\uFEFFcaf\u00e9\n".getBytes(StandardCharsets.UTF_8)));
        source.setEncoding("UTF-8");
        assertThat(warnings("windows-1252", source))
                .singleElement(InstanceOfAssertFactories.STRING)
                .endsWith("the stream's byte-order mark, utf-8, is used");
    }

    @Test
    void textHandedAsUtf8IsReadAsUtf8WhateverTheFeedIsDeclaredIn() {
        // A reader element's characters, encoded to UTF-8 as they are read, are not the feed's
        // bytes as stored, which the declaration describes
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("windows-1252")).getParser();
        assertThat(reader.chooseUtf8(stream("caf\u00e9")).project().encoding()).isEqualTo(Encoding.UTF_8);
    }

    @Test
    void aReaderElementsTextIsReadRightUnderADeclaredEncoding() throws Exception {
        // Read by the declaration, the UTF-8 of "café" was two windows-1252 characters for its
        // last letter
        assertThat(lines("windows-1252", new InputSource(new StringReader("caf\u00e9\n"))))
                .contains("characters \"caf\u00e9\"");
    }

    @Test
    void aFeedDeclaredByStroomIsReadByItUnderAuto() throws Exception {
        final InputSource source = new InputSource(new ByteArrayInputStream(
                "caf\u00e9\n".getBytes(Charset.forName("windows-1252"))));
        source.setEncoding("windows-1252");
        assertThat(lines("auto", source)).contains("characters \"caf\u00e9\"");
    }

    @Test
    void declaredSourceCostsFourBytesRatherThanAWindow() throws Exception {
        // The engine streams and never holds its input whole (design 23). Sniffing a window up
        // front would break that for every run, including the ones with nothing to sniff — so a
        // mark is looked for in four bytes, and a declaration answers without reading more.
        final Counting counting = new Counting("2026-09-10 GET /index.html 200\n".repeat(500));
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("utf-8")).getParser();
        reader.choose(counting, null);
        assertThat(counting.taken).isLessThanOrEqualTo(4);
    }

    /// The sniff takes what is readily there and does not wait for a window to fill (design 32
    /// phase 3): a slow producer, which has handed over a little and has no more yet, is not read
    /// again, and the little it gave is enough to answer.
    @Test
    void theSniffDoesNotWaitForMoreThanIsThere() throws Exception {
        final byte[] first = "2026-09-10 GET /index.html 200\n".getBytes(StandardCharsets.UTF_8);
        final InputStream slow = new InputStream() {
            private boolean given;

            @Override
            public int read() {
                throw new AssertionError("read a byte at a time");
            }

            @Override
            public int read(final byte[] b, final int off, final int len) {
                if (given) {
                    throw new AssertionError("waited for more than the producer had");
                }
                given = true;
                final int n = Math.min(len, first.length);
                System.arraycopy(first, 0, b, off, n);
                return n;
            }

            @Override
            public int available() {
                return 0;
            }
        };
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("auto")).getParser();

        final ShapeshifterReader.Chosen chosen = reader.choose(slow, null);

        assertThat(chosen.project().encoding()).isEqualTo(Encoding.UTF_8);
        assertThat(chosen.stream().readNBytes(first.length)).isEqualTo(first);
    }

    /// A stream that says how much was taken from it.
    private static final class Counting extends ByteArrayInputStream {

        private int taken;

        private Counting(final String text) {
            super(text.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public synchronized int read(final byte[] b, final int off, final int len) {
            final int got = super.read(b, off, len);
            taken += Math.max(0, got);
            return got;
        }
    }

    private static InputStream marked(final int... mark) {
        final byte[] head = new byte[mark.length + 4];
        for (int i = 0; i < mark.length; i++) {
            head[i] = (byte) mark[i];
        }
        return new ByteArrayInputStream(head);
    }

    @Test
    void sniffingConsumesNothing() {
        // The engine must see the input from its first byte. If the window were taken from the
        // stream, every run under an undeclared encoding would silently lose its first 8 KiB.
        final String text = "2026-09-10 GET /index.html 200\n";
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("auto")).getParser();
        assertThat(readAll(reader, stream(text))).isEqualTo(text);
    }

    @Test
    void sniffingConsumesNothingWhenTheInputIsLongerThanTheWindow() {
        final StringBuilder big = new StringBuilder();
        while (big.length() < 40_000) {
            big.append("2026-09-10 GET /index.html 200 and some more text to fill the buffer\n");
        }
        final ShapeshifterReader reader =
                (ShapeshifterReader) new ShapeshifterParserFactory(project("auto")).getParser();
        assertThat(readAll(reader, stream(big.toString()))).isEqualTo(big.toString());
    }

    private static String readAll(final ShapeshifterReader reader, final InputStream input) {
        try {
            return new String(reader.choose(input, null).stream().readAllBytes(), StandardCharsets.UTF_8);
        } catch (final Exception e) {
            throw new AssertionError(e);
        }
    }

    private static InputStream stream(final String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    private static InputStream stream(final String text, final String charset) {
        return new ByteArrayInputStream(text.getBytes(Charset.forName(charset)));
    }

    private static InputStream utf16le(final String text) {
        return new ByteArrayInputStream(text.repeat(20).getBytes(StandardCharsets.UTF_16LE));
    }

    // The warnings a parse of the input through the lines configuration reports
    private static List<String> warnings(final String encoding, final InputSource input) throws Exception {
        final List<String> warnings = new ArrayList<>();
        lines(encoding, input, new ErrorHandler() {
            @Override
            public void warning(final SAXParseException exception) {
                warnings.add(exception.getMessage());
            }

            @Override
            public void error(final SAXParseException exception) {
            }

            @Override
            public void fatalError(final SAXParseException exception) {
            }
        });
        return warnings;
    }

    private static List<String> lines(final String encoding, final InputSource input) throws Exception {
        return lines(encoding, input, null);
    }

    // The events of a parse of the input through a configuration declaring the encoding given,
    // each line an element of its text
    private static List<String> lines(final String encoding,
                                      final InputSource input,
                                      final ErrorHandler errors) throws Exception {
        final XMLReader parser = new ShapeshifterParserFactory(ProjectReader.read("""
                {"name": "lines", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "%s"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"element": {"name": "lines", "body": [{"apply-templates": {"select": {"parts":
                     [{"capture": {"group": 0}}]}, "mode": "lines"}}]}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
                   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
                   "body": [{"element": {"name": "line", "body": [{"value-of": {"parts":
                     [{"capture": {"group": 1}}]}}]}}]}
                 ]}
                """.formatted(encoding))).getParser();
        final EventRecorder recorder = new EventRecorder();
        parser.setContentHandler(recorder);
        if (errors != null) {
            parser.setErrorHandler(errors);
        }
        parser.parse(input);
        return recorder.events();
    }
}
