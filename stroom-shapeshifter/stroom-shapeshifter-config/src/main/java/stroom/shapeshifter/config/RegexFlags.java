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

package stroom.shapeshifter.config;

/// Flags on a regex match.
///
/// Only two, because the rest of the dialect's flags are spelled inline. Multiline in
/// particular is `(?m)` in the pattern, as
/// [stroom.shapeshifter.regex.BytePattern]'s dialect spells it.
///
/// @param caseInsensitive fold case when matching
/// @param dotAll          let `.` match a newline
public record RegexFlags(boolean caseInsensitive, boolean dotAll) {

    /// Neither flag set.
    public static RegexFlags none() {
        return new RegexFlags(false, false);
    }
}
