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

import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.TypedValue;

import org.apache.parquet.example.data.Group;
import org.apache.parquet.example.data.simple.NanoTime;
import org.apache.parquet.io.api.Binary;
import org.apache.parquet.schema.LogicalTypeAnnotation;
import org.apache.parquet.schema.LogicalTypeAnnotation.TimeUnit;
import org.apache.parquet.schema.MessageType;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/// Each Parquet primitive as the engine's kinds hold it (design 42 §9d, ruling PQ2): exactly, or
/// as its text, never rounded.
class TestParquetValues {

    private static TypedValue integer(final long value) {
        return new TypedValue.Integer(value);
    }

    @Test
    void anIntegerIsAnIntegerAndAnUnsignedOnePastALongItsText() {
        assertThat(ParquetValues.int32(-5, null)).isEqualTo(integer(-5));
        assertThat(ParquetValues.int32(-1, LogicalTypeAnnotation.intType(32, false)))
                .isEqualTo(integer(4_294_967_295L));
        assertThat(ParquetValues.int32(-1, LogicalTypeAnnotation.intType(8, true))).isEqualTo(integer(-1));
        assertThat(ParquetValues.int64(Long.MIN_VALUE, null)).isEqualTo(integer(Long.MIN_VALUE));
        assertThat(ParquetValues.int64(-1, LogicalTypeAnnotation.intType(64, false)))
                .isEqualTo(TypedValue.of("18446744073709551615"));
        assertThat(ParquetValues.int64(7, LogicalTypeAnnotation.intType(64, false))).isEqualTo(integer(7));
    }

    @Test
    void aDecimalIsItsExactText() {
        assertThat(ParquetValues.int32(12345, LogicalTypeAnnotation.decimalType(2, 9)))
                .isEqualTo(TypedValue.of("123.45"));
        assertThat(ParquetValues.int32(-5, LogicalTypeAnnotation.decimalType(3, 9))).isEqualTo(TypedValue.of("-0.005"));
        assertThat(ParquetValues.int64(100, LogicalTypeAnnotation.decimalType(0, 18))).isEqualTo(TypedValue.of("100"));
        final BigInteger big = new BigInteger("123456789012345678901234567890");
        assertThat(ParquetValues.binary(big.toByteArray(), LogicalTypeAnnotation.decimalType(10, 38)))
                .isEqualTo(TypedValue.of("12345678901234567890.1234567890"));
        assertThat(ParquetValues.binary(new byte[]{(byte) 0xFF, (byte) 0x9C}, LogicalTypeAnnotation.decimalType(1, 4)))
                .as("big-endian two's complement").isEqualTo(TypedValue.of("-10.0"));
    }

    @Test
    void aDateIsIso() {
        assertThat(ParquetValues.int32(20_786, LogicalTypeAnnotation.dateType()))
                .isEqualTo(TypedValue.of("2026-11-29"));
        assertThat(ParquetValues.int32(-1, LogicalTypeAnnotation.dateType())).isEqualTo(TypedValue.of("1969-12-31"));
    }

    @Test
    void aTimestampIsIsoAtItsUnitsPrecisionAndUtcOnlyWhereItIsUtcs() {
        final long at = 1_795_947_330_000L; // 2026-11-29T10:15:30Z
        assertThat(ParquetValues.int64(at + 7, LogicalTypeAnnotation.timestampType(true, TimeUnit.MILLIS)))
                .isEqualTo(TypedValue.of("2026-11-29T10:15:30.007Z"));
        assertThat(ParquetValues.int64(at * 1000 + 7, LogicalTypeAnnotation.timestampType(true, TimeUnit.MICROS)))
                .isEqualTo(TypedValue.of("2026-11-29T10:15:30.000007Z"));
        assertThat(ParquetValues.int64(at * 1_000_000 + 7, LogicalTypeAnnotation.timestampType(false, TimeUnit.NANOS)))
                .as("a local time, which no zone is known for")
                .isEqualTo(TypedValue.of("2026-11-29T10:15:30.000000007"));
        assertThat(ParquetValues.int64(-1, LogicalTypeAnnotation.timestampType(true, TimeUnit.MILLIS)))
                .as("before the epoch").isEqualTo(TypedValue.of("1969-12-31T23:59:59.999Z"));
    }

    @Test
    void anInt96IsATimestampInUtcToTheNanosecond() {
        // 2026-11-29 is Julian day 2461374; 10:15:30.000000007 into it
        final long nanos = (10 * 3600 + 15 * 60 + 30) * 1_000_000_000L + 7;
        final byte[] bytes = new NanoTime(2_461_374, nanos).toBinary().getBytes();

        assertThat(ParquetValues.int96(bytes)).isEqualTo("2026-11-29T10:15:30.000000007Z");
    }

    @Test
    void aTimeIsIsoAtItsUnitsPrecision() {
        assertThat(ParquetValues.int32(36_930_123, LogicalTypeAnnotation.timeType(false, TimeUnit.MILLIS)))
                .isEqualTo(TypedValue.of("10:15:30.123"));
        assertThat(ParquetValues.int64(36_930_000_001L, LogicalTypeAnnotation.timeType(true, TimeUnit.MICROS)))
                .isEqualTo(TypedValue.of("10:15:30.000001Z"));
    }

    @Test
    void aTimeTooLargeForNanosecondsIsItsInteger() {
        // A thousand times it is 2^64 and 384: wrapped, it would be 384ns past midnight
        assertThat(ParquetValues.int64(18_446_744_073_709_552L, LogicalTypeAnnotation.timeType(true, TimeUnit.MICROS)))
                .isEqualTo(integer(18_446_744_073_709_552L));
    }

    @Test
    void textIsItsUtf8AndOtherBytesAreRaw() {
        final byte[] text = "é\n".getBytes(StandardCharsets.UTF_8);
        assertThat(ParquetValues.binary(text, LogicalTypeAnnotation.stringType())).isEqualTo(TypedValue.of("é\n"));
        assertThat(ParquetValues.binary(text, LogicalTypeAnnotation.enumType())).isEqualTo(TypedValue.of("é\n"));
        assertThat(ParquetValues.binary(text, LogicalTypeAnnotation.jsonType())).isEqualTo(TypedValue.of("é\n"));
        assertThat(ParquetValues.binary(new byte[]{0, (byte) 0xFF}, null))
                .isEqualTo(TypedValue.of(new byte[]{0, (byte) 0xFF}, Encoding.RAW));
        assertThat(ParquetValues.binary(new byte[]{1}, LogicalTypeAnnotation.bsonType()))
                .isEqualTo(TypedValue.of(new byte[]{1}, Encoding.RAW));
    }

    @Test
    void aFloatIsTheDoubleItsShortestTextReadsAs() {
        assertThat(ParquetValues.float32(0.1f)).isEqualTo(new TypedValue.Double(0.1));
        // 0.1 in half precision is 0x2E66, nearest 0.0999755859375, whose shortest text is 0.1
        assertThat(ParquetValues.binary(new byte[]{0x66, 0x2E}, LogicalTypeAnnotation.float16Type()))
                .isEqualTo(new TypedValue.Double(0.1));
        assertThat(ParquetValues.float32(Float.NaN)).isEqualTo(new TypedValue.Double(Double.NaN));
        // Every half reads back as itself from the double it is given as
        for (int bits = 0; bits < 0x10000; bits++) {
            final short half = (short) bits;
            final TypedValue value = ParquetValues.float16(half);
            final double read = ((TypedValue.Double) value).value();
            if (!Double.isNaN(read)) {
                assertThat(Float.floatToFloat16((float) read)).as("half %04x", bits).isEqualTo(half);
            }
        }
    }

    @Test
    void textThatIsNotUtf8IsItsBytesNeverText() {
        final byte[] broken = {(byte) 0xC3, 0x28};
        assertThat(ParquetValues.binary(broken, LogicalTypeAnnotation.stringType()))
                .isEqualTo(TypedValue.of(broken, Encoding.RAW));
        // A surrogate encoded as if a character, which UTF-8 does not allow
        final byte[] surrogate = {(byte) 0xED, (byte) 0xA0, (byte) 0x80};
        assertThat(ParquetValues.binary(surrogate, LogicalTypeAnnotation.jsonType()))
                .isEqualTo(TypedValue.of(surrogate, Encoding.RAW));
    }

    @Test
    void aValueItsAnnotationCannotSpellIsWhatTheFileHoldsAndTheReadingGoesOn() {
        assertThat(ParquetValues.int32(-1, LogicalTypeAnnotation.timeType(false, TimeUnit.MILLIS)))
                .isEqualTo(integer(-1));
        assertThat(ParquetValues.binary(new byte[0], LogicalTypeAnnotation.decimalType(2, 9)))
                .isEqualTo(TypedValue.of(new byte[0], Encoding.RAW));
        assertThat(ParquetValues.int96(new byte[3])).isNull();

        final MessageType times = ParquetFiles.schema("message t { required int32 at (TIME(MILLIS, false)); }");
        final byte[] file = ParquetFiles.write(times, row -> row.append("at", 1), row -> row.append("at", -1),
                row -> row.append("at", 2));
        assertThat(ParquetFiles.records(file, "", "at")).extracting(groups -> groups.get(1))
                .containsExactly(TypedValue.of("00:00:00.001"), integer(-1), TypedValue.of("00:00:00.002"));
    }

    @Test
    void aUuidIsItsCanonicalTextAndAHalfFloatADouble() {
        final UUID uuid = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        final byte[] bytes = ByteBuffer.allocate(16).putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits()).array();
        assertThat(ParquetValues.binary(bytes, LogicalTypeAnnotation.uuidType()))
                .isEqualTo(TypedValue.of("123e4567-e89b-12d3-a456-426614174000"));
        // 1.5 in half precision is 0x3E00, written little-endian
        assertThat(ParquetValues.binary(new byte[]{0x00, 0x3E}, LogicalTypeAnnotation.float16Type()))
                .isEqualTo(new TypedValue.Double(1.5));
    }

    @Test
    void eachKindReadFromAFileIsSpeltAsItsAnnotationSays() {
        final MessageType kinds = ParquetFiles.schema("""
                message kinds {
                  required boolean flag;
                  required float ratio;
                  required double big;
                  required int32 price (DECIMAL(9, 2));
                  required int32 day (DATE);
                  required int64 at (TIMESTAMP(MICROS, true));
                  required int96 legacy;
                  required fixed_len_byte_array(16) id (UUID);
                  required binary blob;
                }""");
        final UUID uuid = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        final byte[] file = ParquetFiles.write(kinds, row -> {
            final Group g = row.append("flag", true).append("ratio", 0.5f).append("big", 1e300)
                    .append("price", 12345).append("day", 20_786).append("at", 1_795_947_330_000_000L);
            g.add("legacy", new NanoTime(2_461_374, 0));
            g.add("id", Binary.fromConstantByteArray(ByteBuffer.allocate(16)
                    .putLong(uuid.getMostSignificantBits()).putLong(uuid.getLeastSignificantBits()).array()));
            g.add("blob", Binary.fromConstantByteArray(new byte[]{9}));
        });

        assertThat(ParquetFiles.records(file, "", "flag", "ratio", "big", "price", "day", "at", "legacy", "id", "blob"))
                .containsExactly(Arrays.asList(null, new TypedValue.Bool(true), new TypedValue.Double(0.5),
                        new TypedValue.Double(1e300), TypedValue.of("123.45"), TypedValue.of("2026-11-29"),
                        TypedValue.of("2026-11-29T10:15:30.000000Z"),
                        TypedValue.of("2026-11-29T00:00:00.000000000Z"), TypedValue.of(uuid.toString()),
                        TypedValue.of(new byte[]{9}, Encoding.RAW)));
    }
}
