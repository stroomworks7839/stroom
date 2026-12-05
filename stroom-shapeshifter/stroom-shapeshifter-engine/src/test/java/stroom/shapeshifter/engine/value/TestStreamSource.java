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


package stroom.shapeshifter.engine.value;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Where a stream's bytes come from (design 50 §3): memory and a file read as often as asked, and
/// an input read once, in order.
class TestStreamSource {

    @Test
    void memoryIsSeekableOfKnownLengthAndOpensAsOftenAsAsked() throws IOException {
        final StreamSource source = StreamSource.memory(bytes("xxhello worldyy"), 2, 13);

        assertThat(source.access()).isEqualTo(StreamSource.Access.SEEKABLE);
        assertThat(source.length()).isEqualTo(11);
        assertThat(read(source.open(6))).isEqualTo("world");
        assertThat(read(source.open(0))).isEqualTo("hello world");
        assertThat(read(source.open(11))).isEmpty();
        assertThatThrownBy(() -> source.open(12)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void memoryIsTheSameSourceOnlyOverTheSameArrayAndRegion() {
        final byte[] array = bytes("abc");

        assertThat(StreamSource.memory(array, 0, 3)).isEqualTo(StreamSource.memory(array, 0, 3));
        assertThat(StreamSource.memory(array, 0, 3)).isNotEqualTo(StreamSource.memory(bytes("abc"), 0, 3));
        assertThat(StreamSource.memory(array, 0, 3)).isNotEqualTo(StreamSource.memory(array, 1, 3));
    }

    @Test
    void aForwardInputIsReadOnceInOrderAndPassesOverWhatIsSkipped() throws IOException {
        final StreamSource source = StreamSource.forward(new ByteArrayInputStream(bytes("0123456789")));

        assertThat(source.access()).isEqualTo(StreamSource.Access.FORWARD);
        assertThat(source.length()).isEqualTo(StreamSource.UNKNOWN);
        try (InputStream first = source.open(2)) {
            assertThat(new String(first.readNBytes(3), StandardCharsets.UTF_8)).isEqualTo("234");
        }
        // Ahead of where it stopped, the bytes between are passed over
        assertThat(read(source.open(7))).isEqualTo("789");
        // Behind it, they are gone
        assertThatThrownBy(() -> source.open(4))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("This stream is read once, in order, and has been read to byte 10: byte 4 is gone");
    }

    @Test
    void aMemorySourceOutsideItsArrayIsRefusedHoweverItIsMade() {
        // 0a's review: the record's own constructor skipped the factory's check
        final byte[] array = bytes("0123456789");

        assertThatThrownBy(() -> new StreamSource.Memory(array, 5, 4)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> new StreamSource.Memory(array, -1, 4)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> new StreamSource.Memory(array, 0, 11)).isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test
    void aForwardReaderOpenedAgainSupersedesTheOneBeforeIt() throws IOException {
        // 0a's review: two readers over one input read each other's bytes, in silence
        final StreamSource source = StreamSource.forward(new ByteArrayInputStream(bytes("0123456789")));
        final InputStream first = source.open(0);
        first.read();
        first.read();
        final InputStream second = source.open(5);

        assertThat(read(second)).isEqualTo("56789");
        assertThatThrownBy(first::read)
                .isInstanceOf(IOException.class)
                .hasMessage("This reader of an input read in order was superseded by one opened after it");
    }

    @Test
    void aFileIsSeekableOfItsLengthAndOpensAsOftenAsAsked(@TempDir final Path directory) throws IOException {
        final Path path = Files.write(directory.resolve("held"), bytes("hello world"));
        final StreamSource source = StreamSource.file(path);

        assertThat(source.access()).isEqualTo(StreamSource.Access.SEEKABLE);
        assertThat(source.length()).isEqualTo(11);
        assertThat(read(source.open(6))).isEqualTo("world");
        assertThat(read(source.open(0))).isEqualTo("hello world");
        assertThat(read(source.open(11))).isEmpty();
        assertThatThrownBy(() -> source.open(12)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> source.open(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aFileSourceStopsAtItsLengthHoweverLongTheFile(@TempDir final Path directory) throws IOException {
        final Path path = Files.write(directory.resolve("held"), bytes("0123456789"));
        final StreamSource source = new StreamSource.File(path, 3);

        assertThat(read(source.open(0))).isEqualTo("012");
        assertThat(read(source.open(1))).isEqualTo("12");
        assertThat(read(source.open(3))).isEmpty();
    }

    @Test
    void aStreamOverAFileReadsItsWindowAlone(@TempDir final Path directory) throws IOException {
        final Path path = Files.write(directory.resolve("held"), bytes("xxhello worldyy"));
        final TypedValue.Stream slice = TypedValue.Stream.over(StreamSource.file(path)).slice(2, 11);

        assertThat(read(slice.open())).isEqualTo("hello world");
        assertThat(read(slice.slice(6, 5).open())).isEqualTo("world");
    }

    @Test
    void aFileThatIsNotThereIsRefusedAsItIsMadeAndOpened(@TempDir final Path directory) {
        final Path missing = directory.resolve("missing");

        assertThatThrownBy(() -> StreamSource.file(missing)).isInstanceOf(UncheckedIOException.class);
        assertThatThrownBy(() -> new StreamSource.File(missing, 3).open(0))
                .isInstanceOf(UncheckedIOException.class);
        assertThatThrownBy(() -> new StreamSource.File(missing, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    private static String read(final InputStream in) throws IOException {
        try (in) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
