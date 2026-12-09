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

import stroom.shapeshifter.config.Condition;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Where;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The `record` match's spelling (design 42 §2): a list of fields, optional, and the bare name when
/// nothing is said; and the `where` written beside a match (design 51 §6.3).
class TestMatchJson {

    /// A where whose let takes the first two characters of group 1, and whose test asks they are `ke`.
    private static final String WHERE = "{\"let\":[{\"substring\":{\"select\":[{\"parts\":[{\"capture\":"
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
    void aRecordIsItsFieldsOrTheBareName() {
        assertThat(read("\"record\"")).isEqualTo(new MatchExpression.Record(List.of()));
        assertThat(write(new MatchExpression.Record(List.of()))).isEqualTo("\"record\"");
        final MatchExpression match = read("{\"record\": {\"fields\": [\"sku\", \"qty\"]}}");
        assertThat(match).isEqualTo(new MatchExpression.Record(List.of("sku", "qty")));
        assertThat(read(write(match))).isEqualTo(match);
        assertThatThrownBy(() -> read("{\"record\": {\"select\": \"$\"}}"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown field 'select' in record");
        assertThatThrownBy(() -> read("{\"record\": {\"fields\": [\"a\", \"a\"]}}"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("A record match names field 'a' twice");
    }

    @Test
    void aWhereIsWrittenBesideTheMatchAndReadBack() {
        final JsonValue node = JsonText.parse("{\"regex\": {\"pattern\": \"(\\\\w+)\"}, \"where\": " + WHERE + "}");

        final MatchExpression match = MatchJson.readMatch(MatchJson.withoutWhere(node));
        final Where where = MatchJson.readWhere(node);

        assertThat(match).isEqualTo(new MatchExpression.Regex("(\\w+)", null, 0));
        assertThat(where.let()).singleElement().isInstanceOf(OutputNode.Substring.class);
        assertThat(where.test()).isInstanceOfSatisfying(Condition.Compare.class, compare -> {
            assertThat(compare.op()).isEqualTo(Condition.Compare.Op.EQ);
            assertThat(compare.left().ref().bareName()).isEqualTo("p");
            assertThat(compare.right().literal()).isEqualTo(new Condition.Literal.Text("ke"));
        });
        final JsonValue written = MatchJson.writeMatch(match, where);
        assertThat(MatchJson.readMatch(MatchJson.withoutWhere(written))).isEqualTo(match);
        assertThat(MatchJson.readWhere(written)).isEqualTo(where);
    }

    @Test
    void aMatchWrittenAsANameIsWrittenAsAKeyBesideItsWhere() {
        final Where where = MatchJson.readWhere(JsonText.parse("{\"all\": {}, \"where\": " + WHERE + "}"));

        final JsonValue written = MatchJson.writeMatch(new MatchExpression.All(), where);

        assertThat(JsonText.print(written)).startsWith("{\"all\":{},\"where\":");
        assertThat(MatchJson.readMatch(MatchJson.withoutWhere(written))).isEqualTo(new MatchExpression.All());
        assertThat(MatchJson.readWhere(written)).isEqualTo(where);
        assertThat(JsonText.print(MatchJson.writeMatch(new MatchExpression.All(), null))).isEqualTo("\"all\"");
        assertThat(MatchJson.readWhere(JsonText.parse("\"all\""))).isNull();
    }

    @Test
    void aWhereWithoutATestOrWithAFieldItDoesNotKnowIsRefused() {
        assertThatThrownBy(() -> MatchJson.readWhere(JsonText.parse("{\"all\": {}, \"where\": {\"let\": []}}")))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("test");
        assertThatThrownBy(() -> MatchJson.readWhere(JsonText.parse(
                "{\"all\": {}, \"where\": {\"test\": {\"eq\": {\"left\": {\"value\": \"a\"},"
                + " \"right\": {\"value\": \"a\"}}}, \"if\": 1}}")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown field 'if' in where");
    }

    @Test
    void aFormatIsNoLongerAMatch() {
        // Design 50 §15, step 2d: a format is read on the apply-templates, its templates record matches
        for (final String format : List.of("json", "xml", "parquet")) {
            assertThatThrownBy(() -> read("\"" + format + "\""))
                    .isInstanceOf(ConfigException.class)
                    .hasMessage("Unknown match expression: " + format);
            assertThatThrownBy(() -> read("{\"" + format + "\": {\"select\": \"a[*]\"}}"))
                    .isInstanceOf(ConfigException.class)
                    .hasMessage("Unknown match expression: " + format);
        }
    }
}
