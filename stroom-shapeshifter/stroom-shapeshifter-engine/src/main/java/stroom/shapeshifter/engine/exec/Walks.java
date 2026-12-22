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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.Instruction;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.graph.CompiledOp;
import stroom.shapeshifter.engine.graph.CompiledRef;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.Comparisons;
import stroom.shapeshifter.engine.value.EventsRefused;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.api.RecordReader;
import stroom.shapeshifter.format.api.Records;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/// A body's walks (design 55 S12): `for-each` over a collection or a reader's events, its entries
/// sorted where it asks, and `for-each-group` over a list's entries filed by key, each running its
/// body once an entry or a group through the body interpreter. Behind the interpreter's rare arms,
/// and one a run, built by [Run] over the [Body] it runs bodies through, which it tells.
final class Walks {

    /// The body interpreter each entry's or group's body runs through.
    private final Body body;
    private final VarRegistry vars;
    private final MessageLog messages;
    /// The readers of a format's items, by the call whose events a `for-each` walks (design 51 step
    /// 4f): made the first time they are walked and kept for the run.
    private final Map<CompiledOp.CallReader, RecordReader> itemReaders = new IdentityHashMap<>();

    /// A run's walks.
    ///
    /// @param body     the body interpreter each body runs through
    /// @param vars     the run's variables, which a walk binds and scopes
    /// @param messages the run's messages
    Walks(final Body body, final VarRegistry vars, final MessageLog messages) {
        this.body = body;
        this.vars = vars;
        this.messages = messages;
    }

    /// File a list's entries by key, in order of first appearance — the index a grouping is
    /// built on (design/16 §6). Keys resolve with `index()` bound, so a key can name a
    /// parallel list: "these records, by their category" is said by indexing positions rather
    /// than values.
    private Map<String, Filed> file(final TypedValue.List store,
                                    final CompiledRef groupBy,
                                    final MatchResult match,
                                    final int matchCount) {
        final Map<String, Filed> members = new LinkedHashMap<>();
        vars.frames().pushIteration();
        for (int index = 0; index < store.size(); index++) {
            final TypedValue entry = store.get(index);
            if (entry == null) {
                continue;
            }
            vars.frames().index(index + 1);
            final TypedValue key = groupBy == null
                    ? entry
                    : CompiledRefs.resolveValue(groupBy, match, matchCount, vars);
            members.computeIfAbsent(key == null ? null : key.asString(),
                    ignored -> new Filed(key, new ArrayList<>())).members().add(index + 1);
        }
        vars.frames().popIteration();
        return members;
    }

    /// One entry of an index: the key as it was read, and the 1-based positions filed under it.
    /// The key is kept as a value rather than as its identity string because a grouping binds
    /// it to `groupKey()`, where an author expects what they grouped on.
    private record Filed(TypedValue key, List<Integer> members) {

    }

    /// Group a list's entries and run the body once per group (design/16 §6).
    ///
    /// Groups form in order of first appearance — a [java.util.LinkedHashMap] built in
    /// one pass, which is the whole implementation. What is grouped is the **position set**:
    /// members are 1-based positions, answered by `group()`, so a nested walk over them can
    /// read any parallel list at the record each names. Keys are compared by string form, the
    /// same total reading an uncast ordering uses.
    ///
    /// `groupSize()` is known before the group's body opens, which is what lets an
    /// author write a count into the opening tag — the `adjacent_groups` fixture's
    /// trailing-empty-group case.
    ///
    /// @param op           the walk
    /// @param match        the match the body runs against
    /// @param matchCount   its count among its template's matches
    /// @param content      the match's content
    /// @param out          where the body writes
    /// @param inputBase    where the content starts in the input, or [Instrument#UNLOCATABLE]
    /// @param ignoreErrors the gate the body runs under
    /// @param depth        the level the body runs at
    void forEachGroup(final CompiledOp.ForEachGroup op,
                      final MatchResult match,
                      final int matchCount,
                      final TypedValue content,
                      final Output out,
                      final long inputBase,
                      final boolean ignoreErrors,
                      final int depth) {
        if (!(CompiledRefs.resolveValue(op.select(), match, matchCount, vars) instanceof final TypedValue.List store)) {
            return;
        }
        final Map<String, Filed> members = file(store, op.groupBy(), match, matchCount);
        if (members.isEmpty()) {
            return;
        }

        // The key, the members and the size are the group frame's (design 30 phase 4; the
        // members since design 35 phase 5): group() reads them, and nothing is a name.
        vars.frames().pushGroup();
        for (final Filed group : members.values()) {
            final List<Integer> indices = group.members();
            final TypedValue.List positions = new TypedValue.List();
            for (final Integer index : indices) {
                positions.append(new TypedValue.Integer(index));
            }
            vars.frames().groupMembers(positions);
            vars.frames().groupKey(group.key());
            vars.frames().groupSize(indices.size());
            body.body(op.body(), match, matchCount, content, out,
                    inputBase, ignoreErrors, depth);
        }
        vars.frames().popGroup();
    }

    /// One entry of a walk: its 1-based index in the collection, its key for a map, its value.
    private record Item(int index, TypedValue key, TypedValue value) {

    }

    /// What a walk runs over: a list's populated entries, a set's members, a map's entries, in order;
    /// any other value is one entry, as XPath walks one item (design 52 F4), and an absent one none.
    private static List<Item> items(final TypedValue collection) {
        final List<Item> items = new ArrayList<>();
        switch (collection) {
            case final TypedValue.List list -> {
                for (int i = 0; i < list.size(); i++) {
                    if (list.get(i) != null) {
                        items.add(new Item(i + 1, null, list.get(i)));
                    }
                }
            }
            case final TypedValue.Set set -> {
                final TypedValue.List members = set.values();
                for (int i = 0; i < members.size(); i++) {
                    items.add(new Item(i + 1, null, members.get(i)));
                }
            }
            case final TypedValue.Map map -> {
                final TypedValue.List keys = map.keys();
                for (int i = 0; i < keys.size(); i++) {
                    items.add(new Item(i + 1, keys.get(i), map.get(keys.get(i))));
                }
            }
            case null -> {
            }
            // X2 makes a lone child the value and two a list, so a walk over a repeated child is
            // handed one value where there is one, and walks it (design 52 F4)
            default -> items.add(new Item(1, null, collection));
        }
        return items;
    }

    /// The entries in sorted order (design/16 §5) — **as positions, not as buffered
    /// output**, which is the whole reason sorting is cheap here: the values are already in
    /// memory, so ordering them reorders positions rather than deferring anything that has
    /// been written.
    ///
    /// Keys are evaluated once per entry, up front, with `index()` and the item
    /// binding in scope so a key can read the item or a parallel list at the same match.
    /// Evaluating per comparison instead would re-resolve a reference O(n log n) times.
    ///
    /// The sort is **stable**, and the list it sorts is in ascending position, so ties
    /// keep data order without an explicit tie-break — that is the same guarantee said once
    /// rather than twice.
    private List<Item> sorted(final CompiledOp.ForEach op,
                              final List<Item> items,
                              final MatchResult match,
                              final int matchCount) {
        final int keyCount = op.sort().length;
        final TypedValue[][] keys = new TypedValue[items.size()][keyCount];

        vars.push();
        declareBindings(op);
        // position() and last() are deliberately left alone here: this walk's frame binds only
        // the index, so they inherit an *enclosing* walk's position, which is a real value and
        // legitimately readable, as everywhere else in the scoping model. The compiler still
        // warns, because reading them here is far more likely to mean "this entry's position",
        // which is what does not exist.
        vars.frames().pushIteration();
        for (int i = 0; i < items.size(); i++) {
            final Item item = items.get(i);
            vars.frames().index(item.index());
            bindItem(op, item);
            for (int k = 0; k < keyCount; k++) {
                final CompiledOp.SortKey key = op.sort()[k];
                final TypedValue raw = CompiledRefs.resolveValue(
                        key.by(), match, matchCount, vars);
                // Uncast, an ordering compares string forms — the one total reading.
                keys[i][k] = Comparisons.cast(raw, key.as() == null ? Cast.STRING : key.as());
            }
        }
        vars.frames().popIteration();
        vars.pop();

        final List<Integer> order = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            order.add(i);
        }
        order.sort((left, right) -> {
            for (int k = 0; k < keyCount; k++) {
                final int comparison = compareKeys(keys[left][k], keys[right][k], op.sort()[k].order());
                if (comparison != 0) {
                    return comparison;
                }
            }
            return 0;
        });
        return order.stream().map(items::get).toList();
    }

    private void declareBindings(final CompiledOp.ForEach op) {
        if (op.as() != null) {
            vars.declare(op.as());
        }
        if (op.asKey() != null) {
            vars.declare(op.asKey());
        }
    }

    private void bindItem(final CompiledOp.ForEach op, final Item item) {
        if (op.as() != null) {
            vars.set(op.as(), item.value());
        }
        if (op.asKey() != null) {
            vars.set(op.asKey(), item.key());
        }
    }

    /// One key's comparison. **Absent sorts last in either direction** — the unparseable
    /// entries end up together at the bottom rather than migrating to the top when the order
    /// flips, which is what a reader would read as data (design/16 §5).
    private static int compareKeys(final TypedValue left,
                                   final TypedValue right,
                                   final Instruction.Order order) {
        if (left == null || right == null) {
            return left == right ? 0 : (left == null ? 1 : -1);
        }
        final Integer comparison = Comparisons.compare(left, right);
        if (comparison == null) {
            return 0;
        }
        return order == Instruction.Order.DESCENDING ? -comparison : comparison;
    }

    /// Walk a collection, running the body once per entry (design/16 §4, design 35 §5): a
    /// list's populated entries in ascending position, a set's members, a map's entries with
    /// the key bound too.
    ///
    /// Index and position are bound separately because they answer different questions —
    /// the index reaches sibling data at the same match, the position is what
    /// `position()` means and follows the ordering.
    ///
    /// The iteration runs in its own scope, so the bindings do not outlive it and a nested
    /// `for-each` shadows rather than overwrites the one around it. The entries are
    /// taken before the body runs, so a body that appends to what it walks terminates.
    ///
    /// @param op           the walk
    /// @param match        the match the body runs against
    /// @param matchCount   its count among its template's matches
    /// @param content      the match's content
    /// @param out          where the body writes
    /// @param inputBase    where the content starts in the input, or [Instrument#UNLOCATABLE]
    /// @param ignoreErrors the gate the body runs under
    /// @param depth        the level the body runs at
    void forEach(final CompiledOp.ForEach op,
                 final MatchResult match,
                 final int matchCount,
                 final TypedValue content,
                 final Output out,
                 final long inputBase,
                 final boolean ignoreErrors,
                 final int depth) {
        final TypedValue walked = CompiledRefs.resolveValue(op.select(), match, matchCount, vars);
        if (walked instanceof final TypedValue.Events events) {
            forEachItem(op, events, match, matchCount, content, out, inputBase, ignoreErrors, depth);
            return;
        }
        final List<Item> items = items(walked);
        if (items.isEmpty()) {
            return;
        }
        final List<Item> order = op.sort().length == 0
                ? items
                : sorted(op, items, match, matchCount);

        vars.push();
        declareBindings(op);
        vars.frames().pushIteration();
        // Known before the first body runs, which is what makes a last-entry test cheap and
        // correct (the adjacent_groups fixture's trailing-empty-group case).
        vars.frames().last(order.size());
        for (int position = 0; position < order.size(); position++) {
            // Position follows the ordering; the index still points at the record, so a key
            // that reordered the walk does not disturb what a body reads (design/16 §5).
            final Item item = order.get(position);
            vars.frames().index(item.index());
            vars.frames().position(position + 1L);
            bindItem(op, item);
            body.body(op.body(), match, matchCount, content, out,
                    inputBase, ignoreErrors, depth);
        }
        vars.frames().popIteration();
        vars.pop();
    }

    /// Walk a reader's events (design 51 M16, step 4f): the format's items, each built whole and
    /// bound in turn, read one at a time as they stream, so that a file of any size is walked in
    /// what one item holds. An absent item, JSON's null, is passed over and not counted, as a
    /// list's absent entry is. How many there are is not known until the last has been read, so
    /// `last()` is absent in the walk, and it is not sorted, which the compile refuses where it
    /// follows the events here and this refuses where they were handed on. An item that cannot be
    /// read is said as a record that cannot be read is: an error under `ignore-errors`, and the run's
    /// end without it.
    private void forEachItem(final CompiledOp.ForEach op,
                             final TypedValue.Events events,
                             final MatchResult match,
                             final int matchCount,
                             final TypedValue content,
                             final Output out,
                             final long inputBase,
                             final boolean ignoreErrors,
                             final int depth) {
        final CompiledOp.CallReader call = (CompiledOp.CallReader) events.reading();
        if (op.sort().length > 0) {
            throw new EventsRefused("A for-each sorts its walk of a reader's events, read as " + call.formatName()
                                    + ", whose items are read one at a time as they stream: append them to a"
                                    + " declared list and sort a walk of that");
        }
        final TypedValue bytes = events.bytes();
        if (bytes instanceof final TypedValue.Collection collection) {
            final String said = "A for-each walks what is read as " + call.formatName() + ", and was handed a "
                                + collection.kind() + ", which has no bytes to read";
            messages.add(new Message(ignoreErrors ? Severity.ERROR : Severity.FATAL, said));
            if (!ignoreErrors) {
                throw new AbortRun();
            }
            return;
        }
        if (bytes.isEmpty()) {
            return;
        }
        final TypedValue[] groups = new TypedValue[2];
        vars.push();
        declareBindings(op);
        vars.frames().pushIteration();
        vars.frames().noLast();
        try (Records items = openItems(itemReader(call), bytes)) {
            int index = 0;
            long stalled = Records.NOWHERE;
            while (true) {
                final int read = items.next(groups);
                if (read == Records.END) {
                    break;
                }
                if (read == Records.UNREADABLE) {
                    // A reader that answers for the same place twice has stopped moving: said once,
                    // as a level says it, and the walk ends
                    if (items.start() != Records.NOWHERE && items.start() == stalled) {
                        messages.add(new Message(Severity.ERROR, "A for-each could not read past content offset "
                                                                 + stalled + " of what is read as "
                                                                 + call.formatName() + "; the walk cannot make"
                                                                 + " progress."));
                        break;
                    }
                    final String item = call.format().item();
                    final String article = "aeiou".indexOf(item.charAt(0)) < 0 ? "a " : "an ";
                    final String said = "A for-each could not read " + article + item + " of what is read as "
                                        + call.formatName() + ": " + items.problem();
                    messages.add(new Message(ignoreErrors ? Severity.ERROR : Severity.FATAL, said));
                    if (!ignoreErrors) {
                        throw new AbortRun();
                    }
                    stalled = items.start();
                    continue;
                }
                if (groups[1] == null) {
                    // An absent item, JSON's null, is not walked, as a list's absent entry is not
                    continue;
                }
                index++;
                vars.frames().index(index);
                vars.frames().position(index);
                bindItem(op, new Item(index, null, groups[1]));
                body.body(op.body(), match, matchCount, content, out, inputBase, ignoreErrors, depth);
            }
        }
        vars.frames().popIteration();
        vars.pop();
    }

    // The reader of a call's format's items, made the first time its events are walked
    private RecordReader itemReader(final CompiledOp.CallReader call) {
        final RecordReader known = itemReaders.get(call);
        if (known != null) {
            return known;
        }
        final RecordReader reader;
        try {
            reader = call.format().items(call.options());
        } catch (final RuntimeException e) {
            // A format's own failure, said as its refusal is: a run never throws through its caller
            throw new EventsRefused("A for-each walks a reader's events, read as " + call.formatName()
                                    + ", whose reader could not be made: " + e.getMessage());
        }
        itemReaders.put(call, reader);
        return reader;
    }

    // A reader's items opened on its bytes: a stream as it is, where it lies, and bytes held as a
    // stream over them, in the encoding they were matched in, which a text format decodes them from
    private static Records openItems(final RecordReader reader, final TypedValue bytes) {
        if (bytes instanceof final TypedValue.Stream stream) {
            return Body.refusing(() -> reader.open(stream));
        }
        final TypedValue.Bytes content = bytes instanceof final TypedValue.Bytes held
                ? held
                : (TypedValue.Bytes) TypedValue.utf8(bytes.asUtf8());
        final int from = content.readOffset();
        return reader.open(TypedValue.Stream.of(content.readArray(), from, from + content.readLength())
                .in(content.encoding()));
    }
}
