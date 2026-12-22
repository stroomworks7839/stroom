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
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.RootPlan;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.report.TraceRecorder;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.api.FormatRegistry;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/// A run's reading of its input, where the engine's tests reach what its callers cannot.
class TestRun {

    private static final FormatRegistry JSON = FormatRegistry.builder().register(new JsonFormat()).build();

    /// The document reading its input as JSON, each top-level value a record, its `n` written out.
    private static final String READ = """
            {"name": "read", "version": 5,
             "source": {"buffer-size": 4, "ignore-errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                  "name": "events"}},
                        {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]},
                 "mode": "records"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
               "match": "path",
               "body": [{"value-of": {"parts": [{"capture": {"label": "n"}}]}}]}]}
            """;

    /// Each character written out, through a window of four bytes.
    private static final String BYTES = """
            {"name": "bytes", "version": 5,
             "source": {"buffer-size": 4, "ignore-errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "c"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "c", "mode": "c",
               "match": {"regex": {"pattern": "."}},
               "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}]}
            """;

    /// Lines, each offered first to a pattern that backtracks without end on a run of `a`s, which takes
    /// nothing else, then to a line, written out.
    private static final String RUNAWAY = """
            {"name": "runaway", "version": 5,
             "source": {"buffer-size": 200, "ignore-errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "row"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "runaway", "mode": "row",
               "match": {"regex": {"pattern": "(a+)+b\\\\1"}},
               "body": [{"value-of": {"parts": [{"text": "!"}]}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "line", "mode": "row",
               "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
               "body": [{"value-of": {"parts": [{"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]}]}
            """;

    /// The document reading its input as JSON twice.
    private static final String TWICE = READ.replace(
            "\"mode\": \"records\"}}]},",
            "\"mode\": \"records\"}}, {\"read\": {\"format\": \"json\", \"select\": [{\"parts\": [{\"capture\":"
            + " {\"group\": 0}}]}], \"name\": \"again\"}}, {\"apply-templates\": {\"select\": {\"parts\":"
            + " [{\"capture\": {\"var-id\": \"again\"}}]}, \"mode\": \"records\"}}]},");

    /// The document capturing its input, and reading it as JSON once.
    private static final String CAPTURED = READ.replace(
            "\"name\": \"source\", \"match\": \"source\",",
            "\"name\": \"source\", \"match\": \"source\", "
            + "\"declarations\": [{\"name\": \"file\", \"type\": \"bytes\"}], "
            + "\"captures\": [{\"name\": \"file\", \"select\": {\"group\": 0}}],");

    /// Each line's field kept in a list through a window of eight bytes, the list written out once
    /// every line has been read: what was kept from a window is read after the window has moved.
    private static final String KEPT = """
            {"name": "kept", "version": 5,
             "source": {"buffer-size": 8, "ignore-errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "declarations": [{"name": "field", "type": "list"}, {"name": "items", "type": "list"}],
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}},
                 {"for-each": {"select": "items", "as": "item", "body": [
                   {"value-of": {"parts": [{"capture": {"var-id": "item", "group": 0}}]}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
               "match": {"regex": {"pattern": "(\\\\w)=(\\\\w+)\\\\n"}},
               "captures": [{"name": "field", "select": {"group": 2}}],
               "body": [{"append": {"name": "items", "select": {"parts": [{"last": {"of": "field"}}]}}}]}]}
            """;

    /// A document that declares, dispatching to a template that takes a parameter passed, one at
    /// its default, a declaration, and a declared name its capture binds (design 58 Q13).
    private static final String DECLARING = """
            {"name": "declared", "version": 5,
             "source": {"buffer-size": 2000, "ignore-errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "declarations": [{"name": "total", "type": "scalar"}],
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                 "mode": "row", "with-param": [["label", {"parts": [{"text": "row"}]}]]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
               "param": [{"name": "label"}, {"name": "sep", "default": "="}],
               "declarations": [{"name": "seen", "type": "scalar"}, {"name": "key", "type": "scalar"}],
               "match": {"delimiter": {"delimiter": "\\n"}},
               "captures": [{"name": "key", "select": {"group": 1}}],
               "body": [{"value-of": {"parts": [{"capture": {"var-id": "key", "group": 0}}]}}]}]}
            """;

    /// The document calling JSON on its input and dispatching the reader's events twice (design 51
    /// M4).
    private static final String EVENTS_TWICE = READ.replace("""
            "body": [{"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                  "name": "events"}},
                        {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]},
                 "mode": "records"}}]},""", """
            "body": [{"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                 "name": "events"}}, DISPATCH, DISPATCH]},""".replace("DISPATCH", """
            {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]},
                 "mode": "records"}}"""));

    /// The same events handed to a template called twice, which dispatches them each time (step 3c).
    private static final String EVENTS_HANDED_TWICE = READ.replace("""
            "body": [{"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                  "name": "events"}},
                        {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]},
                 "mode": "records"}}]},""", """
            "body": [{"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                 "name": "events"}}, CALL, CALL]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "dispatch",
               "param": [{"name": "rows"}],
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"var-id": "rows"}}]},
                 "mode": "records"}}]},""".replace("CALL", """
            {"call-template": {"name": "dispatch", "with-param": [["rows", {"parts": [{"capture":
                 {"var-id": "events"}}]}]]}}"""));

    /// Lines whose group `GROUP` is handed to a mode of words: group 0 is the whole match, 2 a part of it.
    private static final String FIELDS = """
            {"name": "fields", "version": 5,
             "source": {"buffer-size": 64, "ignore-errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
               "match": {"regex": {"pattern": "(\\\\w+),([^\\n]*)\\n"}},
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": GROUP}}]}, "mode": "word"}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "word", "mode": "word",
               "match": {"regex": {"pattern": "[^ ]+"}},
               "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}]}
            """;

    /// Five records, thirty-five bytes.
    private static final String RECORDS = "{\"n\":1}{\"n\":2}{\"n\":3}{\"n\":4}{\"n\":5}";

    /// The run builds the level and the body, and closes the cycle between them once (design 55
    /// S10): a level told of a second body refuses it, rather than hand its matches to whichever
    /// it was told of last.
    @Test
    void aLevelRunsItsBodiesWithTheOneBodyItIsTold() {
        final CompiledProject compiled = compile(READ);
        final MessageLog messages = new MessageLog(Instrument.NONE);
        final VarRegistry vars = new VarRegistry(compiled.names());
        final Level level = new Level(Instrument.NONE, messages, vars, new Matching(vars, compiled.encoding()),
                new FrameTrace(Instrument.NONE), new LevelReport(messages, compiled.encoding()));
        final Body body = new Body(compiled, Instrument.NONE, messages, null, compiled.encoding(), vars, level);
        level.runsWith(body, null, null, null);

        assertThatThrownBy(() -> level.runsWith(body, null, null, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already runs its bodies");
    }

    /// The run builds the walks over the body and tells the body once (design 55 S12): a body told
    /// of second walks refuses them, rather than run its walks through whichever it was told of last.
    @Test
    void aBodyWalksWithTheOneWalksItIsTold() {
        final CompiledProject compiled = compile(READ);
        final MessageLog messages = new MessageLog(Instrument.NONE);
        final VarRegistry vars = new VarRegistry(compiled.names());
        final Level level = new Level(Instrument.NONE, messages, vars, new Matching(vars, compiled.encoding()),
                new FrameTrace(Instrument.NONE), new LevelReport(messages, compiled.encoding()));
        final Body body = new Body(compiled, Instrument.NONE, messages, null, compiled.encoding(), vars, level);
        body.walksWith(new Walks(body, vars, messages));

        assertThatThrownBy(() -> body.walksWith(new Walks(body, vars, messages)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already walks");
    }

    /// A run keeps its window's arrays where its instrument traces what it holds, and where an
    /// instrument wanting only positions watches a project that hands on a group of a match, whose
    /// level is placed by the group's offset in the match (design 53 W4 and its review). Otherwise
    /// it copies its groups as an unwatched run does, so what it keeps holds no window.
    @Test
    void aRunKeepsItsWindowOnlyWhereItIsTracedOrPlacesAGroup() {
        final Instrument positionsOnly = new Instrument() {
        };
        final CompiledProject whole = compile(FIELDS.replace("GROUP", "0"));
        final CompiledProject group = compile(FIELDS.replace("GROUP", "2"));

        assertThat(whole.handsOnGroups()).isFalse();
        assertThat(group.handsOnGroups()).isTrue();
        assertThat(Run.keepsWindow(Instrument.NONE, whole)).isFalse();
        assertThat(Run.keepsWindow(Instrument.NONE, group)).isFalse();
        assertThat(Run.keepsWindow(positionsOnly, whole)).isFalse();
        assertThat(Run.keepsWindow(positionsOnly, group)).isTrue();
        assertThat(Run.keepsWindow(new TraceRecorder(), whole)).isTrue();
    }

    /// A document that reads its input once is handed it read once in order (design 50 Q-S1):
    /// nothing is held, and nothing is refused, however it is handed over.
    @Test
    void aStreamRootThatReadsItsInputOnceIsHandedItReadOnce() {
        final Ran ran = stream(READ, RECORDS);

        assertThat(compile(READ).seeks()).isEmpty();
        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("12345");
    }

    /// One that reads it twice, or captures it, seeks in it: over a source that seeks it reads the
    /// input where it lies, and the engine copies nothing (design 51 M1).
    @Test
    void aStreamRootThatReadsItsInputTwiceOrCapturesItReadsItWhereItLies() {
        final byte[] bytes = RECORDS.getBytes(StandardCharsets.UTF_8);
        final Ran twice = stream(TWICE, StreamSource.memory(bytes, 0, bytes.length));
        final Ran captured = stream(CAPTURED, StreamSource.memory(bytes, 0, bytes.length));

        assertThat(twice.messages()).isEmpty();
        assertThat(twice.output()).isEqualTo("1234512345");
        assertThat(captured.messages()).isEmpty();
        assertThat(captured.output()).isEqualTo("12345");
    }

    /// Handed its input read once in order, a project that seeks is refused before a byte is read,
    /// a FATAL naming the template that seeks (design 51 step 1c): the caller makes an input
    /// seekable, the engine copies nothing.
    @Test
    void aProjectThatSeeksIsRefusedAnInputReadOnceInOrderUnread() {
        for (final String project : List.of(TWICE, CAPTURED)) {
            final Unread input = new Unread(RECORDS.getBytes(StandardCharsets.UTF_8));
            final ByteArrayOutputStream output = new ByteArrayOutputStream();

            final List<Message> messages = Run.stream(compile(project), input, new XmlByteSink(output),
                    Instrument.NONE, RunMode.NORMAL, Services.NONE);

            assertThat(messages).extracting(Message::severity, Message::text).containsExactly(tuple(
                    Severity.FATAL, "Template 'source' does more with its input than read it once, and its input "
                                    + "is read once in order: it must be handed a source that seeks, and is not "
                                    + "run"));
            assertThat(output.toString(StandardCharsets.UTF_8)).isEmpty();
            assertThat(input.read).isZero();
        }
        // The probe counts: a project read once takes every byte of the same input
        final Unread read = new Unread(RECORDS.getBytes(StandardCharsets.UTF_8));
        Run.stream(compile(READ), read, new XmlByteSink(new ByteArrayOutputStream()), Instrument.NONE,
                RunMode.NORMAL, Services.NONE);
        assertThat(read.read).isEqualTo(RECORDS.length());
    }

    /// A source that seeks but cannot say how long it is is read once in order, as the formats that
    /// seek and Stroom's copy take it, and so is refused too.
    @Test
    void aSourceThatSeeksWithoutALengthIsRefused() {
        final byte[] bytes = RECORDS.getBytes(StandardCharsets.UTF_8);
        final StreamSource unmeasured = new StreamSource() {
            @Override
            public Access access() {
                return Access.SEEKABLE;
            }

            @Override
            public long length() {
                return UNKNOWN;
            }

            @Override
            public InputStream open(final long position) {
                return new ByteArrayInputStream(bytes, (int) position, bytes.length - (int) position);
            }
        };

        final Ran refused = stream(TWICE, unmeasured);

        assertThat(refused.output()).isEmpty();
        assertThat(refused.messages()).extracting(Message::severity).containsExactly(Severity.FATAL);
    }

    /// A refused run says the project's compile warnings first, as any run does.
    @Test
    void aRefusedRunSaysTheCompilesWarningsFirst() {
        final String warned = TWICE.replace("{\"capture\": {\"label\": \"n\"}}",
                "{\"function\": {\"name\": \"groupKey\"}}");

        final Ran refused = stream(warned, RECORDS);

        assertThat(refused.messages()).extracting(Message::severity)
                .containsExactly(Severity.WARNING, Severity.FATAL);
    }

    /// A byte root streams through its window, and a whole-buffer run's input is held already:
    /// neither is refused, a whole-buffer run of a project that seeks included.
    @Test
    void aByteRootAndAWholeBufferRunAreNotRefused() {
        final Ran bytes = stream(BYTES, RECORDS);
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> whole = Shapeshifter.runWhole(compile(TWICE), RECORDS.getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(output));

        assertThat(bytes.messages()).isEmpty();
        assertThat(bytes.output()).isEqualTo(RECORDS);
        assertThat(whole).isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("1234512345");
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

    /// A reader's events dispatched twice are read twice from their source (design 51 M4, step 3d):
    /// each dispatch opens it, reads it to the end and closes it, and nothing read by the first is
    /// held for the second, whether the events are dispatched where they were bound or handed on.
    @Test
    void aReadersEventsDispatchedTwiceAreReadTwiceFromTheirSource() {
        for (final String project : List.of(EVENTS_TWICE, EVENTS_HANDED_TWICE)) {
            final Recording source = new Recording(RECORDS);

            final Ran ran = stream(project, source);

            assertThat(ran.messages()).extracting(Message::severity).doesNotContain(Severity.ERROR, Severity.FATAL);
            assertThat(ran.output()).isEqualTo("1234512345");
            assertThat(source.opened).isEqualTo(2);
            assertThat(source.closed).isEqualTo(2);
            assertThat(compile(project).seeks()).contains(new RootPlan.Seek("source", null));
        }
    }

    /// Handed its input read once in order, a project that reads a reader's events twice is
    /// refused before a byte is read, as one that reads its input twice is (design 51 M1).
    @Test
    void aReadersEventsDispatchedTwiceAreRefusedAnInputReadInOrder() {
        for (final String project : List.of(EVENTS_TWICE, EVENTS_HANDED_TWICE)) {
            final Ran refused = stream(project, RECORDS);

            assertThat(refused.output()).isEmpty();
            assertThat(refused.messages()).extracting(Message::severity).last().isEqualTo(Severity.FATAL);
            assertThat(refused.messages().getLast().text())
                    .contains("does more with its input than read it once");
        }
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

    // A run over a source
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
                .isEqualTo(stream(KEPT, input).output());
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

    /// A watched run says what each match's template brought into scope as the match opened
    /// (design 58 Q13): a parameter the apply passed, one at its default, and a declaration still
    /// unset, each in the frame that opened; the document's in the root frame. A declared name a
    /// capture binds is the capture's, and is not said twice.
    @Test
    void aWatchedRunSaysWhatEachTemplateBroughtIntoScope() {
        final TraceRecorder recorder = new TraceRecorder();
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        final List<Message> messages = Run.stream(compile(DECLARING),
                new ByteArrayInputStream("a\nb\n".getBytes(StandardCharsets.UTF_8)), new XmlByteSink(output),
                recorder, RunMode.NORMAL, Services.NONE);

        assertThat(messages).isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("ab");
        final List<Long> rows = recorder.frames().stream().map(TraceRecorder.Frame::id).toList();
        assertThat(rows).hasSize(2);
        assertThat(recorder.declared())
                .extracting(TraceRecorder.Declared::frameId, TraceRecorder.Declared::name,
                        TraceRecorder.Declared::value, TraceRecorder.Declared::type,
                        TraceRecorder.Declared::parameter)
                .containsExactlyInAnyOrder(
                        tuple(Instrument.ROOT_FRAME, "total", null, null, false),
                        tuple(rows.get(0), "label", "row", "string", true),
                        tuple(rows.get(0), "sep", "=", "string", true),
                        tuple(rows.get(0), "seen", null, null, false),
                        tuple(rows.get(1), "label", "row", "string", true),
                        tuple(rows.get(1), "sep", "=", "string", true),
                        tuple(rows.get(1), "seen", null, null, false));
        assertThat(recorder.captures()).extracting(TraceRecorder.Capture::name).containsExactly("key", "key");
    }

    /// A declaration that starts with something in it is shown by what it holds, never read as
    /// text, which a collection has no form as: a lookup map declared with entries, watched, runs
    /// as it does unwatched (design 58 step 4's review).
    @Test
    void aWatchedRunShowsADeclaredMapByWhatItHolds() {
        final String project = """
                {"name": "lookup", "version": 5,
                 "source": {"buffer-size": 2000, "ignore-errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "declarations": [{"name": "months", "type": "map",
                                     "entries": [{"from": "Jan", "to": "01"}]}],
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                 "mode": "row"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                   "match": {"delimiter": {"delimiter": "\\n"}},
                   "body": [{"value-of": {"parts": [{"text": "x"}]}}]}]}
                """;
        final TraceRecorder recorder = new TraceRecorder();
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        final List<Message> messages = Run.stream(compile(project),
                new ByteArrayInputStream("a\n".getBytes(StandardCharsets.UTF_8)), new XmlByteSink(output),
                recorder, RunMode.NORMAL, Services.NONE);

        assertThat(messages).isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("x");
        assertThat(recorder.declared()).singleElement().satisfies(declared -> {
            assertThat(declared.name()).isEqualTo("months");
            assertThat(declared.type()).isEqualTo("map");
            assertThat(declared.value()).contains("Jan").contains("01");
        });
    }

    /// An unwatched run is told nothing of them: they are reported only where the run is traced.
    @Test
    void anUnwatchedRunIsToldNothingOfWhatTemplatesDeclare() {
        final List<String> told = new ArrayList<>();
        final Instrument positionsOnly = new Instrument() {
            @Override
            public void onDeclared(final long frameId, final String templateId, final String name,
                                   final TypedValue value, final boolean parameter) {
                told.add(name);
            }
        };

        Run.stream(compile(DECLARING), new ByteArrayInputStream("a\nb\n".getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(new ByteArrayOutputStream()), positionsOnly, RunMode.NORMAL, Services.NONE);

        assertThat(told).isEmpty();
    }

    // A streamed run of the input read once in order
    /// Decoded bytes are held as text is, so the run cannot tell them apart, and does not try: a
    /// payload decoded from base64 is read in the encoding the call names, which is what an
    /// encoding on a call is for (design 51 M24). Text the compile can see is refused there.
    @Test
    void decodedBytesAreReadInTheEncodingTheCallNames() {
        final String project = READ
                .replace("\"match\": \"source\",",
                        "\"match\": \"source\", \"declarations\": [{\"name\": \"payload\", \"type\": \"scalar\"}],")
                .replace("""
                        "body": [{"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],""",
                        """
                        "body": [{"decode": {"select": [{"parts": [{"text": "ewAiAG4AIgA6ADcAfQA="}]}],
                                             "codec": "base64", "name": "payload"}},
                                 {"read": {"format": "json",
                                  "select": [{"parts": [{"capture": {"var-id": "payload"}}]}],
                                  "encoding": "utf-16le",""");
        assertThat(project).contains("utf-16le").contains("payload");

        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.runWhole(compile(project),
                "x".getBytes(StandardCharsets.UTF_8), new XmlByteSink(output));

        assertThat(messages).isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("7");
    }

    /// A pattern that backtracks without end on a run of `a`s runs out of its step budget in the root
    /// level: the run ends with one fatal message naming the mode, after what it wrote before it, and
    /// nothing is thrown at its caller.
    @Test
    void aPatternOutOfStepsInTheRootLevelEndsTheRunWithAFatalNamingTheMode() {
        final Ran ran = stream(RUNAWAY, "ok\n" + "a".repeat(40) + "\nnever\n");

        assertThat(ran.output()).isEqualTo("[ok]");
        assertThat(ran.messages()).extracting(Message::severity).containsExactly(Severity.FATAL);
        assertThat(ran.messages().getFirst().text())
                .startsWith("A pattern in mode 'row' ran out of steps, and the run stopped: the search took more than");
    }

    /// The same in a level nested in a match: the innermost level says it, and the levels around it
    /// add nothing.
    @Test
    void aPatternOutOfStepsInANestedLevelEndsTheRunWithOneFatal() {
        final String nested = RUNAWAY
                .replace("\"name\": \"runaway\", \"mode\": \"row\"",
                        "\"name\": \"runaway\", \"mode\": \"in\"")
                .replace("""
                        {"text": "]"}]}}]}]}""", """
                        {"text": "]"}]}},
                                 {"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]},
                                                      "mode": "in"}}]}]}""");
        assertThat(nested).contains("\"mode\": \"in\"}}");

        final Ran ran = stream(nested, "ok\n" + "a".repeat(40) + "\nnever\n");

        assertThat(ran.output()).isEqualTo("[ok][" + "a".repeat(40) + "]");
        // The first line's nested level, which nothing in it matches, said so before
        assertThat(ran.messages()).extracting(Message::severity).containsExactly(Severity.ERROR, Severity.FATAL);
        assertThat(ran.messages().getLast().text())
                .startsWith("A pattern in mode 'in' ran out of steps, and the run stopped: the search took more than");
    }

    /// The default mode is named as such, and the run ends though errors are ignored: running out of
    /// steps is not an error in the input.
    @Test
    void aPatternOutOfStepsInTheDefaultModeEndsTheRunUnderIgnoreErrors() {
        final String project = RUNAWAY.replace(", \"mode\": \"row\"", "")
                .replace("\"ignore-errors\": false", "\"ignore-errors\": true");
        assertThat(project).doesNotContain("\"row\"").contains("\"ignore-errors\": true");

        final Ran ran = stream(project, "ok\n" + "a".repeat(40) + "\nnever\n");

        assertThat(ran.output()).isEqualTo("[ok]");
        assertThat(ran.messages()).extracting(Message::severity).containsExactly(Severity.FATAL);
        assertThat(ran.messages().getFirst().text())
                .startsWith("A pattern in the default mode ran out of steps, and the run stopped: ");
    }

    /// Under lax, a pattern can run out of steps searching past the cursor as well as asked at it.
    @Test
    void aPatternOutOfStepsSearchingUnderLaxEndsTheRun() {
        final String project = RUNAWAY.replace("\"mode\": \"row\"}}",
                "\"mode\": \"row\", \"dispatch\": \"lax\"}}");
        // The line template dropped, so nothing wins at the cursor and the runaway searches
        final String line = ",\n  {\"id\": \"00000000-0000-0000-0000-000000000003\"";
        final String alone = project.substring(0, project.indexOf(line)) + "]}";
        assertThat(alone).contains("\"dispatch\": \"lax\"").doesNotContain("\"line\"");

        final Ran ran = stream(alone, "-" + "a".repeat(40) + "\n");

        assertThat(ran.output()).isEmpty();
        assertThat(ran.messages()).extracting(Message::severity).containsExactly(Severity.FATAL);
        assertThat(ran.messages().getFirst().text())
                .startsWith("A pattern in mode 'row' ran out of steps, and the run stopped: ");
    }

    /// A pattern a record's template runs is said of the records' mode, not of the level that
    /// handed the records on.
    @Test
    void aPatternOutOfStepsInARecordLevelNamesTheRecordsMode() {
        final String project = READ.replace("""
                "body": [{"value-of": {"parts": [{"capture": {"label": "n"}}]}}]}]}""", """
                "body": [{"value-of": {"parts": [{"capture": {"label": "n"}}]}},
                         {"if": {"test": {"matches": {"select": {"parts": [{"text": "AS"}]},
                                                      "pattern": "(a+)+b\\\\1"}},
                                 "then": [{"value-of": {"parts": [{"text": "!"}]}}]}}]}]}"""
                .replace("AS", "a".repeat(40)));
        assertThat(project).contains("matches");

        final Ran ran = stream(project, RECORDS);

        assertThat(ran.output()).isEqualTo("1");
        assertThat(ran.messages()).extracting(Message::severity).containsExactly(Severity.FATAL);
        assertThat(ran.messages().getFirst().text())
                .startsWith("A pattern in mode 'records' ran out of steps, and the run stopped: ");
    }

    /// A pattern run outside any level, by a condition in the document's own body, ends the run the
    /// same way, with no mode to name.
    @Test
    void aPatternOutOfStepsOutsideALevelEndsTheRunWithAFatal() {
        final String project = """
                {"name": "runaway", "version": 5,
                 "source": {"buffer-size": 200, "ignore-errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"value-of": {"parts": [{"text": "before"}]}},
                            {"if": {"test": {"matches": {"select": {"parts": [{"text": "AS"}]},
                                                         "pattern": "(a+)+b\\\\1"}},
                                    "then": [{"value-of": {"parts": [{"text": "!"}]}}]}}]}]}
                """.replace("AS", "a".repeat(40));

        final Ran ran = stream(project, "x");

        assertThat(ran.output()).isEqualTo("before");
        assertThat(ran.messages()).extracting(Message::severity).containsExactly(Severity.FATAL);
        assertThat(ran.messages().getFirst().text())
                .startsWith("A pattern ran out of steps, and the run stopped: the search took more than");
    }

    /// A collection held in a collection is seen only as the run reaches it: read as a scalar, as
    /// a number, a fold's member or text, it ends the run with a FATAL, never an exception out of
    /// the run, and never passes on as absent (55/C27).
    @Test
    void aCollectionReachedThroughDataAndReadAsAScalarEndsTheRunWithAFatal() {
        final String entry = "{\"parts\": [{\"get\": {\"of\": \"l\", \"key\": 1}}]}";
        final String item = "{\"parts\": [{\"capture\": {\"var-id\": \"v\", \"group\": 0}}]}";
        final List<String> reads = List.of(
                "{\"add\": {\"select\": [" + entry + ", " + entry + "]}}",
                "{\"round\": {\"select\": [" + entry + "]}}",
                "{\"value-of\": {\"parts\": [{\"sum\": {\"of\": \"l\"}}]}}",
                "{\"for-each\": {\"select\": \"l\", \"as\": \"v\", \"body\": [{\"add\": {\"select\": ["
                + item + ", " + item + "]}}]}}",
                "{\"value-of\": " + entry + "}");
        for (final String read : reads) {
            final String project = """
                    {"name": "nested", "version": 5,
                     "source": {"buffer-size": 200, "ignore-errors": false, "encoding": "utf-8"},
                     "templates": [
                      {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                       "declarations": [{"name": "l", "type": "list"}, {"name": "l2", "type": "list"}],
                       "body": [
                        {"append": {"name": "l2", "select": {"parts": [{"text": "1"}]}}},
                        {"append": {"name": "l", "select": {"parts": [{"capture": {"var-id": "l2", "group": 0}}]}}},
                        {"value-of": {"parts": [{"text": "before"}]}},
                        READ,
                        {"value-of": {"parts": [{"text": "after"}]}}]}]}
                    """.replace("READ", read);

            final Ran ran = stream(project, "x");

            assertThat(ran.output()).as(read).isEqualTo("before");
            assertThat(ran.messages()).as(read).extracting(Message::severity).containsExactly(Severity.FATAL);
            assertThat(ran.messages().getFirst().text()).as(read)
                    .matches("Reading a value: A list has no (number|integer|text|byte) form; read an entry");
        }
    }

    private static Ran stream(final String project, final String input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Run.stream(compile(project),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, Services.NONE);
        return new Ran(output.toString(StandardCharsets.UTF_8), messages);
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

    /// An input read once in order that counts what is taken of it. A plain stream, whose every way
    /// of reading, skipping or transferring goes through the two reads counted here.
    private static final class Unread extends InputStream {

        private final byte[] bytes;
        private int at;
        private int read;

        private Unread(final byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public int read() {
            if (at == bytes.length) {
                return -1;
            }
            read++;
            return bytes[at++] & 0xFF;
        }

        @Override
        public int read(final byte[] into, final int offset, final int length) {
            if (length == 0) {
                return 0;
            }
            if (at == bytes.length) {
                return -1;
            }
            final int taken = Math.min(length, bytes.length - at);
            System.arraycopy(bytes, at, into, offset, taken);
            at += taken;
            read += taken;
            return taken;
        }
    }
}
