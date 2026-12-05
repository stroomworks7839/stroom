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
import stroom.shapeshifter.engine.exec.SpillPlace;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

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

    /// The document reading the input itself as Parquet, a stream root that reads it once.
    private static final String ROOT = PROJECT.replace("\"body\": [{\"apply-templates\": {\"select\": {\"parts\": "
                    + "[{\"capture\": {\"group\": 0}}]}, \"mode\": \"file\"}}]}",
            "\"body\": [{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"group\": 0}}]}, "
            + "\"read\": {\"format\": \"parquet\"}, \"mode\": \"rows\"}}]}")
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

    /// E9 (design 50 phase 3): Parquet read by the document over a streamed run, its input read once
    /// in order, is handed the input spilled to a file, which an INFO says, and writes the golden.
    @Test
    void aReadOnTheDocumentsDispatchOfAStreamReadOnceIsSpilledAndWritesTheArmsGolden(@TempDir final Path directory)
            throws IOException {
        final long size = Files.size(CITIES.resolve("input.bin"));
        final Streamed streamed = stream(ROOT, new SpillPlace(directory, size));

        assertThat(streamed.messages()).extracting(Message::toString).containsExactly("Info\tThe parquet format "
                + "seeks, and its input is read once in order: " + size + " bytes were copied to a temporary file "
                + "for it");
        assertThat(streamed.output())
                .isEqualTo(Files.readString(CITIES.resolve("example_output.xml"), StandardCharsets.UTF_8));
        try (Stream<Path> files = Files.list(directory)) {
            assertThat(files).isEmpty();
        }
        // The facade's own entry point gives a run the JDK's temporary directory
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (InputStream input = Files.newInputStream(CITIES.resolve("input.bin"))) {
            Shapeshifter.run(compile(ROOT), input, new XmlByteSink(output));
        }
        assertThat(output.toString(StandardCharsets.UTF_8))
                .isEqualTo(Files.readString(CITIES.resolve("example_output.xml"), StandardCharsets.UTF_8));
    }

    /// Spilled past its bound, the Parquet is not read, an ERROR saying why; with no place to spill
    /// to, the run ends with a FATAL. Nothing is written.
    @Test
    void aStreamReadOnceThatCannotBeSpilledIsNotRead(@TempDir final Path directory) throws IOException {
        final long size = Files.size(CITIES.resolve("input.bin"));
        final Streamed past = stream(ROOT, new SpillPlace(directory, size - 1));
        final Streamed nowhere = stream(ROOT, null);

        assertThat(past.output()).isEmpty();
        assertThat(past.messages()).extracting(Message::toString).containsExactly("Error\tThe parquet format "
                + "seeks, and its input, read once in order, is more than " + (size - 1) + " bytes, the most copied "
                + "to a temporary file for what seeks: it is not read");
        assertThat(nowhere.output()).isEmpty();
        assertThat(nowhere.messages()).extracting(Message::toString).containsExactly("Fatal\tThe parquet format "
                + "seeks, and its input is read once in order: it must be copied to a temporary file, and the run "
                + "was given no place for one, no SpillPlace among its services");
    }

    /// An empty input, read once in order, is copied to nothing and read as nothing, as one held
    /// is: no rows, and nothing said of it but its copy.
    @Test
    void anEmptyStreamReadOnceIsReadAsNothing(@TempDir final Path directory) {
        final Streamed empty = stream(ROOT, new ByteArrayInputStream(new byte[0]), new SpillPlace(directory, 10));

        assertThat(empty.messages()).extracting(Message::toString).containsExactly("Info\tThe parquet format "
                + "seeks, and its input is read once in order: 0 bytes were copied to a temporary file for it");
        assertThat(empty.output()).doesNotContain("<city");
    }

    // A streamed run of the input, given a place to spill to, or none where it is null
    private static Streamed stream(final String project, final SpillPlace place) throws IOException {
        try (InputStream input = Files.newInputStream(CITIES.resolve("input.bin"))) {
            return stream(project, input, place);
        }
    }

    private static Streamed stream(final String project, final InputStream input, final SpillPlace place) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final Services services = type -> type == SpillPlace.class ? place : null;
        final List<Message> messages = Shapeshifter.run(compile(project), input, new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, services);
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
