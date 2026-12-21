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

package stroom.shapeshifter.config.json;

import stroom.shapeshifter.config.BinaryCast;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.MatchExpression.Length;
import stroom.shapeshifter.config.MatchExpression.MatchPart;
import stroom.shapeshifter.config.PatternNode;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A match sequence's lengths as JSON spells them, a length that counts its own header with what
/// it takes away (design 50 S16).
class TestPatternJson {

    private static MatchExpression read(final String json) {
        return MatchJson.readMatch(JsonText.parse(json));
    }

    private static String write(final MatchExpression match) {
        return JsonText.print(MatchJson.writeMatch(match));
    }

    /// A label on a labelled node keeps both labels when written and read back: the inner node
    /// is written in a sequence of its own, so each label has an object to sit on.
    @Test
    void aLabelOnALabelledNodeSurvivesBeingWrittenAndRead() {
        final PatternNode inner = new PatternNode.Labelled(new PatternNode.Tag("7"), "digits", null);
        final MatchExpression match = new MatchExpression.Pattern(new PatternNode.Labelled(inner, "x", null));

        assertThat(read(write(match))).isEqualTo(match);
        final MatchExpression twice = new MatchExpression.Pattern(new PatternNode.Labelled(
                new PatternNode.Labelled(new PatternNode.Tag("a"), "in", BinaryCast.of("uint8")), "out", null));
        assertThat(read(write(twice))).isEqualTo(twice);
    }

    /// A literal length is a whole number in range, refused by name otherwise, not narrowed.
    @Test
    void aLiteralLengthIsAWholeNumberInRange() {
        assertThat(read("{\"parts\": [{\"take\": 3}]}"))
                .isEqualTo(new MatchExpression.Parts(List.of(new MatchPart.Take(new Length.Literal(3), null))));
        assertThatThrownBy(() -> read("{\"parts\": [{\"take\": 2.5}]}"))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("whole number");
        assertThatThrownBy(() -> read("{\"parts\": [{\"seek\": 4294967296}]}"))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("4294967296");
    }

    @Test
    void aLengthTakesAwayWhatItsHeaderCounts() {
        final MatchExpression match = read("""
                {"parts": [{"take": {"label": "len", "minus": 2}},
                  {"take": {"length": {"var": "n", "minus": 1}, "label": "body"}}]}""");

        assertThat(match).isEqualTo(new MatchExpression.Parts(List.of(
                new MatchPart.Take(new Length.Label("len", 2), null),
                new MatchPart.Take(new Length.Var("n", 1), "body"))));
        assertThat(read(write(match))).isEqualTo(match);
    }

    @Test
    void aLengthTakingNothingAwayIsWrittenAsItWasBefore() {
        assertThat(write(new MatchExpression.Parts(List.of(new MatchPart.Take(new Length.Label("len"), null)))))
                .isEqualTo("{\"parts\":[{\"take\":{\"label\":\"len\"}}]}");
    }

    @Test
    void aLengthTakesAwayNoneFewerThanNothingAndOnlyFromAName() {
        assertThatThrownBy(() -> read("{\"parts\": [{\"take\": {\"label\": \"len\", \"minus\": -2}}]}"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("A length's minus is the bytes it takes away, not -2");
        assertThatThrownBy(() -> read("{\"parts\": [{\"take\": {\"minus\": 2}}]}"))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("A take length is a number, {\"label\": name} or {\"var\": name}");
        assertThatThrownBy(() -> read("{\"parts\": [{\"take\": {\"label\": \"len\", \"minus\": 2, \"plus\": 1}}]}"))
                .isInstanceOf(ConfigException.class);
    }

    /// A match sequence frames, and its four verbs are all it has: a choice or a repeat is a pattern's,
    /// inside a pattern part (design 39, D56).
    @Test
    void aMatchPartIsOneOfFour() {
        for (final String part : List.of("choice", "repeat", "skip")) {
            assertThatThrownBy(() -> read("{\"parts\": [{\"" + part + "\": []}]}"))
                    .as(part)
                    .isInstanceOf(ConfigException.class)
                    .hasMessageStartingWith("Unknown match part '" + part + "'");
        }
    }

    /// A read says what it reads as: a label alone is no cast.
    @Test
    void aReadNeedsItsCast() {
        assertThatThrownBy(() -> read("{\"parts\": [{\"read\": {\"label\": \"n\"}}]}"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Missing 'as' in read");
        assertThat(read("{\"parts\": [{\"read\": {\"as\": \"uint8\", \"label\": \"n\"}}]}"))
                .isEqualTo(new MatchExpression.Parts(List.of(new MatchPart.Read(BinaryCast.UINT8, "n"))));
    }
}
