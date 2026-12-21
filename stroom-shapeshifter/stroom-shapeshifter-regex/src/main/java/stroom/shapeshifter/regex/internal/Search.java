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


package stroom.shapeshifter.regex.internal;

/// What every engine's search says alike, kept apart from any one engine so that none reaches
/// into another for it: the answer for no match, and the strengths of a leading anchor, which
/// each automaton computes for itself and each search loop reads to skip the positions no match
/// could start at.
///
/// Each is a compile-time constant, so a search loop that reads one holds its value and no
/// reference to this class.
public final class Search {

    /// No match: what the automaton engines return, which say whether they reached the region's
    /// end through their own flag. The scan plan says it through the value it returns.
    public static final int NO_MATCH = -1;

    /// No start-position constraint: a match could begin anywhere.
    public static final int ANCHOR_NONE = 0;
    /// Every match begins at a line start — the region start, or just after a newline.
    public static final int ANCHOR_LINE = 1;
    /// Every match begins at the region start.
    public static final int ANCHOR_INPUT = 2;

    private Search() {
    }
}
