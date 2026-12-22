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

import stroom.shapeshifter.config.BinaryCast;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.graph.CompiledConditions;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.match.BinaryCasts;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.ByteSource;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.regex.Anchoring;
import stroom.shapeshifter.regex.ByteMatcher;

import java.util.Arrays;

/// A lax level (design 54 Q2): the match that starts earliest wins, a tie to the template listed
/// first, over content held whole or a stream. Its strategy alone: what a match is is the run's
/// [Matching]'s, the window's end its [Level]'s, which hands it every lax level, and what a winner
/// does is the run's [Winner]'s (design 55 S11). One a run, built by [Run].
final class LaxLevel {

    /// How many starts past the cursor a lax pass's first round of searches covers; each round after
    /// covers twice the one before, so a pass searches about what it skips, however long the skip. Small,
    /// because short skips are the common ones and each search costs a little before it reads a byte:
    /// 4 measured best over skips of 1 to 2,000 bytes before 20 templates that never match.
    private static final int FIRST_SPAN = 4;

    /// A lax template's [LaxPass#searchedTo] where it was not searched in the round.
    private static final int NOT_SEARCHED = -1;

    private final Level level;
    private final Matching matching;
    private final Winner winner;
    // Told of each attempt: the instrument, or none where it asks not to be (design 56 L5)
    private final Instrument attempts;
    private final MessageLog messages;
    private final VarRegistry vars;
    private final FrameTrace trace;
    private final LevelReport report;

    /// The lax strategy of a run.
    ///
    /// @param winner     what the run's winning matches do
    /// @param level      the run's level, which decides a template's conditions and the window's end
    /// @param matching   what a lax pass asks for a template's match at the cursor
    /// @param instrument the run's instrument, the level's own
    /// @param messages   the run's messages
    /// @param vars       the run's variables
    /// @param trace      the run's frame tree
    /// @param report     what the run's levels say
    LaxLevel(final Winner winner,
             final Level level,
             final Matching matching,
             final Instrument instrument,
             final MessageLog messages,
             final VarRegistry vars,
             final FrameTrace trace,
             final LevelReport report) {
        this.winner = winner;
        this.level = level;
        this.matching = matching;
        this.attempts = instrument.reportsAttempts()
                ? instrument
                : Instrument.NONE;
        this.messages = messages;
        this.vars = vars;
        this.trace = trace;
        this.report = report;
    }

    /// A lax level over content held whole: the strict loop's shape, each pass's winner chosen by
    /// [#pass]. Handed it by [Level#dispatch], whose arguments these are, less the dispatch.
    ///
    /// @param templates    the mode's templates
    /// @param data         the content
    /// @param from         where it starts in `data`
    /// @param to           where it ends
    /// @param out          where the bodies write
    /// @param inputBase    where it starts in the input, or [Instrument#UNLOCATABLE]
    /// @param ignoreErrors the level's gate
    /// @param depth        the level's depth
    /// @param source       what the level's groups are taken from
    /// @param value        the value the content is, or null
    void dispatch(final CompiledTemplate[] templates,
                  final byte[] data,
                  final int from,
                  final int to,
                  final Output out,
                  final long inputBase,
                  final boolean ignoreErrors,
                  final int depth,
                  final ByteSource source,
                  final TypedValue value) {
        final LaxPass pass = new LaxPass(templates, level.candidates(templates), vars.frames().savedMatch(), out,
                depth, ignoreErrors);
        int cursor = from;
        while (cursor < to) {
            final long locateBase = Level.locate(inputBase, cursor - from);
            // A value template takes the value whole, so only while nothing of it is eaten
            final MatchResult match = pass(pass, data, cursor, to, source, cursor == from ? value : null, locateBase,
                    false, false);
            foundNothing(pass, match, cursor);
            if (match == null) {
                break;
            }
            cursor += take(pass, match, data, cursor, locateBase);
        }
        report.levelEnded(templates, pass.counts, pass.allowed, ignoreErrors, data, cursor, to,
                Level.locate(inputBase, 0), Level.locate(inputBase, cursor - from));
    }

    /// A lax level over a stream: [Level#stream]'s loop, each pass's winner chosen by [#pass], which
    /// says which template, if any, the window's end decided; the pass is then judged as a strict
    /// stream's is.
    ///
    /// @param templates    the mode's templates
    /// @param window       the level's window onto the stream
    /// @param out          where the bodies write
    /// @param ignoreErrors the level's gate
    /// @param depth        the level's depth
    void stream(final CompiledTemplate[] templates,
                final InputWindow window,
                final Output out,
                final boolean ignoreErrors,
                final int depth) {
        final LaxPass pass = new LaxPass(templates, level.candidates(templates), vars.frames().savedMatch(), out,
                depth, ignoreErrors);
        final long begun = window.place();
        trace.enterLevel(depth, begun);
        while (!window.isEmpty() || window.belowHalf()) {
            if (window.belowHalf()) {
                // W12's refill, as a strict stream's
                window.refill();
                if (window.isEmpty()) {
                    break;
                }
            }
            final int start = window.start();
            final long locateBase = window.place();
            final MatchResult match = pass(pass, window.bytes(), start, window.filled(), window.source(), null,
                    locateBase, !window.ended(), window.canGrow());
            if (pass.decided >= 0 && level.refilled(templates[pass.decided], window)) {
                // Nothing to forget: what the pass noted at the cursor it notes again when asked
                // again, as it returned once the window's end decided a template, before any after
                // it; what its searches found is noted only once a pass stands (foundNothing)
                continue;
            }
            foundNothing(pass, match, start);
            if (match == null) {
                // Nothing matches in the window, and more input would change nothing
                break;
            }
            window.consume(take(pass, match, window.bytes(), start, locateBase));
        }
        report.streamEnded(templates, pass.counts, pass.allowed, ignoreErrors, window, begun, window.place());
    }

    /// One lax pass (design 54 Q2): the match that starts earliest wins, a tie to the template listed
    /// first. Every template is asked at the cursor first, in list order. Then those that search are
    /// asked for their first match past it, in rounds over spans of starts that double: the first match
    /// accepted in a round bounds the searches after it to the starts before it, where they could still
    /// win, so the earliest start wins and a pass searches about what it skips rather than what the
    /// content holds. A template whose first match its conditions refuse is out of the pass (design 51
    /// M18).
    ///
    /// Where the content may go on past `to`, the pass also says which template, if any, the end
    /// decided ([LaxPass#decided]): one whose read of a start that could still win examined the end, or
    /// whose match from one reached it.
    ///
    /// @param pass       the level's templates and what they are asked with; where the pass leaves its
    ///                   winner and the template the end decided, and what it keeps of each template
    ///                   between its rounds
    /// @param locateBase the content's input offset at the cursor, or [Instrument#UNLOCATABLE]
    /// @param unended    whether the content may go on past `to`: a stream window short of the input's
    ///                   end
    /// @param regrows    whether the window can grow: a pass the end decided is then judged again
    ///                   against more, and nothing more of this one is worth asking
    /// @return the winner's match, or null where nothing matches or the end decided a window that grows
    private MatchResult pass(final LaxPass pass,
                             final byte[] data,
                             final int cursor,
                             final int to,
                             final ByteSource source,
                             final TypedValue whole,
                             final long locateBase,
                             final boolean unended,
                             final boolean regrows) {
        // The level's, held in locals as when they were arguments
        final CompiledTemplate[] templates = pass.templates;
        final boolean[] allowed = pass.allowed;
        final int[] counts = pass.counts;
        final long parentMatch = pass.parentMatch;
        final Output out = pass.out;
        final int depth = pass.depth;
        pass.winner = -1;
        pass.decided = -1;
        // Every template's, as a winner at the cursor ends the loop below before it reaches them all; only
        // a search notes one, and most passes win at the cursor, so a pass without one has none to clear
        if (pass.searchFoundNothing) {
            Arrays.fill(pass.foundNothingAt, NOT_SEARCHED);
            pass.searchFoundNothing = false;
        }
        int searching = 0;
        for (int i = 0; i < templates.length; i++) {
            pass.searches[i] = false;
            if (allowed != null && !allowed[i]) {
                continue;
            }
            final CompiledTemplate candidate = templates[i];
            final int maxMatch = candidate.maxMatch();
            if (!candidate.consume() && maxMatch >= 0 && counts[i] >= maxMatch) {
                continue;
            }
            final CompiledConditions conditions = candidate.conditions();
            if (conditions != null && conditions.early()
                && !level.holds(conditions, Level.NOTHING_MATCHED, counts[i] + 1, parentMatch, out, depth)) {
                continue;
            }
            final long timing = attempts.startTiming();
            MatchResult attempt = matching.match(candidate, data, cursor, to, true, source, whole);
            final boolean matched = attempt != null;
            // A match taking the content to its end is the end's to decide, as under strict
            if (unended && pass.decided < 0
                && (matched && cursor + attempt.advance() == to || matching.ranOut(candidate))) {
                pass.decided = i;
                if (regrows) {
                    return null;
                }
            }
            if (matched && attempt.advance() == 0) {
                pass.nothing.note(i, locateBase);
                attempt = null;
            } else if (matched && conditions != null && !conditions.early()
                && !level.holds(conditions, attempt, counts[i] + 1, parentMatch, out, depth)) {
                attempt = null;
            }
            trace.attempted(depth, candidate.template().id(), timing, attempt != null, locateBase, cursor);
            if (attempt != null) {
                pass.winner = i;
                return attempt;
            }
            // Its first match refused at the cursor, a template is done with the pass
            if (!matched && searches(candidate)) {
                pass.searches[i] = true;
                searching++;
            }
        }
        MatchResult best = null;
        int from = cursor + 1;
        long span = FIRST_SPAN;
        while (searching > 0 && best == null && from <= to) {
            final int last = (int) Math.min(from + span - 1, to);
            for (int i = 0; i < templates.length; i++) {
                pass.searchedTo[i] = NOT_SEARCHED;
                if (!pass.searches[i]) {
                    continue;
                }
                // Once a match is found, a template after it can win only by starting before it
                final int lastStart = best == null
                        ? last
                        : cursor + best.matchStart() - 1;
                if (lastStart < from) {
                    continue;
                }
                final MatchResult found = search(pass, i, data, cursor, from, lastStart, to, source, locateBase);
                if (found != null) {
                    pass.winner = i;
                    best = found;
                } else if (pass.matched) {
                    pass.searches[i] = false;
                    searching--;
                }
            }
            if (unended && pass.decided < 0) {
                pass.decided = roundDecided(pass, data, cursor, from, to,
                        best == null ? Integer.MAX_VALUE : cursor + best.matchStart());
                if (pass.decided >= 0 && regrows) {
                    return null;
                }
            }
            from = last + 1;
            span *= 2;
        }
        return best;
    }

    // A searching template asked for its first match starting from `from` to `lastStart`: the match if
    // its conditions accept it, else null. The pass is told whether the pattern matched, and how far
    // the template's reads count and whether they examined the content's end or its match reached it.
    private MatchResult search(final LaxPass pass,
                               final int index,
                               final byte[] data,
                               final int cursor,
                               final int from,
                               final int lastStart,
                               final int to,
                               final ByteSource source,
                               final long locateBase) {
        final CompiledTemplate candidate = pass.templates[index];
        final long timing = attempts.startTiming();
        MatchResult found = searchingMatch(candidate, data, cursor, from, lastStart, to, source);
        pass.matched = found != null;
        // A search reads no start past its first match's
        pass.searchedTo[index] = pass.matched
                ? cursor + found.matchStart()
                : lastStart;
        pass.reachedEnd[index] = pass.matched && cursor + found.advance() == to || matcherOf(candidate).hitEnd();
        final CompiledConditions conditions = candidate.conditions();
        if (found != null && found.advance() == 0) {
            // Past the cursor, but its advance group ends at it: it takes nothing, as one at the cursor.
            // Said only of a pass that stands, and only where it could have won (`foundNothing`)
            pass.foundNothingAt[index] = cursor + found.matchStart();
            pass.searchFoundNothing = true;
            pass.foundNothingPlace[index] = Level.locate(locateBase, found.matchStart());
            found = null;
        } else if (found != null && conditions != null && !conditions.early()
            && !level.holds(conditions, found, pass.counts[index] + 1, pass.parentMatch, pass.out, pass.depth)) {
            found = null;
        }
        final int at = pass.matched
                ? pass.searchedTo[index]
                : from;
        trace.attempted(pass.depth, candidate.template().id(), timing, found != null,
                Level.locate(locateBase, at - cursor), at);
        return found;
    }

    // A lax pass that stands says what took nothing in it: at the cursor, and found by a search at a
    // start that could have won, before the winner's or at it from a template listed before it. One
    // found past the winner was never in contention, and what its search read there may have been the
    // window's end.
    private void foundNothing(final LaxPass pass, final MatchResult match, final int cursor) {
        if (pass.searchFoundNothing) {
            final int winnerAt = match == null
                    ? Integer.MAX_VALUE
                    : cursor + match.matchStart();
            for (int i = 0; i < pass.foundNothingAt.length; i++) {
                final int at = pass.foundNothingAt[i];
                if (at != NOT_SEARCHED && (at < winnerAt || at == winnerAt && i < pass.winner)) {
                    pass.nothing.note(i, pass.foundNothingPlace[i]);
                }
            }
        }
        pass.nothing.say(messages);
    }

    // Of the templates searched in a round, the first the content's end decided, or -1: one whose read
    // of a start that could still win examined the end, or whose match from one reached it. A start can
    // win up to `bestAt`, the round's winning start; with no winner, any start can. A template listed
    // after the winner was searched only before it, so a tie needs no telling apart. A template whose
    // search ran past the winner's start, finding nothing up to it, is asked again of the starts up to
    // it alone.
    private static int roundDecided(final LaxPass pass,
                                    final byte[] data,
                                    final int cursor,
                                    final int from,
                                    final int to,
                                    final int bestAt) {
        final CompiledTemplate[] templates = pass.templates;
        for (int i = 0; i < templates.length; i++) {
            if (pass.searchedTo[i] == NOT_SEARCHED || !pass.reachedEnd[i]) {
                continue;
            }
            if (pass.searchedTo[i] <= bestAt) {
                return i;
            }
            if (bestAt >= from) {
                final ByteMatcher matcher = matcherOf(templates[i]);
                matcher.search(data, cursor, from, bestAt, to);
                if (matcher.hitEnd()) {
                    return i;
                }
            }
        }
        return -1;
    }

    // A searching template's first match starting from `from` to `lastStart`, the content still
    // beginning at the cursor, so that look-behind and anchors see what a search from the cursor sees.
    // The groups are built as Matching's regexMatch() and patternMatch() build them; those take the region's
    // start as the search's and stay as they are, for match()'s inlining (design 54 B2).
    private MatchResult searchingMatch(final CompiledTemplate candidate,
                                       final byte[] data,
                                       final int cursor,
                                       final int from,
                                       final int lastStart,
                                       final int to,
                                       final ByteSource source) {
        final CompiledMatch.Pattern pattern = candidate.match() instanceof final CompiledMatch.Pattern tree
                ? tree
                : null;
        final CompiledMatch.Regex regex = pattern != null ? pattern.regex() : (CompiledMatch.Regex) candidate.match();
        final ByteMatcher matcher = regex.matcher();
        if (!matcher.search(data, cursor, from, lastStart, to)) {
            return null;
        }
        final Encoding encoding = matching.effective(candidate);
        final int groupCount = regex.pattern().groupCount() + 1;
        final TypedValue[] groups = new TypedValue[groupCount];
        for (int i = 0; i < groupCount; i++) {
            if (matcher.matchedGroup(i)) {
                groups[i] = source.slice(matcher.start(i), matcher.end(i), encoding);
            }
        }
        if (pattern != null && pattern.anyCast()) {
            for (int i = 1; i < groupCount; i++) {
                final BinaryCast cast = pattern.cast(i);
                if (cast != null && matcher.matchedGroup(i)) {
                    groups[i] = BinaryCasts.apply(cast, groups[i], matcher.start(i) - matcher.start());
                }
            }
        }
        int end = matcher.end();
        if (regex.advance() > 0 && regex.advance() < groupCount && matcher.matchedGroup(regex.advance())) {
            end = matcher.end(regex.advance());
        }
        return new MatchResult(groups, end - cursor, matcher.start() - cursor);
    }

    // Whether a template searches under lax, past the cursor: a regex or a pattern tree, unless its pattern
    // is anchored to the content's start, whose search is the question already asked at the cursor.
    // Everything else matches at the cursor under every dispatch.
    private static boolean searches(final CompiledTemplate template) {
        return switch (template.match()) {
            case final CompiledMatch.Regex regex -> regex.anchoring() != Anchoring.ANCHORED;
            case final CompiledMatch.Pattern pattern -> pattern.regex().anchoring() != Anchoring.ANCHORED;
            default -> false;
        };
    }

    // The matcher of a template that searches.
    private static ByteMatcher matcherOf(final CompiledTemplate template) {
        return template.match() instanceof final CompiledMatch.Pattern pattern
                ? pattern.regex().matcher()
                : ((CompiledMatch.Regex) template.match()).matcher();
    }

    // A lax winner taken, as a strict level takes its: an eater advances without
    // counting, anything else counts and runs. Returns how far the cursor moves.
    private int take(final LaxPass pass,
                     final MatchResult match,
                     final byte[] data,
                     final int cursor,
                     final long locateBase) {
        final int winner = pass.winner;
        final int[] counts = pass.counts;
        final CompiledTemplate candidate = pass.templates[winner];
        final Template template = candidate.template();
        if (candidate.consume()) {
            report.skipped(template, match, data, cursor, locateBase, pass.ignoreErrors);
            this.winner.processEater(candidate, match, pass.out, locateBase, pass.ignoreErrors, pass.depth);
            return match.advance();
        }
        counts[winner]++;
        this.winner.processMatch(candidate, match, counts[winner], data, cursor, locateBase, pass.out,
                pass.ignoreErrors, pass.depth, true);
        return match.advance();
    }

    /// A lax level's templates and what they are asked with, which no pass changes; what a pass
    /// leaves for its level (see [#pass]), and what it keeps of each template between and within its
    /// rounds of searches. One per level, reused by every pass.
    private static final class LaxPass {

        private final CompiledTemplate[] templates;

        /// Which templates the parent's count lets be tried, or null for all ([Level#candidates]).
        private final boolean[] allowed;

        /// Each template's match count in the level.
        private final int[] counts;

        /// The parent's match frame, which conditions are decided in.
        private final long parentMatch;

        private final Output out;

        private final int depth;

        private final boolean ignoreErrors;

        /// The template whose match won the pass, or -1.
        private int winner;

        /// The first template whose read the content's end decided, or -1.
        private int decided;

        /// Whether each template is asked to search: it was asked at the cursor and did not match there.
        private final boolean[] searches;

        /// The last start each template's search in the round read from: its match's, or the last it
        /// was allowed; `NOT_SEARCHED` where it was not searched in the round.
        private final int[] searchedTo;

        /// Whether each template's search in the round examined the content's end, or its match
        /// reached it.
        private final boolean[] reachedEnd;

        /// Whether the last search matched, before its conditions were asked.
        private boolean matched;

        /// Where each template's search found a match that took nothing, its start in the content, or
        /// `NOT_SEARCHED`.
        private final int[] foundNothingAt;

        /// Whether a search in the pass noted a match that took nothing in `foundNothingAt`.
        private boolean searchFoundNothing;

        /// Where in the input each such match was, or [Instrument#UNLOCATABLE].
        private final long[] foundNothingPlace;

        /// The matches that took nothing, said once the pass stands.
        private final TookNothing nothing;

        private LaxPass(final CompiledTemplate[] templates,
                        final boolean[] allowed,
                        final long parentMatch,
                        final Output out,
                        final int depth,
                        final boolean ignoreErrors) {
            this.templates = templates;
            this.allowed = allowed;
            this.counts = new int[templates.length];
            this.parentMatch = parentMatch;
            this.out = out;
            this.depth = depth;
            this.ignoreErrors = ignoreErrors;
            this.searches = new boolean[templates.length];
            this.searchedTo = new int[templates.length];
            this.reachedEnd = new boolean[templates.length];
            this.foundNothingAt = new int[templates.length];
            // As a pass leaves it, and a pass clears it only after a search has noted in it
            Arrays.fill(foundNothingAt, NOT_SEARCHED);
            this.foundNothingPlace = new long[templates.length];
            this.nothing = new TookNothing(templates);
        }
    }
}
