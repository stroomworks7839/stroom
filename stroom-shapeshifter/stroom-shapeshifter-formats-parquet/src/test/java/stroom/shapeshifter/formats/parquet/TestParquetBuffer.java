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

package stroom.shapeshifter.formats.parquet;

import org.apache.parquet.column.page.PageReadStore;
import org.apache.parquet.example.data.Group;
import org.apache.parquet.example.data.simple.convert.GroupRecordConverter;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.hadoop.metadata.BlockMetaData;
import org.apache.parquet.hadoop.metadata.ColumnChunkMetaData;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.ColumnIOFactory;
import org.apache.parquet.io.MessageColumnIO;
import org.apache.parquet.io.RecordReader;
import org.apache.parquet.io.SeekableInputStream;
import org.apache.parquet.schema.MessageType;
import org.junit.jupiter.api.Test;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The engine's region as the file parquet-java reads (design 42 §9d, 2a): the spike that
/// parquet-java reads a file from memory, with no Hadoop `FileSystem`, on the classpath this
/// module names.
class TestParquetBuffer {

    // parquet_cities' input, written by parquet-rs: three rows of id, city and population. The
    // engine's fixtures are named by the build, so the test finds them wherever it runs from.
    private static final Path CITIES = Path.of(System.getProperty("stroom.shapeshifter.fixtures"),
            "projects", "parquet_cities", "input.bin");

    @Test
    void parquetJavaReadsTheCitiesFromTheBuffer() throws IOException {
        final byte[] file = Files.readAllBytes(CITIES);

        final List<String> rows = new ArrayList<>();
        try (final ParquetFileReader reader = new ParquetBuffer(file, 0, file.length).open()) {
            final MessageType schema = reader.getFooter().getFileMetaData().getSchema();
            final MessageColumnIO columns = new ColumnIOFactory().getColumnIO(schema);
            PageReadStore rowGroup = reader.readNextRowGroup();
            while (rowGroup != null) {
                final RecordReader<Group> records = columns.getRecordReader(rowGroup,
                        new GroupRecordConverter(schema));
                for (long i = 0; i < rowGroup.getRowCount(); i++) {
                    final Group row = records.read();
                    rows.add(row.getValueToString(0, 0) + " " + row.getValueToString(1, 0) + " "
                             + row.getValueToString(2, 0));
                }
                rowGroup = reader.readNextRowGroup();
            }
        }

        assertThat(rows).containsExactly("1 London 8900000", "2 Paris 2100000", "3 Berlin 3700000");
    }

    @Test
    void theCitiesAreUncompressedSoNoCodecIsOnTheClasspathYet() throws IOException {
        // The module carries no codec: a compressed file is the reader's step (2c) to provide for
        final byte[] file = Files.readAllBytes(CITIES);

        try (final ParquetFileReader reader = new ParquetBuffer(file, 0, file.length).open()) {
            assertThat(reader.getFooter().getBlocks())
                    .flatMap(BlockMetaData::getColumns)
                    .extracting(ColumnChunkMetaData::getCodec)
                    .containsOnly(CompressionCodecName.UNCOMPRESSED);
        }
    }

    @Test
    void aFileWithinALargerBufferIsReadFromWhereItStarts() throws IOException {
        // A region dispatched to the reader is a stretch of the buffer, not the whole of it
        final byte[] file = Files.readAllBytes(CITIES);
        final byte[] buffer = new byte[file.length + 10];
        System.arraycopy(file, 0, buffer, 4, file.length);

        try (final ParquetFileReader reader = new ParquetBuffer(buffer, 4, 4 + file.length).open()) {
            assertThat(reader.getRecordCount()).isEqualTo(3);
        }
    }

    @Test
    void bytesThatAreNoParquetFileAreRefusedWithParquetJavasReason() {
        final byte[] notParquet = "{\"id\": 1}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> new ParquetBuffer(notParquet, 0, notParquet.length).open())
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("not a Parquet file");
    }

    @Test
    void aRegionOutsideTheBufferIsRefusedAsTheCallersFault() {
        final byte[] buffer = new byte[4];

        assertThatThrownBy(() -> new ParquetBuffer(buffer, 2, 5)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> new ParquetBuffer(buffer, 3, 2)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> new ParquetBuffer(buffer, -1, 2)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThat(new ParquetBuffer(buffer, 4, 4).getLength()).isZero();
    }

    @Test
    void aStreamSeeksAndReadsWithinItsRegionAlone() throws IOException {
        final byte[] buffer = {9, 1, 2, 3, 4, 9};
        final ParquetBuffer region = new ParquetBuffer(buffer, 1, 5);

        assertThat(region.getLength()).isEqualTo(4);
        try (final SeekableInputStream stream = region.newStream()) {
            stream.seek(2);
            assertThat(stream.getPos()).isEqualTo(2);
            assertThat(stream.read()).isEqualTo(3);
            final ByteBuffer rest = ByteBuffer.allocate(1);
            stream.readFully(rest);
            assertThat(rest.array()).containsExactly(4);
            assertThat(stream.read()).as("the region's end, not the buffer's").isEqualTo(-1);
            assertThat(stream.read(new byte[2], 0, 2)).isEqualTo(-1);
            stream.seek(0);
            final byte[] two = new byte[2];
            stream.readFully(two);
            assertThat(two).containsExactly(1, 2);
            assertThatThrownBy(() -> stream.readFully(new byte[3])).isInstanceOf(EOFException.class);
            assertThatThrownBy(() -> stream.seek(5)).isInstanceOf(EOFException.class);
        }
    }
}
