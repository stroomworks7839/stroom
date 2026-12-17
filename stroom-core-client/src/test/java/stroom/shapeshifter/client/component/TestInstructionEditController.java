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

import stroom.shapeshifter.config.OnNoMatch;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.RefExpression;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/// Which calls the call's form can show: one giving a format an encoding is edited as its wire
/// form, which keeps it (design 51 M16, M24). A dispatch copying through has a tick box on the
/// apply form, and a copy of the record or a label of it a field (design 52 G1e).
class TestInstructionEditController {

    @Test
    void aCallGivingAnEncodingIsBeyondTheFormAndOptionsAreNot() {
        // Design 51 step 3e: a reader's options have the format's form on the call card
        assertThat(InstructionEditController.beyondTheCallForm(
                new OutputNode.Call("json", List.of(), Map.of("schema", "s"), null, "event"))).isFalse();
        assertThat(InstructionEditController.beyondTheCallForm(
                new OutputNode.Call("json", List.of(), Map.of(), "utf-16", "event"))).isTrue();
    }

    @Test
    void theFormSaysItCannotShowSuchACall() {
        // The review of 3a: the census and any other caller ask spellable, so it must say so too
        assertThat(InstructionEditController.spellable(
                new OutputNode.Call("json", List.of(), Map.of(), "utf-16", "event"))).isFalse();
        assertThat(InstructionEditController.spellable(
                new OutputNode.Call("current-user", List.of(), "user"))).isTrue();
    }

    @Test
    void aCallOfAFunctionAndAnythingElseIsNot() {
        assertThat(InstructionEditController.beyondTheCallForm(
                new OutputNode.Call("current-user", List.of(), "user"))).isFalse();
        assertThat(InstructionEditController.beyondTheCallForm(new OutputNode.Text("x"))).isFalse();
        assertThat(InstructionEditController.beyondTheCallForm(null)).isFalse();
    }

    @Test
    void aDispatchCopyingThroughHasItsForm() {
        final RefExpression select = RefExpression.group(0);
        for (final OnNoMatch onNoMatch : OnNoMatch.values()) {
            assertThat(InstructionEditController.spellable(new OutputNode.ApplyTemplates(
                    new OutputNode.ApplyDirective(select, "m", List.of(), OutputNode.ApplyDirective.DEFAULT_MAX_DEPTH,
                            false, null, onNoMatch)))).as(onNoMatch.name()).isTrue();
        }
    }

    @Test
    void aCopyOfTheRecordOrALabelHasItsFormAndAnythingElseIsItsWireForm() {
        // The compile refuses anything else; the wire form keeps it for the compile to say so
        assertThat(InstructionEditController.spellable(new OutputNode.Copy(RefExpression.group(0)))).isTrue();
        assertThat(InstructionEditController.spellable(new OutputNode.Copy(new RefExpression(List.of(
                RefExpression.RefPart.Capture.label("@id")))))).isTrue();
        assertThat(InstructionEditController.spellable(new OutputNode.Copy(RefExpression.group(1)))).isFalse();
        assertThat(InstructionEditController.spellable(new OutputNode.Copy(new RefExpression(List.of(
                new RefExpression.RefPart.Capture("read", 0, null)))))).isFalse();
        assertThat(InstructionEditController.spellable(new OutputNode.Copy(RefExpression.text("x")))).isFalse();
        assertThat(InstructionEditController.spellable(new OutputNode.Copy(new RefExpression(List.of()))))
                .isFalse();
    }
}
