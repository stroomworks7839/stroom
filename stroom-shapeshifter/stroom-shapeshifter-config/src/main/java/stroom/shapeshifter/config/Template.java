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
import java.util.Set;

/// One processing template: how to match, what to capture, and what to write.
///
/// The **mode** decides whether the template is a candidate at all for a given `apply-templates`;
/// the **match** is then tried against what it is offered, and the **conditions** beside the match
/// decide whether what it matched is taken (design 51 §6.3). Conditions that read nothing the match
/// found are decided before it is tried, and cost no attempt.
///
/// @param id           a stable identifier, referenced by capture bindings and instrumentation
/// @param name         a human-readable name, used in messages
/// @param mode         the dispatch partition, or null for the partition a dispatch with no mode
///                     offers
/// @param consume      this template's matches exist to advance the cursor, not to count
///                     (D36): an eater. Its wins move no match number, bind no captures —
///                     declaring any is a compile-time error — and restart no list
/// @param param        parameters this template expects from its callers
/// @param match        how this template matches content; null for a template called by name
///                     alone, which no apply-templates offers anything (design 51 M11)
/// @param conditions   a condition over what the match found, which it must hold for the match to
///                     be one (design 51 §6.3), or null
/// @param matchLimits  how many times it may match, and which matches produce output
/// @param captures     bindings from match groups to named scope variables
/// @param body         the output instructions, executed once per match
/// @param encoding     an encoding override for this template, or null to inherit
/// @param ignoreErrors suppress the report a match draws when it starts past the cursor and
///                     consumes the skipped prefix. That is all it gates: unmatched-content
///                     reporting belongs to the container that dispatched the level, through
///                     [OutputNode.ApplyDirective#ignoreErrors()]
public record Template(String id,
                       String name,
                       String mode,
                       boolean consume,
                       List<ParamDecl> param,
                       List<Declaration> declarations,
                       MatchExpression match,
                       Conditions conditions,
                       MatchLimits matchLimits,
                       List<CaptureBinding> captures,
                       List<OutputNode> body,
                       String encoding,
                       boolean ignoreErrors) {

    /// The one name a mode may not have: it is what the templates with no mode are called, the
    /// level the document's own dispatch runs (design 47 §7.3, ruled 2026-11-19). The editor
    /// shows it wherever a mode's name would go, so a mode really called this could not be told
    /// apart from having none. `root` was the editor's word before, and is an ordinary name
    /// now, which configurations already use.
    public static final String DEFAULT_MODE = "default";

    public Template {
        param = param == null ? List.of() : List.copyOf(param);
        declarations = declarations == null ? List.of() : List.copyOf(declarations);
        captures = captures == null ? List.of() : List.copyOf(captures);
        body = body == null ? List.of() : List.copyOf(body);
        matchLimits = matchLimits == null ? MatchLimits.unlimited() : matchLimits;
        if (match == null && conditions != null) {
            throw new ConfigException("Template '" + name + "' has conditions, but no match for them to test: it is"
                                      + " called by name");
        }
        if (match == null && matchLimits.ofParent()) {
            throw new ConfigException("Template '" + name + "' counts its parent's matches, but no apply-templates"
                                      + " offers it any: it is called by name");
        }
    }

    /// A mode as a message names it, at the start of a sentence or within one: the compile's
    /// refusals and the run's messages spell it alike.
    ///
    /// @param mode    the mode, or null for the default one
    /// @param opening whether the name starts the sentence
    /// @return the name
    public static String modeName(final String mode, final boolean opening) {
        if (mode == null) {
            return opening ? "The default mode" : "the default mode";
        }
        return (opening ? "Mode '" : "mode '") + mode + "'";
    }

    /// Whether the template is called by name alone: it has no match, and no apply-templates offers
    /// it anything (design 51 M11).
    ///
    /// @return whether it has no match
    public boolean named() {
        return match == null;
    }

    /// A parameter a template expects.
    ///
    /// @param name         the parameter name
    /// @param defaultValue the value used when a caller passes none, or null to require one
    public record ParamDecl(String name, String defaultValue) {

    }

    /// How many times a template may match, and which of those matches produce output.
    ///
    /// `of` says whose count `only` reads (design 51 M10): the template's own, where it is absent, so
    /// that its other matches are taken and say nothing; or its **parent's**, the place of the match
    /// the level it is offered in was entered for among every match the parent's level made, the
    /// top level's being the first, as DS3's `onlyMatch` counts, so that where the parent's place is
    /// not among them the template is not a candidate at all, and the next is tried. `min` and `max`
    /// count the template's own matches either way.
    ///
    /// @param minMatch  the fewest matches that count as success; 0 means no minimum
    /// @param maxMatch  the most matches to attempt; -1 means unlimited
    /// @param onlyMatch if set, only these 1-based match indices produce output, or with `ofParent`,
    ///                  only these 1-based indices of the parent's match take any
    /// @param ofParent  whether `onlyMatch` counts the parent's matches rather than the template's own
    public record MatchLimits(int minMatch, int maxMatch, Set<Integer> onlyMatch, boolean ofParent) {

        /// The value of [#maxMatch()] that means "keep going".
        public static final int UNLIMITED = -1;

        public MatchLimits {
            onlyMatch = onlyMatch == null ? null : Set.copyOf(onlyMatch);
            if (minMatch < 0) {
                throw new ConfigException("A minMatch cannot be negative: " + minMatch);
            }
            if (maxMatch < UNLIMITED) {
                throw new ConfigException("A maxMatch must be a count, or -1 for unlimited: " + maxMatch);
            }
            if (onlyMatch != null) {
                for (final Integer index : onlyMatch) {
                    if (index < 1) {
                        throw new ConfigException("An onlyMatch index is 1-based: " + index);
                    }
                }
            }
            if (ofParent && (onlyMatch == null || onlyMatch.isEmpty())) {
                throw new ConfigException("Match limits of the parent's count say which of its matches the"
                                          + " template takes, and need an only");
            }
        }

        /// Limits that count the template's own matches.
        ///
        /// @param minMatch  the fewest matches that count as success; 0 means no minimum
        /// @param maxMatch  the most matches to attempt; -1 means unlimited
        /// @param onlyMatch if set, only these 1-based match indices produce output
        public MatchLimits(final int minMatch, final int maxMatch, final Set<Integer> onlyMatch) {
            this(minMatch, maxMatch, onlyMatch, false);
        }

        /// No minimum, no maximum, every match producing output.
        public static MatchLimits unlimited() {
            return new MatchLimits(0, UNLIMITED, null);
        }
    }

    /// Flags on a regex match.
    ///
    /// Only two, because the rest of the dialect's flags are spelled inline. Multiline in
    /// particular is `(?m)` in the pattern, as
    /// [stroom.shapeshifter.regex.BytePattern]'s dialect spells it.
    ///
    /// @param caseInsensitive fold case when matching
    /// @param dotAll          let `.` match a newline
    public record RegexFlags(boolean caseInsensitive, boolean dotAll) {

        /// Neither flag set.
        public static RegexFlags none() {
            return new RegexFlags(false, false);
        }
    }
}
