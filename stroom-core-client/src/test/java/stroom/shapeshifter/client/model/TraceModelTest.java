/*
 * Copyright 2016 Crown Copyright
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
import stroom.shapeshifter.shared.ShapeshifterTrace.Attempt;
import stroom.shapeshifter.shared.ShapeshifterTrace.Capture;
import stroom.shapeshifter.shared.ShapeshifterTrace.Declared;
import stroom.shapeshifter.shared.ShapeshifterTrace.Frame;
import stroom.shapeshifter.shared.ShapeshifterTrace.Instruction;
import stroom.shapeshifter.shared.ShapeshifterTrace.OutputSpan;
import stroom.shapeshifter.shared.ShapeshifterTrace.Timing;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// The navigator's reading of a trace: the tree, the path, and each frame's content by slicing or by its own bytes.
class TraceModelTest {

    private static final String INPUT = "a=1\nb=22\n";

    /// Two rows over the input; a field inside the second; a frame from a variable under the first.
    private static TraceModel model() {
        final List<Frame> frames = List.of(
                new Frame(1, 0, "row", "row", 1, 1, 0, 4, 0, 4, null),
                new Frame(2, 0, "row", "row", 2, 1, 4, 5, 4, 5, null),
                new Frame(3, 2, "field", "field", 1, 2, 6, 2, 2, 2, null),
                new Frame(4, 1, "any", "any", 1, 2, 0, 0, ShapeshifterTrace.NOT_A_SLICE, 0, "own"));
        return new TraceModel(new ShapeshifterTrace(true, true, INPUT, "<a/><b/>", frames,
                List.of(new Capture(3, "n", "22", "integer", 0, 2)), List.of(),
                List.of(new OutputSpan(1, 0, 4, "CHARS"), new OutputSpan(2, 4, 4, "CHARS")),
                List.of(new Attempt(0, "row", true, 0, 0, 1), new Attempt(2, "field", false, 4, 0, 1)),
                List.of(new Instruction(2, 0, 4, 4, "CHARS")),
                2,
                List.of(new Timing("row", 3, 2, 10)),
                List.of(new ShapeshifterMessage("WARNING", "odd", 3), new ShapeshifterMessage("ERROR", "bad", 4),
                        new ShapeshifterMessage("INFO", "compiled", ShapeshifterMessage.NO_FRAME)),
                20));
    }

    @Test
    void theDocumentsChildrenAreTheMatchesAStepperStepsWithNothingSelected() {
        // What the crumb's stepper falls back to (design 44 §5c): the top-level matches, in the
        // order found, whatever template each is of - so a run with any match has a stepper.
        final TraceModel model = model();
        assertThat(model.children(TraceModel.ROOT)).extracting(Frame::getId).containsExactly(1L, 2L);
        assertThat(model.matches("row")).extracting(Frame::getId).containsExactly(1L, 2L);
        assertThat(model.matches("field")).extracting(Frame::getId).containsExactly(3L);
        assertThat(model.matches("nowhere")).as("a template that matched nothing").isEmpty();
        assertThat(model.frame(TraceModel.ROOT)).as("the document is no frame of its own").isNull();
    }

    @Test
    void theDocumentIsFrameZeroAndItsContentIsTheInput() {
        final TraceModel model = model();
        assertThat(model.has(TraceModel.ROOT)).isTrue();
        assertThat(model.frame(TraceModel.ROOT)).isNull();
        assertThat(model.content(TraceModel.ROOT)).isEqualTo(INPUT);
        assertThat(model.label(TraceModel.ROOT)).isEqualTo("document");
        assertThat(model.children(TraceModel.ROOT)).extracting(Frame::getId).containsExactly(1L, 2L);
    }

    @Test
    void theInputAndItsSlicesAreShownInTheInputsCharsetAndAFramesOwnInItsOwn() {
        // Design 46 §6.5: what the workbench sends back is encoded as it was shown
        final List<Frame> frames = List.of(
                new Frame(1, 0, "row", "row", 1, 1, 0, 4, 0, 4, null),
                new Frame(2, 1, "field", "field", 1, 2, 2, 2, 2, 2, null),
                new Frame(3, 1, "any", "any", 1, 2, 0, 0, ShapeshifterTrace.NOT_A_SLICE, 0, "own"),
                new Frame(4, 1, "raw", "raw", 1, 2, 0, 0, ShapeshifterTrace.NOT_A_SLICE, 0, "a\u0080",
                        "ISO-8859-1"),
                new Frame(5, 4, "in", "in", 1, 3, 0, 0, 1, 1, null));
        final TraceModel model = new TraceModel(new ShapeshifterTrace(true, true, "abcd", "", frames, List.of(),
                List.of(), List.of(), List.of(), List.of(), 0, List.of(), List.of(), 0, "ISO-8859-1"));

        assertThat(model.encodingOf(TraceModel.ROOT)).isEqualTo("ISO-8859-1");
        assertThat(model.encodingOf(1)).isEqualTo("ISO-8859-1");
        assertThat(model.encodingOf(2)).isEqualTo("ISO-8859-1");
        // Said, never null: a sample sent with none is written as the project declares (design 59
        // Q5), and own content that is not UTF-8 is shown a byte to a character (design 59 E14)
        assertThat(model.encodingOf(3)).isEqualTo("UTF-8");
        assertThat(model.encodingOf(4)).isEqualTo("ISO-8859-1");
        assertThat(model.encodingOf(5)).isEqualTo("ISO-8859-1");
        // A trace that says nothing is UTF-8
        assertThat(model().encodingOf(2)).isEqualTo("UTF-8");
    }

    /// The names a template brought into scope are kept by the frame it opened, the document's
    /// by the root; a trace that carries none has none anywhere (design 58 Q13).
    @Test
    void theNamesATemplateDeclaresAreKeptByFrame() {
        final List<Declared> declared = List.of(
                new Declared(TraceModel.ROOT, "total", null, null, false),
                new Declared(1, "label", "row", "string", true),
                new Declared(1, "seen", null, null, false));
        final ShapeshifterTrace trace = new ShapeshifterTrace(true, true, "ab", "", List.of(
                new Frame(1, 0, "row", "row", 1, 1, 0, 2, 0, 2, null)), List.of(), List.of(), List.of(),
                List.of(), List.of(), 0, List.of(), List.of(), 0).withDeclared(declared);

        final TraceModel model = new TraceModel(trace);

        assertThat(model.declared(TraceModel.ROOT)).extracting(Declared::getName).containsExactly("total");
        assertThat(model.declared(1)).extracting(Declared::getName, Declared::isParameter)
                .containsExactly(tuple("label", true), tuple("seen", false));
        assertThat(model.declared(2)).isEmpty();
        assertThat(model().declared(TraceModel.ROOT)).isEmpty();
    }

    @Test
    void contentSlicesTheParentAllTheWayUp() {
        final TraceModel model = model();
        assertThat(model.content(2)).isEqualTo("b=22\n");
        assertThat(model.content(3)).isEqualTo("22");
        assertThat(model.content(4)).isEqualTo("own");
    }

    @Test
    void pathRunsFromTheDocumentDown() {
        final TraceModel model = model();
        assertThat(model.path(3)).containsExactly(0L, 2L, 3L);
        assertThat(model.path(0)).containsExactly(0L);
        assertThat(model.parent(3)).isEqualTo(2);
        assertThat(model.label(3)).isEqualTo("field #1");
    }

    @Test
    void theIndexesAnswerByFrameAndByTemplate() {
        final TraceModel model = model();
        assertThat(model.matches("row")).hasSize(2);
        assertThat(model.captures(3)).extracting(Capture::getValue).containsExactly("22");
        assertThat(model.captures(1)).isEmpty();
        assertThat(model.output(2).getOffset()).isEqualTo(4);
        assertThat(model.attempts(2)).extracting(Attempt::isMatched).containsExactly(false);
        assertThat(model.timing("row").getMatched()).isEqualTo(2);
        assertThat(model.timing("field")).isNull();
        assertThat(model.has(9)).isFalse();
        assertThat(model.instructions(2)).extracting(Instruction::getIndex).containsExactly(0);
    }

    @Test
    void messagesRankTheirFrameAndEveryAncestorAndTheTemplate() {
        final TraceModel model = model();
        assertThat(model.messages(3)).hasSize(1);
        assertThat(model.messages(0)).isEmpty();
        assertThat(model.worstHere(3)).isEqualTo(2);
        assertThat(model.worstHere(2)).isEqualTo(0);
        assertThat(model.worstBelow(2)).isEqualTo(2);
        assertThat(model.worstBelow(1)).isEqualTo(3);
        assertThat(model.worstBelow(TraceModel.ROOT)).isEqualTo(3);
        assertThat(model.worstOfTemplate("row")).isEqualTo(0);
        assertThat(model.worstOfTemplate("field")).isEqualTo(2);
        assertThat(model.worstOfTemplate("any")).isEqualTo(3);
        assertThat(Mark.flagOf(model.worstBelow(1))).isEqualTo("error");
        assertThat(Mark.flagOf(1)).isNull();
    }

    @Test
    void sliceBeyondTheParentIsClampedNotThrown() {
        final TraceModel model = new TraceModel(new ShapeshifterTrace(true, true, "ab", "", List.of(
                new Frame(1, 0, "t", "t", 1, 1, 0, 2, 1, 50, null)),
                List.of(), List.of(), List.of(), List.of(), List.of(), 0, List.of(), List.of(), 0));
        assertThat(model.content(1)).isEqualTo("b");
    }
}
