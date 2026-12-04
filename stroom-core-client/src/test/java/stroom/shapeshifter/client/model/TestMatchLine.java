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

import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template.RegexFlags;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// The Match line's reading of a match and its writing of one (design 47 G, design 42 §9c F5)
class TestMatchLine {

    private static final MatchExpression.Delimiter NEWLINE = new MatchExpression.Delimiter("\n", null, null, null);

    private static final MatchExpression.Native.Json PEOPLE = new MatchExpression.Native.Json(Route.parse("people[*]"),
            List.of("name", "items"));

    @Test
    void aRegexOpensAsItsPatternWithADelimiterReadyBehindIt() {
        final MatchLine line = MatchLine.of(new MatchExpression.Regex("(a)=(b)", null, 0));

        assertThat(line.kind()).isEqualTo(MatchKind.REGEX);
        assertThat(line.pattern()).isEqualTo("(a)=(b)");
        // A delimiter chosen on the line starts as one does in the workbench: on a newline
        assertThat(line.delimiter()).isEqualTo("\\n");
        assertThat(line.containerStart()).isEmpty();
    }

    @Test
    void aDelimiterOpensAsItsFieldsSpeltAsTheyAreTyped() {
        final MatchLine line = MatchLine.of(new MatchExpression.Delimiter("\t", "\\", "\"", "\""));

        assertThat(line.kind()).isEqualTo(MatchKind.DELIMITER);
        assertThat(line.delimiter()).isEqualTo("\\t");
        assertThat(line.containerStart()).isEqualTo("\"");
        assertThat(line.containerEnd()).isEqualTo("\"");
        assertThat(line.pattern()).isEmpty();
    }

    @Test
    void aMatchWithNoOneLineSpellingIsTheWorkbenchs() {
        assertThat(MatchLine.of(new MatchExpression.Source())).isNull();
        assertThat(MatchLine.of(new MatchExpression.All())).isNull();
        assertThat(MatchLine.of(Templates.blank(MatchKind.TREE))).isNull();
    }

    @Test
    void aRegexKeepsTheFlagsAndAdvanceTheWorkbenchGaveIt() {
        final MatchExpression.Regex was = new MatchExpression.Regex("a", new RegexFlags(true, false), 2);
        final MatchLine line = MatchLine.of(was).withPattern("b");

        assertThat(line.toMatch(was)).isEqualTo(new MatchExpression.Regex("b", new RegexFlags(true, false), 2));
        // Made from a delimiter, it has none
        assertThat(line.toMatch(NEWLINE)).isEqualTo(new MatchExpression.Regex("b", null, 0));
    }

    @Test
    void aDelimiterIsWrittenFromItsSpellingAndKeepsItsEscape() {
        final MatchExpression.Delimiter was = new MatchExpression.Delimiter("|", "\\", null, null);
        final MatchLine line = new MatchLine(MatchKind.DELIMITER, "", "\\t", "\"", "\"", "");

        assertThat(line.toMatch(was)).isEqualTo(new MatchExpression.Delimiter("\t", "\\", "\"", "\""));
        // A container left empty is none
        assertThat(new MatchLine(MatchKind.DELIMITER, "", ",", "", "", "").toMatch(was))
                .isEqualTo(new MatchExpression.Delimiter(",", "\\", null, null));
        // Made from a regex, there is no escape to keep
        assertThat(line.toMatch(new MatchExpression.Regex("a", null, 0)))
                .isEqualTo(new MatchExpression.Delimiter("\t", null, "\"", "\""));
    }

    @Test
    void aDelimiterWithNothingToSplitOnIsNotAMatch() {
        assertThat(new MatchLine(MatchKind.DELIMITER, "", "", "", "", "").toMatch(NEWLINE)).isNull();
    }

    @Test
    void onlyAKindChangeThatThrowsAwayWorkIsAskedAbout() {
        final MatchExpression.Regex written = new MatchExpression.Regex("(a)", null, 0);
        final MatchExpression.Regex empty = new MatchExpression.Regex("", null, 0);
        final MatchLine toDelimiter = new MatchLine(MatchKind.DELIMITER, "", "|", "", "", "");
        final MatchLine toRegex = new MatchLine(MatchKind.REGEX, "x", "\\n", "", "", "");

        assertThat(toDelimiter.replacesWork(written)).isTrue();
        // A template just made has an empty regex: nothing is lost
        assertThat(toDelimiter.replacesWork(empty)).isFalse();
        // Nor is anything lost by staying the same kind, whatever changes
        assertThat(toRegex.replacesWork(written)).isFalse();
        assertThat(toRegex.replacesWork(NEWLINE)).isFalse();
        assertThat(toRegex.replacesWork(new MatchExpression.Delimiter("|", null, null, null))).isTrue();
    }

    @Test
    void theLineSpellsARegexADelimiterAJsonMatchAParquetMatchAndARecordMatch() {
        assertThat(MatchLine.spells(NEWLINE)).isTrue();
        assertThat(MatchLine.spells(new MatchExpression.Regex("a", null, 0))).isTrue();
        assertThat(MatchLine.spells(PEOPLE)).isTrue();
        assertThat(MatchLine.spells(Templates.blank(MatchKind.RECORD))).isTrue();
        assertThat(MatchLine.spells(new MatchExpression.Source())).isFalse();
        assertThat(MatchLine.spells(Templates.blank(MatchKind.PARTS))).isFalse();
    }

    @Test
    void aJsonMatchOpensAsItsRouteWithTheOtherKindsReadyBehindIt() {
        final MatchLine line = MatchLine.of(PEOPLE);

        assertThat(line.kind()).isEqualTo(MatchKind.JSON);
        assertThat(line.route()).isEqualTo("people[*]");
        assertThat(line.delimiter()).isEqualTo("\\n");
        // Each top-level value is the empty box, as in the workbench's form
        assertThat(MatchLine.of(Templates.blank(MatchKind.JSON)).route()).isEmpty();
    }

    @Test
    void aJsonMatchIsWrittenFromItsRouteAndKeepsItsFields() {
        final MatchLine line = MatchLine.of(PEOPLE).withKind(MatchKind.JSON);
        final MatchLine moved = new MatchLine(MatchKind.JSON, "", "\\n", "", "", "people[*].orders[*]");

        assertThat(moved.toMatch(PEOPLE)).isEqualTo(new MatchExpression.Native.Json(
                Route.parse("people[*].orders[*]"), List.of("name", "items")));
        assertThat(line.toMatch(PEOPLE)).isEqualTo(PEOPLE);
        // Made from a regex, it lists none, and an empty route is each top-level value
        assertThat(new MatchLine(MatchKind.JSON, "a", "\\n", "", "", " ").toMatch(new MatchExpression.Regex("a",
                null, 0))).isEqualTo(Templates.blank(MatchKind.JSON));
    }

    @Test
    void aRouteThatIsNoRouteIsNotAMatchAndSaysWhy() {
        final MatchLine line = new MatchLine(MatchKind.JSON, "", "\\n", "", "", "people[?(@.age)]");

        assertThat(line.toMatch(PEOPLE)).isNull();
        assertThat(line.refusal()).isEqualTo(Routes.refusal(MatchKind.JSON, "people[?(@.age)]")).isNotNull();
        assertThat(MatchLine.of(PEOPLE).refusal()).isNull();
    }

    @Test
    void aParquetMatchIsWrittenFromItsRouteAsAJsonOneIs() {
        final MatchExpression.Native.Parquet orders = new MatchExpression.Native.Parquet(Route.parse("orders[*]"),
                List.of("sku"));
        final MatchLine line = MatchLine.of(orders);

        assertThat(MatchLine.spells(orders)).isTrue();
        assertThat(line.kind()).isEqualTo(MatchKind.PARQUET);
        assertThat(line.route()).isEqualTo("orders[*]");
        assertThat(line.toMatch(orders)).isEqualTo(orders);
        // Its fields are kept; a json match's are not a parquet match's to keep
        assertThat(new MatchLine(MatchKind.PARQUET, "", "\\n", "", "", "items[*]").toMatch(orders))
                .isEqualTo(new MatchExpression.Native.Parquet(Route.parse("items[*]"), List.of("sku")));
        assertThat(line.toMatch(PEOPLE)).isEqualTo(new MatchExpression.Native.Parquet(Route.parse("orders[*]"),
                List.of()));
        assertThat(line.withKind(MatchKind.JSON).toMatch(orders))
                .isEqualTo(new MatchExpression.Native.Json(Route.parse("orders[*]"), List.of()));
    }

    @Test
    void aParquetRouteThatStartsWithAListIsNotAMatchAndSaysWhy() {
        final MatchLine line = new MatchLine(MatchKind.PARQUET, "", "\\n", "", "", "[*]");

        assertThat(line.toMatch(Templates.blank(MatchKind.PARQUET))).isNull();
        assertThat(line.refusal()).startsWith("A parquet route starts with a column's name");
        assertThat(line.withKind(MatchKind.JSON).refusal()).isNull();
    }

    @Test
    void anXmlMatchIsWrittenFromItsRouteAsTheOtherReadersAre() {
        // Design 42 3f
        final MatchExpression.Native.Xml events = new MatchExpression.Native.Xml(Route.parse("Event[*]"),
                List.of("@id"));
        final MatchLine line = MatchLine.of(events);

        assertThat(MatchLine.spells(events)).isTrue();
        assertThat(MatchLine.reads(MatchKind.XML)).isTrue();
        assertThat(line.kind()).isEqualTo(MatchKind.XML);
        assertThat(line.route()).isEqualTo("Event[*]");
        assertThat(line.toMatch(events)).isEqualTo(events);
        // Its fields are kept; a json match's are not an xml match's to keep
        assertThat(new MatchLine(MatchKind.XML, "", "\\n", "", "", "Entry[*]").toMatch(events))
                .isEqualTo(new MatchExpression.Native.Xml(Route.parse("Entry[*]"), List.of("@id")));
        assertThat(line.toMatch(PEOPLE)).isEqualTo(new MatchExpression.Native.Xml(Route.parse("Event[*]"),
                List.of()));
    }

    @Test
    void anXmlRouteTheModelRefusesIsNotAMatchAndSaysWhy() {
        final MatchLine prefixed = new MatchLine(MatchKind.XML, "", "\\n", "", "", "ev:Event[*]");
        final MatchLine pastText = new MatchLine(MatchKind.XML, "", "\\n", "", "", "Event.@id.x");

        assertThat(prefixed.toMatch(Templates.blank(MatchKind.XML))).isNull();
        assertThat(prefixed.refusal()).startsWith("An xml match names elements and attributes by their local name");
        assertThat(pastText.refusal()).startsWith("An xml route reaches nothing past an attribute");
        assertThat(pastText.withKind(MatchKind.JSON).refusal()).isNull();
    }

    @Test
    void aDelimiterWithNothingToSplitOnSaysSo() {
        assertThat(new MatchLine(MatchKind.DELIMITER, "", "", "", "", "").refusal()).isEqualTo(MatchLine.NO_DELIMITER);
        assertThat(MatchLine.of(NEWLINE).refusal()).isNull();
    }

    @Test
    void aRecordMatchIsItsKindAloneAndKeepsItsFields() {
        final MatchExpression.Record listed = new MatchExpression.Record(List.of("sku"));
        final MatchLine line = MatchLine.of(listed);

        assertThat(line.kind()).isEqualTo(MatchKind.RECORD);
        assertThat(line.toMatch(listed)).isEqualTo(listed);
        assertThat(line.toMatch(PEOPLE)).isEqualTo(Templates.blank(MatchKind.RECORD));
        // A json match with fields listed is work a record would throw away
        assertThat(line.replacesWork(PEOPLE)).isTrue();
        assertThat(line.replacesWork(Templates.blank(MatchKind.JSON))).isFalse();
    }

    @Test
    void theWorkbenchAndTheLineBuildADelimiterAlike() {
        // One builder for both, so the two cannot come to disagree
        assertThat(MatchLine.delimiter("\\t", "\\\\", "", ""))
                .isEqualTo(new MatchExpression.Delimiter("\t", "\\", null, null));
        assertThat(MatchLine.delimiter("", "", "\"", "\"")).isNull();
    }

    @Test
    void aLineWithNoKindChosenIsTheKindItWas() {
        final MatchLine line = MatchLine.of(NEWLINE);

        assertThat(line.withKind(null)).isEqualTo(line);
        assertThat(line.withKind(MatchKind.REGEX).kind()).isEqualTo(MatchKind.REGEX);
    }
}
