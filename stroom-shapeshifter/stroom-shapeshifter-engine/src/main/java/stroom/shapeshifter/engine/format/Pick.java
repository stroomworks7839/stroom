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

/// A route a reading walks, and what it reads of the records the route reaches (design 51 step 4b2):
/// what a mode's paths at one route ask of a reader, a mode's paths at several routes asking one
/// pick of each.
///
/// @param route  where the records are within each value read
/// @param fields the fields the paths at the route read, in group order from 1, and what they read of
///               each (design 51 M15): only that is built, and every other member skipped
/// @param image  whether any of them reads a record's group 0. An image that has to be made, a
///               serialisation of what was read, is made only where it is; one that costs nothing,
///               the record's own bytes in the stream, is given either way (design 42 §3)
public record Pick(Route route, Projection fields, boolean image) {

    /// A pick, checked: a route and fields, even none.
    public Pick {
        if (route == null || fields == null) {
            throw new IllegalArgumentException("A pick needs a route and fields, even none");
        }
    }
}
