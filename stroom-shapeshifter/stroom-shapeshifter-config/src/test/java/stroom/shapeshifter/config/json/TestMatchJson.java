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

package stroom.shapeshifter.config.json;

import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.Condition;
import stroom.shapeshifter.config.Conditions;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Route;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The `path` and `value` matches' spellings (design 51 §6.1, M19), each a bare name where it says
/// nothing more; and the `conditions` written beside a match (design 51 §6.3).
class TestMatchJson {

    /// Conditions whose let takes the first two characters of group 1, and whose test asks they are `ke`.
    private static final String CONDITIONS = "{\"let\":[{\"substring\":{\"select\":[{\"parts\":[{\"capture\":"
                                        + "{\"group\":1}}]}],\"start\":1,\"length\":2,\"name\":\"p\"}}],"
                                        + "\"test\":{\"eq\":{\"left\":{\"ref\":{\"parts\":[{\"capture\":"
                                        + "{\"var_id\":\"p\"}}]}},\"right\":{\"value\":\"ke\"}}}}";

    private static MatchExpression read(final String json) {
        return MatchJson.readMatch(JsonText.parse(json));
    }

    private static String write(final MatchExpression match) {
        return JsonText.print(MatchJson.writeMatch(match));
    }

    @Test
    void aPathIsItsRouteOrTheBareNameForTheValueDispatched() {
        assertThat(read("\"path\"")).isEqualTo(new MatchExpression.Path(Route.ROOT));
        assertThat(read("{\"path\": {}}")).isEqualTo(new MatchExpression.Path(Route.ROOT));
        assertThat(write(new MatchExpression.Path(null))).isEqualTo("\"path\"");
        final MatchExpression match = read("{\"path\": \"orders[*].items[*]\"}");
        assertThat(match).isEqualTo(new MatchExpression.Path(Route.parse("orders[*].items[*]")));
        assertThat(write(match)).isEqualTo("{\"path\":\"orders[*].items[*]\"}");
        assertThat(read(write(match))).isEqualTo(match);
        assertThatThrownBy(() -> read("{\"path\": {\"fields\": [\"a\"]}}"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown field 'fields' in path");
        assertThatThrownBy(() -> read("{\"path\": \"$.a\"}"))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("a route has no '$'");
    }

    @Test
    void aValueIsAnyPlainValueOrOneType() {
        assertThat(read("\"value\"")).isEqualTo(new MatchExpression.Value(null));
        assertThat(write(new MatchExpression.Value(null))).isEqualTo("\"value\"");
        final MatchExpression match = read("{\"value\": {\"type\": \"integer\"}}");
        assertThat(match).isEqualTo(new MatchExpression.Value(Cast.INTEGER));
        assertThat(write(match)).isEqualTo("{\"value\":{\"type\":\"integer\"}}");
        assertThat(read(write(match))).isEqualTo(match);
        assertThatThrownBy(() -> read("{\"value\": {\"type\": \"list\"}}"))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("list");
    }

    @Test
    void conditionsAreWrittenBesideTheMatchAndReadBack() {
        final JsonValue node = JsonText.parse("{\"regex\": {\"pattern\": \"(\\\\w+)\"}, \"conditions\": "
                                              + CONDITIONS + "}");

        final MatchExpression match = MatchJson.readMatch(MatchJson.withoutConditions(node));
        final Conditions conditions = MatchJson.readConditions(node);

        assertThat(match).isEqualTo(new MatchExpression.Regex("(\\w+)", null, 0));
        assertThat(conditions.let()).singleElement().isInstanceOf(OutputNode.Substring.class);
        assertThat(conditions.test()).isInstanceOfSatisfying(Condition.Compare.class, compare -> {
            assertThat(compare.op()).isEqualTo(Condition.Compare.Op.EQ);
            assertThat(compare.left().ref().bareName()).isEqualTo("p");
            assertThat(compare.right().literal()).isEqualTo(new Condition.Literal.Text("ke"));
        });
        final JsonValue written = MatchJson.writeMatch(match, conditions);
        assertThat(MatchJson.readMatch(MatchJson.withoutConditions(written))).isEqualTo(match);
        assertThat(MatchJson.readConditions(written)).isEqualTo(conditions);
    }

    @Test
    void aMatchWrittenAsANameIsWrittenAsAKeyBesideItsConditions() {
        final Conditions conditions = MatchJson.readConditions(
                JsonText.parse("{\"all\": {}, \"conditions\": " + CONDITIONS + "}"));

        final JsonValue written = MatchJson.writeMatch(new MatchExpression.All(), conditions);

        assertThat(JsonText.print(written)).startsWith("{\"all\":{},\"conditions\":");
        assertThat(MatchJson.readMatch(MatchJson.withoutConditions(written))).isEqualTo(new MatchExpression.All());
        assertThat(MatchJson.readConditions(written)).isEqualTo(conditions);
        assertThat(JsonText.print(MatchJson.writeMatch(new MatchExpression.All(), null))).isEqualTo("\"all\"");
        assertThat(MatchJson.readConditions(JsonText.parse("\"all\""))).isNull();
    }

    /// The comparisons are the six operators and no other spelling: the string-equality trio and the
    /// numeric aliases are gone, and read as any unknown condition does.
    @Test
    void theRetiredComparisonSpellingsAreRefused() {
        for (final String spelling : List.of("equals", "not-equals", "ref-equals", "greater-than", "less-than")) {
            final String operands = "{\"left\": {\"value\": \"a\"}, \"right\": {\"value\": \"a\"}}";
            final JsonValue node = JsonText.parse("{\"all\": {}, \"conditions\": {\"test\": {\"" + spelling
                                                  + "\": " + operands + "}}}");
            assertThatThrownBy(() -> MatchJson.readConditions(node))
                    .as(spelling)
                    .isInstanceOf(ConfigException.class)
                    .hasMessage("Unknown condition: " + spelling);
        }
    }

    @Test
    void conditionsWithoutATestOrWithAFieldTheyDoNotKnowAreRefused() {
        assertThatThrownBy(() -> MatchJson.readConditions(
                JsonText.parse("{\"all\": {}, \"conditions\": {\"let\": []}}")))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("test");
        assertThatThrownBy(() -> MatchJson.readConditions(JsonText.parse(
                "{\"all\": {}, \"conditions\": {\"test\": {\"eq\": {\"left\": {\"value\": \"a\"},"
                + " \"right\": {\"value\": \"a\"}}}, \"if\": 1}}")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown field 'if' in conditions");
    }

    @Test
    void aFormatIsNoLongerAMatch() {
        // Design 50 §15, step 2d: a format is read by a call, its templates paths; and design 51 step 4b:
        // a record is a path, and a named template has no match
        for (final String format : List.of("json", "xml", "parquet", "record", "named")) {
            assertThatThrownBy(() -> read("\"" + format + "\""))
                    .isInstanceOf(ConfigException.class)
                    .hasMessage("Unknown match expression: " + format);
            assertThatThrownBy(() -> read("{\"" + format + "\": {\"select\": \"a[*]\"}}"))
                    .isInstanceOf(ConfigException.class)
                    .hasMessage("Unknown match expression: " + format);
        }
    }

    @Test
    void aTemplateWithNoMatchOrConditionsAloneHasNoMatchToRead() {
        // No match is a template called by name (design 51 M11); conditions alone are no match, and are
        // left for the template to refuse, as there is nothing for them to test
        assertThat(MatchJson.readOptionalMatch(null)).isNull();
        assertThat(MatchJson.readOptionalMatch(JsonText.parse("{\"conditions\": " + CONDITIONS + "}"))).isNull();
        assertThat(MatchJson.readOptionalMatch(JsonText.parse("\"value\"")))
                .isEqualTo(new MatchExpression.Value(null));
        assertThat(MatchJson.readOptionalMatch(
                JsonText.parse("{\"path\": \"a[*]\", \"conditions\": " + CONDITIONS + "}")))
                .isEqualTo(new MatchExpression.Path(Route.parse("a[*]")));
    }
}
