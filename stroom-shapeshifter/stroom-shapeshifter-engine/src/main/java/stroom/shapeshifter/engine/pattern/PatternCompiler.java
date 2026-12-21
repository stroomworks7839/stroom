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

package stroom.shapeshifter.engine.pattern;

import stroom.shapeshifter.config.BinaryCast;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.PatternNode;
import stroom.shapeshifter.config.Template.RegexFlags;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.text.RegexEncodings;
import stroom.shapeshifter.regex.BytePattern;
import stroom.shapeshifter.regex.PatternCompileException;
import stroom.shapeshifter.regex.comb.Matcher;
import stroom.shapeshifter.regex.comb.MatcherLibrary;
import stroom.shapeshifter.regex.comb.Matchers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// A pattern tree to one plan (design 38 §5): the configuration's [PatternNode] maps node
/// for node onto the regex library's own composition, the library lowers it and chooses a tier,
/// and the labels come back as group numbers — the library numbers them, in tree order with a
/// regex leaf's own groups interleaved, exactly as it numbers parentheses.
///
/// Two nodes have no library form and lower here. A `take_until` whose terminator is
/// more than one character is a regex leaf, a lazy run of anything up to a lookahead of the
/// terminator, so the library gains nothing for it. And the binary casts never reach the
/// library at all: a labelled node's [BinaryCast] is kept by group number and applied when
/// the match binds its groups (design 38 §3).
public final class PatternCompiler {

    /// What a tree compiled to: the pattern, its labels by group, and each labelled group's cast.
    ///
    /// @param pattern the compiled pattern
    /// @param labels  each label's group number
    /// @param casts   each group's cast, by group number; null where it has none
    public record Compiled(BytePattern pattern, Map<String, Integer> labels, BinaryCast[] casts) {

    }

    private static final MatcherLibrary STANDARD = Matchers.standardLibrary();

    private final Map<String, BinaryCast> castsByLabel = new HashMap<>();

    private PatternCompiler() {
    }

    /// A project pattern may not take a standard-library name (design 44 §3, Q3): a `ref`
    /// would then mean two things, and the standard entries would stop being what their
    /// documentation says. Checked once per project, used or not.
    ///
    /// @param patterns the project's own library
    /// @throws ConfigException where one takes a standard name
    public static void refuseShadowing(final Map<String, PatternNode> patterns) {
        for (final String name : patterns.keySet()) {
            if (STANDARD.get(name) != null) {
                throw new ConfigException("Pattern '" + name + "' in the project's library has the standard "
                                          + "library's name; give it another");
            }
        }
    }

    /// A pattern tree compiled for the encoding it reads.
    ///
    /// @param root         the tree
    /// @param encoding     what the template's content is in
    /// @param templateName the template, for messages
    /// @param patterns     the project's own library (design 44 §3): what a `ref` in the tree
    ///                     names before the standard library is tried
    /// @return the pattern, its labels and casts
    public static Compiled compile(final PatternNode root,
                                   final Encoding encoding,
                                   final String templateName,
                                   final Map<String, PatternNode> patterns) {
        final PatternCompiler compiler = new PatternCompiler();
        final MatcherLibrary library = compiler.library(root, patterns);
        final Matcher matcher = compiler.lower(root);
        final BytePattern pattern;
        try {
            pattern = library.compile(matcher, PatternKey.flags(RegexFlags.none()), RegexEncodings.forMatch(encoding));
        } catch (final PatternCompileException | IllegalArgumentException e) {
            throw new ConfigException("Template '" + templateName + "' has a pattern that does not compile: "
                                      + e.getMessage(), e);
        }
        final Map<String, Integer> labels = new LinkedHashMap<>();
        final BinaryCast[] casts = new BinaryCast[pattern.groupCount() + 1];
        for (final String name : pattern.groupNames()) {
            if (name == null) {
                continue;
            }
            final int group = pattern.groupIndex(name);
            labels.put(name, group);
            casts[group] = compiler.castsByLabel.get(name);
        }
        return new Compiled(pattern, labels, casts);
    }

    /// The library this tree compiles against: the standard one alone when the tree names
    /// nothing of the project's, else the standard one with the project parts the tree reaches —
    /// only those, lowered here, so that their labels' casts are this compile's and a label in a
    /// part the tree never names cannot collide with one of its own.
    private MatcherLibrary library(final PatternNode root, final Map<String, PatternNode> patterns) {
        if (patterns.isEmpty()) {
            return STANDARD;
        }
        final Map<String, PatternNode> reached = new LinkedHashMap<>();
        reach(root, patterns, reached);
        if (reached.isEmpty()) {
            return STANDARD;
        }
        final MatcherLibrary library = Matchers.standardLibrary();
        for (final Map.Entry<String, PatternNode> part : reached.entrySet()) {
            library.define(part.getKey(), lower(part.getValue()));
        }
        return library;
    }

    /// The project parts a tree names, directly or through one another; a cycle is left to the library to report.
    private static void reach(final PatternNode node,
                              final Map<String, PatternNode> patterns,
                              final Map<String, PatternNode> reached) {
        switch (node) {
            case final PatternNode.Ref ref -> {
                final PatternNode part = patterns.get(ref.name());
                if (part != null && !reached.containsKey(ref.name())) {
                    reached.put(ref.name(), part);
                    reach(part, patterns, reached);
                }
            }
            case final PatternNode.Sequence sequence ->
                sequence.items().forEach(item -> reach(item, patterns, reached));
            case final PatternNode.Choice choice -> choice.alternatives().forEach(a -> reach(a, patterns, reached));
            case final PatternNode.Optional optional -> reach(optional.body(), patterns, reached);
            case final PatternNode.Repeat repeat -> reach(repeat.body(), patterns, reached);
            case final PatternNode.Peek peek -> reach(peek.body(), patterns, reached);
            case final PatternNode.Not not -> reach(not.body(), patterns, reached);
            case final PatternNode.Labelled labelled -> reach(labelled.body(), patterns, reached);
            case final PatternNode.Tag ignored -> {
            }
            case final PatternNode.TakeWhile ignored -> {
            }
            case final PatternNode.TakeUntil ignored -> {
            }
            case final PatternNode.Take ignored -> {
            }
            case final PatternNode.Regex ignored -> {
            }
        }
    }

    private Matcher lower(final PatternNode node) {
        return switch (node) {
            case final PatternNode.Tag tag -> Matchers.tag(tag.text());
            case final PatternNode.TakeWhile take -> new Matcher.Characters(take.classExpression(), take.min(),
                    take.max() == PatternNode.Repeat.UNBOUNDED ? Matcher.Repeat.UNBOUNDED : take.max());
            case final PatternNode.TakeUntil until -> lowerUntil(until);
            case final PatternNode.Take take -> new Matcher.Characters("[\\s\\S]", take.count(), take.count());
            case final PatternNode.Regex regex -> new Matcher.Regex(regex.pattern(), PatternKey.flags(regex.flags()));
            case final PatternNode.Ref ref -> Matchers.ref(ref.name());
            case final PatternNode.Sequence sequence -> lowerSequence(sequence.items());
            case final PatternNode.Choice choice -> new Matcher.Choice(
                    choice.alternatives().stream().map(this::lower).toList());
            case final PatternNode.Optional optional -> Matchers.optional(lower(optional.body()));
            case final PatternNode.Repeat repeat -> new Matcher.Repeat(lower(repeat.body()), repeat.min(),
                    repeat.max() == PatternNode.Repeat.UNBOUNDED ? Matcher.Repeat.UNBOUNDED : repeat.max(),
                    repeat.greedy());
            case final PatternNode.Peek peek -> Matchers.peek(lower(peek.body()));
            case final PatternNode.Not not -> Matchers.not(lower(not.body()));
            case final PatternNode.Labelled labelled -> label(labelled, lower(labelled.body()));
        };
    }

    /// A sequence, with one fusion: an exclusive `take_until` of a multi-character
    /// terminator followed by the `tag` of that terminator is a lazy run and then the
    /// literal — the same leftmost-first meaning as the run-to-a-lookahead and the tag, but
    /// without the lookahead, which is what sends a pattern to the backtracking tier. The
    /// `progressive_text` row read that at 762 tree instructions on tier 4 where the fused form
    /// is an NFA (design 38 §8, the parts-path census); a config that names its terminator and
    /// then consumes it — the common shape — pays the lookahead for nothing.
    private Matcher lowerSequence(final List<PatternNode> items) {
        final List<Matcher> lowered = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            final PatternNode item = items.get(i);
            final PatternNode.TakeUntil until = exclusiveMultiCharUntil(item);
            if (until != null && i + 1 < items.size()
                && items.get(i + 1) instanceof final PatternNode.Tag tag
                && tag.text().equals(until.terminator())) {
                final Matcher run = new Matcher.Regex("(?s:.*?)", Set.of());
                lowered.add(item instanceof final PatternNode.Labelled labelled
                        ? label(labelled, run)
                        : run);
                continue;
            }
            lowered.add(lower(item));
        }
        return new Matcher.Sequence(lowered);
    }

    /// The node as an exclusive take-until of more than one character, through a label; null otherwise.
    private static PatternNode.TakeUntil exclusiveMultiCharUntil(final PatternNode node) {
        final PatternNode body = node instanceof final PatternNode.Labelled labelled ? labelled.body() : node;
        if (body instanceof final PatternNode.TakeUntil until && !until.inclusive()
            && until.terminator().codePointCount(0, until.terminator().length()) > 1) {
            return until;
        }
        return null;
    }

    private Matcher label(final PatternNode.Labelled labelled, final Matcher body) {
        if (castsByLabel.containsKey(labelled.label())) {
            throw new ConfigException("Label '" + labelled.label() + "' is used twice in one pattern");
        }
        castsByLabel.put(labelled.label(), labelled.as());
        return body.label(labelled.label());
    }

    /// A one-character terminator is the library's own `takeUntil`; a longer one is a lazy
    /// run up to a lookahead of it, which the regex engine has and the library's vocabulary
    /// does not name.
    private static Matcher lowerUntil(final PatternNode.TakeUntil until) {
        final String terminator = until.terminator();
        if (terminator.codePointCount(0, terminator.length()) == 1) {
            final int codePoint = terminator.codePointAt(0);
            return until.inclusive() ? Matchers.takeThrough(codePoint) : Matchers.takeUntil(codePoint);
        }
        final String quoted = java.util.regex.Pattern.quote(terminator);
        return new Matcher.Regex(until.inclusive()
                ? "(?s:.*?)" + quoted
                : "(?s:.*?)(?=" + quoted + ")", Set.of());
    }
}
