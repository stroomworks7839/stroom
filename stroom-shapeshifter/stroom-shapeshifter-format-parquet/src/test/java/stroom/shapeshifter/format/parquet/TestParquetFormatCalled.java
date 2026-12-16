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

package stroom.shapeshifter.format.parquet;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;

import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.hadoop.metadata.ColumnChunkMetaData;
import org.apache.parquet.schema.MessageType;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Parquet called as a function is (design 51 step 3c): its events handed on, to a template called
/// or into a map, and dispatched there, are read through the variable. The reader made where they
/// are dispatched is told that mode's fields alone, so a column no template reads is never decoded:
/// a broken page in it is read round, as it is when the call's own template dispatches them.
class TestParquetFormatCalled {

    private static final MessageType PEOPLE = ParquetFiles.schema("""
            message person {
              required int64 id;
              optional binary name (STRING);
            }""");

    private static final String HANDED_ON = "Warning\tTemplate 'source' calls parquet and hands its events,"
                                            + " 'rows', on: where they are dispatched or walked, a reader is made"
                                            + " for them as the run goes, rather than when the project compiles"
                                            + " (design 51 step 3c).";

    private static final FormatRegistry FORMATS = FormatRegistry.builder().register(new ParquetFormat()).build();

    // The document calls Parquet and hands its events on, as HAND_ON says, to a dispatch into the
    // mode of people, whose template writes the field FIELD of each
    private static final String PROJECT = """
            {"name": "parquet_called", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "declarations": [{"name": "held", "type": "map"}],
               "body": [{"call": {"function": "parquet", "select": [{"parts": [{"capture": {"group": 0}}]}],
                 "name": "rows"}}, HAND_ON]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "dispatch",
               "param": [{"name": "handed"}],
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "handed"}}]},
                 "mode": "people"}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "person", "mode": "people", "match": "path",
               "body": [{"value-of": {"parts": [{"capture": {"label": "FIELD"}}, {"text": "\\n"}]}}]}
             ]}
            """;

    // Handed to the template called, as its parameter
    private static final String CALLED = """
            {"call-template": {"name": "dispatch", "with-param": [["handed", {"parts": [{"capture":
              {"var_id": "rows"}}]}]]}}""";

    // Put into a map, and dispatched from it
    private static final String MAPPED = """
            {"put": {"name": "held", "key": "people", "select": {"parts": [{"capture": {"var_id": "rows"}}]}}},
            {"apply-templates": {"select": {"parts": [{"get": {"of": "held", "key": "people"}}]},
              "mode": "people"}}""";

    @Test
    void eventsHandedToATemplateCalledReadOnlyTheColumnsItsModeReads() throws IOException {
        final byte[] file = brokenNames();

        assertThat(run(CALLED, "id", file)).isEqualTo(new Ran("1\n2\n3\n", List.of(HANDED_ON)));
    }

    @Test
    void eventsPutIntoAMapReadOnlyTheColumnsTheirModeReads() throws IOException {
        final byte[] file = brokenNames();

        assertThat(run(MAPPED, "id", file)).isEqualTo(new Ran("1\n2\n3\n", List.of(HANDED_ON)));
    }

    @Test
    void aColumnTheModeReadsIsDecodedWhereverTheEventsGo() throws IOException {
        // The column read through the variable: the broken page is what the dispatch reads
        final Ran called = run(CALLED, "name", brokenNames());
        final Ran mapped = run(MAPPED, "name", brokenNames());

        assertThat(called.messages()).hasSize(2).first().isEqualTo(HANDED_ON);
        assertThat(called.messages().get(1)).contains("the content cannot be read as Parquet: ");
        assertThat(mapped).isEqualTo(called);
        assertThat(run(CALLED, "name", people()).output()).isEqualTo("Ann\n\nCy\n");
    }

    @Test
    void theCompileSaysWhereTheEventsAreHandedOn() {
        final CompiledProject compiled = compile(CALLED, "id");

        assertThat(compiled.warnings()).extracting(Message::toString).containsExactly(HANDED_ON);
    }

    /// A row has no form as it stands, so a template of rows that copies its record is refused:
    /// where the compile sees the events dispatched, and where they are handed on, when the run
    /// makes their reader (design 52 §10.2).
    @Test
    void aRowIsNoRecordToCopy() {
        final String dispatched = """
                {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "rows"}}]}, "mode": "people"}}""";

        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(copying(dispatched)), FunctionRegistry.EMPTY,
                FORMATS))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'person' copies its record, and template 'source' dispatches 'rows', read as"
                            + " parquet, which keeps no record as it stood to copy");
        final CompiledProject handedOn = Shapeshifter.compile(ProjectReader.read(copying(CALLED)),
                FunctionRegistry.EMPTY, FORMATS);
        final List<Message> messages = Shapeshifter.runWhole(handedOn, people(),
                new XmlByteSink(new ByteArrayOutputStream()));
        assertThat(messages).extracting(Message::text).anySatisfy(text -> assertThat(text).contains(
                "is handed a reader's events, read as parquet, and a template of it copies its record: parquet keeps"
                + " no record as it stood to copy"));
    }

    @Test
    void aRowsSurroundsAreNothingToCopyThrough() {
        // Refused at the compile where the dispatch shows its reader, and where a reader is made for
        // events handed on, which the compile cannot follow (design 52 §10.3)
        final String dispatched = """
                {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "rows"}}]}, "mode": "people",
                  "on_no_match": "copy"}}""";

        assertThatThrownBy(() -> compile(dispatched, "name"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' dispatches 'rows', read as parquet, copying through what no template"
                            + " takes, and parquet has no form as it stands to copy");
        final String passing = PROJECT.replace("""
                "mode": "people"}}]},""", """
                "mode": "people", "on_no_match": "copy"}}]},""");
        final CompiledProject handedOn = Shapeshifter.compile(ProjectReader.read(passing.replace("HAND_ON", CALLED)
                .replace("FIELD", "name")), FunctionRegistry.EMPTY, FORMATS);
        final List<Message> messages = Shapeshifter.runWhole(handedOn, people(),
                new XmlByteSink(new ByteArrayOutputStream()));
        assertThat(messages).extracting(Message::text).anySatisfy(text -> assertThat(text).contains(
                "is handed a reader's events, read as parquet, copying through what no template takes, and parquet"
                + " has no form as it stands to copy"));
    }

    // The project with the people copied, its events handed on as `handOn` says
    private static String copying(final String handOn) {
        return PROJECT.replace("""
                [{"value-of": {"parts": [{"capture": {"label": "FIELD"}}, {"text": "\\n"}]}}]""", """
                [{"element": {"name": "p", "body": [{"copy": {"select": {"parts": [{"capture": {"group": 0}}]}}}]}}]""")
                .replace("HAND_ON", handOn);
    }

    // The project compiled, its events handed on as `handOn` says and `field` written of each person
    private static CompiledProject compile(final String handOn, final String field) {
        return Shapeshifter.compile(ProjectReader.read(PROJECT.replace("HAND_ON", handOn).replace("FIELD", field)),
                FunctionRegistry.EMPTY, FORMATS);
    }

    // What a run of the project over a file writes and says
    private static Ran run(final String handOn, final String field, final byte[] file) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.runWhole(compile(handOn, field), file, new XmlByteSink(output));
        return new Ran(output.toString(StandardCharsets.UTF_8), messages.stream().map(Message::toString).toList());
    }

    private static byte[] people() {
        return ParquetFiles.write(PEOPLE,
                row -> row.append("id", 1L).append("name", "Ann"),
                row -> row.append("id", 2L),
                row -> row.append("id", 3L).append("name", "Cy"));
    }

    // The people, a page header in the name column broken: unreadable where it is read, and read
    // round where it is not (PQ3)
    private static byte[] brokenNames() throws IOException {
        final byte[] file = people();
        final ColumnChunkMetaData name;
        try (ParquetFileReader reader = new ParquetBuffer(file, 0, file.length).open()) {
            name = reader.getFooter().getBlocks().get(0).getColumns().get(1);
        }
        assertThat(name.getPath().toDotString()).isEqualTo("name");
        for (int i = 0; i < 4; i++) {
            file[(int) name.getStartingPos() + i] = (byte) 0xFF;
        }
        return file;
    }

    /// What a run wrote, and the messages it said.
    ///
    /// @param output   what it wrote
    /// @param messages each message, as text
    private record Ran(String output, List<String> messages) {
    }
}
