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
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Route;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A reader's route as its form reads and shows it (design 42 §9c, F-Q1, step 2f).
class TestRoutes {

    @Test
    void anEmptyBoxIsTheRootAndTheRootIsAnEmptyBox() {
        assertThat(Routes.read("")).isEqualTo(Route.ROOT);
        assertThat(Routes.read(null)).isEqualTo(Route.ROOT);
        assertThat(Routes.refusal(MatchKind.JSON, "")).isNull();
        assertThat(Routes.refusal(MatchKind.PARQUET, "")).isNull();
        assertThat(Routes.written(Route.ROOT)).isEmpty();
    }

    @Test
    void aBoxOfSpacesIsTheRootNotAName() {
        // The parser would refuse it as a name with a space at its end, which is not what the
        // author did: they emptied the box
        assertThat(Routes.read("  ")).isEqualTo(Route.ROOT);
        assertThat(Routes.refusal(MatchKind.JSON, " ")).isNull();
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
        assertThat(Routes.refusal(MatchKind.JSON, "$.people")).contains("a route has no '$'");
        assertThat(Routes.refusal(MatchKind.JSON, "people[?(@.age)]")).contains("character 8")
                .contains("never by a test of a value");
        assertThat(Routes.refusal(MatchKind.PARQUET, "$.orders")).contains("a route has no '$'");
        assertThatThrownBy(() -> Routes.read("people..name")).isInstanceOf(ConfigException.class);
    }

    @Test
    void aParquetRouteStartsWithAColumnAsItsMatchSays() {
        // A row is never a list: the model's own constructor refuses the route, and its reason is
        // the box's, where a json route may start anywhere
        assertThat(Routes.refusal(MatchKind.PARQUET, "[*]")).startsWith("A parquet route starts with a column's name");
        assertThat(Routes.refusal(MatchKind.JSON, "[*]")).isNull();
        assertThat(Routes.refusal(MatchKind.PARQUET, "orders[*]")).isNull();
        assertThat(Routes.match(MatchKind.PARQUET, Routes.read("orders[*]"), List.of("sku")))
                .isEqualTo(new MatchExpression.Native.Parquet(Route.parse("orders[*]"), List.of("sku")));
        assertThat(Routes.match(MatchKind.JSON, Route.ROOT, List.of()))
                .isEqualTo(new MatchExpression.Native.Json(Route.ROOT, List.of()));
    }

    @Test
    void anXmlRouteStartsAtEachRootElementAndRefusesAPrefix() {
        // X3: JSON's grammar from each root element, an attribute a member named with '@'; X7: a
        // prefixed name is the model's to refuse, and its reason is the box's
        assertThat(Routes.start(MatchKind.XML)).isEqualTo(Routes.ROOTS);
        assertThat(Routes.crumbs(MatchKind.XML, Routes.read("System.Provider.@Name")))
                .containsExactly(Routes.ROOTS, "System", "Provider", "@Name");
        assertThat(Routes.refusal(MatchKind.XML, "[*]")).isNull();
        assertThat(Routes.refusal(MatchKind.XML, "System.ev:Provider"))
                .startsWith("An xml match names elements and attributes by their local name");
        assertThat(Routes.match(MatchKind.XML, Routes.read("Event[*]"), List.of("@Name")))
                .isEqualTo(new MatchExpression.Native.Xml(Route.parse("Event[*]"), List.of("@Name")));
    }

    @Test
    void aFieldTheModelRefusesIsRefusedWithItsReason() {
        // 3f's review: the name prompt took ev:Name, and the model's refusal then threw past it
        assertThat(Routes.fieldRefusal(MatchKind.XML, "ev:Name"))
                .startsWith("An xml match names elements and attributes by their local name");
        assertThat(Routes.fieldRefusal(MatchKind.XML, "@Name")).isNull();
        assertThat(Routes.fieldRefusal(MatchKind.XML, "#text")).isNull();
        assertThat(Routes.fieldRefusal(MatchKind.JSON, "ev:Name")).isNull();
        assertThat(Routes.fieldRefusal(MatchKind.PARQUET, "ev:Name")).isNull();
    }

    @Test
    void theCrumbsStartAtEachTopLevelValueAndNameEveryStep() {
        assertThat(Routes.crumbs(MatchKind.JSON, Route.ROOT)).containsExactly(Routes.START);
        assertThat(Routes.crumbs(MatchKind.JSON, Routes.read("people[*].orders[2]")))
                .isEqualTo(List.of(Routes.START, "people", "every element", "orders", "element 2"));
        assertThat(Routes.crumbs(MatchKind.JSON, Routes.read("[\"a.b\"]"))).containsExactly(Routes.START, "a.b");
    }

    @Test
    void aParquetRoutesCrumbsStartAtEachRow() {
        assertThat(Routes.start(MatchKind.PARQUET)).isEqualTo(Routes.ROWS);
        assertThat(Routes.crumbs(MatchKind.PARQUET, Routes.read("orders[*]")))
                .containsExactly(Routes.ROWS, "orders", "every element");
        // A column named as the start is quoted, and the other start is a name like any other
        assertThat(Routes.crumbs(MatchKind.PARQUET, Routes.read("[\"each row\"]")))
                .containsExactly(Routes.ROWS, "\"each row\"");
        assertThat(Routes.crumbs(MatchKind.PARQUET, Routes.read("[\"each top-level value\"]")))
                .containsExactly(Routes.ROWS, "each top-level value");
    }

    @Test
    void aMemberNamedLikeAStepIsQuotedInItsCrumb() {
        // Else ["every element"] and [*] would read the same
        assertThat(Routes.crumbs(MatchKind.JSON, Routes.read("[\"every element\"]")))
                .containsExactly(Routes.START, "\"every element\"");
        assertThat(Routes.crumbs(MatchKind.JSON, Routes.read("[\"element 2\"]")))
                .containsExactly(Routes.START, "\"element 2\"");
        assertThat(Routes.crumbs(MatchKind.JSON, Routes.read("[\"each top-level value\"]")))
                .containsExactly(Routes.START, "\"each top-level value\"");
        assertThat(Routes.crumbs(MatchKind.JSON, Routes.read("[\"element\"]")))
                .containsExactly(Routes.START, "element");
    }
}
