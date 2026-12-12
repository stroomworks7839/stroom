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

import stroom.shapeshifter.client.model.ProjectText;
import stroom.shapeshifter.client.model.Templates;
import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.MatchExpression;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The type a value form offers (design 51 M19): each as the configuration spells it, and as the
/// match's chip says it.
class TestValueMatchController {

    @Test
    void eachTypeIsOfferedAsTheConfigurationSpellsIt() {
        for (final Cast type : Cast.values()) {
            final MatchExpression match = new MatchExpression.Value(type);
            assertThat(ProjectText.printMatch(match)).as("%s written", type)
                    .contains("\"" + ValueMatchController.typeText(type) + "\"");
            assertThat(ProjectText.parseMatch(ProjectText.printMatch(match))).isEqualTo(match);
            assertThat(Templates.describe(match)).isEqualTo("a value of type " + ValueMatchController.typeText(type));
        }
    }

    @Test
    void anyPlainValueIsTheMatchWithNoType() {
        assertThat(Templates.describe(new MatchExpression.Value(null))).isEqualTo("any plain value");
        assertThat(ProjectText.printMatch(new MatchExpression.Value(null))).doesNotContain("type");
    }
}
