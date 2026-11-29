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

package stroom.shapeshifter.formats.parquet;

import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.match.FormatRegistry;
import stroom.shapeshifter.engine.match.RecordReader;
import stroom.shapeshifter.engine.match.Records;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// Parquet's registration: a parquet match finds its reader, configured from the match and the
/// compile, and a json match is not its.
class TestParquetFormat {

    private static final Path CITIES = Path.of(System.getProperty("stroom.shapeshifter.fixtures"),
            "projects", "parquet_cities", "input.bin");

    @Test
    void aParquetMatchFindsTheReaderItsRouteAndFieldsConfigure() throws IOException {
        final FormatRegistry formats = ParquetFormat.register(FormatRegistry.builder()).build();
        final MatchExpression.Native.Parquet match = new MatchExpression.Native.Parquet(Route.ROOT, List.of());

        // Group 0 asked for, and still never made: no bytes are a row's own
        final RecordReader reader = formats.reader(match, List.of("city"), true);
        final byte[] data = Files.readAllBytes(CITIES);
        final TypedValue[] groups = new TypedValue[2];

        assertThat(reader).isInstanceOf(ParquetReader.class);
        assertThat(formats.reader(new MatchExpression.Native.Json(Route.ROOT, List.of()), List.of(), false)).isNull();
        try (Records records = reader.open(data, 0, data.length)) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(groups).containsExactly(null, TypedValue.of("London"));
        }
    }
}
