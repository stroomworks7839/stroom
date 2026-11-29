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
import com.github.luben.zstd.ZstdInputStream;
import io.airlift.compress.MalformedInputException;
import io.airlift.compress.lz4.Lz4Decompressor;
import org.apache.parquet.bytes.BytesInput;
import org.apache.parquet.compression.CompressionCodecFactory;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.ParquetDecodingException;
import org.xerial.snappy.Snappy;
import org.xerial.snappy.SnappyError;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.zip.GZIPInputStream;

/// The codecs a Parquet file's pages are decompressed with (design 42 §9d step 2c, ruled
/// 2026-11-29): Snappy, gzip, zstd and LZ4_RAW, which are what pyarrow, Spark and DuckDB write.
/// Each is its library called directly, snappy-java, the JDK, zstd-jni and aircompressor, not
/// through Hadoop's codecs, which load Hadoop's configuration from XML. A page in any other codec,
/// Brotli, LZO or the older LZ4 framing, is refused by name, which makes the file unreadable
/// where the reading reaches it. Reading only: nothing is compressed.
final class ParquetCodecs implements CompressionCodecFactory {

    /// The one factory, which holds nothing: each decompression is a call of its own.
    static final ParquetCodecs CODECS = new ParquetCodecs();

    // What zstd-jni answers for a frame that does not say how much it holds
    private static final long ZSTD_SIZE_UNKNOWN = -1;

    // The most bytes an LZ4 block holds for each byte of it
    private static final long LZ4_MOST_PER_BYTE = 255;

    private ParquetCodecs() {
    }

    @Override
    public BytesInputCompressor getCompressor(final CompressionCodecName codec) {
        throw new UnsupportedOperationException("Parquet is read here, never written");
    }

    @Override
    public BytesInputDecompressor getDecompressor(final CompressionCodecName codec) {
        return switch (codec) {
            case UNCOMPRESSED -> new Decompressor(codec) {
                @Override
                byte[] decompress(final byte[] in, final int size) {
                    return in;
                }
            };
            case SNAPPY -> new Decompressor(codec) {
                @Override
                byte[] decompress(final byte[] in, final int size) throws IOException {
                    try {
                        // The native code writes what the stream says it holds, so that is checked
                        // against the page first: the array is no bigger than the page says
                        stated(Snappy.uncompressedLength(in, 0, in.length), size);
                        final byte[] out = new byte[size];
                        return sized(out, Snappy.uncompress(in, 0, in.length, out, 0), size);
                    } catch (final SnappyError e) {
                        // snappy-java's native library not loaded, which is an Error of its own
                        throw new IOException(e.getMessage(), e);
                    }
                }
            };
            case GZIP -> new Decompressor(codec) {
                @Override
                byte[] decompress(final byte[] in, final int size) throws IOException {
                    try (final InputStream gzip = new GZIPInputStream(new ByteArrayInputStream(in))) {
                        final byte[] out = gzip.readNBytes(size);
                        if (gzip.read() != -1) {
                            throw new IOException("a GZIP page holds more than the " + size + " bytes it says");
                        }
                        return sized(out, out.length, size);
                    }
                }
            };
            case ZSTD -> new Decompressor(codec) {
                @Override
                byte[] decompress(final byte[] in, final int size) throws IOException {
                    final long frame = Zstd.getFrameContentSize(in);
                    if (frame >= 0) {
                        stated(frame, size);
                        final byte[] out = Zstd.decompress(in, size);
                        return sized(out, out.length, size);
                    }
                    if (frame != ZSTD_SIZE_UNKNOWN) {
                        throw new IOException("a ZSTD page is no zstd frame");
                    }
                    // A frame that does not say its size is read as it grows, not into the size
                    // the page claims
                    try (final InputStream zstd = new ZstdInputStream(new ByteArrayInputStream(in))) {
                        final byte[] out = zstd.readNBytes(size);
                        if (zstd.read() != -1) {
                            throw new IOException("a ZSTD page holds more than the " + size + " bytes it says");
                        }
                        return sized(out, out.length, size);
                    }
                }
            };
            case LZ4_RAW -> new Decompressor(codec) {
                @Override
                byte[] decompress(final byte[] in, final int size) throws IOException {
                    // LZ4 holds at most 255 bytes for each it takes, so a page claiming more is
                    // refused before its array is made
                    if (size > in.length * LZ4_MOST_PER_BYTE) {
                        throw new ParquetDecodingException("a LZ4_RAW page of " + in.length
                                                           + " bytes cannot hold the " + size + " its header says");
                    }
                    final byte[] out = new byte[size];
                    try {
                        return sized(out, new Lz4Decompressor().decompress(in, 0, in.length, out, 0, size), size);
                    } catch (final MalformedInputException e) {
                        throw new IOException(e.getMessage(), e);
                    }
                }
            };
            default -> throw new ParquetDecodingException("its pages are compressed with " + codec
                                                          + ", which Stroom does not read: it reads Snappy, "
                                                          + "gzip, zstd and LZ4_RAW");
        };
    }

    @Override
    public void release() {
        // Nothing is held
    }

    /// A codec's decompression of a page, whole, as an array.
    private abstract static class Decompressor implements BytesInputDecompressor {

        private final CompressionCodecName codec;

        Decompressor(final CompressionCodecName codec) {
            this.codec = codec;
        }

        /// A page decompressed.
        ///
        /// @param in   the page, compressed
        /// @param size how many bytes its header says it holds
        /// @return those bytes
        /// @throws IOException where the page is not one of this codec's
        abstract byte[] decompress(byte[] in, int size) throws IOException;

        /// The bytes decompressed, refused where they are not as many as the page said.
        ///
        /// @param out    the array decompressed into
        /// @param length how many bytes the codec wrote into it
        /// @param size   how many the page's header said
        /// @return `out`
        final byte[] sized(final byte[] out, final int length, final int size) {
            if (length != size || out.length != size) {
                throw new ParquetDecodingException("a " + codec + " page decompressed to " + length
                                                   + " bytes where it said " + size);
            }
            return out;
        }

        /// What a page's compressed form says, or allows, it holds, refused before anything is
        /// made where that is not what its header says.
        ///
        /// @param stated what the compressed form says
        /// @param size   what the page's header says
        final void stated(final long stated, final int size) {
            if (stated != size) {
                throw new ParquetDecodingException("a " + codec + " page says it holds " + stated
                                                   + " bytes where its header says " + size);
            }
        }

        @Override
        public BytesInput decompress(final BytesInput bytes, final int size) throws IOException {
            return BytesInput.from(decompress(bytes.toByteArray(), size));
        }

        @Override
        public void decompress(final ByteBuffer input, final int compressedSize, final ByteBuffer output,
                               final int decompressedSize) throws IOException {
            final byte[] in = new byte[compressedSize];
            input.get(in);
            output.put(decompress(in, decompressedSize));
        }

        @Override
        public void release() {
            // Nothing is held
        }
    }
}
