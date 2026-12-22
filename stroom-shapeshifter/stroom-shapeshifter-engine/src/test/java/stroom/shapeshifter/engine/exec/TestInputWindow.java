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

import stroom.shapeshifter.engine.report.Instrument;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/// Where a window says its live region lies in the input (design 55 S10): the window knows whether
/// its offsets are the input's, which the level asked of a flag it was handed on four methods.
class TestInputWindow {

    private static final byte[] MARKED = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'a', 'b', 'c', 'd'};

    /// The root's window is placed from the input's first byte: its byte-order mark counts.
    @Test
    void theRootsWindowIsPlacedWithItsMarkCounted() {
        final InputWindow window = InputWindow.open(input(MARKED), 16);

        assertThat(window.placed()).isTrue();
        assertThat(window.start()).as("the mark is consumed").isEqualTo(3);
        assertThat(window.place()).isEqualTo(3);
        window.consume(2);
        assertThat(window.place()).isEqualTo(5);
    }

    /// A watched run's window is the root's too, and placed as the root's is.
    @Test
    void aWatchedWindowIsPlacedAsTheRootsIs() {
        final InputWindow window = InputWindow.watched(input(MARKED), 16);

        window.consume(1);
        assertThat(window.placed()).isTrue();
        assertThat(window.place()).isEqualTo(4);
    }

    /// A stream handed on is read from its own start, mark and all, and is not placed, however much
    /// of it is consumed.
    @Test
    void aStreamHandedOnIsNotPlaced() {
        final InputWindow window = InputWindow.handed(input(MARKED), 16, false);

        assertThat(window.placed()).isFalse();
        assertThat(window.start()).as("a mark is the payload's").isZero();
        assertThat(window.place()).isEqualTo(Instrument.UNLOCATABLE);
        window.consume(4);
        assertThat(window.place()).isEqualTo(Instrument.UNLOCATABLE);
    }

    /// A stream root's input handed on whole is the input, and its window is placed from its start.
    @Test
    void aStreamRootsInputHandedOnWholeIsPlaced() {
        final InputWindow window = InputWindow.handed(input(MARKED), 16, true);

        assertThat(window.placed()).isTrue();
        assertThat(window.place()).isZero();
        window.consume(4);
        assertThat(window.place()).isEqualTo(4);
    }

    /// Consumed bytes count across a refill, as the input's offsets do.
    @Test
    void thePlaceCountsAcrossARefill() {
        final InputWindow window = InputWindow.open(input("abcdefghij".getBytes(StandardCharsets.UTF_8)), 4);

        window.consume(3);
        window.refill();
        assertThat(window.place()).isEqualTo(3);
        window.consume(2);
        assertThat(window.place()).isEqualTo(5);
    }

    private static InputStream input(final byte[] bytes) {
        return new ByteArrayInputStream(bytes);
    }
}
