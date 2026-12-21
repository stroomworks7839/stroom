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

package stroom.shapeshifter.pipeline;

import stroom.pipeline.xml.converter.json.JSONParser;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.output.SaxEventSink;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.xml.transform.Templates;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.sax.SAXResult;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamSource;

import static org.assertj.core.api.Assertions.assertThat;

/// JSON copied, and copied through, is what Stroom's `JSONParser` writes for it (design 52 §10.2,
/// C5), so that a Shapeshifter step drops into a pipeline whose stylesheets were written for it:
/// the events alike, and a decoration written as Shapeshifter and as XSLT over the parser's events
/// alike.
class TestJsonCopyParity {

    private static final String JSON_NS = "http://www.w3.org/2013/XSL/json";

    // Every kind of value, empty containers, nesting, escapes and numbers as they were written; an
    // empty string, an empty name and one that must be escaped
    private static final String INPUT = """
            {"people": [
               {"name": "Ann \\u00e9\\n<&>", "id": 1, "score": 1.50, "big": 12345678901234567890,
                "exp": 1E+2, "neg": -0.0, "tags": ["a", [], {}], "ok": true, "no": false, "gone": null},
               {"name": "Bo", "id": 2, "deep": [[1, [2]], {"x": {"y": "z"}}]}],
             "user": {"name": "Cy"}, "empty": {}, "list": [], "n": 7,
             "blank": "", "": 1, "a\\"<&b": 2}""";

    @Test
    void copyingEverythingThroughIsWhatStroomsJsonParserWrites() throws Exception {
        final String project = project(", \"on_no_match\": \"copy\"",
                "{\"id\": \"00000000-0000-0000-0000-000000000002\", \"name\": \"named\", \"body\": []}");

        assertThat(shapeshifter(project)).containsExactlyElementsOf(stroom(INPUT));
    }

    @Test
    void aDecorationIsWhatTheSameXsltWritesOverStroomsJsonParser() throws Exception {
        // Each person replaced by its name copied and a member added; everything else copied as it stood
        final String person = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "person", "mode": "people",
                 "match": {"path": "people[*]"},
                 "body": [{"element": {"name": "map", "namespace": "%1$s", "omit-if-empty": false, "body": [
                   {"copy": {"select": {"parts": [{"capture": {"label": "name"}}]}}},
                   {"element": {"name": "boolean", "namespace": "%1$s", "omit-if-empty": false, "body": [
                     {"attribute": {"name": "key", "omit-if-empty": false, "body": [{"text": "seen"}]}},
                     {"text": "true"}]}}]}}]}""".formatted(JSON_NS);
        final String xslt = """
                <xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:j="%1$s" xmlns="%1$s" exclude-result-prefixes="j">
                  <xsl:template match="node() | @*">
                    <xsl:copy><xsl:apply-templates select="node() | @*"/></xsl:copy>
                  </xsl:template>
                  <xsl:template match="j:array[@key='people']/j:map">
                    <map><xsl:copy-of select="j:string[@key='name']"/><boolean key="seen">true</boolean></map>
                  </xsl:template>
                </xsl:stylesheet>""".formatted(JSON_NS);

        assertThat(shapeshifter(project(", \"on_no_match\": \"copy\"", person)))
                .containsExactlyElementsOf(saxon(xslt, INPUT));
    }

    @Test
    void aRecordCopiedIsWhatCopyOfWritesOverStroomsJsonParser() throws Exception {
        final String person = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "person", "mode": "people",
                 "match": {"path": "people[*]"},
                 "body": [{"element": {"name": "person", "omit-if-empty": false, "body": [
                   {"copy": {"select": {"parts": [{"capture": {"group": 0}}]}}}]}}]}""";
        final String xslt = """
                <xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:j="%s" exclude-result-prefixes="j">
                  <xsl:template match="/">
                    <people><xsl:apply-templates select="j:map/j:array[@key='people']/j:map"/></people>
                  </xsl:template>
                  <xsl:template match="j:map">
                    <person><xsl:copy-of select="."/></person>
                  </xsl:template>
                </xsl:stylesheet>""".formatted(JSON_NS);
        final String project = project("", person).replace("\"body\": [{\"call\"",
                "\"body\": [{\"element\": {\"name\": \"people\", \"omit-if-empty\": false, \"body\": [{\"call\"")
                .replace("\"mode\": \"people\"}}]},", "\"mode\": \"people\"}}]}}]},");

        assertThat(shapeshifter(project)).containsExactlyElementsOf(saxon(xslt, INPUT));
    }

    // The source reads the input as JSON and dispatches it into 'people', the dispatch's further
    // fields given; the templates follow
    private static String project(final String dispatch, final String templates) {
        return """
                {"name": "parity", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                     "name": "read"}},
                     {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "read"}}]},
                       "mode": "people"%s}}]},
                  %s]}
                """.formatted(dispatch, templates);
    }

    private static List<String> shapeshifter(final String project) {
        final EventRecorder events = new EventRecorder();
        final List<Message> messages = Shapeshifter.runWhole(
                Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY,
                        FormatRegistry.builder().register(new JsonFormat()).build()),
                INPUT.getBytes(StandardCharsets.UTF_8), new SaxEventSink(events));
        assertThat(messages).noneMatch(message -> message.severity() == Severity.ERROR
                                                  || message.severity() == Severity.FATAL);
        return events.events();
    }

    // What Stroom's JSONParser writes for the input
    private static List<String> stroom(final String input) throws Exception {
        final EventRecorder events = new EventRecorder();
        final JSONParser parser = new JSONParser(false);
        parser.setContentHandler(events);
        parser.parse(new InputSource(new StringReader(input)));
        return events.events();
    }

    // What a stylesheet writes over Stroom's JSONParser's events for the input
    private static List<String> saxon(final String xslt, final String input) throws Exception {
        final TransformerFactory factory = new net.sf.saxon.TransformerFactoryImpl();
        final Templates templates = factory.newTemplates(new StreamSource(new StringReader(xslt)));
        final EventRecorder events = new EventRecorder();
        templates.newTransformer().transform(new SAXSource(new JSONParser(false), new InputSource(
                new StringReader(input))), new SAXResult(events));
        return events.events();
    }
}
