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

import stroom.shapeshifter.config.Route.Step;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A route's grammar (design 42 ruling 8, P1): names joined by `.`, `[*]`, `[n]` and `["a.b"]`,
/// with no `$`, and nothing that tests a value.
class TestRoute {

    @Test
    void namesEveryElementAndOneElementAreTheSteps() {
        assertThat(Route.parse("payload.events[*]").steps()).containsExactly(
                new Step.Member("payload"), new Step.Member("events"), new Step.Each());
        assertThat(Route.parse("items[0].sku").steps()).containsExactly(
                new Step.Member("items"), new Step.Index(0), new Step.Member("sku"));
        assertThat(Route.parse("[*]").steps()).containsExactly(new Step.Each());
        assertThat(Route.parse("[2][*]").steps()).containsExactly(new Step.Index(2), new Step.Each());
    }

    @Test
    void aQuotedNameSpellsWhatThePlainFormCannot() {
        assertThat(Route.parse("[\"a.b\"][\"[x]\"]").steps()).containsExactly(
                new Step.Member("a.b"), new Step.Member("[x]"));
        assertThat(Route.parse("[\"say \\\"hi\\\" \\\\ there\"]").steps()).containsExactly(
                new Step.Member("say \"hi\" \\ there"));
        assertThat(Route.parse("[\"$oid\"]").steps()).containsExactly(new Step.Member("$oid"));
        assertThat(Route.parse("[\"*\"]").steps()).containsExactly(new Step.Member("*"));
        // A name may hold anything else a JSON key can, a space within it or a '$' past the first
        // step; a key with a space at either end is quoted, so a stray one is never read as a name.
        assertThat(Route.parse("a b.$c").steps()).containsExactly(new Step.Member("a b"), new Step.Member("$c"));
        assertThat(Route.parse("[\" people\"]").steps()).containsExactly(new Step.Member(" people"));
        assertThat(new Route(List.of(new Step.Member("people "))).text()).isEqualTo("[\"people \"]");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "orders[*]|orders[*]",
            "payload.events[*]|payload.events[*]",
            "items[007]|items[7]",
            "[\"a\"].b|a.b",
            "[\"a.b\"][*]|[\"a.b\"][*]",
            "[\"$oid\"]|[\"$oid\"]",
            "a[\"$oid\"]|a.$oid",
            "[\"*\"]|[\"*\"]",
            "[\"q\\\"\"]|[\"q\\\"\"]"})
    void theTextIsTheCanonicalSpellingAndReadsBackAsTheRoute(final String written, final String canonical) {
        final Route route = Route.parse(written);

        assertThat(route.text()).isEqualTo(canonical);
        assertThat(Route.parse(route.text())).isEqualTo(route);
    }

    @Test
    void noStepsIsTheValueTheRouteStartsAt() {
        assertThat(Route.ROOT.isRoot()).isTrue();
        assertThat(Route.ROOT.text()).isEmpty();
        assertThat(Route.parse("a").isRoot()).isFalse();
    }

    @Test
    void aDollarIsRefusedAndSaysWhatToWrite() {
        assertThatThrownBy(() -> Route.parse("$.users[*]"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Route '$.users[*]' cannot be read at character 1 of the route: a route has no '$': "
                            + "it starts at the value it is read from, so '$.users[*]' is written without it, "
                            + "from the first name");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            ".a|1|a route starts with a name or a bracket, not '.'",
            "a..b|3|a name is missing here",
            "a.|3|a name is missing here",
            "a.[\"x\"]|3|a name is missing here",
            "a[|2|'[' is not closed",
            "a[*|4|']' was expected here",
            "a[1x]|4|']' was expected here",
            "a[-1]|3|a bracket holds *, an index or a quoted name; a route selects by position, never by a test "
            + "of a value",
            "a[?(@.x>1)]|3|a bracket holds *, an index or a quoted name; a route selects by position, never by a "
            + "test of a value",
            "a[\"b]|3|the quoted name is not closed",
            "a[\"\"]|3|a quoted name cannot be empty",
            "a[\"b\\n\"]|5|in a quoted name, '\\' escapes only '\"' and '\\'",
            "a[*]b|5|a step follows '.' or is in brackets",
            "a]b|2|']' cannot be in a plain name; write the name as [\"...\"]",
            "*|1|a name is never a wildcard: [*] is every element of an array, and a member named * is written "
            + "[\"*\"]",
            "a[99999999999]|3|an index this large is no element of any array",
            "'people [*]'|7|a plain name does not start or end with a space, which is likely a slip; a name that "
            + "does is written [\"...\"]",
            "a. b|3|a plain name does not start or end with a space, which is likely a slip; a name that "
            + "does is written [\"...\"]"})
    void whatIsNoRouteIsRefusedAtTheCharacterItGoesWrong(final String text, final int at, final String why) {
        assertThatThrownBy(() -> Route.parse(text))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Route '" + text + "' cannot be read at character " + at + " of the route: " + why);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void anEmptyRouteIsRefusedForLeavingSelectOut(final String text) {
        assertThatThrownBy(() -> Route.parse(text))
                .isInstanceOf(ConfigException.class)
                .hasMessage("An empty route is no route: a path match with none, \"match\": \"path\", reads the"
                            + " value a route starts at");
    }

    @Test
    void aStepIsCheckedWhenMade() {
        assertThatThrownBy(() -> new Step.Member(""))
                .isInstanceOf(ConfigException.class);
        assertThatThrownBy(() -> new Step.Index(-1))
                .isInstanceOf(ConfigException.class);
        assertThat(new Route(List.of(new Step.Member("a.b"), new Step.Each())).text()).isEqualTo("[\"a.b\"][*]");
        assertThatThrownBy(() -> new Route(null))
                .isInstanceOf(ConfigException.class)
                .hasMessage("A route needs its steps, even none");
        assertThatThrownBy(() -> new Route(Arrays.asList(new Step.Member("a"), null)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("A route's steps cannot be missing: [Member[name=a], null]");
    }
}
