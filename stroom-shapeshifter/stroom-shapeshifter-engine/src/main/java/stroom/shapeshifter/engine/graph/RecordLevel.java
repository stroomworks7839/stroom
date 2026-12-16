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

package stroom.shapeshifter.engine.graph;

import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Routes;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.List;

/// A mode of records as an apply enters it (design 50 §15): one reading for the dispatch, its
/// records offered to the mode's templates. The mode's paths are at one route or several (design 51
/// step 4b2), each a pick of the reading; a record is at one pick, and offered to the paths at its
/// route alone. What is read at a pick is the union of the fields its paths read, in the order they
/// are first read, template by template; each template's groups are indexes into its pick's union,
/// so a template's groups are what they would be were it alone.
///
/// @param keys    by pick, each field of its union's key, by group from 1, which a value's member is
///                looked up by; entry 0 unused
/// @param indexes for each of the mode's templates, in the apply's candidate order, the union group
///                each of its groups is, entry 0 the record's image; [#SAME] where its groups are the
///                union's own, and null for a template that reads no records, a named or the
///                document's
/// @param at      for each of the mode's templates, the pick its path is at, and [Routes#NONE] for
///                one that reads no records
/// @param picks   each route the mode's paths pick, from what is dispatched, and the fields read at
///                it (design 51 M15), as a reader is told them
/// @param routes  the picks' routes walked at once, as values handed are walked
/// @param reader  the reader the dispatch reads with, told the picks, by the reader's events it
///                selects; null for a dispatch that reads nothing, whose records are the values it is
///                handed, or reader's events handed on
/// @param format  the name of the format the reader reads, or null with no reader
/// @param reads   the one template that reads records, whose name says a record that cannot be read
///                as it did when every template read for itself; null where there are more or none
/// @param seeks   whether the read's format must seek, as Parquet must: a run whose input is read
///                once in order is refused before it starts (design 51 M1)
/// @param passes  whether the dispatch copies through what no template takes (design 52 §10.3): its
///                reader says what it passes over, and a record no template takes is written as it
///                stood
public record RecordLevel(TypedValue[][] keys,
                          int[][] indexes,
                          int[] at,
                          List<Pick> picks,
                          Routes routes,
                          RecordReader reader,
                          String format,
                          String reads,
                          boolean seeks,
                          boolean passes) {

    /// The indexes of a template whose groups are the union's own, needing no copy.
    public static final int[] SAME = new int[0];

    /// The picks a reader is told ([#told(List, int\[\], boolean)]).
    ///
    /// @return the picks, or none
    public List<Pick> told() {
        return told(picks, at, passes);
    }

    /// The picks a reader is told: none where the dispatch copies through into a mode whose
    /// templates read no records, so that what it reads is passed over as it is read, not one root
    /// record no template takes, kept whole to be copied (design 52 §10.3).
    ///
    /// @param picks  the dispatch's picks
    /// @param at     the pick each template is at, [Routes#NONE] for one that reads no records
    /// @param passes whether the dispatch copies through
    /// @return the picks, or none
    public static List<Pick> told(final List<Pick> picks, final int[] at, final boolean passes) {
        if (!passes) {
            return picks;
        }
        for (final int pick : at) {
            if (pick != Routes.NONE) {
                return picks;
            }
        }
        return List.of();
    }

    /// How many groups a record of the widest pick has, the image included: the reading's array.
    ///
    /// @return the widest union's width
    public int width() {
        int widest = 1;
        for (final TypedValue[] pick : keys) {
            widest = Math.max(widest, pick.length);
        }
        return widest;
    }
}
