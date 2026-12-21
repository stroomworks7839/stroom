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

package stroom.shapeshifter.regex.internal.tree;

import stroom.shapeshifter.regex.MatchLimitException;
import stroom.shapeshifter.regex.internal.Search;
import stroom.shapeshifter.regex.internal.StepBudget;
import stroom.shapeshifter.regex.internal.chars.ByteForm;

import java.util.Arrays;

/// The tree-walking engine: `java.util.regex`'s architecture over this dialect and byte
/// input.
///
/// The HIR is not lowered to a flat program. Each construct compiles to a node object with its
/// own `match()`, wired to its continuation, and matching is a chain of virtual calls —
/// so the JIT can inline a pattern's concrete chain and fold its constants, which is the
/// per-pattern specialisation 05-engine-benchmarks.md §10.2 describes and the flat-program
/// engines structurally cannot have. Recursion is the undo log: a node that fails returns
/// through the frames that wrote capture state, restoring as it goes, so there is no journal.
/// The exceptions are lookaround and atomic groups, which break the single recursion spine and
/// save the slot array around their sub-match instead.
///
/// Built as an experiment (`Engine.TREE`, D30), promoted on the evidence: since D31 the
/// compiler's primary for every fancy pattern, since D32 the first try for every ambiguous
/// search — with the flat engines as fallback where its one structural limit, recursion depth,
/// gives out (`Bailout`), and the simulation preserving the linear-time promise beneath
/// it. Same dialect, same byte offsets, same step budget
/// ([MatchLimitException]) as the flat unbounded backtracker.
public final class NodeTree {

    private NodeTree() {
    }

    /// The tree engine giving up structurally — too deep for the call stack, as opposed to
    /// [MatchLimitException]'s "pathological however you execute it". Callers treat it
    /// as "use another engine", never as an answer.
    public static final class Bailout extends RuntimeException {

        Bailout() {
            super(null, null, false, false); // no message, no stack trace: it is a signal
        }
    }

    /// A compiled pattern: the entry node plus what the search loop needs around it.
    public record Compiled(Node root,
                           int groupCount,
                           int slotCount,
                           int localCount,
                           byte[] firstBytes,
                           int startAnchor,
                           int minLength,
                           int nodeCount,
                           ByteForm form) {

    }

    /// Search state threaded through every `match()` call.
    static final class Ctx {

        byte[] data;
        int regionFrom;
        int to;
        int[] slots;
        int[] groupStart;
        int[] locals;
        int loopDepth;
        long steps;
        int searchStart;
        int requireEnd;
        int end;
        ByteForm form;
        /// The form's [ByteForm#reach()].
        int reach;
        /// Whether the search examined the region's end; see [Machine#hitEnd()]. Every node
        /// that finds itself at the end, or a character's length from it, sets it, lookaround
        /// and atomic bodies included, since they share this context.
        boolean hitEnd;

        /// A depth-indexed pool of slot snapshots for lookaround and atomic groups, which break
        /// the recursion spine and so cannot rely on unwinding to restore captures. Pooled and
        /// depth-indexed because the same node can be live twice — a lookaround inside a loop —
        /// and because a clone per entry was an allocation on the hottest path.
        private int[][] snapshots = new int[4][];
        private int depth;

        int[] saveSlots() {
            if (depth == snapshots.length) {
                snapshots = Arrays.copyOf(snapshots, depth * 2);
            }
            if (snapshots[depth] == null || snapshots[depth].length < slots.length) {
                snapshots[depth] = new int[slots.length];
            }
            final int[] saved = snapshots[depth++];
            System.arraycopy(slots, 0, saved, 0, slots.length);
            return saved;
        }

        void restoreSlots(final int[] saved) {
            System.arraycopy(saved, 0, slots, 0, slots.length);
        }

        void releaseSlots() {
            depth--;
        }

        void budget() {
            if (--steps < 0) {
                throw StepBudget.exceeded();
            }
        }
    }

    public abstract static class Node {

        Node next;

        abstract boolean match(Ctx ctx, int pos);

        /// The single byte this node must consume first, or -1 where that is not one known
        /// byte. Answered only to let a lazy run skip positions its continuation cannot
        /// start at: a filter on *where* to try, never a statement about what a try
        /// does. Anything unsure answers -1 and the filter switches off.
        int leadingByte() {
            return -1;
        }
    }

    // -----------------------------------------------------------------------------------
    // The search loop — same contract as every other engine
    // -----------------------------------------------------------------------------------

    /// A matcher-owned machine, holding the reusable per-search state.
    public static final class Machine {

        private final Compiled compiled;
        private final Ctx ctx = new Ctx();
        private final boolean fallsBack;

        /// The last start a search may try; see [#limitStarts].
        private int startLimit = Integer.MAX_VALUE;

        /// A machine for one matcher.
        ///
        /// @param compiled  the compiled tree.
        /// @param fallsBack whether the simulation answers what this machine gives up on, which
        ///                  keeps its search to one flat budget ([StepBudget]).
        public Machine(final Compiled compiled, final boolean fallsBack) {
            this.compiled = compiled;
            this.fallsBack = fallsBack;
            ctx.form = compiled.form();
            ctx.reach = ctx.form.reach();
            ctx.groupStart = new int[compiled.groupCount() + 1];
            ctx.locals = new int[compiled.localCount()];
        }

        /// Bounds the starts a search tries: none past `lastStart`, until bounded again.
        /// [Integer#MAX_VALUE], the default, bounds nothing. `ByteMatcher`'s bounded search sets it
        /// and puts it back. A bounded search is one begun at the region's start, so `\G` holds
        /// there, not where the starts tried begin.
        ///
        /// @param lastStart the last start a search may try.
        public void limitStarts(final int lastStart) {
            this.startLimit = lastStart;
        }

        /// Whether the last [#search] examined the region's end, with the same contract as every
        /// engine's `hitEnd()`.
        ///
        /// @return true if the outcome may depend on what lies past the region.
        public boolean hitEnd() {
            return ctx.hitEnd;
        }

        /// @return the match end offset, or [Search#NO_MATCH].
        public int search(final byte[] data,
                          final int regionFrom,
                          final int start,
                          final int to,
                          final boolean anchored,
                          final int[] slots) {
            ctx.data = data;
            ctx.regionFrom = regionFrom;
            ctx.to = to;
            ctx.slots = slots;
            // A bounded search is one begun at the region's start: `\G` holds there (see limitStarts)
            ctx.searchStart = startLimit == Integer.MAX_VALUE
                    ? start
                    : regionFrom;
            ctx.requireEnd = -1;
            ctx.hitEnd = false;

            final byte[] firstBytes = compiled.firstBytes();
            final int anchor = compiled.startAnchor();
            // An unbounded search tries no start too near the end for the shortest match: it misses
            // there, and a miss hit the end (ByteMatcher's rule). A bounded search, or an anchored
            // attempt, tries those starts as well, up to the end's own for a nullable pattern: an
            // attempt there that dies says whether it read the end.
            int lastStart = startLimit == Integer.MAX_VALUE && !anchored
                    ? to - compiled.minLength()
                    : Math.min(startLimit, to - Math.min(compiled.minLength(), 1));
            // An input-anchored pattern cannot start past the region start, so the walk ends
            // there. Decided once, out here, so the line-anchored walk pays nothing for it.
            if (anchor == Search.ANCHOR_INPUT) {
                lastStart = Math.min(lastStart, regionFrom);
            }

            long left = StepBudget.forSearch(start, to, fallsBack);
            for (int at = start; at <= lastStart; at++) {
                if (cannotStartAt(data, regionFrom, to, at, anchor, firstBytes)) {
                    // Anchored searches stop at the first position no match can begin at.
                    if (anchored) {
                        break;
                    }
                    continue;
                }
                Arrays.fill(slots, -1);
                ctx.loopDepth = 0;
                final long allotted = StepBudget.forAttempt(left);
                ctx.steps = allotted;
                final boolean matchedHere;
                try {
                    matchedHere = compiled.root().match(ctx, at);
                } catch (final StackOverflowError e) {
                    // The stack is already unwound by the time this is catchable, and the
                    // engine holds no state a failed attempt needs. The loop-depth limit
                    // should fire long before this; the catch is the backstop for shapes the
                    // counter does not model, in the D7 containment tradition.
                    throw new Bailout();
                }
                if (matchedHere) {
                    slots[0] = at;
                    slots[1] = ctx.end;
                    return ctx.end;
                }
                left -= allotted - ctx.steps;
                if (anchored) {
                    break;
                }
            }
            return Search.NO_MATCH;
        }

        /// Whether no match can begin at `at`: not an anchor position, inside a character,
        /// or on a byte the pattern cannot start with. The three tests lived in [#search]'s
        /// loop until 2026-09-03, when the encoding plan's form gate took that method from 321 to
        /// 330 bytecodes — over C2's `FreqInlineSize` of 325 — and it stopped inlining into
        /// `ByteMatcher.runLinear`, costing every tree search 6–11% (design 06 §1). Splitting
        /// the predicate out keeps both halves under the threshold; the JIT inlines this one back.
        /// `TestMethodSizes` holds both under it.
        ///
        /// A first-byte table exists only for a non-nullable pattern, so minLength >= 1 caps the
        /// caller's loop at to - 1: at == to is unreachable and the read is in bounds (the D37
        /// audit's proof; the dropped test was the deleted edge iteration's).
        private boolean cannotStartAt(final byte[] data,
                                      final int regionFrom,
                                      final int to,
                                      final int at,
                                      final int anchor,
                                      final byte[] firstBytes) {
            if (at < to && at > regionFrom && anchor != Search.ANCHOR_NONE
                && (anchor == Search.ANCHOR_INPUT || data[at - 1] != '\n')) {
                return true;
            }
            if (ctx.form.splitsCharacter(data, at)) {
                return true;
            }
            return firstBytes != null && firstBytes[data[at] & 0xFF] == 0;
        }
    }
}
