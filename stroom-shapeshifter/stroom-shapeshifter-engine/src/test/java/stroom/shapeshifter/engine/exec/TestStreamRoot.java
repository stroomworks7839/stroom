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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.report.TraceRecorder;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The input as a stream the configuration reaches (design 50 §15, step 2b): a document template
/// that captures its group 0, or whose apply-templates reads a format, is a stream root (Q-P8). The
/// input is held whole, up to the native limit, its bytes as stored (Q-P9), and the document's body
/// runs once over it, its apply-templates dispatches like any other template's.
class TestStreamRoot {

    // The document, with its declarations, captures and body as a test says
    private static final String PROJECT = """
            {"name": "stream_root", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "ENCODING"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               DOCUMENT},
              TEMPLATES
             ]}
            """;

    // A document that holds the input as `file` and says how long it is
    private static final String SIZE = """
            "declarations": [{"name": "file", "type": "bytes"}],
            "captures": [{"name": "file", "select": {"group": 0}}],
            "body": [{"value-of": {"parts": [{"text": "size "}, {"size": {"of": "file"}}]}}]""";

    // A record template writing each item's `v`
    private static final String ITEM = """
            {"id": "00000000-0000-0000-0000-000000000002", "name": "item", "mode": "items",
             "match": {"path": "items[*]"},
             "body": [{"value-of": {"parts": [{"capture": {"label": "v"}}, {"text": ";"}]}}]}""";

    @Test
    void aCallOnTheInputInTheDocumentReadsTheInput() {
        final String document = """
                "body": [{"text": "["}, {"call": {"function": "json",
                                                  "select": [{"parts": [{"capture": {"group": 0}}]}],
                                                  "name": "events"}},
                                        {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                  "mode": "items"}}, {"text": "]"}]""";

        final Outcome outcome = run(project("utf-8", document, ITEM),
                utf8("{\"items\": [{\"v\": \"1\"}, {\"v\": \"2\"}]}"));

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("[1;2;]");
    }

    @Test
    void aReadNestedInTheDocumentsBodyMakesAStreamRootToo() {
        final String document = """
                "body": [{"element": {"name": "items", "body": [
                  {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                            "name": "events"}},
                  {"apply-templates": {
                  "select": {"parts": [{"capture": {"var_id": "events"}}]},
                  "mode": "items"}}]}}]""";

        final Outcome outcome = run(project("utf-8", document, ITEM), utf8("{\"items\": [{\"v\": \"1\"}]}"));

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("<items>1;</items>\n");
    }

    // A document reading its input's records, ITEM writing each
    private static final String READ_ITEMS = """
            "body": [{"call": {"function": "FORMAT", "select": [{"parts": [{"capture": {"group": 0}}]}],
                               "name": "events"}},
                     {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
              "mode": "items"}}]""";

    @Test
    void aTextFormatReadsTheInputInASingleByteEncodingDecoded() {
        // The stream is the bytes as stored, and says they are windows-1252, which the reader decodes
        final byte[] input = "{\"items\": [{\"v\": \"café\"}, {\"v\": \"€1\"}]}"
                .getBytes(Charset.forName("windows-1252"));

        final Outcome outcome = run(project("windows-1252", READ_ITEMS.replace("FORMAT", "json"), ITEM), input);

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("café;€1;");
    }

    @Test
    void aTextFormatReadsTheInputInUtf16Decoded() {
        // Every apply-templates reads and nothing is captured, so no byte mode is handed UTF-16
        final byte[] input = "{\"items\": [{\"v\": \"café\"}]}".getBytes(StandardCharsets.UTF_16LE);

        final Outcome outcome = run(project("utf-16le", READ_ITEMS.replace("FORMAT", "json"), ITEM), input);

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("café;");
    }

    @Test
    void aRecordReadFromTheInputIsPlacedWhereItLiesUnlessItWasDecoded() {
        final String input = "{\"items\": [{\"v\": \"1\"}, {\"v\": \"2\"}]}";

        final List<Long> utf8 = placed(project("utf-8", READ_ITEMS.replace("FORMAT", "json"), ITEM),
                input.getBytes(StandardCharsets.UTF_8));
        final List<Long> latin = placed(project("windows-1252", READ_ITEMS.replace("FORMAT", "json"), ITEM),
                input.getBytes(StandardCharsets.ISO_8859_1));

        // Read where it lies, where the document captures it too and so seeks (design 51 M1)
        final List<Long> sought = placed(project("utf-8", """
                "declarations": [{"name": "file", "type": "bytes"}],
                "captures": [{"name": "file", "select": {"group": 0}}],
                """ + READ_ITEMS.replace("FORMAT", "json"), ITEM), input.getBytes(StandardCharsets.UTF_8));

        assertThat(utf8).containsExactly((long) input.indexOf("{\"v\": \"1"), (long) input.indexOf("{\"v\": \"2"));
        assertThat(sought).isEqualTo(utf8);
        // Counted in what was decoded, the places would be wrong as soon as a character were two bytes
        assertThat(latin).containsExactly(Instrument.UNLOCATABLE, Instrument.UNLOCATABLE);
    }

    @Test
    void aStreamRootThatReadsABinaryFormatIsHandedItsBytesAsStored() {
        final String nested = """
                "body": [{"element": {"name": "rows", "body": [
                  {"call": {"function": "binary_json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                            "name": "events"}},
                  {"apply-templates": {
                  "select": {"parts": [{"capture": {"var_id": "events"}}]},
                  "mode": "items"}}]}}]""";

        assertThat(compile(project("utf-8", nested, ITEM)).readsBytes()).isTrue();
        assertThat(compile(project("utf-8", READ_ITEMS.replace("FORMAT", "json"), ITEM)).readsBytes()).isFalse();
    }

    @Test
    void aBinaryReadAnywhereInTheProjectIsSeen() {
        // A byte root whose document hands the input to a byte template, which reads it as a binary
        // format: no stream root, and binary all the same (design 50 Q-S5)
        final String document = """
                "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "file"}}]""";
        final String file = """
                {"id": "00000000-0000-0000-0000-000000000003", "name": "file", "mode": "file", "match": "all",
                 "body": [{"call": {"function": "FORMAT", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                    "name": "events"}},
                          {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                   "mode": "items"}}]}""";

        final CompiledProject binary = compile(project("utf-8", document,
                ITEM + ",\n" + file.replace("FORMAT", "binary_json")));
        final CompiledProject text = compile(project("utf-8", document, ITEM + ",\n" + file.replace("FORMAT", "json")));

        assertThat(binary.rootPlan().stream()).isNull();
        assertThat(binary.readsBytes()).isTrue();
        assertThat(text.readsBytes()).isFalse();
        // Captured into a stream first, the bytes read are still the input's
        final String captured = file.replace("FORMAT", "binary_json")
                .replace("\"match\": \"all\",", "\"match\": \"all\", \"declarations\": [{\"name\": "
                         + "\"payload\", \"type\": \"bytes\"}], \"captures\": [{\"name\": \"payload\", "
                         + "\"select\": {\"group\": 0}}],")
                .replace("\"select\": [{\"parts\": [{\"capture\": {\"group\": 0}}]}]",
                        "\"select\": [{\"parts\": [{\"capture\": {\"var_id\": \"payload\"}}]}]");
        assertThat(captured).contains("\"var_id\": \"payload\"");
        assertThat(compile(project("utf-8", document, ITEM + ",\n" + captured)).readsBytes()).isTrue();
    }

    @Test
    void aBinaryReadTheRootNeverReachesIsSeenToo() {
        // Q-S5 is conservative: a mode nothing dispatches into, and a project with no document
        final String unreached = """
                {"id": "00000000-0000-0000-0000-000000000003", "name": "file", "mode": "nowhere", "match": "all",
                 "body": [{"call": {"function": "binary_json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                    "name": "events"}},
                          {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                   "mode": "items"}}]}""";
        final String noDocument = """
                {"name": "no_document", "version": 5,
                 "source": {"buffer_size": 64, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000003", "name": "file", "match": "all",
                   "body": [{"call": {"function": "binary_json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                      "name": "events"}},
                            {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                     "mode": "items"}}]},
                  ITEM]}
                """.replace("ITEM", ITEM);

        assertThat(compile(project("utf-8", READ_ITEMS.replace("FORMAT", "json"), ITEM + ",\n" + unreached))
                .readsBytes()).isTrue();
        assertThat(compile(noDocument).rootPlan().stream()).isNull();
        assertThat(compile(noDocument).readsBytes()).isTrue();
    }

    @Test
    void aBinaryReadOfWhatATemplateMadeIsNotTheInputsBytes() {
        // A payload decoded from the input's text, and a record's field, are values made, not the
        // input as stored: the feed is text all the same (3f's review)
        final String decoded = """
                "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]""";
        final String line = """
                {"id": "00000000-0000-0000-0000-000000000003", "name": "line", "mode": "line",
                 "match": {"regex": {"pattern": "([A-Za-z0-9+/=]+)\\n"}},
                 "declarations": [{"name": "decoded", "type": "scalar"}],
                 "body": [{"decode": {"select": [{"parts": [{"capture": {"group": 1}}]}],
                    "codec": "base64", "name": "decoded"}},
                  {"call": {"function": "binary_json",
                            "select": [{"parts": [{"capture": {"var_id": "decoded", "group": 0}}]}],
                            "name": "events"}},
                  {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                   "mode": "items"}}]}""";
        final String field = """
                {"id": "00000000-0000-0000-0000-000000000004", "name": "item", "mode": "items",
                 "match": {"path": "items[*]"},
                 "body": [{"call": {"function": "binary_json", "select": [{"parts": [{"capture": {"label": "v"}}]}],
                                    "name": "events"}},
                          {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                   "mode": "inner"}}]},
                {"id": "00000000-0000-0000-0000-000000000005", "name": "inner", "mode": "inner",
                 "match": {"path": "items[*]"}, "body": []}""";

        assertThat(compile(project("utf-8", decoded, line + ",\n" + ITEM.replace("\"items\"", "\"unused\"")
                .replace("\"item\"", "\"unused_item\"") + ",\n" + field)).readsBytes()).isFalse();
    }

    @Test
    void aByteTemplateReadingTheInputAsBinaryIsRefusedOverASourceThatIsDecodedFirst() {
        final String document = """
                "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "file"}}]""";
        final String file = """
                {"id": "00000000-0000-0000-0000-000000000003", "name": "file", "mode": "file", "match": "all",
                 "body": [{"call": {"function": "binary_json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                    "name": "events"}},
                          {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                   "mode": "items"}}]}""";

        assertThatThrownBy(() -> compile(project("utf-16le", document, ITEM + ",\n" + file)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'file' reads binary_json, a binary format, from the input's bytes, but the "
                            + "source is utf-16le, which is decoded to UTF-8 before it is read: it would be handed "
                            + "the decoding, not the bytes as stored");
        // The document reading it itself is handed the bytes as stored
        assertThat(compile(project("utf-16le", READ_ITEMS.replace("FORMAT", "binary_json"), ITEM)).readsBytes())
                .isTrue();
    }

    @Test
    void aBinaryReadDoesNotExemptAByteModeBesideItFromTheEncodingRefusal() {
        final String both = """
                "body": [{"call": {"function": "binary_json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                   "name": "events"}},
                         {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                  "mode": "items"}},
                 {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]""";
        final String lines = """
                {"id": "00000000-0000-0000-0000-000000000003", "name": "line", "mode": "lines",
                 "match": {"regex": {"pattern": "(.*)\\n"}}, "body": []}""";

        assertThatThrownBy(() -> compile(project("utf-16le", both, ITEM + ",\n" + lines)))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'source' reads its input as a stream, its bytes as stored, but the "
                                        + "source is utf-16le");
    }

    @Test
    void theInputIsHeldAsStoredItsByteOrderMarkIncluded() {
        // Three bytes of mark and three of text: the mark is the configuration's to say, not skipped
        final Outcome outcome = run(project("utf-8", SIZE, ""), utf8("\uFEFFabc"));

        // Captured, it is read where it lies (design 51 M1)
        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("size 6");
    }

    @Test
    void aStreamRootIsRefusedOverASourceThatIsDecodedFirst() {
        // Its byte modes would be compiled for the UTF-8 the source is decoded to, and handed the
        // UTF-16 bytes as stored
        assertThatThrownBy(() -> compile(project("utf-16le", SIZE, "")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' reads its input as a stream, its bytes as stored, but the source is "
                            + "utf-16le, which is decoded to UTF-8 before it is read, and every byte mode compiled "
                            + "for that: a document that hands its input to a byte mode reads it decoded");
    }

    @Test
    void eachApplyInAStreamRootIsGatedByItsOwnIgnoreErrors() {
        // The first read ignores errors and the second does not: the second's unreadable record
        // ends the run, as it would were it alone
        final String document = """
                "body": [{"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                   "name": "items_events"}},
                         {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "items_events"}}]},
                  "ignore_errors": true, "mode": "items"}},
                 {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                           "name": "items_events2"}},
                 {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "items_events2"}}]},
                  "mode": "items"}}]""";

        final Outcome outcome = run(project("utf-8", document, ITEM), utf8("{\"v\": "));

        // Read twice, it is read where it lies (design 51 M1)
        assertThat(outcome.messages()).extracting(Message::severity)
                .containsExactly(Severity.ERROR, Severity.FATAL);
    }

    @Test
    void aStreamRootHandsItsInputToAModeOfRecordsOnlyAsAReadersEvents() {
        final String document = """
                "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "items"}}]""";

        assertThatThrownBy(() -> compile(project("utf-8", document, ITEM).replace("\"body\": [{\"apply",
                        "\"declarations\": [{\"name\": \"file\", \"type\": \"bytes\"}], \"captures\": [{\"name\": "
                        + "\"file\", \"select\": {\"group\": 0}}], \"body\": [{\"apply")))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'source' reads capture group 0, the input's bytes, to hand to "
                                        + "mode 'items', which reads records: call a format on the bytes and "
                                        + "dispatch its events");
    }

    @Test
    void aTemplateAStreamRootCallsReadsNoGroupButTheInput() {
        final String document = """
                "declarations": [{"name": "file", "type": "bytes"}],
                "captures": [{"name": "file", "select": {"group": 0}}],
                "body": [{"call-template": {"name": "header"}}]""";
        final String header = """
                {"id": "00000000-0000-0000-0000-000000000003", "name": "header",
                 "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}""";

        assertThatThrownBy(() -> compile(project("utf-8", document, header)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' calls 'header', which reads capture group 1: a call from the document "
                            + "template's body runs over its match, which is the input, its group 0, and holds "
                            + "nothing else, so the reference would be empty forever.");
    }

    @Test
    void aStreamRootCapturesItsInputOnlyIntoAStreamWhoeverDeclaresIt() {
        final String document = """
                "captures": [{"name": "file", "select": {"group": 0}}],
                "body": []""";
        final String other = """
                {"id": "00000000-0000-0000-0000-000000000003", "name": "other",
                 "declarations": [{"name": "file", "type": "scalar"}], "body": []}""";

        assertThatThrownBy(() -> compile(project("utf-8", document, other)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' captures group 0 into scalar 'file': the document's group 0 is the "
                            + "input, which is captured into bytes, read where it lies");
    }

    @Test
    void anEmptyInputIsAnEmptyStreamAndTheBodyRunsOnce() {
        final Outcome outcome = run(project("utf-8", SIZE, ""), new byte[0]);

        // Captured, it is read where it lies (design 51 M1)
        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("size 0");
    }

    /// A document that captures its input seeks in it: handed it read once in order, it is refused
    /// before the run reads it, its prologue unwritten (design 51 step 1c).
    @Test
    void aStreamRootThatSeeksIsRefusedAnInputReadOnceInOrder() {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        final List<Message> messages = Run.stream(compile(project("utf-8", SIZE, "")),
                new ByteArrayInputStream("0123456789".getBytes(StandardCharsets.US_ASCII)), new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, Services.NONE);

        assertThat(output.toString(StandardCharsets.UTF_8)).isEmpty();
        assertThat(messages).extracting(Message::toString).containsExactly(
                "Fatal\tTemplate 'source' does more with its input than read it once, and its input is read once "
                + "in order: it must be handed a source that seeks, and is not run");
    }

    @Test
    void aStreamRootCapturesItsInputOnlyIntoAStream() {
        final String document = """
                "declarations": [{"name": "file", "type": "scalar"}],
                "captures": [{"name": "file", "select": {"group": 0}}],
                "body": []""";

        assertThatThrownBy(() -> compile(project("utf-8", document, "")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' captures group 0 into scalar 'file': the document's group 0 is the "
                            + "input, which is captured into bytes, read where it lies");
    }

    @Test
    void aStreamRootsBodyReadsNoGroupButTheInput() {
        final String document = """
                "declarations": [{"name": "file", "type": "bytes"}],
                "captures": [{"name": "file", "select": {"group": 0}}],
                "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]""";

        assertThatThrownBy(() -> compile(project("utf-8", document, "")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' reads capture group 1, but the document template's match is the "
                            + "input, its group 0, and holds nothing else: the reference would be empty forever.");
    }

    @Test
    void aByteRootsBodyStillReadsNoMatch() {
        // No capture of group 0 and no read: the apply-templates is the loop, and E37 stands
        final String document = """
                "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}},
                 {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]""";

        assertThatThrownBy(() -> compile(project("utf-8", document, "")))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'source' reads capture group 0 in its body, but the document "
                                        + "template has no match");
    }

    // A byte mode writing each letter it is handed
    private static final String LETTER = """
            {"id": "00000000-0000-0000-0000-000000000003", "name": "letter", "mode": "letters",
             "match": {"regex": {"pattern": "[a-z]"}},
             "body": [{"value-of": {"parts": [{"capture": {"group": 0}}, {"text": ";"}]}}]}""";

    // A document handing its input, held as `file`, to the letters by DISPATCH
    private static final String LETTERS_OF_FILE = """
            "declarations": [{"name": "file", "type": "bytes"}],
            "captures": [{"name": "file", "select": {"group": 0}}],
            "body": [{"element": {"name": "letters", "body": [
              {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "file"}}]},
                                   "mode": "letters", "dispatch": "DISPATCH"}}]}}]""";

    @Test
    void aStreamRootHandsItsInputToAByteModeStrictLaxOrLexer() {
        for (final String dispatch : List.of("strict", "lax", "lexer")) {
            final Outcome outcome = run(project("utf-8", LETTERS_OF_FILE.replace("DISPATCH", dispatch), LETTER),
                    utf8("abc"));

            assertThat(outcome.messages()).as(dispatch).isEmpty();
            assertThat(outcome.output()).as(dispatch).isEqualTo("<letters>a;b;c;</letters>\n");
        }
    }

    @Test
    void aStreamRootRefusesAnyOrClassifyOverItsInputHeldAsAVariable() {
        // The input is read a buffer at a time, as at a root that is no stream root: a run whole
        // ran it, and a run streamed was refused it
        for (final String dispatch : List.of("any", "classify")) {
            assertThatThrownBy(() -> compile(project("utf-8", LETTERS_OF_FILE.replace("DISPATCH", dispatch),
                    LETTER)))
                    .as(dispatch)
                    .isInstanceOf(ConfigException.class)
                    .hasMessage(refusal("source", dispatch + ","));
        }
    }

    @Test
    void aStreamRootRefusesTheSourcesDispatchOverItsGroupZero() {
        final String document = """
                "captures": [{"name": "file", "select": {"group": 0}}],
                "declarations": [{"name": "file", "type": "bytes"}],
                "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                              "mode": "letters"}}]""";

        for (final String dispatch : List.of("any", "classify")) {
            assertThatThrownBy(() -> compile(project("utf-8", document, LETTER)
                    .replace("\"encoding\": \"utf-8\"", "\"encoding\": \"utf-8\", \"dispatch\": \"" + dispatch
                                                       + "\"")))
                    .as(dispatch)
                    .isInstanceOf(ConfigException.class)
                    .hasMessage(refusal("source", dispatch + ", the source's dispatch,"));
        }
    }

    @Test
    void aStreamRootRefusesAnyOverASliceOfItsInput() {
        final String document = LETTERS_OF_FILE.replace("DISPATCH", "any").replace(
                "{\"capture\": {\"var_id\": \"file\"}}", "{\"slice\": {\"of\": \"file\", \"from\": 1}}");

        assertThatThrownBy(() -> compile(project("utf-8", document, LETTER)))
                .isInstanceOf(ConfigException.class)
                .hasMessage(refusal("source", "any,"));
    }

    @Test
    void aStreamRootRefusesAnyOverItsInputCapturedAgainBySelect() {
        final String document = LETTERS_OF_FILE.replace("DISPATCH", "any")
                .replace("{\"capture\": {\"var_id\": \"file\"}}", "{\"capture\": {\"var_id\": \"copy\"}}")
                .replace("[{\"name\": \"file\", \"type\": \"bytes\"}]",
                        "[{\"name\": \"file\", \"type\": \"bytes\"}, {\"name\": \"copy\", \"type\": \"bytes\"}]")
                .replace("[{\"name\": \"file\", \"select\": {\"group\": 0}}]",
                        "[{\"name\": \"file\", \"select\": {\"group\": 0}}, {\"name\": \"copy\", \"select\": "
                        + "{\"select\": {\"parts\": [{\"capture\": {\"var_id\": \"file\"}}]}}}]");
        assertThat(document).contains("\"var_id\": \"copy\"}}]}");

        assertThatThrownBy(() -> compile(project("utf-8", document, LETTER)))
                .isInstanceOf(ConfigException.class)
                .hasMessage(refusal("source", "any,"));
    }

    @Test
    void aStreamRootRefusesAnyInATemplateItCalls() {
        // The called template runs over the document's match, its group 0 the input, and reads
        // the document's names as any template does
        final String document = """
                "declarations": [{"name": "file", "type": "bytes"}],
                "captures": [{"name": "file", "select": {"group": 0}}],
                "body": [{"call-template": {"name": "helper"}}]""";
        for (final String select : List.of("{\"group\": 0}", "{\"var_id\": \"file\"}")) {
            final String helper = """
                    {"id": "00000000-0000-0000-0000-000000000004", "name": "helper",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": SELECT}]},
                                                   "mode": "letters", "dispatch": "classify"}}]}"""
                    .replace("SELECT", select);

            assertThatThrownBy(() -> compile(project("utf-8", document, LETTER + ",\n" + helper)))
                    .as(select)
                    .isInstanceOf(ConfigException.class)
                    .hasMessage(refusal("helper", "classify,"));
        }
    }

    @Test
    void aStreamRootRefusesAnyOverItsInputHandedOnAsAParameter() {
        // By a call: an apply-templates hands bytes to no parameter, which the compile refuses
        final String byCall = """
                "declarations": [{"name": "file", "type": "bytes"}],
                "captures": [{"name": "file", "select": {"group": 0}}],
                "body": [{"call-template": {"name": "helper", "with-param": [
                  ["p", {"parts": [{"capture": {"var_id": "file"}}]}]]}}]""";
        final String helper = """
                {"id": "00000000-0000-0000-0000-000000000004", "name": "helper", "param": [{"name": "p"}],
                 "body": [{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "p"}}]},
                                               "mode": "letters", "dispatch": "any"}}]}""";
        assertThatThrownBy(() -> compile(project("utf-8", byCall, LETTER + ",\n" + helper)))
                .isInstanceOf(ConfigException.class)
                .hasMessage(refusal("helper", "any,"));
    }

    @Test
    void aStreamRootDispatchesItsInputByAnyOnceHeld() {
        // Held by bytes, it is in memory and read whole, streamed or not
        final String document = LETTERS_OF_FILE.replace("DISPATCH", "any").replace(
                "{\"capture\": {\"var_id\": \"file\"}}",
                "{\"bytes\": {\"of\": \"file\", \"limit\": 1000}}");

        final Outcome outcome = run(project("utf-8", document, LETTER), utf8("abc"));

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("<letters>a;b;c;</letters>\n");
    }

    // The refusal of the input dispatched whole by a template, its dispatch said as given
    private static String refusal(final String template, final String dispatch) {
        final String name = dispatch.substring(0, dispatch.indexOf(','));
        return "Template '" + template + "' dispatches the input with " + dispatch + " which works over its content "
               + "whole, but the input is read a buffer at a time and has no whole to give it. Dispatch it strict, "
               + "lax or lexer into its records and say " + name + " where a record's content is dispatched, or "
               + "hold it with bytes and a limit.";
    }

    @Test
    void aStreamRootsReadersEventsAreStillDispatchedByTheSourcesClassify() {
        // Not the input's bytes: records, held one at a time, which classify takes as it takes any
        final String project = project("utf-8", READ_ITEMS.replace("FORMAT", "json"), ITEM)
                .replace("\"encoding\": \"utf-8\"", "\"encoding\": \"utf-8\", \"dispatch\": \"classify\"");

        final Outcome outcome = run(project, utf8("{\"items\": [{\"v\": \"1\"}, {\"v\": \"2\"}]}"));

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("1;2;");
    }

    private static String project(final String encoding, final String document, final String templates) {
        return PROJECT.replace("ENCODING", encoding).replace("DOCUMENT", document)
                .replace(",\n  TEMPLATES", templates.isEmpty() ? "" : ",\n  " + templates)
                .replace("TEMPLATES", templates);
    }

    private static CompiledProject compile(final String project) {
        return Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY,
                FormatRegistry.builder().register(new JsonFormat()).register(new BinaryJson()).build());
    }

    // Where each frame of a watched run says its match lies in the input, handed over as a caller
    // hands it
    private static List<Long> placed(final String project, final byte[] input) {
        final TraceRecorder recorder = new TraceRecorder();
        final CompiledProject compiled = compile(project);
        Run.stream(compiled, handed(compiled, input), new XmlByteSink(new ByteArrayOutputStream()), recorder,
                RunMode.NORMAL, Services.NONE);
        return recorder.frames().stream().map(TraceRecorder.Frame::inputOffset).toList();
    }

    // The input as a pipeline's parser hands it: read once in order, unless the project seeks in it,
    // when it is in a source that seeks, as Stroom's copy is (design 51 M1)
    private static StreamSource handed(final CompiledProject compiled, final byte[] input) {
        return compiled.seeks().isPresent()
                ? StreamSource.memory(input, 0, input.length)
                : StreamSource.forward(new ByteArrayInputStream(input));
    }

    private static byte[] utf8(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    // A run over the input, handed over as a caller hands it
    private static Outcome run(final String project, final byte[] input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final CompiledProject compiled = compile(project);
        final List<Message> messages = Run.stream(compiled, handed(compiled, input), new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, Services.NONE);
        return new Outcome(output.toString(StandardCharsets.UTF_8), messages);
    }

    private record Outcome(String output, List<Message> messages) {

    }

    // JSON, said to be binary, for a test of what the engine does with a binary format
    private record BinaryJson() implements RecordFormat {

        private static final JsonFormat JSON = new JsonFormat();

        @Override
        public String name() {
            return "binary_json";
        }

        @Override
        public boolean binary() {
            return true;
        }

        @Override
        public StreamSource.Access access() {
            return JSON.access();
        }

        @Override
        public boolean takesRoute() {
            return JSON.takesRoute();
        }

        @Override
        public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
            return JSON.reader(picks, options);
        }
    }
}
