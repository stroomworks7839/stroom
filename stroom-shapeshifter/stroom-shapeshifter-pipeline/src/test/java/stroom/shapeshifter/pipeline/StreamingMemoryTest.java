/*
 * Copyright 2016-2026 Crown Copyright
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

import stroom.shapeshifter.engine.output.OutputSink;
import stroom.shapeshifter.engine.value.StreamSource;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/// Design 23's first property — memory is the window, not the stream — for the trace that rides
/// along with a streamed run (phase 1 audit).
class StreamingMemoryTest {

    private static final String ROOT = UUID.randomUUID().toString();
    private static final String CHILD = UUID.randomUUID().toString();

    @Test
    void openMatchesFallBackToTheEnclosingOneOnTheEventPathAndDoNotAccumulate() {
        final InputLocations locations = new InputLocations();
        // Lines that place an offset at the column of its own number
        final InputLocations.Lines lines = offset -> new InputLocations.Position(1, (int) offset);
        locations.onMatch(1, 0, ROOT, "root", 100, 50, 100, 50, 1, 0);
        locations.onMatch(2, 1, CHILD, "child", 120, 10, 20, 10, 1, 1);
        assertThat(locations.currentPosition(lines).column()).isEqualTo(120);
        locations.onOutput(2, CHILD, 1, 0, 3, OutputSink.Unit.EVENTS);
        // The parent's later events belong to the parent, not to the child that just closed.
        assertThat(locations.currentPosition(lines).column()).isEqualTo(100);
        for (int i = 2; i <= 10_000; i++) {
            locations.onMatch(2L + i, 1, CHILD, "child", 120L + i, 10, 20 + i, 10, i, 1);
            locations.onOutput(2L + i, CHILD, i, 0, 3, OutputSink.Unit.EVENTS);
        }
        assertThat(locations.openMatches()).isEqualTo(1);
        locations.onOutput(1, ROOT, 1, 0, 30_000, OutputSink.Unit.EVENTS);
        assertThat(locations.openMatches()).isZero();
    }

    @Test
    void theLineIndexKeepsNothingPerLineAndStillCountsLines() throws Exception {
        final StringBuilder text = new StringBuilder();
        for (int i = 0; i < 10_000; i++) {
            text.append("line").append(i).append('\n');
        }
        final byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        final LineIndex index = LineIndex.utf8();
        try (InputStream read = index.reading(StreamSource.forward(new ByteArrayInputStream(bytes))).open(0)) {
            assertThat(read.readAllBytes()).hasSize(bytes.length);
        }
        // Nothing is kept per line: the bytes read, and a checkpoint
        assertThat(index.heldBytes()).isEqualTo(bytes.length);
        assertThat(index.heldCheckpoints()).isEqualTo(1);

        // The offset of "line9990" is what the outermost open match could still refer to.
        final long floor = text.indexOf("line9990");
        index.forget(floor);
        assertThat(index.locate(floor).line()).isEqualTo(9991);
        assertThat(index.locate(text.indexOf("line9999")).line()).isEqualTo(10_000);
    }

    @Test
    void surrogatePairSplitAcrossAChunkBoundaryIsEncodedWhole() throws Exception {
        // 4096 characters per chunk: 4095 filler characters put the pair's high half at the end
        // of the first chunk and its low half at the start of the next.
        final String text = "a".repeat(4095) + "\uD800\uDF48" + "b"; // U+10348, four bytes in UTF-8
        final ShapeshifterReader.ReaderBytes bytes = new ShapeshifterReader.ReaderBytes(new StringReader(text));
        final String decoded = new String(bytes.readAllBytes(), StandardCharsets.UTF_8);
        assertThat(decoded).isEqualTo(text);
        assertThat(decoded).doesNotContain("\uFFFD"); // U+FFFD, the replacement character
    }
}
