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

package stroom.shapeshifter.format.parquet;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Parquet as a format (design 50 §5): what it says of itself, and its reader opened on a
/// stream, whole, a slice of one, or one read in order. One that seeks is [TestParquetStream]'s.
class TestParquetFormat {

    private static final Path CITIES = Path.of(System.getProperty("stroom.shapeshifter.fixtures"),
            "projects", "parquet_cities", "input.bin");

    @Test
    void itIsNamedParquetSeeksAndTakesARoute() {
        final ParquetFormat parquet = new ParquetFormat();

        assertThat(parquet.name()).isEqualTo("parquet");
        assertThat(parquet.access()).isEqualTo(StreamSource.Access.SEEKABLE);
        assertThat(parquet.takesRoute()).isTrue();
        assertThat(parquet.options()).isEmpty();
        assertThat(parquet.check(Route.ROOT, Map.of("schema", "x")))
                .isEqualTo("The parquet format takes no option 'schema'");
        assertThat(FormatRegistry.builder().register(parquet).build().format("parquet")).isSameAs(parquet);
    }

    @Test
    void aRouteStartsWithAColumnSinceNoRowIsAList() {
        // Ruling PQ1, moved from the parquet match in step 2d
        final ParquetFormat parquet = new ParquetFormat();

        assertThat(parquet.check(Route.parse("[*]"), Map.of()))
                .isEqualTo("A parquet route starts with a column's name, since a row is never a list: [*]");
        assertThat(parquet.check(Route.parse("[0].a"), Map.of()))
                .startsWith("A parquet route starts with a column's name");
        assertThat(parquet.check(Route.parse("orders[*]"), Map.of())).isNull();
        assertThat(parquet.check(Route.ROOT, Map.of())).isNull();
        assertThat(parquet.check(Route.ROOT, Map.of("x", "1"))).isEqualTo("The parquet format takes no option 'x'");
    }

    /// parquet-java comes without what its POMs ask for, each jar it needs named in the build
    /// (design 42 §9d): commons-pool, which parquet-hadoop's POM would bring and nothing else
    /// here does, is not on the classpath.
    @Test
    void parquetJavaBringsNothingItsPomsWouldAdd() {
        assertThatThrownBy(() -> Class.forName("org.apache.commons.pool.ObjectPool"))
                .isInstanceOf(ClassNotFoundException.class);
    }

    @Test
    void itsReaderReadsAStreamNeverMakingAnImage() throws IOException {
        final byte[] data = Files.readAllBytes(CITIES);
        final TypedValue[] groups = new TypedValue[2];

        // An image asked for, and still never made: no bytes are a row's own
        try (Records records = reader().open(TypedValue.Stream.of(data, 0, data.length))) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(groups).containsExactly(null, TypedValue.of("London"));
            assertThat(records.image()).isNull();
            assertThat(records.start()).isEqualTo(Records.NOWHERE);
        }
    }

    @Test
    void aSliceOfAStreamIsAFileOfItsOwn() throws IOException {
        // A file read from its end finds its footer at the slice's end, not the array's
        final byte[] file = Files.readAllBytes(CITIES);
        final byte[] data = new byte[file.length + 8];
        Arrays.fill(data, (byte) 'x');
        System.arraycopy(file, 0, data, 4, file.length);
        final TypedValue.Stream slice = TypedValue.Stream.of(data, 0, data.length).slice(4, file.length);
        final TypedValue[] groups = new TypedValue[2];

        try (Records records = reader().open(slice)) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(groups[1]).isEqualTo(TypedValue.of("London"));
        }
    }

    @Test
    void aStreamReadInOrderIsReadWhole() throws IOException {
        final TypedValue.Stream stream = TypedValue.Stream.over(StreamSource.forward(
                new ByteArrayInputStream(Files.readAllBytes(CITIES))));
        final TypedValue[] groups = new TypedValue[2];

        try (Records records = reader().open(stream)) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(groups[1]).isEqualTo(TypedValue.of("London"));
        }
    }

    private static RecordReader reader() {
        return new ParquetFormat().reader(Route.ROOT, Map.of(), Projection.whole(List.of("city")), true);
    }
}
