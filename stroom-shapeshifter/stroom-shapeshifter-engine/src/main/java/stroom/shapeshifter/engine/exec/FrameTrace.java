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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.Arrays;

/// The frame tree the instrument sees (design 18 §7): frames numbered from one across the run,
/// and per depth the frame whose body is running there, where its content starts in its array,
/// and whether the level's bytes are located in the input. All of it is bookkeeping in arrays
/// indexed by depth: nothing allocates per match, and a run nobody watches pays the array writes
/// and no more. One a run, built by [Run] and kept by its [Level] (design 55 S11).
final class FrameTrace {

    private final Instrument instrument;
    // Told of each attempt: the instrument, or none where it asks not to be (design 56 L5), so that
    // a run watched only for where its matches lie makes the calls an unwatched run makes
    private final Instrument attempts;
    // Whether the instrument traces what the run holds (design 53 W4): only then are a match's
    // content and groups reported
    private final boolean traced;

    // Sized for a deep dispatch and grown if one goes deeper
    private long nextFrame;
    private long[] frameAt = new long[16];
    private int[] frameContentStart = new int[16];
    private boolean[] levelLocatable = new boolean[16];

    /// The innermost frame whose body is running; see [#currentFrame()].
    private long currentFrame = Instrument.ROOT_FRAME;

    /// A frame tree told to an instrument: the run's own, the one its level times attempts with.
    ///
    /// @param instrument the run's instrument, [Instrument#NONE] for an unwatched run
    FrameTrace(final Instrument instrument) {
        this.instrument = instrument;
        this.attempts = instrument.reportsAttempts()
                ? instrument
                : Instrument.NONE;
        this.traced = instrument.traces();
    }

    /// Enter a level at a depth: whether its bytes are located in the input, which its frames'
    /// places are counted from; the arrays grown where a dispatch goes deeper than any before.
    ///
    /// @param depth     the level's depth
    /// @param inputBase where the level's content starts in the input, or [Instrument#UNLOCATABLE]
    void enterLevel(final int depth, final long inputBase) {
        if (depth >= levelLocatable.length) {
            final int size = Math.max(depth + 1, levelLocatable.length * 2);
            levelLocatable = Arrays.copyOf(levelLocatable, size);
            frameAt = Arrays.copyOf(frameAt, size);
            frameContentStart = Arrays.copyOf(frameContentStart, size);
        }
        levelLocatable[depth] = inputBase < Instrument.UNLOCATABLE;
    }

    /// Say that nothing of a level's bytes can be located in the input, whatever its entry said: a
    /// level that excises from a copy of its content, whose frames are slices of nothing the
    /// parent holds.
    ///
    /// @param depth the level's depth, entered
    void unlocated(final int depth) {
        levelLocatable[depth] = false;
    }

    /// The innermost frame whose body is running, for a watched run's messages; the document
    /// otherwise.
    ///
    /// @return the frame's id
    long currentFrame() {
        return currentFrame;
    }

    /// Say that a frame's body is running, or, handed back the one before it, that it has ended.
    ///
    /// @param frameId the frame whose body runs from now
    void runIn(final long frameId) {
        currentFrame = frameId;
    }

    /// Open the frame of a match at a depth, numbered after every frame of the run before it.
    ///
    /// @param depth   the level's depth
    /// @param content the match's content, whose offset in its array the frame keeps
    /// @return the frame's id
    long openFrame(final int depth, final TypedValue content) {
        final long frameId = ++nextFrame;
        frameAt[depth] = frameId;
        frameContentStart[depth] = content instanceof final TypedValue.Bytes bytes
                ? bytes.readOffset()
                : Instrument.NOT_A_SLICE;
        return frameId;
    }

    private long parentFrame(final int depth) {
        return depth == 0
                ? Instrument.ROOT_FRAME
                : frameAt[depth - 1];
    }

    /// A match told to the instrument as the frame it opened: where it lies, and, where the run is
    /// traced, its content where that is no slice of its parent's, and its groups.
    ///
    /// @param frameId       the frame the match opened
    /// @param depth         the level's depth
    /// @param candidate     the template that matched
    /// @param match         the match
    /// @param matchCount    the template's count, this match included
    /// @param inputOffset   where the match lies in the input, or [Instrument#UNLOCATABLE]
    /// @param length        how many bytes it took, as the trace counts them
    /// @param contentOffset where its content lies in its parent's, or [Instrument#NOT_A_SLICE]
    /// @param content       its content
    void matched(final long frameId,
                 final int depth,
                 final CompiledTemplate candidate,
                 final MatchResult match,
                 final int matchCount,
                 final long inputOffset,
                 final int length,
                 final int contentOffset,
                 final TypedValue content) {
        instrument.onMatch(frameId, parentFrame(depth), candidate.template().id(), candidate.template().name(),
                inputOffset, length, contentOffset, contentLength(content), matchCount, depth);
        if (traced) {
            if (contentOffset == Instrument.NOT_A_SLICE) {
                instrument.onMatchContent(frameId, contentBytes(content));
            }
            reportGroups(candidate, match, matchCount, frameId, content);
        }
    }

    /// Where a frame's content starts in its parent's, or [Instrument#NOT_A_SLICE].
    ///
    /// At depth zero the parent is the document, whose content is the input, and the root's
    /// groups are copies (design 37 §5) that carry no offset of their own: the content is placed
    /// where the match begins, which is where every kind's content begins. Deeper, a level runs
    /// over its parent's content array and its groups are slices of it, so the content's offset
    /// in that array is its offset in the parent's content, and a level dispatched on a group is
    /// placed in the input where the group lies (`Body.childBase`), or not at all where the
    /// group is a copy with nowhere to lie. A level whose bytes came from a variable is no slice
    /// of anything the parent frame holds.
    ///
    /// @param depth       the level's depth
    /// @param content     the frame's content
    /// @param inputOffset where the match lies in the input, or [Instrument#UNLOCATABLE]
    /// @return the content's offset in its parent's, or [Instrument#NOT_A_SLICE]
    int contentOffset(final int depth, final TypedValue content, final long inputOffset) {
        if (!levelLocatable[depth] || !(content instanceof final TypedValue.Bytes bytes)) {
            return Instrument.NOT_A_SLICE;
        }
        if (depth == 0) {
            return inDocument(inputOffset);
        }
        final int parentStart = frameContentStart[depth - 1];
        return parentStart == Instrument.NOT_A_SLICE
                ? Instrument.NOT_A_SLICE
                : bytes.readOffset() - parentStart;
    }

    /// An input offset as an offset into the document frame's content, which is the input.
    private static int inDocument(final long inputOffset) {
        return inputOffset >= Instrument.UNLOCATABLE || inputOffset > Integer.MAX_VALUE
                ? Instrument.NOT_A_SLICE
                : (int) inputOffset;
    }

    private static int contentLength(final TypedValue content) {
        return content instanceof final TypedValue.Bytes bytes
                ? bytes.readLength()
                : content.asUtf8().length;
    }

    private static byte[] contentBytes(final TypedValue content) {
        if (content instanceof final TypedValue.Bytes bytes) {
            return Arrays.copyOfRange(bytes.readArray(), bytes.readOffset(), bytes.readOffset() + bytes.readLength());
        }
        return content.asUtf8();
    }

    /// An attempt at an index into the level's array, reported with its place in the parent's content.
    ///
    /// @param depth       the level's depth
    /// @param templateId  the template that attempted
    /// @param timing      what [Instrument#startTiming] returned for the attempt
    /// @param matched     whether it matched
    /// @param inputOffset where the attempt was made in the input, or [Instrument#UNLOCATABLE]
    /// @param index       where it was made in the level's array, or [Instrument#NOT_A_SLICE]
    void attempted(final int depth,
                   final String templateId,
                   final long timing,
                   final boolean matched,
                   final long inputOffset,
                   final int index) {
        int contentOffset = Instrument.NOT_A_SLICE;
        if (index != Instrument.NOT_A_SLICE && levelLocatable[depth]) {
            if (depth == 0) {
                contentOffset = inDocument(inputOffset);
            } else if (frameContentStart[depth - 1] != Instrument.NOT_A_SLICE) {
                contentOffset = index - frameContentStart[depth - 1];
            }
        }
        attempts.stopTiming(parentFrame(depth), templateId, timing, matched, inputOffset, contentOffset);
    }

    /// A watched match's groups, each placed in the frame's content the way a capture is.
    private void reportGroups(final CompiledTemplate candidate,
                              final MatchResult match,
                              final int matchCount,
                              final long frameId,
                              final TypedValue content) {
        final TypedValue[] groups = match.groups();
        final String[] known = candidate.match().groupNames();
        final String[] names = new String[groups.length];
        final int[] offsets = new int[groups.length];
        final int[] lengths = new int[groups.length];
        for (int i = 0; i < groups.length; i++) {
            names[i] = i < known.length
                    ? known[i]
                    : null;
            offsets[i] = Winner.placeIn(groups[i], content);
            lengths[i] = offsets[i] == Instrument.NOT_A_SLICE
                    ? 0
                    : ((TypedValue.Bytes) groups[i]).readLength();
        }
        instrument.onGroups(frameId, candidate.template().id(), matchCount, names, offsets, lengths);
    }
}
