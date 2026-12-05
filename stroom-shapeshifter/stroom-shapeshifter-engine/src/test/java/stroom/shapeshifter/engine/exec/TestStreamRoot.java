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
import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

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
            "declarations": [{"name": "file", "type": "stream"}],
            "captures": [{"name": "file", "select": {"group": 0}}],
            "body": [{"value-of": {"parts": [{"text": "size "}, {"size": {"of": "file"}}]}}]""";

    // A record template writing each item's `v`
    private static final String ITEM = """
            {"id": "00000000-0000-0000-0000-000000000002", "name": "item", "mode": "items",
             "match": {"record": {"fields": ["v"]}},
             "body": [{"value-of": {"parts": [{"capture": {"label": "v"}}, {"text": ";"}]}}]}""";

    @Test
    void aReadOnTheDocumentsDispatchReadsTheInput() {
        final String document = """
                "body": [{"text": "["}, {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                  "read": {"format": "json", "route": "items[*]"}, "mode": "items"}}, {"text": "]"}]""";

        final Outcome outcome = run(project("utf-8", document, ITEM),
                utf8("{\"items\": [{\"v\": \"1\"}, {\"v\": \"2\"}]}"));

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("[1;2;]");
    }

    @Test
    void aReadNestedInTheDocumentsBodyMakesAStreamRootToo() {
        final String document = """
                "body": [{"element": {"name": "items", "body": [{"apply-templates": {
                  "select": {"parts": [{"capture": {"group": 0}}]},
                  "read": {"format": "json", "route": "items[*]"}, "mode": "items"}}]}}]""";

        final Outcome outcome = run(project("utf-8", document, ITEM), utf8("{\"items\": [{\"v\": \"1\"}]}"));

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("<items>1;</items>\n");
    }

    @Test
    void theInputIsHeldAsStoredItsByteOrderMarkIncluded() {
        // Three bytes of mark and three of text: the mark is the configuration's to say, not skipped
        final Outcome outcome = run(project("utf-8", SIZE, ""), utf8("\uFEFFabc"));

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
                "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                  "read": {"format": "json"}, "ignore_errors": true, "mode": "items"}},
                 {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                  "read": {"format": "json"}, "mode": "items"}}]""";

        final Outcome outcome = run(project("utf-8", document, ITEM), utf8("{\"v\": "));

        assertThat(outcome.messages()).extracting(Message::severity)
                .containsExactly(Severity.ERROR, Severity.FATAL);
    }

    @Test
    void aStreamRootHandsItsInputToAModeOfRecordsOnlyWithARead() {
        final String document = """
                "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "items"}}]""";

        assertThatThrownBy(() -> compile(project("utf-8", document, ITEM).replace("\"body\": [{\"apply",
                        "\"declarations\": [{\"name\": \"file\", \"type\": \"stream\"}], \"captures\": [{\"name\": "
                        + "\"file\", \"select\": {\"group\": 0}}], \"body\": [{\"apply")))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'source' reads capture group 0, the input as a stream, to hand to "
                                        + "mode 'items', which reads records or a format, with no read on the "
                                        + "dispatch to read a stream");
    }

    @Test
    void aTemplateAStreamRootCallsReadsNoGroupButTheInput() {
        final String document = """
                "declarations": [{"name": "file", "type": "stream"}],
                "captures": [{"name": "file", "select": {"group": 0}}],
                "body": [{"call-template": {"name": "header"}}]""";
        final String header = """
                {"id": "00000000-0000-0000-0000-000000000003", "name": "header", "match": "named",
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
                {"id": "00000000-0000-0000-0000-000000000003", "name": "other", "match": "named",
                 "declarations": [{"name": "file", "type": "scalar"}], "body": []}""";

        assertThatThrownBy(() -> compile(project("utf-8", document, other)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' captures group 0 into scalar 'file': the document's group 0 is the "
                            + "input, which is captured into a stream, read where it lies");
    }

    @Test
    void anEmptyInputIsAnEmptyStreamAndTheBodyRunsOnce() {
        final Outcome outcome = run(project("utf-8", SIZE, ""), new byte[0]);

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("size 0");
    }

    @Test
    void anInputLargerThanTheLimitEndsTheRun() {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        final List<Message> messages = Run.stream(compile(project("utf-8", SIZE, "")),
                new ByteArrayInputStream("0123456789".getBytes(StandardCharsets.US_ASCII)), new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, Services.NONE, 4);

        assertThat(output.toString(StandardCharsets.UTF_8)).isEmpty();
        assertThat(messages).extracting(Message::toString).containsExactly(
                "Fatal\tThe input is larger than the 4 bytes a document template that reads its input as a stream "
                + "can hold: until the input is a stream read in order (design 50 phase 3), it is held whole. A "
                + "document template that neither captures its group 0 nor reads on its apply-templates streams "
                + "its input, whatever its size, through the byte mode it hands it to.");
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
                            + "input, which is captured into a stream, read where it lies");
    }

    @Test
    void aStreamRootsBodyReadsNoGroupButTheInput() {
        final String document = """
                "declarations": [{"name": "file", "type": "stream"}],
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

    private static String project(final String encoding, final String document, final String templates) {
        return PROJECT.replace("ENCODING", encoding).replace("DOCUMENT", document)
                .replace(",\n  TEMPLATES", templates.isEmpty() ? "" : ",\n  " + templates)
                .replace("TEMPLATES", templates);
    }

    private static CompiledProject compile(final String project) {
        return Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY,
                FormatRegistry.builder().register(new JsonFormat()).build());
    }

    private static byte[] utf8(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static Outcome run(final String project, final byte[] input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Run.stream(compile(project), new ByteArrayInputStream(input),
                new XmlByteSink(output), Instrument.NONE, RunMode.NORMAL, Services.NONE);
        return new Outcome(output.toString(StandardCharsets.UTF_8), messages);
    }

    private record Outcome(String output, List<Message> messages) {

    }
}
