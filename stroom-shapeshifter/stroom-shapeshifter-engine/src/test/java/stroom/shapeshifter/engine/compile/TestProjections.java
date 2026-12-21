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

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.exec.Run;
import stroom.shapeshifter.engine.fixture.FakeFormat;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.WholeNode;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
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
/// captures and conditions, and in the templates of the modes they dispatch nodes into.
class TestProjections {

    @Test
    void aGetOfAConstantKeyReadsItsPathAlone() {
        final Compiled compiled = compile(record("t", null, valueOf(get(get(label("b"), "c"), "d"))));

        assertThat(compiled.told()).containsExactly(List.of("b/c/d"));
        assertThat(compiled.project().wholeNodes()).containsExactly(new WholeNode("t", "b/c/d",
                WholeNode.Reason.VALUE, "its value-of reads it as a value", id("t")));
        assertThat(run(compiled, "{\"b\": {\"c\": {\"d\": \"1\", \"e\": \"2\"}, \"f\": [3]}}\n")).isEqualTo("1;\n");
    }

    /// A find of a constant member is a step on the path (design 52 G2): what is read of what it
    /// finds is read of the entries it finds among, and the member it compares is read of them too.
    @Test
    void aFindReadsTheMemberItComparesBesideWhatIsReadOfWhatItFinds() {
        final Compiled compiled = compile(record("t", null,
                valueOf(get(find(get(label("b"), "c"), "n", "x"), "v"))));

        assertThat(compiled.told()).containsExactly(List.of("b/c/v", "b/c/n"));
        assertThat(run(compiled, "{\"b\": {\"c\": [{\"n\": \"y\", \"v\": \"1\", \"w\": \"9\"},"
                                 + " {\"n\": \"x\", \"v\": \"2\"}, {\"n\": \"x\", \"v\": \"3\"}]}}\n"))
                .as("the first it finds").isEqualTo("2;\n");
    }

    /// One entry is a list of one, as each reads it, and nothing found, or an entry that is no map,
    /// is nothing.
    @Test
    void aFindReadsOneEntryAsAListOfOneAndFindsNothingWhereNoneHasTheValue() {
        final Compiled compiled = compile(record("t", null, valueOf(get(find(label("b"), "n", "x"), "v"))));

        assertThat(run(compiled, "{\"b\": {\"n\": \"x\", \"v\": \"1\"}}\n")).isEqualTo("1;\n");
        assertThat(run(compiled, "{\"b\": [{\"n\": \"y\", \"v\": \"1\"}, \"x\", 7]}\n")).isEqualTo(";\n");
        assertThat(run(compiled, "{\"c\": 1}\n")).isEqualTo(";\n");
    }

    /// Compared as contains compares: the text 1 is not the number 1, whose string form it is.
    @Test
    void aFindOfTextFindsNoNumber() {
        final Compiled compiled = compile(record("t", null, valueOf(get(find(label("b"), "n", "1"), "v"))));

        assertThat(run(compiled, "{\"b\": [{\"n\": 1, \"v\": \"a\"}]}\n")).isEqualTo(";\n");
        assertThat(run(compiled, "{\"b\": [{\"n\": 1, \"v\": \"a\"}, {\"n\": \"1\", \"v\": \"b\"}]}\n"))
                .isEqualTo("b;\n");
    }

    /// What is dispatched on a find is followed as a get's is, and the member it compares read.
    @Test
    void aFindDispatchedIsFollowedOnItsPath() {
        final Compiled compiled = compile(record("t", null, dispatch(find(label("b"), "n", "x"), "inner"))
                                          + ",\n" + record("u", "inner", null, valueOf(label("v"))));

        // The member compared is read as the template compiles, the mode's reads once it has
        assertThat(compiled.told()).containsExactly(List.of("b/n", "b/v"));
        assertThat(run(compiled, "{\"b\": [{\"n\": \"y\", \"v\": \"1\"}, {\"n\": \"x\", \"v\": \"2\"}]}\n"))
                .isEqualTo("2;\n");
    }

    /// A member compared that is not a constant is no path: what the find reads is read whole.
    @Test
    void aFindOfAMemberNotConstantReadsWhatItFindsAmongWhole() {
        final Compiled compiled = compile(record("t", null, valueOf(get("{\"parts\": [{\"find\": {\"of\": "
                + label("b") + ", \"key\": " + label("k") + ", \"value\": \"x\"}}]}", "v"))));

        assertThat(compiled.told()).containsExactly(List.of("b", "k"));
        assertThat(run(compiled, "{\"k\": \"n\", \"b\": [{\"n\": \"x\", \"v\": \"2\"}]}\n")).isEqualTo("2;\n");
    }

    /// A reader keeps the order children came in where a template at its pick asks for children, or
    /// calls a template that does, or hands a record on into a mode where one does, at any remove; not
    /// where none does, a call or a dispatch to templates that do not ask included (design 52 G3).
    @Test
    void aPickKeepsOrderWhereATemplateAtItAsksForChildrenOrReachesOneThatDoes() {
        final String children = valueOf("{\"parts\": [{\"size\": {\"of\": {\"parts\": [{\"children\": {\"of\": "
                                        + GROUP_ZERO + "}}]}}}]}");
        final String call = "{\"call-template\": {\"name\": \"helper\", \"with-param\": []}}";
        final String asking = "{\"id\": \"00000000-0000-0000-0000-0000000000fe\", \"name\": \"helper\", \"body\": ["
                              + children + "]}";

        assertThat(compile(record("t", null, children)).orders()).containsExactly(true);
        assertThat(compile(record("t", null, valueOf(label("b")))).orders()).containsExactly(false);
        assertThat(compile(record("t", null, call) + ",\n" + NAMED_HELPER).orders()).containsExactly(false);
        assertThat(compile(record("t", null, call) + ",\n" + asking).orders()).containsExactly(true);
        assertThat(compile(record("t", null, dispatch(GROUP_ZERO, "inner"))
                           + ",\n" + record("u", "inner", null, children)).orders()).containsExactly(true);
        assertThat(compile(record("t", null, dispatch(GROUP_ZERO, "inner"))
                           + ",\n" + record("u", "inner", null, valueOf(label("x")))).orders()).containsExactly(false);
    }

    /// A map not read from XML has its members for children (design 52 G3), each a map of one in the
    /// map's own order, a list among them one child; a list or a text has none.
    @Test
    void aMapsChildrenAreItsMembersEachAMapOfOne() {
        final String children = "{\"parts\": [{\"children\": {\"of\": " + label("b") + "}}]}";
        final Compiled compiled = compile(record("t", null, valueOf(size(children)) + ", "
                + valueOf(size(get(get(children, "2"), "y"))) + ", " + valueOf(get(get(children, "3"), "z"))));

        assertThat(run(compiled, "{\"b\": {\"x\": 1, \"y\": [2, 3], \"z\": \"w\"}}\n")).isEqualTo("3;2;w;\n");
        // Nothing, whose size is none
        assertThat(run(compiled, "{\"b\": [1, 2]}\n")).isEqualTo("0;0;;\n");
        assertThat(run(compiled, "{\"b\": \"x\"}\n")).isEqualTo("0;0;;\n");
    }

    @Test
    void aFieldReadAsAValueIsBuiltWholeAndSaysWhichInstructionReadsIt() {
        final Compiled compiled = compile(record("t", null, valueOf(label("b"))));

        assertThat(compiled.fields().getFirst().member("b")).isEqualTo(Projection.WHOLE);
        assertThat(compiled.project().wholeNodes()).extracting(WholeNode::message)
                .containsExactly("Template 't' builds 'b' whole: its value-of reads it as a value");
    }

    @Test
    void aFieldReadWholeAndByAPathIsBuiltWhole() {
        final Compiled compiled = compile(record("t", null,
                valueOf(get(label("b"), "c")) + ", " + valueOf(label("b"))));

        assertThat(compiled.fields().getFirst().member("b")).isEqualTo(Projection.WHOLE);
    }

    @Test
    void theModesTemplatesPathsAreTheirUnion() {
        final Compiled compiled = compile(record("t1", kindIs("x"), valueOf(get(label("b"), "c")))
                                          + ",\n" + record("t2", null,
                valueOf(get(label("b"), "d"))));

        assertThat(compiled.told()).containsExactly(List.of("b/c", "b/d", "kind"));
        assertThat(run(compiled, "{\"kind\": \"y\", \"b\": {\"c\": \"1\", \"d\": \"2\", \"e\": \"3\"}}\n"))
                .isEqualTo("2;\n");
    }

    @Test
    void aKeyThatIsAPositionEndsThePathItsNodeBuiltWhole() {
        final Compiled compiled = compile(record("t", null, valueOf(get(get(label("b"), "c"), "1"))));

        assertThat(compiled.told()).containsExactly(List.of("b/c"));
        assertThat(compiled.fields().getFirst().member("b").member("c")).isEqualTo(Projection.WHOLE);
        assertThat(compiled.project().wholeNodes()).extracting(WholeNode::message).containsExactly(
                "Template 't' builds 'b/c' whole: its value-of reads it by a key that is a list's position as well"
                + " as a member's name");
        assertThat(run(compiled, "{\"b\": {\"c\": [\"x\", \"y\"], \"d\": 1}}\n")).isEqualTo("x;\n");
    }

    @Test
    void theConditionsPathsAreRead() {
        final Compiled compiled = compile(record("t",
                "{\"eq\": {\"left\": {\"ref\": " + get(label("b"), "k") + "}, \"right\": {\"value\": \"y\"}}}",
                valueOf(get(label("b"), "v"))) + ",\n" + record("rest", null, ""));

        assertThat(compiled.told()).containsExactly(List.of("b/v", "b/k"));
        assertThat(run(compiled, "{\"b\": {\"k\": \"n\", \"v\": \"1\"}}\n{\"b\": {\"k\": \"y\", \"v\": \"2\"}}\n"))
                .isEqualTo("\n2;\n");
    }

    @Test
    void aTemplateThatCallsReadsEachFieldItNamesWholeAndItsImage() {
        // The callee runs against the caller's match, and may read any of it: each field the caller
        // names is built whole, and the record's image is made for the rest
        final Compiled compiled = compile(record("t", null,
                valueOf(get(label("a"), "c")) + ", {\"call-template\": {\"name\": \"helper\", \"with-param\": []}}")
                                          + ",\n" + NAMED_HELPER);

        assertThat(compiled.fields().getFirst().names()).containsExactly("a");
        assertThat(compiled.fields().getFirst().member("a")).isEqualTo(Projection.WHOLE);
        assertThat(compiled.images()).containsExactly(true);
        // The callee may read the record itself, so it is built whole, and the note says both
        assertThat(compiled.project().wholeNodes()).containsExactly(
                new WholeNode("t", "", WholeNode.Reason.RECORD, "it reads its record, group 0", id("t")),
                new WholeNode("t", "", WholeNode.Reason.CALL,
                        "it calls a template, which reads each of its fields as it will", id("t")));
    }

    /// A record that is a plain value, dispatched into a mode of bytes, is handed as itself: its
    /// group 0 is the record, not its image, which the template does not read (design 52 F3).
    @Test
    void aPlainRecordDispatchedIntoBytesIsHandedAsItself() {
        final Compiled compiled = compile(record("t", null, dispatch(GROUP_ZERO, "words"))
                                          + ",\n{\"id\": \"00000000-0000-0000-0000-0000000000fd\", \"name\": \"w\","
                                          + " \"mode\": \"words\", \"match\": {\"regex\": {\"pattern\": \"[a-z]+\"}},"
                                          + " \"body\": [" + valueOf(GROUP_ZERO) + "]}");

        assertThat(compiled.images()).containsExactly(false);
        assertThat(run(compiled, "\"abc\"\n")).isEqualTo("abc;\n");
    }

    /// A plain record dispatched into bytes past `max_depth` is stopped, and says so: what it would
    /// have dispatched is the record, not the image it does not read, which is nothing (design 52 F3).
    @Test
    void aRecordDispatchedPastMaxDepthSaysSo() {
        final Compiled compiled = compile(record("t", null, dispatch(GROUP_ZERO, "words")
                .replace("\"mode\": \"words\"", "\"mode\": \"words\", \"max_depth\": 1"))
                                          + ",\n{\"id\": \"00000000-0000-0000-0000-0000000000fd\", \"name\": \"w\","
                                          + " \"mode\": \"words\", \"match\": {\"regex\": {\"pattern\": \"[a-z]+\"}},"
                                          + " \"body\": [" + valueOf(GROUP_ZERO) + "]}");

        assertThat(messages(compiled, "\"abc\"\n")).extracting(Message::text).anySatisfy(message ->
                assertThat(message).contains("max_depth of 1"));
    }

    /// A template called from a record template runs against its record, so its group 0 is the
    /// record there too: dispatched, the record is handed on, not its text (design 52 F3).
    @Test
    void aTemplateCalledFromARecordHandsTheRecordOnAsGroupZero() {
        final Compiled compiled = compile(record("t", null,
                "{\"call-template\": {\"name\": \"onward\", \"with-param\": []}}")
                                          + ",\n{\"id\": \"00000000-0000-0000-0000-0000000000fe\","
                                          + " \"name\": \"onward\", \"body\": [" + dispatch(GROUP_ZERO, "inner") + "]}"
                                          + ",\n" + record("u", "inner", null, valueOf(label("y"))));

        assertThat(run(compiled, "{\"y\": \"2\"}\n")).isEqualTo("2;\n");
    }

    /// Group 0 is the record itself (design 52 F3): read, it is built whole, and so is each field,
    /// and no image is made for it.
    @Test
    void aTemplateReadingItsRecordIsSaidToBuildItWhole() {
        final Compiled compiled = compile(record("t", null,
                dispatch(GROUP_ZERO, "inner") + ", " + valueOf(get(label("x"), "c")))
                                          + ",\n" + record("u", "inner", null, valueOf(label("y"))));

        assertThat(compiled.images()).containsExactly(false);
        // Its field read only in part is told whole, as the record it is a member of is built
        assertThat(compiled.told()).containsExactly(List.of("x"));
        // One node for the record, none for its fields, which it is all of
        assertThat(compiled.project().wholeNodes()).containsExactly(
                new WholeNode("t", "", WholeNode.Reason.RECORD, "it reads its record, group 0", id("t")),
                new WholeNode("u", "y", WholeNode.Reason.VALUE, "its value-of reads it as a value", id("u")));
        assertThat(run(compiled, "{\"x\": {\"c\": \"1\"}, \"y\": \"2\"}\n")).isEqualTo("2;1;\n");
    }

    /// A value handed to a mode whose template reads its record, group 0, is built whole, as the
    /// record the template is handed is all of it.
    @Test
    void aValueHandedToATemplateReadingItsRecordIsBuiltWhole() {
        final Compiled compiled = compile(record("t", null, dispatch(label("b"), "inner"))
                                          + ",\n" + record("u", "inner", null, dispatch(GROUP_ZERO, "deep"))
                                          + ",\n" + record("v", "deep", null, valueOf(label("z"))));

        assertThat(compiled.told()).containsExactly(List.of("b"));
        assertThat(run(compiled, "{\"b\": {\"z\": \"9\"}}\n")).isEqualTo("9;\n");
    }

    /// A record handed on as a value has no text of its own: image() reads as absent there, where
    /// the record the reader picked has its own.
    @Test
    void aRecordHandedOnHasNoImage() {
        final Compiled compiled = compile(record("t", null, valueOf(IMAGE) + ", " + dispatch(GROUP_ZERO, "inner"))
                                          + ",\n" + record("u", "inner", null, valueOf(IMAGE) + ", "
                                                           + valueOf(label("y"))));

        assertThat(run(compiled, "{\"y\": 2}\n")).isEqualTo("{\"y\":2};;2;\n");
    }

    /// A record's text is image()'s, which a reader makes only where it is read, and which builds
    /// nothing of the record.
    @Test
    void aTemplateReadingItsImageIsSaidToReadItsText() {
        final Compiled compiled = compile(record("t", null, valueOf(IMAGE)));

        assertThat(compiled.images()).containsExactly(true);
        assertThat(compiled.project().wholeNodes()).containsExactly(new WholeNode("t", "", WholeNode.Reason.IMAGE,
                "it reads its record's text, image()", id("t")));
        assertThat(run(compiled, "{\"x\": 1, \"y\": [2]}\n")).isEqualTo("{\"x\":1,\"y\":[2]};\n");
    }

    @Test
    void aDispatchIntoAModeOfRecordsIsFollowedItsTemplatesPathsAddedToTheNode() {
        final Compiled compiled = compile(record("t", null, dispatch(label("b"), "inner"))
                                          + ",\n" + record("u", "inner", null, valueOf(label("x"))));

        assertThat(compiled.told()).containsExactly(List.of("b/x"));
        assertThat(compiled.project().wholeNodes()).containsExactly(new WholeNode("u", "x",
                WholeNode.Reason.VALUE, "its value-of reads it as a value", id("u")));
        assertThat(run(compiled, "{\"b\": [{\"x\": \"1\", \"y\": \"2\"}, {\"x\": \"3\"}]}\n")).isEqualTo("1;3;\n");
    }

    @Test
    void aMemberDispatchedIsFollowedOnItsPath() {
        final Compiled compiled = compile(record("t", null, dispatch(get(label("b"), "c"), "inner"))
                                          + ",\n" + record("u", "inner", null, valueOf(label("x"))));

        assertThat(compiled.told()).containsExactly(List.of("b/c/x"));
        assertThat(run(compiled, "{\"b\": {\"c\": {\"x\": \"1\", \"y\": \"2\"}, \"d\": 1}}\n")).isEqualTo("1;\n");
    }

    @Test
    void aDispatchIntoAModeThatDispatchesBackIsNotFollowedAndSaysSo() {
        final Compiled compiled = compile(record("t", null, dispatch(label("b"), "tree"))
                                          + ",\n" + record("u", "tree", null,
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
        final Compiled compiled = compile(record("t", null, dispatch(label("b"), "inner"))
                                          + ",\n" + record("u", "inner", null,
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
        final Compiled compiled = compile(record("t", null, dispatch(label("b"), "inner")
                .replace(", \"mode\": \"inner\"", ""))
                                          + ",\n" + record("u", "inner", null, valueOf(label("x")))
                .replace(", \"mode\": \"inner\"", "")
                                          + ",\n" + NAMED_HELPER);

        assertThat(compiled.told()).containsExactly(List.of("b/x"));
        assertThat(run(compiled, "{\"b\": {\"x\": \"1\", \"y\": \"2\"}}\n")).isEqualTo("1;\n");
    }

    // A named template a record template calls
    private static final String NAMED_HELPER = "{\"id\": \"00000000-0000-0000-0000-0000000000ff\","
                                               + " \"name\": \"helper\", \"body\": []}";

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

    // A record's group 0, the record itself, and its image
    private static final String GROUP_ZERO = "{\"parts\": [{\"capture\": {\"group\": 0}}]}";
    private static final String IMAGE = "{\"parts\": [{\"function\": {\"name\": \"image\"}}]}";

    // A path template in mode `events`
    private static String record(final String name, final String test, final String body) {
        return record(name, "events", test, body);
    }

    // A path template in a mode, with the conditions' test, or null for none, and the body given
    private static String record(final String name,
                                 final String mode,
                                 final String test,
                                 final String body) {
        final String match = test == null
                ? "\"path\""
                : "{\"path\": {}, \"conditions\": {\"test\": " + test + "}}";
        return "{\"id\": \"" + id(name)
               + "\", \"name\": \"" + name + "\", \"mode\": \"" + mode + "\","
               + " \"match\": " + match + ", \"body\": [" + body + "]}";
    }

    // A path template's id, made from its name
    private static String id(final String name) {
        return "00000000-0000-0000-0000-" + String.format("%012x", Math.abs(name.hashCode()));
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

    private static String find(final String of, final String member, final String value) {
        return "{\"parts\": [{\"find\": {\"of\": " + of + ", \"key\": \"" + member + "\", \"value\": \"" + value
               + "\"}}]}";
    }

    private static String size(final String of) {
        return "{\"parts\": [{\"size\": {\"of\": " + of + "}}]}";
    }

    private static String kindIs(final String kind) {
        return "{\"eq\": {\"left\": {\"ref\": " + label("kind") + "}, \"right\": {\"value\": \"" + kind + "\"}}}";
    }

    // The project of these templates, compiled with a JSON reader that says what it is told
    private static Compiled compile(final String templates) {
        final List<Projection> fields = new ArrayList<>();
        final List<Boolean> images = new ArrayList<>();
        final List<Boolean> orders = new ArrayList<>();
        final FormatRegistry formats = FormatRegistry.builder()
                .register(new FakeFormat("fake", new FakeFormat.Readers() {
                    @Override
                    public RecordReader reader(final Route route, final Projection told, final boolean image) {
                        throw new IllegalStateException("read by its pick");
                    }

                    @Override
                    public RecordReader reader(final Pick pick) {
                        fields.add(pick.fields());
                        images.add(pick.image());
                        orders.add(pick.ordered());
                        return new JsonFormat().reader(List.of(pick), Map.of());
                    }
                }))
                .build();
        final CompiledProject project = Shapeshifter.compile(ProjectReader.read(PROJECT.replace("TEMPLATES",
                templates)), FunctionRegistry.EMPTY, formats);
        return new Compiled(project, fields, images, orders);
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

    // What a run of the compiled project says
    private static List<Message> messages(final Compiled compiled, final String input) {
        return Run.stream(compiled.project(), new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(new ByteArrayOutputStream()), Instrument.NONE, RunMode.NORMAL, Services.NONE);
    }

    /// A compiled project, and what each reader made for it was told.
    private record Compiled(CompiledProject project, List<Projection> fields, List<Boolean> images,
                            List<Boolean> orders) {

        // The paths each reader was told
        List<List<String>> told() {
            return fields.stream().map(Projection::paths).toList();
        }
    }
}
