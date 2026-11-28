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

package stroom.shapeshifter.formats.json;

import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.match.FormatRegistry;
import stroom.shapeshifter.engine.match.RecordReader;
import stroom.shapeshifter.engine.match.Records;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// JSON's registration: a json match finds its reader, configured from the match and the compile.
class TestJsonFormat {

    @Test
    void aJsonMatchFindsTheReaderItsRouteAndFieldsConfigure() {
        final FormatRegistry formats = JsonFormat.register(FormatRegistry.builder()).build();
        final MatchExpression.Native.Json match = new MatchExpression.Native.Json(Route.parse("u[*]"), List.of());

        final RecordReader reader = formats.reader(match, List.of("name"), true);
        final byte[] data = "{\"u\": [{\"name\": \"ann\", \"x\": 1}]}".getBytes(StandardCharsets.UTF_8);
        final TypedValue[] groups = new TypedValue[2];

        assertThat(reader).isInstanceOf(JsonReader.class);
        assertThat(FormatRegistry.EMPTY.reader(match, List.of("name"), true)).isNull();
        try (Records records = reader.open(data, 0, data.length)) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(groups).containsExactly(TypedValue.of("{\"name\":\"ann\",\"x\":1}"), TypedValue.of("ann"));
            assertThat(records.next(groups)).isEqualTo(Records.END);
        }
    }
}
