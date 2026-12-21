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

import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Message;

import org.apache.parquet.format.FileMetaData;
import org.apache.parquet.format.Util;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.schema.Type;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/// Parquet's footer found by a configuration (design 50 §13, E6): the document holds the file as a
/// stream (step 2b), checks the magic at its start, reads the footer's length from the 8 bytes at
/// its end, and works out where the footer begins. The arithmetic is held to parquet-java's, which
/// the native reader opens a file with, on each of the corpus's Parquet files: the bytes the
/// configuration found are the footer, decoding to the rows and row groups the native reader finds.
class TestParquetFooterReadFromTheEnd {

    private static final Path PROJECTS = Path.of(System.getProperty("stroom.shapeshifter.fixtures"))
            .resolve("projects");

    private static final String PROJECT = """
            {"name": "parquet_footer", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "declarations": [{"name": "file", "type": "bytes"}, {"name": "at", "type": "scalar"},
                {"name": "footer_at", "type": "scalar"}],
               "captures": [{"name": "file", "select": {"group": 0}}],
               "body": [
                {"apply-templates": {"select": {"parts": [{"slice": {"of": "file", "from": 0, "length": 4}}]},
                  "mode": "head"}},
                {"subtract": {"select": [{"parts": [{"size": {"of": "file"}}]}, {"parts": [{"text": "8"}]}],
                  "name": "at"}},
                {"apply-templates": {"select": {"parts": [{"slice": {"of": "file",
                  "from": {"parts": [{"capture": {"var_id": "at"}}]}, "length": 8}}]}, "mode": "tail"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "head", "mode": "head", "encoding": "raw",
               "match": {"parts": [{"pattern": {"tag": "PAR1"}}]},
               "body": [{"text": "head PAR1\\n"}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "tail", "mode": "tail", "encoding": "raw",
               "match": {"parts": [{"read": {"as": "int32le", "label": "length"}}, {"pattern": {"tag": "PAR1"}}]},
               "body": [
                {"subtract": {"select": [{"parts": [{"capture": {"var_id": "at"}}]},
                  {"parts": [{"capture": {"label": "length"}}]}], "name": "footer_at"}},
                {"value-of": {"parts": [{"text": "footer "}, {"capture": {"label": "length"}},
                  {"text": " bytes from "}, {"capture": {"var_id": "footer_at"}}, {"text": "\\n"}]}}]}
             ]}
            """;

    private static final Pattern FOOTER = Pattern.compile("head PAR1\nfooter (\\d+) bytes from (\\d+)\n");

    @ParameterizedTest
    @ValueSource(strings = {"parquet_cities", "parquet_logical_types", "parquet_nested"})
    void theFooterTheConfigurationFindsIsTheOneTheNativeReaderReads(final String fixture) throws IOException {
        final byte[] file = Files.readAllBytes(PROJECTS.resolve(fixture).resolve("input.bin"));
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        final List<Message> messages = Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read(PROJECT),
                FunctionRegistry.EMPTY, FormatRegistry.EMPTY), file, new XmlByteSink(output));

        assertThat(messages).isEmpty();
        final Matcher said = FOOTER.matcher(output.toString(StandardCharsets.UTF_8));
        assertThat(said.matches()).as(output.toString(StandardCharsets.UTF_8)).isTrue();
        final int length = Integer.parseInt(said.group(1));
        final int from = Integer.parseInt(said.group(2));
        assertThat(from + length + 8).isEqualTo(file.length);
        final FileMetaData footer = Util.readFileMetaData(new ByteArrayInputStream(file, from, length));
        try (final ParquetFileReader reader = new ParquetBuffer(file, 0, file.length).open()) {
            assertThat(footer.getNum_rows()).isEqualTo(reader.getRecordCount());
            assertThat(footer.getRow_groups()).hasSize(reader.getRowGroups().size());
            assertThat(footer.getSchema()).hasSize(reader.getFileMetaData().getSchema().getPaths().size()
                                                   + countGroups(reader));
        }
    }

    // The schema elements that are groups, the root among them: the footer lists every element,
    // and the schema's paths are its leaves alone
    private static int countGroups(final ParquetFileReader reader) {
        return groups(reader.getFileMetaData().getSchema());
    }

    private static int groups(final Type type) {
        if (type.isPrimitive()) {
            return 0;
        }
        int count = 1;
        for (final Type field : type.asGroupType().getFields()) {
            count += groups(field);
        }
        return count;
    }
}
