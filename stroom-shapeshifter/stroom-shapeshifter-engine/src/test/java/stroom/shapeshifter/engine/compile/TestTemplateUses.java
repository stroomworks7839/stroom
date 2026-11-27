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
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.match.FormatRegistry;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// The mode name `default` is reserved (design 47 §7.3, ruled 2026-11-19): it is what the
// templates with no mode are called, so a mode of that name could not be told apart from none.
class TestTemplateUses {

    private static String project(final String applyMode, final String templateMode) {
        return """
                {"name": "modes", "version": 5,
                 "source": {"buffer_size": 20000, "ignore_errors": true, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "document", "match": "source",
                   "body": [{"element": {"name": "records", "body": [
                     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}%s}}]}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "line"%s,
                   "match": {"regex": {"pattern": "[^\\n]*\\n"}},
                   "body": [{"text": "x"}]}
                 ]}
                """.formatted(applyMode == null ? "" : ", \"mode\": \"" + applyMode + "\"",
                templateMode == null ? "" : ", \"mode\": \"" + templateMode + "\"");
    }

    @Test
    void aTemplateInAModeCalledDefaultIsRefused() {
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(project("lines", "default"))))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("Template 'line' is in a mode named 'default', which is reserved");
    }

    @Test
    void aDispatchIntoAModeCalledDefaultIsRefusedWhereverItSits() {
        // Inside an element, so the walk into a holder's bodies is what finds it
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(project("default", "lines"))))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("Template 'document' dispatches into a mode named 'default'");
    }

    @Test
    void noModeAndOtherNamesAreAccepted() {
        assertThat(Shapeshifter.compile(ProjectReader.read(project(null, null)))).isNotNull();
        // root is an ordinary name: configurations already use it
        assertThat(Shapeshifter.compile(ProjectReader.read(project("root", "root")))).isNotNull();
        // and only the exact name is reserved
        assertThat(Shapeshifter.compile(ProjectReader.read(project("Default", "Default")))).isNotNull();
    }

    // ---- native modes (design 42 §3) ----

    private static final FormatRegistry JSON = FormatRegistry.builder()
            .register(MatchExpression.Native.Json.class, (match, fields, image) -> (data, from, to) -> {
                throw new AssertionError("not run");
            })
            .build();

    /// The document dispatches to mode `records`, whose templates are those given; `words` is a
    /// byte mode that a `records` template may dispatch into, or be dispatched from.
    private static String nativeProject(final String... templates) {
        return """
                {"name": "native", "version": 5,
                 "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "document", "match": "source",
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                 "mode": "records"}}]},
                  %s]}
                """.formatted(String.join(",\n", templates));
    }

    private static String nativeTemplate(final String id, final String name, final String mode, final String match,
                                         final String body) {
        return """
                {"id": "00000000-0000-0000-0000-00000000000%s", "name": "%s", "mode": "%s",
                 "match": %s, "body": [%s]}""".formatted(id, name, mode, match, body);
    }

    private static String dispatchTo(final String mode) {
        return "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"group\": 0}}]}, "
               + "\"mode\": \"" + mode + "\"}}";
    }

    private static void compileNative(final String json) {
        Shapeshifter.compile(ProjectReader.read(json), FunctionRegistry.EMPTY, JSON);
    }

    @Test
    void aFormatIsReadAtTheRootAndItsRecordsDispatchIntoBytes() {
        compileNative(nativeProject(
                nativeTemplate("2", "people", "records", "\"json\"", dispatchTo("words")),
                nativeTemplate("3", "word", "words", "{\"regex\": {\"pattern\": \"[a-z]+\"}}", "")));
    }

    @Test
    void aModeMixingAFormatWithBytesIsRefused() {
        assertThatThrownBy(() -> compileNative(nativeProject(
                nativeTemplate("2", "people", "records", "\"json\"", ""),
                nativeTemplate("3", "line", "records", "{\"regex\": {\"pattern\": \"[a-z]+\"}}", ""))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' matches bytes in mode 'records', whose other templates read json:"
                            + " a mode reads one kind");
    }

    @Test
    void aBodyMayDispatchIntoAFormatOrIntoRecords() {
        compileNative(nativeProject(
                nativeTemplate("2", "line", "records", "{\"regex\": {\"pattern\": \"[a-z]+\"}}",
                        dispatchTo("inner")),
                nativeTemplate("3", "people", "inner", "\"json\"", dispatchTo("items")),
                nativeTemplate("4", "item", "items", "\"record\"", "")));
    }

    @Test
    void aModeMixingRecordsWithAFormatIsRefused() {
        assertThatThrownBy(() -> compileNative(nativeProject(
                nativeTemplate("2", "people", "records", "\"json\"", dispatchTo("items")),
                nativeTemplate("3", "item", "items", "\"record\"", ""),
                nativeTemplate("4", "other", "items", "\"json\"", ""))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'other' reads json in mode 'items', whose other templates read records:"
                            + " a mode reads one kind");
    }

    @Test
    void theDocumentsInputIsNotHandedToRecords() {
        assertThatThrownBy(() -> compileNative(nativeProject(
                nativeTemplate("2", "item", "records", "\"record\"", ""))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("The document dispatches its input into mode 'records', whose templates are records:"
                            + " the input is bytes, and a record is handed a value");
    }

    @Test
    void withNoDocumentTemplateTheInputStillGoesToTheDefaultMode() {
        assertThatThrownBy(() -> compileNative("""
                {"name": "native", "version": 5,
                 "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "item", "match": "record", "body": []}]}
                """))
                .isInstanceOf(ConfigException.class)
                .hasMessage("The document dispatches its input into the default mode, whose templates are records:"
                            + " the input is bytes, and a record is handed a value");
    }
}
