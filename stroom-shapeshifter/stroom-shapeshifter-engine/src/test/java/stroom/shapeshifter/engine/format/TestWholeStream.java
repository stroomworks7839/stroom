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
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A stream's bytes handed whole to a reader that reads so (design 50 P1): a stream over memory as
/// the region it is over, never copied, and any other read up to a limit.
class TestWholeStream {

    private final List<Object> opened = new ArrayList<>();
    private final WholeStream.Opener opener = (data, from, to) -> {
        opened.add(data);
        opened.add(from);
        opened.add(to);
        return Records.unreadable("opened");
    };

    /// The most a format reads whole is 256 MiB, the figure the author docs give.
    @Test
    void theLimitIsTwoHundredAndFiftySixMebibytes() {
        assertThat(WholeStream.LIMIT).isEqualTo(256 * 1024 * 1024);
    }

    @Test
    void aStreamOverMemoryIsHandedOnAsTheRegionItIsOverNotCopied() {
        final byte[] data = bytes("0123456789");

        WholeStream.open(TypedValue.Stream.of(data, 2, 8), opener);

        assertThat(opened).containsExactly(data, 2, 8);
    }

    @Test
    void aSliceIsHandedOnAsItsOwnRegionOfTheArray() {
        final byte[] data = bytes("0123456789");

        WholeStream.open(TypedValue.Stream.of(data, 2, 8).slice(1, 3), opener);

        assertThat(opened).containsExactly(data, 3, 6);
    }

    @Test
    void aStreamNotOverMemoryIsReadIntoAnArrayOfItsOwn() {
        final TypedValue.Stream stream = TypedValue.Stream.over(StreamSource.forward(
                new ByteArrayInputStream(bytes("abc"))));

        WholeStream.open(stream, opener);

        assertThat(opened).hasSize(3);
        assertThat((byte[]) opened.get(0)).isEqualTo(bytes("abc"));
        assertThat(opened.subList(1, 3)).containsExactly(0, 3);
    }

    @Test
    void aStreamLongerThanTheLimitIsOneRecordThatCannotBeReadAndNothingIsOpened() {
        final TypedValue.Stream stream = TypedValue.Stream.over(StreamSource.forward(
                new ByteArrayInputStream(bytes("abcd"))));

        final Records records = WholeStream.open(stream, opener, 3);

        assertThat(opened).isEmpty();
        assertThat(records.next(new TypedValue[1])).isEqualTo(Records.UNREADABLE);
        assertThat(records.problem()).isEqualTo("the content is more than 3 bytes, the most a format reads whole");
        assertThat(records.next(new TypedValue[1])).isEqualTo(Records.END);
    }

    @Test
    void aStreamAtTheLimitIsRead() {
        final TypedValue.Stream stream = TypedValue.Stream.over(StreamSource.forward(
                new ByteArrayInputStream(bytes("abc"))));

        WholeStream.open(stream, opener, 3);

        assertThat(opened).hasSize(3);
    }

    @Test
    void aSourceThatFailsToReadIsTheInputsFailureAndIsThrown() {
        final InputStream failing = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("the disk went away");
            }
        };

        // Not content that will not read, which ignore_errors may skip: the run ends (design 50 S4)
        assertThatThrownBy(() -> WholeStream.open(TypedValue.Stream.over(StreamSource.forward(failing)), opener))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessageContaining("the disk went away");
        assertThat(opened).isEmpty();
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
