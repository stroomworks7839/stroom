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

import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.ByteSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// The frame tree the instrument sees (design 18 §7, design 55 S11): frames numbered across the run,
/// each named with its parent, and each placed in its parent's content where it is a slice of it.
class TestFrameTrace {

    private static final CompiledTemplate ROW = Arrays.stream(Shapeshifter.compile(ProjectReader.read("""
            {"name": "trace", "version": 5,
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "m"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "m",
               "match": {"regex": {"pattern": "(r)(o)w"}}, "body": []}]}
            """)).templates()).filter(t -> t.template().name().equals("row")).findFirst().orElseThrow();

    private static final byte[] INPUT = "....row.....row".getBytes(StandardCharsets.UTF_8);

    private final List<String> told = new ArrayList<>();

    /// Frames are numbered from one, and the document is the frame running until a body runs.
    @Test
    void framesAreNumberedFromOneAndTheDocumentRunsFirst() {
        final FrameTrace trace = new FrameTrace(Instrument.NONE);
        trace.enterLevel(0, 0);

        assertThat(trace.currentFrame()).isEqualTo(Instrument.ROOT_FRAME);
        assertThat(trace.openFrame(0, slice(4, 7))).isEqualTo(1);
        assertThat(trace.openFrame(0, slice(12, 15))).isEqualTo(2);
        trace.runIn(2);
        assertThat(trace.currentFrame()).isEqualTo(2);
    }

    /// At the root a frame's content is placed where its match is in the input; deeper, by its offset
    /// in its parent's content; and nowhere in a level that cannot be located.
    @Test
    void aFramesContentIsPlacedInItsParents() {
        final FrameTrace trace = new FrameTrace(Instrument.NONE);
        trace.enterLevel(0, 0);
        assertThat(trace.contentOffset(0, slice(4, 7), 4)).isEqualTo(4);
        trace.openFrame(0, slice(4, 15));

        trace.enterLevel(1, 4);
        assertThat(trace.contentOffset(1, slice(12, 15), 12)).as("12 bytes in, 4 of them the parent's").isEqualTo(8);

        trace.unlocated(1);
        assertThat(trace.contentOffset(1, slice(12, 15), 12)).isEqualTo(Instrument.NOT_A_SLICE);

        trace.enterLevel(1, Instrument.UNLOCATABLE);
        assertThat(trace.contentOffset(1, slice(12, 15), Instrument.UNLOCATABLE)).isEqualTo(Instrument.NOT_A_SLICE);
    }

    /// A level entered deeper than any before grows the arrays rather than failing.
    @Test
    void aDeepLevelGrowsTheTree() {
        final FrameTrace trace = new FrameTrace(Instrument.NONE);
        for (int depth = 0; depth < 40; depth++) {
            trace.enterLevel(depth, 0);
            trace.openFrame(depth, slice(4, 7));
        }

        assertThat(trace.openFrame(39, slice(4, 7))).isEqualTo(41);
        assertThat(trace.contentOffset(1, slice(5, 7), 5)).as("a shallow frame's place survives the growth")
                .isEqualTo(1);
        assertThat(trace.contentOffset(39, slice(5, 7), 5)).isEqualTo(1);
    }

    /// An attempt is told with the frame it was made in, and where it lies in that frame's content.
    @Test
    void anAttemptIsToldWithItsParentFrame() {
        final FrameTrace trace = new FrameTrace(recording(false, true));
        trace.enterLevel(0, 0);
        trace.attempted(0, "t", 0, false, 4, 4);
        final long parent = trace.openFrame(0, slice(4, 15));
        trace.enterLevel(1, 4);
        trace.attempted(1, "t", 0, true, 12, 12);

        assertThat(told).containsExactly(
                "attempt in " + Instrument.ROOT_FRAME + " at 4",
                "attempt in " + parent + " at 8");
    }

    /// An attempt at no index, or in a level that cannot be located, is placed nowhere.
    @Test
    void anAttemptOffTheArrayIsPlacedNowhere() {
        final FrameTrace trace = new FrameTrace(recording(false, true));
        trace.enterLevel(0, 0);
        trace.attempted(0, "t", 0, false, 4, Instrument.NOT_A_SLICE);
        trace.enterLevel(0, Instrument.UNLOCATABLE);
        trace.attempted(0, "t", 0, false, Instrument.UNLOCATABLE, 4);

        assertThat(told).containsExactly(
                "attempt in " + Instrument.ROOT_FRAME + " at " + Instrument.NOT_A_SLICE,
                "attempt in " + Instrument.ROOT_FRAME + " at " + Instrument.NOT_A_SLICE);
    }

    /// An instrument that asks not to be told of attempts is not (design 56 L5).
    @Test
    void anInstrumentThatAsksNotIsToldNoAttempts() {
        final FrameTrace trace = new FrameTrace(recording(false, false));
        trace.enterLevel(0, 0);
        trace.attempted(0, "t", 0, true, 4, 4);

        assertThat(told).isEmpty();
    }

    /// A match is told with its parent frame; only a traced run is told its groups (unnamed here), and its content
    /// where that is no slice of the parent's.
    @Test
    void aMatchIsToldItsContentAndGroupsOnlyWhereTraced() {
        final MatchResult match = new MatchResult(new TypedValue[]{slice(4, 7), slice(4, 5), slice(5, 6)}, 7, 4);

        final FrameTrace placed = new FrameTrace(recording(false, true));
        placed.enterLevel(0, 0);
        placed.matched(placed.openFrame(0, slice(4, 7)), 0, ROW, match, 1, 4, 3, 4, slice(4, 7));
        assertThat(told).containsExactly("match 1 of row in " + Instrument.ROOT_FRAME
                                         + " at 4+3, content 4 of 3, count 1, depth 0");

        told.clear();
        final FrameTrace slices = new FrameTrace(recording(true, true));
        slices.enterLevel(0, 0);
        slices.matched(slices.openFrame(0, slice(4, 7)), 0, ROW, match, 2, 4, 3, 4, slice(4, 7));
        assertThat(told).as("a slice's content is the parent's, not told again").containsExactly(
                "match 1 of row in " + Instrument.ROOT_FRAME + " at 4+3, content 4 of 3, count 2, depth 0",
                "groups of 1, match 2: [null, null, null] at [0, 0, 1] of [3, 1, 1]");

        told.clear();
        final FrameTrace copies = new FrameTrace(recording(true, true));
        copies.enterLevel(0, 0);
        final TypedValue copy = TypedValue.of("row");
        copies.matched(copies.openFrame(0, copy), 0, ROW, match, 1, 4, 3, Instrument.NOT_A_SLICE, copy);
        assertThat(told).containsExactly(
                "match 1 of row in " + Instrument.ROOT_FRAME + " at 4+3, content " + Instrument.NOT_A_SLICE
                + " of 3, count 1, depth 0",
                "content of 1: row",
                "groups of 1, match 1: [null, null, null] at [-1, -1, -1] of [0, 0, 0]");
    }

    private Instrument recording(final boolean traces, final boolean attempts) {
        return new Instrument() {
            @Override
            public boolean traces() {
                return traces;
            }

            @Override
            public boolean reportsAttempts() {
                return attempts;
            }

            @Override
            public void stopTiming(final long parentFrameId,
                                   final String templateId,
                                   final long token,
                                   final boolean matched,
                                   final long inputOffset,
                                   final int contentOffset) {
                told.add("attempt in " + parentFrameId + " at " + contentOffset);
            }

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
                told.add("match " + frameId + " of " + templateName + " in " + parentFrameId + " at " + inputOffset
                         + "+" + inputLength + ", content " + contentOffset + " of " + contentLength + ", count "
                         + matchIndex + ", depth " + depth);
            }

            @Override
            public void onMatchContent(final long frameId, final byte[] content) {
                told.add("content of " + frameId + ": " + new String(content, StandardCharsets.UTF_8));
            }

            @Override
            public void onGroups(final long frameId,
                                 final String templateId,
                                 final int matchIndex,
                                 final String[] names,
                                 final int[] contentOffsets,
                                 final int[] contentLengths) {
                told.add("groups of " + frameId + ", match " + matchIndex + ": " + Arrays.toString(names) + " at "
                         + Arrays.toString(contentOffsets) + " of " + Arrays.toString(contentLengths));
            }
        };
    }

    private static TypedValue slice(final int from, final int to) {
        return new ByteSource.Slicing(INPUT).slice(from, to, Encoding.UTF_8);
    }
}
