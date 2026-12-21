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

package stroom.shapeshifter.format.api;

import stroom.shapeshifter.engine.value.TypedValue;

/// A reader of a format, as a source of records (design 42 §3, design 50 §5): made once when the
/// apply-templates that dispatches a reader's events compiles, by its [RecordFormat], with the
/// routes the mode's paths pick and the fields the paths at each use ([Pick]), and then opened once
/// for each dispatch of the events (design 51 M4).
///
/// A dispatch of a reader's events does not try a pattern at a cursor: it asks its reader for
/// records, and offers each record to the mode's record templates (design 50 §15).
///
/// A reader belongs to a compiled graph, which runs one execution at a time, but within it a
/// reader can be opened again before an earlier stream is done: a record's body may hand a field
/// to a mode the same reader reads (JSON in a JSON string, design 42 §2), and that reading opens
/// and closes inside the record's. So each [Records] [#open] returns must be a reading of its own,
/// holding its own place: what a reader keeps for itself, a parser factory or a schema, must not
/// be what a reading is in the middle of. Nor may it keep anything a stream's records hold once
/// that stream is done.
@FunctionalInterface
public interface RecordReader {

    /// How deep a document may nest before it is unreadable, in every format that nests: JSON's
    /// parser's own default, named here so that it is a decision rather than an inheritance, and
    /// so that building a record, which recurses, can never go deeper than this.
    int MAX_DEPTH = 500;

    /// Open a stream for reading. A reader never throws through the level: a stream it cannot
    /// read at all is [Records#unreadable].
    ///
    /// @param stream the bytes to read, which the reader must not change where they are held
    /// @return the stream's records, read one at a time
    Records open(TypedValue.Stream stream);
}
