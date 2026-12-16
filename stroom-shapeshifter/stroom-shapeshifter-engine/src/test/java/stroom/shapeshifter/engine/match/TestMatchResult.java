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

package stroom.shapeshifter.engine.match;

import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// What a match says of its image (design 52 F3): a byte match's is its group 0, a record's is what
/// its level set, and a shared nothing has none to set.
class TestMatchResult {

    @Test
    void aByteMatchsImageIsItsGroupZero() {
        final TypedValue text = TypedValue.utf8("ab".getBytes(StandardCharsets.UTF_8));
        final MatchResult match = new MatchResult(new TypedValue[]{text}, 2, 0);

        assertThat(match.image()).isSameAs(text);
        assertThat(match.isRecord()).isFalse();
    }

    @Test
    void aRecordsImageIsWhatItsLevelSetAndItsGroupZeroTheRecord() {
        final TypedValue.Map record = new TypedValue.Map();
        final MatchResult match = new MatchResult(new TypedValue[]{record}, 0, 0);

        match.image(null);

        assertThat(match.isRecord()).isTrue();
        assertThat(match.image()).isNull();
        assertThat(match.group(0)).isSameAs(record);
    }

    @Test
    void aSharedNothingHasNoImageToSet() {
        assertThatThrownBy(() -> MatchResult.empty().image(TypedValue.of("x")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("A shared match is no record's, and has no image to set");
        assertThatThrownBy(() -> MatchResult.nothing(1).image(null))
                .isInstanceOf(IllegalStateException.class);
        assertThat(MatchResult.empty().isRecord()).isFalse();
    }
}
