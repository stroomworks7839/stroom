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

import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.graph.CompiledConditions;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.RecordLevel;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.ByteSource;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.api.Records;
import stroom.shapeshifter.regex.MatchLimitException;

import java.util.Arrays;

/// Dispatching one level — the templates of a mode — against one region of content, or the
/// root level against the input window.
///
/// The ordered modes are iterated ordered choice, DS3's own model (D34): each pass, the
/// first template that matches wins one match, and the choice re-opens from the first. Strict
/// and lexer modes ask the anchored question (D36); the lexer takes the longest. A classify
/// level runs every matching template once and consumes nothing; an `any` level searches
/// a working copy and excises what it matches. What a template matches, and whether the content's
/// end decided it, is the run's [Matching]'s. A lax level is handed to the run's [LaxLevel], and a
/// level of records to its [RecordOffer]. Skipping is reported, never silent, by the run's
/// [LevelReport], and the frame tree a watched run sees is kept by its [FrameTrace]. Every mode
/// hands its winners to the run's [Winner]: what a counted match does — restarts its captures'
/// lists on a first match (E19), reports a skipped prefix, sets the engine's counters — is one
/// method the consuming modes share, and what a wanted match with content does — binds
/// captures, runs its body through the body interpreter, measures the output — is one method
/// every mode shares, the classify mode included.
final class Level {

    /// The type of every template's `conditions`, loaded with the level: the loops read the accessor on
    /// every attempt, and the JIT inlines an accessor only where its type is loaded, which in a
    /// project with no `conditions` nothing else would load (design 51 step 4a, its `PrintInlining`).
    private static final Class<CompiledConditions> CONDITIONS_LOADED = CompiledConditions.class;

    /// What `conditions` that read no group are decided against, before anything is matched: no groups.
    static final MatchResult NOTHING_MATCHED = MatchResult.nothing(1);

    /// The depth a stream root's document body runs at: above the root level, so that the levels
    /// it dispatches start at depth 0, as a byte root's do.
    private static final int ABOVE_THE_ROOT = -1;

    // Told of each attempt: the instrument, or none where it asks not to be (design 56 L5), so that
    // a run watched only for where its matches lie makes the calls an unwatched run makes
    private final Instrument attempts;
    private final MessageLog messages;
    private final VarRegistry vars;
    /// The frame tree the instrument sees (design 18 §7), and where each frame lies: built over this
    /// level's own instrument, since an attempt's timing starts here and stops there.
    private final FrameTrace trace;
    /// What the level says of what it could not match, skipped or was short of.
    private final LevelReport report;
    /// The body interpreter a winning match's body is handed to, told once by the run
    /// ([#runsWith]), which builds the two and closes the cycle between them.
    private Body body;
    /// What a winning match does, which every strategy hands its winners to; told with the body.
    private Winner winner;
    /// The lax strategy, which a lax level is handed to; told with the body.
    private LaxLevel lax;
    /// The records' strategy, which a level of records is handed to; told with the body.
    private RecordOffer records;

    /// What a template matches, and whether the end of its content decided it.
    private final Matching matching;

    /// A run's level, to be told its body and strategies ([#runsWith]) before the run starts.
    ///
    /// @param instrument the run's instrument, [Instrument#NONE] for an unwatched run
    /// @param messages   the run's messages
    /// @param vars       the run's variables
    /// @param matching   the run's matching
    /// @param trace      the run's frame tree, built over the same instrument
    /// @param report     what the run's levels say
    Level(final Instrument instrument,
          final MessageLog messages,
          final VarRegistry vars,
          final Matching matching,
          final FrameTrace trace,
          final LevelReport report) {
        this.attempts = instrument.reportsAttempts()
                ? instrument
                : Instrument.NONE;
        this.messages = messages;
        this.vars = vars;
        this.matching = matching;
        this.trace = trace;
        this.report = report;
    }

    /// Tell the level the body interpreter its conditions and the document run with, what it hands
    /// its winners to, and the strategies it hands a lax level and a level of records to: the run's,
    /// built after the level, each handed it in turn. Told once, before the run starts.
    ///
    /// @param body    the run's body interpreter
    /// @param winner  what the run's winning matches do
    /// @param lax     the run's lax strategy
    /// @param records the run's records' strategy
    void runsWith(final Body body, final Winner winner, final LaxLevel lax, final RecordOffer records) {
        if (this.body != null) {
            throw new IllegalStateException("The level already runs its bodies with another body");
        }
        this.body = body;
        this.winner = winner;
        this.lax = lax;
        this.records = records;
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
                  final ByteSource source,
                  final TypedValue value) {
        final long outer = vars.frames().enterLevel();
        // The parent's match, which the level's matches count over, put back as it leaves: what
        // the parent's body reads after it, conditions of a later dispatch among them, is the
        // parent's count, not this level's last
        final long parentMatch = vars.frames().savedMatch();
        try {
            dispatchLevel(templates, data, from, to, out, inputBase, ignoreErrors, depth, dispatch, source, value);
        } catch (final MatchLimitException e) {
            throw outOfSteps(templates[0].template().mode(), e);
        } finally {
            vars.frames().leaveLevel(outer);
            vars.frames().restoreMatch(parentMatch);
        }
    }

    /// [#dispatch] within the place its level keeps (design 51 M10).
    ///
    /// Its strict and lexer winner loop is written out a second time in [#streamLevel], over the
    /// window; a change to one is a change to both. Folding them cost 4 to 5% on the regex_lines and
    /// ausearch rows (design 27, phase 3 gate), as [#stream] says.
    private void dispatchLevel(final CompiledTemplate[] templates,
                               final byte[] data,
                               final int from,
                               final int to,
                               final Output out,
                               final long inputBase,
                               final boolean ignoreErrors,
                               final int depth,
                               final Dispatch dispatch,
                               final ByteSource source,
                               final TypedValue value) {
        trace.enterLevel(depth, inputBase);
        if (dispatch == Dispatch.CLASSIFY) {
            classify(templates, data, from, to, out, inputBase, ignoreErrors, depth, source, value);
            return;
        }
        if (dispatch == Dispatch.ANY) {
            anyLevel(templates, data, from, to, out, inputBase, ignoreErrors, depth, value);
            return;
        }
        if (dispatch == Dispatch.LAX) {
            lax.dispatch(templates, data, from, to, out, inputBase, ignoreErrors, depth, source, value);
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
                MatchResult attempt = matching.match(candidate, data, cursor, to, true, source, whole);
                if (attempt != null && attempt.advance() == 0) {
                    nothing.note(i, locate(inputBase, cursor - from));
                    attempt = null;
                }
                if (attempt != null && conditions != null && !conditions.early()
                    && !holds(conditions, attempt, counts[i] + 1, parentMatch, out, depth)) {
                    // A match its conditions refuses is no match (design 51 §6.3)
                    attempt = null;
                }
                trace.attempted(depth, candidate.template().id(), timing, attempt != null,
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
                report.skipped(template, match, data, cursor, locate(inputBase, cursor - from), ignoreErrors);
                this.winner.processEater(candidate, match, out, locate(inputBase, cursor - from), ignoreErrors, depth);
                cursor += match.advance();
                continue;
            }

            counts[winner]++;
            this.winner.processMatch(candidate, match, counts[winner], data, cursor,
                    locate(inputBase, cursor - from), out, ignoreErrors, depth, true);
            cursor += match.advance();
            // The choice re-opens from the first template.
        }

        report.levelEnded(templates, counts, allowed, ignoreErrors, data, cursor, to, locate(inputBase, 0),
                locate(inputBase, cursor - from));
    }

    /// The root level over a stream, through the [InputWindow] (E13, design 23). The buffer
    /// decides nothing (design 54): a pass any attempt of which read to the window's end, or
    /// whose match takes the window to its end, may go otherwise given more input, so with
    /// input unread it is judged again after a refill. A window that cannot grow then holds a
    /// record larger than itself: FATAL, whatever `ignore-errors` says, and the run ends.
    ///
    /// Match counts live for the whole stream, as DS3's do — a minimum-match requirement is
    /// judged once at the end, not once per read.
    ///
    /// The winner loop below is [#dispatch]'s, written out a second time. Folding the
    /// two into one shared method cost 4 to 5% on the regex_lines and ausearch rows (design 27,
    /// phase 3 gate), so the duplication is the gate's decision, not an oversight.
    ///
    /// @param window the input window, opened and its byte-order mark already applied by the run;
    ///               it says whether its offsets are the input's ([InputWindow#place()])
    /// @param depth  the level's depth: the root's 0, a stream's handed on deeper (design 50 0c)
    void stream(final CompiledTemplate[] templates,
                final InputWindow window,
                final Output out,
                final boolean ignoreErrors,
                final Dispatch dispatch,
                final int depth) {
        final long outer = vars.frames().enterLevel();
        // The parent's match, which the level's matches count over, put back as it leaves: what
        // the parent's body reads after it, conditions of a later dispatch among them, is the
        // parent's count, not this level's last
        final long parentMatch = vars.frames().savedMatch();
        try {
            streamLevel(templates, window, out, ignoreErrors, dispatch, depth);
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
                             final int depth) {
        if (dispatch == Dispatch.LAX) {
            lax.stream(templates, window, out, ignoreErrors, depth);
            return;
        }

        final int[] counts = new int[templates.length];
        final boolean[] allowed = candidates(templates);
        final long parentMatch = vars.frames().savedMatch();
        final long begun = window.place();
        trace.enterLevel(depth, begun);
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
                MatchResult attempt = matching.match(candidate, window.bytes(), start, filled, true,
                        window.source(), null);
                // A match taking the window to its end is judged as one its end decided, whatever its
                // engine reports, and whether or not its conditions refuse it: a match to the end of
                // a full buffer is a record that does not fit it, as DS3 has it
                final boolean reachedEnd = attempt != null && start + attempt.advance() == filled;
                final boolean attemptRanOut = reachedEnd || matching.ranOut(candidate);
                if (attempt != null && attempt.advance() == 0) {
                    nothing.note(i, window.place());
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
                trace.attempted(depth, candidate.template().id(), timing, attempt != null, window.place(), start);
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
            if (ranOut >= 0 && refilled(templates[ranOut], window)) {
                // What the pass found to take nothing is said, if at all, when it is asked again
                nothing.drop();
                continue;
            }
            nothing.say(messages);

            if (match == null) {
                // Nothing matches the window's front, and more input would change nothing
                break;
            }

            final CompiledTemplate candidate = templates[winner];
            final Template template = candidate.template();

            if (candidate.consume()) {
                report.skipped(template, match, window.bytes(), start, window.place(), ignoreErrors);
                this.winner.processEater(candidate, match, out, window.place(), ignoreErrors, depth);
                window.consume(match.advance());
                continue;
            }

            counts[winner]++;
            this.winner.processMatch(candidate, match, counts[winner], window.bytes(), start, window.place(), out,
                    ignoreErrors, depth, true);
            window.consume(match.advance());
        }

        report.streamEnded(templates, counts, allowed, ignoreErrors, window, begun, window.place());
    }

    /// A pass the window's end decided: refilled, to be judged again against more, where the window can
    /// grow (design 54 §5.2); else the window is full, with nothing to compact away, or holds the input's
    /// end, and the pass stands. The probe byte settles which, since the window can fill exactly to its
    /// capacity without seeing the end, and costs nothing once the end is seen. Where input remains the
    /// record is larger than the window: FATAL, whatever ignore-errors says, since the next window would
    /// begin inside the record; ignore-errors is for skipping past something, not for having nowhere to go
    /// (design 23 §5.1, design 54 Q5).
    ///
    /// @param decided the template the end decided, which the FATAL names
    /// @param window  the level's window
    /// @return true where the window was refilled and the pass is to be asked again
    boolean refilled(final CompiledTemplate decided, final InputWindow window) {
        if (window.canGrow()) {
            window.refill();
            return true;
        }
        if (window.probeExhausted()) {
            return false;
        }
        messages.add(new Message(Severity.FATAL,
                "Template '" + decided.template().name() + "' needs more than the "
                + "buffer holds to decide its match, with " + (window.placed()
                        ? "input"
                        : "the stream handed to it") + " still unread: the record is "
                + "larger than source buffer-size (currently " + window.capacity()
                + "). Increase buffer-size."), window.place());
        throw new AbortRun();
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
        trace.unlocated(depth);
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
                MatchResult match = matching.match(candidate, work, 0, length, false, source, whole);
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
                trace.attempted(depth, candidate.template().id(), timing, match != null, locate(base, 0),
                        Instrument.NOT_A_SLICE);
                if (match == null) {
                    continue;
                }

                final int start = match.matchStart();
                final int end = match.advance();

                if (candidate.consume()) {
                    winner.processEater(candidate, match, out, base, ignoreErrors, depth);
                } else {
                    counts[i]++;
                    winner.processMatch(candidate, match, counts[i], work, 0, base, out,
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

        report.levelEnded(templates, counts, allowed, ignoreErrors, work, 0, length, base, base);
    }

    /// A classify level: one pass, every matching template runs, and the cursor never moves (D36).
    ///
    /// Each template searches the whole region — classification asks "is this in there",
    /// not "is this here" — and a match runs as the template's first, at most once: its limits
    /// apply as a mode of records applies them (design 53 W8), so `max-match` 0 or an
    /// `only-match` without 1 runs no body, and a `min-match` it falls short of is reported. A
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
            MatchResult match = matching.match(candidate, data, from, to, false, source, value);
            if (match != null && conditions != null && !conditions.early()
                && !holds(conditions, match, 1, parentMatch, out, depth)) {
                match = null;
            }
            trace.attempted(depth, template.id(), timing, match != null, locate(inputBase, 0), from);
            if (match == null) {
                continue;
            }
            // An eater runs uncounted; any other match is the template's first, and its only
            // one here, which its only-match may keep its body from (design 53 W8)
            if (candidate.consume()) {
                winner.processEater(candidate, match, out, inputBase, ignoreErrors, depth);
            } else {
                counts[i]++;
                winner.processMatch(candidate, match, counts[i], data, from, inputBase, out, ignoreErrors, depth,
                        false);
            }
        }
        // Nothing is taken, so nothing is left unmatched: only the minimums are judged
        report.levelEnded(templates, counts, allowed, ignoreErrors, data, to, to, locate(inputBase, 0),
                Instrument.UNLOCATABLE);
    }

    /// A level of records (design 50 §15): one reading for the dispatch, a format's over what was
    /// selected or the values it was handed, and each record offered to the mode's paths at the route
    /// that reached it (design 51 step 4b2) by the mode's strategy (S5). Strict and lax give a record
    /// to the first of those templates in order whose
    /// conditions, evaluated for that record, hold, and which is short of its `max-match`; a
    /// strict level then says how many records none took, as it says unmatched bytes. `classify`
    /// gives it to every such template (Q-P7). A template's groups are its own indexes into the
    /// union the reading fills, so its body sees what it would were it alone. The reading stops,
    /// saying nothing of what it left unread, once every template that reads records is at its
    /// `max-match`.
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
               final String mode) {
        final long outer = vars.frames().enterLevel();
        // The parent's match, which the level's matches count over, put back as it leaves: what
        // the parent's body reads after it, conditions of a later dispatch among them, is the
        // parent's count, not this level's last
        final long parentMatch = vars.frames().savedMatch();
        try {
            this.records.offer(templates, level, records, data, from, out, inputBase, ignoreErrors, depth, dispatch,
                    mode);
        } catch (final MatchLimitException e) {
            throw outOfSteps(mode, e);
        } finally {
            vars.frames().leaveLevel(outer);
            vars.frames().restoreMatch(parentMatch);
        }
    }

    /// Whether a template's `conditions` hold for what it matched (design 51 §6.3): its `let` run, its
    /// names its own and unset again once it is decided, and its test read with the parent's count in
    /// scope. The match frame is put back as it was, so a body after it reads
    /// the count the last winner left.
    ///
    /// @param conditions  the template's conditions
    /// @param match       what the template matched, or [#NOTHING_MATCHED] for conditions decided first
    /// @param matchCount  the count the match would have, were it taken
    /// @param parentMatch the parent's match frame, as [Frames#savedMatch] gave it at the level's start
    /// @param out         where the `let` would write, which it does not
    /// @param depth       the level's depth
    /// @return whether they hold
    boolean holds(final CompiledConditions conditions,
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

    /// The templates that are candidates at the parent's place a template's limits name (design 51
    /// M10, which [Frames] keeps level by level), decided once on the way in — not per pass. The
    /// distinction is load-bearing: once matching starts, each winner overwrites the parent's
    /// counter with its own count, so the place re-read mid-level would be a sibling's.
    ///
    /// Returns **null when every template may be tried**, which is the shape a level takes
    /// when nothing in it counts its parent's matches — most levels in most configurations — and
    /// which then costs neither the array nor the walk (design 29 §3.1).
    ///
    /// @param templates the level's templates
    /// @return which of them may be tried, or null for all
    boolean[] candidates(final CompiledTemplate[] templates) {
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
    /// @param candidate   the template
    /// @param parentPlace the parent's place, as [Frames#parentPlace] gives it while the level runs
    /// @return whether it may be tried in the level
    static boolean atParentMatch(final CompiledTemplate candidate, final long parentPlace) {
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
        winner.bindCaptures(document, match, 1, Instrument.ROOT_FRAME, content);
        body.body(document.body(), match, 1, content, out, 0L, ignoreErrors, ABOVE_THE_ROOT);
    }

    /// An absolute input offset, unless the base says the content cannot be located.
    ///
    /// @param base   where the content starts in the input, or [Instrument#UNLOCATABLE]
    /// @param offset an offset in the content
    /// @return the offset in the input, or [Instrument#UNLOCATABLE]
    static long locate(final long base, final long offset) {
        return base >= Instrument.UNLOCATABLE ? Instrument.UNLOCATABLE : base + offset;
    }

}
