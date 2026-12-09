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

package stroom.shapeshifter.engine.compile;

import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.exec.Run;
import stroom.shapeshifter.engine.fixture.FakeFormat;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.WholeNode;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/// What a reader is told to build of each record, and which nodes are built whole and why (design
/// 51 M15, step 3f): the paths the templates read, as the compiler sees them in their bodies,
/// captures and guards, and in the templates of the modes they dispatch nodes into.
class TestProjections {

    @Test
    void aGetOfAConstantKeyReadsItsPathAlone() {
        final Compiled compiled = compile(record("t", "[\"b\"]", null, valueOf(get(get(label("b"), "c"), "d"))));

        assertThat(compiled.told()).containsExactly(List.of("b/c/d"));
        assertThat(compiled.project().wholeNodes()).containsExactly(new WholeNode("t", "b/c/d",
                WholeNode.Reason.VALUE, "its value-of reads it as a value"));
        assertThat(run(compiled, "{\"b\": {\"c\": {\"d\": \"1\", \"e\": \"2\"}, \"f\": [3]}}\n")).isEqualTo("1;\n");
    }

    @Test
    void aFieldReadAsAValueIsBuiltWholeAndSaysWhichInstructionReadsIt() {
        final Compiled compiled = compile(record("t", "[\"b\"]", null, valueOf(label("b"))));

        assertThat(compiled.fields().getFirst().member("b")).isEqualTo(Projection.WHOLE);
        assertThat(compiled.project().wholeNodes()).extracting(WholeNode::message)
                .containsExactly("Template 't' builds 'b' whole: its value-of reads it as a value");
    }

    @Test
    void aFieldReadWholeAndByAPathIsBuiltWhole() {
        final Compiled compiled = compile(record("t", "[\"b\"]", null,
                valueOf(get(label("b"), "c")) + ", " + valueOf(label("b"))));

        assertThat(compiled.fields().getFirst().member("b")).isEqualTo(Projection.WHOLE);
    }

    @Test
    void theModesTemplatesPathsAreTheirUnion() {
        final Compiled compiled = compile(record("t1", "[\"b\", \"kind\"]", kindIs("x"), valueOf(get(label("b"), "c")))
                                          + ",\n" + record("t2", "[\"b\", \"kind\"]", null,
                valueOf(get(label("b"), "d"))));

        assertThat(compiled.told()).containsExactly(List.of("b/c", "b/d", "kind"));
        assertThat(run(compiled, "{\"kind\": \"y\", \"b\": {\"c\": \"1\", \"d\": \"2\", \"e\": \"3\"}}\n"))
                .isEqualTo("2;\n");
    }

    @Test
    void aFieldNoTemplateReadsIsNamedButNotBuilt() {
        final Compiled compiled = compile(record("t", "[\"a\", \"b\"]", null, valueOf(label("a"))));

        assertThat(compiled.fields().getFirst().names()).containsExactly("a", "b");
        assertThat(compiled.fields().getFirst().member("b")).isNull();
        assertThat(compiled.told()).containsExactly(List.of("a"));
    }

    @Test
    void aKeyThatIsAPositionEndsThePathItsNodeBuiltWhole() {
        final Compiled compiled = compile(record("t", "[\"b\"]", null, valueOf(get(get(label("b"), "c"), "1"))));

        assertThat(compiled.told()).containsExactly(List.of("b/c"));
        assertThat(compiled.fields().getFirst().member("b").member("c")).isEqualTo(Projection.WHOLE);
        assertThat(compiled.project().wholeNodes()).extracting(WholeNode::message).containsExactly(
                "Template 't' builds 'b/c' whole: its value-of reads it by a key that is a list's position as well"
                + " as a member's name");
        assertThat(run(compiled, "{\"b\": {\"c\": [\"x\", \"y\"], \"d\": 1}}\n")).isEqualTo("x;\n");
    }

    @Test
    void aGuardsPathsAreRead() {
        final Compiled compiled = compile(record("t", "[\"b\"]",
                "{\"eq\": {\"left\": {\"ref\": " + get(label("b"), "k") + "}, \"right\": {\"value\": \"y\"}}}",
                valueOf(get(label("b"), "v"))) + ",\n" + record("rest", "[]", null, ""));

        assertThat(compiled.told()).containsExactly(List.of("b/v", "b/k"));
        assertThat(run(compiled, "{\"b\": {\"k\": \"n\", \"v\": \"1\"}}\n{\"b\": {\"k\": \"y\", \"v\": \"2\"}}\n"))
                .isEqualTo("\n2;\n");
    }

    @Test
    void aTemplateCalledReadsEveryFieldWhole() {
        final Compiled compiled = compile(record("t", "[\"a\", \"b\"]", null,
                valueOf(get(label("a"), "c")) + ", {\"call-template\": {\"name\": \"helper\", \"with-param\": []}}")
                                          + ",\n" + NAMED_HELPER);

        assertThat(compiled.fields().getFirst().member("a")).isEqualTo(Projection.WHOLE);
        assertThat(compiled.fields().getFirst().member("b")).isEqualTo(Projection.WHOLE);
        assertThat(compiled.project().wholeNodes()).contains(new WholeNode("t", "", WholeNode.Reason.CALL,
                "it calls a template, which reads each of its fields as it will"));
    }

    @Test
    void aTemplateReadingItsImageIsSaidToBuildItsRecordWhole() {
        final Compiled compiled = compile(record("t", "[\"a\"]", null,
                valueOf("{\"parts\": [{\"capture\": {\"group\": 0}}]}")));

        assertThat(compiled.images()).containsExactly(true);
        assertThat(compiled.project().wholeNodes()).containsExactly(new WholeNode("t", "", WholeNode.Reason.IMAGE,
                "it reads its record's image, group 0"));
    }

    @Test
    void aDispatchIntoAModeOfRecordsIsFollowedItsTemplatesPathsAddedToTheNode() {
        final Compiled compiled = compile(record("t", "[\"b\"]", null, dispatch(label("b"), "inner"))
                                          + ",\n" + record("u", "inner", "[\"x\"]", null, valueOf(label("x"))));

        assertThat(compiled.told()).containsExactly(List.of("b/x"));
        assertThat(compiled.project().wholeNodes()).containsExactly(new WholeNode("u", "x",
                WholeNode.Reason.VALUE, "its value-of reads it as a value"));
        assertThat(run(compiled, "{\"b\": [{\"x\": \"1\", \"y\": \"2\"}, {\"x\": \"3\"}]}\n")).isEqualTo("1;3;\n");
    }

    @Test
    void aMemberDispatchedIsFollowedOnItsPath() {
        final Compiled compiled = compile(record("t", "[\"b\"]", null, dispatch(get(label("b"), "c"), "inner"))
                                          + ",\n" + record("u", "inner", "[\"x\"]", null, valueOf(label("x"))));

        assertThat(compiled.told()).containsExactly(List.of("b/c/x"));
        assertThat(run(compiled, "{\"b\": {\"c\": {\"x\": \"1\", \"y\": \"2\"}, \"d\": 1}}\n")).isEqualTo("1;\n");
    }

    @Test
    void aDispatchIntoAModeThatDispatchesBackIsNotFollowedAndSaysSo() {
        final Compiled compiled = compile(record("t", "[\"b\"]", null, dispatch(label("b"), "tree"))
                                          + ",\n" + record("u", "tree", "[\"name\", \"kids\"]", null,
                valueOf(label("name")) + ", " + valueOf(get(label("kids"), "x")) + ", "
                + dispatch(label("kids"), "tree")));

        assertThat(compiled.told()).containsExactly(List.of("b/name", "b/kids"));
        assertThat(compiled.fields().getFirst().member("b").member("kids")).isEqualTo(Projection.WHOLE);
        assertThat(compiled.project().wholeNodes()).extracting(WholeNode::message).containsExactly(
                "Template 'u' builds 'name' whole: its value-of reads it as a value",
                "Template 'u' builds 'kids' whole: its apply-templates dispatches it into mode 'tree', which"
                + " dispatches back into mode 'tree', where it is read");
        assertThat(run(compiled, "{\"b\": {\"name\": \"r\", \"kids\": [{\"name\": \"k\", \"kids\": []}]}}\n"))
                .isEqualTo("r;;k;;\n");
    }

    @Test
    void aDispatchIntoAModeReadingItsRecordsWholeIsNotFollowed() {
        final Compiled compiled = compile(record("t", "[\"b\"]", null, dispatch(label("b"), "inner"))
                                          + ",\n" + record("u", "inner", "[\"x\"]", null,
                valueOf("{\"parts\": [{\"capture\": {\"group\": 0}}]}")));

        assertThat(compiled.fields().getFirst().member("b")).isEqualTo(Projection.WHOLE);
        assertThat(compiled.project().wholeNodes()).extracting(WholeNode::message).contains(
                "Template 't' builds 'b' whole: its apply-templates dispatches it into mode 'inner', whose templates"
                + " read their records whole or match bytes");
    }

    @Test
    void aDispatchIntoTheDefaultModeIsFollowedPastTheDocumentsAndNamedTemplates() {
        // The document's template and a named one share the default mode with u, and are never
        // handed a record
        final Compiled compiled = compile(record("t", "[\"b\"]", null, dispatch(label("b"), "inner")
                .replace(", \"mode\": \"inner\"", ""))
                                          + ",\n" + record("u", "inner", "[\"x\"]", null, valueOf(label("x")))
                .replace(", \"mode\": \"inner\"", "")
                                          + ",\n" + NAMED_HELPER);

        assertThat(compiled.told()).containsExactly(List.of("b/x"));
        assertThat(run(compiled, "{\"b\": {\"x\": \"1\", \"y\": \"2\"}}\n")).isEqualTo("1;\n");
    }

    // A named template a record template calls
    private static final String NAMED_HELPER = "{\"id\": \"00000000-0000-0000-0000-0000000000ff\","
                                               + " \"name\": \"helper\", \"match\": \"named\", \"body\": []}";

    // The document dispatching each line, each line's text read as JSON into mode `events`
    private static final String PROJECT = """
            {"name": "paths", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
               "match": {"regex": {"pattern": "([^\\\\n]*)\\\\n"}},
               "body": [{"call": {"function": "fake", "select": [{"parts": [{"capture": {"group": 1}}]}],
                                  "name": "events"}},
                        {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                                             "dispatch": "strict", "mode": "events"}},
                        {"text": "\\n"}]},
              TEMPLATES
             ]}
            """;

    // A record template in mode `events`
    private static String record(final String name, final String fields, final String guard, final String body) {
        return record(name, "events", fields, guard, body);
    }

    // A record template in a mode, with the fields, guard and body given
    private static String record(final String name,
                                 final String mode,
                                 final String fields,
                                 final String guard,
                                 final String body) {
        return "{\"id\": \"00000000-0000-0000-0000-" + String.format("%012x", Math.abs(name.hashCode()))
               + "\", \"name\": \"" + name + "\", \"mode\": \"" + mode + "\","
               + (guard == null ? "" : " \"guard\": " + guard + ",")
               + " \"match\": {\"record\": {\"fields\": " + fields + "}}, \"body\": [" + body + "]}";
    }

    // A value-of of a reference, and a semicolon
    private static String valueOf(final String ref) {
        return "{\"value-of\": " + ref + "}, {\"text\": \";\"}";
    }

    // A strict dispatch of a reference into a mode
    private static String dispatch(final String ref, final String mode) {
        return "{\"apply-templates\": {\"select\": " + ref + ", \"dispatch\": \"strict\", \"mode\": \"" + mode + "\"}}";
    }

    private static String label(final String label) {
        return "{\"parts\": [{\"capture\": {\"label\": \"" + label + "\"}}]}";
    }

    private static String get(final String of, final String key) {
        return "{\"parts\": [{\"get\": {\"of\": " + of + ", \"key\": \"" + key + "\"}}]}";
    }

    private static String kindIs(final String kind) {
        return "{\"eq\": {\"left\": {\"ref\": " + label("kind") + "}, \"right\": {\"value\": \"" + kind + "\"}}}";
    }

    // The project of these templates, compiled with a JSON reader that says what it is told
    private static Compiled compile(final String templates) {
        final List<Projection> fields = new ArrayList<>();
        final List<Boolean> images = new ArrayList<>();
        final FormatRegistry formats = FormatRegistry.builder()
                .register(new FakeFormat("fake", (route, told, image) -> {
                    fields.add(told);
                    images.add(image);
                    return new JsonFormat().reader(route, Map.of(), told, image);
                }))
                .build();
        final CompiledProject project = Shapeshifter.compile(ProjectReader.read(PROJECT.replace("TEMPLATES",
                templates)), FunctionRegistry.EMPTY, formats);
        return new Compiled(project, fields, images);
    }

    // What a run of the compiled project writes, its messages none
    private static String run(final Compiled compiled, final String input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Run.stream(compiled.project(),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, Services.NONE);
        assertThat(messages).isEmpty();
        return output.toString(StandardCharsets.UTF_8);
    }

    /// A compiled project, and what each reader made for it was told.
    private record Compiled(CompiledProject project, List<Projection> fields, List<Boolean> images) {

        // The paths each reader was told
        List<List<String>> told() {
            return fields.stream().map(Projection::paths).toList();
        }
    }
}
