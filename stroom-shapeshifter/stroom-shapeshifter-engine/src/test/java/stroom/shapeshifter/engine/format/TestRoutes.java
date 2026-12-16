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


package stroom.shapeshifter.engine.format;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The routes a reading walks at once (design 51 step 4b2).
class TestRoutes {

    @Test
    void theRootRouteEndsWhereTheWalkStarts() {
        final Routes routes = Routes.of(List.of(Route.ROOT));

        assertThat(routes.ends(Routes.START)).isZero();
        assertThat(routes.goesIntoMembers(Routes.START)).isFalse();
        assertThat(routes.goesIntoElements(Routes.START)).isFalse();
        assertThat(routes.depth()).isZero();
    }

    @Test
    void aMemberLeadsByItsNameAndAnElementByItsPlace() {
        final Routes routes = routes("head", "items[*]", "tail[1].x");

        final int head = routes.member(Routes.START, "head");
        final int items = routes.member(Routes.START, "items");
        final int tail = routes.member(Routes.START, "tail");

        assertThat(routes.ends(head)).isZero();
        assertThat(routes.ends(routes.element(items, 0))).isEqualTo(1);
        assertThat(routes.ends(routes.element(items, 7))).isEqualTo(1);
        assertThat(routes.element(tail, 0)).isEqualTo(Routes.NONE);
        assertThat(routes.ends(routes.member(routes.element(tail, 1), "x"))).isEqualTo(2);
        assertThat(routes.member(Routes.START, "other")).isEqualTo(Routes.NONE);
        assertThat(routes.goesIntoMembers(Routes.START)).isTrue();
        assertThat(routes.goesIntoElements(Routes.START)).isFalse();
        assertThat(routes.goesIntoElements(items)).isTrue();
        assertThat(routes.depth()).isEqualTo(3);
        assertThat(routes.widest()).isEqualTo(3);
    }

    @Test
    void anElementAtAPlaceOneRouteNamesGoesOnByEveryRouteOverEveryElement() {
        final Routes routes = routes("a[0].x", "a[*].y");

        final int list = routes.member(Routes.START, "a");
        final int first = routes.element(list, 0);
        final int other = routes.element(list, 3);

        assertThat(routes.ends(routes.member(first, "x"))).isZero();
        assertThat(routes.ends(routes.member(first, "y"))).isEqualTo(1);
        assertThat(routes.member(other, "x")).isEqualTo(Routes.NONE);
        assertThat(routes.ends(routes.member(other, "y"))).isEqualTo(1);
    }

    @Test
    void aMembersSlotGivesItsNameAndWhereItLeads() {
        final Routes routes = routes("b", "a");

        final int slot = routes.slot(Routes.START, "a");

        assertThat(routes.members(Routes.START)).isEqualTo(2);
        assertThat(routes.name(Routes.START, slot)).isEqualTo("a");
        assertThat(routes.ends(routes.memberAt(Routes.START, slot))).isEqualTo(1);
        assertThat(routes.slot(Routes.START, "c")).isEqualTo(Routes.NONE);
    }

    @Test
    void routesThatReachAValueTogetherClash() {
        assertThat(Routes.clash(parsed("a[*]", "a[0]"))).containsExactly(0, 1);
        assertThat(Routes.clash(parsed("a.b", "a.b", "c"))).containsExactly(0, 1);
    }

    @Test
    void aRouteInsideWhatAnotherReachesClashesTheShorterFirst() {
        assertThat(Routes.clash(parsed("a[*].b", "a"))).containsExactly(1, 0);
        assertThat(Routes.clash(parsed("a[0].b", "a[*]"))).containsExactly(1, 0);
        assertThat(Routes.clash(parsed("x", "a[*].b[2]", "a[1]"))).containsExactly(2, 1);
        assertThat(Routes.clash(List.of(Route.parse("a"), Route.ROOT))).containsExactly(1, 0);
    }

    @Test
    void routesApartDoNotClash() {
        assertThat(Routes.clash(parsed("a[0]", "a[1]"))).isNull();
        assertThat(Routes.clash(parsed("a[0].x", "a[*].y"))).isNull();
        assertThat(Routes.clash(parsed("head", "items[*]", "items2[*]"))).isNull();
        assertThat(Routes.clash(List.of())).isNull();
    }

    @Test
    void routesThatClashAreNotWalked() {
        assertThatThrownBy(() -> routes("items[*]", "items[2].x"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Routes 'items[*]' and 'items[2].x' reach a value together, or one inside what the"
                            + " other reaches, and are not walked at once");
    }

    @Test
    void aValueIsWalkedInTheOrderItHoldsWhatTheRoutesReach() {
        final TypedValue.Map value = new TypedValue.Map();
        value.put(TypedValue.of("items"), list(TypedValue.of("i1"), TypedValue.of("i2")));
        value.put(TypedValue.of("other"), TypedValue.of("skipped"));
        value.put(TypedValue.of("head"), TypedValue.of("h"));

        assertThat(walked(routes("head", "items[*]"), value)).containsExactly("1:i1", "1:i2", "0:h");
    }

    @Test
    void onlyThePlacesNamedAreWalkedWhereNoRouteTakesEveryElement() {
        final TypedValue.Map value = new TypedValue.Map();
        value.put(TypedValue.of("a"), list(TypedValue.of("x0"), TypedValue.of("x1"), TypedValue.of("x2")));

        assertThat(walked(routes("a[2]", "a[0]"), value)).containsExactly("1:x0", "0:x2");
        assertThat(walked(routes("a[5]"), value)).isEmpty();
    }

    @Test
    void anAbsentMemberIsPassedOverAndAnAbsentElementReached() {
        final TypedValue.Map value = new TypedValue.Map();
        value.put(TypedValue.of("a"), list(null, TypedValue.of("x")));
        value.put(TypedValue.of("b"), null);

        assertThat(walked(routes("a[*]", "b"), value)).containsExactly("0:null", "0:x");
        assertThat(walked(routes("c.d"), value)).isEmpty();
        assertThat(walked(routes("a[*].z"), value)).isEmpty();
    }

    @Test
    void aValueThatIsNotTheContainerAStepGoesIntoReachesNothing() {
        final TypedValue.Map value = new TypedValue.Map();
        value.put(TypedValue.of("a"), TypedValue.of("text"));

        assertThat(walked(routes("a[*]"), value)).isEmpty();
        assertThat(walked(routes("a.b"), value)).isEmpty();
        assertThat(walked(routes("[0]"), value)).isEmpty();
    }

    /// An XML element's child whose name did not repeat is the one value, not a list of one (X2),
    /// a map or its text alike, and `[*]` or `[0]` reaches it as the XML reader does (X3), in a
    /// value handed on as much as in the reader (design 52 F2, which found a record's lone child
    /// passed over).
    @Test
    void aLoneChildOfAMarkedElementIsReachedByEveryElementOrTheFirstAsAListOfOne() {
        final TypedValue.Map lone = new TypedValue.Map();
        lone.put(TypedValue.of("@name"), TypedValue.of("user"));
        lone.markElement();
        final TypedValue.Map record = new TypedValue.Map();
        record.put(TypedValue.of("data"), lone);
        record.put(TypedValue.of("note"), TypedValue.of("abc"));
        record.markElement();
        final List<TypedValue> reached = new ArrayList<>();

        routes("data[*]").walk(record, (route, at) -> reached.add(at));
        routes("data[0]").walk(record, (route, at) -> reached.add(at));
        routes("data[1]").walk(record, (route, at) -> reached.add(at));
        routes("note[*]").walk(record, (route, at) -> reached.add(at));
        routes("note[0]").walk(record, (route, at) -> reached.add(at));

        assertThat(reached).containsExactly(lone, lone, TypedValue.of("abc"), TypedValue.of("abc"));
    }

    /// A lone element handed on by itself has no parent to say what it stood for, so its own mark
    /// does: the root's `[*]` reaches it once.
    @Test
    void aMarkedElementHandedOnAloneIsReachedAsAListOfOne() {
        final TypedValue.Map lone = new TypedValue.Map();
        lone.markElement();
        final List<TypedValue> reached = new ArrayList<>();

        routes("[*]").walk(lone, (route, at) -> reached.add(at));

        assertThat(reached).containsExactly(lone);
    }

    /// A map no XML reader marked, a JSON object, is no list: the JSON reader reaches nothing by
    /// `[*]` over an object, and a value handed on is walked the same.
    @Test
    void anUnmarkedMapIsNoListOfOne() {
        final TypedValue.Map object = new TypedValue.Map();
        object.put(TypedValue.of("name"), TypedValue.of("user"));
        final TypedValue.Map record = new TypedValue.Map();
        record.put(TypedValue.of("data"), object);
        final List<TypedValue> reached = new ArrayList<>();

        routes("data[*]").walk(record, (route, at) -> reached.add(at));

        assertThat(reached).isEmpty();
    }

    /// A copy keeps the mark, as a variable's copy of an element's value must (design 35 §11).
    @Test
    void aCopyOfAMarkedElementIsMarked() {
        final TypedValue.Map lone = new TypedValue.Map();
        lone.markElement();

        assertThat(lone.copy().isElement()).isTrue();
        assertThat(new TypedValue.Map().copy().isElement()).isFalse();
    }

    /// An emptied map is no element's value: what an author builds in it after is theirs, however
    /// it is reused (a `clear`, or a parked collection taken again).
    @Test
    void aClearedElementIsNoLongerMarked() {
        final TypedValue.Map map = new TypedValue.Map();
        map.markElement();

        map.clear();

        assertThat(map.isElement()).isFalse();
    }

    private static Routes routes(final String... routes) {
        return Routes.of(parsed(routes));
    }

    private static List<Route> parsed(final String... routes) {
        final List<Route> parsed = new ArrayList<>();
        for (final String route : routes) {
            parsed.add(Route.parse(route));
        }
        return parsed;
    }

    private static TypedValue.List list(final TypedValue... values) {
        final TypedValue.List list = new TypedValue.List();
        for (final TypedValue value : values) {
            list.append(value);
        }
        return list;
    }

    // What a walk reached, each as its route and its text
    private static List<String> walked(final Routes routes, final TypedValue value) {
        final List<String> reached = new ArrayList<>();
        routes.walk(value, (route, at) -> reached.add(route + ":" + (at == null ? "null" : at.asString())));
        return reached;
    }
}
