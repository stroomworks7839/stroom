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

package stroom.shapeshifter.format.json;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Message;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A JSON record copied, and JSON copied through, as Stroom's `JSONParser` writes JSON (design 52
/// §10.2, §10.3): each value an element of its kind in `http://www.w3.org/2013/XSL/json`, a
/// member's with its name as `key`, a number as it was written.
class TestJsonCopy {

    private static final String NS = "xmlns=\"http://www.w3.org/2013/XSL/json\"";
    private static final String INPUT = "{\"people\": [{\"name\": \"Ann\", \"id\": 1, \"score\": 1.50,"
                                        + " \"tags\": [\"a\", \"b\"], \"ok\": true, \"gone\": null},"
                                        + " {\"name\": \"Bo\", \"id\": 2}],"
                                        + " \"user\": {\"name\": \"Cy\"}, \"n\": 12345678901234567890}";

    @Test
    void aRecordIsCopiedAsStroomsJsonParserWritesIt() {
        final String project = project("events", "", template("2", "person", "people", "people[*]", "",
                element("event", copy(record()))));

        assertThat(run(compile(project), INPUT))
                .isEqualTo("<events><event><map " + NS + "><string key=\"name\">Ann</string><number key=\"id\">1"
                           + "</number><number key=\"score\">1.50</number><array key=\"tags\"><string>a</string>"
                           + "<string>b</string></array><boolean key=\"ok\">true</boolean><null key=\"gone\"/></map>"
                           + "</event><event><map " + NS + "><string key=\"name\">Bo</string><number key=\"id\">2"
                           + "</number></map></event></events>");
    }

    @Test
    void aRecordAtAMemberIsCopiedWithItsKey() {
        final String project = project("events", "", template("2", "user", "people", "user", "",
                copy(record())));

        assertThat(run(compile(project), INPUT))
                .isEqualTo("<events><map " + NS + " key=\"user\"><string key=\"name\">Cy</string></map></events>");
    }

    @Test
    void aLabelCopiesTheMembersOfThatName() {
        final String project = project("events", "", template("2", "person", "people", "people[*]", "",
                element("event", copy(label("tags")) + "," + copy(label("name")))));

        assertThat(run(compile(project), INPUT))
                .startsWith("<events><event><array " + NS + " key=\"tags\"><string>a</string><string>b</string>"
                            + "</array><string " + NS + " key=\"name\">Ann</string></event>");
    }

    /// A JSON member named with `@`, as JSON-LD's `@id`, is a member like any other: which names are
    /// attributes' is XML's convention, which the format says, not the compile (design 52 §10.10).
    /// Its copy is content, so it may follow content and an attribute may not follow it.
    @Test
    void aMemberNamedWithAnAtIsContentAndNotAnAttribute() {
        final String input = "{\"items\": [{\"@id\": \"x1\", \"@type\": \"T\"}]}";
        final String byLabel = project("events", "", template("2", "item", "people", "items[*]", "",
                element("event", "{\"text\": \"t\"}," + copy(label("@id")))));
        final String byRoute = project("events", "", template("2", "item", "people", "items[*].@type", "",
                element("event", "{\"text\": \"t\"}," + copy(record()))));

        assertThat(run(compile(byLabel), input))
                .isEqualTo("<events><event>t<string " + NS + " key=\"@id\">x1</string></event></events>");
        assertThat(run(compile(byRoute), input))
                .isEqualTo("<events><event>t<string " + NS + " key=\"@type\">T</string></event></events>");
        assertThatThrownBy(() -> compile(project("events", "", template("2", "item", "people", "items[*]", "",
                element("event", copy(label("@id")) + ", {\"attribute\": {\"name\": \"a\","
                                  + " \"omit-if-empty\": false, \"body\": [{\"text\": \"s\"}]}}")))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'item': attribute 'a' follows content in element 'event' — attributes and"
                            + " namespaces must come before text, values, child elements and apply-templates");
    }

    @Test
    void aRecordWhoseFieldsAreReadIsCopiedWhole() {
        // The fields read and the record kept in the one pass
        final String project = project("events", "", template("2", "person", "people", "people[*]", "",
                element("event", "{\"attribute\": {\"name\": \"who\", \"omit-if-empty\": false, \"body\":"
                                 + " [{\"value-of\": {\"parts\": [" + label("name") + "]}}]}}," + copy(record()))));

        assertThat(run(compile(project), INPUT))
                .startsWith("<events><event who=\"Ann\"><map " + NS + "><string key=\"name\">Ann</string><number"
                            + " key=\"id\">1</number>");
    }

    @Test
    void aModeOfNamedTemplatesAloneCopiesTheWholeDocumentThrough() {
        final String project = project(null, ", \"on_no_match\": \"copy\"",
                "{\"id\": \"00000000-0000-0000-0000-000000000002\", \"name\": \"named\", \"body\": []}");

        assertThat(run(compile(project), INPUT))
                .isEqualTo("<map " + NS + "><array key=\"people\"><map><string key=\"name\">Ann</string><number"
                           + " key=\"id\">1</number><number key=\"score\">1.50</number><array key=\"tags\"><string>a"
                           + "</string><string>b</string></array><boolean key=\"ok\">true</boolean><null"
                           + " key=\"gone\"/></map><map><string key=\"name\">Bo</string><number key=\"id\">2</number>"
                           + "</map></array><map key=\"user\"><string key=\"name\">Cy</string></map><number"
                           + " key=\"n\">12345678901234567890</number></map>");
    }

    @Test
    void aRecordTakenIsReplacedAndOneLeftIsCopiedAsItStood() {
        final String project = project(null, ", \"on_no_match\": \"copy\"", template("2", "person", "people",
                "people[*]", ", \"conditions\": {\"test\": {\"matches\": {\"select\": {\"parts\": [" + label("name")
                             + "]}, \"pattern\": \"Bo\"}}}",
                "{\"element\": {\"name\": \"person\", \"namespace\": \"http://www.w3.org/2013/XSL/json\","
                + " \"omit-if-empty\": false, \"body\": []}}"));

        assertThat(run(compile(project), INPUT))
                .startsWith("<map " + NS + "><array key=\"people\"><map><string key=\"name\">Ann</string>")
                .contains("<null key=\"gone\"/></map><person/></array><map key=\"user\">");
    }

    @Test
    void aReadingEndedUnreadableClosesWhatItPassedTheStartOf() {
        final String project = project(null, ", \"on_no_match\": \"copy\", \"ignore_errors\": true",
                "{\"id\": \"00000000-0000-0000-0000-000000000002\", \"name\": \"named\", \"body\": []}");
        final ByteArrayOutputStream out = new ByteArrayOutputStream();

        final List<Message> messages = Shapeshifter.runWhole(compile(project),
                "{\"people\": [{\"name\": \"Ann\"}, {\"name\":".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(out, XmlByteSink.Layout.FAITHFUL));

        assertThat(messages).extracting(Message::severity).containsOnly(Severity.ERROR);
        assertThat(out.toString(StandardCharsets.UTF_8))
                .endsWith("<map " + NS + "><array key=\"people\"><map><string key=\"name\">Ann</string></map><map/>"
                          + "</array></map>");
    }

    @Test
    void aValueNoUtf8HoldsEndsAReadingThatCopiesItThrough() {
        // Copied through, every value is written, and one no UTF-8 holds cannot be (design 52 §10.10,
        // D38), so the reading is unreadable at it, as a record holding it is; a member's name, Jackson
        // refuses itself
        final String project = project(null, ", \"on_no_match\": \"copy\", \"ignore_errors\": true",
                template("2", "person", "people", "people[*]", "", ""));

        for (final String input : List.of("{\"meta\": \"\\ud800\", \"people\": [{\"name\": \"Ann\"}]}",
                "{\"\\ud800m\": 1, \"people\": [{\"name\": \"Ann\"}]}")) {
            final List<Message> messages = Shapeshifter.runWhole(compile(project),
                    input.getBytes(StandardCharsets.UTF_8), new XmlByteSink(new ByteArrayOutputStream()));
            assertThat(messages).as(input).extracting(Message::severity).containsExactly(Severity.ERROR);
        }
    }

    /// Passed over, as under skip, a value no UTF-8 holds is never made into a string, so it is not
    /// refused: the records either side of it are read, and nothing is said (design 52 §10.10).
    @Test
    void aValueNoUtf8HoldsIsPassedOverWhereNothingIsCopied() {
        final String person = template("2", "person", "people", "people[*]", "",
                "{\"value-of\": {\"parts\": [{\"capture\": {\"label\": \"name\"}}]}}");
        final String input = "{\"meta\": \"\\ud800\", \"people\": [{\"name\": \"Ann\"}], \"more\": \"\\udc00\"}";

        for (final String dispatch : List.of("", ", \"on_no_match\": \"skip\"")) {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final List<Message> messages = Shapeshifter.runWhole(compile(project(null, dispatch, person)),
                    input.getBytes(StandardCharsets.UTF_8), new XmlByteSink(out));

            assertThat(messages).as(dispatch).isEmpty();
            assertThat(out.toString(StandardCharsets.UTF_8)).as(dispatch).endsWith("Ann");
        }
    }

    // The source reads the input as JSON and dispatches it into 'people', inside an element where
    // one is named; the dispatch's further fields and the templates are given
    private static String project(final String root, final String dispatch, final String templates) {
        final String body = """
                {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "read"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "read"}}]}, "mode": "people"%s}}"""
                .formatted(dispatch);
        return """
                {"name": "copy", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [%s]},
                  %s]}
                """.formatted(root == null ? body : element(root, body), templates);
    }

    private static String template(final String n, final String name, final String mode, final String path,
                                   final String conditions, final String body) {
        return "{\"id\": \"00000000-0000-0000-0000-00000000000" + n + "\", \"name\": \"" + name + "\", \"mode\": \""
               + mode + "\", \"match\": {\"path\": \"" + path + "\"" + conditions + "}, \"body\": [" + body + "]}";
    }

    private static String element(final String name, final String body) {
        return "{\"element\": {\"name\": \"" + name + "\", \"omit-if-empty\": false, \"body\": [" + body + "]}}";
    }

    private static String copy(final String part) {
        return "{\"copy\": {\"select\": {\"parts\": [" + part + "]}}}";
    }

    private static String record() {
        return "{\"capture\": {\"group\": 0}}";
    }

    private static String label(final String label) {
        return "{\"capture\": {\"label\": \"" + label + "\"}}";
    }

    private static CompiledProject compile(final String project) {
        return Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY,
                FormatRegistry.builder().register(new JsonFormat()).build());
    }

    // The output as written, its declaration dropped
    private static String run(final CompiledProject compiled, final String input) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.runWhole(compiled, input.getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(out, XmlByteSink.Layout.FAITHFUL));
        assertThat(messages).noneMatch(message -> message.severity() == Severity.ERROR
                                                  || message.severity() == Severity.FATAL);
        final String written = out.toString(StandardCharsets.UTF_8);
        return written.startsWith("<?xml") ? written.substring(written.indexOf("?>") + 2) : written;
    }
}
