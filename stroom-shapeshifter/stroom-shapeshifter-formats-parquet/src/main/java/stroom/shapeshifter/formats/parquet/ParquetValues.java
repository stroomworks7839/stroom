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

import org.apache.parquet.io.api.Binary;
import org.apache.parquet.io.api.PrimitiveConverter;
import org.apache.parquet.schema.LogicalTypeAnnotation;
import org.apache.parquet.schema.PrimitiveType;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import java.util.function.Consumer;

/// A Parquet primitive as the engine's kinds hold it (design 42 §9d, ruling PQ2): exactly, or as
/// its text where they cannot, never rounded, P4's rule carried over.
///
/// - **A boolean** a boolean; **an integer** an integer, one unsigned and past a `long`'s range
///   its text; **a double** a double, and **a float**, a half-precision one included, the double
///   its shortest text reads as, `0.1`, not the digits widening it would give.
/// - **A string**, an enum or JSON, its UTF-8 bytes as they are, where they are UTF-8; **any
///   other binary**, a fixed length one, BSON or an interval included, and text that is not
///   UTF-8, its bytes, raw (D38: never taken for text).
/// - **A decimal** its exact decimal text, `123.45`.
/// - **A date** ISO-8601, `2026-11-29`.
/// - **A timestamp** ISO-8601 at the precision its unit has, three, six or nine figures of the
///   second, ending `Z` where it is adjusted to UTC and with no zone where it is a local time,
///   which no zone is known for; **an INT96**, which the format's older writers used for a
///   timestamp in UTC, as one to the nanosecond.
/// - **A time** ISO-8601 at its unit's precision, `10:15:30.123`, ending `Z` where it is UTC's.
/// - **A UUID** its canonical text.
///
/// A value its annotation cannot spell, a time outside a day or too large to count in
/// nanoseconds, a decimal of no bytes or an INT96 not twelve, is what the file holds without it,
/// the integer or the bytes: one bad value is not the rest of the file lost.
final class ParquetValues {

    private static final DateTimeFormatter TO_SECOND = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter TIME_TO_SECOND = DateTimeFormatter.ofPattern("HH:mm:ss");

    // The Julian day an INT96's days count from, the Unix epoch's
    private static final long JULIAN_EPOCH_DAY = 2_440_588;
    private static final long NANOS_PER_SECOND = 1_000_000_000L;
    private static final long SECONDS_PER_DAY = 86_400;

    private ParquetValues() {
    }

    /// What builds a primitive's values.
    ///
    /// @param type the primitive, with its annotation
    /// @param into what each value built is handed to
    /// @return the converter
    static PrimitiveConverter converter(final PrimitiveType type, final Consumer<TypedValue> into) {
        final LogicalTypeAnnotation logical = type.getLogicalTypeAnnotation();
        return switch (type.getPrimitiveTypeName()) {
            case BOOLEAN -> new PrimitiveConverter() {
                @Override
                public void addBoolean(final boolean value) {
                    into.accept(new TypedValue.Bool(value));
                }
            };
            case INT32 -> new PrimitiveConverter() {
                @Override
                public void addInt(final int value) {
                    into.accept(int32(value, logical));
                }
            };
            case INT64 -> new PrimitiveConverter() {
                @Override
                public void addLong(final long value) {
                    into.accept(int64(value, logical));
                }
            };
            case INT96 -> new PrimitiveConverter() {
                @Override
                public void addBinary(final Binary value) {
                    final byte[] bytes = value.getBytes();
                    final String at = int96(bytes);
                    into.accept(at == null ? TypedValue.of(bytes, Encoding.RAW) : TypedValue.of(at));
                }
            };
            case FLOAT -> new PrimitiveConverter() {
                @Override
                public void addFloat(final float value) {
                    into.accept(float32(value));
                }
            };
            case DOUBLE -> new PrimitiveConverter() {
                @Override
                public void addDouble(final double value) {
                    into.accept(new TypedValue.Double(value));
                }
            };
            case BINARY, FIXED_LEN_BYTE_ARRAY -> new PrimitiveConverter() {
                @Override
                public void addBinary(final Binary value) {
                    into.accept(binary(value.getBytes(), logical));
                }
            };
        };
    }

    /// An INT32 as its annotation says.
    ///
    /// @param value   the value
    /// @param logical its annotation, or null
    /// @return the value
    static TypedValue int32(final int value, final LogicalTypeAnnotation logical) {
        try {
            return annotatedInt32(value, logical);
        } catch (final DateTimeException | ArithmeticException e) {
            // A date or time no calendar or clock holds: the integer the file holds
            return new TypedValue.Integer(value);
        }
    }

    private static TypedValue annotatedInt32(final int value, final LogicalTypeAnnotation logical) {
        if (logical instanceof final LogicalTypeAnnotation.DecimalLogicalTypeAnnotation decimal) {
            return TypedValue.of(BigDecimal.valueOf(value, decimal.getScale()).toPlainString());
        }
        if (logical instanceof LogicalTypeAnnotation.DateLogicalTypeAnnotation) {
            return TypedValue.of(LocalDate.ofEpochDay(value).toString());
        }
        if (logical instanceof final LogicalTypeAnnotation.TimeLogicalTypeAnnotation time) {
            return TypedValue.of(time(nanos(value, time.getUnit()), digits(time.getUnit()), time.isAdjustedToUTC()));
        }
        if (logical instanceof final LogicalTypeAnnotation.IntLogicalTypeAnnotation integer && !integer.isSigned()) {
            return new TypedValue.Integer(Integer.toUnsignedLong(value));
        }
        return new TypedValue.Integer(value);
    }

    /// An INT64 as its annotation says.
    ///
    /// @param value   the value
    /// @param logical its annotation, or null
    /// @return the value
    static TypedValue int64(final long value, final LogicalTypeAnnotation logical) {
        try {
            return annotatedInt64(value, logical);
        } catch (final DateTimeException | ArithmeticException e) {
            // A time no clock holds, or one too large to be nanoseconds: the integer the file holds
            return new TypedValue.Integer(value);
        }
    }

    private static TypedValue annotatedInt64(final long value, final LogicalTypeAnnotation logical) {
        if (logical instanceof final LogicalTypeAnnotation.DecimalLogicalTypeAnnotation decimal) {
            return TypedValue.of(BigDecimal.valueOf(value, decimal.getScale()).toPlainString());
        }
        if (logical instanceof final LogicalTypeAnnotation.TimestampLogicalTypeAnnotation timestamp) {
            final long perSecond = perSecond(timestamp.getUnit());
            return TypedValue.of(timestamp(Math.floorDiv(value, perSecond),
                    Math.floorMod(value, perSecond) * (NANOS_PER_SECOND / perSecond),
                    digits(timestamp.getUnit()), timestamp.isAdjustedToUTC()));
        }
        if (logical instanceof final LogicalTypeAnnotation.TimeLogicalTypeAnnotation time) {
            return TypedValue.of(time(nanos(value, time.getUnit()), digits(time.getUnit()), time.isAdjustedToUTC()));
        }
        if (logical instanceof final LogicalTypeAnnotation.IntLogicalTypeAnnotation integer
            && !integer.isSigned() && value < 0) {
            return TypedValue.of(Long.toUnsignedString(value));
        }
        return new TypedValue.Integer(value);
    }

    /// A binary or fixed-length value as its annotation says.
    ///
    /// @param bytes   the value's bytes
    /// @param logical its annotation, or null
    /// @return the value
    static TypedValue binary(final byte[] bytes, final LogicalTypeAnnotation logical) {
        if (logical instanceof LogicalTypeAnnotation.StringLogicalTypeAnnotation
            || logical instanceof LogicalTypeAnnotation.EnumLogicalTypeAnnotation
            || logical instanceof LogicalTypeAnnotation.JsonLogicalTypeAnnotation) {
            // Text only where it is UTF-8: bytes that are not are their bytes, never taken for
            // text (D38), as a binary that says nothing of text is
            return utf8(bytes)
                    ? TypedValue.utf8(bytes)
                    : TypedValue.of(bytes, Encoding.RAW);
        }
        if (logical instanceof final LogicalTypeAnnotation.DecimalLogicalTypeAnnotation decimal && bytes.length > 0) {
            return TypedValue.of(new BigDecimal(new BigInteger(bytes), decimal.getScale()).toPlainString());
        }
        if (logical instanceof LogicalTypeAnnotation.UUIDLogicalTypeAnnotation && bytes.length == 16) {
            final ByteBuffer buffer = ByteBuffer.wrap(bytes);
            return TypedValue.of(new UUID(buffer.getLong(), buffer.getLong()).toString());
        }
        if (logical instanceof LogicalTypeAnnotation.Float16LogicalTypeAnnotation && bytes.length == 2) {
            final short half = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getShort();
            return float16(half);
        }
        return TypedValue.of(bytes, Encoding.RAW);
    }

    /// A float as the double its shortest text reads as, `0.1` and not the `0.10000000149011612`
    /// widening it would give: the float exactly, spelt as its writer and every reader of it
    /// spells it.
    ///
    /// @param value the float
    /// @return the double
    static TypedValue float32(final float value) {
        return new TypedValue.Double(Double.parseDouble(Float.toString(value)));
    }

    /// A half-precision float as the double its shortest text reads as: the fewest significant
    /// figures that read back as the same half, `0.1` for the half nearest it, where its value as
    /// a float would print as `0.099975586`.
    ///
    /// @param half the half's bits
    /// @return the double
    static TypedValue float16(final short half) {
        final float value = Float.float16ToFloat(half);
        if (Float.isNaN(value) || Float.isInfinite(value) || value == 0) {
            return new TypedValue.Double(value);
        }
        final BigDecimal exact = new BigDecimal(value);
        // A half has 11 bits of precision, so five figures always read back
        for (int figures = 1; figures < 5; figures++) {
            final BigDecimal shortest = exact.round(new MathContext(figures));
            if (Float.floatToFloat16(shortest.floatValue()) == half) {
                return new TypedValue.Double(shortest.doubleValue());
            }
        }
        return new TypedValue.Double(exact.round(new MathContext(5)).doubleValue());
    }

    /// An INT96 timestamp: the nanoseconds of its day, then its Julian day, both little-endian.
    ///
    /// @param bytes its twelve bytes
    /// @return the timestamp, in UTC to the nanosecond, or null where it is not twelve bytes
    static String int96(final byte[] bytes) {
        if (bytes.length != 12) {
            return null;
        }
        final ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        final long nanosOfDay = buffer.getLong();
        final long epochDay = Integer.toUnsignedLong(buffer.getInt()) - JULIAN_EPOCH_DAY;
        // Four bytes of days are some 11.7 million years, which a LocalDateTime holds
        final long seconds = epochDay * SECONDS_PER_DAY + Math.floorDiv(nanosOfDay, NANOS_PER_SECOND);
        return timestamp(seconds, Math.floorMod(nanosOfDay, NANOS_PER_SECOND), 9, true);
    }

    private static String timestamp(final long seconds, final long nanos, final int digits, final boolean utc) {
        final LocalDateTime at = LocalDateTime.ofEpochSecond(seconds, (int) nanos, ZoneOffset.UTC);
        return TO_SECOND.format(at) + fraction(nanos, digits) + (utc ? "Z" : "");
    }

    private static String time(final long nanosOfDay, final int digits, final boolean utc) {
        final LocalTime at = LocalTime.ofNanoOfDay(nanosOfDay);
        return TIME_TO_SECOND.format(at) + fraction(nanosOfDay % NANOS_PER_SECOND, digits) + (utc ? "Z" : "");
    }

    // The fraction of a second, to as many figures as the unit has, trailing zeros kept
    private static String fraction(final long nanos, final int digits) {
        final String nine = Long.toString(NANOS_PER_SECOND + nanos).substring(1);
        return "." + nine.substring(0, digits);
    }

    private static long nanos(final long value, final LogicalTypeAnnotation.TimeUnit unit) {
        // Exact: a value too large to be nanoseconds would otherwise wrap into a day
        return Math.multiplyExact(value, NANOS_PER_SECOND / perSecond(unit));
    }

    private static long perSecond(final LogicalTypeAnnotation.TimeUnit unit) {
        return switch (unit) {
            case MILLIS -> 1_000L;
            case MICROS -> 1_000_000L;
            case NANOS -> NANOS_PER_SECOND;
        };
    }

    private static int digits(final LogicalTypeAnnotation.TimeUnit unit) {
        return switch (unit) {
            case MILLIS -> 3;
            case MICROS -> 6;
            case NANOS -> 9;
        };
    }

    // Whether bytes are well-formed UTF-8, as Java's own decoder reads it
    private static boolean utf8(final byte[] bytes) {
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes));
            return true;
        } catch (final CharacterCodingException e) {
            return false;
        }
    }
}
