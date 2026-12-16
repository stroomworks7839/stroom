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

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A mutation starts from a declared name (design 42 §2): a match's groups are the match's, and a
/// reader's map or list is the record it read, so changing one in place is refused at compile time.
class TestReferenceCheck {

    /// One template whose body is the instruction given, over a match with a labelled group.
    private static String project(final String instruction) {
        return """
                {"name": "mutations", "version": 5,
                 "source": {"buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "document", "match": "source",
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "line",
                   "declarations": [{"name": "l", "type": "list"}, {"name": "m", "type": "map"}],
                   "match": {"pattern": {"regex": "[a-z]+", "label": "word"}},
                   "body": [%s]}]}
                """.formatted(instruction);
    }

    private static void compile(final String instruction) {
        Shapeshifter.compile(ProjectReader.read(project(instruction)));
    }

    /// The document's input is group 0, read as the input is, and no match's text: `image()` there
    /// would read absent, so it is refused (design 52 F3).
    @Test
    void anImageReadInTheDocumentIsRefused() {
        final String json = project("").replace("\"match\": \"source\",\n   \"body\": [",
                "\"match\": \"source\",\n   \"body\": [{\"value-of\": {\"parts\": [{\"function\": "
                + "{\"name\": \"image\"}}]}}, ");
        assertThat(json).contains("image");

        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(json)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'document' reads image() in the document, whose input is no match's text"
                            + " but group 0, read as the input is: read group 0 (design 52 F3)");
    }

    @Test
    void aMutationOfAGroupOfTheMatchIsRefused() {
        assertThatThrownBy(() -> compile("{\"append\": {\"target\": "
                                         + "{\"parts\": [{\"capture\": {\"label\": \"word\"}}]},"
                                         + " \"select\": {\"parts\": [{\"text\": \"x\"}]}}}"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' appends to a group of its match, which is the match's, not the"
                            + " configuration's: a mutation starts from a declared name, so capture the group into"
                            + " one and change that.");
    }

    @Test
    void aMutationReachedFromTheMatchThroughAnAccessorIsRefused() {
        assertThatThrownBy(() -> compile("{\"put\": {\"target\": {\"parts\": [{\"get\": {\"of\": "
                                         + "{\"parts\": [{\"capture\": {\"group\": 0}}]}, \"key\": \"k\"}}]},"
                                         + " \"key\": \"j\", \"select\": {\"parts\": [{\"text\": \"x\"}]}}}"))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'line' puts at a key of a group of its match");
    }

    @Test
    void aMutationOfADeclaredNameOrWhatIsReachedFromOneIsAccepted() {
        compile("{\"append\": {\"name\": \"l\", \"select\": {\"parts\": [{\"capture\": {\"label\": \"word\"}}]}}}");
        compile("{\"append\": {\"target\": {\"parts\": [{\"get\": {\"of\": \"m\", \"key\": \"k\"}}]},"
                + " \"select\": {\"parts\": [{\"text\": \"x\"}]}}}");
        // Reading a group is what a match is for.
        assertThat(Shapeshifter.compile(ProjectReader.read(project(
                "{\"value-of\": {\"parts\": [{\"size\": {\"of\": {\"parts\": [{\"capture\": {\"group\": 0}}]}}}]}}"))))
                .isNotNull();
    }
}
