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

package stroom.shapeshifter.pipeline.preview;

import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.format.json.JsonFormat;
import stroom.shapeshifter.shared.ShapeshifterNote;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// What the editor is told a compiled project's parts cost (design 51 step 5d): the record templates
/// whose records are kept as they stood among them, as notes of their own kind, after the rest
/// (design 52 G1e).
class TestProjectNotes {

    // A JSON reader's events dispatched into `people`, whose template copies each record and reads
    // its name
    private static final String PROJECT = """
            {"name": "notes", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [
                {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "read"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "read"}}]}, "mode": "people"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "person", "mode": "people",
               "match": {"path": "people[*]"},
               "body": [{"copy": {"select": {"parts": [{"capture": {"group": 0}}]}}},
                        {"value-of": {"parts": [{"capture": {"group": 0}}]}}]}]}""";

    @Test
    void aRecordKeptAsItStoodIsANoteOfItsOwnOnItsTemplateAfterTheRest() {
        final List<ShapeshifterNote> notes = ProjectNotes.of(Shapeshifter.compile(ProjectReader.read(PROJECT),
                FunctionRegistry.EMPTY, FormatRegistry.builder().register(new JsonFormat()).build()));

        assertThat(notes).extracting(ShapeshifterNote::getKind)
                .containsExactly(ShapeshifterNote.BUILT_WHOLE, ShapeshifterNote.KEPT);
        final ShapeshifterNote kept = notes.getLast();
        assertThat(kept.getTemplate()).isEqualTo("person");
        assertThat(kept.getTemplateId()).isEqualTo("00000000-0000-0000-0000-000000000002");
        assertThat(kept.getSubject()).isEmpty();
        assertThat(kept.getSaid()).isEqualTo("kept as it stood");
        assertThat(kept.getWhy()).isEqualTo("it copies its record as it stood, or calls a template that does");
    }
}
