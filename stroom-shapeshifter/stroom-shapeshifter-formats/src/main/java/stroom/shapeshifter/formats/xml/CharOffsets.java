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


package stroom.shapeshifter.formats.xml;

/// Where a character of a region's UTF-8 lies among its bytes. Woodstox reads the region through
/// a decoder (X6: the text is UTF-8, whatever its declaration says) and so places what it reads
/// in characters, as Java counts them; a record is placed in bytes. Places are asked for in
/// order as the reading goes, so the count goes forward from the last place asked, and starts
/// again only for one behind it.
///
/// The bytes are UTF-8, or the decoder would have refused them before a place in them was asked
/// for: a lead byte says how many bytes its character takes, and four of them are two of Java's
/// characters, a surrogate pair.
final class CharOffsets {

    private final byte[] data;
    private final int from;
    private final int to;

    private int bytes;
    private long chars;

    /// The places of a region.
    ///
    /// @param data the bytes
    /// @param from where the region's characters start
    /// @param to   where they end, exclusive
    CharOffsets(final byte[] data, final int from, final int to) {
        this.data = data;
        this.from = from;
        this.to = to;
        this.bytes = from;
    }

    /// Where a character lies.
    ///
    /// @param offset the character's offset from the region's start, as Woodstox counts it
    /// @return its byte's offset in the array, at most the region's end
    int byteAt(final long offset) {
        if (offset < chars) {
            bytes = from;
            chars = 0;
        }
        while (chars < offset && bytes < to) {
            final int lead = data[bytes] & 0xFF;
            if (lead < 0x80) {
                bytes++;
                chars++;
            } else if (lead < 0xE0) {
                bytes += 2;
                chars++;
            } else if (lead < 0xF0) {
                bytes += 3;
                chars++;
            } else {
                bytes += 4;
                chars += 2;
            }
        }
        return Math.min(bytes, to);
    }
}
