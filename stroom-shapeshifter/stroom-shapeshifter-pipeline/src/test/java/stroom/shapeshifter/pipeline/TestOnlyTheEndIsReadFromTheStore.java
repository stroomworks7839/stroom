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

import stroom.data.store.impl.fs.standard.StoredParts;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.pipeline.run.StoreSource;

import org.assertj.core.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// Only the end is read from Stroom's store (design 50 §13.2, E8, step 5d): E1's layout, 1 GiB,
/// written as the file store writes the one part of a stream, block-gzipped with its boundary index
/// and no segment index, and read as the store reads one, a segment stream that seeks. E8's
/// configuration asks the part for the trailer, the dictionary and the header, and nothing it
/// passes over; the store inflates the blocks that hold them, and not the gigabyte between.
class TestOnlyTheEndIsReadFromTheStore {

    private static final long GIB = 1L << 30;

    // E8's configuration, one file among the engine's fixtures that the engine's E8 reads too
    private static final Path PROJECT = Path.of(System.getProperty("stroom.shapeshifter.fixtures"),
            "scenarios", "trailer_seek", "project.json");

    private static final String DICTIONARY = "name=demo\nversion=3\n";

    private static final CompiledProject COMPILED = compiled();

    @Test
    void aStoredPartIsAskedForItsTrailerDictionaryAndHeaderAlone(@TempDir final Path small,
                                                                 @TempDir final Path large) throws IOException {
        // Without a count of what a thread allocates, every reading is -1 and the bounds say nothing
        final com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        Assumptions.assumeThat(threads.isThreadAllocatedMemorySupported() && threads.isThreadAllocatedMemoryEnabled())
                .isTrue();
        // Warmed first, so what a run allocates is the run's, and not its classes' first loading
        run(small, 1L << 20);

        final Ran ofAMebibyte = run(small, 1L << 20);
        final Ran ofAGibibyte = run(large, GIB);

        assertThat(ofAGibibyte.messages()).isEmpty();
        assertThat(ofAGibibyte.output()).isEqualTo("entry name is demo\nentry version is 3\nheader record\n");
        assertThat(ofAGibibyte.read()).isLessThan(64 * 1024);
        // The compressed blocks that hold what was asked, and none of those between: 40 KB of the
        // 1.6 MB file as built, where a seek that inflated its way to the end would read all of it
        assertThat(ofAGibibyte.compressed()).isLessThan(Files.size(large.resolve("part.bgz")) / 10);
        // What the run allocates, under 100 KiB as built, and no more for a thousand times the part
        assertThat(ofAMebibyte.allocated()).isLessThan(1L << 20);
        assertThat(ofAGibibyte.allocated()).isLessThan(ofAMebibyte.allocated() + (1L << 20));
    }

    // E1's layout of a size written as a stored part, read by E1's reading of its trailer: what the
    // run said and wrote, what it asked of the part, and what this thread allocated
    private static Ran run(final Path dir, final long size) throws IOException {
        if (!Files.exists(dir.resolve("part.bgz"))) {
            StoredParts.write(dir, new E1Layout(size));
        }
        final com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        try (final StoredParts.Part part = StoredParts.open(dir)) {
            final long opened = part.compressedRead();
            final Counting source = new Counting(StoreSource.of(part.segments()).orElseThrow());
            assertThat(source.length()).isEqualTo(size);
            final ByteArrayOutputStream out = new ByteArrayOutputStream();

            final long before = threads.getCurrentThreadAllocatedBytes();
            final List<Message> messages = Shapeshifter.run(COMPILED, source, new XmlByteSink(out),
                    Instrument.NONE, RunMode.NORMAL, Services.NONE);
            final long allocated = threads.getCurrentThreadAllocatedBytes() - before;
            return new Ran(messages, out.toString(StandardCharsets.UTF_8), source.read,
                    part.compressedRead() - opened, allocated);
        }
    }

    private static CompiledProject compiled() {
        try {
            return Shapeshifter.compile(ProjectReader.read(Files.readString(PROJECT)));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // A source that counts what is read through every reader of it
    private static final class Counting implements StreamSource {

        private final StreamSource source;
        private long read;

        private Counting(final StreamSource source) {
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
            return new FilterInputStream(source.open(position)) {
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

    // E1's layout made as it is read: "record" lines, the dictionary, and its offset as the last
    // eight bytes
    private static final class E1Layout extends InputStream {

        private static final byte[] RECORD = "record\n".getBytes(StandardCharsets.US_ASCII);

        private final long length;
        private final byte[] end;
        private final long endAt;
        private long place;

        private E1Layout(final long length) {
            final byte[] dictionary = DICTIONARY.getBytes(StandardCharsets.US_ASCII);
            this.length = length;
            this.endAt = length - dictionary.length - Long.BYTES;
            this.end = ByteBuffer.allocate(dictionary.length + Long.BYTES).order(ByteOrder.LITTLE_ENDIAN)
                    .put(dictionary).putLong(endAt).array();
        }

        @Override
        public int read() {
            final byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(final byte[] buffer, final int offset, final int count) {
            if (place >= length) {
                return -1;
            }
            final int n = (int) Math.min(count, length - place);
            for (int i = 0; i < n; i++, place++) {
                buffer[offset + i] = place < endAt
                        ? RECORD[(int) (place % RECORD.length)]
                        : end[(int) (place - endAt)];
            }
            return n;
        }
    }

    private record Ran(List<Message> messages, String output, long read, long compressed, long allocated) {

    }
}
