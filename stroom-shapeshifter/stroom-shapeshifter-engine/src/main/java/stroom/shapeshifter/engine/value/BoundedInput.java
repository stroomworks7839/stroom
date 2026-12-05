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

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/// A reader that stops after a count of bytes, short of the end of what it reads: a stream's
/// window onto its source, and a file source's length within its file.
final class BoundedInput extends FilterInputStream {

    private long left;

    /// A reader of at most `left` bytes of another.
    ///
    /// @param in   the reader, closed when this one is
    /// @param left how many bytes may be read
    BoundedInput(final InputStream in, final long left) {
        super(in);
        this.left = left;
    }

    @Override
    public int read() throws IOException {
        if (left <= 0) {
            return -1;
        }
        final int b = super.read();
        if (b >= 0) {
            left--;
        }
        return b;
    }

    @Override
    public int read(final byte[] buffer, final int offset, final int count) throws IOException {
        if (count == 0) {
            return 0;
        }
        if (left <= 0) {
            return -1;
        }
        final int n = super.read(buffer, offset, (int) Math.min(count, left));
        if (n > 0) {
            left -= n;
        }
        return n;
    }

    @Override
    public long skip(final long n) throws IOException {
        final long skipped = super.skip(Math.min(n, left));
        left -= skipped;
        return skipped;
    }

    @Override
    public int available() throws IOException {
        return (int) Math.min(super.available(), left);
    }

    // No mark: a reset would give back bytes the window has counted as read
    @Override
    public boolean markSupported() {
        return false;
    }

    @Override
    public synchronized void mark(final int readLimit) {
        // Not supported, as markSupported says
    }

    @Override
    public synchronized void reset() throws IOException {
        throw new IOException("A stream's reader has no mark to go back to");
    }
}
