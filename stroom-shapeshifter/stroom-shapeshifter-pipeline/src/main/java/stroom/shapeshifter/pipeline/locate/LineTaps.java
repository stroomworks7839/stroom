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

package stroom.shapeshifter.pipeline.locate;

import stroom.shapeshifter.engine.value.StreamSource;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/// Where a [LineIndex] sees a run's input: a source that seeks, each reader of it watched
/// ([Watched]), and an input read once in order, counted as it passes ([Counting]).
final class LineTaps {

    private LineTaps() {
    }

    /// A source that seeks, as the run reads it: still one that seeks, of the same length, each
    /// reader of it watched by the index.
    static final class Watched implements StreamSource {

        private final LineIndex index;
        private final StreamSource source;

        Watched(final LineIndex index, final StreamSource source) {
            this.index = index;
            this.source = source;
        }

        @Override
        public Access access() {
            return source.access();
        }

        @Override
        public long length() {
            return source.length();
        }

        @Override
        public InputStream open(final long position) {
            return new Watching(index, source.open(position), position);
        }

        @Override
        public String toString() {
            return source.toString();
        }
    }

    /// A reader of a source that seeks, what it reads told to the index with where it read it,
    /// unless it was counted already.
    private static final class Watching extends FilterInputStream {

        private final LineIndex index;
        private final byte[] one = new byte[1];
        private long at;

        private Watching(final LineIndex index, final InputStream in, final long at) {
            super(in);
            this.index = index;
            this.at = at;
        }

        @Override
        public int read() throws IOException {
            final int b = super.read();
            if (b >= 0) {
                if (at >= index.countedTo()) {
                    one[0] = (byte) b;
                    index.watched(at, one, 0, 1);
                }
                at++;
            }
            return b;
        }

        @Override
        public int read(final byte[] into, final int offset, final int length) throws IOException {
            final int n = super.read(into, offset, length);
            if (n > 0) {
                if (at + n > index.countedTo()) {
                    index.watched(at, into, offset, n);
                }
                at += n;
            }
            return n;
        }

        @Override
        public long skip(final long n) throws IOException {
            final long skipped = super.skip(n);
            at += Math.max(skipped, 0);
            return skipped;
        }

        // Marked and reset, where it is read would be lost
        @Override
        public boolean markSupported() {
            return false;
        }

        @Override
        public synchronized void mark(final int limit) {
            // Not supported, and so nothing to do
        }

        @Override
        public synchronized void reset() throws IOException {
            throw new IOException("mark/reset not supported");
        }
    }

    /// The input read once in order, counted as it passes.
    static final class Counting extends FilterInputStream {

        private final LineIndex index;
        private final byte[] one = new byte[1];

        Counting(final LineIndex index, final InputStream in) {
            super(in);
            this.index = index;
        }

        @Override
        public int read() throws IOException {
            final int b = super.read();
            if (b >= 0) {
                one[0] = (byte) b;
                index.observed(one, 0, 1);
            } else {
                index.ended();
            }
            return b;
        }

        @Override
        public int read(final byte[] into, final int offset, final int length) throws IOException {
            final int n = super.read(into, offset, length);
            if (n > 0) {
                index.observed(into, offset, n);
            } else if (n < 0) {
                index.ended();
            }
            return n;
        }

        @Override
        public long skip(final long n) throws IOException {
            // Read rather than skipped, so that what is passed over is counted
            if (n <= 0) {
                return 0;
            }
            final byte[] buffer = new byte[(int) Math.min(n, LineIndex.CHUNK)];
            final int read = read(buffer, 0, buffer.length);
            return Math.max(read, 0);
        }

        // Marked and reset, what is read again would be counted twice: neither is passed on
        @Override
        public boolean markSupported() {
            return false;
        }

        @Override
        public synchronized void mark(final int limit) {
            // Not supported, and so nothing to do
        }

        @Override
        public synchronized void reset() throws IOException {
            throw new IOException("mark/reset not supported");
        }
    }
}
