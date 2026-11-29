/*
 * Copyright 2016 Crown Copyright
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

import stroom.shapeshifter.client.component.Delimiter;
import stroom.shapeshifter.client.component.Parts;
import stroom.shapeshifter.client.component.Regex;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.MatchExpression.MatchPart;
import stroom.shapeshifter.config.PatternNode;
import stroom.shapeshifter.config.Route;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// The match kind picker's arithmetic (design 44 §1): every kind can be arrived at, the three
/// pattern kinds carry their pattern between them, and only a sequence of several parts has
/// something a single pattern cannot hold.
class TestMatchKind {

    @Test
    void everyKindHasABlankToArriveAt() {
        for (final MatchKind kind : MatchKind.values()) {
            assertThat(MatchKind.of(Templates.blank(kind))).as(kind.label()).isEqualTo(kind);
        }
        assertThat(Templates.blank(MatchKind.DELIMITER))
                .as("a delimiter needs one, and a line is the usual")
                .isEqualTo(new MatchExpression.Delimiter("\n", null, null, null));
        assertThat(Templates.blank(MatchKind.JSON))
                .as("each top-level value, its fields the labels its body reads")
                .isEqualTo(new MatchExpression.Native.Json(Route.ROOT, List.of()));
        assertThat(Templates.blank(MatchKind.RECORD)).isEqualTo(new MatchExpression.Record(List.of()));
    }

    @Test
    void theKindsWithoutAPatternAreLeftBehindWhenOneIsChosen() {
        // Source, all, named and a reader's kinds hold no pattern to carry, so switching to a pattern kind starts
        // blank rather than being refused - which is what switching away from one already did.
        for (final MatchKind kind : new MatchKind[]{MatchKind.SOURCE, MatchKind.ALL, MatchKind.NAMED,
                MatchKind.DELIMITER, MatchKind.JSON, MatchKind.RECORD}) {
            final MatchExpression match = Templates.blank(kind);
            assertThat(Templates.singlePattern(match)).as(kind.label()).isNull();
            assertThat(Templates.holdsPattern(match)).as(kind.label()).isFalse();
            assertThat(kind.holdsPattern()).isFalse();
        }
    }

    @Test
    void thePatternKindsCarryTheirPatternBetweenThem() {
        final PatternNode node = new PatternNode.Tag("x");
        assertThat(Templates.singlePattern(new MatchExpression.Pattern(node))).isEqualTo(node);
        assertThat(Templates.singlePattern(new MatchExpression.Parts(List.of(new MatchPart.Pattern(node)))))
                .isEqualTo(node);
        assertThat(Templates.singlePattern(new MatchExpression.Regex("a+", null, 0)))
                .as("a regex is a leaf of the tree vocabulary")
                .isEqualTo(new PatternNode.Regex("a+", null));
        for (final MatchKind kind : new MatchKind[]{MatchKind.REGEX, MatchKind.TREE, MatchKind.PARTS}) {
            assertThat(Templates.holdsPattern(Templates.blank(kind))).as(kind.label()).isTrue();
            assertThat(kind.holdsPattern()).isTrue();
            assertThat(Templates.singlePattern(Templates.blank(kind))).as(kind.label()).isNotNull();
        }
    }

    @Test
    void severalPartsHoldAPatternThatIsNotOne() {
        // The one refusal left: takes, seeks and reads beside a pattern are not a single pattern.
        final MatchExpression parts = new MatchExpression.Parts(List.of(
                new MatchPart.Pattern(new PatternNode.Tag("#")),
                new MatchPart.Take(new MatchExpression.Length.Literal(2), "code")));
        assertThat(Templates.holdsPattern(parts)).isTrue();
        assertThat(Templates.singlePattern(parts)).isNull();
    }

    @Test
    void aReadersKindsAreNamedForWhatTheyAre() {
        assertThat(MatchKind.of(new MatchExpression.Native.Json(Route.parse("people[*]"), List.of("name"))))
                .isEqualTo(MatchKind.JSON);
        assertThat(MatchKind.of(new MatchExpression.Record(List.of()))).isEqualTo(MatchKind.RECORD);
        assertThat(Templates.kind(new MatchExpression.Record(List.of("sku")))).isEqualTo("record");
    }

    @Test
    void aReadersMatchIsDescribedByWhatItSelectsAndItsFields() {
        // Its kind word alone would read "json json" in the strip, naming nothing.
        assertThat(Templates.describe(
                new MatchExpression.Native.Json(Route.parse("people[*]"), List.of("name", "items"))))
                .isEqualTo("select people[*] · fields name, items");
        assertThat(Templates.describe(new MatchExpression.Native.Json(null, List.of())))
                .isEqualTo("select each top-level value · fields as read");
        assertThat(Templates.describe(new MatchExpression.Record(List.of("sku")))).isEqualTo("fields sku");
        assertThat(Templates.describe(new MatchExpression.Record(List.of()))).isEqualTo("fields as read");
    }

    @Test
    void aReadersChipStartsWhereItsCrumbsDo() {
        // Design 42 2f's review: the chip wrote each kind's start out itself, beside the crumbs'
        for (final MatchExpression.Native reader : List.<MatchExpression.Native>of(
                new MatchExpression.Native.Json(null, List.of()),
                new MatchExpression.Native.Parquet(null, List.of()),
                new MatchExpression.Native.Xml(null, List.of()))) {
            final MatchKind kind = MatchKind.of(reader);
            assertThat(Templates.describe(reader)).as(kind.name())
                    .isEqualTo("select " + Routes.crumbs(kind, reader.select()).get(0) + " · fields as read");
        }
    }

    @Test
    void aParquetMatchIsItsOwnKindAndNeverNamed() {
        // Design 42 2b's review: taken for named, it was said never to be dispatched to, and a
        // named draft kept for it brought the parquet match back
        final MatchExpression parquet = new MatchExpression.Native.Parquet(Route.parse("orders[*]"), List.of("sku"));
        assertThat(MatchKind.of(parquet)).isEqualTo(MatchKind.PARQUET);
        assertThat(Templates.kind(parquet)).isEqualTo("parquet");
        assertThat(Templates.describe(parquet)).isEqualTo("select orders[*] · fields sku");
        assertThat(Templates.describe(new MatchExpression.Native.Parquet(null, List.of())))
                .isEqualTo("select each row · fields as read");
        assertThat(Templates.holdsPattern(parquet)).isFalse();
        assertThat(MatchLine.spells(parquet)).as("the line's, as json is (step 2f)").isTrue();
    }

    @Test
    void anXmlMatchIsItsOwnKindShownAndNotYetOffered() {
        // Design 42 3a: modelled before its form (3f), so shown for what it is, never taken for
        // another kind, and kept out of the picker and off the line
        final MatchExpression xml = new MatchExpression.Native.Xml(Route.parse("EventData.Data[*]"),
                List.of("@Name"));
        assertThat(MatchKind.of(xml)).isEqualTo(MatchKind.XML);
        assertThat(Templates.kind(xml)).isEqualTo("xml");
        assertThat(Templates.describe(xml)).isEqualTo("select EventData.Data[*] · fields @Name");
        assertThat(Templates.describe(new MatchExpression.Native.Xml(null, List.of())))
                .isEqualTo("select each root element · fields as read");
        assertThat(Templates.holdsPattern(xml)).isFalse();
        assertThat(MatchKind.OFFERED).doesNotContain(MatchKind.XML);
        assertThat(MatchLine.spells(xml)).isFalse();
    }

    @Test
    void thePickerOffersEveryKindTheReadersTogether() {
        assertThat(MatchKind.OFFERED).containsExactlyInAnyOrder(Arrays.stream(MatchKind.values())
                .filter(kind -> kind != MatchKind.XML)
                .toArray(MatchKind[]::new));
        assertThat(MatchKind.OFFERED.subList(MatchKind.OFFERED.indexOf(MatchKind.JSON),
                MatchKind.OFFERED.indexOf(MatchKind.JSON) + 3))
                .containsExactly(MatchKind.JSON, MatchKind.PARQUET, MatchKind.RECORD);
    }
}
