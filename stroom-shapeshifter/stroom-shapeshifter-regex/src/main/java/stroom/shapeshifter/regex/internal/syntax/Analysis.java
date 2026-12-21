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

package stroom.shapeshifter.regex.internal.syntax;

import stroom.shapeshifter.regex.Ambiguity;
import stroom.shapeshifter.regex.internal.chars.AssertionKind;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;

/// First/follow analysis and the one-pass predicate.
///
/// A pattern is one-pass — and so compilable to a straight-line scan plan rather than an
/// automaton — if, recursively:
/// - every alternation has pairwise disjoint first-sets, with at most one nullable branch;
/// - every repetition offering a choice (`min != max`) has a non-nullable body whose
///       first-set is disjoint from whatever can follow it;
/// - no construct is decided by *preference* rather than by the next byte. A branch
///       that can match empty says "stop here", which competes with any later branch that would
///       consume — and if the rest of the pattern can accept, stopping always succeeds, so the
///       choice cannot be settled by lookahead at all.
/// That third rule is easy to miss and its absence is not a slow path but a wrong answer:
/// `(a|ab)` against `"ab"` must yield `"a"`, because the first branch is
/// preferred, whereas a byte-dispatching scan would see `b` and consume it.
/// Under those conditions the next input byte always determines the only possible continuation,
/// so no backtracking is needed and no automaton has to be built.
///
/// The ambiguities this finds are useful in their own right: they say precisely which
/// construct is ambiguous and on which bytes, which makes them a usable authoring diagnostic
/// and not only a compiler decision.
public final class Analysis {

    private Analysis() {
    }

    /// Why a pattern is not one-pass: each construct that is ambiguous, and on which bytes.
    ///
    /// @param root the normalised pattern
    /// @return the ambiguities, empty if the pattern is one-pass
    public static List<Ambiguity> ambiguities(final Hir root) {
        final List<Ambiguity> ambiguities = new ArrayList<>();
        // A match need not consume all input, so at the top level the pattern can always end.
        check(root, new BitSet(256), true, EnumSet.noneOf(AssertionKind.class), ambiguities);
        return ambiguities;
    }

    /// Constructs that compile and run, but whose behaviour is not worth relying on.
    ///
    /// The one case found so far is a capture group repeated with a body that can match empty —
    /// `(a*)*`, `(a?)+`, `(x|)+`. Engines disagree about what such a group
    /// captures, because it depends on whether a final empty iteration is run and whether its
    /// captures are recorded. The construct is also redundant: `(a*)*` accepts exactly what
    /// `(a*)` accepts. Warning is more useful than silently picking an interpretation.
    public static List<String> warnings(final Hir root) {
        final List<String> warnings = new ArrayList<>();
        collectWarnings(root, warnings);
        return warnings;
    }

    private static void collectWarnings(final Hir node, final List<String> out) {
        switch (node) {
            case Hir.Repeat repeat -> {
                if (repeat.max() > 1 && nullable(repeat.body()) && capturesWithin(repeat.body())) {
                    out.add("a capture group is repeated but can match nothing; what it captures "
                            + "is engine-specific, and the repetition is redundant");
                }
                collectWarnings(repeat.body(), out);
            }
            case Hir.Group group -> collectWarnings(group.body(), out);
            case Hir.Concat concat -> concat.items().forEach(item -> collectWarnings(item, out));
            case Hir.Alt alt -> alt.branches().forEach(branch -> collectWarnings(branch, out));
            default -> {
            }
        }
    }

    private static boolean capturesWithin(final Hir node) {
        return switch (node) {
            case Hir.Group group -> group.capturing() || capturesWithin(group.body());
            case Hir.Concat concat -> concat.items().stream().anyMatch(Analysis::capturesWithin);
            case Hir.Alt alt -> alt.branches().stream().anyMatch(Analysis::capturesWithin);
            case Hir.Repeat repeat -> capturesWithin(repeat.body());
            default -> false;
        };
    }

    /// @param follow  bytes that can follow this node.
    /// @param canEnd  whether the match can legitimately finish immediately after this node, which
    ///                is what makes a preferred-empty choice undecidable by lookahead.
    private static void check(final Hir node,
                              final BitSet follow,
                              final boolean canEnd,
                              final Set<AssertionKind> assertionsFollow,
                              final List<Ambiguity> out) {
        switch (node) {
            case Hir.Empty ignored -> {
            }
            case Hir.Bytes ignored -> {
            }
            case Hir.CharClass ignored -> {
            }
            case Hir.Assertion ignored -> {
            }
            case Hir.Backref ignored ->
                out.add(new Ambiguity("backreference", "what it matches depends on what was "
                        + "captured, which no forward-only scan can know"));
            case Hir.Look ignored ->
                out.add(new Ambiguity("lookaround", "requires a nested match"));
            case Hir.Atomic atomic -> {
                out.add(new Ambiguity("atomic group", "backtracking control, and a scan plan "
                        + "does not backtrack"));
                check(atomic.body(), follow, canEnd, assertionsFollow, out);
            }
            case Hir.Group group -> check(group.body(), follow, canEnd, assertionsFollow, out);

            case Hir.Concat concat -> {
                final List<Hir> items = concat.items();
                for (int i = 0; i < items.size(); i++) {
                    check(items.get(i),
                            followWithin(items, i + 1, follow),
                            allNullable(items, i + 1) && canEnd,
                            assertionsFollowing(items, i + 1, assertionsFollow),
                            out);
                }
            }

            case Hir.Alt alt -> {
                final List<Hir> branches = alt.branches();
                int nullableCount = 0;
                for (int i = 0; i < branches.size(); i++) {
                    if (nullable(branches.get(i))) {
                        nullableCount++;
                    }
                    for (int j = i + 1; j < branches.size(); j++) {
                        final BitSet overlap = first(branches.get(i));
                        overlap.and(first(branches.get(j)));
                        if (!overlap.isEmpty()) {
                            out.add(new Ambiguity("alternation",
                                    "branches " + (i + 1) + " and " + (j + 1)
                                    + " can both start with " + render(overlap)));
                        }
                    }
                }
                if (nullableCount > 1) {
                    out.add(new Ambiguity("alternation",
                            nullableCount + " branches can match empty"));
                }

                // A branch that can match empty is always available, so choosing any other
                // branch is a commitment that may have to be undone: if that branch is selected
                // by its first byte and then fails further in, the empty branch was the right
                // answer and a single forward pass cannot go back for it. Order does not rescue
                // this — it only decides which branch wins when both succeed.
                if (nullableCount > 0 && branches.size() > 1) {
                    for (int i = 0; i < branches.size(); i++) {
                        if (nullable(branches.get(i)) || first(branches.get(i)).isEmpty()) {
                            continue;
                        }
                        out.add(new Ambiguity("alternation",
                                "branch " + (i + 1) + " consumes input while another branch can "
                                + "match empty, so committing to it cannot be undone if it fails "
                                + "later"));
                        break;
                    }
                }
                branches.forEach(branch -> check(branch, follow, canEnd, assertionsFollow, out));
            }

            case Hir.Repeat repeat -> {
                final BitSet bodyFirst = first(repeat.body());
                if (repeat.min() != repeat.max()) {
                    final BitSet overlap = (BitSet) bodyFirst.clone();
                    overlap.and(follow);
                    if (!overlap.isEmpty()) {
                        out.add(new Ambiguity("repetition",
                                "the repeated part and what follows it can both start with "
                                + render(overlap)));
                    }
                }
                if (nullable(repeat.body()) && repeat.max() > 1) {
                    out.add(new Ambiguity("repetition", "the repeated part can match empty"));
                } else if (nullable(repeat.body()) && repeat.min() != repeat.max()
                        && capturesWithin(repeat.body())) {
                    // A scan enters an optional part only on a byte it begins with, so one that
                    // can match empty is never entered empty, and a group in it is left unset
                    // where a backtracker enters it and sets the group to the empty match.
                    out.add(new Ambiguity("repetition",
                            "an optional part that can match empty captures, and whether it "
                            + "was entered is not decided by the next byte"));
                }
                if (repeat.min() != repeat.max() && canEnd && !singleElement(repeat.body())) {
                    // Stopping is always available here, so entering another iteration is a
                    // commitment. A body of more than one element can accept its first byte and
                    // then fail, at which point stopping was the right answer — and a forward-only
                    // scan cannot go back for it. A one-element body cannot fail that way.
                    out.add(new Ambiguity("repetition",
                            "the repeated part is more than one element and the match could end "
                            + "here, so entering another repetition cannot be undone if it fails"));
                }
                if (repeat.min() != repeat.max() && givesBack(repeat, bodyFirst, assertionsFollow)) {
                    // Where a repetition ends is settled by where the assertion after it holds,
                    // and it can hold at a position short of where a greedy scan would run to,
                    // which needs the ability to give some input back.
                    out.add(new Ambiguity("repetition",
                            "a repetition followed by a word boundary or an anchor can end where "
                            + "the assertion holds short of where a forward-only scan stops"));
                }
                if (!repeat.greedy() && repeat.min() != repeat.max() && canEnd && !bodyFirst.isEmpty()) {
                    // A lazy repetition prefers to stop, and if the pattern can end here then
                    // stopping always succeeds — so a scan that consumes greedily would be wrong.
                    out.add(new Ambiguity("repetition",
                            "a lazy repetition that could stop at the end of the match is decided "
                            + "by preference, not by the next byte"));
                }
                final BitSet bodyFollow = (BitSet) follow.clone();
                bodyFollow.or(bodyFirst);
                check(repeat.body(), bodyFollow, canEnd, assertionsFollow, out);
            }
        }
    }

    /// True if the node consumes exactly one element, so it cannot accept a first byte and then
    /// fail. Only such a body is safe to enter without the ability to change one's mind.
    private static boolean singleElement(final Hir node) {
        return switch (node) {
            case Hir.CharClass ignored -> true;
            case Hir.Bytes bytes -> bytes.value().length == 1;
            case Hir.Group group -> singleElement(group.body());
            default -> false;
        };
    }

    /// Whether an assertion that follows a repetition may hold where the repetition stops short
    /// of the longest run a forward-only scan takes. Such a stop is the start of an iteration the
    /// scan took, so the byte after it is one the body begins with, and the byte before it one the
    /// body ends with, or, with no iteration, whatever preceded the repetition.
    ///
    /// A word boundary may hold at any of those stops. A line end holds before a newline, so
    /// only where the body may begin with one; a line start after a newline, or at the region's
    /// start, so where the body may take a newline or take nothing; the input's start only where
    /// the body may take nothing; the input's end never short of it.
    private static boolean givesBack(final Hir.Repeat repeat,
                                     final BitSet bodyFirst,
                                     final Set<AssertionKind> assertionsFollow) {
        final boolean mayTakeNothing = repeat.min() == 0 || nullable(repeat.body());
        for (final AssertionKind kind : assertionsFollow) {
            final boolean holdsShort = switch (kind) {
                case WORD_BOUNDARY, NOT_WORD_BOUNDARY, WORD_BOUNDARY_ASCII, NOT_WORD_BOUNDARY_ASCII -> true;
                case END_LINE -> bodyFirst.get('\n');
                case START_LINE -> mayTakeNothing || consumable(repeat.body()).get('\n');
                case START_INPUT, PREVIOUS_MATCH_END -> mayTakeNothing;
                case END_INPUT -> false;
            };
            if (holdsShort) {
                return true;
            }
        }
        return false;
    }

    /// The assertions reached from `from` without consuming anything, and those that follow the
    /// concatenation when every item from there can match empty.
    private static Set<AssertionKind> assertionsFollowing(final List<Hir> items,
                                                     final int from,
                                                     final Set<AssertionKind> outer) {
        final Set<AssertionKind> kinds = assertionsWithin(items, from);
        if (allNullable(items, from)) {
            kinds.addAll(outer);
        }
        return kinds;
    }

    /// The assertions reached from `from` without consuming anything: those of each item up to
    /// and including the first that cannot match empty.
    private static Set<AssertionKind> assertionsWithin(final List<Hir> items, final int from) {
        final Set<AssertionKind> kinds = EnumSet.noneOf(AssertionKind.class);
        for (int i = from; i < items.size(); i++) {
            kinds.addAll(leadingAssertions(items.get(i)));
            if (!nullable(items.get(i))) {
                break;
            }
        }
        return kinds;
    }

    // The assertions a node may meet before it consumes anything.
    private static Set<AssertionKind> leadingAssertions(final Hir node) {
        return switch (node) {
            case Hir.Assertion assertion -> EnumSet.of(assertion.kind());
            case Hir.Group group -> leadingAssertions(group.body());
            case Hir.Concat concat -> assertionsWithin(concat.items(), 0);
            case Hir.Alt alt -> {
                final Set<AssertionKind> kinds = EnumSet.noneOf(AssertionKind.class);
                alt.branches().forEach(branch -> kinds.addAll(leadingAssertions(branch)));
                yield kinds;
            }
            // Including a repetition: an optional one may be skipped, one whose body can match
            // empty and repeats is refused, and any other consumes before what follows it.
            default -> EnumSet.noneOf(AssertionKind.class);
        };
    }

    // Every byte a node may consume, wherever in its match.
    private static BitSet consumable(final Hir node) {
        final BitSet bytes = new BitSet(256);
        switch (node) {
            case Hir.Bytes literal -> {
                for (final byte b : literal.value()) {
                    bytes.set(b & 0xFF);
                }
            }
            case Hir.CharClass ignored -> bytes.or(first(node));
            case Hir.Group group -> bytes.or(consumable(group.body()));
            case Hir.Atomic atomic -> bytes.or(consumable(atomic.body()));
            case Hir.Repeat repeat -> bytes.or(consumable(repeat.body()));
            case Hir.Concat concat -> concat.items().forEach(item -> bytes.or(consumable(item)));
            case Hir.Alt alt -> alt.branches().forEach(branch -> bytes.or(consumable(branch)));
            case Hir.Backref ignored -> bytes.set(0, 256);
            default -> {
            }
        }
        return bytes;
    }

    /// True if every item from `from` onwards can match empty.
    private static boolean allNullable(final List<Hir> items, final int from) {
        for (int i = from; i < items.size(); i++) {
            if (!nullable(items.get(i))) {
                return false;
            }
        }
        return true;
    }

    /// What can follow the item at `from - 1` within a concatenation.
    private static BitSet followWithin(final List<Hir> items, final int from, final BitSet outer) {
        final BitSet result = new BitSet(256);
        for (int i = from; i < items.size(); i++) {
            result.or(first(items.get(i)));
            if (!nullable(items.get(i))) {
                return result;
            }
        }
        result.or(outer);
        return result;
    }

    /// The set of bytes a match of this node can begin with.
    public static BitSet first(final Hir node) {
        final BitSet result = new BitSet(256);
        switch (node) {
            case Hir.Empty ignored -> {
            }
            case Hir.Assertion ignored -> {
            }
            case Hir.Bytes bytes -> {
                if (bytes.value().length > 0) {
                    result.set(bytes.value()[0] & 0xFF);
                }
            }
            case Hir.CharClass charClass -> result.or(charClass.leadBytes());
            case Hir.Backref ignored -> result.set(0, 256); // could match anything it captured
            case Hir.Look ignored -> {
            }
            case Hir.Atomic atomic -> result.or(first(atomic.body()));
            case Hir.Group group -> result.or(first(group.body()));
            case Hir.Repeat repeat -> result.or(first(repeat.body()));
            case Hir.Alt alt -> alt.branches().forEach(branch -> result.or(first(branch)));
            case Hir.Concat concat -> {
                for (final Hir item : concat.items()) {
                    result.or(first(item));
                    if (!nullable(item)) {
                        break;
                    }
                }
            }
        }
        return result;
    }

    public static boolean nullable(final Hir node) {
        return switch (node) {
            case Hir.Empty ignored -> true;
            case Hir.Assertion ignored -> true;
            case Hir.Bytes bytes -> bytes.value().length == 0;
            case Hir.CharClass ignored -> false;
            case Hir.Backref ignored -> true; // the group may have captured the empty string
            case Hir.Look ignored -> true;
            case Hir.Atomic atomic -> nullable(atomic.body());
            case Hir.Group group -> nullable(group.body());
            case Hir.Repeat repeat -> repeat.min() == 0 || nullable(repeat.body());
            case Hir.Alt alt -> alt.branches().stream().anyMatch(Analysis::nullable);
            case Hir.Concat concat -> concat.items().stream().allMatch(Analysis::nullable);
        };
    }

    /// True if the pattern contains a construct only the unbounded backtracker can run: a
    /// backreference, lookaround, an atomic group, or `\G`. Decided on the HIR rather
    /// than the compiled program so that `BytePattern` can pick the engine before deciding
    /// how to compile.
    public static boolean fancy(final Hir node) {
        return switch (node) {
            case Hir.Backref ignored -> true;
            case Hir.Look ignored -> true;
            case Hir.Atomic ignored -> true;
            case Hir.Assertion assertion -> assertion.kind() == AssertionKind.PREVIOUS_MATCH_END;
            case Hir.Group group -> fancy(group.body());
            case Hir.Repeat repeat -> fancy(repeat.body());
            case Hir.Concat concat -> concat.items().stream().anyMatch(Analysis::fancy);
            case Hir.Alt alt -> alt.branches().stream().anyMatch(Analysis::fancy);
            default -> false;
        };
    }

    /// The start-position constraint every match obeys: 0 for none, 1 when every match begins
    /// at a line start, 2 when every match begins at the region start. The HIR twin of the
    /// `Nfa` entry-closure analysis, for engines that execute the tree rather than the
    /// program.
    public static int startAnchor(final Hir node) {
        // A line start met after an optional item that may have consumed a newline is no anchor
        // on where the match began: `(?m)\n?^b` matches from the newline
        return leading(node, kind -> switch (kind) {
            case START_INPUT -> 2;
            case START_LINE -> 1;
            default -> 0;
        }, 2, anchor -> anchor == 1 ? 0 : anchor);
    }

    /// True when every match begins where the search began: every path through the pattern
    /// meets `\G` before it consumes a byte. Such a pattern asked unanchored gives what it gives
    /// anchored, as one led by `\A` does; one that merely contains `\G` need not.
    public static boolean leadsWithSearchStart(final Hir node) {
        // Once past the search's start no path meets `\G`, so an optional item before it consumed
        // nothing on any path that matches
        return leading(node, kind -> kind == AssertionKind.PREVIOUS_MATCH_END ? 1 : 0, 1, anchor -> anchor) > 0;
    }

    // The strongest rank of an assertion every match meets before it consumes a byte, by `rank`
    // (0 for none, up to `strongest`): the walk startAnchor() and leadsWithSearchStart() share.
    // An assertion met after an optional item that may consume is ranked again by
    // `afterConsuming`: an anchor to one position still fixes where the match began, as it held
    // only where nothing was consumed, but an anchor that holds at many may hold after them.
    private static int leading(final Hir node,
                               final ToIntFunction<AssertionKind> rank,
                               final int strongest,
                               final IntUnaryOperator afterConsuming) {
        return switch (node) {
            case Hir.Assertion assertion -> rank.applyAsInt(assertion.kind());
            case Hir.Group group -> leading(group.body(), rank, strongest, afterConsuming);
            case Hir.Atomic atomic -> leading(atomic.body(), rank, strongest, afterConsuming);
            case Hir.Repeat repeat -> repeat.min() >= 1
                    ? leading(repeat.body(), rank, strongest, afterConsuming)
                    : 0;
            case Hir.Alt alt -> {
                int weakest = strongest;
                for (final Hir branch : alt.branches()) {
                    weakest = Math.min(weakest, leading(branch, rank, strongest, afterConsuming));
                }
                yield weakest;
            }
            case Hir.Concat concat -> {
                boolean consumed = false;
                for (final Hir item : concat.items()) {
                    final int anchor = leading(item, rank, strongest, afterConsuming);
                    if (anchor > 0) {
                        yield consumed
                                ? afterConsuming.applyAsInt(anchor)
                                : anchor;
                    }
                    if (!nullable(item)) {
                        yield 0;
                    }
                    consumed |= byteLength(item)[1] > 0;
                }
                yield 0;
            }
            default -> 0;
        };
    }

    /// Whether any assertion in this node is `\G` — an anchor relative to where the
    /// search *started*, not to a position in the data. Every other anchor is a
    /// positional predicate; this one moves if the search's starting offset moves, which is
    /// exactly what the end-anchored tail-window jump does, so the jump is refused for
    /// patterns that carry it (`design/06-performance-plan.md` §6 Phase 2, audited).
    public static boolean anchorsToSearchStart(final Hir node) {
        return switch (node) {
            case Hir.Assertion assertion -> assertion.kind() == AssertionKind.PREVIOUS_MATCH_END;
            case Hir.Group group -> anchorsToSearchStart(group.body());
            case Hir.Atomic atomic -> anchorsToSearchStart(atomic.body());
            case Hir.Look look -> anchorsToSearchStart(look.body());
            case Hir.Repeat repeat -> anchorsToSearchStart(repeat.body());
            case Hir.Concat concat ->
                concat.items().stream().anyMatch(Analysis::anchorsToSearchStart);
            case Hir.Alt alt ->
                alt.branches().stream().anyMatch(Analysis::anchorsToSearchStart);
            case Hir.Empty ignored -> false;
            case Hir.Bytes ignored -> false;
            case Hir.CharClass ignored -> false;
            case Hir.Backref ignored -> false;
        };
    }

    /// Sentinel for [#byteLength]: no finite upper bound.
    public static final int UNBOUNDED_LENGTH = Integer.MAX_VALUE;

    /// The trailing anchor every match of this node ends on: [AssertionKind#END_INPUT],
    /// [AssertionKind#END_LINE], or null for none — the mirror of the leading-anchor
    /// analysis, kept as `BytePattern.trailingAnchor()`.
    ///
    /// Conservative in the leading analysis's manner: the backward walk through a concat
    /// looks only through *pure zero-width* items (`max == 0`). Looking through
    /// an empty-capable item that can also consume — `a$x?` — would be sound for
    /// `END_INPUT`, where nothing can be consumed past the region end, but is provably
    /// unsound for `END_LINE`: `(?m)a$\n?` can end just past a line end. One rule,
    /// the safe direction; null loses a caller a fast path, never a match.
    public static AssertionKind trailingAnchor(final Hir node) {
        return switch (node) {
            case Hir.Assertion assertion ->
                assertion.kind() == AssertionKind.END_INPUT || assertion.kind() == AssertionKind.END_LINE
                        ? assertion.kind()
                        : null;
            case Hir.Group group -> trailingAnchor(group.body());
            case Hir.Atomic atomic -> trailingAnchor(atomic.body());
            case Hir.Concat concat -> {
                for (int i = concat.items().size() - 1; i >= 0; i--) {
                    final Hir item = concat.items().get(i);
                    final AssertionKind kind = trailingAnchor(item);
                    if (kind != null) {
                        yield kind;
                    }
                    if (byteLength(item)[1] > 0) {
                        yield null;
                    }
                }
                yield null;
            }
            case Hir.Alt alt -> {
                // The weakest branch governs: INPUT only if every branch is INPUT, LINE if
                // every branch is at least LINE, null the moment any branch is unanchored.
                AssertionKind weakest = AssertionKind.END_INPUT;
                for (final Hir branch : alt.branches()) {
                    final AssertionKind kind = trailingAnchor(branch);
                    if (kind == null) {
                        yield null;
                    }
                    if (kind == AssertionKind.END_LINE) {
                        weakest = AssertionKind.END_LINE;
                    }
                }
                yield weakest;
            }
            // Every iteration ends with a full match of the body, so the last one carries the
            // body's anchor — unless zero iterations are allowed, when a match can be empty
            // and end anywhere.
            case Hir.Repeat repeat -> repeat.min() >= 1
                    ? trailingAnchor(repeat.body())
                    : null;
            case Hir.Empty ignored -> null;
            case Hir.Look ignored -> null;
            case Hir.Bytes ignored -> null;
            case Hir.CharClass ignored -> null;
            case Hir.Backref ignored -> null;
        };
    }

    /// The minimum and maximum number of bytes a match of this node can span, with
    /// [#UNBOUNDED_LENGTH] for "no maximum". What makes bounded lookbehind implementable:
    /// the candidate start positions for a match ending at the cursor are exactly
    /// `[cursor - max, cursor - min]`.
    ///
    /// A backreference has no static length at all, which is why a lookbehind containing one is
    /// refused at compile time — the same rule, for the same reason, as the JDK's "obvious
    /// maximum length" restriction.
    public static int[] byteLength(final Hir node) {
        return switch (node) {
            case Hir.Empty ignored -> new int[]{0, 0};
            case Hir.Assertion ignored -> new int[]{0, 0};
            case Hir.Look ignored -> new int[]{0, 0};
            case Hir.Bytes bytes -> new int[]{bytes.value().length, bytes.value().length};
            case Hir.CharClass charClass -> charClass.lengths().clone();
            case Hir.Backref ignored -> new int[]{0, UNBOUNDED_LENGTH};
            case Hir.Group group -> byteLength(group.body());
            case Hir.Atomic atomic -> byteLength(atomic.body());
            case Hir.Concat concat -> {
                // Both bounds accumulate in long and saturate, because a legal repetition can
                // already exceed an int: a{1500000000}a{1500000000} is a valid pattern whose
                // minimum overflows to a negative, and a negative minimum poisons every
                // consumer from Nfa.minLength down into index arithmetic. Saturating the
                // minimum at MAX_VALUE stays a true lower bound — no input an array can hold
                // reaches it — and the maximum saturates to its own "no finite bound" sentinel.
                long min = 0;
                long max = 0;
                for (final Hir item : concat.items()) {
                    final int[] bounds = byteLength(item);
                    min = Math.min(min + bounds[0], Integer.MAX_VALUE);
                    max = max == UNBOUNDED_LENGTH || bounds[1] == UNBOUNDED_LENGTH
                            ? UNBOUNDED_LENGTH
                            : Math.min(max + bounds[1], UNBOUNDED_LENGTH);
                }
                yield new int[]{(int) min, (int) max};
            }
            case Hir.Alt alt -> {
                int min = UNBOUNDED_LENGTH;
                int max = 0;
                for (final Hir branch : alt.branches()) {
                    final int[] bounds = byteLength(branch);
                    min = Math.min(min, bounds[0]);
                    max = Math.max(max, bounds[1]);
                }
                yield new int[]{min, max};
            }
            case Hir.Repeat repeat -> {
                final int[] body = byteLength(repeat.body());
                // Saturating, like the Concat case: the product of two legal ints overflows.
                final int min = (int) Math.min((long) body[0] * repeat.min(), Integer.MAX_VALUE);
                if (body[1] == 0) {
                    yield new int[]{0, 0}; // only empty iterations, however many
                }
                if (repeat.isUnbounded() || body[1] == UNBOUNDED_LENGTH) {
                    yield new int[]{min, UNBOUNDED_LENGTH};
                }
                final long max = (long) body[1] * repeat.max();
                yield new int[]{min, max > Integer.MAX_VALUE
                        ? UNBOUNDED_LENGTH
                        : (int) max};
            }
        };
    }

    static String render(final BitSet set) {
        final int cardinality = set.cardinality();
        if (cardinality > 8) {
            return cardinality + " different byte values";
        }
        final StringBuilder sb = new StringBuilder("{");
        for (int i = set.nextSetBit(0); i >= 0; i = set.nextSetBit(i + 1)) {
            if (sb.length() > 1) {
                sb.append(' ');
            }
            sb.append(i >= 0x20 && i < 0x7F
                    ? "'" + (char) i + "'"
                    : String.format("0x%02X", i));
        }
        return sb.append('}').toString();
    }
}
