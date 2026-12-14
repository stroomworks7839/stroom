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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// What a match and a template with none may be (design 51 §6.1, M11), checked when they are made.
class TestMatchExpression {

    @Test
    void aPathWithNoRouteIsTheValueDispatched() {
        assertThat(new MatchExpression.Path(null).route()).isEqualTo(Route.ROOT);
    }

    @Test
    void aTemplateWithNoMatchIsNamedAndHasNoConditions() {
        final Conditions conditions = new Conditions(List.of(), new Condition.Compare(Condition.Compare.Op.EQ,
                new Condition.Operand(RefExpression.group(1), null, null),
                new Condition.Operand(null, new Condition.Literal.Text("a"), null)));

        assertThat(new Template("00000000-0000-0000-0000-000000000001", "called", null, false, null, null, null,
                null, null, null, null, null, null, false).named()).isTrue();
        assertThatThrownBy(() -> new Template("00000000-0000-0000-0000-000000000001", "called", null, false, null,
                null, null, null, conditions, null, null, null, null, false))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'called' has conditions, but no match for them to test: it is called by name"
                            + " (design 51 §6.3)");
    }
}
