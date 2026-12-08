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

import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.value.StreamSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/// The lines of a run's input worked out from offsets (design 51 M6, M22, M23, step 1d): a line
/// ended by a newline of the run's encoding, a column counting characters, sparse checkpoints, and
/// the bytes counted either as the run reads them once or by the index from a source that seeks.
class TestLineIndex {

    private static final String TEXT = "ab\ncafé=1\n\nlast";

    /// ASCII is located as it always was: a byte a character.
    @Test
    void asciiIsLocatedByLineAndColumn() throws IOException {
        final LineIndex index = readOnce(ascii("ab\ncd=1\n\nlast"), LineIndex.utf8());

        assertThat(index.locate(0)).isEqualTo(new InputLocations.Position(1, 1));
        assertThat(index.locate(1)).isEqualTo(new InputLocations.Position(1, 2));
        assertThat(index.locate(3)).isEqualTo(new InputLocations.Position(2, 1));
        assertThat(index.locate(6)).isEqualTo(new InputLocations.Position(2, 4));
        assertThat(index.locate(8)).isEqualTo(new InputLocations.Position(3, 1));
        assertThat(index.locate(9)).isEqualTo(new InputLocations.Position(4, 1));
    }

    /// In UTF-8 a column counts characters: past "café" is the fifth, though it is the sixth byte.
    @Test
    void aUtf8ColumnCountsCharacters() throws IOException {
        final byte[] bytes = TEXT.getBytes(StandardCharsets.UTF_8);
        final LineIndex index = readOnce(bytes, LineIndex.utf8());

        final int equals = new String(bytes, StandardCharsets.UTF_8).indexOf('=') + 1;
        assertThat(equals).as("a byte past the character offset").isEqualTo(TEXT.indexOf('=') + 1);
        assertThat(index.locate(equals)).isEqualTo(new InputLocations.Position(2, 5));
        assertThat(index.locate(bytes.length - 4)).isEqualTo(new InputLocations.Position(4, 1));
    }

    /// In a single-byte encoding every byte is a character, one above 0x7F included.
    @Test
    void aSingleByteColumnCountsBytes() throws IOException {
        final byte[] bytes = TEXT.getBytes(Charset.forName("windows-1252"));
        final LineIndex index = readOnce(bytes, LineIndex.bytes());

        assertThat(index.locate(TEXT.indexOf('='))).isEqualTo(new InputLocations.Position(2, 5));
        assertThat(index.locate(bytes.length - 4)).isEqualTo(new InputLocations.Position(4, 1));
    }

    /// A UTF-16 input is located in the UTF-8 the run transcodes it to, where the engine places
    /// its matches: a newline is a character of two bytes as stored, and an offset counts UTF-8.
    @Test
    void aUtf16InputIsLocatedInTheUtf8ItIsReadAs() throws IOException {
        for (final Charset utf16 : new Charset[]{StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE}) {
            final LineIndex index = readOnce(TEXT.getBytes(utf16), LineIndex.transcoded(utf16));
            final byte[] read = TEXT.getBytes(StandardCharsets.UTF_8);

            final int equals = new String(read, StandardCharsets.UTF_8).indexOf('=') + 1;
            assertThat(index.locate(equals)).as(utf16.name()).isEqualTo(new InputLocations.Position(2, 5));
            assertThat(index.locate(read.length - 4)).as(utf16.name())
                    .isEqualTo(new InputLocations.Position(4, 1));
        }
    }

    /// A character beyond the basic plane is a pair of surrogates in UTF-16 and four bytes of
    /// UTF-8, one character to the column, whichever read its halves arrive in.
    @Test
    void aPairOfSurrogatesSplitAcrossReadsIsOneCharacter() throws IOException {
        final String text = "x😀y\nz";
        final byte[] stored = text.getBytes(StandardCharsets.UTF_16LE);
        final LineIndex index = LineIndex.transcoded(StandardCharsets.UTF_16LE);
        try (InputStream in = index.reading(StreamSource.forward(new ByteArrayInputStream(stored))).open(0)) {
            // A byte at a time: the pair's halves, and each half's bytes, in separate reads
            while (in.read() >= 0) {
                // counted as it passes
            }
        }

        // x is 1 byte, the emoji 4, y at offset 5 in UTF-8, the third character
        assertThat(index.locate(5)).isEqualTo(new InputLocations.Position(1, 3));
        assertThat(index.locate(7)).isEqualTo(new InputLocations.Position(2, 1));
    }

    /// Over a large input of short lines read once in order, what is held is the bytes an open
    /// match can still reach and a checkpoint for every [LineIndex#SPACING] of them: never one
    /// for every line.
    @Test
    void anInputReadOnceHoldsWhatAMatchCanReachNotItsLines() throws IOException {
        final LineIndex index = LineIndex.utf8();
        final byte[] line = ascii("short\n");
        final int lines = 2_000_000;
        try (InputStream in = index.reading(StreamSource.forward(repeated(line, lines))).open(0)) {
            final byte[] buffer = new byte[8192];
            long read = 0;
            int read2;
            while ((read2 = in.read(buffer)) >= 0) {
                read += read2;
                // The run's matches close as it reads, and the index forgets behind them
                index.forget(Math.max(0, read - 1024));
            }
        }

        assertThat(index.heldBytes()).isLessThan(2L * LineIndex.SPACING + 8192);
        assertThat(index.heldCheckpoints()).isLessThan(4);
        final long last = (long) (lines - 1) * line.length;
        assertThat(index.locate(last)).isEqualTo(new InputLocations.Position(lines, 1));
        assertThat(index.locate(last + 3)).isEqualTo(new InputLocations.Position(lines, 4));
        // What was let go of cannot be reached
        assertThat(index.locate(0)).isEqualTo(InputLocations.Position.NONE);
    }

    /// A source that seeks is read by the index itself: an offset ahead of anything read, one
    /// behind, and one between, each placed from its checkpoint, no more than a chunk of bytes held.
    @Test
    void aSourceThatSeeksIsReadByTheIndexAheadAndBehind(@TempDir final Path directory) throws IOException {
        final byte[] line = ascii("short\n");
        final int lines = 300_000;
        final Path file = directory.resolve("input");
        try (InputStream in = repeated(line, lines)) {
            Files.copy(in, file);
        }
        final LineIndex index = LineIndex.utf8();
        final StreamSource source = new StreamSource.File(file, (long) line.length * lines);

        try (index) {
            assertThat(index.reading(source)).isSameAs(source);

            final long far = (long) (lines - 1) * line.length + 2;
            assertThat(index.locate(far)).isEqualTo(new InputLocations.Position(lines, 3));
            assertThat(index.locate(line.length * 10L)).isEqualTo(new InputLocations.Position(11, 1));
            assertThat(index.locate(line.length * 200_000L + 5)).isEqualTo(new InputLocations.Position(200_001, 6));
            assertThat(index.heldBytes()).isLessThanOrEqualTo(LineIndex.CHUNK);
            assertThat(index.heldCheckpoints()).isBetween(6, 9);
            // Past the end there is nothing to place
            assertThat(index.locate((long) line.length * lines + 1)).isEqualTo(InputLocations.Position.NONE);
        }
    }

    /// A source that seeks but must be transcoded is read once in order through the index, as
    /// the engine reads it: the index cannot read it again from a checkpoint.
    @Test
    void aSourceThatSeeksButIsTranscodedIsReadOnce() {
        final byte[] stored = TEXT.getBytes(StandardCharsets.UTF_16LE);
        final StreamSource source = StreamSource.memory(stored, 0, stored.length);

        assertThat(LineIndex.transcoded(StandardCharsets.UTF_16LE).reading(source).access())
                .isEqualTo(StreamSource.Access.FORWARD);
        assertThat(LineIndex.utf8().reading(source)).isSameAs(source);
    }

    /// A stream root over UTF-16 is read by its format as stored, which the engine does not
    /// transcode: its offsets are the stored bytes, and its characters are decoded from them, a
    /// newline two bytes and a pair of surrogates one character.
    @Test
    void anInputReadAsStoredInUtf16IsLocatedInItsStoredBytes() throws IOException {
        final String text = "ab\nx\uD83D\uDE00=1\nz";
        for (final Charset utf16 : new Charset[]{StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE}) {
            final LineIndex index = readOnce(text.getBytes(utf16), LineIndex.decoded(utf16));

            // '=' is the fourth UTF-16 unit past the newline, the third character
            assertThat(index.locate(2L * text.indexOf('='))).as(utf16.name())
                    .isEqualTo(new InputLocations.Position(2, 3));
            assertThat(index.locate(2L * text.indexOf('z'))).as(utf16.name())
                    .isEqualTo(new InputLocations.Position(3, 1));
        }
    }

    /// A shifting encoding's state is known only at a line's start: a count that starts again from
    /// a place it remembered, or a checkpoint, starts at one, and an offset in the middle of a
    /// shifted run of a line is placed right however often it is asked, behind or ahead.
    @Test
    void aShiftingEncodingIsCountedFromALinesStart(@TempDir final Path directory) throws IOException {
        final Charset jis = Charset.forName("ISO-2022-JP");
        final StringBuilder text = new StringBuilder();
        for (int i = 0; i < 40_000; i++) {
            text.append("k\u65E5\u672C\u8A9E=").append(i).append('\n');
        }
        final byte[] stored = text.toString().getBytes(jis);
        final Path file = directory.resolve("input");
        Files.write(file, stored);
        try (LineIndex index = LineIndex.decoded(jis)) {
            index.reading(new StreamSource.File(file, stored.length));
            // Lines 30000, 10, then 30000 again: ahead, behind, and behind the cursor
            for (final int lineNumber : new int[]{30_000, 10, 30_000, 10}) {
                final long start = offsetOfLine(stored, lineNumber);
                assertThat(index.locate(start)).isEqualTo(new InputLocations.Position(lineNumber, 1));
                // After "k", the escape into the shifted set, and the first two characters: the third
                assertThat(index.locate(start + 1 + 3 + 4)).isEqualTo(new InputLocations.Position(lineNumber, 4));
            }
            // Behind the reading, in the middle of a shifted run and then on in it: where the first
            // was placed is no place to start again, its shift unknown to a fresh decoder
            final long start = offsetOfLine(stored, 20_000);
            assertThat(index.locate(start + 1 + 3 + 2)).isEqualTo(new InputLocations.Position(20_000, 3));
            assertThat(index.locate(start + 1 + 3 + 4)).isEqualTo(new InputLocations.Position(20_000, 4));
        }
    }

    /// A byte order mark opening the input is not a column: the first character after it is the
    /// first of its line, in UTF-8, in UTF-16 transcoded and in UTF-16 read as stored.
    @Test
    void aByteOrderMarkIsNoColumn() throws IOException {
        final String text = "\uFEFFab c\nd";
        assertThat(readOnce(text.getBytes(StandardCharsets.UTF_8), LineIndex.utf8()).locate(3))
                .isEqualTo(new InputLocations.Position(1, 1));
        assertThat(readOnce(text.getBytes(StandardCharsets.UTF_8), LineIndex.utf8()).locate(6))
                .isEqualTo(new InputLocations.Position(1, 4));
        assertThat(readOnce(text.getBytes(StandardCharsets.UTF_16LE),
                LineIndex.transcoded(StandardCharsets.UTF_16LE)).locate(6))
                .isEqualTo(new InputLocations.Position(1, 4));
        assertThat(readOnce(text.getBytes(StandardCharsets.UTF_16BE),
                LineIndex.decoded(StandardCharsets.UTF_16BE)).locate(2))
                .isEqualTo(new InputLocations.Position(1, 1));
        assertThat(readOnce(text.getBytes(StandardCharsets.UTF_16BE),
                LineIndex.decoded(StandardCharsets.UTF_16BE)).locate(8))
                .isEqualTo(new InputLocations.Position(1, 4));
        // Only on the first line, and only where the input opens with one
        assertThat(readOnce(text.getBytes(StandardCharsets.UTF_8), LineIndex.utf8()).locate(8))
                .isEqualTo(new InputLocations.Position(2, 1));
        assertThat(readOnce(ascii("ab c"), LineIndex.utf8()).locate(3))
                .isEqualTo(new InputLocations.Position(1, 4));
    }

    /// Placed in order, a source that seeks is opened once and read once, as far as the last
    /// offset asked and no further; one a little behind is placed from what was last read, without
    /// opening it again.
    @Test
    void aSourceThatSeeksIsReadOnceWhenPlacedInOrder() {
        final byte[] line = ascii("short\n");
        // Some 200 KiB past the second checkpoint: the bytes held start after it
        final int lines = 77_000;
        final byte[] bytes = new byte[line.length * lines];
        for (int i = 0; i < lines; i++) {
            System.arraycopy(line, 0, bytes, i * line.length, line.length);
        }
        final Opened source = new Opened(bytes);
        try (LineIndex index = LineIndex.utf8()) {
            index.reading(source);
            long last = 0;
            int lastLine = 0;
            for (int i = 0; i < lines; i += 7) {
                last = (long) i * line.length + 2;
                lastLine = i + 1;
                assertThat(index.locate(last)).isEqualTo(new InputLocations.Position(i + 1, 3));
            }
            assertThat(source.opens).isEqualTo(1);
            assertThat(source.read).isEqualTo(last);
            // A little behind: what was last read
            assertThat(index.locate(last - line.length)).isEqualTo(new InputLocations.Position(lastLine - 1, 3));
            assertThat(index.locate(last - 9 * line.length)).isEqualTo(new InputLocations.Position(lastLine - 9, 3));
            assertThat(source.opens).isEqualTo(1);
            // Far behind: read again from its checkpoint
            assertThat(index.locate(line.length * 3L)).isEqualTo(new InputLocations.Position(4, 1));
            assertThat(source.opens).isEqualTo(2);
        }
    }

    /// What the run reads through the index cannot be read twice: a skip of nothing skips nothing,
    /// and the stream cannot be marked and reset.
    @Test
    void theStreamReadThroughTheIndexIsCountedOnce() throws IOException {
        final LineIndex index = LineIndex.utf8();
        // A stream that resets to its start unmarked, as a ByteArrayInputStream does
        try (InputStream in = index.counting(new ByteArrayInputStream(ascii("ab\ncd\n")))) {
            assertThat(in.skip(-1)).isZero();
            assertThat(in.skip(0)).isZero();
            assertThat(in.markSupported()).isFalse();
            in.mark(100);
            assertThat(in.read()).isEqualTo('a');
            org.assertj.core.api.Assertions.assertThatThrownBy(in::reset).isInstanceOf(IOException.class);
            assertThat(in.skip(2)).isEqualTo(2);
            in.readAllBytes();
        }
        assertThat(index.locate(3)).isEqualTo(new InputLocations.Position(2, 1));
        assertThat(index.locate(6)).isEqualTo(new InputLocations.Position(3, 1));
    }

    /// What has no place in the input has none in its lines.
    @Test
    void anUnlocatableOffsetHasNoPosition() throws IOException {
        final LineIndex index = readOnce(ascii("ab\n"), LineIndex.utf8());

        assertThat(index.locate(Instrument.UNLOCATABLE)).isEqualTo(InputLocations.Position.NONE);
        assertThat(index.locate(-1)).isEqualTo(InputLocations.Position.NONE);
        assertThat(index.locate(4)).isEqualTo(InputLocations.Position.NONE);
    }

    // An index over the bytes, read once in order to their end
    private static LineIndex readOnce(final byte[] bytes, final LineIndex index) throws IOException {
        try (InputStream in = index.reading(StreamSource.forward(new ByteArrayInputStream(bytes))).open(0)) {
            in.readAllBytes();
        }
        return index;
    }

    // The offset the line, one-based, starts at
    private static long offsetOfLine(final byte[] bytes, final int line) {
        int seen = 1;
        for (int i = 0; i < bytes.length && seen < line; i++) {
            if (bytes[i] == '\n') {
                seen++;
                if (seen == line) {
                    return i + 1;
                }
            }
        }
        return 0;
    }

    private static byte[] ascii(final String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    // The line, so many times, made as it is read
    private static InputStream repeated(final byte[] line, final int times) {
        return new InputStream() {
            private long at;
            private final long length = (long) line.length * times;

            @Override
            public int read() {
                return at < length ? line[(int) (at++ % line.length)] : -1;
            }

            @Override
            public int read(final byte[] into, final int offset, final int count) {
                if (at >= length) {
                    return -1;
                }
                final int n = (int) Math.min(count, length - at);
                for (int i = 0; i < n; i++) {
                    into[offset + i] = line[(int) (at++ % line.length)];
                }
                return n;
            }
        };
    }

    /// Bytes that seek, counting how often they are opened and how much is read of them.
    private static final class Opened implements StreamSource {

        private final byte[] bytes;
        private int opens;
        private long read;

        private Opened(final byte[] bytes) {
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
            opens++;
            return new ByteArrayInputStream(bytes, (int) position, bytes.length - (int) position) {
                @Override
                public synchronized int read(final byte[] into, final int offset, final int length) {
                    final int n = super.read(into, offset, length);
                    read += Math.max(n, 0);
                    return n;
                }

                @Override
                public synchronized int read() {
                    final int b = super.read();
                    read += b < 0 ? 0 : 1;
                    return b;
                }
            };
        }
    }
}
