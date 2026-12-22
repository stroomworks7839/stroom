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

import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.text.Encoding;

/// What a level says of its content (D34): what a match searched past to reach it, and at the
/// level's end every template short of its minimum match count, then what no pass could match or
/// the records no template took. Never silent, and said once for the level, not per pass. One a
/// run, built by [Run] and kept by its [Level] (design 55 S11).
final class LevelReport {

    /// How many bytes of unmatched content a message shows.
    private static final int PREVIEW = 200;

    private final MessageLog messages;
    /// The run's encoding in force, which a preview is decoded with.
    private final Encoding encoding;

    /// A report that says what it says into the run's messages.
    ///
    /// @param messages the run's messages
    /// @param encoding the run's encoding in force, which previews are decoded with
    LevelReport(final MessageLog messages, final Encoding encoding) {
        this.messages = messages;
        this.encoding = encoding;
    }

    /// What a match searched past to reach its match, reported, never silent (D34): a counted
    /// match's skip, and an eater's too, since what lay before its match was not eaten (design 53
    /// W9).
    ///
    /// @param template     the template that matched
    /// @param match        its match, which started `matchStart` bytes past the cursor
    /// @param data         the bytes it searched
    /// @param cursor       where it searched from
    /// @param locateBase   the cursor's input offset, or [Instrument#UNLOCATABLE]
    /// @param ignoreErrors the level's gate
    void skipped(final Template template,
                 final MatchResult match,
                 final byte[] data,
                 final int cursor,
                 final long locateBase,
                 final boolean ignoreErrors) {
        if (match.matchStart() > 0 && !ignoreErrors && !template.ignoreErrors()) {
            messages.add(new Message(Severity.ERROR,
                    "Expression '" + template.name()
                    + "' failed to match from the start of the content. Skipped: ["
                    + preview(data, cursor, cursor + match.matchStart()) + "]"), Level.locate(locateBase, 0));
        }
    }

    /// What a level says at its end: every template short of its minimum match count, and then
    /// content no pass could match, reported once for the level — unless a minimum-match error
    /// already explained the same failure. Stroom's own record fixes both halves of this rule:
    /// 005's fully-unmatched line is reported even though nothing matched, and 014's is not,
    /// because its three minMatch errors already said what was wrong. A template the parent's count
    /// kept from being tried, `allowed` false, has no minimum to fall short of. A template short of its
    /// minimum is said to be where the content it was handed begins, `begun`, and the unmatched
    /// content where it begins, `at`, in the input (design 53 W3).
    ///
    /// @param templates    the level's templates
    /// @param counts       each template's match count
    /// @param allowed      which templates the parent's count let be tried, or null for all
    /// @param ignoreErrors the level's gate
    /// @param data         the content
    /// @param from         where what no pass matched begins
    /// @param to           where the content ends
    /// @param begun        where the content begins in the input, or [Instrument#UNLOCATABLE]
    /// @param at           where what no pass matched begins in the input, or [Instrument#UNLOCATABLE]
    void levelEnded(final CompiledTemplate[] templates,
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

    /// What a stream level says at its end: as [#levelEnded] says it, but of the rest of the input,
    /// not the window. The unmatched content is the input from the window's front to its end,
    /// as a run over the input whole sees it: it is read on past the window, keeping no more of
    /// it than the preview shows, until both something not whitespace has been seen and the
    /// preview's bytes are held, or the input ends (design 54 §1). Nothing reads the input after this.
    ///
    /// @param templates    the level's templates
    /// @param counts       each template's match count
    /// @param allowed      which templates the parent's count let be tried, or null for all
    /// @param ignoreErrors the level's gate
    /// @param window       the level's window, read on to the input's end where something is unmatched
    /// @param begun        where the level began in the input, or [Instrument#UNLOCATABLE]
    /// @param at           where the window's front lies in the input, or [Instrument#UNLOCATABLE]
    void streamEnded(final CompiledTemplate[] templates,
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

    /// What a level of records says at its end: every template short of its minimum match count,
    /// as [#levelEnded] says it, and then, in a strict level, the records no template took, said once
    /// for the level as unmatched content is, unless a minimum-match error already said what was
    /// wrong.
    ///
    /// @param templates    the level's templates
    /// @param counts       each template's match count
    /// @param allowed      which templates the parent's count let be tried, or null for all
    /// @param ignoreErrors the level's gate
    /// @param untaken      how many records no template took, counted only in a strict level
    /// @param firstUntaken the first such record, counted from 1
    /// @param mode         the level's mode, as a message names it
    void recordsEnded(final CompiledTemplate[] templates,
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
}
