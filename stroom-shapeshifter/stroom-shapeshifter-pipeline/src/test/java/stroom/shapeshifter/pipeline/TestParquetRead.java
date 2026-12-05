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

import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.output.XmlByteSink;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// A read of Parquet on a dispatch (design 50 §15, steps 2a and 2b), over what a template captured,
/// over a stream it captured into, and by the document over the input itself: `parquet_cities`'
/// input, read by a `record` template, writes the fixture's golden as its native arm does.
class TestParquetRead {

    private static final Path CITIES = Path.of(System.getProperty("stroom.shapeshifter.fixtures"))
            .resolve("projects").resolve("parquet_cities");

    private static final String PROJECT = """
            {"name": "parquet_read", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "file"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "file", "mode": "file", "match": "all",
               "declarations": [{"name": "payload", "type": "stream"}],
               "captures": [{"name": "payload", "select": {"group": 0}}],
               "body": [{"apply-templates": {"select": SELECT, "read": {"format": "parquet"}, "mode": "rows"}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "parquet_row", "mode": "rows",
               "match": {"record": {"fields": ["id", "city", "population"]}},
               "body": [{"value-of": {"parts": [{"text": "<city id=\\""}, {"capture": {"label": "id"}},
                 {"text": "\\" name=\\""}, {"capture": {"label": "city"}}, {"text": "\\" pop=\\""},
                 {"capture": {"label": "population"}}, {"text": "\\"/>\\n"}]}}]}
             ]}
            """;

    @Test
    void aReadOfWhatWasCapturedWritesTheArmsGolden() throws IOException {
        assertGolden(PROJECT.replace("SELECT", "{\"parts\": [{\"capture\": {\"group\": 0}}]}"));
    }

    @Test
    void aReadOfAStreamWritesTheArmsGolden() throws IOException {
        assertGolden(PROJECT.replace("SELECT", "{\"parts\": [{\"capture\": {\"var_id\": \"payload\"}}]}"));
    }

    @Test
    void aReadOnTheDocumentsDispatchWritesTheArmsGolden() throws IOException {
        // The document reads the input itself, a stream root: no template between it and the rows
        final String document = "\"body\": [{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": "
                                + "{\"group\": 0}}]}, \"read\": {\"format\": \"parquet\"}, \"mode\": \"rows\"}}]}";

        assertGolden(PROJECT.replace("\"body\": [{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": "
                                     + "{\"group\": 0}}]}, \"mode\": \"file\"}}]}", document)
                .replace("SELECT", "{\"parts\": [{\"capture\": {\"group\": 0}}]}"));
    }

    private static void assertGolden(final String project) throws IOException {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        final List<Message> messages = Shapeshifter.runWhole(
                Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY,
                        InstalledFormats.REGISTRY),
                Files.readAllBytes(CITIES.resolve("input.bin")), new XmlByteSink(output));

        assertThat(messages).isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8))
                .isEqualTo(Files.readString(CITIES.resolve("example_output.xml"), StandardCharsets.UTF_8));
    }
}
