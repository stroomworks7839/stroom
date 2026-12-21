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
import stroom.shapeshifter.engine.fixture.FakeFormat;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.WholeStream;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.report.TraceRecorder;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// A level of records read on a dispatch (design 42 §3, design 50 §15), run over a test reader of
/// fixed records. Each configuration is compiled with a `json` format whose reader is the test's,
/// registered for the compile: the route each mode's paths pick names the reader it gets.
class TestLevel {

    private static final String ROW = "{\"value-of\": {\"parts\": [{\"text\": \"[\"}, "
                                      + "{\"capture\": {\"label\": \"name\"}}, {\"text\": \":\"}, "
                                      + "{\"capture\": {\"label\": \"age\"}}, {\"text\": \"]\"}]}}";

    // Each line's JSON read by the JSON format itself, each of its fields dispatched into mode
    // `values`, whose templates are those given (design 51 M19)
    private static final String VALUES = """
            {"name": "values", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                 "name": "rows"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "rows"}}]}, "mode": "rows"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "rows", "match": "path",
               "body": [
                {"apply-templates": {"select": {"parts": [{"capture": {"label": "n"}}]}, "mode": "values"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"label": "s"}}]}, "mode": "values"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"label": "b"}}]}, "mode": "values"}}]},
              TEMPLATES]}
            """;

    // A value template's match, taking integers alone
    private static final String INTEGER = "{\"value\": {\"type\": \"integer\"}}";

    /// A byte template in mode `words` writing each word it finds.
    private static final String WORD = """
            {"id": "00000000-0000-0000-0000-000000000097", "name": "word", "mode": "words",
             "match": {"regex": {"pattern": "[a-z0-9]+"}},
             "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}""";

    @Test
    void eachRecordIsAMatchAndItsFieldsAreTheGroups() {
        final Reader reader = new Reader(
                record(0, 4, null, utf8("ann"), new TypedValue.Integer(7)),
                record(4, 8, null, utf8("bob"), new TypedValue.Integer(9)));
        final Ran ran = runWhole(config(template("people", ROW, "")), Map.of("people", reader), "....");

        assertThat(ran.output()).isEqualTo("[ann:7][bob:9]");
        assertThat(ran.messages()).isEmpty();
        assertThat(reader.opened).containsExactly("0..4");
    }

    @Test
    void aRecordWithNoImageStillRunsItsBody() {
        // A container's or a columnar file's record has no bytes that are it (ruling 2): group 0
        // absent, its fields all the same.
        final Reader reader = new Reader(
                record(Records.NOWHERE, Records.NOWHERE, null, utf8("ann"), new TypedValue.Integer(7)));
        final Ran ran = runWhole(config(template("people", ROW, "")), Map.of("people", reader), "x");

        assertThat(ran.output()).isEqualTo("[ann:7]");
    }

    @Test
    void anAbsentFieldIsAnAbsentGroup() {
        final Reader reader = new Reader(record(0, 1, null, utf8("ann"), null));
        final Ran ran = runWhole(config(template("people", ROW, "")), Map.of("people", reader), "x");

        assertThat(ran.output()).isEqualTo("[ann:]");
    }

    @Test
    void maxMatchStopsAskingForRecords() {
        final Reader reader = new Reader(
                record(0, 1, null, utf8("a"), null),
                record(1, 2, null, utf8("b"), null),
                record(2, 3, null, utf8("c"), null));
        final Ran ran = runWhole(config(template("people", ROW, ", \"match_limits\": {\"max_match\": 2}")),
                Map.of("people", reader), "abc");

        assertThat(ran.output()).isEqualTo("[a:][b:]");
        assertThat(reader.asked).isEqualTo(2);
    }

    @Test
    void onlyMatchAndMinMatchCountRecords() {
        final Reader reader = new Reader(
                record(0, 1, null, utf8("a"), null),
                record(1, 2, null, utf8("b"), null));
        final Ran ran = runWhole(config(template("people", ROW,
                        ", \"match_limits\": {\"min_match\": 3, \"only_match\": [2]}")),
                Map.of("people", reader), "ab");

        assertThat(ran.output()).isEqualTo("[b:]");
        assertThat(ran.messages()).extracting(Message::text)
                .containsExactly("Expression 'people' did not match the required number of times (match count: 2)");
    }

    @Test
    void aReadersStructuredFieldIsCopiedWhenItIsCaptured() {
        // The reader fills one map for every record, as a reader reusing its maps would. The
        // first template keeps the first record's map, and the records the second template takes
        // then rebind the reader's map: what was kept is the configuration's own copy (design 42 §2).
        final TypedValue.Map shared = new TypedValue.Map();
        final Reader reader = new Reader(shared, "k", "a", "b", "c");
        final String keep = template("keep", "{\"text\": \"\"}", ", \"match_limits\": {\"max_match\": 1},"
                + " \"captures\": [{\"name\": \"seen\", \"select\": {\"label\": \"name\"}}]");
        final String show = template("show", "{\"value-of\": {\"parts\": [{\"get\": {\"of\": {\"parts\": "
                + "[{\"get\": {\"of\": \"seen\", \"key\": 1}}]}, \"key\": \"k\"}}]}}", "");
        final Ran ran = runWhole(declaring("{\"name\": \"seen\", \"type\": \"list\"}", keep, show),
                Map.of("people", reader), "x");

        assertThat(ran.messages()).isEmpty();
        // Not "bc": the second and third records rebound the reader's map after it was kept
        assertThat(ran.output()).isEqualTo("aa");
    }

    @Test
    void anUnreadableRecordIsSkippedWithAnErrorUnderTheGate() {
        final Reader reader = new Reader(
                record(0, 1, null, utf8("a"), null),
                Reader.UNREADABLE_RECORD,
                record(2, 3, null, utf8("c"), null));
        final Ran ran = runWhole(config(template("people", ROW, ", \"ignore_errors\": true")),
                Map.of("people", reader), "abc");

        assertThat(ran.output()).isEqualTo("[a:][c:]");
        assertThat(ran.messages()).containsExactly(
                new Message(Severity.ERROR, "Template 'people' could not read a record: a broken record"));
    }

    @Test
    void anUnreadableRecordEndsTheRunWithoutTheGate() {
        final Reader reader = new Reader(
                record(0, 1, null, utf8("a"), null),
                Reader.UNREADABLE_RECORD,
                record(2, 3, null, utf8("c"), null));
        final Ran ran = runWhole(config(template("people", ROW, "")), Map.of("people", reader), "abc");

        assertThat(ran.output()).isEqualTo("[a:]");
        assertThat(ran.messages()).containsExactly(
                new Message(Severity.FATAL, "Template 'people' could not read a record: a broken record"));
    }

    @Test
    void anEaterRunsItsBodyAndCountsNothing() {
        final Reader reader = new Reader(
                record(0, 1, null, utf8("a"), null),
                record(1, 2, null, utf8("b"), null));
        final Ran ran = runWhole(config(template("people", ROW,
                        ", \"consume\": true")),
                Map.of("people", reader), "ab");

        assertThat(ran.output()).isEqualTo("[a:][b:]");
    }

    @Test
    void aStreamedRunHandsTheReaderTheWholeInput() {
        // A document that reads its input holds it whole until the input is a stream read in
        // order (design 50 phase 3), however small the configuration's buffer.
        final Reader reader = new Reader(record(0, 6, null, utf8("a"), null));
        final CompiledProject compiled = compile(config(template("people", ROW, "")), Map.of("people", reader));
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(compiled, new ByteArrayInputStream("abcdef".getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(output));

        assertThat(reader.opened).containsExactly("0..6");
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("[a:]");
    }

    @Test
    void aWatchedRunPlacesEachRecordWhereTheReaderSaysItIs() {
        final byte[] input = "annbob".getBytes(StandardCharsets.UTF_8);
        final Reader reader = new Reader(
                record(0, 3, Reader.SLICE, utf8("ann"), null),
                record(3, 6, Reader.SLICE, utf8("bob"), null),
                record(Records.NOWHERE, Records.NOWHERE, null, utf8("cat"), null));
        final TraceRecorder trace = new TraceRecorder();
        final CompiledProject compiled = compile(config(template("people", ROW, "")), Map.of("people", reader));
        Shapeshifter.runWhole(compiled, input, new XmlByteSink(new ByteArrayOutputStream()), trace);

        assertThat(trace.frames()).extracting(TraceRecorder.Frame::inputOffset, TraceRecorder.Frame::inputLength,
                        TraceRecorder.Frame::matchIndex)
                .containsExactly(
                        tuple(0L, 3, 1),
                        tuple(3L, 3, 2),
                        tuple(Instrument.UNLOCATABLE, 0, 3));
        assertThat(trace.groups()).filteredOn(group -> group.index() == 1)
                .extracting(TraceRecorder.Group::name)
                .containsOnly("name");
        // Each reading of a record is an attempt, placed in the document where the reader says.
        assertThat(trace.attempts()).extracting(TraceRecorder.Attempt::inputOffset,
                        TraceRecorder.Attempt::contentOffset)
                .containsExactly(
                        tuple(0L, 0),
                        tuple(3L, 3),
                        tuple(Instrument.UNLOCATABLE, Instrument.NOT_A_SLICE));
    }

    /// A record template that counts its parent's matches and is not at this one is no candidate: it is
    /// not tried, so no attempt of it is traced, as none is of a byte template the parent's count keeps
    /// out (design 51 §11.4 4c-1).
    @Test
    void aTemplateNotAtItsParentsPlaceIsNotTraced() {
        final Reader reader = new Reader(
                record(0, 1, null, utf8("a"), null),
                record(1, 2, null, utf8("b"), null));
        final TraceRecorder trace = new TraceRecorder();
        final CompiledProject compiled = compile(config(
                template("elsewhere", ROW, ", \"match_limits\": {\"only_match\": [2], \"of\": \"parent\"}"),
                template("people", ROW, "")), Map.of("people", reader));
        Shapeshifter.runWhole(compiled, "ab".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream()), trace);

        assertThat(trace.attempts()).extracting(TraceRecorder.Attempt::templateId)
                .containsExactly(id("people"), id("people"));
    }

    /// Nor is its minimum judged there: a template the parent's count keeps out has no minimum to fall
    /// short of, in a mode of records as in one of bytes; and the record no template took is reported.
    @Test
    void aTemplateNotAtItsParentsPlaceHasNoMinimumThere() {
        final Reader reader = new Reader(
                record(0, 1, null, utf8("a"), null),
                record(1, 2, null, utf8("b"), null));
        final Ran ran = runWhole(config(template("elsewhere", ROW,
                ", \"match_limits\": {\"min_match\": 1, \"only_match\": [2], \"of\": \"parent\"}")),
                Map.of("people", reader), "ab");

        assertThat(ran.messages()).extracting(Message::text)
                .containsExactly("No template in mode 'records' took 2 records, the first of them record 1");
    }

    @Test
    void aRecordPastTwoGibibytesIsPlacedThere() {
        // A stream read forward may pass 2 GiB (design 50 step 3a): its records are placed where
        // the reader says, in no array, and a reader stuck there is named stuck there.
        final long far = 3L << 30;
        final Fixed stuck = new Fixed(far + 10, far + 10, null);
        final Reader reader = new Reader(
                record(far, far + 3, null, utf8("ann"), null),
                stuck,
                stuck);
        reader.unreadable(stuck);
        final TraceRecorder trace = new TraceRecorder();
        final CompiledProject compiled = compile(config(template("people", ROW, ", \"ignore_errors\": true")),
                Map.of("people", reader));
        final List<Message> messages = Shapeshifter.runWhole(compiled, "abc".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream()), trace);

        assertThat(trace.frames()).extracting(TraceRecorder.Frame::inputOffset, TraceRecorder.Frame::inputLength,
                        TraceRecorder.Frame::contentOffset)
                .containsExactly(tuple(far, 3, Instrument.NOT_A_SLICE));
        assertThat(trace.attempts()).extracting(TraceRecorder.Attempt::inputOffset,
                        TraceRecorder.Attempt::contentOffset)
                .contains(tuple(far, Instrument.NOT_A_SLICE));
        assertThat(messages).last().isEqualTo(new Message(Severity.ERROR,
                "Mode 'records' could not read past a record that cannot be read: its reader stays where it is,"
                + " so no more is read."));
    }

    @Test
    void aRecordBeforeItsRegionLiesInNoArray() {
        // An offset below 0 is a reader's fault, an int that wrapped: the record is no slice of
        // the input, wherever the offset would take it.
        final Reader reader = new Reader(record(-5, -2, null, utf8("ann"), null));
        final TraceRecorder trace = new TraceRecorder();
        final CompiledProject compiled = compile(config(template("people", ROW, "")), Map.of("people", reader));
        Shapeshifter.runWhole(compiled, "abc".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream()), trace);

        assertThat(trace.attempts()).extracting(TraceRecorder.Attempt::contentOffset)
                .containsExactly(Instrument.NOT_A_SLICE);
    }

    @Test
    void whatARecordDispatchesIsPlacedFromTheRecord() {
        // Each record's image is its bytes in the input, and its body hands the image to a byte
        // mode: what matches there lies within the record, so the second record's word is at 3.
        final byte[] input = "annbob".getBytes(StandardCharsets.UTF_8);
        final Reader reader = new Reader(
                record(0, 3, Reader.SLICE, utf8("ann"), null),
                record(3, 6, Reader.SLICE, utf8("bob"), null));
        final TraceRecorder trace = watch(reader, input);

        assertThat(trace.frames()).filteredOn(frame -> frame.depth() == 1)
                .extracting(TraceRecorder.Frame::inputOffset, TraceRecorder.Frame::contentOffset)
                .containsExactly(tuple(0L, 0), tuple(3L, 0));
    }

    @Test
    void aSerialisedImageIsCarriedNotPlaced() {
        // A reader's own serialisation of a record is no part of the input: the frame carries its
        // bytes, and nothing beneath it is placed in the input.
        final byte[] input = "annbob".getBytes(StandardCharsets.UTF_8);
        final Reader reader = new Reader(record(0, 6, utf8("ann"), utf8("ann"), null));
        final TraceRecorder trace = watch(reader, input);

        final TraceRecorder.Frame recordFrame = trace.frames().getFirst();
        assertThat(recordFrame.inputOffset()).isZero();
        assertThat(recordFrame.contentOffset()).isEqualTo(Instrument.NOT_A_SLICE);
        assertThat(trace.contents().get(recordFrame.id())).isEqualTo("ann".getBytes(StandardCharsets.UTF_8));
        assertThat(trace.frames()).filteredOn(frame -> frame.depth() == 1)
                .extracting(TraceRecorder.Frame::inputOffset)
                .containsExactly(Instrument.UNLOCATABLE);
    }

    @Test
    void aSerialisedImageNothingReadsIsNotMadeAndTheRecordIsShownWhereItLies() {
        // The template reads a label and never group 0, so the reader is told not to make the
        // image: the frame is placed where the reader says the record lies, and carries no content.
        final Reader reader = new Reader(record(0, 6, utf8("ann"), utf8("ann"), null));
        final TraceRecorder trace = new TraceRecorder();
        final CompiledProject compiled = compile(config(template("people", ROW, "")), Map.of("people", reader));
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.runWhole(compiled, "annbob".getBytes(StandardCharsets.UTF_8), new XmlByteSink(output), trace);

        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("[ann:]");
        final TraceRecorder.Frame recordFrame = trace.frames().getFirst();
        assertThat(recordFrame.inputOffset()).isZero();
        assertThat(recordFrame.inputLength()).isEqualTo(6);
        assertThat(trace.contents().get(recordFrame.id())).isEmpty();
    }

    @Test
    void aReaderIsHandedTheBytesAsTheyAreWhatLooksLikeAMarkIncluded() {
        // A length of 32,639 as a varint begins FF FE, which is UTF-16's mark; and three bytes
        // that are UTF-8's are the format's to read or not. Neither is the run's to strip or refuse.
        for (final byte[] input : List.of(new byte[]{(byte) 0xFF, (byte) 0xFE, 0x01, 0x02},
                new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 0x61, 0x62})) {
            final Reader reader = new Reader(record(0, input.length, null, utf8("a"), null));
            final CompiledProject compiled = compile(config(template("people", ROW, "")), Map.of("people", reader));
            final ByteArrayOutputStream output = new ByteArrayOutputStream();
            final List<Message> messages = Shapeshifter.runWhole(compiled, input, new XmlByteSink(output));

            assertThat(messages).isEmpty();
            assertThat(reader.opened).containsExactly("0.." + input.length);
            assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("[a:]");
        }
    }

    @Test
    void aReaderThatStopsMovingStopsTheLevel() {
        // Under the gate an unreadable record is skipped and the next asked for; a reader that
        // answers so again at the same place has not moved, and asking it a thousand times more
        // would say the same thing a thousand times.
        final Fixed[] stuck = new Fixed[1000];
        Arrays.fill(stuck, Reader.UNREADABLE_RECORD);
        final Reader reader = new Reader(stuck);
        final Ran ran = runWhole(config(template("people", ROW, ", \"ignore_errors\": true")),
                Map.of("people", reader), "abc");

        assertThat(ran.messages()).containsExactly(
                new Message(Severity.ERROR, "Template 'people' could not read a record: a broken record"),
                new Message(Severity.ERROR,
                        "Mode 'records' could not read past a record that cannot be read: its reader stays where"
                        + " it is, so no more is read."));
        assertThat(reader.asked).isEqualTo(2);
    }

    @Test
    void theRecordsAreClosedHoweverTheReadingEnds() {
        final Reader limited = new Reader(
                record(0, 1, null, utf8("a"), null),
                record(1, 2, null, utf8("b"), null));
        runWhole(config(template("people", ROW, ", \"match_limits\": {\"max_match\": 1}")),
                Map.of("people", limited), "ab");
        final Reader aborted = new Reader(Reader.UNREADABLE_RECORD, record(1, 2, null, utf8("b"), null));
        final Ran ran = runWhole(config(template("people", ROW, "")), Map.of("people", aborted), "ab");

        assertThat(limited.closed).isEqualTo(1);
        assertThat(ran.messages()).extracting(Message::severity).containsExactly(Severity.FATAL);
        assertThat(aborted.closed).isEqualTo(1);
    }

    // ---- dispatching from a body (design 42 step 0c) ----

    @Test
    void aBodyHandsBytesToAFormat() {
        // Each line of the input is opened by the reader, as the input is at the root.
        final Reader reader = new Reader(record(0, 2, null, utf8("a"), null));
        final String line = """
                {"id": "%s", "name": "line", "mode": "lines",
                 "match": {"regex": {"pattern": "[a-z]+\\n?"}},
                 "body": [%s]}""".formatted(id("line"), called("records", "{\"group\": 0}"));
        final Ran ran = runWhole(rooted("lines", line, template("people", ROW, "")),
                Map.of("people", reader), "ab\ncd\n");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("[a:][a:]");
        assertThat(reader.opened).containsExactly("0..3", "0..3");
    }

    @Test
    void aProblemInContentHandedOnSaysWhereTheContentStarts() {
        // The reader places its problem in the line it was handed: the first line is the input
        // from its start, and needs no more; the second starts at byte 3.
        final Reader reader = new Reader(Reader.UNREADABLE_RECORD);
        final String line = """
                {"id": "%s", "name": "line", "mode": "lines",
                 "match": {"regex": {"pattern": "[a-z]+\\n?"}},
                 "body": [%s]}""".formatted(id("line"), called("records", "{\"group\": 0}"));
        final Ran ran = runWhole(rooted("lines", line, template("people", ROW, ", \"ignore_errors\": true")),
                Map.of("people", reader), "ab\ncd\n");

        assertThat(ran.messages()).containsExactly(
                new Message(Severity.ERROR, "Template 'people' could not read a record: a broken record"),
                new Message(Severity.ERROR, "Template 'people' could not read a record: a broken record; "
                                            + "the content starts at input byte 3"));
    }

    @Test
    void aReadersListIsHandedToRecordsOneElementEach() {
        final TypedValue.List items = new TypedValue.List();
        items.append(item("a1", 1));
        items.append(item("b2", 2));
        final Reader reader = new Reader(record(Records.NOWHERE, Records.NOWHERE, null, utf8("ann"), items));
        final Ran ran = runWhole(config(template("people", dispatch("items", "{\"label\": \"age\"}"), ""), ITEM),
                Map.of("people", reader), "x");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("a1=1;b2=2;");
    }

    @Test
    void aMapIsHandedToRecordsAsOne() {
        final Reader reader = new Reader(record(Records.NOWHERE, Records.NOWHERE, null, utf8("ann"), item("c3", 3)));
        final Ran ran = runWhole(config(template("people", dispatch("items", "{\"label\": \"age\"}"), ""), ITEM),
                Map.of("people", reader), "x");

        assertThat(ran.output()).isEqualTo("c3=3;");
    }

    @Test
    void aValueThatIsNotAMapIsARecordThatCannotBeRead() {
        final TypedValue.List items = new TypedValue.List();
        items.append(item("a1", 1));
        items.append(utf8("loose"));
        items.append(item("b2", 2));
        final Reader gated = new Reader(record(Records.NOWHERE, Records.NOWHERE, null, utf8("ann"), items));
        final String apply = dispatch("items", "{\"label\": \"age\"}")
                .replace("\"mode\"", "\"ignore_errors\": true, \"mode\"");
        final Ran skipped = runWhole(config(template("people", apply, ""), ITEM), Map.of("people", gated), "x");

        assertThat(skipped.output()).isEqualTo("a1=1;b2=2;");
        assertThat(skipped.messages()).containsExactly(new Message(Severity.ERROR,
                "Template 'item' could not read a record: value 2 is a scalar, not a map"));

        final Reader ungated = new Reader(record(Records.NOWHERE, Records.NOWHERE, null, utf8("ann"), items));
        final Ran ended = runWhole(config(template("people", dispatch("items", "{\"label\": \"age\"}"), ""), ITEM),
                Map.of("people", ungated), "x");

        assertThat(ended.output()).isEqualTo("a1=1;");
        assertThat(ended.messages()).containsExactly(new Message(Severity.FATAL,
                "Template 'item' could not read a record: value 2 is a scalar, not a map"));
    }

    @Test
    void aCollectionHandedToAFormatHasNoBytesToRead() {
        // Without the gate the run ends, as a record a reader cannot read ends it; under it an
        // error, and the level beneath is never opened. (An empty list read from a group is
        // absent, as an empty group of bytes is, so it hands nothing and says nothing.)
        final TypedValue.List items = new TypedValue.List();
        items.append(item("a1", 1));
        final Reader inner = new Reader(record(0, 1, null, utf8("never"), null));
        final String innerTemplate = template("inner", ROW, "").replace("\"mode\": \"records\"", "\"mode\": \"inner\"")
                .replace("\"path\": \"people\"", "\"path\": \"inner\"");

        final Ran ended = runWhole(config(template("people", called("inner", "{\"label\": \"age\"}"), ""),
                        innerTemplate),
                Map.of("people", new Reader(record(Records.NOWHERE, Records.NOWHERE, null, utf8("ann"), items)),
                        "inner", inner), "x");
        assertThat(ended.messages()).containsExactly(new Message(Severity.FATAL,
                "Mode 'inner' is handed what is read as json, and was handed a list, which has no bytes to read"));

        final String gated = called("inner", "{\"label\": \"age\"}")
                .replace("\"mode\"", "\"ignore_errors\": true, \"mode\"");
        final Ran skipped = runWhole(config(template("people", gated, ""), innerTemplate),
                Map.of("people", new Reader(record(Records.NOWHERE, Records.NOWHERE, null, utf8("ann"), items)),
                        "inner", inner), "x");
        assertThat(skipped.messages()).containsExactly(new Message(Severity.ERROR,
                "Mode 'inner' is handed what is read as json, and was handed a list, which has no bytes to read"));
        assertThat(inner.opened).isEmpty();
    }

    @Test
    void aCollectionHandedToAReadersCallHasNoBytesToRead() {
        // A reader's call keeps a collection it is handed, for its dispatch to say what a read on
        // the dispatch says of one (design 51 step 3b)
        final TypedValue.List items = new TypedValue.List();
        items.append(item("a1", 1));
        final Reader inner = new Reader(record(0, 1, null, utf8("never"), null));
        final String innerTemplate = template("inner", ROW, "").replace("\"mode\": \"records\"", "\"mode\": \"inner\"")
                .replace("\"path\": \"people\"", "\"path\": \"inner\"");

        final Ran ended = runWhole(config(template("people", called("inner", "{\"label\": \"age\"}"), ""),
                        innerTemplate),
                Map.of("people", new Reader(record(Records.NOWHERE, Records.NOWHERE, null, utf8("ann"), items)),
                        "inner", inner), "x");

        assertThat(ended.messages()).containsExactly(new Message(Severity.FATAL,
                "Mode 'inner' is handed what is read as json, and was handed a list, which has no bytes to read"));
        assertThat(inner.opened).isEmpty();
    }

    @Test
    void aNamedTemplateInAModeOfRecordsReadsNothing() {
        // A named template may sit in any mode, and an apply hands the level every template in
        // its mode: the record template reads, and the named one is passed over.
        final TypedValue.List items = new TypedValue.List();
        items.append(item("a1", 1));
        final String helper = """
                {"id": "00000000-0000-0000-0000-000000000098", "name": "helper", "mode": "items",
                 "body": [{"text": "!"}]}""";
        final Ran ran = runWhole(config(template("people", dispatch("items", "{\"label\": \"age\"}"), ""),
                        helper, ITEM),
                Map.of("people", new Reader(record(Records.NOWHERE, Records.NOWHERE, null, utf8("ann"), items))), "x");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("a1=1;");
    }

    @Test
    void aNamedTemplateListedFirstInAModeAReadReachesReadsNothing() {
        // A read is offered to its mode's templates, a named one among them where it shares the
        // mode: listed first, it is passed over, and the path template still takes every record.
        final String helper = """
                {"id": "00000000-0000-0000-0000-000000000098", "name": "helper", "mode": "records",
                 "body": [{"text": "!"}]}""";
        final Ran ran = runWhole(config(helper, template("people", ROW, "")),
                Map.of("people", new Reader(record(0, 4, null, utf8("ann"), new TypedValue.Integer(7)))), "....");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("[ann:7]");
    }

    @Test
    void theDefaultModesRecordsSitBesideTheDocumentTemplate() {
        // The document's template is in the default mode too, and reads nothing there.
        final TypedValue.List items = new TypedValue.List();
        items.append(item("a1", 1));
        final String apply = "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": "
                             + "{\"label\": \"age\"}}]}}}";
        final String item = ITEM.replace("\"mode\": \"items\", ", "");
        final Ran ran = runWhole(config(template("people", apply, ""), item),
                Map.of("people", new Reader(record(Records.NOWHERE, Records.NOWHERE, null, utf8("ann"), items))), "x");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("a1=1;");
    }

    @Test
    void aRecordHandsItselfOnAsGroupZero() {
        // A record has no bytes, so its frame has no content: group 0 is the map, and handing it on
        // hands the map.
        final TypedValue.List items = new TypedValue.List();
        items.append(item("a1", 1));
        final String onward = """
                {"id": "00000000-0000-0000-0000-000000000097", "name": "item", "mode": "items", "match": "path",
                 "body": [%s]}""".formatted(dispatch("again", "{\"group\": 0}"));
        final String again = ITEM.replace("\"mode\": \"items\"", "\"mode\": \"again\"")
                .replace("000000000099", "000000000096");
        final Ran ran = runWhole(config(template("people", dispatch("items", "{\"label\": \"age\"}"), ""),
                        onward, again),
                Map.of("people", new Reader(record(Records.NOWHERE, Records.NOWHERE, null, utf8("ann"), items))), "x");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("a1=1;");
    }

    @Test
    void aWatchedRunOfRecordsPlacesNothingAndCarriesNoContent() {
        // Values are no part of the input: each record's frame is unplaced, its content none, its
        // fields reported by name, and its output measured as any frame's is.
        final TypedValue.List items = new TypedValue.List();
        items.append(item("a1", 1));
        items.append(item("b2", 2));
        final Reader reader = new Reader(record(Records.NOWHERE, Records.NOWHERE, null, utf8("ann"), items));
        final TraceRecorder trace = new TraceRecorder();
        final CompiledProject compiled = compile(
                config(template("people", dispatch("items", "{\"label\": \"age\"}"), ""), ITEM),
                Map.of("people", reader));
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.runWhole(compiled, "x".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(output), trace);

        assertThat(messages).isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("a1=1;b2=2;");
        assertThat(trace.frames()).filteredOn(frame -> frame.depth() == 1)
                .extracting(TraceRecorder.Frame::templateName, TraceRecorder.Frame::inputOffset,
                        TraceRecorder.Frame::contentOffset, TraceRecorder.Frame::matchIndex)
                .containsExactly(
                        tuple("item", Instrument.UNLOCATABLE, Instrument.NOT_A_SLICE, 1),
                        tuple("item", Instrument.UNLOCATABLE, Instrument.NOT_A_SLICE, 2));
        final Set<Long> itemFrames = trace.frames().stream()
                .filter(frame -> frame.depth() == 1)
                .map(TraceRecorder.Frame::id)
                .collect(Collectors.toSet());
        assertThat(trace.groups()).filteredOn(group -> itemFrames.contains(group.frameId()) && group.index() > 0)
                .extracting(TraceRecorder.Group::name, TraceRecorder.Group::contentOffset)
                .containsExactly(tuple("sku", Instrument.NOT_A_SLICE), tuple("qty", Instrument.NOT_A_SLICE),
                        tuple("sku", Instrument.NOT_A_SLICE), tuple("qty", Instrument.NOT_A_SLICE));
    }

    /// A record template in mode `items`, its fields the labels its body names.
    private static final String ITEM = """
            {"id": "00000000-0000-0000-0000-000000000099", "name": "item", "mode": "items", "match": "path",
             "body": [{"value-of": {"parts": [{"capture": {"label": "sku"}}, {"text": "="},
                                              {"capture": {"label": "qty"}}, {"text": ";"}]}}]}""";

    @Test
    void aReaderOpenedAgainWhileItReadsReadsEachRegionOnItsOwn() {
        // One reader serves two templates, and the first one's records hand their name to the
        // second's mode: the reader is opened again while its first reading is still open, and
        // each reading keeps its own place (the contract RecordReader states).
        final Reader reader = new Reader(
                record(0, 2, null, utf8("ann"), null),
                record(2, 4, null, utf8("bob"), null));
        final String inner = """
                {"id": "%s", "name": "inner", "mode": "inner",
                 "match": {"path": "inner"},
                 "body": [{"value-of": {"parts": [{"text": "<"}, {"capture": {"label": "name"}}, {"text": ">"}]}}]}"""
                .formatted(id("inner"));
        final String handOn = called("inner", "{\"label\": \"name\"}");
        final Ran ran = runWhole(config(template("people", ROW + ", " + handOn, ""),
                        inner),
                Map.of("people", reader, "inner", reader), "abcd");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("[ann:]<ann><bob>[bob:]<ann><bob>");
        assertThat(reader.opened).containsExactly("0..4", "0..3", "0..3");
    }

    @Test
    void aGroupHandedOnIsPlacedWhereItLies() {
        // Group 2 of `aaabb` lies at 3, and so does the word the next level finds in it: placed
        // from the match's start, it was put at 0.
        final TraceRecorder trace = watchBytes("aaabb", template("line", "(a+)(b+)", false, 2));

        assertThat(trace.frames()).filteredOn(frame -> frame.depth() == 1)
                .extracting(TraceRecorder.Frame::inputOffset)
                .containsExactly(3L);
    }

    @Test
    void anEatersGroupHandedOnIsPlacedWhereItLies() {
        // The eater wins at 2, after a word, and its group 2 lies at 3: an eater's body was placed
        // from the region's start rather than its own.
        final TraceRecorder trace = watchBytes("ab12", template("letters", "[a-z]+", false, 0),
                template("digits", "([0-9])([0-9])", true, 2));

        assertThat(trace.frames()).filteredOn(frame -> frame.depth() == 1)
                .extracting(TraceRecorder.Frame::inputOffset)
                .containsExactly(3L);
    }

    @Test
    void aFieldHandedOnFromARecordIsPlacedWhereItLies() {
        // The record lies at 0..6 and its field, a range of the same bytes, at 3..6.
        final Reader reader = new Reader(record(0, 6, Reader.SLICE, Reader.TAIL, null));
        final TraceRecorder trace = new TraceRecorder();
        final String handOn = dispatch("words", "{\"label\": \"name\"}");
        final CompiledProject compiled = compile(config(template("people", handOn, ""), WORD),
                Map.of("people", reader));
        Shapeshifter.runWhole(compiled, "annbob".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream()), trace);

        assertThat(trace.frames()).filteredOn(frame -> frame.depth() == 1)
                .extracting(TraceRecorder.Frame::inputOffset)
                .containsExactly(3L);
    }

    @Test
    void aFieldTheReaderMadeIsNotPlaced() {
        // A field in an array of its own, as a reader that decodes makes one, lies nowhere in
        // the input, so what is found in it is not placed at all, rather than placed wrongly.
        final Reader reader = new Reader(record(0, 6, Reader.SLICE, utf8("bob"), null));
        final TraceRecorder trace = new TraceRecorder();
        final String handOn = dispatch("words", "{\"label\": \"name\"}");
        final CompiledProject compiled = compile(config(template("people", handOn, ""), WORD),
                Map.of("people", reader));
        Shapeshifter.runWhole(compiled, "annbob".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream()), trace);

        assertThat(trace.frames()).filteredOn(frame -> frame.depth() == 1)
                .extracting(TraceRecorder.Frame::inputOffset)
                .containsExactly(Instrument.UNLOCATABLE);
    }

    private static TypedValue.Map item(final String sku, final long qty) {
        final TypedValue.Map item = new TypedValue.Map();
        item.put(TypedValue.of("sku"), TypedValue.of(sku));
        item.put(TypedValue.of("qty"), new TypedValue.Integer(qty));
        return item;
    }

    /// An apply-templates into `mode` of what the capture reference `capture` names.
    private static String dispatch(final String mode, final String capture) {
        return "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": " + capture + "}]}, "
               + "\"mode\": \"" + mode + "\"}}";
    }

    // A reader's call of JSON from a capture, its events bound to `events` and dispatched into a mode
    private static String called(final String mode, final String capture) {
        return "{\"call\": {\"function\": \"json\", \"select\": [{\"parts\": [{\"capture\": " + capture + "}]}],"
               + " \"name\": \"events\"}}, {\"apply-templates\": {\"select\":"
               + " {\"parts\": [{\"capture\": {\"var_id\": \"events\"}}]}, \"mode\": \"" + mode + "\"}}";
    }

    /// A configuration whose document hands its input to byte mode `rootMode`, reading nothing.
    private static String rooted(final String rootMode, final String... templates) {
        return document("", dispatch(rootMode, "{\"group\": 0}"), templates);
    }

    /// A watched whole-buffer run of a level whose records hand their image, `image()`, to a byte mode,
    /// `words`, whose template matches each word in it.
    private static TraceRecorder watch(final Reader reader, final byte[] input) {
        final String dispatch = "{\"apply-templates\": {\"select\": {\"parts\": [{\"function\": "
                                + "{\"name\": \"image\"}}]}, \"mode\": \"words\"}}";
        final String word = """
                {"id": "%s", "name": "word", "mode": "words",
                 "match": {"regex": {"pattern": "[a-z]+"}},
                 "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}""".formatted(id("word"));
        final TraceRecorder trace = new TraceRecorder();
        final CompiledProject compiled = compile(config(template("people", dispatch, ""), word),
                Map.of("people", reader));
        Shapeshifter.runWhole(compiled, input, new XmlByteSink(new ByteArrayOutputStream()), trace);
        return trace;
    }

    // ---- values (design 51 M19) ----

    @Test
    void aValueOfTheKindNamedIsTakenAndAnyOtherFallsToAValueOfAnyKind() {
        final Ran ran = runValues("{\"n\": 7, \"s\": \"seven\", \"b\": true}\n",
                valueTemplate("3", "whole", INTEGER, "int"), valueTemplate("4", "any", "\"value\"", "any"));

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("int:7;any:seven;any:true;");
    }

    @Test
    void aValueOfAnotherKindIsNotTaken() {
        // Only the number is an integer: the string and the boolean go untaken, and the strict
        // dispatch says so of each, as it does of bytes no template takes
        final Ran ran = runValues("{\"n\": 7, \"s\": \"seven\", \"b\": true}\n",
                valueTemplate("3", "whole", INTEGER, "int"));

        assertThat(ran.output()).isEqualTo("int:7;");
        assertThat(ran.messages()).extracting(Message::text).containsExactly(
                "Expressions failed to match all of the content. Unmatched: [seven]",
                "Expressions failed to match all of the content. Unmatched: [true]");
    }

    @Test
    void aValueIsTakenWholeOrNotAtAllOnceABytesTemplateHasEatenSomeOfIt() {
        // A byte template beside it eats the 1 of 123: what is left is no longer the value, so the
        // value template does not take it again, and the rest is said to be untaken
        final Ran ran = runValues("{\"n\": 123, \"s\": \"\", \"b\": \"\"}\n",
                """
                {"id": "00000000-0000-0000-0000-000000000003", "name": "one", "mode": "values",
                 "match": {"regex": {"pattern": "1"}}, "body": [{"text": "one;"}]}""",
                valueTemplate("4", "whole", INTEGER, "int"));

        assertThat(ran.output()).isEqualTo("one;");
        assertThat(ran.messages()).extracting(Message::text).containsExactly(
                "Expressions failed to match all of the content. Unmatched: [23]");
    }

    @Test
    void aValueIsNotTakenOnceABytesTemplateHasExcisedSomeOfItUnderAny() {
        // Under any, the 1 of 123 is cut out: what is left is no longer the value
        final Ran ran = runDispatched("{\"n\": 123, \"s\": \"\", \"b\": \"\"}\n", "any",
                """
                {"id": "00000000-0000-0000-0000-000000000003", "name": "one", "mode": "values",
                 "match": {"regex": {"pattern": "1"}}, "body": [{"text": "one;"}]}""",
                valueTemplate("4", "whole", INTEGER, "int"));

        assertThat(ran.output()).isEqualTo("one;");
    }

    // ---- the configuration and the run ----

    // A template of mode `values`, writing what it takes after its tag
    private static String valueTemplate(final String id, final String name, final String match, final String tag) {
        return """
                {"id": "00000000-0000-0000-0000-00000000000%s", "name": "%s", "mode": "values", "match": %s,
                 "body": [{"text": "%s:"}, {"value-of": {"parts": [{"capture": {"group": 0}}]}}, {"text": ";"}]}"""
                .formatted(id, name, match, tag);
    }

    // What a run of VALUES, its value templates those given, writes and says over the input, read
    // by the JSON format
    private static Ran runValues(final String input, final String... templates) {
        return runDispatched(input, "strict", templates);
    }

    // The same, each field dispatched as `dispatch` says
    private static Ran runDispatched(final String input, final String dispatch, final String... templates) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final String project = VALUES.replace("TEMPLATES", String.join(",\n", templates))
                .replace("\"mode\": \"values\"}}", "\"mode\": \"values\", \"dispatch\": \"" + dispatch + "\"}}");
        final CompiledProject compiled = Shapeshifter.compile(ProjectReader.read(project),
                FunctionRegistry.EMPTY, FormatRegistry.builder().register(new JsonFormat()).build());
        final List<Message> messages = Shapeshifter.runWhole(compiled, input.getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(output));
        return new Ran(output.toString(StandardCharsets.UTF_8), messages);
    }

    /// A byte template in mode `records` matching `pattern`, an eater where `eats`, whose body
    /// hands group `handed` to mode `words`.
    private static String template(final String name, final String pattern, final boolean eats, final int handed) {
        return """
                {"id": "%s", "name": "%s", "mode": "records", "consume": %s,
                 "match": {"regex": {"pattern": "%s"}},
                 "body": [%s]}""".formatted(id(name), name, eats, pattern,
                handed == 0 ? "" : dispatch("words", "{\"group\": " + handed + "}"));
    }

    /// A watched whole-buffer run of the byte templates given, beside [#WORD].
    private static TraceRecorder watchBytes(final String input, final String... templates) {
        final String[] all = Arrays.copyOf(templates, templates.length + 1);
        all[templates.length] = WORD;
        final TraceRecorder trace = new TraceRecorder();
        Shapeshifter.runWhole(compile(rooted("records", all), Map.of()), input.getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream()), trace);
        return trace;
    }

    /// A configuration whose document reads its whole input into mode `records` with the reader
    /// registered as `people`.
    private static String config(final String... templates) {
        return declaring("", templates);
    }

    /// The same, with the document declaring what `declarations` holds, which lasts the run.
    private static String declaring(final String declarations, final String... templates) {
        return document(declarations, called("records", "{\"group\": 0}"), templates);
    }

    /// A configuration whose document declares `declarations` and holds the one apply-templates `apply`.
    private static String document(final String declarations, final String apply, final String... templates) {
        return """
                {"name": "records", "version": 5,
                 "source": {"buffer_size": 4, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "declarations": [%s],
                   "body": [%s]},
                  %s]}
                """.formatted(declarations, apply, String.join(",\n", templates));
    }

    /// A path template in mode `records` at the route `people`, its fields `name` and `age`; `more` is
    /// added to its JSON object.
    private static String template(final String name, final String body, final String more) {
        return """
                {"id": "%s", "name": "%s", "mode": "records",
                 "match": {"path": "people"}%s,
                 "body": [%s]}""".formatted(id(name), name, more, body);
    }

    private static String id(final String name) {
        return "00000000-0000-0000-0000-" + String.format("%012d", Math.abs(name.hashCode()) % 1_000_000_000_000L);
    }

    private static Ran runWhole(final String json, final Map<String, RecordReader> readers, final String input) {
        final CompiledProject compiled = compile(json, readers);
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.runWhole(compiled, input.getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(output));
        return new Ran(output.toString(StandardCharsets.UTF_8), messages);
    }

    /// The configuration compiled with a `json` format that hands each read the reader named by
    /// the route its mode's paths pick, told whether a template it reads for reads group 0.
    private static CompiledProject compile(final String json, final Map<String, RecordReader> readers) {
        final FormatRegistry formats = FormatRegistry.builder()
                .register(new FakeFormat("json", (route, fields, image) -> {
                    final RecordReader reader = readers.get(route.text());
                    final List<String> told = fields.names();
                    return reader instanceof final Reader fixed
                            ? stream -> WholeStream.open(stream, (data, from, to) -> fixed.open(data, from, to, image,
                                    told))
                            : reader;
                }))
                .build();
        return Shapeshifter.compile(ProjectReader.read(json), FunctionRegistry.EMPTY, formats);
    }

    private static TypedValue utf8(final String text) {
        return TypedValue.utf8(text.getBytes(StandardCharsets.UTF_8));
    }

    private static Fixed record(final long start, final long end, final TypedValue image, final TypedValue... fields) {
        final TypedValue[] groups = new TypedValue[fields.length + 1];
        groups[0] = image;
        System.arraycopy(fields, 0, groups, 1, fields.length);
        return new Fixed(start, end, groups);
    }

    /// What a run wrote and said.
    private record Ran(String output, List<Message> messages) {

    }

    /// One record a test reader hands out, its groups as the reader fills them.
    private record Fixed(long start, long end, TypedValue[] groups) {

    }

    /// A reader of fixed records, which notes the regions it was opened on and how many records
    /// it was asked for.
    private static final class Reader implements RecordReader {

        private static final Fixed UNREADABLE_RECORD = new Fixed(0, 0, null);

        /// The fields a record's values are, in order: a template's fields are the labels it names, in
        /// the order it names them, so the reader puts each where it was told it.
        private static final List<String> FIELDS = List.of("name", "age");

        /// An image that is the record's bytes in the array the reader was opened on.
        private static final TypedValue SLICE = TypedValue.utf8(new byte[0]);

        /// A field that is the second half of the record's bytes in the array the reader was
        /// opened on.
        private static final TypedValue TAIL = TypedValue.utf8(new byte[0]);

        private final List<Fixed> records;
        private final List<String> opened = new ArrayList<>();
        private final List<Fixed> unreadable = new ArrayList<>();
        private int asked;
        private int closed;

        Reader(final Fixed... records) {
            this.records = List.of(records);
        }

        /// A reader whose every record's first field is `shared`, the one map, bound afresh to
        /// `key` and the next of `values`: what a reader reusing its maps hands out.
        Reader(final TypedValue.Map shared, final String key, final String... values) {
            this.records = Arrays.stream(values)
                    .map(value -> new Fixed(Records.NOWHERE, Records.NOWHERE,
                            new TypedValue[]{null, shared, TypedValue.of(key), TypedValue.of(value)}))
                    .toList();
        }

        /// Make a record of this reader's unreadable where it is read, placed where it says.
        void unreadable(final Fixed record) {
            unreadable.add(record);
        }

        @Override
        public Records open(final TypedValue.Stream stream) {
            return WholeStream.open(stream, (data, from, to) -> open(data, from, to, true, FIELDS));
        }

        /// A reading of a region, making each record's image only where it is wanted, as a reader
        /// is told to: an image that is the record's bytes costs nothing, and is given either way.
        /// A record's place is fixed in the array's terms, and said from the region's start.
        ///
        /// @param data  the bytes
        /// @param from  where the region starts
        /// @param to    where it ends, exclusive
        /// @param image whether the template reads group 0, and so wants an image made
        /// @param told  the fields the reader was told, by group from 1: each record's are [#FIELDS], put
        ///              where the reader was told them, and any other is a group in its own place
        /// @return the region's records
        Records open(final byte[] data, final int from, final int to, final boolean image, final List<String> told) {
            opened.add(from + ".." + to);
            return new Records() {

                private int next;
                private Fixed last;
                private TypedValue made;

                @Override
                public int next(final TypedValue[] groups) {
                    if (next >= records.size()) {
                        return END;
                    }
                    asked++;
                    last = records.get(next++);
                    if (last == UNREADABLE_RECORD || unreadable.contains(last)) {
                        return UNREADABLE;
                    }
                    Arrays.fill(groups, null);
                    if (last.groups().length == 4 && last.groups()[1] instanceof final TypedValue.Map map) {
                        map.put(last.groups()[2], last.groups()[3]);
                        groups[1] = map;
                        return RECORD;
                    }
                    System.arraycopy(last.groups(), 0, groups, 0, Math.min(groups.length, last.groups().length));
                    // A record's image is its own to say, and group 0 is the record, which this
                    // reader builds none of (design 52 F3)
                    made = groups[0];
                    groups[0] = null;
                    if (!image && made != SLICE) {
                        made = null;
                    }
                    if (made == SLICE) {
                        made = TypedValue.slice(data, (int) last.start(), (int) last.end(), Encoding.UTF_8);
                    }
                    final TypedValue[] values = last.groups();
                    for (int i = 1; i < groups.length && i <= told.size(); i++) {
                        final int at = FIELDS.indexOf(told.get(i - 1)) + 1;
                        if (at > 0) {
                            groups[i] = at < values.length ? values[at] : null;
                        }
                    }
                    for (int i = 1; i < groups.length; i++) {
                        if (groups[i] == TAIL) {
                            groups[i] = TypedValue.slice(data, (int) (last.start() + last.end()) / 2, (int) last.end(),
                                    Encoding.UTF_8);
                        }
                    }
                    return RECORD;
                }

                @Override
                public long start() {
                    return last.start() == NOWHERE ? NOWHERE : last.start() - from;
                }

                @Override
                public long end() {
                    return last.end() == NOWHERE ? NOWHERE : last.end() - from;
                }

                @Override
                public TypedValue image() {
                    return made;
                }

                @Override
                public void close() {
                    closed++;
                }

                @Override
                public String problem() {
                    return last == UNREADABLE_RECORD || unreadable.contains(last) ? "a broken record" : null;
                }
            };
        }
    }
}
