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
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// The JSON reader against the [Records] contract, case by case (design 42 §9b step 1c).
class TestJsonRecords {

    @Test
    void eachTopLevelValueInTurnIsARecordWhenThereIsNoRoute() {
        final List<Read> reads = readAll("{\"a\": 1}\n{\"a\": 2}\n  {\"a\": 3}", Route.ROOT, List.of("a"), false);

        assertThat(reads).extracting(read -> read.groups()[1])
                .containsExactly(integer(1), integer(2), integer(3));
        assertThat(reads).extracting(Read::start, Read::end)
                .containsExactly(tuple(0L, 8L), tuple(9L, 17L), tuple(20L, 28L));
    }

    @Test
    void whereARecordLiesIsCountedFromTheStartOfTheRegionItWasOpenedOn() {
        final byte[] data = "log: {\"a\": \"é\"} {\"a\": 2} trailing".getBytes(StandardCharsets.UTF_8);
        final int from = 5;
        final int to = data.length - " trailing".length();

        final List<Read> reads = readAll(reader(Route.ROOT, List.of("a"), false), data, from, to, 2);

        // The é is two bytes, so the first record's ten characters are eleven bytes. The region
        // starts at 5, which is the stream's start (design 50 §14, 1a).
        assertThat(reads).extracting(Read::start, Read::end)
                .containsExactly(tuple(0L, 11L), tuple(12L, 20L));
        assertThat(new String(data, 5, 11, StandardCharsets.UTF_8)).isEqualTo("{\"a\": \"é\"}");
    }

    @Test
    void theRouteIsWalkedWithinEachTopLevelValue() {
        final String json = "{\"users\": [{\"name\": \"ann\"}, {\"name\": \"bob\"}], \"other\": [{\"name\": \"no\"}]}\n"
                            + "{\"users\": [{\"name\": \"cy\"}]}";

        assertThat(names(json, "users[*]")).containsExactly("ann", "bob", "cy");
    }

    @Test
    void aRouteGoesIntoMembersAndElementsByPosition() {
        final String json = "{\"payload\": {\"events\": [{\"name\": \"a\"}, {\"name\": \"b\"}, {\"name\": \"c\"}]}}";

        assertThat(names(json, "payload.events[*]")).containsExactly("a", "b", "c");
        assertThat(names(json, "payload.events[1]")).containsExactly("b");
        assertThat(names(json, "payload.events[3]")).isEmpty();
        assertThat(names("[[{\"name\": \"x\"}], [{\"name\": \"y\"}, {\"name\": \"z\"}]]", "[*][0]"))
                .containsExactly("x", "y");
        assertThat(names("{\"name\": \"top\"}", "")).containsExactly("top");
    }

    @Test
    void aValueThatIsNotTheContainerItsStepNeedsIsPassedOver() {
        final String json = "{\"users\": 5}\n{\"users\": {\"name\": \"an object, not an array\"}}\n"
                            + "{\"users\": [{\"name\": \"ann\"}]}\n[1, 2]\n\"text\"\n{\"none\": []}";

        assertThat(names(json, "users[*]")).containsExactly("ann");
        assertThat(names("{\"a\": [1, 2]}", "a.b")).isEmpty();
    }

    @Test
    void aMemberNamedTwiceOnTheRouteIsGoneIntoAtEach() {
        assertThat(names("{\"u\": [{\"name\": \"a\"}], \"u\": [{\"name\": \"b\"}]}", "u[*]"))
                .containsExactly("a", "b");
    }

    @Test
    void aQuotedNameOnTheRouteIsTheMemberSpeltSo() {
        assertThat(names("{\"a.b\": {\"$oid\": [{\"name\": \"q\"}]}}", "[\"a.b\"][\"$oid\"][*]"))
                .containsExactly("q");
    }

    @Test
    void eachFieldIsTheKindTheReaderReadIt() {
        final Read read = readAll("{\"s\": \"a\\u00e9\\n\\\"\", \"i\": -42, \"f\": 2.5, \"e\": 1E3, \"t\": true, "
                                  + "\"n\": null, \"z\": 0.0e7}",
                Route.ROOT, List.of("s", "i", "f", "e", "t", "n", "z", "missing"), false).get(0);

        assertThat(read.groups()).containsExactly(null, TypedValue.of("aé\n\""), integer(-42),
                new TypedValue.Double(2.5), new TypedValue.Double(1000), new TypedValue.Bool(true), null,
                new TypedValue.Double(0), null);
        assertThat(read.groups()[1]).isInstanceOf(TypedValue.Utf8Bytes.class);
    }

    @Test
    void aNumberTheKindsCannotHoldIsItsText() {
        final Read read = readAll("{\"big\": 18446744073709551615, \"long\": 9223372036854775807, "
                                  + "\"huge\": 1e400, \"tiny\": -2.5e-400, \"negativeBig\": -9223372036854775809}",
                Route.ROOT, List.of("big", "long", "huge", "tiny", "negativeBig"), false).get(0);

        assertThat(read.groups()).containsExactly(null, TypedValue.of("18446744073709551615"),
                integer(Long.MAX_VALUE), TypedValue.of("1e400"), TypedValue.of("-2.5e-400"),
                TypedValue.of("-9223372036854775809"));
    }

    /// Past Jackson's default limits, a thousand characters of number and fifty thousand of name,
    /// a value is still read, and the record after it: the input bounds them, not the reader.
    @Test
    void aNumberOrANameLongerThanJacksonsDefaultsIsReadAndSoIsTheNextRecord() {
        final String digits = "7".repeat(1200);
        final String name = "n".repeat(60_000);
        final List<Read> reads = readAll("{\"big\": " + digits + ", \"exact\": 0." + digits + ", \"" + name
                                         + "\": 1} {\"big\": 2}",
                Route.ROOT, List.of("big", "exact"), false);

        assertThat(reads).extracting(Read::answer).containsExactly(Records.RECORD, Records.RECORD);
        assertThat(reads.get(0).groups()).containsExactly(null, TypedValue.of(digits),
                new TypedValue.Double(0.7777777777777778));
        assertThat(reads.get(1).groups()).containsExactly(null, integer(2), null);
    }

    @Test
    void aStructuredFieldIsAMapOrAListFilledAllTheWayDown() {
        final Read read = readAll("{\"customer\": {\"name\": \"Ann\", \"tags\": [\"x\", null, {\"k\": 1}], "
                                  + "\"gone\": null}, \"items\": [], \"skipped\": {\"deep\": [1, 2]}}",
                Route.ROOT, List.of("customer", "items"), false).get(0);

        final TypedValue.Map inner = new TypedValue.Map();
        inner.put(TypedValue.of("k"), integer(1));
        final TypedValue.List tags = new TypedValue.List();
        tags.append(TypedValue.of("x"));
        tags.append(null);
        tags.append(inner);
        final TypedValue.Map customer = new TypedValue.Map();
        customer.put(TypedValue.of("name"), TypedValue.of("Ann"));
        customer.put(TypedValue.of("tags"), tags);
        customer.put(TypedValue.of("gone"), null);

        assertThat(read.groups()).containsExactly(null, customer, new TypedValue.List());
        // A null member is absence held, an entry as a failed capture's is.
        assertThat(((TypedValue.Map) read.groups()[1]).contains(TypedValue.of("gone"))).isTrue();
    }

    @Test
    void aKeyTwiceKeepsTheLast() {
        final Read read = readAll("{\"a\": 1, \"m\": {\"k\": 1, \"k\": 2}, \"a\": 2}", Route.ROOT, List.of("a", "m"),
                false).get(0);

        final TypedValue.Map map = new TypedValue.Map();
        map.put(TypedValue.of("k"), integer(2));
        assertThat(read.groups()).containsExactly(null, integer(2), map);
    }

    @Test
    void aRecordThatIsNotAnObjectHasNoFields() {
        final List<Read> reads = readAll("[1, 2] \"text\" 12.50 true false null", Route.ROOT, List.of("a"), true);

        assertThat(reads).extracting(read -> read.groups()[1]).containsOnlyNulls();
        assertThat(reads).extracting(read -> read.groups()[0].asString())
                .containsExactly("[1,2]", "\"text\"", "12.50", "true", "false", "null");
        assertThat(reads).extracting(Read::start, Read::end).containsExactly(
                tuple(0L, 6L), tuple(7L, 13L), tuple(14L, 19L), tuple(20L, 24L), tuple(25L, 30L), tuple(31L, 35L));
    }

    @Test
    void groupZeroIsTheCompactFormOnlyWhereTheTemplateReadsIt() {
        final String json = "{ \"a\" : 1.50,\n  \"b\": [ true , null ],\"c\":\"x\\/y\\u0041\", "
                            + "\"d\": 18446744073709551615 }";

        final Read unread = readAll(json, Route.ROOT, List.of("a"), false).get(0);
        final Read read = readAll(json, Route.ROOT, List.of("a"), true).get(0);
        final Read noFields = readAll(json, Route.ROOT, List.of(), true).get(0);

        assertThat(unread.groups()[0]).isNull();
        // Every number as its text came, so an identifier prints as it was sent; the members not
        // read are in the image all the same.
        final String compact = "{\"a\":1.50,\"b\":[true,null],\"c\":\"x/yA\",\"d\":18446744073709551615}";
        assertThat(read.groups()[0].asString()).isEqualTo(compact);
        assertThat(read.groups()[1]).isEqualTo(new TypedValue.Double(1.5));
        assertThat(noFields.groups()[0].asString()).isEqualTo(compact);
        assertThat(read.start()).isZero();
        assertThat(read.end()).isEqualTo(json.length());
    }

    @Test
    void aDocumentItCannotReadIsUnreadableOnceAndThenTheEnd() {
        final String json = "{\"a\": 1}\n{\"a\": 2,\n \"a\" 3}\n{\"a\": 4}";
        final Records records = reader(Route.ROOT, List.of("a"), false).open(bytes(json), 0, json.length());
        final TypedValue[] groups = new TypedValue[2];

        assertThat(records.next(groups)).isEqualTo(Records.RECORD);
        assertThat(records.problem()).isNull();
        assertThat(records.next(groups)).isEqualTo(Records.UNREADABLE);
        assertThat(records.problem())
                .startsWith("the JSON cannot be read at byte 23 of its content (line 3, byte 5 of the line): ")
                .contains("was expecting a colon")
                .doesNotContain("Source");
        assertThat(records.start()).isEqualTo(23);
        assertThat(records.next(groups)).isEqualTo(Records.END);
        assertThat(records.next(groups)).isEqualTo(Records.END);
        records.close();
    }

    @Test
    void anUnclosedDocumentSaysSoWithoutJacksonsRedactedSource() {
        final Records records = reader(Route.parse("a[*]"), List.of(), false)
                .open(bytes("{\"a\": [1, 2"), 0, 11);
        final TypedValue[] groups = new TypedValue[1];

        assertThat(records.next(groups)).isEqualTo(Records.RECORD);
        assertThat(records.next(groups)).isEqualTo(Records.RECORD);
        assertThat(records.next(groups)).isEqualTo(Records.UNREADABLE);
        assertThat(records.problem()).isEqualTo("the JSON cannot be read at byte 11 of its content "
                                                + "(line 1, byte 11 of the line): "
                                                + "Unexpected end-of-input: expected close marker for Array");
        assertThat(records.next(groups)).isEqualTo(Records.END);
    }

    @Test
    void wherePlacesAProblemOnItsLineItCountsBytes() {
        final List<Read> reads = readAll("{\"ééé\": x}", Route.ROOT, List.of(), false);

        // The x is the line's ninth character, and eleven bytes precede it.
        assertThat(reads).extracting(Read::problem).singleElement().asString()
                .startsWith("the JSON cannot be read at byte 11 of its content (line 1, byte 11 of the line): ");
    }

    @Test
    void aRegionJacksonWouldReadAsUtf16OrUtf32IsUnreadableAndThenTheEnd() {
        final String utf16 = "the JSON cannot be read: its first bytes are UTF-16 or UTF-32, and JSON is read as UTF-8";
        final byte[] wide = "{\"a\": 1}".getBytes(StandardCharsets.UTF_16BE);
        final byte[] data = new byte[wide.length + 2];
        System.arraycopy(wide, 0, data, 2, wide.length);

        final List<Read> reads = readAll(reader(Route.ROOT, List.of("a"), false), data, 2, data.length, 2);
        final List<Read> nul = readAll(reader(Route.ROOT, List.of("a"), false), new byte[]{0, '{', '}', ' '}, 0, 4,
                2);

        assertThat(reads).extracting(Read::answer, Read::start, Read::end, Read::problem)
                .containsExactly(tuple(Records.UNREADABLE, 0L, 0L, utf16));
        assertThat(nul).extracting(Read::answer, Read::problem).containsExactly(tuple(Records.UNREADABLE, utf16));
    }

    @Test
    void aPrefixJacksonThrowsOnAsItOpensIsAnAnswerNotAThrow() {
        final byte[] data = {'x', 0, 0, (byte) 0xFF, (byte) 0xFE, 0, 0, 0};
        final Records records = reader(Route.ROOT, List.of(), false).open(data, 1, data.length);
        final TypedValue[] groups = new TypedValue[1];

        assertThat(records.next(groups)).isEqualTo(Records.UNREADABLE);
        assertThat(records.problem()).startsWith("the JSON cannot be read").contains("UCS-4");
        assertThat(records.start()).isEqualTo(0);
        assertThat(records.next(groups)).isEqualTo(Records.END);
        records.close();
    }

    @Test
    void aStringNoUtf8HoldsIsUnreadableRatherThanChanged() {
        final List<Read> value = readAll("{\"s\": \"\\ud800x\"} {\"s\": 2}", Route.ROOT, List.of("s"), true);
        final List<Read> key = readAll("{\"m\": {\"\\udc00\": 1}}", Route.ROOT, List.of("m"), false);
        final List<Read> skipped = readAll("{\"s\": \"\\ud800\", \"t\": 1}", Route.ROOT, List.of("t"), false);
        final List<Read> paired = readAll("{\"s\": \"\\ud83d\\ude00\"}", Route.ROOT, List.of("s"), false);

        assertThat(value).extracting(Read::answer).containsExactly(Records.UNREADABLE);
        assertThat(value.get(0).problem()).isEqualTo("the JSON cannot be read at byte 6 of its content "
                                                     + "(line 1, byte 6 of the line): "
                                                     + "the string holds an unpaired surrogate, \\uD800, which no "
                                                     + "UTF-8 holds");
        assertThat(key).extracting(Read::answer).containsExactly(Records.UNREADABLE);
        // Jackson refuses one in a name itself.
        assertThat(key.get(0).problem()).contains("low surrogate in property name (DC00)");
        // A member the template does not read is not made into a value, and so not refused.
        assertThat(skipped).extracting(read -> read.groups()[1]).containsExactly(integer(1));
        assertThat(paired).extracting(read -> read.groups()[1])
                .containsExactly(TypedValue.of(new String(Character.toChars(0x1F600))));
    }

    @Test
    void aDocumentNestedDeeperThanTheBoundIsUnreadable() {
        final String deep = "[".repeat(JsonReader.MAX_DEPTH + 1) + "]".repeat(JsonReader.MAX_DEPTH + 1);
        final String atTheBound = "[".repeat(JsonReader.MAX_DEPTH) + "]".repeat(JsonReader.MAX_DEPTH);

        final List<Read> reads = readAll("{\"a\": " + deep + "}", Route.ROOT, List.of("a"), false);
        final List<Read> held = readAll("{\"a\": " + atTheBound.substring(1, atTheBound.length() - 1) + "}",
                Route.ROOT, List.of("a"), false);

        assertThat(reads).extracting(Read::answer).containsExactly(Records.UNREADABLE);
        assertThat(reads.get(0).problem()).contains("nesting depth");
        assertThat(held).extracting(Read::answer).containsExactly(Records.RECORD);
    }

    @Test
    void anEmptyRegionHasNoRecords() {
        assertThat(readAll("", Route.ROOT, List.of("a"), false)).isEmpty();
        assertThat(readAll(" \n\t ", Route.ROOT, List.of("a"), false)).isEmpty();
        assertThat(readAll("{\"a\": 1}", Route.parse("b"), List.of("a"), false)).isEmpty();
    }

    @Test
    void theArrayIsClearedOfWhatTheLastRecordFilled() {
        final List<Read> reads = readAll("{\"a\": 1, \"b\": 2} {\"b\": 3}", Route.ROOT, List.of("a", "b"), false);

        assertThat(reads.get(1).groups()).containsExactly(null, null, integer(3));
    }

    @Test
    void eachOpenIsAReadingOfItsOwn() {
        final JsonReader reader = reader(Route.parse("u[*]"), List.of("name"), false);
        final byte[] outer = bytes("{\"u\": [{\"name\": \"a\"}, {\"name\": \"b\"}]}");
        final byte[] inner = bytes("{\"u\": [{\"name\": \"x\"}]}");
        final TypedValue[] groups = new TypedValue[2];

        final Records first = reader.open(outer, 0, outer.length);
        assertThat(first.next(groups)).isEqualTo(Records.RECORD);
        assertThat(groups[1]).isEqualTo(TypedValue.of("a"));

        final Records second = reader.open(inner, 0, inner.length);
        assertThat(second.next(groups)).isEqualTo(Records.RECORD);
        assertThat(groups[1]).isEqualTo(TypedValue.of("x"));
        assertThat(second.next(groups)).isEqualTo(Records.END);
        second.close();

        assertThat(first.next(groups)).isEqualTo(Records.RECORD);
        assertThat(groups[1]).isEqualTo(TypedValue.of("b"));
        assertThat(first.start()).isEqualTo(22);
        assertThat(first.next(groups)).isEqualTo(Records.END);
        first.close();
    }

    private static List<String> names(final String json, final String route) {
        return readAll(json, route.isEmpty() ? Route.ROOT : Route.parse(route), List.of("name"), false).stream()
                .map(read -> read.groups()[1].asString())
                .toList();
    }

    private static List<Read> readAll(final String json,
                                      final Route route,
                                      final List<String> fields,
                                      final boolean image) {
        final byte[] data = bytes(json);
        return readAll(reader(route, fields, image), data, 0, data.length, fields.size() + 1);
    }

    private static List<Read> readAll(final JsonReader reader,
                                      final byte[] data,
                                      final int from,
                                      final int to,
                                      final int groupCount) {
        final List<Read> reads = new ArrayList<>();
        final TypedValue[] groups = new TypedValue[groupCount];
        try (Records records = reader.open(data, from, to)) {
            int answer;
            while ((answer = records.next(groups)) != Records.END) {
                reads.add(new Read(answer, Arrays.copyOf(groups, groups.length), records.start(), records.end(),
                        records.problem()));
            }
        }
        return reads;
    }

    private static JsonReader reader(final Route route, final List<String> fields, final boolean image) {
        return new JsonReader(route, fields, image);
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static TypedValue integer(final long value) {
        return new TypedValue.Integer(value);
    }

    private static org.assertj.core.groups.Tuple tuple(final Object... values) {
        return org.assertj.core.groups.Tuple.tuple(values);
    }

    /// One answer of [Records#next], and what came with it.
    private record Read(int answer, TypedValue[] groups, long start, long end, String problem) {

    }
}
