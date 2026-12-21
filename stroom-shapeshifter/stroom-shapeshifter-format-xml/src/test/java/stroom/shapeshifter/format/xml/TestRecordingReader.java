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

import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.format.api.Verbatim;

import com.ctc.wstx.stax.WstxInputFactory;
import org.codehaus.stax2.XMLStreamReader2;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;

import static org.assertj.core.api.Assertions.assertThat;

/// A record kept with the namespace bindings of the levels entered around it.
class TestRecordingReader {

    /// The innermost level's binding of a prefix wins over an outer one's.
    @Test
    void theInnermostBindingOfAPrefixIsKept() throws XMLStreamException {
        assertThat(kept("<a xmlns:x=\"urn:1\"><b xmlns:x=\"urn:2\" xmlns:y=\"urn:y\"><r>t</r></b></a>"))
                .isEqualTo("<r xmlns:x=\"urn:2\" xmlns:y=\"urn:y\">t</r>");
    }

    /// A binding the record declares itself is its own, and not inherited as well.
    @Test
    void aBindingTheRecordDeclaresIsItsOwn() throws XMLStreamException {
        assertThat(kept("<a xmlns:x=\"urn:1\" xmlns=\"urn:d\"><b><r xmlns:x=\"urn:3\">t</r></b></a>"))
                .isEqualTo("<r xmlns=\"urn:d\" xmlns:x=\"urn:3\">t</r>");
    }

    @Test
    void levelsDeclaringNothingGiveNothing() throws XMLStreamException {
        assertThat(kept("<a><b><r><s/></r></b></a>")).isEqualTo("<r><s/></r>");
    }

    // The third element of a document, entered at levels 0 and 1, kept from its start to its end
    private static String kept(final String xml) throws XMLStreamException {
        final XMLStreamReader2 parser = (XMLStreamReader2) new WstxInputFactory()
                .createXMLStreamReader(new StringReader(xml));
        final RecordingReader reader = new RecordingReader(parser, Long.MAX_VALUE, 3);
        int level = 0;
        while (level < 2) {
            if (reader.next() == XMLStreamConstants.START_ELEMENT) {
                reader.declared(level++);
            }
        }
        while (reader.next() != XMLStreamConstants.START_ELEMENT) {
            // to the record
        }
        reader.begin(2);
        int open = 1;
        while (open > 0) {
            final int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                open++;
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                open--;
            }
        }
        final Verbatim record = reader.take();
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        record.writeTo(new XmlByteSink(out, XmlByteSink.Layout.FAITHFUL));
        return out.toString(StandardCharsets.UTF_8);
    }
}
