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

package stroom.shapeshifter.engine.compile;

import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.graph.ReaderNote;

import java.util.ArrayList;
import java.util.List;

/// What each reader's call costs where the author may not expect it (design 51 M4, §5.4, step 5d):
/// its events read again, or decoded whole. Read from the body after the call, where the name it
/// binds is seen: a dispatch or a walk of the name reads its bytes once each, every time round a
/// loop between them and the call, and wherever the events go once handed on; a walk builds each
/// item whole, so its reader decodes every field.
final class ReaderNotes {

    private ReaderNotes() {
    }

    /// The notes on a configuration's reader calls.
    ///
    /// @param templates the configuration's templates
    /// @param reads     what each dispatch reads, which says which calls are readers
    /// @param formats   the formats, which name their items
    /// @return the notes, template by template in authored order and call by call in body order
    static List<ReaderNote> of(final List<Template> templates, final Reads reads, final FormatRegistry formats) {
        final List<ReaderNote> notes = new ArrayList<>();
        for (final Template template : templates) {
            notes(template, template.body(), reads, formats, notes);
        }
        return notes;
    }

    // The notes on the reader calls of a body, however deep, added to `notes`
    private static void notes(final Template template,
                              final List<OutputNode> body,
                              final Reads reads,
                              final FormatRegistry formats,
                              final List<ReaderNote> notes) {
        for (int i = 0; i < body.size(); i++) {
            final OutputNode node = body.get(i);
            if (node instanceof final OutputNode.Call call && call.name() != null && reads.isReader(call)) {
                note(template, call, body.subList(i + 1, body.size()), formats, notes);
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    notes(template, inner, reads, formats, notes);
                }
            }
        }
    }

    // The notes on one call, from what follows it in its body
    private static void note(final Template template,
                             final OutputNode.Call call,
                             final List<OutputNode> after,
                             final FormatRegistry formats,
                             final List<ReaderNote> notes) {
        final String name = call.name();
        final Uses uses = uses(after, name, false);
        final String again;
        if (uses.handed) {
            again = "handed on";
        } else if (uses.looped > 0) {
            again = "read in a loop";
        } else if (uses.reads > 1) {
            again = uses.reads == 2 ? "read twice" : "read " + uses.reads + " times";
        } else {
            again = null;
        }
        if (again != null) {
            notes.add(new ReaderNote(template.name(), name, ReaderNote.Reason.READ_AGAIN, again,
                    "each dispatch or walk of it reads its bytes again, and nothing read is held between",
                    template.id()));
        }
        if (uses.walked) {
            final RecordFormat format = formats.format(call.function());
            notes.add(new ReaderNote(template.name(), name, ReaderNote.Reason.DECODED_WHOLE, "decoded whole",
                    "a for-each walks it, and each " + format.item() + " is built whole, so its reader decodes"
                    + " every field", template.id()));
        }
    }

    // How a body, however deep, uses a name: the dispatches and walks of it, those in a loop, which
    // read once each time round, and whether it is walked or handed on. Of a choose's or a switch's
    // branches only one runs, so the most any one uses is theirs. The name is the events' wherever
    // it is read, as a reader's name is never bound again in its template (ReferenceCheck)
    private static Uses uses(final List<OutputNode> body, final String name, final boolean repeated) {
        final Uses uses = new Uses();
        for (final OutputNode node : body) {
            final boolean dispatched = node instanceof final OutputNode.ApplyTemplates apply
                                       && apply.directive().select() != null
                                       && name.equals(apply.directive().select().bareName());
            final boolean walked = node instanceof final OutputNode.ForEach each
                                   && name.equals(each.select().bareName());
            if (dispatched || walked) {
                uses.reads++;
                if (repeated) {
                    uses.looped++;
                }
            }
            uses.walked |= walked;
            uses.handed |= Reads.handsOn(node, name);
            if (node instanceof final OutputNode.Holder holder) {
                final boolean loops = repeated || node instanceof OutputNode.ForEach
                                      || node instanceof OutputNode.ForEachGroup;
                final boolean branches = node instanceof OutputNode.Choose || node instanceof OutputNode.Switch;
                final Uses within = new Uses();
                for (final List<OutputNode> inner : holder.bodies()) {
                    final Uses one = uses(inner, name, loops);
                    if (branches) {
                        within.either(one);
                    } else {
                        within.and(one);
                    }
                }
                uses.and(within);
            }
        }
        return uses;
    }

    // How a body uses a reader's name
    private static final class Uses {

        private int reads;
        private int looped;
        private boolean walked;
        private boolean handed;

        // These uses as well, one after the other
        private void and(final Uses other) {
            reads += other.reads;
            looped += other.looped;
            walked |= other.walked;
            handed |= other.handed;
        }

        // These uses or the other's, whichever runs: the most of either, and what either does
        private void either(final Uses other) {
            reads = Math.max(reads, other.reads);
            looped = Math.max(looped, other.looped);
            walked |= other.walked;
            handed |= other.handed;
        }
    }
}
