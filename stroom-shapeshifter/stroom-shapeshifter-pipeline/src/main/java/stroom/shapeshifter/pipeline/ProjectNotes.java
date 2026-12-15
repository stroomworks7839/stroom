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

package stroom.shapeshifter.pipeline;

import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.ReaderNote;
import stroom.shapeshifter.engine.graph.WholeNode;
import stroom.shapeshifter.shared.ShapeshifterNote;

import java.util.ArrayList;
import java.util.List;

/// What a compiled project's parts cost where the author may not expect it, as the editor is told
/// with a validation or a run (design 51 step 5d): each reader call's, then each node built whole.
final class ProjectNotes {

    private ProjectNotes() {
    }

    /// The notes on a compiled project.
    ///
    /// @param compiled the project, compiled
    /// @return its notes, the reader calls' in template and body order, then the nodes built whole
    static List<ShapeshifterNote> of(final CompiledProject compiled) {
        final List<ShapeshifterNote> notes = new ArrayList<>();
        for (final ReaderNote note : compiled.readerNotes()) {
            notes.add(new ShapeshifterNote(note.template(), note.reason() == ReaderNote.Reason.READ_AGAIN
                    ? ShapeshifterNote.READ_AGAIN
                    : ShapeshifterNote.DECODED_WHOLE, note.name(), note.said(), note.why(), note.templateId()));
        }
        for (final WholeNode node : compiled.wholeNodes()) {
            notes.add(new ShapeshifterNote(node.template(), ShapeshifterNote.BUILT_WHOLE, node.path(),
                    "built whole", node.why(), node.templateId()));
        }
        return notes;
    }
}
