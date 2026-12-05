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

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/// A region's bytes read as UTF-8 characters for Woodstox, forward and held nowhere (design 50 step
/// 3c), which knows what Woodstox cannot: where each character lies among the bytes.
///
/// **The decoding** is the JDK's strict decoder's (X6, D38), as the reading held whole used, and as
/// fast: a byte order mark at the start is passed over, and at the first byte that is no UTF-8 the
/// characters end, those before it handed over, so that the records before it are read and it is
/// refused where it lies ([#notUtf8]).
///
/// **Places.** Woodstox places what it reads in characters, as Java counts them, and a record is
/// placed in bytes. The bytes decoded are noted before they leave the buffer, or as a place is
/// asked for, eight at a time where none is wide or a line feed: where a run of characters of one
/// width starts, a lead byte saying how many bytes its character takes and four of them two of
/// Java's characters, a surrogate pair; and where each line starts. So a character's byte
/// ([#byteAt]) and a byte's line and character on the line ([#place]) are known without the bytes.
/// What lies before a place nothing will ask about again is let go ([#release]), so the notes are
/// those of what lies between two elements; and however long one text or record is, no more than
/// [#NOTES] runs and as many lines are noted, the older half let go past that. A place is only
/// ever asked for near what Woodstox is reading, and one further back than the notes kept is said
/// to be so, not guessed.
///
/// **A record's own bytes**, where they are wanted as its image (X5, Q-S2), are kept as they are
/// read from the last place let go, up to a limit, and copied out ([#take]); a record whose start
/// has fallen out of them is longer than the limit.
final class Utf8Reader extends Reader {

    private static final int CHUNK = 8192;

    /// The most runs, and the most line starts, noted at once.
    static final int NOTES = 1 << 16;
    private static final byte[] BYTE_ORDER_MARK = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    // Eight bytes at a time, for the noting: the high bit of each, and a line feed in each
    private static final VarHandle LONGS = MethodHandles.byteArrayViewVarHandle(long[].class,
            ByteOrder.LITTLE_ENDIAN);
    private static final long HIGH_BITS = 0x8080808080808080L;
    private static final long LOW_BITS = 0x0101010101010101L;
    private static final long LINE_FEEDS = 0x0A0A0A0A0A0A0A0AL;

    // The fields of a run of characters of one width, in the flat array of them
    private static final int RUN_BYTE = 0;
    private static final int RUN_CHAR = 1;
    private static final int RUN_POINT = 2;
    private static final int RUN_WIDTH = 3;
    private static final int RUN_FIELDS = 4;

    private final InputStream source;
    private final byte[] chunk = new byte[CHUNK];
    private final ByteBuffer in = ByteBuffer.wrap(chunk);
    private final CharBuffer pair = CharBuffer.allocate(2);
    private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);

    /// Where the chunk's first byte lies from the region's start, the next to decode in it, and how
    /// many it holds.
    private long chunkStart;
    private int next;
    private int filled;
    private boolean sourceEnded;

    /// Whether the characters have ended: at the region's end, or at a byte that is no UTF-8.
    private boolean ended;
    private long notUtf8 = -1;
    private long begin = -1;

    /// How far the bytes decoded have been noted, and how many characters and code points, which a
    /// surrogate pair is one of, they are; and the width of the run of characters there.
    private long notedTo;
    private long chars;
    private long points;
    private int width;

    /// The second of a surrogate pair, where the buffer it was read into had room for the first only.
    private char low;
    private boolean lowWaiting;

    /// The runs, from the first of them nothing has let go, each [#RUN_FIELDS] longs.
    private long[] runs = new long[RUN_FIELDS * 16];
    private int runFirst;
    private int runCount;

    /// Where each line starts, from the first nothing has let go, and that one's number.
    private long[] lines = new long[64];
    private int lineFirst;
    private int lineCount;
    private long lineNumber = 1;

    /// Of the bytes already decoded and gone from the chunk: where markup or an entity was last
    /// opened, its `<` or `&`, with no `>` since, or -1; and the last byte that is not XML's layout.
    private long open = -1;
    private int lastMark = -1;
    private long markedTo;

    /// The most runs, and line starts, noted at once.
    private final int notes;

    /// A record's own bytes, kept where they are wanted, at most [#limit] of them: from [#keptFirst]
    /// in the array, which is the byte at [#keptStart] from the region's start.
    private final boolean keep;
    private final int limit;
    private byte[] kept;
    private int keptFirst;
    private long keptStart;
    private int keptLength;

    /// The characters of a region.
    ///
    /// @param source the region's bytes, read in order and closed with this
    /// @param keep   whether its bytes are kept for records' images, which [#take] copies out
    /// @param limit  the most bytes kept, past which a record's image is refused
    Utf8Reader(final InputStream source, final boolean keep, final int limit) {
        this(source, keep, limit, NOTES);
    }

    /// The characters of a region, with fewer notes kept than [#NOTES], for a test to reach the
    /// bound.
    ///
    /// @param source the region's bytes, read in order and closed with this
    /// @param keep   whether its bytes are kept for records' images, which [#take] copies out
    /// @param limit  the most bytes kept, past which a record's image is refused
    /// @param notes  the most runs, and line starts, noted at once, at least 2
    Utf8Reader(final InputStream source, final boolean keep, final int limit, final int notes) {
        this.source = source;
        this.keep = keep;
        this.limit = limit;
        this.notes = notes;
        this.kept = keep ? new byte[CHUNK] : null;
    }

    /// Read characters into a buffer, as many as there are room for and the bytes have, ending at
    /// the region's end or its first byte that is no UTF-8.
    ///
    /// @param buffer where the characters go
    /// @param offset where in it the first goes
    /// @param length the most to read
    /// @return how many were read, or -1 where the characters have ended
    /// @throws IOException where the source fails
    @Override
    public int read(final char[] buffer, final int offset, final int length) throws IOException {
        if (length == 0) {
            return 0;
        }
        if (begin < 0) {
            start();
        }
        int n = 0;
        if (lowWaiting) {
            buffer[offset + n++] = low;
            lowWaiting = false;
        }
        while (n < length && !ended) {
            if (next == filled && !fill(1)) {
                ended = true;
                break;
            }
            final CharBuffer out = CharBuffer.wrap(buffer, offset + n, length - n);
            in.limit(filled).position(next);
            final CoderResult result = decoder.decode(in, out, false);
            n = out.position() - offset;
            next = in.position();
            if (result.isError()) {
                notUtf8 = chunkStart + next;
                ended = true;
            } else if (result.isOverflow()) {
                if (n < length) {
                    // Room for one character, and the next is a surrogate pair, or no UTF-8
                    n = split(buffer, offset, n);
                }
                break;
            } else if (!fill(filled - next + 1)) {
                // The source ended, with nothing after the last character, or a character cut
                // short, which is no UTF-8
                if (next < filled) {
                    notUtf8 = chunkStart + next;
                }
                ended = true;
            }
        }
        return n == 0 && ended ? -1 : n;
    }

    /// Close the source.
    ///
    /// @throws IOException where it fails to close
    @Override
    public void close() throws IOException {
        source.close();
    }

    /// Where the region's characters start in its bytes: past a byte order mark, where it opens
    /// with one.
    ///
    /// @return the offset, from the region's start
    long begin() {
        return Math.max(0, begin);
    }

    /// Where the region's first byte that is no UTF-8 lies, once the characters have reached it.
    ///
    /// @return its offset from the region's start, or -1 where none has been reached
    long notUtf8() {
        return notUtf8;
    }

    /// Whether the characters have ended: at the region's end, or at its first byte that is no
    /// UTF-8.
    ///
    /// @return true once they have
    boolean ended() {
        return ended;
    }

    /// How many of the region's bytes the characters were read from: all of them, once the
    /// characters have ended, but a byte that is no UTF-8 and those after it.
    ///
    /// @return the count, from the region's start
    long decoded() {
        return chunkStart + next;
    }

    // The bytes decoded, noted for their runs, lines and markup
    private void noted() {
        note(next);
        noteMarks(next);
    }

    /// Where the markup or entity a byte that is no UTF-8 cuts short starts, its `<` or `&`, or that
    /// byte itself where it lies in text: a fault Woodstox finds from here on is that byte's.
    ///
    /// @return the offset, from the region's start
    long cut() {
        noted();
        return open >= 0 ? open : decoded();
    }

    /// Whether the bytes decoded end where one document may end and another start: with nothing
    /// but layout, or nothing but layout after the last markup.
    ///
    /// @return true where they do
    boolean endsBetweenMarkup() {
        noted();
        return lastMark < 0 || lastMark == '>';
    }

    /// Where a character lies among the bytes.
    ///
    /// @param offset the character's offset from the region's start, as Woodstox counts it, at or
    ///               after the last place let go
    /// @return its byte's offset from the region's start, or [Records#NOWHERE] where it lies further
    ///         back than the notes kept
    long byteAt(final long offset) {
        noted();
        if (runCount == 0) {
            return begin();
        }
        if (offset < runs[runFirst * RUN_FIELDS + RUN_CHAR]) {
            return Records.NOWHERE;
        }
        final int at = runAt(RUN_CHAR, offset) * RUN_FIELDS;
        final long width = runs[at + RUN_WIDTH];
        final long perPoint = width == 4 ? 2 : 1;
        return runs[at + RUN_BYTE] + (offset - runs[at + RUN_CHAR]) / perPoint * width;
    }

    /// A byte's line and its character on the line, each counted from 1 as an editor shows them.
    ///
    /// @param at the byte's offset from the region's start, at or after the last place let go
    /// @return the place, in words
    String place(final long at) {
        noted();
        if (lineCount == 0) {
            return "line 1, character " + (pointAt(at) - pointAt(begin()) + 1) + " of the line";
        }
        if (at < lines[lineFirst]) {
            return "a line before line " + lineNumber + ", further back than the lines kept count";
        }
        int line = lineFirst;
        while (line + 1 < lineFirst + lineCount && lines[line + 1] <= at) {
            line++;
        }
        final long number = lineNumber + (line - lineFirst);
        if (runCount > 0 && lines[line] < runs[runFirst * RUN_FIELDS + RUN_BYTE]) {
            return "line " + number + ", further into the line than the characters kept count";
        }
        return "line " + number + ", character " + (pointAt(at) - pointAt(lines[line]) + 1) + " of the line";
    }

    /// Let go of what lies before a place nothing will ask about again: its runs, its lines, and
    /// the bytes kept for images.
    ///
    /// @param at a byte's offset from the region's start
    void release(final long at) {
        noted();
        while (lineCount > 1 && lines[lineFirst + 1] <= at) {
            lineFirst++;
            lineCount--;
            lineNumber++;
        }
        // The runs back to the start of the line `at` is on, which a place on it counts from
        final long runsFrom = Math.min(at, lines[lineFirst]);
        while (runCount > 1 && runs[(runFirst + 1) * RUN_FIELDS + RUN_BYTE] <= runsFrom) {
            runFirst++;
            runCount--;
        }
        if (keep && at > keptStart) {
            dropKept((int) Math.min(keptLength, at - keptStart));
        }
    }

    /// A record's own bytes, copied out of those kept.
    ///
    /// @param from where they start, from the region's start
    /// @param to   where they end, exclusive
    /// @return the bytes, or null where they are more than the limit, their start no longer kept
    byte[] take(final long from, final long to) {
        if (from < keptStart || to - from > limit) {
            return null;
        }
        final byte[] bytes = new byte[(int) (to - from)];
        final int fromKept = (int) Math.max(0, Math.min(keptLength - (from - keptStart), bytes.length));
        if (fromKept > 0) {
            System.arraycopy(kept, keptFirst + (int) (from - keptStart), bytes, 0, fromKept);
        }
        if (fromKept < bytes.length) {
            System.arraycopy(chunk, (int) (from + fromKept - chunkStart), bytes, fromKept, bytes.length - fromKept);
        }
        return bytes;
    }

    // Pass over a byte order mark at the region's start, and note the first run and line
    private void start() throws IOException {
        fill(BYTE_ORDER_MARK.length);
        begin = filled - next >= BYTE_ORDER_MARK.length
                && Arrays.equals(chunk, next, next + BYTE_ORDER_MARK.length, BYTE_ORDER_MARK, 0,
                BYTE_ORDER_MARK.length)
                ? BYTE_ORDER_MARK.length
                : 0;
        next += (int) begin;
        markedTo = begin;
        notedTo = begin;
        line(begin);
    }

    // The first of a surrogate pair where there is room for it alone, the second kept for the next
    // read. The decoder says it has no room before it reads the character's bytes, so they are
    // read here: no UTF-8, or cut short by the source's end, the characters end at them.
    private int split(final char[] buffer, final int offset, final int handed) throws IOException {
        while (true) {
            pair.clear();
            in.limit(filled).position(next);
            final CoderResult result = decoder.decode(in, pair, false);
            if (pair.position() == 2) {
                next = in.position();
                buffer[offset + handed] = pair.get(0);
                low = pair.get(1);
                lowWaiting = true;
                return handed + 1;
            }
            if (result.isError() || !fill(filled - next + 1)) {
                notUtf8 = chunkStart + next;
                ended = true;
                return handed;
            }
        }
    }

    // Note the bytes decoded up to an index in the chunk: eight at a time where none is wide or a
    // line feed, else a character at a time
    private void note(final int upTo) {
        int i = (int) (notedTo - chunkStart);
        while (i < upTo) {
            if (i + Long.BYTES <= upTo) {
                final long word = (long) LONGS.get(chunk, i);
                final long feeds = word ^ LINE_FEEDS;
                if ((word & HIGH_BITS) == 0 && ((feeds - LOW_BITS) & ~feeds & HIGH_BITS) == 0) {
                    if (width != 1) {
                        run(1, chunkStart + i);
                    }
                    i += Long.BYTES;
                    chars += Long.BYTES;
                    points += Long.BYTES;
                    continue;
                }
            }
            final int lead = chunk[i] & 0xFF;
            final int bytes = lead < 0x80 ? 1 : lead < 0xE0 ? 2 : lead < 0xF0 ? 3 : 4;
            if (bytes != width) {
                run(bytes, chunkStart + i);
            }
            if (lead == '\n') {
                line(chunkStart + i + 1);
            }
            i += bytes;
            chars += bytes == 4 ? 2 : 1;
            points++;
        }
        notedTo = chunkStart + i;
    }

    // A run of characters of a width starts at a byte: the older half of the runs let go where
    // there are as many as are noted
    private void run(final int runWidth, final long at) {
        width = runWidth;
        if (runCount == notes) {
            runFirst += notes / 2;
            runCount -= notes / 2;
        }
        if ((runFirst + runCount + 1) * RUN_FIELDS > runs.length) {
            if (runCount * 2 <= runs.length / RUN_FIELDS) {
                System.arraycopy(runs, runFirst * RUN_FIELDS, runs, 0, runCount * RUN_FIELDS);
                runFirst = 0;
            } else {
                runs = Arrays.copyOf(runs, runs.length * 2);
            }
        }
        final int field = (runFirst + runCount) * RUN_FIELDS;
        runs[field + RUN_BYTE] = at;
        runs[field + RUN_CHAR] = chars;
        runs[field + RUN_POINT] = points;
        runs[field + RUN_WIDTH] = runWidth;
        runCount++;
    }

    // A line starts here: the older half of the lines let go where there are as many as are noted,
    // their count carried
    private void line(final long at) {
        if (lineCount == notes) {
            lineFirst += notes / 2;
            lineCount -= notes / 2;
            lineNumber += notes / 2;
        }
        if (lineFirst + lineCount == lines.length) {
            if (lineCount * 2 <= lines.length) {
                System.arraycopy(lines, lineFirst, lines, 0, lineCount);
                lineFirst = 0;
            } else {
                lines = Arrays.copyOf(lines, lines.length * 2);
            }
        }
        lines[lineFirst + lineCount++] = at;
    }

    // The code points before a byte, counted from the region's characters' start
    private long pointAt(final long at) {
        if (runCount == 0) {
            return 0;
        }
        final int base = runAt(RUN_BYTE, at) * RUN_FIELDS;
        return runs[base + RUN_POINT] + (at - runs[base + RUN_BYTE]) / runs[base + RUN_WIDTH];
    }

    // The last run whose field starts at or before a value, by halves; the first where none does
    private int runAt(final int field, final long value) {
        int first = runFirst;
        int last = runFirst + runCount - 1;
        while (first < last) {
            final int middle = (first + last + 1) >>> 1;
            if (runs[middle * RUN_FIELDS + field] <= value) {
                first = middle;
            } else {
                last = middle - 1;
            }
        }
        return first;
    }

    // At least `count` bytes in the chunk from the next, where the source has them: the bytes before
    // the next let go, noted for the markup they close, and kept where they are wanted; false where
    // there are none left
    private boolean fill(final int count) throws IOException {
        if (filled - next >= count) {
            return true;
        }
        if (next > 0) {
            note(next);
            noteMarks(next);
            if (keep) {
                keepBytes(next);
            }
            System.arraycopy(chunk, next, chunk, 0, filled - next);
            chunkStart += next;
            filled -= next;
            next = 0;
        }
        while (filled < count && !sourceEnded) {
            final int read = source.read(chunk, filled, chunk.length - filled);
            if (read < 0) {
                sourceEnded = true;
            } else {
                filled += read;
            }
        }
        return filled - next >= count;
    }

    // The markup the bytes decoded up to an index in the chunk, and not yet noted, close or open,
    // and the last of them that is not layout: from the last back, as far as both are found
    private void noteMarks(final int upTo) {
        final int from = (int) Math.max(0, markedTo - chunkStart);
        boolean openFound = false;
        boolean markFound = false;
        for (int i = upTo - 1; i >= from && !(openFound && markFound); i--) {
            final byte b = chunk[i];
            if (!openFound && (b == '<' || b == '&' || b == '>')) {
                open = b == '>' ? -1 : chunkStart + i;
                openFound = true;
            }
            if (!markFound && b != ' ' && b != '\t' && b != '\r' && b != '\n') {
                lastMark = b & 0xFF;
                markFound = true;
            }
        }
        markedTo = Math.max(markedTo, chunkStart + upTo);
    }

    // The bytes before `upTo` kept, as many of the last of them as the limit holds
    private void keepBytes(final int upTo) {
        int from = (int) Math.max(0, keptStart + keptLength - chunkStart);
        int count = upTo - from;
        if (count <= 0) {
            return;
        }
        if (count > limit) {
            // More than the limit at once: none of what was kept, and the last of these only
            from += count - limit;
            count = limit;
            keptLength = 0;
        }
        if (keptLength + count > limit) {
            dropKept((int) Math.min(keptLength, keptLength + (long) count - limit));
        }
        if (keptLength == 0) {
            keptFirst = 0;
            keptStart = chunkStart + from;
        }
        if (keptFirst + keptLength + count > kept.length) {
            // Room at the array's end: what is kept moved to its start, and the array grown where
            // that is not room enough
            System.arraycopy(kept, keptFirst, kept, 0, keptLength);
            keptFirst = 0;
            if (keptLength + count > kept.length) {
                kept = Arrays.copyOf(kept, (int) Math.min(Integer.MAX_VALUE - 8,
                        Math.max((long) kept.length * 2, (long) keptLength + count)));
            }
        }
        System.arraycopy(chunk, from, kept, keptFirst + keptLength, count);
        keptLength += count;
    }

    // The first of the bytes kept let go, by moving past them, not the rest
    private void dropKept(final int drop) {
        keptFirst += drop;
        keptLength -= drop;
        keptStart += drop;
    }
}
