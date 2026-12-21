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

package stroom.shapeshifter.config;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// The body walk every stateless question of a body asks through: each instruction before what it
/// holds, in written order, at any depth.
class TestInstruction {

    private static final Instruction.Text FIRST = new Instruction.Text("first");
    private static final Instruction.CallTemplate DEEP = new Instruction.CallTemplate("deep", List.of());
    private static final Instruction.Element INNER = new Instruction.Element("inner", null, false, List.of(DEEP));
    private static final Instruction.Element OUTER =
            new Instruction.Element("outer", null, false, List.of(INNER, new Instruction.Text("after")));
    private static final Instruction.Text LAST = new Instruction.Text("last");
    private static final List<Instruction> BODY = List.of(FIRST, OUTER, LAST);

    @Test
    void walkVisitsEachInstructionBeforeWhatItHoldsInWrittenOrder() {
        final List<Instruction> visited = new ArrayList<>();

        Instruction.walk(BODY, visited::add);

        assertThat(visited).containsExactly(FIRST, OUTER, INNER, DEEP, OUTER.body().get(1), LAST);
    }

    @Test
    void walkOfAnEmptyBodyVisitsNothing() {
        final List<Instruction> visited = new ArrayList<>();

        Instruction.walk(List.of(), visited::add);

        assertThat(visited).isEmpty();
    }

    @Test
    void anyMatchFindsAnInstructionAtAnyDepth() {
        assertThat(Instruction.anyMatch(BODY, node -> node instanceof Instruction.CallTemplate)).isTrue();
        assertThat(Instruction.anyMatch(BODY, node -> node instanceof Instruction.Copy)).isFalse();
        assertThat(Instruction.anyMatch(List.of(), node -> true)).isFalse();
    }

    @Test
    void anyMatchStopsAtTheFirstThatPasses() {
        final List<Instruction> asked = new ArrayList<>();

        final boolean found = Instruction.anyMatch(BODY, node -> {
            asked.add(node);
            return node == INNER;
        });

        assertThat(found).isTrue();
        assertThat(asked).containsExactly(FIRST, OUTER, INNER);
    }
}
