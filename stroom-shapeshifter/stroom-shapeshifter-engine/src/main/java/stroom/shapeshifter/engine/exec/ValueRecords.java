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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.Routes;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.ArrayList;
import java.util.List;

/// The records a mode of records is handed (design 42 §3): those the mode's routes reach in the
/// value handed (design 51 §6.1), walked at once ([Routes#walk]), each a map whose members of its
/// pick's fields' names are the groups, and group 0 the map. The root route reaches a list's
/// elements, or the one value; a route's steps walk from the value, a member of a map by name and
/// an element of a list by position or every one. A record that is not a map cannot be read.
/// Nothing here is in the input, so no record lies anywhere.
final class ValueRecords implements Records, Routes.Reached {

    /// What is read: the values the routes reached, as they were when the reading opened, and the
    /// pick of each.
    private final List<TypedValue> values = new ArrayList<>();
    private final List<Integer> picks = new ArrayList<>();
    private final TypedValue[][] keys;
    private int next;
    private String problem;

    /// A reading of what a mode of records was handed. A list's elements are taken as they are
    /// now, so a body that changes the list while its records are read changes the list, not the
    /// reading.
    ///
    /// @param handed what was handed
    /// @param routes the routes the mode's paths pick from it
    /// @param keys   by pick, each field's key, by group from 1; entry 0 unused
    ValueRecords(final TypedValue handed, final Routes routes, final TypedValue[][] keys) {
        if (routes.ends(Routes.START) != Routes.NONE && handed instanceof final TypedValue.List list) {
            // The root, the one route there can then be, takes a list's elements
            for (int i = 0; i < list.size(); i++) {
                reached(routes.ends(Routes.START), list.get(i));
            }
        } else {
            routes.walk(handed, this);
        }
        this.keys = keys;
    }

    /// A value a route reached, a record to be read.
    ///
    /// @param route the pick the route is
    /// @param value what it reached
    @Override
    public void reached(final int route, final TypedValue value) {
        values.add(value);
        picks.add(route);
    }

    @Override
    public int next(final TypedValue[] groups) {
        if (next >= values.size()) {
            return END;
        }
        final TypedValue value = values.get(next);
        final int pick = picks.get(next);
        next++;
        if (!(value instanceof final TypedValue.Map map)) {
            problem = "value " + next + " is " + described(value) + ", not a map";
            return UNREADABLE;
        }
        problem = null;
        final TypedValue[] fields = keys[pick];
        groups[0] = map;
        for (int i = 1; i < groups.length; i++) {
            groups[i] = i < fields.length ? map.get(fields[i]) : null;
        }
        return pick;
    }

    private static String described(final TypedValue value) {
        if (value == null) {
            return "absent";
        }
        return value instanceof final TypedValue.Collection collection
                ? "a " + collection.kind()
                : "a scalar";
    }

    @Override
    public long start() {
        return NOWHERE;
    }

    @Override
    public long end() {
        return NOWHERE;
    }

    @Override
    public String problem() {
        return problem;
    }

    @Override
    public void close() {
        // Nothing is held: the values are the configuration's or a reader's.
    }
}
