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
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// The mode name `default` is reserved (design 47 §7.3, ruled 2026-11-19): it is what the
// templates with no mode are called, so a mode of that name could not be told apart from none.
class TestDispatchChecks {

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

    // JSON's own format, which walks a mode's paths at several routes (design 51 step 4b2)
    private static final FormatRegistry JSON = FormatRegistry.builder().register(new JsonFormat()).build();

    /// The document dispatches to mode `records`, whose templates are those given; `words` is a
    /// byte mode that a `records` template may dispatch into, or be dispatched from.
    private static String projectOf(final String... templates) {
        return """
                {"name": "modes", "version": 5,
                 "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "document", "match": "source",
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                 "mode": "records"}}]},
                  %s]}
                """.formatted(String.join(",\n", templates));
    }

    private static String template(final String id, final String name, final String mode, final String match,
                                         final String body) {
        return """
                {"id": "00000000-0000-0000-0000-00000000000%s", "name": "%s", "mode": "%s",
                 "match": %s, "body": [%s]}""".formatted(id, name, mode, match, body);
    }

    private static String dispatchTo(final String mode) {
        return "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"group\": 0}}]}, "
               + "\"mode\": \"" + mode + "\"}}";
    }

    private static void compileWithJson(final String json) {
        Shapeshifter.compile(ProjectReader.read(json), FunctionRegistry.EMPTY, JSON);
    }

    @Test
    void aModeMixingRecordsWithBytesIsRefusedWhicheverIsListedFirst() {
        for (final boolean bytesFirst : new boolean[]{false, true}) {
            final String item = template("3", "item", "items", "\"path\"", "");
            final String other = template("4", "other", "items", "{\"regex\": {\"pattern\": \"[a-z]+\"}}", "");
            assertThatThrownBy(() -> compileWithJson(projectOf(
                    template("2", "line", "records", "{\"regex\": {\"pattern\": \"[a-z]+\"}}",
                            dispatchTo("items")),
                    bytesFirst ? other : item,
                    bytesFirst ? item : other)))
                    .isInstanceOf(ConfigException.class)
                    .hasMessage("Template 'other' matches bytes in mode 'items', whose other templates read records:"
                                + " a mode reads one kind");
        }
    }

    @Test
    void aValueTemplateBesideAPathIsRefusedAsBytesAre() {
        // A mode reads one kind: values handed it, or the records of a reader's events
        assertThatThrownBy(() -> compileWithJson(projectOf(
                template("2", "line", "records", "{\"regex\": {\"pattern\": \"[a-z]+\"}}",
                        dispatchTo("items")),
                template("3", "item", "items", "\"path\"", ""),
                template("4", "plain", "items", "\"value\"", ""))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'plain' matches plain values in mode 'items', whose other templates read"
                            + " records: a mode reads one kind");
    }

    @Test
    void aValueTemplateInTheModeTheDocumentDispatchesItsInputIntoIsRefused() {
        assertThatThrownBy(() -> compileWithJson(projectOf(template("2", "line", "records", "\"value\"", ""))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' matches plain values in mode 'records', which the document dispatches"
                            + " its input into: the input is bytes, and a value template is handed a value");
    }

    @Test
    void aStreamRootMayDispatchAValueIntoValueTemplates() {
        // The document captures its input, so it is a stream root, and its dispatch is a dispatch
        // like any other's: what it selects is a value, not the input looped as bytes
        compileWithJson("""
                {"name": "modes", "version": 5,
                 "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "document", "match": "source",
                   "declarations": [{"name": "file", "type": "bytes"}],
                   "captures": [{"name": "file", "select": {"group": 0}}],
                   "body": [{"apply-templates": {"select": {"parts": [{"text": "x"}]}, "mode": "records"}}]},
                  %s]}
                """.formatted(template("2", "plain", "records", "\"value\"", "")));
    }

    @Test
    void aBodyMayReadAFormatAndItsRecordsDispatchIntoRecords() {
        compileWithJson(projectOf(
                template("2", "line", "records", "{\"regex\": {\"pattern\": \"[a-z]+\"}}",
                        "{\"call\": {\"function\": \"json\", \"select\": [{\"parts\": [{\"capture\":"
                        + " {\"group\": 0}}]}], \"name\": \"events\"}}, {\"apply-templates\": {\"select\":"
                        + " {\"parts\": [{\"capture\": {\"var_id\": \"events\"}}]}, \"mode\": \"inner\"}}"),
                template("3", "people", "inner", "\"path\"", dispatchTo("items")),
                template("4", "item", "items", "\"path\"", "")));
    }

    @Test
    void theDocumentsInputIsNotHandedToRecords() {
        assertThatThrownBy(() -> compileWithJson(projectOf(
                template("2", "item", "records", "\"path\"", ""))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("The document dispatches its input into mode 'records', whose templates are records:"
                            + " the input is bytes, and a record is handed a value");
    }

    @Test
    void withNoDocumentTemplateTheInputStillGoesToTheDefaultMode() {
        assertThatThrownBy(() -> compileWithJson("""
                {"name": "modes", "version": 5,
                 "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "item", "match": "path", "body": []}]}
                """))
                .isInstanceOf(ConfigException.class)
                .hasMessage("The document dispatches its input into the default mode, whose templates are records:"
                            + " the input is bytes, and a record is handed a value");
    }

    // ---- a mode's routes (design 51 M14, step 4b1) ----

    // The line's events dispatched into mode `inner`, whose path templates pick the routes given
    private static String routed(final String first, final String second) {
        return projectOf(
                template("2", "line", "records", "{\"regex\": {\"pattern\": \"[a-z]+\"}}",
                        "{\"call\": {\"function\": \"json\", \"select\": [{\"parts\": [{\"capture\":"
                        + " {\"group\": 0}}]}], \"name\": \"events\"}}, {\"apply-templates\": {\"select\":"
                        + " {\"parts\": [{\"capture\": {\"var_id\": \"events\"}}]}, \"mode\": \"inner\"}}"),
                template("3", "outer", "inner", "{\"path\": \"" + first + "\"}", ""),
                template("4", "deeper", "inner", "{\"path\": \"" + second + "\"}", ""));
    }

    @Test
    void pathsOfOneModeAtOneRouteAreAccepted() {
        compileWithJson(routed("items[*]", "items[*]"));
    }

    @Test
    void aPathInsideAnotherOfItsModeIsRefusedWhicheverIsListedFirst() {
        final String message = "Template 'deeper' picks 'items[*].parts[*]' in mode 'inner', inside 'items[*]',"
                               + " which template 'outer' picks: a mode's record is its outermost pick, and what"
                               + " lies inside it is reached by dispatching the record to a mode of its own";
        assertThatThrownBy(() -> compileWithJson(routed("items[*]", "items[*].parts[*]")))
                .isInstanceOf(ConfigException.class)
                .hasMessage(message);
        assertThatThrownBy(() -> compileWithJson(routed("items[*].parts[*]", "items[*]")))
                .isInstanceOf(ConfigException.class)
                .hasMessage(message.replace("'deeper'", "'X'").replace("'outer'", "'deeper'")
                        .replace("'X'", "'outer'"));
    }

    @Test
    void anElementPickedIsInsideEveryElementAndEveryElementInsideOne() {
        // Either way the records of one may lie in the other's, so it is refused for good
        assertThatThrownBy(() -> compileWithJson(routed("items[*]", "items[0].sku")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'deeper' picks 'items[0].sku' in mode 'inner', inside 'items[*]', which"
                            + " template 'outer' picks: a mode's record is its outermost pick, and what lies inside"
                            + " it is reached by dispatching the record to a mode of its own");
        assertThatThrownBy(() -> compileWithJson(routed("items[0]", "items[*].sku")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'deeper' picks 'items[*].sku' in mode 'inner', inside 'items[0]', which"
                            + " template 'outer' picks: a mode's record is its outermost pick, and what lies inside"
                            + " it is reached by dispatching the record to a mode of its own");
    }

    @Test
    void pathsOfOneModeAtRoutesApartAreWalkedAtOnce() {
        compileWithJson(routed("items[*]", "orders[*]"));
        compileWithJson(routed("items[0].a", "items[*].b"));
        compileWithJson(routed("items[0]", "items[1]"));
    }

    @Test
    void pathsOfOneModeThatWouldReachARecordTogetherAreRefused() {
        assertThatThrownBy(() -> compileWithJson(routed("items[*]", "items[0]")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Templates 'outer' and 'deeper' pick 'items[*]' and 'items[0]' in mode 'inner', which"
                            + " reach a record together: a record is at one route of its mode, offered to the paths"
                            + " at it");
    }

    @Test
    void pathsInDifferentModesMayPickRoutesThatNest() {
        // The outer path's records dispatched on, whole, into a mode of their own
        compileWithJson(projectOf(
                template("2", "line", "records", "{\"regex\": {\"pattern\": \"[a-z]+\"}}",
                        "{\"call\": {\"function\": \"json\", \"select\": [{\"parts\": [{\"capture\":"
                        + " {\"group\": 0}}]}], \"name\": \"events\"}}, {\"apply-templates\": {\"select\":"
                        + " {\"parts\": [{\"capture\": {\"var_id\": \"events\"}}]}, \"mode\": \"inner\"}}"),
                template("3", "outer", "inner", "{\"path\": \"items[*]\"}", dispatchTo("parts")),
                template("4", "deeper", "parts", "{\"path\": \"items[*].parts[*]\"}", "")));
    }
}
