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

import stroom.shapeshifter.format.api.Records;

import com.ctc.wstx.exc.WstxEOFException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import javax.xml.stream.Location;
import javax.xml.stream.XMLStreamException;

import static org.assertj.core.api.Assertions.assertThat;

/// What XML that cannot be read is said as: placed in bytes and lines, never in Woodstox's rows and
/// columns of characters.
class TestXmlPlaces {

    @Test
    void aProblemAtAByteIsPlacedInItsLine() throws IOException {
        final Utf8Reader characters = read("ab\ncd");

        assertThat(XmlPlaces.cannotReadAt(characters, 4, "a reason"))
                .startsWith("the XML cannot be read at byte 4 of its content (line 2")
                .endsWith("): a reason");
        assertThat(XmlPlaces.cannotRead("a reason")).isEqualTo("the XML cannot be read: a reason");
    }

    /// Woodstox's rows and columns are taken off what it said, which is placed in bytes instead.
    @Test
    void woodstoxsPlaceIsTakenOffWhatItSaid() {
        final XMLStreamException e = new XMLStreamException(
                "Unexpected character 'x'\n at [row,col {unknown-source}]: [3,7]");

        assertThat(XmlPlaces.why(e)).isEqualTo("Unexpected character 'x'");
        assertThat(XmlPlaces.why(new XMLStreamException("no place"))).isEqualTo("no place");
    }

    @Test
    void aFaultWithNoPlaceIsNowhereAndOneWithAPlaceIsItsByte() throws IOException {
        final Utf8Reader characters = read("ab\ncd");

        assertThat(XmlPlaces.byteOf(characters, null)).isEqualTo(Records.NOWHERE);
        assertThat(XmlPlaces.byteOf(characters, at(-1))).isEqualTo(Records.NOWHERE);
        assertThat(XmlPlaces.byteOf(characters, at(3))).isEqualTo(3);
    }

    /// Running out in a prolog or epilog, after nothing but whitespace, is between documents;
    /// running out in markup, or with Woodstox saying anything else, is not.
    @Test
    void runningOutBetweenDocumentsIsOnlyAfterTheLastMarkup() throws IOException {
        final WstxEOFException prolog = new WstxEOFException("Unexpected EOF in prolog", at(0));
        final WstxEOFException epilog = new WstxEOFException("Unexpected EOF in epilog", at(0));
        final WstxEOFException inTag = new WstxEOFException("Unexpected EOF in start tag", at(0));

        assertThat(XmlPlaces.betweenDocuments(prolog, read("<a/>\n "))).isTrue();
        assertThat(XmlPlaces.betweenDocuments(epilog, read("<a/>\n "))).isTrue();
        assertThat(XmlPlaces.betweenDocuments(inTag, read("<a/>\n "))).isFalse();
        assertThat(XmlPlaces.betweenDocuments(prolog, read("<a/><b"))).isFalse();
    }

    // The characters of a text, all read, so that every byte of it can be placed
    private static Utf8Reader read(final String text) throws IOException {
        final Utf8Reader characters = new Utf8Reader(
                new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), false, 1024);
        final char[] buffer = new char[64];
        while (characters.read(buffer, 0, buffer.length) >= 0) {
            // read for the placing
        }
        return characters;
    }

    // A place in characters, as Woodstox gives one
    private static Location at(final int offset) {
        return new Location() {
            @Override
            public int getLineNumber() {
                return -1;
            }

            @Override
            public int getColumnNumber() {
                return -1;
            }

            @Override
            public int getCharacterOffset() {
                return offset;
            }

            @Override
            public String getPublicId() {
                return null;
            }

            @Override
            public String getSystemId() {
                return null;
            }
        };
    }
}
