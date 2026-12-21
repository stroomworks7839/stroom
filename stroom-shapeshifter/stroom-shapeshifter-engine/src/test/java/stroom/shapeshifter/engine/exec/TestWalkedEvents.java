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
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.json.JsonFormat;
import stroom.shapeshifter.format.xml.XmlFormat;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/// A reader's events walked with `for-each` (design 51 M16, step 4f): the format's items, each built
/// whole and bound in turn as they stream, with their index and position, and `last()` absent, as
/// how many there are is not known until the last has been read.
class TestWalkedEvents {

    // The document calls FORMAT on its input and walks the events with BODY for each item
    private static final String PROJECT = """
            {"name": "walked", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": IGNORE, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"call": {"function": "FORMAT", "select": [{"parts": [{"capture": {"group": 0}}]}],
                 "name": "items"}},
                {"for-each": {"select": "items", "as": "item", "body": BODY}}]}
             ]}
            """;

    // An item's member, by key
    private static String member(final String key) {
        return "{\"value-of\": {\"parts\": [{\"get\": {\"of\": \"item\", \"key\": \"" + key + "\"}},"
               + " {\"text\": \";\"}]}}";
    }

    /// A JSON document's items are its top-level values, each built whole: every member there, and
    /// a member's own members, though nothing names them to a reader.
    @Test
    void jsonItemsAreTopLevelValuesBuiltWhole() {
        final String nested = "{\"value-of\": {\"parts\": [{\"size\": {\"of\": {\"parts\": [{\"get\":"
                              + " {\"of\": \"item\", \"key\": \"b\"}}]}}}, {\"text\": \"|\"}]}}";
        final Outcome ran = run(project("json", "[" + member("a") + ", " + nested + "]", false),
                "{\"a\": 1, \"b\": [1, 2, 3]} {\"a\": 2, \"b\": []} {\"a\": 3, \"b\": [4]}");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("1;3|2;0|3;1|");
    }

    /// An XML document's item is its root element, its value as a record's is (X2).
    @Test
    void xmlsItemIsTheRootElementBuiltWhole() {
        final Outcome ran = run(project("xml", "[" + member("@id") + ", " + member("b") + "]", false),
                "<r id=\"7\"><b>one</b><c><d>deep</d></c></r>");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("7;one;");
    }

    /// An item's position and index count from 1 in the order they are read, and `last()` is absent,
    /// not an enclosing walk's.
    @Test
    void positionAndIndexCountTheItemsAndLastIsAbsent() {
        final String counters = """
                [{"value-of": {"parts": [{"function": {"name": "position"}}, {"text": "/"},
                   {"function": {"name": "index"}}, {"text": "/"}, {"function": {"name": "last"}},
                   {"text": " "}]}}]""";
        final Outcome ran = run(project("json", counters, false), "1 2 3");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("1/1/ 2/2/ 3/3/ ");
    }

    /// Within an enclosing walk, whose `last()` is known, a walk of events still has none.
    @Test
    void lastIsAbsentWithinAnEnclosingWalk() {
        final String nested = PROJECT.replace("IGNORE", "false").replace("FORMAT", "json")
                .replace("\"match\": \"source\",", "\"match\": \"source\", \"declarations\": [{\"name\": \"outer\","
                         + " \"type\": \"list\"}],")
                .replace("{\"for-each\": {\"select\": \"items\", \"as\": \"item\", \"body\": BODY}}",
                        "{\"append\": {\"target\": {\"parts\": [{\"capture\": {\"var_id\": \"outer\"}}]},"
                        + " \"select\": {\"parts\": [{\"text\": \"x\"}]}}},"
                        + " {\"for-each\": {\"select\": \"outer\", \"body\": [{\"value-of\": {\"parts\":"
                        + " [{\"function\": {\"name\": \"last\"}}, {\"text\": \":\"}]}},"
                        + " {\"for-each\": {\"select\": \"items\", \"as\": \"item\", \"body\": [{\"value-of\":"
                        + " {\"parts\": [{\"function\": {\"name\": \"last\"}}, {\"text\": \"/\"}]}}]}}]}}");
        final Outcome ran = run(nested, "1 2");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("1://");
    }

    /// A scalar item is itself, and JSON's null, an absent item, is passed over and not counted, as
    /// a list's absent entry is.
    @Test
    void aScalarItemIsItselfAndANullIsPassedOver() {
        final String said = "[{\"value-of\": {\"parts\": [{\"capture\": {\"var_id\": \"item\"}}, {\"text\": \"@\"},"
                            + " {\"function\": {\"name\": \"position\"}}, {\"text\": \";\"}]}}]";
        final Outcome ran = run(project("json", said, false), "\"x\" null 2 true null");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("x@1;2@2;true@3;");
    }

    /// A reader that answers for the same place twice has stopped moving: the walk says so once,
    /// as a level does, and ends, under `ignore_errors` too.
    @Test
    void aStalledReaderEndsTheWalkSayingSo() {
        final String after = project("stuck", "[" + member("a") + "]", true)
                .replace("\"body\": [" + member("a") + "]}}]}", "\"body\": [" + member("a") + "]}},"
                         + " {\"value-of\": {\"parts\": [{\"text\": \"after\"}]}}]}");
        final Outcome ran = run(after, "anything");

        assertThat(ran.output()).isEqualTo("after");
        assertThat(ran.messages()).extracting(Message::text).containsExactly(
                "A for-each could not read an item of what is read as stuck: stuck at 5",
                "A for-each could not read past content offset 5 of what is read as stuck; the walk cannot make"
                + " progress.");
    }

    /// An item that cannot be read ends the run, the items before it walked and nothing after it.
    @Test
    void anUnreadableItemEndsTheRun() {
        final String after = project("json", "[" + member("a") + "]", false)
                .replace("\"body\": [" + member("a") + "]}}]}", "\"body\": [" + member("a") + "]}},"
                         + " {\"value-of\": {\"parts\": [{\"text\": \"after\"}]}}]}");
        final Outcome ran = run(after, "{\"a\": 1} {\"a\": ");

        assertThat(ran.output()).isEqualTo("1;");
        assertThat(ran.messages()).singleElement().satisfies(message -> {
            assertThat(message.severity()).isEqualTo(Severity.FATAL);
            assertThat(message.text()).startsWith("A for-each could not read a value of what is read as json: ");
        });
    }

    /// Under `ignore_errors` an item that cannot be read is an error, and the walk goes on to the end.
    @Test
    void anUnreadableItemIsAnErrorUnderIgnoreErrors() {
        final String after = project("json", "[" + member("a") + "]", true)
                .replace("\"body\": [" + member("a") + "]}}]}", "\"body\": [" + member("a") + "]}},"
                         + " {\"value-of\": {\"parts\": [{\"text\": \"after\"}]}}]}");
        final Outcome ran = run(after, "{\"a\": 1} {\"a\": ");

        assertThat(ran.output()).isEqualTo("1;after");
        assertThat(ran.messages()).singleElement()
                .extracting(Message::severity).isEqualTo(Severity.ERROR);
    }

    /// No bytes, no items: the body never runs.
    @Test
    void emptyBytesHaveNoItems() {
        final Outcome ran = run(project("json", "[" + member("a") + "]", false), "");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEmpty();
    }

    /// A document that walks its input's events and does nothing else with it reads it once, in
    /// order: it is a stream root, handed its input forward, and asks for no seeking.
    @Test
    void aWalkOfTheInputReadsItOnce() {
        final CompiledProject compiled = compile(project("json", "[" + member("a") + "]", false));

        assertThat(compiled.seeks()).isEmpty();
        assertThat(run(project("json", "[" + member("a") + "]", false), "{\"a\": 1} {\"a\": 2}").output())
                .isEqualTo("1;2;");
    }

    /// A walk of a format that seeks makes the document seek, naming the format, as a dispatch of
    /// it does.
    @Test
    void aWalkOfASeekingFormatSeeks() {
        final CompiledProject compiled = compile(project("seeking", "[" + member("a") + "]", false));

        assertThat(compiled.seeks()).hasValueSatisfying(seek ->
                assertThat(seek.format()).isEqualTo("seeking"));
    }

    /// Events walked twice are read twice (M4), each walk from the first item.
    @Test
    void eventsWalkedTwiceAreReadTwice() {
        final String twice = PROJECT.replace("IGNORE", "false").replace("FORMAT", "json")
                .replace("\"body\": BODY}}]}", "\"body\": [" + member("a") + "]}},"
                        + " {\"for-each\": {\"select\": \"items\", \"as\": \"item\", \"body\": [" + member("b")
                        + "]}}]}");
        final Outcome ran = run(twice, "{\"a\": 1, \"b\": 2} {\"a\": 3, \"b\": 4}");

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo("1;3;2;4;");
    }

    /// Events handed on, as a parameter of a template called, are walked there as where they were
    /// bound (design 51 step 3c).
    @Test
    void eventsHandedOnAreWalkedWhereTheyGo() {
        final Outcome ran = run(handedOn("[" + member("a") + "]", ""), "{\"a\": 1} {\"a\": 2}");

        assertThat(ran.messages()).extracting(Message::severity).containsOnly(Severity.WARNING);
        assertThat(ran.output()).isEqualTo("1;2;");
    }

    /// A walk of events handed on that sorts them ends the run, as the compile refuses one where it
    /// follows them: their items are read one at a time as they stream.
    @Test
    void aSortedWalkOfEventsHandedOnEndsTheRun() {
        final Outcome ran = run(handedOn("[" + member("a") + "]",
                "\"sort\": [{\"by\": {\"parts\": [{\"function\": {\"name\": \"position\"}}]}}], "),
                "{\"a\": 1}");

        assertThat(ran.output()).isEmpty();
        assertThat(ran.messages()).filteredOn(message -> message.severity() != Severity.WARNING)
                .singleElement().satisfies(message -> {
                    assertThat(message.severity()).isEqualTo(Severity.FATAL);
                    assertThat(message.text()).contains("A for-each sorts its walk of a reader's events, read as"
                                                        + " json");
                });
    }

    // The document's events handed to a template called, which walks them as SORT and BODY say
    private static String handedOn(final String body, final String sort) {
        return """
                {"name": "handed", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                     "name": "items"}},
                    {"call-template": {"name": "walker", "with-param": [["given", {"parts": [{"capture":
                      {"var_id": "items"}}]}]]}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "walker",
                   "param": [{"name": "given"}],
                   "body": [{"for-each": {"select": "given", "as": "item", SORT"body": BODY}}]}
                 ]}
                """.replace("SORT", sort).replace("BODY", body);
    }

    private static String project(final String format, final String body, final boolean ignoreErrors) {
        return PROJECT.replace("IGNORE", String.valueOf(ignoreErrors)).replace("FORMAT", format)
                .replace("BODY", body);
    }

    private static CompiledProject compile(final String project) {
        return Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY,
                FormatRegistry.builder()
                        .register(new JsonFormat())
                        .register(new XmlFormat())
                        .register(new Seeking())
                        .register(new Stuck())
                        .build());
    }

    // A run over the input, handed over as a caller hands it: read once in order, unless the project
    // seeks in it (design 51 M1)
    private static Outcome run(final String project, final String input) {
        final byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        final CompiledProject compiled = compile(project);
        final StreamSource source = compiled.seeks().isPresent()
                ? StreamSource.memory(bytes, 0, bytes.length)
                : StreamSource.forward(new ByteArrayInputStream(bytes));
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Run.stream(compiled, source, new XmlByteSink(output), Instrument.NONE,
                RunMode.NORMAL, Services.NONE);
        return new Outcome(output.toString(StandardCharsets.UTF_8), messages);
    }

    /// What a run wrote, and said.
    ///
    /// @param output   what it wrote
    /// @param messages what it said
    private record Outcome(String output, List<Message> messages) {
    }

    /// A format whose reader answers unreadable at byte 5 every time it is asked, as one that has
    /// stopped moving would.
    private record Stuck() implements RecordFormat {

        @Override
        public String name() {
            return "stuck";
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
        public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
            return stream -> new Records() {
                @Override
                public int next(final TypedValue[] groups) {
                    return UNREADABLE;
                }

                @Override
                public long start() {
                    return 5;
                }

                @Override
                public long end() {
                    return 5;
                }

                @Override
                public String problem() {
                    return "stuck at 5";
                }

                @Override
                public void close() {
                }
            };
        }
    }

    /// JSON, named `seeking`, said to seek, as Parquet does.
    private record Seeking() implements RecordFormat {

        private static final JsonFormat JSON = new JsonFormat();

        @Override
        public String name() {
            return "seeking";
        }

        @Override
        public StreamSource.Access access() {
            return StreamSource.Access.SEEKABLE;
        }

        @Override
        public boolean takesRoute() {
            return true;
        }

        @Override
        public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
            return JSON.reader(picks, options);
        }
    }
}
