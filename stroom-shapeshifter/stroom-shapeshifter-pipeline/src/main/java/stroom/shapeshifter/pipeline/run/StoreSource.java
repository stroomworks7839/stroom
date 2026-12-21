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

package stroom.shapeshifter.pipeline.run;

import stroom.data.store.api.SegmentInputStream;
import stroom.shapeshifter.engine.value.StreamSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.Optional;

/// A part of a stream in Stroom's store as a source (design 50 phase 5, step 5a): the bytes of the
/// segments its segment stream includes, read from any place as often as asked, since the store
/// seeks its data however it is compressed.
///
/// Every reader opened reads the one segment stream, each from a place of its own: the source
/// moves the stream to a reader's place when the reader that reads is not the one that read last,
/// so readers taking turns cost a seek a turn and a reader alone costs none. A reader skips by
/// moving its place, reading nothing.
///
/// The segment stream is the caller's, which closes it when the source's readers are done; closing
/// a reader leaves it open. While the source is read, nothing else may read the segment stream, nor
/// another part the same provider opened, which reads the same data: a reader alone does not seek
/// before each read, and would read on from wherever such a read had left the data.
public final class StoreSource implements StreamSource {

    private final SegmentInputStream part;
    private final long length;

    /// Where the segment stream was left by the last read, or -1 where no read has been made, so
    /// that the first is sought however the stream was handed over.
    private long left = -1;

    private StoreSource(final SegmentInputStream part, final long length) {
        this.part = part;
        this.length = length;
    }

    /// A source over a stored part, where its segment stream can seek.
    ///
    /// @param part the part's segment stream, its segments included as they are to be read, which
    ///             the caller closes once the source is done with
    /// @return the source, or empty where the stream cannot seek and is to be read in order
    /// @throws UncheckedIOException where the included segments' size cannot be read
    public static Optional<StreamSource> of(final SegmentInputStream part) {
        Objects.requireNonNull(part, "part");
        if (!part.canSeek()) {
            return Optional.empty();
        }
        try {
            return Optional.of(new StoreSource(part, part.includedSize()));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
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
        if (position < 0 || position > length) {
            throw new IllegalArgumentException("A source of " + length + " bytes has no place " + position);
        }
        return new Reader(position);
    }

    // Reads for a reader at a place, moving the segment stream there first where another reader
    // left it elsewhere, and never past the source's end
    private synchronized int readAt(final long position,
                                    final byte[] buffer,
                                    final int offset,
                                    final int count) throws IOException {
        final int wanted = (int) Math.min(count, length - position);
        if (wanted <= 0) {
            return count == 0 ? 0 : -1;
        }
        if (left != position) {
            part.seek(position);
        }
        final int read = part.read(buffer, offset, wanted);
        left = read > 0 ? position + read : -1;
        return read;
    }

    @Override
    public String toString() {
        return "a stored part of " + length + " bytes";
    }

    // A reader of the source from a place of its own
    private final class Reader extends InputStream {

        private final byte[] one = new byte[1];
        private long position;

        private Reader(final long position) {
            this.position = position;
        }

        @Override
        public int read() throws IOException {
            final int read = read(one, 0, 1);
            return read > 0 ? one[0] & 0xff : -1;
        }

        @Override
        public int read(final byte[] buffer, final int offset, final int count) throws IOException {
            Objects.checkFromIndexSize(offset, count, buffer.length);
            final int read = readAt(position, buffer, offset, count);
            if (read > 0) {
                position += read;
            }
            return read;
        }

        // Moves the place on, reading nothing: the next read seeks there
        @Override
        public long skip(final long count) {
            final long skipped = Math.max(0, Math.min(count, length - position));
            position += skipped;
            return skipped;
        }

        @Override
        public int available() {
            return (int) Math.min(Integer.MAX_VALUE, length - position);
        }

        @Override
        public void close() {
            // The segment stream is the caller's, read by every reader of the source
        }
    }
}
