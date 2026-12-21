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

package stroom.shapeshifter.pipeline.function;

/// Where an input offset is, in lines and columns, for the run in progress (design 26 phase 3):
/// what `line-from` and its siblings read. The run's line index answers, the same that locates
/// events, so a function's location and the event's agree.
public interface RunLocations {

    /// The one-based line an offset is on, or -1 when it cannot be located.
    ///
    /// @param offset the offset
    /// @return the line
    int line(long offset);

    /// The one-based column an offset is at, or -1 when it cannot be located.
    ///
    /// @param offset the offset
    /// @return the column
    int column(long offset);

    /// The one-based column of the character the byte at an offset belongs to, or -1 when it
    /// cannot be located: where a match ends, whose last byte may continue a character.
    ///
    /// @param offset the offset
    /// @return the column
    int characterColumn(long offset);
}
