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
        assertThat(ReadForms.call(formed("upper"), null, Map.of("skip", "2"), null))
                .isEqualTo(formed("upper"));
    }

    @Test
    void aCallOfAFormatNotKnownKeepsTheOptionsItWasWrittenWith() {
        final Call written = call("avro", Map.of("schema", "s"));

        assertThat(ReadForms.call(formed("avro"), null, Map.of(), written)).isEqualTo(written);
        // Written as another function, nothing of it is kept
        assertThat(ReadForms.call(formed("json"), null, Map.of(), written)).isEqualTo(formed("json"));
    }

    @Test
    void aFormatWithNoOptionsSetIsTheReaderAsFormed() {
        assertThat(ReadForms.call(formed("json"), JSON, Map.of(), null)).isEqualTo(call("json", Map.of()));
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
        final Call written = call("delimited", Map.of("quote", "'"));
        assertThat(options(Map.of("separator", ","), written))
                .containsExactly(Map.entry("separator", ","), Map.entry("quote", "'"));
    }

    @Test
    void anotherFormatsOptionsAreNotKept() {
        final Call written = call("xml", Map.of("quote", "'"));
        assertThat(options(Map.of(), written)).isEmpty();
    }

    @Test
    void theCallsArgumentsEncodingAndNameAreKept() {
        final Call formed = new Call("json", List.of(RefExpression.group(1)), Map.of(), "utf-16", "rows");

        assertThat(ReadForms.call(formed, JSON, Map.of(), null)).isEqualTo(formed);
    }

    @Test
    void everyFixturesReaderIsTheCallItsFormMakesAgain() throws IOException {
        // What the card opens with, saved untouched: the format Stroom's own are, and no option
        // listed, so a fixture's options are kept as written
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
            final Call formed = new Call(reader.function(), reader.select(), Map.of(), reader.encoding(),
                    reader.name());
            assertThat(ReadForms.call(formed, format, Map.of(), reader)).isEqualTo(reader);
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
    void aReaderIsSaidAsALineOfItsFormatAndItsModesRouteAndOneOfItsOptions() {
        // The route is the paths' of the mode the events are dispatched into (design 51 step 4b1)
        final Project project = new Project("p", 5, null, List.of(
                Templates.withMatch(Templates.create("person", "people", false),
                        new MatchExpression.Path(Route.parse("people[*]"))),
                Templates.withMatch(Templates.create("row", "rows", false), new MatchExpression.Path(Route.ROOT))),
                null);
        final Call json = call("json", Map.of());
        assertThat(ReadForms.readLine(json, project, into("people"))).isEqualTo("json, its records at people[*]");
        assertThat(ReadForms.readLine(json, project, into("rows"))).isEqualTo("json, its records where it starts");
        assertThat(ReadForms.readLine(json, project, null)).isEqualTo("json, its records where it starts");
        assertThat(ReadForms.optionsLine(json)).isEqualTo("no options set");
        final Map<String, String> options = new LinkedHashMap<>();
        options.put("header", "true");
        options.put("skip", "2");
        final Call delimited = call("delimited", options);
        assertThat(ReadForms.optionsLine(delimited)).isEqualTo("options header=true, skip=2");
    }

    @Test
    void aModesRouteIsTheFirstItsPathsNameAndNoneWhereTheyNameNone() {
        final Project project = new Project("p", 5, null, List.of(
                Templates.withMatch(Templates.create("all", "people", false), new MatchExpression.Path(Route.ROOT)),
                Templates.withMatch(Templates.create("person", "people", false),
                        new MatchExpression.Path(Route.parse("people[*]"))),
                Templates.withBody(Templates.create("line", "lines", false), List.of())), null);

        assertThat(ReadForms.route(project, "people")).isEqualTo(Route.parse("people[*]"));
        assertThat(ReadForms.route(project, "lines")).isNull();
        assertThat(ReadForms.route(null, "people")).isNull();
    }

    @Test
    void aModeWhosePathsPickSeveralRoutesIsSaidToReadAtEach() {
        // A reader walks every route its mode's paths pick at once (design 51 step 4b2)
        final Project project = new Project("p", 5, null, List.of(
                Templates.withMatch(Templates.create("head", "doc", false),
                        new MatchExpression.Path(Route.parse("head"))),
                Templates.withMatch(Templates.create("item", "doc", false),
                        new MatchExpression.Path(Route.parse("items[*]"))),
                Templates.withMatch(Templates.create("other", "doc", false),
                        new MatchExpression.Path(Route.parse("head")))), null);

        assertThat(ReadForms.routes(project, "doc")).containsExactly(Route.parse("head"), Route.parse("items[*]"));
        assertThat(ReadForms.readLine(call("json", Map.of()), project, into("doc")))
                .isEqualTo("json, its records at head and items[*]");
        assertThat(ReadForms.newPath(project, "doc")).isEqualTo(new MatchExpression.Path(Route.parse("head")));
    }

    @Test
    void aNewPathIsAtItsModesRouteOrTheRoot() {
        // A template made a path, by the line, the workbench or the panel, joins its mode's first
        // route; a root path there would hold the others
        final Project project = new Project("p", 5, null, List.of(
                Templates.withMatch(Templates.create("person", "people", false),
                        new MatchExpression.Path(Route.parse("people[*]")))), null);

        assertThat(ReadForms.newPath(project, "people")).isEqualTo(new MatchExpression.Path(Route.parse("people[*]")));
        assertThat(ReadForms.newPath(project, "rows")).isEqualTo(new MatchExpression.Path(Route.ROOT));
    }

    @Test
    void aReadersOptionsWithNoFormAreSaidToBeKept() {
        // The review of 3e: a format not known here has no form, so what is kept is said
        final Call written = call("avro", Map.of("schema", "s"));

        assertThat(ReadForms.keptNote(written, "avro", null)).isEqualTo("No form for 'avro' here, as this Stroom"
                + " is not known to have that format: its options are kept as written: schema=s");
        // A form shows them, another function keeps nothing, and a reader with neither has nothing unseen
        assertThat(ReadForms.keptNote(written, "avro", JSON)).isNull();
        assertThat(ReadForms.keptNote(written, "upper", null)).isNull();
        assertThat(ReadForms.keptNote(call("avro", Map.of()), "avro", null)).isNull();
        assertThat(ReadForms.keptNote(null, "avro", null)).isNull();
    }

    @Test
    void aTrialNamesTheModeItsEventsGoIntoOrSaysNothingDispatchesThem() {
        final Call reader = call("json", Map.of());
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
    void theTrialsTemplatesAreALineForEachPathTemplateInTheMode() {
        final Project project = new Project("p", 5, null, List.of(
                Templates.withMatch(Templates.create("person", "people", false),
                        new MatchExpression.Path(Route.parse("people[*]"))),
                Templates.withMatch(Templates.create("any", "people", false), new MatchExpression.Path(Route.ROOT)),
                Templates.withBody(Templates.create("line", "lines", false), List.of())), null);
        assertThat(ReadForms.templateLines(project, "people")).containsExactly(
                "person, at people[*]: its fields the labels it reads",
                "any, what is dispatched: its fields the labels it reads");
        assertThat(ReadForms.templateLines(project, "lines")).containsExactly(
                "Mode 'lines' has no path template yet: no template takes a record.");
    }

    // A call of a function or format of the input, binding `events`, as the rest of the form makes it
    private static Call formed(final String function) {
        return new Call(function, List.of(RefExpression.group(0)), "events");
    }

    // The same, with a reader's options
    private static Call call(final String function, final Map<String, String> options) {
        return new Call(function, List.of(RefExpression.group(0)), options, null, "events");
    }

    // A dispatch of `events` into a mode
    private static OutputNode.ApplyDirective into(final String mode) {
        return new OutputNode.ApplyDirective(Instructions.read("events"), mode, null,
                OutputNode.ApplyDirective.DEFAULT_MAX_DEPTH, false, null);
    }

    // The options of a delimited reader the form makes from the values given
    private static Map<String, String> options(final Map<String, String> values, final Call written) {
        return ReadForms.call(formed("delimited"), DELIMITED, values, written).options();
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
