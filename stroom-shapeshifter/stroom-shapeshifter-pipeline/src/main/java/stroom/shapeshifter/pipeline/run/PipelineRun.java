/*
 * Copyright 2026 Crown Copyright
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

import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.CharacterSink;
import stroom.shapeshifter.engine.output.OutputSink;
import stroom.shapeshifter.engine.output.SaxEventSink;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.pipeline.function.RunLocations;
import stroom.shapeshifter.pipeline.locate.InputLocations;
import stroom.shapeshifter.pipeline.locate.LineIndex;

import org.xml.sax.ContentHandler;
import org.xml.sax.SAXException;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/// The one way the pipeline launches a run: the input copied where the project seeks in it and it
/// can be read only once, in order (design 51 step 1b), the run made over what it can read, and
/// what the copy and the run said gathered in the order they said it. The parser and the filter run
/// into a content handler through [#into]; the editor's preview, which runs into its own sink with a
/// recorder, through [#copied].
///
/// A run that was not made still hands on a document, empty, so that what follows the parser is
/// not left waiting for one; the warnings the run would have said first are said ahead of why it
/// was not made.
public final class PipelineRun {

    private final Services services;
    private final RunMode mode;

    /// A launcher for runs that reach these services and run so.
    ///
    /// @param services what the run's functions may reach, and where its input is copied
    /// @param mode     how the run is used; [RunMode#PREVIEW] does not call impure functions
    PipelineRun(final Services services, final RunMode mode) {
        this.services = Objects.requireNonNull(services, "services");
        this.mode = Objects.requireNonNull(mode, "mode");
    }

    /// Run the configuration over its input, delivering to the handler as it goes — the sink by
    /// the configuration's currency — and say what the copy and the engine said.
    ///
    /// The lines locate the run's events from their offsets (design 51 steps 1d, 1e): counted as
    /// the run reads its input, whether read once in order or from a source that seeks, and over a
    /// source that seeks read by the index itself only for an offset ahead of the run. A copy is
    /// watched as a stored part is, and is not counted as it is made. What the index has open on
    /// the copy is closed before the copy is deleted.
    ///
    /// @param compiled  the project
    /// @param input     what it runs over
    /// @param lines     the input's lines, closed when the run is over
    /// @param locations where the run's matches are, which places its messages
    /// @param handler   where the events go
    /// @return what was said, in order; a structure the sink could not end is the last of it
    List<Message> into(final CompiledProject compiled,
                       final StreamSource input,
                       final LineIndex lines,
                       final InputLocations locations,
                       final ContentHandler handler) {
        return copied(compiled, input, CopyPlace.in(services),
                seekable -> run(compiled, lines.reading(seekable), lines, locations, handler),
                () -> emptyDocument(handler),
                lines::close).said();
    }

    /// A run over an input copied where the project seeks in it, and the copy deleted however the
    /// run ends.
    ///
    /// @param compiled the project
    /// @param input    what it runs over
    /// @param place    where the copy is made, or null where none may be
    /// @param run      the run over what it can read, saying what it said
    /// @param notRun   what is done where the input could not be copied, saying what that said
    /// @param closing  what is let go of before the copy is deleted
    /// @return whether the run was made, and what the copy and the run said, in order
    public static Outcome copied(final CompiledProject compiled,
                                 final StreamSource input,
                                 final CopyPlace place,
                                 final Function<StreamSource, List<Message>> run,
                                 final NotRun notRun,
                                 final Runnable closing) {
        final InputCopy copy = new InputCopy(place);
        final List<Message> said = new ArrayList<>();
        final boolean ran;
        try {
            final StreamSource seekable = copy.seekable(compiled, input);
            ran = seekable != null;
            if (ran) {
                said.addAll(copy.said());
                said.addAll(run.apply(seekable));
            } else {
                // Not run, so the warnings the run says first are said here, ahead of why
                said.addAll(compiled.warnings());
                said.addAll(copy.said());
                said.addAll(notRun.handle());
            }
        } finally {
            closing.run();
            copy.close();
        }
        said.addAll(copy.said());
        return new Outcome(ran, List.copyOf(said));
    }

    /// The document of a run refused before it began: empty, so that what follows is not left
    /// waiting for one, and why it was refused. A project that reads a binary format
    /// is handed only the feed's bytes as stored; this is how the parser and the filter refuse it
    /// where they are handed anything else.
    ///
    /// @param handler where the empty document goes, or null where there is nowhere
    /// @param why     what the input was instead, ending the refusal's sentence
    /// @return the refusal
    /// @throws SAXException when the handler will not take the document, as from any run
    static List<Message> refusedBinary(final ContentHandler handler, final String why) throws SAXException {
        if (handler != null) {
            handler.startDocument();
            handler.endDocument();
        }
        return List.of(new Message(Severity.FATAL,
                "The configuration reads a binary format, which only the feed's bytes as stored hold, but " + why));
    }

    // The run itself, over a source it can read as the project reads it
    private List<Message> run(final CompiledProject compiled,
                              final StreamSource input,
                              final LineIndex lines,
                              final InputLocations locations,
                              final ContentHandler handler) {
        // This run's own service: where an offset is, answered by the same line index that locates
        // the events (design 26 phase 3)
        final Services run = type -> type == RunLocations.class ? lines : services.lookup(type);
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
    // last message, in the words the engine uses for a refusal mid-run, rather than an exception
    // that would carry the messages away with it
    private static List<Message> ended(final List<Message> said, final Runnable end) {
        List<Message> messages = said;
        try {
            end.run();
        } catch (final OutputSink.StructureException e) {
            messages = new ArrayList<>(messages);
            messages.add(new Message(Severity.FATAL, "Output structure: " + e.getMessage()));
        }
        return messages;
    }

    // A document with nothing in it, where there is a handler; a handler that will not take it is
    // said
    private static List<Message> emptyDocument(final ContentHandler handler) {
        if (handler == null) {
            return List.of();
        }
        try {
            handler.startDocument();
            handler.endDocument();
            return List.of();
        } catch (final SAXException e) {
            return List.of(new Message(Severity.FATAL, "Output structure: " + e.getMessage()));
        }
    }

    /// What is done where the input could not be copied, and so the run was not made.
    @FunctionalInterface
    public interface NotRun {

        /// Do it.
        ///
        /// @return what it said
        List<Message> handle();
    }

    /// Whether a run was made, and what was said.
    ///
    /// @param ran  whether the run was made
    /// @param said what the copy and the run said, in order
    public record Outcome(boolean ran, List<Message> said) {

    }
}
