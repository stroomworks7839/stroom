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



package stroom.shapeshifter.engine.bench;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/// The benchmark's own input shaping, which a row is only as good as.
class TestEngineBenchmark {

    @Test
    void aLineIsLeftOutWhereverItIsTheLastWithOrWithoutItsLineFeed() {
        assertThat(without("a\nb\nc\n", 2)).isEqualTo("a\nc\n");
        assertThat(without("a\nb\nc\n", 3)).isEqualTo("a\nb\n");
        assertThat(without("a\nb\nbad", 3)).isEqualTo("a\nb\n");
        assertThat(without("a\nb\nbad", 1)).isEqualTo("b\nbad");
        assertThat(without("a\nb\n", 5)).isEqualTo("a\nb\n");
    }

    private static String without(final String text, final int line) {
        return new String(EngineBenchmark.withoutLine(text.getBytes(StandardCharsets.UTF_8), line),
                StandardCharsets.UTF_8);
    }
}
