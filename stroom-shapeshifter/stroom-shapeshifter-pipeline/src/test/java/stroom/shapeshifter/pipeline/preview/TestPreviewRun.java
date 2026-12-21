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
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.output.OutputSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.TraceRecorder;
import stroom.shapeshifter.pipeline.InstalledFormats;
import stroom.shapeshifter.pipeline.run.CopyPlace;
import stroom.shapeshifter.shared.ShapeshifterMessage;
import stroom.shapeshifter.shared.ShapeshifterTrace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

// The output of a preview run kept to a bound (design 50 5c), and a record read in order copied
// for a project that seeks in it (design 51 step 1b)
class TestPreviewRun {

    // A document that reads its input as JSON twice, and so seeks in it
    private static final String TWICE = """
            {"name": "twice", "version": 5,
             "source": {"buffer_size": 16, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [CALL, DISPATCH, CALL_AGAIN, DISPATCH_AGAIN]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
               "match": "path", "body": [{"value-of": {"parts": [{"capture": {"label": "n"}}]}}]}]}
            """.replace("CALL_AGAIN", call("again")).replace("DISPATCH_AGAIN", dispatch("again"))
            .replace("CALL", call("events")).replace("DISPATCH", dispatch("events"));

    private static final byte[] RECORDS = "{\"n\":1}{\"n\":2}".getBytes(StandardCharsets.UTF_8);

    /// A record read in order is copied for a project that seeks, which the preview says in
    /// Stroom's words, and run over the copy, which is gone after.
    @Test
    void aRecordReadInOrderIsCopiedForAProjectThatSeeks(@TempDir final Path directory) throws IOException {
        final ShapeshifterTrace trace = preview(directory, RECORDS.length);

        assertThat(trace.getOutput()).isEqualTo("1212");
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getSeverity, ShapeshifterMessage::getText)
                .containsExactly(tuple("INFO", "Template 'source' does more with its input than read it once, and "
                                               + "its input is read once in order: Stroom copied 14 bytes of it to "
                                               + "a temporary file"));
        assertThat(files(directory)).isEmpty();
    }

    /// The trace carries what each template brought into scope as its match opened (design 58
    /// Q13): the document's declaration, and not the names its readers' events are bound to,
    /// which no author declared.
    @Test
    void theTraceCarriesWhatTheDocumentDeclares(@TempDir final Path directory) {
        final String declaring = TWICE.replace("\"match\": \"source\",",
                "\"match\": \"source\", \"declarations\": [{\"name\": \"seen\", \"type\": \"scalar\"}],");

        final ShapeshifterTrace trace = preview(declaring, directory, RECORDS.length, 100);

        assertThat(trace.getOutput()).isEqualTo("1212");
        assertThat(trace.getDeclared())
                .extracting(ShapeshifterTrace.Declared::getFrameId, ShapeshifterTrace.Declared::getName,
                        ShapeshifterTrace.Declared::getValue, ShapeshifterTrace.Declared::isParameter)
                .containsExactly(tuple(0L, "seen", null, false));
    }

    /// A record past the bound is shown compiled but not run, with no output and why.
    @Test
    void aRecordReadInOrderPastTheBoundIsShownNotRun(@TempDir final Path directory) throws IOException {
        final ShapeshifterTrace trace = preview(directory, RECORDS.length - 1);

        assertThat(trace.isCompiled()).isTrue();
        assertThat(trace.getInput()).isEqualTo(new String(RECORDS, StandardCharsets.UTF_8));
        assertThat(trace.getOutput()).isEmpty();
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getSeverity).containsExactly("ERROR");
        assertThat(files(directory)).isEmpty();
    }

    /// A record shown only in part and not run says that the input shown is its head, and says the
    /// project's warnings before why it was not run, as a run would have (design 51 step 1b's
    /// review).
    @Test
    void aRecordNotRunSaysItsHeadAndTheWarningsFirst(@TempDir final Path directory) throws IOException {
        final String warned = TWICE.replace("{\"capture\": {\"label\": \"n\"}}",
                "{\"function\": {\"name\": \"groupKey\"}}");

        final ShapeshifterTrace trace = preview(warned, directory, RECORDS.length - 1, 4);

        assertThat(trace.getInput()).isEqualTo("{\"n\"");
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getSeverity)
                .containsExactly("INFO", "WARNING", "ERROR");
        assertThat(trace.getMessages().get(0).getText()).startsWith("The input shown is the first 4 bytes of the "
                                                                    + "record");
        assertThat(trace.getMessages().get(1).getText()).startsWith("Template 'record' reads groupKey");
        assertThat(files(directory)).isEmpty();
    }

    // A preview of the record read in order, under the project that seeks, given a place to copy to
    private static ShapeshifterTrace preview(final Path directory, final long bound) {
        return preview(TWICE, directory, bound, 100);
    }

    // A preview of the record read in order, under the project, given a place to copy to, the record
    // shown up to the bytes given
    private static ShapeshifterTrace preview(final String json,
                                             final Path directory,
                                             final long bound,
                                             final long shownUpTo) {
        final Project project = ProjectReader.read(json);
        final CopyPlace place = new CopyPlace(directory, bound);
        final PreviewRun run = new PreviewRun(project,
                Shapeshifter.compile(project, FunctionRegistry.EMPTY, InstalledFormats.REGISTRY), List.of(),
                type -> type == CopyPlace.class ? place : null);
        return run.streamed(SampleSource.inOrder(new ByteArrayInputStream(RECORDS), shownUpTo), "record");
    }

    private static List<Path> files(final Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.toList();
        }
    }

    // A call of the input as JSON, its events bound to `name`
    private static String call(final String name) {
        return "{\"call\": {\"function\": \"json\", \"select\": [{\"parts\": [{\"capture\": {\"group\": 0}}]}],"
               + " \"name\": \"" + name + "\"}}";
    }

    // A dispatch of the events bound to `name` into `records`
    private static String dispatch(final String name) {
        return "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"var_id\": \"" + name + "\"}}]},"
               + " \"mode\": \"records\"}}";
    }

    @Test
    void anOutputCutShortEndsWhereACharacterDoes() {
        // "aé" is 61 C3 A9: kept to two bytes, the é is left out whole rather than half kept
        final PreviewRun.KeptOutput out = new PreviewRun.KeptOutput(2);

        out.write('a');
        out.write(new byte[]{(byte) 0xC3, (byte) 0xA9, 'b'}, 0, 3);

        assertThat(out.kept()).containsExactly('a');
        assertThat(out.written()).isEqualTo(4);
    }

    @Test
    void theSpansOfAnOutputCutShorterThanItsBoundAreLetGoOfPastTheCut() {
        // Kept to three bytes, "ab" and half an é, and cut to "ab": the span of all three goes
        final TraceRecorder recorder = TraceRecorder.upTo(Long.MAX_VALUE, 3);
        recorder.onMatch(1, Instrument.ROOT_FRAME, "t", "t", 0, 1, 0, 1, 1, 0);
        recorder.onOutput(1, "t", 1, 0, 2, OutputSink.Unit.BYTES);
        recorder.onOutput(1, "t", 1, 0, 3, OutputSink.Unit.BYTES);
        final PreviewRun.KeptOutput out = new PreviewRun.KeptOutput(3);
        out.write(new byte[]{'a', 'b', (byte) 0xC3, (byte) 0xA9}, 0, 4);

        assertThat(PreviewRun.kept(out, recorder)).containsExactly('a', 'b');
        assertThat(recorder.outputs()).extracting(TraceRecorder.OutputSpan::length).containsExactly(2L);
    }

    @Test
    void anOutputWithinTheBoundIsKeptWhole() {
        final PreviewRun.KeptOutput out = new PreviewRun.KeptOutput(3);

        out.write(new byte[]{'a', (byte) 0xC3, (byte) 0xA9}, 0, 3);

        assertThat(out.kept()).containsExactly('a', (byte) 0xC3, (byte) 0xA9);
        assertThat(out.written()).isEqualTo(3);
    }
}
