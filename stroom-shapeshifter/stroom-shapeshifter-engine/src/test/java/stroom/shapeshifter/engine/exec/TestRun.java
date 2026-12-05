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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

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

    /// Five records, thirty-five bytes.
    private static final String RECORDS = "{\"n\":1}{\"n\":2}{\"n\":3}{\"n\":4}{\"n\":5}";

    /// An input as long as the limit is read whole and every record written.
    @Test
    void aStreamRootHoldsItsInputWholeUpToTheLimit() {
        final Ran atTheLimit = stream(READ, RECORDS, RECORDS.length());

        assertThat(atTheLimit.messages()).isEmpty();
        assertThat(atTheLimit.output()).isEqualTo("12345");
    }

    /// An input one byte past the limit is a fatal error before any record is read.
    @Test
    void anInputPastTheLimitEndsTheRunRatherThanTakingTheMemory() {
        final Ran past = stream(READ, RECORDS, RECORDS.length() - 1);

        assertThat(past.output()).isEmpty();
        assertThat(past.messages()).extracting(Message::severity).containsExactly(Severity.FATAL);
        assertThat(past.messages().get(0).text()).startsWith("The input is larger than the 34 bytes a document "
                + "template that reads its input as a stream can hold");
    }

    /// A byte root and a whole-buffer run are not bounded by it.
    @Test
    void theLimitIsOnlyForAStreamRoot() {
        // A byte root streams through its window, however small the limit.
        final Ran bytes = stream(BYTES, RECORDS, 1);
        // A whole-buffer run's input is its caller's already.
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> whole = Shapeshifter.runWhole(compile(READ), RECORDS.getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(output));

        assertThat(bytes.messages()).isEmpty();
        assertThat(bytes.output()).isEqualTo(RECORDS);
        assertThat(whole).isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("12345");
        assertThat(Run.STREAM_ROOT_LIMIT).isEqualTo(256 * 1024 * 1024);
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
                new XmlByteSink(output), Instrument.NONE, RunMode.NORMAL, Services.NONE, Run.STREAM_ROOT_LIMIT);

        assertThat(messages).isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("café€1");
        assertThat(compile(latin).transcodeFrom()).isNull();
        // A byte configuration under the same encoding reads it as it is too
        assertThat(compile(BYTES.replace("\"encoding\": \"utf-8\"", "\"encoding\": \"windows-1252\""))
                .transcodeFrom()).isNull();
    }

    private static Ran stream(final String project, final String input, final int wholeLimit) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Run.stream(compile(project),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, Services.NONE, wholeLimit);
        return new Ran(output.toString(StandardCharsets.UTF_8), messages);
    }

    private static CompiledProject compile(final String project) {
        return Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY, JSON);
    }

    /// What a run wrote, and what it said.
    private record Ran(String output, List<Message> messages) {

    }
}
