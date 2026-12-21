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

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.fixture.FakeFormat;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.format.json.JsonFormat;
import stroom.shapeshifter.format.xml.XmlFormat;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A read on a dispatch and the mode of records it reaches (design 50 §15, step 2a): one reading
/// for the dispatch, the union of the mode's fields, and each record offered by the mode's strategy,
/// conditions evaluated for each record (Q-P6, Q-P7).
class TestRecordLevel {

    // Three records, one of each kind, read from the line's `items`
    private static final String ITEMS = "{\"items\": [{\"kind\": \"a\", \"v\": \"1\"}, {\"kind\": \"b\", \"v\": \"2\"},"
                                        + " {\"kind\": \"c\", \"v\": \"3\"}]}\n";

    private static final String JSON = "{\"format\": \"json\"}";

    /// The match of [#record]'s templates, the items of each line's document.
    private static final String ITEMS_PATH = "{\"path\": \"items[*]\"}";

    @Test
    void aStrictModeGivesEachRecordToTheFirstTemplateWhoseConditionsHold() {
        final String templates = record("ta", kindIs("a"), "A", "v")
                                 + ",\n" + record("tb", kindIs("b"), "B", "v")
                                 + ",\n" + record("any", null, "*", "v");

        final Outcome outcome = run(project(read(JSON, "strict"), templates), ITEMS);

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("A1;B2;*3;\n");
    }

    @Test
    void aStrictModeSaysTheRecordsNoTemplateTook() {
        final String templates = record("ta", kindIs("a"), "A", "v");

        final Outcome outcome = run(project(read(JSON, "strict"), templates), ITEMS);

        assertThat(outcome.output()).isEqualTo("A1;\n");
        assertThat(outcome.messages()).extracting(Message::toString).containsExactly(
                "Error\tNo template in mode 'events' took 2 records, the first of them record 2");
    }

    @Test
    void aStrictModeSaysTheOneRecordNoTemplateTook() {
        final String templates = record("ta", "{\"ne\": {\"left\": " + operand("kind")
                                                                   + ", \"right\": {\"value\": \"b\"}}}", "A", "v");

        final Outcome outcome = run(project(read(JSON, "strict"), templates), ITEMS);

        assertThat(outcome.output()).isEqualTo("A1;A3;\n");
        assertThat(outcome.messages()).extracting(Message::toString).containsExactly(
                "Error\tNo template in mode 'events' took record 2");
    }

    @Test
    void aGatedStrictModeSaysNothingOfTheRecordsNoTemplateTook() {
        final String templates = record("ta", kindIs("a"), "A", "v");
        final String apply = read(JSON, "strict").replace("\"mode\"", "\"ignore_errors\": true, \"mode\"");

        final Outcome outcome = run(project(apply, templates), ITEMS);

        assertThat(outcome.output()).isEqualTo("A1;\n");
        assertThat(outcome.messages()).isEmpty();
    }

    @Test
    void aLaxModeTakesTheSameRecordsInSilence() {
        final String templates = record("ta", kindIs("a"), "A", "v")
                                 + ",\n" + record("tb", kindIs("b"), "B", "v");

        final Outcome outcome = run(project(read(JSON, "lax"), templates), ITEMS);

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("A1;B2;\n");
    }

    @Test
    void classifyGivesEachRecordToEveryTemplateThatTakesIt() {
        final String templates = record("ta", kindIs("a"), "A", "v")
                                 + ",\n" + record("every", null, "*", "v");

        final Outcome outcome = run(project(read(JSON, "classify"), templates), ITEMS);

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("A1;*1;*2;*3;\n");
    }

    @Test
    void aTemplateAtItsMaxMatchTakesNoMoreAndTheNextIsOffered() {
        final String limited = record("first", null, "F", "v")
                .replace("\"match\"", "\"match_limits\": {\"max_match\": 1}, \"match\"");
        final String templates = limited + ",\n" + record("rest", null, "R", "v");

        final Outcome outcome = run(project(read(JSON, "strict"), templates), ITEMS);

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("F1;R2;R3;\n");
    }

    @Test
    void theReaderIsToldTheUnionOfTheFieldsAndEachTemplateSeesItsOwn() {
        // `ta` reads v in its body and kind in its conditions, which compile after it; `tb` reads w and
        // kind, one `ta` does not: the union is v, kind, w, and tb's groups are union groups 3 and 2
        final List<List<String>> told = new ArrayList<>();
        final FormatRegistry formats = FormatRegistry.builder()
                .register(new FakeFormat("fake", (route, fields, image) -> {
                    told.add(fields.names());
                    return new JsonFormat().reader(Route.parse("items[*]"), Map.of(), fields, image);
                }))
                .build();
        final String templates = record("ta", kindIs("a"), "A", "v")
                                 + ",\n" + record("tb", null, "B", "w");
        final String input = "{\"items\": [{\"kind\": \"a\", \"v\": \"1\", \"w\": \"x\"},"
                             + " {\"kind\": \"b\", \"v\": \"2\", \"w\": \"y\"}]}\n";

        final Outcome outcome = run(compile(project(read("{\"format\": \"fake\"}", "strict"), templates), formats),
                input);

        assertThat(told).containsExactly(List.of("v", "kind", "w"));
        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("A1;By;\n");
    }

    @Test
    void theReaderMakesAnImageOnlyWhereATemplateReadsIt() {
        final List<Boolean> asked = new ArrayList<>();
        final FormatRegistry formats = FormatRegistry.builder()
                .register(new FakeFormat("fake", (route, fields, image) -> {
                    asked.add(image);
                    return new JsonFormat().reader(Route.ROOT, Map.of(), fields, image);
                }))
                .build();
        final String apply = read("{\"format\": \"fake\"}", "strict");
        final String plain = record("ta", null, "A", "v");
        final String whole = record("ta", null, "A", "v")
                .replace(ref("v"), "{\"parts\": [{\"function\": {\"name\": \"image\"}}]}");

        compile(project(apply, plain), formats);
        compile(project(apply, whole), formats);

        assertThat(asked).containsExactly(false, true);
    }

    @Test
    void conditionsReadingTheRecordAreDecidedForEachRecord() {
        // Q-P6: the conditions see the record's fields; at level entry they would see none and take nothing
        final String templates = record("tb", kindIs("b"), "B", "v");

        final Outcome outcome = run(project(read(JSON, "lax"), templates), ITEMS);

        assertThat(outcome.output()).isEqualTo("B2;\n");
    }

    @Test
    void aReadIsOfAStreamAsItIs() {
        // The line's group 1 captured into bytes, read where it is held
        final String project = project(read(JSON, "strict"), record("t", null, "", "v"))
                .replace("\"match\": {\"regex\"",
                        "\"declarations\": [{\"name\": \"payload\", \"type\": \"bytes\"}],"
                        + " \"captures\": [{\"name\": \"payload\", \"select\": {\"group\": 1}}],"
                        + " \"match\": {\"regex\"")
                .replace("LINE_SELECT", "{\"parts\": [{\"capture\": {\"var_id\": \"payload\"}}]}");

        final Outcome outcome = run(project, ITEMS);

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("1;2;3;\n");
    }

    @Test
    void aReadOfXmlIsOfTheCapturedBytes() {
        final String apply = read("{\"format\": \"xml\"}", "strict");
        final String templates = record("t", null, "[{\"value-of\": " + ref("v")
                + "}, {\"text\": \"=\"}, {\"value-of\": " + ref("@k") + "}, {\"text\": \";\"}]")
                .replace(ITEMS_PATH, "{\"path\": \"e[*]\"}");

        final Outcome outcome = run(project(apply, templates),
                "<r><e k=\"x\"><v>1</v></e><e k=\"y\"><v>2</v></e></r>\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("1=x;2=y;\n");
    }

    @Test
    void aModesPathsAtSeveralRoutesAreEachOfferedTheRecordsAtTheirOwn() {
        // One reading walks both routes, the records in the document's order (design 51 step 4b2)
        final String templates = record("head", null, "H", "id").replace(ITEMS_PATH, "{\"path\": \"head\"}")
                                 + ",\n" + record("ta", kindIs("a"), "A", "v")
                                 + ",\n" + record("any", null, "*", "v");

        final Outcome outcome = run(project(read(JSON, "strict"), templates),
                "{\"items\": [{\"kind\": \"a\", \"v\": \"1\"}, {\"kind\": \"b\", \"v\": \"2\"}],"
                + " \"head\": {\"id\": \"h\", \"v\": \"not an item\"}}\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("A1;*2;Hh;\n");
    }

    @Test
    void aRecordAtOneRouteNoPathAtItTakesIsSaidByItsPlaceAmongThemAll() {
        final String templates = record("head", null, "H", "id").replace(ITEMS_PATH, "{\"path\": \"head\"}")
                                 + ",\n" + record("ta", kindIs("a"), "A", "v");

        final Outcome outcome = run(project(read(JSON, "strict"), templates),
                "{\"head\": {\"id\": \"h\"}, \"items\": [{\"kind\": \"a\", \"v\": \"1\"},"
                + " {\"kind\": \"b\", \"v\": \"2\"}]}\n");

        assertThat(outcome.output()).isEqualTo("Hh;A1;\n");
        assertThat(outcome.messages()).extracting(Message::toString).containsExactly(
                "Error\tNo template in mode 'events' took record 3");
    }

    @Test
    void anXmlElementsAttributeAndChildrenAreReadAtOnce() {
        final String apply = read("{\"format\": \"xml\"}", "strict");
        final String templates = record("kind", null, "[{\"text\": \"k=\"}, {\"value-of\": {\"parts\":"
                + " [{\"capture\": {\"group\": 0}}]}}, {\"text\": \";\"}]")
                .replace(ITEMS_PATH, "{\"path\": \"@k\"}")
                + ",\n" + record("t", null, "V", "v").replace(ITEMS_PATH, "{\"path\": \"e\"}");

        final Outcome outcome = run(project(apply, templates), "<r k=\"x\"><e><v>1</v></e><e><v>2</v></e></r>\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("k=x;V1;V2;\n");
    }

    @Test
    void routesXmlReadsAsReachingOneElementAreRefusedThoughTheyAreApartAsWritten() {
        final String apply = read("{\"format\": \"xml\"}", "strict");
        final String templates = record("one", null, "A", "v").replace(ITEMS_PATH, "{\"path\": \"e.v\"}")
                                 + ",\n" + record("two", null, "B", "v").replace(ITEMS_PATH, "{\"path\": \"e[*].v\"}");

        assertThatThrownBy(() -> compile(project(apply, templates), formats()))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' dispatches 'events', read as xml, to templates 'one', 'two': the xml"
                            + " routes 'e.v' and 'e[*].v' reach an element together, or one inside the other's, as"
                            + " xml reads them: a name without an index is each element of that name, and one"
                            + " element a list of one");
    }

    @Test
    void aValueHandedIsWalkedByEveryRouteItsModesPathsPickInTheOrderItHoldsThem() {
        // A record's map dispatched on, read without a reader (design 51 step 4b2)
        final String doc = atRoot(record("doc", null, "[{\"apply-templates\": {\"select\": " + ref("body")
                                                     + ", \"mode\": \"parts\"}}]"));
        final String a = record("a", null, "A", "x").replace(ITEMS_PATH, "{\"path\": \"a\"}")
                .replace("\"mode\": \"events\"", "\"mode\": \"parts\"");
        final String b = record("b", null, "B", "x").replace(ITEMS_PATH, "{\"path\": \"b[*]\"}")
                .replace("\"mode\": \"events\"", "\"mode\": \"parts\"");

        final Outcome outcome = run(project(read(JSON, "strict"), doc + ",\n" + a + ",\n" + b),
                "{\"body\": {\"b\": [{\"x\": \"1\"}, {\"x\": \"2\"}], \"a\": {\"x\": \"0\"}}}\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("B1;B2;A0;\n");
    }

    @Test
    void aValueHandedToPathsAtOneRouteIsBuiltAlongIt() {
        // What the paths read of the value is what lies on their route, not the value's own members
        final String doc = atRoot(record("doc", null, "[{\"apply-templates\": {\"select\": " + ref("body")
                                                     + ", \"mode\": \"parts\"}}]"));
        final String b = record("b", null, "B", "x").replace(ITEMS_PATH, "{\"path\": \"b[*].c\"}")
                .replace("\"mode\": \"events\"", "\"mode\": \"parts\"");

        final Outcome outcome = run(project(read(JSON, "strict"), doc + ",\n" + b),
                "{\"body\": {\"x\": \"no\", \"b\": [{\"c\": {\"x\": \"1\"}}, {\"c\": {\"x\": \"2\"}}]}}\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("B1;B2;\n");
    }

    @Test
    void theDefaultModeIsNamedAsSuchWhenItReadsRecords() {
        // Its records' messages name the mode only when one is said (design 50 step 2e), and the
        // default mode has no name of its own to say
        final String onlyA = inDefaultMode(record("ta", kindIs("a"), "A", "v"));
        final String two = atRoot(inDefaultMode(record("ta", null, "A", "v")
                                         + ",\n" + record("tb", null, "B", "v")));
        final String strict = inDefaultMode(read(JSON, "strict"));
        final String gated = inDefaultMode(read(JSON, "strict"))
                .replace("\"dispatch\"", "\"ignore_errors\": true, \"dispatch\"");

        final Outcome untaken = run(project(strict, onlyA), ITEMS);
        final Outcome unreadable = run(project(gated, two), "{\"v\": \"1\"\n");

        assertThat(untaken.messages()).extracting(Message::toString).containsExactly(
                "Error\tNo template in the default mode took 2 records, the first of them record 2");
        assertThat(unreadable.messages().getFirst().text())
                .startsWith("The default mode could not read a record: ");
    }

    @Test
    void aRecordThatCannotBeReadIsSaidByTheModeWhereMoreThanOneTemplateReads() {
        final String templates = atRoot(record("ta", null, "A", "v")
                                        + ",\n" + record("tb", null, "B", "v"));
        final String apply = read(JSON, "strict")
                .replace("\"mode\"", "\"ignore_errors\": true, \"mode\"");

        final Outcome outcome = run(project(apply, templates), "{\"v\": \"1\"\n");

        assertThat(outcome.messages()).extracting(Message::severity).containsOnly(Severity.ERROR);
        assertThat(outcome.messages().getFirst().text()).startsWith("Mode 'events' could not read a record: ");
    }

    @Test
    void aModeOfRecordsHandedValuesTakesTheSameStrategy() {
        // The document's record hands its `items` list on: each element a record, offered by the
        // mode's strategy and its conditions decided for each, as a read's are
        final String apply = read(JSON, "strict");
        final String doc = """
                {"id": "00000000-0000-0000-0000-000000000020", "name": "doc", "mode": "events",
                 "match": "path",
                 "body": [{"apply-templates": {"select": LABEL, "mode": "items", "dispatch": "lax"}}]}"""
                .replace("LABEL", ref("items"));
        final String templates = doc + ",\n" + atRoot(record("ta", kindIs("a"), "A", "v")
                .replace("\"mode\": \"events\"", "\"mode\": \"items\""))
                                 + ",\n" + atRoot(record("tc", kindIs("c"), "C", "v")
                .replace("\"mode\": \"events\"", "\"mode\": \"items\""));

        final Outcome outcome = run(project(apply, templates), ITEMS);

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("A1;C3;\n");
    }

    @Test
    void aReadOfACaptureDecodesItFromTheEncodingItWasMatchedIn() {
        // A JSON payload in a windows-1252 line, as json_in_log_line's on such a feed: the group is
        // text in windows-1252, and is read as such, as a stream captured from it is
        final String project = project(read(JSON, "strict"), record("t", null, "", "v"))
                .replace("\"encoding\": \"utf-8\"", "\"encoding\": \"windows-1252\"");
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        final List<Message> messages = Run.stream(compile(project, formats()),
                new ByteArrayInputStream("{\"items\": [{\"v\": \"café\"}, {\"v\": \"€1\"}]}\n"
                        .getBytes(Charset.forName("windows-1252"))),
                new XmlByteSink(output), Instrument.NONE, RunMode.NORMAL, Services.NONE);

        assertThat(messages).isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("café;€1;\n");
    }

    @Test
    void aReadersCallOfACaptureDispatchedReadsItsRecords() {
        // A reader's call binds its events, and the dispatch reads them by the mode's templates
        // (design 51 step 3b)
        final Outcome outcome = run(project(called("json", null), record("t", null, "", "v")),
                ITEMS);

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("1;2;3;\n");
    }

    @Test
    void aReadersCallOfBytesHeldInAVariableReadsThemAsTheyAre() {
        final String project = project(called("json", null), record("t", null, "", "v"))
                .replace("\"match\": {\"regex\"",
                        "\"declarations\": [{\"name\": \"payload\", \"type\": \"bytes\"}],"
                        + " \"captures\": [{\"name\": \"payload\", \"select\": {\"group\": 1}}],"
                        + " \"match\": {\"regex\"")
                .replace("LINE_SELECT", "{\"parts\": [{\"capture\": {\"var_id\": \"payload\"}}]}");

        final Outcome outcome = run(project, ITEMS);

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("1;2;3;\n");
    }

    @Test
    void aReadersCallOfACaptureReadsByTheEncodingTheCaptureCarries() {
        // With no encoding on the call, the group is read in the windows-1252 it was matched in
        // (design 51 M24)
        assertThat(inWindows1252(called("json", null), "{\"items\": [{\"v\": \"café\"}, {\"v\": \"€1\"}]}\n"
                .getBytes(Charset.forName("windows-1252")))).isEqualTo("café;€1;\n");
    }

    @Test
    void aReadersCallOfACaptureReadsByItsOwnEncodingAheadOfTheCaptures() {
        // UTF-8 in a windows-1252 line, which the call says it is in: read as UTF-8, where the
        // capture's own encoding would make é two characters
        assertThat(inWindows1252(called("json", "utf-8"),
                "{\"items\": [{\"v\": \"café\"}]}\n".getBytes(StandardCharsets.UTF_8))).isEqualTo("café;\n");
    }

    @Test
    void aReadersCallOfACaptureThatIsNoJsonSaysWhyAsTheReadDid() {
        final Outcome called = run(project(called("json", null), record("t", null, "", "v")),
                "not json\n");
        final Outcome read = run(project(read(JSON, "strict"), record("t", null, "", "v")),
                "not json\n");

        assertThat(called.messages()).isNotEmpty();
        assertThat(called).isEqualTo(read);
    }

    @Test
    void conditionsReadTheParentsMatchCountForEveryRecord() {
        // The line is the parent's first match: `ta`'s conditions see 1 for every record, not the count
        // its own second record left
        final String count = "{\"ref\": {\"parts\": [{\"function\": {\"name\": \"matchCount\"}}]}, \"as\": \"number\"}";
        final String templates = record("ta",
                "{\"eq\": {\"left\": " + count + ", \"right\": {\"value\": 1}}}", "A", "v")
                                 + ",\n" + record("tb", null, "B", "v");

        final Outcome outcome = run(project(read(JSON, "strict"), templates), ITEMS);

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("A1;A2;A3;\n");
    }

    /// Design 51 M10: the line is the parent's first match, so `ta`, at its second only, is no
    /// candidate for any record, and `tb` takes them all; at its first, `ta` takes every record,
    /// past its own first.
    @Test
    void aTemplateCountingItsParentsMatchesIsOfferedTheRecordsOnlyAtThose() {
        final String atSecond = record("ta", null, "A", "v")
                .replace("\"match\"", "\"match_limits\": {\"only_match\": [2], \"of\": \"parent\"}, \"match\"")
                                + ",\n" + record("tb", null, "B", "v");
        final String atFirst = atSecond.replace("[2]", "[1]");

        assertThat(run(project(read(JSON, "strict"), atSecond), ITEMS).output()).isEqualTo("B1;B2;B3;\n");
        assertThat(run(project(read(JSON, "strict"), atFirst), ITEMS).output()).isEqualTo("A1;A2;A3;\n");
    }

    /// One not at its parent's place can take no record, so it holds no reading open: the others at
    /// their `max_match`, the reading stops as quietly as it would without it.
    @Test
    void aTemplateNotAtItsParentsPlaceHoldsNoReadingOpen() {
        final String templates = record("ta", null, "A", "v")
                .replace("\"match\"", "\"match_limits\": {\"max_match\": 1, \"only_match\": [2], \"of\": \"parent\"}, "
                                    + "\"match\"")
                                 + ",\n" + record("tb", null, "B", "v")
                .replace("\"match\"", "\"match_limits\": {\"max_match\": 1}, \"match\"");

        final Outcome outcome = run(project(read(JSON, "strict"), templates),
                "{\"items\": [{\"kind\": \"a\", \"v\": \"1\"}, {\"kind\": \"b\", \"v\": \"2\"}, {\"kind\":}]}\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("B1;\n");
    }

    @Test
    void theReadingStopsQuietlyOnceEveryTemplateIsAtItsMaxMatch() {
        // The records past the limit are not read, so a strict mode says nothing of them, and the
        // malformed tail is never reached
        final String templates = record("first", null, "F", "v")
                .replace("\"match\"", "\"match_limits\": {\"max_match\": 1}, \"match\"");

        final Outcome outcome = run(project(read(JSON, "strict"), templates),
                "{\"items\": [{\"kind\": \"a\", \"v\": \"1\"}, {\"kind\": \"b\", \"v\": \"2\"}, {\"kind\":}]}\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("F1;\n");
    }

    @Test
    void aRecordThatCannotBeReadEndsTheRunWhereNoTemplateReadsRecords() {
        // No record template can have set ignore_errors, so nothing gates it
        final String named = """
                {"id": "00000000-0000-0000-0000-000000000023", "name": "helper", "mode": "events", "body": []}""";

        final Outcome outcome = run(project(read(JSON, "strict"), named), "{\"v\": \"1\"\n");

        assertThat(outcome.messages()).extracting(Message::severity).containsExactly(Severity.FATAL);
        assertThat(outcome.messages().getFirst().text()).startsWith("Mode 'events' could not read a record: ");
    }

    @Test
    void anyInheritedFromTheSourceIsRefusedSayingWhereItCameFrom() {
        final String project = project(read(JSON, "strict").replace(", \"dispatch\": \"strict\"", ""),
                record("t", null, "", "v"))
                .replace("\"encoding\": \"utf-8\"}", "\"encoding\": \"utf-8\", \"dispatch\": \"any\"}");

        assertThatThrownBy(() -> compile(project, formats()))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' dispatches into mode 'events', whose templates are records, as 'any',"
                            + " the source's default: a record is offered whole, and any and lexer are about bytes"
                            + " at a cursor; strict, lax or classify choose between records, and one set on the"
                            + " apply-templates overrides the default");
    }

    @Test
    void anUnregisteredFormatIsRefused() {
        assertThatThrownBy(() -> compile(project(read("{\"format\": \"avro\"}", "strict"),
                record("t", null, "", "v")), FormatRegistry.EMPTY))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown function or format: 'avro' (no functions or formats are registered)");
    }

    @Test
    void anOptionTheFormatDoesNotTakeIsRefusedByTheFormat() {
        assertThatThrownBy(() -> compile(project(read("{\"format\": \"json\", \"options\": {\"strict\": \"yes\"}}",
                "strict"), record("t", null, "", "v")), formats()))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' calls json: The json format takes no option 'strict'");
    }

    @Test
    void aByteTemplateInAModeAReadersEventsReachIsRefused() {
        final String bytes = """
                {"id": "00000000-0000-0000-0000-000000000021", "name": "bytes", "mode": "events",
                 "match": {"regex": {"pattern": "x"}}, "body": []}""";

        assertThatThrownBy(() -> compile(project(read(JSON, "strict"), bytes), formats()))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'bytes' matches bytes in mode 'events', which template 'line' dispatches the"
                            + " events of its json reader into: a reader hands a mode records, and only record"
                            + " templates match them");
    }

    @Test
    void anyAndLexerAreRefusedIntoAModeOfRecords() {
        for (final String dispatch : new String[]{"any", "lexer"}) {
            assertThatThrownBy(() -> compile(project(read(JSON, dispatch),
                    record("t", null, "", "v")), formats()))
                    .as(dispatch)
                    .isInstanceOf(ConfigException.class)
                    .hasMessage("Template 'line' dispatches into mode 'events', whose templates are records, as '"
                                + dispatch + "': a record is offered whole, and any and lexer are about bytes at a "
                                + "cursor; strict, lax or classify choose between records");
        }
    }

    @Test
    void anyIsRefusedIntoAModeOfRecordsHandedValues() {
        final String doc = """
                {"id": "00000000-0000-0000-0000-000000000020", "name": "doc", "mode": "events",
                 "match": "path",
                 "body": [{"apply-templates": {"select": LABEL, "mode": "items", "dispatch": "any"}}]},
                {"id": "00000000-0000-0000-0000-000000000022", "name": "item", "mode": "items",
                 "match": "path", "body": []}"""
                .replace("LABEL", ref("items"));

        assertThatThrownBy(() -> compile(project(read(JSON, "strict"), doc), formats()))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'doc' dispatches into mode 'items', whose templates are records, "
                                        + "as 'any'");
    }

    // The document dispatching each line, the line reading its group 1 as SELECT says into mode
    // `events`
    private static final String PROJECT = """
            {"name": "read", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
               "match": {"regex": {"pattern": "([^\\\\n]*)\\\\n"}},
               "body": [APPLY, {"text": "\\n"}]},
              TEMPLATES
             ]}
            """;

    private static String project(final String apply, final String templates) {
        return PROJECT.replace("APPLY", apply).replace("TEMPLATES", templates);
    }

    // A reader's call of the line's group 1 (or LINE_SELECT, where a test replaces it), the format,
    // route and options `reader` names as a read's JSON did, its events bound to `events` and
    // dispatched into mode `events`
    private static String read(final String reader, final String dispatch) {
        return "{\"call\": " + reader.replace("{\"format\": ", "{\"select\": [LINE_SELECT], \"name\": \"events\","
                                               + " \"function\": ")
               + "}, {\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"var_id\": \"events\"}}]},"
               + " \"dispatch\": \"" + dispatch + "\", \"mode\": \"events\"}}";
    }

    // A reader's call of the line's group 1 (or LINE_SELECT), its events bound to `events` and
    // dispatched into mode `events` (design 51 step 3b)
    private static String called(final String format, final String encoding) {
        return "{\"call\": {\"function\": \"" + format + "\", \"select\": [LINE_SELECT]"
               + (encoding == null ? "" : ", \"encoding\": \"" + encoding + "\"") + ", \"name\": \"events\"}},"
               + " {\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"var_id\": \"events\"}}]},"
               + " \"dispatch\": \"strict\", \"mode\": \"events\"}}";
    }

    // What a configuration declaring its input windows-1252, whose line holds the apply, writes
    // from an input, which says nothing
    private static String inWindows1252(final String apply, final byte[] input) {
        final CompiledProject compiled = compile(project(apply, record("t", null, "", "v"))
                .replace("\"encoding\": \"utf-8\"}", "\"encoding\": \"windows-1252\"}"), formats());
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Run.stream(compiled, new ByteArrayInputStream(input),
                new XmlByteSink(output), Instrument.NONE, RunMode.NORMAL, Services.NONE);
        assertThat(messages).isEmpty();
        return output.toString(StandardCharsets.UTF_8);
    }

    // A path template in mode `events` at the items of each line's document, writing its prefix, its
    // field `field` and a semicolon
    private static String record(final String name,
                                 final String test,
                                 final String prefix,
                                 final String field) {
        return record(name, test, "[{\"text\": \"" + prefix + "\"}, {\"value-of\": " + ref(field)
                                           + "}, {\"text\": \";\"}]");
    }

    // A path template in mode `events` at the items of each line's document, with the conditions'
    // test, or null for none, and the body given
    private static String record(final String name, final String test, final String body) {
        final String match = test == null
                ? ITEMS_PATH
                : ITEMS_PATH.replace("}", ", \"conditions\": {\"test\": " + test + "}}");
        return "{\"id\": \"" + id(name) + "\", \"name\": \"" + name + "\", \"mode\": \"events\","
               + " \"match\": " + match + ", \"body\": " + body + "}";
    }

    // Templates as given, their paths moved to what is dispatched, a document of one record
    private static String atRoot(final String templates) {
        return templates.replace(ITEMS_PATH, "\"path\"")
                .replace("{\"path\": \"items[*]\", \"conditions\"", "{\"path\": {}, \"conditions\"");
    }

    // An apply or template as given, moved from mode `events` to the default mode
    private static String inDefaultMode(final String json) {
        return json.replace(", \"mode\": \"events\"", "");
    }

    // A template id made from its name, which is unique in each test
    private static String id(final String name) {
        return "00000000-0000-0000-0000-" + String.format("%012x", Math.abs(name.hashCode()) % 0xffffffffffL);
    }

    private static String kindIs(final String kind) {
        return "{\"eq\": {\"left\": " + operand("kind") + ", \"right\": {\"value\": \"" + kind + "\"}}}";
    }

    // A label as a comparison's operand
    private static String operand(final String label) {
        return "{\"ref\": " + ref(label) + "}";
    }

    private static String ref(final String label) {
        return "{\"parts\": [{\"capture\": {\"label\": \"" + label + "\"}}]}";
    }

    private static FormatRegistry formats() {
        return FormatRegistry.builder().register(new JsonFormat()).register(new XmlFormat()).build();
    }

    private static CompiledProject compile(final String project, final FormatRegistry formats) {
        return Shapeshifter.compile(ProjectReader.read(project.replace("LINE_SELECT",
                "{\"parts\": [{\"capture\": {\"group\": 1}}]}")), FunctionRegistry.EMPTY, formats);
    }

    private static Outcome run(final String project, final String input) {
        return run(compile(project, formats()), input);
    }

    private static Outcome run(final CompiledProject project, final String input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Run.stream(project,
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, Services.NONE);
        return new Outcome(output.toString(StandardCharsets.UTF_8), messages);
    }

    private record Outcome(String output, List<Message> messages) {

    }
}
