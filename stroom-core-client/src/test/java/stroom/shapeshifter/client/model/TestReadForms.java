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
import stroom.shapeshifter.config.OutputNode.ApplyTemplates;
import stroom.shapeshifter.config.OutputNode.Holder;
import stroom.shapeshifter.config.OutputNode.ReadFormat;
import stroom.shapeshifter.config.Project;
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
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A read made from the `apply-templates` card's form (design 50 step 4b).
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

    @Test
    void theFormatsNamesAreWhatACallMayNameAsAReader() {
        assertThat(ReadForms.names(new ShapeshifterFormats(List.of(JSON, DELIMITED))))
                .containsExactlyInAnyOrder("json", "delimited");
        assertThat(ReadForms.names(new ShapeshifterFormats(null))).isEmpty();
        assertThat(ReadForms.names(null)).isEmpty();
    }

    @Test
    void noFormatIsNoRead() {
        assertThat(ReadForms.read(null, "people[*]", Map.of(), null)).isNull();
    }

    @Test
    void aFormatAndARouteAreTheRead() {
        final ReadFormat read = ReadForms.read(JSON, " people[*] ", Map.of(), null);
        assertThat(read.format()).isEqualTo("json");
        assertThat(read.route().text()).isEqualTo("people[*]");
        assertThat(read.options()).isEmpty();
    }

    @Test
    void aBlankRouteIsTheRecordsTheFormatStartsWith() {
        assertThat(ReadForms.read(JSON, "  ", Map.of(), null).route().isRoot()).isTrue();
    }

    @Test
    void aRouteIsIgnoredWhereTheFormatTakesNone() {
        assertThat(ReadForms.read(DELIMITED, "rows[*]", Map.of(), null).route().isRoot()).isTrue();
    }

    @Test
    void aRouteWrittenOnAFormatThatTakesNoneIsKept() {
        final ReadFormat written = new ReadFormat("delimited", Route.parse("rows[*]"), Map.of());
        assertThat(ReadForms.read(DELIMITED, "", Map.of(), written).route().text()).isEqualTo("rows[*]");
        final ReadFormat other = new ReadFormat("xml", Route.parse("rows[*]"), Map.of());
        assertThat(ReadForms.read(DELIMITED, "", Map.of(), other).route().isRoot()).isTrue();
    }

    @Test
    void aRouteThatIsNoRouteIsRefused() {
        assertThatThrownBy(() -> ReadForms.read(JSON, "$.people", Map.of(), null))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("a route has no '$'");
    }

    @Test
    void optionsAreWrittenInTheFormatsOrderEmptyOnesLeftOut() {
        final Map<String, String> values = new LinkedHashMap<>();
        values.put("header", "true");
        values.put("skip", " 2 ");
        values.put("separator", "");
        assertThat(ReadForms.read(DELIMITED, "", values, null).options())
                .containsExactly(Map.entry("skip", "2"), Map.entry("header", "true"));
    }

    @Test
    void textIsKeptAsTypedSpacesAndAll() {
        assertThat(ReadForms.read(DELIMITED, "", Map.of("separator", " "), null).options())
                .containsExactly(Map.entry("separator", " "));
        assertThat(ReadForms.read(DELIMITED, "", Map.of("separator", "\t"), null).options())
                .containsExactly(Map.entry("separator", "\t"));
    }

    @Test
    void aWholeNumberOfOnlySpacesIsLeftOut() {
        assertThat(ReadForms.read(DELIMITED, "", Map.of("skip", "  "), null).options()).isEmpty();
    }

    @Test
    void aTrueOrFalseOptionIsWrittenAsPickedAndItsDefaultLeftOut() {
        assertThat(ReadForms.read(DELIMITED, "", Map.of("header", "false"), null).options())
                .containsExactly(Map.entry("header", "false"));
        assertThat(ReadForms.read(DELIMITED, "", Map.of("header", ""), null).options()).isEmpty();
        // Written as neither, and left as it was
        assertThat(ReadForms.read(DELIMITED, "", Map.of("header", "yes"), null).options())
                .containsExactly(Map.entry("header", "yes"));
    }

    @Test
    void aWholeNumberOptionHoldingAnythingElseIsRefused() {
        assertThatThrownBy(() -> ReadForms.read(DELIMITED, "", Map.of("skip", "two"), null))
                .isInstanceOf(ConfigException.class)
                .hasMessage("skip is a whole number: two");
        assertThat(ReadForms.read(DELIMITED, "", Map.of("skip", "-1"), null).options())
                .containsEntry("skip", "-1");
    }

    @Test
    void anOptionWrittenThatTheFormatDoesNotListIsKeptAfterTheOthers() {
        final ReadFormat written = new ReadFormat("delimited", Route.ROOT, Map.of("quote", "'"));
        assertThat(ReadForms.read(DELIMITED, "", Map.of("separator", ","), written).options())
                .containsExactly(Map.entry("separator", ","), Map.entry("quote", "'"));
    }

    @Test
    void anotherFormatsOptionsAreNotKept() {
        final ReadFormat written = new ReadFormat("xml", Route.ROOT, Map.of("quote", "'"));
        assertThat(ReadForms.read(DELIMITED, "", Map.of(), written).options()).isEmpty();
    }

    @Test
    void theRouteIsShownAsWrittenAndTheRootAsNothing() {
        assertThat(ReadForms.routeText(null)).isEmpty();
        assertThat(ReadForms.routeText(new ReadFormat("json", Route.ROOT, Map.of()))).isEmpty();
        assertThat(ReadForms.routeText(new ReadFormat("json", Route.parse("people[*]"), Map.of())))
                .isEqualTo("people[*]");
    }

    @Test
    void everyFixturesReadIsTheReadItsFormMakesAgain() throws IOException {
        // What the card opens with, saved untouched: the format Stroom's own are, a route taken
        // and no option listed, so a fixture's options are kept as written
        final List<ReadFormat> reads = new ArrayList<>();
        for (final String set : List.of("projects", "native")) {
            try (Stream<Path> dirs = Files.list(FIXTURES.resolve(set))) {
                for (final Path config : dirs.map(dir -> dir.resolve("project.json")).filter(Files::exists)
                        .toList()) {
                    for (final Template template : ProjectText.parse(Files.readString(config)).templates()) {
                        collectReads(template.body(), reads);
                    }
                }
            }
        }
        assertThat(reads).as("the fixtures' reads").hasSizeGreaterThan(10);
        for (final ReadFormat read : reads) {
            final ShapeshifterFormats.Format format = new ShapeshifterFormats.Format(read.format(), true, false,
                    List.of());
            assertThat(ReadForms.read(format, ReadForms.routeText(read), Map.of(), read)).isEqualTo(read);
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

    // Every read on a dispatch, at every depth
    private static void collectReads(final List<OutputNode> body, final List<ReadFormat> into) {
        for (final OutputNode node : body) {
            if (node instanceof final ApplyTemplates apply && apply.directive().read() != null) {
                into.add(apply.directive().read());
            }
            if (node instanceof final Holder holder) {
                for (final List<OutputNode> branch : holder.bodies()) {
                    collectReads(branch, into);
                }
            }
        }
    }

    @Test
    void aReadIsSaidAsALineOfItsFormatAndRouteAndOneOfItsOptions() {
        final ReadFormat routed = new ReadFormat("json", Route.parse("people[*]"), Map.of());
        assertThat(ReadForms.readLine(routed)).isEqualTo("json, its records at people[*]");
        assertThat(ReadForms.optionsLine(routed)).isEqualTo("no options set");
        final Map<String, String> options = new LinkedHashMap<>();
        options.put("header", "true");
        options.put("skip", "2");
        final ReadFormat delimited = new ReadFormat("delimited", Route.ROOT, options);
        assertThat(ReadForms.readLine(delimited)).isEqualTo("delimited, its records where it starts");
        assertThat(ReadForms.optionsLine(delimited)).isEqualTo("options header=true, skip=2");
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
}
