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

/**
 * How a template tests the content in front of it.
 *
 * <p>A successful match always consumes bytes — that is what separates a match from a condition.
 * How many bytes is usually the whole match, but {@link Regex#advance()} can end the consumption
 * at a group boundary instead, which is how a pattern can look further than it eats.
 */
public sealed interface MatchExpression {

    /**
     * A regex, producing capture groups {@code $0}..{@code $N}.
     *
     * @param pattern the pattern, in {@link stroom.shapeshifter.regex.BytePattern}'s dialect
     * @param flags   case and dot-all handling
     * @param advance where the cursor lands after a match: 0 for the end of the whole match, or
     *                {@code N} for the end of group {@code N}. A group that did not participate
     *                in the match cannot place the cursor, so the match falls back to consuming
     *                to the end of the whole match
     */
    record Regex(String pattern, RegexFlags flags, int advance) implements MatchExpression {

        public Regex {
            flags = flags == null ? RegexFlags.none() : flags;
            if (advance < 0) {
                throw new ConfigException("A regex advance cannot be negative: " + advance);
            }
        }
    }

    /** A composition tree (design 38 §2), lowered onto the regex engine at compile time. */
    record Pattern(PatternNode node) implements MatchExpression {

    }

    /**
     * A match as a sequence of parts (design 38 §3b): patterns, and the three framing verbs a
     * binary format needs — take this many bytes, seek to here, read a value here (design 39,
     * D56) — with the amounts coming from labels already matched or from variables. Run in
     * order by the level; nothing backtracks across parts. A one-part sequence is a
     * {@link Pattern}.
     */
    record Parts(List<MatchPart> parts) implements MatchExpression {

        public Parts {
            parts = List.copyOf(parts);
            if (parts.isEmpty()) {
                throw new ConfigException("A match sequence needs at least one part");
            }
        }
    }

    /** One part of a match sequence. */
    sealed interface MatchPart {

        record Pattern(PatternNode node) implements MatchPart {

        }

        /** Consume {@code length} bytes as one group, reachable by {@code label} when it has one. */
        record Take(Length length, String label) implements MatchPart {

        }

        /**
         * Move the cursor by {@code length} bytes — or, when {@code absolute}, to {@code length}
         * from the start.
         */
        record Seek(Length length, boolean absolute) implements MatchPart {

        }

        /**
         * Read a value at the cursor: the cast says how many bytes and what they mean, the
         * value is bound to {@code label} when there is one, and the cursor moves past it
         * (design 39, D56). No pattern runs: a varint, a fixed-width number, a flag or a
         * position is byte arithmetic where it lies.
         */
        record Read(BinaryCast as, String label) implements MatchPart {

            public Read {
                if (as == null) {
                    throw new ConfigException("A read needs a cast: what the bytes at the cursor mean");
                }
            }
        }
    }

    /** Where a take's or a seek's amount comes from. */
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

    /**
     * A separator, with optional escaping and quoting — the CSV case, generalised.
     *
     * @param delimiter      the separator between fields
     * @param escape         a prefix that makes the next character literal, or null
     * @param containerStart opens a region in which the delimiter is literal, or null
     * @param containerEnd   closes that region, or null
     */
    record Delimiter(String delimiter,
                     String escape,
                     String containerStart,
                     String containerEnd) implements MatchExpression {

    }

    /**
     * The document itself, matched exactly once.
     *
     * <p>Its body is split at {@code apply-templates}: what comes before is written once at the
     * start of the stream, what comes after once at the end, and the {@code apply-templates}
     * itself becomes the loop over the input.
     */
    record Source() implements MatchExpression {

    }

    /** Consume everything handed to this template as group 0. Not valid at the root. */
    record All() implements MatchExpression {

    }

    /** Invocable only by name. Never a candidate for {@code apply-templates}. */
    record Named() implements MatchExpression {

    }

    /// A format a library reads (design 42 §2): the template's matches are the records the
    /// format's reader selects, not bytes a pattern finds, and each record's fields are the
    /// match's labelled groups. One variant per format, each with its own fields.
    ///
    /// The fields a template reads are its labels. A template that lists none takes them from
    /// the labels its body and captures name; a list is an assertion of which fields there are
    /// and their group order, and naming a label outside it is refused.
    sealed interface Native extends MatchExpression {

        /// The format's name, as a configuration spells it.
        ///
        /// @return the name, which is the JSON key the variant is written under
        String format();

        /// Whether the format's records are read from bytes as they are stored, never as text: a
        /// binary file has no encoding, and only its bytes whole are one, since a reader may
        /// start from its end.
        ///
        /// @return true for a binary format
        boolean binary();

        /// The route to the records, from where the format starts: each top-level value of JSON,
        /// each row of Parquet, each document's root element of XML.
        ///
        /// @return the route, [Route#ROOT] for the records the format starts with
        Route select();

        /// The fields this template declares.
        ///
        /// @return the names in group order from 1, or empty to take them from the labels read
        List<String> fields();

        /// A match's declared fields, checked: none empty, none twice.
        ///
        /// @param kind   the match's name, for the refusal
        /// @param fields the fields as given, or null for none
        /// @return the fields, unmodifiable
        static List<String> checkedFields(final String kind, final List<String> fields) {
            if (fields == null) {
                return List.of();
            }
            // Checked before the copy, which would refuse a null with no word of which match.
            for (final String field : fields) {
                if (field == null || field.isEmpty()) {
                    throw new ConfigException(capitalised(article(kind)) + " match's field names cannot be empty");
                }
            }
            final List<String> checked = List.copyOf(fields);
            for (int i = 0; i < checked.size(); i++) {
                if (checked.indexOf(checked.get(i)) != i) {
                    throw new ConfigException(capitalised(article(kind)) + " match names field '" + checked.get(i)
                                              + "' twice");
                }
            }
            return checked;
        }

        /// A kind's name with its article, as a message says it: "an xml", since its name is said
        /// as its letters, and "a json", "a parquet", "a record".
        ///
        /// @param kind the kind's name, as a configuration spells it
        /// @return the name after "a" or "an"
        static String article(final String kind) {
            return ("xml".equals(kind) ? "an " : "a ") + kind;
        }

        // The phrase starting a sentence
        private static String capitalised(final String phrase) {
            return Character.toUpperCase(phrase.charAt(0)) + phrase.substring(1);
        }

        /// JSON, each record a value the route reaches (design 42 §2, ruling 8: a route, never a
        /// query), from each top-level value in turn (ruling P2).
        ///
        /// @param select the route to the records, or [Route#ROOT] (or null) for each top-level
        ///               value itself
        /// @param fields the fields declared, or empty to take them from the labels read
        record Json(Route select, List<String> fields) implements Native {

            public Json {
                select = select == null ? Route.ROOT : select;
                fields = checkedFields("json", fields);
            }

            @Override
            public String format() {
                return "json";
            }

            @Override
            public boolean binary() {
                return false;
            }
        }

        /// Parquet, each record a row, or a value the route reaches within each row (design 42
        /// §9d, ruling PQ1): a struct column is reached as a JSON object's member is, and a list
        /// column's elements as an array's, so the route's grammar is JSON's. A row is always a
        /// struct, so a route starts with a column's name. The fields are members of the value
        /// selected: with no route, they are the row's columns; with one, they are members of
        /// what it reaches, and the column the reader decodes is the route's first step.
        ///
        /// @param select the route within each row, or [Route#ROOT] (or null) for each row itself
        /// @param fields the fields declared, or empty to take them from the labels read
        /// @throws ConfigException where the route starts with an element, which no row has
        record Parquet(Route select, List<String> fields) implements Native {

            public Parquet {
                select = select == null ? Route.ROOT : select;
                if (!select.isRoot() && !(select.steps().get(0) instanceof Route.Step.Member)) {
                    throw new ConfigException("A parquet route starts with a column's name, since a row is "
                                              + "never a list: " + select.text());
                }
                fields = checkedFields("parquet", fields);
            }

            @Override
            public String format() {
                return "parquet";
            }

            @Override
            public boolean binary() {
                // Read from its footer, at the file's end (design 42 §9d step 2d)
                return true;
            }
        }

        /// XML, each record a value the route reaches within each document's root element, the
        /// documents read in turn (design 42 §9e, rulings X2–X4). An element is a map: its
        /// attributes members named `@` and their name, its child elements members by their name,
        /// a list where the name repeats; so the route's grammar is JSON's, and `[*]` over a value
        /// that is no list is that one value. A name is an element's or attribute's local name
        /// (X7): one with a prefix is refused, in a field or a route, so that a later ruling can
        /// give it a meaning.
        ///
        /// @param select the route within each root element, or [Route#ROOT] (or null) for each
        ///               root element itself
        /// @param fields the fields declared, or empty to take them from the labels read
        /// @throws ConfigException where a field or a step of the route names a prefixed name, or the
        ///                         route goes on past an attribute or `#text`, which hold no members
        record Xml(Route select, List<String> fields) implements Native {

            public Xml {
                select = select == null ? Route.ROOT : select;
                boolean text = false;
                for (final Route.Step step : select.steps()) {
                    if (text && (step instanceof Route.Step.Member
                                 || step instanceof final Route.Step.Index index && index.index() != 0)) {
                        throw new ConfigException("An xml route reaches nothing past an attribute or an "
                                                  + "element's #text, which are text and hold no members: "
                                                  + select.text());
                    }
                    if (step instanceof final Route.Step.Member member) {
                        unprefixed(member.name(), "route " + select.text());
                        text = member.name().startsWith("@") || "#text".equals(member.name());
                    }
                }
                fields = checkedFields("xml", fields);
                for (final String field : fields) {
                    unprefixed(field, "fields");
                }
            }

            @Override
            public String format() {
                return "xml";
            }

            @Override
            public boolean binary() {
                // Text, decoded by the feed's encoding as every text format is (X6)
                return false;
            }

            // A local name, which has no ':' (X7)
            private static void unprefixed(final String name, final String where) {
                if (name.indexOf(':') >= 0) {
                    throw new ConfigException("An xml match names elements and attributes by their local name, "
                                              + "without a prefix, so '" + name + "' in its " + where
                                              + " names nothing: write it without the prefix");
                }
            }
        }
    }

    /// A record: a map a reader filled or a configuration built, dispatched to the template as a
    /// value rather than read from bytes (design 42 §2). The same template whatever the map's
    /// origin, so no format is named. Its fields are its labels, the map's members of those names,
    /// as a native template's are.
    ///
    /// @param fields the fields declared, or empty to take them from the labels read
    record Record(List<String> fields) implements MatchExpression {

        public Record {
            fields = Native.checkedFields("record", fields);
        }
    }
}
