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
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.api.Pick;
import stroom.shapeshifter.format.api.Projection;
import stroom.shapeshifter.format.api.RecordReader;
import stroom.shapeshifter.format.api.Records;
import stroom.shapeshifter.format.api.WholeStream;

import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The JSON reader against the [Records] contract, case by case (design 42 §9b step 1c). Each case
/// is read twice, in place and forward from a stream that hands over a byte at a time (design 50
/// step 3b), and the two readings must be the same.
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
    void routesWalkedAtOnceAnswerEachRecordByItsPickInTheDocumentsOrder() {
        // design 51 step 4b2: one pass, each route's records at its own pick, its fields its own
        final JsonReader reader = new JsonReader(List.of(
                new Pick(Route.parse("items[*]"), Projection.whole(List.of("x", "sku")), false),
                new Pick(Route.parse("head"), Projection.whole(List.of("id")), true)), WholeStream.LIMIT);

        final List<Read> reads = readBoth(reader, "{\"head\": {\"id\": \"h\", \"sku\": \"no\"}, \"skip\": [1],"
                                                  + " \"items\": [{\"sku\": \"a\"}, {\"sku\": \"b\", \"id\": 9}]}", 3);

        assertThat(reads).extracting(Read::answer).containsExactly(1, 0, 0);
        assertThat(reads.get(0).image()).isEqualTo(TypedValue.of("{\"id\":\"h\",\"sku\":\"no\"}"));
        assertThat(reads.get(0).groups()).containsExactly(null, TypedValue.of("h"), null);
        // An image only where its pick reads one, and the fields at the pick's own groups
        assertThat(reads.get(1).image()).isNull();
        assertThat(reads.get(1).groups()).containsExactly(null, null, TypedValue.of("a"));
        assertThat(reads.get(2).groups()).containsExactly(null, null, TypedValue.of("b"));
    }

    /// Group 0 is the record itself where its pick reads it (design 52 F3): the object built whole,
    /// its fields its members, and its image made only where the pick reads that too. A record that
    /// is no object is itself, and has no fields.
    @Test
    void aPickThatReadsItsRecordIsGivenItWholeAsGroupZero() {
        final JsonReader reader = new JsonReader(List.of(new Pick(Route.parse("rows[*]"),
                Projection.whole(List.of("a")), true, false, false, false)), WholeStream.LIMIT);

        final List<Read> reads = readBoth(reader, "{\"rows\": [{\"a\": 1, \"b\": {\"c\": [2]}}, 3]}", 2);

        final TypedValue.List c = new TypedValue.List();
        c.append(integer(2));
        final TypedValue.Map first = map("a", integer(1));
        first.put(TypedValue.of("b"), map("c", c));
        assertThat(reads).extracting(read -> Arrays.asList(read.groups())).containsExactly(
                Arrays.asList(first, integer(1)), Arrays.asList(integer(3), null));
        assertThat(reads).extracting(Read::image).containsOnlyNulls();
    }

    /// The items a `for-each` walks (design 51 M16): each top-level value, built whole as group 1,
    /// whatever it is, null absent, and no image.
    @Test
    void itemsAreTheTopLevelValuesEachBuiltWhole() {
        final JsonReader reader = new JsonReader(List.of(Pick.items(Route.ROOT)), WholeStream.LIMIT);

        final List<Read> reads = readBoth(reader, "{\"a\": {\"b\": [1, 2]}, \"c\": \"d\"} 3 null", 2);

        assertThat(reads).extracting(Read::answer).containsExactly(0, 0, 0);
        final TypedValue.List numbers = new TypedValue.List();
        numbers.append(integer(1));
        numbers.append(integer(2));
        final TypedValue.Map inner = map("b", numbers);
        final TypedValue.Map whole = map("a", inner);
        whole.put(TypedValue.of("c"), TypedValue.of("d"));
        assertThat(reads.get(0).groups()).containsExactly(null, whole);
        assertThat(reads.get(1).groups()).containsExactly(null, integer(3));
        assertThat(reads.get(2).groups()).containsExactly(null, null);
        assertThat(reads).extracting(Read::start).containsExactly(0L, 31L, 33L);
        assertThat(new JsonFormat().item()).isEqualTo("value");
    }

    @Test
    void anElementAPlaceNamesIsGoneOnFromByEveryRouteThroughIt() {
        final JsonReader reader = new JsonReader(List.of(
                new Pick(Route.parse("a[0].x"), Projection.whole(List.of("n")), false),
                new Pick(Route.parse("a[*].y"), Projection.whole(List.of("n")), false)), WholeStream.LIMIT);

        final List<Read> reads = readBoth(reader, "{\"a\": [{\"y\": {\"n\": 1}, \"x\": {\"n\": 2}},"
                                                  + " {\"x\": {\"n\": 3}, \"y\": {\"n\": 4}}]}", 2);

        assertThat(reads).extracting(Read::answer, read -> read.groups()[1])
                .containsExactly(tuple(1, integer(1)), tuple(0, integer(2)), tuple(1, integer(4)));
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
        assertThat(reads).extracting(read -> read.image().asString())
                .containsExactly("[1,2]", "\"text\"", "12.50", "true", "false", "null");
        assertThat(reads).extracting(Read::start, Read::end).containsExactly(
                tuple(0L, 6L), tuple(7L, 13L), tuple(14L, 19L), tuple(20L, 24L), tuple(25L, 30L), tuple(31L, 35L));
    }

    @Test
    void anImageIsTheCompactFormOnlyWhereTheTemplateReadsIt() {
        final String json = "{ \"a\" : 1.50,\n  \"b\": [ true , null ],\"c\":\"x\\/y\\u0041\", "
                            + "\"d\": 18446744073709551615 }";

        final Read unread = readAll(json, Route.ROOT, List.of("a"), false).get(0);
        final Read read = readAll(json, Route.ROOT, List.of("a"), true).get(0);
        final Read noFields = readAll(json, Route.ROOT, List.of(), true).get(0);

        assertThat(unread.image()).isNull();
        // Every number as its text came, so an identifier prints as it was sent; the members not
        // read are in the image all the same.
        final String compact = "{\"a\":1.50,\"b\":[true,null],\"c\":\"x/yA\",\"d\":18446744073709551615}";
        assertThat(read.image().asString()).isEqualTo(compact);
        assertThat(read.groups()[1]).isEqualTo(new TypedValue.Double(1.5));
        assertThat(noFields.image().asString()).isEqualTo(compact);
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

    /// JSON is UTF-8 (RFC 8259 §8.1), and a UTF-8 byte order mark before it is passed over: the
    /// record is read, and placed by the bytes after the mark.
    @Test
    void aUtf8ByteOrderMarkIsPassedOver() {
        final byte[] json = "{\"a\": 1}".getBytes(StandardCharsets.UTF_8);
        final byte[] data = new byte[json.length + 3];
        data[0] = (byte) 0xEF;
        data[1] = (byte) 0xBB;
        data[2] = (byte) 0xBF;
        System.arraycopy(json, 0, data, 3, json.length);

        final List<Read> reads = readAll(reader(Route.ROOT, List.of("a"), false), data, 0, data.length, 2);

        assertThat(reads).extracting(Read::answer).containsExactly(Records.RECORD);
        assertThat(reads.getFirst().groups()[1]).isEqualTo(integer(1));
        assertThat(reads.getFirst().start()).isEqualTo(3L);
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
        final String deep = "[".repeat(RecordReader.MAX_DEPTH + 1) + "]".repeat(RecordReader.MAX_DEPTH + 1);
        final String atTheBound = "[".repeat(RecordReader.MAX_DEPTH) + "]".repeat(RecordReader.MAX_DEPTH);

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

    @Test
    void aStreamReadForwardIsReadAsItIsHeld() {
        final byte[] data = bytes("{\"a\": 1} {\"a\": \"é\"} {\"a\": x}");
        final JsonReader reader = reader(Route.ROOT, List.of("a"), true);

        final List<Read> forward = readStream(reader, TypedValue.Stream.over(StreamSource.forward(
                new Trickle(new ByteArrayInputStream(data)))), 2);

        assertThat(forward).extracting(Read::answer, Read::start, Read::end)
                .containsExactly(tuple(Records.RECORD, 0L, 8L), tuple(Records.RECORD, 9L, 20L),
                        tuple(Records.UNREADABLE, 27L, 27L));
        assertThat(forward.get(1).image()).isEqualTo(TypedValue.utf8(bytes("{\"a\":\"é\"}")));
        assertThat(forward.get(1).groups()).containsExactly(null, TypedValue.utf8(bytes("é")));
    }

    @Test
    void aSourceThatFailsToReadIsTheInputsFailureNotAnUnreadableRecord() {
        // The source fails after the first record: Jackson would call it its own I/O failure and
        // the level skip it as content; it is the input's, and passes through the reading.
        final InputStream failing = new Trickle(new ByteArrayInputStream(bytes("{\"a\": 1} {\"a\": 2}")), 9);
        final TypedValue[] groups = new TypedValue[2];
        try (Records records = reader(Route.ROOT, List.of("a"), false)
                .open(TypedValue.Stream.over(StreamSource.forward(failing)))) {

            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThatThrownBy(() -> records.next(groups))
                    .isInstanceOf(UncheckedIOException.class)
                    .hasMessageContaining("the source failed");
        }
    }

    @Test
    void aStreamWhoseSourceEndsShortOfItsLengthIsUnreadableAtItsEnd() {
        // Forty bytes are known, and the source holds fewer: read whole, the stream is refused;
        // read forward, its records are read, and then it is unreadable where it ended, as a cut
        // in a value is.
        final String cut = "the content cannot be read: The stream's source ended %d bytes into it, short of its 40";
        final List<Read> between = readStream(reader(Route.ROOT, List.of("a"), false),
                TypedValue.Stream.over(StreamSource.forward(new ByteArrayInputStream(bytes("{\"a\": 1} {\"a\":2}"))))
                        .slice(0, 40), 2);
        final List<Read> within = readStream(reader(Route.ROOT, List.of("a"), false),
                TypedValue.Stream.over(StreamSource.forward(new ByteArrayInputStream(bytes("{\"a\": 1} {\"a\": "))))
                        .slice(0, 40), 2);

        assertThat(between).extracting(Read::answer, Read::start, Read::problem)
                .containsExactly(tuple(Records.RECORD, 0L, null), tuple(Records.RECORD, 9L, null),
                        tuple(Records.UNREADABLE, 16L, cut.formatted(16)));
        assertThat(within).extracting(Read::answer, Read::problem)
                .containsExactly(tuple(Records.RECORD, null), tuple(Records.UNREADABLE, cut.formatted(15)));
    }

    @Test
    void textInAnotherEncodingIsDecodedAsItIsReadOverMemoryAndForward() {
        // Its records are those of its text as UTF-8, counted in what was decoded, whether the
        // stream is held or read forward a byte at a time
        final String json = "{\"a\": \"café\"} {\"a\": \"naïve\"}";
        final JsonReader reader = reader(Route.ROOT, List.of("a"), true);
        final List<Read> utf8 = readAll(reader, bytes(json), 0, bytes(json).length, 2);

        for (final Encoding encoding : List.of(Encoding.WINDOWS_1252, Encoding.UTF_16LE, Encoding.UTF_16BE)) {
            final byte[] data = json.getBytes(encoding.charset());
            final List<Read> memory = readStream(reader, TypedValue.Stream.of(data, 0, data.length).in(encoding), 2);
            final List<Read> forward = readStream(reader, TypedValue.Stream.over(StreamSource.forward(
                    new Trickle(new ByteArrayInputStream(data)))).in(encoding), 2);

            assertThat(memory).as("%s over memory", encoding).usingRecursiveFieldByFieldElementComparator()
                    .isEqualTo(utf8);
            assertThat(forward).as("%s forward", encoding).usingRecursiveFieldByFieldElementComparator()
                    .isEqualTo(utf8);
        }
    }

    @Test
    void bytesThatAreNotTextInTheEncodingAreUnreadableAfterTheRecordsBeforeThem() {
        // 0x81 is no character in windows-1252: between records, and within one
        final String notText = "the content is not windows-1252 text: Input length = 1";
        final JsonReader reader = reader(Route.ROOT, List.of("a"), false);

        final List<Read> between = readStream(reader, windows1252("{\"a\": 1} ", "{\"a\": 2}"), 2);
        final List<Read> within = readStream(reader, windows1252("{\"a\": 1} {\"a\": 2", "}"), 2);

        assertThat(between).extracting(Read::answer, Read::problem)
                .containsExactly(tuple(Records.RECORD, null), tuple(Records.UNREADABLE, notText));
        assertThat(within).extracting(Read::answer, Read::problem)
                .containsExactly(tuple(Records.RECORD, null), tuple(Records.UNREADABLE, notText));
    }

    @Test
    void aFaultBeforeBytesThatAreNotTextIsJacksonsOwnAndOneTheyCutShortIsTheirs() {
        // Jackson reads ahead past the token it cannot read to the bytes that are not text: the
        // token is still what cannot be read; a token their end cut short is theirs
        final JsonReader reader = reader(Route.ROOT, List.of("a"), false);

        final List<Read> before = readStream(reader, windows1252("{\"a\": 1} {\"a\": tru} {\"a\": 3}", ""), 2);
        final List<Read> cut = readStream(reader, windows1252("{\"a\": 1} {\"a\": tru", ""), 2);

        assertThat(before).extracting(Read::answer).containsExactly(Records.RECORD, Records.UNREADABLE);
        assertThat(before.get(1).problem()).startsWith("the JSON cannot be read at byte ").contains("tru");
        assertThat(cut).extracting(Read::answer, Read::problem).containsExactly(tuple(Records.RECORD, null),
                tuple(Records.UNREADABLE, "the content is not windows-1252 text: Input length = 1"));
    }

    @Test
    void textInAnotherEncodingLongerThanAStreamWasHeldWholeIsRead() {
        // Three hundred MiB passed over, more than the 256 MiB text in another encoding was held to
        // whole before it was decoded as it was read,
        // and the record after them read: windows-1252's ASCII is ASCII's bytes
        final List<Read> reads = readStream(reader(Route.ROOT, List.of("a"), false),
                TypedValue.Stream.over(StreamSource.forward(new Padded(bytes("{\"pad\": \""), 300L << 20,
                        bytes("\", \"a\": 1}"))))
                        .in(Encoding.WINDOWS_1252), 2);

        assertThat(reads).extracting(Read::answer, read -> read.groups()[1])
                .containsExactly(tuple(Records.RECORD, integer(1)));
    }

    @Test
    void aValueLongerThanTheLimitIsUnreadableAndOnePassedOverIsNot() {
        final String longer = "x".repeat(65);
        final JsonReader reader = readerOf(Route.ROOT, Projection.whole(List.of("a")), false, 64);

        final List<Read> read = readBoth(reader, "{\"a\": \"" + longer + "\"} {\"a\": 2}", 2);
        final List<Read> passed = readBoth(reader, "{\"pad\": \"" + longer + "\", \"a\": 1}", 2);

        assertThat(read).extracting(Read::answer).containsExactly(Records.UNREADABLE);
        assertThat(read.getFirst().problem()).contains("String value length").contains("64");
        assertThat(passed).extracting(read1 -> read1.groups()[1]).containsExactly(integer(1));
    }

    @Test
    void aRecordWhoseImageIsLongerThanTheLimitIsUnreadable() {
        final JsonReader reader = readerOf(Route.ROOT, Projection.whole(List.of("a")), true, 64);
        final String many = "1, ".repeat(30) + "1";

        final List<Read> reads = readBoth(reader, "{\"a\": [" + many + "]} {\"a\": 2}", 2);

        assertThat(reads).extracting(Read::answer).containsExactly(Records.UNREADABLE);
        assertThat(reads.getFirst().problem())
                .contains("the record's compact form is more than 64 bytes, the most a record's image holds");
    }

    @Test
    void aStreamReadPastItsStartIsUnreadableAndThenTheEnd() throws IOException {
        final StreamSource source = StreamSource.forward(new ByteArrayInputStream(bytes("xx{\"a\": 1}")));
        try (InputStream ahead = source.open(0)) {
            ahead.readNBytes(3);
        }

        final List<Read> reads = readStream(reader(Route.ROOT, List.of("a"), false),
                TypedValue.Stream.over(source).slice(2, StreamSource.UNKNOWN), 2);

        assertThat(reads).extracting(Read::answer).containsExactly(Records.UNREADABLE);
        assertThat(reads.getFirst().problem()).startsWith("the content cannot be read: ");
    }

    @Test
    void aRecordPastTwoGibibytesIsPlacedThere() {
        // Three GiB of a string passed over and a record after it, read forward and never held:
        // the record is placed past where an int could count (design 50 step 3a).
        final long padding = 3L << 30;
        final byte[] head = bytes("{\"pad\": \"");
        final byte[] tail = bytes("\", \"r\": {\"a\": 1}}");
        final InputStream input = new Padded(head, padding, tail);

        final List<Read> reads = readStream(reader(Route.parse("r"), List.of("a"), false),
                TypedValue.Stream.over(StreamSource.forward(input)), 2);

        final long at = head.length + padding + bytes("\", \"r\": ").length;
        assertThat(reads).extracting(Read::answer, Read::start, Read::end)
                .containsExactly(tuple(Records.RECORD, at, at + bytes("{\"a\": 1}").length));
        assertThat(reads.getFirst().groups()[1]).isEqualTo(integer(1));
    }

    @Test
    void aFieldIsBuiltOfThePathsReadAloneEachElementOfAListAlike() {
        // Of b, its member c whole, and of each element of its member e, f; nothing else of b, and
        // a not at all (design 51 M15)
        final Projection fields = Projection.record(List.of("a", "b"), Map.of("b", Projection.members(Map.of(
                "c", Projection.WHOLE, "e", Projection.members(Map.of("f", Projection.WHOLE))))));

        final List<Read> reads = readBoth(readerOf(Route.ROOT, fields, false),
                "{\"a\": 1, \"b\": {\"c\": {\"x\": 1}, \"d\": [1, 2], \"e\": [{\"f\": 1, \"g\": 2}, 3, {\"g\": 4}]}}"
                + " {\"b\": \"text\"}", 3);

        final TypedValue.List e = new TypedValue.List();
        e.append(map("f", integer(1)));
        e.append(integer(3));
        e.append(new TypedValue.Map());
        final TypedValue.Map b = map("c", map("x", integer(1)));
        b.put(TypedValue.of("e"), e);
        assertThat(reads).extracting(read -> read.groups()[1], read -> read.groups()[2])
                .containsExactly(tuple(null, b), tuple(null, TypedValue.of("text")));
    }

    @Test
    void aRecordsImageIsWholeHoweverLittleOfItIsBuilt() {
        final Projection fields = Projection.record(List.of("b"),
                Map.of("b", Projection.members(Map.of("c", Projection.WHOLE))));

        final List<Read> reads = readBoth(readerOf(Route.ROOT, fields, true),
                "{\"b\": {\"c\": 1, \"d\": [2]}, \"e\": 3}", 2);

        assertThat(reads.getFirst().image().asString()).isEqualTo("{\"b\":{\"c\":1,\"d\":[2]},\"e\":3}");
        assertThat(reads.getFirst().groups()[1]).isEqualTo(map("c", integer(1)));
    }

    @Test
    void aRecordWithALargeMemberNotReadAllocatesFlatAsTheMemberGrows() {
        // The gate of design 51 step 3f: b/c read, b/big passed over; built whole, b/big is built
        final JsonReader projected = readerOf(Route.ROOT, Projection.record(List.of("b"),
                Map.of("b", Projection.members(Map.of("c", Projection.WHOLE)))), false);
        final JsonReader whole = readerOf(Route.ROOT, Projection.whole(List.of("b")), false);
        final byte[] small = withBigMember(1_000);
        final byte[] large = withBigMember(100_000);
        allocated(projected, small);
        allocated(whole, small);

        final long projectedGrowth = allocated(projected, large) - allocated(projected, small);
        final long wholeGrowth = allocated(whole, large) - allocated(whole, small);

        assertThat(wholeGrowth).as("built whole").isGreaterThan(1_000_000);
        assertThat(projectedGrowth).as("built of its path").isLessThan(16_384);
    }

    // A record whose b holds c and a list of `size` strings, big
    private static byte[] withBigMember(final int size) {
        return bytes("{\"b\": {\"c\": 1, \"big\": [" + "\"abcdefgh\", ".repeat(size - 1) + "\"abcdefgh\"]}}");
    }

    // The bytes this thread allocates reading every record of data held in memory
    private static long allocated(final JsonReader reader, final byte[] data) {
        final ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        final TypedValue[] groups = new TypedValue[2];
        final long before = threads.getCurrentThreadAllocatedBytes();
        try (Records records = reader.open(data, 0, data.length)) {
            int answer;
            do {
                answer = records.next(groups);
                assertThat(answer).isNotEqualTo(Records.UNREADABLE);
            } while (answer != Records.END);
        }
        return threads.getCurrentThreadAllocatedBytes() - before;
    }

    private static TypedValue.Map map(final String key, final TypedValue value) {
        final TypedValue.Map map = new TypedValue.Map();
        map.put(TypedValue.of(key), value);
        return map;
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
        return readBoth(reader(route, fields, image), json, fields.size() + 1);
    }

    // Read in place and forward, a byte at a time, which must read the same: the reading in place
    /// A record kept as it stood is bounded as its image is (design 52 §10.10): past the limit it is
    /// unreadable where it lies, held or read forward, where it would otherwise take the heap.
    @Test
    void aRecordKeptPastTheLimitIsUnreadableWhereItLies() {
        final JsonReader reader = new JsonReader(List.of(new Pick(Route.parse("rows[*]"),
                Projection.whole(List.of("a")), false, false, false, true)), 400);

        final List<Read> reads = readBoth(reader, "{\"rows\": [{\"a\": 1}, {\"a\": 1, \"b\": 2, \"c\": 3,"
                                                  + " \"d\": 4, \"e\": 5, \"f\": 6, \"g\": 7, \"h\": 8}]}", 2);

        assertThat(reads).extracting(Read::answer).containsExactly(Records.RECORD, Records.UNREADABLE);
        assertThat(reads.get(1).problem()).isEqualTo("the JSON cannot be read at byte 20 of its content: the record"
                                                     + " as it stood is more than 400 characters, the most a record"
                                                     + " kept to copy holds");
    }

    private static List<Read> readBoth(final JsonReader reader, final String json, final int groupCount) {
        final byte[] data = bytes(json);
        final List<Read> held = readAll(reader, data, 0, data.length, groupCount);
        final List<Read> forward = readStream(reader, TypedValue.Stream.over(StreamSource.forward(
                new Trickle(new ByteArrayInputStream(data)))), groupCount);
        assertThat(forward).as("read forward, a byte at a time").usingRecursiveFieldByFieldElementComparator()
                .isEqualTo(held);
        return held;
    }

    private static List<Read> readStream(final JsonReader reader,
                                         final TypedValue.Stream stream,
                                         final int groupCount) {
        final List<Read> reads = new ArrayList<>();
        final TypedValue[] groups = new TypedValue[groupCount];
        try (Records records = reader.open(stream)) {
            int answer;
            while ((answer = records.next(groups)) != Records.END) {
                reads.add(new Read(answer, Arrays.copyOf(groups, groups.length), records.image(), records.start(),
                        records.end(), records.problem()));
            }
        }
        return reads;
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
                reads.add(new Read(answer, Arrays.copyOf(groups, groups.length), records.image(), records.start(),
                        records.end(), records.problem()));
            }
        }
        return reads;
    }

    // A reader of one route, as a format makes it of one template's pick
    private static JsonReader readerOf(final Route route, final Projection fields, final boolean image) {
        return readerOf(route, fields, image, WholeStream.LIMIT);
    }

    // A reader of one route whose text and images are capped at a limit
    private static JsonReader readerOf(final Route route, final Projection fields, final boolean image,
                                      final int limit) {
        return new JsonReader(List.of(new Pick(route, fields, image)), limit);
    }

    private static JsonReader reader(final Route route, final List<String> fields, final boolean image) {
        return readerOf(route, Projection.whole(fields), image);
    }

    // A stream of windows-1252 text with a byte between two parts that is no character in it
    private static TypedValue.Stream windows1252(final String before, final String after) {
        final byte[] head = before.getBytes(Encoding.WINDOWS_1252.charset());
        final byte[] tail = after.getBytes(Encoding.WINDOWS_1252.charset());
        final byte[] data = Arrays.copyOf(head, head.length + 1 + tail.length);
        data[head.length] = (byte) 0x81;
        System.arraycopy(tail, 0, data, head.length + 1, tail.length);
        return TypedValue.Stream.of(data, 0, data.length).in(Encoding.WINDOWS_1252);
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
    private record Read(int answer, TypedValue[] groups, TypedValue image, long start, long end, String problem) {

    }

    /// A stream that hands over a byte at a time, as a slow source may, and fails once it has
    /// handed over a given count, as a source may too.
    private static final class Trickle extends InputStream {

        private final InputStream source;
        private final long failAt;
        private long handed;

        Trickle(final InputStream source) {
            this(source, Long.MAX_VALUE);
        }

        Trickle(final InputStream source, final long failAt) {
            this.source = source;
            this.failAt = failAt;
        }

        @Override
        public int read() throws IOException {
            if (handed == failAt) {
                throw new IOException("the source failed");
            }
            final int b = source.read();
            if (b >= 0) {
                handed++;
            }
            return b;
        }

        @Override
        public int read(final byte[] buffer, final int offset, final int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            final int b = read();
            if (b < 0) {
                return -1;
            }
            buffer[offset] = (byte) b;
            return 1;
        }
    }

    /// A head, a run of `x` and a tail, made as it is read and never held.
    private static final class Padded extends InputStream {

        private final byte[] head;
        private final long padding;
        private final byte[] tail;
        private long at;

        Padded(final byte[] head, final long padding, final byte[] tail) {
            this.head = head;
            this.padding = padding;
            this.tail = tail;
        }

        @Override
        public int read() {
            final byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(final byte[] buffer, final int offset, final int length) {
            final long total = head.length + padding + tail.length;
            if (at >= total) {
                return -1;
            }
            final int n;
            if (at < head.length) {
                n = (int) Math.min(length, head.length - at);
                System.arraycopy(head, (int) at, buffer, offset, n);
            } else if (at < head.length + padding) {
                n = (int) Math.min(length, head.length + padding - at);
                Arrays.fill(buffer, offset, offset + n, (byte) 'x');
            } else {
                final int from = (int) (at - head.length - padding);
                n = Math.min(length, tail.length - from);
                System.arraycopy(tail, from, buffer, offset, n);
            }
            at += n;
            return n;
        }
    }
}
