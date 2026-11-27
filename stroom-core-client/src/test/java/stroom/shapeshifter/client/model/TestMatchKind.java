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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The match kind picker's arithmetic (design 44 §1): every kind chosen here can be arrived at
 * (a json or record match is written in the Source tab, design 42 S1), the three
 * pattern kinds carry their pattern between them, and only a sequence of several parts has
 * something a single pattern cannot hold.
 */
class TestMatchKind {

    @Test
    void everyKindChosenHereHasABlankToArriveAt() {
        for (final MatchKind kind : MatchKind.values()) {
            if (!kind.editable()) {
                continue;
            }
            assertThat(MatchKind.of(Templates.blank(kind))).as(kind.label()).isEqualTo(kind);
        }
        assertThat(Templates.blank(MatchKind.DELIMITER))
                .as("a delimiter needs one, and a line is the usual")
                .isEqualTo(new MatchExpression.Delimiter("\n", null, null, null));
    }

    @Test
    void theKindsWithoutAPatternAreLeftBehindWhenOneIsChosen() {
        // Source, all and named hold nothing to carry, so switching to a pattern kind starts
        // blank rather than being refused - which is what switching away from one already did.
        for (final MatchKind kind : new MatchKind[]{MatchKind.SOURCE, MatchKind.ALL, MatchKind.NAMED,
                MatchKind.DELIMITER}) {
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
    void aReadersKindsAreNamedAndNotEditedHere() {
        // Design 42 S1: a json and a record match are shown for what they are, and written in the
        // Source tab; every other kind is chosen and changed here.
        assertThat(MatchKind.of(new MatchExpression.Native.Json(Route.parse("people[*]"), List.of("name"))))
                .isEqualTo(MatchKind.JSON);
        assertThat(MatchKind.of(new MatchExpression.Record(List.of()))).isEqualTo(MatchKind.RECORD);
        assertThat(Templates.kind(new MatchExpression.Record(List.of("sku")))).isEqualTo("record");
        for (final MatchKind kind : MatchKind.values()) {
            assertThat(kind.editable()).as(kind.label())
                    .isEqualTo(kind != MatchKind.JSON && kind != MatchKind.RECORD);
        }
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
}
