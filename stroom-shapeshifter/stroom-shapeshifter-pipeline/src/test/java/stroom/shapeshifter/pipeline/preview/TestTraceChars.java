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

package stroom.shapeshifter.pipeline.preview;

import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.TraceRecorder;
import stroom.shapeshifter.shared.ShapeshifterTrace;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

// The trace's text as the client is shown it (design 46 §6.5)
class TestTraceChars {

    @Test
    void outputThatIsNoTextIsShownAByteToACharacter() {
        // Output that is not UTF-8 shown as UTF-8 would be replacement characters, one for every
        // bad byte, while its offsets counted a continuation byte as no character at all
        final byte[] output = {'<', 'a', '>', (byte) 0x80, (byte) 0x80};
        final TraceChars chars = new TraceChars(new TraceRecorder(), new byte[0], ShownText.UTF_8, output);

        assertThat(chars.output()).isEqualTo("<a>\u0080\u0080");
    }

    @Test
    void outputThatIsTextIsShownAsUtf8() {
        final byte[] output = "<a>é</a>".getBytes(StandardCharsets.UTF_8);
        final TraceChars chars = new TraceChars(new TraceRecorder(), new byte[0], ShownText.UTF_8, output);

        assertThat(chars.output()).isEqualTo("<a>é</a>");
    }

    @Test
    void aFramePastTheInputShownIsNotPlaced() {
        // A binary record is run whole and shown in part: a match past the part has no character
        // to be marked at, where clamped it would be marked at the last one shown
        final TraceRecorder recorder = new TraceRecorder();
        recorder.onMatch(1, Instrument.ROOT_FRAME, "t", "t", 1, 2, Instrument.NOT_A_SLICE, 0, 1, 0);
        recorder.onMatch(2, Instrument.ROOT_FRAME, "t", "t", 40, 2, Instrument.NOT_A_SLICE, 0, 2, 0);
        final byte[] shown = "abcd".getBytes(StandardCharsets.UTF_8);

        final TraceChars chars = new TraceChars(recorder, shown, ShownText.UTF_8, new byte[0]);

        assertThat(chars.frames()).extracting(ShapeshifterTrace.Frame::getInputOffset,
                ShapeshifterTrace.Frame::getInputLength).containsExactly(tuple(1L, 2), tuple(-1L, 0));
    }

    @Test
    void theInputIsShownAsItsProjectSays() {
        final byte[] input = "ab".getBytes(StandardCharsets.UTF_16LE);
        final TraceChars chars = new TraceChars(new TraceRecorder(), input, ShownText.input(input, "utf-16le"),
                new byte[0]);

        assertThat(chars.input()).isEqualTo("ab");
    }
}
