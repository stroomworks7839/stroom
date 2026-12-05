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

package stroom.shapeshifter.config;

import stroom.shapeshifter.config.Template.RegexFlags;

import java.util.List;

/// How a template tests the content in front of it.
///
/// A successful match always consumes bytes — that is what separates a match from a condition.
/// How many bytes is usually the whole match, but [Regex#advance()] can end the consumption
/// at a group boundary instead, which is how a pattern can look further than it eats.
public sealed interface MatchExpression {

    /// A regex, producing capture groups `$0`..`$N`.
    ///
    /// @param pattern the pattern, in [stroom.shapeshifter.regex.BytePattern]'s dialect
    /// @param flags   case and dot-all handling
    /// @param advance where the cursor lands after a match: 0 for the end of the whole match, or
    ///                `N` for the end of group `N`. A group that did not participate
    ///                in the match cannot place the cursor, so the match falls back to consuming
    ///                to the end of the whole match
    record Regex(String pattern, RegexFlags flags, int advance) implements MatchExpression {

        public Regex {
            flags = flags == null ? RegexFlags.none() : flags;
            if (advance < 0) {
                throw new ConfigException("A regex advance cannot be negative: " + advance);
            }
        }
    }

    /// A composition tree (design 38 §2), lowered onto the regex engine at compile time.
    record Pattern(PatternNode node) implements MatchExpression {

    }

    /// A match as a sequence of parts (design 38 §3b): patterns, and the three framing verbs a
    /// binary format needs — take this many bytes, seek to here, read a value here (design 39,
    /// D56) — with the amounts coming from labels already matched or from variables. Run in
    /// order by the level; nothing backtracks across parts. A one-part sequence is a
    /// [Pattern].
    record Parts(List<MatchPart> parts) implements MatchExpression {

        public Parts {
            parts = List.copyOf(parts);
            if (parts.isEmpty()) {
                throw new ConfigException("A match sequence needs at least one part");
            }
        }
    }

    /// One part of a match sequence.
    sealed interface MatchPart {

        record Pattern(PatternNode node) implements MatchPart {

        }

        /// Consume `length` bytes as one group, reachable by `label` when it has one.
        record Take(Length length, String label) implements MatchPart {

        }

        /// Move the cursor by `length` bytes — or, when `absolute`, to `length`
        /// from the start.
        record Seek(Length length, boolean absolute) implements MatchPart {

        }

        /// Read a value at the cursor: the cast says how many bytes and what they mean, the
        /// value is bound to `label` when there is one, and the cursor moves past it
        /// (design 39, D56). No pattern runs: a varint, a fixed-width number, a flag or a
        /// position is byte arithmetic where it lies.
        record Read(BinaryCast as, String label) implements MatchPart {

            public Read {
                if (as == null) {
                    throw new ConfigException("A read needs a cast: what the bytes at the cursor mean");
                }
            }
        }
    }

    /// Where a take's or a seek's amount comes from.
    sealed interface Length {

        record Literal(int count) implements Length {

        }

        /// A label matched by an earlier part, read as an integer, less `minus`: a length that
        /// counts its own header, as a JPEG segment's counts its two bytes (design 50 S16).
        ///
        /// @param label the label
        /// @param minus what to take from it, none fewer than 0
        record Label(String label, int minus) implements Length {

            /// @throws ConfigException where `minus` is negative
            public Label {
                if (minus < 0) {
                    throw new ConfigException("A length's minus is the bytes it takes away, not " + minus);
                }
            }

            /// A label read as it is.
            ///
            /// @param label the label
            public Label(final String label) {
                this(label, 0);
            }
        }

        /// A variable, read as an integer, less `minus` (design 50 S16).
        ///
        /// @param name  the variable
        /// @param minus what to take from it, none fewer than 0
        record Var(String name, int minus) implements Length {

            /// @throws ConfigException where `minus` is negative
            public Var {
                if (minus < 0) {
                    throw new ConfigException("A length's minus is the bytes it takes away, not " + minus);
                }
            }

            /// A variable read as it is.
            ///
            /// @param name the variable
            public Var(final String name) {
                this(name, 0);
            }
        }
    }

    /// A separator, with optional escaping and quoting — the CSV case, generalised.
    ///
    /// @param delimiter      the separator between fields
    /// @param escape         a prefix that makes the next character literal, or null
    /// @param containerStart opens a region in which the delimiter is literal, or null
    /// @param containerEnd   closes that region, or null
    record Delimiter(String delimiter,
                     String escape,
                     String containerStart,
                     String containerEnd) implements MatchExpression {

    }

    /// The document itself, matched exactly once.
    ///
    /// Its body is split at `apply-templates`: what comes before is written once at the
    /// start of the stream, what comes after once at the end, and the `apply-templates`
    /// itself becomes the loop over the input.
    record Source() implements MatchExpression {

    }

    /// Consume everything handed to this template as group 0. Not valid at the root.
    record All() implements MatchExpression {

    }

    /// Invocable only by name. Never a candidate for `apply-templates`.
    record Named() implements MatchExpression {

    }

    /// A record: a map a reader filled or a configuration built, dispatched to the template as a
    /// value rather than read from bytes (design 42 §2, design 50 §15). The same template whatever
    /// the map's origin, so no format is named: the format is read on the apply-templates that
    /// dispatches to it. Its fields are its labels, the map's members of those names.
    ///
    /// The fields a template reads are its labels. A template that lists none takes them from the
    /// labels its body and captures name; a list is an assertion of which fields there are and
    /// their group order, and naming a label outside it is refused.
    ///
    /// @param fields the fields declared, or empty to take them from the labels read
    /// @throws ConfigException where a field is empty or named twice
    record Record(List<String> fields) implements MatchExpression {

        public Record {
            fields = checked(fields);
        }

        // The fields as given, checked before the copy, which would refuse a null with no word of
        // which match: none empty, none twice
        private static List<String> checked(final List<String> fields) {
            if (fields == null) {
                return List.of();
            }
            for (final String field : fields) {
                if (field == null || field.isEmpty()) {
                    throw new ConfigException("A record match's field names cannot be empty");
                }
            }
            final List<String> checked = List.copyOf(fields);
            for (int i = 0; i < checked.size(); i++) {
                if (checked.indexOf(checked.get(i)) != i) {
                    throw new ConfigException("A record match names field '" + checked.get(i) + "' twice");
                }
            }
            return checked;
        }
    }
}
