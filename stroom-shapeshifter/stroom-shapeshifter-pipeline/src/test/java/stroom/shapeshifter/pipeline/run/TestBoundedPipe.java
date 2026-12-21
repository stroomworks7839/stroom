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

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/// The pipe's reader and writer ends, as their streams' contracts ask.
class TestBoundedPipe {

    private static final Duration PROMPTLY = Duration.ofSeconds(5);

    @Test
    void aReadOfNothingFromAnEmptyPipeReturnsAtOnce() {
        // 0d's review: it waited for the writer, which here never writes
        final BoundedPipe pipe = new BoundedPipe(16);
        final InputStream reader = pipe.reader();

        final CompletableFuture<Integer> read = CompletableFuture.supplyAsync(() -> read(reader, 0));

        try {
            assertThat(read).succeedsWithin(PROMPTLY).isEqualTo(0);
        } finally {
            // Frees the reader if it is waiting, so a failure does not leave a thread behind
            pipe.closeWriter();
        }
    }

    @Test
    void aReadOfNothingLeavesWhatIsWrittenForTheNextRead() throws IOException {
        final BoundedPipe pipe = new BoundedPipe(16);
        pipe.writer().write(new byte[]{1, 2, 3});
        pipe.closeWriter();
        final InputStream reader = pipe.reader();

        assertThat(reader.read(new byte[4], 0, 0)).isZero();
        assertThat(reader.readAllBytes()).containsExactly(1, 2, 3);
    }

    @Test
    void aReadWaitsForBytesAndSeesTheEndWhenTheWriterCloses() throws IOException {
        final BoundedPipe pipe = new BoundedPipe(16);
        final InputStream reader = pipe.reader();
        final CompletableFuture<Integer> read = CompletableFuture.supplyAsync(() -> read(reader, 4));

        pipe.writer().write(new byte[]{7});

        assertThat(read).succeedsWithin(PROMPTLY).isEqualTo(1);
        pipe.closeWriter();
        assertThat(reader.read()).isEqualTo(-1);
    }

    private static int read(final InputStream reader, final int length) {
        try {
            return reader.read(new byte[Math.max(1, length)], 0, length);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
