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

import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.StreamSource;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/// The lines of a run's input, worked out from offsets (design 51 M6, M22, M23, step 1d).
///
/// An offset is where the engine places a match: in the input's bytes as stored, or, where the
/// run transcodes its input (UTF-16, the CJK family, read through the window), in the UTF-8 the
/// engine reads in its place. The index counts in the same space. A line ends at a newline found
/// as a character of the run's encoding, and a column counts characters, not bytes: a byte of
/// UTF-8 that continues a character starts none, a pair of UTF-16 surrogates is one, and a byte
/// order mark opening the input is none.
///
/// Nothing is kept per line. The index keeps sparse checkpoints, a line and column every
/// [#SPACING] offsets or so, and places an offset by counting forward from the one before it, or
/// from the last offset it placed, where that is nearer. The bytes it counts come from one of two
/// places:
///
/// - **Read once in order**, the input passes through the index as the run reads it
///   ([#reading(StreamSource)]), and the index holds the bytes from the checkpoint before what an
///   open match can still reach ([#forget]) to where the reading has got. What nothing can reach
///   is let go of, its checkpoints with it: memory is the window and a checkpoint's spacing, not
///   the input.
/// - **A source that seeks** (a stored part, Stroom's copy) stays one the run can seek in. What the
///   run reads of it in order passes through the index, counted and held as above; where an offset
///   is asked ahead of that, the index reads the source itself, as far as the offset and no
///   further. Nothing is read twice where the run reads in order, as a text root does (design 51
///   step 1e). An offset behind what is held is counted again from its checkpoint, read from the
///   source, so the checkpoints are kept for the whole input: one every [#SPACING], 24 bytes each,
///   about 100 KB for every gigabyte. That is bounded by the input rather than the window, and is
///   accepted (design 53 S1-5): a stored part of a few gigabytes costs a few hundred kilobytes.
///
/// What is held always starts at a checkpoint, so an offset in it is counted from the checkpoint
/// before it without reading anything again.
///
/// An offset the index cannot reach, behind what it holds over an input read once or past the
/// end, has no position.
final class LineIndex implements InputLocations.Lines, AutoCloseable {

    /// How far apart the checkpoints are: one at the first place a count can start from at or
    /// past each step of this many offsets.
    static final int SPACING = 256 * 1024;

    /// How much the index reads of a source that seeks at a time.
    static final int CHUNK = 64 * 1024;

    /// How far behind the reading of a source that seeks its bytes are held, at the most, whatever
    /// an open match can still reach: what is further behind is read again from its checkpoint.
    /// Far more than a window's usual buffer, so that a run placing its matches a little behind
    /// its reading never reads again; and a bound where one match stays open over a part of
    /// gigabytes, or none closes.
    static final int HELD_BEHIND = 1024 * 1024;

    /// How a byte moves a count: the characters of the offsets' space.
    private final Characters characters;
    /// What the input's bytes are decoded from to make the UTF-8 the run reads, or null where the
    /// run reads them as stored.
    private final Charset transcodedFrom;
    /// A byte order mark in the offsets' space, or null where the encoding has none; and whether
    /// the input opens with it, unknown (null) until enough of it is read.
    private final byte[] mark;
    private Boolean opensWithMark;
    private final byte[] head = new byte[4];

    /// Where the counting has got, as the input is first read.
    private final Count counted;
    /// The checkpoints: an offset, the zero-based line it is on, and its zero-based column.
    private long[] offsets = new long[16];
    private long[] lines = new long[16];
    private long[] columns = new long[16];
    private int checkpoints;
    private long nextCheckpoint;

    /// The bytes held, from `heldFrom`. Those before `keepFrom` are let go of when there is no
    /// room.
    private byte[] held = new byte[0];
    private long heldFrom;
    private int heldCount;
    private long keepFrom;

    /// The source that seeks, read by the index itself where the run has not read as far as an
    /// offset asks; null where the input is read once.
    private StreamSource source;
    /// The index's own reader of the source, and where it has got.
    private InputStream ahead;
    private long aheadAt;
    /// Where the counting has got, for a reader of a source that seeks to see without the lock
    /// that what it reads was counted already: it only grows, so a stale value is behind, never
    /// ahead.
    private volatile long countedTo;

    /// The last offset placed, for the next to count on from; null where there is none, or the
    /// count cannot start again there.
    private Count cursor;

    /// The decoding of an input the run transcodes, as the engine decodes it.
    private CharsetDecoder decoder;
    private ByteBuffer undecoded;
    private CharBuffer decoded;

    private LineIndex(final Characters characters, final Charset transcodedFrom, final Charset space) {
        this.characters = characters;
        this.transcodedFrom = transcodedFrom;
        this.mark = space != null && space.newEncoder().canEncode('\uFEFF')
                ? "\uFEFF".getBytes(space)
                : null;
        // The mark is looked for a byte at a time over the input's head and no further
        if (mark != null && mark.length > head.length) {
            throw new IllegalArgumentException("A byte-order mark of " + mark.length + " bytes is longer than the "
                                               + head.length + " the index looks at");
        }
        this.counted = new Count(0, 0, 0, characters.fresh());
        addCheckpoint(0, 0, 0);
        nextCheckpoint = SPACING;
        if (transcodedFrom != null) {
            decoder = transcodedFrom.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE);
            undecoded = ByteBuffer.allocate(0);
            decoded = CharBuffer.allocate(CHUNK);
        }
    }

    /// An index for a run of the project, in its offsets: UTF-8 where it reads UTF-8 or the
    /// window transcodes, its bytes as stored where it reads a single-byte encoding or none, and
    /// its bytes as stored decoded as its encoding where it reads the input as a stream that the
    /// window would transcode, as the engine does not transcode a stream root.
    ///
    /// @param compiled the project as compiled for the run
    /// @return the index
    static LineIndex of(final CompiledProject compiled) {
        if (compiled.transcodeFrom() != null) {
            final Charset from = compiled.transcodeFrom().charset();
            return compiled.rootPlan().stream() == null
                    ? transcoded(from)
                    : decoded(from);
        }
        final Encoding encoding = compiled.encoding();
        return encoding.isSingleByte() || encoding == Encoding.RAW
                ? bytes()
                : utf8();
    }

    /// An index of an input read as UTF-8: a character a byte that does not continue one.
    ///
    /// @return the index
    static LineIndex utf8() {
        return new LineIndex(Utf8.INSTANCE, null, StandardCharsets.UTF_8);
    }

    /// An index of an input read a byte a character.
    ///
    /// @return the index
    static LineIndex bytes() {
        return new LineIndex(Bytes.INSTANCE, null, null);
    }

    /// An index of an input the run decodes from the charset to UTF-8 and reads that in its place,
    /// its offsets in the UTF-8.
    ///
    /// @param from the input's charset
    /// @return the index
    static LineIndex transcoded(final Charset from) {
        return new LineIndex(Utf8.INSTANCE, from, StandardCharsets.UTF_8);
    }

    /// An index of an input read as stored in a charset that is neither UTF-8 nor a byte a
    /// character, its offsets in the stored bytes and its characters decoded from them.
    ///
    /// @param charset the input's charset
    /// @return the index
    static LineIndex decoded(final Charset charset) {
        return new LineIndex(new Decoded(charset), null, charset);
    }

    /// The source the run is to read, the index counting from it. A source that seeks, which the
    /// run does not transcode, stays one: what the run reads of it in order from where the counting
    /// has got is counted as it passes, and the index reads it itself for an offset ahead. Any
    /// other is read once in order through the index. A project that seeks is always a stream
    /// root, which is never transcoded, so a source it seeks in still seeks.
    ///
    /// @param input what the run reads
    /// @return what the run is to read in its place
    synchronized StreamSource reading(final StreamSource input) {
        if (transcodedFrom == null
            && input.access() == StreamSource.Access.SEEKABLE
            && input.length() != StreamSource.UNKNOWN) {
            source = input;
            return new Watched(input);
        }
        return StreamSource.forward(counting(input.open(0)));
    }

    /// The stream read once in order through the index, counted as it passes: it cannot be marked
    /// and reset, and a skip reads what it passes over, so that no byte is counted twice or missed.
    ///
    /// @param input the stream as stored
    /// @return the stream to read in its place
    InputStream counting(final InputStream input) {
        return new Counting(input);
    }

    /// Let go of what no open match can reach: the bytes before the checkpoint at or before the
    /// floor, and, over an input read once in order, those checkpoints. A source that seeks is read
    /// again for what is behind, so its checkpoints are kept.
    ///
    /// @param floor the least offset still to be placed
    synchronized void forget(final long floor) {
        final int at = checkpointAtOrBefore(Math.min(floor, counted.offset));
        if (at <= 0) {
            return;
        }
        keepFrom = Math.max(keepFrom, offsets[at]);
        if (source != null) {
            return;
        }
        System.arraycopy(offsets, at, offsets, 0, checkpoints - at);
        System.arraycopy(lines, at, lines, 0, checkpoints - at);
        System.arraycopy(columns, at, columns, 0, checkpoints - at);
        checkpoints -= at;
        if (cursor != null && cursor.offset < keepFrom) {
            cursor = null;
        }
    }

    /// How many bytes of the input are held, for a test of what the index costs.
    ///
    /// @return the bytes held
    synchronized long heldBytes() {
        return counted.offset - Math.max(heldFrom, keepFrom);
    }

    /// How many checkpoints are kept, for a test of what the index costs.
    ///
    /// @return the checkpoints
    synchronized int heldCheckpoints() {
        return checkpoints;
    }

    /// The line and column of an offset, one-based; [InputLocations.Position#NONE] where the index
    /// cannot reach it.
    ///
    /// @param offset where the engine placed something
    /// @return its line and column
    @Override
    public synchronized InputLocations.Position locate(final long offset) {
        if (offset < 0 || offset >= Instrument.UNLOCATABLE) {
            return InputLocations.Position.NONE;
        }
        if (offset >= counted.offset) {
            // Ahead of the counting, or where it has got: read on to it, if the index can
            if (!readTo(offset)) {
                return InputLocations.Position.NONE;
            }
            return position(counted);
        }
        // Over an input read once, a checkpoint kept is never behind the bytes kept: an offset
        // behind them all has none
        final int at = checkpointAtOrBefore(offset);
        if (at < 0) {
            return InputLocations.Position.NONE;
        }
        final Count from = nearest(at, offset);
        cursor = null;
        if (!countOn(from, offset)) {
            return InputLocations.Position.NONE;
        }
        remember(from);
        return position(from);
    }

    /// The one-based line and column of the character the byte at an offset belongs to, the
    /// byte being where a match ends: a UTF-8 byte that continues a character answers that
    /// character's column, where [#locate] answers the next's. Known only of a byte the index
    /// still holds; a byte it has let go of answers as [#locate] does, as does a stray
    /// continuation byte opening a line, which has no character before it on the line.
    @Override
    public synchronized InputLocations.Position locateLast(final long offset) {
        final InputLocations.Position at = locate(offset);
        if (at.column() > 1 && characters == Utf8.INSTANCE && continuesCharacter(offset)) {
            return new InputLocations.Position(at.line(), at.column() - 1);
        }
        return at;
    }

    // Whether the held byte at an offset continues a UTF-8 character; false where it is not held
    private boolean continuesCharacter(final long offset) {
        final long index = offset - heldFrom;
        return index >= 0 && index < heldCount && (held[(int) index] & 0xC0) == 0x80;
    }

    /// Close what the index has open on a source that seeks.
    @Override
    public synchronized void close() {
        closeAhead();
    }

    private void closeAhead() {
        if (ahead != null) {
            try {
                ahead.close();
            } catch (final IOException e) {
                // Read for locations alone: what cannot be closed has nothing more to give
            }
            ahead = null;
        }
    }

    // The one-based line and column a count is at, a byte order mark opening the input no column
    private InputLocations.Position position(final Count count) {
        final boolean pastMark = Boolean.TRUE.equals(opensWithMark) && count.offset >= mark.length;
        final long column = count.line == 0 && pastMark
                ? count.column
                : count.column + 1;
        return new InputLocations.Position((int) (count.line + 1), (int) column);
    }

    // The nearest count at or before the offset to count on from: the last offset placed, or the
    // checkpoint
    private Count nearest(final int at, final long offset) {
        if (cursor != null && cursor.offset <= offset && cursor.offset >= offsets[at]) {
            return cursor;
        }
        return new Count(offsets[at], lines[at], columns[at], characters.fresh());
    }

    // The count kept as the cursor, where a count can start again from it
    private void remember(final Count count) {
        final Characters restart = count.characters.restart();
        cursor = restart == null
                ? null
                : new Count(count.offset, count.line, count.column, restart);
    }

    // The checkpoint at or before the offset, or -1 where there is none
    private int checkpointAtOrBefore(final long offset) {
        int at = Arrays.binarySearch(offsets, 0, checkpoints, offset);
        if (at < 0) {
            at = -at - 2;
        }
        return at;
    }

    // Count the count on to the offset over the bytes the index holds or, from a source that
    // seeks, reads again; false where it cannot reach them
    private boolean countOn(final Count count, final long offset) {
        if (count.offset >= heldFrom) {
            count.characters.span(count, held, (int) (count.offset - heldFrom), (int) (offset - heldFrom));
            return true;
        }
        if (source == null) {
            return false;
        }
        try (InputStream in = source.open(count.offset)) {
            final byte[] buffer = new byte[(int) Math.min(CHUNK, offset - count.offset)];
            while (count.offset < offset) {
                final int read = in.read(buffer, 0, (int) Math.min(buffer.length, offset - count.offset));
                if (read < 0) {
                    return false;
                }
                count.characters.span(count, buffer, 0, read);
            }
            return true;
        } catch (final IOException | UncheckedIOException e) {
            return false;
        }
    }

    // Read a source that seeks on to the offset and no further, counting and holding what it read
    // as the run's reading is; false where it cannot be, or ends first. Over an input read once,
    // the counting has only where the reading has got.
    private boolean readTo(final long offset) {
        if (offset == counted.offset) {
            return true;
        }
        if (source == null) {
            return false;
        }
        try {
            if (ahead != null && aheadAt != counted.offset) {
                // The run read on from where the index's reader stopped: it is behind
                closeAhead();
            }
            if (ahead == null) {
                ahead = source.open(counted.offset);
                aheadAt = counted.offset;
            }
            final byte[] buffer = new byte[(int) Math.min(CHUNK, offset - counted.offset)];
            while (counted.offset < offset) {
                final int read = ahead.read(buffer, 0, (int) Math.min(buffer.length, offset - counted.offset));
                if (read < 0) {
                    return false;
                }
                aheadAt += read;
                fed(buffer, 0, read);
            }
            return true;
        } catch (final IOException | UncheckedIOException e) {
            // Where the reader got to is unknown: the next read opens one at the counting
            closeAhead();
            return false;
        }
    }

    // Bytes of the input as stored, as the run reads them once in order
    private synchronized void observed(final byte[] bytes, final int from, final int length) {
        if (transcodedFrom == null) {
            fed(bytes, from, length);
            return;
        }
        decode(bytes, from, length, false);
    }

    // Bytes the run read of a source that seeks, from the place it read them at: those from where
    // the counting has got, where they reach it, are counted; what is behind it was, and what
    // starts past it waits for the index to read itself
    private synchronized void watched(final long at, final byte[] bytes, final int from, final int length) {
        if (at <= counted.offset && counted.offset < at + length) {
            final int skip = (int) (counted.offset - at);
            fed(bytes, from + skip, length - skip);
        }
    }

    // Bytes in the offsets' space, from where the counting has got: held and counted. Over a
    // source that seeks, what is further behind than [#HELD_BEHIND] is let go of, from a
    // checkpoint, whatever an open match can reach, since it can be read again.
    private void fed(final byte[] bytes, final int from, final int length) {
        hold(bytes, from, length);
        firstRead(bytes, from, from + length);
        if (source != null) {
            final int at = checkpointAtOrBefore(counted.offset - HELD_BEHIND);
            if (at >= 0) {
                keepFrom = Math.max(keepFrom, offsets[at]);
            }
            countedTo = counted.offset;
        }
    }

    // The input decoded as the engine decodes it, the UTF-8 it makes counted. A decoder never ends
    // what it writes on half a pair of surrogates, so a pair is never split between two encodings.
    private void decode(final byte[] bytes, final int from, final int length, final boolean end) {
        final ByteBuffer in = ByteBuffer.allocate(undecoded.remaining() + length);
        in.put(undecoded).put(bytes, from, length).flip();
        CoderResult result;
        do {
            decoded.clear();
            result = decoder.decode(in, decoded, end);
            counted(decoded);
        } while (result.isOverflow());
        if (end) {
            do {
                decoded.clear();
                result = decoder.flush(decoded);
                counted(decoded);
            } while (result.isOverflow());
        }
        undecoded = in.slice();
    }

    // Characters decoded, as the UTF-8 the engine reads, held and counted
    private void counted(final CharBuffer chars) {
        final byte[] utf = new String(chars.array(), 0, chars.position())
                .getBytes(StandardCharsets.UTF_8);
        hold(utf, 0, utf.length);
        firstRead(utf, 0, utf.length);
    }

    // Keep bytes the reading has reached, letting go of what is before `keepFrom` where there is
    // no room
    private void hold(final byte[] bytes, final int from, final int length) {
        if (heldCount + length > held.length) {
            final int drop = (int) Math.min(keepFrom - heldFrom, heldCount);
            if (drop > 0) {
                System.arraycopy(held, drop, held, 0, heldCount - drop);
                heldCount -= drop;
                heldFrom += drop;
            }
            if (heldCount + length > held.length) {
                held = Arrays.copyOf(held, Math.max(heldCount + length, held.length * 2));
            }
        }
        System.arraycopy(bytes, from, held, heldCount, length);
        heldCount += length;
    }

    // Bytes counted as the input is first read: a byte at a time at the input's front, where a
    // mark is looked for, and from each checkpoint's step to the first place a count can start
    // from, where one is made; between them, a span at a time (design 56 L3)
    private void firstRead(final byte[] bytes, final int from, final int to) {
        int i = from;
        while (i < to) {
            if (counted.offset < head.length || counted.offset >= nextCheckpoint) {
                first(bytes[i++]);
            } else {
                final int stop = (int) Math.min(to, i + (nextCheckpoint - counted.offset));
                counted.characters.span(counted, bytes, i, stop);
                i = stop;
            }
        }
    }

    // A byte counted as the input is first read, a checkpoint made at the first place a count can
    // start from at or past each step, and the input's first bytes looked at for a mark
    private void first(final byte b) {
        if (counted.offset < head.length) {
            head[(int) counted.offset] = b;
        }
        if (counted.offset >= nextCheckpoint && counted.characters.startsBefore(b)) {
            addCheckpoint(counted.offset, counted.line, counted.column);
            nextCheckpoint = counted.offset + SPACING;
        }
        step(counted, b);
        if (opensWithMark == null && mark != null && counted.offset == mark.length) {
            opensWithMark = Arrays.equals(head, 0, mark.length, mark, 0, mark.length);
        }
    }

    private void addCheckpoint(final long offset, final long line, final long column) {
        if (checkpoints == offsets.length) {
            offsets = Arrays.copyOf(offsets, checkpoints * 2);
            lines = Arrays.copyOf(lines, checkpoints * 2);
            columns = Arrays.copyOf(columns, checkpoints * 2);
        }
        offsets[checkpoints] = offset;
        lines[checkpoints] = line;
        columns[checkpoints] = column;
        checkpoints++;
    }

    private static void step(final Count count, final byte b) {
        count.characters.step(count, b);
        count.offset++;
    }

    // The input has ended: what a transcoding held back is decoded
    private synchronized void ended() {
        if (transcodedFrom != null) {
            decode(new byte[0], 0, 0, true);
            // A decoder that has ended is reset, so that a stream asked again after its end ends
            // again with nothing held back
            decoder.reset();
        }
    }

    // The newlines among the bytes added to the count's line, and where the last is, or one before
    // `from` where there is none. A newline is one byte, and no other byte is one, in the
    // encodings that count a span at a time.
    private static int newlines(final Count count, final byte[] bytes, final int from, final int to) {
        int lastNewline = from - 1;
        int newlines = 0;
        for (int i = from; i < to; i++) {
            if (bytes[i] == '\n') {
                newlines++;
                lastNewline = i;
            }
        }
        count.line += newlines;
        return lastNewline;
    }

    /// Where a counting has got: an offset, the zero-based line and column it is at, and how its
    /// bytes make characters.
    private static final class Count {

        private long offset;
        private long line;
        private long column;
        private final Characters characters;

        private Count(final long offset, final long line, final long column, final Characters characters) {
            this.offset = offset;
            this.line = line;
            this.column = column;
            this.characters = characters;
        }
    }

    /// How the bytes of the offsets' space make characters, moving a count's line and column.
    private interface Characters {

        /// Whether a count may start at the byte: a checkpoint is made only where one can.
        boolean startsBefore(byte b);

        /// One byte counted: a newline ends the line, a character finished moves the column.
        void step(Count count, byte b);

        /// Bytes counted, the count's offset moved past them.
        ///
        /// @param count what is counted on
        /// @param bytes the bytes
        /// @param from  the first
        /// @param to    past the last
        default void span(final Count count, final byte[] bytes, final int from, final int to) {
            for (int i = from; i < to; i++) {
                // This step, the characters', moves no offset; the index's own moves it as well
                step(count, bytes[i]);
                count.offset++;
            }
        }

        /// The characters for a count starting where none has been counted yet.
        Characters fresh();

        /// The characters for a count starting again where this one has got, or null where one
        /// cannot: in the middle of a character a decoder holds, or in a shifted encoding's state.
        Characters restart();
    }

    /// UTF-8, a character a byte that does not continue one: a newline is a byte, and nothing of
    /// a count is kept between bytes.
    private enum Utf8 implements Characters {
        INSTANCE;

        @Override
        public boolean startsBefore(final byte b) {
            return (b & 0xC0) != 0x80;
        }

        @Override
        public void step(final Count count, final byte b) {
            if (b == '\n') {
                count.line++;
                count.column = 0;
            } else if ((b & 0xC0) != 0x80) {
                count.column++;
            }
        }

        // The newlines first, in one pass with nothing else in it, then the characters of the
        // last line's tail: a column is moved only by what follows the last newline
        @Override
        public void span(final Count count, final byte[] bytes, final int from, final int to) {
            final int lastNewline = newlines(count, bytes, from, to);
            int characters = 0;
            for (int i = lastNewline + 1; i < to; i++) {
                if ((bytes[i] & 0xC0) != 0x80) {
                    characters++;
                }
            }
            count.column = lastNewline >= from
                    ? characters
                    : count.column + characters;
            count.offset += to - from;
        }

        @Override
        public Characters fresh() {
            return this;
        }

        @Override
        public Characters restart() {
            return this;
        }
    }

    /// A byte a character.
    private enum Bytes implements Characters {
        INSTANCE;

        @Override
        public boolean startsBefore(final byte b) {
            return true;
        }

        @Override
        public void step(final Count count, final byte b) {
            if (b == '\n') {
                count.line++;
                count.column = 0;
            } else {
                count.column++;
            }
        }

        @Override
        public void span(final Count count, final byte[] bytes, final int from, final int to) {
            final int lastNewline = newlines(count, bytes, from, to);
            count.column = lastNewline >= from
                    ? to - lastNewline - 1
                    : count.column + to - from;
            count.offset += to - from;
        }

        @Override
        public Characters fresh() {
            return this;
        }

        @Override
        public Characters restart() {
            return this;
        }
    }

    /// Bytes as stored in a charset of more than one byte a character, decoded a byte at a time:
    /// slow, and only for a stream root over such a charset, which the engine reads as stored. A
    /// count starts again with a fresh decoder between characters, except in a charset that shifts
    /// (ISO-2022-JP), whose state is known only at a line's start, where it is back in ASCII.
    private static final class Decoded implements Characters {

        private final Charset charset;
        private final boolean shifts;
        private final CharsetDecoder decoder;
        private final ByteBuffer pending = ByteBuffer.allocate(16);
        private final CharBuffer out = CharBuffer.allocate(4);
        private boolean lineStart = true;

        private Decoded(final Charset charset) {
            this.charset = charset;
            this.shifts = charset.name().startsWith("ISO-2022");
            this.decoder = charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE);
        }

        @Override
        public boolean startsBefore(final byte b) {
            return pending.position() == 0 && (!shifts || lineStart);
        }

        @Override
        public void step(final Count count, final byte b) {
            pending.put(b).flip();
            out.clear();
            decoder.decode(pending, out, false);
            pending.compact();
            out.flip();
            lineStart = false;
            while (out.hasRemaining()) {
                final char c = out.get();
                if (c == '\n') {
                    count.line++;
                    count.column = 0;
                    lineStart = true;
                } else if (!Character.isLowSurrogate(c)) {
                    count.column++;
                }
            }
        }

        @Override
        public Characters fresh() {
            return new Decoded(charset);
        }

        @Override
        public Characters restart() {
            return pending.position() == 0 && (!shifts || lineStart)
                    ? new Decoded(charset)
                    : null;
        }
    }

    /// A source that seeks, as the run reads it: still one that seeks, of the same length, each
    /// reader of it watched by the index.
    private final class Watched implements StreamSource {

        private final StreamSource source;

        private Watched(final StreamSource source) {
            this.source = source;
        }

        @Override
        public Access access() {
            return source.access();
        }

        @Override
        public long length() {
            return source.length();
        }

        @Override
        public InputStream open(final long position) {
            return new Watching(source.open(position), position);
        }

        @Override
        public String toString() {
            return source.toString();
        }
    }

    /// A reader of a source that seeks, what it reads told to the index with where it read it,
    /// unless it was counted already.
    private final class Watching extends FilterInputStream {

        private final byte[] one = new byte[1];
        private long at;

        private Watching(final InputStream in, final long at) {
            super(in);
            this.at = at;
        }

        @Override
        public int read() throws IOException {
            final int b = super.read();
            if (b >= 0) {
                if (at >= countedTo) {
                    one[0] = (byte) b;
                    watched(at, one, 0, 1);
                }
                at++;
            }
            return b;
        }

        @Override
        public int read(final byte[] into, final int offset, final int length) throws IOException {
            final int n = super.read(into, offset, length);
            if (n > 0) {
                if (at + n > countedTo) {
                    watched(at, into, offset, n);
                }
                at += n;
            }
            return n;
        }

        @Override
        public long skip(final long n) throws IOException {
            final long skipped = super.skip(n);
            at += Math.max(skipped, 0);
            return skipped;
        }

        // Marked and reset, where it is read would be lost
        @Override
        public boolean markSupported() {
            return false;
        }

        @Override
        public synchronized void mark(final int limit) {
            // Not supported, and so nothing to do
        }

        @Override
        public synchronized void reset() throws IOException {
            throw new IOException("mark/reset not supported");
        }
    }

    /// The input read once in order, counted as it passes.
    private final class Counting extends FilterInputStream {

        private final byte[] one = new byte[1];

        private Counting(final InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            final int b = super.read();
            if (b >= 0) {
                one[0] = (byte) b;
                observed(one, 0, 1);
            } else {
                ended();
            }
            return b;
        }

        @Override
        public int read(final byte[] into, final int offset, final int length) throws IOException {
            final int n = super.read(into, offset, length);
            if (n > 0) {
                observed(into, offset, n);
            } else if (n < 0) {
                ended();
            }
            return n;
        }

        @Override
        public long skip(final long n) throws IOException {
            // Read rather than skipped, so that what is passed over is counted
            if (n <= 0) {
                return 0;
            }
            final byte[] buffer = new byte[(int) Math.min(n, CHUNK)];
            final int read = read(buffer, 0, buffer.length);
            return Math.max(read, 0);
        }

        // Marked and reset, what is read again would be counted twice: neither is passed on
        @Override
        public boolean markSupported() {
            return false;
        }

        @Override
        public synchronized void mark(final int limit) {
            // Not supported, and so nothing to do
        }

        @Override
        public synchronized void reset() throws IOException {
            throw new IOException("mark/reset not supported");
        }
    }
}
