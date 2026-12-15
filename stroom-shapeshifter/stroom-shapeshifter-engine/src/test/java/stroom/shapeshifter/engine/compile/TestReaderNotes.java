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

import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.ReaderNote;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// What a reader's call costs where the author may not expect it, as the compile says it for the
/// editor (design 51 M4, §5.4, step 5d): its events read again, or its reader decoding every field.
class TestReaderNotes {

    private static final FormatRegistry FORMATS = FormatRegistry.builder().register(new JsonFormat()).build();

    // A reader's call of the input as JSON, its events bound to `events`
    private static final String CALL = """
            {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}}""";

    // The dispatch of the reader's events into mode `records`
    private static final String DISPATCH = """
            {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]}, "mode": "records"}}""";

    // A walk of the reader's events, each item bound to `item`, with a body
    private static final String WALK = """
            {"for-each": {"select": "events", "as": "item", "body": [BODY]}}""";

    // The reader's events handed to the template `handed`, which dispatches them
    private static final String HAND_ON = """
            {"call-template": {"name": "handed", "with-param": [["rows", {"parts": [{"capture":
              {"var_id": "events"}}]}]]}}""";

    private static final String HANDED = """
            ,
            {"id": "00000000-0000-0000-0000-000000000003", "name": "handed",
             "param": [{"name": "rows"}],
             "body": [{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "rows"}}]},
               "mode": "records"}}]}""";

    // The document template's id
    private static final String SOURCE = "00000000-0000-0000-0000-000000000001";

    // A choose of two branches, a test that is true and the rest
    private static final String CHOOSE = """
            {"choose": {"when": [{"test": {"eq": {"left": {"value": "a"}, "right": {"value": "a"}}},
              "body": [WHEN]}], "otherwise": [OTHERWISE]}}""";

    private static final String AGAIN = "each dispatch or walk of it reads its bytes again, and nothing read is"
                                        + " held between";

    /// Events dispatched once, as most are, cost nothing to say.
    @Test
    void eventsDispatchedOnceAreSaidNothingOf() {
        assertThat(notes("[" + CALL + ", " + DISPATCH + "]", "")).isEmpty();
    }

    /// Events dispatched twice are read twice from their bytes, and the note says so in words.
    @Test
    void eventsDispatchedTwiceAreReadTwice() {
        final List<ReaderNote> notes = notes("[" + CALL + ", " + DISPATCH + ", " + DISPATCH + "]", "");

        assertThat(notes).containsExactly(
                again("read twice"));
        assertThat(notes.getFirst().message()).isEqualTo("Template 'source': 'events' is read twice: " + AGAIN);
    }

    /// A walk is a read as a dispatch is, and decodes every field, its items each built whole.
    @Test
    void aWalkReadsAndDecodesWhole() {
        final List<ReaderNote> notes = notes("[" + CALL + ", " + DISPATCH + ", " + WALK.replace("BODY", "") + ", "
                                             + DISPATCH + "]", "");

        assertThat(notes).containsExactly(
                again("read 3 times"),
                new ReaderNote("source", "events", ReaderNote.Reason.DECODED_WHOLE, "decoded whole",
                        "a for-each walks it, and each value is built whole, so its reader decodes every field",
                        SOURCE));
    }

    /// A dispatch in a loop the call is outside of reads once each time round.
    @Test
    void eventsReadInALoopAreReadEachTimeRound() {
        assertThat(notes("[" + CALL + ", " + WALK.replace("BODY", DISPATCH) + "]", ""))
                .extracting(ReaderNote::said)
                .containsExactly("read in a loop", "decoded whole");
    }

    /// A call in the loop with its dispatch is a new call each time round, read once each.
    @Test
    void aCallInsideTheLoopIsReadOnceEachTime() {
        final String inner = "{\"call\": {\"function\": \"json\", \"select\": [{\"parts\": [{\"get\": {\"of\":"
                             + " \"item\", \"key\": \"payload\"}}]}], \"name\": \"inner\"}}, "
                             + DISPATCH.replace("events", "inner");

        assertThat(notes("[" + CALL + ", " + WALK.replace("BODY", inner) + "]", ""))
                .extracting(ReaderNote::name, ReaderNote::said)
                .containsExactly(tuple("events", "decoded whole"));
    }

    /// Events handed on are read wherever they go, as often as they are dispatched there.
    @Test
    void eventsHandedOnAreReadWhereverTheyGo() {
        assertThat(notes("[" + CALL + ", " + HAND_ON + "]", HANDED))
                .containsExactly(again("handed on"));
    }

    /// Of a choose's branches only one runs: a dispatch in each is one read, and two in one branch
    /// are two.
    @Test
    void ofABranchesDispatchesOnlyOneBranchsCount() {
        final String once = CHOOSE.replace("WHEN", DISPATCH).replace("OTHERWISE", DISPATCH);
        final String twice = CHOOSE.replace("WHEN", DISPATCH + ", " + DISPATCH).replace("OTHERWISE", DISPATCH);

        assertThat(notes("[" + CALL + ", " + once + "]", "")).isEmpty();
        assertThat(notes("[" + CALL + ", " + twice + "]", "")).containsExactly(again("read twice"));
    }

    // The document's note that the events are read again, as said
    private static ReaderNote again(final String said) {
        return new ReaderNote("source", "events", ReaderNote.Reason.READ_AGAIN, said, AGAIN, SOURCE);
    }

    private static List<ReaderNote> notes(final String body, final String more) {
        return Shapeshifter.compile(ProjectReader.read(project(body, more)), FunctionRegistry.EMPTY, FORMATS)
                .readerNotes();
    }

    // A project whose document has the body given, and whose mode `records` writes each record's `n`
    private static String project(final String body, final String more) {
        return """
                {"name": "notes", "version": 5,
                 "source": {"buffer_size": 16, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": BODY},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
                   "match": "path", "body": [{"value-of": {"parts": [{"capture": {"label": "n"}}]}}]}MORE]}
                """.replace("BODY", body).replace("MORE", more);
    }
}
