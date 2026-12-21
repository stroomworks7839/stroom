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
class TestOutputNode {

    private static final OutputNode.Text FIRST = new OutputNode.Text("first");
    private static final OutputNode.CallTemplate DEEP = new OutputNode.CallTemplate("deep", List.of());
    private static final OutputNode.Element INNER = new OutputNode.Element("inner", null, false, List.of(DEEP));
    private static final OutputNode.Element OUTER =
            new OutputNode.Element("outer", null, false, List.of(INNER, new OutputNode.Text("after")));
    private static final OutputNode.Text LAST = new OutputNode.Text("last");
    private static final List<OutputNode> BODY = List.of(FIRST, OUTER, LAST);

    @Test
    void walkVisitsEachInstructionBeforeWhatItHoldsInWrittenOrder() {
        final List<OutputNode> visited = new ArrayList<>();

        OutputNode.walk(BODY, visited::add);

        assertThat(visited).containsExactly(FIRST, OUTER, INNER, DEEP, OUTER.body().get(1), LAST);
    }

    @Test
    void walkOfAnEmptyBodyVisitsNothing() {
        final List<OutputNode> visited = new ArrayList<>();

        OutputNode.walk(List.of(), visited::add);

        assertThat(visited).isEmpty();
    }

    @Test
    void anyMatchFindsAnInstructionAtAnyDepth() {
        assertThat(OutputNode.anyMatch(BODY, node -> node instanceof OutputNode.CallTemplate)).isTrue();
        assertThat(OutputNode.anyMatch(BODY, node -> node instanceof OutputNode.Copy)).isFalse();
        assertThat(OutputNode.anyMatch(List.of(), node -> true)).isFalse();
    }

    @Test
    void anyMatchStopsAtTheFirstThatPasses() {
        final List<OutputNode> asked = new ArrayList<>();

        final boolean found = OutputNode.anyMatch(BODY, node -> {
            asked.add(node);
            return node == INNER;
        });

        assertThat(found).isTrue();
        assertThat(asked).containsExactly(FIRST, OUTER, INNER);
    }
}
