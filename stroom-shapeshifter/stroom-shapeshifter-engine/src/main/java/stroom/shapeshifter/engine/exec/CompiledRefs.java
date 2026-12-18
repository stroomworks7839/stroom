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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.EngineVars;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.engine.format.ElementMembers;
import stroom.shapeshifter.engine.graph.CompiledIndex;
import stroom.shapeshifter.engine.graph.CompiledRef;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import java.io.ByteArrayOutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/// Resolving compiled references — [Refs] with the interpretation already done.
///
/// Two ways in: [#write] streams parts through the seam, [#resolve] builds the
/// value; and **empty is absent**, as it is for [Refs]. The difference is what no longer happens per
/// call: literal text is a value made at compile time, written as its own array by a UTF-8
/// sink (design 25), and the shape of the expression is a dispatch, not a walk.
///
/// Two resolvers stay, and after design 30 phase 5 the second one is the design's last loose
/// end rather than a deferred optimisation. Bodies and capture bindings resolve compiled
/// references here, by **slot**; `ConditionEvaluator` still resolves the authored expression
/// through `Refs`, by **name**. That was deferred on a measurement — design 10 §2's open
/// performance row, at 0.4% to 0.7% (design 27 §2.7, E39) — and the measurement still holds. What
/// changed is that it is now the only run-time name lookup left whose key the compiler knew:
/// 19,440 per operation on `apache_httpd`, 8,792 on `log_sessions`. Design 30 §6
/// phase 6 is the proposal, and its argument is the count rather than the clock.
final class CompiledRefs {

    /// "The last value there is", which a list answers from its own contents and a scalar
    /// answers by having only one. Outside any list's index range by construction.
    private static final int LAST = Integer.MIN_VALUE;

    private CompiledRefs() {
    }

    /// Write a reference to the sink.
    ///
    /// @return true if anything was written
    static boolean write(final CompiledRef ref,
                         final MatchResult match,
                         final int matchCount,
                         final VarRegistry vars,
                         final Output out) {
        // The four arms that are hot on some row — bytes, a group, a variable, and a composite
        // of them — in a dispatcher under the JIT's hot-method size, so this inlines into the
        // body interpreter; the three that are hot nowhere are behind one call. The arms were
        // chosen from a per-row census of what a write dispatches on (design 37 §8): an earlier
        // cut put the composite behind the default and lost regex_lines 20%, because a fifth to
        // a quarter of that row's writes are composites and each went through two dispatches.
        switch (ref) {
            case final CompiledRef.Bytes bytes -> {
                if (bytes.value().isEmpty()) {
                    return false;
                }
                out.write(bytes.value());
                return true;
            }
            case final CompiledRef.LocalGroup group -> {
                final TypedValue value = match.group(group.group());
                if (value == null || value.isEmpty()) {
                    return false;
                }
                out.write(value);
                return true;
            }
            case final CompiledRef.RemoteVar remote -> {
                final TypedValue value = lookup(remote, matchCount, vars);
                if (absent(value)) {
                    return false;
                }
                out.write(value);
                return true;
            }
            case final CompiledRef.Composite composite -> {
                boolean wrote = false;
                for (final CompiledRef part : composite.parts()) {
                    wrote |= write(part, match, matchCount, vars, out);
                }
                return wrote;
            }
            default -> {
                return writeRare(ref, match, matchCount, vars, out);
            }
        }
    }

    /// The arms no row is hot on: nothing, a counter, an accessor.
    private static boolean writeRare(final CompiledRef ref,
                                     final MatchResult match,
                                     final int matchCount,
                                     final VarRegistry vars,
                                     final Output out) {
        final TypedValue value = switch (ref) {
            case final CompiledRef.Empty ignored -> null;
            case final CompiledRef.Context context -> lookup(context, match, matchCount, vars);
            case final CompiledRef.Accessor accessor -> accessor(accessor, match, matchCount, vars);
            case final CompiledRef.Bytes ignored -> throw new IllegalStateException("hot arm");
            case final CompiledRef.LocalGroup ignored -> throw new IllegalStateException("hot arm");
            case final CompiledRef.RemoteVar ignored -> throw new IllegalStateException("hot arm");
            case final CompiledRef.Composite ignored -> throw new IllegalStateException("hot arm");
        };
        if (absent(value)) {
            return false;
        }
        out.write(value);
        return true;
    }

    static TypedValue resolveValue(final CompiledRef ref,
                                   final MatchResult match,
                                   final int matchCount,
                                   final VarRegistry vars) {
        // The same shape as write, for the same reason (design 37 §8, 7b): the four arms hot on
        // some row inline here — a group is every read on regex_lines, a variable most of
        // apache_httpd's and win_sec's, a composite a fifth of ausearch's, bytes a fifth of
        // win_sec's — and the composite's buffer loop is behind a call so the dispatcher stays
        // under the hot-method size; the three arms hot nowhere are behind one call too.
        switch (ref) {
            case final CompiledRef.LocalGroup group -> {
                final TypedValue value = match.group(group.group());
                return value == null || value.isEmpty() ? null : value;
            }
            case final CompiledRef.RemoteVar remote -> {
                final TypedValue value = lookup(remote, matchCount, vars);
                return absent(value) ? null : value;
            }
            case final CompiledRef.Composite composite -> {
                return resolveComposite(composite, match, matchCount, vars);
            }
            case final CompiledRef.Bytes bytes -> {
                return bytes.value().isEmpty() ? null : bytes.value();
            }
            default -> {
                return resolveRare(ref, match, matchCount, vars);
            }
        }
    }

    private static TypedValue resolveComposite(final CompiledRef.Composite composite,
                                               final MatchResult match,
                                               final int matchCount,
                                               final VarRegistry vars) {
        final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        boolean any = false;
        for (final CompiledRef part : composite.parts()) {
            final TypedValue resolved = resolveValue(part, match, matchCount, vars);
            if (resolved != null) {
                buffer.writeBytes(resolved.asUtf8());
                any = true;
            }
        }
        return any ? TypedValue.utf8(buffer.toByteArray()) : null;
    }

    /// The arms no row is hot on: nothing, a counter, an accessor.
    private static TypedValue resolveRare(final CompiledRef ref,
                                          final MatchResult match,
                                          final int matchCount,
                                          final VarRegistry vars) {
        final TypedValue value = switch (ref) {
            case final CompiledRef.Empty ignored -> null;
            case final CompiledRef.Context context -> lookup(context, match, matchCount, vars);
            case final CompiledRef.Accessor accessor -> accessor(accessor, match, matchCount, vars);
            case final CompiledRef.Bytes ignored -> throw new IllegalStateException("hot arm");
            case final CompiledRef.LocalGroup ignored -> throw new IllegalStateException("hot arm");
            case final CompiledRef.RemoteVar ignored -> throw new IllegalStateException("hot arm");
            case final CompiledRef.Composite ignored -> throw new IllegalStateException("hot arm");
        };
        return absent(value) ? null : value;
    }

    /// The value of a reference as UTF-8 bytes, or null if it resolves to nothing.
    static byte[] resolve(final CompiledRef ref,
                          final MatchResult match,
                          final int matchCount,
                          final VarRegistry vars) {
        final TypedValue value = resolveValue(ref, match, matchCount, vars);
        return value == null ? null : value.asUtf8();
    }

    /// The value of a reference as text, or null.
    static String resolveText(final CompiledRef ref,
                              final MatchResult match,
                              final int matchCount,
                              final VarRegistry vars) {
        final byte[] bytes = resolve(ref, match, matchCount, vars);
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    /// "Empty is absent" — for a scalar. An empty collection is a value: a list with nothing
    /// in it is what an append adds to, and what `size` counts as zero.
    private static boolean absent(final TypedValue value) {
        return value == null || (!(value instanceof TypedValue.Collection) && value.isEmpty());
    }

    /// One value out of a list, under an index rule already resolved to a 1-based position.
    ///
    /// "The last" is the last element (design 35 §8): a failed capture appended absence to
    /// keep positions aligned, and a read that walked back past it would be returning a value
    /// from a position the data did not fill. No rule at all means the list itself: a reference
    /// denotes a collection (design 35 §5), and `last(l)` is the read that used to be bare.
    private static TypedValue indexed(final TypedValue.List list, final Integer index) {
        if (index == null) {
            return list;
        }
        if (index == LAST) {
            return list.last();
        }
        return list.get(index - 1);
    }

    /// A scalar under the same rule: one value, which a reference reads when it asks for the
    /// latest, the last, this match's or the first, and reads nothing when it names another
    /// position — what indexing past a single-valued store did before design 35 phase 3.
    private static TypedValue scalar(final TypedValue value, final Integer index, final int matchCount) {
        return index == null || index == LAST || index == matchCount || index == 1 ? value : null;
    }

    /// The three index forms that need no variable.
    private static Integer rule(final int index,
                                final boolean isOffset,
                                final boolean isLast,
                                final int matchCount) {
        if (isLast) {
            return LAST;
        }
        return isOffset ? matchCount + index : index;
    }

    /// The value a name holds for a read with no index: a list's last element, a scalar itself.
    private static TypedValue latest(final TypedValue value) {
        return value instanceof final TypedValue.List list ? list.last() : value;
    }

    /// The whole number a value holds, for the index rule that reads one at run time.
    ///
    /// Absent or non-numeric reads as **the first match**: the conservative answer, since
    /// match indexes count from one.
    private static int number(final TypedValue value) {
        if (value != null) {
            final Double count = value.asNumber();
            if (count != null && count >= 0) {
                return (int) (double) count;
            }
        }
        return 1;
    }

    /// A variable's value by slot, group and index rule, or null.
    ///
    /// No name is resolved here and no map is consulted: the slot was decided when the
    /// reference compiled (design 30 phase 5).
    private static TypedValue lookup(final CompiledRef.RemoteVar remote,
                                     final int matchCount,
                                     final VarRegistry vars) {
        // A scalar read with no index rule is the read the engine makes most, and this is kept
        // small enough to inline everywhere it is made (design 33 §11 E, and the 2026-09-14
        // reading: at 89 bytes it stopped, and the capture-heavy rows paid).
        final TypedValue value = vars.get(remote.varId());
        return value != null && remote.matchIndex() == null && !(value instanceof TypedValue.Collection)
                ? value
                : lookupIndexed(remote, value, matchCount, vars);
    }

    /// The rest of a variable read: an index rule, a collection, or an unset slot.
    private static TypedValue lookupIndexed(final CompiledRef.RemoteVar remote,
                                            final TypedValue value,
                                            final int matchCount,
                                            final VarRegistry vars) {
        // Nothing to index is nothing to resolve the rule for — except for a declared
        // collection nothing has filled, which read whole is the empty one of its type: what an
        // append adds to and what size counts as zero.
        if (value == null) {
            return remote.matchIndex() == null ? emptyDeclared(remote, vars) : null;
        }
        final Integer index = index(remote.matchIndex(), matchCount, vars);
        if (value instanceof final TypedValue.List list) {
            return indexed(list, index);
        }
        // A map or a set has no positions: a bare reference is the collection, an index nothing.
        return value instanceof TypedValue.Collection
                ? (index == null ? value : null)
                : scalar(value, index, matchCount);
    }

    /// A function over a collection (design 35 §5), typed one level deep: the collection is
    /// whatever the reference reached, and a kind that does not apply to it answers absent.
    private static TypedValue accessor(final CompiledRef.Accessor accessor,
                                       final MatchResult match,
                                       final int matchCount,
                                       final VarRegistry vars) {
        final TypedValue of = resolveValue(accessor.of(), match, matchCount, vars);
        if (accessor.kind() == RefExpression.RefPart.Accessor.Kind.EACH) {
            return each(of);
        }
        if (accessor.kind() == RefExpression.RefPart.Accessor.Kind.FIND) {
            return find(of, resolveValue(accessor.key(), match, matchCount, vars),
                    resolveValue(accessor.value(), match, matchCount, vars));
        }
        if (of instanceof final TypedValue.Stream stream) {
            return stream(accessor, stream, match, matchCount, vars);
        }
        if (accessor.bytes() && of instanceof final TypedValue.Bytes held) {
            return held(accessor, held, match, matchCount, vars);
        }
        final TypedValue.Collection collection = of instanceof final TypedValue.Collection reached
                ? reached
                : emptyDeclared(accessor.of(), vars);
        if (collection == null) {
            // Nothing there — a lookup that missed, a nested get into a scalar. A count of
            // nothing is zero and nothing contains nothing, as sum(()) is zero; every other
            // question about nothing has no answer.
            return switch (accessor.kind()) {
                case SIZE, SUM -> new TypedValue.Integer(0);
                case CONTAINS -> new TypedValue.Bool(false);
                default -> null;
            };
        }
        return switch (accessor.kind()) {
            case GET -> {
                final TypedValue key = resolveValue(accessor.key(), match, matchCount, vars);
                final TypedValue found = switch (collection) {
                    case final TypedValue.List list -> {
                        final Long position = key == null ? null : key.asInteger();
                        yield position == null ? null : list.get((int) (long) position - 1);
                    }
                    case final TypedValue.Map map -> map.get(key);
                    case final TypedValue.Set ignored -> null;
                };
                yield found != null || accessor.orElse() == null
                        ? found
                        : resolveValue(accessor.orElse(), match, matchCount, vars);
            }
            case SIZE -> new TypedValue.Integer(collection.size());
            case CONTAINS -> {
                final TypedValue key = resolveValue(accessor.key(), match, matchCount, vars);
                final boolean has = switch (collection) {
                    case final TypedValue.List list -> list.contains(key);
                    case final TypedValue.Map map -> map.contains(key);
                    case final TypedValue.Set set -> set.contains(key);
                };
                yield new TypedValue.Bool(has);
            }
            case LAST -> collection instanceof final TypedValue.List list ? list.last() : null;
            case HEAD -> collection instanceof final TypedValue.List list ? list.get(0) : null;
            case KEYS -> collection instanceof final TypedValue.Map map ? map.keys() : null;
            case CHILDREN -> collection instanceof final TypedValue.Map map ? children(map) : null;
            case VALUES -> switch (collection) {
                case final TypedValue.Map map -> map.values();
                case final TypedValue.Set set -> set.values();
                case final TypedValue.List ignored -> null;
            };
            case SUM, AVG, MIN, MAX -> Folds.fold(accessor.kind(), members(collection), accessor.as());
            // A stream's: a collection has neither
            case SLICE, BYTES -> null;
            case EACH, FIND -> throw new IllegalStateException(accessor.kind().spelling()
                                                               + " is answered before a collection is asked");
        };
    }

    /// An element's children, XPath's `*` (design 52 G3): each a map of one member, its name to its
    /// value, in the order they came where the reader kept it, and grouped by name, as the map holds
    /// them, where it did not. An element's attributes and its `#text` are members, not children,
    /// and a name repeated is a child each time. Any other map's members are its children, in its
    /// own order, a list among them one child.
    private static TypedValue children(final TypedValue.Map map) {
        final java.util.List<TypedValue> order = map.order();
        if (order != null) {
            return inOrder(map, order);
        }
        final TypedValue.List children = new TypedValue.List();
        if (!map.isElement()) {
            map.forEach((key, value) -> children.append(child(key, value)));
            return children;
        }
        map.forEach((key, value) -> {
            if (!ElementMembers.isChild(key.asString())) {
                return;
            }
            // X2 makes a repeated name a list, each of whose entries is a child
            appendFrom(children, key, value, 0);
        });
        return children;
    }

    // A member's children from a place on: each entry of a list from it, or the one value where the
    // place is the first. An absent entry, or an absent value, is no child.
    private static void appendFrom(final TypedValue.List children,
                                   final TypedValue name,
                                   final TypedValue value,
                                   final int from) {
        if (value instanceof final TypedValue.List repeated) {
            for (int i = from; i < repeated.size(); i++) {
                if (repeated.get(i) != null) {
                    children.append(child(name, repeated.get(i)));
                }
            }
        } else if (from == 0 && value != null) {
            children.append(child(name, value));
        }
    }

    // An element's children in the order they came: each name the next of its children, the one
    // value where the name did not repeat, the next of its list where it did (X2). A variable's copy
    // is the author's to change: a name since removed or shortened has no child there, and what a
    // body has added since, beyond what the order says, comes after it, grouped by name.
    private static TypedValue inOrder(final TypedValue.Map map, final java.util.List<TypedValue> order) {
        final TypedValue.List children = new TypedValue.List();
        final java.util.Map<TypedValue, Integer> taken = new java.util.HashMap<>();
        for (final TypedValue name : order) {
            final int place = taken.merge(name, 1, Integer::sum) - 1;
            final TypedValue value = map.get(name);
            final TypedValue child = value instanceof final TypedValue.List repeated
                    ? repeated.get(place)
                    : place == 0 ? value : null;
            if (child != null) {
                children.append(child(name, child));
            }
        }
        map.forEach((key, value) -> {
            if (ElementMembers.isChild(key.asString())) {
                appendFrom(children, key, value, taken.getOrDefault(key, 0));
            }
        });
        return children;
    }

    // A child, a map of one member, its name to its value
    private static TypedValue child(final TypedValue name, final TypedValue value) {
        final TypedValue.Map child = new TypedValue.Map();
        child.put(name, value);
        return child;
    }

    /// A value as its entries, XPath's one or many (design 52 F4): a list is itself, nothing is
    /// nothing, and any other value, a map among them, is a list of one. A native reader makes one
    /// child the value and two a list (design 51 X2), so a walk over `each` of a repeated child
    /// takes every one of them, however many there are.
    private static TypedValue each(final TypedValue of) {
        if (of == null || of instanceof TypedValue.List) {
            return of;
        }
        final TypedValue.List one = new TypedValue.List();
        one.append(of);
        return one;
    }

    /// The first entry whose member has a value (design 52 G2), XPath's `data[@name = 'X'][1]`: its
    /// entries read as `each` reads them, so that one child is a list of one, and the member
    /// compared as `contains` compares, text with text and numbers by value. An entry that is no
    /// map has no members; nothing found is nothing.
    private static TypedValue find(final TypedValue entries, final TypedValue member, final TypedValue value) {
        if (entries == null || member == null || value == null) {
            return null;
        }
        // One child is tested as itself, rather than as a list of one made for the purpose: S4's
        // records are read many to a stream, each find of one child would make one
        if (!(entries instanceof final TypedValue.List list)) {
            return has(entries, member, value) ? entries : null;
        }
        for (int i = 0; i < list.size(); i++) {
            final TypedValue entry = list.get(i);
            if (has(entry, member, value)) {
                return entry;
            }
        }
        return null;
    }

    // Whether an entry is a map whose member has the value
    private static boolean has(final TypedValue entry, final TypedValue member, final TypedValue value) {
        return entry instanceof final TypedValue.Map map && value.equals(map.get(member));
    }

    /// What a configuration asks of a stream (design 50 S11): its length, a window onto part of
    /// it, or its bytes within a limit, which past the limit is no value but the run's end (S10).
    /// A collection's questions have no answer of a stream.
    private static TypedValue stream(final CompiledRef.Accessor accessor,
                                     final TypedValue.Stream stream,
                                     final MatchResult match,
                                     final int matchCount,
                                     final VarRegistry vars) {
        return switch (accessor.kind()) {
            case SIZE -> stream.length() == StreamSource.UNKNOWN ? null : new TypedValue.Integer(stream.length());
            case SLICE -> {
                final long from = whole(accessor.key(), "starts at", match, matchCount, vars);
                // No length is the rest of the stream; a length written is one, never the rest
                final long count = accessor.length() == null
                        ? StreamSource.UNKNOWN
                        : whole(accessor.length(), "has a length of", match, matchCount, vars);
                // Said in the author's terms, as the length is, not the stream's own refusal (design 50 S18)
                if (from < 0) {
                    throw new StreamRefused("slice starts at byte " + from + ", and a slice starts at byte 0 or "
                                            + "after it");
                }
                if (accessor.length() != null && count < 0) {
                    throw new StreamRefused("slice has a length of " + count + ", and a length is a whole number "
                                            + "of bytes, none fewer than 0");
                }
                try {
                    yield stream.slice(from, count);
                } catch (final IllegalArgumentException e) {
                    throw new StreamRefused(e.getMessage());
                }
            }
            case BYTES -> {
                final byte[] bytes;
                try {
                    bytes = stream.read(accessor.limit());
                } catch (final IllegalStateException e) {
                    throw new StreamRefused(e.getMessage());
                } catch (final UncheckedIOException e) {
                    // The stream's source failing, not the run's input: said as the stream's
                    throw new StreamRefused(e.getCause().getMessage());
                }
                if (bytes == null) {
                    throw new StreamRefused("bytes reads at most " + accessor.limit() + " bytes, and these are "
                                            + (stream.length() == StreamSource.UNKNOWN
                            ? "more"
                            : stream.length()));
                }
                yield TypedValue.of(bytes, stream.encoding());
            }
            default -> null;
        };
    }

    /// What a configuration asks of bytes held (design 51 M5), as it asks a stream: their length,
    /// a part of them, which is a range of the same array and copies nothing, or the bytes
    /// themselves within a limit. Counted in the bytes as read, in the encoding they are in.
    private static TypedValue held(final CompiledRef.Accessor accessor,
                                   final TypedValue.Bytes bytes,
                                   final MatchResult match,
                                   final int matchCount,
                                   final VarRegistry vars) {
        final int length = bytes.readLength();
        return switch (accessor.kind()) {
            case SIZE -> new TypedValue.Integer(length);
            case SLICE -> {
                final long from = whole(accessor.key(), "starts at", match, matchCount, vars);
                final long count = accessor.length() == null
                        ? length - from
                        : whole(accessor.length(), "has a length of", match, matchCount, vars);
                if (accessor.length() != null && count < 0) {
                    throw new StreamRefused("slice has a length of " + count + ", and a length is a whole number "
                                            + "of bytes, none fewer than 0");
                }
                // Counted from what is left, as a stream's slice is, which a sum near a long's range would wrap
                if (from < 0 || from > length || count > length - from) {
                    throw new StreamRefused(length + " bytes have no slice of "
                                            + (accessor.length() == null ? "the rest" : count + " bytes")
                                            + " from byte " + from);
                }
                yield bytes.range((int) from, (int) (from + count));
            }
            case BYTES -> {
                if (length > accessor.limit()) {
                    throw new StreamRefused("bytes reads at most " + accessor.limit() + " bytes, and these are "
                                            + length);
                }
                yield bytes;
            }
            default -> null;
        };
    }

    // The whole number a slice's argument reads as; anything else would cut nowhere, and what
    // read the slice would write a hole (S10)
    private static long whole(final CompiledRef ref,
                              final String says,
                              final MatchResult match,
                              final int matchCount,
                              final VarRegistry vars) {
        final TypedValue value = resolveValue(ref, match, matchCount, vars);
        final Long whole = value == null ? null : value.asInteger();
        if (whole == null) {
            throw new StreamRefused("slice " + says + " " + (value == null
                    ? "nothing"
                    : "'" + new String(value.asUtf8(), StandardCharsets.UTF_8) + "'")
                                    + ", which is no whole number of bytes");
        }
        return whole;
    }

    /// A declared collection nothing has filled, read as the empty one of its type: `size`
    /// of it is zero and `sum` of it is zero, as XPath answers over `()`.
    private static TypedValue.Collection emptyDeclared(final CompiledRef of, final VarRegistry vars) {
        if (of instanceof final CompiledRef.RemoteVar remote && remote.matchIndex() == null
                && vars.get(remote.varId()) == null) {
            return switch (vars.typeOf(remote.varId())) {
                case LIST -> new TypedValue.List();
                case MAP -> new TypedValue.Map();
                case SET -> new TypedValue.Set();
                case SCALAR, BYTES -> null;
            };
        }
        return null;
    }

    /// What a fold runs over: a list's populated entries, a set's members, a map's values.
    private static java.util.List<TypedValue> members(final TypedValue.Collection collection) {
        final TypedValue.List source = switch (collection) {
            case final TypedValue.List list -> list;
            case final TypedValue.Set set -> set.values();
            case final TypedValue.Map map -> map.values();
        };
        final java.util.List<TypedValue> values = new java.util.ArrayList<>(source.size());
        for (int i = 0; i < source.size(); i++) {
            final TypedValue value = source.get(i);
            if (value != null) {
                values.add(value);
            }
        }
        return values;
    }

    /// A context value, read from the frame that holds it, which was settled when the reference
    /// compiled (design 30 phase 4); `image()` from the match, whose record's text it is.
    private static TypedValue lookup(final CompiledRef.Context context,
                                     final MatchResult match,
                                     final int matchCount,
                                     final VarRegistry vars) {
        final TypedValue value = context.var() == EngineVars.IMAGE
                ? match.image()
                : vars.frames().value(context.var());
        if (value == null) {
            return null;
        }
        final Integer index = index(context.matchIndex(), matchCount, vars);
        return value instanceof final TypedValue.List list
                ? indexed(list, index)
                : scalar(value, index, matchCount);
    }

    /// Which value an index rule means: null for the most recent, [#LAST] for the last
    /// there is, or a match index.
    ///
    /// Four ways to say it, and they exist because four things genuinely need saying: read the
    /// index out of another variable at run time, take the last one there is, count relative to
    /// the match being processed, or name it outright. The relative form is the one that makes a
    /// header row line up with a data row — the engine's own `matchCount()` threads the
    /// column number through. Nothing makes the four exclusive, so the order they are asked in is
    /// behaviour.
    ///
    /// The fourth reads another variable, and *which* variable — a registry slot or an
    /// execution frame — was settled when the reference compiled.
    private static Integer index(final CompiledIndex rule,
                                 final int matchCount,
                                 final VarRegistry vars) {
        if (rule == null) {
            return null;
        }
        if (rule.varContext() != null) {
            return number(vars.frames().value(rule.varContext()));
        }
        if (rule.varRef() != null) {
            return number(latest(vars.get(rule.varRef())));
        }
        return rule(rule.index(), rule.isOffset(), rule.isLast(), matchCount);
    }
}
