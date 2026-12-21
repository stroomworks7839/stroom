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

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Pairs shown and read back are the pairs they were (design 59 E2): what a map declaration's
/// entries lost when its dialog trimmed them on OK.
class TestPairLines {

    @Test
    void pairsShownAndReadBackAreThePairsTheyWere() {
        final List<PairLines.Pair> pairs = List.of(
                new PairLines.Pair(",", ", "),
                new PairLines.Pair(" lead", "trail "),
                new PairLines.Pair("tab\there", "line\nbreak"),
                new PairLines.Pair("gone", ""));

        final String shown = PairLines.print(pairs);

        assertThat(shown).isEqualTo(", = , \n lead = trail \ntab\\there = line\\nbreak\ngone = ");
        assertThat(PairLines.read(shown, "A map entry")).isEqualTo(pairs);
    }

    @Test
    void aKeyHoldingEqualsIsSpeltSoAndSurvives() {
        final List<PairLines.Pair> pairs = List.of(
                new PairLines.Pair("a=b", "c=d"),
                new PairLines.Pair("back\\", "slash"),
                new PairLines.Pair("=", "="));

        final String shown = PairLines.print(pairs);

        assertThat(shown).isEqualTo("a\\=b = c=d\nback\\\\ = slash\n\\= = =");
        assertThat(PairLines.read(shown, "A map entry")).isEqualTo(pairs);
    }

    @Test
    void blankLinesAreSkippedAndTheFirstEqualsSeparates() {
        // Only the one space either side of the separator is the form's; the rest is the pair's
        assertThat(PairLines.read("\n a = b=c \r\n\n", "A map entry"))
                .containsExactly(new PairLines.Pair(" a", "b=c "));
        assertThat(PairLines.read("", "A map entry")).isEmpty();
    }

    @Test
    void aLineWithNoEqualsIsRefusedSayingWhatItIs() {
        assertThatThrownBy(() -> PairLines.read("a = b\n  nothing here ", "A map entry"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("A map entry is 'from = to': nothing here");
    }
}
