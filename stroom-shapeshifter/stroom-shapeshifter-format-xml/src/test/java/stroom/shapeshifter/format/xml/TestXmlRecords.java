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


package stroom.shapeshifter.format.xml;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// The XML reader against the [Records] contract, case by case (design 42 §9e step 3b, rulings
/// X2–X7), as JSON's and Parquet's readers were.
class TestXmlRecords {

    @Test
    void eachDocumentsRootElementInTurnIsARecordWhenThereIsNoRoute() {
        // X4: a run of documents, one a line, each with or without its declaration
        final String input = "<r>1</r>\n<?xml version=\"1.0\"?><r>2</r>\n  <s a=\"3\"/>\n";

        final List<Read> reads = readAll(input, Route.ROOT, List.of());

        assertThat(reads).extracting(Read::answer).containsOnly(Records.RECORD);
        assertThat(reads).extracting(read -> read.groups()[0])
                .containsExactly(TypedValue.of("<r>1</r>"), TypedValue.of("<r>2</r>"), TypedValue.of("<s a=\"3\"/>"));
    }

    @Test
    void groupZeroIsTheRecordsOwnBytesWhereItLies() {
        // X5: a slice of the array the reader was opened on, so what a body hands on is placed
        final byte[] data = bytes("xx<r><e id=\"1\">é</e><e id=\"2\"/></r>yy");
        final TypedValue[] groups = new TypedValue[1];

        try (Records records = new XmlReader(Route.parse("e[*]"), List.of()).open(data, 2, data.length - 2)) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            // Placed from the region's start, 2; the image is where it lies in the array
            assertThat(records.start()).isEqualTo(3);
            assertThat(records.end()).isEqualTo(3 + "<e id=\"1\">é</e>".getBytes(StandardCharsets.UTF_8).length);
            assertThat(groups[0]).isEqualTo(TypedValue.of("<e id=\"1\">é</e>"));
            assertThat(((TypedValue.Bytes) groups[0]).readArray()).isSameAs(data);
            assertThat(((TypedValue.Bytes) groups[0]).readOffset()).isEqualTo(5);
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(groups[0]).isEqualTo(TypedValue.of("<e id=\"2\"/>"));
            assertThat(records.next(groups)).isEqualTo(Records.END);
        }
    }

    @Test
    void theRouteStartsAtTheRootElementAndGoesIntoChildrenByName() {
        final String events = "<Events><Event><System><EventID>1</EventID></System></Event>"
                              + "<Other/><Event><System><EventID>2</EventID></System></Event></Events>";

        assertThat(groupZeros(events, "Event[*].System")).containsExactly("<System><EventID>1</EventID></System>",
                "<System><EventID>2</EventID></System>");
        assertThat(groupZeros(events, "Event[*].System.EventID"))
                .containsExactly("<EventID>1</EventID>", "<EventID>2</EventID>");
        assertThat(groupZeros(events, "Event[1].System")).containsExactly("<System><EventID>2</EventID></System>");
        assertThat(groupZeros(events, "Missing[*]")).isEmpty();
    }

    @Test
    void overOneElementStarAndZeroAreThatElementAndAnyOtherIndexNothing() {
        // X3: one child of a name is a list of one to the steps over a list
        final String one = "<r><only>x</only></r>";

        assertThat(groupZeros(one, "only[*]")).containsExactly("<only>x</only>");
        assertThat(groupZeros(one, "only[0]")).containsExactly("<only>x</only>");
        assertThat(groupZeros(one, "only[1]")).isEmpty();
        assertThat(groupZeros(one, "[*]")).containsExactly(one);
        assertThat(groupZeros(one, "[0].only")).containsExactly("<only>x</only>");
        assertThat(groupZeros(one, "[1]")).isEmpty();
        assertThat(groupZeros(one, "only[*][0][*]")).containsExactly("<only>x</only>");
    }

    @Test
    void aNameStepOverARepeatedElementGoesIntoEach() {
        // The stream's decision (§9e 3b): which children repeat is known only at their parent's end
        final String two = "<r><e><v>1</v></e><e><v>2</v></e></r>";

        assertThat(groupZeros(two, "e.v")).containsExactly("<v>1</v>", "<v>2</v>");
        assertThat(groupZeros(two, "e")).containsExactly("<e><v>1</v></e>", "<e><v>2</v></e>");
    }

    @Test
    void anAttributeOrTheTextIsARecordOfTextAlonePlacedAtItsElement() {
        final String input = "<r><p Name=\"a\"/><p/><p Name=\"b\">t<i/></p></r>";

        final List<Read> names = readAll(input, Route.parse("p[*].@Name"), List.of());
        final List<Read> texts = readAll(input, Route.parse("p[*].#text"), List.of());

        assertThat(names).extracting(read -> read.groups()[0]).containsExactly(TypedValue.of("a"), TypedValue.of("b"));
        assertThat(names.get(0).start()).isEqualTo(3);
        assertThat(names.get(0).end()).isEqualTo(3 + "<p Name=\"a\"/>".length());
        assertThat(texts).extracting(read -> read.groups()[0]).containsExactly(TypedValue.of("t"));
        // An element's own text, its runs joined round children whose own text is theirs
        assertThat(groupZeros("<w>a<c>inner<d>deep</d></c>b</w>", "#text")).containsExactly("ab");
        assertThat(groupZeros("<w>\n  <c>inner</c>\n</w>", "#text")).isEmpty();
        assertThat(groupZeros(input, "p[*].@Name.x")).isEmpty();
        assertThat(groupZeros(input, "p[*].@Name[1]")).isEmpty();
    }

    @Test
    void anAttributeIsAMemberNamedWithAnAtAndAChildByItsName() {
        final Read read = readAll("<e id=\"7\" kind=\"x\"><name>Ann</name><age>30</age><skip><deep/></skip></e>",
                Route.ROOT, List.of("@id", "name", "age", "missing")).get(0);

        assertThat(read.groups()).containsExactly(
                TypedValue.of("<e id=\"7\" kind=\"x\"><name>Ann</name><age>30</age><skip><deep/></skip></e>"),
                TypedValue.of("7"), TypedValue.of("Ann"), TypedValue.of("30"), null);
    }

    @Test
    void aStructuredFieldIsAMapFilledAllTheWayDownAndARepeatedNameAList() {
        // X2: every value is text; a child repeated among its siblings is a list, one is the value
        final Read read = readAll("<e><a x=\"1\"><b>p</b><b>q</b><c/></a><a>second</a><one><k>v</k></one></e>",
                Route.ROOT, List.of("a", "one")).get(0);

        final TypedValue.List bs = new TypedValue.List();
        bs.append(TypedValue.of("p"));
        bs.append(TypedValue.of("q"));
        final TypedValue.Map first = new TypedValue.Map();
        first.put(TypedValue.of("@x"), TypedValue.of("1"));
        first.put(TypedValue.of("b"), bs);
        first.put(TypedValue.of("c"), TypedValue.of(""));
        final TypedValue.List as = new TypedValue.List();
        as.append(first);
        as.append(TypedValue.of("second"));
        final TypedValue.Map one = new TypedValue.Map();
        one.put(TypedValue.of("k"), TypedValue.of("v"));

        assertThat(read.groups()[1]).isEqualTo(as);
        assertThat(read.groups()[2]).isEqualTo(one);
    }

    @Test
    void theTextBesideChildrenOrAttributesIsHashTextAndLayoutIsNot() {
        final Read windows = readAll("<EventData>\n  <Data Name=\"User\">bob</Data>\n  <Data Name=\"Empty\"/>\n"
                                     + "</EventData>", Route.ROOT, List.of("Data", "#text")).get(0);
        final Read mixed = readAll("<p>Hello <b>you</b> there</p>", Route.ROOT, List.of("#text", "b")).get(0);
        final Read leaf = readAll("<p>just text</p>", Route.ROOT, List.of("#text")).get(0);

        final TypedValue.Map bob = new TypedValue.Map();
        bob.put(TypedValue.of("@Name"), TypedValue.of("User"));
        bob.put(TypedValue.of("#text"), TypedValue.of("bob"));
        final TypedValue.Map empty = new TypedValue.Map();
        empty.put(TypedValue.of("@Name"), TypedValue.of("Empty"));
        final TypedValue.List data = new TypedValue.List();
        data.append(bob);
        data.append(empty);

        assertThat(windows.groups()[1]).isEqualTo(data);
        assertThat(windows.groups()[2]).as("only the layout between children").isNull();
        // Runs joined; the child's own text is its own
        assertThat(mixed.groups()).containsExactly(TypedValue.of("<p>Hello <b>you</b> there</p>"),
                TypedValue.of("Hello  there"), TypedValue.of("you"));
        // An element with neither children nor attributes is its text, so has no #text member
        assertThat(leaf.groups()[1]).isNull();
    }

    @Test
    void aSpaceThatIsNoXmlWhitespaceIsTextBesideChildren() {
        // 3b's review: XML's whitespace is a space, tab, carriage return and line feed alone
        final Read read = readAll("<e><a/>\u3000<b/>\u2003</e>", Route.ROOT, List.of("#text")).get(0);
        final Read layout = readAll("<e>\n\t<a/>\r\n <b/></e>", Route.ROOT, List.of("#text")).get(0);

        assertThat(read.groups()[1]).isEqualTo(TypedValue.of("\u3000\u2003"));
        assertThat(layout.groups()[1]).isNull();
    }

    @Test
    void anAttributeTwoNamespacesShareALocalNameIsTheLastWhereverItIsRead() {
        // 3c's review: reached by the route it was the first, read as a field the last
        final String input = "<E xmlns:x=\"urn:x\" x:type=\"a\" type=\"b\"/>";

        assertThat(readAll(input, Route.parse("@type"), List.of()).get(0).groups()[0]).isEqualTo(TypedValue.of("b"));
        assertThat(readAll(input, Route.ROOT, List.of("@type")).get(0).groups()[1]).isEqualTo(TypedValue.of("b"));
    }

    @Test
    void cdataAndEntitiesAreTheTextTheyStandForAndCommentsAreNothing() {
        final Read read = readAll("<r><v><![CDATA[a<b]]> &amp; &#x41;<!-- not text --><?pi x?>!</v></r>",
                Route.ROOT, List.of("v")).get(0);

        assertThat(read.groups()[1]).isEqualTo(TypedValue.of("a<b & A!"));
    }

    @Test
    void aNameIsItsLocalNameWhateverItsPrefixOrNamespace() {
        // X7: win_sec_xml's events are in a default namespace, and a prefix is not part of a name
        final String input = "<Events xmlns=\"http://schemas.microsoft.com/win/2004/08/events/event\">"
                             + "<ev:Event xmlns:ev=\"urn:x\" ev:id=\"1\"><System>s</System></ev:Event></Events>";

        final Read read = readAll(input, Route.parse("Event[*]"), List.of("@id", "System")).get(0);

        assertThat(read.groups()).containsExactly(
                TypedValue.of("<ev:Event xmlns:ev=\"urn:x\" ev:id=\"1\"><System>s</System></ev:Event>"),
                TypedValue.of("1"), TypedValue.of("s"));
    }

    @Test
    void theDeclarationsEncodingIsNotObeyedForTheTextIsUtf8() {
        // X6: the feed's encoding decoded it; a declaration naming another is not an error
        final Read read = readAll("<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><r><v>é</v></r>",
                Route.ROOT, List.of("v")).get(0);

        assertThat(read.groups()[1]).isEqualTo(TypedValue.of("é"));
    }

    @Test
    void aByteOrderMarkIsPassedOverAndTheRecordPlacedAfterIt() {
        final byte[] data = bytes("﻿<r>x</r>");

        final List<Read> reads = readAll(new XmlReader(Route.ROOT, List.of()), data, 0, data.length, 1);

        assertThat(reads).extracting(Read::answer, Read::start, Read::end)
                .containsExactly(tuple(Records.RECORD, 3L, 11L));
    }

    @Test
    void bytesThatAreNoUtf8AreUnreadableOnceWhereTheyLieAndThenTheEnd() {
        final byte[] data = {'<', 'r', '>', (byte) 0xC3, '(', '<', '/', 'r', '>'};

        final List<Read> reads = readAll(new XmlReader(Route.ROOT, List.of("x")), data, 0, data.length, 2);

        assertThat(reads).extracting(Read::answer, Read::start).containsExactly(tuple(Records.UNREADABLE, 3L));
        assertThat(reads.get(0).problem()).isEqualTo("the XML cannot be read at byte 3 of its content (line 1, "
                                                     + "character 4 of the line): its bytes are not UTF-8, which XML "
                                                     + "is read as here");
    }

    @Test
    void theRecordsBeforeAByteThatIsNoUtf8AreReadEveryOne() {
        // 3b's review: a decoder refuses all it holds at once, the records before the fault with it
        final String before = "<r>\n" + "<e>ok</e>\n".repeat(2000);
        final byte[] good = bytes(before);
        final byte[] data = Arrays.copyOf(good, good.length + bytes("<e>x</e></r>").length);
        System.arraycopy(bytes("<e>x</e></r>"), 0, data, good.length, data.length - good.length);
        data[good.length + 3] = (byte) 0xFF;

        final List<Read> reads = readAll(new XmlReader(Route.parse("e"), List.of()), data, 0, data.length, 1);

        assertThat(reads).hasSize(2001);
        assertThat(reads.subList(0, 2000)).extracting(Read::answer).containsOnly(Records.RECORD);
        assertThat(reads.get(2000).answer()).isEqualTo(Records.UNREADABLE);
        assertThat(reads.get(2000).start()).isEqualTo(good.length + 3);
        assertThat(reads.get(2000).problem()).startsWith("the XML cannot be read at byte " + (good.length + 3)
                                                         + " of its content (line 2002, character 4 of the line)");
    }

    @Test
    void aDocumentItCannotReadIsUnreadableOnceWithWhereAndThenTheEnd() {
        final List<Read> reads = readAll("<r><e>1</e></r>\n<r><e>2</f></r>\n<r><e>3</e></r>",
                Route.parse("e"), List.of());

        assertThat(reads).extracting(Read::answer).containsExactly(Records.RECORD, Records.UNREADABLE);
        // Woodstox's place, in its content's bytes and the line's characters, without its own account
        assertThat(reads.get(1).problem()).isEqualTo("the XML cannot be read at byte 25 of its content (line 2, "
                                                     + "character 10 of the line): Unexpected close tag </f>; "
                                                     + "expected </e>.");
        assertThat(reads.get(1).start()).isEqualTo(25);
        assertThat(reads.get(1).end()).isEqualTo(25);
    }

    @Test
    void aDocumentTypeIsRefusedBeforeAnythingItDeclaresIsExpanded() {
        // Hardened as Stroom's SAX factory is: no entity expanded, nothing fetched
        final List<Read> local = readAll("<!DOCTYPE r [<!ENTITY e \"boom\">]><r>&e;</r>", Route.ROOT, List.of());
        final List<Read> external = readAll("<!DOCTYPE r SYSTEM \"file:///etc/passwd\"><r/>", Route.ROOT, List.of());

        assertThat(local).extracting(Read::answer).containsExactly(Records.UNREADABLE);
        assertThat(local.get(0).problem()).contains("it declares a document type, which is never read");
        assertThat(external).extracting(Read::answer).containsExactly(Records.UNREADABLE);
        assertThat(readAll("<r>&e;</r>", Route.ROOT, List.of()).get(0).problem())
                .contains("Undeclared general entity \"e\"");
    }

    @Test
    void aDocumentNestedDeeperThanTheBoundIsUnreadable() {
        final String deep = "<a>".repeat(XmlReader.MAX_DEPTH + 1) + "</a>".repeat(XmlReader.MAX_DEPTH + 1);
        final String atTheBound = "<a>".repeat(XmlReader.MAX_DEPTH) + "</a>".repeat(XmlReader.MAX_DEPTH);

        assertThat(readAll(deep, Route.ROOT, List.of("a"))).extracting(Read::answer)
                .containsExactly(Records.UNREADABLE);
        assertThat(readAll(atTheBound, Route.ROOT, List.of("a"))).extracting(Read::answer)
                .containsExactly(Records.RECORD);
    }

    @Test
    void anEmptyRegionHasNoRecords() {
        assertThat(readAll("", Route.ROOT, List.of())).isEmpty();
        assertThat(readAll(" \n\t ", Route.ROOT, List.of())).isEmpty();
        assertThat(readAll("<!-- nothing --><?pi?>", Route.ROOT, List.of())).isEmpty();
        assertThat(readAll("<r/>\n<!-- after -->\n", Route.ROOT, List.of())).hasSize(1);
        assertThat(readAll("<r/>\n<!-- after -->\n<?pi x?>  \n", Route.ROOT, List.of())).hasSize(1);
    }

    @Test
    void aByteThatIsNoUtf8InCdataOrAnEntityIsThatByteNotWhatWoodstoxMakesOfTheCut() {
        // 3c's review: cut at the byte, CDATA ran out lazily and an entity lost its semicolon
        assertThat(notUtf8("<Events><Event><User><![CDATA[caf", "]]></User></Event></Events>", "Event", "User"))
                .isEqualTo("the XML cannot be read at byte 33 of its content (line 1, character 34 of the line): "
                           + "its bytes are not UTF-8, which XML is read as here");
        assertThat(notUtf8("<r><v>&am", ";</v></r>", "v", "v")).contains("at byte 9 ").contains("not UTF-8");
        assertThat(notUtf8("<r><v a=\"caf", "\"/></r>", "v", "@a")).contains("at byte 12 ").contains("not UTF-8");
        assertThat(notUtf8("<r><v>caf", "</v></r>", "v", "v")).contains("at byte 9 ").contains("not UTF-8");
        // A fault of its own before the byte's markup is still its own
        assertThat(notUtf8("<r><e>1</f>", "</r>", "e", "e")).contains("Unexpected close tag </f>");
    }

    @Test
    void aDocumentCutShortAnywhereIsUnreadableNotTheEndOfTheDocuments() {
        // 3b's review: cut short before its root element's start tag was whole, it ended in silence
        assertThat(answers("<r><e>")).containsExactly(Records.UNREADABLE);
        assertThat(answers("<Event")).containsExactly(Records.UNREADABLE);
        assertThat(answers("<a x='1")).containsExactly(Records.UNREADABLE);
        assertThat(answers("<?xml version='1.0'")).containsExactly(Records.UNREADABLE);
        assertThat(answers("<a/><b")).containsExactly(Records.RECORD, Records.UNREADABLE);
        assertThat(answers("<a/>\n<!-- c")).containsExactly(Records.RECORD, Records.UNREADABLE);
        assertThat(answers("<a/><!-- a >")).containsExactly(Records.RECORD, Records.UNREADABLE);
        assertThat(answers("<a/><?pi")).containsExactly(Records.RECORD, Records.UNREADABLE);
        assertThat(answers("<a/><")).containsExactly(Records.RECORD, Records.UNREADABLE);
    }

    @Test
    void whereTheInputRanOutItsCharacterIsCountedFromOneAsElsewhere() {
        // 3b's review: Woodstox counts a column from 0 where its input ran out
        assertThat(readAll("<r><e>", Route.ROOT, List.of()).get(0).problem())
                .startsWith("the XML cannot be read at byte 6 of its content (line 1, character 7 of the line): ");
        assertThat(readAll("<r>\n  <é>", Route.ROOT, List.of()).get(0).problem())
                .startsWith("the XML cannot be read at byte 10 of its content (line 2, character 6 of the line): ");
    }

    @Test
    void theArrayIsClearedOfWhatTheLastRecordFilled() {
        final List<Read> reads = readAll("<r a=\"1\" b=\"2\"/><r b=\"3\"/>", Route.ROOT, List.of("@a", "@b"));

        assertThat(reads.get(1).groups()).containsExactly(TypedValue.of("<r b=\"3\"/>"), null, TypedValue.of("3"));
    }

    @Test
    void eachOpenIsAReadingOfItsOwn() {
        final XmlReader reader = new XmlReader(Route.parse("u[*]"), List.of("@n"));
        final byte[] outer = bytes("<r><u n=\"a\"/><u n=\"b\"/></r>");
        final byte[] inner = bytes("<r><u n=\"x\"/></r>");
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
        assertThat(first.start()).isEqualTo(13);
        assertThat(first.next(groups)).isEqualTo(Records.END);
        first.close();
    }

    @Test
    void aCharacterOutsideTheBasicPlaneIsCountedAsTheTwoJavaCountsAndTheFourBytesItIs() {
        final byte[] data = bytes("<r><e>😀</e><e>x</e></r>");

        final List<Read> reads = readAll(new XmlReader(Route.parse("e[*]"), List.of()), data, 0, data.length, 1);

        assertThat(reads).extracting(Read::start, Read::end).containsExactly(tuple(3L, 3L + 3 + 4 + 4),
                tuple(14L, 22L));
        assertThat(reads.get(1).groups()[0]).isEqualTo(TypedValue.of("<e>x</e>"));
    }

    // The last answer's problem, for the text before and after a byte that is no UTF-8
    private static String notUtf8(final String before, final String after, final String route, final String field) {
        final byte[] head = bytes(before);
        final byte[] tail = bytes(after);
        final byte[] data = new byte[head.length + 1 + tail.length];
        System.arraycopy(head, 0, data, 0, head.length);
        data[head.length] = (byte) 0xE9;
        System.arraycopy(tail, 0, data, head.length + 1, tail.length);
        final List<Read> reads = readAll(new XmlReader(Route.parse(route), List.of(field)), data, 0, data.length, 2);
        return reads.get(reads.size() - 1).problem();
    }

    private static List<Integer> answers(final String xml) {
        return readAll(xml, Route.ROOT, List.of()).stream().map(Read::answer).toList();
    }

    private static List<String> groupZeros(final String xml, final String route) {
        return readAll(xml, Route.parse(route), List.of()).stream()
                .map(read -> read.groups()[0].asString())
                .toList();
    }

    private static List<Read> readAll(final String xml, final Route route, final List<String> fields) {
        final byte[] data = bytes(xml);
        return readAll(new XmlReader(route, fields), data, 0, data.length, fields.size() + 1);
    }

    private static List<Read> readAll(final XmlReader reader,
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

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static org.assertj.core.groups.Tuple tuple(final Object... values) {
        return org.assertj.core.groups.Tuple.tuple(values);
    }

    /// One answer of [Records#next], and what came with it.
    private record Read(int answer, TypedValue[] groups, long start, long end, String problem) {

    }
}
