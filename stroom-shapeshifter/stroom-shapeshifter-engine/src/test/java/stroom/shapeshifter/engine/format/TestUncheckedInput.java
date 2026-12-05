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

package stroom.shapeshifter.engine.format;

import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A stream read forward for a parser: its source's failures unchecked, so that the parser cannot
/// take them for its own, and its ending short of its length said.
class TestUncheckedInput {

    @Test
    void whatTheSourceHoldsIsReadAsItIs() throws IOException {
        try (UncheckedInput in = UncheckedInput.open(forward("abc"))) {
            assertThat(in.read()).isEqualTo('a');
            assertThat(in.readAllBytes()).isEqualTo("bc".getBytes(StandardCharsets.UTF_8));
            assertThat(in.read()).isEqualTo(-1);
            assertThat(in.shortfall()).isNull();
        }
    }

    @Test
    void aStreamWhoseSourceEndsShortOfItsLengthSaysSoOnlyOnceItHasEnded() throws IOException {
        try (UncheckedInput in = UncheckedInput.open(forward("abc").slice(0, 5))) {
            assertThat(in.readNBytes(3)).hasSize(3);
            assertThat(in.shortfall()).as("not ended yet").isNull();
            assertThat(in.read()).isEqualTo(-1);
            assertThat(in.shortfall()).isEqualTo(
                    "the content cannot be read: The stream's source ended 3 bytes into it, short of its 5");
        }
        try (UncheckedInput in = UncheckedInput.open(forward("abc").slice(0, 2))) {
            assertThat(in.readAllBytes()).hasSize(2);
            assertThat(in.shortfall()).as("held all of a shorter stream").isNull();
        }
    }

    @Test
    void aStreamReadPastItsStartIsRefusedAsItIsOpened() throws IOException {
        final StreamSource source = StreamSource.forward(new ByteArrayInputStream(new byte[4]));
        try (InputStream ahead = source.open(0)) {
            ahead.readNBytes(3);
        }

        assertThatThrownBy(() -> UncheckedInput.open(TypedValue.Stream.over(source).slice(1, 2)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aSourceThatFailsToReadFailsUnchecked() {
        final InputStream in = UncheckedInput.open(TypedValue.Stream.over(StreamSource.forward(new Failing())));

        assertThatThrownBy(in::read).isInstanceOf(UncheckedIOException.class).hasMessageContaining("read failed");
        assertThatThrownBy(() -> in.read(new byte[4], 0, 4))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessageContaining("read failed");
    }

    private static TypedValue.Stream forward(final String text) {
        return TypedValue.Stream.over(StreamSource.forward(
                new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))));
    }

    /// A source whose every read fails.
    private static final class Failing extends InputStream {

        @Override
        public int read() throws IOException {
            throw new IOException("read failed");
        }

        @Override
        public int read(final byte[] buffer, final int offset, final int length) throws IOException {
            throw new IOException("read failed");
        }
    }
}
