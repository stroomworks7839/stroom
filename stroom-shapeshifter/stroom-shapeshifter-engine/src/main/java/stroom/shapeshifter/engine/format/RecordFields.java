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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/// A pick's fields as a reader fills a record's groups with them: the group of each field by its
/// name, and what is built of each by its group.
public final class RecordFields {

    private final Map<String, Integer> groups;
    private final Projection[] built;
    private final boolean item;

    private RecordFields(final Map<String, Integer> groups, final Projection[] built, final boolean item) {
        this.groups = groups;
        this.built = built;
        this.item = item;
    }

    /// A pick's fields, or, where it is an item's, none, the record being built whole as group 1
    /// (design 51 M16).
    ///
    /// @param pick the pick
    /// @return the fields
    public static RecordFields of(final Pick pick) {
        return pick.item() ? new RecordFields(Map.of(), new Projection[1], true) : of(pick.fields());
    }

    /// The fields of a record's projection, numbered from 1 in its order; a name given twice is the
    /// group it is first given at.
    ///
    /// @param fields the projection
    /// @return the fields
    public static RecordFields of(final Projection fields) {
        final List<String> names = fields.names();
        final Map<String, Integer> groups = new HashMap<>();
        final Projection[] built = new Projection[names.size() + 1];
        for (int i = 0; i < names.size(); i++) {
            groups.putIfAbsent(names.get(i), i + 1);
            built[i + 1] = fields.member(names.get(i));
        }
        return new RecordFields(groups, built, false);
    }

    /// The group a field fills.
    ///
    /// @param name the field's name
    /// @return its group, from 1, or 0 where no template reads a field of the name
    public int group(final String name) {
        final Integer group = groups.get(name);
        return group == null ? 0 : group;
    }

    /// What is built of the field at a group.
    ///
    /// @param group the group, from 1
    /// @return its projection, or null where no template reads it (design 51 M15)
    public Projection built(final int group) {
        return built[group];
    }

    /// Whether each record is an item, built whole as group 1 in place of fields, as a `for-each`
    /// over a reader's events walks it (design 51 M16).
    ///
    /// @return true where it is
    public boolean item() {
        return item;
    }

    /// Whether there are no fields at all.
    ///
    /// @return true where the templates read none
    public boolean isEmpty() {
        return groups.isEmpty();
    }
}
