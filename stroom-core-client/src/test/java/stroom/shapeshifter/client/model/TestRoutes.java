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

package stroom.shapeshifter.client.model;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Route;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A json match's route as its form reads and shows it (design 42 §9c, F-Q1).
class TestRoutes {

    @Test
    void anEmptyBoxIsTheRootAndTheRootIsAnEmptyBox() {
        assertThat(Routes.read("")).isEqualTo(Route.ROOT);
        assertThat(Routes.read(null)).isEqualTo(Route.ROOT);
        assertThat(Routes.refusal("")).isNull();
        assertThat(Routes.written(Route.ROOT)).isEmpty();
    }

    @Test
    void aBoxOfSpacesIsTheRootNotAName() {
        // The parser would refuse it as a name with a space at its end, which is not what the
        // author did: they emptied the box
        assertThat(Routes.read("  ")).isEqualTo(Route.ROOT);
        assertThat(Routes.refusal(" ")).isNull();
    }

    @Test
    void aRouteIsReadByTheParserAndWrittenAsItWritesIt() {
        final Route route = Routes.read("people[*].orders[0]");
        assertThat(Routes.written(route)).isEqualTo("people[*].orders[0]");
        // A quoted name the plain form can spell is written plainly: the box shows the parser's
        // own spelling once the route is taken
        assertThat(Routes.written(Routes.read("[\"people\"][*]"))).isEqualTo("people[*]");
    }

    @Test
    void textThatIsNoRouteIsRefusedWithTheParsersReason() {
        assertThat(Routes.refusal("$.people")).contains("a route has no '$'");
        assertThat(Routes.refusal("people[?(@.age)]")).contains("character 8").contains("never by a test of a value");
        assertThatThrownBy(() -> Routes.read("people..name")).isInstanceOf(ConfigException.class);
    }

    @Test
    void theCrumbsStartAtEachTopLevelValueAndNameEveryStep() {
        assertThat(Routes.crumbs(Route.ROOT)).containsExactly(Routes.START);
        assertThat(Routes.crumbs(Routes.read("people[*].orders[2]")))
                .isEqualTo(List.of(Routes.START, "people", "every element", "orders", "element 2"));
        assertThat(Routes.crumbs(Routes.read("[\"a.b\"]"))).containsExactly(Routes.START, "a.b");
    }

    @Test
    void aMemberNamedLikeAStepIsQuotedInItsCrumb() {
        // Else ["every element"] and [*] would read the same
        assertThat(Routes.crumbs(Routes.read("[\"every element\"]")))
                .containsExactly(Routes.START, "\"every element\"");
        assertThat(Routes.crumbs(Routes.read("[\"element 2\"]")))
                .containsExactly(Routes.START, "\"element 2\"");
        assertThat(Routes.crumbs(Routes.read("[\"each top-level value\"]")))
                .containsExactly(Routes.START, "\"each top-level value\"");
        assertThat(Routes.crumbs(Routes.read("[\"element\"]"))).containsExactly(Routes.START, "element");
    }
}
