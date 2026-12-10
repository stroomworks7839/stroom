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

    /// A path through a structured item (design 51 §6.1, M7): a reader's events, a record, or a map
    /// or list the configuration built, dispatched to the template as a value rather than read
    /// from bytes. The route is design 42's, from what was dispatched: a reader's each top-level
    /// value, or the value handed. The root route is that value itself, a list handed being its
    /// elements, as a mode of records has always read one. The fields a template reads are the
    /// labels it names, each a member of what the route reached.
    ///
    /// @param route the route from what was dispatched to the records; [Route#ROOT] where null
    record Path(Route route) implements MatchExpression {

        /// A path, checked: no route is the root.
        ///
        /// @param route the route, or null for the root
        public Path {
            route = route == null ? Route.ROOT : route;
        }
    }

    /// A plain value (design 51 M19): a string, a number, a boolean or a date, dispatched to the
    /// template as it is, of any of those kinds or of one. It takes the whole value as group 0.
    ///
    /// @param type the one kind it takes, or null for any plain value
    record Value(Cast type) implements MatchExpression {
    }
}
