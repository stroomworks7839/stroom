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

package stroom.shapeshifter.engine.value;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;

/// Where a stream's bytes come from (design 50 §3): read for a run, and never held by the stream
/// that reads it. A source says whether it can be read from any place any number of times, or
/// once and in order, and how long it is where it knows.
///
/// Three sources are the engine's own: bytes already in memory, which a stream over a held value
/// reads; an input read once in order, which the run's input is where nothing better is handed to
/// it; and a file, which is what an input read in order is copied to for a reader that seeks
/// (S4). A source that seeks over Stroom's stream store is the pipeline's (design 50, 5a).
public interface StreamSource {

    /// A length a source does not know: an input read in order says how long it was only at its
    /// end.
    long UNKNOWN = -1;

    /// How a source can be read.
    ///
    /// @return [Access#SEEKABLE] or [Access#FORWARD]
    Access access();

    /// How many bytes the source holds.
    ///
    /// @return the length, or [#UNKNOWN]
    long length();

    /// A reader of the source from a place in it, to its end. A seekable source opens as often as
    /// it is asked; a forward one is read once, so a place behind what has been read cannot be
    /// opened again, and a reader opened ahead of it passes over the bytes between.
    ///
    /// @param position where to start, from the source's start
    /// @return the reader, which the caller closes
    /// @throws IllegalStateException where a forward source has been read past `position`
    InputStream open(long position);

    /// A source over bytes held: seekable, its length known.
    ///
    /// @param array the bytes, which the source does not copy and nothing may change
    /// @param from  where the source starts in `array`
    /// @param to    where it ends, exclusive
    /// @return the source
    static StreamSource memory(final byte[] array, final int from, final int to) {
        return new Memory(array, from, to);
    }

    /// A source over an input that can be read once, in order.
    ///
    /// @param input the input, read as the source is
    /// @return the source, its length unknown
    static StreamSource forward(final InputStream input) {
        return new Forward(Objects.requireNonNull(input, "input"));
    }

    /// A source over a file: seekable, its length what the file holds when the source is made.
    ///
    /// @param path the file, which nothing may change while the source is read
    /// @return the source
    /// @throws UncheckedIOException where the file's length cannot be read
    static StreamSource file(final Path path) {
        try {
            return new File(path, Files.size(path));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /// How a source can be read.
    enum Access {

        /// From any place, any number of times.
        SEEKABLE,

        /// Once, in order.
        FORWARD
    }

    /// Bytes held: a region of an array, read as often as asked.
    ///
    /// @param array the bytes
    /// @param from  where the region starts
    /// @param to    where it ends, exclusive
    record Memory(byte[] array, int from, int to) implements StreamSource {

        /// A region of an array, checked however it is made.
        ///
        /// @throws IndexOutOfBoundsException where the region is not within the array
        public Memory {
            Objects.checkFromToIndex(from, to, array.length);
        }

        @Override
        public Access access() {
            return Access.SEEKABLE;
        }

        @Override
        public long length() {
            return to - from;
        }

        @Override
        public InputStream open(final long position) {
            if (position < 0 || position > length()) {
                throw new IllegalArgumentException("A source of " + length() + " bytes has no place " + position);
            }
            final int start = from + (int) position;
            return new ByteArrayInputStream(array, start, to - start);
        }

        // Equal as the same bytes held, as a record would not: an array is equal to itself alone
        @Override
        public boolean equals(final Object other) {
            return other instanceof final Memory memory && memory.array == array && memory.from == from
                   && memory.to == to;
        }

        @Override
        public int hashCode() {
            return 31 * (31 * System.identityHashCode(array) + from) + to;
        }

        @Override
        public String toString() {
            return "memory of " + length() + " bytes";
        }
    }

    /// A file, read from any place as often as asked, each reader a channel of its own.
    ///
    /// @param path   the file
    /// @param length how many bytes of it the source holds
    record File(Path path, long length) implements StreamSource {

        /// A file and its length, checked however it is made.
        ///
        /// @throws IllegalArgumentException where the length is negative
        public File {
            Objects.requireNonNull(path, "path");
            if (length < 0) {
                throw new IllegalArgumentException("A file holds a count of bytes, not " + length);
            }
        }

        @Override
        public Access access() {
            return Access.SEEKABLE;
        }

        @Override
        public InputStream open(final long position) {
            if (position < 0 || position > length) {
                throw new IllegalArgumentException("A source of " + length + " bytes has no place " + position);
            }
            final FileChannel channel;
            try {
                channel = FileChannel.open(path, StandardOpenOption.READ);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
            try {
                channel.position(position);
            } catch (final IOException e) {
                try {
                    channel.close();
                } catch (final IOException suppressed) {
                    e.addSuppressed(suppressed);
                }
                throw new UncheckedIOException(e);
            }
            // Closing the reader closes the channel. It stops at the source's length, as a memory
            // source stops at its region's end, however long the file has grown
            return new BoundedInput(Channels.newInputStream(channel), length - position);
        }

        @Override
        public String toString() {
            return "a file of " + length + " bytes";
        }
    }

    /// An input read once, in order: what has been read is gone, so a reader can only be opened
    /// at or after where the last one stopped.
    final class Forward implements StreamSource {

        private final InputStream input;
        private long read;

        /// Which reader is the source's: each one opened supersedes the one before it, which then
        /// refuses to read, since the input it read from has moved on under it.
        private int generation;

        private Forward(final InputStream input) {
            this.input = input;
        }

        @Override
        public Access access() {
            return Access.FORWARD;
        }

        @Override
        public long length() {
            return UNKNOWN;
        }

        @Override
        public InputStream open(final long position) {
            if (position < read) {
                throw new IllegalStateException("This stream is read once, in order, and has been read to byte "
                                                + read + ": byte " + position + " is gone");
            }
            skipTo(position);
            final int mine = ++generation;
            return new InputStream() {
                @Override
                public int read() throws IOException {
                    current(mine);
                    final int b = input.read();
                    if (b >= 0) {
                        Forward.this.read++;
                    }
                    return b;
                }

                @Override
                public int read(final byte[] buffer, final int offset, final int length) throws IOException {
                    current(mine);
                    final int n = input.read(buffer, offset, length);
                    if (n > 0) {
                        Forward.this.read += n;
                    }
                    return n;
                }

                @Override
                public void close() {
                    // The source's input is the run's, closed by whoever handed it over
                }
            };
        }

        // Refuses a reader another has superseded
        private void current(final int reader) throws IOException {
            if (reader != generation) {
                throw new IOException("This reader of an input read in order was superseded by one opened after it");
            }
        }

        // Passes over the bytes before a place, reading them, since an input in order cannot seek
        private void skipTo(final long position) {
            try {
                while (read < position) {
                    final long skipped = input.skip(position - read);
                    if (skipped > 0) {
                        read += skipped;
                    } else if (input.read() >= 0) {
                        read++;
                    } else {
                        return;
                    }
                }
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public String toString() {
            return "an input read in order";
        }
    }
}
