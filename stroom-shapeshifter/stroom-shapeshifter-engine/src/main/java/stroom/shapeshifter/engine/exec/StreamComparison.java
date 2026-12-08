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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.Condition;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/// Bytes compared where a side is a stream (design 51 M5): equal where their text is, as two held
/// values are (`Comparisons`), each side's UTF-8 form compared byte for byte.
///
/// Read only as far as it must be: where both lengths are known and differ, not at all; otherwise
/// a chunk of each at a time, to the first that differs, so a large payload compares in the
/// memory of two chunks. A stream whose bytes are UTF-8 already is compared as it is; one in
/// another encoding is decoded as it is read, as a held value is decoded to compare.
final class StreamComparison {

    /// How much of each side is read at a time.
    static final int CHUNK = 8192;

    private StreamComparison() {
    }

    /// A comparison of two values, a stream among them, as a condition reads it.
    ///
    /// @param op    the comparison: equal or not, which is all bytes are compared for
    /// @param left  one side, or null where absent
    /// @param right the other, or null where absent
    /// @return whether it holds: false where a side is no stream or is absent, or the other side is
    ///         no bytes, as a comparison that cannot be made is false, ne included (design/17 §8),
    ///         and false for an ordering, which the compiler refuses on bytes
    static boolean compared(final Condition.Compare.Op op, final TypedValue left, final TypedValue right) {
        if (!(left instanceof TypedValue.Stream || right instanceof TypedValue.Stream)
            || !bytes(left) || !bytes(right)) {
            return false;
        }
        return switch (op) {
            case EQ -> equal(left, right);
            case NE -> !equal(left, right);
            default -> false;
        };
    }

    /// Whether two byte values, held or over a source, are the same text.
    ///
    /// @param left  one, held or a stream
    /// @param right the other
    /// @return true where their UTF-8 forms are the same bytes
    /// @throws StreamRefused where a stream cannot be read, or ends short of the length it knows
    static boolean equal(final TypedValue left, final TypedValue right) {
        final long leftLength = knownLength(left);
        final long rightLength = knownLength(right);
        if (leftLength != StreamSource.UNKNOWN && rightLength != StreamSource.UNKNOWN && leftLength != rightLength) {
            return false;
        }
        try (InputStream a = utf8(left); InputStream b = utf8(right)) {
            final byte[] fromA = new byte[CHUNK];
            final byte[] fromB = new byte[CHUNK];
            while (true) {
                final int countA = a.readNBytes(fromA, 0, CHUNK);
                final int countB = b.readNBytes(fromB, 0, CHUNK);
                if (!Arrays.equals(fromA, 0, countA, fromB, 0, countB)) {
                    return false;
                }
                if (countA < CHUNK) {
                    return true;
                }
            }
        } catch (final IllegalStateException e) {
            throw new StreamRefused(e.getMessage());
        } catch (final IOException e) {
            throw new StreamRefused(e.getMessage());
        } catch (final UncheckedIOException e) {
            throw new StreamRefused(e.getCause().getMessage());
        }
    }

    // Whether a value is bytes, held or over a source
    private static boolean bytes(final TypedValue value) {
        return value instanceof TypedValue.Stream || value instanceof TypedValue.Bytes;
    }

    // The length of a value's UTF-8 form, where it is known without reading: a held value's, and a
    // stream's whose bytes are UTF-8 already and whose source has said how long it is
    private static long knownLength(final TypedValue value) {
        if (value instanceof final TypedValue.Stream stream) {
            return stream.encoding().isUtf8Compatible() ? stream.length() : StreamSource.UNKNOWN;
        }
        return ((TypedValue.Bytes) value).utf8Length();
    }

    // A reader of a value's UTF-8 form
    private static InputStream utf8(final TypedValue value) {
        if (value instanceof final TypedValue.Bytes held) {
            return new ByteArrayInputStream(held.utf8Array(), held.utf8Offset(), held.utf8Length());
        }
        final TypedValue.Stream stream = (TypedValue.Stream) value;
        final Encoding encoding = stream.encoding();
        // Under the decoder too, so that a source ending short is refused whatever the encoding
        final InputStream raw = stream.length() == StreamSource.UNKNOWN
                ? stream.open()
                : new Whole(stream.open(), stream.length());
        if (encoding.isUtf8Compatible()) {
            return raw;
        }
        // As Encoding.decode reads it: a byte is its code point in Latin-1 and in raw bytes
        final Charset charset = encoding == Encoding.LATIN_1 || encoding == Encoding.RAW
                ? StandardCharsets.ISO_8859_1
                : encoding.charset();
        return new Utf8Of(new InputStreamReader(raw, charset));
    }

    /// A stream's bytes, refused where its source ends before the length the stream said, as a read
    /// of it is: what is compared is then not what the stream holds.
    private static final class Whole extends FilterInputStream {

        private final long length;
        private long read;

        private Whole(final InputStream in, final long length) {
            super(in);
            this.length = length;
        }

        @Override
        public int read() throws IOException {
            final int b = super.read();
            counted(b < 0 ? -1 : 1);
            return b;
        }

        @Override
        public int read(final byte[] into, final int offset, final int count) throws IOException {
            final int n = super.read(into, offset, count);
            counted(n);
            return n;
        }

        // A count read, or the end where it is -1, which before the length is the source's failure
        private void counted(final int n) {
            if (n >= 0) {
                read += n;
            } else if (read < length) {
                throw new IllegalStateException("The stream's source ended " + read + " bytes into it, short of its "
                                                + length);
            }
        }
    }

    /// Text read from a decoder, given back as UTF-8 a chunk at a time. A high surrogate that ends a
    /// chunk is kept for the next, so that a pair split between two is encoded as the one character
    /// it is, not as two that are not: the JDK's decoders do not split a pair, but a reader may.
    static final class Utf8Of extends InputStream {

        private final Reader reader;
        private final char[] chars = new char[CHUNK];
        private int carried;
        private byte[] encoded = new byte[0];
        private int position;
        private boolean ended;

        /// @param reader the text, which this closes
        Utf8Of(final Reader reader) {
            this.reader = reader;
        }

        @Override
        public int read() throws IOException {
            final byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(final byte[] into, final int offset, final int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            while (position == encoded.length) {
                if (!fill()) {
                    return -1;
                }
            }
            final int count = Math.min(length, encoded.length - position);
            System.arraycopy(encoded, position, into, offset, count);
            position += count;
            return count;
        }

        // The next chunk of text encoded; false where the text has ended and nothing is left
        private boolean fill() throws IOException {
            if (ended) {
                return false;
            }
            final int read = reader.read(chars, carried, chars.length - carried);
            final int count;
            final int keep;
            if (read < 0) {
                ended = true;
                count = carried;
                keep = 0;
            } else {
                count = carried + read;
                keep = count > 0 && Character.isHighSurrogate(chars[count - 1]) ? 1 : 0;
            }
            encoded = new String(chars, 0, count - keep).getBytes(StandardCharsets.UTF_8);
            position = 0;
            if (keep == 1) {
                chars[0] = chars[count - 1];
            }
            carried = keep;
            return true;
        }

        @Override
        public void close() throws IOException {
            reader.close();
        }
    }
}
