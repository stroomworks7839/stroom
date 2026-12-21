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

package stroom.shapeshifter.client.component;

import stroom.shapeshifter.config.Instruction;
import stroom.shapeshifter.config.OnNoMatch;
import stroom.shapeshifter.config.RefExpression;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/// Which reads the read's form can show: one naming an encoding is edited as its wire form, which
/// keeps it (design 51 M16, M24). A dispatch copying through has a tick box on the
/// apply form, and a copy of the record or a label of it a field (design 52 G1e).
class TestInstructionEditController {

    @Test
    void aReadNamingAnEncodingIsBeyondTheFormAndOptionsAreNot() {
        // Design 51 step 3e: a read's options have the format's form on the read card
        assertThat(InstructionEditController.beyondTheReadForm(
                new Instruction.Read("json", List.of(), Map.of("schema", "s"), null, "event"))).isFalse();
        assertThat(InstructionEditController.beyondTheReadForm(
                new Instruction.Read("json", List.of(), Map.of(), "utf-16", "event"))).isTrue();
    }

    @Test
    void theFormSaysItCannotShowSuchARead() {
        // The review of 3a: the census and any other caller ask spellable, so it must say so too
        assertThat(InstructionEditController.spellable(
                new Instruction.Read("json", List.of(), Map.of(), "utf-16", "event"))).isFalse();
        assertThat(InstructionEditController.spellable(
                new Instruction.Read("json", List.of(RefExpression.group(0)), "event"))).isTrue();
        assertThat(InstructionEditController.spellable(
                new Instruction.Call("current-user", List.of(), "user"))).isTrue();
    }

    @Test
    void aCallOfAFunctionAndAnythingElseIsNot() {
        assertThat(InstructionEditController.beyondTheReadForm(
                new Instruction.Call("current-user", List.of(), "user"))).isFalse();
        assertThat(InstructionEditController.beyondTheReadForm(new Instruction.Text("x"))).isFalse();
        assertThat(InstructionEditController.beyondTheReadForm(null)).isFalse();
    }

    @Test
    void aDispatchCopyingThroughHasItsForm() {
        final RefExpression select = RefExpression.group(0);
        for (final OnNoMatch onNoMatch : OnNoMatch.values()) {
            assertThat(InstructionEditController.spellable(new Instruction.ApplyTemplates(
                    new Instruction.ApplyDirective(select, "m", List.of(), Instruction.ApplyDirective.DEFAULT_MAX_DEPTH,
                            false, null, onNoMatch)))).as(onNoMatch.name()).isTrue();
        }
    }

    @Test
    void aCopyOfTheRecordOrALabelHasItsFormAndAnythingElseIsItsWireForm() {
        // The compile refuses anything else; the wire form keeps it for the compile to say so
        assertThat(InstructionEditController.spellable(new Instruction.Copy(RefExpression.group(0)))).isTrue();
        assertThat(InstructionEditController.spellable(new Instruction.Copy(new RefExpression(List.of(
                RefExpression.RefPart.Capture.label("@id")))))).isTrue();
        assertThat(InstructionEditController.spellable(new Instruction.Copy(RefExpression.group(1)))).isFalse();
        assertThat(InstructionEditController.spellable(new Instruction.Copy(new RefExpression(List.of(
                new RefExpression.RefPart.Capture("read", 0, null)))))).isFalse();
        assertThat(InstructionEditController.spellable(new Instruction.Copy(RefExpression.text("x")))).isFalse();
        assertThat(InstructionEditController.spellable(new Instruction.Copy(new RefExpression(List.of()))))
                .isFalse();
    }
}
