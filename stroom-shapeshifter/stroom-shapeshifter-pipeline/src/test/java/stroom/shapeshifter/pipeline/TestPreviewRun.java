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

import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.OutputSink;
import stroom.shapeshifter.engine.TraceRecorder;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// The output of a preview run kept to a bound (design 50 5c)
class TestPreviewRun {

    @Test
    void anOutputCutShortEndsWhereACharacterDoes() {
        // "aé" is 61 C3 A9: kept to two bytes, the é is left out whole rather than half kept
        final PreviewRun.KeptOutput out = new PreviewRun.KeptOutput(2);

        out.write('a');
        out.write(new byte[]{(byte) 0xC3, (byte) 0xA9, 'b'}, 0, 3);

        assertThat(out.kept()).containsExactly('a');
        assertThat(out.written()).isEqualTo(4);
    }

    @Test
    void theSpansOfAnOutputCutShorterThanItsBoundAreLetGoOfPastTheCut() {
        // Kept to three bytes, "ab" and half an é, and cut to "ab": the span of all three goes
        final TraceRecorder recorder = TraceRecorder.upTo(Long.MAX_VALUE, 3);
        recorder.onMatch(1, Instrument.ROOT_FRAME, "t", "t", 0, 1, 0, 1, 1, 0);
        recorder.onOutput(1, "t", 1, 0, 2, OutputSink.Unit.BYTES);
        recorder.onOutput(1, "t", 1, 0, 3, OutputSink.Unit.BYTES);
        final PreviewRun.KeptOutput out = new PreviewRun.KeptOutput(3);
        out.write(new byte[]{'a', 'b', (byte) 0xC3, (byte) 0xA9}, 0, 4);

        assertThat(PreviewRun.kept(out, recorder)).containsExactly('a', 'b');
        assertThat(recorder.outputs()).extracting(TraceRecorder.OutputSpan::length).containsExactly(2L);
    }

    @Test
    void anOutputWithinTheBoundIsKeptWhole() {
        final PreviewRun.KeptOutput out = new PreviewRun.KeptOutput(3);

        out.write(new byte[]{'a', (byte) 0xC3, (byte) 0xA9}, 0, 3);

        assertThat(out.kept()).containsExactly('a', (byte) 0xC3, (byte) 0xA9);
        assertThat(out.written()).isEqualTo(3);
    }
}
