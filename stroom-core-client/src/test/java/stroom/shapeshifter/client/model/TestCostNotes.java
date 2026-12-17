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

import stroom.shapeshifter.client.model.CostNotes.CostNote;
import stroom.shapeshifter.shared.ShapeshifterNote;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/// What the compile says a template's parts cost, arranged for where the editor says it (design
/// 51 step 5d).
class TestCostNotes {

    private static final List<ShapeshifterNote> NOTES = List.of(
            reader("s", ShapeshifterNote.READ_AGAIN, "read twice", "each reads again"),
            reader("s", ShapeshifterNote.DECODED_WHOLE, "decoded whole", "walked"),
            // Another template of the same name, in another mode, is told apart by its id
            reader("s2", ShapeshifterNote.READ_AGAIN, "handed on", "read where it goes"),
            whole("s", "", "it reads its image"),
            whole("s", "a/b", "read as a value"),
            whole("s", "c", "read as a value"),
            whole("s2", "d", "read as a value"),
            kept("s", "it copies its record as it stood"),
            kept("s", "a dispatch copies through"));

    /// A call's notes are its template's, joined on its card, each with why when pointed at.
    @Test
    void aCallsNotesAreItsTemplatesJoined() {
        final Map<String, CostNote> calls = CostNotes.onCalls(NOTES, "s");

        assertThat(calls).containsOnlyKeys("rows");
        assertThat(calls.get("rows").getText()).isEqualTo("read twice · decoded whole");
        assertThat(calls.get("rows").getWhy()).isEqualTo("read twice: each reads again\ndecoded whole: walked");
        assertThat(CostNotes.onCalls(NOTES, "s2").get("rows").getText()).isEqualTo("handed on");
        assertThat(CostNotes.onCalls(NOTES, "none")).isEmpty();
    }

    /// The nodes built whole are a line for each reason, the record itself named so.
    @Test
    void theNodesBuiltWholeAreALineForEachReason() {
        assertThat(CostNotes.builtWhole(NOTES, "s"))
                .containsExactly("the record: it reads its image", "a/b, c: read as a value");
        assertThat(CostNotes.builtWhole(NOTES, "s2")).containsExactly("d: read as a value");
        assertThat(CostNotes.builtWhole(NOTES, "none")).isEmpty();
    }

    /// Why a template's records are kept as they stood is a line for each reason, and is said on
    /// the template, never on a call (design 52 G1e).
    @Test
    void theReasonsARecordIsKeptAreALineEachAndNotACallsNote() {
        assertThat(CostNotes.kept(NOTES, "s")).containsExactly("it copies its record as it stood",
                "a dispatch copies through");
        assertThat(CostNotes.kept(NOTES, "s2")).isEmpty();
        assertThat(CostNotes.onCalls(NOTES, "s")).containsOnlyKeys("rows");
        assertThat(CostNotes.builtWhole(NOTES, "s")).hasSize(2);
    }

    // A note on the reader's call `rows` in the template of the id given, both templates named source
    private static ShapeshifterNote reader(final String id, final String kind, final String said, final String why) {
        return new ShapeshifterNote("source", kind, "rows", said, why, id);
    }

    // The records of the template of the id given, kept as they stood
    private static ShapeshifterNote kept(final String id, final String why) {
        return new ShapeshifterNote("source", ShapeshifterNote.KEPT, "", "kept as it stood", why, id);
    }

    // A node of the template of the id given, built whole
    private static ShapeshifterNote whole(final String id, final String path, final String why) {
        return new ShapeshifterNote("source", ShapeshifterNote.BUILT_WHOLE, path, "built whole", why, id);
    }
}
