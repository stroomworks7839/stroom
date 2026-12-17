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

package stroom.shapeshifter.client.model;

import stroom.shapeshifter.shared.ShapeshifterNote;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/// What the compile says a template's parts cost, where the author may not expect it (design 51
/// step 5d), arranged for where the editor says it: a reader's events read again or decoded whole,
/// on the card of the call that binds them; the nodes of a record built whole, and a record kept as
/// it stood, on the template.
public final class CostNotes {

    private CostNotes() {
    }

    /// The notes on a template's reader calls, by the name each binds its events to: what they cost
    /// in a few words, and why. A reader's name is bound once in its template, so the name says
    /// which call it is.
    ///
    /// @param notes      The project's notes, as the last validation or run gave them.
    /// @param templateId The template's id.
    /// @return The notes by name; empty where there are none.
    public static Map<String, CostNote> onCalls(final List<ShapeshifterNote> notes, final String templateId) {
        final Map<String, CostNote> calls = new HashMap<>();
        for (final ShapeshifterNote note : notes) {
            if (Objects.equals(note.getTemplateId(), templateId)
                && (ShapeshifterNote.READ_AGAIN.equals(note.getKind())
                    || ShapeshifterNote.DECODED_WHOLE.equals(note.getKind()))) {
                final String why = note.getSaid() + ": " + note.getWhy();
                final CostNote before = calls.get(note.getSubject());
                calls.put(note.getSubject(), before == null
                        ? new CostNote(note.getSaid(), why)
                        : new CostNote(before.getText() + " · " + note.getSaid(), before.getWhy() + "\n" + why));
            }
        }
        return calls;
    }

    /// The nodes of a template's records built whole, a line for each reason: the nodes, then why.
    /// The record itself, read whole as group 0 or read as its image, is `the record`.
    ///
    /// @param notes      The project's notes, as the last validation or run gave them.
    /// @param templateId The template's id.
    /// @return The lines, in the order the reasons were first given; empty where nothing is.
    public static List<String> builtWhole(final List<ShapeshifterNote> notes, final String templateId) {
        final Map<String, List<String>> byWhy = new LinkedHashMap<>();
        for (final ShapeshifterNote note : notes) {
            if (Objects.equals(note.getTemplateId(), templateId)
                && ShapeshifterNote.BUILT_WHOLE.equals(note.getKind())) {
                byWhy.computeIfAbsent(note.getWhy(), why -> new ArrayList<>())
                        .add(note.getSubject().isEmpty() ? "the record" : note.getSubject());
            }
        }
        final List<String> lines = new ArrayList<>();
        for (final Map.Entry<String, List<String>> why : byWhy.entrySet()) {
            lines.add(String.join(", ", why.getValue()) + ": " + why.getKey());
        }
        return lines;
    }

    /// Why a template's records are kept as they stood (design 52 G1e), a line for each reason.
    ///
    /// @param notes      The project's notes, as the last validation or run gave them.
    /// @param templateId The template's id.
    /// @return The reasons, in the order they were given; empty where its records are not kept.
    public static List<String> kept(final List<ShapeshifterNote> notes, final String templateId) {
        final List<String> lines = new ArrayList<>();
        for (final ShapeshifterNote note : notes) {
            if (Objects.equals(note.getTemplateId(), templateId)
                && ShapeshifterNote.KEPT.equals(note.getKind())) {
                lines.add(note.getWhy());
            }
        }
        return lines;
    }

    /// What a reader's call costs, as its card says it.
    public static final class CostNote {

        private final String text;
        private final String why;

        /// @param text The cost in a few words, shown on the card.
        /// @param why  The cost and why, a line for each, shown when the note is pointed at.
        public CostNote(final String text, final String why) {
            this.text = text;
            this.why = why;
        }

        /// @return The cost in a few words.
        public String getText() {
            return text;
        }

        /// @return The cost and why, a line for each.
        public String getWhy() {
            return why;
        }
    }
}
