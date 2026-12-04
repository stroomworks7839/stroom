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

package stroom.shapeshifter.engine.format;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.fixture.FakeFormat;
import stroom.shapeshifter.engine.value.StreamSource;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The formats a compile may read, found by name.
class TestFormatRegistry {

    private static final FakeFormat JSON = new FakeFormat("json", (route, fields, image) -> null);
    private static final FakeFormat XML = new FakeFormat("xml", (route, fields, image) -> null);

    @Test
    void aFormatIsFoundByItsNameAndNoOtherIs() {
        final FormatRegistry formats = FormatRegistry.builder().register(JSON).register(XML).build();

        assertThat(formats.format("json")).isSameAs(JSON);
        assertThat(formats.format("xml")).isSameAs(XML);
        assertThat(formats.format("parquet")).isNull();
        assertThat(formats.names()).containsExactly("json", "xml");
    }

    @Test
    void theEmptyRegistryHasNone() {
        assertThat(FormatRegistry.EMPTY.format("json")).isNull();
        assertThat(FormatRegistry.EMPTY.names()).isEmpty();
    }

    @Test
    void aRegistryOfACollectionHasEachOfIt() {
        // As a Guice multibinding hands them over, in no order
        final FormatRegistry formats = FormatRegistry.of(List.of(XML, JSON));

        assertThat(formats.names()).containsExactly("json", "xml");
    }

    @Test
    void twoFormatsOfOneNameAndDifferentClassesAreRefused() {
        final RecordFormat other = new RecordFormat() {
            @Override
            public String name() {
                return "json";
            }

            @Override
            public StreamSource.Access access() {
                return StreamSource.Access.FORWARD;
            }

            @Override
            public boolean takesRoute() {
                return true;
            }

            @Override
            public RecordReader reader(final Route route,
                                       final Map<String, String> options,
                                       final List<String> fields,
                                       final boolean image) {
                throw new AssertionError("not made");
            }
        };

        assertThatThrownBy(() -> FormatRegistry.of(List.of(JSON, other)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Two formats are named 'json': " + FakeFormat.class.getName() + " and "
                            + other.getClass().getName());
    }

    @Test
    void aSecondFormatOfOneNameAndClassIsTheSameFormatAgainAndTheFirstIsKept() {
        // As two Guice modules that each bind a format make
        final FakeFormat again = new FakeFormat("json", (route, fields, image) -> null);

        final FormatRegistry formats = FormatRegistry.of(List.of(JSON, again));

        assertThat(formats.format("json")).isSameAs(JSON);
        assertThat(formats.names()).containsExactly("json");
    }

    @Test
    void whatABuilderBuiltIsNotChangedByWhatItRegistersAfter() {
        final FormatRegistry.Builder builder = FormatRegistry.builder().register(JSON);
        final FormatRegistry formats = builder.build();

        builder.register(XML);

        assertThat(formats.format("xml")).isNull();
    }
}
