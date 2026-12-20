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

package stroom.shapeshifter.engine.graph;

import stroom.shapeshifter.config.BinaryCast;
import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.regex.Anchoring;
import stroom.shapeshifter.regex.ByteMatcher;
import stroom.shapeshifter.regex.BytePattern;
import stroom.shapeshifter.regex.LeadingAnchor;

/// A match expression with everything it needs already worked out.
///
/// The authored [stroom.shapeshifter.config.MatchExpression] says what to match;
/// this says how, with patterns compiled and delimiters already encoded. The match loop should
/// not be deciding anything a compiler could have decided once.
public sealed interface CompiledMatch {

    /// Each group's name by group number — a regex's named group, a tree's label, a part's label —
    /// null where a group has none, entry 0 the whole match; what a watched run reports a match's
    /// groups under (design 44 §2). As long as the match has groups, plus one.
    String[] groupNames();

    /// A pattern tree lowered to one plan (design 38): the regex, and per group the binary cast
    /// a labelled node carried — null where a group is plain bytes. The match is the regex arm's;
    /// the casts are applied to the groups it binds.
    final class Pattern implements CompiledMatch {

        private final Regex regex;
        private final BinaryCast[] casts;
        private final boolean anyCast;

        public Pattern(final BytePattern pattern, final BinaryCast[] casts) {
            this.regex = new Regex(pattern, 0);
            this.casts = casts;
            boolean any = false;
            for (final BinaryCast cast : casts) {
                any |= cast != null;
            }
            this.anyCast = any;
        }

        public Regex regex() {
            return regex;
        }

        /// The cast of a group, or null.
        public BinaryCast cast(final int group) {
            return casts[group];
        }

        /// Whether any group carries a cast — the common case is none, and then nothing is walked.
        public boolean anyCast() {
            return anyCast;
        }

        @Override
        public String[] groupNames() {
            return regex.groupNames();
        }
    }

    /// A match sequence (design 38 §3b): patterns and the three framing verbs, run in order by
    /// the level with no backtracking across parts. Groups number across the parts in order — a
    /// pattern's after its own group 0 dropped, a take's or a read's as one — after the whole sequence's
    /// group 0.
    record Parts(CompiledPart[] parts, int groupCount, String[] groupNames) implements CompiledMatch {

    }

    /// One part of a match sequence.
    sealed interface CompiledPart {

        /// A pattern part; its groups 1.. land at `groupOffset + 1`.. in the sequence's groups.
        record Pattern(CompiledMatch.Pattern pattern, int groupOffset) implements CompiledPart {

        }

        /// A pattern part that is one literal — a bare `tag`, labelled or not — compiled
        /// to the bytes it must find at the cursor and nothing else: no pattern, no matcher, a
        /// byte compare (design 41 §6). The protobuf fixture's fields each begin with a one-byte
        /// tag, and each cost a regex call to read it; a template that does not apply cost one
        /// to find out. `group` is the label's group, or 0 for none.
        record Literal(byte[] bytes, int group) implements CompiledPart {

        }

        /// Consume a length of bytes as the sequence's group `group`.
        record Take(CompiledLength length, int group) implements CompiledPart {

        }

        record Seek(CompiledLength length, boolean absolute) implements CompiledPart {

        }

        /// Read a value at the cursor as the sequence's group `group`, by the cast's own width (design 39).
        record Read(BinaryCast cast, int group) implements CompiledPart {

        }
    }

    /// Where a take's or a seek's amount comes from at run time.
    sealed interface CompiledLength {

        record Literal(int count) implements CompiledLength {

        }

        /// A sequence group matched by an earlier part, read as an integer, less `minus` (design 50 S16).
        ///
        /// @param group the group
        /// @param minus what to take from it
        record Group(int group, int minus) implements CompiledLength {

        }

        /// A variable read as an integer, less `minus` (design 50 S16).
        ///
        /// @param name  the variable
        /// @param minus what to take from it
        record Var(VarName name, int minus) implements CompiledLength {

        }
    }

    /// A compiled pattern, holding its own matcher.
    ///
    /// The matcher is a field, not a lookup — the graph owns its state (D35). Holding one per
    /// node is safe against re-entrant dispatch because a match's groups are copied out before
    /// any body runs; it is also what makes the graph one-execution-at-a-time, which is the
    /// graph's contract.
    ///
    /// Anchoring is decided here, at compile time, from the parser's published
    /// [LeadingAnchor] fact — that contract owns what counts as input-anchored. An
    /// input-anchored pattern is dispatched `ANCHORED`: one attempt at the cursor, instead
    /// of a search of the whole remaining region to prove what that one attempt would have
    /// proved. The baseline measured that difference at 3.6× on `win_sec_xml`
    /// (10-engine-compilation.md §5). The detection is conservative: a pattern it cannot prove
    /// anchored costs a search, never a wrong answer.
    final class Regex implements CompiledMatch {

        private final BytePattern pattern;
        private final int advance;
        private final Anchoring anchoring;
        private final ByteMatcher matcher;

        public Regex(final BytePattern pattern, final int advance) {
            this.pattern = pattern;
            this.advance = advance;
            // The library publishes its parser's conclusion, and for a pattern anchored to the
            // input's or the search's start the anchored and unanchored questions provably
            // agree — so this node asks the cheaper one, and under lax such a pattern does not
            // search past the cursor. No pattern text is inspected on this side of the seam:
            // the fact has one source, and it is the parser's.
            final LeadingAnchor leading = pattern.leadingAnchor();
            this.anchoring = leading == LeadingAnchor.INPUT || leading == LeadingAnchor.SEARCH_START
                    ? Anchoring.ANCHORED
                    : Anchoring.UNANCHORED;
            this.matcher = pattern.matcher();
        }

        /// The compiled pattern.
        public BytePattern pattern() {
            return pattern;
        }

        /// Which group's end the cursor lands on, or 0 for the end of the whole match.
        public int advance() {
            return advance;
        }

        /// How this node asks its question — the library's published fact, not a sniff.
        public Anchoring anchoring() {
            return anchoring;
        }

        /// This node's matcher.
        public ByteMatcher matcher() {
            return matcher;
        }

        @Override
        public String[] groupNames() {
            return pattern.groupNames().toArray(new String[0]);
        }
    }

    /// A delimiter and its friends, encoded to bytes once; escape and the container pair are null when undeclared.
    record Delimiter(byte[] delimiter,
                     byte[] escape,
                     byte[] containerStart,
                     byte[] containerEnd) implements CompiledMatch {

        /// The split's three groups (see [stroom.shapeshifter.engine.match.MatchResult]): the
        /// segment with its delimiter, the raw field, and the field with escapes and container
        /// removed - which is the frame's content, so the segment lies outside it.
        private static final String[] GROUPS = {"segment", "raw", "field"};

        @Override
        public String[] groupNames() {
            return GROUPS;
        }
    }

    /// A path (design 51 §6.1): the records a route reaches in what was dispatched, a map each, its
    /// fields the members named. A level of these is offered the records a reading on the dispatch
    /// read, or those the route reaches in the values it was handed (design 50 §15).
    ///
    /// @param route      the route from what was dispatched to the records
    /// @param keys       each field's key, by group from 1, made once here so that a record's fill
    ///                   allocates none; entry 0 unused
    /// @param groupNames each group's field name, entry 0 the record itself
    /// @param record     whether the template reads group 0, the record itself, which a reader then
    ///                   builds whole (design 52 F3)
    /// @param image      whether the template reads `image()`, the record's text, so that a reader
    ///                   makes one only where it is read
    /// @param copy       whether the template copies its record, so that a reader keeps its events
    ///                   only where it is copied (design 52 §10.2)
    record Path(Route route, TypedValue[] keys, String[] groupNames, boolean record, boolean image,
                boolean copy)
            implements CompiledMatch {

    }

    /// A plain value (design 51 M19), taken whole as group 0 where it is of the kind the template
    /// takes: a string, a number, a boolean or a date, or one of them.
    ///
    /// @param type the one kind taken, or null for any plain value
    record Value(Cast type) implements CompiledMatch {

        @Override
        public String[] groupNames() {
            return new String[1];
        }

        /// Whether the template takes a value handed it.
        ///
        /// @param value what was handed, or null where the content is bytes the input holds
        /// @return whether it is a plain value of the kind taken
        public boolean takes(final TypedValue value) {
            if (type == null) {
                return value != null && !(value instanceof TypedValue.Collection)
                       && !(value instanceof TypedValue.Stream) && !(value instanceof TypedValue.Events);
            }
            return switch (type) {
                case STRING -> value instanceof TypedValue.Bytes;
                case INTEGER -> value instanceof TypedValue.Integer;
                case DOUBLE -> value instanceof TypedValue.Double;
                case NUMBER -> value instanceof TypedValue.Integer || value instanceof TypedValue.Double;
                case BOOLEAN -> value instanceof TypedValue.Bool;
                case DATE -> value instanceof TypedValue.Instant;
            };
        }
    }

    /// Consume everything given.
    record All() implements CompiledMatch {

        @Override
        public String[] groupNames() {
            return new String[1];
        }
    }

    /// The document itself. Never enters the match loop; the run handles it.
    record Source() implements CompiledMatch {

        @Override
        public String[] groupNames() {
            return new String[1];
        }
    }

    /// A template with no match, called by name alone (design 51 M11). Never matches.
    record Named() implements CompiledMatch {

        @Override
        public String[] groupNames() {
            return new String[1];
        }
    }
}
