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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// A run's reading of its input, where the engine's tests reach what its callers cannot.
class TestRun {

    private static final FormatRegistry JSON = FormatRegistry.builder().register(new JsonFormat()).build();

    /// The document reading its input as JSON, each top-level value a record, its `n` written out.
    private static final String READ = """
            {"name": "read", "version": 5,
             "source": {"buffer_size": 4, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                 "read": {"format": "json"}, "mode": "records"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
               "match": "record",
               "body": [{"value-of": {"parts": [{"capture": {"label": "n"}}]}}]}]}
            """;

    /// Each character written out, through a window of four bytes.
    private static final String BYTES = """
            {"name": "bytes", "version": 5,
             "source": {"buffer_size": 4, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "c"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "c", "mode": "c",
               "match": {"regex": {"pattern": "."}},
               "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}]}
            """;

    /// The document reading its input as JSON twice.
    private static final String TWICE = READ.replace(
            "\"mode\": \"records\"}}]},",
            "\"mode\": \"records\"}}, {\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"group\": 0}}]}, "
            + "\"read\": {\"format\": \"json\"}, \"mode\": \"records\"}}]},");

    /// The document capturing its input, and reading it as JSON once.
    private static final String CAPTURED = READ.replace(
            "\"name\": \"source\", \"match\": \"source\",",
            "\"name\": \"source\", \"match\": \"source\", "
            + "\"declarations\": [{\"name\": \"file\", \"type\": \"stream\"}], "
            + "\"captures\": [{\"name\": \"file\", \"select\": {\"group\": 0}}],");

    /// Five records, thirty-five bytes.
    private static final String RECORDS = "{\"n\":1}{\"n\":2}{\"n\":3}{\"n\":4}{\"n\":5}";

    /// A document that reads its input once is handed it read once in order (design 50 Q-S1):
    /// nothing is held or copied however long it is, and the spill it is given, which could copy
    /// nothing, is never asked.
    @Test
    void aStreamRootThatReadsItsInputOnceIsHandedItReadOnceAndNothingIsCopied(@TempDir final Path directory)
            throws IOException {
        final Ran ran = stream(READ, RECORDS, new SpillPlace(directory, 0));

        assertThat(compile(READ).rootPlan().readsOnce()).isTrue();
        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("12345");
        assertThat(files(directory)).isEmpty();
    }

    /// One that reads it twice, or captures it, must seek in it: it is copied to a file, which an
    /// INFO says, read from there, and the file deleted with the run.
    @Test
    void aStreamRootThatReadsItsInputTwiceOrCapturesItReadsItCopiedToAFile(@TempDir final Path directory)
            throws IOException {
        final String copied = "Template 'source' captures its input, or reads it more than once, and its input "
                              + "is read once in order: 35 bytes were copied to a temporary file for it";
        final Ran twice = stream(TWICE, RECORDS, new SpillPlace(directory, RECORDS.length()));
        final Ran captured = stream(CAPTURED, RECORDS, new SpillPlace(directory, RECORDS.length()));

        assertThat(compile(TWICE).rootPlan().readsOnce()).isFalse();
        assertThat(compile(CAPTURED).rootPlan().readsOnce()).isFalse();
        assertThat(twice.output()).isEqualTo("1234512345");
        assertThat(captured.output()).isEqualTo("12345");
        assertThat(twice.messages()).extracting(Message::severity, Message::text)
                .containsExactly(tuple(Severity.INFO, copied));
        assertThat(captured.messages()).extracting(Message::severity, Message::text)
                .containsExactly(tuple(Severity.INFO, copied));
        assertThat(files(directory)).isEmpty();
    }

    /// An input one byte past the spill's bound is an error, and the document is not run.
    @Test
    void anInputPastTheSpillsBoundIsNotRead(@TempDir final Path directory) throws IOException {
        final Ran past = stream(TWICE, RECORDS, new SpillPlace(directory, RECORDS.length() - 1));

        assertThat(past.output()).isEmpty();
        assertThat(past.messages()).extracting(Message::severity, Message::text).containsExactly(tuple(
                Severity.ERROR, "Template 'source' captures its input, or reads it more than once, and its input, "
                                + "read once in order, is more than 34 bytes, the most copied to a temporary file "
                                + "for what seeks: it is not read"));
        assertThat(files(directory)).isEmpty();
    }

    /// A run given no place to spill to has none of its own: one whose input must be copied ends,
    /// a FATAL naming what it was not given, and one read once is read.
    @Test
    void aRunGivenNoPlaceToSpillToEndsWhereItMustCopy() {
        final Ran twice = stream(TWICE, RECORDS, null);
        final Ran once = stream(READ, RECORDS, null);

        assertThat(twice.output()).isEmpty();
        assertThat(twice.messages()).extracting(Message::severity, Message::text).containsExactly(tuple(
                Severity.FATAL, "Template 'source' captures its input, or reads it more than once, and its input is "
                                + "read once in order: it must be copied to a temporary file, and the run was given "
                                + "no place for one, no SpillPlace among its services"));
        assertThat(once.messages()).isEmpty();
        assertThat(once.output()).isEqualTo("12345");
    }

    /// A byte root streams through its window, and a whole-buffer run's input is its caller's
    /// already: neither copies anything.
    @Test
    void aByteRootAndAWholeBufferRunCopyNothing(@TempDir final Path directory) throws IOException {
        final Ran bytes = stream(BYTES, RECORDS, new SpillPlace(directory, 0));
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> whole = Shapeshifter.runWhole(compile(TWICE), RECORDS.getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(output));

        assertThat(bytes.messages()).isEmpty();
        assertThat(bytes.output()).isEqualTo(RECORDS);
        assertThat(whole).isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("1234512345");
        assertThat(files(directory)).isEmpty();
    }

    /// A text format read under a single-byte feed encoding reads its text as that encoding says
    /// (design 42 X6, design 50 2c's review): the input is held as stored, never transcoded, and the
    /// reader decodes it to the UTF-8 it reads.
    @Test
    void aTextFormatReadUnderASingleByteEncodingReadsItsText() {
        final String latin = READ.replace("\"encoding\": \"utf-8\"", "\"encoding\": \"windows-1252\"");
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final byte[] input = "{\"n\":\"café\"}{\"n\":\"€1\"}".getBytes(Charset.forName("windows-1252"));

        final List<Message> messages = Run.stream(compile(latin), new ByteArrayInputStream(input),
                new XmlByteSink(output), Instrument.NONE, RunMode.NORMAL, Services.NONE);

        assertThat(messages).isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("café€1");
        assertThat(compile(latin).transcodeFrom()).isNull();
        // A byte configuration under the same encoding reads it as it is too
        assertThat(compile(BYTES.replace("\"encoding\": \"utf-8\"", "\"encoding\": \"windows-1252\""))
                .transcodeFrom()).isNull();
    }

    // A streamed run, given a place to spill to, or none where it is null
    private static Ran stream(final String project, final String input, final SpillPlace place) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final Services services = type -> type == SpillPlace.class ? place : null;
        final List<Message> messages = Run.stream(compile(project),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, services);
        return new Ran(output.toString(StandardCharsets.UTF_8), messages);
    }

    private static List<Path> files(final Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.toList();
        }
    }

    private static CompiledProject compile(final String project) {
        return Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY, JSON);
    }

    /// What a run wrote, and what it said.
    private record Ran(String output, List<Message> messages) {

    }
}
