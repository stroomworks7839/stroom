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
import stroom.shapeshifter.engine.TraceRecorder;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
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

    /// Each line's field kept in a list through a window of eight bytes, the list written out once
    /// every line has been read: what was kept from a window is read after the window has moved.
    private static final String KEPT = """
            {"name": "kept", "version": 5,
             "source": {"buffer_size": 8, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "declarations": [{"name": "field", "type": "list"}, {"name": "items", "type": "list"}],
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}},
                 {"for-each": {"select": "items", "as": "item", "body": [
                   {"value-of": {"parts": [{"capture": {"var_id": "item", "group": 0}}]}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
               "match": {"regex": {"pattern": "(\\\\w)=(\\\\w+)\\\\n"}},
               "captures": [{"name": "field", "select": {"group": 2}}],
               "body": [{"append": {"name": "items", "select": {"parts": [{"last": {"of": "field"}}]}}}]}]}
            """;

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

    /// A document that must seek in its input, over a source that seeks, reads it where it lies
    /// (design 50 5b): nothing is copied, and no place to copy to is asked for.
    @Test
    void aStreamRootOverASourceThatSeeksReadsItWhereItLies() {
        final Recording twiceSource = new Recording(RECORDS);
        final Recording capturedSource = new Recording(RECORDS);
        final Ran twice = stream(TWICE, twiceSource);
        final Ran captured = stream(CAPTURED, capturedSource);

        assertThat(twice.messages()).isEmpty();
        assertThat(twice.output()).isEqualTo("1234512345");
        assertThat(captured.messages()).isEmpty();
        assertThat(captured.output()).isEqualTo("12345");
        assertThat(twiceSource.opened).isGreaterThan(1);
        assertThat(twiceSource.closed).isEqualTo(twiceSource.opened);
        assertThat(capturedSource.closed).isEqualTo(capturedSource.opened);
    }

    /// A root that dispatches through the window reads a source from its start, once, and closes
    /// the reader it opened, which a file's holds its channel open.
    @Test
    void aRootOverASourceClosesTheReaderItOpens() {
        final Recording source = new Recording(RECORDS);
        final Ran bytes = stream(BYTES, source);

        assertThat(bytes.messages()).isEmpty();
        assertThat(bytes.output()).isEqualTo(RECORDS);
        assertThat(source.opened).isEqualTo(1);
        assertThat(source.closed).isEqualTo(1);
    }

    /// An input to be transcoded is decoded from its source read once in order, as from a stream,
    /// and the reader opened on it closed.
    @Test
    void aTranscodedInputOverASourceIsDecoded() {
        final String utf16 = BYTES.replace("\"encoding\": \"utf-8\"", "\"encoding\": \"utf-16le\"");
        final Recording source = new Recording("cafe".getBytes(StandardCharsets.UTF_16LE));
        final Ran decoded = stream(utf16, source);

        assertThat(compile(utf16).transcodeFrom()).isNotNull();
        assertThat(decoded.messages()).isEmpty();
        assertThat(decoded.output()).isEqualTo("cafe");
        assertThat(source.opened).isEqualTo(1);
        assertThat(source.closed).isEqualTo(1);
    }

    /// A transcoded input that cannot be closed, every byte read, is the run's last message, what
    /// it wrote and said before standing.
    @Test
    void aTranscodedInputThatCannotBeClosedIsTheRunsLastWord() {
        final String utf16 = BYTES.replace("\"encoding\": \"utf-16le\"", "")
                .replace("\"encoding\": \"utf-8\"", "\"encoding\": \"utf-16le\"");
        final Recording source = new Recording("cafe".getBytes(StandardCharsets.UTF_16LE));
        source.closeFails = true;
        final Ran decoded = stream(utf16, source);

        assertThat(decoded.output()).isEqualTo("cafe");
        assertThat(decoded.messages()).extracting(Message::severity, Message::text).containsExactly(tuple(
                Severity.FATAL, "Reading the input failed: java.io.IOException: The reader cannot be closed"));
    }

    // A run over a source, given no place to spill to
    private static Ran stream(final String project, final StreamSource source) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Run.stream(compile(project), source, new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, Services.NONE);
        return new Ran(output.toString(StandardCharsets.UTF_8), messages);
    }

    /// A watched run through a window places each match's groups in its content, however often the
    /// window has moved, as a whole buffer's run does (design 50 5c): its groups are slices of the
    /// window, and what was kept of an earlier window is as it was.
    @Test
    void aWatchedRunThroughAWindowPlacesItsGroupsAndKeepsWhatItHeld() {
        final String input = "a=11\nb=22\nc=33\nd=44\ne=55\n";
        final TraceRecorder recorder = new TraceRecorder();
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        final List<Message> messages = Run.stream(compile(KEPT),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), new XmlByteSink(output), recorder,
                RunMode.NORMAL, Services.NONE);

        assertThat(messages).isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("1122334455")
                .isEqualTo(stream(KEPT, input, null).output());
        final List<Long> lines = recorder.frames().stream()
                .filter(frame -> frame.templateName().equals("line"))
                .map(TraceRecorder.Frame::id)
                .toList();
        assertThat(lines).hasSize(5);
        assertThat(recorder.groups())
                .filteredOn(group -> lines.contains(group.frameId()) && group.index() == 2)
                .extracting(TraceRecorder.Group::contentOffset, TraceRecorder.Group::contentLength)
                .containsExactly(tuple(2, 2), tuple(2, 2), tuple(2, 2), tuple(2, 2), tuple(2, 2));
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

    /// A source that seeks, over bytes held, which counts the readers it opens and those closed.
    private static final class Recording implements StreamSource {

        private final byte[] bytes;
        private int opened;
        private int closed;
        private boolean closeFails;

        private Recording(final String text) {
            this(text.getBytes(StandardCharsets.UTF_8));
        }

        private Recording(final byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public Access access() {
            return Access.SEEKABLE;
        }

        @Override
        public long length() {
            return bytes.length;
        }

        @Override
        public InputStream open(final long position) {
            opened++;
            return new ByteArrayInputStream(bytes, (int) position, bytes.length - (int) position) {
                @Override
                public void close() throws IOException {
                    closed++;
                    if (closeFails) {
                        throw new IOException("The reader cannot be closed");
                    }
                }
            };
        }
    }
}
