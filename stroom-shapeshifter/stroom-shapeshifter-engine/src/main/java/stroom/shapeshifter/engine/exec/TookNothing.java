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
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;

import java.util.Arrays;

/// A level run's matches that took nothing where they were asked, in a dispatch that takes content.
/// Such a match is no match: taken, it could not move the level, so the next template is tried
/// there, as DS3 tries it. The author is warned once per template in the run, and only of a pass
/// that stands: one the window's end decided is asked again, and may go otherwise.
final class TookNothing {

    // Where a template that took nothing in a pass was noted, when it was not: no place in the input.
    private static final long NOT_NOTED = Long.MIN_VALUE;

    private final CompiledTemplate[] templates;

    /// Each template's place in the input where the pass found it took nothing, or
    /// `NOT_NOTED`; made on first use, as most runs never need it.
    private long[] noted;

    /// The templates already warned of in the run; made on first use.
    private boolean[] warned;

    private boolean pending;

    /// Nothing noted yet, of a level's templates.
    ///
    /// @param templates the level's templates, which a warning names
    TookNothing(final CompiledTemplate[] templates) {
        this.templates = templates;
    }

    /// Note that the template at `index` took nothing in this pass, at `at` in the input.
    ///
    /// @param index the template's index in the level
    /// @param at    where in the input, or [Instrument#UNLOCATABLE]
    void note(final int index, final long at) {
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
    void drop() {
        if (pending) {
            Arrays.fill(noted, NOT_NOTED);
            pending = false;
        }
    }

    /// Warn of each template the pass that stands noted, not already warned of.
    ///
    /// @param messages the run's messages
    void say(final MessageLog messages) {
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
