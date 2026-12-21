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


package stroom.shapeshifter.regex;

/// A reason a pattern is not one-pass, phrased for an author rather than a compiler: the construct
/// that is ambiguous and the bytes on which it is. A pattern with any runs on an engine that can
/// try more than one continuation ([BytePattern#ambiguities()], [BytePattern#analyse]), and the
/// reasons are often an authoring mistake worth seeing, an unescaped `.` being the common one.
///
/// @param kind   the construct, such as `alternation` or `repetition`
/// @param detail why it is ambiguous, and on what
public record Ambiguity(String kind, String detail) {

    @Override
    public String toString() {
        return kind + ": " + detail;
    }
}
