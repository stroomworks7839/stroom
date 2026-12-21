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

import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.StreamSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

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
    /// behind, and one between, each placed from its checkpoint, no more held than
    /// [LineIndex#HELD_BEHIND] and a spacing. Its checkpoints are kept, one a spacing, for the whole
    /// input (design 53 S1-5).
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
            final StreamSource read = index.reading(source);
            assertThat(read.access()).isEqualTo(StreamSource.Access.SEEKABLE);
            assertThat(read.length()).isEqualTo(source.length());

            final long far = (long) (lines - 1) * line.length + 2;
            assertThat(index.locate(far)).isEqualTo(new InputLocations.Position(lines, 3));
            assertThat(index.locate(line.length * 10L)).isEqualTo(new InputLocations.Position(11, 1));
            assertThat(index.locate(line.length * 200_000L + 5)).isEqualTo(new InputLocations.Position(200_001, 6));
            // From the checkpoint before what is held behind: never more than that and a spacing
            assertThat(index.heldBytes()).isLessThanOrEqualTo(LineIndex.HELD_BEHIND + LineIndex.SPACING);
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
        assertThat(LineIndex.utf8().reading(source).access()).isEqualTo(StreamSource.Access.SEEKABLE);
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
        // Some 460 KB, more than a checkpoint's spacing and less than what is held behind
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
            // The whole input, under what is held behind the reading: nothing is read again
            assertThat(index.locate(line.length * 3L)).isEqualTo(new InputLocations.Position(4, 1));
            assertThat(source.opens).isEqualTo(1);
        }
    }

    /// A source that seeks, read by the run in order as a text root reads it, is counted as it
    /// passes (design 51 step 1e): the index opens it no further time and reads none of it again,
    /// and holds only what an open match can reach.
    @Test
    void aSourceThatSeeksReadInOrderByTheRunIsCountedAsItPasses() throws IOException {
        final byte[] line = ascii("short\n");
        final int lines = 200_000;
        final Opened source = new Opened(repeated(line, lines).readAllBytes());
        try (LineIndex index = LineIndex.utf8()) {
            final StreamSource read = index.reading(source);
            try (InputStream in = read.open(0)) {
                final byte[] buffer = new byte[8192];
                long reached = 0;
                int n;
                while ((n = in.read(buffer)) >= 0) {
                    reached += n;
                    // Matches placed a little behind the reading, closing as it goes
                    final long behind = Math.max(0, reached - 4096) / line.length * line.length;
                    assertThat(index.locate(behind)).isEqualTo(
                            new InputLocations.Position((int) (behind / line.length) + 1, 1));
                    index.forget(behind);
                }
            }

            assertThat(source.opens).isEqualTo(1);
            assertThat(source.read).isEqualTo((long) line.length * lines);
            assertThat(index.heldBytes()).isLessThan(LineIndex.SPACING + 8192L);
            // Behind what is held, the source is read again from a checkpoint
            assertThat(index.locate(line.length * 5L)).isEqualTo(new InputLocations.Position(6, 1));
        }
    }

    /// An offset ahead of the run's reading is read by the index itself, and what the run then
    /// reads of it is not counted twice; a reader opened past where the counting has got is not
    /// counted at all, the bytes between it and the counting being unknown.
    @Test
    void aSourceThatSeeksIsReadAheadOfTheRunAndNotCountedTwice() throws IOException {
        final byte[] bytes = ascii("ab\ncd\nef\ngh\nij\n");
        final Opened source = new Opened(bytes);
        try (LineIndex index = LineIndex.utf8()) {
            final StreamSource read = index.reading(source);
            // A reader opened ahead reads, uncounted
            try (InputStream far = read.open(9)) {
                assertThat(far.readAllBytes()).hasSize(bytes.length - 9);
            }
            try (InputStream in = read.open(0)) {
                assertThat(in.readNBytes(4)).hasSize(4);
                // Ahead of the run: the index reads to it itself
                assertThat(index.locate(12)).isEqualTo(new InputLocations.Position(5, 1));
                // The run reads on over what the index read: counted once
                in.readAllBytes();
            }
            assertThat(index.locate(3)).isEqualTo(new InputLocations.Position(2, 1));
            assertThat(index.locate(14)).isEqualTo(new InputLocations.Position(5, 3));
            assertThat(index.locate(15)).isEqualTo(new InputLocations.Position(6, 1));
            // The run has read past where the index's own reader stopped: it opens a new one
            assertThat(index.locate(bytes.length + 1L)).isEqualTo(InputLocations.Position.NONE);
        }
    }

    /// Over a source that seeks, what is held is bounded even where no match closes, or one stays
    /// open over the whole input: what is further behind the reading than [LineIndex#HELD_BEHIND]
    /// is let go of, and read again from its checkpoint when it is asked.
    @Test
    void aSourceThatSeeksHoldsABoundedWindowWhateverStaysOpen() throws IOException {
        final byte[] line = ascii("short\n");
        final int lines = 1_000_000;
        final Opened source = new Opened(repeated(line, lines).readAllBytes());
        try (LineIndex index = LineIndex.utf8()) {
            try (InputStream in = index.reading(source).open(0)) {
                // A match open from the start to the end: nothing is ever forgotten
                index.forget(0);
                in.readAllBytes();
            }

            assertThat(index.heldBytes()).isLessThanOrEqualTo(LineIndex.HELD_BEHIND + LineIndex.SPACING);
            assertThat(source.opens).isEqualTo(1);
            assertThat(index.locate(line.length * 3L + 1)).isEqualTo(new InputLocations.Position(4, 2));
            assertThat(source.opens).isEqualTo(2);
            // A little behind the reading is still held
            assertThat(index.locate((long) (lines - 1000) * line.length)).isEqualTo(
                    new InputLocations.Position(lines - 999, 1));
            assertThat(source.opens).isEqualTo(2);
        }
    }

    /// Where the index's own reader fails part way, the next offset asked ahead is read by a reader
    /// opened at where the counting has got, not by the one whose place is unknown.
    @Test
    void aReaderThatFailsIsNotReadOn() {
        final byte[] bytes = ascii("ab\ncd\nef\ngh\n");
        final Opened source = new Opened(bytes);
        source.failAfter = 5;
        try (LineIndex index = LineIndex.utf8()) {
            index.reading(source);

            assertThat(index.locate(9)).isEqualTo(InputLocations.Position.NONE);
            source.failAfter = -1;
            assertThat(index.locate(9)).isEqualTo(new InputLocations.Position(4, 1));
            assertThat(index.locate(4)).isEqualTo(new InputLocations.Position(2, 2));
        }
    }

    /// A run that reads a source that seeks a byte at a time, as a binary format may, has every
    /// byte counted as it passes, the index reading none of it itself.
    @Test
    void aSourceThatSeeksReadAByteAtATimeIsCountedAsItPasses() throws IOException {
        final Opened source = new Opened(ascii("ab\ncd\n"));
        try (LineIndex index = LineIndex.utf8()) {
            try (InputStream in = index.reading(source).open(0)) {
                while (in.read() >= 0) {
                    // counted as it passes
                }
            }

            assertThat(index.locate(4)).isEqualTo(new InputLocations.Position(2, 2));
            assertThat(source.opens).isEqualTo(1);
        }
    }

    /// A run's reader that skips is where it skipped to: what it reads after is not counted as if
    /// from where it began, and the index reads what it passed over itself.
    @Test
    void aSkipOverASourceThatSeeksLeavesNothingMiscounted() throws IOException {
        // Lines of different lengths, so that a count from the wrong place lands elsewhere
        final byte[] bytes = ascii("abcd\nx\nef\n");
        try (LineIndex index = LineIndex.utf8()) {
            final StreamSource read = index.reading(new Opened(bytes));
            try (InputStream in = read.open(0)) {
                assertThat(in.skip(5)).isEqualTo(5);
                in.readAllBytes();
            }
            assertThat(index.locate(3)).isEqualTo(new InputLocations.Position(1, 4));
            assertThat(index.locate(5)).isEqualTo(new InputLocations.Position(2, 1));
            assertThat(index.locate(8)).isEqualTo(new InputLocations.Position(3, 2));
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

    /// Counted a span at a time between checkpoints, an input is placed as counting a byte at a time
    /// places it: seeded inputs of short lines and lines longer than a checkpoint's spacing, of
    /// one-byte and longer characters, some opening with a byte-order mark, read once in order in
    /// reads of random sizes, or from a source that seeks, read a third of the way by the run and
    /// the rest by the index itself, and placed in order, out of order and again.
    @Test
    void anInputCountedASpanAtATimeIsPlacedAsAByteAtATime() throws IOException {
        for (long seed = 1; seed <= 8; seed++) {
            final Random random = new Random(seed);
            final boolean marked = seed % 4 == 3;
            final byte[] bytes = mixed(random, LineIndex.SPACING * 2 + random.nextInt(4096), marked);
            final boolean utf8 = seed % 2 == 1;
            final LineIndex fresh = utf8 ? LineIndex.utf8() : LineIndex.bytes();
            final LineIndex index = seed % 4 < 2
                    ? readInReads(bytes, fresh, random)
                    : readAThird(bytes, fresh, random);
            final long[] offsets = new long[400];
            for (int i = 0; i < offsets.length; i++) {
                offsets[i] = random.nextInt(bytes.length + 1);
            }
            final long[] sorted = offsets.clone();
            Arrays.sort(sorted);
            for (final long[] order : List.of(sorted, offsets, sorted)) {
                for (final long offset : order) {
                    assertThat(index.locate(offset)).as("seed %d, offset %d", seed, offset)
                            .isEqualTo(placedByHand(bytes, (int) offset, utf8, marked && utf8));
                }
            }
        }
    }

    // Lines of every length, some longer than the spacing, of ASCII and of two-, three- and
    // four-byte characters, opening with no mark
    private static byte[] mixed(final Random random, final int length, final boolean marked) {
        final String[] pieces = {"a", "b", "=", " ", "é", "日", "😀", "\n", "\n\n"};
        final StringBuilder text = new StringBuilder(marked ? (char) 0xFEFF + "x" : "x");
        while (text.length() < length) {
            if (random.nextInt(50) == 0) {
                text.append("y".repeat(random.nextInt(LineIndex.SPACING + 1000)));
            }
            text.append(pieces[random.nextInt(pieces.length)]);
        }
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    // Read once in order through the index, in reads of random sizes
    private static LineIndex readInReads(final byte[] bytes, final LineIndex index, final Random random)
            throws IOException {
        try (InputStream in = index.reading(StreamSource.forward(new ByteArrayInputStream(bytes))).open(0)) {
            final byte[] buffer = new byte[70_000];
            while (in.read(buffer, 0, 1 + random.nextInt(buffer.length)) >= 0) {
                // read for the counting
            }
        }
        return index;
    }

    // A source that seeks, read through the index by the run in reads of random sizes a third of the
    // way, the index left to read the rest itself
    private static LineIndex readAThird(final byte[] bytes, final LineIndex index, final Random random)
            throws IOException {
        try (InputStream in = index.reading(new Opened(bytes)).open(0)) {
            final byte[] buffer = new byte[70_000];
            int read = 0;
            while (read < bytes.length / 3) {
                read += Math.max(0, in.read(buffer, 0, 1 + random.nextInt(buffer.length)));
            }
        }
        return index;
    }

    // The line and column of an offset counted by hand: a line after each newline, a column a
    // character, a UTF-8 character a byte that does not continue one, and a mark opening the
    // input no column
    private static InputLocations.Position placedByHand(final byte[] bytes, final int offset, final boolean utf8,
                                                        final boolean marked) {
        int line = 1;
        int column = 1;
        for (int i = 0; i < offset; i++) {
            if (bytes[i] == '\n') {
                line++;
                column = 1;
            } else if (!utf8 || (bytes[i] & 0xC0) != 0x80) {
                column++;
            }
        }
        return new InputLocations.Position(line, marked && line == 1 && offset >= 3 ? column - 1 : column);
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
        // The first reader opened fails, having read past where it said, after so many bytes; or
        // never, where negative
        private int failAfter = -1;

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
            final int fails = failAfter;
            return new ByteArrayInputStream(bytes, (int) position, bytes.length - (int) position) {
                @Override
                public synchronized int read(final byte[] into, final int offset, final int length) {
                    if (fails >= 0 && read + length > fails) {
                        // Moves on, as a failing channel may, and says nothing of what it read
                        skip(length);
                        throw new java.io.UncheckedIOException(new IOException("the disk went away"));
                    }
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

    /// The index's memory is bounded in a real run over an input read once (design 23 phase 1,
    /// its lines; design 53 S1-4): sampled at every event, it holds the window and a checkpoint's
    /// spacing, not the input, for a text root that dispatches its lines and for a stream root
    /// that reads its input as JSON.
    @Test
    void aRunOverAnInputReadOnceHoldsNoMoreThanAWindowAndASpacing() throws IOException, SAXException {
        final StringBuilder lines = new StringBuilder();
        final StringBuilder records = new StringBuilder();
        for (int i = 0; lines.length() < 4 << 20; i++) {
            lines.append("line ").append(i).append('\n');
            records.append("{\"n\":").append(i).append("}\n");
        }
        final String text = """
                {"name": "lines", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"element": {"name": "lines", "body": [{"apply-templates": {
                     "select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
                   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
                   "body": [{"element": {"name": "line", "body": [
                     {"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]}]}
                """;
        final String stream = """
                {"name": "records", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"element": {"name": "records", "body": [
                     {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                       "name": "events"}},
                     {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                       "mode": "records"}}]}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
                   "match": "path", "body": [{"element": {"name": "r", "body": [
                     {"value-of": {"parts": [{"capture": {"label": "n"}}]}}]}}]}]}
                """;

        assertThat(mostHeld(text, lines.toString())).isLessThan(2L * LineIndex.SPACING);
        assertThat(mostHeld(stream, records.toString())).isLessThan(2L * LineIndex.SPACING);
    }

    // The most the index held at any event of a run of the project over the input, read once
    private static long mostHeld(final String json, final String input) throws IOException, SAXException {
        final ShapeshifterReader reader = new ShapeshifterReader(new CompiledProjects(
                ProjectReader.read(json), FunctionRegistry.EMPTY, InstalledFormats.REGISTRY));
        final ShapeshifterReader.Chosen chosen = reader.chooseUtf8(
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
        final LineIndex index = LineIndex.of(chosen.project());
        final InputLocations locations = new InputLocations();
        locations.bound(index);
        final long[] most = new long[1];
        final List<Message> messages = reader.runInto(chosen.project(), chosen.stream(), index, locations,
                new DefaultHandler() {
                    @Override
                    public void startElement(final String uri, final String local, final String name,
                                             final Attributes attributes) {
                        most[0] = Math.max(most[0], index.heldBytes());
                    }
                });
        assertThat(messages).isEmpty();
        assertThat(most[0]).isPositive();
        return most[0];
    }

}
