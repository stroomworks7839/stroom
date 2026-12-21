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

package stroom.shapeshifter.shared;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonProperty;

/// A pattern for the engine to look at: a regex for `patternInfo` and `explode`, or
/// a pattern tree in its wire form for `print`, under the flags the template sets — and,
/// for `print`, the project's own pattern library in its wire form (design 44 §3), so a
/// `ref` to one of its parts prints as that part; null when the project has none. A regex is
/// looked at under the encoding its template matches in (design 59 E7), the label the template or
/// the project declares; null for UTF-8.
@JsonInclude(Include.NON_NULL)
public class ShapeshifterPatternRequest {

    @JsonProperty
    private final String pattern;
    @JsonProperty
    private final boolean caseInsensitive;
    @JsonProperty
    private final boolean dotAll;
    @JsonProperty
    private final String patterns;
    @JsonProperty
    private final String encoding;

    public ShapeshifterPatternRequest(final String pattern, final boolean caseInsensitive, final boolean dotAll) {
        this(pattern, caseInsensitive, dotAll, null, null);
    }

    /// A pattern tree to print, with the project's pattern library.
    ///
    /// @param pattern         the pattern
    /// @param caseInsensitive whether it is matched without regard to case
    /// @param dotAll          whether `.` matches a line end
    /// @param patterns        the library in its wire form, or null
    public ShapeshifterPatternRequest(final String pattern, final boolean caseInsensitive, final boolean dotAll,
                                      final String patterns) {
        this(pattern, caseInsensitive, dotAll, patterns, null);
    }

    /// A pattern in full.
    ///
    /// @param pattern         the pattern
    /// @param caseInsensitive whether it is matched without regard to case
    /// @param dotAll          whether `.` matches a line end
    /// @param patterns        the library in its wire form, or null
    /// @param encoding        the encoding label the regex's template matches in, or null for UTF-8
    @JsonCreator
    public ShapeshifterPatternRequest(@JsonProperty("pattern") final String pattern,
                                      @JsonProperty("caseInsensitive") final boolean caseInsensitive,
                                      @JsonProperty("dotAll") final boolean dotAll,
                                      @JsonProperty("patterns") final String patterns,
                                      @JsonProperty("encoding") final String encoding) {
        this.pattern = pattern;
        this.caseInsensitive = caseInsensitive;
        this.dotAll = dotAll;
        this.patterns = patterns;
        this.encoding = encoding;
    }

    public String getPattern() {
        return pattern;
    }

    public boolean isCaseInsensitive() {
        return caseInsensitive;
    }

    public boolean isDotAll() {
        return dotAll;
    }

    public String getPatterns() {
        return patterns;
    }

    /// @return the encoding label the regex's template matches in, or null for UTF-8
    public String getEncoding() {
        return encoding;
    }
}
