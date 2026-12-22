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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.ByteSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/// What a winning match does with what it holds (design 55 S11): a value placed in its frame's
/// content only where it is a slice of the same array within it, and a record's content its image.
class TestWinner {

    private static final byte[] INPUT = "key=value;next".getBytes(StandardCharsets.UTF_8);

    /// A slice within the content is placed at its offset from the content's start.
    @Test
    void aSliceWithinTheContentIsPlaced() {
        assertThat(Winner.placeIn(slice(4, 9), slice(0, 9))).isEqualTo(4);
        assertThat(Winner.placeIn(slice(0, 9), slice(0, 9))).isZero();
        assertThat(Winner.placeIn(slice(6, 9), slice(4, 14))).isEqualTo(2);
    }

    /// A slice running past either end of the content, a copy, or a value of another kind is placed
    /// nowhere.
    @Test
    void anythingElseIsPlacedNowhere() {
        assertThat(Winner.placeIn(slice(2, 9), slice(4, 14))).isEqualTo(Instrument.NOT_A_SLICE);
        assertThat(Winner.placeIn(slice(4, 14), slice(0, 9))).isEqualTo(Instrument.NOT_A_SLICE);
        assertThat(Winner.placeIn(TypedValue.of("value"), slice(0, 14))).isEqualTo(Instrument.NOT_A_SLICE);
        assertThat(Winner.placeIn(slice(4, 9), TypedValue.of("key=value"))).isEqualTo(Instrument.NOT_A_SLICE);
    }

    /// A record's content is its image where it has bytes for one, and empty otherwise: none, or a
    /// value handed on.
    @Test
    void aRecordsContentIsItsImage() {
        final MatchResult record = new MatchResult(new TypedValue[1], 0, 0);
        assertThat(Winner.image(record)).isInstanceOf(TypedValue.Bytes.class)
                .extracting(value -> ((TypedValue.Bytes) value).readLength()).isEqualTo(0);

        final TypedValue image = slice(0, 9);
        record.image(image);
        assertThat(Winner.image(record)).isSameAs(image);

        record.image(new TypedValue.Integer(42));
        assertThat(Winner.image(record)).as("a value handed on has no image")
                .extracting(value -> ((TypedValue.Bytes) value).readLength()).isEqualTo(0);
    }

    private static TypedValue slice(final int from, final int to) {
        return new ByteSource.Slicing(INPUT).slice(from, to, Encoding.UTF_8);
    }
}
