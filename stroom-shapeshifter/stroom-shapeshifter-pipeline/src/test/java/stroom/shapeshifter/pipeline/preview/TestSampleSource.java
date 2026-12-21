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

package stroom.shapeshifter.pipeline.preview;

import stroom.shapeshifter.engine.value.StreamSource;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// What the editor's Run of a stored record or a file chosen runs over (design 50 5c): the record
/// whole, and the head of it shown.
class TestSampleSource {

    private static final byte[] RECORD = "abcdefghij".getBytes(StandardCharsets.UTF_8);

    @Test
    void aSourceThatSeeksIsShownItsHeadAndRunWhole() throws IOException {
        final SampleSource sample = SampleSource.over(StreamSource.memory(RECORD, 0, RECORD.length), 4);

        assertThat(sample.shown()).containsExactly("abcd".getBytes(StandardCharsets.UTF_8));
        assertThat(sample.length()).isEqualTo(10);
        assertThat(sample.lengthKnown()).isTrue();
        assertThat(readAll(sample)).containsExactly(RECORD);
    }

    @Test
    void anInputReadInOrderIsReadOnceWithItsHeadFirstAndCounted() throws IOException {
        final SampleSource sample = SampleSource.inOrder(new ByteArrayInputStream(RECORD), 4);

        assertThat(sample.shown()).containsExactly("abcd".getBytes(StandardCharsets.UTF_8));
        // How long it is, nothing has yet read far enough to say
        assertThat(sample.lengthKnown()).isFalse();
        assertThat(sample.length()).isEqualTo(5);

        assertThat(readAll(sample)).containsExactly(RECORD);
        assertThat(sample.length()).isEqualTo(10);
    }

    @Test
    void anInputReadInOrderWhoseHeadIsAllOfItIsKnownWhole() throws IOException {
        final SampleSource sample = SampleSource.inOrder(new ByteArrayInputStream(RECORD), 10);

        assertThat(sample.shown()).containsExactly(RECORD);
        assertThat(sample.lengthKnown()).isTrue();
        assertThat(sample.length()).isEqualTo(10);
        assertThat(readAll(sample)).containsExactly(RECORD);
    }

    @Test
    void aHeadCutShortEndsWhereACharacterDoes() {
        // "é" is two bytes, the shown bound falling between them
        final byte[] accented = "abé".getBytes(StandardCharsets.UTF_8);

        assertThat(SampleSource.inOrder(new ByteArrayInputStream(accented), 3).shown())
                .containsExactly("ab".getBytes(StandardCharsets.UTF_8));
        assertThat(SampleSource.over(StreamSource.memory(accented, 0, accented.length), 3).shown())
                .containsExactly("ab".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void anInputWhoseHeadCannotBeReadSaysWhy() {
        final InputStream failing = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("unreadable");
            }
        };

        assertThatThrownBy(() -> SampleSource.inOrder(failing, 4))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessageContaining("unreadable");
    }

    @Test
    void aSampleHeldIsAllShown() throws IOException {
        final SampleSource sample = SampleSource.held(RECORD);

        assertThat(sample.shown()).containsExactly(RECORD);
        assertThat(sample.length()).isEqualTo(10);
        assertThat(sample.lengthKnown()).isTrue();
        assertThat(readAll(sample)).containsExactly(RECORD);
    }

    private static byte[] readAll(final SampleSource sample) throws IOException {
        try (final InputStream in = sample.source().open(0)) {
            return in.readAllBytes();
        }
    }
}
