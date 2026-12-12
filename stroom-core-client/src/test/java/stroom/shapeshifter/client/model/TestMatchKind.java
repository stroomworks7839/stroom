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
import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.MatchExpression.MatchPart;
import stroom.shapeshifter.config.PatternNode;
import stroom.shapeshifter.config.Route;

import org.junit.jupiter.api.Test;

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
        assertThat(Templates.blank(MatchKind.PATH)).isEqualTo(new MatchExpression.Path(Route.ROOT));
        assertThat(Templates.blank(MatchKind.VALUE)).isEqualTo(new MatchExpression.Value(null));
        assertThat(Templates.blank(MatchKind.NAMED)).as("a named template has no match").isNull();
    }

    @Test
    void theKindsWithoutAPatternAreLeftBehindWhenOneIsChosen() {
        // Source, all, named, a path and a value hold no pattern to carry, so switching to a pattern kind
        // starts blank rather than being refused - which is what switching away from one already did.
        for (final MatchKind kind : new MatchKind[]{MatchKind.SOURCE, MatchKind.ALL, MatchKind.NAMED,
                MatchKind.DELIMITER, MatchKind.PATH, MatchKind.VALUE}) {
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
    void aPathIsNamedForWhatItIsAndDescribedByItsRoute() {
        final MatchExpression.Path items = new MatchExpression.Path(Route.parse("items[*]"));
        assertThat(MatchKind.of(items)).isEqualTo(MatchKind.PATH);
        assertThat(Templates.kind(items)).isEqualTo("path");
        assertThat(Templates.describe(items)).isEqualTo("at items[*]");
        assertThat(Templates.describe(new MatchExpression.Path(Route.ROOT))).isEqualTo("what is dispatched");
        assertThat(Templates.holdsPattern(items)).isFalse();
        assertThat(MatchLine.spells(items)).isTrue();
    }

    @Test
    void aValueIsNamedForWhatItIsAndDescribedByItsType() {
        final MatchExpression.Value integer = new MatchExpression.Value(Cast.INTEGER);
        assertThat(MatchKind.of(integer)).isEqualTo(MatchKind.VALUE);
        assertThat(Templates.kind(integer)).isEqualTo("value");
        assertThat(Templates.describe(integer)).isEqualTo("a value of type integer");
        assertThat(Templates.describe(new MatchExpression.Value(null))).isEqualTo("any plain value");
        assertThat(MatchLine.spells(integer)).isFalse();
    }

    @Test
    void noMatchIsANamedTemplate() {
        // Design 51 M11: a template with no match is called by name
        assertThat(MatchKind.of(null)).isEqualTo(MatchKind.NAMED);
        assertThat(Templates.kind(null)).isEqualTo("named");
        assertThat(Templates.describe((MatchExpression) null)).isEqualTo("named");
    }

    @Test
    void thePickerOffersEveryKind() {
        // Design 50 step 2d: a format is called as a reader, so it is no kind of match
        assertThat(MatchKind.OFFERED).containsExactlyInAnyOrder(MatchKind.values());
    }

    @Test
    void namedIsSetApartAfterEveryKindOfMatch() {
        // Design 51 M11: a named template has no match, so the picker sets it apart, last
        assertThat(MatchKind.OFFERED).last().isEqualTo(MatchKind.NAMED);
        assertThat(MatchKind.OFFERED).filteredOn(MatchKind::apart).containsExactly(MatchKind.NAMED);
        assertThat(MatchKind.NAMED.label()).isEqualTo("no match, called by name");
        assertThat(MatchKind.NAMED.spelling()).isEqualTo("named");
    }

    @Test
    void thePickerOffersTheBytePatternsFirstThenPathAndValueThenSourceAndAll() {
        // Design 51 §11.5, 5a
        assertThat(MatchKind.OFFERED).containsExactly(MatchKind.REGEX, MatchKind.TREE, MatchKind.PARTS,
                MatchKind.DELIMITER, MatchKind.PATH, MatchKind.VALUE, MatchKind.SOURCE, MatchKind.ALL,
                MatchKind.NAMED);
    }
}
