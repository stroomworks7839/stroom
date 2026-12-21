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

package stroom.shapeshifter.regex.internal.tree;

import stroom.shapeshifter.regex.internal.chars.AssertionKind;
import stroom.shapeshifter.regex.internal.chars.Assertions;
import stroom.shapeshifter.regex.internal.chars.Backrefs;
import stroom.shapeshifter.regex.internal.chars.ByteForm;
import stroom.shapeshifter.regex.internal.chars.CharClass;
import stroom.shapeshifter.regex.internal.chars.CodePointSet;
import stroom.shapeshifter.regex.internal.chars.Utf8;
import stroom.shapeshifter.regex.internal.syntax.Hir;
import stroom.shapeshifter.regex.internal.tree.NodeTree.Bailout;
import stroom.shapeshifter.regex.internal.tree.NodeTree.Ctx;
import stroom.shapeshifter.regex.internal.tree.NodeTree.Node;

/// The tree engine's nodes, together: each construct's own `match()`, wired to its continuation,
/// which the [TreeCompiler] builds and the [NodeTree.Machine] runs.
final class Nodes {

    /// Loop iterations a single attempt may stack before the engine gives up structurally.
    /// Every iteration of a stateful loop adds the body's frames to the call stack — the price
    /// of recursion-as-undo-log — so a long record under `(?:ab)+` would eventually meet
    /// [StackOverflowError], the JDK engine's own famous failure mode. This engine
    /// declines the fight instead: past the limit it raises [Bailout], and the caller
    /// falls back to a flat engine that answers the same question in linear space.
    private static final int LOOP_DEPTH_LIMIT = 1024;

    private Nodes() {
    }

    /// The end of a (sub-)pattern. Honours a lookbehind's pinned end position.
    static final class Accept extends Node {

        @Override
        boolean match(final Ctx ctx, final int pos) {
            if (ctx.requireEnd >= 0 && pos != ctx.requireEnd) {
                return false;
            }
            ctx.end = pos;
            return true;
        }
    }

    /// A literal byte sequence.
    static final class ByteSeq extends Node {

        private final byte[] value;

        ByteSeq(final byte[] value) {
            this.value = value;
        }

        @Override
        int leadingByte() {
            return value.length == 0 ? -1 : value[0] & 0xFF;
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            final int available = ctx.to - pos;
            final int compare = Math.min(value.length, available);
            for (int i = 0; i < compare; i++) {
                if (ctx.data[pos + i] != value[i]) {
                    return false;
                }
            }
            if (value.length > available) {
                ctx.hitEnd = true; // the bytes matched so far run on past the region
                return false;
            }
            return next.match(ctx, pos + value.length);
        }
    }

    /// One character of a class, decoded rather than compiled to byte machinery.
    static final class OneChar extends Node {

        private final byte[] ascii = new byte[0x80];
        private final CodePointSet set;

        /// The compiled class form the scan plan already runs ([CharClass]): byte-range
        /// alternatives from [Utf8#sequences], indexed by lead byte so wide classes cost
        /// what their matching alternative costs, not what their alternative count costs —
        /// design 19 phase 2, and the audit's correction of it. A first cut reimplemented the
        /// walk here with a linear scan; the shared form existed, already carried the lead
        /// index, and its own javadoc named the hazard. One compilation, two engines.
        private final CharClass form;

        /// The one byte every member's encoding begins with, from the compiled form — so a
        /// single-character terminator like `(.*?)b` skips under any encoding, and a
        /// class whose members share one lead byte skips too. The filter walks, so a lead
        /// byte is as safe to stop on as an ASCII one.
        @Override
        int leadingByte() {
            return form.loneLeadByte();
        }

        OneChar(final CodePointSet set, final String label, final ByteForm byteForm) {
            this.set = set;
            for (int b = 0; b < 0x80; b++) {
                ascii[b] = set.contains(b)
                        ? (byte) 1
                        : 0;
            }
            this.form = new CharClass(set, label, byteForm);
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            final int advanced = accept(ctx, pos);
            return advanced > 0 && next.match(ctx, pos + advanced);
        }

        /// How many bytes the character at `pos` occupies if the class accepts it.
        int accept(final Ctx ctx, final int pos) {
            if (pos >= ctx.to) {
                ctx.hitEnd = true;
                return 0;
            }
            final int lead = ctx.data[pos] & 0xFF;
            if (lead < 0x80) {
                // Spelled as a branch on the table byte rather than returned as the byte itself.
                // The two are the same value, and the phase-2 audit simplified this to
                // {@code return ascii[lead]} - which cost the tree 8-12% on every ASCII row
                // (LazyRunBenchmark BATCH_DOTALL -7.7%, CorpusBenchmark shapeshifterTree NETWORK
                // -11.8%, design 06 §1, 2026-09-03). C2 knows this form yields 0 or 1 and folds
                // every caller's {@code end += advanced} and {@code advanced == 0} on that; a raw
                // byte load carries no such range, and the loops around it compile worse.
                return ascii[lead] != 0
                        ? 1
                        : 0;
            }
            final int matched = form.matchAt(ctx.data, pos, ctx.to);
            if (matched < 0) {
                if (ctx.reach > 1 && Utf8.reachesEnd(ctx.data, pos, ctx.to)) {
                    ctx.hitEnd = true; // the character is cut by the region's end
                }
                return 0;
            }
            return matched;
        }
    }

    /// Ordered alternation: first branch that matches wins.
    static final class Branch extends Node {

        private final Node[] branches;

        Branch(final Node[] branches) {
            this.branches = branches;
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            ctx.budget();
            for (final Node branch : branches) {
                if (branch.match(ctx, pos)) {
                    return true;
                }
            }
            return false;
        }
    }

    /// Records where a group's current attempt began; recursion restores it on failure.
    static final class GroupHead extends Node {

        private final int group;

        @Override
        int leadingByte() {
            return next == null ? -1 : next.leadingByte();
        }

        GroupHead(final int group) {
            this.group = group;
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            final int saved = ctx.groupStart[group];
            ctx.groupStart[group] = pos;
            if (next.match(ctx, pos)) {
                return true;
            }
            ctx.groupStart[group] = saved;
            return false;
        }
    }

    /// Writes the group's span; recursion restores it when the rest fails.
    static final class GroupTail extends Node {

        private final int group;

        @Override
        int leadingByte() {
            return next == null ? -1 : next.leadingByte();
        }

        GroupTail(final int group) {
            this.group = group;
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            final int savedStart = ctx.slots[2 * group];
            final int savedEnd = ctx.slots[2 * group + 1];
            ctx.slots[2 * group] = ctx.groupStart[group];
            ctx.slots[2 * group + 1] = pos;
            if (next.match(ctx, pos)) {
                return true;
            }
            ctx.slots[2 * group] = savedStart;
            ctx.slots[2 * group + 1] = savedEnd;
            return false;
        }
    }

    /// A single optional: body-first when greedy, skip-first when lazy.
    static final class Ques extends Node {

        private final boolean greedy;
        Node body;

        Ques(final boolean greedy) {
            this.greedy = greedy;
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            ctx.budget();
            if (greedy) {
                return body.match(ctx, pos) || next.match(ctx, pos);
            }
            return next.match(ctx, pos) || body.match(ctx, pos);
        }
    }

    /// An unbounded repetition of a stateful body. The body's tail points back here, so this
    /// node is reached at the end of every iteration; a local carries the iteration's start
    /// position, which is both the empty-iteration guard and what recursion restores.
    static final class Loop extends Node {

        private final int local;
        private final boolean greedy;
        Node body;

        Loop(final int local, final boolean greedy) {
            this.local = local;
            this.greedy = greedy;
        }

        /// Entry from before the loop, as opposed to arrival from the body's tail.
        Node entry() {
            final Loop loop = this;
            return new Node() {
                @Override
                boolean match(final Ctx ctx, final int pos) {
                    return loop.matchInit(ctx, pos);
                }
            };
        }

        private boolean matchInit(final Ctx ctx, final int pos) {
            ctx.budget();
            if (++ctx.loopDepth > LOOP_DEPTH_LIMIT) {
                throw new Bailout();
            }
            final int saved = ctx.locals[local];
            ctx.locals[local] = pos;
            final boolean matched = greedy
                    ? body.match(ctx, pos) || next.match(ctx, pos)
                    : next.match(ctx, pos) || body.match(ctx, pos);
            ctx.locals[local] = saved;
            ctx.loopDepth--;
            return matched;
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            // One iteration just completed. An empty one ends the loop rather than repeating
            // — the same routing as PROGRESS in the flat programs — and its priority is what
            // lets the empty match win.
            if (pos == ctx.locals[local]) {
                return next.match(ctx, pos);
            }
            ctx.budget();
            if (++ctx.loopDepth > LOOP_DEPTH_LIMIT) {
                throw new Bailout();
            }
            final int saved = ctx.locals[local];
            ctx.locals[local] = pos;
            final boolean matched = greedy
                    ? body.match(ctx, pos) || restoreAndNext(ctx, pos, saved)
                    : next.match(ctx, pos) || anotherIteration(ctx, pos, saved);
            ctx.locals[local] = saved;
            ctx.loopDepth--;
            return matched;
        }

        private boolean restoreAndNext(final Ctx ctx, final int pos, final int saved) {
            ctx.locals[local] = saved;
            return next.match(ctx, pos);
        }

        private boolean anotherIteration(final Ctx ctx, final int pos, final int saved) {
            ctx.locals[local] = pos;
            final boolean matched = body.match(ctx, pos);
            ctx.locals[local] = saved;
            return matched;
        }
    }

    /// A lazy unbounded repetition of the line idiom's unit — a greedy class run followed by one
    /// byte the class rejects, `(?:[^\n]*\n)*?` being the case that named it — walked
    /// iteratively, one stack frame for the whole loop.
    ///
    /// The general [Loop] recurses once per iteration and is guarded by
    /// [#LOOP_DEPTH_LIMIT]: a 64 KiB region of forty-byte lines is some 1,600 iterations,
    /// the guard bails, and the simulation finishes the job 8–42× slower than the JDK
    /// (`LazyRunBenchmark` FAR_LINE / MISS_LINE — the cliff in design 06 §1 and 07
    /// Phase 2). This node exists so that shape never reaches the guard. It is the hand-written
    /// idiom an author reached for before the dot-all spelling was fast, so a ported
    /// configuration is the likeliest thing to carry it.
    ///
    /// Semantics are exactly the lazy loop's. At each iteration boundary the continuation is
    /// offered first; if it declines, one unit is consumed — the class run to its end, which must
    /// be the terminator byte, else the loop fails — and the offer repeats. A unit always
    /// consumes at least the terminator, so the loop always advances. The offer is filtered the
    /// way [StarClass] filters its lazy run: when the continuation must consume one known
    /// byte first ([Node#leadingByte()]), a boundary not carrying it is skipped without
    /// the call — every skipped offer is one that would have returned false without consuming
    /// anything. The unit's own scan is the same walk [StarClass#scan] does, so it stops
    /// where `accept` stops, whatever the bytes are.
    ///
    /// Only the lazy form is compiled this way: a greedy unit loop backs off unit by unit and
    /// needs the unit boundaries kept, which the general [Loop] already does with its
    /// frames — and no measured row loses on it.
    static final class RunLoop extends Node {

        /// The unit: a class run, then exactly this byte, which the class must reject.
        record Unit(Hir.CharClass run, int terminator) {
        }

        private final OneChar item;
        private final byte[] ascii;
        private final int terminator;
        private int skipByte = -1;

        RunLoop(final Unit unit, final ByteForm form) {
            this.item = new OneChar(unit.run().set(), unit.run().label(), form);
            this.ascii = item.ascii;
            this.terminator = unit.terminator();
        }

        /// The unit if `body` has the shape, else null: a two-item concatenation of an
        /// unbounded greedy class repeat and a single ASCII byte the class does not accept. The
        /// rejection is what makes the unit boundary unambiguous — the run stops exactly at
        /// the terminator, never over it — and is why `[^\n]*\n` qualifies and
        /// `.*\n` does not.
        static Unit unitOf(final Hir body) {
            // (?:...) parses as a non-capturing Group; a capturing one is a different shape.
            Hir inner = body;
            while (inner instanceof Hir.Group group && group.index() < 0) {
                inner = group.body();
            }
            if (!(inner instanceof Hir.Concat concat) || concat.items().size() != 2) {
                return null;
            }
            if (!(concat.items().get(0) instanceof Hir.Repeat run) || !run.isUnbounded()
                || !run.greedy() || run.min() != 0
                || !(run.body() instanceof Hir.CharClass charClass)) {
                return null;
            }
            final int terminator = singleAsciiByte(concat.items().get(1));
            if (terminator < 0 || charClass.set().contains(terminator)) {
                return null;
            }
            return new Unit(charClass, terminator);
        }

        /// The one ASCII byte `node` matches, or -1: a one-byte literal, or — as the
        /// parser spells a literal inside a group — a class of exactly one code point.
        private static int singleAsciiByte(final Hir node) {
            if (node instanceof Hir.Bytes bytes && bytes.value().length == 1
                && (bytes.value()[0] & 0xFF) < 0x80) {
                return bytes.value()[0] & 0xFF;
            }
            if (node instanceof Hir.CharClass cls) {
                final int only = cls.set().singleCodePoint();
                return only >= 0 && only < 0x80 ? only : -1;
            }
            return -1;
        }

        void resolveSkip() {
            this.skipByte = next == null ? -1 : next.leadingByte();
        }

        @Override
        int leadingByte() {
            return -1; // an offer or a unit may begin here; nothing single is required first
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            final byte[] data = ctx.data;
            final int to = ctx.to;
            int at = pos;
            for (;;) {
                ctx.budget();
                if ((skipByte < 0 || (at < to && (data[at] & 0xFF) == skipByte))
                    && next.match(ctx, at)) {
                    return true;
                }
                // One unit: the run, then the terminator.
                int end = at;
                while (end < to) {
                    final int b = data[end] & 0xFF;
                    if (b < 0x80) {
                        if (ascii[b] == 0) {
                            break;
                        }
                        end++;
                    } else {
                        final int advanced = item.accept(ctx, end);
                        if (advanced == 0) {
                            break;
                        }
                        end += advanced;
                    }
                }
                if (end >= to) {
                    ctx.hitEnd = true; // the run, or its terminator, may lie past the region
                    return false;
                }
                if ((data[end] & 0xFF) != terminator) {
                    return false;
                }
                ctx.steps -= end + 1 - at;
                at = end + 1;
            }
        }
    }

    /// An unbounded repetition of a class: the run scans forward in a loop and backs off a
    /// character at a time, one stack frame for the whole repetition. Works for every class —
    /// a tree walker reads characters, so byte-safety never comes into it.
    static final class StarClass extends Node {

        private final OneChar item;
        private final boolean greedy;

        /// The item's own ASCII table, borrowed rather than built twice.
        private final byte[] ascii;

        /// The one byte a lazy run's continuation must consume first, or -1 for "do not
        /// filter". Resolved once, after linking, by [#resolveSkip()].
        private int skipByte = -1;

        StarClass(final CodePointSet set, final String label, final ByteForm form,
                  final boolean greedy) {
            this.item = new OneChar(set, label, form);
            this.greedy = greedy;
            this.ascii = item.ascii;
        }

        /// Resolve the skip filter. Must be called after `next` is linked, which is why
        /// it is a separate step rather than constructor work — and it can be, because a
        /// continuation is compiled before the node that precedes it.
        void resolveSkip() {
            this.skipByte = greedy || next == null ? -1 : next.leadingByte();
        }

        /// The next position a lazy run need bother trying: the first at or after `from`
        /// that either carries the continuation's leading byte, or ends the run because the
        /// class rejects it, or is the region end.
        ///
        /// Two things together make this sound, and the second is the one worth stating
        /// because it is what a first draft got wrong by guarding against. First, every
        /// position skipped is one where `next.match` would have returned false without
        /// consuming anything, since the continuation must consume [#skipByte] first and
        /// that byte is not there. Second, this **walks** — same stepping rule as the loop
        /// it filters, `accept` for anything non-ASCII — rather than searching for the
        /// byte directly. So the positions it can stop at are by construction a subset of the
        /// ones the unfiltered loop visits, whatever the bytes are and whether or not they are
        /// valid UTF-8. It declines to offer positions; it cannot invent one.
        ///
        /// An earlier version restricted the filter to ASCII lead bytes, reasoning that a
        /// non-ASCII one might coincide with a continuation byte and stop inside a character.
        /// A memchr would indeed do that. A walk cannot, and the restriction was removed once
        /// a mutation test showed nothing could tell the two apart — which is the right
        /// evidence for deleting a guard rather than keeping it because it feels safer.
        private int skipTo(final Ctx ctx, final int from) {
            final byte[] data = ctx.data;
            final int to = ctx.to;
            int at = from;
            while (at < to) {
                final int b = data[at] & 0xFF;
                if (b == skipByte) {
                    return at;
                }
                if (b < 0x80) {
                    if (ascii[b] == 0) {
                        return at; // the class stops here; the caller ends the run
                    }
                    at++;
                } else {
                    final int advanced = item.accept(ctx, at);
                    if (advanced == 0) {
                        return at;
                    }
                    at += advanced;
                }
            }
            // Run out at the end, the next node reads its leading byte there and says so.
            return at;
        }

        /// The run's end, scanned byte-at-a-time where the class allows it. The per-character
        /// `accept` call measured ~4 ns/char against ~1 for a table loop, and it was the
        /// whole of TIER1_ALTERNATION's deficit — the alternation itself cost nothing.
        private int scan(final Ctx ctx, final int pos) {
            final byte[] data = ctx.data;
            final int to = ctx.to;
            int end = pos;
            while (end < to) {
                final int b = data[end] & 0xFF;
                if (b < 0x80) {
                    if (ascii[b] == 0) {
                        return end;
                    }
                    end++;
                } else {
                    // One branch for everything non-ASCII since phase 2 byte-compiled the
                    // classes: accept() walks byte ranges, so the allNonAscii decode shortcut
                    // that used to live here — the one whose byte-stepping predecessor
                    // TestGreedyRunRawBytes convicted — no longer had anything to skip.
                    final int advanced = item.accept(ctx, end);
                    if (advanced == 0) {
                        return end;
                    }
                    end += advanced;
                }
            }
            ctx.hitEnd = true; // nothing stopped the run inside the region
            return end;
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            if (greedy) {
                final int end = scan(ctx, pos);
                ctx.steps -= end - pos;
                for (int at = end; at >= pos; at--) {
                    if (at < end && ctx.form.continuation(ctx.data[at])) {
                        continue; // back off whole characters
                    }
                    ctx.budget();
                    if (next.match(ctx, at)) {
                        return true;
                    }
                }
                return false;
            }
            int at = pos;
            for (;;) {
                ctx.budget();
                if (next.match(ctx, at)) {
                    return true;
                }
                final int advanced = item.accept(ctx, at);
                if (advanced == 0) {
                    return false;
                }
                at += advanced;
                if (skipByte >= 0) {
                    // Skip what cannot match. The bytes passed over are still charged to the
                    // budget, so a pathological pattern is refused on the same evidence as
                    // before — the run does less work, not less accounting.
                    final int candidate = skipTo(ctx, at);
                    ctx.steps -= candidate - at;
                    at = candidate;
                }
            }
        }
    }

    /// A bounded repetition of a class — `\S{1,10}` past its required minimum — scanned
    /// like [StarClass] but stopping at the ceiling. One frame however wide the bound.
    static final class CountedClass extends Node {

        private final OneChar item;
        private final int most;
        private final boolean greedy;

        CountedClass(final CodePointSet set, final String label, final ByteForm form,
                     final int most, final boolean greedy) {
            this.item = new OneChar(set, label, form);
            this.most = most;
            this.greedy = greedy;
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            if (greedy) {
                int end = pos;
                int taken = 0;
                while (taken < most) {
                    final int advanced = item.accept(ctx, end);
                    if (advanced == 0) {
                        break;
                    }
                    end += advanced;
                    taken++;
                }
                ctx.steps -= taken;
                for (int at = end; at >= pos; at--) {
                    if (at < end && ctx.form.continuation(ctx.data[at])) {
                        continue;
                    }
                    ctx.budget();
                    if (next.match(ctx, at)) {
                        return true;
                    }
                }
                return false;
            }
            int at = pos;
            int taken = 0;
            for (;;) {
                ctx.budget();
                if (next.match(ctx, at)) {
                    return true;
                }
                if (taken >= most) {
                    return false;
                }
                final int advanced = item.accept(ctx, at);
                if (advanced == 0) {
                    return false;
                }
                at += advanced;
                taken++;
            }
        }
    }

    /// A zero-width assertion, evaluated exactly as the flat-program engines evaluate it.
    static final class Assert extends Node {

        private final AssertionKind kind;

        Assert(final AssertionKind kind) {
            this.kind = kind;
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            if (Assertions.examinesEnd(kind, ctx.data, pos, ctx.to, ctx.reach)) {
                ctx.hitEnd = true;
            }
            final boolean holds = kind == AssertionKind.PREVIOUS_MATCH_END
                    ? pos == ctx.searchStart
                    : Assertions.holds(kind, ctx.data, ctx.regionFrom, ctx.to, pos,
                            ctx.form);
            return holds && next.match(ctx, pos);
        }
    }

    /// A backreference, with the same comparison rules as the unbounded backtracker.
    static final class Backref extends Node {

        private final int group;
        private final boolean fold;
        private final boolean unicode;

        Backref(final int group, final boolean fold, final boolean unicode) {
            this.group = group;
            this.fold = fold;
            this.unicode = unicode;
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            ctx.budget();
            final int from = ctx.slots[2 * group];
            final int until = ctx.slots[2 * group + 1];
            if (from < 0 || until < 0) {
                return false; // a reference to a group that did not participate fails
            }
            final int consumed = Backrefs.compare(ctx.form, ctx.data, pos, ctx.to, from, until,
                    fold, unicode);
            if (consumed == Backrefs.TRUNCATED) {
                ctx.hitEnd = true; // the reference may continue past the region
                return false;
            }
            return consumed >= 0 && next.match(ctx, pos + consumed);
        }
    }

    /// Lookaround. The sub-match breaks the recursion spine, so the slot array is saved around
    /// it — the one place this engine keeps an explicit undo.
    static final class Look extends Node {

        private final Node sub;
        private final boolean behind;
        private final boolean negated;
        private final boolean captures;
        private final int minLength;
        private final int maxLength;

        Look(final Node sub, final boolean behind, final boolean negated,
             final boolean captures, final int minLength, final int maxLength) {
            this.sub = sub;
            this.behind = behind;
            this.negated = negated;
            this.captures = captures;
            this.minLength = minLength;
            this.maxLength = maxLength;
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            ctx.budget();
            if (!captures) {
                // The body cannot write a slot, so there is nothing to save or restore.
                final boolean matched = behind
                        ? matchBehind(ctx, pos)
                        : matchAhead(ctx, pos);
                return matched != negated && next.match(ctx, pos);
            }
            final int[] saved = ctx.saveSlots();
            try {
                final boolean matched = behind
                        ? matchBehind(ctx, pos)
                        : matchAhead(ctx, pos);
                if (matched == negated) {
                    ctx.restoreSlots(saved);
                    return false;
                }
                if (negated) {
                    ctx.restoreSlots(saved);
                }
                if (next.match(ctx, pos)) {
                    return true;
                }
                ctx.restoreSlots(saved);
                return false;
            } finally {
                ctx.releaseSlots();
            }
        }

        /// A lookahead inside a lookbehind body must not inherit the pinned end position.
        private boolean matchAhead(final Ctx ctx, final int pos) {
            final int savedRequire = ctx.requireEnd;
            ctx.requireEnd = -1;
            try {
                return sub.match(ctx, pos);
            } finally {
                ctx.requireEnd = savedRequire;
            }
        }

        /// A lookbehind pins where its body must *end*, and nothing else. The view it
        /// sees stays the whole region: an assertion or a nested lookahead in the body reads the
        /// input past the cursor, exactly as it would outside — `(?<=a(?=bc))bc` matches
        /// and `(?<=a$)b` does not, both of which need bytes the cursor would have hidden.
        ///
        /// Pinning the view instead of the end used to do both jobs at once, and got the second
        /// one wrong in both directions: a nested lookahead could never see its own text, and
        /// `$` read the cursor as the end of the input and matched there.
        ///
        /// The body can overrun the cursor while exploring, though never match past it. Starts
        /// are tried from `cursor - min` back to `cursor - max`, and from any start
        /// nearer than the farthest a consuming path can overshoot the cursor by up to
        /// `max - min` before the end-pin fails it.
        private boolean matchBehind(final Ctx ctx, final int pos) {
            final int savedRequire = ctx.requireEnd;
            ctx.requireEnd = pos;
            try {
                final int lowest = Math.max(ctx.regionFrom, pos - maxLength);
                for (int at = pos - minLength; at >= lowest; at--) {
                    if (at < pos && ctx.form.continuation(ctx.data[at])) {
                        // No regionFrom exemption: the search gate has none, and a region that
                        // opens mid-character is no better a place to start a lookbehind body.
                        // Deliberately not Utf8.splitsCharacter: at < pos keeps the probe inside
                        // consumed input, so the beyond-region clause can never apply here.
                        continue;
                    }
                    if (sub.match(ctx, at)) {
                        return true;
                    }
                }
                return false;
            } finally {
                ctx.requireEnd = savedRequire;
            }
        }
    }

    /// An atomic group: the sub-match's first answer is the only answer.
    static final class Atomic extends Node {

        private final Node sub;
        private final boolean captures;

        Atomic(final Node sub, final boolean captures) {
            this.sub = sub;
            this.captures = captures;
        }

        @Override
        boolean match(final Ctx ctx, final int pos) {
            ctx.budget();
            if (!captures) {
                final int savedRequire = ctx.requireEnd;
                ctx.requireEnd = -1;
                final boolean subMatched = sub.match(ctx, pos);
                ctx.requireEnd = savedRequire;
                return subMatched && next.match(ctx, ctx.end);
            }
            final int[] saved = ctx.saveSlots();
            try {
                final int savedRequire = ctx.requireEnd;
                ctx.requireEnd = -1; // an atomic group ends where it ends, pinned or not
                final boolean subMatched = sub.match(ctx, pos);
                ctx.requireEnd = savedRequire;
                if (!subMatched) {
                    ctx.restoreSlots(saved);
                    return false;
                }
                final int end = ctx.end;
                if (next.match(ctx, end)) {
                    return true;
                }
                ctx.restoreSlots(saved);
                return false;
            } finally {
                ctx.releaseSlots();
            }
        }
    }
}
