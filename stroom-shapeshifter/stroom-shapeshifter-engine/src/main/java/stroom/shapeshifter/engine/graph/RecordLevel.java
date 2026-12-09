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

import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.ArrayList;
import java.util.List;

/// A mode of records as an apply enters it (design 50 §15): one reading for the dispatch, its
/// records offered to the mode's templates. What is read is the union of the fields the mode's
/// templates read, in the order they are first read, template by template; each template's groups
/// are indexes into it, so a template's groups are what they would be were it alone.
///
/// @param keys    each field of the union's key, by group from 1, which a value's member is looked
///                up by; entry 0 unused
/// @param indexes for each of the mode's templates, in the apply's candidate order, the union group
///                each of its groups is, entry 0 the record's image; [#SAME] where its groups are the
///                union's own, and null for a template that reads no records, a named or the
///                document's
/// @param reader  the reader the dispatch reads with, told the union, by a read on it or the reader's
///                events it selects; null for a dispatch that reads nothing, whose records are the
///                values it is handed
/// @param format  the name of the format the reader reads, or null with no reader
/// @param reads   the one template that reads records, whose name says a record that cannot be read
///                as it did when every template read for itself; null where there are more or none
/// @param seeks   whether the read's format must seek, as Parquet must: a run whose input is read
///                once in order is refused before it starts (design 51 M1)
/// @param image   whether a template of the mode reads a record's image, its group 0, which a reader
///                made as the dispatch runs is told, as the one made when it compiled was
/// @param called  whether the reader is the one a reader's call in the dispatch's template made,
///                rather than a read's on the dispatch, which events handed on are refused
public record RecordLevel(TypedValue[] keys,
                          int[][] indexes,
                          RecordReader reader,
                          String format,
                          String reads,
                          boolean seeks,
                          boolean image,
                          boolean called) {

    /// The indexes of a template whose groups are the union's own, needing no copy.
    public static final int[] SAME = new int[0];

    /// How many groups a record of the union has, the image included.
    ///
    /// @return the union's width
    public int width() {
        return keys.length;
    }

    /// The union's fields, by group from 1, as a reader is told them.
    ///
    /// @return each field's name, in group order
    public List<String> fields() {
        final List<String> fields = new ArrayList<>(keys.length - 1);
        for (int group = 1; group < keys.length; group++) {
            fields.add(keys[group].asString());
        }
        return fields;
    }
}
