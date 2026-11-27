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
import stroom.shapeshifter.config.Route;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The `json` and `record` matches' spellings (design 42 §2): a path and a list of fields, both
/// optional, and the bare name when nothing is said.
class TestMatchJson {

    private static MatchExpression read(final String json) {
        return MatchJson.readMatch(JsonText.parse(json));
    }

    private static String write(final MatchExpression match) {
        return JsonText.print(MatchJson.writeMatch(match));
    }

    @Test
    void theBareNameIsTheRootValueWithItsFieldsFromTheLabelsRead() {
        assertThat(read("\"json\"")).isEqualTo(new MatchExpression.Native.Json(Route.ROOT, List.of()));
        assertThat(read("{\"json\": {}}")).isEqualTo(new MatchExpression.Native.Json(Route.ROOT, List.of()));
        assertThat(write(new MatchExpression.Native.Json(Route.ROOT, List.of()))).isEqualTo("\"json\"");
        assertThat(new MatchExpression.Native.Json(null, List.of()).select()).isEqualTo(Route.ROOT);
    }

    @Test
    void aPathAndFieldsAreReadAndWrittenAsSaid() {
        final MatchExpression match = read("{\"json\": {\"select\": \"users[*]\", \"fields\": [\"name\", \"age\"]}}");

        assertThat(match).isEqualTo(new MatchExpression.Native.Json(Route.parse("users[*]"), List.of("name", "age")));
        assertThat(read(write(match))).isEqualTo(match);
        assertThat(write(new MatchExpression.Native.Json(Route.parse("a"), List.of()))).doesNotContain("fields");
        // The route is written as its canonical text.
        assertThat(write(read("{\"json\": {\"select\": \"[\\\"a\\\"][01]\"}}")))
                .isEqualTo("{\"json\":{\"select\":\"a[1]\"}}");
    }

    @Test
    void whatTheMatchDoesNotKnowIsRefused() {
        assertThatThrownBy(() -> read("{\"json\": {\"path\": \"$\"}}"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown field 'path' in json");
        assertThatThrownBy(() -> read("{\"json\": {\"fields\": \"name\"}}"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Expected an array for 'fields'");
        assertThatThrownBy(() -> read("{\"json\": {\"fields\": [1]}}"))
                .isInstanceOf(ConfigException.class);
    }

    @Test
    void aRouteThatIsNoRouteIsRefusedWhereItIsRead() {
        assertThatThrownBy(() -> read("{\"json\": {\"select\": \"$.users[*]\"}}"))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Route '$.users[*]' cannot be read at character 1 of the route: "
                                        + "a route has no '$'");
        assertThatThrownBy(() -> read("{\"json\": {\"select\": \"users[?(@.age>1)]\"}}"))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Route 'users[?(@.age>1)]' cannot be read at character 7 of the route");
    }

    @Test
    void aFieldNamedTwiceOrNotAtAllIsRefused() {
        assertThatThrownBy(() -> read("{\"json\": {\"fields\": [\"a\", \"b\", \"a\"]}}"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("A json match names field 'a' twice");
        assertThatThrownBy(() -> read("{\"json\": {\"fields\": [\"\"]}}"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("A json match's field names cannot be empty");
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
}
