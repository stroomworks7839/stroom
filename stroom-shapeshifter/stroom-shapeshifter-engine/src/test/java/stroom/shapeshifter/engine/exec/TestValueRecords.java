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

import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// What a mode of records reads from the value it is handed (design 42 §3).
class TestValueRecords {

    private static final TypedValue[] KEYS = {null, TypedValue.of("sku"), TypedValue.of("qty")};

    private static TypedValue.Map item(final String sku) {
        final TypedValue.Map item = new TypedValue.Map();
        item.put(TypedValue.of("sku"), TypedValue.of(sku));
        return item;
    }

    @Test
    void aListsElementsAreItsRecordsTheirMembersTheGroups() {
        final TypedValue.List list = new TypedValue.List();
        list.append(item("a1"));
        list.append(item("b2"));
        final Records records = new ValueRecords(list, KEYS);
        final TypedValue[] groups = new TypedValue[3];

        assertThat(records.next(groups)).isEqualTo(Records.RECORD);
        assertThat(groups).containsExactly(list.get(0), TypedValue.of("a1"), null);
        assertThat(records.next(groups)).isEqualTo(Records.RECORD);
        assertThat(groups[1]).isEqualTo(TypedValue.of("b2"));
        assertThat(records.next(groups)).isEqualTo(Records.END);
        assertThat(records.start()).isEqualTo(Records.NOWHERE);
    }

    @Test
    void anyOtherValueIsOneRecord() {
        final Records records = new ValueRecords(item("c3"), KEYS);
        final TypedValue[] groups = new TypedValue[3];

        assertThat(records.next(groups)).isEqualTo(Records.RECORD);
        assertThat(groups[1]).isEqualTo(TypedValue.of("c3"));
        assertThat(records.next(groups)).isEqualTo(Records.END);
    }

    @Test
    void whatIsNotAMapCannotBeReadAndTheReadingGoesOn() {
        final TypedValue.List list = new TypedValue.List();
        list.append(TypedValue.of("loose"));
        list.append(null);
        list.append(new TypedValue.List());
        list.append(item("d4"));
        final Records records = new ValueRecords(list, KEYS);
        final TypedValue[] groups = new TypedValue[3];

        assertThat(records.next(groups)).isEqualTo(Records.UNREADABLE);
        assertThat(records.problem()).isEqualTo("value 1 is a scalar, not a map");
        assertThat(records.next(groups)).isEqualTo(Records.UNREADABLE);
        assertThat(records.problem()).isEqualTo("value 2 is absent, not a map");
        assertThat(records.next(groups)).isEqualTo(Records.UNREADABLE);
        assertThat(records.problem()).isEqualTo("value 3 is a list, not a map");
        assertThat(records.next(groups)).isEqualTo(Records.RECORD);
        assertThat(records.problem()).isNull();
        assertThat(records.next(groups)).isEqualTo(Records.END);
    }

    @Test
    void anEmptyListHasNoRecords() {
        assertThat(new ValueRecords(new TypedValue.List(), KEYS).next(new TypedValue[3])).isEqualTo(Records.END);
    }

    @Test
    void aListChangedWhileItIsReadIsReadAsItWas() {
        // A record's body may append to the list it was handed, or remove from it: the reading is
        // of the elements there were, so it neither runs on nor skips.
        final TypedValue.List list = new TypedValue.List();
        list.append(item("a1"));
        list.append(item("b2"));
        final Records records = new ValueRecords(list, KEYS);
        final TypedValue[] groups = new TypedValue[3];

        assertThat(records.next(groups)).isEqualTo(Records.RECORD);
        list.append(item("z9"));
        list.remove(0);
        assertThat(records.next(groups)).isEqualTo(Records.RECORD);
        assertThat(groups[1]).isEqualTo(TypedValue.of("b2"));
        assertThat(records.next(groups)).isEqualTo(Records.END);
    }
}
