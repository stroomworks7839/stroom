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

import java.util.regex.Pattern;
import javax.xml.stream.Location;
import javax.xml.stream.XMLStreamException;

/// What XML that cannot be read is said as, and where it is placed: in bytes of the region's
/// content, never Woodstox's rows and columns of characters, which are the text decoded rather
/// than the bytes a reading is placed in.
final class XmlPlaces {

    // Woodstox's account of where a fault is, which the problem gives in bytes, not characters
    private static final Pattern PLACE = Pattern.compile("\\s*at \\[row,col[^\\]]*\\]: \\[\\d+,\\d+\\]$");

    private XmlPlaces() {
    }

    /// Why the XML cannot be read at a byte, the byte placed in its line and column too.
    ///
    /// @param characters the region's characters, which place the byte
    /// @param at         the byte, from the region's start
    /// @param why        why, ending the sentence
    /// @return the problem
    static String cannotReadAt(final Utf8Reader characters, final long at, final String why) {
        return "the XML cannot be read at byte " + at + " of its content (" + characters.place(at) + "): " + why;
    }

    /// Why the XML cannot be read, where nothing places it.
    ///
    /// @param why why, ending the sentence
    /// @return the problem
    static String cannotRead(final String why) {
        return "the XML cannot be read: " + why;
    }

    /// What Woodstox said of a fault, without its place, which the problem gives in bytes.
    ///
    /// @param e the fault
    /// @return what it said
    static String why(final XMLStreamException e) {
        return PLACE.matcher(String.valueOf(e.getMessage())).replaceFirst("");
    }

    /// The byte a fault's place is at, or [Records#NOWHERE] where Woodstox gave none.
    ///
    /// @param characters the region's characters, which place their offsets among its bytes
    /// @param at         the fault's place, or null
    /// @return the byte, from the region's start
    static long byteOf(final Utf8Reader characters, final Location at) {
        return at == null || at.getCharacterOffset() < 0 ? Records.NOWHERE : characters.byteAt(at.getCharacterOffset());
    }

    /// Whether Woodstox ran out where one document may end and another start: in a prolog or
    /// epilog, its words, and with nothing after the last markup but whitespace. An input cut short
    /// in a start tag, a declaration, a comment or an instruction ends otherwise.
    ///
    /// @param e          where Woodstox ran out
    /// @param characters the region's characters
    /// @return true where it is between documents
    static boolean betweenDocuments(final WstxEOFException e, final Utf8Reader characters) {
        final String said = String.valueOf(e.getMessage());
        return (said.contains("EOF in prolog") || said.contains("EOF in epilog")) && characters.endsBetweenMarkup();
    }
}
