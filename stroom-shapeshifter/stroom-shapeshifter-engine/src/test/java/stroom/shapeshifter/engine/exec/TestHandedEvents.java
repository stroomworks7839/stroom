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

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.Kind;
import stroom.shapeshifter.engine.function.Purity;
import stroom.shapeshifter.engine.function.Signature;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/// A reader's events handed on (design 51 step 3c): dispatched where they go by a reader made as the
/// run goes, told the fields of that mode alone, and its image where a template of it reads one, as
/// the reader made when the project compiled is. Read as text, or handed to templates that match
/// bytes, they end the run with a message, as nothing at compile time could see.
class TestHandedEvents {

    // The document calls the format `told` and hands its events on, as HAND_ON says; the record
    // template writes what BODY says of each record
    private static final String PROJECT = """
            {"name": "handed", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "declarations": [{"name": "held", "type": "map"}],
               "body": [{"call": {"function": "told", "select": [{"parts": [{"capture": {"group": 0}}]}],
                 "name": "rows"}}, HAND_ON]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "handed", "match": "named",
               "param": [{"name": "given"}],
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "given"}}]},
                 "mode": "MODE"}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "row", "mode": "rows", "match": "record",
               "body": BODY},
              {"id": "00000000-0000-0000-0000-000000000004", "name": "other", "mode": "rows", "match": "record",
               "body": [{"value-of": {"parts": [{"capture": {"label": "b"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000005", "name": "bytes", "mode": "bytes",
               "match": {"regex": {"pattern": "."}}, "body": []},
              {"id": "00000000-0000-0000-0000-000000000006", "name": "relay", "match": "named",
               "param": [{"name": "via"}],
               "body": [{"call-template": {"name": "handed", "with-param": [["given", {"parts": [{"capture":
                 {"var_id": "via"}}]}]]}}]},
              {"id": "00000000-0000-0000-0000-000000000007", "name": "reading", "match": "named",
               "param": [{"name": "given"}],
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "given"}}]},
                 "read": {"format": "json"}, "mode": "rows"}}]}
             ]}
            """;

    private static final String CALLED = """
            {"call-template": {"name": "handed", "with-param": [["given", {"parts": [{"capture":
              {"var_id": "rows"}}]}]]}}""";

    // Handed through a template that hands them on in turn
    private static final String RELAYED = """
            {"call-template": {"name": "relay", "with-param": [["via", {"parts": [{"capture":
              {"var_id": "rows"}}]}]]}}""";

    // Put into a map, and an entry of it handed to the template that dispatches them
    private static final String MAPPED = """
            {"put": {"name": "held", "key": "k", "select": {"parts": [{"capture": {"var_id": "rows"}}]}}},
            {"call-template": {"name": "handed", "with-param": [["given", {"parts": [{"get": {"of": "held",
              "key": "k"}}]}]]}}""";

    private static final String A = "[{\"value-of\": {\"parts\": [{\"capture\": {\"label\": \"a\"}}]}}]";

    // Each line's JSON read where its flag is `y`, and the events dispatched whatever the flag
    private static final String FLAGGED = """
            {"name": "flagged", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
               "match": {"regex": {"pattern": "(\\\\w)([^\\\\n]*)\\\\n"}},
               "body": [{"if": {"test": {"eq": {"left": {"ref": {"parts": [{"capture": {"group": 1}}]}},
                   "right": {"value": "y"}}},
                 "then": [{"call": {"function": "told", "select": [{"parts": [{"capture": {"group": 2}}]}],
                   "name": "rows"}}]}},
                {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "rows"}}]}, "mode": "rows"}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "row", "mode": "rows", "match": "record",
               "body": [{"value-of": {"parts": [{"capture": {"label": "a"}}]}}]}
             ]}
            """;

    // The document binds its events to `rows` and calls a template that binds its own reader's to
    // the same name, but dispatches them before its call binds them
    private static final String CALLER_AND_CALLED = """
            {"name": "caller", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"call": {"function": "told", "select": [{"parts": [{"capture": {"group": 0}}]}],
                 "name": "rows"}},
                {"call-template": {"name": "early", "with-param": []}},
                {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "rows"}}]}, "mode": "rows"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "early", "match": "named",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "rows"}}]}, "mode": "rows"}},
                {"call": {"function": "told", "select": [{"parts": [{"text": "{\\"a\\": 9}"}]}],
                 "name": "rows"}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "row", "mode": "rows", "match": "record",
               "body": [{"value-of": {"parts": [{"capture": {"label": "a"}}]}}]}
             ]}
            """;

    // The document's events handed to a template called, which hands them to a function
    private static final String TO_A_FUNCTION = """
            {"name": "function", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"call": {"function": "told", "select": [{"parts": [{"capture": {"group": 0}}]}],
                 "name": "rows"}},
                {"call-template": {"name": "said", "with-param": [["given", {"parts": [{"capture":
                  {"var_id": "rows"}}]}]]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "said", "match": "named",
               "param": [{"name": "given"}], "declarations": [{"name": "said", "type": "scalar"}],
               "body": [{"call": {"function": "anything", "select": [{"parts": [{"capture": {"var_id": "given"}}]}],
                 "name": "said"}}]}
             ]}
            """;

    private static final String INPUT = "{\"a\": 1, \"b\": 2, \"c\": 3}";

    @Test
    void aReaderMadeAsTheRunGoesIsToldTheModesFieldsAlone() {
        final List<Told> told = new ArrayList<>();

        final Ran ran = run(CALLED, "rows", "[{\"value-of\": {\"parts\": [{\"capture\": {\"label\": \"a\"}}]}}]",
                told);

        assertThat(ran.output()).isEqualTo("1");
        assertThat(told).containsExactly(new Told(List.of("a", "b"), false));
    }

    @Test
    void aReaderMadeAsTheRunGoesIsToldOfTheImageWhereItIsRead() {
        final List<Told> told = new ArrayList<>();

        run(CALLED, "rows", "[{\"value-of\": {\"parts\": [{\"capture\": {\"group\": 0}}]}}]", told);

        assertThat(told).containsExactly(new Told(List.of("b"), true));
    }

    @Test
    void eventsAreHandedOnAsOftenAsTheyAre() {
        // Through a second template's parameter, and out of a map, as they were handed
        final List<Told> relayed = new ArrayList<>();
        final List<Told> mapped = new ArrayList<>();

        assertThat(run(RELAYED, "rows", A, relayed).output()).isEqualTo("1");
        assertThat(run(MAPPED, "rows", A, mapped).output()).isEqualTo("1");
        assertThat(relayed).containsExactly(new Told(List.of("a", "b"), false));
        assertThat(mapped).isEqualTo(relayed);
    }

    @Test
    void aReaderMadeAsTheRunGoesIsMadeOnceForEachDispatch() {
        final List<Told> told = new ArrayList<>();

        final Ran ran = run(CALLED + ", " + CALLED + ", " + RELAYED, "rows", A, told);

        assertThat(ran.output()).isEqualTo("111");
        assertThat(told).hasSize(1);
    }

    @Test
    void fieldsTheFormatRefusesEndTheRun() {
        final Ran ran = run(CALLED, "rows", "[{\"value-of\": {\"parts\": [{\"capture\": {\"label\":"
                + " \"refused\"}}]}}]", new ArrayList<>());

        assertThat(ran.output()).isEmpty();
        assertThat(ran.messages()).extracting(Message::text).last().isEqualTo("Reading a reader's events: Mode"
                + " 'rows' is handed a reader's events, read as told, which refuses the fields it reads: told"
                + " reads no field 'refused'");
    }

    @Test
    void aFormatFailingToMakeItsReaderEndsTheRun() {
        final Ran ran = run(CALLED, "rows", "[{\"value-of\": {\"parts\": [{\"capture\": {\"label\":"
                + " \"throws\"}}]}}]", new ArrayList<>());

        assertThat(ran.messages()).extracting(Message::text).last().isEqualTo("Reading a reader's events: Mode"
                + " 'rows' is handed a reader's events, read as told, whose reader could not be made: told"
                + " fails on 'throws'");
    }

    @Test
    void eventsHandedToADispatchThatReadsEndTheRun() {
        final String reading = """
                {"call-template": {"name": "reading", "with-param": [["given", {"parts": [{"capture":
                  {"var_id": "rows"}}]}]]}}""";

        final Ran ran = run(reading, "rows", A, new ArrayList<>());

        assertThat(ran.output()).isEmpty();
        assertThat(ran.messages()).extracting(Message::text).last().isEqualTo("Reading a reader's events: Mode"
                + " 'rows' is dispatched with a read of json, and was handed a reader's events, read as told:"
                + " events are dispatched without a read");
    }

    @Test
    void aDispatchNeverReadsEventsAnEarlierRecordBound() {
        final Ran ran = runProject(FLAGGED, "y{\"a\": 1}\nn{\"a\": 2}\ny{\"a\": 3}\nn{\"a\": 4}\n",
                FunctionRegistry.EMPTY);

        assertThat(ran.messages()).extracting(Message::severity).doesNotContain(Severity.ERROR, Severity.FATAL);
        assertThat(ran.output()).isEqualTo("13");
    }

    @Test
    void aTemplateCalledNeverReadsItsCallersEvents() {
        // Its dispatch before its own call finds nothing; the caller's events are as they were
        final Ran ran = runProject(CALLER_AND_CALLED, INPUT, FunctionRegistry.EMPTY);

        assertThat(ran.messages()).extracting(Message::severity).doesNotContain(Severity.ERROR, Severity.FATAL);
        assertThat(ran.output()).isEqualTo("1");
    }

    @Test
    void eventsHandedToAFunctionEndTheRun() {
        // A function reading its argument as anything is handed them as they are, and reads them as
        // a value: the run's end, as anywhere else, not an error the run goes on past
        final FunctionRegistry functions = FunctionRegistry.of(FunctionDefinition.of("anything",
                Signature.of(Kind.STRING, Kind.ANY), Purity.PURE, context -> args -> TypedValue.of(args.string(0))));
        final Ran ran = runProject(TO_A_FUNCTION, INPUT, functions);

        assertThat(ran.messages()).extracting(Message::severity).last().isEqualTo(Severity.FATAL);
        assertThat(ran.messages().getLast().text()).startsWith("Reading a reader's events: ");
    }

    @Test
    void eventsWrittenAsTextEndTheRun() {
        final String held = """
                {"put": {"name": "held", "key": "k", "select": {"parts": [{"capture": {"var_id": "rows"}}]}}},
                {"value-of": {"parts": [{"get": {"of": "held", "key": "k"}}]}}""";

        final Ran ran = run(held, "rows", "[]", new ArrayList<>());

        assertThat(ran.messages()).extracting(Message::text).last().isEqualTo("Reading a reader's events: a"
                + " reader's events, read as told, were read as a value, which they have no form as:"
                + " they are dispatched with apply-templates");
    }

    @Test
    void eventsHandedToTemplatesThatMatchBytesEndTheRun() {
        final Ran ran = run(CALLED, "bytes", "[]", new ArrayList<>());

        assertThat(ran.messages()).extracting(Message::text).last().isEqualTo("Reading a reader's events: Mode"
                + " 'bytes' matches bytes, and was handed a reader's events, read as told: only record templates"
                + " match them");
    }

    // What a run of the project over INPUT writes and says, each reader the format makes noted
    private static Ran run(final String handOn, final String mode, final String body, final List<Told> told) {
        final FormatRegistry formats = FormatRegistry.builder().register(new Telling(told))
                .register(new JsonFormat()).build();
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read(PROJECT
                        .replace("HAND_ON", handOn).replace("MODE", mode).replace("BODY", body)),
                FunctionRegistry.EMPTY, formats), INPUT.getBytes(StandardCharsets.UTF_8), new XmlByteSink(output));
        return new Ran(output.toString(StandardCharsets.UTF_8), messages);
    }

    // What a run of a project over an input writes and says, its format `told` and JSON
    private static Ran runProject(final String project, final String input, final FunctionRegistry functions) {
        final FormatRegistry formats = FormatRegistry.builder().register(new Telling(new ArrayList<>()))
                .register(new JsonFormat()).build();
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read(project),
                functions, formats), input.getBytes(StandardCharsets.UTF_8), new XmlByteSink(output));
        return new Ran(output.toString(StandardCharsets.UTF_8), messages);
    }

    /// What a run wrote, and said.
    ///
    /// @param output   what it wrote
    /// @param messages what it said
    private record Ran(String output, List<Message> messages) {
    }

    /// What a reader was told when it was made.
    ///
    /// @param fields the fields
    /// @param image  whether a record's image is read
    private record Told(List<String> fields, boolean image) {
    }

    /// JSON, named `told`, noting what each reader it makes is told: it refuses a field named
    /// `refused`, and fails to make a reader for one named `throws`.
    ///
    /// @param told where each is noted
    private record Telling(List<Told> told) implements RecordFormat {

        @Override
        public String name() {
            return "told";
        }

        @Override
        public StreamSource.Access access() {
            return StreamSource.Access.FORWARD;
        }

        @Override
        public boolean takesRoute() {
            return true;
        }

        @Override
        public RecordReader reader(final Route route,
                                   final Map<String, String> options,
                                   final List<String> fields,
                                   final boolean image) {
            if (fields.contains("throws")) {
                throw new IllegalStateException("told fails on 'throws'");
            }
            told.add(new Told(List.copyOf(fields), image));
            return new JsonFormat().reader(route, options, fields, image);
        }

        @Override
        public String checkFields(final List<String> fields) {
            return fields.contains("refused") ? "told reads no field 'refused'" : null;
        }
    }
}
