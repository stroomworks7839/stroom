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

package stroom.shapeshifter.engine.fixture;

import stroom.shapeshifter.engine.value.StreamSource;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/// E1's layout at any size, held nowhere (design 50 §13.2, E8): records, a dictionary, and the
/// dictionary's offset as the file's last eight bytes, each byte made when it is asked for. The
/// source seeks, and counts every byte read from it, so that a run that reads only the header, the
/// trailer and the dictionary can be seen to.
public final class TrailerFile implements StreamSource {

    /// The dictionary at the end, which the configuration reads.
    public static final String DICTIONARY = "name=demo\nversion=3\n";

    /// What [#PROJECT] writes over any file of this layout.
    public static final String OUTPUT = "entry name is demo\nentry version is 3\nheader record\n";

    /// E1's reading of the end, the document holding its input as a stream: the file's size, back
    /// eight bytes, the long read there and the dictionary it points at sliced and dispatched, and
    /// then the header, the file's first record, read from the start, which takes a seek. The
    /// records between are left where they lie. One file, `scenarios/trailer_seek/project.json`
    /// among the fixtures, which the pipeline's E8 over Stroom's store reads too.
    public static final String PROJECT = FixtureLedger.text("scenarios/trailer_seek/project.json");

    // One record, repeated to fill all of the file before the dictionary
    private static final byte[] RECORD = "record\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] DICTIONARY_BYTES = DICTIONARY.getBytes(StandardCharsets.US_ASCII);

    private final long length;
    private final long dictionaryAt;
    private final byte[] trailer;
    private long read;

    /// A file of a length.
    ///
    /// @param length how many bytes it holds, the dictionary and the trailer among them
    public TrailerFile(final long length) {
        if (length < DICTIONARY_BYTES.length + Long.BYTES) {
            throw new IllegalArgumentException("A trailer file holds at least its dictionary and trailer");
        }
        this.length = length;
        this.dictionaryAt = length - Long.BYTES - DICTIONARY_BYTES.length;
        this.trailer = ByteBuffer.allocate(Long.BYTES).order(ByteOrder.LITTLE_ENDIAN).putLong(dictionaryAt).array();
    }

    @Override
    public Access access() {
        return Access.SEEKABLE;
    }

    @Override
    public long length() {
        return length;
    }

    @Override
    public InputStream open(final long position) {
        // A place outside the file refused, as a stored part refuses one
        if (position < 0 || position > length) {
            throw new IllegalArgumentException("A source of " + length + " bytes has no place " + position);
        }
        return new Reader(position);
    }

    /// How many bytes have been read from the file, by every reader of it.
    ///
    /// @return the bytes read
    public long read() {
        return read;
    }

    /// The byte at a place in the file.
    ///
    /// @param place where, from the file's start
    /// @return the byte
    public byte at(final long place) {
        if (place < dictionaryAt) {
            return RECORD[(int) (place % RECORD.length)];
        }
        if (place < length - Long.BYTES) {
            return DICTIONARY_BYTES[(int) (place - dictionaryAt)];
        }
        return trailer[(int) (place - (length - Long.BYTES))];
    }

    // A reader from a place to the end, each byte it gives counted
    private final class Reader extends InputStream {

        private long place;

        private Reader(final long place) {
            this.place = place;
        }

        @Override
        public int read() {
            if (place >= length) {
                return -1;
            }
            read++;
            return at(place++) & 0xFF;
        }

        @Override
        public int read(final byte[] buffer, final int offset, final int count) {
            if (count == 0) {
                return 0;
            }
            if (place >= length) {
                return -1;
            }
            final int n = (int) Math.min(count, length - place);
            for (int i = 0; i < n; i++) {
                buffer[offset + i] = at(place++);
            }
            read += n;
            return n;
        }

        @Override
        public long skip(final long n) {
            // Passed over, not read
            final long skipped = Math.max(0, Math.min(n, length - place));
            place += skipped;
            return skipped;
        }

        @Override
        public int available() {
            return (int) Math.min(Integer.MAX_VALUE, length - place);
        }
    }
}
