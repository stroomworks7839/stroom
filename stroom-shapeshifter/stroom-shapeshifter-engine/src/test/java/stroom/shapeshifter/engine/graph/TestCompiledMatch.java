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


package stroom.shapeshifter.engine.graph;

import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// What a value template takes (design 51 M19): a plain value of the kind it names, or of any kind
/// where it names none; never a collection, a stream, or the bytes the input holds.
class TestCompiledMatch {

    private static final TypedValue TEXT = TypedValue.of("seven");
    private static final TypedValue WHOLE = new TypedValue.Integer(7);
    private static final TypedValue FRACTION = new TypedValue.Double(7.5);
    private static final TypedValue TRUTH = new TypedValue.Bool(true);
    private static final TypedValue MOMENT = new TypedValue.Instant(0, 0, null);
    private static final List<TypedValue> PLAIN = List.of(TEXT, WHOLE, FRACTION, TRUTH, MOMENT);

    @Test
    void aValueOfAnyKindTakesEveryPlainValue() {
        final CompiledMatch.Value any = new CompiledMatch.Value(null);

        assertThat(PLAIN).allMatch(any::takes);
    }

    @Test
    void aValueOfAnyKindTakesNoCollectionStreamOrInput() {
        final CompiledMatch.Value any = new CompiledMatch.Value(null);

        assertThat(any.takes(new TypedValue.List())).isFalse();
        assertThat(any.takes(new TypedValue.Map())).isFalse();
        assertThat(any.takes(TypedValue.Stream.of(new byte[]{1}, 0, 1))).isFalse();
        // The content is the input's bytes, not a value handed
        assertThat(any.takes(null)).isFalse();
    }

    @Test
    void aValueOfOneKindTakesThatKindAlone() {
        assertThat(takenBy(Cast.STRING)).containsExactly(TEXT);
        assertThat(takenBy(Cast.INTEGER)).containsExactly(WHOLE);
        assertThat(takenBy(Cast.DOUBLE)).containsExactly(FRACTION);
        assertThat(takenBy(Cast.NUMBER)).containsExactly(WHOLE, FRACTION);
        assertThat(takenBy(Cast.BOOLEAN)).containsExactly(TRUTH);
        assertThat(takenBy(Cast.DATE)).containsExactly(MOMENT);
        assertThat(new CompiledMatch.Value(Cast.STRING).takes(new TypedValue.Map())).isFalse();
    }

    // The plain values a value template of the kind takes, in PLAIN's order
    private static List<TypedValue> takenBy(final Cast kind) {
        final CompiledMatch.Value match = new CompiledMatch.Value(kind);
        return PLAIN.stream().filter(match::takes).toList();
    }
}
