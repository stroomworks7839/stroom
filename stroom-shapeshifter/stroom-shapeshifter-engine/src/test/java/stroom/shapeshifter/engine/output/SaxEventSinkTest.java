/*
 * Copyright 2016-2026 Crown Copyright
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

package stroom.shapeshifter.engine.output;

import stroom.shapeshifter.engine.OutputSink;

import org.junit.jupiter.api.Test;
import org.xml.sax.Attributes;
import org.xml.sax.ContentHandler;
import org.xml.sax.Locator;
import org.xml.sax.SAXException;
import org.xml.sax.ext.LexicalHandler;
import org.xml.sax.helpers.DefaultHandler;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Design 21 phase 2b: the same structure, spent as events.
class SaxEventSinkTest {

    private final List<String> events = new ArrayList<>();
    private final SaxEventSink sink = new SaxEventSink(new Recorder(events));

    @Test
    void theRootBeginsAndEndsTheDocumentAndDeclarationsScopeToTheirElement() {
        sink.startElement("records", "records:2");
        sink.namespace("xsi", "http://www.w3.org/2001/XMLSchema-instance");
        sink.startAttribute("xsi:schemaLocation");
        sink.write("records:2 file://records-v2.0.xsd");
        sink.endAttribute();
        sink.startElement("record");
        sink.endElement();
        sink.endElement();
        assertThat(events).containsExactly(
                "startDocument",
                "startPrefixMapping  -> records:2",
                "startPrefixMapping xsi -> http://www.w3.org/2001/XMLSchema-instance",
                "startElement {records:2}records records "
                + "[{http://www.w3.org/2001/XMLSchema-instance}schemaLocation=records:2 file://records-v2.0.xsd]",
                "startElement {records:2}record record []",
                "endElement {records:2}record",
                "endElement {records:2}records",
                "endPrefixMapping xsi",
                "endPrefixMapping ",
                "endDocument");
        assertThat(sink.position()).isEqualTo(10);
    }

    @Test
    void contentIsCharactersAndAttributeBytesAreTheValue() {
        sink.startElement("a");
        sink.startAttribute("v");
        final byte[] e = "é".getBytes(StandardCharsets.UTF_8);
        sink.write(e, 0, 1);
        sink.write(e, 1, 1);
        sink.endAttribute();
        sink.write("x < y");
        sink.endElement();
        assertThat(events).containsExactly(
                "startDocument", "startElement {}a a [{}v=é]", "characters \"x < y\"", "endElement {}a", "endDocument");
    }

    /// E38 (ruled 2026-09-04): whitespace an author writes inside an element is delivered as
    /// written, whether or not the element has other text — the byte sink is a serialiser and
    /// applies Saxon's indenting rule; this sink is not, and whatever serialises the events at
    /// the end of the pipeline applies its own, as it does to a stylesheet's text nodes.
    @Test
    void whitespaceInsideAnElementIsDeliveredAsWrittenAndTheSerialiserDecides() {
        sink.startElement("d");
        sink.write("a");
        sink.write(" ");
        sink.write("b");
        sink.write("\n   ");
        sink.startElement("e");
        sink.endElement();
        sink.write("\n   ");
        // f is element-only: its whitespace is delivered all the same.
        sink.startElement("f");
        sink.write("\n      ");
        sink.startElement("g");
        sink.endElement();
        sink.write("\n   ");
        sink.endElement();
        sink.write("\n");
        sink.endElement();
        assertThat(events).containsExactly(
                "startDocument", "startElement {}d d []", "characters \"a\"", "characters \" \"",
                "characters \"b\"", "characters \"\n   \"", "startElement {}e e []", "endElement {}e",
                "characters \"\n   \"", "startElement {}f f []", "characters \"\n      \"",
                "startElement {}g g []", "endElement {}g", "characters \"\n   \"", "endElement {}f",
                "characters \"\n\"", "endElement {}d", "endDocument");
    }

    @Test
    void anUnprefixedAttributeIsInNoNamespaceEvenUnderADefaultNamespace() {
        sink.startElement("a", "urn:a");
        sink.startAttribute("plain");
        sink.write("1");
        sink.endAttribute();
        sink.endElement();
        assertThat(events).contains("startElement {urn:a}a a [{}plain=1]");
    }

    @Test
    void documentLevelWhitespaceIsDroppedAndOtherTextIsRefused() {
        sink.write("\n   ");
        assertThat(events).isEmpty();
        assertThatThrownBy(() -> sink.write("<records>"))
                .isInstanceOf(OutputSink.StructureException.class)
                .hasMessageContaining("outside any element");
    }

    @Test
    void anUnboundPrefixIsRefusedWhenTheElementIsEmitted() {
        sink.startElement("p:a");
        assertThatThrownBy(sink::endElement)
                .isInstanceOf(OutputSink.StructureException.class)
                .hasMessageContaining("prefix 'p'");
    }

    /// A run stopped part way is ended (design 53 W3): each element whose start went out is
    /// closed, innermost first, an open attribute is dropped, and the document is ended.
    @Test
    void endClosesWhatARunLeftOpenAndEndsTheDocument() {
        sink.startElement("a");
        sink.startElement("b");
        sink.write("x");
        sink.startElement("c");
        sink.startAttribute("n");
        sink.write("half");

        sink.end();

        assertThat(events).containsExactly(
                "startDocument",
                "startElement {}a a []",
                "startElement {}b b []",
                "characters \"x\"",
                "endElement {}b",
                "endElement {}a",
                "endDocument");
    }

    /// A run that wrote nothing is given a document all the same, and one that ended its own is
    /// given nothing more.
    @Test
    void endGivesAnEmptyRunADocumentAndAnEndedOneNothing() {
        sink.end();
        assertThat(events).containsExactly("startDocument", "endDocument");

        final List<String> ended = new ArrayList<>();
        final SaxEventSink whole = new SaxEventSink(new Recorder(ended));
        whole.startElement("a");
        whole.endElement();
        whole.end();
        assertThat(ended).containsExactly("startDocument", "startElement {}a a []", "endElement {}a", "endDocument");
    }

    /// An element whose name would not resolve was refused before anything of it went out, so its
    /// end is not sent either: the handler is never given an end without its start, nor a prefix
    /// mapping for an element it never saw (design 53 step 1c's review).
    @Test
    void endSendsNoEndForAnElementWhoseStartWasRefused() {
        sink.startElement("a");
        sink.write("x");
        sink.startElement("p:b");
        sink.namespace("q", "urn:q");
        assertThatThrownBy(sink::endElement).isInstanceOf(OutputSink.StructureException.class);

        sink.end();

        assertThat(events).containsExactly(
                "startDocument", "startElement {}a a []", "characters \"x\"", "endElement {}a", "endDocument");
    }

    /// A handler that has refused an event is not asked again: its refusal was the run's FATAL,
    /// and asking again would say it twice.
    @Test
    void endAsksNothingOfAHandlerThatRefused() {
        final List<String> asked = new ArrayList<>();
        final SaxEventSink refusing = new SaxEventSink(new DefaultHandler() {
            @Override
            public void startElement(final String uri, final String localName, final String qName,
                                     final Attributes atts) throws SAXException {
                throw new SAXException("no");
            }

            @Override
            public void endElement(final String uri, final String localName, final String qName) {
                asked.add("endElement " + qName);
            }

            @Override
            public void endDocument() {
                asked.add("endDocument");
            }
        });
        refusing.startElement("a");
        assertThatThrownBy(() -> refusing.write("x")).isInstanceOf(OutputSink.StructureException.class);

        refusing.end();

        assertThat(asked).isEmpty();
    }

    @Test
    void anAttributeAfterContentIsRefusedByName() {
        sink.startElement("a");
        sink.write("text");
        assertThatThrownBy(() -> sink.startAttribute("late"))
                .isInstanceOf(OutputSink.StructureException.class)
                .hasMessageContaining("'late'");
    }

    /// Design 52 §10.4: a comment and a processing instruction where the output is. Before the
    /// root they start the document; after it, it has ended, and they have no event to be.
    @Test
    void commentsAndProcessingInstructionsAreEventsWhereTheOutputIs() {
        sink.comment("top");
        sink.processingInstruction("pi", "data");
        sink.startElement("a");
        sink.write("x");
        sink.comment("in");
        sink.processingInstruction("p", "");
        sink.endElement();
        sink.comment("after");
        assertThat(events).containsExactly(
                "startDocument", "comment top", "processingInstruction pi data", "startElement {}a a []",
                "characters \"x\"", "comment in", "processingInstruction p ", "endElement {}a", "endDocument");
    }

    /// A binding already in scope is no prefix mapping again (design 52 §10.2).
    @Test
    void aBindingAlreadyInScopeIsNoPrefixMappingAgain() {
        sink.startElement("a", "");
        sink.namespace("x", "urn:x");
        sink.startElement("x:b", "urn:x");
        sink.namespace("x", "urn:x");
        sink.namespace("", "");
        sink.endElement();
        sink.endElement();
        assertThat(events).containsExactly(
                "startDocument", "startPrefixMapping x -> urn:x", "startElement {}a a []",
                "startElement {urn:x}b x:b []", "endElement {urn:x}b", "endElement {}a", "endPrefixMapping x",
                "endDocument");
    }

    /// As in the byte sink, a prefix something on the element names is not bound again; `xml` is
    /// the specification's, and never mapped.
    @Test
    void aPrefixInUseIsNotReboundAndXmlIsNeverMapped() {
        sink.startElement("x:out", "urn:other");
        sink.startElement("x:w", "urn:other");
        assertThatThrownBy(() -> sink.namespace("x", "urn:x"))
                .isInstanceOf(OutputSink.StructureException.class)
                .hasMessage("namespace 'x' = 'urn:x' would rebind a prefix <x:w> already uses for 'urn:other'");
        sink.namespace("xml", "http://www.w3.org/XML/1998/namespace");
        sink.startAttribute("xml:lang");
        sink.write("en");
        sink.endAttribute();
        sink.endElement();
        sink.endElement();
        assertThat(events).containsExactly(
                "startDocument", "startPrefixMapping x -> urn:other", "startElement {urn:other}out x:out []",
                "startElement {urn:other}w x:w [{http://www.w3.org/XML/1998/namespace}lang=en]",
                "endElement {urn:other}w", "endElement {urn:other}out", "endPrefixMapping x", "endDocument");
    }

    /// Before the root, a comment or processing instruction waits for the root to start the
    /// document; with no root there is no document, so nothing starts that would never end.
    @Test
    void whatComesBeforeTheRootWaitsForIt() {
        sink.processingInstruction("p", "d");
        sink.comment("c");
        assertThat(events).isEmpty();
        sink.startElement("a");
        sink.endElement();
        assertThat(events).containsExactly(
                "startDocument", "processingInstruction p d", "comment c", "startElement {}a a []",
                "endElement {}a", "endDocument");
    }

    /// A comment opens an omittable element: it is content.
    @Test
    void aCommentIsContentOfAnOmittableElement() {
        sink.startElement("a", null, true);
        sink.comment("kept");
        sink.endElement();
        assertThat(events).containsExactly(
                "startDocument", "startElement {}a a []", "comment kept", "endElement {}a", "endDocument");
    }

    /// Stroom's filters are content handlers only, so a comment into one is dropped, as Saxon drops
    /// it into a SAX pipeline; a processing instruction is not.
    @Test
    void aHandlerWithoutLexicalEventsLosesTheCommentAndKeepsTheInstruction() {
        final List<String> plain = new ArrayList<>();
        final SaxEventSink toPlain = new SaxEventSink(new DefaultHandler() {
            @Override
            public void processingInstruction(final String target, final String data) {
                plain.add("processingInstruction " + target + " " + data);
            }

            @Override
            public void startElement(final String uri, final String localName, final String qName,
                                     final Attributes atts) {
                plain.add("startElement " + qName);
            }
        });
        toPlain.startElement("a");
        toPlain.comment("gone");
        toPlain.processingInstruction("p", "d");
        toPlain.endElement();
        assertThat(plain).containsExactly("startElement a", "processingInstruction p d");
    }

    @Test
    void aCommentInsideAnAttributeIsRefused() {
        sink.startElement("a");
        sink.startAttribute("v");
        assertThatThrownBy(() -> sink.comment("c"))
                .isInstanceOf(OutputSink.StructureException.class)
                .hasMessageContaining("attribute 'v' is open");
    }

    /// One line per event, in the terms the pipeline module's recorder uses.
    private record Recorder(List<String> into) implements ContentHandler, LexicalHandler {

        @Override
        public void setDocumentLocator(final Locator locator) {
        }

        @Override
        public void startDocument() {
            into.add("startDocument");
        }

        @Override
        public void endDocument() {
            into.add("endDocument");
        }

        @Override
        public void startPrefixMapping(final String prefix, final String uri) {
            into.add("startPrefixMapping " + prefix + " -> " + uri);
        }

        @Override
        public void endPrefixMapping(final String prefix) {
            into.add("endPrefixMapping " + prefix);
        }

        @Override
        public void startElement(final String uri, final String localName, final String qName, final Attributes atts) {
            final List<String> attributes = new ArrayList<>();
            for (int i = 0; i < atts.getLength(); i++) {
                attributes.add("{" + atts.getURI(i) + "}" + atts.getLocalName(i) + "=" + atts.getValue(i));
            }
            into.add("startElement {" + uri + "}" + localName + " " + qName + " " + attributes);
        }

        @Override
        public void endElement(final String uri, final String localName, final String qName) {
            into.add("endElement {" + uri + "}" + localName);
        }

        @Override
        public void characters(final char[] ch, final int start, final int length) {
            into.add("characters \"" + new String(ch, start, length) + "\"");
        }

        @Override
        public void ignorableWhitespace(final char[] ch, final int start, final int length) {
        }

        @Override
        public void processingInstruction(final String target, final String data) {
            into.add("processingInstruction " + target + " " + data);
        }

        @Override
        public void skippedEntity(final String name) {
        }

        @Override
        public void comment(final char[] ch, final int start, final int length) {
            into.add("comment " + new String(ch, start, length));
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
