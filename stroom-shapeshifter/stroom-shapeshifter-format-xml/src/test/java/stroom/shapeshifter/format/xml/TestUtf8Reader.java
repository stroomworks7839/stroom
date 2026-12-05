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

package stroom.shapeshifter.format.xml;

import stroom.shapeshifter.engine.format.Records;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/// The characters of a region's UTF-8, decoded strictly and placed among its bytes (design 50 step
/// 3c).
class TestUtf8Reader {

    @Test
    void itDecodesAsTheJdksStrictDecoderDoesAndStopsWhereItRefuses() throws IOException {
        // Random bytes, mostly text of every width and some not UTF-8 at all, against the decoder
        // the held reading used: the same characters, and the same first byte refused
        final Random random = new Random(50);
        for (int round = 0; round < 2000; round++) {
            final byte[] data = sample(random);
            final Expected expected = jdk(data);
            try (Utf8Reader reader = reader(data)) {
                final String read = readAll(reader, 1 + random.nextInt(7));

                assertThat(read).as("round %d", round).isEqualTo(expected.text());
                assertThat(reader.notUtf8()).as("round %d", round).isEqualTo(expected.notUtf8());
            }
        }
    }

    @Test
    void aPairSplitAcrossReadsIsHandedOverWhole() throws IOException {
        final String text = "a😀b";
        try (Utf8Reader reader = reader(text.getBytes(StandardCharsets.UTF_8))) {
            assertThat(readAll(reader, 1)).isEqualTo(text);
        }
    }

    @Test
    void aByteOrderMarkIsPassedOverAndTheBytesCountedPastIt() throws IOException {
        final byte[] data = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'a', '<'};
        try (Utf8Reader reader = reader(data)) {
            assertThat(readAll(reader, 4)).isEqualTo("a<");
            assertThat(reader.begin()).isEqualTo(3);
            assertThat(reader.byteAt(1)).isEqualTo(4);
            assertThat(reader.decoded()).isEqualTo(5);
        }
    }

    @Test
    void aCharacterIsPlacedAtItsByteAndAByteOnItsLine() throws IOException {
        // é is two bytes, 😀 four and two characters, € three
        final String text = "aé\n😀€x\nz";
        try (Utf8Reader reader = reader(text.getBytes(StandardCharsets.UTF_8))) {
            readAll(reader, 3);

            assertThat(reader.byteAt(0)).isZero();
            assertThat(reader.byteAt(2)).isEqualTo(3);
            assertThat(reader.byteAt(3)).isEqualTo(4);
            assertThat(reader.byteAt(5)).isEqualTo(8);
            assertThat(reader.byteAt(6)).isEqualTo(11);
            assertThat(reader.byteAt(7)).isEqualTo(12);
            assertThat(reader.place(11)).isEqualTo("line 2, character 3 of the line");
            assertThat(reader.place(13)).isEqualTo("line 3, character 1 of the line");
        }
    }

    @Test
    void placesAfterThePlaceLetGoAreStillKnown() throws IOException {
        final String text = "é\néé\nab😀c";
        try (Utf8Reader reader = reader(text.getBytes(StandardCharsets.UTF_8))) {
            readAll(reader, 2);
            // Let go of all before the second line's second é
            reader.release(5);

            assertThat(reader.byteAt(4)).isEqualTo(7);
            assertThat(reader.place(5)).isEqualTo("line 2, character 2 of the line");
            assertThat(reader.place(10)).isEqualTo("line 3, character 3 of the line");
            assertThat(reader.place(14)).isEqualTo("line 3, character 4 of the line");
        }
    }

    @Test
    void whereMarkupIsOpenAndWhetherTheBytesEndBetweenMarkupIsKnown() throws IOException {
        try (Utf8Reader open = reader(bytes("<a>x</a><b c=\"y"));
             Utf8Reader closed = reader(bytes("<a>x</a> \n "));
             Utf8Reader text = reader(bytes("<a>x</a>tail"))) {
            readAll(open, 3);
            readAll(closed, 3);
            readAll(text, 3);

            assertThat(open.cut()).isEqualTo(8);
            assertThat(closed.cut()).isEqualTo(11);
            assertThat(closed.endsBetweenMarkup()).isTrue();
            assertThat(text.endsBetweenMarkup()).isFalse();
        }
    }

    @Test
    void aRecordsBytesAreTakenFromThoseKeptAndRefusedPastTheLimit() throws IOException {
        final byte[] data = bytes("0123456789abcdefghij");
        try (Utf8Reader reader = new Utf8Reader(new ByteArrayInputStream(data), true, 8)) {
            readAll(reader, 3);

            assertThat(reader.take(12, 20)).isEqualTo(bytes("cdefghij"));
            assertThat(reader.take(11, 20)).as("more than the limit").isNull();
            assertThat(reader.take(2, 6)).as("no longer kept").isNull();
        }
    }

    @Test
    void aRecordStillInTheBufferIsRefusedPastTheLimitToo() throws IOException {
        // A read that fills the caller's buffer before the bytes run out leaves those it decoded
        // where they were read, none of them yet kept: the limit is held there as well
        final byte[] data = bytes("0123456789abcdefghij");
        try (Utf8Reader reader = new Utf8Reader(new ByteArrayInputStream(data), true, 8)) {
            assertThat(reader.read(new char[19], 0, 19)).isEqualTo(19);

            assertThat(reader.take(0, 10)).isNull();
            assertThat(reader.take(5, 13)).isEqualTo(bytes("56789abc"));
        }
    }

    @Test
    void noMoreLinesNorRunsAreNotedThanTheBoundAndOnesFurtherBackAreSaidToBe() throws IOException {
        // Forty lines, each a run of one byte's characters and one of two bytes', and nothing let
        // go, as within one long text: the notes keep the last few, the lines still counted
        final byte[] data = bytes("ab\u00e9\n".repeat(40));
        try (Utf8Reader reader = new Utf8Reader(new ByteArrayInputStream(data), false, Integer.MAX_VALUE, 4)) {
            readAll(reader, 7);
            final long lastLine = 39 * 5;

            assertThat(reader.place(lastLine + 2)).isEqualTo("line 40, character 3 of the line");
            assertThat(reader.byteAt(39 * 4 + 2)).isEqualTo(lastLine + 2);
            assertThat(reader.place(0)).isEqualTo("a line before line 39, further back than the lines kept count");
            assertThat(reader.byteAt(2)).isEqualTo(Records.NOWHERE);
        }
    }

    @Test
    void aLineWithMoreRunsThanTheBoundIsPlacedButNotItsCharacter() throws IOException {
        final byte[] data = bytes("a\u00e9".repeat(10));
        try (Utf8Reader reader = new Utf8Reader(new ByteArrayInputStream(data), false, Integer.MAX_VALUE, 4)) {
            readAll(reader, 7);

            assertThat(reader.place(28)).isEqualTo("line 1, further into the line than the characters kept count");
            assertThat(reader.byteAt(19)).isEqualTo(28);
        }
    }

    private static Utf8Reader reader(final byte[] data) {
        return new Utf8Reader(new ByteArrayInputStream(data), false, Integer.MAX_VALUE);
    }

    private static String readAll(final Utf8Reader reader, final int bufferLength) throws IOException {
        final StringBuilder read = new StringBuilder();
        final char[] buffer = new char[bufferLength];
        int n;
        while ((n = reader.read(buffer, 0, buffer.length)) >= 0) {
            read.append(buffer, 0, n);
        }
        return read.toString();
    }

    // Text of every width, now and then a byte or a sequence that is no UTF-8
    private static byte[] sample(final Random random) {
        final StringBuilder text = new StringBuilder();
        final int length = random.nextInt(40);
        for (int i = 0; i < length; i++) {
            switch (random.nextInt(5)) {
                case 0 -> text.append((char) ('a' + random.nextInt(26)));
                case 1 -> text.append((char) (0x80 + random.nextInt(0x780)));
                case 2 -> text.append((char) (0x800 + random.nextInt(0xD000)));
                case 3 -> text.appendCodePoint(0x10000 + random.nextInt(0xFFFFF));
                default -> text.append('\n');
            }
        }
        final byte[] data = text.toString().getBytes(StandardCharsets.UTF_8);
        if (data.length > 0 && random.nextInt(3) == 0) {
            data[random.nextInt(data.length)] = (byte) random.nextInt(256);
        }
        return data;
    }

    private static Expected jdk(final byte[] data) {
        final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        final ByteBuffer in = ByteBuffer.wrap(data);
        final CharBuffer out = CharBuffer.allocate(data.length * 2 + 1);
        final CoderResult result = decoder.decode(in, out, true);
        out.flip();
        // The JDK's decoder may stop before a sequence it is unsure of; what it handed over is the
        // characters before the byte it refuses
        return new Expected(out.toString(), result.isError() ? in.position() : -1);
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /// What the JDK's decoder reads: the characters, and the first byte it refuses, or -1.
    private record Expected(String text, long notUtf8) {

    }
}
