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

import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.TraceRecorder;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.match.FormatRegistry;
import stroom.shapeshifter.engine.match.RecordReader;
import stroom.shapeshifter.engine.match.Records;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// A level of native templates (design 42 §3, phase 0 step 0a), run over a test reader of fixed
/// records, since nothing in the model can name a reader yet. Each configuration is compiled with
/// `json` templates whose reader is the test's, registered for the compile: each template's `select`
/// names the reader it gets.
class TestLevel {

    private static final String ROW = "{\"value-of\": {\"parts\": [{\"text\": \"[\"}, "
                                      + "{\"capture\": {\"label\": \"name\"}}, {\"text\": \":\"}, "
                                      + "{\"capture\": {\"label\": \"age\"}}, {\"text\": \"]\"}]}}";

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
    void theTemplatesOfALevelEachReadTheWholeRegionInTurn() {
        // There is no cursor to choose between them: each reader is opened on the region and
        // every record it reads is its template's, the first template's all before the second's.
        final Reader first = new Reader(
                record(0, 1, null, utf8("a"), null),
                record(1, 2, null, utf8("b"), null));
        final Reader second = new Reader(record(0, 2, null, utf8("c"), null));
        final Ran ran = runWhole(config(template("first", ROW, ""), template("second", ROW, "")),
                Map.of("first", first, "second", second), "ab");

        assertThat(ran.output()).isEqualTo("[a:][b:][c:]");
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
        // first template keeps the first record's map, and the second template's records then
        // rebind the reader's map: what was kept is the configuration's own copy (design 42 §2).
        final TypedValue.Map shared = new TypedValue.Map();
        final Reader reader = new Reader(shared, "k", "a", "b", "c");
        final String keep = template("keep", "{\"text\": \"\"}", ", \"match_limits\": {\"max_match\": 1},"
                + " \"captures\": [{\"name\": \"seen\", \"select\": {\"label\": \"name\"}}]");
        final String show = template("show", "{\"value-of\": {\"parts\": [{\"get\": {\"of\": {\"parts\": "
                + "[{\"get\": {\"of\": \"seen\", \"key\": 1}}]}, \"key\": \"k\"}}]}}", "");
        final Ran ran = runWhole(declaring("{\"name\": \"seen\", \"type\": \"list\"}", keep, show),
                Map.of("keep", reader, "show", reader), "x");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("aaa");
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
                        ", \"consume\": true, \"match_limits\": {\"max_match\": 1}")),
                Map.of("people", reader), "ab");

        assertThat(ran.output()).isEqualTo("[a:][b:]");
    }

    @Test
    void aStreamedRunHandsTheReaderTheWholeInput() {
        // Streaming a native format is design 42's phase 5; until then its level reads the
        // input whole, however small the configuration's buffer.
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
                        "Template 'people' could not read past content offset 0; the level cannot make progress."));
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

    /// A watched whole-buffer run of a level whose records hand their image to a byte mode,
    /// `words`, whose template matches each word in it.
    private static TraceRecorder watch(final Reader reader, final byte[] input) {
        final String dispatch = "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"group\": 0}}]}, "
                                + "\"mode\": \"words\"}}";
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

    // ---- the configuration and the run ----

    /// A configuration whose source dispatches its whole input to mode `records`.
    private static String config(final String... templates) {
        return declaring("", templates);
    }

    /// The same, with the source declaring what `declarations` holds, which lasts the run.
    private static String declaring(final String declarations, final String... templates) {
        return """
                {"name": "native", "version": 5,
                 "source": {"buffer_size": 2, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "declarations": [%s],
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                 "mode": "records"}}]},
                  %s]}
                """.formatted(declarations, String.join(",\n", templates));
    }

    /// A `json` template in mode `records`, its fields `name` and `age` and its reader the one
    /// registered under its own name; `more` is added to its JSON object.
    private static String template(final String name, final String body, final String more) {
        return """
                {"id": "%s", "name": "%s", "mode": "records",
                 "match": {"json": {"select": "%s", "fields": ["name", "age"]}}%s,
                 "body": [%s]}""".formatted(id(name), name, name, more, body);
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

    /// The configuration compiled with a `json` reader that hands each template the reader named
    /// by its `select`.
    private static CompiledProject compile(final String json, final Map<String, RecordReader> readers) {
        final FormatRegistry formats = FormatRegistry.builder()
                .register(MatchExpression.Native.Json.class, (match, fields) -> readers.get(match.select()))
                .build();
        return Shapeshifter.compile(ProjectReader.read(json), FunctionRegistry.EMPTY, formats);
    }

    private static TypedValue utf8(final String text) {
        return TypedValue.utf8(text.getBytes(StandardCharsets.UTF_8));
    }

    private static Fixed record(final int start, final int end, final TypedValue image, final TypedValue... fields) {
        final TypedValue[] groups = new TypedValue[fields.length + 1];
        groups[0] = image;
        System.arraycopy(fields, 0, groups, 1, fields.length);
        return new Fixed(start, end, groups);
    }

    /// What a run wrote and said.
    private record Ran(String output, List<Message> messages) {

    }

    /// One record a test reader hands out, its groups as the reader fills them.
    private record Fixed(int start, int end, TypedValue[] groups) {

    }

    /// A reader of fixed records, which notes the regions it was opened on and how many records
    /// it was asked for.
    private static final class Reader implements RecordReader {

        private static final Fixed UNREADABLE_RECORD = new Fixed(0, 0, null);

        /// An image that is the record's bytes in the array the reader was opened on.
        private static final TypedValue SLICE = TypedValue.utf8(new byte[0]);

        private final List<Fixed> records;
        private final List<String> opened = new ArrayList<>();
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

        @Override
        public Records open(final byte[] data, final int from, final int to) {
            opened.add(from + ".." + to);
            return new Records() {

                private int next;
                private Fixed last;

                @Override
                public int next(final TypedValue[] groups) {
                    if (next >= records.size()) {
                        return END;
                    }
                    asked++;
                    last = records.get(next++);
                    if (last == UNREADABLE_RECORD) {
                        return UNREADABLE;
                    }
                    Arrays.fill(groups, null);
                    if (last.groups().length == 4 && last.groups()[1] instanceof final TypedValue.Map map) {
                        map.put(last.groups()[2], last.groups()[3]);
                        groups[1] = map;
                        return RECORD;
                    }
                    System.arraycopy(last.groups(), 0, groups, 0, Math.min(groups.length, last.groups().length));
                    if (groups[0] == SLICE) {
                        groups[0] = TypedValue.slice(data, last.start(), last.end(), Encoding.UTF_8);
                    }
                    return RECORD;
                }

                @Override
                public int start() {
                    return last.start();
                }

                @Override
                public int end() {
                    return last.end();
                }

                @Override
                public void close() {
                    closed++;
                }

                @Override
                public String problem() {
                    return last == UNREADABLE_RECORD ? "a broken record" : null;
                }
            };
        }
    }
}
