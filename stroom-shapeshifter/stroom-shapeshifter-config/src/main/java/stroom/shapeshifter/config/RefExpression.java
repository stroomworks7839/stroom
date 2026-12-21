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

import java.util.List;

/// A value built from captures and literal text — the configuration's expression language.
///
/// An expression is a sequence of parts, concatenated. A part is either literal text or a
/// reference to a capture: a group of the match being processed, or a group of some named
/// variable captured earlier and possibly further up the tree.
///
/// In modern configurations these are built structurally, by an editor, and never parsed from
/// text. The `$0`, `$var$1` syntax survives only in DS3 XML, and is parsed during
/// import — see the `ds3` package.
///
/// @param parts the parts, concatenated in order
public record RefExpression(List<RefPart> parts) {

    public RefExpression {
        parts = parts == null ? List.of() : List.copyOf(parts);
    }

    /// An expression that is nothing but literal text.
    public static RefExpression text(final String text) {
        return new RefExpression(List.of(new RefPart.Text(text)));
    }

    /// An expression that is one group of the current match.
    public static RefExpression group(final int group) {
        return new RefExpression(List.of(new RefPart.Capture(null, group, null)));
    }

    /// True if this expression is a single literal.
    public boolean isText() {
        return parts.size() == 1 && parts.get(0) instanceof RefPart.Text;
    }

    /// The name this is, when it is exactly a bare read of one — no index, no other part — else
    /// null. A bare name is what a collection site means by its target (design 35 §5).
    public String bareName() {
        // The group and the label matter: a bare name reads back as group 0 of the name
        // (ReferenceJson.nameRef), so spelling "v" for group 1 of v would lose the 1 — a
        // silently lossy round-trip through the short form. Found by the editor's own spelling
        // work (design 44 §5u); no fixture writes such a reference, which is why it had never
        // shown.
        return parts.size() == 1
               && parts.get(0) instanceof RefPart.Capture capture
               && capture.varId() != null && capture.matchIndex() == null
               && capture.group() == 0 && capture.label() == null
                ? capture.varId()
                : null;
    }

    /// One part of a [RefExpression].
    public sealed interface RefPart permits RefPart.Capture, RefPart.Text, RefPart.Accessor, RefPart.Counter {

        /// A reference to a captured value.
        ///
        /// @param varId      the named variable to read from, or null for the current match
        /// @param group      the capture group; 0 is the whole match
        /// @param matchIndex which of a multi-valued variable's entries to read, or null for the
        ///                   most recent
        record Capture(String varId, int group, MatchIndex matchIndex, String label) implements RefPart {

            // Spelt out because GWT 2.13 loses the body of an implicit canonical constructor that
            // another constructor delegates to, and fails compiling the delegation (design 43 §2).
            public Capture {
            }

            /// A group by number, or a variable.
            public Capture(final String varId, final int group, final MatchIndex matchIndex) {
                this(varId, group, matchIndex, null);
            }

            /// A labelled group of the current match, by name (design 38 §4).
            public static Capture label(final String label) {
                return new Capture(null, 0, null, label);
            }
        }

        /// Literal text.
        record Text(String value) implements RefPart {

        }

        /// A function over a collection, in an expression (design 35 §5's accessors and folds,
        /// named after XPath 3.1's `array:` and `map:` libraries): `get`,
        /// `size`, `contains`, `last`, `head`, `keys`,
        /// `values`, `sum`, `avg`, `min`, `max`, `each`, `find`, the first entry whose member has a
        /// value (design 52 G2), and `children`, an element's children, each a map of one member, in the
        /// order they came where its reader kept it (G3); and over bytes, held or over a source
        /// (design 50 S11, design 51 M5), `size` their length, `slice` a part of them and
        /// `bytes` the bytes themselves, read within a limit. Nothing here mutates; a mutation is a
        /// statement in a body.
        ///
        /// @param of     the collection or bytes, as a reference — a declared name, or another
        ///               accessor, which is how nesting is read one level at a time
        /// @param key    `get`'s position or key, `contains`'s value, `slice`'s start and `find`'s
        ///               member, else null
        /// @param orElse `get`'s default when there is no such entry, or null
        /// @param as     `min` and `max`'s ordering cast, or null for string form
        /// @param length `slice`'s length, or null for the rest of the bytes
        /// @param limit  `bytes`' limit, the most bytes it reads (S10), else null
        /// @param value  `find`'s value, which the member it names has in the entry it finds, else null
        record Accessor(Kind kind, RefExpression of, RefExpression key, RefExpression orElse, Cast as,
                        RefExpression length, java.lang.Integer limit, RefExpression value)
                implements RefPart {

            public Accessor {
                if (kind == null || of == null || of.parts().isEmpty()) {
                    throw new ConfigException("An accessor needs a kind and a collection to read");
                }
                if ((kind == Kind.GET || kind == Kind.CONTAINS || kind == Kind.SLICE || kind == Kind.FIND)
                    == (key == null)) {
                    throw new ConfigException(kind.spelling() + (key == null
                            ? kind == Kind.SLICE ? " needs a from" : " needs a key"
                            : " takes no key"));
                }
                if ((kind == Kind.FIND) == (value == null)) {
                    throw new ConfigException(kind.spelling() + (value == null
                            ? " needs the value its member has"
                            : " takes no value"));
                }
                if (length != null && kind != Kind.SLICE) {
                    throw new ConfigException(kind.spelling() + " takes no length");
                }
                if ((kind == Kind.BYTES) == (limit == null)) {
                    throw new ConfigException(kind.spelling() + (limit == null ? " needs a limit" : " takes no limit"));
                }
                if (limit != null && limit < 0) {
                    throw new ConfigException("bytes' limit is a count of bytes, not " + limit);
                }
                if (orElse != null && kind != Kind.GET) {
                    throw new ConfigException(kind.spelling() + " takes no default");
                }
                if (as != null && kind != Kind.MIN && kind != Kind.MAX) {
                    throw new ConfigException(kind.spelling() + " takes no as");
                }
            }

            /// An accessor, with no value to find.
            ///
            /// @param kind   what it asks
            /// @param of     the collection or bytes
            /// @param key    `get`'s position or key, `contains`'s value and `slice`'s start, else null
            /// @param orElse `get`'s default, or null
            /// @param as     `min` and `max`'s ordering cast, or null
            /// @param length `slice`'s length, or null
            /// @param limit  `bytes`' limit, else null
            public Accessor(final Kind kind, final RefExpression of, final RefExpression key,
                            final RefExpression orElse, final Cast as, final RefExpression length,
                            final java.lang.Integer limit) {
                this(kind, of, key, orElse, as, length, limit, null);
            }

            /// The first entry of a list whose member has a value (design 52 G2): XPath's
            /// `data[@name = 'X']`, as `find(data, "@name", "X")`.
            ///
            /// @param of     the list, or a value that is a list of one
            /// @param member the member's name
            /// @param value  the value it has
            /// @return the accessor
            public static Accessor find(final RefExpression of, final RefExpression member,
                                        final RefExpression value) {
                return new Accessor(Kind.FIND, of, member, null, null, null, null, value);
            }

            /// An accessor of a collection, with nothing of bytes'.
            ///
            /// @param kind   what it asks
            /// @param of     the collection
            /// @param key    `get`'s position or key and `contains`'s value, else null
            /// @param orElse `get`'s default, or null
            /// @param as     `min` and `max`'s ordering cast, or null
            public Accessor(final Kind kind, final RefExpression of, final RefExpression key,
                            final RefExpression orElse, final Cast as) {
                this(kind, of, key, orElse, as, null, null);
            }

            /// The accessors and folds, each with the spelling a configuration uses. `each` reads
            /// a value as its entries, XPath's one or many: a list is itself, any other value a
            /// list of one, and nothing is nothing (design 52 F4). `find` reads its entries so too.
            public enum Kind {
                GET, SIZE, CONTAINS, LAST, HEAD, KEYS, VALUES, EACH, SUM, AVG, MIN, MAX, SLICE, BYTES, FIND,
                CHILDREN;

                public String spelling() {
                    return name().toLowerCase(java.util.Locale.ROOT);
                }

                /// Whether the accessor reads its value as bytes (design 50 S11): its size, a slice of
                /// it, or its bytes.
                ///
                /// @return whether it does
                public boolean readsBytes() {
                    return this == SIZE || this == SLICE || this == BYTES;
                }
            }
        }

        /// One of the engine's functions — `matchCount()`, `index()` and the rest
        /// (design 35 §6) — with an index rule for the one that answers a sequence.
        record Counter(EngineFunction counter, MatchIndex matchIndex) implements RefPart {

            public Counter {
                if (counter == null) {
                    throw new ConfigException("A function part needs one of: " + EngineFunction.spellings());
                }
            }
        }
    }

    /// Which entry of a multi-valued variable a reference means.
    ///
    /// A variable captured inside a repeating match accumulates one value per match, so a
    /// reference to it has to say which. Absolute (`[3]`), relative to the current match
    /// (`[+1]`), the last populated entry, or an index read from another variable at
    /// runtime — which is how the engine's own `matchCount()` threads a parent's position
    /// into a child's lookup.
    ///
    /// @param index    the index, ignored when `varRef` is set
    /// @param isOffset whether `index` is relative to the current match rather than absolute
    /// @param isLast   whether this means the last populated entry, ignoring `index`
    /// @param varRef   a variable whose value is the index, or null
    /// @param counter  one of the engine's functions whose value is the index, or null; at most
    ///                 one of `varRef` and `counter` is set
    public record MatchIndex(int index, boolean isOffset, boolean isLast, String varRef,
                             EngineFunction counter) {

        public MatchIndex {
            if (varRef != null && counter != null) {
                throw new ConfigException("An index rule reads its index from a variable or from a"
                        + " function, not both: '" + varRef + "' and " + counter.spelling());
            }
        }
    }
}
