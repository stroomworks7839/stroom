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
        assertThat(Templates.blank(MatchKind.RECORD)).isEqualTo(new MatchExpression.Record(List.of()));
    }

    @Test
    void theKindsWithoutAPatternAreLeftBehindWhenOneIsChosen() {
        // Source, all, named and a record hold no pattern to carry, so switching to a pattern kind starts
        // blank rather than being refused - which is what switching away from one already did.
        for (final MatchKind kind : new MatchKind[]{MatchKind.SOURCE, MatchKind.ALL, MatchKind.NAMED,
                MatchKind.DELIMITER, MatchKind.RECORD}) {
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
    void aRecordIsNamedForWhatItIsAndDescribedByItsFields() {
        assertThat(MatchKind.of(new MatchExpression.Record(List.of()))).isEqualTo(MatchKind.RECORD);
        assertThat(Templates.kind(new MatchExpression.Record(List.of("sku")))).isEqualTo("record");
        assertThat(Templates.describe(new MatchExpression.Record(List.of("sku")))).isEqualTo("fields sku");
        assertThat(Templates.describe(new MatchExpression.Record(List.of()))).isEqualTo("fields as read");
        assertThat(Templates.holdsPattern(new MatchExpression.Record(List.of()))).isFalse();
        assertThat(MatchLine.spells(new MatchExpression.Record(List.of()))).isTrue();
    }

    @Test
    void thePickerOffersEveryKind() {
        // Design 50 step 2d: a format is called as a reader, so it is no kind of match
        assertThat(MatchKind.OFFERED).containsExactlyInAnyOrder(MatchKind.values());
        assertThat(MatchKind.OFFERED).last().isEqualTo(MatchKind.RECORD);
    }
}
