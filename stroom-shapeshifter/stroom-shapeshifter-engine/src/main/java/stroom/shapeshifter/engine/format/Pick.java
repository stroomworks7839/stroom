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

import java.util.List;
import java.util.Map;

/// A route a reading walks, and what it reads of the records the route reaches (design 51 step 4b2):
/// what a mode's paths at one route ask of a reader, a mode's paths at several routes asking one
/// pick of each; or, for a `for-each` over a reader's events, its items (step 4f).
///
/// @param route  where the records are within each value read
/// @param fields the fields the paths at the route read, in group order from 1, and what they read of
///               each (design 51 M15): only that is built, and every other member skipped
/// @param record whether any of them reads a record's group 0, the record itself (design 52 F3): it
///               is built whole as group 0, and its fields are its members
/// @param image  whether any of them reads a record's image, `image()`. An image that has to be
///               made, a serialisation of what was read, is made only where it is; one that costs
///               nothing, the record's own bytes in the stream, is given either way (design 42 §3)
/// @param item   whether each record is an item, built whole as group 1 in place of fields, as a
///               `for-each` walks it (design 51 M16)
/// @param copy   whether a template at the route copies a record as it stands (design 52 §10.2): its
///               events are kept as it is read, [Verbatim], and held for its life as its image is
/// @param ordered whether a template at the route asks for children (design 52 G3): each element of a
///               record keeps the order its children came in, beside its members by name
public record Pick(Route route, Projection fields, boolean record, boolean image, boolean item, boolean copy,
                   boolean ordered) {

    /// A pick, checked: a route and fields, even none, and no fields where it is an item's.
    public Pick {
        if (route == null || fields == null) {
            throw new IllegalArgumentException("A pick needs a route and fields, even none");
        }
        if (item && !fields.names().isEmpty()) {
            throw new IllegalArgumentException("An item is built whole, and has no fields: " + fields);
        }
        if (item && record) {
            throw new IllegalArgumentException("An item is group 1, and is no record read as group 0");
        }
        if (item && copy) {
            throw new IllegalArgumentException("An item is a value a walk binds, and is not copied as it stands");
        }
    }

    /// A pick whose records keep no order among their children's names.
    ///
    /// @param route  where the records are within each value read
    /// @param fields the fields the paths at the route read, and what is built of each
    /// @param record whether any of them reads a record's group 0
    /// @param image  whether any of them reads a record's image
    /// @param item   whether each record is an item
    /// @param copy   whether a template at the route copies a record as it stands
    public Pick(final Route route, final Projection fields, final boolean record, final boolean image,
                final boolean item, final boolean copy) {
        this(route, fields, record, image, item, copy, false);
    }

    /// A pick of a mode's paths at a route, its records filling their fields.
    ///
    /// @param route  where the records are within each value read
    /// @param fields the fields the paths at the route read, and what they read of each
    /// @param image  whether any of them reads a record's image
    public Pick(final Route route, final Projection fields, final boolean image) {
        this(route, fields, false, image, false, false);
    }

    /// The pick of a format's items (design 51 M16): the records at a route, each built whole as
    /// group 1, with no image, its elements keeping the order their children came in.
    ///
    /// @param route where the items are within each value read
    /// @return the pick
    public static Pick items(final Route route) {
        // A walk's body is not known to the reader made for it, so its items keep their order,
        // which only a format whose values lose it records (design 52 G3)
        return new Pick(route, Projection.record(List.of(), Map.of()), false, false, true, false, true);
    }
}
