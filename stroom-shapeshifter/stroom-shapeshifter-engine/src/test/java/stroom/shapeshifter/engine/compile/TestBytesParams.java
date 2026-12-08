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

import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.format.FormatRegistry;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// Which references are bytes, and which parameters calls hand them (design 51 M5).
class TestBytesParams {

    // A stream root, `first` and `second` declared, the root's body and three named templates the
    // test's: written callee first, so that a parameter is found handed bytes only on a later pass
    private static final String PROJECT = """
            {"name": "params", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000004", "name": "last", "match": "named",
               "param": [{"name": "c"}],
               "body": [{"for-each": {"select": "list", "as": "first", "as_key": "second", "body": []}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "middle", "match": "named",
               "param": [{"name": "b"}, {"name": "first"}],
               "body": [{"if": {"test": {"exists": {"select": @b}},
                 "then": [{"call-template": {"name": "last", "with-param": [["c", @b]]}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "top", "match": "named",
               "param": [{"name": "a"}, {"name": "t"}],
               "body": [{"call-template": {"name": "middle", "with-param": [["b", @a]]}}]},
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "declarations": [{"name": "first", "type": "bytes"}, {"name": "second", "type": "scalar"}],
               "captures": [{"name": "first", "select": {"group": 0}}],
               "body": BODY}
             ]}
            """;

    @Test
    void aNameDeclaredBytesASliceAndAStreamRootsInputAreBytes() {
        final BytesParams params = params(project("[]"));
        final Template source = template(project("[]"), "source");

        assertThat(params.isBytes(source, ref("@first"))).isTrue();
        assertThat(params.isBytes(source, ref("{\"parts\": [{\"slice\": {\"of\": \"second\", \"from\": 1}}]}")))
                .isTrue();
        assertThat(params.isBytes(source, ref("{\"parts\": [{\"capture\": {\"group\": 0}}]}"))).isTrue();
        assertThat(params.isBytes("source", ref("@first"))).isTrue();
    }

    @Test
    void whatIsNotBytesIsNot() {
        final BytesParams params = params(project("[]"));
        final Template source = template(project("[]"), "source");
        final Template top = template(project("[]"), "top");

        assertThat(params.isBytes(source, ref("@second"))).isFalse();
        // Beside other parts, bytes are text
        assertThat(params.isBytes(source, ref("{\"parts\": [{\"text\": \"x\"}, {\"capture\": {\"var_id\": "
                                              + "\"first\"}}]}"))).isFalse();
        assertThat(params.isBytes(source, ref("{\"parts\": [{\"size\": {\"of\": \"first\"}}]}"))).isFalse();
        assertThat(params.isBytes(source, ref("{\"parts\": [{\"capture\": {\"group\": 1}}]}"))).isFalse();
        // A named template's group 0 is no input
        assertThat(params.isBytes(top, ref("{\"parts\": [{\"capture\": {\"group\": 0}}]}"))).isFalse();
        assertThat(params.isBytes("no_such_template", ref("@first"))).isFalse();
    }

    @Test
    void aParameterHandedBytesHoldsThemThroughEveryCallThatPassesThemOn() {
        final BytesParams params = params(project("""
                [{"call-template": {"name": "top", "with-param": [["a", @first], ["t", @second]]}}]"""));

        assertThat(params.holdsBytes("top", "a")).isTrue();
        assertThat(params.holdsBytes("middle", "b")).isTrue();
        assertThat(params.holdsBytes("last", "c")).isTrue();
        assertThat(params.handedBy("last", "c")).isEqualTo("middle");
        assertThat(params.handedBy("top", "a")).isEqualTo("source");
        // Handed text, a parameter holds text
        assertThat(params.holdsBytes("top", "t")).isFalse();
        assertThat(params.handedBy("top", "t")).isNull();
    }

    @Test
    void aParameterShadowsADeclarationOfItsName() {
        // `middle`'s parameter `first` is handed nothing, so it is not the declared bytes
        final Project project = project("[]");
        final BytesParams params = params(project);

        assertThat(params.isBytes(template(project, "middle"), ref("@first"))).isFalse();
        assertThat(params.isBytes(template(project, "source"), ref("@first"))).isTrue();
    }

    @Test
    void aLoopsAsShadowsADeclarationOfItsName() {
        // The review of 2a: `last` loops with `first` as each entry, which is a scalar there
        final Project project = project("[]");
        final BytesParams params = params(project);

        assertThat(params.isBytes(template(project, "last"), ref("@first"))).isFalse();
        assertThat(params.declares("last", "c")).isTrue();
        assertThat(params.declares("last", "first")).isFalse();
        assertThat(params.declares("nowhere", "c")).isFalse();
    }

    @Test
    void aParameterHandedNothingOrToATemplateThatDeclaresNoneHoldsNothing() {
        final BytesParams params = params(project("""
                [{"call-template": {"name": "top", "with-param": [["zz", @first]]}},
                 {"call-template": {"name": "nowhere", "with-param": [["a", @first]]}}]"""));

        assertThat(params.holdsBytes("top", "zz")).isFalse();
        assertThat(params.holdsBytes("top", "a")).isFalse();
        assertThat(params.holdsBytes("middle", "b")).isFalse();
    }

    // What a configuration hands bytes, with no format to read
    private static BytesParams params(final Project project) {
        return BytesParams.of(project, Reads.of(project.templates(), FormatRegistry.EMPTY));
    }

    private static Project project(final String body) {
        return ProjectReader.read(expand(PROJECT.replace("BODY", body)));
    }

    private static Template template(final Project project, final String name) {
        final List<Template> named = project.templates().stream().filter(t -> t.name().equals(name)).toList();
        return named.getFirst();
    }

    // A reference written as JSON, its `@name` a reference to the name read whole
    private static RefExpression ref(final String json) {
        final String project = PROJECT.replace("BODY", "[{\"value-of\": " + expand(json) + "}]");
        return ((OutputNode.ValueOf) template(ProjectReader.read(expand(project)),
                "source").body().getFirst()).select();
    }

    private static String expand(final String json) {
        return json.replaceAll("@(\\w+)", "{\"parts\": [{\"capture\": {\"var_id\": \"$1\"}}]}");
    }
}
