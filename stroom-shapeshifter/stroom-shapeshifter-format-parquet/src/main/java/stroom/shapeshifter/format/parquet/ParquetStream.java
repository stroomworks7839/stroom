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



package stroom.shapeshifter.format.parquet;

import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.apache.parquet.io.SeekableInputStream;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;

/// A stream that seeks, as the file parquet-java reads (design 50 S4, step 1d): a file a stream
/// read in order was copied to, and Stroom's stream store from phase 5. Nothing of it is held: the
/// footer is read from the end, then each column chunk from where the footer places it, each seek
/// opening the stream again at its place. A source that fails to read is thrown as an
/// [UncheckedIOException], which parquet-java passes through and cannot take for a file that is not
/// Parquet: it is the input's failure, and ends the run.
final class ParquetStream extends ParquetInput {

    /// How much is read at a time into a buffer that has no array of its own.
    private static final int CHUNK = 64 * 1024;

    private final TypedValue.Stream stream;

    /// A stream as a file.
    ///
    /// @param stream the stream, whose source seeks and whose length is known
    /// @throws IllegalArgumentException where its source does not seek, or its length is unknown
    ParquetStream(final TypedValue.Stream stream) {
        if (stream.source().access() != StreamSource.Access.SEEKABLE || stream.length() == StreamSource.UNKNOWN) {
            throw new IllegalArgumentException("Parquet is read by seeking, in a stream of known length, not in "
                                               + stream);
        }
        this.stream = stream;
    }

    @Override
    public long getLength() {
        return stream.length();
    }

    @Override
    public SeekableInputStream newStream() {
        return new Reading();
    }

    /// A reading of the stream with a place of its own, as many as parquet-java opens.
    private final class Reading extends SeekableInputStream {

        private long position;
        /// The stream opened at the place, or null until it is read there.
        private InputStream in;
        /// What a single byte is read into.
        private final byte[] one = new byte[1];
        /// What a buffer with no array of its own is read through, made the first time one is.
        private byte[] chunk;

        @Override
        public long getPos() {
            return position;
        }

        @Override
        public void seek(final long newPos) throws IOException {
            if (newPos < 0 || newPos > getLength()) {
                throw new EOFException("Seek to " + newPos + " in a file of " + getLength() + " bytes");
            }
            // A seek to where the reading is costs nothing, as parquet-java often asks for one
            if (newPos != position) {
                close();
                position = newPos;
            }
        }

        @Override
        public int read() throws IOException {
            return read(one, 0, 1) < 0
                    ? -1
                    : one[0] & 0xFF;
        }

        @Override
        public int read(final byte[] bytes, final int offset, final int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            if (position >= getLength()) {
                return -1;
            }
            final int count;
            try {
                count = in().read(bytes, offset, length);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
            if (count > 0) {
                position += count;
            }
            return count;
        }

        @Override
        public void readFully(final byte[] bytes) throws IOException {
            readFully(bytes, 0, bytes.length);
        }

        @Override
        public void readFully(final byte[] bytes, final int start, final int length) throws IOException {
            if (length > getLength() - position) {
                throw new EOFException("Read of " + length + " bytes with " + (getLength() - position) + " left");
            }
            int done = 0;
            while (done < length) {
                final int count = read(bytes, start + done, length - done);
                if (count < 0) {
                    throw new EOFException("The stream ended " + done + " bytes into a read of " + length);
                }
                done += count;
            }
        }

        @Override
        public int read(final ByteBuffer buffer) throws IOException {
            if (!buffer.hasRemaining()) {
                return 0;
            }
            if (buffer.hasArray()) {
                final int count = read(buffer.array(), buffer.arrayOffset() + buffer.position(), buffer.remaining());
                if (count > 0) {
                    buffer.position(buffer.position() + count);
                }
                return count;
            }
            if (chunk == null) {
                chunk = new byte[CHUNK];
            }
            final int count = read(chunk, 0, Math.min(buffer.remaining(), CHUNK));
            if (count > 0) {
                buffer.put(chunk, 0, count);
            }
            return count;
        }

        @Override
        public void readFully(final ByteBuffer buffer) throws IOException {
            final int length = buffer.remaining();
            if (length > getLength() - position) {
                throw new EOFException("Read of " + length + " bytes with " + (getLength() - position) + " left");
            }
            while (buffer.hasRemaining()) {
                if (read(buffer) < 0) {
                    throw new EOFException("The stream ended " + (length - buffer.remaining())
                                           + " bytes into a read of " + length);
                }
            }
        }

        @Override
        public void close() throws IOException {
            if (in != null) {
                final InputStream open = in;
                in = null;
                open.close();
            }
        }

        // The stream opened at the place, the first time it is read there
        private InputStream in() {
            if (in == null) {
                in = stream.slice(position, StreamSource.UNKNOWN).open();
            }
            return in;
        }
    }
}
