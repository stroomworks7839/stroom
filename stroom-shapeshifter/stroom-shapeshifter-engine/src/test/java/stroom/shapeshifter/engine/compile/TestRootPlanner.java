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

import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.RootPlan;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Whether a stream root's document reads its input once (design 50 Q-S1, step 3e): only then is
/// it handed its input read once in order, and every other is spilled to seek in. What reads it
/// more than once, or may, is never taken to read it once.
class TestRootPlanner {

    private static final FormatRegistry JSON = FormatRegistry.builder().register(new JsonFormat()).build();

    // The one apply-templates that reads the input as JSON
    private static final String READ = """
            {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
              "read": {"format": "json"}, "mode": "records"}}""";

    @Test
    void oneReadOfTheInputReadsItOnce() {
        assertThat(plan("", "[" + READ + "]").readsOnce()).isTrue();
    }

    @Test
    void oneReadInsideAnElementOrABranchReadsItOnce() {
        final String element = "[{\"element\": {\"name\": \"rows\", \"body\": [" + READ + "]}}]";
        final String branch = "[{\"if\": {\"test\": {\"exists\": {\"select\": {\"parts\": [{\"text\": \"x\"}]}}}, "
                              + "\"then\": [" + READ + "]}}]";

        assertThat(plan("", element).readsOnce()).isTrue();
        assertThat(plan("", branch).readsOnce()).isTrue();
    }

    @Test
    void twoReadsOfTheInputDoNotReadItOnce() {
        assertThat(plan("", "[" + READ + ", " + READ + "]").readsOnce()).isFalse();
    }

    @Test
    void aReadInAForEachDoesNotReadItOnce() {
        final String declarations = "\"declarations\": [{\"name\": \"items\", \"type\": \"list\"}],";
        final String body = "[{\"for-each\": {\"select\": \"items\", \"as\": \"item\", \"body\": [" + READ + "]}}]";

        assertThat(plan(declarations, body).readsOnce()).isFalse();
    }

    @Test
    void aReadInAForEachGroupDoesNotReadItOnce() {
        final String declarations = "\"declarations\": [{\"name\": \"items\", \"type\": \"list\"}],";
        final String body = "[{\"for-each-group\": {\"select\": \"items\", \"group_by\": {\"parts\": [{\"text\": "
                            + "\"k\"}]}, \"body\": [" + READ + "]}}]";

        assertThat(plan(declarations, body).readsOnce()).isFalse();
    }

    @Test
    void aCaptureOfTheInputDoesNotReadItOnce() {
        final String captures = "\"declarations\": [{\"name\": \"file\", \"type\": \"stream\"}], "
                                + "\"captures\": [{\"name\": \"file\", \"select\": {\"group\": 0}}],";

        assertThat(plan(captures, "[" + READ + "]").readsOnce()).isFalse();
    }

    @Test
    void anotherReferenceToTheInputDoesNotReadItOnce() {
        final String size = "{\"value-of\": {\"parts\": [{\"size\": {\"of\": {\"parts\": [{\"capture\": "
                            + "{\"group\": 0}}]}}}]}}";

        assertThat(plan("", "[" + READ + ", " + size + "]").readsOnce()).isFalse();
    }

    @Test
    void aCallDoesNotReadItOnce() {
        final String call = "{\"call-template\": {\"name\": \"header\", \"with-param\": []}}";
        final String header = """
                ,
                {"id": "00000000-0000-0000-0000-000000000003", "name": "header", "match": "named", "body": []}""";

        assertThat(plan("", "[" + READ + ", " + call + "]", header).readsOnce()).isFalse();
    }

    @Test
    void aGuardDoesNotReadItOnce() {
        final String guard = "\"guard\": {\"exists\": {\"select\": {\"parts\": [{\"text\": \"x\"}]}}},";

        assertThat(plan(guard, "[" + READ + "]").readsOnce()).isFalse();
    }

    private static RootPlan plan(final String document, final String body) {
        return plan(document, body, "");
    }

    // The plan of a project whose document is given its fields and body, and whose mode `records`
    // writes nothing
    private static RootPlan plan(final String document, final String body, final String more) {
        final String project = """
                {"name": "plan", "version": 5,
                 "source": {"buffer_size": 16, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source", DOCUMENT
                   "body": BODY},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
                   "match": "record", "body": []}MORE]}
                """.replace("DOCUMENT", document).replace("BODY", body).replace("MORE", more);
        return Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY, JSON).rootPlan();
    }
}
