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


package stroom.shapeshifter.client.model;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.OutputNode.Call;
import stroom.shapeshifter.config.OutputNode.Holder;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.shared.ShapeshifterFormats;
import stroom.shapeshifter.shared.ShapeshifterFormats.OptionType;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A reader's call made from the `call` card's form (design 50 step 4b, design 51 step 3e).
class TestReadForms {

    private static final Path FIXTURES = Paths.get(
            "..", "stroom-shapeshifter", "stroom-shapeshifter-engine", "src", "test", "resources", "fixtures");

    private static final ShapeshifterFormats.Format JSON = new ShapeshifterFormats.Format("json", true, false,
            List.of());
    private static final List<ShapeshifterFormats.Option> OPTIONS = List.of(
            new ShapeshifterFormats.Option("separator", OptionType.TEXT, "What divides the fields."),
            new ShapeshifterFormats.Option("skip", OptionType.INTEGER, "Lines passed over."),
            new ShapeshifterFormats.Option("header", OptionType.BOOLEAN, "Whether the first names them."));
    private static final ShapeshifterFormats.Format DELIMITED = new ShapeshifterFormats.Format("delimited",
            false, false, OPTIONS);

    // The formats the fixtures' readers name, which their calls are told from functions by
    private static final Set<String> FIXTURE_FORMATS = Set.of("json", "xml", "parquet", "delimited");

    @Test
    void theFormatsNamesAreWhatACallMayNameAsAReader() {
        assertThat(ReadForms.names(new ShapeshifterFormats(List.of(JSON, DELIMITED))))
                .containsExactlyInAnyOrder("json", "delimited");
        assertThat(ReadForms.names(new ShapeshifterFormats(null))).isEmpty();
        assertThat(ReadForms.names(null)).isEmpty();
    }

    @Test
    void aCallOfNoFormatIsTheCallAsFormed() {
        assertThat(ReadForms.call(formed("upper"), null, "people[*]", Map.of("skip", "2"), null))
                .isEqualTo(formed("upper"));
    }

    @Test
    void aCallOfAFormatNotKnownKeepsTheRouteAndOptionsItWasWrittenWith() {
        final Call written = call("avro", Route.parse("rows[*]"), Map.of("schema", "s"));

        assertThat(ReadForms.call(formed("avro"), null, "", Map.of(), written)).isEqualTo(written);
        // Written as another function, nothing of it is kept
        assertThat(ReadForms.call(formed("json"), null, "", Map.of(), written)).isEqualTo(formed("json"));
    }

    @Test
    void aFormatAndARouteAreTheReader() {
        final Call reader = ReadForms.call(formed("json"), JSON, " people[*] ", Map.of(), null);

        assertThat(reader).isEqualTo(call("json", Route.parse("people[*]"), Map.of()));
    }

    @Test
    void aBlankRouteIsTheRecordsTheFormatStartsWith() {
        assertThat(ReadForms.call(formed("json"), JSON, "  ", Map.of(), null).route()).isNull();
    }

    @Test
    void aRouteIsIgnoredWhereTheFormatTakesNone() {
        assertThat(ReadForms.call(formed("delimited"), DELIMITED, "rows[*]", Map.of(), null).route()).isNull();
    }

    @Test
    void aRouteWrittenOnAFormatThatTakesNoneIsKept() {
        final Call written = call("delimited", Route.parse("rows[*]"), Map.of());
        assertThat(ReadForms.call(formed("delimited"), DELIMITED, "", Map.of(), written).route().text())
                .isEqualTo("rows[*]");
        final Call other = call("xml", Route.parse("rows[*]"), Map.of());
        assertThat(ReadForms.call(formed("delimited"), DELIMITED, "", Map.of(), other).route()).isNull();
    }

    @Test
    void aRouteThatIsNoRouteIsRefused() {
        assertThatThrownBy(() -> ReadForms.call(formed("json"), JSON, "$.people", Map.of(), null))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("a route has no '$'");
    }

    @Test
    void optionsAreWrittenInTheFormatsOrderEmptyOnesLeftOut() {
        final Map<String, String> values = new LinkedHashMap<>();
        values.put("header", "true");
        values.put("skip", " 2 ");
        values.put("separator", "");
        assertThat(options(values, null))
                .containsExactly(Map.entry("skip", "2"), Map.entry("header", "true"));
    }

    @Test
    void textIsKeptAsTypedSpacesAndAll() {
        assertThat(options(Map.of("separator", " "), null)).containsExactly(Map.entry("separator", " "));
        assertThat(options(Map.of("separator", "\t"), null)).containsExactly(Map.entry("separator", "\t"));
    }

    @Test
    void aWholeNumberOfOnlySpacesIsLeftOut() {
        assertThat(options(Map.of("skip", "  "), null)).isEmpty();
    }

    @Test
    void aTrueOrFalseOptionIsWrittenAsPickedAndItsDefaultLeftOut() {
        assertThat(options(Map.of("header", "false"), null)).containsExactly(Map.entry("header", "false"));
        assertThat(options(Map.of("header", ""), null)).isEmpty();
        // Written as neither, and left as it was
        assertThat(options(Map.of("header", "yes"), null)).containsExactly(Map.entry("header", "yes"));
    }

    @Test
    void aWholeNumberOptionHoldingAnythingElseIsRefused() {
        assertThatThrownBy(() -> options(Map.of("skip", "two"), null))
                .isInstanceOf(ConfigException.class)
                .hasMessage("skip is a whole number: two");
        assertThat(options(Map.of("skip", "-1"), null)).containsEntry("skip", "-1");
    }

    @Test
    void anOptionWrittenThatTheFormatDoesNotListIsKeptAfterTheOthers() {
        final Call written = call("delimited", null, Map.of("quote", "'"));
        assertThat(options(Map.of("separator", ","), written))
                .containsExactly(Map.entry("separator", ","), Map.entry("quote", "'"));
    }

    @Test
    void anotherFormatsOptionsAreNotKept() {
        final Call written = call("xml", null, Map.of("quote", "'"));
        assertThat(options(Map.of(), written)).isEmpty();
    }

    @Test
    void theCallsArgumentsEncodingAndNameAreKept() {
        final Call formed = new Call("json", List.of(RefExpression.group(1)), null, Map.of(), "utf-16", "rows");

        assertThat(ReadForms.call(formed, JSON, "people[*]", Map.of(), null))
                .isEqualTo(new Call("json", List.of(RefExpression.group(1)), Route.parse("people[*]"), Map.of(),
                        "utf-16", "rows"));
    }

    @Test
    void theRouteIsShownAsWrittenAndTheRootAsNothing() {
        assertThat(ReadForms.routeText(null)).isEmpty();
        assertThat(ReadForms.routeText(call("json", null, Map.of()))).isEmpty();
        assertThat(ReadForms.routeText(call("json", Route.ROOT, Map.of()))).isEmpty();
        assertThat(ReadForms.routeText(call("json", Route.parse("people[*]"), Map.of()))).isEqualTo("people[*]");
    }

    @Test
    void everyFixturesReaderIsTheCallItsFormMakesAgain() throws IOException {
        // What the card opens with, saved untouched: the format Stroom's own are, a route taken
        // and no option listed, so a fixture's options are kept as written
        final List<Call> readers = new ArrayList<>();
        for (final String set : List.of("projects", "native")) {
            try (Stream<Path> dirs = Files.list(FIXTURES.resolve(set))) {
                for (final Path config : dirs.map(dir -> dir.resolve("project.json")).filter(Files::exists)
                        .toList()) {
                    for (final Template template : ProjectText.parse(Files.readString(config)).templates()) {
                        collectReaders(template.body(), readers);
                    }
                }
            }
        }
        assertThat(readers).as("the fixtures' readers").hasSizeGreaterThan(10);
        for (final Call reader : readers) {
            final ShapeshifterFormats.Format format = new ShapeshifterFormats.Format(reader.function(), true, false,
                    List.of());
            final Call formed = new Call(reader.function(), reader.select(), null, Map.of(), reader.encoding(),
                    reader.name());
            assertThat(ReadForms.call(formed, format, ReadForms.routeText(reader), Map.of(), reader))
                    .isEqualTo(reader);
        }
    }

    @Test
    void aWholeNumberIsDigitsAfterAnOptionalMinus() {
        assertThat(ReadForms.wholeNumber("12")).isTrue();
        assertThat(ReadForms.wholeNumber("-3")).isTrue();
        assertThat(ReadForms.wholeNumber("-")).isFalse();
        assertThat(ReadForms.wholeNumber("1.5")).isFalse();
        assertThat(ReadForms.wholeNumber("")).isFalse();
        assertThat(ReadForms.wholeNumber("9223372036854775807")).isTrue();
        assertThat(ReadForms.wholeNumber("99999999999999999999")).isFalse();
    }

    @Test
    void aReaderIsSaidAsALineOfItsFormatAndRouteAndOneOfItsOptions() {
        final Call routed = call("json", Route.parse("people[*]"), Map.of());
        assertThat(ReadForms.readLine(routed)).isEqualTo("json, its records at people[*]");
        assertThat(ReadForms.optionsLine(routed)).isEqualTo("no options set");
        final Map<String, String> options = new LinkedHashMap<>();
        options.put("header", "true");
        options.put("skip", "2");
        final Call delimited = call("delimited", null, options);
        assertThat(ReadForms.readLine(delimited)).isEqualTo("delimited, its records where it starts");
        assertThat(ReadForms.optionsLine(delimited)).isEqualTo("options header=true, skip=2");
    }

    @Test
    void aReadersRouteAndOptionsWithNoFormAreSaidToBeKept() {
        // The review of 3e: a format not known here has no form, so what is kept is said
        final Call written = call("avro", Route.parse("rows[*]"), Map.of("schema", "s"));

        assertThat(ReadForms.keptNote(written, "avro", null)).isEqualTo("No form for 'avro' here, as this Stroom"
                + " is not known to have that format: its route and options are kept as written: rows[*] schema=s");
        // A form shows them, another function keeps nothing, and a reader with neither has nothing unseen
        assertThat(ReadForms.keptNote(written, "avro", JSON)).isNull();
        assertThat(ReadForms.keptNote(written, "upper", null)).isNull();
        assertThat(ReadForms.keptNote(call("avro", null, Map.of()), "avro", null)).isNull();
        assertThat(ReadForms.keptNote(null, "avro", null)).isNull();
    }

    @Test
    void aTrialNamesTheModeItsEventsGoIntoOrSaysNothingDispatchesThem() {
        final Call reader = call("json", null, Map.of());
        final OutputNode.ApplyDirective intoPeople = new OutputNode.ApplyDirective(Instructions.read("events"),
                "people", null, OutputNode.ApplyDirective.DEFAULT_MAX_DEPTH, false, null);
        final OutputNode.ApplyDirective intoDefault = new OutputNode.ApplyDirective(Instructions.read("events"),
                null, null, OutputNode.ApplyDirective.DEFAULT_MAX_DEPTH, false, null);

        assertThat(ReadForms.subject(reader, intoPeople)).isEqualTo("json into mode people");
        assertThat(ReadForms.subject(reader, intoDefault)).isEqualTo("json into mode " + Modes.label(null));
        assertThat(ReadForms.subject(reader, null)).isEqualTo("json, its events not dispatched yet");
        assertThat(ReadForms.undispatched(reader))
                .isEqualTo("Nothing dispatches 'events' yet: each record is listed with no fields.");
        assertThat(ReadForms.undispatched(new Call("json", List.of(), null)))
                .isEqualTo("The call binds its events to no name yet: each record is listed with no fields.");
    }

    @Test
    void theTrialsFieldsAreALineForEachRecordTemplateInTheMode() {
        final Project project = new Project("p", 5, null, List.of(
                Templates.withMatch(Templates.create("person", "people", false),
                        new MatchExpression.Record(List.of("name", "items"))),
                Templates.withMatch(Templates.create("any", "people", false), new MatchExpression.Record(List.of())),
                Templates.withBody(Templates.create("line", "lines", false), List.of())), null);
        assertThat(ReadForms.fieldLines(project, "people")).containsExactly(
                "person: name, items",
                "any: the labels its body reads, which the trial does not list");
        assertThat(ReadForms.fieldLines(project, "lines")).containsExactly(
                "Mode 'lines' has no record template yet: each record is listed with no fields.");
    }

    // A call of a function or format of the input, binding `events`, as the rest of the form makes it
    private static Call formed(final String function) {
        return new Call(function, List.of(RefExpression.group(0)), "events");
    }

    // The same, with a reader's route and options
    private static Call call(final String function, final Route route, final Map<String, String> options) {
        return new Call(function, List.of(RefExpression.group(0)), route, options, null, "events");
    }

    // The options of a delimited reader the form makes from the values given
    private static Map<String, String> options(final Map<String, String> values, final Call written) {
        return ReadForms.call(formed("delimited"), DELIMITED, "", values, written).options();
    }

    // Every reader's call, at every depth
    private static void collectReaders(final List<OutputNode> body, final List<Call> into) {
        for (final OutputNode node : body) {
            if (node instanceof final Call call && FIXTURE_FORMATS.contains(call.function())) {
                into.add(call);
            }
            if (node instanceof final Holder holder) {
                for (final List<OutputNode> branch : holder.bodies()) {
                    collectReaders(branch, into);
                }
            }
        }
    }
}
