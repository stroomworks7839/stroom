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

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.parquet.ParquetFiles.Read;

import org.apache.parquet.example.data.Group;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.SeekableInputStream;
import org.apache.parquet.schema.MessageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Parquet read by seeking in a stream it does not hold (design 50 S4, step 1d): a file a stream
/// read in order was copied to, read footer first and then column chunk by column chunk.
class TestParquetStream {

    private static final MessageType WIDE = ParquetFiles.schema(
            "message row { required int32 id; required binary note (STRING); }");

    @Test
    void aStreamThatSeeksGivesWhatTheBytesHeldGive() {
        final byte[] file = wide(CompressionCodecName.SNAPPY);

        final List<Read> held = ParquetFiles.read(file, "", "id", "note");
        final List<Read> sought = ParquetFiles.read(ParquetFiles.readerOf(Route.ROOT,
                Projection.whole(List.of("id", "note")))
                .open(TypedValue.Stream.over(new Recording(file))), 2);

        assertThat(sought).hasSize(301);
        assertThat(sought.stream().map(Read::toString)).containsExactlyElementsOf(
                held.stream().map(Read::toString).toList());
    }

    @Test
    void itReadsTheFooterFirstAndOnlyTheColumnsItIsAsked() {
        final byte[] file = wide(CompressionCodecName.UNCOMPRESSED);
        final Recording source = new Recording(file);

        final List<Read> reads = ParquetFiles.read(ParquetFiles.readerOf(Route.ROOT, Projection.whole(List.of("id")))
                .open(TypedValue.Stream.over(source)), 1);

        assertThat(reads).hasSize(301);
        // The footer's length and magic, the file's last eight bytes
        assertThat(source.opened.getFirst()).isEqualTo(file.length - 8);
        // The notes, the most of the file, are never read
        assertThat(source.read).isLessThan(file.length / 4);
    }

    @Test
    void aFileAsAStoredPartIsIsReadWithinTheSliceItIs(@TempDir final Path directory) throws IOException {
        // A file read from its end finds its footer at the slice's end, not the file's
        final byte[] file = wide(CompressionCodecName.GZIP);
        final byte[] padded = new byte[file.length + 8];
        Arrays.fill(padded, (byte) 'x');
        System.arraycopy(file, 0, padded, 4, file.length);
        final Path path = Files.write(directory.resolve("part"), padded);
        final TypedValue.Stream slice = TypedValue.Stream.over(StreamSource.file(path)).slice(4, file.length);

        final List<Read> reads = ParquetFiles.read(ParquetFiles.readerOf(Route.ROOT, Projection.whole(List.of("id")))
                .open(slice), 1);

        assertThat(reads.stream().map(Read::toString)).containsExactlyElementsOf(
                ParquetFiles.read(file, "", "id").stream().map(Read::toString).toList());
    }

    @Test
    void aSourceThatCannotBeOpenedIsTheInputsFailureAndIsThrown() {
        final StreamSource failing = new Recording(wide(CompressionCodecName.UNCOMPRESSED)) {
            @Override
            public InputStream open(final long position) {
                throw new UncheckedIOException(new IOException("the disk went away"));
            }
        };
        final Records records = ParquetFiles.readerOf(Route.ROOT, Projection.whole(List.of("id")))
                .open(TypedValue.Stream.over(failing));

        assertThatThrownBy(() -> records.next(new TypedValue[2]))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessageContaining("the disk went away");
        assertThat(records.next(new TypedValue[2])).isEqualTo(Records.END);
    }

    @Test
    void aSourceThatFailsPartWayIsTheInputsFailureAndIsThrown() {
        // The footer's length and magic read, at the file's end; nothing before them does
        final byte[] file = wide(CompressionCodecName.UNCOMPRESSED);
        final StreamSource failing = new Recording(file) {
            @Override
            public InputStream open(final long position) {
                final InputStream in = super.open(position);
                return position >= file.length - 8 ? in : new FilterInputStream(in) {
                    @Override
                    public int read(final byte[] buffer, final int offset, final int length) throws IOException {
                        throw new IOException("the disk went away");
                    }
                };
            }
        };
        final Records records = ParquetFiles.readerOf(Route.ROOT, Projection.whole(List.of("id")))
                .open(TypedValue.Stream.over(failing));

        assertThatThrownBy(() -> records.next(new TypedValue[2]))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessageContaining("the disk went away");
    }

    @Test
    void aFileThatIsNotParquetIsStillUnreadableNotThrown() {
        final byte[] file = wide(CompressionCodecName.UNCOMPRESSED);
        final byte[] truncated = Arrays.copyOf(file, file.length - 20);

        final List<Read> reads = ParquetFiles.read(ParquetFiles.readerOf(Route.ROOT, Projection.whole(List.of("id")))
                .open(TypedValue.Stream.over(new Recording(truncated))), 1);

        assertThat(reads).extracting(Read::answer).containsExactly(Records.UNREADABLE, Records.END);
    }

    @Test
    void onlyAStreamThatSeeksAndKnowsItsLengthIsAFile() {
        final TypedValue.Stream forward = TypedValue.Stream.over(StreamSource.forward(
                new ByteArrayInputStream(new byte[4])));
        final TypedValue.Stream unknown = TypedValue.Stream.over(new Recording(new byte[4]) {
            @Override
            public long length() {
                return UNKNOWN;
            }
        });

        assertThatThrownBy(() -> new ParquetStream(forward)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ParquetStream(unknown)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aReadingSeeksReadsAndRefusesPastItsEnd() throws IOException {
        final byte[] bytes = "0123456789".getBytes();
        final Recording source = new Recording(bytes);

        try (SeekableInputStream in = new ParquetStream(TypedValue.Stream.over(source)).newStream()) {
            in.seek(7);
            assertThat(in.read()).isEqualTo('7');
            assertThat(in.getPos()).isEqualTo(8);
            // A seek to where the reading is opens nothing again
            in.seek(8);
            assertThat(source.opened).containsExactly(7L);

            final ByteBuffer direct = ByteBuffer.allocateDirect(2);
            in.readFully(direct);
            assertThat(direct.flip().get()).isEqualTo((byte) '8');
            assertThat(in.read()).isEqualTo(-1);

            in.seek(2);
            final byte[] three = new byte[3];
            in.readFully(three);
            assertThat(three).asString().isEqualTo("234");

            assertThatThrownBy(() -> in.seek(11)).isInstanceOf(EOFException.class);
            assertThatThrownBy(() -> in.readFully(new byte[6])).isInstanceOf(EOFException.class);
            assertThatThrownBy(() -> in.readFully(ByteBuffer.allocate(6))).isInstanceOf(EOFException.class);
        }
    }

    /// A file of 300 rows in several row groups: a small id, and a long note that is most of it.
    private static byte[] wide(final CompressionCodecName codec) {
        @SuppressWarnings("unchecked")
        final Consumer<Group>[] rows = IntStream.range(0, 300)
                .mapToObj(i -> (Consumer<Group>) row -> row
                        .append("id", i)
                        .append("note", ("note " + i + " ").repeat(40)))
                .toArray(Consumer[]::new);
        return ParquetFiles.write(WIDE, codec, 16 * 1024, rows);
    }

    /// A source that seeks over bytes held, saying where each reader was opened and how many bytes
    /// were read: a file, as far as the reader can tell.
    private static class Recording implements StreamSource {

        private final byte[] bytes;
        private final List<Long> opened = new ArrayList<>();
        private long read;

        private Recording(final byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public Access access() {
            return Access.SEEKABLE;
        }

        @Override
        public long length() {
            return bytes.length;
        }

        @Override
        public InputStream open(final long position) {
            opened.add(position);
            return new FilterInputStream(new ByteArrayInputStream(bytes, (int) position,
                    bytes.length - (int) position)) {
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
                    if (n > 0) {
                        read += n;
                    }
                    return n;
                }
            };
        }
    }
}
