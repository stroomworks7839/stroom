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

package stroom.shapeshifter.engine.report;

import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.output.OutputSink;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// A recorder of a run over more than is shown of it (design 50 5c): what lies in the input shown
/// and the output kept, to a cap, and a count of what was not kept.
class TestTraceRecorder {

    @Test
    void aRecorderUnboundedKeepsEverything() {
        final TraceRecorder recorder = new TraceRecorder();

        match(recorder, 1, Instrument.ROOT_FRAME, 1_000_000_000L);
        recorder.onOutput(1, "t", 1, 1_000_000_000L, 10, OutputSink.Unit.BYTES);

        assertThat(recorder.frames()).hasSize(1);
        assertThat(recorder.outputs()).hasSize(1);
    }

    @Test
    void aFrameIsKeptWhereItsInputStartsInWhatIsShownOrLiesNowhere() {
        final TraceRecorder recorder = new TraceRecorder(10, Long.MAX_VALUE, 100, 100);

        match(recorder, 1, Instrument.ROOT_FRAME, 9);
        match(recorder, 2, Instrument.ROOT_FRAME, 10);
        match(recorder, 3, Instrument.ROOT_FRAME, Instrument.UNLOCATABLE);

        assertThat(recorder.frames()).extracting(TraceRecorder.Frame::id).containsExactly(1L, 3L);
        assertThat(recorder.framesSeen()).isEqualTo(3);
    }

    @Test
    void aFrameNotKeptTakesWhatLiesWithinItWithIt() {
        final TraceRecorder recorder = new TraceRecorder(10, Long.MAX_VALUE, 100, 100);
        match(recorder, 1, Instrument.ROOT_FRAME, 20);

        // A child of it, though it lies nowhere, and all that is said of either
        match(recorder, 2, 1, Instrument.UNLOCATABLE);
        recorder.onCapture(1, "t", "c", TypedValue.of("v"), 1, 0, 1);
        recorder.onDeclared(1, "t", "p", TypedValue.of("v"), true);
        recorder.onGroups(1, "t", 1, new String[]{null}, new int[]{0}, new int[]{1});
        recorder.onMatchContent(2, new byte[]{1});
        recorder.stopTiming(1, "t", recorder.startTiming(), true, 20, 0);
        recorder.onInstruction(1, 0, 0, 1, OutputSink.Unit.BYTES);
        recorder.onOutput(1, "t", 1, 0, 1, OutputSink.Unit.BYTES);

        assertThat(recorder.frames()).isEmpty();
        assertThat(recorder.captures()).isEmpty();
        assertThat(recorder.declared()).isEmpty();
        assertThat(recorder.groups()).isEmpty();
        assertThat(recorder.contents()).isEmpty();
        assertThat(recorder.attempts()).isEmpty();
        assertThat(recorder.instructions()).isEmpty();
        assertThat(recorder.outputs()).isEmpty();
        // Its attempts are still timed
        assertThat(recorder.attemptsSeen()).isEqualTo(1);
        assertThat(recorder.framesSeen()).isEqualTo(2);
    }

    @Test
    void whatIsSaidOfAFrameKeptIsKept() {
        final TraceRecorder recorder = new TraceRecorder(10, Long.MAX_VALUE, 100, 100);
        match(recorder, 1, Instrument.ROOT_FRAME, 0);

        recorder.onCapture(1, "t", "c", TypedValue.of("v"), 1, 0, 1);
        recorder.onDeclared(1, "t", "p", TypedValue.of("v"), true);
        recorder.onDeclared(Instrument.ROOT_FRAME, "s", "d", null, false);
        recorder.onGroups(1, "t", 1, new String[]{null}, new int[]{0}, new int[]{1});
        recorder.onMatchContent(1, new byte[]{1});
        recorder.stopTiming(1, "t", recorder.startTiming(), true, 0, 0);

        assertThat(recorder.captures()).hasSize(1);
        // A declaration unset has no value and no type; the document's are always kept
        assertThat(recorder.declared())
                .extracting(TraceRecorder.Declared::frameId, TraceRecorder.Declared::name,
                        TraceRecorder.Declared::value, TraceRecorder.Declared::type,
                        TraceRecorder.Declared::parameter)
                .containsExactly(tuple(1L, "p", "v", "string", true),
                        tuple(Instrument.ROOT_FRAME, "d", null, null, false));
        assertThat(recorder.groups()).hasSize(1);
        assertThat(recorder.contents()).containsKey(1L);
        assertThat(recorder.attempts()).hasSize(1);
    }

    /// The attempts kept stop at 20,000, the rest still counted.
    @Test
    void noMoreAttemptsAreKeptThanTheCap() {
        final TraceRecorder recorder = new TraceRecorder(10, Long.MAX_VALUE, 100, 100);
        for (int i = 0; i <= TraceRecorder.ATTEMPT_CAP; i++) {
            recorder.stopTiming(Instrument.ROOT_FRAME, "t", recorder.startTiming(), false, 0, 0);
        }

        assertThat(TraceRecorder.ATTEMPT_CAP).isEqualTo(20_000);
        assertThat(recorder.attempts()).hasSize(TraceRecorder.ATTEMPT_CAP);
        assertThat(recorder.attemptsSeen()).isEqualTo(TraceRecorder.ATTEMPT_CAP + 1);
    }

    @Test
    void anAttemptIsKeptWhereItIsTriedInWhatIsShownOrLiesNowhere() {
        final TraceRecorder recorder = new TraceRecorder(10, Long.MAX_VALUE, 100, 100);

        // The document's own, which is always kept, tried in the input shown, past it and nowhere
        recorder.stopTiming(Instrument.ROOT_FRAME, "t", recorder.startTiming(), false, 9, 9);
        recorder.stopTiming(Instrument.ROOT_FRAME, "t", recorder.startTiming(), false, 10, 10);
        recorder.stopTiming(Instrument.ROOT_FRAME, "t", recorder.startTiming(), false, Instrument.UNLOCATABLE, 0);

        assertThat(recorder.attempts()).extracting(TraceRecorder.Attempt::inputOffset)
                .containsExactly(9L, Instrument.UNLOCATABLE);
        assertThat(recorder.attemptsSeen()).isEqualTo(3);
    }

    @Test
    void noMoreFramesAreKeptThanTheCap() {
        final TraceRecorder recorder = new TraceRecorder(Long.MAX_VALUE, Long.MAX_VALUE, 2, 100);

        for (long id = 1; id <= 3; id++) {
            match(recorder, id, Instrument.ROOT_FRAME, id);
        }

        assertThat(recorder.frames()).extracting(TraceRecorder.Frame::id).containsExactly(1L, 2L);
        assertThat(recorder.framesSeen()).isEqualTo(3);
    }

    @Test
    void outputIsKeptWhereItEndsInWhatIsKeptAndEventsAlways() {
        final TraceRecorder recorder = new TraceRecorder(Long.MAX_VALUE, 10, 100, 100);
        match(recorder, 1, Instrument.ROOT_FRAME, 0);

        recorder.onOutput(1, "t", 1, 0, 10, OutputSink.Unit.BYTES);
        recorder.onOutput(1, "t", 1, 5, 6, OutputSink.Unit.BYTES);
        recorder.onOutput(1, "t", 1, 50, 6, OutputSink.Unit.EVENTS);
        recorder.onInstruction(1, 0, 0, 10, OutputSink.Unit.BYTES);
        recorder.onInstruction(1, 1, 10, 1, OutputSink.Unit.BYTES);

        assertThat(recorder.outputs()).extracting(TraceRecorder.OutputSpan::offset).containsExactly(0L, 50L);
        assertThat(recorder.instructions()).extracting(TraceRecorder.Instruction::index).containsExactly(0);
    }

    @Test
    void outputCutShorterThanItsBoundLetsGoOfTheSpansPastTheCut() {
        final TraceRecorder recorder = new TraceRecorder(Long.MAX_VALUE, 10, 100, 100);
        match(recorder, 1, Instrument.ROOT_FRAME, 0);
        recorder.onOutput(1, "t", 1, 0, 8, OutputSink.Unit.BYTES);
        recorder.onOutput(1, "t", 1, 8, 2, OutputSink.Unit.BYTES);
        recorder.onOutput(1, "t", 1, 50, 6, OutputSink.Unit.EVENTS);
        recorder.onInstruction(1, 0, 0, 8, OutputSink.Unit.BYTES);
        recorder.onInstruction(1, 1, 8, 2, OutputSink.Unit.BYTES);

        // Kept to 10 bytes, and cut to 8 where a character ends
        recorder.outputCutAt(8);

        assertThat(recorder.outputs()).extracting(TraceRecorder.OutputSpan::offset).containsExactly(0L, 50L);
        assertThat(recorder.instructions()).extracting(TraceRecorder.Instruction::index).containsExactly(0);
    }

    @Test
    void messagesAreKeptToTheCapAndThoseOfAFrameNotKeptAreTheDocuments() {
        final TraceRecorder recorder = new TraceRecorder(10, Long.MAX_VALUE, 100, 2);
        match(recorder, 1, Instrument.ROOT_FRAME, 0);
        match(recorder, 2, Instrument.ROOT_FRAME, 20);

        recorder.onMessage(1, new Message(Severity.WARNING, "kept"), Instrument.UNLOCATABLE);
        recorder.onMessage(2, new Message(Severity.WARNING, "unkept"), Instrument.UNLOCATABLE);
        recorder.onMessage(1, new Message(Severity.WARNING, "past the cap"), Instrument.UNLOCATABLE);

        assertThat(recorder.said()).extracting(TraceRecorder.Said::frameId, said -> said.message().text())
                .containsExactly(tuple(1L, "kept"),
                        tuple(Instrument.ROOT_FRAME, "unkept"));
        assertThat(recorder.saidSeen()).isEqualTo(3);
    }

    @Test
    void upToBoundsByTheCaps() {
        final TraceRecorder recorder = TraceRecorder.upTo(10, 10);
        for (long id = 1; id <= TraceRecorder.FRAME_CAP + 1; id++) {
            match(recorder, id, Instrument.ROOT_FRAME, Instrument.UNLOCATABLE);
        }
        for (int i = 0; i <= TraceRecorder.SAID_CAP; i++) {
            recorder.onMessage(Instrument.ROOT_FRAME, new Message(Severity.INFO, "m"), Instrument.UNLOCATABLE);
        }

        assertThat(recorder.frames()).hasSize(TraceRecorder.FRAME_CAP);
        assertThat(recorder.said()).hasSize(TraceRecorder.SAID_CAP);
    }

    private static void match(final TraceRecorder recorder, final long id, final long parent, final long inputOffset) {
        recorder.onMatch(id, parent, "t", "t", inputOffset, 1, 0, 1, 1, parent == Instrument.ROOT_FRAME ? 0 : 1);
    }
}
