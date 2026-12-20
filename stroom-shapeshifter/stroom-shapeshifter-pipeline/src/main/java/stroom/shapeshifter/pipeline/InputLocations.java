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

package stroom.shapeshifter.pipeline;

import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.OutputSink;

import org.xml.sax.Locator;

import java.util.ArrayDeque;
import java.util.Deque;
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
/// groups as an unwatched run does (design 53 W4).
final class InputLocations implements Instrument {


    /// Matches whose bodies are running, innermost last. `onMatch` opens one and the
    /// `onOutput` for the same template and match closes it — they bracket the body in
    /// order — so a span carries its own input offset and no key is needed. A match index restarts
    /// with each parent match, which is why a key would not have worked. An eater reports a match
    /// and no output; its entry is discarded when the enclosing match closes.
    private final Deque<Open> open = new ArrayDeque<>();
    /// Where each message the run said is about, by the message itself: placed as it is said, as
    /// the line index forgets what is behind the matches still open.
    private final Map<Message, Position> said = new IdentityHashMap<>();
    /// The live path's line index, told what it may forget, and which places the open matches;
    /// null on the byte path.
    private LineIndex lines;

    /// How many matches are open right now: nesting depth, never the stream's length.
    int openMatches() {
        return open.size();
    }

    /// Bind the live line index so the trace can bound its memory as matches close.
    void bound(final LineIndex lines) {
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
        open.push(new Open(templateId, matchIndex, inputOffset));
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
        long closed = -1;
        while (!open.isEmpty()) {
            final Open match = open.pop();
            if (match.templateId.equals(templateId) && match.matchIndex == matchIndex) {
                closed = match.inputOffset;
                break;
            }
        }
        if (lines != null && closed >= 0) {
            // Nothing still to come can refer to a line before the outermost open match, or, with
            // nothing open, before the match that just closed — every later match begins at or
            // after it. Never the read position: the window is read ahead of the matches.
            final Open outermost = open.peekLast();
            lines.forget(outermost == null ? closed : outermost.inputOffset);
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
    Position currentPosition(final Lines lines) {
        final Open innermost = open.peek();
        if (innermost == null) {
            return lines.locate(Instrument.UNLOCATABLE);
        }
        if (innermost.position == null) {
            innermost.position = lines.locate(innermost.inputOffset);
        }
        return innermost.position;
    }

    /// Where a message the run said is about, or [Position#NONE] for one it did not say while
    /// running: the compile's warnings, or Stroom's own.
    ///
    /// @param message the message
    /// @return where it is about
    Position positionOf(final Message message) {
        return said.getOrDefault(message, Position.NONE);
    }

    /// A line and column, one-based; `-1` when there is none.
    record Position(int line, int column) {

        static final Position NONE = new Position(-1, -1);
    }

    /// Lines of an input, as it is being read.
    interface Lines {

        Position locate(long offset);
    }

    /// A match whose body is running: which it is, where it began, and, once asked, the line and
    /// column that is.
    private static final class Open {

        private final String templateId;
        private final int matchIndex;
        private final long inputOffset;
        private Position position;

        private Open(final String templateId, final int matchIndex, final long inputOffset) {
            this.templateId = templateId;
            this.matchIndex = matchIndex;
            this.inputOffset = inputOffset;
        }
    }
}
