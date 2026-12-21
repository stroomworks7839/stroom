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

    @Test
    void aFramesOwnContentThatIsNoTextIsCountedAsItIsShown() {
        // Design 59 E14: content a frame reported of its own was shown decoded as UTF-8, while
        // offsets into it counted a continuation byte as no character, so a group past a byte
        // that was not UTF-8 was marked short of where it was
        final TraceRecorder recorder = new TraceRecorder();
        recorder.onMatch(1, Instrument.ROOT_FRAME, "t", "t", 0, 5, Instrument.NOT_A_SLICE, 0, 1, 0);
        recorder.onMatchContent(1, new byte[]{'a', (byte) 0x80, (byte) 0x80, 'b', 'c'});
        recorder.onGroups(1, "t", 1, new String[]{null, null}, new int[]{0, 3}, new int[]{5, 2});
        // A slice of it, shown as what it is a slice of is
        recorder.onMatch(2, 1, "u", "u", 0, 5, 3, 2, 1, 1);

        final TraceChars chars = new TraceChars(recorder, new byte[5], ShownText.UTF_8, new byte[0]);

        final ShapeshifterTrace.Frame own = chars.frames().get(0);
        assertThat(own.getContent()).isEqualTo("a\u0080\u0080bc");
        assertThat(own.getContentEncoding()).as("so text taken from it is sent back as these bytes")
                .isEqualTo("ISO-8859-1");
        assertThat(own.getContentLength()).isEqualTo(5);
        assertThat(chars.groups()).filteredOn(group -> group.getIndex() == 1)
                .extracting(ShapeshifterTrace.Group::getContentOffset, ShapeshifterTrace.Group::getContentLength)
                .containsExactly(tuple(3, 2));
        assertThat(chars.frames().get(1)).extracting(ShapeshifterTrace.Frame::getContentOffset,
                ShapeshifterTrace.Frame::getContentLength).containsExactly(3, 2);
    }

    @Test
    void aFramesOwnContentThatIsUtf8IsShownAsUtf8() {
        final TraceRecorder recorder = new TraceRecorder();
        recorder.onMatch(1, Instrument.ROOT_FRAME, "t", "t", 0, 3, Instrument.NOT_A_SLICE, 0, 1, 0);
        recorder.onMatchContent(1, "éb".getBytes(StandardCharsets.UTF_8));
        recorder.onGroups(1, "t", 1, new String[]{null, null}, new int[]{0, 2}, new int[]{3, 1});

        final TraceChars chars = new TraceChars(recorder, new byte[3], ShownText.UTF_8, new byte[0]);

        assertThat(chars.frames().get(0).getContent()).isEqualTo("éb");
        assertThat(chars.frames().get(0).getContentEncoding()).isEqualTo("UTF-8");
        assertThat(chars.groups()).filteredOn(group -> group.getIndex() == 1)
                .extracting(ShapeshifterTrace.Group::getContentOffset, ShapeshifterTrace.Group::getContentLength)
                .containsExactly(tuple(1, 1));
    }
}
