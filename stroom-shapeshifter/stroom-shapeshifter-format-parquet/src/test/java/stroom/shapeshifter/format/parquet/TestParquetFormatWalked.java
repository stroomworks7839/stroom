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

import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Message;

import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.hadoop.metadata.ColumnChunkMetaData;
import org.apache.parquet.schema.MessageType;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// Parquet's events walked with `for-each` (design 51 M16, step 4f): its items are its rows, each
/// read whole, every column, a null absent. Since nothing tells the walk which columns the body
/// reads, a broken page in any column is read, where a dispatch whose templates do not read that
/// column reads round it.
class TestParquetFormatWalked {

    private static final MessageType PEOPLE = ParquetFiles.schema("""
            message person {
              required int64 id;
              optional binary name (STRING);
            }""");

    private static final FormatRegistry FORMATS = FormatRegistry.builder().register(new ParquetFormat()).build();

    // The document walks the file's rows, writing the id and name of each
    private static final String PROJECT = """
            {"name": "parquet_walked", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"call": {"function": "parquet", "select": [{"parts": [{"capture": {"group": 0}}]}],
                 "name": "rows"}},
                {"for-each": {"select": "rows", "as": "row", "body": [{"value-of": {"parts": [
                  {"get": {"of": "row", "key": "id"}}, {"text": "="},
                  {"get": {"of": "row", "key": "name"}}, {"text": "\\n"}]}}]}}]}
             ]}
            """;

    /// Each row is an item, every column in it, and a null column absent.
    @Test
    void aFilesItemsAreItsRowsReadWhole() {
        final Ran ran = run(people());

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("1=Ann\n2=\n3=Cy\n");
    }

    /// A row read whole reads a broken column, which ends the run, as a dispatch that reads it does.
    @Test
    void aBrokenColumnIsReadByAWalk() throws IOException {
        final Ran ran = run(brokenNames());

        assertThat(ran.output()).isEmpty();
        assertThat(ran.messages()).singleElement().satisfies(message -> {
            assertThat(message.severity()).isEqualTo(Severity.FATAL);
            assertThat(message.text()).startsWith("A for-each could not read a row of what is read as parquet:"
                                                  + " the content cannot be read as Parquet: ");
        });
    }

    // What a run of the project over a file writes and says
    private static Ran run(final byte[] file) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read(PROJECT),
                FunctionRegistry.EMPTY, FORMATS), file, new XmlByteSink(output));
        return new Ran(output.toString(StandardCharsets.UTF_8), messages);
    }

    private static byte[] people() {
        return ParquetFiles.write(PEOPLE,
                row -> row.append("id", 1L).append("name", "Ann"),
                row -> row.append("id", 2L),
                row -> row.append("id", 3L).append("name", "Cy"));
    }

    // The people, a page header in the name column broken (PQ3)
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

    /// What a run wrote, and said.
    ///
    /// @param output   what it wrote
    /// @param messages what it said
    private record Ran(String output, List<Message> messages) {
    }
}
