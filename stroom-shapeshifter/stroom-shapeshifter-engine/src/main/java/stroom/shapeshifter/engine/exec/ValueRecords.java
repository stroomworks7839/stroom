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
import stroom.shapeshifter.engine.value.TypedValue;

/// The records a mode of records is handed (design 42 §3): a list's elements, or the one value,
/// each a map whose members of the fields' names are the groups, and group 0 the map. A value
/// that is not a map is a record that cannot be read. Nothing here is in the input, so no record
/// lies anywhere.
final class ValueRecords implements Records {

    /// What is read: a list's elements as they were when the reading opened, or the one value.
    private final TypedValue[] values;
    private final TypedValue[] keys;
    private int next;
    private String problem;

    /// A reading of what a mode of records was handed. A list's elements are taken as they are
    /// now, so a body that changes the list while its records are read changes the list, not the
    /// reading.
    ///
    /// @param handed what was handed: a list, whose elements are the records, or one value
    /// @param keys   each field's key, by group from 1; entry 0 unused
    ValueRecords(final TypedValue handed, final TypedValue[] keys) {
        if (handed instanceof final TypedValue.List list) {
            this.values = new TypedValue[list.size()];
            for (int i = 0; i < values.length; i++) {
                values[i] = list.get(i);
            }
        } else {
            this.values = new TypedValue[]{handed};
        }
        this.keys = keys;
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
