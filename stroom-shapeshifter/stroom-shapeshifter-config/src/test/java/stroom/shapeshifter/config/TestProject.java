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

package stroom.shapeshifter.config;

import stroom.shapeshifter.config.Project.SourceConfig;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestProject {

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1, 3})
    void aBufferTooSmallToHoldAByteOrderMarkIsRefused(final int bufferSize) {
        assertThatThrownBy(() -> source(bufferSize))
                .isInstanceOf(ConfigException.class)
                .hasMessage("The source's buffer_size is " + bufferSize + ", but must be at least 4 bytes, to hold "
                            + "the longest byte-order mark");
    }

    @Test
    void aBufferThatHoldsTheLongestByteOrderMarkIsTheSmallestAllowed() {
        assertThat(source(SourceConfig.MIN_BUFFER_SIZE).bufferSize()).isEqualTo(4);
    }

    /// A configuration that says nothing of its buffer gets 20,000 bytes, as DS3's did.
    @Test
    void aSourceThatSaysNothingHasTwentyThousandBytes() {
        assertThat(SourceConfig.defaults().bufferSize()).isEqualTo(20_000);
    }

    private static SourceConfig source(final int bufferSize) {
        return new SourceConfig(bufferSize, false, SourceConfig.AUTO, null, false,
                SourceConfig.DEFAULT_MAX_SEQUENCE_ENTRIES);
    }
}
