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

package stroom.shapeshifter.client.model;

import stroom.shapeshifter.shared.ShapeshifterMessage;
import stroom.shapeshifter.shared.ShapeshifterTrace;
import stroom.shapeshifter.shared.ShapeshifterTrace.Frame;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// What the sample page makes of a trial's trace (design 42 §9c, F3): which matches it counts,
/// where it marks them, what its bar says and what it says went wrong.
class TestSampleTrial {

    private static final int NOT_A_SLICE = ShapeshifterTrace.NOT_A_SLICE;

    @Test
    void aMatchThatIsASliceIsPlacedByItsContent() {
        final Frame pair = frame(1, 0, 0, 11, 0, 11);

        assertThat(SampleTrial.place(pair)).isEqualTo(new SampleTrial.Place(0, 11, true));
    }

    @Test
    void aRecordAReaderFoundIsPlacedWhereItLiesInTheInput() {
        // Its content is the reader's image of it, so no slice of the sample; at the root the
        // input is the sample, and the input's span is where the record lies
        final Frame record = frame(1, 0, 12, 28, NOT_A_SLICE, 0);

        assertThat(SampleTrial.place(record)).isEqualTo(new SampleTrial.Place(12, 28, false));
    }

    @Test
    void aMatchWithNoPlaceIsCountedAndNotMarked() {
        // An `any` level: the first match placed by where it lies, the rest unlocatable once the
        // first is cut out. All three matched, so all three are counted.
        final List<Frame> frames = List.of(
                frame(1, 0, 0, 5, NOT_A_SLICE, 5),
                frame(2, 0, -1, 0, NOT_A_SLICE, 5),
                frame(3, 0, -1, 0, NOT_A_SLICE, 5),
                frame(4, 1, 0, 2, 0, 2));

        assertThat(SampleTrial.matches(frames)).as("the top-level frames, every one").isEqualTo(3);
        assertThat(SampleTrial.place(frames.get(0))).isEqualTo(new SampleTrial.Place(0, 5, false));
        assertThat(SampleTrial.place(frames.get(1))).isNull();
    }

    @Test
    void theBarSaysHowManyMatchedAndWhereItWasTried() {
        assertThat(SampleTrial.summary(2, 3, null)).isEqualTo("2 matches · tried at 3 places");
        assertThat(SampleTrial.summary(1, 1, null)).isEqualTo("1 match · tried at 1 place");
        assertThat(SampleTrial.summary(0, 2, null)).isEqualTo("No matches · tried at 2 places");
        assertThat(SampleTrial.summary(0, 2, "got to item 2")).isEqualTo("No matches · got to item 2");
    }

    @Test
    void aFailureIsTheFirstErrorAndTheWarningsWithIt() {
        // A sample cut short is read as JSON that ends early: the warning that it was cut says
        // why the reader failed there
        final String cut = "The sample is the first 20000 bytes of the record, which holds more";
        final List<ShapeshifterMessage> messages = List.of(
                new ShapeshifterMessage("WARNING", cut),
                new ShapeshifterMessage("FATAL", "the JSON cannot be read at byte 20000"),
                new ShapeshifterMessage("ERROR", "a second"));

        assertThat(SampleTrial.failure(messages)).isEqualTo("the JSON cannot be read at byte 20000\n" + cut);
    }

    @Test
    void aFailureEndingInAFullStopIsNotGivenAnother() {
        final List<ShapeshifterMessage> messages = List.of(
                new ShapeshifterMessage("ERROR", "The record could not be read."),
                new ShapeshifterMessage("WARNING", "The sample was cut short."));

        assertThat(SampleTrial.failure(messages))
                .isEqualTo("The record could not be read.\nThe sample was cut short.");
    }

    @Test
    void thereIsNoFailureWithoutAnError() {
        assertThat(SampleTrial.failure(List.of(new ShapeshifterMessage("WARNING", "only a warning")))).isNull();
        assertThat(SampleTrial.failure(List.of())).isNull();
        assertThat(SampleTrial.failure(null)).as("a trace that carries no messages").isNull();
    }

    private static Frame frame(final long id, final long parentId, final long inputOffset, final int inputLength,
                               final int contentOffset, final int contentLength) {
        return new Frame(id, parentId, "t", "t", (int) id, 0, inputOffset, inputLength, contentOffset, contentLength,
                null);
    }

    @Test
    void aPathOrValueMatchIsHandedValuesAndTheOthersHaveNoPattern() {
        assertThat(SampleTrial.nothingToTry(Templates.blank(MatchKind.PATH)))
                .isEqualTo("A path match is handed the records of a reader's events dispatched, or values, never"
                           + " text: there is nothing in a sample to try it on.");
        assertThat(SampleTrial.nothingToTry(Templates.blank(MatchKind.VALUE)))
                .isEqualTo("A value match is handed a plain value dispatched, never the sample: there is nothing in"
                           + " it to try the match on.");
        assertThat(SampleTrial.nothingToTry(Templates.blank(MatchKind.SOURCE)))
                .isEqualTo("A source match has no pattern to try against a sample.");
    }

    @Test
    void aSampleTriesThePatternsAndADelimiter() {
        for (final MatchKind kind : new MatchKind[]{MatchKind.REGEX, MatchKind.TREE, MatchKind.PARTS,
                MatchKind.DELIMITER}) {
            assertThat(SampleTrial.tries(Templates.blank(kind))).as(kind.name()).isTrue();
        }
        for (final MatchKind kind : new MatchKind[]{MatchKind.PATH, MatchKind.VALUE, MatchKind.SOURCE,
                MatchKind.ALL, MatchKind.NAMED}) {
            assertThat(SampleTrial.tries(Templates.blank(kind))).as(kind.name()).isFalse();
        }
    }

    @Test
    void aReadsTrialSaysHowManyRecordsItFound() {
        assertThat(SampleTrial.records(0)).isEqualTo("No records");
        assertThat(SampleTrial.records(1)).isEqualTo("1 record");
        assertThat(SampleTrial.records(3)).isEqualTo("3 records");
    }
}
