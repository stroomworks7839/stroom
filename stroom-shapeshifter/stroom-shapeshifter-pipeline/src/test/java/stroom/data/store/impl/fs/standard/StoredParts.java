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

package stroom.data.store.impl.fs.standard;

import stroom.data.store.api.SegmentInputStream;
import stroom.data.store.impl.fs.RASegmentInputStream;
import stroom.data.store.impl.fs.RASegmentOutputStream;

import java.io.Closeable;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/// A part as Stroom's file store keeps one, for the Shapeshifter's tests of reading a stored part
/// (design 50 step 5d): a stream of one part, its data block-gzipped and its boundary index beside
/// it, and no segment index, as raw events are stored; opened as the store's
/// `SegmentInputStreamProvider` opens such a part. Here, in the store's package, because its
/// block-gzip files and single-segment stream are the package's own.
public final class StoredParts {

    private StoredParts() {
    }

    /// A stream of one part written to a directory.
    ///
    /// @param dir   where the stream's files are written
    /// @param bytes what the part holds, read to its end
    /// @throws IOException where the part cannot be written
    public static void write(final Path dir, final InputStream bytes) throws IOException {
        try (final RASegmentOutputStream out = new RASegmentOutputStream(
                new BlockGZIPOutputFile(dir.resolve("part.bgz")),
                () -> new BlockGZIPOutputFile(dir.resolve("part.bdy.bgz")))) {
            bytes.transferTo(out);
        }
        // One part has no boundary to mark, and its index is written empty
        if (!Files.exists(dir.resolve("part.bdy.bgz"))) {
            new BlockGZIPOutputFile(dir.resolve("part.bdy.bgz")).close();
        }
    }

    /// The part written to a directory, opened as the store opens the one part of a stream with no
    /// segment index.
    ///
    /// @param dir where the stream was written
    /// @return the part, which the caller closes
    /// @throws IOException where the part cannot be opened
    public static Part open(final Path dir) throws IOException {
        final CountedFile data = new CountedFile(dir.resolve("part.bgz"));
        final BlockGZIPInputFile boundaries;
        try {
            boundaries = new BlockGZIPInputFile(dir.resolve("part.bdy.bgz"));
        } catch (final IOException | RuntimeException e) {
            data.close();
            throw e;
        }
        return new Part(new RASegmentInputStream(data, boundaries), data);
    }

    /// A part held open: the segment stream the store hands a reader, and how much of the
    /// compressed file has been read to give it. Closing it closes the part's files, which the
    /// segment stream, as the store hands it, leaves to its provider.
    public static final class Part implements Closeable {

        private final RASegmentInputStream stream;
        private final SegmentInputStream segments;
        private final CountedFile data;

        private Part(final RASegmentInputStream stream, final CountedFile data) {
            this.stream = stream;
            this.segments = new SingleSegmentInputStreamImpl(stream, stream.size());
            this.data = data;
        }

        /// @return the part as the store hands it to a reader
        public SegmentInputStream segments() {
            return segments;
        }

        /// How many bytes of the compressed data file have been read, its blocks inflated to give
        /// what was asked.
        ///
        /// @return the compressed bytes read
        public long compressedRead() {
            return data.read;
        }

        @Override
        public void close() throws IOException {
            stream.close();
        }
    }

    // A block-gzip file that counts the compressed bytes read from it
    private static final class CountedFile extends BlockGZIPInputFile {

        // Not initialised here: the file's header is read while the superclass is constructed, and
        // an initialiser would set the count back to nothing after it
        private long read;

        private CountedFile(final Path file) throws IOException {
            super(file);
        }

        @Override
        protected InputStream getRawStream() {
            return new FilterInputStream(super.getRawStream()) {
                @Override
                public int read() throws IOException {
                    final int b = super.read();
                    if (b >= 0) {
                        read++;
                    }
                    return b;
                }

                @Override
                public int read(final byte[] buffer, final int offset, final int length) throws IOException {
                    final int n = super.read(buffer, offset, length);
                    read += Math.max(0, n);
                    return n;
                }
            };
        }
    }
}
