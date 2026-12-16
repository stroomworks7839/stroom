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

package stroom.shapeshifter.xmlbench;

import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.SaxEventSink;
import stroom.shapeshifter.format.xml.XmlFormat;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.xml.sax.Attributes;
import org.xml.sax.ext.LexicalHandler;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.xml.transform.Templates;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.sax.SAXResult;
import javax.xml.transform.stream.StreamSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/// The scenarios of design 52 §4: what an XSLT author does with a tree, done by the native XML
/// reader's records at a path (design 51 M2) and the context an author keeps in variables (design
/// 51 §6.6), with no axis and no document built.
///
/// Each scenario is a directory of `input.xml`, `transform.xsl`, the stylesheet a Stroom author
/// would write, and `project.json`, the Shapeshifter configuration that reads the input with the
/// XML reader. Saxon and the engine run live against each other and deliver their output as SAX
/// events, which is how Stroom takes either, so the contract is the same events, text coalesced
/// and whitespace between elements dropped; how either lays out bytes is not the question. A
/// copy's events are the node as it stood (design 52 §10.2), so the namespaces each element
/// declares, the namespace of each attribute, comments and processing instructions are compared
/// too: a copy that lost any of them would not be the node. The
/// three are written by `stroom-shapeshifter/tools/xslt-scenarios.py`, where a scenario is edited.
///
/// A wall is a scenario with no configuration: the stylesheet runs, and the idiom has no
/// spelling yet (design 52 §5). A wall fails the day a configuration appears, so a gap closed is
/// promoted rather than left misfiled, as the catalogue's walls are (design 14).
class TestXsltScenarios {

    /// The scenarios that have a spelling, by design 52 §4's number.
    private static final List<String> SCENARIOS = List.of(
            "s01_ancestor_value",
            "s02_depth",
            "s03_parent_name",
            "s04_child_by_name",
            "s04b_single_child",
            "s04c_for_each_single",
            "s05_read_ahead",
            "s06_child_by_place",
            "s07_earlier_sibling",
            "s08_later_sibling",
            "s09_key_lookup",
            "s11_group_by",
            "s12_group_adjacent",
            "s13_sort",
            "s14_count_first",
            "s15_copy_of",
            "s15b_copy_children",
            "s17_any_element",
            "s18_union",
            "s19_parse_and_walk",
            "s20_string_functions");

    /// The scenarios whose spelling is right and whose run is not, each for a defect or a gap
    /// design 52 names. A fault fails the day it is fixed, so that it is promoted to [#SCENARIOS].
    private static final Map<String, String> FAULTS = Map.of("s17b_interleaved", "G3");

    /// The scenarios with no spelling yet, each naming its gap in design 52 §5.
    private static final List<String> WALLS = List.of("s16_identity_override");

    @TestFactory
    List<DynamicTest> everyScenarioDeliversSaxonsEvents() {
        return SCENARIOS.stream()
                .map(name -> DynamicTest.dynamicTest(name, () -> run(name)))
                .toList();
    }

    @TestFactory
    List<DynamicTest> everyFaultIsStillAFault() {
        return FAULTS.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(fault -> DynamicTest.dynamicTest(fault.getKey() + " (" + fault.getValue() + ")",
                        () -> assertThat(catchThrowable(() -> run(fault.getKey())))
                                .as("%s runs as Saxon does now: promote it from FAULTS to SCENARIOS",
                                        fault.getKey())
                                .isInstanceOf(AssertionError.class)
                                .hasMessageContaining("Saxon's events")))
                .toList();
    }

    @TestFactory
    List<DynamicTest> everyWallIsStillAWall() {
        return WALLS.stream()
                .map(name -> DynamicTest.dynamicTest(name + " (gap)", () -> wall(name)))
                .toList();
    }

    private void run(final String name) throws Exception {
        final byte[] input = resource(name, "input.xml");
        final List<String> incumbent = saxon(name, input);
        assertThat(incumbent).as("%s: the stylesheet must write something", name).isNotEmpty();

        final Nodes handler = new Nodes();
        // Held whole, so the engine may seek in it, as Stroom guarantees where a project reads its
        // input twice (design 51 M1)
        final List<Message> messages = Shapeshifter.runWhole(compile(name), input, new SaxEventSink(handler));

        assertThat(messages)
                .as("%s: the configuration must run clean", name)
                .noneMatch(message -> message.severity() == Severity.ERROR
                                      || message.severity() == Severity.FATAL);
        assertThat(handler.done())
                .as("%s: Saxon's events; the run said %s", name, messages)
                .containsExactlyElementsOf(incumbent);
    }

    private void wall(final String name) throws Exception {
        assertThat(saxon(name, resource(name, "input.xml")))
                .as("%s: a wall's stylesheet must run and write something", name)
                .isNotEmpty();
        try (InputStream config = getClass().getResourceAsStream(path(name, "project.json"))) {
            assertThat(config)
                    .as("%s has a configuration now: promote it from WALLS to SCENARIOS", name)
                    .isNull();
        }
    }

    private List<String> saxon(final String name, final byte[] input) throws Exception {
        final TransformerFactory factory = new net.sf.saxon.TransformerFactoryImpl();
        final Templates templates = factory.newTemplates(
                new StreamSource(new ByteArrayInputStream(resource(name, "transform.xsl"))));
        final Nodes handler = new Nodes();
        templates.newTransformer().transform(
                new StreamSource(new ByteArrayInputStream(input)), new SAXResult(handler));
        return handler.done();
    }

    private CompiledProject compile(final String name) throws Exception {
        return Shapeshifter.compile(
                ProjectReader.read(new String(resource(name, "project.json"), StandardCharsets.UTF_8)),
                FunctionRegistry.EMPTY,
                FormatRegistry.builder().register(new XmlFormat()).build());
    }

    private byte[] resource(final String name, final String file) throws Exception {
        try (InputStream in = getClass().getResourceAsStream(path(name, file))) {
            assertThat(in).as("missing resource: %s/%s", name, file).isNotNull();
            return in.readAllBytes();
        }
    }

    private static String path(final String name, final String file) {
        return "/xmlbench/scenarios/" + name + "/" + file;
    }

    /// The parser parity's recording, with what a copy must keep besides: each element's
    /// declarations, in prefix order since their order is no part of the node; each attribute's
    /// namespace; comments; and processing instructions.
    static final class Nodes extends XmlParseParityTest.Recording implements LexicalHandler {

        private final Map<String, String> declared = new TreeMap<>();

        @Override
        public void startPrefixMapping(final String prefix, final String uri) {
            declared.put(prefix, uri);
        }

        @Override
        public void startElement(final String uri, final String localName, final String qName,
                                 final Attributes attributes) {
            final StringBuilder line = new StringBuilder("E ").append(uri).append(' ').append(localName);
            declared.forEach((prefix, bound) -> line.append(" xmlns:").append(prefix).append('=').append(bound));
            declared.clear();
            for (int i = 0; i < attributes.getLength(); i++) {
                line.append(" {").append(attributes.getURI(i)).append('}').append(attributes.getLocalName(i))
                        .append('=').append(attributes.getValue(i));
            }
            element(line.toString());
        }

        @Override
        public void processingInstruction(final String target, final String data) {
            element("P " + target + " " + data);
        }

        @Override
        public void comment(final char[] ch, final int start, final int length) {
            element("C " + new String(ch, start, length));
        }

        @Override
        public void startDTD(final String name, final String publicId, final String systemId) {
        }

        @Override
        public void endDTD() {
        }

        @Override
        public void startEntity(final String name) {
        }

        @Override
        public void endEntity(final String name) {
        }

        @Override
        public void startCDATA() {
        }

        @Override
        public void endCDATA() {
        }
    }
}
