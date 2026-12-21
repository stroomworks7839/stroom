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

import stroom.shapeshifter.config.BinaryCast;
import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.Verbatim;
import stroom.shapeshifter.engine.graph.CompiledCapture;
import stroom.shapeshifter.engine.graph.CompiledConditions;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.RecordLevel;
import stroom.shapeshifter.engine.graph.VarName;
import stroom.shapeshifter.engine.match.BinaryCasts;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.match.Splitter;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.ByteSource;
import stroom.shapeshifter.engine.value.Comparisons;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.regex.Anchoring;
import stroom.shapeshifter.regex.ByteMatcher;
import stroom.shapeshifter.regex.MatchLimitException;

import java.util.Arrays;
import java.util.List;

/// Dispatching one level — the templates of a mode — against one region of content, or the
/// root level against the input window.
///
/// The ordered modes are iterated ordered choice, DS3's own model (D34): each pass, the
/// first template that matches wins one match, and the choice re-opens from the first. Strict
/// and lexer modes ask the anchored question (D36); the lexer takes the longest. A classify
/// level runs every matching template once and consumes nothing; an `any` level searches
/// a working copy and excises what it matches. Skipping is reported, never silent. What a
/// counted match does — restarts its captures' lists on a first match (E19), reports a skipped prefix, sets the
/// engine's counters — is one method the consuming modes share, and what a wanted match with
/// content does — binds captures, runs its body through the body interpreter, measures the
/// output — is one method every mode shares, the classify mode included.
final class Level {

    /// A record's content where its format has no image of it: nothing, which no body can dispatch.
    private static final TypedValue NO_IMAGE = TypedValue.utf8(new byte[0]);

    /// The type of every template's `conditions`, loaded with the level: the loops read the accessor on
    /// every attempt, and the JIT inlines an accessor only where its type is loaded, which in a
    /// project with no `conditions` nothing else would load (design 51 step 4a, its `PrintInlining`).
    private static final Class<CompiledConditions> CONDITIONS_LOADED = CompiledConditions.class;

    /// What `conditions` that read no group are decided against, before anything is matched: no groups.
    private static final MatchResult NOTHING_MATCHED = MatchResult.nothing(1);

    /// The depth a stream root's document body runs at: above the root level, so that the levels
    /// it dispatches start at depth 0, as a byte root's do.
    private static final int ABOVE_THE_ROOT = -1;

    /// How many bytes of unmatched content a message shows.
    private static final int PREVIEW = 200;

    /// How many starts past the cursor a lax pass's first round of searches covers; each round after
    /// covers twice the one before, so a pass searches about what it skips, however long the skip. Small,
    /// because short skips are the common ones and each search costs a little before it reads a byte:
    /// 4 measured best over skips of 1 to 2,000 bytes before 20 templates that never match.
    private static final int FIRST_SPAN = 4;

    /// A lax template's [LaxPass#searchedTo] where it was not searched in the round.
    private static final int NOT_SEARCHED = -1;

    // Where a template that took nothing in a pass was noted, when it was not: no place in the input.
    private static final long NOT_NOTED = Long.MIN_VALUE;

    private final Instrument instrument;
    // Told of each attempt: the instrument, or none where it asks not to be (design 56 L5), so that
    // a run watched only for where its matches lie makes the calls an unwatched run makes
    private final Instrument attempts;
    // Whether the instrument traces what the run holds (design 53 W4): only then are groups,
    // content, captures and instructions reported
    private final boolean traced;
    private final MessageLog messages;
    private final VarRegistry vars;
    private final FunctionRuntime functions;
    private final Body body;

    /// The run's encoding in force, taken on every entry; the same value throughout a run.
    private Encoding encoding;

    /// Whether the last match sequence had a part short of bytes, or a pattern part whose
    /// matcher hit the end; see [#ranOut].
    private boolean partsHitEnd;

    // Where the splitter says whether the end cut short a token it tested: one array for the run
    private final boolean[] splitCutShort = new boolean[1];

    // The frame tree as it opens (design 18 §7 G1, G2): frames numbered from one across the
    // run; per depth, the frame whose body is running there, where its content starts in its
    // array, and whether the level's bytes are located in the input. Sized for a deep dispatch
    // and grown if one goes deeper; the arrays are per Level, and a Level is per run.
    private long nextFrame;

    private long[] frameAt = new long[16];
    private int[] frameContentStart = new int[16];
    private boolean[] levelLocatable = new boolean[16];

    Level(final Instrument instrument,
          final MessageLog messages,
          final VarRegistry vars,
          final FunctionRuntime functions,
          final Body body) {
        this.instrument = instrument;
        this.attempts = instrument.reportsAttempts()
                ? instrument
                : Instrument.NONE;
        this.traced = instrument.traces();
        this.messages = messages;
        this.vars = vars;
        this.functions = functions;
        this.body = body;
    }

    /// Dispatch one level — the templates of a mode — against one region of content.
    ///
    /// Each pass tries the level's templates in order from the first; the first that matches
    /// consumes one match, and the next pass starts again from the first template. A template that
    /// fails, is past its `maxMatch`, or whose conditions fail eats nothing and the next is
    /// tried. Order therefore expresses priority, and a template can never be starved by an
    /// earlier sibling being "finished" — there is no finished, only not-matching-here. Under lax,
    /// the match that starts earliest wins, and order only breaks a tie (design 54 Q2).
    ///
    /// Skipping is reported, never silent (D34). A lax match that starts past the
    /// cursor consumes the skipped prefix — that is what consuming to the match end means — and
    /// says so; content no pass could match at all is reported once, for the level. Both reports
    /// are DS3's, kept for its reasons: no data loss without a message, and steady pressure toward
    /// start-anchored expressions, which are also the cheap ones.
    ///
    /// @param ignoreErrors the level's gate, from the directive that dispatched it — DS3's group
    ///                     flag — or from the source configuration at the root
    /// @param encoding     the run's encoding in force, which the level decodes previews with and
    ///                     resolves each template's effective encoding against — the tag on every
    ///                     group it matches; the same value on every nested dispatch of a run
    /// @param value        the value the content is, which a value template takes whole where it is a
    ///                     plain value of its kind (design 51 M19), the bytes selected among them, a
    ///                     group of the input included; null at the root, whose content is the
    ///                     input itself, which no value template takes
    void dispatch(final CompiledTemplate[] templates,
                  final byte[] data,
                  final int from,
                  final int to,
                  final Output out,
                  final long inputBase,
                  final boolean ignoreErrors,
                  final int depth,
                  final Dispatch dispatch,
                  final Encoding encoding,
                  final ByteSource source,
                  final TypedValue value) {
        final long outer = vars.frames().enterLevel();
        // The parent's match, which the level's matches count over, put back as it leaves: what
        // the parent's body reads after it, conditions of a later dispatch among them, is the
        // parent's count, not this level's last
        final long parentMatch = vars.frames().savedMatch();
        try {
            dispatchLevel(templates, data, from, to, out, inputBase, ignoreErrors, depth, dispatch, encoding, source,
                    value);
        } catch (final MatchLimitException e) {
            throw outOfSteps(templates[0].template().mode(), e);
        } finally {
            vars.frames().leaveLevel(outer);
            vars.frames().restoreMatch(parentMatch);
        }
    }

    /// [#dispatch] within the place its level keeps (design 51 M10).
    private void dispatchLevel(final CompiledTemplate[] templates,
                               final byte[] data,
                               final int from,
                               final int to,
                               final Output out,
                               final long inputBase,
                               final boolean ignoreErrors,
                               final int depth,
                               final Dispatch dispatch,
                               final Encoding encoding,
                               final ByteSource source,
                               final TypedValue value) {
        this.encoding = encoding;
        enterLevel(depth, inputBase);
        if (dispatch == Dispatch.CLASSIFY) {
            classify(templates, data, from, to, out, inputBase, ignoreErrors, depth, source, value);
            return;
        }
        if (dispatch == Dispatch.ANY) {
            anyLevel(templates, data, from, to, out, inputBase, ignoreErrors, depth, value);
            return;
        }
        if (dispatch == Dispatch.LAX) {
            laxLevel(templates, data, from, to, out, inputBase, ignoreErrors, depth, source, value);
            return;
        }
        // Strict and lexer levels ask the anchored question of every template: the mode
        // carries the anchoring, whatever the pattern text says (D36).
        final int[] counts = new int[templates.length];

        final boolean[] allowed = candidates(templates);
        // The parent's count, which conditions read, whatever a winner has counted since
        final long parentMatch = vars.frames().savedMatch();

        int cursor = from;
        final TookNothing nothing = new TookNothing(templates);

        while (cursor < to) {
            int winner = -1;
            MatchResult match = null;
            // A value template takes the value whole, so only while nothing of it is eaten
            final TypedValue whole = cursor == from ? value : null;
            for (int i = 0; i < templates.length; i++) {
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
                    && !holds(conditions, NOTHING_MATCHED, counts[i] + 1, parentMatch, out, depth)) {
                    continue;
                }
                final long timing = attempts.startTiming();
                MatchResult attempt = match(candidate, data, cursor, to, true, source, whole);
                if (attempt != null && attempt.advance() == 0) {
                    nothing.note(i, locate(inputBase, cursor - from));
                    attempt = null;
                }
                if (attempt != null && conditions != null && !conditions.early()
                    && !holds(conditions, attempt, counts[i] + 1, parentMatch, out, depth)) {
                    // A match its conditions refuses is no match (design 51 §6.3)
                    attempt = null;
                }
                attempted(depth, candidate.template().id(), timing, attempt != null,
                        locate(inputBase, cursor - from), cursor);
                if (attempt == null) {
                    continue;
                }
                if (dispatch != Dispatch.LEXER) {
                    winner = i;
                    match = attempt;
                    break;
                }
                // Maximal munch: the longest match wins, ties to list order.
                if (match == null || attempt.advance() > match.advance()) {
                    winner = i;
                    match = attempt;
                }
            }
            // Content held whole: every pass stands
            nothing.say(messages);
            if (match == null) {
                break;
            }
            final CompiledTemplate candidate = templates[winner];
            final Template template = candidate.template();

            // An eater: advance, don't count (D36). No counters move and no lists restart. Its
            // own match is the authored skip; what it searched past to reach it is reported
            // (design 53 W9).
            if (candidate.consume()) {
                skipped(template, match, data, cursor, locate(inputBase, cursor - from), ignoreErrors);
                processEater(candidate, match, out, locate(inputBase, cursor - from), ignoreErrors, depth);
                cursor += match.advance();
                continue;
            }

            counts[winner]++;
            processMatch(candidate, match, counts[winner], data, cursor,
                    locate(inputBase, cursor - from), out, ignoreErrors, depth, true);
            cursor += match.advance();
            // The choice re-opens from the first template.
        }

        report(templates, counts, allowed, ignoreErrors, data, cursor, to, locate(inputBase, 0),
                locate(inputBase, cursor - from));
    }

    /// Process a counting winner: the first-match restart of its captures' lists (E19), the skip report, the
    /// engine's counter variables, and — when the match is wanted — captures, body and
    /// instrumentation. One method because it is the hottest processing the engine does, and
    /// every dispatch mode must share its compiled form rather than carrying a copy each.
    ///
    /// @param locateBase  the value such that `locateBase + match.matchStart()` is the
    ///                    match's absolute input offset, or [Instrument#UNLOCATABLE]
    /// @param reportSkips whether a skipped prefix earns a report — the ordered modes say so,
    ///                    `any` never does, because DS3 gates the report on sequence order
    private void processMatch(final CompiledTemplate candidate,
                              final MatchResult match,
                              final int matchCount,
                              final byte[] data,
                              final int cursor,
                              final long locateBase,
                              final Output out,
                              final boolean ignoreErrors,
                              final int depth,
                              final boolean reportSkips) {
        if (depth == 0) {
            functions.countRecord();
        }
        final Template template = candidate.template();
        if (matchCount == 1) {
            // The lists this template's captures fill restart with its first match of a
            // sequence — DS3's rule (E19), kept as the capture's own; which names are lists was
            // settled when the template compiled.
            for (final VarName name : candidate.clearNames()) {
                vars.clear(name);
            }
        }
        if (reportSkips) {
            skipped(template, match, data, cursor, locateBase, ignoreErrors);
        }
        vars.frames().match(matchCount);
        vars.frames().place();
        // A linear scan over an int[], not a Set.contains: this runs on every match, and the
        // set is a handful of indices at most — usually one (design 33 §11).
        final int[] onlyMatch = candidate.onlyMatch();
        boolean wanted = onlyMatch == null;
        if (!wanted) {
            for (final int only : onlyMatch) {
                if (only == matchCount) {
                    wanted = true;
                    break;
                }
            }
        }
        if (wanted) {
            runBody(candidate, match, matchCount, out, locateBase, ignoreErrors, depth);
        }
    }

    /// What a match searched past to reach its match, reported, never silent (D34): a counted
    /// match's skip, and an eater's too, since what lay before its match was not eaten (design 53
    /// W9).
    private void skipped(final Template template,
                         final MatchResult match,
                         final byte[] data,
                         final int cursor,
                         final long locateBase,
                         final boolean ignoreErrors) {
        if (match.matchStart() > 0 && !ignoreErrors && !template.ignoreErrors()) {
            messages.add(new Message(Severity.ERROR,
                    "Expression '" + template.name()
                    + "' failed to match from the start of the content. Skipped: ["
                    + preview(data, cursor, cursor + match.matchStart()) + "]"), locate(locateBase, 0));
        }
    }

    /// An eater's win: the body runs, its content empty or not — often to say what was swallowed —
    /// and nothing counts. An eater opens no frame, so what its body says is placed where it matched
    /// (design 53 W3).
    private void processEater(final CompiledTemplate candidate,
                              final MatchResult match,
                              final Output out,
                              final long locateBase,
                              final boolean ignoreErrors,
                              final int depth) {
        final TypedValue swallowed = content(candidate, match);
        final long outerPlace = messages.about(locate(locateBase, match.matchStart()));
        enter(candidate);
        body.body(candidate.body(), match, 1, swallowed, out,
                locateBase, ignoreErrors, depth);
        exit(candidate);
        messages.about(outerPlace);
    }

    /// Enter a template's execution: its declarations come into being, unset (design 35 §4).
    /// Only a template that declares pays anything — the field templates of a record push
    /// nothing — and what an entry costs is an index and a few array writes per declared name.
    private void enter(final CompiledTemplate candidate) {
        if (candidate.declared().length > 0) {
            vars.push(candidate.declared(), candidate.initial());
            // Its parameters are among them, at their defaults; the apply's arguments set them
            body.bindArguments(candidate);
        }
    }

    /// Leave it: every declared name restores to what it held outside, which was unset.
    private void exit(final CompiledTemplate candidate) {
        if (candidate.declared().length > 0) {
            vars.pop();
        }
    }

    /// The root level over a stream, through the [InputWindow] (E13, design 23). The buffer
    /// decides nothing (design 54): a pass any attempt of which read to the window's end, or
    /// whose match takes the window to its end, may go otherwise given more input, so with
    /// input unread it is judged again after a refill. A window that cannot grow then holds a
    /// record larger than itself: FATAL, whatever `ignore_errors` says, and the run ends.
    ///
    /// Match counts live for the whole stream, as DS3's do — a minimum-match requirement is
    /// judged once at the end, not once per read.
    ///
    /// The winner loop below is [#dispatch]'s, written out a second time. Folding the
    /// two into one shared method cost 4 to 5% on the regex_lines and ausearch rows (design 27,
    /// phase 3 gate), so the duplication is the gate's decision, not an oversight.
    ///
    /// @param window   the input window, opened and its byte-order mark already applied by the run
    /// @param encoding the run's encoding in force, as for [#dispatch]
    /// @param depth    the level's depth: the root's 0, a stream's handed on deeper (design 50 0c)
    /// @param placed   whether the window's offsets are the input's, as the root's are; a stream's
    ///                 handed on are its own, and its frames are not placed
    void stream(final CompiledTemplate[] templates,
                final InputWindow window,
                final Output out,
                final boolean ignoreErrors,
                final Dispatch dispatch,
                final Encoding encoding,
                final int depth,
                final boolean placed) {
        final long outer = vars.frames().enterLevel();
        // The parent's match, which the level's matches count over, put back as it leaves: what
        // the parent's body reads after it, conditions of a later dispatch among them, is the
        // parent's count, not this level's last
        final long parentMatch = vars.frames().savedMatch();
        try {
            streamLevel(templates, window, out, ignoreErrors, dispatch, encoding, depth, placed);
        } catch (final MatchLimitException e) {
            throw outOfSteps(templates[0].template().mode(), e);
        } finally {
            vars.frames().leaveLevel(outer);
            vars.frames().restoreMatch(parentMatch);
        }
    }

    // A pattern of the level's that ran out of its step budget ends the run, as a fatal emission does:
    // said here, where the mode is known, by the innermost level, those around it passing the abort on.
    // Caught around the level and not at each match, which would grow the matching methods past their
    // inlining (design 54 B2); a pattern run outside any level is Run's to say (design 55 C1)
    private AbortRun outOfSteps(final String mode, final MatchLimitException e) {
        messages.add(new Message(Severity.FATAL, "A pattern in " + Template.modeName(mode, false)
                                                 + " ran out of steps, and the run stopped: " + e.getMessage()));
        return new AbortRun();
    }

    /// [#stream] within the place its level keeps (design 51 M10).
    private void streamLevel(final CompiledTemplate[] templates,
                             final InputWindow window,
                             final Output out,
                             final boolean ignoreErrors,
                             final Dispatch dispatch,
                             final Encoding encoding,
                             final int depth,
                             final boolean placed) {
        this.encoding = encoding;
        if (dispatch == Dispatch.LAX) {
            laxStream(templates, window, out, ignoreErrors, depth, placed);
            return;
        }

        final int[] counts = new int[templates.length];
        final boolean[] allowed = candidates(templates);
        final long parentMatch = vars.frames().savedMatch();
        final long begun = placed ? window.consumed() : Instrument.UNLOCATABLE;
        enterLevel(depth, begun);
        final TookNothing nothing = new TookNothing(templates);

        while (!window.isEmpty() || window.belowHalf()) {
            if (window.belowHalf()) {
                // DS3's refill: never a pass over less than half a window while input remains. What
                // a record cut by the window's end gets is the pass's rule below, not this (design 54 §12)
                window.refill();
                if (window.isEmpty()) {
                    break;
                }
            }
            final int start = window.start();
            final int filled = window.filled();
            int winner = -1;
            MatchResult match = null;
            // The first template whose attempt the window's end decided
            int ranOut = -1;
            for (int i = 0; i < templates.length; i++) {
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
                    && !holds(conditions, NOTHING_MATCHED, counts[i] + 1, parentMatch, out, depth)) {
                    continue;
                }
                final long timing = attempts.startTiming();
                MatchResult attempt = match(candidate, window.bytes(), start, filled, true,
                        window.source(), null);
                // A match taking the window to its end is judged as one its end decided, whatever its
                // engine reports, and whether or not its conditions refuse it: a match to the end of
                // a full buffer is a record that does not fit it, as DS3 has it
                final boolean reachedEnd = attempt != null && start + attempt.advance() == filled;
                final boolean attemptRanOut = reachedEnd || ranOut(candidate);
                if (attempt != null && attempt.advance() == 0) {
                    nothing.note(i, placed ? window.offsetOf(start) : Instrument.UNLOCATABLE);
                    attempt = null;
                }
                if (attempt != null && conditions != null && !conditions.early()
                    && !holds(conditions, attempt, counts[i] + 1, parentMatch, out, depth)) {
                    // Refused on what the match saw: if the end cut it short, the pass is judged
                    // again against more, by what the attempt read
                    attempt = null;
                }
                if (attemptRanOut && ranOut < 0) {
                    ranOut = i;
                }
                attempted(depth, candidate.template().id(), timing, attempt != null,
                        placed ? window.offsetOf(start) : Instrument.UNLOCATABLE, start);
                if (attempt == null) {
                    continue;
                }
                if (dispatch != Dispatch.LEXER) {
                    winner = i;
                    match = attempt;
                    break;
                }
                // Maximal munch: the longest match wins, ties to list order.
                if (match == null || attempt.advance() > match.advance()) {
                    winner = i;
                    match = attempt;
                }
            }

            // The buffer decides nothing (design 54 §5.2): a pass any attempt of which the
            // window's end decided, a winner's or a loser's, may go otherwise given more input,
            // so it is provisional until the window holds the input's end. Then it is retried
            // against more; a window that cannot grow holds a record larger than itself.
            if (ranOut >= 0) {
                if (window.canGrow()) {
                    // What the pass found to take nothing is said, if at all, when it is asked again
                    nothing.drop();
                    window.refill();
                    continue;
                }
                tooLargeUnlessEnded(templates[ranOut], window, placed);
            }
            nothing.say(messages);

            if (match == null) {
                // Nothing matches the window's front, and more input would change nothing
                break;
            }

            final CompiledTemplate candidate = templates[winner];
            final Template template = candidate.template();

            if (candidate.consume()) {
                skipped(template, match, window.bytes(), start, placed ? window.consumed() : Instrument.UNLOCATABLE,
                        ignoreErrors);
                processEater(candidate, match, out, placed ? window.consumed() : Instrument.UNLOCATABLE,
                        ignoreErrors, depth);
                window.consume(match.advance());
                continue;
            }

            counts[winner]++;
            processMatch(candidate, match, counts[winner], window.bytes(), start,
                    placed ? window.consumed() : Instrument.UNLOCATABLE, out, ignoreErrors, depth, true);
            window.consume(match.advance());
        }

        reportStream(templates, counts, allowed, ignoreErrors, window, begun,
                placed ? window.consumed() : Instrument.UNLOCATABLE);
    }

    // A pass's outcome needs more than a window that cannot grow: FATAL where input remains, whatever
    // ignore_errors says. The window is full, with nothing to compact away, or holds the input's end; the
    // probe byte settles which, since the window can fill exactly to its capacity without seeing the end,
    // and costs nothing once the end is seen. If input remains, nothing correct can follow, as the next
    // window would begin inside the record; ignore_errors is for skipping past something, not for having
    // nowhere to go (design 23 §5.1, design 54 Q5).
    private void tooLargeUnlessEnded(final CompiledTemplate decided, final InputWindow window, final boolean placed) {
        if (window.probeExhausted()) {
            return;
        }
        messages.add(new Message(Severity.FATAL,
                "Template '" + decided.template().name() + "' needs more than the "
                + "buffer holds to decide its match, with " + (placed
                        ? "input"
                        : "the stream handed to it") + " still unread: the record is "
                + "larger than source buffer_size (currently " + window.capacity()
                + "). Increase buffer_size."), placed ? window.consumed() : Instrument.UNLOCATABLE);
        throw new AbortRun();
    }

    // A lax level over content held whole: dispatch()'s loop, each pass's winner chosen by laxMatch.
    private void laxLevel(final CompiledTemplate[] templates,
                          final byte[] data,
                          final int from,
                          final int to,
                          final Output out,
                          final long inputBase,
                          final boolean ignoreErrors,
                          final int depth,
                          final ByteSource source,
                          final TypedValue value) {
        final int[] counts = new int[templates.length];
        final boolean[] allowed = candidates(templates);
        final long parentMatch = vars.frames().savedMatch();
        final LaxPass pass = new LaxPass(new TookNothing(templates));
        int cursor = from;
        while (cursor < to) {
            final long locateBase = locate(inputBase, cursor - from);
            // A value template takes the value whole, so only while nothing of it is eaten
            final MatchResult match = laxMatch(templates, allowed, counts, pass, data, cursor, to, source,
                    cursor == from ? value : null, parentMatch, out, depth, locateBase, false, false);
            foundNothing(pass, match, cursor);
            if (match == null) {
                break;
            }
            cursor += takeLax(templates, pass.winner, counts, match, data, cursor, locateBase, out,
                    ignoreErrors, depth);
        }
        report(templates, counts, allowed, ignoreErrors, data, cursor, to, locate(inputBase, 0),
                locate(inputBase, cursor - from));
    }

    // A lax level over a stream: streamLevel()'s loop, each pass's winner chosen by laxMatch, which says
    // which template, if any, the window's end decided; the pass is then judged as streamLevel judges one.
    private void laxStream(final CompiledTemplate[] templates,
                           final InputWindow window,
                           final Output out,
                           final boolean ignoreErrors,
                           final int depth,
                           final boolean placed) {
        final int[] counts = new int[templates.length];
        final boolean[] allowed = candidates(templates);
        final long parentMatch = vars.frames().savedMatch();
        final long begun = placed ? window.consumed() : Instrument.UNLOCATABLE;
        enterLevel(depth, begun);
        final LaxPass pass = new LaxPass(new TookNothing(templates));
        while (!window.isEmpty() || window.belowHalf()) {
            if (window.belowHalf()) {
                // W12's refill, as streamLevel's
                window.refill();
                if (window.isEmpty()) {
                    break;
                }
            }
            final int start = window.start();
            final long locateBase = placed ? window.consumed() : Instrument.UNLOCATABLE;
            final MatchResult match = laxMatch(templates, allowed, counts, pass, window.bytes(), start,
                    window.filled(), window.source(), null, parentMatch, out, depth, locateBase,
                    !window.ended(), window.canGrow());
            if (pass.decided >= 0) {
                if (window.canGrow()) {
                    // Nothing to forget: what the pass noted at the cursor it notes again when asked
                    // again, as it returned once the window's end decided a template, before any after
                    // it; what its searches found is noted only once a pass stands (foundNothing)
                    window.refill();
                    continue;
                }
                tooLargeUnlessEnded(templates[pass.decided], window, placed);
            }
            foundNothing(pass, match, start);
            if (match == null) {
                // Nothing matches in the window, and more input would change nothing
                break;
            }
            window.consume(takeLax(templates, pass.winner, counts, match, window.bytes(), start, locateBase,
                    out, ignoreErrors, depth));
        }
        reportStream(templates, counts, allowed, ignoreErrors, window, begun,
                placed ? window.consumed() : Instrument.UNLOCATABLE);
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
    /// @param pass       where the pass leaves its winner and the template the end decided, and what
    ///                   it keeps of each template between its rounds
    /// @param locateBase the content's input offset at the cursor, or [Instrument#UNLOCATABLE]
    /// @param unended    whether the content may go on past `to`: a stream window short of the input's
    ///                   end
    /// @param regrows    whether the window can grow: a pass the end decided is then judged again
    ///                   against more, and nothing more of this one is worth asking
    /// @return the winner's match, or null where nothing matches or the end decided a window that grows
    private MatchResult laxMatch(final CompiledTemplate[] templates,
                                 final boolean[] allowed,
                                 final int[] counts,
                                 final LaxPass pass,
                                 final byte[] data,
                                 final int cursor,
                                 final int to,
                                 final ByteSource source,
                                 final TypedValue whole,
                                 final long parentMatch,
                                 final Output out,
                                 final int depth,
                                 final long locateBase,
                                 final boolean unended,
                                 final boolean regrows) {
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
                && !holds(conditions, NOTHING_MATCHED, counts[i] + 1, parentMatch, out, depth)) {
                continue;
            }
            final long timing = attempts.startTiming();
            MatchResult attempt = match(candidate, data, cursor, to, true, source, whole);
            final boolean matched = attempt != null;
            // A match taking the content to its end is the end's to decide, as under strict
            if (unended && pass.decided < 0 && (matched && cursor + attempt.advance() == to || ranOut(candidate))) {
                pass.decided = i;
                if (regrows) {
                    return null;
                }
            }
            if (matched && attempt.advance() == 0) {
                pass.nothing.note(i, locateBase);
                attempt = null;
            } else if (matched && conditions != null && !conditions.early()
                && !holds(conditions, attempt, counts[i] + 1, parentMatch, out, depth)) {
                attempt = null;
            }
            attempted(depth, candidate.template().id(), timing, attempt != null, locateBase, cursor);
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
                final MatchResult found = laxSearch(templates[i], counts[i], pass, i, data, cursor, from, lastStart,
                        to, source, parentMatch, out, depth, locateBase);
                if (found != null) {
                    pass.winner = i;
                    best = found;
                } else if (pass.matched) {
                    pass.searches[i] = false;
                    searching--;
                }
            }
            if (unended && pass.decided < 0) {
                pass.decided = roundDecided(templates, pass, data, cursor, from, to,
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
    private MatchResult laxSearch(final CompiledTemplate candidate,
                                  final int count,
                                  final LaxPass pass,
                                  final int index,
                                  final byte[] data,
                                  final int cursor,
                                  final int from,
                                  final int lastStart,
                                  final int to,
                                  final ByteSource source,
                                  final long parentMatch,
                                  final Output out,
                                  final int depth,
                                  final long locateBase) {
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
            pass.foundNothingPlace[index] = locate(locateBase, found.matchStart());
            found = null;
        } else if (found != null && conditions != null && !conditions.early()
            && !holds(conditions, found, count + 1, parentMatch, out, depth)) {
            found = null;
        }
        final int at = pass.matched
                ? pass.searchedTo[index]
                : from;
        attempted(depth, candidate.template().id(), timing, found != null, locate(locateBase, at - cursor), at);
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
    private static int roundDecided(final CompiledTemplate[] templates,
                                    final LaxPass pass,
                                    final byte[] data,
                                    final int cursor,
                                    final int from,
                                    final int to,
                                    final int bestAt) {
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
    // The groups are built as regexMatch() and patternMatch() build them; those take the region's start
    // as the search's and stay as they are, for match()'s inlining (design 54 B2).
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
        final Encoding encoding = effective(candidate);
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

    // A lax winner taken, as dispatch() and streamLevel() take theirs: an eater advances without
    // counting, anything else counts and runs. Returns how far the cursor moves.
    private int takeLax(final CompiledTemplate[] templates,
                        final int winner,
                        final int[] counts,
                        final MatchResult match,
                        final byte[] data,
                        final int cursor,
                        final long locateBase,
                        final Output out,
                        final boolean ignoreErrors,
                        final int depth) {
        final CompiledTemplate candidate = templates[winner];
        final Template template = candidate.template();
        if (candidate.consume()) {
            skipped(template, match, data, cursor, locateBase, ignoreErrors);
            processEater(candidate, match, out, locateBase, ignoreErrors, depth);
            return match.advance();
        }
        counts[winner]++;
        processMatch(candidate, match, counts[winner], data, cursor, locateBase, out, ignoreErrors, depth, true);
        return match.advance();
    }

    /// An `any` level — DS3's `matchOrder="any"` (E18): templates search
    /// a working copy of the content, and a match is **excised** — the span is removed and
    /// the pieces either side close up — rather than the cursor moving past it. The prefix a
    /// match skipped over is kept for later passes, which is the mode's whole point: order in
    /// the data does not decide who wins, list order does.
    ///
    /// There are no skip reports (DS3 gates them on sequence order), and after the first
    /// excision nothing can be located in the input any more — positions in a stitched buffer
    /// point at nothing — so attribution goes dark rather than lying.
    private void anyLevel(final CompiledTemplate[] templates,
                         final byte[] data,
                         final int from,
                         final int to,
                         final Output out,
                         final long inputBase,
                         final boolean ignoreErrors,
                         final int depth,
                         final TypedValue value) {
        final byte[] work = Arrays.copyOfRange(data, from, to);
        // The working buffer is compacted in place as templates eat from it, so a group over
        // it would be overwritten under a slice: this level's groups are copies whatever the
        // caller's source was (design 37 §5). For the same reason no frame here is a slice of
        // the parent's content: each reports its bytes.
        levelLocatable[depth] = false;
        final ByteSource source = new ByteSource.Copying(work);
        int length = work.length;
        long base = inputBase;

        final int[] counts = new int[templates.length];
        final boolean[] allowed = candidates(templates);
        final long parentMatch = vars.frames().savedMatch();

        final TookNothing nothing = new TookNothing(templates);
        boolean matched = true;
        while (length > 0 && matched) {
            matched = false;
            // A value template takes the value whole, so only while nothing of it is excised
            final TypedValue whole = length == work.length ? value : null;
            for (int i = 0; i < templates.length; i++) {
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
                    && !holds(conditions, NOTHING_MATCHED, counts[i] + 1, parentMatch, out, depth)) {
                    continue;
                }
                final long timing = attempts.startTiming();
                MatchResult match = match(candidate, work, 0, length, false, source, whole);
                if (match != null && match.advance() <= match.matchStart()) {
                    // Said at the content's start: after an excision, nothing within it is placed
                    // Content held whole: the pass stands
                    nothing.note(i, locate(base, 0));
                    nothing.say(messages);
                    match = null;
                }
                if (match != null && conditions != null && !conditions.early()
                    && !holds(conditions, match, counts[i] + 1, parentMatch, out, depth)) {
                    match = null;
                }
                // The working buffer compacts as templates eat: its indexes mean nothing in the
                // parent's content, so an any-level attempt has only its input offset.
                attempted(depth, candidate.template().id(), timing, match != null, locate(base, 0),
                        Instrument.NOT_A_SLICE);
                if (match == null) {
                    continue;
                }

                final int start = match.matchStart();
                final int end = match.advance();

                if (candidate.consume()) {
                    processEater(candidate, match, out, base, ignoreErrors, depth);
                } else {
                    counts[i]++;
                    processMatch(candidate, match, counts[i], work, 0, base, out,
                            ignoreErrors, depth, false);
                }

                // The excision: the matched span leaves, and the pieces close up. From here
                // on, offsets in the working buffer mean nothing in the input.
                System.arraycopy(work, end, work, start, length - end);
                length -= end - start;
                base = Instrument.UNLOCATABLE;
                matched = true;
                break;
            }
        }

        report(templates, counts, allowed, ignoreErrors, work, 0, length, base, base);
    }

    /// A classify level: one pass, every matching template runs, and the cursor never moves (D36).
    ///
    /// Each template searches the whole region — classification asks "is this in there",
    /// not "is this here" — and a match runs as the template's first, at most once: its limits
    /// apply as a mode of records applies them (design 53 W8), so `max_match` 0 or an
    /// `only_match` without 1 runs no body, and a `min_match` it falls short of is reported. A
    /// consuming template runs its body uncounted. Nothing is left unmatched, since nothing is
    /// taken.
    private void classify(final CompiledTemplate[] templates,
                         final byte[] data,
                         final int from,
                         final int to,
                         final Output out,
                         final long inputBase,
                         final boolean ignoreErrors,
                         final int depth,
                         final ByteSource source,
                         final TypedValue value) {
        // The parent's place once on the way in, as every mode: read after an earlier sibling's
        // match, it would be that sibling's (design 51 M10).
        final boolean[] allowed = candidates(templates);
        final long parentMatch = vars.frames().savedMatch();
        final int[] counts = new int[templates.length];
        for (int i = 0; i < templates.length; i++) {
            if (allowed != null && !allowed[i]) {
                continue;
            }
            final CompiledTemplate candidate = templates[i];
            if (!candidate.consume() && candidate.maxMatch() == 0) {
                continue;
            }
            final Template template = candidate.template();
            final CompiledConditions conditions = candidate.conditions();
            if (conditions != null && conditions.early()
                && !holds(conditions, NOTHING_MATCHED, 1, parentMatch, out, depth)) {
                continue;
            }
            final long timing = attempts.startTiming();
            MatchResult match = match(candidate, data, from, to, false, source, value);
            if (match != null && conditions != null && !conditions.early()
                && !holds(conditions, match, 1, parentMatch, out, depth)) {
                match = null;
            }
            attempted(depth, template.id(), timing, match != null, locate(inputBase, 0), from);
            if (match == null) {
                continue;
            }
            // An eater runs uncounted; any other match is the template's first, and its only
            // one here, which its only_match may keep its body from (design 53 W8)
            if (candidate.consume()) {
                processEater(candidate, match, out, inputBase, ignoreErrors, depth);
            } else {
                counts[i]++;
                processMatch(candidate, match, counts[i], data, from, inputBase, out, ignoreErrors, depth, false);
            }
        }
        // Nothing is taken, so nothing is left unmatched: only the minimums are judged
        report(templates, counts, allowed, ignoreErrors, data, to, to, locate(inputBase, 0), Instrument.UNLOCATABLE);
    }

    /// A level of records (design 50 §15): one reading for the dispatch, a format's over what was
    /// selected or the values it was handed, and each record offered to the mode's paths at the route
    /// that reached it (design 51 step 4b2) by the mode's strategy (S5). Strict and lax give a record
    /// to the first of those templates in order whose
    /// conditions, evaluated for that record, hold, and which is short of its `max_match`; a
    /// strict level then says how many records none took, as it says unmatched bytes. `classify`
    /// gives it to every such template (Q-P7). A template's groups are its own indexes into the
    /// union the reading fills, so its body sees what it would were it alone. The reading stops,
    /// saying nothing of what it left unread, once every template that reads records is at its
    /// `max_match`.
    ///
    /// @param templates    the mode's templates, in the apply's candidate order
    /// @param level        the mode as the apply enters it: its picks, each template's, and its
    ///                     indexes into its pick's union
    /// @param records      the reading, which the caller closes
    /// @param data         the bytes the reading is over, where a record's image may be a slice of
    ///                     them; null for a stream or values
    /// @param from         where in `data` the reading starts
    /// @param out          where the bodies write
    /// @param inputBase    where the reading starts in the input, or [Instrument#UNLOCATABLE]
    /// @param ignoreErrors the level's gate, as for [#dispatch]
    /// @param depth        the level's depth
    /// @param dispatch     the mode's strategy: strict, lax or classify, the compile having refused
    ///                     the others
    /// @param encoding     the run's encoding in force, as for [#dispatch]
    /// @param mode         the mode, or null for the default one, which a message names
    void offer(final CompiledTemplate[] templates,
               final RecordLevel level,
               final Records records,
               final byte[] data,
               final int from,
               final Output out,
               final long inputBase,
               final boolean ignoreErrors,
               final int depth,
               final Dispatch dispatch,
               final Encoding encoding,
               final String mode) {
        final long outer = vars.frames().enterLevel();
        // The parent's match, which the level's matches count over, put back as it leaves: what
        // the parent's body reads after it, conditions of a later dispatch among them, is the
        // parent's count, not this level's last
        final long parentMatch = vars.frames().savedMatch();
        try {
            offerLevel(templates, level, records, data, from, out, inputBase, ignoreErrors, depth, dispatch, encoding,
                    mode);
        } catch (final MatchLimitException e) {
            throw outOfSteps(mode, e);
        } finally {
            vars.frames().leaveLevel(outer);
            vars.frames().restoreMatch(parentMatch);
        }
    }

    /// [#offer] within the place its level keeps (design 51 M10).
    private void offerLevel(final CompiledTemplate[] templates,
                            final RecordLevel level,
                            final Records records,
                            final byte[] data,
                            final int from,
                            final Output out,
                            final long inputBase,
                            final boolean ignoreErrors,
                            final int depth,
                            final Dispatch dispatch,
                            final Encoding encoding,
                            final String mode) {
        this.encoding = encoding;
        enterLevel(depth, inputBase);
        final int[] counts = new int[templates.length];
        final int[][] indexes = level.indexes();
        final int[] at = level.at();
        // One array for the reading and one for each template that copies out of it, every record
        // refilling them: the reader clears what it does not fill, and captures take the values
        // out, never the arrays.
        final TypedValue[] union = new TypedValue[level.width()];
        final TypedValue[][] groups = new TypedValue[templates.length][];
        final MatchResult[] matches = new MatchResult[templates.length];
        for (int i = 0; i < templates.length; i++) {
            if (indexes[i] != null) {
                groups[i] = indexes[i] == RecordLevel.SAME ? union : new TypedValue[indexes[i].length];
                matches[i] = new MatchResult(groups[i], 0, 0);
            }
        }
        // The parent's count, which each record's conditions read, and which the records before
        // it and their nested levels overwrite
        final long parentMatch = vars.frames().savedMatch();
        // The record templates that can still take a record: none left, the reading stops, as one
        // template's reading stopped at its max_match before the read moved to the dispatch
        boolean limited = false;
        int open = 0;
        // One that counts its parent's matches and is not at this one is no candidate for any record
        final long parentPlace = vars.frames().parentPlace();
        for (int i = 0; i < templates.length; i++) {
            if (indexes[i] != null && atParentMatch(templates[i], parentPlace)) {
                limited = true;
                if (templates[i].consume() || templates[i].maxMatch() != 0) {
                    open++;
                }
            }
        }
        int ordinal = 0;
        int untaken = 0;
        int firstUntaken = 0;
        long stuckAt = Records.NOWHERE;
        // Copying through, the reading goes on to the end: what follows the last record taken is copied
        while (!limited || open > 0 || level.passes()) {
            // The pick the record is at, whose paths alone it is offered to
            final int pick = records.next(union);
            if (pick == Records.END) {
                break;
            }
            if (pick == Records.PASSED) {
                // What lies around and between the records, copied through as it is read (design 52 §10.3)
                final Verbatim passed = records.verbatim();
                body.structure(() -> passed.writeTo(out.sink()), "copying through into mode", throughMode(mode));
                continue;
            }
            ordinal++;
            // The reader counts from the stream's start, which is the region's
            final long start = records.start();
            final int index = indexOf(start, data, from);
            final long inputOffset = start == Records.NOWHERE
                    ? Instrument.UNLOCATABLE
                    : locate(inputBase, start);
            if (pick < 0) {
                if (start != Records.NOWHERE && start == stuckAt) {
                    messages.add(new Message(Severity.ERROR, Template.modeName(mode, true)
                            + " could not read past a record that cannot be read: its reader stays where it"
                            + " is, so no more is read."), inputOffset);
                    break;
                }
                unreadable(templates, level, records, inputBase, ignoreErrors, mode);
                stuckAt = start;
                continue;
            }
            stuckAt = Records.NOWHERE;
            boolean taken = false;
            for (int i = 0; i < templates.length; i++) {
                if (at[i] != pick) {
                    continue;
                }
                final CompiledTemplate candidate = templates[i];
                final int maxMatch = candidate.maxMatch();
                // Past its maximum, or not at its parent's place, it is no candidate: not tried, not traced
                if (!candidate.consume() && maxMatch >= 0 && counts[i] >= maxMatch
                    || !atParentMatch(candidate, parentPlace)) {
                    continue;
                }
                final long timing = attempts.startTiming();
                fill(union, indexes[i], groups[i]);
                final MatchResult match = matches[i];
                // Group 0 is the record (design 52 F3); its text is the reader's to say
                match.image(records.image());
                match.verbatim(records.verbatim());
                final boolean takes = candidate.conditions() == null
                                      || holds(candidate.conditions(), match, counts[i] + 1, parentMatch, out, depth);
                attempted(depth, candidate.template().id(), timing, takes, inputOffset, index);
                if (!takes) {
                    continue;
                }
                taken = true;
                // What the body dispatches is placed from the record, and only when the record's
                // image is the input's own bytes where the reader says the record lies: a serialised
                // image, or none, is no part of the input to point into (design 18 §7 G2).
                final long base = inInput(match, data, index) ? inputOffset : Instrument.UNLOCATABLE;
                if (candidate.consume()) {
                    enter(candidate);
                    body.body(candidate.body(), match, 1, image(match), out, base, ignoreErrors, depth);
                    exit(candidate);
                } else {
                    counts[i]++;
                    processRecord(candidate, match, counts[i], records, inputOffset, base, out, ignoreErrors,
                            depth);
                    if (maxMatch >= 0 && counts[i] == maxMatch) {
                        open--;
                    }
                }
                if (dispatch != Dispatch.CLASSIFY) {
                    break;
                }
            }
            if (!taken && level.passes()) {
                // Copied as it stood, as XSLT copies a node no template matches: no record left behind
                untaken(records, out, mode);
            } else if (!taken && untaken++ == 0) {
                firstUntaken = ordinal;
            }
        }
        final boolean[] allowed = new boolean[templates.length];
        for (int i = 0; i < templates.length; i++) {
            allowed[i] = atParentMatch(templates[i], parentPlace);
        }
        reportRecords(templates, counts, allowed, ignoreErrors, dispatch == Dispatch.STRICT ? untaken : 0, firstUntaken,
                mode);
    }

    /// A record no template took, copying through: written as it stood. Its events were kept where a
    /// template at its pick might leave it (design 52 §10.3); one kept by none, which no template at
    /// its pick can leave, is not asked for.
    private void untaken(final Records records, final Output out, final String mode) {
        final Verbatim kept = records.verbatim();
        if (kept == null) {
            throw new IllegalStateException(Template.modeName(mode, true) + " left a record untaken that was not kept"
                                            + " to copy through");
        }
        body.structure(() -> kept.writeTo(out.sink()), "copying through into mode", throughMode(mode));
    }

    // The mode copied through into, as a structure message names it
    private static String throughMode(final String mode) {
        return mode == null ? "#default" : mode;
    }

    /// A template's groups filled from the union, where they are not the union's own array.
    private static void fill(final TypedValue[] union, final int[] indexes, final TypedValue[] groups) {
        if (indexes == RecordLevel.SAME) {
            return;
        }
        for (int group = 0; group < indexes.length; group++) {
            groups[group] = union[indexes[group]];
        }
    }

    /// Whether a template's `conditions` hold for what it matched (design 51 §6.3): its `let` run, its
    /// names its own and unset again once it is decided, and its test read with the parent's count in
    /// scope. The match frame is put back as it was, so a body after it reads
    /// the count the last winner left.
    ///
    /// @param match       what the template matched, or [#NOTHING_MATCHED] for conditions decided first
    /// @param matchCount  the count the match would have, were it taken
    /// @param parentMatch the parent's match frame, as [Frames#savedMatch] gave it at the level's start
    private boolean holds(final CompiledConditions conditions,
                          final MatchResult match,
                          final int matchCount,
                          final long parentMatch,
                          final Output out,
                          final int depth) {
        // The frame as the last winner left it is put back: deciding conditions changes nothing
        final long current = vars.frames().savedMatch();
        vars.frames().restoreMatch(parentMatch);
        final boolean holds;
        if (conditions.names().length == 0) {
            holds = ConditionEvaluator.evaluate(conditions.test(), match, matchCount, vars);
        } else {
            vars.push(conditions.names());
            // The let binds and writes nothing, which the compiler checked
            body.body(conditions.let(), match, matchCount, null, out, Instrument.UNLOCATABLE, false, depth);
            holds = ConditionEvaluator.evaluate(conditions.test(), match, matchCount, vars);
            vars.pop();
        }
        vars.frames().restoreMatch(current);
        return holds;
    }

    /// A record that could not be read, in a level of one reading: said as [#unreadable] says it,
    /// naming the one template that reads records where the mode has one, and the mode where it has
    /// more; gated by the level, or by every template that would have been offered the record.
    private void unreadable(final CompiledTemplate[] templates,
                            final RecordLevel level,
                            final Records records,
                            final long inputBase,
                            final boolean ignoreErrors,
                            final String mode) {
        // Gated by the templates only where there are some to gate it: a mode of named templates
        // alone has none that would have been offered the record
        boolean any = false;
        boolean all = true;
        for (int i = 0; i < templates.length; i++) {
            if (level.indexes()[i] != null) {
                any = true;
                all &= templates[i].template().ignoreErrors();
            }
        }
        final boolean gated = ignoreErrors || any && all;
        final String where = inputBase > 0 && inputBase < Instrument.UNLOCATABLE
                ? "; the content starts at input byte " + inputBase
                : "";
        final String who = level.reads() == null ? Template.modeName(mode, true) : "Template '" + level.reads() + "'";
        final String said = who + " could not read a record: " + records.problem() + where;
        if (gated) {
            messages.add(new Message(Severity.ERROR, said));
            return;
        }
        messages.add(new Message(Severity.FATAL, said));
        throw new AbortRun();
    }

    /// What a level of records says at its end: every template short of its minimum match count,
    /// as [#report] says it, and then, in a strict level, the records no template took, said once
    /// for the level as unmatched content is, unless a minimum-match error already said what was
    /// wrong.
    ///
    /// @param untaken      how many records no template took, counted only in a strict level
    /// @param firstUntaken the first such record, counted from 1
    private void reportRecords(final CompiledTemplate[] templates,
                               final int[] counts,
                               final boolean[] allowed,
                               final boolean ignoreErrors,
                               final int untaken,
                               final int firstUntaken,
                               final String mode) {
        final boolean minMatchFailed = reportMinimums(templates, counts, allowed, Instrument.UNLOCATABLE);
        if (!minMatchFailed && !ignoreErrors && untaken > 0) {
            messages.add(new Message(Severity.ERROR, untaken == 1
                    ? "No template in " + Template.modeName(mode, false) + " took record " + firstUntaken
                    : "No template in " + Template.modeName(mode, false) + " took " + untaken
                      + " records, the first of them record "
                      + firstUntaken));
        }
    }

    /// Where a record lies in the array the reading is over: a reader counts from the stream's start,
    /// and a stream's offsets may pass 2 GiB (design 50 step 3a), where no array reaches.
    ///
    /// @param at   the record's offset from the region's start, or [Records#NOWHERE]; no offset below 0, a
    ///             reader's fault, lies in it
    /// @param data the array the region lies in, or null where it lies in none
    /// @param from where the region starts in it
    /// @return the record's index in the array, or [Instrument#NOT_A_SLICE] where it lies in none
    private static int indexOf(final long at, final byte[] data, final int from) {
        return at < 0 || data == null || at > data.length - from
                ? Instrument.NOT_A_SLICE
                : (int) (from + at);
    }

    /// Whether a record's image is the input's own bytes, where the reader says the record lies.
    ///
    /// @param index where the record lies in the array the reading is over, or
    ///              [Instrument#NOT_A_SLICE] where it lies in none
    private static boolean inInput(final MatchResult match, final byte[] data, final int index) {
        return index != Instrument.NOT_A_SLICE
               && match.image() instanceof final TypedValue.Bytes image
               && image.readArray() == data
               && image.readOffset() == index;
    }

    /// A record's counted match: what [#processMatch] does for a byte match, less the skip report,
    /// which a reader has no cursor to make. Written out again rather than shared so that the byte
    /// path's compiled form is the one it had.
    ///
    /// @param inputOffset where the record lies in the input, or [Instrument#UNLOCATABLE]
    /// @param locateBase  where what its body dispatches is placed from: the record's offset when
    ///                    its image is the input's bytes, and [Instrument#UNLOCATABLE] otherwise
    private void processRecord(final CompiledTemplate candidate,
                               final MatchResult match,
                               final int matchCount,
                               final Records records,
                               final long inputOffset,
                               final long locateBase,
                               final Output out,
                               final boolean ignoreErrors,
                               final int depth) {
        if (depth == 0) {
            functions.countRecord();
        }
        if (matchCount == 1) {
            for (final VarName name : candidate.clearNames()) {
                vars.clear(name);
            }
        }
        vars.frames().match(matchCount);
        vars.frames().place();
        final int[] onlyMatch = candidate.onlyMatch();
        boolean wanted = onlyMatch == null;
        if (!wanted) {
            for (final int only : onlyMatch) {
                if (only == matchCount) {
                    wanted = true;
                    break;
                }
            }
        }
        if (wanted) {
            runRecord(candidate, match, matchCount, records, inputOffset, locateBase, out, ignoreErrors, depth);
        }
    }

    /// A wanted record: [#runBody] for a match whose content may be absent. A record's content is
    /// its image, `image()`, which a container or a columnar file has not got (design 42 ruling 2);
    /// its body runs all the same, over its fields, where a byte match with no content has nothing
    /// to run over. The content is placed in its parent's only when it is the input's own bytes;
    /// otherwise the frame carries them.
    private void runRecord(final CompiledTemplate candidate,
                           final MatchResult match,
                           final int matchCount,
                           final Records records,
                           final long inputOffset,
                           final long locateBase,
                           final Output out,
                           final boolean ignoreErrors,
                           final int depth) {
        final Template template = candidate.template();
        final TypedValue content = image(match);
        final long frameId = openFrame(depth, content);
        final int contentOffset = locateBase == Instrument.UNLOCATABLE
                ? Instrument.NOT_A_SLICE
                : contentOffset(depth, content, inputOffset);
        // A record's length as the trace counts it, which no record a level offers reaches
        final int length = records.start() == Records.NOWHERE
                ? 0
                : (int) Math.min(Integer.MAX_VALUE, records.end() - records.start());
        instrument.onMatch(frameId, parentFrame(depth), template.id(), template.name(), inputOffset,
                length, contentOffset, contentLength(content), matchCount, depth);
        if (traced) {
            if (contentOffset == Instrument.NOT_A_SLICE) {
                instrument.onMatchContent(frameId, contentBytes(content));
            }
            reportGroups(candidate, match, matchCount, frameId, content);
        }
        enter(candidate);
        if (traced) {
            body.reportDeclared(candidate, frameId);
        }
        bindCaptures(candidate, match, matchCount, frameId, content);
        final long before = out.sink().position();
        if (instrument == Instrument.NONE) {
            body.body(candidate.body(), match, matchCount, content, out,
                    locateBase, ignoreErrors, depth);
        } else {
            final long outer = currentFrame;
            // Its body's messages are placed by its frame, not by an eater it runs within
            final long outerPlace = messages.about(Instrument.UNLOCATABLE);
            currentFrame = frameId;
            if (traced) {
                body.watchedBody(candidate.body(), match, matchCount, content, out,
                        locateBase, ignoreErrors, depth, frameId);
            } else {
                body.body(candidate.body(), match, matchCount, content, out,
                        locateBase, ignoreErrors, depth);
            }
            currentFrame = outer;
            messages.about(outerPlace);
        }
        exit(candidate);
        instrument.onOutput(frameId, template.id(), matchCount, before, out.sink().position() - before,
                out.sink().unit());
    }

    /// A record's content: its image, or nothing where the format has none or the record is a
    /// value handed on.
    private static TypedValue image(final MatchResult match) {
        return match.image() instanceof final TypedValue.Bytes image ? image : NO_IMAGE;
    }

    /// The templates that are candidates at the parent's place a template's limits name (design 51
    /// M10, which [Frames] keeps level by level), decided once on the way in — not per pass. The
    /// distinction is load-bearing: once matching starts, each winner overwrites the parent's
    /// counter with its own count, so the place re-read mid-level would be a sibling's.
    ///
    /// Returns **null when every template may be tried**, which is the shape a level takes
    /// when nothing in it counts its parent's matches — most levels in most configurations — and
    /// which then costs neither the array nor the walk (design 29 §3.1).
    private boolean[] candidates(final CompiledTemplate[] templates) {
        boolean any = false;
        for (final CompiledTemplate candidate : templates) {
            if (candidate.parentOnly() != null) {
                any = true;
                break;
            }
        }
        if (!any) {
            return null;
        }
        final long parentPlace = vars.frames().parentPlace();
        final boolean[] allowed = new boolean[templates.length];
        for (int i = 0; i < templates.length; i++) {
            allowed[i] = atParentMatch(templates[i], parentPlace);
        }
        return allowed;
    }

    /// Whether a template that counts its parent's matches is a candidate at the one the level was
    /// entered for (design 51 M10), which is counted among every match of the parent's level, as
    /// DS3 counts it. A template that counts its own is a candidate at every one.
    ///
    /// @param parentPlace the parent's place, as [Frames#parentPlace] gives it while the level runs
    private static boolean atParentMatch(final CompiledTemplate candidate, final long parentPlace) {
        final int[] parentOnly = candidate.parentOnly();
        if (parentOnly == null) {
            return true;
        }
        for (final int only : parentOnly) {
            if (only == parentPlace) {
                return true;
            }
        }
        return false;
    }

    /// What a level says at its end: every template short of its minimum match count, and then
    /// content no pass could match, reported once for the level — unless a minimum-match error
    /// already explained the same failure. Stroom's own record fixes both halves of this rule:
    /// 005's fully-unmatched line is reported even though nothing matched, and 014's is not,
    /// because its three minMatch errors already said what was wrong. A template the parent's count
    /// kept from being tried, `allowed` false, has no minimum to fall short of. A template short of its
    /// minimum is said to be where the content it was handed begins, `begun`, and the unmatched
    /// content where it begins, `at`, in the input (design 53 W3).
    private void report(final CompiledTemplate[] templates,
                        final int[] counts,
                        final boolean[] allowed,
                        final boolean ignoreErrors,
                        final byte[] data,
                        final int from,
                        final int to,
                        final long begun,
                        final long at) {
        if (!reportMinimums(templates, counts, allowed, begun) && !ignoreErrors && hasContent(data, from, to)) {
            unmatched(preview(data, from, to), at);
        }
    }

    /// Every template short of its minimum match count, said where the content it was handed
    /// begins.
    ///
    /// @return whether any was
    private boolean reportMinimums(final CompiledTemplate[] templates,
                                   final int[] counts,
                                   final boolean[] allowed,
                                   final long begun) {
        boolean minMatchFailed = false;
        for (int i = 0; i < templates.length; i++) {
            final Template template = templates[i].template();
            final int minMatch = template.matchLimits().minMatch();
            if (minMatch > 0 && counts[i] < minMatch && (allowed == null || allowed[i])) {
                minMatchFailed = true;
                messages.add(new Message(Severity.ERROR,
                        "Expression '" + template.name()
                        + "' did not match the required number of times (match count: "
                        + counts[i] + ")"), begun);
            }
        }
        return minMatchFailed;
    }

    /// The level's content no pass could match, said where it begins.
    private void unmatched(final String preview, final long at) {
        messages.add(new Message(Severity.ERROR,
                "Expressions failed to match all of the content. Unmatched: [" + preview + "]"), at);
    }

    /// What a stream level says at its end: as [#report] says it, but of the rest of the input,
    /// not the window. The unmatched content is the input from the window's front to its end,
    /// as a run over the input whole sees it: it is read on past the window, keeping no more of
    /// it than the preview shows, until both something not whitespace has been seen and the
    /// preview's bytes are held, or the input ends (design 54 §1). Nothing reads the input after this.
    private void reportStream(final CompiledTemplate[] templates,
                              final int[] counts,
                              final boolean[] allowed,
                              final boolean ignoreErrors,
                              final InputWindow window,
                              final long begun,
                              final long at) {
        if (reportMinimums(templates, counts, allowed, begun) || ignoreErrors) {
            return;
        }
        // The preview's bytes, and one more to say whether there were more than it shows
        final byte[] head = new byte[PREVIEW + 1];
        int held = 0;
        boolean content = false;
        while (!window.isEmpty() || window.refill()) {
            final int from = window.start();
            final int to = window.filled();
            content = content || hasContent(window.bytes(), from, to);
            final int taken = Math.min(head.length - held, to - from);
            System.arraycopy(window.bytes(), from, head, held, taken);
            held += taken;
            if (content && held == head.length) {
                break;
            }
            window.consume(to - from);
        }
        if (content) {
            unmatched(preview(head, 0, held), at);
        }
    }

    /// The content a match hands its body: a delimiter template's is the field, group 1, and
    /// every other template's is the whole match, group 0 — the group that carries the
    /// delimiter too, which is why a delimiter's group 0 is not it. Which group that is was
    /// decided when the template compiled; the fallback to group 0 is for a match that produced
    /// no such group.
    private static TypedValue content(final CompiledTemplate candidate, final MatchResult match) {
        final int contentGroup = candidate.contentGroup();
        return match.group(contentGroup) != null ? match.group(contentGroup) : match.group(0);
    }

    /// A wanted match, its content empty or not: instrumented, its captures bound, its body run, its output measured.
    private void runBody(final CompiledTemplate candidate,
                         final MatchResult match,
                         final int matchCount,
                         final Output out,
                         final long locateBase,
                         final boolean ignoreErrors,
                         final int depth) {
        final Template template = candidate.template();
        final TypedValue content = content(candidate, match);
        final long frameId = openFrame(depth, content);
        final long inputOffset = locate(locateBase, match.matchStart());
        final int contentOffset = contentOffset(depth, content, inputOffset);
        instrument.onMatch(frameId, parentFrame(depth), template.id(), template.name(), inputOffset,
                match.advance() - match.matchStart(), contentOffset, contentLength(content), matchCount, depth);
        if (traced) {
            if (contentOffset == Instrument.NOT_A_SLICE) {
                instrument.onMatchContent(frameId, contentBytes(content));
            }
            reportGroups(candidate, match, matchCount, frameId, content);
        }
        // Declared before the captures bind, so a template capturing a name it declares — a
        // recursive walk keeping each level's own — binds this execution's, not the outer one's.
        enter(candidate);
        if (traced) {
            body.reportDeclared(candidate, frameId);
        }
        bindCaptures(candidate, match, matchCount, frameId, content);
        final long before = out.sink().position();
        if (instrument == Instrument.NONE) {
            body.body(candidate.body(), match, matchCount, content, out,
                    locateBase, ignoreErrors, depth);
        } else {
            final long outer = currentFrame;
            // Its body's messages are placed by its frame, not by an eater it runs within
            final long outerPlace = messages.about(Instrument.UNLOCATABLE);
            currentFrame = frameId;
            if (traced) {
                body.watchedBody(candidate.body(), match, matchCount, content, out,
                        locateBase, ignoreErrors, depth, frameId);
            } else {
                body.body(candidate.body(), match, matchCount, content, out,
                        locateBase, ignoreErrors, depth);
            }
            currentFrame = outer;
            messages.about(outerPlace);
        }
        exit(candidate);
        instrument.onOutput(frameId, template.id(), matchCount, before, out.sink().position() - before,
                out.sink().unit());
    }

    /// The document template of a stream root (design 50 Q-P8), its body run once, whole, over the
    /// input: its captures bound, as a template's are when it matches, and its body run above the
    /// root level, so that what it dispatches is the root level, at depth 0, in the document's
    /// frame, as a byte root's is. Its declarations are the run's, which [Body#enterSource] made.
    ///
    /// @param document     the document template
    /// @param match        the input as the document's match, its group 0 the stream
    /// @param out          where the body writes
    /// @param ignoreErrors the root's gate
    void document(final CompiledTemplate document,
                  final MatchResult match,
                  final Output out,
                  final boolean ignoreErrors) {
        final TypedValue content = match.group(0);
        bindCaptures(document, match, 1, Instrument.ROOT_FRAME, content);
        body.body(document.body(), match, 1, content, out, 0L, ignoreErrors, ABOVE_THE_ROOT);
    }

    // -----------------------------------------------------------------------------------
    // The frame tree the instrument sees (design 18 §7). All of it is bookkeeping in arrays
    // indexed by depth: nothing allocates per match, and a run nobody watches pays the array
    // writes and no more.
    // -----------------------------------------------------------------------------------

    private void enterLevel(final int depth, final long inputBase) {
        if (depth >= levelLocatable.length) {
            final int size = Math.max(depth + 1, levelLocatable.length * 2);
            levelLocatable = Arrays.copyOf(levelLocatable, size);
            frameAt = Arrays.copyOf(frameAt, size);
            frameContentStart = Arrays.copyOf(frameContentStart, size);
        }
        levelLocatable[depth] = inputBase < Instrument.UNLOCATABLE;
    }

    /// The innermost frame whose body is running, for a watched run's messages; the document otherwise.
    private long currentFrame = Instrument.ROOT_FRAME;

    long currentFrame() {
        return currentFrame;
    }

    private long openFrame(final int depth, final TypedValue content) {
        final long frameId = ++nextFrame;
        frameAt[depth] = frameId;
        frameContentStart[depth] = content instanceof final TypedValue.Bytes bytes
                ? bytes.readOffset()
                : Instrument.NOT_A_SLICE;
        return frameId;
    }

    private long parentFrame(final int depth) {
        return depth == 0
                ? Instrument.ROOT_FRAME
                : frameAt[depth - 1];
    }

    /// Where a frame's content starts in its parent's, or [Instrument#NOT_A_SLICE].
    ///
    /// At depth zero the parent is the document, whose content is the input, and the root's
    /// groups are copies (design 37 §5) that carry no offset of their own: the content is placed
    /// where the match begins, which is where every kind's content begins. Deeper, a level runs
    /// over its parent's content array and its groups are slices of it, so the content's offset
    /// in that array is its offset in the parent's content, and a level dispatched on a group is
    /// placed in the input where the group lies (`Body.childBase`), or not at all where the
    /// group is a copy with nowhere to lie. A level whose bytes came from a variable is no slice
    /// of anything the parent frame holds.
    private int contentOffset(final int depth, final TypedValue content, final long inputOffset) {
        if (!levelLocatable[depth] || !(content instanceof final TypedValue.Bytes bytes)) {
            return Instrument.NOT_A_SLICE;
        }
        if (depth == 0) {
            return inDocument(inputOffset);
        }
        final int parentStart = frameContentStart[depth - 1];
        return parentStart == Instrument.NOT_A_SLICE
                ? Instrument.NOT_A_SLICE
                : bytes.readOffset() - parentStart;
    }

    /// An input offset as an offset into the document frame's content, which is the input.
    private static int inDocument(final long inputOffset) {
        return inputOffset >= Instrument.UNLOCATABLE || inputOffset > Integer.MAX_VALUE
                ? Instrument.NOT_A_SLICE
                : (int) inputOffset;
    }

    private static int contentLength(final TypedValue content) {
        return content instanceof final TypedValue.Bytes bytes
                ? bytes.readLength()
                : content.asUtf8().length;
    }

    private static byte[] contentBytes(final TypedValue content) {
        if (content instanceof final TypedValue.Bytes bytes) {
            return Arrays.copyOfRange(bytes.readArray(), bytes.readOffset(), bytes.readOffset() + bytes.readLength());
        }
        return content.asUtf8();
    }

    /// An attempt at an index into the level's array, reported with its place in the parent's content.
    private void attempted(final int depth,
                           final String templateId,
                           final long timing,
                           final boolean matched,
                           final long inputOffset,
                           final int index) {
        int contentOffset = Instrument.NOT_A_SLICE;
        if (index != Instrument.NOT_A_SLICE && levelLocatable[depth]) {
            if (depth == 0) {
                contentOffset = inDocument(inputOffset);
            } else if (frameContentStart[depth - 1] != Instrument.NOT_A_SLICE) {
                contentOffset = index - frameContentStart[depth - 1];
            }
        }
        attempts.stopTiming(parentFrame(depth), templateId, timing, matched, inputOffset, contentOffset);
    }

    /// True if a region holds anything but whitespace. Blank remainders are not worth a message,
    /// here or where an apply reaches its depth limit.
    ///
    /// @param data the bytes
    /// @param from where the region starts
    /// @param to   where it ends, exclusive
    /// @return whether any byte in it is not whitespace
    static boolean hasContent(final byte[] data, final int from, final int to) {
        for (int i = from; i < to; i++) {
            final byte b = data[i];
            if (b != ' ' && b != '\t' && b != '\n' && b != '\r' && b != '\f' && b != 0x0B) {
                return true;
            }
        }
        return false;
    }

    /// The start of a region, as text fit for a message: newlines escaped, capped at
    /// [#PREVIEW] bytes.
    private String preview(final byte[] data, final int from, final int to) {
        final int length = Math.min(PREVIEW, to - from);
        return encoding.decode(data, from, length).replace("\n", "\\n")
               + (to - from > PREVIEW ? "...TRUNCATED..." : "");
    }

    /// @param source how a group of the data becomes a value: a copy over the window, a slice
    ///               over a value (design 37 §5)
    /// @param value  the value the content is, or null where it is the input's
    private MatchResult match(final CompiledTemplate compiledTemplate,
                              final byte[] data,
                              final int from,
                              final int to,
                              final boolean atCursor,
                              final ByteSource source,
                              final TypedValue value) {
        if (from >= to) {
            return null;
        }
        return switch (compiledTemplate.match()) {
            case final CompiledMatch.Delimiter delimiter ->
                Splitter.split(data, from, to,
                    delimiter.delimiter(), delimiter.escape(),
                    delimiter.containerStart(), delimiter.containerEnd(),
                    effective(compiledTemplate), source, splitCutShort);
            case final CompiledMatch.Regex regex ->
                regexMatch(regex, data, from, to, atCursor, effective(compiledTemplate), source);
            case final CompiledMatch.Pattern pattern ->
                patternMatch(pattern, data, from, to, atCursor, effective(compiledTemplate), source, 0);
            case final CompiledMatch.Parts parts ->
                partsMatch(parts, data, from, to, effective(compiledTemplate), source);
            case final CompiledMatch.All ignored -> new MatchResult(
                    new TypedValue[]{source.slice(from, to, effective(compiledTemplate))}, to - from, 0);
            // The value whole, as it was handed: a number stays a number for its conditions and body
            case final CompiledMatch.Value taken -> taken.takes(value)
                    ? new MatchResult(new TypedValue[]{value}, to - from, 0)
                    : null;
            case final CompiledMatch.Source ignored -> null;
            case final CompiledMatch.Named ignored -> null;
            case final CompiledMatch.Path ignored -> null;
        };
    }

    // Whether the last match() of `template` examined the end of the content it was given without
    // ending there: a regex or pattern whose matcher reported ByteMatcher.hitEnd(), a match sequence's
    // part short of bytes or whose pattern hit the end, or a delimited field whose escape or container
    // token the end cut short. A match that ends at the content's end, as a delimited field without
    // its delimiter and `all` do, the level judges by where it ends, refused or not. Read straight
    // after the match, before anything else runs the template's matcher; only where the content is a
    // window onto longer input does it say the answer is provisional (design 54 §5). Only for content
    // that was not empty: match() returns at once on empty content, running nothing, and this would
    // read the last run's flag; the stream loop never attempts on an empty window. Asked here, of the
    // template, and not recorded by match(): the recording grew match() until regexMatch stopped
    // inlining into it, as regexMatch's own 3d form once did (design 54 B2).
    private boolean ranOut(final CompiledTemplate template) {
        return switch (template.match()) {
            case final CompiledMatch.Delimiter ignored -> splitCutShort[0];
            case final CompiledMatch.Regex regex -> regex.matcher().hitEnd();
            case final CompiledMatch.Pattern pattern -> pattern.regex().matcher().hitEnd();
            case final CompiledMatch.Parts ignored -> partsHitEnd;
            case final CompiledMatch.All ignored -> false;
            case final CompiledMatch.Value ignored -> false;
            case final CompiledMatch.Source ignored -> false;
            case final CompiledMatch.Named ignored -> false;
            case final CompiledMatch.Path ignored -> false;
        };
    }

    private static MatchResult regexMatch(final CompiledMatch.Regex regex,
                                          final byte[] data,
                                          final int from,
                                          final int to,
                                          final boolean atCursor,
                                          final Encoding encoding,
                                          final ByteSource source) {
        // The node owns its matcher (D35) and asks the question the library's published
        // anchor fact licenses: for an input-anchored pattern the anchored and unanchored
        // questions provably agree, so the node asks the one with the bare prologue. The
        // fact's single source is the library's parser — nothing here reads pattern text.
        final ByteMatcher matcher = regex.matcher();
        final Anchoring question = atCursor ? Anchoring.ANCHORED : regex.anchoring();
        if (!matcher.match(data, from, to, question)) {
            return null;
        }
        // Each group as the source makes it: a copy over the window, a slice over a value
        // (design 37 §5, 3c). Not one span with the groups as ranges of it (3d): that read
        // win_sec −6% to −10% and log_sessions −3% against this, six rounds of six — the span
        // logic took this method from 177 to 261 bytes and it stopped inlining where it is
        // called, and a root regex's many groups became slices at sites tuned for
        // whole values. The splitter keeps the span rule, where it won. TestMethodSizes holds this
        // method, and match(), at their sizes.
        final int groupCount = regex.pattern().groupCount() + 1;
        final TypedValue[] groups = new TypedValue[groupCount];
        for (int i = 0; i < groupCount; i++) {
            if (matcher.matchedGroup(i)) {
                groups[i] = source.slice(matcher.start(i), matcher.end(i), encoding);
            }
        }

        // The cursor normally lands at the end of the match. A template can ask for the end of a
        // group instead, which is how a pattern looks further ahead than it consumes.
        int end = matcher.end();
        if (regex.advance() > 0 && regex.advance() < groupCount && matcher.matchedGroup(regex.advance())) {
            end = matcher.end(regex.advance());
        }
        return new MatchResult(groups, end - from, matcher.start() - from);
    }

    /// A pattern tree's match is the regex's (design 38 §5); what it adds is the casts on its
    /// labelled groups, applied once to the groups the match bound. A cast that does not read —
    /// the wrong width, a varint that never ends — leaves the group absent.
    ///
    /// @param positionBase what a `position` cast counts from: zero for a template's own
    ///                     pattern, and the part's offset in a match sequence, so a position is
    ///                     always from the start of the match, whichever part it sits in
    private static MatchResult patternMatch(final CompiledMatch.Pattern pattern,
                                            final byte[] data,
                                            final int from,
                                            final int to,
                                            final boolean atCursor,
                                            final Encoding encoding,
                                            final ByteSource source,
                                            final int positionBase) {
        final MatchResult match = regexMatch(pattern.regex(), data, from, to, atCursor, encoding, source);
        if (match == null || !pattern.anyCast()) {
            return match;
        }
        final ByteMatcher matcher = pattern.regex().matcher();
        final TypedValue[] groups = match.groups();
        final int start = matcher.start();
        for (int i = 1; i < groups.length; i++) {
            final BinaryCast cast = pattern.cast(i);
            if (cast != null && matcher.matchedGroup(i)) {
                groups[i] = BinaryCasts.apply(cast, groups[i], positionBase + matcher.start(i) - start);
            }
        }
        return match;
    }

    /// A match sequence (design 38 §3b), run part by part from the cursor: a pattern matches
    /// anchored where the last part ended and contributes its groups; a take consumes a length
    /// of bytes as one group; a seek moves the cursor; a read binds a value by its cast's width
    /// (design 39). A length is a number, a group already
    /// bound read as an integer, or a variable. Fewer bytes than a take or a seek asks for fails
    /// the match, which is what a truncated record should do. Nothing backtracks across parts.
    private MatchResult partsMatch(final CompiledMatch.Parts parts,
                                   final byte[] data,
                                   final int from,
                                   final int to,
                                   final Encoding encoding,
                                   final ByteSource source) {
        partsHitEnd = false;
        final TypedValue[] groups = new TypedValue[parts.groupCount() + 1];
        int cursor = from;
        for (final CompiledMatch.CompiledPart part : parts.parts()) {
            // The verbs are behind calls, and every arm yields the cursor after it, -1 or
            // BinaryCasts.TRUNCATED: the
            // loop is a dispatcher with one failure test, kept under the JIT's hot-method size
            // so it inlines into the match (design 38 §8's census of this path), and each verb
            // is a small method that inlines into it where it is hot. TestMethodSizes holds it
            // under.
            cursor = switch (part) {
                case final CompiledMatch.CompiledPart.Pattern pattern ->
                    patternPart(pattern, data, cursor, from, to, groups, encoding, source);
                case final CompiledMatch.CompiledPart.Take take -> take(take, groups, cursor, to, encoding, source);
                case final CompiledMatch.CompiledPart.Seek seek -> seek(seek, groups, cursor, from, to);
                // A literal at the cursor: the bytes compared where they lie (design 41 §6).
                case final CompiledMatch.CompiledPart.Literal literal ->
                    literal(literal, data, cursor, to, groups, encoding, source);
                // A value at the cursor, by the cast's own width, with no pattern run (design
                // 39, D56): the bytes are read where they lie.
                case final CompiledMatch.CompiledPart.Read read ->
                    BinaryCasts.read(read.cast(), data, cursor, from, to, groups, read.group());
            };
            if (cursor < 0) {
                // A part short of bytes is a miss the content's end decided
                if (cursor == BinaryCasts.TRUNCATED) {
                    partsHitEnd = true;
                }
                return null;
            }
        }
        groups[0] = source.slice(from, cursor, encoding);
        return new MatchResult(groups, cursor - from, 0);
    }

    /// The cursor after a pattern part, its groups copied into the sequence's after its offset, or -1.
    /// Whether its matcher hit the end is the sequence's, matched or not: a pattern part that ran
    /// to the end may have run further.
    private int patternPart(final CompiledMatch.CompiledPart.Pattern pattern,
                            final byte[] data,
                            final int cursor,
                            final int from,
                            final int to,
                            final TypedValue[] groups,
                            final Encoding encoding,
                            final ByteSource source) {
        final MatchResult one = patternMatch(pattern.pattern(), data, cursor, to, true, encoding, source,
                cursor - from);
        if (pattern.pattern().regex().matcher().hitEnd()) {
            partsHitEnd = true;
        }
        if (one == null) {
            return -1;
        }
        final TypedValue[] own = one.groups();
        System.arraycopy(own, 1, groups, pattern.groupOffset() + 1, own.length - 1);
        return cursor + one.advance();
    }

    /// The cursor after a literal that is there, its bytes as the label's group if it has one;
    /// [BinaryCasts#TRUNCATED] when the content ends before it does, or -1.
    private static int literal(final CompiledMatch.CompiledPart.Literal literal,
                               final byte[] data,
                               final int cursor,
                               final int to,
                               final TypedValue[] groups,
                               final Encoding encoding,
                               final ByteSource source) {
        final byte[] bytes = literal.bytes();
        // What bytes there are decide a miss; only a literal they all agree with is cut short
        final int seen = Math.min(bytes.length, to - cursor);
        for (int i = 0; i < seen; i++) {
            if (data[cursor + i] != bytes[i]) {
                return -1;
            }
        }
        if (seen < bytes.length) {
            return BinaryCasts.TRUNCATED;
        }
        if (literal.group() != 0) {
            groups[literal.group()] = source.slice(cursor, cursor + bytes.length, encoding);
        }
        return cursor + bytes.length;
    }

    /// The cursor after a take, its bytes as the part's group; [BinaryCasts#TRUNCATED] when they
    /// do not reach, or -1 when its length is absent.
    private int take(final CompiledMatch.CompiledPart.Take take,
                     final TypedValue[] groups,
                     final int cursor,
                     final int to,
                     final Encoding encoding,
                     final ByteSource source) {
        final int length = length(take.length(), groups);
        if (length < 0) {
            return -1;
        }
        if (cursor + length > to) {
            return BinaryCasts.TRUNCATED;
        }
        groups[take.group()] = source.slice(cursor, cursor + length, encoding);
        return cursor + length;
    }

    /// The cursor after a seek; [BinaryCasts#TRUNCATED] when its target lies past the content's
    /// end, or -1 when it cannot be made at all.
    private int seek(final CompiledMatch.CompiledPart.Seek seek,
                     final TypedValue[] groups,
                     final int cursor,
                     final int from,
                     final int to) {
        final int length = length(seek.length(), groups);
        final int target = seek.absolute() ? from + length : cursor + length;
        if (length < 0 || target < cursor) {
            return -1;
        }
        return target > to ? BinaryCasts.TRUNCATED : target;
    }

    /// A length at run time, or -1 when what it names is absent or not a number. A literal is
    /// its number and a cast group is already an integer, so neither boxes; only a variable
    /// takes the general reading.
    private int length(final CompiledMatch.CompiledLength length, final TypedValue[] groups) {
        final long count;
        switch (length) {
            case final CompiledMatch.CompiledLength.Literal literal -> count = literal.count();
            case final CompiledMatch.CompiledLength.Group group -> {
                if (!(groups[group.group()] instanceof final TypedValue.Integer integer)) {
                    return -1;
                }
                // A length that counts its own header has it taken away; below none, it fails
                count = integer.value() - group.minus();
            }
            case final CompiledMatch.CompiledLength.Var var -> {
                final TypedValue value = vars.get(var.name());
                final Long read = value == null ? null : value.asInteger();
                if (read == null) {
                    return -1;
                }
                count = read - var.minus();
            }
        }
        return count < 0 || count > Integer.MAX_VALUE ? -1 : (int) count;
    }

    private void bindCaptures(final CompiledTemplate compiledTemplate,
                              final MatchResult match,
                              final int matchCount,
                              final long frameId,
                              final TypedValue content) {
        // This method is kept whole, and so above the JIT's hot-method size, on purpose: inlined
        // into the level's match loop it crowds the regex match itself out of that compilation
        // ("already compiled into a big method"), which read regex_lines 20% down when the
        // key-value pair was moved out of line to let it inline (2026-09-15). TestMethodSizes
        // holds it there.
        for (final CompiledCapture capture : compiledTemplate.captures()) {
            if (capture.source() instanceof final CompiledCapture.Source.KeyValue keyValue) {
                // The pair goes into the map the capture names (design 35 §5): the key read out
                // of the data is a key, not a variable, and a later pair with the same key
                // replaces the earlier — a map has keys, not positions. The key is the bytes
                // the match holds, as a value; nothing decodes it to text on the way.
                final TypedValue key = CompiledRefs.resolveValue(keyValue.key(), match, matchCount, vars);
                if (key != null) {
                    final TypedValue value = CompiledRefs.resolveValue(keyValue.value(), match, matchCount, vars);
                    if (value != null) {
                        vars.put(capture.name(), key, cast(value, capture.as()));
                    }
                }
                continue;
            }
            // A capture is a slice of the input, stored as the match tagged it: nothing is
            // transcoded until a consumer asks for text (design 25).
            final TypedValue read = switch (capture.source()) {
                case final CompiledCapture.Source.Group group -> match.group(group.group());
                case final CompiledCapture.Source.Select select -> {
                    if (capture.target() == Declaration.Type.BYTES) {
                        // Bytes are taken as they are, a stream never read (design 50 S3) and
                        // held bytes never copied (design 51 M5); anything else is made bytes below
                        yield CompiledRefs.resolveValue(select.ref(), match, matchCount, vars);
                    }
                    final byte[] bytes = CompiledRefs.resolve(select.ref(), match, matchCount, vars);
                    yield bytes == null ? null : TypedValue.utf8(bytes);
                }
                case final CompiledCapture.Source.KeyValue ignored ->
                        throw new IllegalStateException("key-value bound above");
            };
            // Bytes are made before a trace sees them, so the trace shows what is held, not text a
            // stream never reads (S3); a cast into bytes is refused when the configuration compiles
            final TypedValue value = capture.target() == Declaration.Type.BYTES
                    ? bytes(read)
                    : cast(read, capture.as());
            if (value != null && traced) {
                // Placed when the group and the content are ranges of one array - a slice's
                // array is the level's, a copy's is its own - and the group lies within the
                // content (a delimiter's group 0 holds the delimiter its field does not).
                final int at = read instanceof final TypedValue.Bytes bytes
                        && content instanceof final TypedValue.Bytes range
                        && bytes.readArray() == range.readArray()
                        && bytes.readOffset() >= range.readOffset()
                        && bytes.readOffset() + bytes.readLength() <= range.readOffset() + range.readLength()
                        ? bytes.readOffset() - range.readOffset()
                        : Instrument.NOT_A_SLICE;
                // Bytes are shown by what they are, held or a window, never decoded whole for a
                // trace (design 51 M5): held, as a window onto the array they are in
                instrument.onCapture(frameId, compiledTemplate.template().id(), capture.name().name(),
                        capture.target() == Declaration.Type.BYTES ? window(value) : value,
                        matchCount, at, at == Instrument.NOT_A_SLICE
                                ? 0
                                : ((TypedValue.Bytes) read).readLength());
            }
            // A capture is a value source (design 35 §4): it assigns the scalar it names, or puts
            // at this match's position in the list it names. An unmatched capture — or a cast
            // that failed — is absence, assigned or appended the same way (design 25 §9, 35 §8),
            // so a name never keeps what the previous record left and positions stay aligned.
            if (capture.target() == Declaration.Type.LIST) {
                // Match numbers are 1-based positions; the list is indexed from 0 (design 35 §5).
                vars.setAt(capture.name(), matchCount - 1, value);
            } else {
                vars.set(capture.name(), value);
            }
        }
    }


    /// What a capture into bytes holds (design 51 M5): a stream or held bytes, as they are, the
    /// array a match made never copied (D37); anything else as its UTF-8 bytes. Absence stays
    /// absence.
    private static TypedValue bytes(final TypedValue value) {
        if (value == null || value instanceof TypedValue.Stream || value instanceof TypedValue.Bytes) {
            return value;
        }
        return TypedValue.utf8(value.asUtf8());
    }

    /// Bytes as a trace is shown them: a stream as it is, held bytes as a window onto their array,
    /// copying nothing, in the encoding they are text in.
    private static TypedValue window(final TypedValue value) {
        if (value instanceof final TypedValue.Bytes held) {
            return TypedValue.Stream.of(held.readArray(), held.readOffset(), held.readOffset() + held.readLength())
                    .in(held.encoding());
        }
        return value;
    }

    /// A watched match's groups, each placed in the frame's content the way a capture is.
    private void reportGroups(final CompiledTemplate candidate,
                              final MatchResult match,
                              final int matchCount,
                              final long frameId,
                              final TypedValue content) {
        final TypedValue[] groups = match.groups();
        final String[] known = candidate.match().groupNames();
        final String[] names = new String[groups.length];
        final int[] offsets = new int[groups.length];
        final int[] lengths = new int[groups.length];
        for (int i = 0; i < groups.length; i++) {
            names[i] = i < known.length
                    ? known[i]
                    : null;
            offsets[i] = placeIn(groups[i], content);
            lengths[i] = offsets[i] == Instrument.NOT_A_SLICE
                    ? 0
                    : ((TypedValue.Bytes) groups[i]).readLength();
        }
        instrument.onGroups(frameId, candidate.template().id(), matchCount, names, offsets, lengths);
    }

    /// Where a value lies in a content, or [Instrument#NOT_A_SLICE]: placed when the two are
    /// ranges of one array — a slice's array is the level's, a copy's is its own — and the value
    /// lies within the content.
    private static int placeIn(final TypedValue value, final TypedValue content) {
        return value instanceof final TypedValue.Bytes bytes
               && content instanceof final TypedValue.Bytes range
               && bytes.readArray() == range.readArray()
               && bytes.readOffset() >= range.readOffset()
               && bytes.readOffset() + bytes.readLength() <= range.readOffset() + range.readLength()
                ? bytes.readOffset() - range.readOffset()
                : Instrument.NOT_A_SLICE;
    }

    /// The capture's declared kind, applied once at bind (design 25 §9.1, D50): the casting
    /// table's reading, absent when it has none; `string` keeps the bytes and fills their
    /// UTF-8 form now, so no consumer decodes later.
    private static TypedValue cast(final TypedValue value, final Cast as) {
        if (value == null || as == null) {
            return value;
        }
        final TypedValue cast = Comparisons.cast(value, as);
        if (as == Cast.STRING && cast instanceof final TypedValue.Bytes bytes) {
            bytes.asUtf8();
        }
        return cast;
    }

    /// The encoding a template's captured bytes are in: its own declared override (E3), else
    /// whatever the run settled on — declaration or byte-order mark.
    private Encoding effective(final CompiledTemplate candidate) {
        return Encoding.resolve(candidate.encoding(), encoding);
    }

    /// An absolute input offset, unless the base says the content cannot be located.
    static long locate(final long base, final long offset) {
        return base >= Instrument.UNLOCATABLE ? Instrument.UNLOCATABLE : base + offset;
    }

    /// What a lax pass leaves for its level (see [#laxMatch]), and what it keeps of each template
    /// between and within its rounds of searches; one per level, reused by every pass.
    private static final class LaxPass {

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

        private LaxPass(final TookNothing nothing) {
            final int templates = nothing.templates.length;
            this.searches = new boolean[templates];
            this.searchedTo = new int[templates];
            this.reachedEnd = new boolean[templates];
            this.foundNothingAt = new int[templates];
            // As a pass leaves it, and a pass clears it only after a search has noted in it
            Arrays.fill(foundNothingAt, NOT_SEARCHED);
            this.foundNothingPlace = new long[templates];
            this.nothing = nothing;
        }
    }

    /// A level run's matches that took nothing where they were asked, in a dispatch that takes content.
    /// Such a match is no match: taken, it could not move the level, so the next template is tried
    /// there, as DS3 tries it. The author is warned once per template in the run, and only of a pass
    /// that stands: one the window's end decided is asked again, and may go otherwise.
    private static final class TookNothing {

        private final CompiledTemplate[] templates;

        /// Each template's place in the input where the pass found it took nothing, or
        /// `NOT_NOTED`; made on first use, as most runs never need it.
        private long[] noted;

        /// The templates already warned of in the run; made on first use.
        private boolean[] warned;

        private boolean pending;

        private TookNothing(final CompiledTemplate[] templates) {
            this.templates = templates;
        }

        /// Note that the template at `index` took nothing in this pass, at `at` in the input.
        private void note(final int index, final long at) {
            if (warned != null && warned[index]) {
                return;
            }
            if (noted == null) {
                noted = new long[templates.length];
                warned = new boolean[templates.length];
                Arrays.fill(noted, NOT_NOTED);
            }
            if (noted[index] == NOT_NOTED) {
                noted[index] = at;
                pending = true;
            }
        }

        /// Forget the pass's notes: it is to be asked again.
        private void drop() {
            if (pending) {
                Arrays.fill(noted, NOT_NOTED);
                pending = false;
            }
        }

        /// Warn of each template the pass that stands noted, not already warned of.
        private void say(final MessageLog messages) {
            if (!pending) {
                return;
            }
            for (int i = 0; i < templates.length; i++) {
                if (noted[i] != NOT_NOTED) {
                    warned[i] = true;
                    messages.add(new Message(Severity.WARNING, "Template '" + templates[i].template().name()
                            + "' matched but took nothing, which is no match: the next template is tried there."),
                            noted[i]);
                    noted[i] = NOT_NOTED;
                }
            }
            pending = false;
        }
    }
}
