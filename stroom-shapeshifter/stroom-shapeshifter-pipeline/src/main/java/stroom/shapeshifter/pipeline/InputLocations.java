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
import stroom.shapeshifter.engine.OutputSink;

import org.xml.sax.Locator;

import java.util.ArrayDeque;
import java.util.Deque;

/// Where in the *input* each part of the output came from — the locator work D10 owed and
/// design 21 phase 1b left open.
///
/// Recorded as an [Instrument] while the configuration runs: every match's input offset
/// ([#onMatch]) paired with its output byte span ([#onOutput], in bytes because the
/// reader runs the byte sink). Then, while the output is parsed and forwarded, the parser's
/// position — a line and column in the generated text — is turned into an output byte offset,
/// the innermost span holding that offset names the match, and the match's input offset becomes
/// a line and column in the input. That pair is what the [Locator] handed to the pipeline
/// reports, so stepping and error indicators point at the record that produced an event rather
/// than at text the user never sees.
///
/// Spans nest, so "innermost" is the shortest span containing the offset. Content that came
/// from a variable has no input position ([Instrument#UNLOCATABLE]) and reports none. Both the
/// parser's column and the input's count characters, the input's in the run's encoding
/// ([LineIndex], design 51 M22).
final class InputLocations implements Instrument {


    /// Matches whose bodies are running, innermost last. `onMatch` opens one and the
    /// `onOutput` for the same template and match closes it — they bracket the body in
    /// order — so a span carries its own input offset and no key is needed. A match index restarts
    /// with each parent match, which is why a key would not have worked. An eater reports a match
    /// and no output; its entry is discarded when the enclosing match closes.
    private final Deque<Open> open = new ArrayDeque<>();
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
        // is kept of the output's position: every event is located live, as it is made.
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

    // -----------------------------------------------------------------------------------
    // Locating, live
    // -----------------------------------------------------------------------------------

    /// The line and column the innermost running match began at, or [Position#NONE] — live. Placed
    /// once, when an event first asks, and kept with the match: every event its body makes is at
    /// the same place, and an enclosing match asked again after an inner one has moved the index on
    /// is not counted again.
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
