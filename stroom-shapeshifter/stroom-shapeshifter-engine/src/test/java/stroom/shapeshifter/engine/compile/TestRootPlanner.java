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

package stroom.shapeshifter.engine.compile;

import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.exec.Run;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.RootPlan;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/// Whether a stream root's document reads its input once (design 50 Q-S1, step 3e): only then is
/// it handed its input read once in order, and every other seeks in it. What reads it more than
/// once, or may, is never taken to read it once. And what makes a run seek in its input (design 51
/// M1, step 1a), which the compile says once, and which a run refuses an input read in order for
/// (step 1c).
class TestRootPlanner {

    private static final FormatRegistry FORMATS = FormatRegistry.builder()
            .register(new JsonFormat())
            .register(new Seeking())
            .build();

    // A reader's call of the input as JSON, and the one dispatch of its events
    private static final String READ = """
            {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}},
            {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
              "mode": "records"}}""";

    // The same, its events bound to another name, so that a template may hold both
    private static final String READ_AGAIN = READ.replace("\"events\"", "\"again\"");

    // A reader's call of the input as a format that seeks, and the one dispatch of its events
    private static final String SEEKING_READ = READ.replace("\"json\"", "\"seeking\"");

    // A reader's call of the input as JSON, its events bound to `events` (design 51 step 3b)
    private static final String CALL = """
            {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}}""";

    // The dispatch of the reader's events into mode `records`
    private static final String DISPATCH = """
            {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]}, "mode": "records"}}""";

    // A walk of the reader's events (design 51 step 4f), each item bound to `item`
    private static final String WALK = """
            {"for-each": {"select": "events", "as": "item", "body": []}}""";

    // A dispatch of the walk's item into mode `records`, as a value
    private static final String DISPATCH_ITEM = """
            {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "item"}}]}, "mode": "records"}}""";

    // The reader's events handed to the template HANDED, which dispatches them (design 51 step 3c)
    private static final String HAND_ON = """
            {"call-template": {"name": "handed", "with-param": [["rows", {"parts": [{"capture":
              {"var_id": "events"}}]}]]}}""";

    // The template the events are handed to, which dispatches them into mode `records`
    private static final String HANDED = """
            ,
            {"id": "00000000-0000-0000-0000-000000000003", "name": "handed",
             "param": [{"name": "rows"}],
             "body": [{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "rows"}}]},
               "mode": "records"}}]}""";

    // Each line written out by a root that loops over the input through the window
    private static final String WINDOW = """
            {"name": "window", "version": 5,
             "source": {"buffer_size": 16, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "c"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "c", "mode": "c",
               "match": {"regex": {"pattern": "."}},
               "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}]}
            """;

    // Five records, read as JSON
    private static final String RECORDS = "{\"n\":1}{\"n\":2}{\"n\":3}{\"n\":4}{\"n\":5}";

    @Test
    void oneReadOfTheInputReadsItOnce() {
        assertThat(plan("", "[" + READ + "]").readsOnce()).isTrue();
    }

    @Test
    void oneReadInsideAnElementOrABranchReadsItOnce() {
        final String element = "[{\"element\": {\"name\": \"rows\", \"body\": [" + READ + "]}}]";
        final String branch = "[{\"if\": {\"test\": {\"exists\": {\"select\": {\"parts\": [{\"text\": \"x\"}]}}}, "
                              + "\"then\": [" + READ + "]}}]";

        assertThat(plan("", element).readsOnce()).isTrue();
        assertThat(plan("", branch).readsOnce()).isTrue();
    }

    @Test
    void aReadersCallDispatchedOnceReadsItOnce() {
        assertThat(plan("", "[" + CALL + ", " + DISPATCH + "]").readsOnce()).isTrue();
    }

    @Test
    void aReadersEventsDispatchedTwiceDoNotReadItOnce() {
        assertThat(plan("", "[" + CALL + ", " + DISPATCH + ", " + DISPATCH + "]").readsOnce()).isFalse();
    }

    @Test
    void aReadersCallOfAFormatThatSeeksSeeks() {
        final String call = CALL.replace("\"json\"", "\"seeking\"");

        assertThat(compile(project("", "[" + call + ", " + DISPATCH + "]", "")).seeks())
                .contains(new RootPlan.Seek("source", "seeking"));
    }

    /// A walk of a reader's events reads the input once, as a dispatch of them does (design 51
    /// step 4f); walked twice, or walked and dispatched, it is read more than once.
    @Test
    void aWalkOfAReadersEventsReadsItOnce() {
        assertThat(plan("", "[" + CALL + ", " + WALK + "]").readsOnce()).isTrue();
        assertThat(plan("", "[" + CALL + ", " + WALK + ", " + WALK + "]").readsOnce()).isFalse();
        assertThat(plan("", "[" + CALL + ", " + WALK + ", " + DISPATCH + "]").readsOnce()).isFalse();
    }

    /// A dispatch of a walk's item, or of what is reached from it, reads none of the input: the item
    /// is a value the walk built. A list's entry bound to the item's name within the walk is not
    /// the item, and its dispatch may hand the input on.
    @Test
    void aDispatchOfAWalksItemDoesNotReadTheInput() {
        final String item = WALK.replace("\"body\": []", "\"body\": [" + DISPATCH_ITEM + "]");
        final String member = WALK.replace("\"body\": []", "\"body\": [" + DISPATCH_ITEM.replace(
                "{\"capture\": {\"var_id\": \"item\"}}", "{\"get\": {\"of\": \"item\", \"key\": \"n\"}}") + "]");
        final String shadowed = WALK.replace("\"body\": []", "\"body\": [{\"for-each\": {\"select\": \"items\","
                                             + " \"as\": \"item\", \"body\": [" + DISPATCH_ITEM + "]}}]");
        final String declarations = "\"declarations\": [{\"name\": \"items\", \"type\": \"list\"}],";

        assertThat(plan("", "[" + CALL + ", " + item + "]").readsOnce()).isTrue();
        assertThat(plan("", "[" + CALL + ", " + member + "]").readsOnce()).isTrue();
        assertThat(plan(declarations, "[" + CALL + ", " + shadowed + "]").readsOnce()).isFalse();
    }

    /// What an item holds is a value too: an entry of a list taken from it and walked, dispatched,
    /// or its own bytes read by a reader's call and dispatched or walked, reads none of the input;
    /// a seeking format's call of an item's bytes seeks nothing of it.
    @Test
    void whatAnItemHoldsReadsNoneOfTheInput() {
        final String children = WALK.replace("\"body\": []", "\"body\": [{\"for-each\": {\"select\": {\"parts\":"
                + " [{\"get\": {\"of\": \"item\", \"key\": \"children\"}}]}, \"as\": \"child\", \"body\": ["
                + DISPATCH_ITEM.replace("\"item\"", "\"child\"") + "]}}]");
        final String inner = "{\"call\": {\"function\": \"FORMAT\", \"select\": [{\"parts\": [{\"get\": {\"of\":"
                             + " \"item\", \"key\": \"payload\"}}]}], \"name\": \"inner\"}}";
        final String innerDispatched = WALK.replace("\"body\": []", "\"body\": [" + inner + ", "
                + DISPATCH_ITEM.replace("\"item\"", "\"inner\"") + "]");
        final String innerWalked = WALK.replace("\"body\": []", "\"body\": [" + inner + ", {\"for-each\":"
                + " {\"select\": \"inner\", \"as\": \"deep\", \"body\": []}}]");

        assertThat(plan("", "[" + CALL + ", " + children + "]").readsOnce()).isTrue();
        assertThat(plan("", "[" + CALL + ", " + innerDispatched.replace("FORMAT", "json") + "]").readsOnce())
                .isTrue();
        assertThat(plan("", "[" + CALL + ", " + innerWalked.replace("FORMAT", "json") + "]").readsOnce()).isTrue();
        assertThat(compile(project("", "[" + CALL + ", " + innerWalked.replace("FORMAT", "seeking") + "]", ""))
                .seeks()).isEmpty();
    }

    /// A walk of a format that seeks seeks, as a dispatch of it does.
    @Test
    void aWalkOfAFormatThatSeeksSeeks() {
        final String call = CALL.replace("\"json\"", "\"seeking\"");

        assertThat(compile(project("", "[" + call + ", " + WALK + "]", "")).seeks())
                .contains(new RootPlan.Seek("source", "seeking"));
    }

    @Test
    void twoReadsOfTheInputDoNotReadItOnce() {
        assertThat(plan("", "[" + READ + ", " + READ_AGAIN + "]").readsOnce()).isFalse();
    }

    @Test
    void aReadInAForEachDoesNotReadItOnce() {
        final String declarations = "\"declarations\": [{\"name\": \"items\", \"type\": \"list\"}],";
        final String body = "[{\"for-each\": {\"select\": \"items\", \"as\": \"item\", \"body\": [" + READ + "]}}]";

        assertThat(plan(declarations, body).readsOnce()).isFalse();
    }

    @Test
    void aReadInAForEachGroupDoesNotReadItOnce() {
        final String declarations = "\"declarations\": [{\"name\": \"items\", \"type\": \"list\"}],";
        final String body = "[{\"for-each-group\": {\"select\": \"items\", \"group_by\": {\"parts\": [{\"text\": "
                            + "\"k\"}]}, \"body\": [" + READ + "]}}]";

        assertThat(plan(declarations, body).readsOnce()).isFalse();
    }

    @Test
    void aCaptureOfTheInputDoesNotReadItOnce() {
        final String captures = "\"declarations\": [{\"name\": \"file\", \"type\": \"bytes\"}], "
                                + "\"captures\": [{\"name\": \"file\", \"select\": {\"group\": 0}}],";

        assertThat(plan(captures, "[" + READ + "]").readsOnce()).isFalse();
    }

    @Test
    void anotherReferenceToTheInputDoesNotReadItOnce() {
        final String size = "{\"value-of\": {\"parts\": [{\"size\": {\"of\": {\"parts\": [{\"capture\": "
                            + "{\"group\": 0}}]}}}]}}";

        assertThat(plan("", "[" + READ + ", " + size + "]").readsOnce()).isFalse();
    }

    @Test
    void aCallDoesNotReadItOnce() {
        final String call = "{\"call-template\": {\"name\": \"header\", \"with-param\": []}}";
        final String header = """
                ,
                {"id": "00000000-0000-0000-0000-000000000003", "name": "header", "body": []}""";

        assertThat(plan("", "[" + READ + ", " + call + "]", header).readsOnce()).isFalse();
    }

    @Test
    void aReadersCallOfABinaryFormatReadsTheInputAsBinaryWhereverItsEventsGo() {
        final FormatRegistry formats = FormatRegistry.builder().register(new Binary()).build();
        final String call = CALL.replace("\"json\"", "\"binary\"");
        final Project project = ProjectReader.read(project("", "[" + call + ", " + HAND_ON + "]", HANDED));
        final Project dispatched = ProjectReader.read(project("", "[" + call + ", " + DISPATCH + "]", ""));

        assertThat(RootPlanner.binaryRead(project.templates().getFirst(), formats,
                Reads.of(project.templates(), formats))).isEqualTo("binary");
        assertThat(RootPlanner.binaryRead(dispatched.templates().getFirst(), formats,
                Reads.of(dispatched.templates(), formats))).isEqualTo("binary");
        assertThat(RootPlanner.streamRoot(project.templates().getFirst(), Reads.of(project.templates(), formats)))
                .as("a document that calls a format is a stream root, wherever its events go").isTrue();
    }

    @Test
    void aReadersCallWithNoArgumentReadsNothingAsBinary() {
        // Refused for its arity where its template compiles, which this asks before
        final FormatRegistry formats = FormatRegistry.builder().register(new Binary()).build();
        final String call = "{\"call\": {\"function\": \"binary\", \"name\": \"events\"}}";
        final Project project = ProjectReader.read(project("", "[" + call + "]", ""));

        assertThat(RootPlanner.binaryRead(project.templates().getFirst(), formats,
                Reads.of(project.templates(), formats))).isNull();
    }

    @Test
    void onlyACallOfTheInputMakesTheDocumentAStreamRoot() {
        // A call of anything else, a lookup's bytes say, leaves the input to the document's loop
        final String lookup = "{\"call\": {\"function\": \"json\", \"select\": [{\"parts\": [{\"text\":"
                              + " \"{}\"}]}], \"name\": \"events\"}}";
        final Project other = ProjectReader.read(project("", "[" + lookup + "]", ""));
        final Project input = ProjectReader.read(project("", "[" + CALL + "]", ""));

        assertThat(RootPlanner.streamRoot(other.templates().getFirst(), Reads.of(other.templates(), FORMATS)))
                .isFalse();
        assertThat(RootPlanner.streamRoot(input.templates().getFirst(), Reads.of(input.templates(), FORMATS)))
                .isTrue();
    }

    @Test
    void aTemplateSharingTheDocumentsNameLendsItNoCalls() {
        final FormatRegistry formats = FormatRegistry.builder().register(new Binary()).build();
        final String other = """
                ,
                {"id": "00000000-0000-0000-0000-000000000003", "name": "source", "mode": "other",
                 "match": {"regex": {"pattern": "x"}}, "body": [CALL]}""".replace("CALL",
                CALL.replace("\"json\"", "\"binary\""));
        final Project project = ProjectReader.read(project("", "[]", other));
        final Reads reads = Reads.of(project.templates(), formats);

        assertThat(RootPlanner.streamRoot(project.templates().getFirst(), reads)).isFalse();
        assertThat(RootPlanner.binaryRead(project.templates().getFirst(), formats, reads)).isNull();
        assertThat(RootPlanner.binaryRead(project.templates().getLast(), formats, reads)).isEqualTo("binary");
    }

    /// A document that reads its input once, as a format that reads forward, seeks in nothing; nor
    /// does a root that loops over the input through the window.
    @Test
    void aDocumentThatReadsItsInputOnceAndARootOverTheWindowSeekNothing() {
        assertThat(plan("", "[" + READ + "]").seek()).isNull();
        assertThat(compile(project("", "[" + READ + "]", "")).seeks()).isEmpty();
        assertThat(compile(WINDOW).seeks()).isEmpty();
    }

    /// Anything a document does with its input but read it once makes it seek, and the document
    /// is named.
    @ParameterizedTest(name = "{0}")
    @MethodSource("readingMoreThanOnce")
    void aDocumentThatDoesMoreThanReadItsInputOnceSeeks(final String what, final String project) {
        final RootPlan.Seek seek = compile(project).seeks().orElseThrow();

        assertThat(seek).isEqualTo(new RootPlan.Seek("source", null));
        assertThat(seek.reason()).isEqualTo("Template 'source' does more with its input than read it once");
    }

    /// A document whose one read is of a format that seeks seeks, however deep in its body the read
    /// lies, and the format is named.
    @Test
    void aDocumentWhoseOneReadIsOfAFormatThatSeeksSeeks() {
        final String element = "[{\"element\": {\"name\": \"rows\", \"body\": [" + SEEKING_READ + "]}}]";
        final RootPlan.Seek seek = compile(project("", "[" + SEEKING_READ + "]", "")).seeks().orElseThrow();

        assertThat(seek).isEqualTo(new RootPlan.Seek("source", "seeking"));
        assertThat(compile(project("", element, "")).seeks()).contains(seek);
        assertThat(seek.reason()).isEqualTo("Template 'source' reads its input as seeking, a format that seeks");
    }

    /// What the compile says agrees with what a run does: over an input read once, in order, a
    /// run is refused exactly where the project seeks, and where it does not, runs cleanly to its
    /// end, writing what it reads, with nothing between them to copy what was missed (design 51
    /// step 1c). Over a source that seeks, every project runs cleanly.
    @ParameterizedTest(name = "{0}")
    @MethodSource("everyProject")
    void aRunOverAnInputReadInOrderIsRefusedExactlyWhereTheProjectSeeks(final String what,
                                                                        final String project,
                                                                        final String written) {
        final CompiledProject compiled = compile(project);
        final byte[] records = RECORDS.getBytes(StandardCharsets.UTF_8);
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        final List<Message> messages = Run.stream(compiled, new ByteArrayInputStream(records),
                new XmlByteSink(output), Instrument.NONE, RunMode.NORMAL, Services.NONE);
        final List<Message> sought = Run.stream(compiled, StreamSource.memory(records, 0, records.length),
                new XmlByteSink(new ByteArrayOutputStream()), Instrument.NONE, RunMode.NORMAL, Services.NONE);

        final boolean refused = messages.stream()
                .anyMatch(message -> message.severity() == Severity.FATAL
                                     && message.text().contains("a source that seeks"));
        assertThat(refused).isEqualTo(compiled.seeks().isPresent());
        if (compiled.seeks().isEmpty()) {
            assertThat(messages).extracting(Message::severity)
                    .doesNotContain(Severity.ERROR, Severity.FATAL);
            assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo(written);
        }
        assertThat(sought).extracting(Message::severity).doesNotContain(Severity.ERROR, Severity.FATAL);
    }

    // Every way a document does more than read its input once, as a project each, with what it
    // would write: nothing, as it seeks
    private static Stream<Arguments> seekingProjects() {
        return readingMoreThanOnce().map(arguments -> Arguments.of(arguments.get()[0], arguments.get()[1], null));
    }

    // Every way a document does more than read its input once, as a project each
    private static Stream<Arguments> readingMoreThanOnce() {
        final String items = "\"declarations\": [{\"name\": \"items\", \"type\": \"list\"}],";
        final String captures = "\"declarations\": [{\"name\": \"file\", \"type\": \"bytes\"}], "
                                + "\"captures\": [{\"name\": \"file\", \"select\": {\"group\": 0}}],";
        final String size = "{\"value-of\": {\"parts\": [{\"size\": {\"of\": {\"parts\": [{\"capture\": "
                            + "{\"group\": 0}}]}}}]}}";
        final String header = """
                ,
                {"id": "00000000-0000-0000-0000-000000000003", "name": "header", "body": []}""";
        final String call = "{\"call-template\": {\"name\": \"header\", \"with-param\": []}}";
        return Stream.of(
                Arguments.of("read twice", project("", "[" + READ + ", " + READ_AGAIN + "]", "")),
                Arguments.of("read in a for-each", project(items, "[{\"for-each\": {\"select\": \"items\", "
                        + "\"as\": \"item\", \"body\": [" + READ + "]}}]", "")),
                Arguments.of("read in a for-each-group", project(items, "[{\"for-each-group\": {\"select\": "
                        + "\"items\", \"group_by\": {\"parts\": [{\"text\": \"k\"}]}, \"body\": [" + READ + "]}}]",
                        "")),
                Arguments.of("captured", project(captures, "[" + READ + "]", "")),
                Arguments.of("its size asked", project("", "[" + READ + ", " + size + "]", "")),
                Arguments.of("a template called", project("", "[" + READ + ", " + call + "]", header)),
                Arguments.of("a reader's events handed on", project("", "[" + CALL + ", " + HAND_ON + "]", HANDED)),
                Arguments.of("a reader's events dispatched and handed on",
                        project("", "[" + CALL + ", " + DISPATCH + ", " + HAND_ON + "]", HANDED)),
                Arguments.of("a reader's events dispatched and put in a map", project("\"declarations\": [{\"name\":"
                        + " \"held\", \"type\": \"map\"}],", "[" + CALL + ", " + DISPATCH + ", {\"put\": {\"name\":"
                        + " \"held\", \"key\": \"k\", \"select\": {\"parts\": [{\"capture\": {\"var_id\":"
                        + " \"events\"}}]}}}]", "")),
                Arguments.of("read twice as a format that seeks", project("", "[" + SEEKING_READ + ", "
                                                                              + SEEKING_READ.replace("\"events\"",
                        "\"again\"") + "]", "")));
    }

    // Every project these tests compile, seeking or not
    private static Stream<Arguments> everyProject() {
        return Stream.concat(Stream.of(
                Arguments.of("read once", project("", "[" + READ + "]", ""), "12345"),
                Arguments.of("read once as a format that seeks", project("", "[" + SEEKING_READ + "]", ""), null),
                Arguments.of("a root over the window", WINDOW, RECORDS)), seekingProjects());
    }

    private static RootPlan plan(final String document, final String body) {
        return plan(document, body, "");
    }

    private static RootPlan plan(final String document, final String body, final String more) {
        return compile(project(document, body, more)).rootPlan();
    }

    private static CompiledProject compile(final String project) {
        return Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY, FORMATS);
    }

    // A project whose document is given its fields and body, and whose mode `records` writes each
    // record's `n`
    private static String project(final String document, final String body, final String more) {
        return """
                {"name": "plan", "version": 5,
                 "source": {"buffer_size": 16, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source", DOCUMENT
                   "body": BODY},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
                   "match": "path", "body": [{"value-of": {"parts": [{"capture": {"label": "n"}}]}}]}MORE]}
                """.replace("DOCUMENT", document).replace("BODY", body).replace("MORE", more);
    }

    /// A binary format, whose reader is never opened here.
    private record Binary() implements RecordFormat {

        @Override
        public String name() {
            return "binary";
        }

        @Override
        public boolean binary() {
            return true;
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
            return new JsonFormat().reader(picks, options);
        }
    }

    /// A format that seeks, as Parquet does, whose reader is never opened here: a run that would
    /// open it over an input read in order ends first, for want of a place to copy the input to.
    private record Seeking() implements RecordFormat {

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
            // JSON's reader: what makes it seek is what it says, not how it reads
            return new JsonFormat().reader(picks, options);
        }
    }
}
