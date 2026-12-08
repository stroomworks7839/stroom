/*
 * Copyright 2016-2026 Crown Copyright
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

package stroom.shapeshifter.engine.function;

/// What a function argument or result is, in design 17's terms: the five kinds of
/// `TypedValue`, `ANY` for "as it is", `SEQUENCE` for an argument that
/// names a store and receives every entry of it (design 26 §2), `BYTES` for the one bytes type,
/// held or over a source (design 51 M5), and `EVENTS` for the stream of events a reader returns
/// (design 51 M16, M20).
public enum Kind {
    STRING,
    NUMBER,
    INTEGER,
    BOOLEAN,
    DATE,
    ANY,
    SEQUENCE,
    /// Bytes, held or over a source, handed as they are: the only kind bytes are handed to, and
    /// what a scalar's text is read as where it is handed to one.
    BYTES,
    /// The events a reader returns, pulled. A result only: no function takes them, and until
    /// readers are functions (design 51 phase 3) no configuration can call one that returns them.
    EVENTS
}
