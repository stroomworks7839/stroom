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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/// The routes a reading walks at once (design 51 step 4b2): one automaton over them all, so that a
/// reader goes through what it reads once, whichever routes its records are at, and asks at each
/// value which route, if any, it is the end of.
///
/// A state is where the walk is: the value the routes start at is [#START], and each value the walk
/// goes into is the state that the step into it leads to, from its container's. A member of a map
/// leads by its name, an element of a list by its place, a place one route names and every other
/// route's every element both. Where no route goes on, the step leads to [#NONE], and the value is
/// passed over. A state is the end of one route at most, and the end of a route goes no further:
/// routes that would reach one value together, or one inside what another reaches, [#clash], and
/// are not walked at once.
///
/// It is the format's to say what a step is in what it reads: a reader asks the state of a member
/// by its name and of an element by its place, and goes into a value where the state goes on in the
/// way the value can be gone into.
public final class Routes {

    /// The state the walk starts in: the value the routes start at.
    public static final int START = 0;

    /// What a step leads to that no route takes: a value passed over.
    public static final int NONE = -1;

    private final List<Route> routes;
    private final int depth;

    // By state: the route it ends, the members it goes on by and their keys and states, the
    // elements it names by place, ascending, and their states, and the state of every other element
    private final int[] ends;
    private final String[][] names;
    private final TypedValue[][] keys;
    private final int[][] byName;
    private final int[][] places;
    private final int[][] byPlace;
    private final int[] every;
    private final int widest;

    private Routes(final List<Route> routes, final List<State> states) {
        this.routes = routes;
        int longest = 0;
        for (final Route route : routes) {
            longest = Math.max(longest, route.steps().size());
        }
        this.depth = longest;
        final int count = states.size();
        this.ends = new int[count];
        this.names = new String[count][];
        this.keys = new TypedValue[count][];
        this.byName = new int[count][];
        this.places = new int[count][];
        this.byPlace = new int[count][];
        this.every = new int[count];
        int most = 0;
        for (int state = 0; state < count; state++) {
            final State made = states.get(state);
            ends[state] = made.ends;
            names[state] = made.members.keySet().toArray(new String[0]);
            keys[state] = new TypedValue[names[state].length];
            byName[state] = new int[names[state].length];
            for (int slot = 0; slot < names[state].length; slot++) {
                keys[state][slot] = TypedValue.of(names[state][slot]);
                byName[state][slot] = made.members.get(names[state][slot]);
            }
            places[state] = new int[made.places.size()];
            byPlace[state] = new int[made.places.size()];
            int at = 0;
            for (final Map.Entry<Integer, Integer> place : made.places.entrySet()) {
                places[state][at] = place.getKey();
                byPlace[state][at] = place.getValue();
                at++;
            }
            every[state] = made.every;
            most = Math.max(most, names[state].length);
        }
        this.widest = most;
    }

    /// The automaton over routes that reach no value together and none inside another's.
    ///
    /// @param routes the routes, each a reading's route by its index here
    /// @return the automaton
    /// @throws IllegalArgumentException where two of them [#clash], naming them
    public static Routes of(final List<Route> routes) {
        final List<State> states = new ArrayList<>();
        final int[] clash = build(routes, states);
        if (clash != null) {
            throw new IllegalArgumentException("Routes " + shown(routes.get(clash[0])) + " and "
                                               + shown(routes.get(clash[1])) + " reach a value together, or one "
                                               + "inside what the other reaches, and are not walked at once");
        }
        return new Routes(List.copyOf(routes), states);
    }

    /// Two routes that cannot be walked at once: one reaches a value the other reaches too, or one
    /// inside what the other reaches. A record is the outermost value its route picks, so the first
    /// would be read whole, and the second would never be offered what lies inside it (design 51
    /// M14).
    ///
    /// @param routes the routes
    /// @return the two by their index, the one whose end is reached first, at the shorter route,
    ///         first; or null where every route can be walked with the rest
    public static int[] clash(final List<Route> routes) {
        // One route walks alone; most modes pick one, and the compile asks of each
        if (routes.size() < 2) {
            return null;
        }
        return build(routes, new ArrayList<>());
    }

    /// The routes, by their index.
    ///
    /// @return the routes
    public List<Route> routes() {
        return routes;
    }

    /// The most steps a route has: how many values deep the walk goes, at most, before a record.
    ///
    /// @return the longest route's length
    public int depth() {
        return depth;
    }

    /// The most members any state goes on by, for a reader that keeps a count for each.
    ///
    /// @return the most
    public int widest() {
        return widest;
    }

    /// The route a state is the end of.
    ///
    /// @param state the state
    /// @return the route's index, or [#NONE] where the state ends none
    public int ends(final int state) {
        return ends[state];
    }

    /// Whether a state goes on into a map's members.
    ///
    /// @param state the state
    /// @return true where some route goes on by a member's name
    public boolean goesIntoMembers(final int state) {
        return names[state].length > 0;
    }

    /// Whether a state goes on into a list's elements.
    ///
    /// @param state the state
    /// @return true where some route goes on by an element's place, or into every element
    public boolean goesIntoElements(final int state) {
        return every[state] != NONE || places[state].length > 0;
    }

    /// The state a member leads to.
    ///
    /// @param state the map's state
    /// @param name  the member's name
    /// @return the member's state, or [#NONE] where no route goes on by it
    public int member(final int state, final String name) {
        final String[] named = names[state];
        for (int slot = 0; slot < named.length; slot++) {
            if (named[slot].equals(name)) {
                return byName[state][slot];
            }
        }
        return NONE;
    }

    /// How many members a state goes on by, each at a slot from 0, in the order the routes first
    /// name them.
    ///
    /// @param state the state
    /// @return how many
    public int members(final int state) {
        return names[state].length;
    }

    /// The slot of a member a state goes on by.
    ///
    /// @param state the state
    /// @param name  the member's name
    /// @return its slot, or [#NONE] where no route goes on by it
    public int slot(final int state, final String name) {
        final String[] named = names[state];
        for (int slot = 0; slot < named.length; slot++) {
            if (named[slot].equals(name)) {
                return slot;
            }
        }
        return NONE;
    }

    /// The name of the member at a slot.
    ///
    /// @param state the state
    /// @param slot  the slot
    /// @return the member's name
    public String name(final int state, final int slot) {
        return names[state][slot];
    }

    /// The state the member at a slot leads to.
    ///
    /// @param state the state
    /// @param slot  the slot
    /// @return the member's state
    public int memberAt(final int state, final int slot) {
        return byName[state][slot];
    }

    /// The state an element leads to.
    ///
    /// @param state the list's state
    /// @param place the element's place, from 0
    /// @return the element's state, or [#NONE] where no route goes on by it
    public int element(final int state, final int place) {
        final int[] named = places[state];
        for (int at = 0; at < named.length; at++) {
            if (named[at] == place) {
                return byPlace[state][at];
            }
        }
        return every[state];
    }

    /// Walk a value the routes start at, as the engine's own values are walked: a member of a map by
    /// its key, which is its name, and an element of a list by its place. A member that is absent is
    /// passed over; an element that is absent is reached where a route ends at it, as a list holds
    /// it. Every value reached is handed on in the order the value holds it, the routes together.
    ///
    /// @param value   the value, not null
    /// @param reached what is told each value reached, and by which route
    public void walk(final TypedValue value, final Reached reached) {
        // A value handed on alone has no parent to say it stood for one or many: its own mark does
        walk(value, START, reached, value instanceof final TypedValue.Map map && map.isElement());
    }

    // `oneOfMany`: whether the value is a member of an XML element's value, where X2 made a child
    // whose name did not repeat the one value rather than a list of one, a map or its text alike;
    // X3 reaches it by `[*]` or `[0]` as the list of one it stands for (design 52 F2)
    private void walk(final TypedValue value, final int state, final Reached reached, final boolean oneOfMany) {
        final int route = ends[state];
        if (route != NONE) {
            reached.reached(route, value);
            return;
        }
        if (oneOfMany && !(value instanceof TypedValue.List) && goesIntoElements(state)) {
            final int one = element(state, 0);
            if (one != NONE) {
                walk(value, one, reached, false);
            }
        }
        if (value instanceof final TypedValue.Map map) {
            final TypedValue[] named = keys[state];
            if (named.length == 1) {
                final TypedValue found = map.get(named[0]);
                if (found != null) {
                    walk(found, byName[state][0], reached, map.isElement());
                }
            } else if (named.length > 1) {
                // In the map's order, so that records come as the value holds them
                final TypedValue.List held = map.keys();
                for (int i = 0; i < held.size(); i++) {
                    // A key no route names is passed over before its value is looked up
                    final TypedValue key = held.get(i);
                    for (int slot = 0; slot < named.length; slot++) {
                        if (named[slot].equals(key)) {
                            final TypedValue found = map.get(key);
                            if (found != null) {
                                walk(found, byName[state][slot], reached, map.isElement());
                            }
                        }
                    }
                }
            }
        } else if (value instanceof final TypedValue.List list && goesIntoElements(state)) {
            if (every[state] == NONE) {
                // Only the places named, ascending, so that a long list is not gone through
                for (final int place : places[state]) {
                    if (place < list.size()) {
                        walk(list.get(place), element(state, place), reached, false);
                    }
                }
            } else {
                for (int i = 0; i < list.size(); i++) {
                    walk(list.get(i), element(state, i), reached, false);
                }
            }
        }
    }

    // The states of the routes, from the start, into `states`: each a set of where each route is,
    // made once; the two routes that clash, or null
    private static int[] build(final List<Route> routes, final List<State> states) {
        if (routes.size() == 1) {
            chain(routes.get(0), states);
            return null;
        }
        final Map<Set<Long>, Integer> made = new HashMap<>();
        final ArrayDeque<Set<Long>> waiting = new ArrayDeque<>();
        final Set<Long> start = new TreeSet<>();
        for (int route = 0; route < routes.size(); route++) {
            start.add(at(route, 0));
        }
        made.put(start, 0);
        states.add(null);
        waiting.add(start);
        while (!waiting.isEmpty()) {
            final Set<Long> where = waiting.poll();
            final State state = new State();
            final Map<String, Set<Long>> members = new LinkedHashMap<>();
            final Map<Integer, Set<Long>> placed = new HashMap<>();
            final Set<Long> every = new TreeSet<>();
            int ended = NONE;
            for (final long item : where) {
                final int route = (int) (item >>> 32);
                final int step = (int) item;
                final List<Route.Step> steps = routes.get(route).steps();
                if (step == steps.size()) {
                    if (ended != NONE) {
                        return pair(routes, ended, route);
                    }
                    ended = route;
                    continue;
                }
                final long next = at(route, step + 1);
                switch (steps.get(step)) {
                    case final Route.Step.Member member -> stepped(members, member.name(), next);
                    case final Route.Step.Index index -> stepped(placed, index.index(), next);
                    case final Route.Step.Each ignored -> every.add(next);
                }
            }
            if (ended != NONE && where.size() > 1) {
                for (final long item : where) {
                    if ((int) (item >>> 32) != ended) {
                        return pair(routes, ended, (int) (item >>> 32));
                    }
                }
            }
            state.ends = ended;
            for (final Map.Entry<String, Set<Long>> member : members.entrySet()) {
                state.members.put(member.getKey(), stateOf(member.getValue(), made, states, waiting));
            }
            for (final Integer place : new TreeSet<>(placed.keySet())) {
                final Set<Long> both = new TreeSet<>(placed.get(place));
                both.addAll(every);
                state.places.put(place, stateOf(both, made, states, waiting));
            }
            state.every = every.isEmpty() ? NONE : stateOf(every, made, states, waiting);
            states.set(made.get(where), state);
        }
        return null;
    }

    // The states of one route, which most modes pick: the state after each of its steps, the step
    // its one way on, the last its end. A compile builds it more than once, so it skips the sets
    // the general build makes (design 51 step 4b2, measured)
    private static void chain(final Route route, final List<State> states) {
        final List<Route.Step> steps = route.steps();
        for (int step = 0; step < steps.size(); step++) {
            final State state = new State();
            final int next = step + 1;
            switch (steps.get(step)) {
                case final Route.Step.Member member -> state.members.put(member.name(), next);
                case final Route.Step.Index index -> state.places.put(index.index(), next);
                case final Route.Step.Each ignored -> state.every = next;
            }
            states.add(state);
        }
        final State end = new State();
        end.ends = 0;
        states.add(end);
    }

    // Where a step by a key leads one route, beside the others it leads
    private static <K> void stepped(final Map<K, Set<Long>> steps, final K key, final long next) {
        steps.computeIfAbsent(key, ignored -> new TreeSet<>()).add(next);
    }

    private static int stateOf(final Set<Long> where,
                               final Map<Set<Long>, Integer> made,
                               final List<State> states,
                               final ArrayDeque<Set<Long>> waiting) {
        final Integer known = made.get(where);
        if (known != null) {
            return known;
        }
        final int state = states.size();
        made.put(where, state);
        states.add(null);
        waiting.add(where);
        return state;
    }

    // Where a route is: the route, and how many of its steps are taken
    private static long at(final int route, final int step) {
        return (long) route << 32 | step;
    }

    // The clash of two routes, the shorter first, the earlier where they are as long
    private static int[] pair(final List<Route> routes, final int one, final int other) {
        final int oneLength = routes.get(one).steps().size();
        final int otherLength = routes.get(other).steps().size();
        return oneLength < otherLength || oneLength == otherLength && one < other
                ? new int[]{one, other}
                : new int[]{other, one};
    }

    private static String shown(final Route route) {
        return route.isRoot() ? "the value they start at" : "'" + route.text() + "'";
    }

    /// What is told each value a [#walk] reaches.
    @FunctionalInterface
    public interface Reached {

        /// A value a route reached.
        ///
        /// @param route the route's index
        /// @param value what it reached, absent where a list holds nothing there
        void reached(int route, TypedValue value);
    }

    // A state as it is made: the route it ends, and where each step leads
    private static final class State {

        private int ends = NONE;
        private final Map<String, Integer> members = new LinkedHashMap<>();
        private final Map<Integer, Integer> places = new LinkedHashMap<>();
        private int every = NONE;
    }
}
