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

import stroom.shapeshifter.engine.value.TypedValue;

import org.apache.parquet.example.data.Group;
import org.apache.parquet.io.ParquetDecodingException;
import org.apache.parquet.schema.MessageType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A row's nested values as the engine's (design 42 §9d step 2c): structs, lists in each form the
/// format's rules read, maps, and repeated fields.
class TestRows {

    private static TypedValue integer(final long value) {
        return new TypedValue.Integer(value);
    }

    private static TypedValue.List list(final TypedValue... values) {
        final TypedValue.List list = new TypedValue.List();
        for (final TypedValue value : values) {
            list.append(value);
        }
        return list;
    }

    // The one field of the one row of a file
    private static TypedValue only(final byte[] file, final String field) {
        final List<List<TypedValue>> records = ParquetFiles.records(file, "", field);
        assertThat(records).hasSize(1);
        return records.get(0).get(1);
    }

    @Test
    void aListsNullElementIsHeldAsNull() {
        final MessageType schema = ParquetFiles.schema("""
                message m {
                  optional group xs (LIST) { repeated group list { optional int32 element; } }
                }""");
        final byte[] file = ParquetFiles.write(schema, row -> {
            final Group xs = row.addGroup("xs");
            xs.addGroup("list").append("element", 1);
            xs.addGroup("list");
            xs.addGroup("list").append("element", 3);
        });

        assertThat(only(file, "xs")).isEqualTo(list(integer(1), null, integer(3)));
    }

    @Test
    void anEmptyListIsEmptyAndANullOneAbsent() {
        final MessageType schema = ParquetFiles.schema("""
                message m {
                  optional group xs (LIST) { repeated group list { optional int32 element; } }
                }""");
        final byte[] file = ParquetFiles.write(schema, row -> row.addGroup("xs"), row -> { });

        assertThat(ParquetFiles.records(file, "", "xs")).extracting(groups -> groups.get(1))
                .containsExactly(list(), null);
    }

    @Test
    void theOlderListFormsAreRead() {
        // A repeated primitive is its elements; a repeated group of several fields, or one named
        // `array`, is each element's struct
        final MessageType schema = ParquetFiles.schema("""
                message m {
                  optional group a (LIST) { repeated int32 element; }
                  optional group b (LIST) { repeated group pair { required int32 x; required int32 y; } }
                  optional group c (LIST) { repeated group array { required int32 x; } }
                  optional group d (LIST) { repeated group d_tuple { required int32 x; } }
                }""");
        final byte[] file = ParquetFiles.write(schema, row -> {
            final Group a = row.addGroup("a");
            a.append("element", 1).append("element", 2);
            row.addGroup("b").addGroup("pair").append("x", 1).append("y", 2);
            row.addGroup("c").addGroup("array").append("x", 3);
            row.addGroup("d").addGroup("d_tuple").append("x", 4);
        });

        final List<TypedValue> row = ParquetFiles.records(file, "", "a", "b", "c", "d").get(0);
        assertThat(row.get(1)).isEqualTo(list(integer(1), integer(2)));
        final TypedValue.Map pair = new TypedValue.Map();
        pair.put(TypedValue.of("x"), integer(1));
        pair.put(TypedValue.of("y"), integer(2));
        assertThat(row.get(2)).isEqualTo(list(pair));
        final TypedValue.Map three = new TypedValue.Map();
        three.put(TypedValue.of("x"), integer(3));
        assertThat(row.get(3)).isEqualTo(list(three));
        final TypedValue.Map four = new TypedValue.Map();
        four.put(TypedValue.of("x"), integer(4));
        assertThat(row.get(4)).isEqualTo(list(four));
    }

    @Test
    void aRepeatedFieldWithoutAListsAnnotationIsAListEvenEmpty() {
        final MessageType schema = ParquetFiles.schema("message m { repeated binary tag (STRING); }");
        final byte[] file = ParquetFiles.write(schema, row -> row.append("tag", "a").append("tag", "b"), row -> { });

        assertThat(ParquetFiles.records(file, "", "tag")).extracting(groups -> groups.get(1))
                .containsExactly(list(TypedValue.of("a"), TypedValue.of("b")), list());
    }

    @Test
    void aMapIsAMapItsNullValuesHeld() {
        final MessageType schema = ParquetFiles.schema("""
                message m {
                  optional group counts (MAP) {
                    repeated group key_value { required binary key (STRING); optional int64 value; }
                  }
                }""");
        final byte[] file = ParquetFiles.write(schema, row -> {
            final Group counts = row.addGroup("counts");
            counts.addGroup("key_value").append("key", "a").append("value", 1L);
            counts.addGroup("key_value").append("key", "b");
        });

        final TypedValue.Map counts = new TypedValue.Map();
        counts.put(TypedValue.of("a"), integer(1));
        counts.put(TypedValue.of("b"), null);
        assertThat(only(file, "counts")).isEqualTo(counts);
    }

    @Test
    void aMapWhoseKeysAreNoScalarsIsRefused() {
        final MessageType schema = ParquetFiles.schema("""
                message m {
                  optional group odd (MAP) {
                    repeated group key_value { required group key { required int32 a; } optional int32 value; }
                  }
                }""");

        assertThatThrownBy(() -> new Rows(schema))
                .isInstanceOf(ParquetDecodingException.class)
                .hasMessage("the map 'odd' has keys that are not primitive, and a map's keys are scalars");
    }
}
