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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
            public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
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

    /// A format's items are, unless it says otherwise, called items, and read by its reader of one
    /// pick at the root, each built whole and with no image (design 51 M16).
    @Test
    void aFormatsItemsAreItsReaderOfTheRootBuiltWhole() {
        final List<List<Pick>> told = new ArrayList<>();
        final RecordReader made = stream -> Records.unreadable("unread");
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
            public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
                told.add(picks);
                return made;
            }
        };

        assertThat(plain.item()).isEqualTo("item");
        assertThat(plain.items(Map.of())).isSameAs(made);
        assertThat(told).singleElement().isEqualTo(List.of(Pick.items(Route.ROOT)));
        assertThat(told.getFirst().getFirst()).satisfies(pick -> {
            assertThat(pick.item()).isTrue();
            assertThat(pick.image()).isFalse();
            assertThat(RecordFields.of(pick).item()).isTrue();
            assertThat(RecordFields.of(pick).isEmpty()).isTrue();
        });
    }

    /// An item is built whole, so a pick of items names no fields; a pick of a mode's paths is no
    /// item.
    @Test
    void anItemsPickHasNoFields() {
        assertThatThrownBy(() -> new Pick(Route.ROOT, Projection.whole(List.of("a")), false, false, true, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("An item is built whole, and has no fields: [a]");
        assertThat(new Pick(Route.ROOT, Projection.whole(List.of("a")), false).item()).isFalse();
        assertThat(RecordFields.of(new Pick(Route.ROOT, Projection.whole(List.of("a")), false)).item()).isFalse();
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
            public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
                throw new AssertionError("not made");
            }
        };
    }
}
