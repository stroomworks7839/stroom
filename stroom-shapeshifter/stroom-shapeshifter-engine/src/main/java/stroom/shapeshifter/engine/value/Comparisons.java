/*
 * Copyright 2016-2026 Crown Copyright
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

package stroom.shapeshifter.engine.value;

import stroom.shapeshifter.config.Cast;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

/// The comparison spine (design/17 §8): one answer to "which is bigger" shared by the
/// conditions and by `sort`, `min` and `max`.
///
/// The rule is strict. Values of the same kind compare natively; `Int` against
/// `Real` compares numerically — promotion within the one numeric kind, not coercion;
/// and values of different kinds **do not compare**. Nothing here guesses what bytes mean:
/// the explicit [Cast] is the only way a value changes kind, and a cast that fails
/// yields absence, which also does not compare. False in a condition and last in an ordering
/// are the same statement — this value did not participate.
///
/// Two `Bytes` compare **on their bytes, unsigned**, with no decode. This is not
/// an approximation: UTF-8 is injective, so byte equality is string equality, and UTF-8's
/// unsigned lexicographic byte order is exactly code-point order. The hottest comparison
/// site in the engine — a template's conditions, decided per dispatch attempt — allocates nothing.
public final class Comparisons {

    // 2^63, the first double past every long
    private static final double TWO_TO_THE_63 = 0x1p63;

    private Comparisons() {
    }

    /// Apply an explicit cast, or pass the value through when there is none.
    ///
    /// @return the cast value, or null when the value is absent or the cast fails
    public static TypedValue cast(final TypedValue value, final Cast as) {
        if (value == null || as == null) {
            return value;
        }
        if (value instanceof TypedValue.Collection collection) {
            throw new IllegalStateException("A " + collection.kind() + " cannot be cast to " + as
                    + "; a cast converts a scalar's variant");
        }
        if (value instanceof TypedValue.Stream) {
            throw new IllegalStateException("A stream cannot be cast to " + as + "; read it with bytes and a "
                                            + "limit");
        }
        return switch (as) {
            case STRING -> value instanceof TypedValue.Bytes ? value : TypedValue.of(value.asString());
            case NUMBER -> {
                // The whole reading first, so a long-range integer is not rounded through a
                // double on its way into a comparison.
                final Long whole = value.asInteger();
                if (whole != null) {
                    yield new TypedValue.Integer(whole);
                }
                final Double number = value.asNumber();
                yield number == null ? null : new TypedValue.Double(number);
            }
            case INTEGER -> {
                final Long whole = value.asInteger();
                yield whole == null ? null : new TypedValue.Integer(whole);
            }
            case DOUBLE -> {
                final java.lang.Double number = value.asNumber();
                yield number == null ? null : new TypedValue.Double(number);
            }
            case BOOLEAN -> {
                final Boolean truth = value.asBoolean();
                yield truth == null ? null : new TypedValue.Bool(truth);
            }
            case DATE -> switch (value) {
                case TypedValue.Instant instant -> instant;
                // The ISO reading, offset or Z required — anything less goes through
                // parse-date, which has a pattern and a zone. A number has no date reading
                // here either: a unit must be named, which is parse-date's epoch-millis.
                case TypedValue.Bytes bytes -> {
                    try {
                        final OffsetDateTime parsed = OffsetDateTime.parse(value.asString().trim());
                        yield new TypedValue.Instant(parsed.toEpochSecond(), parsed.getNano(),
                                parsed.getOffset().getTotalSeconds());
                    } catch (final DateTimeParseException e) {
                        yield null;
                    }
                }
                default -> null;
            };
        };
    }

    /// Compare two values under the strict rule.
    ///
    /// @return negative, zero or positive as usual — or null when the two do not compare:
    ///         either side absent, or the kinds differ
    public static Integer compare(final TypedValue left, final TypedValue right) {
        if (left == null || right == null) {
            return null;
        }
        if (left instanceof TypedValue.Bytes a && right instanceof TypedValue.Bytes b) {
            // Over the UTF-8 ranges, so a slice compares without being copied out.
            return TypedValue.compareText(a, b);
        }
        if (isNumeric(left) && isNumeric(right)) {
            if (left instanceof TypedValue.Integer a && right instanceof TypedValue.Integer b) {
                return Long.compare(a.value(), b.value());
            }
            if (left instanceof TypedValue.Integer a && right instanceof TypedValue.Double b) {
                return compareExactly(a.value(), b.value());
            }
            if (left instanceof TypedValue.Double a && right instanceof TypedValue.Integer b) {
                return -compareExactly(b.value(), a.value());
            }
            // The two zeros are one number, as equals has them; otherwise Double's total order
            final double a = left.asNumber();
            final double b = right.asNumber();
            return a == b ? 0 : Double.compare(a, b);
        }
        if (left instanceof TypedValue.Bool a && right instanceof TypedValue.Bool b) {
            return Boolean.compare(a.value(), b.value());
        }
        if (left instanceof TypedValue.Instant a && right instanceof TypedValue.Instant b) {
            // The timeline, and nothing else: the carried offset is inert (design/17 §3).
            final int seconds = Long.compare(a.epochSecond(), b.epochSecond());
            return seconds != 0 ? seconds : Integer.compare(a.nano(), b.nano());
        }
        // Anything else — two kinds, or a collection on either side — has no order (design 35
        // §5). A collection is not a separate case: it is simply none of the pairs above.
        return null;
    }

    // An integer against a double as the numbers they are, the integer never rounded to a double:
    // equal exactly where TypedValue's equals has them equal (a whole double, -0.0 being 0). NaN
    // is above every number, as Double.compare has it.
    private static int compareExactly(final long whole, final double real) {
        if (Double.isNaN(real)) {
            return -1;
        }
        if (real >= TWO_TO_THE_63) {
            return -1;
        }
        if (real < -TWO_TO_THE_63) {
            return 1;
        }
        final long truncated = (long) real;
        final int compared = Long.compare(whole, truncated);
        if (compared != 0) {
            return compared;
        }
        // The same whole part: the double's fraction, if any, decides
        final double fraction = real - truncated;
        return fraction > 0 ? -1 : fraction < 0 ? 1 : 0;
    }

    private static boolean isNumeric(final TypedValue value) {
        return value instanceof TypedValue.Integer || value instanceof TypedValue.Double;
    }
}
