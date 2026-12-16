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

package stroom.shapeshifter.engine.match;

import stroom.shapeshifter.engine.format.Verbatim;
import stroom.shapeshifter.engine.value.TypedValue;

/// What a match produced.
///
/// `groups[0]` is the whole match: what a byte template matched, or a record, however it was built
/// (design 52 F3). What the rest mean depends on the kind of match. A regex fills them with its
/// capture groups. A delimiter split fills three: the segment including its delimiter, the raw
/// content before it, and the content with any container and escape characters removed. A pattern
/// tree fills them with its labelled nodes, numbered as parentheses; a match sequence with each
/// part's groups after the parts before it, and a take as a group of its own.
///
/// A null entry is a group that did not participate, which is different from one that matched
/// emptily.
///
/// **The image** is the text the match was made of, which `image()` reads: a byte match's group
/// 0, and a record's own bytes as the input holds them, or what its reader made of them, which a
/// level of records sets as each record fills the groups it reuses. A record handed on as a value
/// has none.
///
/// A result is a transient runtime value that is read and dropped, never compared, so it has
/// identity `equals`/`hashCode`.
public final class MatchResult {

    private static final MatchResult EMPTY = nothing(0);

    private final TypedValue[] groups;
    private final int advance;
    private final int matchStart;
    private final boolean shared;
    private TypedValue image;
    private Verbatim verbatim;
    private boolean record;

    /// A result.
    ///
    /// @param groups     the captured values, group 0 first; entries may be null
    /// @param advance    how far the cursor moves, measured from the start of the searched region
    ///                   rather than from the start of the match
    /// @param matchStart where the match began within the searched region, which is not zero when
    ///                   the pattern had to search forward for it
    public MatchResult(final TypedValue[] groups, final int advance, final int matchStart) {
        this(groups, advance, matchStart, false);
    }

    private MatchResult(final TypedValue[] groups, final int advance, final int matchStart, final boolean shared) {
        this.groups = groups;
        this.advance = advance;
        this.matchStart = matchStart;
        this.shared = shared;
    }

    /// A result with no groups, for the places that need a match-shaped nothing. One shared
    /// instance, which no image may be set on.
    ///
    /// @return the result
    public static MatchResult empty() {
        return EMPTY;
    }

    /// A match-shaped nothing of empty groups, shared by whoever holds it, so that no image may be
    /// set on it: what conditions decided before a match read.
    ///
    /// @param groups how many groups, each absent
    /// @return the result
    public static MatchResult nothing(final int groups) {
        return new MatchResult(new TypedValue[groups], 0, 0, true);
    }

    /// The captured values, group 0 first; entries may be null.
    ///
    /// @return the groups, the array itself
    public TypedValue[] groups() {
        return groups;
    }

    /// How far the cursor moves, from the start of the searched region.
    ///
    /// @return the advance
    public int advance() {
        return advance;
    }

    /// Where the match began within the searched region.
    ///
    /// @return the start
    public int matchStart() {
        return matchStart;
    }

    /// The value of a group, or null if it is absent or out of range.
    ///
    /// @param index the group's number
    /// @return the value
    public TypedValue group(final int index) {
        return index >= 0 && index < groups.length ? groups[index] : null;
    }

    /// The text the match was made of: a record's image where a level of records set one, and
    /// otherwise group 0 where that is bytes, a byte match's whole match.
    ///
    /// @return the image, or null where there is none
    public TypedValue image() {
        if (record) {
            return image;
        }
        return groups.length > 0 && groups[0] instanceof TypedValue.Bytes ? groups[0] : null;
    }

    /// Set a record's image, as a level of records reads each record into the groups it reuses,
    /// which makes this a record's match.
    ///
    /// @param image the record's own text, or null where it has none
    /// @throws IllegalStateException where the result is shared, which no record's is
    public void image(final TypedValue image) {
        if (shared) {
            throw new IllegalStateException("A shared match is no record's, and has no image to set");
        }
        this.image = image;
        this.record = true;
    }

    /// The record as it stood, where its reader kept it for a copy (design 52 §10.2).
    ///
    /// @return the record's events, or null where none were kept
    public Verbatim verbatim() {
        return verbatim;
    }

    /// Set what a reader kept of the record as it stood, beside its image.
    ///
    /// @param verbatim the record's events, or null where none were kept
    public void verbatim(final Verbatim verbatim) {
        if (shared) {
            throw new IllegalStateException("A shared match is no record's, and has nothing kept to set");
        }
        this.verbatim = verbatim;
    }

    /// Whether a level of records filled this match, so that group 0 is a record rather than what
    /// a byte template matched (design 52 F3).
    ///
    /// @return true where it is a record's
    public boolean isRecord() {
        return record;
    }
}
