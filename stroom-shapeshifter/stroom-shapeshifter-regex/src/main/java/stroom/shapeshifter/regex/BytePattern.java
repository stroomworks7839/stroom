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

package stroom.shapeshifter.regex;

import stroom.shapeshifter.regex.comb.Matcher;
import stroom.shapeshifter.regex.internal.Search;
import stroom.shapeshifter.regex.internal.chars.AssertionKind;
import stroom.shapeshifter.regex.internal.chars.ByteForm;
import stroom.shapeshifter.regex.internal.nfa.Nfa;
import stroom.shapeshifter.regex.internal.nfa.NfaCompiler;
import stroom.shapeshifter.regex.internal.nfa.Reverse;
import stroom.shapeshifter.regex.internal.plan.Plan;
import stroom.shapeshifter.regex.internal.plan.PlanCompiler;
import stroom.shapeshifter.regex.internal.syntax.Analysis;
import stroom.shapeshifter.regex.internal.syntax.Hir;
import stroom.shapeshifter.regex.internal.syntax.Lowering;
import stroom.shapeshifter.regex.internal.syntax.Normalise;
import stroom.shapeshifter.regex.internal.syntax.Parser;
import stroom.shapeshifter.regex.internal.tree.NodeTree;
import stroom.shapeshifter.regex.internal.tree.TreeCompiler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/// A pattern compiled for byte-level matching.
///
/// Immutable and safe to share; obtain a [ByteMatcher] per thread to match with.
///
/// ## What this slice supports
/// - Input in UTF-8, in a single-byte table encoding, or RAW ([Encoding]). Any other
///       encoding is the caller's to transcode first.
/// - The RE2 subset, plus the constructs beyond it — backreferences, lookaround, atomic
///       groups and possessive quantifiers, `\Q...\E` and `\G` — which run on the
///       tree-walking backtracker ([Engine#TREE], with [Engine#FANCY] as its
///       structural fallback) and give up the linear-time guarantee for a step budget
///       ([MatchLimitException]).
/// - Every execution tier. A *one-pass* pattern compiles to a straight-line scan
///       plan; anything else runs the tree engine first, with the Pike VM preserving the
///       linear-time promise beneath it and the flat backtrackers as pinnable witnesses. The
///       choice is the compiler's and the results are identical wherever two engines can both
///       run a pattern — [#explain()] reports which was chosen, and [#analyse]
///       explains why a pattern was ambiguous, which is often an authoring mistake worth
///       seeing.
/// - Complete inputs only: byte arrays and byte slices, never a window that can still
///       grow (D37 retired the streaming surface).
/// ## Characters, not bytes
///
/// Character classes are defined over code points and compiled into the byte sequences that
/// encode them, so `.`, `[^,]` and `[a-zé]` each match a whole character
/// however many bytes it occupies, and a group span can never split one. Where it is provably
/// equivalent — an ASCII-only class, or an unbounded repeat of a class containing every
/// non-ASCII code point — matching still runs at byte level, so the common patterns keep the
/// fast path.
public final class BytePattern {

    private final String pattern;
    private final Set<Flag> flags;

    /// The parser's trailing-anchor conclusion, computed once from the normalised parse and
    /// kept as [#trailingAnchor()] — the mirror of the leading fact.
    private final TrailingAnchor trailingAnchor;

    /// The maximum bytes a match can span (`Analysis.byteLength`'s upper bound, with
    /// its unbounded sentinel), computed once from the normalised parse beside the trailing
    /// anchor. Together they license the tail-window jump: an END_INPUT match must end at the
    /// region end and spans at most this, so no candidate start exists before
    /// `regionTo - maxLength`.
    private final int maxLength;

    /// Whether the pattern contains `\G`, whose reference point is the search start —
    /// the one anchor the tail-window jump would move; the jump is refused for it.
    private final boolean anchorsToSearchStart;

    /// Whether every match begins where the search began (`\G` leading every path): published
    /// as [LeadingAnchor#SEARCH_START].
    private final boolean ledBySearchStart;

    /// The reverse start-finding program (§6 Phase 4) — non-null only for an unbounded
    /// END_INPUT-anchored, cleanly-reversible pattern that is not input-anchored at the
    /// front; see [stroom.shapeshifter.regex.internal.nfa.Reverse]. Compiled once, here,
    /// so every matcher shares it.
    private final Nfa reverse;
    private final Plan plan;
    private final Nfa nfa;
    private final List<Ambiguity> ambiguities;
    private final List<String> warnings;
    private final List<String> groupNames;

    /// The input encoding this pattern was lowered for (design/19 phase 1). Part of the
    /// pattern's identity, like its flags: the same source text compiled for two encodings
    /// is two different byte machines.
    private final Encoding encoding;

    /// The encoding's byte facts, computed once — the matcher's boundary gate reads these.
    private final ByteForm form;

    /// The engine every search must use, or null to leave the compiled machines their normal
    /// order — the tree engine first with its fallback beneath it. Only set by
    /// [#compileForcing], and only for testing and diagnostics.
    private final Engine forced;

    /// The node-tree compilation, built for every fancy and every ambiguous pattern — since
    /// D31/D32 the tree engine runs first on both — and when [Engine#TREE] was forced.
    /// Null for a one-pass pattern, and when another engine was forced.
    private final NodeTree.Compiled tree;

    /// The one constructor: the audit retired the telescoping overloads so no call site
    /// hides behind implied defaults — every factory now passes the full argument list, with
    /// its absent artifacts as visible nulls rather than an overload's silent ones.
    private BytePattern(final String pattern,
                        final Set<Flag> flags,
                        final Encoding encoding,
                        final TrailingAnchor trailingAnchor,
                        final int maxLength,
                        final boolean anchorsToSearchStart,
                        final boolean ledBySearchStart,
                        final Plan plan,
                        final Nfa nfa,
                        final List<Ambiguity> ambiguities,
                        final List<String> warnings,
                        final List<String> groupNames,
                        final Nfa reverse,
                        final Engine forced,
                        final NodeTree.Compiled tree) {
        this.reverse = reverse;
        this.tree = tree;
        this.forced = forced;
        this.pattern = pattern;
        this.flags = flags;
        this.encoding = encoding;
        this.form = ByteForm.of(encoding);
        this.trailingAnchor = trailingAnchor;
        this.maxLength = maxLength;
        this.anchorsToSearchStart = anchorsToSearchStart;
        this.ledBySearchStart = ledBySearchStart;
        this.plan = plan;
        this.nfa = nfa;
        this.ambiguities = ambiguities;
        this.warnings = warnings;
        this.groupNames = groupNames;
    }

    public static BytePattern compile(final String pattern) {
        return compile(pattern, EnumSet.noneOf(Flag.class));
    }

    public static BytePattern compile(final String pattern, final Flag... flags) {
        return compile(pattern, flags.length == 0
                ? EnumSet.noneOf(Flag.class)
                : EnumSet.of(flags[0], flags));
    }

    public static BytePattern compile(final String pattern, final Set<Flag> flags) {
        return compile(pattern, flags, Encoding.UTF_8);
    }

    /// Compiles for an input encoding (design/19 phase 1; the language spec's §4.0–4.5). The
    /// sealed [Encoding] hierarchy is the whole set this library can lower — UTF-8, RAW and a
    /// single-byte table — and a caller holding a richer encoding vocabulary maps onto this one
    /// at the seam.
    public static BytePattern compile(final String pattern,
                                      final Set<Flag> flags,
                                      final Encoding encoding) {
        Objects.requireNonNull(encoding, "encoding");
        final Parser.Result parsed = Parser.parse(pattern, flags, ByteForm.of(encoding));
        return compile(parsed.root(), parsed.groupCount(), parsed.groupNames(),
                parsed.warnings(), pattern, flags, encoding, null);
    }

    /// Compiles a composed matcher.
    ///
    /// The composition is lowered into the same representation a regex parses into, so from here
    /// on the two are indistinguishable — same analysis, same tier selection, same plan. Use
    /// [stroom.shapeshifter.regex.comb.MatcherLibrary] rather than calling this directly.
    public static BytePattern compile(final Matcher matcher,
                                      final Map<String, Matcher> library,
                                      final Set<Flag> flags) {
        return compile(matcher, library, flags, Encoding.UTF_8);
    }

    /// A composed matcher for an input encoding — RAW for a binary composition (design 38).
    public static BytePattern compile(final Matcher matcher,
                                      final Map<String, Matcher> library,
                                      final Set<Flag> flags,
                                      final Encoding encoding) {
        Objects.requireNonNull(encoding, "encoding");
        final Lowering.Result lowered = Lowering.lower(matcher, library, flags, ByteForm.of(encoding));
        return compile(lowered.root(), lowered.groupCount(), lowered.groupNames(),
                lowered.warnings(), describe(matcher), flags, encoding, null);
    }

    /// The one compile path: every factory, forced or not, ends here.
    ///
    /// Unforced, the compiler chooses: a fancy pattern runs on the tree, with the unbounded
    /// backtracker beneath it; a one-pass pattern compiles to a scan plan; anything else to the
    /// automaton, with the tree taking the searches its budget refuses (D31, D32). Forced, it
    /// builds the one machine named: the tree alone, or the automaton for the flat engines.
    private static BytePattern compile(final Hir parsed,
                                       final int groupCount,
                                       final List<String> groupNames,
                                       final List<String> parseWarnings,
                                       final String description,
                                       final Set<Flag> flags,
                                       final Encoding encoding,
                                       final Engine forced) {
        // Factoring shared prefixes out of alternations makes patterns like (GET|POST|PUT)
        // decidable one byte at a time, so they reach tier 0 instead of the NFA.
        final Hir root = Normalise.normalise(parsed, ByteForm.of(encoding));
        final Set<Flag> copy = copyFlags(flags);
        final TrailingAnchor trailingAnchor = trailing(root);
        final int maxLength = Analysis.byteLength(root)[1];
        final List<String> warnings = merged(parseWarnings, root);

        if (forced == Engine.TREE) {
            final NodeTree.Compiled tree = TreeCompiler.compile(root, groupCount, description, encoding);
            final boolean movesWithSearchStart = Analysis.anchorsToSearchStart(root);
            return new BytePattern(description, copy, encoding, trailingAnchor,
                    maxLength, movesWithSearchStart, Analysis.leadsWithSearchStart(root), null, null,
                    List.of(), warnings, groupNames,
                    reverseProgram(root, trailingAnchor, maxLength,
                            tree.startAnchor() == Search.ANCHOR_INPUT, movesWithSearchStart,
                            description, encoding),
                    forced, tree);
        }
        if (forced != null) {
            // A flat engine: the automaton, which the simulation and both backtrackers run
            final Nfa nfa = NfaCompiler.compile(root, groupCount, description, encoding);
            if (forced != Engine.FANCY && nfa.fancy()) {
                throw new IllegalArgumentException(
                        "the pattern needs the unbounded backtracker, which cannot be overridden: "
                        + description);
            }
            // Only a fancy pattern can carry \G, so only a fancy one pays for the walk.
            final boolean movesWithSearchStart = nfa.fancy() && Analysis.anchorsToSearchStart(root);
            return new BytePattern(description, copy, encoding, trailingAnchor,
                    maxLength, movesWithSearchStart,
                    movesWithSearchStart && Analysis.leadsWithSearchStart(root), null, nfa,
                    Analysis.ambiguities(root), warnings, groupNames,
                    nfa.fancy()
                            ? null
                            : reverseProgram(root, trailingAnchor, maxLength,
                                    nfa.startAnchor() == Search.ANCHOR_INPUT, false,
                                    description, encoding),
                    forced, null);
        }

        // A pattern using a construct outside the regular subset — a backreference, lookaround,
        // an atomic group, \G — can only run on the unbounded backtracker, so neither the
        // one-pass analysis nor the tier choice below applies to it. The construct itself is the
        // author's opt-in; explain() names the engine.
        if (Analysis.fancy(root)) {
            final Nfa nfa = NfaCompiler.compileFancy(root, groupCount, description,
                    encoding);
            // The tree engine is the primary for fancy patterns (D31); the flat engine stays
            // as the structural fallback when recursion depth gives out.
            return new BytePattern(description, copy, encoding, trailingAnchor, maxLength,
                    Analysis.anchorsToSearchStart(root), Analysis.leadsWithSearchStart(root), null, nfa,
                    List.of(), warnings, groupNames, null, null,
                    TreeCompiler.compile(
                            root, groupCount, description, encoding));
        }

        // A one-pass pattern can be decided by looking at one upcoming byte, so it compiles to a
        // scan plan with no automaton. Anything else needs the NFA simulation.
        final List<Ambiguity> ambiguities = Analysis.ambiguities(root);
        if (ambiguities.isEmpty()) {
            final Plan plan = PlanCompiler.compile(root, groupCount, description,
                    encoding);
            // \G forces the fancy path above (Analysis.fancy owns that classification),
            // so the search-start fact is false here by construction — the walk is skipped.
            return new BytePattern(description, copy, encoding, trailingAnchor, maxLength,
                    false, false, plan, null,
                    ambiguities, warnings, groupNames,
                    reverseProgram(root, trailingAnchor, maxLength,
                            plan.leadingAnchor() == AssertionKind.START_INPUT, false,
                            description, encoding),
                    null, null);
        }
        final Nfa nfa = NfaCompiler.compile(root, groupCount, description, encoding);
        // Ambiguous patterns carry the tree too: it takes the searches the bounded
        // backtracker's budget refuses, with the simulation as the linear-time fallback (D31).
        return new BytePattern(description, copy, encoding, trailingAnchor, maxLength,
                false, false, null, nfa,
                ambiguities, warnings, groupNames,
                reverseProgram(root, trailingAnchor, maxLength,
                        nfa.startAnchor() == Search.ANCHOR_INPUT, false,
                        description, encoding),
                null, TreeCompiler.compile(
                        root, groupCount, description, encoding));
    }

    /// A short rendering of a composition, for [#explain()] and error messages.
    private static String describe(final Matcher matcher) {
        return switch (matcher) {
            case final Matcher.Tag tag -> "tag(" + tag.text() + ")";
            case final Matcher.Characters characters -> "takeWhile(" + characters.classExpression() + ")";
            case final Matcher.Until until -> "takeUntil(" + Character.toString(until.codePoint()) + ")";
            case final Matcher.Regex regex -> "regex(" + regex.pattern() + ")";
            case final Matcher.Ref ref -> ref.name();
            case final Matcher.Labelled labelled -> describe(labelled.body()) + " as " + labelled.label();
            case final Matcher.Sequence sequence -> sequence.items().stream()
                    .map(BytePattern::describe)
                    .collect(Collectors.joining(", ", "sequence(", ")"));
            case final Matcher.Choice choice -> choice.alternatives().stream()
                    .map(BytePattern::describe)
                    .collect(Collectors.joining(", ", "choice(", ")"));
            case final Matcher.Repeat repeat -> "repeat(" + describe(repeat.body()) + ")";
            case final Matcher.Peek peek -> "peek(" + describe(peek.body()) + ")";
            case final Matcher.Not not -> "not(" + describe(not.body()) + ")";
        };
    }

    /// Compiles for a named engine, whether or not the compiler would have chosen it.
    ///
    /// For testing and diagnostics, and the mechanism the correctness argument rests on: every
    /// engine must produce identical results, so running one pattern through all of them and
    /// comparing is how that is established, rather than inferring it from each agreeing with
    /// `java.util.regex` separately. It is also how their costs are compared on equal terms.
    ///
    /// @throws IllegalArgumentException if the engine cannot run the pattern:
    ///                                  [Engine#SCAN_PLAN] refuses a pattern that is not
    ///                                  one-pass, and [Engine#SIMULATE] and
    ///                                  [Engine#BACKTRACK] refuse a fancy pattern, whose
    ///                                  constructs only the backtracking engines can run.
    public static BytePattern compileForcing(final Engine engine,
                                             final String pattern,
                                             final Set<Flag> flags) {
        return compileForcing(engine, pattern, flags, Encoding.UTF_8);
    }

    /// Compiles for a named engine and an input encoding, so that every engine can be compared
    /// with the others under each encoding the library lowers for, as [#compileForcing(Engine,
    /// String, Set)] compares them under UTF-8.
    ///
    /// @param engine   the engine every search must use
    /// @param pattern  the pattern
    /// @param flags    its flags
    /// @param encoding the encoding the input is in
    /// @return the pattern, compiled for that engine alone
    /// @throws IllegalArgumentException if the engine cannot run the pattern, as
    ///                                  [#compileForcing(Engine, String, Set)] says
    public static BytePattern compileForcing(final Engine engine,
                                             final String pattern,
                                             final Set<Flag> flags,
                                             final Encoding encoding) {
        Objects.requireNonNull(engine, "engine");
        Objects.requireNonNull(encoding, "encoding");
        if (engine == Engine.SCAN_PLAN) {
            final BytePattern compiled = compile(pattern, flags, encoding);
            if (compiled.engine() != Engine.SCAN_PLAN) {
                throw new IllegalArgumentException(
                        "pattern is not one-pass, so it cannot run as a scan plan: " + pattern);
            }
            return compiled;
        }
        final Parser.Result parsed = Parser.parse(pattern, flags, ByteForm.of(encoding));
        return compile(parsed.root(), parsed.groupCount(), parsed.groupNames(),
                parsed.warnings(), pattern, flags, encoding, engine);
    }

    /// The engine every search must use, or null to run the machines in their normal order.
    Engine forced() {
        return forced;
    }

    /// The node-tree compilation — present for every fancy and ambiguous pattern, and when
    /// [Engine#TREE] was forced — or null for a one-pass pattern or another forced engine.
    NodeTree.Compiled tree() {
        return tree;
    }

    /// The parse's own warnings ahead of the analysis's — one list on the compiled pattern.
    private static List<String> merged(final List<String> parseWarnings, final Hir root) {
        if (parseWarnings.isEmpty()) {
            return Analysis.warnings(root);
        }
        final List<String> merged = new java.util.ArrayList<>(parseWarnings);
        merged.addAll(Analysis.warnings(root));
        return merged;
    }

    /// A defensive [EnumSet] copy, tolerating the empty immutable sets callers pass.
    private static Set<Flag> copyFlags(final Set<Flag> flags) {
        return flags.isEmpty()
                ? EnumSet.noneOf(Flag.class)
                : EnumSet.copyOf(flags);
    }

    /// Reports why a pattern is ambiguous, without compiling it.
    ///
    /// This is the compiler's tier-selection analysis exposed as an authoring diagnostic: the
    /// ambiguities name the construct and the bytes on which it is ambiguous, which frequently
    /// reveals a mistake rather than a deliberate choice — an unescaped `.` being the
    /// common one.
    ///
    /// @return the ambiguities, empty if the pattern is one-pass.
    public static List<Ambiguity> analyse(final String pattern, final Set<Flag> flags) {
        return Analysis.ambiguities(Normalise.normalise(Parser.parse(pattern, flags).root(), ByteForm.UTF8));
    }

    public ByteMatcher matcher() {
        return new ByteMatcher(this);
    }

    /// The leading anchor the parser found — the same fact the search loops use to skip
    /// non-viable positions and stop early (`design/06-performance-plan.md` §1).
    ///
    /// For an [LeadingAnchor#INPUT] or [LeadingAnchor#SEARCH_START] pattern the anchored and
    /// unanchored questions always agree, so a caller making many calls may ask the cheaper
    /// [Anchoring#ANCHORED] one. Each compiled artifact reaches its answer by its own sound
    /// analysis, so the answer is never wrong but may be weaker on one than another: `a?\Ab`
    /// is [LeadingAnchor#INPUT] forced onto the tree engine and [LeadingAnchor#NONE] elsewhere.
    public LeadingAnchor leadingAnchor() {
        if (ledBySearchStart) {
            return LeadingAnchor.SEARCH_START;
        }
        final int anchor;
        if (nfa != null) {
            anchor = nfa.startAnchor();
        } else if (tree != null) {
            anchor = tree.startAnchor();
        } else if (plan != null) {
            final AssertionKind kind = plan.leadingAnchor();
            return kind == null
                    ? LeadingAnchor.NONE
                    : kind == AssertionKind.START_LINE ? LeadingAnchor.LINE : LeadingAnchor.INPUT;
        } else {
            return LeadingAnchor.NONE;
        }
        return anchor == Search.ANCHOR_INPUT
                ? LeadingAnchor.INPUT
                : anchor == Search.ANCHOR_LINE ? LeadingAnchor.LINE : LeadingAnchor.NONE;
    }

    /// The trailing anchor the parser found — the mirror of [#leadingAnchor()], computed
    /// once from the normalised parse, so every compiled artifact carries the same conclusion.
    ///
    /// Every match of a [TrailingAnchor#INPUT] pattern ends exactly at the region end, which
    /// licenses the end-anchor programme's search shortcut (`design/06-performance-plan.md` §6):
    /// [ByteMatcher]'s tail window, its one reader.
    TrailingAnchor trailingAnchor() {
        return trailingAnchor;
    }

    /// The maximum bytes a match can span, or [Integer#MAX_VALUE] as the "no finite
    /// bound" sentinel — the other half of the tail-window licence ([#trailingAnchor()]):
    /// a pattern qualifies for the end-anchored jump only when both facts hold. The same
    /// static-length reasoning the JDK applies to lookbehind.
    int maxLength() {
        return maxLength;
    }

    /// Whether the pattern anchors to the search start (`\G`); see the field note.
    boolean anchorsToSearchStart() {
        return anchorsToSearchStart;
    }

    /// The reverse start-finding program, or null; see the field note.
    Nfa reverseNfa() {
        return reverse;
    }

    /// Phase 4's qualification, in one place: unbounded END_INPUT tail, not input-anchored
    /// at the front (a single forward attempt already serves those), no `\G` (the
    /// finder has no search-start coordinate, and its assertion evaluator throws on it), and
    /// cleanly reversible (`Reverse.program` returns null otherwise).
    private static Nfa reverseProgram(final Hir root,
                                      final TrailingAnchor trailing,
                                      final int maxLength,
                                      final boolean inputAnchoredAtStart,
                                      final boolean anchorsToSearchStart,
                                      final String description,
                                      final Encoding encoding) {
        return trailing == TrailingAnchor.INPUT
               && maxLength == Analysis.UNBOUNDED_LENGTH
               && !inputAnchoredAtStart
               && !anchorsToSearchStart
                ? Reverse.program(root, description, encoding)
                : null;
    }

    private static TrailingAnchor trailing(final Hir root) {
        final AssertionKind kind = Analysis.trailingAnchor(root);
        return kind == null
                ? TrailingAnchor.NONE
                : kind == AssertionKind.END_LINE ? TrailingAnchor.LINE : TrailingAnchor.INPUT;
    }

    public String pattern() {
        return pattern;
    }

    /// The input encoding this pattern was lowered for — part of its identity (design/19).
    public Encoding encoding() {
        return encoding;
    }

    /// The compiled byte facts, for the matcher's gates.
    ByteForm form() {
        return form;
    }

    public Set<Flag> flags() {
        return copyFlags(flags);
    }

    public int groupCount() {
        if (plan == null && nfa == null) {
            return tree.groupCount();
        }
        return plan != null
                ? plan.groupCount()
                : nfa.groupCount();
    }

    /// The engine that guarantees this pattern an answer: the scan plan for a one-pass pattern,
    /// the tree engine for a fancy one (with [Engine#FANCY] as its structural fallback),
    /// and the simulation for an ambiguous one — which keeps the linear-time promise even though
    /// the tree engine runs first (D31/D32). Not necessarily the machine that answers a given
    /// search; [#explain()] names the compiled tier.
    public Engine engine() {
        if (plan != null) {
            return Engine.SCAN_PLAN;
        }
        if (nfa == null) {
            return Engine.TREE; // pinned by compileForcing: the tree alone
        }
        // Fancy patterns run the tree first with the flat backtracker as structural fallback;
        // ambiguous ones report the simulation, which remains both the guarantee and the
        // fallback whatever runs first (D31).
        return nfa.fancy()
                ? Engine.TREE
                : Engine.SIMULATE;
    }

    /// Why this pattern could not use the scan plan, empty if it could.
    ///
    /// Worth surfacing to authors: an ambiguity is frequently a mistake rather than an intent —
    /// an unescaped `.` being the common one.
    public List<Ambiguity> ambiguities() {
        return List.copyOf(ambiguities);
    }

    /// Constructs that compiled but are not worth relying on — see
    /// [Analysis#warnings(stroom.shapeshifter.regex.internal.syntax.Hir)]. Collected rather than
    /// logged, so a host can surface them where an author will see them.
    public List<String> warnings() {
        return List.copyOf(warnings);
    }

    /// The group number for a named group, or -1.
    public int groupIndex(final String name) {
        return groupNames.indexOf(name);
    }

    /// Each group's name, indexed by group number. Entry 0 (the whole match) and unnamed
    /// groups are null; a pattern with no groups yields a single-entry list. Unmodifiable.
    public List<String> groupNames() {
        return Collections.unmodifiableList(groupNames);
    }

    /// Where each capturing group sits in a pattern's text, in group order — `start` at
    /// its '(' and `end` just past its ')' — for an editor that paints the groups. The
    /// parser publishes the spans; nothing else reads the pattern for them.
    ///
    /// @throws PatternCompileException if the pattern does not parse
    public static List<GroupSpan> groupSpans(final String pattern, final Set<Flag> flags, final Encoding encoding) {
        final List<GroupSpan> spans = new ArrayList<>();
        for (final Parser.GroupSpan span : Parser.parse(pattern, flags, ByteForm.of(encoding)).groupSpans()) {
            spans.add(new GroupSpan(span.index(), span.name(), span.start(), span.end()));
        }
        spans.sort(Comparator.comparingInt(GroupSpan::index));
        return spans;
    }

    /// A capturing group's place in the pattern text.
    public record GroupSpan(int index, String name, int start, int end) {

    }

    /// A listing of the compiled plan. Tests assert on this so that a change silently dropping a
    /// specialised op — a scan-until becoming a general class scan, say — fails the build rather
    /// than quietly costing throughput.
    public String explain() {
        final StringBuilder sb = new StringBuilder()
                .append("pattern: ").append(pattern).append('\n')
                .append("flags:   ").append(flags).append('\n');
        if (reverse != null) {
            // Named ahead of the tier lines so tree-carrying patterns report it too — the
            // audit caught the first placement sitting below the tree early-return.
            sb.append("accel:   reverse start-finder (")
                    .append(reverse.size()).append(" instructions)\n");
        }
        if (plan == null && nfa == null) {
            sb.append("tier:    ").append(engine().ordinal()).append(" (").append(engine().description())
                    .append(", ").append(tree.nodeCount()).append(" nodes)\n");
            return sb.toString();
        }
        if (plan != null) {
            sb.append("tier:    ").append(engine().ordinal()).append(" (").append(engine().description())
                    .append(", ").append(plan.size()).append(" ops)\n")
                    .append(plan.explain());
        } else {
            sb.append("tier:    ").append(engine().ordinal()).append(" (").append(engine().description())
                    .append(", ").append(nfa.size()).append(" instructions)\n");
            ambiguities.forEach(v -> sb.append("         ambiguous — ").append(v).append('\n'));
            sb.append(nfa.explain());
        }
        return sb.toString();
    }

    Plan plan() {
        return plan;
    }

    Nfa nfa() {
        return nfa;
    }
}
