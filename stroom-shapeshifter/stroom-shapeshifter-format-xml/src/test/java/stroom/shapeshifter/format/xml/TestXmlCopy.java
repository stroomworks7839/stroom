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
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.KeptRecord;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Message;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// `copy` over the XML reader's records (design 52 §10.2): a record written as it stood, or its
/// children of one name, kept as the reader read it; and what a copy is refused.
class TestXmlCopy {

    private static final String INPUT = "<batch xmlns:x=\"urn:x\"><record x:k=\"1\" id=\"a\"><user>ann</user>"
                                        + "<!--c--><x:n>t</x:n><?p d?><user>bob</user></record></batch>";

    @Test
    void aRecordIsCopiedAsItStoodWithTheBindingsInScopeWhereItStood() {
        assertThat(run(INPUT, "[" + element("event", copy(record())) + "]"))
                .isEqualTo("<events><event><record xmlns:x=\"urn:x\" x:k=\"1\" id=\"a\"><user>ann</user>"
                           + "<!--c--><x:n>t</x:n><?p d?><user>bob</user></record></event></events>");
    }

    @Test
    void childrenOfALabelAreCopiedInDocumentOrderEachWithItsBindings() {
        assertThat(run(INPUT, "[" + element("event", copy(label("user")) + "," + copy(label("n"))) + "]"))
                .isEqualTo("<events><event><user xmlns:x=\"urn:x\">ann</user><user xmlns:x=\"urn:x\">bob</user>"
                           + "<x:n xmlns:x=\"urn:x\">t</x:n></event></events>");
    }

    @Test
    void anAttributeOfALabelLandsOnTheElementItIsCopiedInto() {
        assertThat(run(INPUT, "[" + element("event", copy(label("@k")) + "," + copy(label("@id"))) + "]"))
                .isEqualTo("<events><event xmlns:x=\"urn:x\" x:k=\"1\" id=\"a\"/></events>");
    }

    @Test
    void anXmlAttributeIsCopiedWithNoBindingAndAnUnprefixedOneInNoNamespace() {
        // xml is the specification's, and an unprefixed attribute is in no namespace, whatever the
        // default namespace where it stood
        final String input = "<batch xmlns=\"urn:b\"><record xml:lang=\"en\" id=\"a\"/></batch>";

        assertThat(run(input, "[" + element("event", copy(label("@lang")) + "," + copy(label("@id"))) + "]"))
                .isEqualTo("<events><event xml:lang=\"en\" id=\"a\"/></events>");
    }

    @Test
    void aRecordAtAnAttributeRouteIsCopiedAsAnAttribute() {
        // Its copy is an attribute: an attribute may follow it, and it may not follow content
        final String attributeRoute = "\"path\": \"record[*].@id\"";
        final String after = template("2", "event", "events", attributeRoute, "[" + element("event",
                copy(record()) + ", {\"attribute\": {\"name\": \"src\", \"omit-if-empty\": false, \"body\": "
                + "[{\"text\": \"s\"}]}}") + "]");
        final String afterContent = template("2", "event", "events", attributeRoute, "[" + element("event",
                "{\"text\": \"t\"}, " + copy(record())) + "]");

        assertThat(run(compile(project("[]", "").replace(template("2", "event", "events",
                "\"path\": \"record[*]\"", "[]"), after)), INPUT))
                .isEqualTo("<events><event id=\"a\" src=\"s\"/></events>");
        assertThatThrownBy(() -> compile(project("[]", "").replace(template("2", "event", "events",
                "\"path\": \"record[*]\"", "[]"), afterContent)))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("copy of '@id'");
    }

    @Test
    void aTemplateCalledCopiesTheCallersRecordAndOnlyACallersReaderKeepsIt() {
        // The event calls a template that calls the copier: a call at any depth keeps the record
        final String project = project("[" + element("event", call("middle")) + "]", ","
                + template("3", "copier", null, null, "[" + copy(record()) + "]") + ","
                + template("6", "middle", null, null, "[" + call("copier") + "]") + ","
                + template("4", "plain", "other", "\"path\": \"record[*]\"", "[" + call("writer") + "]") + ","
                + template("5", "writer", null, null, "[{\"text\": \"w\"}]"));
        final CompiledProject compiled = compile(project);

        assertThat(run(compiled, INPUT)).startsWith("<events><event><record ");
        assertThat(pathOf(compiled, "event").copy()).isTrue();
        assertThat(pathOf(compiled, "plain").copy()).as("it calls no template that copies").isFalse();
        // The editor is told why the event's records are kept, on the template (design 52 G1e)
        assertThat(compiled.keptRecords()).containsExactly(new KeptRecord("event", KeptRecord.COPIES,
                "00000000-0000-0000-0000-000000000002"));
    }

    @Test
    void whatIsNotTheRecordOrALabelOfItIsRefused() {
        assertThatThrownBy(() -> compile(project("[" + copy("{\"capture\": {\"group\": 1}}") + "]", "")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'event' copies something other than its record: a copy selects the record,"
                            + " group 0, or a label of it, since a value built or handed on is not the node as it"
                            + " stood");
        assertThatThrownBy(() -> compile(project("[" + copy("{\"capture\": {\"var_id\": \"read\"}}") + "]", "")))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'event' copies something other than its record");
    }

    @Test
    void aCopyIsStructureAndIsRefusedWhereStructureIs() {
        assertThatThrownBy(() -> compile(project("[{\"attribute\": {\"name\": \"a\", \"omit-if-empty\": false,"
                                                 + " \"body\": [" + copy(record()) + "]}}]", "")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'event': copy inside the value of attribute 'a' — an attribute's body may write"
                            + " text and values only");
        assertThatThrownBy(() -> compile(project("[" + element("event", "{\"text\": \"t\"}," + copy(label("@k")))
                                                 + "]", "")))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("copy of '@k'");
    }

    @Test
    void aTemplateOfNoRecordsIsRefusedACopy() {
        final String bytes = template("3", "line", "lines", "\"regex\": {\"pattern\": \".+\"}",
                "[" + copy(record()) + "]");
        assertThatThrownBy(() -> compile(project("[]", "," + bytes)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' copies, and matches no records: over bytes, the match written again is"
                            + " the copy");
    }

    @Test
    void eventsHandedOnToATemplateCalledAreKeptWhereTheyAreDispatched() {
        // The source hands the reader's events to a template called, which dispatches them: the
        // reader is made as the run goes, told the picks the compile marked
        final String project = """
                {"name": "copy", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"element": {"name": "events", "omit-if-empty": false, "body": [
                     {"call": {"function": "xml", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "read"}},
                     {"call-template": {"name": "dispatch", "with-param": [["handed", {"parts": [{"capture":
                       {"var_id": "read"}}]}]]}}
                   ]}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "dispatch", "param": [{"name": "handed"}],
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "handed"}}]},
                     "mode": "events"}}]},
                  %s]}
                """.formatted(template("3", "event", "events", "\"path\": \"record[*]\"",
                "[" + copy(label("n")) + "]"));

        assertThat(run(compile(project), INPUT)).isEqualTo("<events><x:n xmlns:x=\"urn:x\">t</x:n></events>");
    }

    @Test
    void aValueBuiltAndDispatchedIsNoRecordToCopyAndTheRunSaysSo() {
        // The record built, group 0, dispatched as a value to a mode whose template copies: the
        // compile cannot tell it from events handed on, so the run refuses it
        final String project = project("[{\"apply-templates\": {\"select\": {\"parts\": [" + record()
                                       + "]}, \"mode\": \"users\"}}]", ","
                                       + template("3", "user", "users", "\"path\": {}", "[" + copy(record()) + "]"));

        assertThat(messages(compile(project), INPUT)).contains(new Message(Severity.FATAL,
                "Output structure at copy 'the record': this match is no record a reader read, so nothing of it was"
                + " kept to copy; it is a value built and dispatched, or bytes matched"));
    }

    @Test
    void aCopyWithNothingKeptAtRunIsFatalNotSilent() {
        // A byte template calling a copier: the compile cannot follow the call to a record
        final String project = """
                {"name": "copy", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "line", "match": {"regex": {"pattern": ".+"}},
                   "body": [%s]},
                  %s]}
                """.formatted(call("copier"), template("2", "copier", null, null, "[" + copy(record()) + "]"));
        assertThat(messages(compile(project), "a")).contains(new Message(Severity.FATAL,
                "Output structure at copy 'the record': this match is no record a reader read, so nothing of it was"
                + " kept to copy; it is a value built and dispatched, or bytes matched"));
    }

    // The source reads the input as XML and dispatches its records at record[*] to 'event', whose
    // body is given; more templates follow it
    private static String project(final String eventBody, final String more) {
        return """
                {"name": "copy", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"element": {"name": "events", "omit-if-empty": false, "body": [
                     {"call": {"function": "xml", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "read"}},
                     {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "read"}}]}, "mode": "events"}}
                   ]}}]},
                  %s%s]}
                """.formatted(template("2", "event", "events", "\"path\": \"record[*]\"", eventBody), more);
    }

    private static String template(final String n, final String name, final String mode, final String match,
                                   final String body) {
        return "{\"id\": \"00000000-0000-0000-0000-00000000000" + n + "\", \"name\": \"" + name + "\""
               + (mode == null ? "" : ", \"mode\": \"" + mode + "\"")
               + (match == null ? "" : ", \"match\": {" + match + "}")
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

    private static String call(final String name) {
        return "{\"call-template\": {\"name\": \"" + name + "\", \"with-param\": []}}";
    }

    private static CompiledProject compile(final String project) {
        return Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY,
                FormatRegistry.builder().register(new XmlFormat()).build());
    }

    private static String run(final String input, final String eventBody) {
        return run(compile(project(eventBody, "")), input);
    }

    // The output laid out as written, its declaration dropped
    private static String run(final CompiledProject compiled, final String input) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.runWhole(compiled, input.getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(out, XmlByteSink.Layout.FAITHFUL));
        assertThat(messages).noneMatch(message -> message.severity() == Severity.ERROR
                                                  || message.severity() == Severity.FATAL);
        final String written = out.toString(StandardCharsets.UTF_8);
        return written.substring(written.indexOf("<events"));
    }

    private static List<Message> messages(final CompiledProject compiled, final String input) {
        return Shapeshifter.runWhole(compiled, input.getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream(), XmlByteSink.Layout.FAITHFUL));
    }

    private static CompiledMatch.Path pathOf(final CompiledProject compiled, final String name) {
        for (final CompiledTemplate template : compiled.templates()) {
            if (name.equals(template.template().name())) {
                return (CompiledMatch.Path) template.match();
            }
        }
        throw new AssertionError("no template " + name);
    }
}
