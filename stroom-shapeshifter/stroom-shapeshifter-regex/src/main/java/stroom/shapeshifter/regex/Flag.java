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

package stroom.shapeshifter.regex;

/// Pattern flags. Also settable inline as `(?i)`, `(?s)`, `(?m)`.
public enum Flag {

    /// `i` — ASCII case folding, applied at compile time.
    CASE_INSENSITIVE('i'),

    /// `s` — `.` also matches a newline.
    DOT_ALL('s'),

    /// `m` — `^` and `$` match at line boundaries rather than input boundaries.
    MULTILINE('m'),

    /// `u` — `\w`, `\d`, `\s` and `\b` use their Unicode
    /// definitions. **On unless switched off with `(?-u)`**, which is why it is not in the
    /// set a caller passes: the caller's set is what is added to the default, and `(?-u)`
    /// is what removes it.
    UNICODE('u');

    private final char symbol;

    Flag(final char symbol) {
        this.symbol = symbol;
    }

    public char symbol() {
        return symbol;
    }

    /// The flag for an inline flag character such as the `i` in `(?i)`, or null.
    public static Flag fromSymbol(final char symbol) {
        for (final Flag flag : values()) {
            if (flag.symbol == symbol) {
                return flag;
            }
        }
        return null;
    }
}
