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

package stroom.shapeshifter.pipeline.run;

import stroom.data.store.api.SegmentInputStream;
import stroom.shapeshifter.engine.value.StreamSource;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestStoreSource {

    private static final String TEXT = "the included segments of a stored part";

    @Test
    void aStreamThatCannotSeekIsNoSource() {
        final Part part = new Part(TEXT, false);

        assertThat(StoreSource.of(part)).isEmpty();
    }

    @Test
    void itIsAsLongAsTheIncludedSegments() {
        final StreamSource source = sourceOver(new Part(TEXT, true));

        assertThat(source.access()).isEqualTo(StreamSource.Access.SEEKABLE);
        assertThat(source.length()).isEqualTo(TEXT.length());
    }

    @Test
    void aReaderReadsFromItsPlaceToTheEnd() throws IOException {
        final StreamSource source = sourceOver(new Part(TEXT, true));

        for (int place = TEXT.length(); place >= 0; place--) {
            try (final InputStream reader = source.open(place)) {
                assertThat(readAll(reader)).isEqualTo(TEXT.substring(place));
            }
        }
    }

    @Test
    void aReaderAloneSeeksOnceOnly() throws IOException {
        final Part part = new Part(TEXT, true);
        part.skipTo(9);
        final StreamSource source = sourceOver(part);

        try (final InputStream reader = source.open(0)) {
            assertThat(readAll(reader)).isEqualTo(TEXT);
        }
        assertThat(part.seeks).isEqualTo(1);
    }

    @Test
    void readersTakingTurnsEachReadTheirOwnBytes() throws IOException {
        final Part part = new Part(TEXT, true);
        final StreamSource source = sourceOver(part);
        final InputStream head = source.open(0);
        final InputStream tail = source.open(20);

        final StringBuilder fromHead = new StringBuilder();
        final StringBuilder fromTail = new StringBuilder();
        for (int turn = 0; turn < 4; turn++) {
            fromHead.append(read(head, 3));
            fromTail.append(read(tail, 3));
        }

        assertThat(fromHead).hasToString(TEXT.substring(0, 12));
        assertThat(fromTail).hasToString(TEXT.substring(20, 32));
        assertThat(part.seeks).isEqualTo(8);
    }

    @Test
    void aReaderStopsAtTheSourcesEnd() throws IOException {
        final Part part = new Part(TEXT, true);
        part.included = 10;
        final StreamSource source = sourceOver(part);

        try (final InputStream reader = source.open(4)) {
            assertThat(readAll(reader)).isEqualTo(TEXT.substring(4, 10));
            assertThat(reader.read()).isEqualTo(-1);
            assertThat(reader.read(new byte[3], 0, 0)).isZero();
        }
    }

    @Test
    void aSkipMovesThePlaceReadingNothing() throws IOException {
        final Part part = new Part(TEXT, true);
        final StreamSource source = sourceOver(part);

        try (final InputStream reader = source.open(2)) {
            assertThat(reader.skip(18)).isEqualTo(18);
            assertThat(reader.skip(-3)).isZero();
            assertThat(part.read).isZero();
            assertThat(reader.available()).isEqualTo(TEXT.length() - 20);

            assertThat(readAll(reader)).isEqualTo(TEXT.substring(20));
            assertThat(part.read).isEqualTo(TEXT.length() - 20);
        }
        try (final InputStream reader = source.open(30)) {
            assertThat(reader.skip(100)).isEqualTo(TEXT.length() - 30);
            assertThat(reader.available()).isZero();
            assertThat(reader.read()).isEqualTo(-1);
        }
    }

    @Test
    void aPlaceOutsideTheSourceIsRefused() {
        final StreamSource source = sourceOver(new Part(TEXT, true));

        assertThatThrownBy(() -> source.open(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> source.open(TEXT.length() + 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A source of " + TEXT.length() + " bytes has no place " + (TEXT.length() + 1));
    }

    @Test
    void closingAReaderLeavesThePartOpen() throws IOException {
        final Part part = new Part(TEXT, true);
        final StreamSource source = sourceOver(part);

        source.open(0).close();

        assertThat(part.closed).isFalse();
        try (final InputStream reader = source.open(30)) {
            assertThat(readAll(reader)).isEqualTo(TEXT.substring(30));
        }
    }

    @Test
    void aByteIsReadUnsigned() throws IOException {
        final Part part = new Part("?", true);
        part.bytes = new byte[]{(byte) 0xff};
        part.included = 1;

        try (final InputStream reader = sourceOver(part).open(0)) {
            assertThat(reader.read()).isEqualTo(0xff);
            assertThat(reader.read()).isEqualTo(-1);
        }
    }

    private static StreamSource sourceOver(final Part part) {
        return StoreSource.of(part).orElseThrow();
    }

    private static String readAll(final InputStream reader) throws IOException {
        return new String(reader.readAllBytes(), StandardCharsets.US_ASCII);
    }

    private static String read(final InputStream reader, final int count) throws IOException {
        final byte[] buffer = new byte[count];
        final int read = reader.read(buffer, 0, count);
        return new String(buffer, 0, read, StandardCharsets.US_ASCII);
    }

    // A segment stream over bytes, which counts how often it is sought
    private static final class Part extends SegmentInputStream {

        private final boolean seekable;
        private byte[] bytes;
        private long included;
        private int at;
        private int seeks;
        private int read;
        private boolean closed;

        private Part(final String text, final boolean seekable) {
            this.bytes = text.getBytes(StandardCharsets.US_ASCII);
            this.included = bytes.length;
            this.seekable = seekable;
        }

        private void skipTo(final int place) {
            at = place;
        }

        @Override
        public boolean canSeek() {
            return seekable;
        }

        @Override
        public long includedSize() {
            return included;
        }

        @Override
        public void seek(final long position) {
            seeks++;
            at = (int) position;
        }

        @Override
        public int read() {
            if (at >= bytes.length) {
                return -1;
            }
            read++;
            return bytes[at++] & 0xff;
        }

        @Override
        public int read(final byte[] b, final int off, final int len) {
            if (at >= bytes.length) {
                return -1;
            }
            final int n = Math.min(len, bytes.length - at);
            System.arraycopy(bytes, at, b, off, n);
            at += n;
            read += n;
            return n;
        }

        @Override
        public void close() {
            closed = true;
        }

        @Override
        public long size() {
            return bytes.length;
        }

        @Override
        public long count() {
            return 1;
        }

        @Override
        public void include(final long segment) {
        }

        @Override
        public void includeAll() {
        }

        @SuppressWarnings("deprecation")
        @Override
        public void exclude(final long segment) {
        }

        @SuppressWarnings("deprecation")
        @Override
        public void excludeAll() {
        }

        @Override
        public String toString() {
            return Arrays.toString(bytes);
        }
    }
}
