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
import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.value.TypedValue;

import com.github.luben.zstd.Zstd;
import io.airlift.compress.lz4.Lz4Compressor;
import org.apache.parquet.bytes.BytesInput;
import org.apache.parquet.compression.CompressionCodecFactory;
import org.apache.parquet.conf.PlainParquetConfiguration;
import org.apache.parquet.example.data.Group;
import org.apache.parquet.example.data.simple.SimpleGroupFactory;
import org.apache.parquet.hadoop.ParquetWriter;
import org.apache.parquet.hadoop.example.ExampleParquetWriter;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.OutputFile;
import org.apache.parquet.io.PositionOutputStream;
import org.apache.parquet.schema.MessageType;
import org.apache.parquet.schema.MessageTypeParser;
import org.xerial.snappy.Snappy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.GZIPOutputStream;

/// Parquet files for the tests, written in memory by parquet-java's own writer, so that what the
/// reader reads is what an independent writer wrote. Its pages are compressed by each codec's
/// library called directly ([Compressors]): parquet-java's own codecs load Hadoop's configuration,
/// which needs more of Hadoop's dependencies than Stroom carries.
final class ParquetFiles {

    private ParquetFiles() {
    }

    /// A schema, as the format's text spells it.
    ///
    /// @param text the schema
    /// @return it parsed
    static MessageType schema(final String text) {
        return MessageTypeParser.parseMessageType(text);
    }

    /// A file of rows.
    ///
    /// @param schema       the file's schema
    /// @param codec        what its pages are compressed with
    /// @param rowGroupSize how big a row group may grow, in bytes, before another is begun
    /// @param rows         each row, filled into a group of the schema
    /// @return the file's bytes
    @SafeVarargs
    static byte[] write(final MessageType schema, final CompressionCodecName codec, final int rowGroupSize,
                        final Consumer<Group>... rows) {
        final Memory file = new Memory();
        final SimpleGroupFactory groups = new SimpleGroupFactory(schema);
        try (ParquetWriter<Group> writer = ExampleParquetWriter.builder(file)
                .withConf(new PlainParquetConfiguration())
                .withType(schema)
                .withCompressionCodec(codec)
                .withCodecFactory(new Compressors())
                .withRowGroupSize(rowGroupSize)
                .withPageSize(1024)
                .build()) {
            for (final Consumer<Group> row : rows) {
                final Group group = groups.newGroup();
                row.accept(group);
                writer.write(group);
            }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
        return file.bytes.toByteArray();
    }

    /// A file of rows, uncompressed, in one row group.
    ///
    /// @param schema the file's schema
    /// @param rows   each row, filled into a group of the schema
    /// @return the file's bytes
    @SafeVarargs
    static byte[] write(final MessageType schema, final Consumer<Group>... rows) {
        return write(schema, CompressionCodecName.UNCOMPRESSED, 1 << 20, rows);
    }

    /// Every answer a reading of the whole of `file` gives, with the groups of each record.
    ///
    /// @param file   the file's bytes
    /// @param route  the route, as a configuration spells it, or empty for none
    /// @param fields the fields read, in group order from 1
    /// @return each answer, the last [Records#END]
    static List<Read> read(final byte[] file, final String route, final String... fields) {
        return read(readerOf(route.isEmpty() ? Route.ROOT : Route.parse(route),
                Projection.whole(List.of(fields)))
                .open(file, 0, file.length), fields.length);
    }

    /// A reader of one route, as the format makes it of one template's pick.
    ///
    /// @param route  where the records are within each row
    /// @param fields the fields the templates name, in group order from 1
    /// @return the reader
    static ParquetReader readerOf(final Route route, final Projection fields) {
        return new ParquetReader(List.of(new Pick(route, fields, false)));
    }

    /// Every answer a reading gives, with the groups of each record.
    ///
    /// @param records the reading, which is closed at its end
    /// @param fields  how many fields it reads
    /// @return each answer, the last [Records#END]
    static List<Read> read(final Records records, final int fields) {
        final List<Read> reads = new ArrayList<>();
        final TypedValue[] groups = new TypedValue[fields + 1];
        int answer;
        do {
            answer = records.next(groups);
            reads.add(new Read(answer, Arrays.copyOf(groups, groups.length), records.problem(),
                    records.start(), records.end()));
        } while (answer != Records.END && reads.size() < 10_000);
        records.close();
        return reads;
    }

    /// The records of a reading, without its end.
    ///
    /// @param file   the file's bytes
    /// @param route  the route, or empty for none
    /// @param fields the fields read
    /// @return each record's groups
    static List<List<TypedValue>> records(final byte[] file, final String route, final String... fields) {
        final List<List<TypedValue>> records = new ArrayList<>();
        for (final Read read : read(file, route, fields)) {
            if (read.answer() == Records.RECORD) {
                records.add(Arrays.asList(read.groups()));
            } else if (read.answer() != Records.END) {
                throw new AssertionError("Not a record: " + read);
            }
        }
        return records;
    }

    /// One answer of a reading.
    ///
    /// @param answer  what [Records#next] answered
    /// @param groups  the groups as it left them
    /// @param problem what [Records#problem] said
    /// @param start   what [Records#start] said
    /// @param end     what [Records#end] said
    record Read(int answer, TypedValue[] groups, String problem, long start, long end) {

        @Override
        public String toString() {
            return answer + " " + Arrays.toString(groups) + " " + problem;
        }
    }

    /// A file in memory.
    private static final class Memory implements OutputFile {

        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        @Override
        public PositionOutputStream create(final long blockSizeHint) {
            return new PositionOutputStream() {
                @Override
                public long getPos() {
                    return bytes.size();
                }

                @Override
                public void write(final int b) {
                    bytes.write(b);
                }

                @Override
                public void write(final byte[] b, final int off, final int len) {
                    bytes.write(b, off, len);
                }
            };
        }

        @Override
        public PositionOutputStream createOrOverwrite(final long blockSizeHint) {
            bytes.reset();
            return create(blockSizeHint);
        }

        @Override
        public boolean supportsBlockSize() {
            return false;
        }

        @Override
        public long defaultBlockSize() {
            return 0;
        }
    }

    /// Each ruled codec's compression, by its library: snappy-java, the JDK's gzip, zstd-jni and
    /// aircompressor, as parquet-java's own codecs call them.
    private static final class Compressors implements CompressionCodecFactory {

        @Override
        public BytesInputCompressor getCompressor(final CompressionCodecName codec) {
            return new BytesInputCompressor() {
                @Override
                public BytesInput compress(final BytesInput bytes) throws IOException {
                    return BytesInput.from(compressed(codec, bytes.toByteArray()));
                }

                @Override
                public CompressionCodecName getCodecName() {
                    return codec;
                }

                @Override
                public void release() {
                    // Nothing is held
                }
            };
        }

        private static byte[] compressed(final CompressionCodecName codec, final byte[] in) throws IOException {
            return switch (codec) {
                case UNCOMPRESSED -> in;
                case SNAPPY -> Snappy.compress(in);
                case GZIP -> {
                    final ByteArrayOutputStream out = new ByteArrayOutputStream();
                    try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
                        gzip.write(in);
                    }
                    yield out.toByteArray();
                }
                case ZSTD -> Zstd.compress(in);
                case LZ4_RAW -> {
                    final Lz4Compressor lz4 = new Lz4Compressor();
                    final byte[] out = new byte[lz4.maxCompressedLength(in.length)];
                    yield Arrays.copyOf(out, lz4.compress(in, 0, in.length, out, 0, out.length));
                }
                default -> throw new IllegalArgumentException("No compressor for " + codec);
            };
        }

        @Override
        public BytesInputDecompressor getDecompressor(final CompressionCodecName codec) {
            return ParquetCodecs.CODECS.getDecompressor(codec);
        }

        @Override
        public void release() {
            // Nothing is held
        }
    }
}
