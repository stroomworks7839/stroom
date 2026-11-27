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

package stroom.shapeshifter.engine.match;

/// A library that reads a format, as a source of records (design 42 §3).
///
/// A native template does not try a pattern at a cursor: it asks its reader for records, and
/// each record is one match. The reader is configured when the template compiles, with the
/// records it selects and the fields the template uses, and is then opened once for each region
/// dispatched to it.
///
/// The engine holds the seam and no reader. Readers live with the libraries they wrap, outside
/// the engine, and implement this and [Records] and nothing else the engine owns.
///
/// A reader belongs to a compiled graph, which runs one execution at a time, but within it a
/// reader can be opened again before an earlier region is done: a record's body may hand a field
/// to a mode the same reader reads (JSON in a JSON string, design 42 §2), and that reading opens
/// and closes inside the record's. So each [Records] [#open] returns must be a reading of its own,
/// holding its own place: what a reader keeps for itself, a parser factory or a schema, must not
/// be what a reading is in the middle of. Nor may it keep anything a region's records hold once
/// that region is done.
public interface RecordReader {

    /// Open a region of bytes for reading.
    ///
    /// @param data the bytes, which the reader must not change
    /// @param from where the region starts in `data`
    /// @param to   where it ends, exclusive
    /// @return the region's records, read one at a time
    Records open(byte[] data, int from, int to);
}
