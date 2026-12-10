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

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.ArrayList;
import java.util.List;

/// The records a mode of records is handed (design 42 §3): those the mode's route reaches in the
/// value handed (design 51 §6.1), each a map whose members of the fields' names are the groups,
/// and group 0 the map. The root route reaches a list's elements, or the one value; a route's
/// steps walk from the value, a member of a map by name and an element of a list by position or
/// every one. A record that is not a map cannot be read. Nothing here is in the input, so no
/// record lies anywhere.
final class ValueRecords implements Records {

    /// What is read: the values the route reached, as they were when the reading opened.
    private final TypedValue[] values;
    private final TypedValue[] keys;
    private int next;
    private String problem;

    /// A reading of what a mode of records was handed. A list's elements are taken as they are
    /// now, so a body that changes the list while its records are read changes the list, not the
    /// reading.
    ///
    /// @param handed what was handed
    /// @param route  the route the mode's paths pick from it
    /// @param keys   each field's key, by group from 1; entry 0 unused
    ValueRecords(final TypedValue handed, final Route route, final TypedValue[] keys) {
        final List<TypedValue> reached = new ArrayList<>();
        if (route.isRoot()) {
            if (handed instanceof final TypedValue.List list) {
                for (int i = 0; i < list.size(); i++) {
                    reached.add(list.get(i));
                }
            } else {
                reached.add(handed);
            }
        } else {
            walk(handed, route.steps(), 0, reached);
        }
        this.values = reached.toArray(new TypedValue[0]);
        this.keys = keys;
    }

    // The values `steps` reach from `value`, from step `at`: what is not on the route reaches nothing
    private static void walk(final TypedValue value,
                             final List<Route.Step> steps,
                             final int at,
                             final List<TypedValue> reached) {
        if (at == steps.size()) {
            reached.add(value);
            return;
        }
        switch (steps.get(at)) {
            case final Route.Step.Member member -> {
                if (value instanceof final TypedValue.Map map) {
                    final TypedValue found = map.get(TypedValue.of(member.name()));
                    if (found != null) {
                        walk(found, steps, at + 1, reached);
                    }
                }
            }
            case final Route.Step.Index index -> {
                if (value instanceof final TypedValue.List list && index.index() < list.size()) {
                    walk(list.get(index.index()), steps, at + 1, reached);
                }
            }
            case final Route.Step.Each ignored -> {
                if (value instanceof final TypedValue.List list) {
                    for (int i = 0; i < list.size(); i++) {
                        walk(list.get(i), steps, at + 1, reached);
                    }
                }
            }
        }
    }

    @Override
    public int next(final TypedValue[] groups) {
        if (next >= values.length) {
            return END;
        }
        final TypedValue value = values[next++];
        if (!(value instanceof final TypedValue.Map map)) {
            problem = "value " + next + " is " + described(value) + ", not a map";
            return UNREADABLE;
        }
        problem = null;
        groups[0] = map;
        for (int i = 1; i < groups.length; i++) {
            groups[i] = map.get(keys[i]);
        }
        return RECORD;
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
