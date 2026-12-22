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

import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.RecordLevel;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.api.Records;
import stroom.shapeshifter.format.api.Verbatim;

/// A level of records (design 51 step 4b2): each record a reader gives offered to the templates at
/// its pick, by the mode's strategy, and what no template took copied through or counted. Its
/// strategy alone: its [Level] hands it every level of records, and what a winner does is the
/// run's [Winner]'s (design 55 S11). One a run, built by [Run].
final class RecordOffer {

    private final Level level;
    private final Winner winner;
    private final Body body;
    // Told of each attempt: the instrument, or none where it asks not to be (design 56 L5)
    private final Instrument attempts;
    private final MessageLog messages;
    private final VarRegistry vars;
    private final FrameTrace trace;
    private final LevelReport report;

    /// The records' strategy of a run.
    ///
    /// @param winner     what the run's winning matches do
    /// @param level      the run's level, which decides a record's conditions
    /// @param body       the run's body interpreter, which copies through and runs an eater's body
    /// @param instrument the run's instrument, the level's own
    /// @param messages   the run's messages
    /// @param vars       the run's variables
    /// @param trace      the run's frame tree
    /// @param report     what the run's levels say
    RecordOffer(final Winner winner,
                final Level level,
                final Body body,
                final Instrument instrument,
                final MessageLog messages,
                final VarRegistry vars,
                final FrameTrace trace,
                final LevelReport report) {
        this.winner = winner;
        this.level = level;
        this.body = body;
        this.attempts = instrument.reportsAttempts()
                ? instrument
                : Instrument.NONE;
        this.messages = messages;
        this.vars = vars;
        this.trace = trace;
        this.report = report;
    }

    /// [Level#offer] within the place its level keeps (design 51 M10); its arguments are
    /// [Level#offer]'s.
    ///
    /// @param templates    the mode's templates, in the apply's candidate order
    /// @param level        the mode as the apply enters it
    /// @param records      the reading, which the caller closes
    /// @param data         the bytes the reading is over, or null for a stream or values
    /// @param from         where in `data` the reading starts
    /// @param out          where the bodies write
    /// @param inputBase    where the reading starts in the input, or [Instrument#UNLOCATABLE]
    /// @param ignoreErrors the level's gate
    /// @param depth        the level's depth
    /// @param dispatch     the mode's strategy: strict, lax or classify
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
        trace.enterLevel(depth, inputBase);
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
        // template's reading stopped at its max-match before the read moved to the dispatch
        boolean limited = false;
        int open = 0;
        // One that counts its parent's matches and is not at this one is no candidate for any record
        final long parentPlace = vars.frames().parentPlace();
        for (int i = 0; i < templates.length; i++) {
            if (indexes[i] != null && Level.atParentMatch(templates[i], parentPlace)) {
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
                    : Level.locate(inputBase, start);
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
                    || !Level.atParentMatch(candidate, parentPlace)) {
                    continue;
                }
                final long timing = attempts.startTiming();
                fill(union, indexes[i], groups[i]);
                final MatchResult match = matches[i];
                // Group 0 is the record (design 52 F3); its text is the reader's to say
                match.image(records.image());
                match.verbatim(records.verbatim());
                final boolean takes = candidate.conditions() == null
                                      || this.level.holds(candidate.conditions(), match, counts[i] + 1, parentMatch,
                                                          out, depth);
                trace.attempted(depth, candidate.template().id(), timing, takes, inputOffset, index);
                if (!takes) {
                    continue;
                }
                taken = true;
                // What the body dispatches is placed from the record, and only when the record's
                // image is the input's own bytes where the reader says the record lies: a serialised
                // image, or none, is no part of the input to point into (design 18 §7 G2).
                final long base = inInput(match, data, index) ? inputOffset : Instrument.UNLOCATABLE;
                if (candidate.consume()) {
                    winner.enter(candidate);
                    body.body(candidate.body(), match, 1, Winner.image(match), out, base, ignoreErrors, depth);
                    winner.exit(candidate);
                } else {
                    counts[i]++;
                    winner.processRecord(candidate, match, counts[i], records, inputOffset, base, out,
                            ignoreErrors, depth);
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
            allowed[i] = Level.atParentMatch(templates[i], parentPlace);
        }
        report.recordsEnded(templates, counts, allowed, ignoreErrors, dispatch == Dispatch.STRICT ? untaken : 0,
                firstUntaken, mode);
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

    /// A record that could not be read, in a level of one reading: said,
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
}
