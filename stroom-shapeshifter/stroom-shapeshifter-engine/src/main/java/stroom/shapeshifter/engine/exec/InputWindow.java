/*
 * Copyright 2016-2026 Crown Copyright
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

import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.ByteSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;

/// DS3's sliding window over the input (E13, design 23), and the two ways of reading the
/// whole of it.
///
/// The contract is DS3's and is deliberate: memory is bounded by the configured buffer
/// size, and a single match, with all it reads to decide it, must fit the window's capacity or
/// it cannot be made. What slides is the window, not the contract — the unconsumed tail is
/// kept, the window refills behind it, and a record is never failed or matched otherwise for
/// merely straddling where a read happened to end (design 54). Failures depend on record size,
/// never on stream position.
///
/// The refill is DS3's: before each pass, a window less than half full with input unread
/// refills ([#belowHalf()]). Whether a record is matched whole is not the refill's to decide but
/// the pass's: a pass the window's end decided is run again after a refill, so a record fits when
/// the window holds it, all it reads to decide it, and a byte more where input follows (design
/// 54 §12). The refill only bounds how often the live region is copied. Consumption advances an
/// offset, and a refill copies the live region, under half the window, to the front once for every half
/// window consumed, not once per match.
///
/// The window knows bytes, not templates. It says where the live region is, how much of
/// the input has been consumed so far in absolute terms, whether the input can still grow
/// the region, and — once, at the front — whether the input opened with a byte-order mark,
/// which is part of the input and counts toward every absolute offset.
final class InputWindow {

    private final PushbackInputStream source;
    private byte[] window;

    /// Whether the window keeps what it has held: a watched run's (design 50 5c), whose groups
    /// are slices of the window so the trace can place them, and whose refill moves the live
    /// region to a new array rather than over the old, under those slices.
    private final boolean keeps;

    /// How a match over the window makes a group: by copying, because the window moves (design
    /// 37 §5); or, where the window keeps what it has held, by slicing.
    private ByteSource groups;
    private int start;
    private int filled;
    private boolean eof;
    private long consumedTotal;
    private final Encoding.ByteOrderMark mark;
    /// Whether the window's offsets are the input's, as the root's are: a stream handed on is
    /// read from its own start, and what is matched in it is not placed ([#place()]).
    private final boolean placed;

    private InputWindow(final InputStream input,
                        final int capacity,
                        final boolean readsMark,
                        final boolean keeps,
                        final boolean placed) {
        // One byte of pushback: "the window is full" and "the stream is exhausted" can
        // coincide, and a refusal must not fire on the first when only the second is true.
        this.source = new PushbackInputStream(input, 1);
        this.window = new byte[capacity];
        this.keeps = keeps;
        this.placed = placed;
        this.groups = groupsOver(window);
        this.filled = fillAndBlankTail(source, window, 0);
        this.eof = filled < capacity;
        this.mark = readsMark ? byteOrderMark(window, filled) : null;
        if (mark != null) {
            start = Math.min(mark.length(), filled);
            consumedTotal = start;
        }
    }

    /// Open a window of the given capacity over the input, filled once, its mark read.
    static InputWindow open(final InputStream input, final int capacity) {
        return new InputWindow(input, capacity, true, false, true);
    }

    /// Open a window over the input for a watched run (design 50 5c), filled once, its mark read:
    /// its groups are slices of it, which the trace places, and a refill leaves them as they were.
    ///
    /// @param input    the input
    /// @param capacity the window's capacity, which a record must fit
    /// @return the window
    static InputWindow watched(final InputStream input, final int capacity) {
        return new InputWindow(input, capacity, true, true, true);
    }

    /// Open a window over a stream a template handed on (design 50 0c), filled once: its bytes are
    /// a payload's, and what looks like a byte-order mark at its front is its format's to say.
    ///
    /// @param input    the stream's reader
    /// @param capacity the window's capacity, which a record must fit
    /// @param placed   whether the stream is the input whole, a stream root's, so that the window's
    ///                 offsets are the input's
    /// @return the window
    static InputWindow handed(final InputStream input, final int capacity, final boolean placed) {
        return new InputWindow(input, capacity, false, false, placed);
    }

    /// The window's capacity: the configuration's buffer size, which a record must fit.
    int capacity() {
        return window.length;
    }

    /// The byte-order mark the input opened with, or null; its bytes are already consumed.
    Encoding.ByteOrderMark mark() {
        return mark;
    }

    /// The mark at the front of `length` bytes of `data`, or null.
    static Encoding.ByteOrderMark byteOrderMark(final byte[] data, final int length) {
        return Encoding.detectByteOrderMark(Arrays.copyOf(data, Math.min(length, 4)));
    }

    /// The window's array. Valid from [#start()] to [#filled()]; blanked beyond the
    /// fill, which the matcher's one-byte look-ahead relies on; shifted by [#refill], after
    /// which `start()`, `filled()` and, for a window that keeps what it held, the array itself
    /// must be read again.
    byte[] bytes() {
        return window;
    }

    /// The window as what a match runs over: a group of it is a copy, since the window moves, or a
    /// slice where the window keeps what it held. Read again after [#refill].
    ByteSource source() {
        return groups;
    }

    /// Where the live region begins.
    int start() {
        return start;
    }

    /// Where the live region ends: the fill level.
    int filled() {
        return filled;
    }

    /// Whether the live region is empty.
    boolean isEmpty() {
        return start >= filled;
    }

    /// How many bytes of the input precede the live region, the mark included.
    long consumed() {
        return consumedTotal;
    }

    /// Where the live region begins in the input, the mark included, or
    /// [Instrument#UNLOCATABLE] where the window's offsets are not the input's.
    long place() {
        return placed ? consumedTotal : Instrument.UNLOCATABLE;
    }

    /// Whether the window's offsets are the input's: the root's, or a stream root's input whole.
    boolean placed() {
        return placed;
    }

    /// Consume `length` bytes from the front of the live region.
    void consume(final int length) {
        start += length;
        consumedTotal += length;
    }

    /// Whether the window is less than half full with input still unread, and so refills before
    /// the level's next pass, as DS3's does. The refill bounds how often the live region is
    /// copied; whether a record fits is the pass's rule (design 54 §12).
    boolean belowHalf() {
        return !eof && filled - start < window.length / 2;
    }

    /// Whether the input's end has been read, so that the live region is all the input has left.
    /// False promises nothing: a window can hold the end before a read has found it.
    boolean ended() {
        return eof;
    }

    /// Whether a refill could bring more: the input has not ended and there is room, either
    /// consumed bytes to compact away or capacity never filled.
    boolean canGrow() {
        return !eof && (start > 0 || filled < window.length);
    }

    /// Compact the live region to the front and read behind it.
    ///
    /// @return whether anything new arrived
    boolean refill() {
        if (keeps && start > 0) {
            // The live region to a new array: the slices of the old stay what they were. Where
            // nothing moves, what is read lands behind every slice, and the array is kept
            final byte[] moved = new byte[window.length];
            System.arraycopy(window, start, moved, 0, filled - start);
            window = moved;
            groups = groupsOver(moved);
            filled -= start;
        } else {
            filled = compact(window, start, filled);
        }
        start = 0;
        final int before = filled;
        filled += fillAndBlankTail(source, window, filled);
        eof = filled < window.length;
        return filled > before;
    }

    /// Whether the input is exhausted, learned by one probe byte — pushed back if it exists.
    /// May block on a live source, which is why the level reserves it for the one decision
    /// that needs the certainty: a pass the window's end decided, in a window that cannot grow,
    /// is either the record ending where the input did, or a record larger than the window.
    boolean probeExhausted() {
        if (eof) {
            return true; // already seen, with no read to make
        }
        try {
            final int probe = source.read();
            if (probe < 0) {
                eof = true;
                return true;
            }
            source.unread(probe);
            return false;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // How a match over an array of the window makes a group
    private ByteSource groupsOver(final byte[] array) {
        return keeps
                ? new ByteSource.Slicing(array)
                : new ByteSource.Copying(array);
    }

    /// Shift the live region to the window's front, returning the new fill level.
    private static int compact(final byte[] window, final int start, final int filled) {
        System.arraycopy(window, start, window, 0, filled - start);
        return filled - start;
    }

    /// Read into the window and blank whatever the previous buffer left beyond the new fill.
    ///
    /// The matcher's contract is that the array holds the caller's data up to its length: it
    /// probes one byte past the region to decide whether the region ends mid-character, which
    /// is right for a slice of a full array and wrong for a reused window, where those bytes
    /// are the last buffer's. Left stale, a continuation byte sitting at the fill point tells
    /// the matcher a character continues past the region and a legal empty match at the tail
    /// is refused — silently, and depending on what an earlier buffer happened to contain.
    /// Blanking the tail makes the contract true. It costs a memset of whatever the read left
    /// short, which is nothing until the last buffer of a stream, since [#fill] loops
    /// until the window is full.
    static int fillAndBlankTail(final InputStream input, final byte[] window, final int from) {
        final int got = fill(input, window, from);
        Arrays.fill(window, from + got, window.length, (byte) 0);
        return got;
    }

    /// Read until the window is full or the input ends; returns how many bytes arrived.
    private static int fill(final InputStream input, final byte[] window, final int from) {
        try {
            int total = from;
            while (total < window.length) {
                final int got = input.read(window, total, window.length - total);
                if (got < 0) {
                    break;
                }
                total += got;
            }
            return total - from;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /// The whole of an input, read at once, for a run over it held whole.
    ///
    /// @param input the input, opened
    /// @return its bytes, empty where it has none
    static byte[] readAll(final InputStream input) {
        try {
            return input.readAllBytes();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
