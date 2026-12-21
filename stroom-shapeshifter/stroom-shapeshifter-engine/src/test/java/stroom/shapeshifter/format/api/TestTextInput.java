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

package stroom.shapeshifter.format.api;

import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A stream's text as UTF-8, decoded as it is read where it is in another encoding (design 50
/// step 3d).
class TestTextInput {

    private static final List<Encoding> ENCODINGS = List.of(Encoding.WINDOWS_1252, Encoding.UTF_16LE,
            Encoding.UTF_16BE, Encoding.SHIFT_JIS, Encoding.GB18030, Encoding.ISO_2022_JP, Encoding.KOI8_R);

    @Test
    void textInAnotherEncodingIsTheJdksDecodingOfItHandedOverAsUtf8() throws IOException {
        // Text longer than the buffers, of every character each encoding holds, handed over by the
        // source a few bytes at a time and read a few at a time: characters cut between the
        // source's reads, and pairs between the buffers', are whole in what is handed over. A
        // character an encoding holds may come back another, Shift_JIS's yen a backslash, so what
        // is handed over is the JDK's decoding of the bytes, not the text they were made from
        final Random random = new Random(3);
        for (final Encoding encoding : ENCODINGS) {
            for (int round = 0; round < 3; round++) {
                final String text = sample(random, encoding.charset().newEncoder(), 20_000);
                final byte[] bytes = text.getBytes(encoding.charset());
                try (TextInput in = TextInput.open(forward(bytes, random).in(encoding))) {
                    assertThat(readAll(in, random)).as("%s round %d", encoding, round)
                            .isEqualTo(new String(bytes, encoding.charset()).getBytes(StandardCharsets.UTF_8));
                    assertThat(in.problem()).isNull();
                }
            }
        }
    }

    @Test
    void aByteAtATimeReadsTheSame() throws IOException {
        final String text = "naïve 😀 café";
        try (TextInput in = TextInput.open(TypedValue.Stream.of(utf16(text), 0, utf16(text).length)
                .in(Encoding.UTF_16LE))) {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            int b;
            while ((b = in.read()) >= 0) {
                out.write(b);
            }
            assertThat(out.toByteArray()).isEqualTo(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    @Test
    void textInUtf8IsItsOwnBytesUnchecked() throws IOException {
        // A byte that is no UTF-8 is for the parser to refuse where it lies, not for this
        final byte[] bytes = {'a', (byte) 0xC0, 'b'};
        try (TextInput in = TextInput.open(TypedValue.Stream.of(bytes, 0, 3))) {
            assertThat(in.readAllBytes()).isEqualTo(bytes);
            assertThat(in.problem()).isNull();
        }
    }

    @Test
    void bytesThatAreNotTextInTheEncodingEndItTheTextBeforeThemHandedOver() throws IOException {
        // 0x81 is no character in windows-1252, and a byte left over is half of one in UTF-16
        final byte[] latin = {'a', 'b', (byte) 0x81, 'c', 'd'};
        final byte[] odd = {'a', 0, 'b', 0, 'c'};
        try (TextInput in = TextInput.open(TypedValue.Stream.of(latin, 0, 5).in(Encoding.WINDOWS_1252))) {
            assertThat(in.read()).isEqualTo('a');
            assertThat(in.problem()).as("not all before it handed over").isNull();
            assertThat(in.read()).isEqualTo('b');
            assertThat(in.read()).isEqualTo(-1);
            assertThat(in.problem()).isEqualTo("the content is not windows-1252 text: Input length = 1");
        }
        try (TextInput in = TextInput.open(TypedValue.Stream.of(odd, 0, 5).in(Encoding.UTF_16LE))) {
            assertThat(in.readAllBytes()).isEqualTo(new byte[]{'a', 'b'});
            assertThat(in.problem()).isEqualTo("the content is not utf-16le text: Input length = 1");
        }
    }

    @Test
    void aSourceEndingShortIsThatNotTheCharacterItCut() throws IOException {
        final byte[] odd = {'a', 0, 'b', 0, 'c'};
        final TypedValue.Stream stream = TypedValue.Stream.over(StreamSource.forward(new ByteArrayInputStream(odd)))
                .slice(0, 10)
                .in(Encoding.UTF_16LE);
        try (TextInput in = TextInput.open(stream)) {
            assertThat(in.readAllBytes()).isEqualTo(new byte[]{'a', 'b'});
            assertThat(in.problem()).isEqualTo(
                    "the content cannot be read: The stream's source ended 5 bytes into it, short of its 10");
        }
    }

    @Test
    void aSourceThatFailsToReadFailsUncheckedDecodedOrNot() throws IOException {
        for (final Encoding encoding : List.of(Encoding.UTF_8, Encoding.UTF_16LE)) {
            try (InputStream in = TextInput.open(TypedValue.Stream.over(StreamSource.forward(new Failing()))
                    .in(encoding))) {

                assertThatThrownBy(() -> in.read(new byte[4], 0, 4)).as("%s", encoding)
                        .isInstanceOf(UncheckedIOException.class)
                        .hasMessageContaining("read failed");
            }
        }
    }

    // Text of characters the encoding holds, a few of them supplementary where it holds those
    /// A text format's opening: a stream over memory whose text is UTF-8 is read where it lies,
    /// and any other forward, as UTF-8.
    @Test
    void aTextFormatReadsUtf8InMemoryWhereItLiesAndAnyOtherForward() throws IOException {
        final byte[] utf8 = "abc".getBytes(StandardCharsets.UTF_8);
        final List<String> opened = new ArrayList<>();
        final WholeStream.Opener whole = (data, from, to) -> {
            opened.add("whole " + (to - from));
            return Records.unreadable("whole");
        };

        TextInput.records(TypedValue.Stream.of(utf8, 0, 3), whole, input -> {
            opened.add("forward");
            return Records.unreadable("forward");
        });
        TextInput.records(TypedValue.Stream.over(StreamSource.forward(new ByteArrayInputStream(utf8))), whole,
                input -> {
                    opened.add("forward " + new String(readQuietly(input), StandardCharsets.UTF_8));
                    return Records.unreadable("forward");
                });
        final byte[] latin = {'c', 'a', 'f', (byte) 0xE9};
        TextInput.records(TypedValue.Stream.of(latin, 0, 4).in(Encoding.WINDOWS_1252), whole, input -> {
            opened.add("forward " + new String(readQuietly(input), StandardCharsets.UTF_8));
            return Records.unreadable("forward");
        });

        assertThat(opened).containsExactly("whole 3", "forward abc", "forward caf\u00e9");
    }

    /// A stream read once and past its start cannot be opened again: unreadable, not thrown.
    @Test
    void aStreamPastItsStartIsUnreadable() throws IOException {
        final TypedValue.Stream stream = TypedValue.Stream.over(StreamSource.forward(
                new ByteArrayInputStream("abc".getBytes(StandardCharsets.UTF_8))));
        try (TextInput first = TextInput.open(stream)) {
            first.readAllBytes();
        }

        final Records records = TextInput.records(stream, (data, from, to) -> Records.unreadable("whole"),
                input -> Records.unreadable("forward"));

        assertThat(records.next(new TypedValue[1])).isEqualTo(Records.UNREADABLE);
        assertThat(records.problem()).startsWith("the content cannot be read: ");
    }

    private static String sample(final Random random, final CharsetEncoder encoder, final int length) {
        final StringBuilder text = new StringBuilder();
        while (text.length() < length) {
            final int point = switch (random.nextInt(4)) {
                case 0 -> 0x20 + random.nextInt(0x5F);
                case 1 -> 0xA0 + random.nextInt(0x160);
                case 2 -> 0x3000 + random.nextInt(0x7000);
                default -> 0x1F600 + random.nextInt(0x40);
            };
            final String character = Character.toString(point);
            if (encoder.canEncode(character)) {
                text.append(character);
            }
        }
        return text.toString();
    }

    private static byte[] readQuietly(final InputStream in) {
        try (in) {
            return in.readAllBytes();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] readAll(final InputStream in, final Random random) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buffer = new byte[64];
        int n;
        while ((n = in.read(buffer, 0, 1 + random.nextInt(buffer.length))) >= 0) {
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static TypedValue.Stream forward(final byte[] bytes, final Random random) {
        return TypedValue.Stream.over(StreamSource.forward(new Dribble(bytes, random)));
    }

    private static byte[] utf16(final String text) {
        return text.getBytes(StandardCharsets.UTF_16LE);
    }

    /// A source that hands over a few bytes at a time, as many as it chooses.
    private static final class Dribble extends InputStream {

        private final byte[] bytes;
        private final Random random;
        private int at;

        /// A source of bytes.
        ///
        /// @param bytes  the bytes
        /// @param random how many each read hands over
        Dribble(final byte[] bytes, final Random random) {
            this.bytes = bytes;
            this.random = random;
        }

        /// The next byte.
        ///
        /// @return the byte, or -1 at the end
        @Override
        public int read() {
            return at < bytes.length ? bytes[at++] & 0xFF : -1;
        }

        /// One to seventeen bytes, however many are asked for.
        ///
        /// @param buffer where they go
        /// @param offset where in the buffer
        /// @param length the most asked for
        /// @return how many, or -1 at the end
        @Override
        public int read(final byte[] buffer, final int offset, final int length) {
            if (at == bytes.length) {
                return -1;
            }
            final int n = Math.min(Math.min(length, 1 + random.nextInt(17)), bytes.length - at);
            System.arraycopy(bytes, at, buffer, offset, n);
            at += n;
            return n;
        }
    }

    /// A source whose every read fails.
    private static final class Failing extends InputStream {

        /// Fail.
        ///
        /// @return nothing
        /// @throws IOException always
        @Override
        public int read() throws IOException {
            throw new IOException("read failed");
        }

        /// Fail.
        ///
        /// @param buffer unused
        /// @param offset unused
        /// @param length unused
        /// @return nothing
        /// @throws IOException always
        @Override
        public int read(final byte[] buffer, final int offset, final int length) throws IOException {
            throw new IOException("read failed");
        }
    }
}
