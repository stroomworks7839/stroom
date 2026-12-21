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
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.api.Pick;
import stroom.shapeshifter.format.api.Projection;
import stroom.shapeshifter.format.api.RecordReader;
import stroom.shapeshifter.format.api.Records;
import stroom.shapeshifter.format.api.Verbatim;
import stroom.shapeshifter.format.api.WholeStream;

import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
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

/// The XML reader against the [Records] contract, case by case (design 42 §9e step 3b, rulings
/// X2–X7), as JSON's and Parquet's readers were. Each case is read twice, in place and forward
/// from a stream that hands over a byte at a time (design 50 step 3c), and the two readings must be
/// the same, a held record's image a slice and a forward one's a copy of the same bytes.
class TestXmlRecords {

    @Test
    void eachDocumentsRootElementInTurnIsARecordWhenThereIsNoRoute() {
        // X4: a run of documents, one a line, each with or without its declaration
        final String input = "<r>1</r>\n<?xml version=\"1.0\"?><r>2</r>\n  <s a=\"3\"/>\n";

        final List<Read> reads = readAll(input, Route.ROOT, List.of());

        assertThat(reads).extracting(Read::answer).containsOnly(Records.RECORD);
        assertThat(reads).extracting(read -> read.image())
                .containsExactly(TypedValue.of("<r>1</r>"), TypedValue.of("<r>2</r>"), TypedValue.of("<s a=\"3\"/>"));
    }

    @Test
    void anImageIsTheRecordsOwnBytesWhereItLies() {
        // X5: a slice of the array the reader was opened on, so what a body hands on is placed
        final byte[] data = bytes("xx<r><e id=\"1\">é</e><e id=\"2\"/></r>yy");
        final TypedValue[] groups = new TypedValue[1];

        try (Records records = readerOf(Route.parse("e[*]"), fields(), true).open(data, 2, data.length - 2)) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            // Placed from the region's start, 2; the image is where it lies in the array
            assertThat(records.start()).isEqualTo(3);
            assertThat(records.end()).isEqualTo(3 + "<e id=\"1\">é</e>".getBytes(StandardCharsets.UTF_8).length);
            assertThat(records.image()).isEqualTo(TypedValue.of("<e id=\"1\">é</e>"));
            assertThat(((TypedValue.Bytes) records.image()).readArray()).isSameAs(data);
            assertThat(((TypedValue.Bytes) records.image()).readOffset()).isEqualTo(5);
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(records.image()).isEqualTo(TypedValue.of("<e id=\"2\"/>"));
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

        assertThat(names).extracting(read -> read.image()).containsExactly(TypedValue.of("a"), TypedValue.of("b"));
        assertThat(names.get(0).start()).isEqualTo(3);
        assertThat(names.get(0).end()).isEqualTo(3 + "<p Name=\"a\"/>".length());
        assertThat(texts).extracting(read -> read.image()).containsExactly(TypedValue.of("t"));
        // An element's own text, its runs joined round children whose own text is theirs
        assertThat(groupZeros("<w>a<c>inner<d>deep</d></c>b</w>", "#text")).containsExactly("ab");
        assertThat(groupZeros("<w>\n  <c>inner</c>\n</w>", "#text")).isEmpty();
        assertThat(groupZeros(input, "p[*].@Name.x")).isEmpty();
        assertThat(groupZeros(input, "p[*].@Name[1]")).isEmpty();
    }

    /// The item a `for-each` walks (design 51 M16): the root element, built whole as group 1 as its
    /// value is (X2), every attribute and child, a repeated child a list.
    @Test
    void theItemIsTheRootElementBuiltWhole() {
        final String input = "<r id=\"7\"><b>one</b><b>two</b><c><d>x</d></c></r>";
        final XmlReader reader = new XmlReader(List.of(Pick.items(Route.ROOT)), WholeStream.LIMIT);

        final List<Read> reads = readAll(reader, bytes(input), 0, input.length(), 2);

        final TypedValue.List bs = new TypedValue.List();
        bs.append(TypedValue.of("one"));
        bs.append(TypedValue.of("two"));
        final TypedValue.Map c = new TypedValue.Map();
        c.put(TypedValue.of("d"), TypedValue.of("x"));
        final TypedValue.Map whole = new TypedValue.Map();
        whole.put(TypedValue.of("@id"), TypedValue.of("7"));
        whole.put(TypedValue.of("b"), bs);
        whole.put(TypedValue.of("c"), c);
        assertThat(reads).singleElement().satisfies(read -> {
            assertThat(read.answer()).isEqualTo(Records.RECORD);
            assertThat(read.groups()[1]).isEqualTo(whole);
        });
        assertThat(new XmlFormat().item()).isEqualTo("element");
    }

    @Test
    void routesWalkedAtOnceAnswerEachRecordByItsPickInTheDocumentsOrder() {
        // design 51 step 4b2: a name with no index is each element of it, as one route reads it alone
        final String input = "<doc><item><sku>a</sku></item><head><id>h</id></head><item><sku>b</sku></item></doc>";
        final XmlReader reader = new XmlReader(List.of(
                new Pick(Route.parse("item"), Projection.whole(List.of("x", "sku")), true),
                new Pick(Route.parse("head"), Projection.whole(List.of("id")), true)), WholeStream.LIMIT);

        final List<Read> reads = readAll(reader, bytes(input), 0, input.length(), 3);

        assertThat(reads).extracting(Read::answer).containsExactly(0, 1, 0);
        assertThat(reads).extracting(read -> read.groups()[1], read -> read.groups()[2]).containsExactly(
                tuple(null, TypedValue.of("a")), tuple(TypedValue.of("h"), null), tuple(null, TypedValue.of("b")));
        assertThat(reads.get(1).image().asString()).isEqualTo("<head><id>h</id></head>");
    }

    /// Group 0 is the record itself where its pick reads it (design 52 F3): the element built whole,
    /// a map marked as an element's, as a value handed on is, its fields its members; its text is
    /// its image, where the pick reads that too. An element of text alone is that text, and its one
    /// field, `#text`.
    @Test
    void aPickThatReadsItsRecordIsGivenItWholeAsGroupZero() {
        final String input = "<doc><e id=\"1\"><name>Ann</name><skip><deep/></skip></e><e>bob</e></doc>";
        final XmlReader reader = new XmlReader(List.of(new Pick(Route.parse("e"),
                Projection.whole(List.of("@id", "name", "#text")), true, true, false, false)), WholeStream.LIMIT);

        final List<Read> reads = readAll(reader, bytes(input), 0, input.length(), 4);

        final TypedValue.Map first = new TypedValue.Map();
        first.put(TypedValue.of("@id"), TypedValue.of("1"));
        first.put(TypedValue.of("name"), TypedValue.of("Ann"));
        first.put(TypedValue.of("skip"), map("deep", TypedValue.of("")));
        assertThat(reads).hasSize(2);
        assertThat(reads.get(0).groups()).containsExactly(first, TypedValue.of("1"), TypedValue.of("Ann"), null);
        assertThat(((TypedValue.Map) reads.get(0).groups()[0]).isElement()).isTrue();
        assertThat(reads.get(0).image())
                .isEqualTo(TypedValue.of("<e id=\"1\"><name>Ann</name><skip><deep/></skip></e>"));
        assertThat(reads.get(1).groups()).containsExactly(TypedValue.of("bob"), null, null, TypedValue.of("bob"));
        assertThat(reads.get(1).image()).isEqualTo(TypedValue.of("<e>bob</e>"));
    }

    /// A pick whose templates ask for children keeps the order each element's children came in, one
    /// name per child, in every element of its records, an attribute or the text no child (design 52
    /// G3); a pick that does not keeps none.
    @Test
    void aPickAskingForChildrenKeepsTheOrderTheyCameIn() {
        final String input = "<doc><m id=\"1\"><to>a</to><cc><x/><y/><x/></cc><to>c</to>t</m></doc>";
        final TypedValue to = TypedValue.of("to");
        final TypedValue x = TypedValue.of("x");

        final TypedValue.Map ordered = (TypedValue.Map) readAll(new XmlReader(List.of(new Pick(Route.parse("m"),
                Projection.whole(List.of()), true, true, false, false, true)), WholeStream.LIMIT), bytes(input), 0,
                input.length(), 1).getFirst().groups()[0];

        assertThat(ordered.order()).containsExactly(to, TypedValue.of("cc"), to);
        assertThat(((TypedValue.Map) ordered.get(TypedValue.of("cc"))).order())
                .containsExactly(x, TypedValue.of("y"), x);

        final TypedValue.Map unordered = (TypedValue.Map) readAll(new XmlReader(List.of(new Pick(Route.parse("m"),
                Projection.whole(List.of()), true, true, false, false)), WholeStream.LIMIT), bytes(input), 0,
                input.length(), 1).getFirst().groups()[0];

        assertThat(unordered).isEqualTo(ordered);
        assertThat(unordered.order()).isNull();
    }

    /// A pick that copies keeps its record as it stood (design 52 §10.2), whatever its fields read of
    /// it: children of different names in their order, the text between them, a comment, an
    /// instruction, CDATA as text, and every binding in scope where it stood, a child's own among them.
    @Test
    void aPickThatCopiesKeepsItsRecordAsItStood() {
        final String input = "<doc xmlns=\"urn:d\" xmlns:x=\"urn:x\"><e id=\"1\" x:k=\"v\">a<b>1</b><!--c-->"
                             + "<c xmlns:x=\"urn:x2\"/>t<?p d?><b>2</b><![CDATA[<z>]]></e><e id=\"2\"/></doc>";
        final XmlReader reader = new XmlReader(List.of(new Pick(Route.parse("e"),
                Projection.whole(List.of("@id")), false, true, false, true)), WholeStream.LIMIT);

        final List<Read> reads = readAll(reader, bytes(input), 0, input.length(), 2);

        assertThat(reads).extracting(read -> read.groups()[1]).containsExactly(TypedValue.of("1"), TypedValue.of("2"));
        assertThat(reads).extracting(Read::copied).containsExactly(
                "<w><e xmlns=\"urn:d\" xmlns:x=\"urn:x\" id=\"1\" x:k=\"v\">a<b>1</b><!--c--><c xmlns:x=\"urn:x2\"/>t"
                + "<?p d?><b>2</b>&lt;z&gt;</e></w>",
                "<w><e xmlns=\"urn:d\" xmlns:x=\"urn:x\" id=\"2\"/></w>");
    }

    /// `xml` is bound by the specification, so an attribute in it is copied without a declaration.
    @Test
    void anAttributeInTheXmlNamespaceIsCopiedWithoutADeclaration() {
        final String input = "<r><p xml:lang=\"en\"/></r>";
        final XmlReader reader = new XmlReader(List.of(new Pick(Route.parse("p.@lang"),
                Projection.whole(List.of()), false, true, false, true)), WholeStream.LIMIT);

        assertThat(readAll(reader, bytes(input), 0, input.length(), 1)).extracting(Read::copied)
                .containsExactly("<w xml:lang=\"en\"/>");
    }

    /// What a record kept is its own: a reading that answers anything else has nothing kept, so
    /// a record cut short is not copied as the one before it.
    @Test
    void nothingIsKeptOnceTheRecordsAreUnreadableOrEnded() {
        final byte[] data = bytes("<doc><e>1</e><e>2");
        final XmlReader reader = new XmlReader(List.of(new Pick(Route.parse("e"),
                Projection.whole(List.of()), false, true, false, true)), WholeStream.LIMIT);
        final TypedValue[] groups = new TypedValue[1];

        try (Records records = reader.open(data, 0, data.length)) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(records.verbatim()).isNotNull();
            assertThat(records.next(groups)).isEqualTo(Records.UNREADABLE);
            assertThat(records.verbatim()).isNull();
            assertThat(records.next(groups)).isEqualTo(Records.END);
            assertThat(records.verbatim()).isNull();
        }
    }

    /// A record read whole and copied is read once, both from the same events.
    @Test
    void aRecordReadWholeIsCopiedToo() {
        final String input = "<doc><e><n>Ann</n><!--c--></e></doc>";
        final XmlReader reader = new XmlReader(List.of(new Pick(Route.parse("e"),
                Projection.whole(List.of("n")), true, true, false, true)), WholeStream.LIMIT);

        final List<Read> reads = readAll(reader, bytes(input), 0, input.length(), 2);

        assertThat(reads.getFirst().groups()).containsExactly(map("n", TypedValue.of("Ann")), TypedValue.of("Ann"));
        assertThat(reads.getFirst().copied()).isEqualTo("<w><e><n>Ann</n><!--c--></e></w>");
    }

    /// An attribute is copied with its prefix's binding, onto the element it is copied into; a text
    /// is copied as text. The root element copied has nothing around it to inherit.
    @Test
    void attributesTextsAndTheRootAreCopiedToo() {
        final String input = "<r xmlns:x=\"urn:x\"><p x:k=\"v\">t</p></r>";
        final XmlReader reader = new XmlReader(List.of(
                new Pick(Route.parse("p.@k"), Projection.whole(List.of()), false, true, false, true),
                new Pick(Route.parse("p.#text"), Projection.whole(List.of()), false, true, false, true)),
                WholeStream.LIMIT);

        assertThat(readAll(reader, bytes(input), 0, input.length(), 1)).extracting(Read::copied)
                .containsExactly("<w xmlns:x=\"urn:x\" x:k=\"v\"/>", "<w>t</w>");

        final XmlReader root = new XmlReader(List.of(new Pick(Route.ROOT, Projection.whole(List.of()), false, true,
                false, true)), WholeStream.LIMIT);
        assertThat(readAll(root, bytes(input), 0, input.length(), 1)).extracting(Read::copied)
                .containsExactly("<w><r xmlns:x=\"urn:x\"><p x:k=\"v\">t</p></r></w>");
    }

    /// Only a pick that copies keeps its records' events: another, in the same reading, keeps none.
    @Test
    void aPickThatDoesNotCopyKeepsNothing() {
        final String input = "<doc><a>1</a><b>2</b></doc>";
        final XmlReader reader = new XmlReader(List.of(
                new Pick(Route.parse("a"), Projection.whole(List.of()), false, true, false, true),
                new Pick(Route.parse("b"), Projection.whole(List.of()), true)), WholeStream.LIMIT);

        assertThat(readAll(reader, bytes(input), 0, input.length(), 1)).extracting(Read::copied)
                .containsExactly("<w><a>1</a></w>", null);
    }

    /// A pick that does not read its record is given none, only the fields it reads.
    @Test
    void aPickThatReadsNoRecordIsGivenNone() {
        final List<Read> reads = readAll("<doc><e id=\"1\"><name>Ann</name></e></doc>", Route.parse("e"),
                List.of("@id"));

        assertThat(reads.getFirst().groups()).containsExactly(null, TypedValue.of("1"));
    }

    @Test
    void anElementsAttributesAreRecordsBeforeWhatLiesInsideIt() {
        final String input = "<r><p id=\"1\" k=\"x\"><v>a</v><v>b</v></p><p k=\"y\"/></r>";
        final XmlReader reader = new XmlReader(List.of(
                new Pick(Route.parse("p.@id"), Projection.whole(List.of()), false),
                new Pick(Route.parse("p.v"), Projection.whole(List.of()), true),
                new Pick(Route.parse("p.@k"), Projection.whole(List.of()), false)), WholeStream.LIMIT);

        final List<Read> reads = readAll(reader, bytes(input), 0, input.length(), 1);

        assertThat(reads).extracting(Read::answer, read -> read.image().asString()).containsExactly(
                tuple(0, "1"), tuple(2, "x"), tuple(1, "<v>a</v>"), tuple(1, "<v>b</v>"), tuple(2, "y"));
        // An attribute lies in its start tag where the walk goes on into its element
        assertThat(reads.get(0).start()).isEqualTo(3);
        assertThat(reads.get(0).end()).isEqualTo(3 + "<p id=\"1\" k=\"x\">".length());
    }

    @Test
    void anElementsAttributesComeInTheOrderItsStartTagHoldsThemNotTheRoutes() {
        final String input = "<r><e a=\"1\" b=\"2\"/><e b=\"3\" a=\"4\"/></r>";
        final XmlReader reader = new XmlReader(List.of(
                new Pick(Route.parse("e.@b"), Projection.whole(List.of()), false),
                new Pick(Route.parse("e.@a"), Projection.whole(List.of()), false)), WholeStream.LIMIT);

        assertThat(readAll(reader, bytes(input), 0, input.length(), 1))
                .extracting(Read::answer, read -> read.image().asString())
                .containsExactly(tuple(1, "1"), tuple(0, "2"), tuple(0, "3"), tuple(1, "4"));
    }

    @Test
    void anAttributeWhoseLocalNameTwoNamespacesShareIsOneRecordTheLast() {
        final String input = "<r xmlns:x=\"urn:x\"><e x:a=\"1\" a=\"2\" b=\"3\"/></r>";
        final XmlReader reader = new XmlReader(List.of(
                new Pick(Route.parse("e.@a"), Projection.whole(List.of()), false),
                new Pick(Route.parse("e.@b"), Projection.whole(List.of()), false)), WholeStream.LIMIT);

        assertThat(readAll(reader, bytes(input), 0, input.length(), 1))
                .extracting(Read::answer, read -> read.image().asString())
                .containsExactly(tuple(0, "2"), tuple(1, "3"));
    }

    @Test
    void anElementsAttributeAndItsTextAreReadAtOnce() {
        final String input = "<r><p id=\"1\">t</p></r>";
        final XmlReader reader = new XmlReader(List.of(
                new Pick(Route.parse("p.#text"), Projection.whole(List.of()), false),
                new Pick(Route.parse("p.@id"), Projection.whole(List.of()), false)), WholeStream.LIMIT);

        final List<Read> reads = readAll(reader, bytes(input), 0, input.length(), 1);

        assertThat(reads).extracting(Read::answer, read -> read.image().asString())
                .containsExactly(tuple(1, "1"), tuple(0, "t"));
    }

    @Test
    void anIndexCountsTheElementsOfItsNameAloneBesideOtherNames() {
        final String input = "<r><a>a0</a><b>b0</b><a>a1</a><b>b1</b><b>b2</b></r>";
        final XmlReader reader = new XmlReader(List.of(
                new Pick(Route.parse("a[1]"), Projection.whole(List.of()), true),
                new Pick(Route.parse("b[1]"), Projection.whole(List.of()), true)), WholeStream.LIMIT);

        assertThat(readAll(reader, bytes(input), 0, input.length(), 1))
                .extracting(Read::answer, read -> read.image().asString())
                .containsExactly(tuple(0, "<a>a1</a>"), tuple(1, "<b>b1</b>"));
    }

    @Test
    void aRouteThatReachesNothingAsXmlReadsItIsWalkedByNoneBesideTheOthers() {
        final String input = "<r><only>x</only><e>y</e></r>";
        final XmlReader reader = new XmlReader(List.of(
                new Pick(Route.parse("only[*][1]"), Projection.whole(List.of()), true),
                new Pick(Route.parse("e"), Projection.whole(List.of()), true)), WholeStream.LIMIT);

        assertThat(readAll(reader, bytes(input), 0, input.length(), 1))
                .extracting(Read::answer, read -> read.image().asString()).containsExactly(tuple(1, "<e>y</e>"));
    }

    @Test
    void anAttributeIsAMemberNamedWithAnAtAndAChildByItsName() {
        final Read read = readAll("<e id=\"7\" kind=\"x\"><name>Ann</name><age>30</age><skip><deep/></skip></e>",
                Route.ROOT, List.of("@id", "name", "age", "missing")).get(0);

        assertThat(read.image()).isEqualTo(
                TypedValue.of("<e id=\"7\" kind=\"x\"><name>Ann</name><age>30</age><skip><deep/></skip></e>"));
        assertThat(read.groups()).containsExactly(
                null, TypedValue.of("7"), TypedValue.of("Ann"), TypedValue.of("30"), null);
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
        assertThat(mixed.image()).isEqualTo(TypedValue.of("<p>Hello <b>you</b> there</p>"));
        assertThat(mixed.groups()).containsExactly(null, TypedValue.of("Hello  there"), TypedValue.of("you"));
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

        assertThat(readAll(input, Route.parse("@type"), List.of()).get(0).image()).isEqualTo(TypedValue.of("b"));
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

        assertThat(read.image()).isEqualTo(
                TypedValue.of("<ev:Event xmlns:ev=\"urn:x\" ev:id=\"1\"><System>s</System></ev:Event>"));
        assertThat(read.groups()).containsExactly(null, TypedValue.of("1"), TypedValue.of("s"));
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

        final List<Read> reads = readAll(readerOf(Route.ROOT, fields(), true), data, 0, data.length, 1);

        assertThat(reads).extracting(Read::answer, Read::start, Read::end)
                .containsExactly(tuple(Records.RECORD, 3L, 11L));
    }

    @Test
    void bytesThatAreNoUtf8AreUnreadableOnceWhereTheyLieAndThenTheEnd() {
        final byte[] data = {'<', 'r', '>', (byte) 0xC3, '(', '<', '/', 'r', '>'};

        final List<Read> reads = readAll(readerOf(Route.ROOT, fields("x"), true), data, 0, data.length, 2);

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

        final List<Read> reads = readAll(readerOf(Route.parse("e"), fields(), true), data, 0, data.length, 1);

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
        final String deep = "<a>".repeat(RecordReader.MAX_DEPTH + 1) + "</a>".repeat(RecordReader.MAX_DEPTH + 1);
        final String atTheBound = "<a>".repeat(RecordReader.MAX_DEPTH) + "</a>".repeat(RecordReader.MAX_DEPTH);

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

        assertThat(reads.get(1).image()).isEqualTo(TypedValue.of("<r b=\"3\"/>"));
        assertThat(reads.get(1).groups()).containsExactly(null, null, TypedValue.of("3"));
    }

    /// A reading that copies through says what it passes over as it reads it, holding none of it
    /// (design 52 §10.9): deep inside an element on no route, a thousand events in, it has read a
    /// small part of the element, not the element whole.
    @Test
    void aPassingReadingHoldsNothingItPassesOver() {
        final String big = "<x>y</x>".repeat(100_000);
        final byte[] data = bytes("<root><big>" + big + "</big><rec>r</rec></root>");
        final long[] read = new long[1];
        final InputStream counting = new ByteArrayInputStream(data) {
            @Override
            public synchronized int read(final byte[] into, final int from, final int length) {
                final int n = super.read(into, from, length);
                read[0] += Math.max(0, n);
                return n;
            }
        };
        final XmlReader reader = new XmlReader(List.of(Pick.items(Route.parse("rec"))), WholeStream.LIMIT, true);
        final TypedValue[] groups = new TypedValue[2];

        try (Records records = reader.open(TypedValue.Stream.over(StreamSource.forward(counting)))) {
            for (int i = 0; i < 1000; i++) {
                assertThat(records.next(groups)).isEqualTo(Records.PASSED);
            }
            assertThat(read[0]).isLessThan(data.length / 8);
            int answer;
            int passed = 1000;
            while ((answer = records.next(groups)) == Records.PASSED) {
                passed++;
            }
            assertThat(answer).isEqualTo(Records.RECORD);
            assertThat(passed).isGreaterThan(300_000);
        }
    }

    @Test
    void eachOpenIsAReadingOfItsOwn() {
        final XmlReader reader = readerOf(Route.parse("u[*]"), fields("@n"), true);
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

        final List<Read> reads = readAll(readerOf(Route.parse("e[*]"), fields(), true), data, 0, data.length, 1);

        assertThat(reads).extracting(Read::start, Read::end).containsExactly(tuple(3L, 3L + 3 + 4 + 4),
                tuple(14L, 22L));
        assertThat(reads.get(1).image()).isEqualTo(TypedValue.of("<e>x</e>"));
    }

    @Test
    void aStreamReadForwardGivesARecordsBytesOnlyWhereTheTemplateReadsThem() {
        final byte[] data = bytes("<r><e>1</e><e>é</e></r>");

        final List<Read> wanted = readStream(readerOf(Route.parse("e[*]"), fields(), true), forward(data), 1);
        final List<Read> unwanted = readStream(readerOf(Route.parse("e[*]"), fields(), false), forward(data), 1);

        assertThat(wanted).extracting(read -> read.image())
                .containsExactly(TypedValue.of("<e>1</e>"), TypedValue.of("<e>é</e>"));
        assertThat(unwanted).extracting(Read::answer, Read::start, Read::end)
                .containsExactly(tuple(Records.RECORD, 3L, 11L), tuple(Records.RECORD, 11L, 20L));
        assertThat(unwanted).extracting(read -> read.image()).containsOnlyNulls();
    }

    @Test
    void aSourceThatFailsToReadIsTheInputsFailureNotAnUnreadableRecord() {
        // Woodstox reads ahead of the records it gives, so the failure comes at whichever is asked
        // for once it has read that far: never as an unreadable record
        final InputStream failing = new Trickle(new ByteArrayInputStream(bytes("<r><e>1</e><e>2</e></r>")), 12);
        final TypedValue[] groups = new TypedValue[1];
        try (Records records = readerOf(Route.parse("e[*]"), fields(), true)
                .open(TypedValue.Stream.over(StreamSource.forward(failing)))) {

            assertThatThrownBy(() -> {
                int answer;
                do {
                    answer = records.next(groups);
                    assertThat(answer).isNotEqualTo(Records.UNREADABLE);
                } while (answer != Records.END);
            }).isInstanceOf(UncheckedIOException.class).hasMessageContaining("the source failed");
        }
    }

    @Test
    void aStreamWhoseSourceEndsShortOfItsLengthIsUnreadableAtItsEnd() {
        final String cut = "the content cannot be read: The stream's source ended %d bytes into it, short of its 60";
        final XmlReader reader = readerOf(Route.ROOT, fields(), true);

        final List<Read> between = readStream(reader, forward(bytes("<r>1</r>\n<r>2</r>")).slice(0, 60), 1);
        final List<Read> within = readStream(reader, forward(bytes("<r>1</r>\n<r>2")).slice(0, 60), 1);

        assertThat(between).extracting(Read::answer, Read::start, Read::problem)
                .containsExactly(tuple(Records.RECORD, 0L, null), tuple(Records.RECORD, 9L, null),
                        tuple(Records.UNREADABLE, 17L, cut.formatted(17)));
        assertThat(within).extracting(Read::answer, Read::problem)
                .containsExactly(tuple(Records.RECORD, null), tuple(Records.UNREADABLE, cut.formatted(13)));
    }

    @Test
    void aStreamWhoseSourceEndsShortIsThatNotWhatItCutShort() {
        // Cut within a character, which is then no UTF-8; within an entity, which Woodstox then
        // finds a fault in; and after a record, the character cut short following it: each is the
        // source's ending short, as held whole it is
        final String cut = "the content cannot be read: The stream's source ended %d bytes into it, short of its 60";
        final XmlReader reader = readerOf(Route.ROOT, fields(), true);
        final byte[] character = Arrays.copyOf(bytes("<r>é"), 4);
        final byte[] after = Arrays.copyOf(bytes("<r/>\né"), 6);

        final List<Read> inCharacter = readStream(reader, forward(character).slice(0, 60), 1);
        final List<Read> inEntity = readStream(reader, forward(bytes("<r>&am")).slice(0, 60), 1);
        final List<Read> afterRecord = readStream(reader, forward(after).slice(0, 60), 1);

        assertThat(inCharacter).extracting(Read::answer, Read::problem)
                .containsExactly(tuple(Records.UNREADABLE, cut.formatted(4)));
        assertThat(inEntity).extracting(Read::answer, Read::problem)
                .containsExactly(tuple(Records.UNREADABLE, cut.formatted(6)));
        assertThat(afterRecord).extracting(Read::answer, Read::problem)
                .containsExactly(tuple(Records.RECORD, null), tuple(Records.UNREADABLE, cut.formatted(6)));
    }

    @Test
    void aStreamsSourceIsClosedWhereNoParserWasMade() {
        // Woodstox reads the declaration making its parser, and refuses this one there; and a
        // reading closed before it is asked for a record never makes one
        final Opened refused = new Opened(bytes("<?xml version=\"9.9\"?><r/>"));
        final Opened unasked = new Opened(bytes("<r/>"));
        final XmlReader reader = readerOf(Route.ROOT, fields(), true);

        final List<Read> reads = readStream(reader, TypedValue.Stream.over(refused), 1);
        reader.open(TypedValue.Stream.over(unasked)).close();

        assertThat(reads).extracting(Read::answer).containsExactly(Records.UNREADABLE);
        assertThat(refused.closed).isTrue();
        assertThat(unasked.closed).isTrue();
    }

    @Test
    void textInAnotherEncodingIsDecodedAsItIsReadOverMemoryAndForward() {
        // Its records and images are those of its text as UTF-8, counted in what was decoded,
        // whether the stream is held or read forward a byte at a time
        final String xml = "<r><e a=\"café\">naïve</e><e>1</e></r>";
        final XmlReader reader = readerOf(Route.parse("e[*]"), fields("@a", "#text"), true);
        final List<Object> utf8 = compared(readStream(reader, forward(bytes(xml)), 3));

        for (final Encoding encoding : List.of(Encoding.WINDOWS_1252, Encoding.UTF_16LE, Encoding.UTF_16BE)) {
            final byte[] data = xml.getBytes(encoding.charset());
            final List<Read> memory = readStream(reader, TypedValue.Stream.of(data, 0, data.length).in(encoding), 3);
            final List<Read> forward = readStream(reader, TypedValue.Stream.over(StreamSource.forward(
                    new Trickle(new ByteArrayInputStream(data)))).in(encoding), 3);

            assertThat(compared(memory)).as("%s over memory", encoding).isEqualTo(utf8);
            assertThat(compared(forward)).as("%s forward", encoding).isEqualTo(utf8);
        }
    }

    @Test
    void bytesThatAreNotTextInTheEncodingAreUnreadableAfterTheRecordsBeforeThem() {
        // 0x81 is no character in windows-1252: between records, and within one
        final String notText = "the content is not windows-1252 text: Input length = 1";
        final XmlReader reader = readerOf(Route.parse("e[*]"), fields(), true);

        final List<Read> between = readStream(reader, windows1252("<r><e>1</e>", "<e>2</e></r>"), 1);
        final List<Read> within = readStream(reader, windows1252("<r><e>1</e><e>2", "</e></r>"), 1);

        assertThat(between).extracting(Read::answer, Read::problem)
                .containsExactly(tuple(Records.RECORD, null), tuple(Records.UNREADABLE, notText));
        assertThat(within).extracting(Read::answer, Read::problem)
                .containsExactly(tuple(Records.RECORD, null), tuple(Records.UNREADABLE, notText));
    }

    @Test
    void aFaultBeforeBytesThatAreNotTextIsWoodstoxsOwnAndOneTheyCutShortIsTheirs() {
        // Woodstox reads ahead past the end tag it cannot match to the bytes that are not text: the
        // end tag is still what cannot be read; an entity their end cut short is theirs
        final XmlReader reader = readerOf(Route.parse("e[*]"), fields(), true);

        final List<Read> before = readStream(reader, windows1252("<r><e>1</e><e>2</x><e>3</e></r>", ""), 1);
        final List<Read> cut = readStream(reader, windows1252("<r><e>1</e><e>&am", ""), 1);

        assertThat(before).extracting(Read::answer).containsExactly(Records.RECORD, Records.UNREADABLE);
        assertThat(before.get(1).problem()).startsWith("the XML cannot be read at byte ").contains("x");
        assertThat(cut).extracting(Read::answer, Read::problem).containsExactly(tuple(Records.RECORD, null),
                tuple(Records.UNREADABLE, "the content is not windows-1252 text: Input length = 1"));
    }

    @Test
    void aFaultInMarkupWoodstoxHasNotReadToTheEndOfIsItsOwn() {
        // A start tag with an attribute that has no value, slid across where Woodstox's first
        // buffer of characters ends, some 110 of them, and bytes that are not text after it: the markup is open
        // where the characters handed over end, but they have not ended, so the fault is not
        // what their end cut short
        final XmlReader reader = readerOf(Route.parse("e[*]"), fields(), true);
        for (int padding = 90; padding < 120; padding++) {
            final List<Read> reads = readStream(reader, windows1252("<r><p>" + "x".repeat(padding)
                                                                    + "</p><e a=\"1\" b c=\"2\"/></r>", ""), 1);

            assertThat(reads).as("padding %d", padding).extracting(Read::answer)
                    .containsExactly(Records.UNREADABLE);
            assertThat(reads.getFirst().problem()).as("padding %d", padding)
                    .startsWith("the XML cannot be read at byte ");
        }
    }

    @Test
    void textInAnotherEncodingLongerThanAStreamWasHeldWholeIsRead() {
        // Three hundred MiB passed over, more than the 256 MiB text in another encoding was held to
        // whole before it was decoded as it was read,
        // and the record after them read: windows-1252's ASCII is ASCII's bytes
        final long padding = 300L << 20;
        final List<Read> reads = readStream(readerOf(Route.parse("e"), fields(), false),
                TypedValue.Stream.over(StreamSource.forward(new Padded(bytes("<r><pad>"), padding,
                        bytes("</pad><e>1</e></r>")))).in(Encoding.WINDOWS_1252), 1);

        final long at = bytes("<r><pad>").length + padding + bytes("</pad>").length;
        assertThat(reads).extracting(Read::answer, Read::start)
                .containsExactly(tuple(Records.RECORD, at));
    }

    @Test
    void aStreamReadPastItsStartIsUnreadable() throws IOException {
        final StreamSource source = StreamSource.forward(new ByteArrayInputStream(bytes("xx<r>1</r>")));
        try (InputStream ahead = source.open(0)) {
            ahead.readNBytes(3);
        }

        final List<Read> reads = readStream(readerOf(Route.ROOT, fields(), true),
                TypedValue.Stream.over(source).slice(2, StreamSource.UNKNOWN), 1);

        assertThat(reads).extracting(Read::answer).containsExactly(Records.UNREADABLE);
        assertThat(reads.getFirst().problem()).startsWith("the content cannot be read: ");
    }

    @Test
    void aRecordPastTwoGibibytesIsPlacedThereAndWhatWasPassedOverIsNotHeld() {
        // Three GiB of text in an element passed over and a record after it, read forward: the
        // record is placed past where an int could count, and the text was never held
        final long padding = 3L << 30;
        final byte[] head = bytes("<r><pad>");
        final byte[] tail = bytes("</pad><e>é</e></r>");

        final List<Read> reads = readStream(readerOf(Route.parse("e"), fields("#text"), false),
                TypedValue.Stream.over(StreamSource.forward(new Padded(head, padding, tail))), 2);

        final long at = head.length + padding + bytes("</pad>").length;
        assertThat(reads).extracting(Read::answer, Read::start, Read::end)
                .containsExactly(tuple(Records.RECORD, at, at + bytes("<e>é</e>").length));
    }

    @Test
    void aRecordsBytesAreKeptPastTextPassedOverLongerThanTheLimit() {
        // The bytes kept for images are bounded, and what was passed over lets them go: a record
        // after what is longer than the limit, passed over, still has its own bytes. Each run of
        // text is shorter than the limit, which Woodstox counts a text passed over against a
        // buffer at a time, so that a limit this small would refuse one longer.
        final XmlReader reader = readerOf(Route.parse("e"), fields(), true, 64);
        final byte[] data = bytes("<r><pad>" + "x".repeat(50) + "<i/>" + "y".repeat(50) + "</pad><e>1</e></r>");

        final List<Read> reads = readStream(reader, TypedValue.Stream.over(StreamSource.forward(
                new Trickle(new ByteArrayInputStream(data)))), 1);

        assertThat(reads).extracting(Read::answer, read -> read.image(), Read::problem)
                .containsExactly(tuple(Records.RECORD, TypedValue.of("<e>1</e>"), null));
    }

    @Test
    void aRecordWhoseBytesAreMoreThanTheLimitIsUnreadableReadForward() {
        final XmlReader reader = readerOf(Route.parse("e[*]"), fields(), true, 64);
        final byte[] data = bytes("<r><e>" + "<i/>".repeat(20) + "</e><e>2</e></r>");

        final List<Read> reads = readStream(reader, forward(data), 1);

        assertThat(reads).extracting(Read::answer, Read::start, Read::end, Read::problem)
                .containsExactly(tuple(Records.UNREADABLE, 3L, 90L, "the XML cannot be read at byte 3 of its content "
                        + "(line 1, character 4 of the line): the record's bytes are more than 64, the most a "
                        + "record's image holds"));
    }

    @Test
    void aRecordWhoseBytesAreMoreThanTheLimitIsNamedBeforeABadByteReadAheadOfIt() {
        // Woodstox and the reader read ahead of the record, to the byte that is no UTF-8 after it:
        // the record is still what cannot be read, and where it lies
        final XmlReader reader = readerOf(Route.parse("e[*]"), fields(), true, 64);
        final byte[] head = bytes("<r><e>" + "<i/>".repeat(20) + "</e><e>");
        final byte[] data = Arrays.copyOf(head, head.length + 9);
        data[head.length] = (byte) 0xFF;
        System.arraycopy(bytes("</e></r>"), 0, data, head.length + 1, 8);

        final List<Read> reads = readStream(reader, forward(data), 1);

        assertThat(reads).extracting(Read::answer, Read::start, Read::end)
                .containsExactly(tuple(Records.UNREADABLE, 3L, 90L));
        assertThat(reads.getFirst().problem()).contains("the record's bytes are more than 64");
    }

    @Test
    void aTextLongerThanTheLimitIsUnreadable() {
        final XmlReader reader = readerOf(Route.parse("e[*]"), fields("#text"), false, 64);
        final byte[] data = bytes("<r><e>" + "x".repeat(65) + "</e><e>2</e></r>");

        final List<Read> reads = readAll(reader, data, 0, data.length, 2);

        assertThat(reads).extracting(Read::answer).containsExactly(Records.UNREADABLE);
        assertThat(reads.getFirst().problem()).contains("64");
    }

    /// Woodstox bounds a text, joined across comments; an element's text beside its children is
    /// any number of texts, and is bounded too, as a record's #text and as a field's.
    @Test
    void aTextOfManyEventsLongerThanTheLimitIsUnreadable() {
        final String text = "x".repeat(40) + "<i/>" + "x".repeat(40);
        final byte[] asText = bytes("<r><e>" + text + "</e></r>");
        final byte[] asValue = bytes("<r><b>" + text + "</b></r>");
        final Projection textOfB = Projection.record(List.of("b"), Map.of("b", Projection.members(Map.of(
                "#text", Projection.WHOLE))));

        final List<Read> ofText = readAll(readerOf(Route.parse("e[*]"), fields("#text"), false, 64),
                asText, 0, asText.length, 2);
        final List<Read> ofValue = readAll(readerOf(Route.ROOT, textOfB, false, 64),
                asValue, 0, asValue.length, 2);

        assertThat(ofText).extracting(Read::answer).containsExactly(Records.UNREADABLE);
        assertThat(ofText.getFirst().problem()).contains("an element's text is more than 64 characters");
        assertThat(ofValue).extracting(Read::answer).containsExactly(Records.UNREADABLE);
        assertThat(ofValue.getFirst().problem()).contains("an element's text is more than 64 characters");
    }

    /// A text record too long is unreadable where its element lies, not where the record before it
    /// did.
    @Test
    void aTextRecordLongerThanTheLimitIsPlacedAtItsElement() {
        final String input = "<r><x/><p>" + "x".repeat(40) + "<i/>" + "x".repeat(40) + "</p></r>";
        final XmlReader reader = new XmlReader(List.of(
                new Pick(Route.parse("p[*].#text"), Projection.whole(List.of()), false)), 64);

        final List<Read> reads = readAll(reader, bytes(input), 0, input.length(), 1);

        assertThat(reads).extracting(Read::answer, Read::start)
                .containsExactly(tuple(Records.UNREADABLE, (long) "<r><x/>".length()));
        assertThat(reads.getFirst().problem()).contains("an element's text is more than 64 characters");
    }

    /// Text beside an element's children that nothing reads is passed over, not gathered, so it is
    /// not held, and however long it is the record is read (design 51 M15).
    @Test
    void aTextNothingReadsBesideChildrenIsNotHeld() {
        final Projection fields = Projection.record(List.of("b"), Map.of("b", Projection.members(Map.of(
                "c", Projection.WHOLE))));
        final String text = "x".repeat(40) + "<i/>" + "x".repeat(40);
        final byte[] data = bytes("<r><b><c>1</c>" + text + "</b></r>");

        final List<Read> reads = readStream(readerOf(Route.ROOT, fields, false, 64), forward(data), 2);

        assertThat(reads).extracting(Read::answer).containsExactly(Records.RECORD);
        assertThat(((TypedValue.Map) reads.getFirst().groups()[1]).get(TypedValue.of("c")))
                .isEqualTo(TypedValue.of("1"));
    }

    @Test
    void aFieldIsBuiltOfThePathsReadAloneItsShapeKept() {
        // Of b, its child c and its attribute x; its child d, its text and its attribute y passed
        // over, and b still a map where it has a child or an attribute (design 51 M15)
        final Projection fields = Projection.record(List.of("b"), Map.of("b", Projection.members(Map.of(
                "c", Projection.WHOLE, "@x", Projection.WHOLE))));
        final byte[] data = bytes("<r><b x=\"1\" y=\"2\"><c>1</c><d>2</d>tail</b></r>"
                                  + "<r><b><d>2</d></b></r>"
                                  + "<r><b>text</b></r>"
                                  + "<r><b><c>1</c><d/></b><b><c>2</c></b></r>");

        final List<Read> reads = readAll(readerOf(Route.ROOT, fields, true), data, 0, data.length, 2);

        final TypedValue.Map first = map("c", TypedValue.of("1"));
        first.put(TypedValue.of("@x"), TypedValue.of("1"));
        final TypedValue.List repeated = new TypedValue.List();
        repeated.append(map("c", TypedValue.of("1")));
        repeated.append(map("c", TypedValue.of("2")));
        assertThat(reads).extracting(read -> read.groups()[1])
                .containsExactly(first, new TypedValue.Map(), TypedValue.of("text"), repeated);
    }

    @Test
    void anElementsTextIsBuiltWhereItIsRead() {
        final Projection fields = Projection.record(List.of("b"),
                Map.of("b", Projection.members(Map.of("#text", Projection.WHOLE))));
        final byte[] data = bytes("<r><b x=\"1\"><c>1</c>tail</b></r>");

        final List<Read> reads = readAll(readerOf(Route.ROOT, fields, true), data, 0, data.length, 2);

        assertThat(reads.getFirst().groups()[1]).isEqualTo(map("#text", TypedValue.of("tail")));
    }

    @Test
    void aFieldNoTemplateReadsIsNotBuilt() {
        final Projection fields = Projection.record(List.of("a", "@n", "#text"), Map.of());
        final byte[] data = bytes("<r n=\"1\"><a>1</a>text</r>");

        final List<Read> reads = readAll(readerOf(Route.ROOT, fields, true), data, 0, data.length, 4);

        assertThat(reads.getFirst().answer()).isEqualTo(Records.RECORD);
        assertThat(Arrays.copyOfRange(reads.getFirst().groups(), 1, 4)).containsOnlyNulls();
    }

    @Test
    void aRecordWithALargeMemberNotReadAllocatesFlatAsTheMemberGrows() {
        // The gate of design 51 step 3f: b/c read, b/big passed over; built whole, b/big is built.
        // Woodstox allocates a little for each buffer of text it passes over, a third of a byte an
        // element here, whatever is built: so the reading is measured against one building nothing
        final XmlReader projected = readerOf(Route.ROOT, Projection.record(List.of("b"),
                Map.of("b", Projection.members(Map.of("c", Projection.WHOLE)))), false);
        final XmlReader whole = readerOf(Route.ROOT, fields("b"), false);
        final XmlReader nothing = readerOf(Route.ROOT, Projection.record(List.of("b"), Map.of()), false);
        final byte[] small = withBigMember(1_000);
        final byte[] large = withBigMember(100_000);
        allocated(projected, small);
        allocated(whole, small);
        allocated(nothing, small);

        final long projectedGrowth = allocated(projected, large) - allocated(projected, small);
        final long wholeGrowth = allocated(whole, large) - allocated(whole, small);
        final long passingOver = allocated(nothing, large) - allocated(nothing, small);

        assertThat(wholeGrowth).as("built whole").isGreaterThan(1_000_000);
        assertThat(projectedGrowth).as("built of its path").isLessThan(passingOver + 16_384);
    }

    // A record whose b holds c and `size` elements, each of a few characters, in big
    private static byte[] withBigMember(final int size) {
        return bytes("<r><b><c>1</c><big>" + "<i>abcdefgh</i>".repeat(size) + "</big></b></r>");
    }

    // The bytes this thread allocates reading every record of data held in memory
    private static long allocated(final XmlReader reader, final byte[] data) {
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

    // A record whose every field named is built whole
    // A reader of one route, as a format makes it of one template's pick
    private static XmlReader readerOf(final Route route, final Projection fields, final boolean image) {
        return readerOf(route, fields, image, WholeStream.LIMIT);
    }

    // A reader of one route whose text and images are capped at a limit
    private static XmlReader readerOf(final Route route, final Projection fields, final boolean image,
                                      final int limit) {
        return new XmlReader(List.of(new Pick(route, fields, image)), limit);
    }

    private static Projection fields(final String... names) {
        return Projection.whole(List.of(names));
    }

    private static TypedValue.Map map(final String key, final TypedValue value) {
        final TypedValue.Map map = new TypedValue.Map();
        map.put(TypedValue.of(key), value);
        return map;
    }

    // The last answer's problem, for the text before and after a byte that is no UTF-8
    private static String notUtf8(final String before, final String after, final String route, final String field) {
        final byte[] head = bytes(before);
        final byte[] tail = bytes(after);
        final byte[] data = new byte[head.length + 1 + tail.length];
        System.arraycopy(head, 0, data, 0, head.length);
        data[head.length] = (byte) 0xE9;
        System.arraycopy(tail, 0, data, head.length + 1, tail.length);
        final XmlReader reader = readerOf(Route.parse(route), fields(field), true);
        final List<Read> reads = readAll(reader, data, 0, data.length, 2);
        return reads.get(reads.size() - 1).problem();
    }

    private static List<Integer> answers(final String xml) {
        return readAll(xml, Route.ROOT, List.of()).stream().map(Read::answer).toList();
    }

    private static List<String> groupZeros(final String xml, final String route) {
        return readAll(xml, Route.parse(route), List.of()).stream()
                .map(read -> read.image().asString())
                .toList();
    }

    /// A record kept as it stood is bounded as its image is (design 52 §10.10): past the limit it is
    /// unreadable where it lies, held or read forward, where it would otherwise take the heap.
    @Test
    void aRecordKeptPastTheLimitIsUnreadableWhereItLies() {
        // No image, whose own bound a stream read forward would meet first
        final XmlReader reader = new XmlReader(List.of(new Pick(Route.parse("r"), Projection.whole(List.of("a")),
                false, false, false, true)), 30);
        final byte[] xml = bytes("<b><r><a>1</a></r><r><a>1</a><c>2</c><d>3</d><e>4</e><f>5</f><g>6</g></r></b>");
        final String refused = "the record as it stood is more than 30 characters, the most a record kept to copy"
                               + " holds";

        final List<Read> held = new ArrayList<>();
        try (Records records = reader.open(xml, 0, xml.length)) {
            int answer;
            while ((answer = records.next(new TypedValue[2])) != Records.END) {
                held.add(new Read(answer, null, null, null, records.start(), records.end(), records.problem()));
            }
        }
        final List<Read> forward = readStream(reader, TypedValue.Stream.over(StreamSource.forward(
                new Trickle(new ByteArrayInputStream(xml)))), 2);

        for (final List<Read> reads : List.of(held, forward)) {
            assertThat(reads).extracting(Read::answer).containsExactly(Records.RECORD, Records.UNREADABLE);
            assertThat(reads.get(1).start()).isEqualTo(18);
            assertThat(reads.get(1).problem()).endsWith(refused);
        }
    }

    private static List<Read> readAll(final String xml, final Route route, final List<String> fields) {
        final byte[] data = bytes(xml);
        return readAll(readerOf(route, Projection.whole(fields), true), data, 0, data.length, fields.size() + 1);
    }

    private static List<Read> readAll(final XmlReader reader,
                                      final byte[] data,
                                      final int from,
                                      final int to,
                                      final int groupCount) {
        final List<Read> held = new ArrayList<>();
        final TypedValue[] groups = new TypedValue[groupCount];
        try (Records records = reader.open(data, from, to)) {
            int answer;
            while ((answer = records.next(groups)) != Records.END) {
                held.add(new Read(answer, Arrays.copyOf(groups, groups.length), records.image(),
                        copied(records.verbatim()), records.start(), records.end(), records.problem()));
            }
        }
        final List<Read> forward = readStream(reader, TypedValue.Stream.over(StreamSource.forward(
                new Trickle(new ByteArrayInputStream(data, from, to - from)))), groupCount);
        assertThat(forward.stream().map(Read::compared).toList()).as("read forward, a byte at a time")
                .isEqualTo(held.stream().map(Read::compared).toList());
        return held;
    }

    private static List<Read> readStream(final XmlReader reader, final TypedValue.Stream stream, final int groupCount) {
        final List<Read> reads = new ArrayList<>();
        final TypedValue[] groups = new TypedValue[groupCount];
        try (Records records = reader.open(stream)) {
            int answer;
            while ((answer = records.next(groups)) != Records.END) {
                reads.add(new Read(answer, Arrays.copyOf(groups, groups.length), records.image(),
                        copied(records.verbatim()), records.start(), records.end(), records.problem()));
            }
        }
        return reads;
    }

    // What readings say, their groups by value
    private static List<Object> compared(final List<Read> reads) {
        return reads.stream().<Object>map(Read::compared).toList();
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

    private static TypedValue.Stream forward(final byte[] data) {
        return TypedValue.Stream.over(StreamSource.forward(new ByteArrayInputStream(data)));
    }

    // A record's kept events written inside an element, as a copy writes them, laid out as they
    // stood; null where none were kept
    private static String copied(final Verbatim verbatim) {
        if (verbatim == null) {
            return null;
        }
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final XmlByteSink sink = new XmlByteSink(out, XmlByteSink.Layout.FAITHFUL);
        sink.startElement("w");
        verbatim.writeTo(sink);
        sink.endElement();
        return out.toString(StandardCharsets.UTF_8);
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static org.assertj.core.groups.Tuple tuple(final Object... values) {
        return org.assertj.core.groups.Tuple.tuple(values);
    }

    /// One answer of [Records#next], and what came with it.
    private record Read(int answer, TypedValue[] groups, TypedValue image, String copied, long start, long end,
                        String problem) {

        /// What the reading says, its groups by value: a slice and a copy of the same bytes the same.
        ///
        /// @return the answer, the groups, the image, the copy, the start, the end and the problem
        List<Object> compared() {
            return Arrays.asList(answer, Arrays.asList(groups), image, copied, start, end, problem);
        }

    }

    /// A stream that hands over a byte at a time, as a slow source may, and fails once it has
    /// handed over a given count, as a source may too.
    private static final class Trickle extends InputStream {

        private final InputStream source;
        private final long failAt;
        private long handed;

        /// A byte at a time, never failing.
        ///
        /// @param source the bytes
        Trickle(final InputStream source) {
            this(source, Long.MAX_VALUE);
        }

        /// A byte at a time, failing once some have been handed over.
        ///
        /// @param source the bytes
        /// @param failAt how many are handed over before it fails
        Trickle(final InputStream source, final long failAt) {
            this.source = source;
            this.failAt = failAt;
        }

        /// The next byte, or a failure where as many have been handed over as it fails at.
        ///
        /// @return the byte, or -1 at the end
        /// @throws IOException where it fails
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

        /// One byte, however many are asked for.
        ///
        /// @param buffer where it goes
        /// @param offset where in the buffer
        /// @param length the most asked for
        /// @return 1, 0 where none were asked for, or -1 at the end
        /// @throws IOException where it fails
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

    /// A source read forward that says whether the reader opened on it was closed.
    private static final class Opened implements StreamSource {

        private final byte[] data;
        private boolean closed;

        /// A source of bytes.
        ///
        /// @param data the bytes
        Opened(final byte[] data) {
            this.data = data;
        }

        /// Read forward.
        ///
        /// @return [StreamSource.Access#FORWARD]
        @Override
        public Access access() {
            return Access.FORWARD;
        }

        /// Its length, which it says.
        ///
        /// @return the bytes' count
        @Override
        public long length() {
            return data.length;
        }

        /// A reader of the bytes, which notes its closing.
        ///
        /// @param position where to start
        /// @return the reader
        @Override
        public InputStream open(final long position) {
            return new ByteArrayInputStream(data, (int) position, data.length - (int) position) {
                @Override
                public void close() {
                    closed = true;
                }
            };
        }
    }

    /// A head, a run of `x` and a tail, made as it is read and never held.
    private static final class Padded extends InputStream {

        private final byte[] head;
        private final long padding;
        private final byte[] tail;
        private long at;

        /// The bytes it is made of.
        ///
        /// @param head    the bytes first
        /// @param padding how many `x` follow them
        /// @param tail    the bytes last
        Padded(final byte[] head, final long padding, final byte[] tail) {
            this.head = head;
            this.padding = padding;
            this.tail = tail;
        }

        /// The next byte.
        ///
        /// @return the byte, or -1 at the end
        @Override
        public int read() {
            final byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        /// As many bytes as are asked for and are left.
        ///
        /// @param buffer where they go
        /// @param offset where in the buffer
        /// @param length the most asked for
        /// @return how many, or -1 at the end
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
