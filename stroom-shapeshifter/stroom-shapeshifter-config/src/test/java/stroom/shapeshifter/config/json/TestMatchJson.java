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

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.MatchExpression;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The `record` match's spelling (design 42 §2): a list of fields, optional, and the bare name when
/// nothing is said.
class TestMatchJson {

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
