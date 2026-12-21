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

package stroom.shapeshifter.pipeline.locate;

import stroom.shapeshifter.engine.output.OutputSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;

/// Where in the *input* each part of the output came from, and each message is about — the
/// locator work D10 owed.
///
/// Recorded as an [Instrument] while the configuration runs, live: every match opens at its input
/// offset ([#onMatch]) and closes with its output ([#onOutput]), so the innermost running match is
/// always known, and each event the reader forwards is placed at it when asked, a line and column
/// in the input ([#currentPosition]). Stepping and error indicators then point at the record that
/// produced an event rather than at text the user never sees. A message is placed as it is said
/// ([#onMessage]): at the place in the input the engine says it is about, or else at the innermost
/// running match, and the reader reports it there (design 53 W3).
///
/// Content that came from a variable has no input position ([Instrument#UNLOCATABLE]) and reports
/// none. The input's column counts characters in the run's encoding ([LineIndex], design 51 M22).
/// The instrument asks for no trace ([Instrument#traces()]), so the run it watches copies its
/// groups as an unwatched run does (design 53 W4), and for no attempts ([Instrument#reportsAttempts()]),
/// so the run tells it nothing of the templates it tries (design 56 L5).
public final class InputLocations implements Instrument {

    // Nesting the arrays hold before they grow
    private static final int DEPTH = 16;

    /// Matches whose bodies are running, outermost first, `open` of them: each one's frame, where
    /// in the input it began, and, once asked, the line and column that is. `onMatch` opens one and
    /// the `onOutput` for the same frame closes it — they bracket the body in order. Kept in arrays
    /// that grow with the nesting, never the stream, so that opening a match allocates nothing
    /// (design 56 L1).
    private long[] frames = new long[DEPTH];
    private long[] offsets = new long[DEPTH];
    private Position[] positions = new Position[DEPTH];
    private int open;
    /// Where each message the run said is about, by the message itself: placed as it is said, as
    /// the line index forgets what is behind the matches still open.
    private final Map<Message, Position> said = new IdentityHashMap<>();
    /// The live path's line index, told what it may forget, and which places the open matches;
    /// null on the byte path.
    private LineIndex lines;

    /// How many matches are open right now: nesting depth, never the stream's length.
    int openMatches() {
        return open;
    }

    /// Asks the run to report no attempts: where matches lie is all this instrument wants.
    @Override
    public boolean reportsAttempts() {
        return false;
    }

    /// Bind the live line index so the trace can bound its memory as matches close.
    ///
    /// @param lines the run's line index
    public void bound(final LineIndex lines) {
        this.lines = lines;
    }

    // -----------------------------------------------------------------------------------
    // Recording, during the run
    // -----------------------------------------------------------------------------------

    @Override
    public void onMatch(final long frameId,
                        final long parentFrameId,
                        final String templateId,
                        final String templateName,
                        final long inputOffset,
                        final int inputLength,
                        final int contentOffset,
                        final int contentLength,
                        final int matchIndex,
                        final int depth) {
        if (open == frames.length) {
            frames = Arrays.copyOf(frames, open * 2);
            offsets = Arrays.copyOf(offsets, open * 2);
            positions = Arrays.copyOf(positions, open * 2);
        }
        frames[open] = frameId;
        offsets[open] = inputOffset;
        positions[open] = null;
        open++;
    }

    @Override
    public void onOutput(final long frameId,
                         final String templateId,
                         final int matchIndex,
                         final long outputOffset,
                         final long outputLength,
                         final OutputSink.Unit unit) {
        // The match closes whatever the sink's currency: the stack must fall back to the
        // enclosing match, and must not grow with the stream (design 23 phase 1 audit). Nothing
        // is kept of the output's position: an event is located while it is being handed on.
        int at = open - 1;
        while (at >= 0 && frames[at] != frameId) {
            at--;
        }
        if (at < 0) {
            return;
        }
        // What the closed matches held is written over as matches open again
        final long closed = offsets[at];
        open = at;
        // Nothing still to come can refer to a line before the outermost open match, or, with
        // nothing open, before the match that just closed — every later match begins at or after
        // it. Never the read position: the window is read ahead of the matches. A match with no
        // place in the input (a record a reader could not place, among records it could) says
        // nothing of where those to come begin, so it forgets nothing.
        final long floor = open == 0 ? closed : offsets[0];
        if (lines != null && floor < Instrument.UNLOCATABLE) {
            lines.forget(floor);
        }
    }

    @Override
    public void onMessage(final long frameId, final Message message, final long inputOffset) {
        if (lines != null) {
            said.put(message, inputOffset < Instrument.UNLOCATABLE
                    ? lines.locate(inputOffset)
                    : currentPosition(lines));
        }
    }

    // -----------------------------------------------------------------------------------
    // Locating, live
    // -----------------------------------------------------------------------------------

    /// The line and column the innermost running match began at, or [Position#NONE] — live. Placed
    /// once, when first asked for one of its events, and kept with the match: every event its body
    /// makes is at the same place, and an enclosing match asked again after an inner one has moved
    /// the index on is not counted again.
    ///
    /// @param lines the input's lines
    /// @return where the match began
    public Position currentPosition(final Lines lines) {
        if (open == 0) {
            return lines.locate(Instrument.UNLOCATABLE);
        }
        final int innermost = open - 1;
        if (positions[innermost] == null) {
            positions[innermost] = lines.locate(offsets[innermost]);
        }
        return positions[innermost];
    }

    /// Where a message the run said is about, or [Position#NONE] for one it did not say while
    /// running: the compile's warnings, or Stroom's own.
    ///
    /// @param message the message
    /// @return where it is about
    public Position positionOf(final Message message) {
        return said.getOrDefault(message, Position.NONE);
    }

    /// A line and column, one-based; `-1` when there is none.
    public record Position(int line, int column) {

        public static final Position NONE = new Position(-1, -1);
    }

    /// Lines of an input, as it is being read.
    public interface Lines {

        /// Where the byte at an offset is.
        ///
        /// @param offset the offset
        /// @return its line and column, or [Position#NONE] where it cannot be placed
        Position locate(long offset);

        /// Where the byte at an offset is, as the last byte of a match: the character it belongs
        /// to, where it continues one. As [#locate] where a byte is always its own character's.
        ///
        /// @param offset the offset
        /// @return its line and column, or [Position#NONE] where it cannot be placed
        default Position locateLast(final long offset) {
            return locate(offset);
        }
    }
}
