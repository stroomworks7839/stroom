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

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Bytes over a source compared (design 51 M5): equal where their text is, read only as far as
/// they must be.
class TestStreamComparison {

    @Test
    void aStreamEqualsTheTextItHolds() {
        assertThat(StreamComparison.equal(stream("abc"), TypedValue.of("abc"))).isTrue();
        assertThat(StreamComparison.equal(TypedValue.of("abc"), stream("abc"))).isTrue();
        assertThat(StreamComparison.equal(stream("abc"), TypedValue.of("abd"))).isFalse();
        assertThat(StreamComparison.equal(stream(""), TypedValue.of(""))).isTrue();
        assertThat(StreamComparison.equal(stream("abc"), stream("abc"))).isTrue();
    }

    @Test
    void streamsOfLengthsKnownToDifferAreNotRead() {
        final Counted left = new Counted(bytes(10_000, 'a'), true);
        final Counted right = new Counted(bytes(10_001, 'a'), true);

        assertThat(StreamComparison.equal(left.stream(), right.stream())).isFalse();
        assertThat(left.read + right.read).isZero();
    }

    @Test
    void aStreamOfALengthNotKnownIsReadToTell() {
        // Read to its end, one past the held value's, to know it is longer
        final Counted left = new Counted("abcd".getBytes(StandardCharsets.UTF_8), false);

        assertThat(StreamComparison.equal(left.stream(), TypedValue.of("abc"))).isFalse();
        assertThat(left.read).isEqualTo(4);
    }

    @Test
    void streamsAreReadOnlyToTheFirstChunkThatDiffers() {
        final byte[] large = bytes(StreamComparison.CHUNK * 100, 'a');
        final byte[] other = large.clone();
        other[10] = 'b';
        final Counted left = new Counted(large, true);
        final Counted right = new Counted(other, true);

        assertThat(StreamComparison.equal(left.stream(), right.stream())).isFalse();
        assertThat(left.read).isEqualTo(StreamComparison.CHUNK);
        assertThat(right.read).isEqualTo(StreamComparison.CHUNK);
    }

    @Test
    void streamsTheSameAcrossManyChunksAreEqual() {
        final byte[] large = bytes(StreamComparison.CHUNK * 3 + 7, 'a');
        large[StreamComparison.CHUNK * 3 + 6] = 'z';

        assertThat(StreamComparison.equal(new Counted(large, false).stream(),
                new Counted(large.clone(), true).stream())).isTrue();
        final byte[] last = large.clone();
        last[StreamComparison.CHUNK * 3 + 6] = 'y';
        assertThat(StreamComparison.equal(new Counted(large, false).stream(),
                new Counted(last, false).stream())).isFalse();
    }

    @Test
    void aStreamInAnotherEncodingIsComparedAsItsText() {
        final TypedValue.Stream latin = stream("café €", "windows-1252", Encoding.WINDOWS_1252);

        assertThat(StreamComparison.equal(latin, TypedValue.of("café €"))).isTrue();
        assertThat(StreamComparison.equal(latin, TypedValue.of("cafe €"))).isFalse();
        // Held in another encoding, the same text is the same
        assertThat(StreamComparison.equal(latin,
                TypedValue.of("café €".getBytes(StandardCharsets.UTF_16BE), Encoding.UTF_16BE))).isTrue();
    }

    @Test
    void aCharacterSplitBetweenTwoChunksIsOneCharacter() {
        // U+1F600 in UTF-16 is a pair of surrogates. After one character more, every pair starts at
        // an odd place, so however many characters (an even count) a read of the decoder gives,
        // its end falls within a pair
        final String text = "a" + Character.toString(0x1F600).repeat(StreamComparison.CHUNK) + "b";
        final TypedValue.Stream utf16 = stream(text, "UTF-16BE", Encoding.UTF_16BE);

        assertThat(StreamComparison.equal(utf16, TypedValue.of(text))).isTrue();
    }

    @Test
    void aPairOfSurrogatesAReaderSplitsIsOneCharacter() throws IOException {
        // A reader giving a character at a time ends every read but the last within a pair
        final String text = "a" + Character.toString(0x1F600) + Character.toString(0x1F601) + "b";
        final Reader oneAtATime = new StringReader(text) {
            @Override
            public int read(final char[] into, final int offset, final int length) throws IOException {
                return super.read(into, offset, Math.min(length, 1));
            }
        };

        try (InputStream utf8 = new StreamComparison.Utf8Of(oneAtATime)) {
            assertThat(utf8.readAllBytes()).isEqualTo(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    @Test
    void aSourceThatEndsShortOfItsLengthIsRefused() {
        final StreamSource short1 = new StreamSource() {
            @Override
            public Access access() {
                return Access.SEEKABLE;
            }

            @Override
            public long length() {
                return 4;
            }

            @Override
            public InputStream open(final long position) {
                return new ByteArrayInputStream("abc".getBytes(StandardCharsets.UTF_8));
            }
        };

        assertThatThrownBy(() -> StreamComparison.equal(TypedValue.Stream.over(short1), TypedValue.of("abcd")))
                .isInstanceOf(StreamRefused.class)
                .hasMessage("The stream's source ended 3 bytes into it, short of its 4");
    }

    @Test
    void aDecodedSourceThatEndsShortOfItsLengthIsRefusedToo() {
        // The review of 2a: under the decoder, the UTF-8 form's length is not known, and the
        // source's end went unseen
        final byte[] ten = "abcdefghij".getBytes(StandardCharsets.ISO_8859_1);
        final StreamSource short1 = new StreamSource() {
            @Override
            public Access access() {
                return Access.SEEKABLE;
            }

            @Override
            public long length() {
                return 20;
            }

            @Override
            public InputStream open(final long position) {
                return new ByteArrayInputStream(ten);
            }
        };

        assertThatThrownBy(() -> StreamComparison.equal(TypedValue.Stream.over(short1).in(Encoding.WINDOWS_1252),
                TypedValue.of("abcdefghij")))
                .isInstanceOf(StreamRefused.class)
                .hasMessage("The stream's source ended 10 bytes into it, short of its 20");
    }

    @Test
    void aComparisonThatCannotBeMadeIsFalseNeIncluded() {
        for (final Condition.Compare.Op op : Condition.Compare.Op.values()) {
            assertThat(StreamComparison.compared(op, stream("1"), new TypedValue.Integer(1))).isFalse();
            assertThat(StreamComparison.compared(op, stream("1"), null)).isFalse();
            assertThat(StreamComparison.compared(op, null, stream("1"))).isFalse();
            // No stream: what the strict rule said stands
            assertThat(StreamComparison.compared(op, TypedValue.of("1"), new TypedValue.Integer(1))).isFalse();
        }
    }

    @Test
    void aStreamIsComparedEqualOrNotAndNeverOrdered() {
        assertThat(StreamComparison.compared(Condition.Compare.Op.EQ, stream("a"), TypedValue.of("a"))).isTrue();
        assertThat(StreamComparison.compared(Condition.Compare.Op.NE, stream("a"), TypedValue.of("a"))).isFalse();
        assertThat(StreamComparison.compared(Condition.Compare.Op.NE, stream("a"), TypedValue.of("b"))).isTrue();
        assertThat(StreamComparison.compared(Condition.Compare.Op.EQ, TypedValue.of("b"), stream("a"))).isFalse();
        assertThat(StreamComparison.compared(Condition.Compare.Op.LT, stream("a"), TypedValue.of("b"))).isFalse();
        assertThat(StreamComparison.compared(Condition.Compare.Op.GE, stream("a"), TypedValue.of("a"))).isFalse();
    }

    private static TypedValue.Stream stream(final String text) {
        final byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        return TypedValue.Stream.of(bytes, 0, bytes.length);
    }

    private static TypedValue.Stream stream(final String text, final String charset, final Encoding encoding) {
        final byte[] bytes = text.getBytes(java.nio.charset.Charset.forName(charset));
        return TypedValue.Stream.of(bytes, 0, bytes.length).in(encoding);
    }

    private static byte[] bytes(final int count, final char each) {
        final byte[] bytes = new byte[count];
        Arrays.fill(bytes, (byte) each);
        return bytes;
    }

    /// A source over bytes in memory that counts what is read of it, and says its length or does not.
    private static final class Counted implements StreamSource {

        private final byte[] bytes;
        private final boolean saysLength;
        private long read;

        private Counted(final byte[] bytes, final boolean saysLength) {
            this.bytes = bytes;
            this.saysLength = saysLength;
        }

        TypedValue.Stream stream() {
            return TypedValue.Stream.over(this);
        }

        @Override
        public Access access() {
            return Access.SEEKABLE;
        }

        @Override
        public long length() {
            return saysLength ? bytes.length : UNKNOWN;
        }

        @Override
        public InputStream open(final long position) {
            return new FilterInputStream(new ByteArrayInputStream(bytes, (int) position,
                    bytes.length - (int) position)) {
                @Override
                public int read() throws IOException {
                    final int b = super.read();
                    read += b < 0 ? 0 : 1;
                    return b;
                }

                @Override
                public int read(final byte[] into, final int offset, final int length) throws IOException {
                    final int n = super.read(into, offset, length);
                    read += Math.max(n, 0);
                    return n;
                }
            };
        }
    }
}
