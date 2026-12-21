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

package stroom.shapeshifter.pipeline.preview;

import stroom.shapeshifter.engine.value.StreamSource;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;

/// What the editor's Run of a stored record or a file chosen runs over (design 50 phase 5, 5c):
/// the record as a source, read whole by the run however long it is, and the head of it that is
/// shown, no more than the viewer would fetch (Q-T3).
///
/// A record the store can seek in is read where it lies, its head read again from the start; one
/// it cannot is read once in order, its head kept to be read first, and its length counted as the
/// run reads it.
final class SampleSource {

    private final StreamSource source;
    private final byte[] shown;
    private final Counted counted;

    private SampleSource(final StreamSource source, final byte[] shown, final Counted counted) {
        this.source = source;
        this.shown = shown;
        this.counted = counted;
    }

    /// A source that seeks, and as much of its head as is shown.
    ///
    /// @param source    the record, its length known
    /// @param shownUpTo the most of it shown
    /// @return what the run runs over
    /// @throws UncheckedIOException where the head cannot be read
    static SampleSource over(final StreamSource source, final long shownUpTo) {
        try (final InputStream head = source.open(0)) {
            return new SampleSource(source, StreamSamples.readUpTo(head, shownUpTo), null);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /// An input read once in order, and as much of its head as is shown: what is read of it to be
    /// shown is read again by the run, ahead of the rest.
    ///
    /// @param input     the record, which the caller closes
    /// @param shownUpTo the most of it shown
    /// @return what the run runs over
    /// @throws UncheckedIOException where the head cannot be read
    static SampleSource inOrder(final InputStream input, final long shownUpTo) {
        final byte[] read;
        try {
            read = input.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, shownUpTo + 1));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
        final byte[] head = read.length > shownUpTo
                ? Arrays.copyOf(read, StreamSamples.characterEnd(Arrays.copyOf(read, (int) shownUpTo)))
                : read;
        final Counted rest = new Counted(input, read.length, read.length <= shownUpTo);
        final InputStream all = new SequenceInputStream(new ByteArrayInputStream(read), rest);
        return new SampleSource(StreamSource.forward(all), head, rest);
    }

    /// A sample held whole, every byte of it shown.
    ///
    /// @param bytes the sample
    /// @return what the run runs over
    static SampleSource held(final byte[] bytes) {
        return new SampleSource(StreamSource.memory(bytes, 0, bytes.length), bytes, null);
    }

    /// @return the record, for the run to read
    StreamSource source() {
        return source;
    }

    /// @return the head of the record that is shown
    byte[] shown() {
        return shown;
    }

    /// How long the record is: known for one that seeks, and for one read in order, how much the
    /// run has read of it.
    ///
    /// @return its length in bytes
    long length() {
        return counted == null
                ? source.length()
                : counted.count;
    }

    /// Whether the record's length is known before a run reads it: for one that seeks, or one
    /// read in order whose head was all of it.
    ///
    /// @return true where [#length()] is the record's length before the run
    boolean lengthKnown() {
        return counted == null || counted.ended;
    }

    // An input that counts what is read of it, beyond what was read before it was wrapped
    private static final class Counted extends FilterInputStream {

        private final boolean ended;
        private long count;

        // The input, what was read of it before, and whether that was all of it
        private Counted(final InputStream in, final long count, final boolean ended) {
            super(in);
            this.count = count;
            this.ended = ended;
        }

        @Override
        public int read() throws IOException {
            final int b = super.read();
            if (b >= 0) {
                count++;
            }
            return b;
        }

        @Override
        public int read(final byte[] buffer, final int offset, final int length) throws IOException {
            final int n = super.read(buffer, offset, length);
            if (n > 0) {
                count += n;
            }
            return n;
        }

        @Override
        public long skip(final long n) throws IOException {
            final long skipped = super.skip(n);
            count += Math.max(0, skipped);
            return skipped;
        }

        @Override
        public void close() {
            // The input is the caller's
        }
    }
}
