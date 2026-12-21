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

package stroom.shapeshifter.format.xml;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledOp;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.KeptRecord;
import stroom.shapeshifter.engine.graph.RecordLevel;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.format.api.FormatRegistry;
import stroom.shapeshifter.format.api.Pick;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// `on-no-match: "copy"` over the XML reader's events (design 52 §10.3): what no template takes
/// copied through as it stood, around and between the records that are replaced by what their
/// templates write; and where copying through is refused.
class TestXmlCopyThrough {

    private static final String INPUT = "<!--top--><batch xmlns:x=\"urn:x\"><head>h</head>"
                                        + "<record id=\"a\" x:k=\"1\"><ip>1</ip></record><!--c--><?p d?>"
                                        + "<record id=\"b\"><ip>2</ip></record>tail</batch>";

    @Test
    void whatNoTemplateTakesIsCopiedThroughAroundTheRecordsTheirTemplatesReplace() {
        final String project = project(template("2", "record", "decorate", "\"path\": \"record[*]\"",
                "[" + element("rec", copy(label("@id")) + "," + copy(label("ip"))) + "]"));

        assertThat(run(compile(project), INPUT))
                .isEqualTo("<!--top--><batch xmlns:x=\"urn:x\"><head>h</head><rec id=\"a\"><ip>1</ip></rec>"
                           + "<!--c--><?p d?><rec id=\"b\"><ip>2</ip></rec>tail</batch>");
    }

    @Test
    void theLayoutAroundTheRootIsNotCopiedSinceXsltsTreeDoesNotHoldIt() {
        final String input = "\n<!--top-->\n<batch><record id=\"a\"/></batch>\n<!--end-->\n";
        final String project = project(template("2", "record", "decorate", "\"path\": \"record[*]\"", "[]"));

        assertThat(run(compile(project), input)).isEqualTo("<!--top--><batch/><!--end-->");
    }

    @Test
    void aRecordItsTemplateLeavesIsCopiedAsItStood() {
        // The conditions fail at b, so b is copied whole, as XSLT copies a node no template matches
        final String project = project(template("2", "record", "decorate", "\"path\": \"record[*]\"",
                "{\"test\": {\"matches\": {\"select\": {\"parts\": [" + label("@id") + "]},"
                + " \"pattern\": \"a\"}}}", "[" + element("kept", "") + "]"));
        final CompiledProject compiled = compile(project);

        assertThat(run(compiled, INPUT))
                .isEqualTo("<!--top--><batch xmlns:x=\"urn:x\"><head>h</head><kept/><!--c--><?p d?>"
                           + "<record id=\"b\"><ip>2</ip></record>tail</batch>");
        assertThat(picks(compiled).getFirst().copy()).as("its conditions may leave a record").isTrue();
        // The editor is told why, on the template (design 52 G1e)
        assertThat(compiled.keptRecords()).containsExactly(new KeptRecord("record", "template 'source' copies"
                + " through what no template takes, and this one's conditions or limits may leave a record untaken,"
                + " which is then copied as it stood", "00000000-0000-0000-0000-000000000002"));
    }

    @Test
    void aRecordPastItsTemplatesLimitIsCopiedAsItStood() {
        final String limited = template("2", "record", "decorate", "\"path\": \"record[*]\"",
                "[" + element("first", "") + "]");
        final String project = project(limited.replaceFirst("\"body\"",
                "\"match-limits\": {\"max-match\": 1}, \"body\""));

        assertThat(run(compile(project), INPUT)).contains("<first/><!--c--><?p d?><record id=\"b\"><ip>2</ip>");
    }

    @Test
    void aRecordOnlyMatchRunsNoBodyForIsStillTakenSoNotCopied() {
        // Matched and counted, its body not run: the template wrote nothing for it (design 52 §10.9)
        final String limited = template("2", "record", "decorate", "\"path\": \"record[*]\"",
                "[" + element("first", "") + "]");
        final String project = project(limited.replaceFirst("\"body\"",
                "\"match-limits\": {\"only-match\": [1]}, \"body\""));

        assertThat(run(compile(project), INPUT))
                .isEqualTo("<!--top--><batch xmlns:x=\"urn:x\"><head>h</head><first/><!--c--><?p d?>tail</batch>");
    }

    @Test
    void aTextRecordLeftUntakenIsStillItsTextJoinedBeforeWhatElseItsElementHolds() {
        // The record as it stood is X2's, its text joined, taken or not
        final String input = "<batch><v n=\"1\">one<b>x</b>two</v></batch>";
        final String project = project(template("2", "text", "decorate", "\"path\": \"v.#text\"",
                "{\"test\": {\"matches\": {\"select\": {\"parts\": [" + record() + "]},"
                + " \"pattern\": \"^z\"}}}", "[{\"text\": \"never\"}]"));

        assertThat(run(compile(project), input)).isEqualTo("<batch><v n=\"1\">onetwo<b>x</b></v></batch>");
    }

    @Test
    void aReadingEndedUnreadableClosesWhatItPassedTheStartOf() {
        // Under the gate the dispatch's caller writes on after it, outside what was copied
        final String input = "<batch><record id=\"a\"/><other k=\"v\"><x>t";
        final String project = project(template("2", "record", "decorate", "\"path\": \"record[*]\"", "[]"))
                .replace("\"on-no-match\": \"copy\"}}]}", "\"on-no-match\": \"copy\", \"ignore-errors\": true}},"
                         + " {\"text\": \"after\"}]}");
        final ByteArrayOutputStream out = new ByteArrayOutputStream();

        final List<Message> messages = Shapeshifter.runWhole(compile(project),
                input.getBytes(StandardCharsets.UTF_8), new XmlByteSink(out, XmlByteSink.Layout.FAITHFUL));

        assertThat(messages).extracting(Message::severity).containsOnly(Severity.ERROR);
        assertThat(out.toString(StandardCharsets.UTF_8))
                .endsWith("<batch><other k=\"v\"><x>t</x></other></batch>after");
    }

    /// Why a template's records are kept is said once however many dispatches reach it, and a
    /// template at a route another keeps is told so: a reader keeps a route's records for every
    /// template at it (design 52 G1e).
    @Test
    void aRecordKeptIsSaidOnceAndOfEveryTemplateAtItsRoute() {
        final String picky = template("2", "picky", "decorate", "\"path\": \"record[*]\"",
                "{\"test\": {\"matches\": {\"select\": {\"parts\": [" + label("@id") + "]},"
                + " \"pattern\": \"a\"}}}", "[" + element("kept", "") + "]");
        final String plain = template("3", "plain", "decorate", "\"path\": \"record[*]\"", "[]");
        // The source's dispatch, and a second the same after it
        final String end = "\"on-no-match\": \"copy\"}}]},";
        final String once = project(picky + ", " + plain);
        assertThat(once).contains(end);
        final CompiledProject compiled = compile(once.replace(end, "\"on-no-match\": \"copy\"}}, {\"apply-templates\":"
                + " {\"select\": {\"parts\": [{\"capture\": {\"var-id\": \"read\"}}]}, \"mode\": \"decorate\","
                + " \"on-no-match\": \"copy\"}}]},"));

        assertThat(compiled.keptRecords()).containsExactly(
                new KeptRecord("picky", KeptRecord.passes("source"), "00000000-0000-0000-0000-000000000002"),
                new KeptRecord("plain", KeptRecord.shares("picky"), "00000000-0000-0000-0000-000000000003"));
    }

    @Test
    void aPickNoTemplateCanLeaveKeepsNothing() {
        // A template that takes every record at its path leaves none to copy, so none is kept
        final CompiledProject compiled = compile(project(template("2", "record", "decorate",
                "\"path\": \"record[*]\"", "[]")));

        assertThat(picks(compiled).getFirst().copy()).isFalse();
        assertThat(compiled.keptRecords()).isEmpty();
        assertThat(run(compiled, INPUT)).isEqualTo("<!--top--><batch xmlns:x=\"urn:x\"><head>h</head><!--c-->"
                                                   + "<?p d?>tail</batch>");
    }

    @Test
    void anAttributeRecordReplacesItsAttributeOnTheCopiedStartTag() {
        // The start tag is copied with the attributes no route picks, and the template writes onto it
        final String project = project(template("2", "id", "decorate", "\"path\": \"record[*].@id\"",
                "[{\"attribute\": {\"name\": \"ref\", \"omit-if-empty\": false, \"body\": [{\"value-of\":"
                + " {\"parts\": [" + record() + "]}}]}}]"));

        assertThat(run(compile(project), INPUT))
                .isEqualTo("<!--top--><batch xmlns:x=\"urn:x\"><head>h</head><record x:k=\"1\" ref=\"a\"><ip>1</ip>"
                           + "</record><!--c--><?p d?><record ref=\"b\"><ip>2</ip></record>tail</batch>");
    }

    @Test
    void aTextRecordComesBeforeWhatElseItsElementHolds() {
        // The element's text is one record, joined; its other content follows it, in its order
        final String input = "<batch><v n=\"1\">one<!--c--><b>x</b>two</v></batch>";
        final String project = project(template("2", "text", "decorate", "\"path\": \"v.#text\"",
                "[{\"value-of\": {\"parts\": [{\"text\": \"[\"}, " + record() + ", {\"text\": \"]\"}]}}]"));

        assertThat(run(compile(project), input)).isEqualTo("<batch><v n=\"1\">[onetwo]<!--c--><b>x</b></v></batch>");
    }

    @Test
    void anElementWithNoTextRecordHasAllItHoldsCopied() {
        final String input = "<batch><v n=\"1\">\n  <!--c--><b>x</b>\n</v></batch>";
        final String project = project(template("2", "text", "decorate", "\"path\": \"v.#text\"",
                "[{\"text\": \"never\"}]"));

        assertThat(run(compile(project), input)).isEqualTo("<batch><v n=\"1\">\n  <!--c--><b>x</b>\n</v></batch>");
    }

    @Test
    void namespacesAreCopiedAsTheyStoodAroundAndInsideTheRecords() {
        final String input = "<b:batch xmlns:b=\"urn:b\" xmlns=\"urn:d\"><record><ip>1</ip></record>"
                             + "<other xmlns:o=\"urn:o\" o:a=\"v\"><o:c/></other></b:batch>";
        final String project = project(template("2", "record", "decorate", "\"path\": \"record[*]\"",
                "[" + copy(label("ip")) + "]"));

        assertThat(run(compile(project), input))
                .isEqualTo("<b:batch xmlns:b=\"urn:b\" xmlns=\"urn:d\"><ip>1</ip>"
                           + "<other xmlns:o=\"urn:o\" o:a=\"v\"><o:c/></other></b:batch>");
    }

    @Test
    void aStrictDispatchCopyingThroughReportsNoRecordUntaken() {
        // A record its template leaves is copied, not an error a strict dispatch says
        final String project = project(template("2", "record", "decorate", "\"path\": \"record[*]\"",
                "{\"test\": {\"matches\": {\"select\": {\"parts\": [" + label("@id") + "]},"
                + " \"pattern\": \"z\"}}}", "[]"));

        assertThat(messages(compile(project), INPUT)).isEmpty();
    }

    @Test
    void aModeOfNamedTemplatesAloneCopiesTheWholeDocumentAsItIsRead() {
        // Its reader is told no pick, so the root is passed as it is read, not kept whole as a record
        final CompiledProject compiled = compile(project(template("2", "named", null, null, "[]")));

        assertThat(run(compiled, INPUT)).isEqualTo(INPUT);
        assertThat(level(compiled).told()).isEmpty();
    }

    @Test
    void copyingThroughIntoTemplatesThatMatchBytesIsRefused() {
        final String project = """
                {"name": "through", "version": 5,
                 "source": {"buffer-size": 4096, "ignore-errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                     "mode": "lines", "on-no-match": "copy"}}]},
                  %s]}
                """.formatted(template("2", "line", "lines", "\"regex\": {\"pattern\": \".+\"}", "[]"));

        assertThatThrownBy(() -> compile(project))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' copies through what no template takes, into a mode of templates that"
                            + " match bytes: only a reader's events have a form as they stand to copy");
    }

    @Test
    void aValueBuiltAndDispatchedCopyingThroughIsFatal() {
        final String project = """
                {"name": "through", "version": 5,
                 "source": {"buffer-size": 4096, "ignore-errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [
                     {"read": {"format": "xml", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "read"}},
                     {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "read"}}]}, "mode": "records"}}]},
                  %s, %s]}
                """.formatted(template("2", "record", "records", "\"path\": \"record[*]\"",
                        "[{\"apply-templates\": {\"select\": {\"parts\": [" + record() + "]}, \"mode\": \"ips\","
                        + " \"on-no-match\": \"copy\"}}]"),
                template("3", "ip", "ips", "\"path\": \"ip\"", "[]"));

        assertThat(messages(compile(project), INPUT)).contains(new Message(Severity.FATAL,
                "Mode 'ips' copies through what no template takes, and is handed a value built, not a reader's"
                + " events: nothing around its records was kept to copy"));
    }

    // The source reads the input as XML and dispatches it into 'decorate', copying through; the
    // templates are given
    private static String project(final String templates) {
        return """
                {"name": "through", "version": 5,
                 "source": {"buffer-size": 4096, "ignore-errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [
                     {"read": {"format": "xml", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "read"}},
                     {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "read"}}]}, "mode": "decorate",
                       "on-no-match": "copy"}}]},
                  %s]}
                """.formatted(templates);
    }

    private static String template(final String n, final String name, final String mode, final String match,
                                   final String body) {
        return template(n, name, mode, match, null, body);
    }

    // A template whose match, where it has one, is the object holding `match`, with the conditions
    // beside it where there are any
    private static String template(final String n, final String name, final String mode, final String match,
                                   final String conditions, final String body) {
        return "{\"id\": \"00000000-0000-0000-0000-00000000000" + n + "\", \"name\": \"" + name + "\""
               + (mode == null ? "" : ", \"mode\": \"" + mode + "\"")
               + (match == null ? "" : ", \"match\": {" + match + "}")
               + (conditions == null ? "" : ", \"conditions\": " + conditions)
               + ", \"body\": " + body + "}";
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
                FormatRegistry.builder().register(new XmlFormat()).build());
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

    private static List<Message> messages(final CompiledProject compiled, final String input) {
        return Shapeshifter.runWhole(compiled, input.getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream(), XmlByteSink.Layout.FAITHFUL));
    }

    // What the source's dispatch tells its reader of each pick
    private static List<Pick> picks(final CompiledProject compiled) {
        return level(compiled).picks();
    }

    private static RecordLevel level(final CompiledProject compiled) {
        for (final CompiledTemplate template : compiled.templates()) {
            for (final CompiledOp op : template.body()) {
                if (op instanceof final CompiledOp.ApplyRecords apply) {
                    return apply.apply().records();
                }
            }
        }
        throw new AssertionError("no dispatch of records");
    }
}
