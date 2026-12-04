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
import stroom.shapeshifter.engine.value.StreamSource;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/// What every format's check refuses unless it says otherwise: an option it does not take, and a
/// route where it takes none.
class TestRecordFormat {

    @Test
    void theOptionsAFormatTakesPassAndAnyOtherIsRefusedByName() {
        final RecordFormat csv = format("csv", true,
                List.of(new FormatOption("delimiter", FormatOption.Type.TEXT, "What separates fields")));

        assertThat(csv.check(Route.ROOT, Map.of())).isNull();
        assertThat(csv.check(Route.ROOT, Map.of("delimiter", ","))).isNull();
        assertThat(csv.check(Route.ROOT, Map.of("quote", "'"))).isEqualTo("The csv format takes no option 'quote'");
    }

    @Test
    void aFormatThatTakesNoOptionsSaysSoAndRefusesAny() {
        final RecordFormat plain = new RecordFormat() {
            @Override
            public String name() {
                return "plain";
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

        assertThat(plain.options()).isEmpty();
        assertThat(plain.check(Route.ROOT, Map.of("x", "1"))).isEqualTo("The plain format takes no option 'x'");
    }

    @Test
    void aRouteIsRefusedWhereTheFormatTakesNoneAndTheRootIsNoRoute() {
        final RecordFormat lines = format("lines", false, List.of());

        assertThat(lines.check(Route.ROOT, Map.of())).isNull();
        assertThat(lines.check(Route.parse("a[*]"), Map.of()))
                .isEqualTo("The lines format takes no route, and was given a[*]");
    }

    private static RecordFormat format(final String name, final boolean route, final List<FormatOption> options) {
        return new RecordFormat() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public StreamSource.Access access() {
                return StreamSource.Access.FORWARD;
            }

            @Override
            public boolean takesRoute() {
                return route;
            }

            @Override
            public List<FormatOption> options() {
                return options;
            }

            @Override
            public RecordReader reader(final Route route,
                                       final Map<String, String> options,
                                       final List<String> fields,
                                       final boolean image) {
                throw new AssertionError("not made");
            }
        };
    }
}
