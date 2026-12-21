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


package stroom.shapeshifter.regex.internal.chars;

/// The zero-width assertions: tests of the bytes around a position, which consume none. The
/// parser makes them, the analysis reasons about them, and every engine evaluates them through
/// [Assertions].
public enum AssertionKind {
    /// `\A` — start of the match window.
    START_INPUT,
    /// `\z` — end of the match window.
    END_INPUT,
    /// `^` under the multiline flag — start of input, or just after a newline.
    START_LINE,
    /// `$` under the multiline flag — end of input, or before any newline.
    END_LINE,
    /// `\b` over Unicode word characters.
    WORD_BOUNDARY,
    /// `\B` over Unicode word characters.
    NOT_WORD_BOUNDARY,
    /// `\b` under `(?-u)`, over ASCII word characters.
    WORD_BOUNDARY_ASCII,
    /// `\B` under `(?-u)`.
    NOT_WORD_BOUNDARY_ASCII,
    /// `\G` — the end of the previous match, which is where this search started, since
    /// [stroom.shapeshifter.regex.ByteMatcher] resumes each find there. Depends on the
    /// search rather than only on the data, so only the unbounded backtracker evaluates it;
    /// a pattern containing it is fancy.
    PREVIOUS_MATCH_END;

    /// Cached because [#values()] clones its array on every call, and assertions are
    /// evaluated once per input position in both engines — which measured as the single
    /// largest source of garbage in the whole matcher.
    public static final AssertionKind[] VALUES = values();
}
