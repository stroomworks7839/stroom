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

package stroom.shapeshifter.pipeline;

import stroom.shapeshifter.engine.value.StreamSource;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class TestRunLocations {

    /// A match's last byte may continue a character: its column is the character's, not one past
    /// it, so `col-to` of `café` is 4, as Stroom counts characters.
    @Test
    void theColumnOfAByteWithinACharacterIsTheCharacters() throws IOException {
        final RunLocations locations = locations("café\nx日y\n", LineIndex.utf8());

        // c a f é(2 bytes) \n x 日(3 bytes) y \n
        assertThat(locations.characterColumn(3)).isEqualTo(4);
        assertThat(locations.characterColumn(4)).isEqualTo(4);
        assertThat(locations.characterColumn(5)).isEqualTo(5);
        assertThat(locations.characterColumn(6)).isEqualTo(1);
        assertThat(locations.characterColumn(7)).isEqualTo(2);
        assertThat(locations.characterColumn(8)).isEqualTo(2);
        assertThat(locations.characterColumn(9)).isEqualTo(2);
        assertThat(locations.characterColumn(10)).isEqualTo(3);
        // The input's last byte, with nothing after it to compare with
        assertThat(locations.characterColumn(11)).isEqualTo(4);
        // A byte's own column is where a character starts, as before
        assertThat(locations.column(4)).isEqualTo(5);
        assertThat(locations.line(9)).isEqualTo(2);
    }

    /// A character opening a line is column 1 to its last byte; a stray continuation byte opening
    /// a line, which continues nothing, is column 1 too, never 0.
    @Test
    void aLineOpeningOnACharacterOrAStrayByteStartsAtColumnOne() throws IOException {
        final RunLocations character = locations("a\né\n", LineIndex.utf8());
        assertThat(character.characterColumn(2)).isEqualTo(1);
        assertThat(character.characterColumn(3)).isEqualTo(1);

        final RunLocations stray = locations(new byte[]{'a', '\n', (byte) 0x80, 'b'}, LineIndex.utf8());
        assertThat(stray.characterColumn(2)).isEqualTo(1);
        assertThat(stray.characterColumn(3)).isEqualTo(1);
    }

    /// Where every character is a byte, a byte's column is its own.
    @Test
    void aSingleByteInputHasNoBytesWithinACharacter() throws IOException {
        final RunLocations locations = locations("ab\ncd", LineIndex.bytes());

        assertThat(locations.characterColumn(1)).isEqualTo(2);
        assertThat(locations.characterColumn(4)).isEqualTo(2);
    }

    /// What cannot be located answers -1, as a column does.
    @Test
    void anOffsetNotInTheInputHasNoColumn() throws IOException {
        final RunLocations locations = locations("ab", LineIndex.utf8());

        assertThat(locations.characterColumn(-1)).isEqualTo(-1);
    }

    private static RunLocations locations(final String text, final LineIndex index) throws IOException {
        return locations(text.getBytes(StandardCharsets.UTF_8), index);
    }

    private static RunLocations locations(final byte[] bytes, final LineIndex index) throws IOException {
        try (InputStream in = index.reading(StreamSource.forward(new ByteArrayInputStream(bytes))).open(0)) {
            in.readAllBytes();
        }
        return new RunLocations(index);
    }
}
