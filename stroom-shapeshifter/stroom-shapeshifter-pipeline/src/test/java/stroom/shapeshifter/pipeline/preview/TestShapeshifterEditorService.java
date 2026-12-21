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

package stroom.shapeshifter.pipeline.preview;

import stroom.pipeline.shared.SourceLocation;
import stroom.resource.api.ResourceStore;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.function.Kind;
import stroom.shapeshifter.engine.function.Purity;
import stroom.shapeshifter.engine.function.Signature;
import stroom.shapeshifter.engine.report.TraceRecorder;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.api.FormatOption;
import stroom.shapeshifter.format.api.Pick;
import stroom.shapeshifter.format.api.RecordFormat;
import stroom.shapeshifter.format.api.RecordReader;
import stroom.shapeshifter.pipeline.InstalledFormats;
import stroom.shapeshifter.pipeline.doc.StroomFormats;
import stroom.shapeshifter.pipeline.doc.StroomFunctionLibrary;
import stroom.shapeshifter.shared.ShapeshifterFormats;
import stroom.shapeshifter.shared.ShapeshifterFormats.OptionType;
import stroom.shapeshifter.shared.ShapeshifterFunctions;
import stroom.shapeshifter.shared.ShapeshifterLibrary;
import stroom.shapeshifter.shared.ShapeshifterMessage;
import stroom.shapeshifter.shared.ShapeshifterPatternInfo;
import stroom.shapeshifter.shared.ShapeshifterPatternRequest;
import stroom.shapeshifter.shared.ShapeshifterPreviewRequest;
import stroom.shapeshifter.shared.ShapeshifterText;
import stroom.shapeshifter.shared.ShapeshifterTrace;
import stroom.shapeshifter.shared.ShapeshifterValidation;
import stroom.ui.config.shared.SourceConfig;
import stroom.util.shared.ResourceKey;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/// The editor's questions (design 43 §5), answered by the editor service over the engine — with
/// no document behind them, so the service is built by hand and the stores are never touched.
class TestShapeshifterEditorService {

    private static final String PROJECT = """
            {"name": "t", "version": 5,
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "root", "match": "source",
               "declarations": [{"name": "who", "type": "scalar"}],
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "rows"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "rows",
               "match": {"regex": {"pattern": "(?<who>[a-z]+)\\n"}},
               "captures": [{"name": "who", "select": {"group": 1}}],
               "body": [{"value-of": {"parts": [{"capture": {"var-id": "who", "group": 0}}]}}]}]}
            """;

    /// The record store the preview reads a SourceLocation from; these tests all send text.
    private final ShapeshifterEditorService service = new ShapeshifterEditorService(
            () -> new StroomFunctionLibrary(Set.of()), () -> InstalledFormats.STROOM, () -> {
                throw new IllegalStateException("no stream store here");
            }, () -> new UploadedSamples(Optional.empty(), SourceConfig::new), null);

    @Test
    void goodProjectValidatesAndComesBackCanonical() {
        final ShapeshifterValidation validation = service.validate(PROJECT);
        assertThat(validation.isValid()).as(validation.getMessages().toString()).isTrue();
        assertThat(validation.getCanonical()).startsWith("{\n  \"name\": \"t\",");
        assertThat(service.validate(validation.getCanonical()).isValid()).isTrue();
    }

    @Test
    void badJsonIsOneFatalMessageWithNoCanonicalForm() {
        final ShapeshifterValidation validation = service.validate("{\"name\": ");
        assertThat(validation.isValid()).isFalse();
        assertThat(validation.getCanonical()).isNull();
        assertThat(validation.getMessages()).hasSize(1);
        assertThat(validation.getMessages().get(0).getSeverity()).isEqualTo("FATAL");
        assertThat(validation.getMessages().get(0).getText()).contains("not valid JSON");
    }

    @Test
    void projectThatReadsButWillNotCompileKeepsItsCanonicalForm() {
        final ShapeshifterValidation validation = service.validate(PROJECT.replace(
                "\"declarations\": [{\"name\": \"who\", \"type\": \"scalar\"}],", ""));
        assertThat(validation.isValid()).isFalse();
        assertThat(validation.getCanonical()).isNotNull();
        assertThat(validation.getMessages().get(0).getText()).contains("who");
    }

    @Test
    void patternInfoNamesTheGroupsAndExplainsTheRun() {
        final ShapeshifterPatternInfo info = service.patternInfo(
                new ShapeshifterPatternRequest("(?<a>[0-9]+)-([a-z]+)", false, false));
        assertThat(info.isValid()).isTrue();
        assertThat(info.getGroups()).hasSize(2);
        assertThat(info.getGroups().get(0).getName()).isEqualTo("a");
        assertThat(info.getGroups().get(1).getName()).isNull();
        assertThat(info.getExplain()).contains("tier");

        final ShapeshifterPatternInfo broken = service.patternInfo(new ShapeshifterPatternRequest("(", false, false));
        assertThat(broken.isValid()).isFalse();
        assertThat(broken.getError()).isNotBlank();
        assertThat(broken.getExplain()).isNull();
    }

    /// A regex is valid or not under its template's encoding: a letter class is refused under
    /// RAW, which the editor called valid from a UTF-8 look (design 59 E7).
    @Test
    void patternInfoLooksUnderTheTemplatesEncoding() {
        assertThat(service.patternInfo(new ShapeshifterPatternRequest("\\p{L}+", false, false, null, null))
                .isValid()).isTrue();
        final ShapeshifterPatternInfo raw = service.patternInfo(
                new ShapeshifterPatternRequest("\\p{L}+", false, false, null, "raw"));
        assertThat(raw.isValid()).isFalse();
        assertThat(raw.getError()).isNotBlank();
        // auto, the transcode family and a name the engine does not know look as UTF-8 does
        assertThat(service.patternInfo(new ShapeshifterPatternRequest("\\p{L}+", false, false, null, "auto"))
                .isValid()).isTrue();
        assertThat(service.patternInfo(new ShapeshifterPatternRequest("\\p{L}+", false, false, null, "utf-16le"))
                .isValid()).isTrue();
        // A character a table cannot express is refused under it
        assertThat(service.patternInfo(new ShapeshifterPatternRequest("中", false, false, null, null))
                .isValid()).isTrue();
        assertThat(service.patternInfo(new ShapeshifterPatternRequest("中", false, false, null, "windows-1252"))
                .isValid()).isFalse();
        assertThat(service.patternInfo(new ShapeshifterPatternRequest("\\p{L}+", false, false, null, "nonsense"))
                .isValid()).isTrue();
    }

    @Test
    void explodeAndPrintAreEachOthersInverse() {
        final String regex = "^(?<level>ERROR|WARN) +(?<msg>.*)$";
        final ShapeshifterText tree = service.explode(new ShapeshifterPatternRequest(regex, false, false));
        assertThat(tree.getText()).contains("\"sequence\"").contains("\"label\": \"level\"");
        final ShapeshifterText printed = service.print(new ShapeshifterPatternRequest(tree.getText(), false, false));
        assertThat(printed.getText()).isEqualTo("^(?<level>ERROR|WARN) +(?<msg>.*)$");
    }

    @Test
    void printResolvesARefAgainstTheProjectsPatternsWhenTheyAreSent() {
        // The tree names a part of the project's; sent with the library it prints as the part,
        // and without it the name is unknown (design 44 §3).
        final String tree = "{\"sequence\": [{\"ref\": \"KEY\", \"label\": \"k\"}, {\"tag\": \"=\"}]}";
        final String patterns = "{\"KEY\": {\"take-while\": \"[a-z]\"}}";
        assertThat(service.print(new ShapeshifterPatternRequest(tree, false, false, patterns)).getText())
                .isEqualTo("(?<k>[a-z]+)=");
        assertThatThrownBy(() -> service.print(new ShapeshifterPatternRequest(tree, false, false)))
                .hasMessageContaining("KEY");
    }

    @Test
    void encodingsAreTheEnginesLabelsInItsOrderLessTheUnavailable() {
        final List<String> labels = service.encodings();
        assertThat(labels).startsWith("utf-8", "utf-16le", "utf-16be").contains("raw", "auto");
        for (final String label : labels) {
            assertThat(Encoding.fromLabel(label)).isNotNull();
            assertThat(Encoding.fromLabel(label).isAvailable()).isTrue();
        }
    }

    @Test
    void formatsAreStroomsRegistryByNameEachWithWhatItTakes() {
        final ShapeshifterFormats formats = service.formats();
        assertThat(formats.getFormats()).extracting(ShapeshifterFormats.Format::getName)
                .containsExactly("json", "parquet", "xml");
        assertThat(formats.getFormats()).allMatch(ShapeshifterFormats.Format::isTakesRoute);
        assertThat(formats.getFormats()).extracting(ShapeshifterFormats.Format::isBinary)
                .containsExactly(false, true, false);
        assertThat(formats.getFormats()).allMatch(format -> format.getOptions().isEmpty());
        assertThat(formats.format("parquet").isBinary()).isTrue();
        assertThat(formats.format("csv")).isNull();
    }

    @Test
    void aFormatsOptionsAreToldInItsOrderEachWithItsKindAndHelp() {
        final ShapeshifterEditorService optioned = new ShapeshifterEditorService(
                () -> new StroomFunctionLibrary(Set.of()),
                () -> new StroomFormats(Set.of(new Delimited()), new StroomFunctionLibrary(Set.of())),
                () -> {
                    throw new IllegalStateException("no stream store here");
                }, () -> new UploadedSamples(Optional.empty(), SourceConfig::new), null);
        final ShapeshifterFormats.Format format = optioned.formats().format("delimited");
        assertThat(format.isTakesRoute()).isFalse();
        assertThat(format.isBinary()).isFalse();
        assertThat(format.getOptions()).extracting(ShapeshifterFormats.Option::getName,
                        ShapeshifterFormats.Option::getType, ShapeshifterFormats.Option::getHelp)
                .containsExactly(
                        tuple("separator", OptionType.TEXT, "What divides one field from the next."),
                        tuple("skip", OptionType.INTEGER, "How many lines to pass over first."),
                        tuple("header", OptionType.BOOLEAN, "Whether the first line names them."));
    }

    /// Stroom's registry by name, each said impure or not, which the conditions' let offers only where it
    /// is not (design 51 step 5b).
    @Test
    void functionsAreStroomsRegistryByNameEachSaidImpureOrNot() {
        final ShapeshifterEditorService registered = new ShapeshifterEditorService(
                () -> new StroomFunctionLibrary(Set.of(
                        FunctionDefinition.of("source", Signature.of(Kind.STRING), Purity.CONTEXT,
                                context -> args -> TypedValue.of("s")),
                        FunctionDefinition.of("add-meta", Signature.of(Kind.STRING), Purity.IMPURE,
                                context -> args -> TypedValue.of("m")),
                        FunctionDefinition.of("hash", Signature.of(Kind.STRING), Purity.PURE,
                                context -> args -> TypedValue.of("h")))),
                () -> InstalledFormats.STROOM, () -> {
                    throw new IllegalStateException("no stream store here");
                }, () -> new UploadedSamples(Optional.empty(), SourceConfig::new), null);
        final ShapeshifterFunctions functions = registered.functions();
        assertThat(functions.getFunctions()).extracting(ShapeshifterFunctions.Function::getName,
                        ShapeshifterFunctions.Function::isImpure)
                .containsExactly(tuple("add-meta", true), tuple("hash", false), tuple("source", false));
        assertThat(functions.pureNames()).containsExactly("hash", "source");
    }

    @Test
    void libraryListsTheStandardEntriesAsRegexes() {
        final ShapeshifterLibrary library = service.library();
        assertThat(library.getEntries()).extracting(ShapeshifterLibrary.Entry::getName)
                .startsWith("digits", "word", "identifier").contains("ipv4", "csvField");
        assertThat(library.getEntries().get(0).getRegex()).isEqualTo("[0-9]+");
        // Every entry prints to something the engine will compile back: print is the inverse of
        // explode, and a ref prints as its definition.
        for (final ShapeshifterLibrary.Entry entry : library.getEntries()) {
            final String tree = "{\"ref\": \"" + entry.getName() + "\"}";
            assertThat(service.print(new ShapeshifterPatternRequest(tree, false, false)).getText())
                    .isEqualTo(entry.getRegex());
        }
    }

    @Test
    void attemptsPastTheCapAreSaid() {
        // Design 59 E15: attempts past the cap were dropped, and nothing said so
        final String sample = "ab\n".repeat(TraceRecorder.ATTEMPT_CAP + 1);

        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(PROJECT, sample));

        assertThat(trace.getAttempts()).hasSize(TraceRecorder.ATTEMPT_CAP);
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getText).containsExactly(
                "The trace keeps " + TraceRecorder.ATTEMPT_CAP + " attempts, and the run made "
                + trace.getAttemptsSeen() + "; the timings count them all");
    }

    @Test
    void previewRunsTheSampleAndReturnsTheTrace() {
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(PROJECT, "ab\ncd\n"));
        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getInput()).isEqualTo("ab\ncd\n");
        assertThat(trace.getOutput()).contains("ab").contains("cd");
        // Two rows, each a child of the document, each with its capture typed, each writing output.
        assertThat(trace.getFrames()).hasSize(2);
        assertThat(trace.getFrames()).extracting(ShapeshifterTrace.Frame::getParentId).containsOnly(0L);
        assertThat(trace.getFrames()).extracting(ShapeshifterTrace.Frame::getTemplateName).containsOnly("row");
        assertThat(trace.getFrames().get(1).getContentOffset()).isEqualTo(3);
        assertThat(trace.getFrames().get(1).getContent()).as("a slice carries no bytes").isNull();
        assertThat(trace.getCaptures()).extracting(ShapeshifterTrace.Capture::getName).containsOnly("who");
        assertThat(trace.getCaptures()).extracting(ShapeshifterTrace.Capture::getValue).containsExactly("ab", "cd");
        assertThat(trace.getCaptures()).extracting(ShapeshifterTrace.Capture::getType).containsOnly("string");
        // Converted to characters, and labelled so (design 59 E15)
        assertThat(trace.getOutputs()).extracting(ShapeshifterTrace.OutputSpan::getUnit)
                .containsOnly(ShapeshifterTrace.CHARS);
        assertThat(trace.getOutputs()).allMatch(o -> o.getLength() > 0);
        // Every run profiles: the row template was tried twice and matched twice.
        assertThat(trace.getTimings()).extracting(ShapeshifterTrace.Timing::getMatched).contains(2L);
        assertThat(trace.getAttempts()).extracting(ShapeshifterTrace.Attempt::getContentOffset).contains(0, 3);
        assertThat(trace.getAttemptsSeen()).isEqualTo(trace.getAttempts().size());
        assertThat(trace.getRunNanos()).isPositive();
    }

    // A reader's trial as the editor sends it (Templates.readExperiment, design 50 step 4d, design
    // 51 step 4b1): a stream root reading the whole sample and dispatching its events,
    // strict, into the mode whose own template takes them, a path at the route given that reads
    // the labels given, which name each record's groups: it asks whether each is there, and writes
    // nothing. The reader's format and options are given as a read's JSON named them.
    private static String readTrial(final String reader, final String route, final String... labels) {
        final String read = reader.replace("{\"format\": ",
                "{\"select\": [{\"parts\": [{\"capture\": {\"group\": 0}}]}], \"name\": \"trial\", \"format\": ");
        final String match = route == null ? "\"path\"" : "{\"path\": \"" + route + "\"}";
        final List<String> reads = new ArrayList<>();
        for (final String label : labels) {
            reads.add("{\"exists\": {\"select\": {\"parts\": [{\"capture\": {\"label\": \"" + label + "\"}}]}}}");
        }
        return """
                {"name": "trial", "version": 5,
                 "templates": [
                  {"id": "00000000-0000-0000-0000-00000000d0c0", "name": "document", "match": "source",
                   "body": [{"read": %s},
                            {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "trial"}}]},
                                                 "mode": "records", "dispatch": "strict"}}]},
                  {"id": "00000000-0000-0000-0000-00000000ec0d", "name": "record", "mode": "records",
                   "match": %s, "body": [{"if": {"test": {"and": [%s]}, "then": []}}]}]}
                """.formatted(read, match, String.join(", ", reads));
    }

    private static final String PEOPLE = "{\"people\": [{\"name\": \"Ann\", \"items\": []}, {\"name\": \"Bob\"}]}";

    @Test
    void aReadsTrialListsEachRecordWhereItLiesWithItsFields() {
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(
                readTrial("{\"format\": \"json\"}", "people[*]", "name", "items"), PEOPLE));
        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getMessages()).as("nothing went wrong").isEmpty();
        // Each record a top-level frame, placed by where it lies in the sample, as the sample page
        // reads it (SampleTrial.place); a record is no slice
        assertThat(trace.getFrames()).extracting(ShapeshifterTrace.Frame::getParentId).containsExactly(0L, 0L);
        assertThat(trace.getFrames()).extracting(ShapeshifterTrace.Frame::getContentOffset)
                .containsOnly(ShapeshifterTrace.NOT_A_SLICE);
        final ShapeshifterTrace.Frame ann = trace.getFrames().get(0);
        assertThat(PEOPLE.substring((int) ann.getInputOffset(), (int) ann.getInputOffset() + ann.getInputLength()))
                .isEqualTo("{\"name\": \"Ann\", \"items\": []}");
        // Its fields named by the labels the mode's template reads
        assertThat(trace.getGroups()).filteredOn(group -> group.getFrameId() == ann.getId() && group.getIndex() > 0)
                .extracting(ShapeshifterTrace.Group::getName).containsExactly("name", "items");
    }

    @Test
    void aReadsTrialOverWhatItCannotReadSaysWhy() {
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(
                readTrial("{\"format\": \"json\"}", "people[*]", "name", "items"), "not json"));
        assertThat(trace.isCompiled()).isTrue();
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getSeverity)
                .containsAnyOf("ERROR", "FATAL");
    }

    @Test
    void aReadsTrialWithARouteItsFormatRefusesDoesNotCompile() {
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(
                readTrial("{\"format\": \"xml\"}", "a:Event[*]", "name"), "<Events/>"));
        assertThat(trace.isCompiled()).isFalse();
        assertThat(trace.getMessages()).isNotEmpty();
    }

    @Test
    void aBinaryReadsTrialRunsOverTheFileUploadedForIt() {
        // A Parquet read's sample is a file chosen (design 50 step 4d2): uploaded, and read by its
        // key as the caller's, whole
        final ResourceKey key = new ResourceKey("k-1", "orders.parquet");
        final ResourceStore uploads = mock(ResourceStore.class);
        when(uploads.getTempFile(key)).thenReturn(Path.of(System.getProperty("stroom.shapeshifter.fixtures"),
                "projects", "parquet_nested", "input.bin"));
        final ShapeshifterEditorService withUploads = withUploads(uploads);
        final String project = readTrial("{\"format\": \"parquet\"}", null, "id", "customer", "items");

        final ShapeshifterTrace trace = withUploads.preview(new ShapeshifterPreviewRequest(project, key));

        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getMessages()).as("nothing went wrong").isEmpty();
        assertThat(trace.getFrames()).as("a frame for each order").isNotEmpty();
        assertThat(trace.getFrames()).extracting(ShapeshifterTrace.Frame::getParentId).containsOnly(0L);
        final ShapeshifterTrace.Frame first = trace.getFrames().get(0);
        assertThat(trace.getGroups()).filteredOn(group -> group.getFrameId() == first.getId() && group.getIndex() > 0)
                .extracting(ShapeshifterTrace.Group::getName).containsExactly("id", "customer", "items");
    }

    @Test
    void aFileNoLongerHeldIsSaid() {
        final ShapeshifterEditorService withUploads = withUploads(mock(ResourceStore.class));

        final ShapeshifterTrace trace = withUploads.preview(new ShapeshifterPreviewRequest(
                readTrial("{\"format\": \"parquet\"}", null, "id"), new ResourceKey("k-gone", "orders.parquet")));

        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getText).containsExactly(
                "The sample could not be read: the file chosen is no longer held: choose it again");
        // The project compiled, and its notes are said: the sample's failing says nothing of it
        // (design 59 E8)
        assertThat(trace.isSampleRead()).isFalse();
        assertThat(trace.isCompiled()).isTrue();
        assertThat(trace.getNotes()).isNotNull();
    }

    @Test
    void aSampleThatCannotBeReadKeepsWhatTheCompileSaid() {
        // Design 59 E8: the compile's refusal was dropped, and the editor said only the sample's
        final ShapeshifterEditorService withUploads = withUploads(mock(ResourceStore.class));

        final ShapeshifterTrace trace = withUploads.preview(new ShapeshifterPreviewRequest(
                "{\"name\": \"x\"}", new ResourceKey("k-gone", "orders.parquet")));

        assertThat(trace.isSampleRead()).isFalse();
        assertThat(trace.isCompiled()).isFalse();
        assertThat(trace.getMessages()).hasSizeGreaterThan(1);
        assertThat(trace.getMessages().get(0).getText()).startsWith("The sample could not be read");
    }

    @Test
    void aFileShownInPartIsCalledAFile(@TempDir final Path dir) throws IOException {
        // More of the file than the viewer fetches: run whole, shown in part, and said of the file
        final ResourceKey key = new ResourceKey("k-1", "big.parquet");
        final ResourceStore uploads = mock(ResourceStore.class);
        final int size = (int) new SourceConfig().getMaxCharactersPerFetch() + 10;
        when(uploads.getTempFile(key)).thenReturn(Files.write(dir.resolve("big"), new byte[size]));

        final ShapeshifterTrace trace = withUploads(uploads).preview(new ShapeshifterPreviewRequest(
                readTrial("{\"format\": \"parquet\"}", null, "id"), key));

        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getText).contains(
                "The input shown is the first " + (size - 10) + " bytes of the " + size + " the file was run over");
    }

    @Test
    void aSampleFileReplacedIsForgotten() {
        final ResourceStore uploads = mock(ResourceStore.class);
        final ResourceKey key = new ResourceKey("k-1", "orders.parquet");

        withUploads(uploads).forgetSample(key);

        verify(uploads).deleteTempFile(key);
    }

    @Test
    void aSampleFileOnAStroomWithNoUploadsIsSaidNotHeld() {
        // Headless binds no resource store: a file is never held there, and nothing is let go of
        final ShapeshifterEditorService headless = new ShapeshifterEditorService(
                () -> new StroomFunctionLibrary(Set.of()), () -> InstalledFormats.STROOM, () -> {
                    throw new IllegalStateException("no stream store here");
                }, () -> new UploadedSamples(Optional.empty(), SourceConfig::new), null);
        final ResourceKey key = new ResourceKey("k-1", "orders.parquet");

        final ShapeshifterTrace trace = headless.preview(new ShapeshifterPreviewRequest(
                readTrial("{\"format\": \"parquet\"}", null, "id"), key));
        headless.forgetSample(key);

        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getText).containsExactly(
                "The sample could not be read: the file chosen is no longer held: choose it again");
    }

    @Test
    void previewOfAProjectThatWillNotCompileIsMessagesOnly() {
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest("{\"name\": \"x\"}", "abc"));
        assertThat(trace.isCompiled()).isFalse();
        assertThat(trace.getFrames()).isEmpty();
        assertThat(trace.getMessages()).isNotEmpty();
        assertThat(trace.getInput()).isEqualTo("abc");
    }

    // Rung 6's project (fixtures/projects/progressive_len_records): a varint length and that many
    // bytes, read raw
    private static final String LEN_RECORDS = """
            {"name": "len", "version": 5,
             "source": {"buffer-size": 1000000, "ignore-errors": true, "encoding": "UTF-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "document", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "root", "encoding": "raw",
               "match": {"parts": [{"read": {"as": "varint", "label": "len"}},
                                   {"take": {"length": {"label": "len"}, "label": "name"}}]},
               "body": [{"text": "<rec/>"}]}]}
            """;

    @Test
    void previewOfAStreamRunsItsBytesAndShowsThemAByteToACharacter() {
        // "Alice", then a record of two bytes that are no text at all (design 46 §6.5). Shown as
        // UTF-8, the 0x80 continuation byte would start no character and the second record
        // would be one character long; it is three bytes, and three characters
        final byte[] bytes = {5, 'A', 'l', 'i', 'c', 'e', 2, (byte) 0x80, (byte) 0xFF};
        final ShapeshifterTrace trace = streaming(bytes, bytes.length)
                .preview(new ShapeshifterPreviewRequest(LEN_RECORDS, null, SourceLocation.builder(42L).build()));

        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getInput()).isEqualTo(new String(bytes, StandardCharsets.ISO_8859_1));
        assertThat(trace.getOutput()).isEqualTo("<rec/><rec/>");
        final ShapeshifterTrace.Frame second = trace.getFrames().get(1);
        assertThat(second.getInputOffset()).isEqualTo(6);
        assertThat(second.getInputLength()).isEqualTo(3);
        // and its name is the two bytes after the length, at 1 in the record
        final ShapeshifterTrace.Group name = trace.getGroups().stream()
                .filter(group -> group.getFrameId() == second.getId() && "name".equals(group.getName()))
                .findFirst()
                .orElseThrow();
        assertThat(name.getContentOffset()).isEqualTo(1);
        assertThat(name.getContentLength()).isEqualTo(2);
    }

    @Test
    void aBinarySampleSentBackAsItWasShownIsItsBytesAgain() {
        // The workbench seeds its sample from the trace's input and sends it back: in the
        // charset it was shown in, the engine meets the record's bytes, and the second record
        // is three bytes as it was over the stream
        final String shown = new String(new byte[]{5, 'A', 'l', 'i', 'c', 'e', 2, (byte) 0x80, (byte) 0xFF},
                StandardCharsets.ISO_8859_1);
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(LEN_RECORDS, shown, null,
                "ISO-8859-1"));

        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getInputEncoding()).isEqualTo("ISO-8859-1");
        assertThat(trace.getFrames().get(1).getInputLength()).isEqualTo(3);
    }

    @Test
    void previewOfARecordLongerThanIsShownRunsItWholeAndSaysSo() {
        // Two records, the second past the three bytes shown: both run, and the second is not traced
        final byte[] bytes = {5, 'A', 'l', 'i', 'c', 'e', 2, (byte) 0x80, (byte) 0xFF};
        final ShapeshifterTrace trace = streaming(bytes, 3)
                .preview(new ShapeshifterPreviewRequest(LEN_RECORDS, null, SourceLocation.builder(42L).build()));

        assertThat(trace.getInput()).hasSize(3);
        assertThat(trace.getOutput()).isEqualTo("<rec/><rec/>");
        assertThat(trace.getFrames()).hasSize(1);
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getText).startsWith(
                "The input shown is the first 3 bytes of the 9 the record was run over",
                "The trace shows 1 of the run's 2 matches: those in the input shown, up to 100000");
    }

    @Test
    void aFailureOnceTheRunHasBegunIsTheRunsAndNotTheSamples() {
        // The head is read to be shown; the run's own read fails. Said as "the sample could not
        // be read", an engine fault would be put down to the record.
        final byte[] bytes = {5, 'A', 'l', 'i', 'c', 'e'};
        final StreamSource failing = new StreamSource() {
            private int opened;

            @Override
            public Access access() {
                return Access.SEEKABLE;
            }

            @Override
            public long length() {
                return bytes.length;
            }

            @Override
            public InputStream open(final long position) {
                if (opened++ > 0) {
                    throw new IllegalStateException("the run failed");
                }
                return new ByteArrayInputStream(bytes);
            }
        };
        final StreamSamples samples = mock(StreamSamples.class);
        when(samples.withRecord(any(), any())).thenAnswer(call -> ((Function<SampleSource, Object>)
                call.getArgument(1)).apply(SampleSource.over(failing, 100)));
        final ShapeshifterEditorService streaming = new ShapeshifterEditorService(
                () -> new StroomFunctionLibrary(Set.of()), () -> InstalledFormats.STROOM, () -> samples,
                () -> new UploadedSamples(Optional.empty(), SourceConfig::new), null);

        assertThatThrownBy(() -> streaming.preview(new ShapeshifterPreviewRequest(LEN_RECORDS, null,
                SourceLocation.builder(42L).build()))).hasMessage("the run failed");
    }

    @Test
    void aRecordThatFailsPartWayThroughTheRunIsSaidToHaveFailedAndNotThrown() {
        // Read once in order: the head shown, then the store fails while the run reads the rest
        final InputStream failing = new InputStream() {
            private int given;

            @Override
            public int read() throws IOException {
                if (given >= 6) {
                    throw new IOException("segment unreadable");
                }
                return new byte[]{5, 'A', 'l', 'i', 'c', 'e'}[given++];
            }
        };

        final ShapeshifterTrace trace = streamingInOrder(failing, 3)
                .preview(new ShapeshifterPreviewRequest(LEN_RECORDS, null, SourceLocation.builder(42L).build()));

        assertThat(trace.isCompiled()).isTrue();
        assertThat(trace.getMessages()).anySatisfy(message -> {
            assertThat(message.getSeverity()).isEqualTo("FATAL");
            assertThat(message.getText()).startsWith("Reading the input failed").contains("segment unreadable");
        });
    }

    @Test
    void aRecordNotRunIsSaidToHoldMoreWhereItsLengthIsNotKnown() {
        final byte[] bytes = {5, 'A', 'l', 'i', 'c', 'e', 2, (byte) 0x80, (byte) 0xFF};
        final ShapeshifterPreviewRequest request = new ShapeshifterPreviewRequest("not a project", null,
                SourceLocation.builder(42L).build());

        // Read once in order and no further than was shown, its length is not known
        assertThat(streamingInOrder(new ByteArrayInputStream(bytes), 3).preview(request).getMessages())
                .extracting(ShapeshifterMessage::getText)
                .first()
                .isEqualTo("The input shown is the first 3 bytes of the record, which holds more");
        // Read in order to its end, or where the store seeks, it is
        assertThat(streamingInOrder(new ByteArrayInputStream(bytes), 20).preview(request).getMessages())
                .extracting(ShapeshifterMessage::getSeverity)
                .containsExactly("FATAL");
        assertThat(streaming(bytes, 3).preview(request).getMessages())
                .extracting(ShapeshifterMessage::getText)
                .first()
                .isEqualTo("The input shown is the first 3 bytes of the 9 the record holds");
    }

    // The service with a record store that answers every location with one record it reads once
    // in order, of which no more is shown than a number of bytes
    @SuppressWarnings("unchecked")
    private static ShapeshifterEditorService streamingInOrder(final InputStream record, final long shownUpTo) {
        final StreamSamples samples = mock(StreamSamples.class);
        when(samples.withRecord(any(), any())).thenAnswer(call -> ((Function<SampleSource, Object>)
                call.getArgument(1)).apply(SampleSource.inOrder(record, shownUpTo)));
        return new ShapeshifterEditorService(() -> new StroomFunctionLibrary(Set.of()),
                () -> InstalledFormats.STROOM, () -> samples,
                () -> new UploadedSamples(Optional.empty(), SourceConfig::new), null);
    }

    // The service with a record store that answers every location with one record, of which
    // no more is shown than a number of bytes
    @SuppressWarnings("unchecked")
    private static ShapeshifterEditorService streaming(final byte[] bytes, final long shownUpTo) {
        final StreamSamples samples = mock(StreamSamples.class);
        when(samples.withRecord(any(), any())).thenAnswer(call -> ((Function<SampleSource, Object>)
                call.getArgument(1)).apply(SampleSource.over(StreamSource.memory(bytes, 0, bytes.length), shownUpTo)));
        return new ShapeshifterEditorService(() -> new StroomFunctionLibrary(Set.of()),
                () -> InstalledFormats.STROOM, () -> samples,
                () -> new UploadedSamples(Optional.empty(), SourceConfig::new), null);
    }

    @Test
    void previewOffsetsAreCharactersNotBytes() {
        // "é" is two bytes and one character: the first row ("é" and its newline) is two
        // characters long, not three bytes, and the second row begins at character 2, not byte 3.
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(PROJECT_UTF8, "é\ncd\n"));
        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getFrames().get(1).getContentOffset()).isEqualTo(2);
        assertThat(trace.getFrames().get(1).getInputOffset()).isEqualTo(2);
        assertThat(trace.getFrames().get(0).getContentLength()).isEqualTo(2);
        assertThat(trace.getInput().substring(trace.getFrames().get(1).getContentOffset()))
                .startsWith("cd");
        assertThat(trace.getAttempts()).extracting(ShapeshifterTrace.Attempt::getContentOffset).contains(0, 2);
        // The captures are placed in their frames' content, in characters: "who" is "cd", at 0
        // in the second row; the first row's "é" is one character long.
        final ShapeshifterTrace.Capture who = trace.getCaptures().get(1);
        assertThat(who.getName()).isEqualTo("who");
        assertThat(who.getContentOffset()).isEqualTo(0);
        assertThat(who.getContentLength()).isEqualTo(2);
        assertThat(trace.getCaptures().get(0).getContentLength()).isEqualTo(1);
        // And every group of every match, bound or not, placed the same way: the first row's
        // group 0 is its two characters, its named group 1 the one "é".
        assertThat(trace.getGroups()).extracting(ShapeshifterTrace.Group::getFrameId).containsExactly(1L, 1L, 2L, 2L);
        assertThat(trace.getGroups()).extracting(ShapeshifterTrace.Group::getName)
                .containsExactly(null, "who", null, "who");
        assertThat(trace.getGroups().get(0).getContentLength()).isEqualTo(2);
        assertThat(trace.getGroups().get(1).getContentOffset()).isEqualTo(0);
        assertThat(trace.getGroups().get(1).getContentLength()).isEqualTo(1);
        for (final ShapeshifterTrace.OutputSpan span : trace.getOutputs()) {
            assertThat(trace.getOutput().substring((int) span.getOffset(), (int) (span.getOffset() + span.getLength())))
                    .isNotEmpty();
        }
    }

    @Test
    void previewMessagesNameTheirFrameAndAreSaidOnce() {
        // "12" matches no row, so the document complains once, at the root frame; the compile's
        // warnings (none here) would come first and not twice.
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(PROJECT, "ab\n12\n"));
        assertThat(trace.isCompiled()).isTrue();
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getFrameId).containsExactly(0L);
        assertThat(trace.getMessages().get(0).getText()).contains("failed to match all");
        assertThat(trace.getMessages().get(0).getSeverity()).isEqualTo("ERROR");
    }

    private static final String PROJECT_UTF8 = PROJECT.replace("[a-z]+", "[^\\\\n]+");

    // The same, its source declared windows-1252
    private static final String PROJECT_1252 = PROJECT_UTF8.replace("\"version\": 5,",
            "\"version\": 5, \"source\": {\"encoding\": \"windows-1252\"},");

    @Test
    void aPastedSampleIsWrittenAsTheProjectDeclares() {
        // Design 59 Q5: pasted text was written as UTF-8 whatever the project declared, so a
        // windows-1252 project read "é" as the two characters of its UTF-8 bytes
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(PROJECT_1252, "é\ncd\n"));

        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getMessages()).isEmpty();
        assertThat(trace.getInput()).isEqualTo("é\ncd\n");
        assertThat(trace.getCaptures()).extracting(ShapeshifterTrace.Capture::getValue).containsExactly("é", "cd");
        assertThat(trace.getInputEncoding()).isEqualTo("windows-1252");
    }

    @Test
    void aPastedSampleInAUtf16ProjectIsMarkedWhereItsMatchesAre() {
        // Design 59 Q5: pasted text is now tried as UTF-16 bytes, which the engine transcodes to
        // UTF-8 before it matches, so its offsets are into the transcoded text
        final String project = PROJECT_UTF8.replace("\"version\": 5,",
                "\"version\": 5, \"source\": {\"encoding\": \"utf-16le\"},");

        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(project, "é\ncd\n"));

        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getInput()).isEqualTo("é\ncd\n");
        assertThat(trace.getCaptures()).extracting(ShapeshifterTrace.Capture::getValue).containsExactly("é", "cd");
        assertThat(trace.getFrames()).extracting(ShapeshifterTrace.Frame::getInputOffset,
                ShapeshifterTrace.Frame::getInputLength).containsExactly(tuple(0L, 2), tuple(2L, 3));
        // Named as it came in, so text sent back from it is written as these bytes
        assertThat(trace.getInputEncoding()).isEqualTo("UTF-16LE");
    }

    @Test
    void aPastedSampleInAMultiByteProjectIsShownAsItIs() {
        // Shown as the project's encoding where the preview could not count it, a CJK source was
        // a byte to a character
        final String project = PROJECT_UTF8.replace("\"version\": 5,",
                "\"version\": 5, \"source\": {\"encoding\": \"shift_jis\"},");

        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(project, "日本\ncd\n"));

        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getInput()).isEqualTo("日本\ncd\n");
        assertThat(trace.getCaptures()).extracting(ShapeshifterTrace.Capture::getValue).containsExactly("日本", "cd");
        assertThat(trace.getFrames()).extracting(ShapeshifterTrace.Frame::getInputOffset,
                ShapeshifterTrace.Frame::getInputLength).containsExactly(tuple(0L, 3), tuple(3L, 3));
    }

    @Test
    void aPastedSampleTheProjectsEncodingCannotWriteIsSaidAndTriedAsUtf8() {
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(PROJECT_1252, "中\n"));

        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getText)
                .startsWith("The sample cannot be written in windows-1252, so it is tried as UTF-8");
    }

    // A service whose sample files are held by the store given
    private static ShapeshifterEditorService withUploads(final ResourceStore uploads) {
        return new ShapeshifterEditorService(() -> new StroomFunctionLibrary(Set.of()),
                () -> InstalledFormats.STROOM, () -> {
            throw new IllegalStateException("no stream store here");
        }, () -> new UploadedSamples(Optional.of(() -> uploads), SourceConfig::new), null);
    }

    // A format of options of every kind and no route, as none of Stroom's own yet has
    private static final class Delimited implements RecordFormat {

        @Override
        public String name() {
            return "delimited";
        }

        @Override
        public StreamSource.Access access() {
            return StreamSource.Access.FORWARD;
        }

        @Override
        public boolean takesRoute() {
            return false;
        }

        @Override
        public List<FormatOption> options() {
            return List.of(
                    new FormatOption("separator", FormatOption.Type.TEXT, "What divides one field from the next."),
                    new FormatOption("skip", FormatOption.Type.INTEGER, "How many lines to pass over first."),
                    new FormatOption("header", FormatOption.Type.BOOLEAN, "Whether the first line names them."));
        }

        @Override
        public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
            throw new UnsupportedOperationException("only told, never read");
        }
    }
}
