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

import org.apache.parquet.example.data.Group;
import org.apache.parquet.example.data.simple.NanoTime;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.api.Binary;
import org.apache.parquet.schema.MessageType;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/// The Parquet fixtures' inputs (design 42 §9d step 2e), each made here rather than by hand, so
/// that what each holds can be read beside the golden it should produce.
///
/// A committed input is the fixture and is never rewritten by a build: each test checks that it
/// reads as what its generator writes, row for row, which holds whichever version of
/// parquet-java wrote it. Run with Gradle's `-PregenerateFixtures` to write them again,
/// which a change to a generator needs, and check the goldens by hand after.
class TestParquetFixtureInputs {

    private static final Path PROJECTS = Path.of(System.getProperty("stroom.shapeshifter.fixtures"), "projects");

    // The ruled codecs a real writer most often uses: Snappy is parquet-java's and pyarrow's default
    private static final MessageType ORDERS = ParquetFiles.schema("""
            message order {
              required int64 id;
              required group customer {
                required binary name (STRING);
                optional binary email (STRING);
              }
              optional group items (LIST) {
                repeated group list {
                  required group element {
                    required binary sku (STRING);
                    required int32 qty;
                  }
                }
              }
            }""");

    private static final MessageType READINGS = ParquetFiles.schema("""
            message reading {
              required int32 day (DATE);
              required int64 at (TIMESTAMP(MILLIS, true));
              required int64 local_at (TIMESTAMP(MICROS, false));
              required int64 precise_at (TIMESTAMP(NANOS, true));
              required int32 time (TIME(MILLIS, true));
              required int32 price (DECIMAL(9, 2));
              required fixed_len_byte_array(16) total (DECIMAL(38, 10));
              required fixed_len_byte_array(16) id (UUID);
              required int64 count (INTEGER(64, false));
              required int32 level (INTEGER(8, true));
              required float ratio;
              required fixed_len_byte_array(2) half (FLOAT16);
              required double reading;
              required boolean ok;
              required int96 legacy;
              required binary tag (ENUM);
            }""");

    /// `parquet_nested`: a struct column and a list of structs, one row with neither an email nor
    /// a list, one with an empty list, and a name that is not ASCII. Snappy-compressed.
    ///
    /// @throws IOException when the committed input cannot be read or written
    @Test
    void theNestedFixturesInputIsWhatItsGeneratorWrites() throws IOException {
        check("parquet_nested", ParquetFiles.write(ORDERS, CompressionCodecName.SNAPPY, 1 << 20,
                row -> {
                    row.append("id", 1001L);
                    row.addGroup("customer").append("name", "Ann").append("email", "ann@example.com");
                    final Group items = row.addGroup("items");
                    items.addGroup("list").addGroup("element").append("sku", "A-1").append("qty", 2);
                    items.addGroup("list").addGroup("element").append("sku", "B-7").append("qty", 1);
                },
                row -> {
                    row.append("id", 1002L);
                    row.addGroup("customer").append("name", "Bob");
                    row.addGroup("items");
                },
                row -> {
                    row.append("id", 1003L);
                    row.addGroup("customer").append("name", "Chloé").append("email", "chloe@example.com");
                }), "id", "customer", "items");
    }

    /// `parquet_logical_types`: each annotation PQ2 spells, a row of ordinary values and a row of
    /// edges, an unsigned count past a `long`'s range and an instant before 1970 among them.
    /// Zstd-compressed.
    ///
    /// @throws IOException when the committed input cannot be read or written
    @Test
    void theLogicalTypesFixturesInputIsWhatItsGeneratorWrites() throws IOException {
        check("parquet_logical_types", ParquetFiles.write(READINGS, CompressionCodecName.ZSTD, 1 << 20,
                row -> reading(row, LocalDate.of(2026, 11, 29), Instant.parse("2026-11-29T10:15:30.123456789Z"),
                        LocalTime.of(10, 15, 30, 123_000_000), 12_345,
                        new BigDecimal("12345678901234567890.0123456789"),
                        UUID.fromString("123e4567-e89b-12d3-a456-426614174000"), 42L, -5, 0.1f, (short) 0x2E66,
                        2.5e-7, true, "AMBER"),
                row -> reading(row, LocalDate.of(1969, 12, 31), Instant.parse("1969-12-31T23:59:59.999Z"),
                        LocalTime.MIDNIGHT, -5, new BigDecimal("-0.0000000001"),
                        UUID.fromString("00000000-0000-0000-0000-000000000000"), -1L, 127, 1.5f, (short) 0x3C00,
                        -0.0, false, "RED")),
                "day", "at", "local_at", "precise_at", "time", "price", "total", "id", "count", "level", "ratio",
                "half", "reading", "ok", "legacy", "tag");
    }

    private static void reading(final Group row, final LocalDate day, final Instant at, final LocalTime time,
                                final int price, final BigDecimal total, final UUID id, final long count,
                                final int level, final float ratio, final short half, final double reading,
                                final boolean ok, final String tag) {
        final Instant millis = at.truncatedTo(ChronoUnit.MILLIS);
        final LocalDateTime local = LocalDateTime.ofInstant(at, ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        row.append("day", (int) day.toEpochDay())
                .append("at", millis.toEpochMilli())
                .append("local_at", ChronoUnit.MICROS.between(LocalDateTime.of(1970, 1, 1, 0, 0), local))
                .append("precise_at", ChronoUnit.NANOS.between(Instant.EPOCH, at))
                .append("time", (int) (time.toNanoOfDay() / 1_000_000))
                .append("price", price);
        row.add("total", Binary.fromConstantByteArray(twosComplement(total.unscaledValue().toByteArray(), 16)));
        row.add("id", Binary.fromConstantByteArray(ByteBuffer.allocate(16)
                .putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array()));
        row.append("count", count).append("level", level).append("ratio", ratio);
        // A half is stored little-endian, as the format's specification says
        row.add("half", Binary.fromConstantByteArray(
                ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(half).array()));
        row.append("reading", reading).append("ok", ok);
        // An INT96 is the nanoseconds of its day and then its Julian day, the epoch's being 2440588
        final LocalDateTime utc = LocalDateTime.ofInstant(at, ZoneOffset.UTC);
        row.add("legacy", new NanoTime((int) (utc.toLocalDate().toEpochDay() + 2_440_588),
                utc.toLocalTime().toNanoOfDay()));
        row.add("tag", Binary.fromString(tag));
    }

    // A big-endian two's complement value widened to a fixed length, its sign extended
    private static byte[] twosComplement(final byte[] value, final int length) {
        final byte[] fixed = new byte[length];
        final byte fill = value[0] < 0 ? (byte) 0xFF : 0;
        for (int i = 0; i < length - value.length; i++) {
            fixed[i] = fill;
        }
        System.arraycopy(value, 0, fixed, length - value.length, value.length);
        return fixed;
    }

    // The committed input reads as the generated one does; written first when asked to be
    private static void check(final String fixture, final byte[] generated, final String... fields)
            throws IOException {
        final Path input = PROJECTS.resolve(fixture).resolve("input.bin");
        if (Boolean.getBoolean("stroom.shapeshifter.regenerate")) {
            Files.createDirectories(input.getParent());
            Files.write(input, generated);
        }
        // A value's text is what it is: a string is no more than its bytes, compared as themselves
        assertThat(ParquetFiles.read(Files.readAllBytes(input), "", fields).toString())
                .as(fixture + "'s input, against what its generator writes")
                .isEqualTo(ParquetFiles.read(generated, "", fields).toString());
    }
}
