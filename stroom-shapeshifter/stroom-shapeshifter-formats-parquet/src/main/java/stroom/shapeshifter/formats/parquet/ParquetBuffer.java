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

package stroom.shapeshifter.formats.parquet;

import org.apache.parquet.ParquetReadOptions;
import org.apache.parquet.conf.PlainParquetConfiguration;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.io.InputFile;
import org.apache.parquet.io.SeekableInputStream;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Objects;

/// A region of the engine's buffer as the file parquet-java reads (design 42 §9d, 2a). Parquet is
/// read from its end, the footer first, and then by seeking to the column chunks it names, so a
/// reader needs a file it can seek in; the engine holds the whole region (ruling 5's
/// whole-buffer first), so the file is that region, read in place, and no Hadoop `FileSystem` is
/// involved.
// Not final, so that a test can have opening it fail as a codec's native library failing to load does
class ParquetBuffer implements InputFile {

    private final byte[] data;
    private final int from;
    private final int to;

    /// @param data The bytes, which are not changed.
    /// @param from Where the file starts in `data`.
    /// @param to   Where it ends, exclusive.
    /// @throws IndexOutOfBoundsException where the region is not within `data`: a fault of the
    ///                                   caller's, refused here rather than as a file that
    ///                                   cannot be read.
    ParquetBuffer(final byte[] data, final int from, final int to) {
        Objects.checkFromToIndex(from, to, data.length);
        this.data = data;
        this.from = from;
        this.to = to;
    }

    /// The file opened for reading, its footer read. Its options are parquet-java's plain
    /// configuration, not Hadoop's: Hadoop's `Configuration` loads its defaults from XML through
    /// Woodstox, which `stroom-hadoop`'s non-transitive classpath does not carry and a file in
    /// memory has no use for. Its pages are decompressed by [ParquetCodecs], for the same reason.
    ///
    /// @return The reader, which the caller closes.
    /// @throws IOException where the file is no Parquet file, or its footer cannot be read.
    ParquetFileReader open() throws IOException {
        return ParquetFileReader.open(this, ParquetReadOptions.builder(new PlainParquetConfiguration())
                .withCodecFactory(ParquetCodecs.CODECS)
                .build());
    }

    // What parquet-java calls the file in what it says of it
    @Override
    public String toString() {
        return "the content";
    }

    @Override
    public long getLength() {
        return to - from;
    }

    @Override
    public SeekableInputStream newStream() {
        return new Stream();
    }

    /// A reading of the region with a place of its own, as many as parquet-java opens.
    private final class Stream extends SeekableInputStream {

        private int position = from;

        @Override
        public long getPos() {
            return position - from;
        }

        @Override
        public void seek(final long newPos) throws EOFException {
            if (newPos < 0 || newPos > to - from) {
                throw new EOFException("Seek to " + newPos + " in a file of " + (to - from) + " bytes");
            }
            position = from + (int) newPos;
        }

        @Override
        public int read() {
            return position < to
                    ? data[position++] & 0xFF
                    : -1;
        }

        @Override
        public int read(final byte[] bytes, final int offset, final int length) {
            if (length == 0) {
                return 0;
            }
            if (position >= to) {
                return -1;
            }
            final int count = Math.min(length, to - position);
            System.arraycopy(data, position, bytes, offset, count);
            position += count;
            return count;
        }

        @Override
        public void readFully(final byte[] bytes) throws EOFException {
            readFully(bytes, 0, bytes.length);
        }

        @Override
        public void readFully(final byte[] bytes, final int start, final int length) throws EOFException {
            if (length > to - position) {
                throw new EOFException("Read of " + length + " bytes with " + (to - position) + " left");
            }
            System.arraycopy(data, position, bytes, start, length);
            position += length;
        }

        @Override
        public int read(final ByteBuffer buffer) {
            if (!buffer.hasRemaining()) {
                return 0;
            }
            if (position >= to) {
                return -1;
            }
            final int count = Math.min(buffer.remaining(), to - position);
            buffer.put(data, position, count);
            position += count;
            return count;
        }

        @Override
        public void readFully(final ByteBuffer buffer) throws EOFException {
            final int length = buffer.remaining();
            if (length > to - position) {
                throw new EOFException("Read of " + length + " bytes with " + (to - position) + " left");
            }
            buffer.put(data, position, length);
            position += length;
        }
    }
}
