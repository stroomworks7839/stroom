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

package stroom.shapeshifter.pipeline;

import stroom.data.store.api.SegmentInputStream;

import java.io.IOException;

/// A part of Stroom's store held in memory, a segment stream over bytes, which counts how often it
/// is sought and how much is read; one that cannot seek stands for a part read in order.
public final class StoredPart extends SegmentInputStream {

    private final byte[] bytes;
    private final boolean seekable;
    private int at;
    public int seeks;
    // Bytes read, and of them those read before the first seek
    public int read;
    public int readBeforeSeek;
    public boolean sizeFails;

    public StoredPart(final byte[] bytes, final boolean seekable) {
        this.bytes = bytes;
        this.seekable = seekable;
    }

    @Override
    public boolean canSeek() {
        return seekable;
    }

    @Override
    public long includedSize() throws IOException {
        if (sizeFails) {
            throw new IOException("The segment index cannot be read");
        }
        return bytes.length;
    }

    @Override
    public void seek(final long position) {
        if (seeks == 0) {
            readBeforeSeek = read;
        }
        seeks++;
        at = (int) position;
    }

    @Override
    public int read() {
        if (at >= bytes.length) {
            return -1;
        }
        read++;
        return bytes[at++] & 0xff;
    }

    @Override
    public int read(final byte[] into, final int offset, final int length) {
        if (length == 0) {
            return 0;
        }
        if (at >= bytes.length) {
            return -1;
        }
        final int n = Math.min(length, bytes.length - at);
        System.arraycopy(bytes, at, into, offset, n);
        at += n;
        read += n;
        return n;
    }

    @Override
    public long size() {
        return bytes.length;
    }

    @Override
    public long count() {
        return 1;
    }

    @Override
    public void include(final long segment) {
    }

    @Override
    public void includeAll() {
    }

    @SuppressWarnings("deprecation")
    @Override
    public void exclude(final long segment) {
    }

    @SuppressWarnings("deprecation")
    @Override
    public void excludeAll() {
    }
}
