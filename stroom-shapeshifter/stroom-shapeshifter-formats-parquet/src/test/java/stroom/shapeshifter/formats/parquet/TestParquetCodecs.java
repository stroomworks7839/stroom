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

import com.github.luben.zstd.Zstd;
import com.github.luben.zstd.ZstdOutputStream;
import org.apache.parquet.bytes.BytesInput;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.ParquetDecodingException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.xerial.snappy.Snappy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The codecs a page is decompressed with, and those refused (design 42 §9d step 2c).
class TestParquetCodecs {

    @ParameterizedTest
    @EnumSource(value = CompressionCodecName.class, names = {"BROTLI", "LZO", "LZ4"})
    void aCodecNotRuledIsRefusedByName(final CompressionCodecName codec) {
        assertThatThrownBy(() -> ParquetCodecs.CODECS.getDecompressor(codec))
                .isInstanceOf(ParquetDecodingException.class)
                .hasMessage("its pages are compressed with " + codec + ", which Stroom does not read: it reads "
                            + "Snappy, gzip, zstd and LZ4_RAW");
    }

    @ParameterizedTest
    @EnumSource(value = CompressionCodecName.class, names = {"SNAPPY", "GZIP", "ZSTD", "LZ4_RAW"})
    void bytesThatAreNoPageOfTheCodecAreRefused(final CompressionCodecName codec) {
        final BytesInput garbage = BytesInput.from("not compressed at all".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> ParquetCodecs.CODECS.getDecompressor(codec).decompress(garbage, 100))
                .isInstanceOfAny(IOException.class, RuntimeException.class);
    }

    @Test
    void aPageThatIsNotTheSizeItSaysIsRefused() throws IOException {
        final byte[] page = Snappy.compress("twelve bytes".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> ParquetCodecs.CODECS.getDecompressor(CompressionCodecName.GZIP)
                .decompress(BytesInput.from(gzip("twelve bytes")), 20))
                .isInstanceOf(ParquetDecodingException.class)
                .hasMessage("a GZIP page decompressed to 12 bytes where it said 20");
        assertThat(ParquetCodecs.CODECS.getDecompressor(CompressionCodecName.SNAPPY)
                .decompress(BytesInput.from(page), 12).toByteArray())
                .asString(StandardCharsets.UTF_8).isEqualTo("twelve bytes");
    }

    @Test
    void aPageIsDecompressedIntoABufferAsIntoAnArray() throws IOException {
        final byte[] page = Snappy.compress("into a buffer".getBytes(StandardCharsets.UTF_8));
        final ByteBuffer out = ByteBuffer.allocate(13);

        ParquetCodecs.CODECS.getDecompressor(CompressionCodecName.SNAPPY)
                .decompress(ByteBuffer.wrap(page), page.length, out, 13);

        assertThat(out.array()).asString(StandardCharsets.UTF_8).isEqualTo("into a buffer");
    }

    @Test
    void aSnappyPageIsCheckedForWhatItHoldsBeforeItIsDecompressed() throws IOException {
        // The native code writes what the stream says it holds, whatever the array's length
        final byte[] page = Snappy.compress("twelve bytes".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> ParquetCodecs.CODECS.getDecompressor(CompressionCodecName.SNAPPY)
                .decompress(BytesInput.from(page), 20))
                .isInstanceOf(ParquetDecodingException.class)
                .hasMessage("a SNAPPY page says it holds 12 bytes where its header says 20");
    }

    @Test
    void aZstdPageIsCheckedForWhatItHoldsAndOneThatDoesNotSayIsRead() throws IOException {
        final byte[] page = Zstd.compress("twelve bytes".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> ParquetCodecs.CODECS.getDecompressor(CompressionCodecName.ZSTD)
                .decompress(BytesInput.from(page), Integer.MAX_VALUE - 8))
                .isInstanceOf(ParquetDecodingException.class)
                .hasMessage("a ZSTD page says it holds 12 bytes where its header says 2147483639");

        // A streamed frame does not say its size
        final ByteArrayOutputStream streamed = new ByteArrayOutputStream();
        try (final ZstdOutputStream zstd = new ZstdOutputStream(streamed)) {
            zstd.write("twelve bytes".getBytes(StandardCharsets.UTF_8));
        }
        assertThat(Zstd.getFrameContentSize(streamed.toByteArray())).isEqualTo(-1);
        assertThat(ParquetCodecs.CODECS.getDecompressor(CompressionCodecName.ZSTD)
                .decompress(BytesInput.from(streamed.toByteArray()), 12).toByteArray())
                .asString(StandardCharsets.UTF_8).isEqualTo("twelve bytes");
        assertThatThrownBy(() -> ParquetCodecs.CODECS.getDecompressor(CompressionCodecName.ZSTD)
                .decompress(BytesInput.from(streamed.toByteArray()), 20))
                .isInstanceOf(ParquetDecodingException.class)
                .hasMessage("a ZSTD page decompressed to 12 bytes where it said 20");
    }

    @Test
    void anLz4PageClaimingMoreThanLz4CanHoldIsRefusedBeforeItsArrayIsMade() {
        assertThatThrownBy(() -> ParquetCodecs.CODECS.getDecompressor(CompressionCodecName.LZ4_RAW)
                .decompress(BytesInput.from(new byte[10]), Integer.MAX_VALUE - 8))
                .isInstanceOf(ParquetDecodingException.class)
                .hasMessage("a LZ4_RAW page of 10 bytes cannot hold the 2147483639 its header says");
    }

    @Test
    void nothingIsCompressed() {
        assertThatThrownBy(() -> ParquetCodecs.CODECS.getCompressor(CompressionCodecName.SNAPPY))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private static byte[] gzip(final String text) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }
}
