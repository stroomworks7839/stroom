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

package stroom.data.store.impl.fs.standard;

import stroom.data.store.api.SegmentInputStream;
import stroom.data.store.api.WrappedSegmentInputStream;
import stroom.data.store.impl.fs.RASegmentInputStream;
import stroom.data.store.impl.fs.RASegmentOutputStream;
import stroom.data.store.impl.fs.UncompressedInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// A segment stream read from a place in its included segments (design 50 Q-T1)
class TestRASegmentInputStream {

    private static final int SEGMENTS = 20;

    // Small enough that a part spans many blocks, so a seek back lands in a block not yet read
    private static final int BLOCK_SIZE = 32;

    @TempDir
    private Path dir;

    @ParameterizedTest
    @EnumSource(Storage.class)
    void allIncludedIsSoughtAnywhere(final Storage storage) throws IOException {
        try (final RASegmentInputStream stream = written(storage, segments())) {
            final String expected = String.join("", segments());

            assertThat(stream.canSeek()).isTrue();
            assertThat(stream.includedSize()).isEqualTo(expected.length());
            assertReadFromEveryPlace(stream, expected);
        }
    }

    @ParameterizedTest
    @EnumSource(Storage.class)
    void someIncludedAreSoughtAsOneStream(final Storage storage) throws IOException {
        try (final RASegmentInputStream stream = written(storage, segments())) {
            List.of(0L, 3L, 4L, 11L, 19L).forEach(stream::include);
            final String expected = kept(List.of(0, 3, 4, 11, 19));

            assertThat(stream.includedSize()).isEqualTo(expected.length());
            assertReadFromEveryPlace(stream, expected);
        }
    }

    @ParameterizedTest
    @EnumSource(Storage.class)
    void someExcludedAreSoughtAround(final Storage storage) throws IOException {
        try (final RASegmentInputStream stream = written(storage, segments())) {
            List.of(0L, 2L, 5L, 6L, 19L).forEach(stream::exclude);
            final String expected = kept(IntStream.range(0, SEGMENTS)
                    .filter(segment -> !List.of(0, 2, 5, 6, 19).contains(segment))
                    .boxed()
                    .toList());

            assertThat(stream.includedSize()).isEqualTo(expected.length());
            assertReadFromEveryPlace(stream, expected);
        }
    }

    @ParameterizedTest
    @EnumSource(Storage.class)
    void emptySegmentsAreNoPlace(final Storage storage) throws IOException {
        final List<String> written = List.of("first\n", "", "", "fourth\n", "", "sixth\n", "");
        try (final RASegmentInputStream stream = written(storage, written)) {
            List.of(0L, 1L, 2L, 3L, 4L, 6L).forEach(stream::include);

            assertThat(stream.includedSize()).isEqualTo("first\nfourth\n".length());
            assertReadFromEveryPlace(stream, "first\nfourth\n");
        }
    }

    @ParameterizedTest
    @EnumSource(Storage.class)
    void aWindowIsSoughtFromItsOwnStart(final Storage storage) throws IOException {
        written(storage, segments()).close();
        final long start = String.join("", segments().subList(0, 5)).length();
        final long end = String.join("", segments().subList(0, 15)).length();
        try (final RASegmentInputStream stream = new RASegmentInputStream(
                storage.data(dir), index(), start, end)) {
            stream.include(1);
            stream.include(8);
            final String expected = kept(List.of(6, 13));

            assertThat(stream.includedSize()).isEqualTo(expected.length());
            assertReadFromEveryPlace(stream, expected);
        }
    }

    @ParameterizedTest
    @EnumSource(Storage.class)
    void aWindowWhollyIncludedIsSoughtFromItsOwnStart(final Storage storage) throws IOException {
        written(storage, segments()).close();
        final long start = String.join("", segments().subList(0, 5)).length();
        final long end = String.join("", segments().subList(0, 15)).length();
        try (final RASegmentInputStream stream = new RASegmentInputStream(
                storage.data(dir), index(), start, end)) {
            final String expected = String.join("", segments().subList(5, 15));

            assertThat(stream.includedSize()).isEqualTo(expected.length());
            assertReadFromEveryPlace(stream, expected);
        }
    }

    @ParameterizedTest
    @EnumSource(Storage.class)
    void aPlaceOutsideTheIncludedBytesIsRefused(final Storage storage) throws IOException {
        try (final RASegmentInputStream stream = written(storage, segments())) {
            stream.include(3);
            stream.include(7);
            final long size = stream.includedSize();

            assertThatThrownBy(() -> stream.seek(size + 1))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("past the end");
            assertThatThrownBy(() -> stream.seek(-1))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("before the start");

            stream.seek(size);
            assertThat(stream.read()).isEqualTo(-1);
        }
    }

    @ParameterizedTest
    @EnumSource(Storage.class)
    void aPlaceAfterTheLastExcludedIsRefused(final Storage storage) throws IOException {
        try (final RASegmentInputStream stream = written(storage, segments())) {
            stream.exclude(19);
            final long size = stream.includedSize();

            assertThatThrownBy(() -> stream.seek(size + 1)).isInstanceOf(IOException.class);
            stream.seek(size);
            assertThat(stream.read()).isEqualTo(-1);
        }
    }

    @ParameterizedTest
    @EnumSource(Storage.class)
    void nothingIncludedHoldsNothing(final Storage storage) throws IOException {
        try (final RASegmentInputStream stream = written(storage, segments())) {
            stream.excludeAll();

            assertThat(stream.includedSize()).isZero();
            stream.seek(0);
            assertThat(stream.read()).isEqualTo(-1);
            assertThatThrownBy(() -> stream.seek(1))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("no segment is included");
        }
    }

    @ParameterizedTest
    @EnumSource(Storage.class)
    void aRefusedSeekLeavesTheStreamAsItWas(final Storage storage) throws IOException {
        final List<Consumer<RASegmentInputStream>> modes = List.of(
                stream -> {
                },
                stream -> List.of(2L, 3L, 9L).forEach(stream::include),
                stream -> List.of(0L, 2L, 3L, 19L).forEach(stream::exclude));
        for (final Consumer<RASegmentInputStream> mode : modes) {
            try (final RASegmentInputStream stream = written(storage, segments())) {
                mode.accept(stream);
                final long size = stream.includedSize();
                stream.seek(0);
                final String head = read(stream, 5);
                stream.seek(0);
                final String expected = read(stream, Integer.MAX_VALUE);
                stream.seek(5);

                assertThatThrownBy(() -> stream.seek(size + 1)).isInstanceOf(IOException.class);
                assertThatThrownBy(() -> stream.seek(-1)).isInstanceOf(IOException.class);
                assertThat(head + read(stream, Integer.MAX_VALUE)).isEqualTo(expected);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Storage.class)
    void theEndIsSoughtWhereTheDataFillsItsLastBlock(final Storage storage) throws IOException {
        // Sixteen segments of eight bytes: four blocks, the last full
        final List<String> written = IntStream.range(0, 16).mapToObj("segmt%02d\n"::formatted).toList();
        final List<Consumer<RASegmentInputStream>> modes = List.of(
                stream -> {
                },
                stream -> stream.include(15),
                stream -> stream.exclude(3));
        for (final Consumer<RASegmentInputStream> mode : modes) {
            try (final RASegmentInputStream stream = written(storage, written)) {
                mode.accept(stream);
                final long size = stream.includedSize();

                stream.seek(size);
                assertThat(stream.read()).isEqualTo(-1);
                stream.seek(size - 8);
                assertThat(read(stream, Integer.MAX_VALUE)).isEqualTo("segmt15\n");
            }
        }
    }

    @Test
    void segmentsAreFixedOnceSought() throws IOException {
        try (final RASegmentInputStream stream = written(Storage.UNCOMPRESSED, segments())) {
            stream.include(0);
            stream.seek(0);

            assertThatThrownBy(() -> stream.include(2))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessage("Cannot include or exclude a segment once the stream has been sought");
            assertThatThrownBy(() -> stream.exclude(2)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(stream::includeAll).isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void aClosedStreamIsNotSought() throws IOException {
        final RASegmentInputStream stream = written(Storage.UNCOMPRESSED, segments());
        stream.close();

        assertThatThrownBy(() -> stream.seek(0)).isInstanceOf(IOException.class).hasMessage("Stream closed");
    }

    @Test
    void wrappersSeekWhatTheyWrap() throws IOException {
        try (final RASegmentInputStream stream = written(Storage.BLOCK_GZIP, segments())) {
            stream.include(2);
            stream.include(9);
            final String expected = kept(List.of(2, 9));

            final SegmentInputStream wrapped = new WrappedSegmentInputStream(stream);
            assertThat(wrapped.canSeek()).isTrue();
            assertThat(wrapped.includedSize()).isEqualTo(expected.length());
            assertReadFromEveryPlace(wrapped, expected);

            final SegmentInputStream single = new SingleSegmentInputStreamImpl(stream, expected.length());
            assertThat(single.canSeek()).isTrue();
            assertThat(single.includedSize()).isEqualTo(expected.length());
            assertReadFromEveryPlace(single, expected);
        }
    }

    @Test
    void aSingleSegmentSeeksOnlyOverASegmentStream() throws IOException {
        final SegmentInputStream overBytes = new SingleSegmentInputStreamImpl(new ByteArrayInputStream(new byte[4]), 4);
        assertThat(overBytes.canSeek()).isFalse();
        assertThatThrownBy(() -> overBytes.seek(0)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(overBytes::includedSize).isInstanceOf(UnsupportedOperationException.class);

        try (final RASegmentInputStream stream = written(Storage.UNCOMPRESSED, segments())) {
            final SegmentInputStream excluded = new SingleSegmentInputStreamImpl(stream, stream.size());
            excluded.excludeAll();
            assertThat(excluded.canSeek()).isFalse();
        }
    }

    // Seeks to every place, from the end back to the start, then from the start on: each read from
    // a place is the included bytes from there, and a read of a few bytes after it as well
    private static void assertReadFromEveryPlace(final SegmentInputStream stream,
                                                 final String expected) throws IOException {
        for (int place = expected.length(); place >= 0; place--) {
            stream.seek(place);
            assertThat(read(stream, 5))
                    .as("five bytes from %s", place)
                    .isEqualTo(expected.substring(place, Math.min(expected.length(), place + 5)));
        }
        for (int place = 0; place <= expected.length(); place += 7) {
            stream.seek(place);
            assertThat(read(stream, Integer.MAX_VALUE))
                    .as("to the end from %s", place)
                    .isEqualTo(expected.substring(place));
        }
    }

    // Up to `limit` bytes, a byte at a time and then in blocks, as a reader may read them
    private static String read(final InputStream stream, final int limit) throws IOException {
        final StringBuilder text = new StringBuilder();
        final byte[] block = new byte[3];
        while (text.length() < limit) {
            final int first = stream.read();
            if (first < 0) {
                break;
            }
            text.append((char) first);
            final int n = stream.read(block, 0, Math.min(block.length, limit - text.length()));
            if (n > 0) {
                text.append(new String(block, 0, n, StandardCharsets.US_ASCII));
            }
        }
        return text.toString();
    }

    private RASegmentInputStream written(final Storage storage, final List<String> segments) throws IOException {
        try (final RASegmentOutputStream out = new RASegmentOutputStream(storage.output(dir),
                () -> Files.newOutputStream(dir.resolve("test.idx")))) {
            for (int i = 0; i < segments.size(); i++) {
                if (i > 0) {
                    out.addSegment();
                }
                out.write(segments.get(i).getBytes(StandardCharsets.US_ASCII));
            }
        }
        return new RASegmentInputStream(storage.data(dir), index());
    }

    private InputStream index() throws IOException {
        return new UncompressedInputStream(dir.resolve("test.idx"), true);
    }

    private static List<String> segments() {
        return IntStream.range(0, SEGMENTS).mapToObj(i -> "segment %02d\n".formatted(i)).toList();
    }

    private static String kept(final List<Integer> segments) {
        return segments.stream().map(segment -> segments().get(segment)).collect(Collectors.joining());
    }

    // How a part's data is stored
    private enum Storage {

        BLOCK_GZIP {
            @Override
            OutputStream output(final Path dir) throws IOException {
                return new BlockGZIPOutputFile(dir.resolve("test.dat"), BLOCK_SIZE);
            }

            @Override
            InputStream data(final Path dir) throws IOException {
                return new BlockGZIPInputFile(dir.resolve("test.dat"));
            }
        },

        UNCOMPRESSED {
            @Override
            OutputStream output(final Path dir) throws IOException {
                return Files.newOutputStream(dir.resolve("test.dat"));
            }

            @Override
            InputStream data(final Path dir) throws IOException {
                return new UncompressedInputStream(dir.resolve("test.dat"), true);
            }
        };

        abstract OutputStream output(Path dir) throws IOException;

        abstract InputStream data(Path dir) throws IOException;
    }
}
