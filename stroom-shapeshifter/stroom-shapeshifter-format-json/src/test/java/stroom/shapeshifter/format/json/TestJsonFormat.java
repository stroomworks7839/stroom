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

package stroom.shapeshifter.format.json;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/// JSON as a format (design 50 §5): what it says of itself, and its reader opened on a stream,
/// whole, a slice of one, or one not over memory.
class TestJsonFormat {

    private static final String USERS = "{\"u\": [{\"name\": \"ann\", \"x\": 1}]}";

    @Test
    void itIsNamedJsonReadsInOrderAndTakesARoute() {
        final JsonFormat json = new JsonFormat();

        assertThat(json.name()).isEqualTo("json");
        assertThat(json.access()).isEqualTo(StreamSource.Access.FORWARD);
        assertThat(json.takesRoute()).isTrue();
        assertThat(json.options()).isEmpty();
        assertThat(json.check(Route.parse("u[*]"), Map.of())).isNull();
        assertThat(json.check(Route.ROOT, Map.of("indent", "2"))).isEqualTo("The json format takes no option 'indent'");
        assertThat(FormatRegistry.builder().register(json).build().format("json")).isSameAs(json);
    }

    @Test
    void itsReaderReadsAStreamItsRouteAndFieldsSay() {
        final byte[] data = USERS.getBytes(StandardCharsets.UTF_8);
        final TypedValue[] groups = new TypedValue[2];

        try (Records records = reader().open(TypedValue.Stream.of(data, 0, data.length))) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            // Group 0 is the record, which this pick does not read; its compact form is its image
            assertThat(groups).containsExactly(null, TypedValue.of("ann"));
            assertThat(records.image()).isEqualTo(TypedValue.of("{\"name\":\"ann\",\"x\":1}"));
            assertThat(records.next(groups)).isEqualTo(Records.END);
        }
    }

    @Test
    void aSliceOfAStreamIsReadAloneItsRecordsPlacedFromItsStart() {
        final byte[] data = ("[1]" + USERS + "[2]").getBytes(StandardCharsets.UTF_8);
        final TypedValue.Stream slice = TypedValue.Stream.of(data, 0, data.length).slice(3, USERS.length());
        final TypedValue[] groups = new TypedValue[2];

        try (Records records = reader().open(slice)) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(groups[1]).isEqualTo(TypedValue.of("ann"));
            assertThat(records.start()).isEqualTo(USERS.indexOf("{\"name"));
            assertThat(records.end()).isEqualTo(USERS.indexOf('}') + 1);
            // The bytes either side of the slice are no part of it
            assertThat(records.next(groups)).isEqualTo(Records.END);
        }
    }

    /// A stream read once, in order, is read as it comes, its records taken as they are found
    /// (design 23), not read whole into memory first.
    @Test
    void aStreamReadOnceInOrderIsReadAsItComes() {
        final TypedValue.Stream stream = TypedValue.Stream.over(StreamSource.forward(
                new ByteArrayInputStream(USERS.getBytes(StandardCharsets.UTF_8))));
        final TypedValue[] groups = new TypedValue[2];

        try (Records records = reader().open(stream)) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(groups[1]).isEqualTo(TypedValue.of("ann"));
            assertThat(records.next(groups)).isEqualTo(Records.END);
        }
    }

    private static RecordReader reader() {
        return new JsonFormat().reader(Route.parse("u[*]"), Map.of(), Projection.whole(List.of("name")), true);
    }
}
