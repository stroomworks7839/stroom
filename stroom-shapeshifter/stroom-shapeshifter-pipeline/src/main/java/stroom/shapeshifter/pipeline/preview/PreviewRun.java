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

package stroom.shapeshifter.pipeline.preview;

import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.report.TraceRecorder;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.pipeline.run.CopyPlace;
import stroom.shapeshifter.pipeline.run.PipelineRun;
import stroom.shapeshifter.shared.ShapeshifterMessage;
import stroom.shapeshifter.shared.ShapeshifterTrace;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/// One run of the editor's preview, with a recorder listening (design 43 §5): the trace the
/// navigator reads, the run being the engine's ordinary run with an instrument, so that what the
/// trace shows is what production does (D35's decoration rule).
///
/// A sample typed or pasted is run whole. A stored record or a file chosen is run over its source,
/// whole however long it is, as production runs it (design 50 phase 5, Q-T3), and shown in part:
/// its head as the viewer would fetch it, the trace of what lies there, and the output up to
/// [#OUTPUT_LIMIT], each said where it leaves something out.
final class PreviewRun {

    /// The most of a run's output kept to be shown: 1 MiB.
    static final int OUTPUT_LIMIT = 1024 * 1024;

    private final Project project;
    private final CompiledProject compiled;
    private final List<ShapeshifterMessage> compiling;
    private final Services services;
    private boolean started;

    /// A preview of a project as compiled.
    ///
    /// @param project   the project, or null where it could not be read
    /// @param compiled  the project compiled, or null where it could not be
    /// @param compiling what compiling it said that the run will not say again
    /// @param services  what a run over a source may reach, and where its input is copied where the
    ///                  project seeks in it
    PreviewRun(final Project project,
               final CompiledProject compiled,
               final List<ShapeshifterMessage> compiling,
               final Services services) {
        this.project = project;
        this.compiled = compiled;
        this.compiling = compiling;
        this.services = services;
    }

    /// Whether the run has begun: a failure before it is the sample's, one after is the run's.
    ///
    /// @return true once the run has begun
    boolean started() {
        return started;
    }

    /// A run over a sample held whole, all of which is shown.
    ///
    /// @param input the sample's bytes
    /// @return the trace
    ShapeshifterTrace whole(final byte[] input) {
        final ShownText shown = shownInput(input);
        if (compiled == null) {
            return unrun(input, shown, new ArrayList<>(compiling));
        }
        final TraceRecorder recorder = new TraceRecorder();
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        started = true;
        final long begun = System.nanoTime();
        Shapeshifter.runWhole(compiled, input, new XmlByteSink(out), recorder);
        final long runNanos = System.nanoTime() - begun;
        final List<ShapeshifterMessage> messages = new ArrayList<>();
        sayAttemptsLeftOut(recorder, messages);
        messages.addAll(compiling);
        return traced(recorder, input, shown, out.toByteArray(), messages, runNanos, compiled)
                .withNotes(ProjectNotes.of(compiled));
    }

    /// No run, as the sample could not be read: the project's compile is said all the same, its
    /// messages after the sample's and its notes kept, since the project may be sound and the
    /// trace keeps whether the sample was read apart from whether the project compiled for exactly
    /// this (design 59 E8).
    ///
    /// @param why why the sample could not be read
    /// @return the trace
    ShapeshifterTrace unreadable(final String why) {
        final List<ShapeshifterMessage> messages = new ArrayList<>();
        messages.add(message(Severity.FATAL, "The sample could not be read: " + why));
        messages.addAll(compiling);
        final ShapeshifterTrace trace = new ShapeshifterTrace(compiled != null, false, "", null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), 0, List.of(), messages, 0);
        return compiled == null
                ? trace
                : trace.withNotes(ProjectNotes.of(compiled));
    }

    /// A run over a stored record or a file chosen, read whole by the run and shown in part.
    ///
    /// @param sample what the run reads, and the head of it shown
    /// @param from   what the sample was read from, as the messages name it: "record" or "file"
    /// @return the trace
    ShapeshifterTrace streamed(final SampleSource sample, final String from) {
        final byte[] input = sample.shown();
        final ShownText shown = shownInput(input);
        if (compiled == null) {
            final List<ShapeshifterMessage> messages = headShown(sample, input, from);
            messages.addAll(compiling);
            return unrun(input, shown, messages);
        }
        // A record read in order is copied to a file where the project seeks in it (design 51
        // step 1b), as a pipeline's parser copies its input (PipelineRun); a record that cannot be
        // copied is shown not run, with why, and the file, where one was made, is gone however the
        // run ends
        final TraceRecorder recorder = TraceRecorder.upTo(input.length, OUTPUT_LIMIT);
        final KeptOutput out = new KeptOutput(OUTPUT_LIMIT);
        final long[] runNanos = new long[1];
        final PipelineRun.Outcome outcome = PipelineRun.copied(compiled, sample.source(), CopyPlace.in(services),
                seekable -> {
                    started = true;
                    final long begun = System.nanoTime();
                    // What the run says, the recorder hears, with the frame it was said in
                    Shapeshifter.run(compiled, seekable, new XmlByteSink(out), recorder, RunMode.NORMAL, services);
                    runNanos[0] = System.nanoTime() - begun;
                    return List.of();
                },
                List::of,
                () -> {
                });
        final List<ShapeshifterMessage> copying = new ArrayList<>();
        outcome.said().forEach(said -> copying.add(message(said)));
        if (!outcome.ran()) {
            // Not run, so the warnings the run says first are said, ahead of why
            final List<ShapeshifterMessage> messages = headShown(sample, input, from);
            messages.addAll(copying);
            messages.addAll(compiling);
            return notRun(input, shown, messages).withNotes(ProjectNotes.of(compiled));
        }
        final List<ShapeshifterMessage> messages = new ArrayList<>(copying);

        // What was left out, each said where something was: the input, the output, the matches
        // and the messages
        if (sample.length() > input.length) {
            messages.add(message(Severity.INFO, "The input shown is the first " + input.length + " bytes of the "
                                                + sample.length() + " the " + from + " was run over"));
        }
        if (out.written() > out.kept().length) {
            messages.add(message(Severity.INFO, "The output shown is the first " + out.kept().length
                                                + " bytes of the " + out.written() + " the run wrote"));
        }
        if (recorder.framesSeen() > recorder.frames().size()) {
            messages.add(message(Severity.INFO, "The trace shows " + recorder.frames().size() + " of the run's "
                                                + recorder.framesSeen() + " matches: those in the input shown, up to "
                                                + TraceRecorder.FRAME_CAP));
        }
        if (recorder.saidSeen() > recorder.said().size()) {
            messages.add(message(Severity.INFO, "The first " + recorder.said().size() + " of the run's "
                                                + recorder.saidSeen() + " messages are shown"));
        }
        sayAttemptsLeftOut(recorder, messages);
        messages.addAll(compiling);
        final byte[] output = kept(out, recorder);
        return traced(recorder, input, shown, output, messages, runNanos[0], compiled)
                .withNotes(ProjectNotes.of(compiled));
    }

    // Attempts past the cap are counted, not kept, and said, where nothing else would say it
    // (design 59 E15). Only the cap is said: attempts past the input shown, or in a match not
    // kept, are left out with what they were tried in, as the messages above say
    private static void sayAttemptsLeftOut(final TraceRecorder recorder, final List<ShapeshifterMessage> messages) {
        if (recorder.attempts().size() >= TraceRecorder.ATTEMPT_CAP) {
            messages.add(message(Severity.INFO, "The trace keeps " + recorder.attempts().size()
                                                + " attempts, and the run made " + recorder.attemptsSeen()
                                                + "; the timings count them all"));
        }
    }

    // Where the input shown is only the head of a sample not run over, which part it is
    private static List<ShapeshifterMessage> headShown(final SampleSource sample,
                                                       final byte[] input,
                                                       final String from) {
        final List<ShapeshifterMessage> messages = new ArrayList<>();
        if (!sample.lengthKnown()) {
            // Read once in order, and no further than was shown: how long it is, nothing says
            messages.add(message(Severity.INFO, "The input shown is the first " + input.length
                                                + " bytes of the " + from + ", which holds more"));
        } else if (sample.length() > input.length) {
            messages.add(message(Severity.INFO, "The input shown is the first " + input.length
                                                + " bytes of the " + sample.length() + " the " + from + " holds"));
        }
        return messages;
    }

    /// What is kept of a run's output, and of its trace only the spans that end within it: cut
    /// where a character ends, the output may keep less than the recorder's bound.
    ///
    /// @param out      the output
    /// @param recorder the run's recorder, its spans past the cut let go of
    /// @return the output kept
    static byte[] kept(final KeptOutput out, final TraceRecorder recorder) {
        final byte[] output = out.kept();
        recorder.outputCutAt(output.length);
        return output;
    }

    // How the input is shown, in the encoding the project declares
    private ShownText shownInput(final byte[] input) {
        return ShownText.input(input, project == null || project.source() == null
                ? null
                : project.source().encoding());
    }

    // The input alone, for a project that compiled but was not run over it: an input that must
    // be copied and could not be, which the messages say
    private static ShapeshifterTrace notRun(final byte[] input,
                                            final ShownText shown,
                                            final List<ShapeshifterMessage> messages) {
        return new ShapeshifterTrace(true, true, shown.text(input), "", List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), 0, List.of(), messages, 0, shown.charset().name());
    }

    // The input alone, for a project that did not compile
    private static ShapeshifterTrace unrun(final byte[] input,
                                           final ShownText shown,
                                           final List<ShapeshifterMessage> messages) {
        return new ShapeshifterTrace(false, true, shown.text(input), null, List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), 0, List.of(), messages, 0, shown.charset().name());
    }

    // The trace of a run: every message of it, in order, with the frame it was said in, after
    // those already said
    private static ShapeshifterTrace traced(final TraceRecorder recorder,
                                            final byte[] input,
                                            final ShownText shown,
                                            final byte[] output,
                                            final List<ShapeshifterMessage> messages,
                                            final long runNanos,
                                            final CompiledProject compiled) {
        for (final TraceRecorder.Said said : recorder.said()) {
            messages.add(new ShapeshifterMessage(said.message().severity().name(), said.message().text(),
                    said.frameId()));
        }
        // The client holds strings: every offset crosses the wire in characters (TraceChars).
        // A source of the transcode family - UTF-16, the CJK multi-byte encodings - is decoded to
        // UTF-8 before the run, which counts its offsets in that, so they are converted over the
        // text as UTF-8; it is still named in the charset it came in, which text sent back is
        // written in (design 59 Q5, from the review of T3)
        final Encoding transcodeFrom = compiled.transcodeFrom();
        final TraceChars chars = transcodeFrom == null
                ? new TraceChars(recorder, input, shown, output)
                : new TraceChars(recorder, new String(input, transcodeFrom.charset())
                        .getBytes(StandardCharsets.UTF_8), ShownText.UTF_8, output);
        final String inputEncoding = transcodeFrom == null
                ? shown.charset().name()
                : transcodeFrom.charset().name();
        return new ShapeshifterTrace(true, true, chars.input(), chars.output(),
                chars.frames(),
                chars.captures(), chars.groups(), chars.outputs(), chars.attempts(),
                chars.instructions(),
                recorder.attemptsSeen(),
                timings(recorder), messages, runNanos, inputEncoding)
                .withDeclared(chars.declared());
    }

    private static List<ShapeshifterTrace.Timing> timings(final TraceRecorder recorder) {
        final List<ShapeshifterTrace.Timing> timings = new ArrayList<>();
        for (final Map.Entry<String, TraceRecorder.Timing> e : recorder.timings().entrySet()) {
            timings.add(new ShapeshifterTrace.Timing(e.getKey(), e.getValue().attempts(), e.getValue().matched(),
                    e.getValue().nanos()));
        }
        return timings;
    }

    private static ShapeshifterMessage message(final Severity severity, final String text) {
        return new ShapeshifterMessage(severity.name(), text);
    }

    // What the engine's own vocabulary said, as the editor shows it
    private static ShapeshifterMessage message(final Message message) {
        return message(message.severity(), message.text());
    }

    /// An output that keeps up to a limit of what is written to it, and counts the rest.
    static final class KeptOutput extends OutputStream {

        private final byte[] kept;
        private int keptLength;
        private long written;

        /// An output keeping no more than a limit.
        ///
        /// @param limit the most bytes kept
        KeptOutput(final int limit) {
            this.kept = new byte[limit];
        }

        @Override
        public void write(final int b) {
            if (keptLength < kept.length) {
                kept[keptLength++] = (byte) b;
            }
            written++;
        }

        @Override
        public void write(final byte[] bytes, final int offset, final int length) {
            final int keep = (int) Math.min(length, kept.length - keptLength);
            System.arraycopy(bytes, offset, kept, keptLength, keep);
            keptLength += keep;
            written += length;
        }

        /// What was kept, ending where a character does where some was left out.
        ///
        /// @return the bytes kept
        byte[] kept() {
            final byte[] bytes = Arrays.copyOf(kept, keptLength);
            return written > keptLength
                    ? Arrays.copyOf(bytes, StreamSamples.characterEnd(bytes))
                    : bytes;
        }

        /// @return how many bytes were written, kept or not
        long written() {
            return written;
        }
    }
}
