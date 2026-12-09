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

import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.value.StreamSource;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// A read of Parquet on a dispatch (design 50 §15, steps 2a and 2b), over what a template captured,
/// over a stream it captured into, and by the document over the input itself: `parquet_cities`'
/// input, read by a `record` template, writes the fixture's golden as its native arm does.
class TestParquetRead {

    static final Path CITIES = Path.of(System.getProperty("stroom.shapeshifter.fixtures"))
            .resolve("projects").resolve("parquet_cities");

    private static final String PROJECT = """
            {"name": "parquet_read", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "file"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "file", "mode": "file", "match": "all",
               "declarations": [{"name": "payload", "type": "bytes"}],
               "captures": [{"name": "payload", "select": {"group": 0}}],
               "body": [{"call": {"function": "parquet", "select": [SELECT], "name": "events"}},
                        {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                                             "mode": "rows"}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "parquet_row", "mode": "rows",
               "match": {"record": {"fields": ["id", "city", "population"]}},
               "body": [{"value-of": {"parts": [{"text": "<city id=\\""}, {"capture": {"label": "id"}},
                 {"text": "\\" name=\\""}, {"capture": {"label": "city"}}, {"text": "\\" pop=\\""},
                 {"capture": {"label": "population"}}, {"text": "\\"/>\\n"}]}}]}
             ]}
            """;

    /// The document reading the input itself as Parquet, a stream root that reads it once.
    static final String ROOT = PROJECT.replace("\"body\": [{\"apply-templates\": {\"select\": {\"parts\": "
                    + "[{\"capture\": {\"group\": 0}}]}, \"mode\": \"file\"}}]}",
            "\"body\": [{\"call\": {\"function\": \"parquet\", \"select\": [{\"parts\": [{\"capture\":"
            + " {\"group\": 0}}]}], \"name\": \"events\"}}, {\"apply-templates\": {\"select\": {\"parts\":"
            + " [{\"capture\": {\"var_id\": \"events\"}}]}, \"mode\": \"rows\"}}]}")
            .replace("SELECT", "{\"parts\": [{\"capture\": {\"group\": 0}}]}");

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
        assertGolden(ROOT);
    }

    /// E9 (design 50 phase 3): Parquet read by the document over a streamed run of a file, which
    /// seeks, reads it where it lies and writes the golden, with nothing to say.
    @Test
    void aReadOnTheDocumentsDispatchOfAFileReadsItWhereItLiesAndWritesTheArmsGolden() throws IOException {
        final Path input = CITIES.resolve("input.bin");

        final Streamed streamed = stream(ROOT, new StreamSource.File(input, Files.size(input)));

        assertThat(streamed.messages()).isEmpty();
        assertThat(streamed.output())
                .isEqualTo(Files.readString(CITIES.resolve("example_output.xml"), StandardCharsets.UTF_8));
    }

    /// Read once in order, the Parquet is refused before a byte is read, a FATAL naming the template
    /// whose read seeks (design 51 step 1c): the caller copies, as Stroom's parser does, and the
    /// engine does not. The facade's own entry point over a stream is refused alike.
    @Test
    void aStreamReadOnceIsRefused() throws IOException {
        final String refused = "Fatal\tTemplate 'source' reads its input as parquet, a format that seeks, and its "
                               + "input is read once in order: it must be handed a source that seeks, and is not run";
        final Streamed streamed;
        try (InputStream input = Files.newInputStream(CITIES.resolve("input.bin"))) {
            streamed = stream(ROOT, StreamSource.forward(input));
        }
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> facade;
        try (InputStream input = Files.newInputStream(CITIES.resolve("input.bin"))) {
            facade = Shapeshifter.run(compile(ROOT), input, new XmlByteSink(output));
        }

        assertThat(streamed.output()).isEmpty();
        assertThat(streamed.messages()).extracting(Message::toString).containsExactly(refused);
        assertThat(output.toString(StandardCharsets.UTF_8)).isEmpty();
        assertThat(facade).extracting(Message::toString).containsExactly(refused);
    }

    /// An empty input that seeks is read as nothing, as one held is: no rows, and nothing said.
    @Test
    void anEmptyInputIsReadAsNothing() {
        final Streamed empty = stream(ROOT, StreamSource.memory(new byte[0], 0, 0));

        assertThat(empty.messages()).isEmpty();
        assertThat(empty.output()).doesNotContain("<city");
    }

    // A streamed run of the input
    private static Streamed stream(final String project, final StreamSource input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.run(compile(project), input, new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, Services.NONE);
        return new Streamed(output.toString(StandardCharsets.UTF_8), messages);
    }

    private static CompiledProject compile(final String project) {
        return Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY, InstalledFormats.REGISTRY);
    }

    private static void assertGolden(final String project) throws IOException {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        final List<Message> messages = Shapeshifter.runWhole(
                compile(project),
                Files.readAllBytes(CITIES.resolve("input.bin")), new XmlByteSink(output));

        assertThat(messages).isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8))
                .isEqualTo(Files.readString(CITIES.resolve("example_output.xml"), StandardCharsets.UTF_8));
    }

    /// What a streamed run wrote, and what it said.
    private record Streamed(String output, List<Message> messages) {

    }
}
