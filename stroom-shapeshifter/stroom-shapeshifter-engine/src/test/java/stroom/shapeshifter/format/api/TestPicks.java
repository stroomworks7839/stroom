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

package stroom.shapeshifter.format.api;

import stroom.shapeshifter.config.Route;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/// A dispatch's picks, unpacked once by pick, as each reader reads them.
class TestPicks {

    private static final Route HEAD = Route.parse("head");
    private static final Route ITEMS = Route.parse("items[*]");

    @Test
    void eachPickIsUnpackedInItsOrder() {
        final Picks picks = new Picks(List.of(
                new Pick(HEAD, Projection.whole(List.of("a", "b")), false, true, false, false),
                new Pick(ITEMS, Projection.record(List.of(), Map.of()), false, false, false, true, true)));

        assertThat(picks.size()).isEqualTo(2);
        assertThat(picks.routes()).containsExactly(HEAD, ITEMS);
        assertThat(picks.images()).containsExactly(true, false);
        assertThat(picks.copies()).containsExactly(false, true);
        assertThat(picks.orders()).containsExactly(false, true);
        assertThat(picks.anyImage()).isTrue();
        assertThat(picks.anyCopy()).isTrue();
        assertThat(picks.fields()[0].group("b")).isEqualTo(2);
    }

    /// An item is built whole, as `RecordFields.of` builds it for any reader.
    @Test
    void anItemsFieldsAreWhatRecordFieldsMakesOfIt() {
        final Pick item = Pick.items(ITEMS);

        final Picks picks = new Picks(List.of(item));

        assertThat(picks.fields()[0]).usingRecursiveComparison().isEqualTo(RecordFields.of(item));
        assertThat(picks.anyImage()).isFalse();
        assertThat(picks.anyCopy()).isFalse();
    }

    @Test
    void noPicksAreNone() {
        final Picks picks = new Picks(List.of());

        assertThat(picks.size()).isZero();
        assertThat(picks.routes()).isEmpty();
        assertThat(picks.anyImage()).isFalse();
    }
}
