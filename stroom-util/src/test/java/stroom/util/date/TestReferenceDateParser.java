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

package stroom.util.date;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A date parsed by a pattern, what the pattern does not say taken from a reference time.
class TestReferenceDateParser {

    // Sunday 15 March 2026, midday: the week starts on the Sunday in the parser's English locale
    private static final Instant REFERENCE = Instant.parse("2026-03-15T12:00:00Z");

    private static final ZoneId UTC = ZoneOffset.UTC;

    @Test
    void aWholeDateNeedsNoReference() {
        final Function<String, Instant> parser = ReferenceDateParser.create("yyyy-MM-dd HH:mm", UTC, () -> {
            throw new AssertionError("a whole date asked for the reference time");
        });

        assertThat(parser.apply("2025-07-01 09:30")).isEqualTo(Instant.parse("2025-07-01T09:30:00Z"));
        // A whole date later than any reference is taken as it is
        assertThat(parser.apply("2027-01-01 00:00")).isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
    }

    @Test
    void aDateWithoutItsYearTakesTheReferenceYearOrTheOneBefore() {
        final Function<String, Instant> parser = ReferenceDateParser.create("dd/MM HH:mm", UTC, () -> REFERENCE);

        assertThat(parser.apply("01/03 08:00")).isEqualTo(Instant.parse("2026-03-01T08:00:00Z"));
        // 1 April, seen in March, is last April
        assertThat(parser.apply("01/04 08:00")).isEqualTo(Instant.parse("2025-04-01T08:00:00Z"));
    }

    @Test
    void aDateWithoutItsMonthTakesTheReferenceMonthOrTheOneBefore() {
        final Function<String, Instant> parser = ReferenceDateParser.create("dd HH:mm", UTC, () -> REFERENCE);

        assertThat(parser.apply("10 10:00")).isEqualTo(Instant.parse("2026-03-10T10:00:00Z"));
        // The 20th, seen on the 15th, is last month's
        assertThat(parser.apply("20 10:00")).isEqualTo(Instant.parse("2026-02-20T10:00:00Z"));
    }

    @Test
    void aTimeAloneTakesTheReferenceDay() {
        final Function<String, Instant> parser = ReferenceDateParser.create("HH:mm", UTC, () -> REFERENCE);

        assertThat(parser.apply("11:00")).isEqualTo(Instant.parse("2026-03-15T11:00:00Z"));
    }

    @Test
    void aDayOfTheWeekTakesTheReferenceWeekOrTheOneBefore() {
        final Function<String, Instant> parser = ReferenceDateParser.create("EEE HH:mm", UTC, () -> REFERENCE);

        // The reference is a Sunday, the week's first day: earlier that day is that day
        assertThat(parser.apply("Sun 09:00")).isEqualTo(Instant.parse("2026-03-15T09:00:00Z"));
        // Monday of the reference week is after it, so is last week's Monday
        assertThat(parser.apply("Mon 09:00")).isEqualTo(Instant.parse("2026-03-09T09:00:00Z"));
    }

    @Test
    void aValuesOwnZoneIsKeptAndOneWithoutIsInTheParsersZone() {
        final Function<String, Instant> zoned = ReferenceDateParser.create("yyyy-MM-dd'T'HH:mmXXX", UTC,
                () -> REFERENCE);
        assertThat(zoned.apply("2026-01-01T00:00+01:00")).isEqualTo(Instant.parse("2025-12-31T23:00:00Z"));

        final Function<String, Instant> london = ReferenceDateParser.create("yyyy-MM-dd HH:mm",
                ZoneId.of("Europe/London"), () -> REFERENCE);
        assertThat(london.apply("2026-07-01 12:00")).isEqualTo(Instant.parse("2026-07-01T11:00:00Z"));
    }

    @Test
    void theReferenceIsAskedForOnceHoweverManyValuesAreParsed() {
        final AtomicInteger asked = new AtomicInteger();
        final Supplier<Instant> reference = () -> {
            asked.incrementAndGet();
            return REFERENCE;
        };
        final Function<String, Instant> parser = ReferenceDateParser.create("EEE HH:mm", UTC, reference);

        parser.apply("Mon 09:00");
        parser.apply("Tue 09:00");
        parser.apply("Wed 09:00");

        assertThat(asked).hasValue(1);
    }

    @Test
    void aValueThePatternDoesNotDescribeIsRefused() {
        final Function<String, Instant> parser = ReferenceDateParser.create("yyyy-MM-dd", UTC, () -> REFERENCE);

        assertThatThrownBy(() -> parser.apply("15 March 2026")).isInstanceOf(DateTimeParseException.class);
    }
}
