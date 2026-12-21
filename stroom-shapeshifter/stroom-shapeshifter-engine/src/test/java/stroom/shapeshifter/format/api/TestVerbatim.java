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

package stroom.shapeshifter.format.api;

import stroom.shapeshifter.engine.output.OutputSink;
import stroom.shapeshifter.engine.output.SaxEventSink;
import stroom.shapeshifter.engine.output.XmlByteSink;

import org.junit.jupiter.api.Test;
import org.xml.sax.Attributes;
import org.xml.sax.ext.DefaultHandler2;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// A record kept as it stood, written again the same to either sink (design 52 §10.2).
class TestVerbatim {

    @Test
    void aRecordIsWrittenAsItStoodToTheByteSink() {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final XmlByteSink sink = new XmlByteSink(out, XmlByteSink.Layout.FAITHFUL);

        record().writeTo(sink);

        assertThat(out.toString(StandardCharsets.UTF_8))
                .isEqualTo("<e xmlns=\"urn:d\" xmlns:x=\"urn:x\" x:k=\"a&lt;b\">t<!--c--><?p d?><f/></e>");
        assertThat(record().size()).isEqualTo(10);
    }

    @Test
    void aRecordIsTheSameEventsToTheEventSink() {
        final List<String> events = new ArrayList<>();
        final OutputSink sink = new SaxEventSink(new DefaultHandler2() {
            @Override
            public void startPrefixMapping(final String prefix, final String uri) {
                events.add("ns " + prefix + "=" + uri);
            }

            @Override
            public void startElement(final String uri, final String localName, final String qName,
                                     final Attributes atts) {
                final StringBuilder line = new StringBuilder("start {" + uri + "}" + localName);
                for (int i = 0; i < atts.getLength(); i++) {
                    line.append(" {").append(atts.getURI(i)).append('}').append(atts.getLocalName(i))
                            .append('=').append(atts.getValue(i));
                }
                events.add(line.toString());
            }

            @Override
            public void characters(final char[] ch, final int start, final int length) {
                events.add("text " + new String(ch, start, length));
            }

            @Override
            public void comment(final char[] ch, final int start, final int length) {
                events.add("comment " + new String(ch, start, length));
            }

            @Override
            public void processingInstruction(final String target, final String data) {
                events.add("pi " + target + " " + data);
            }

            @Override
            public void endElement(final String uri, final String localName, final String qName) {
                events.add("end " + localName);
            }
        });

        record().writeTo(sink);

        assertThat(events).containsExactly(
                "ns =urn:d", "ns x=urn:x", "start {urn:d}e {urn:x}k=a<b", "text t", "comment c", "pi p d",
                "start {urn:d}f", "end f", "end e");
    }

    /// A child copied by its label has the record's bindings it does not declare itself; one it
    /// declares is its own. Children of other names, and what lies between, are not copied.
    @Test
    void childrenOfALabelAreCopiedWithTheirBindings() {
        final Verbatim kept = new Verbatim();
        kept.startElement("r", "");
        kept.namespace("x", "urn:x");
        kept.namespace("y", "urn:y");
        kept.text("before");
        kept.startElement("c", "");
        kept.namespace("x", "urn:x2");
        kept.startElement("x:g", "urn:x2");
        kept.endElement();
        kept.endElement();
        kept.startElement("other", "");
        kept.startElement("c", "");
        kept.endElement();
        kept.endElement();
        kept.comment("between");
        kept.startElement("y:c", "urn:y");
        kept.endElement();
        kept.text("after");
        kept.endElement();

        assertThat(childrenOf(kept, "c")).isEqualTo(
                "<w><c xmlns:x=\"urn:x2\" xmlns:y=\"urn:y\"><x:g/></c><y:c xmlns:y=\"urn:y\" xmlns:x=\"urn:x\"/></w>");
        assertThat(childrenOf(kept, "#text")).isEqualTo("<w>beforeafter</w>");
        assertThat(childrenOf(kept, "none")).isEqualTo("<w/>");
    }

    /// An attribute copied by its label brings its prefix's binding; a record that is not an
    /// element has no children to copy.
    @Test
    void attributesOfALabelLandOnTheOpenElement() {
        assertThat(childrenOf(record(), "@k")).isEqualTo("<w xmlns:x=\"urn:x\" x:k=\"a&lt;b\"/>");
        final Verbatim attribute = new Verbatim();
        attribute.attribute("k", "v");
        assertThat(childrenOf(attribute, "k")).isEqualTo("<w/>");
    }

    /// An element's end alone, one event, which ends the element written before it.
    @Test
    void anEndTagIsOneEventEndingTheElementBeforeIt() {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final XmlByteSink sink = new XmlByteSink(out, XmlByteSink.Layout.FAITHFUL);
        final Verbatim start = new Verbatim();
        start.startElement("e", "");
        start.text("t");
        final Verbatim end = Verbatim.endTag();

        start.writeTo(sink);
        end.writeTo(sink);

        assertThat(end.size()).isEqualTo(1);
        assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("<e>t</e>");
    }

    private static String childrenOf(final Verbatim kept, final String label) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final XmlByteSink sink = new XmlByteSink(out, XmlByteSink.Layout.FAITHFUL);
        sink.startElement("w");
        kept.writeChildrenTo(sink, label);
        sink.endElement();
        return out.toString(StandardCharsets.UTF_8);
    }

    // <e xmlns="urn:d" xmlns:x="urn:x" x:k="a<b">t<!--c--><?p d?><f/></e>, as a reader keeps it, its
    // default namespace declared twice, by its own name and as a binding in scope
    private static Verbatim record() {
        final Verbatim kept = new Verbatim();
        kept.startElement("e", "urn:d");
        kept.namespace("", "urn:d");
        kept.namespace("x", "urn:x");
        kept.attribute("x:k", "a<b");
        kept.text("t");
        kept.comment("c");
        kept.processingInstruction("p", "d");
        kept.startElement("f", "urn:d");
        kept.endElement();
        kept.endElement();
        return kept;
    }
}
