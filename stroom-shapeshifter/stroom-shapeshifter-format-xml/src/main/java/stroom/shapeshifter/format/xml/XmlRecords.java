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
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.TypedValue;

import com.ctc.wstx.exc.WstxEOFException;
import com.ctc.wstx.exc.WstxException;
import com.ctc.wstx.exc.WstxLazyException;
import org.codehaus.stax2.XMLStreamLocation2;
import org.codehaus.stax2.XMLStreamReader2;

import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.regex.Pattern;
import javax.xml.stream.Location;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;

/// One region read as XML (design 42 §9e step 3b, rulings X2–X7): each document's root element in
/// turn, the route walked within it, and each element the route reaches a record.
///
/// **The value** of an element (X2) is a map: each attribute a member `@` and its local name, its
/// text; each child element a member by its local name, a list where the name repeats among its
/// siblings and the one value where it does not; and the text of an element with children or
/// attributes a member `#text`, its runs joined, left out where it is empty or, beside children,
/// only the whitespace that lays them out. An element with neither children nor attributes is its
/// text, an empty one `""`. Comments and processing instructions are nothing; CDATA and entity
/// references are the text they stand for.
///
/// **The walk** (X3) starts at each document's root element. A step that names an element goes
/// into each child of that name, an index after it picks one of them by its place among them, and
/// `[*]` after it is each; over one value that is no list, `[*]` is that value, `[0]` is too, and
/// any other index nothing. *A step that names a repeated element without an index goes into each
/// of them*, where JSON's walk over the same value would reach the list, which has no members:
/// the reading is a stream, and which of an element's children repeat is known only at its end.
/// `@name` and `#text` reach the attribute or the text, as a record of text alone. Whatever is
/// not on the route is skipped by Woodstox unbuilt.
///
/// **A record** fills the groups its template reads, by member name, and skips every child it
/// does not read unbuilt; a field it has not got is absent, and an element that is its text has
/// no fields. **Group 0** is the record's own bytes, a slice of the input, never copied (X5), so
/// what a body hands on from it is placed in the input; an attribute's or text's record is that
/// text, placed at its element.
///
/// **The bytes** are read as UTF-8 (X6, D38), so the declaration's encoding is not obeyed, and a
/// byte order mark is passed over. A byte that is no UTF-8 is found before Woodstox reads any:
/// the records before it are read, and the reading is unreadable where it lies. Woodstox places
/// what it reads in characters, which [CharOffsets] turns into bytes.
///
/// **What cannot be read** is [Records#UNREADABLE] once, with Woodstox's reason and place, and
/// then [Records#END], as JSON's is (P3). A document type declaration is refused where it is
/// found, before anything it declares could be expanded or fetched.
final class XmlRecords implements Records {

    // The member an element's text is, beside its children or attributes (X2)
    private static final String TEXT = "#text";
    private static final TypedValue TEXT_KEY = TypedValue.of(TEXT);

    // Woodstox's account of where a fault is, which the problem gives in bytes, not characters
    private static final Pattern PLACE = Pattern.compile("\\s*at \\[row,col[^\\]]*\\]: \\[\\d+,\\d+\\]$");

    // How many characters the check for bytes that are no UTF-8 decodes at a time, into a buffer
    // it reuses: the region's characters are never held, only checked
    private static final int DECODE_CHUNK = 8192;

    // [Records#NOWHERE] as an index into the array
    private static final int NO_INDEX = (int) NOWHERE;

    private static final byte[] BYTE_ORDER_MARK = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    private final XMLInputFactory factory;
    private final byte[] data;
    private final int from;
    private final int to;
    private final Route.Step[] route;
    private final Map<String, Integer> fields;

    /// Made at the first [#next], where what Woodstox throws making it is an answer, not a throw.
    private XMLStreamReader2 reader;
    private CharOffsets offsets;

    /// The elements entered along the route, outermost first: the step each one's children are
    /// matched by, and how many children of that name have gone by.
    private final int[] steps;
    private final int[] seen;
    private int entered;

    /// Whether the document being read has reached its root element: an input that ends before
    /// one is the end of the documents, not a document cut short.
    private boolean rooted;

    /// Where the region's first byte that is no UTF-8 lies, or -1: Woodstox is given the bytes
    /// before it, and the reading is unreadable there once their records are read.
    private int notUtf8 = -1;

    /// Where the bytes Woodstox is given start and end: the region's, less a byte order mark and
    /// whatever follows a byte that is no UTF-8.
    private int begin;
    private int valid;

    /// Where the markup or entity the byte that is no UTF-8 cuts short starts, its `<` or `&`, or
    /// the byte itself where it lies in text. A fault Woodstox finds from here on is that byte's.
    private int cut;

    private boolean done;
    // Where the record last read lies in the array, or nowhere: an index, as the region is held
    private int start = NO_INDEX;
    private int end = NO_INDEX;
    private String problem;

    /// A reading of a region.
    ///
    /// @param factory what makes the parser
    /// @param data    the bytes
    /// @param from    where the region starts
    /// @param to      where it ends, exclusive
    /// @param route   the steps from each document's root element to its records
    /// @param fields  the group of each field the template reads, by name
    XmlRecords(final XMLInputFactory factory,
               final byte[] data,
               final int from,
               final int to,
               final Route.Step[] route,
               final Map<String, Integer> fields) {
        this.factory = factory;
        this.data = data;
        this.from = from;
        this.to = to;
        this.route = route;
        this.fields = fields;
        this.steps = new int[route.length];
        this.seen = new int[route.length];
    }

    @Override
    public int next(final TypedValue[] groups) {
        if (done) {
            return END;
        }
        try {
            if (reader == null) {
                open();
            }
            if (!seek(groups)) {
                if (notUtf8 >= 0) {
                    return notUtf8();
                }
                finish();
                return END;
            }
            problem = null;
            return RECORD;
        } catch (final WstxEOFException e) {
            return ranOut(e);
        } catch (final XMLStreamException e) {
            return fault(e);
        } catch (final WstxLazyException e) {
            // A fault in text Woodstox reads only when it is asked for: CDATA, or an entity in it
            if (e.getCause() instanceof final WstxEOFException eof) {
                return ranOut(eof);
            }
            return fault(e.getCause() instanceof final XMLStreamException original
                    ? original
                    : new WstxException(e.getMessage()));
        }
    }

    // Woodstox ran out of input: at the byte that is no UTF-8, which it was not given; between
    // documents, which is the end of them; or in a document cut short
    private int ranOut(final WstxEOFException e) {
        if (notUtf8 >= 0) {
            return notUtf8();
        }
        if (!rooted && betweenDocuments(e)) {
            // A region with no element, or nothing after the last document but what may lie
            // between documents: no record, as an empty JSON region has none
            finish();
            return END;
        }
        cutShort(e);
        return UNREADABLE;
    }

    // A fault Woodstox found: the byte that is no UTF-8's, where it lies in the markup or text
    // that byte cut short, which Woodstox may call a missing semicolon or a bad name; its own
    // elsewhere
    private int fault(final XMLStreamException e) {
        final Location at = e.getLocation();
        if (notUtf8 >= 0 && (at == null || at.getCharacterOffset() < 0
                             || offsets.byteAt(at.getCharacterOffset()) >= cut)) {
            return notUtf8();
        }
        unreadable(e, at);
        return UNREADABLE;
    }

    // Held in the array's terms, and said from the stream's start, which is the region's
    @Override
    public long start() {
        return start == NO_INDEX ? NOWHERE : start - from;
    }

    @Override
    public long end() {
        return end == NO_INDEX ? NOWHERE : end - from;
    }

    @Override
    public String problem() {
        return problem;
    }

    @Override
    public void close() {
        finish();
    }

    // The parser, over the region's characters: UTF-8, a byte order mark passed over, and the
    // bytes from the first that is no UTF-8 held back, so that the records before it are read
    // and it is refused where it lies, not read as a replacement character. Found first, since a
    // decoder refuses all it holds of the region at once, records before the fault with it.
    private void open() throws XMLStreamException {
        begin = from + BYTE_ORDER_MARK.length <= to
                && Arrays.equals(data, from, from + BYTE_ORDER_MARK.length,
                BYTE_ORDER_MARK, 0, BYTE_ORDER_MARK.length)
                ? from + BYTE_ORDER_MARK.length
                : from;
        notUtf8 = firstNotUtf8(data, begin, to);
        valid = notUtf8 < 0 ? to : notUtf8;
        cut = openAt(data, begin, valid);
        offsets = new CharOffsets(data, begin, valid);
        reader = (XMLStreamReader2) factory.createXMLStreamReader(new InputStreamReader(
                new ByteArrayInputStream(data, begin, valid - begin), StandardCharsets.UTF_8));
    }

    // Where the first byte that is no UTF-8 lies in the region, or -1 where every one is: the
    // JDK's strict decoder, run over the bytes into a buffer reused, and stopped where it refuses
    private static int firstNotUtf8(final byte[] data, final int from, final int to) {
        final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        final ByteBuffer in = ByteBuffer.wrap(data, from, to - from);
        final CharBuffer out = CharBuffer.allocate(Math.min(DECODE_CHUNK, Math.max(1, to - from)));
        while (true) {
            final CoderResult result = decoder.decode(in, out, true);
            if (result.isError()) {
                return in.position();
            }
            if (result.isUnderflow()) {
                return -1;
            }
            out.clear();
        }
    }

    // Where markup or an entity still open at `at` starts: the last `<` or `&` before it with no
    // `>` after it, or `at` where none is open
    private static int openAt(final byte[] data, final int from, final int at) {
        for (int i = at - 1; i >= from; i--) {
            if (data[i] == '>') {
                return at;
            }
            if (data[i] == '<' || data[i] == '&') {
                return i;
            }
        }
        return at;
    }

    // The byte that is no UTF-8, once the records before it are read
    private int notUtf8() {
        start = notUtf8;
        end = notUtf8;
        problem = "the XML cannot be read at byte " + (notUtf8 - from) + " of its content (" + place(notUtf8)
                  + "): its bytes are not UTF-8, which XML is read as here";
        finish();
        return UNREADABLE;
    }

    // Whether Woodstox ran out where one document may end and another start: in a prolog or
    // epilog, its words, and with nothing after the last markup but whitespace. An input cut
    // short in a start tag, a declaration, a comment or an instruction ends otherwise.
    private boolean betweenDocuments(final WstxEOFException e) {
        final String said = String.valueOf(e.getMessage());
        if (!said.contains("EOF in prolog") && !said.contains("EOF in epilog")) {
            return false;
        }
        int at = valid;
        while (at > begin && isLayout((char) data[at - 1])) {
            at--;
        }
        return at == begin || data[at - 1] == '>';
    }

    // Move to the next record and read it into the groups; false at the end of the region.
    private boolean seek(final TypedValue[] groups) throws XMLStreamException {
        while (reader.hasNext()) {
            switch (reader.next()) {
                case XMLStreamConstants.DTD -> throw new WstxException(
                        "it declares a document type, which is never read: what it declares could fetch "
                        + "what is outside the input or expand without bound", reader.getLocation());
                case XMLStreamConstants.START_ELEMENT -> {
                    if (element(groups)) {
                        return true;
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> entered--;
                case XMLStreamConstants.END_DOCUMENT -> rooted = false;
                default -> {
                    // Text, comments and instructions around the route, and where one document
                    // ends and the next starts
                }
            }
        }
        return false;
    }

    // The parser is at an element's start: a record, a container the route goes into, or nothing
    // on the route, passed over. True where it was a record, read into the groups.
    private boolean element(final TypedValue[] groups) throws XMLStreamException {
        rooted = true;
        int step = 0;
        if (entered > 0) {
            final int parent = steps[entered - 1];
            if (!((Route.Step.Member) route[parent]).name().equals(reader.getLocalName())) {
                reader.skipElement();
                return false;
            }
            final int place = seen[entered - 1]++;
            step = parent + 1;
            if (step < route.length && route[step] instanceof final Route.Step.Index index) {
                if (index.index() != place) {
                    reader.skipElement();
                    return false;
                }
                step++;
            }
        }
        // One element is a list of one to whatever steps over a list follow it
        while (step < route.length && !(route[step] instanceof Route.Step.Member)) {
            if (route[step] instanceof final Route.Step.Index index && index.index() != 0) {
                reader.skipElement();
                return false;
            }
            step++;
        }
        if (step == route.length) {
            record(groups);
            return true;
        }
        final String name = ((Route.Step.Member) route[step]).name();
        if (name.startsWith("@") || TEXT.equals(name)) {
            return text(groups, name, step + 1);
        }
        steps[entered] = step;
        seen[entered] = 0;
        entered++;
        return false;
    }

    // The element the parser starts is a record: its fields read, the rest skipped, and its bytes
    // its image.
    private void record(final TypedValue[] groups) throws XMLStreamException {
        Arrays.fill(groups, null);
        start = startOf();
        if (!fields.isEmpty()) {
            final boolean attributes = reader.getAttributeCount() > 0;
            for (int i = 0; i < reader.getAttributeCount(); i++) {
                final Integer group = fields.get("@" + reader.getAttributeLocalName(i));
                if (group != null && group < groups.length) {
                    groups[group] = TypedValue.of(reader.getAttributeValue(i));
                }
            }
            final Integer textGroup = fields.get(TEXT);
            final StringBuilder text = textGroup == null ? null : new StringBuilder();
            boolean children = false;
            while (reader.next() != XMLStreamConstants.END_ELEMENT) {
                switch (reader.getEventType()) {
                    case XMLStreamConstants.START_ELEMENT -> {
                        children = true;
                        final Integer group = fields.get(reader.getLocalName());
                        if (group != null && group < groups.length) {
                            groups[group] = repeated(groups[group], value());
                        } else {
                            reader.skipElement();
                        }
                    }
                    case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE -> {
                        if (text != null) {
                            text.append(reader.getText());
                        }
                    }
                    default -> {
                        // Comments and instructions are nothing
                    }
                }
            }
            if (text != null && textGroup < groups.length && holdsText(text, attributes, children)) {
                groups[textGroup] = TypedValue.of(text.toString());
            }
        } else {
            reader.skipElement();
        }
        end = endOf();
        groups[0] = TypedValue.slice(data, start, end, Encoding.UTF_8);
    }

    // The element the parser starts reaches its attribute or its text, which is the record where
    // nothing but steps over a list of one follow; true where it was.
    private boolean text(final TypedValue[] groups, final String name, final int after) throws XMLStreamException {
        for (int step = after; step < route.length; step++) {
            if (route[step] instanceof Route.Step.Member
                || route[step] instanceof final Route.Step.Index index && index.index() != 0) {
                reader.skipElement();
                return false;
            }
        }
        final int at = startOf();
        final TypedValue value;
        if (TEXT.equals(name)) {
            value = ownText();
        } else {
            value = attribute(name.substring(1));
            reader.skipElement();
        }
        if (value == null) {
            return false;
        }
        Arrays.fill(groups, null);
        groups[0] = value;
        start = at;
        end = endOf();
        return true;
    }

    // The #text of the element the parser starts (X2), its children skipped unbuilt; null where it
    // has none. The parser is left at its end.
    private TypedValue ownText() throws XMLStreamException {
        final boolean attributes = reader.getAttributeCount() > 0;
        final StringBuilder text = new StringBuilder();
        boolean children = false;
        while (reader.next() != XMLStreamConstants.END_ELEMENT) {
            switch (reader.getEventType()) {
                case XMLStreamConstants.START_ELEMENT -> {
                    children = true;
                    reader.skipElement();
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE -> text.append(reader.getText());
                default -> {
                    // Comments and instructions are nothing
                }
            }
        }
        return holdsText(text, attributes, children) ? TypedValue.of(text.toString()) : null;
    }

    // The attribute of a local name, the last where two in different namespaces share it, as a
    // field and a member of the element's value read it; null where there is none
    private TypedValue attribute(final String local) {
        TypedValue value = null;
        for (int i = 0; i < reader.getAttributeCount(); i++) {
            if (local.equals(reader.getAttributeLocalName(i))) {
                value = TypedValue.of(reader.getAttributeValue(i));
            }
        }
        return value;
    }

    // The value of the element the parser starts (X2), built all the way down; the parser left at
    // its end.
    private TypedValue value() throws XMLStreamException {
        TypedValue.Map map = null;
        for (int i = 0; i < reader.getAttributeCount(); i++) {
            if (map == null) {
                map = new TypedValue.Map();
            }
            map.put(TypedValue.of("@" + reader.getAttributeLocalName(i)), TypedValue.of(reader.getAttributeValue(i)));
        }
        final boolean attributes = map != null;
        final StringBuilder text = new StringBuilder();
        boolean children = false;
        while (reader.next() != XMLStreamConstants.END_ELEMENT) {
            switch (reader.getEventType()) {
                case XMLStreamConstants.START_ELEMENT -> {
                    children = true;
                    if (map == null) {
                        map = new TypedValue.Map();
                    }
                    final TypedValue key = TypedValue.of(reader.getLocalName());
                    map.put(key, repeated(map.get(key), value()));
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE -> text.append(reader.getText());
                default -> {
                    // Comments and instructions are nothing
                }
            }
        }
        if (map == null) {
            return TypedValue.of(text.toString());
        }
        if (holdsText(text, attributes, children)) {
            map.put(TEXT_KEY, TypedValue.of(text.toString()));
        }
        return map;
    }

    // A child's value beside those of its name already read: the one value, or a list of them
    private static TypedValue repeated(final TypedValue before, final TypedValue value) {
        if (before == null) {
            return value;
        }
        if (before instanceof final TypedValue.List list) {
            list.append(value);
            return list;
        }
        final TypedValue.List list = new TypedValue.List();
        list.append(before);
        list.append(value);
        return list;
    }

    // Whether an element with children or attributes has a #text: not where its text is empty,
    // nor where, beside children, it is only the whitespace that lays them out
    private static boolean holdsText(final CharSequence text, final boolean attributes, final boolean children) {
        if (text.isEmpty() || !attributes && !children) {
            return false;
        }
        if (!children) {
            return true;
        }
        for (int i = 0; i < text.length(); i++) {
            if (!isLayout(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    // XML's whitespace, its production S: a space, a tab, a carriage return or a line feed. Not
    // Java's, which counts other spaces Unicode has, and which in XML are text.
    private static boolean isLayout(final char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }

    // Where the event the parser is at starts, and where the element it closes ends, in bytes
    private int startOf() throws XMLStreamException {
        return offsets.byteAt(reader.getLocationInfo().getStartingCharOffset());
    }

    private int endOf() throws XMLStreamException {
        return offsets.byteAt(reader.getLocationInfo().getEndingCharOffset());
    }

    private void unreadable(final XMLStreamException e, final Location at) {
        final String why = PLACE.matcher(String.valueOf(e.getMessage())).replaceFirst("");
        if (at == null || at.getCharacterOffset() < 0) {
            start = reader == null ? begin : offsets.byteAt(lastPlace());
            problem = "the XML cannot be read: " + why;
        } else {
            start = offsets.byteAt(at.getCharacterOffset());
            problem = "the XML cannot be read at byte " + (start - from) + " of its content (" + place(start)
                      + "): " + why;
        }
        end = start;
        finish();
    }

    // A document cut short: placed where the input ran out, its content's end, where Woodstox
    // places it at the last character it read
    private void cutShort(final WstxEOFException e) {
        start = valid;
        end = start;
        problem = "the XML cannot be read at byte " + (start - from) + " of its content (" + place(start) + "): "
                  + PLACE.matcher(String.valueOf(e.getMessage())).replaceFirst("");
        finish();
    }

    // A byte's line and its character on the line, each counted from 1 as an editor shows them:
    // counted here, from the byte the problem is placed at, so the two always agree
    private String place(final int at) {
        int line = 1;
        int lineStart = begin;
        for (int i = begin; i < at; i++) {
            if (data[i] == '\n') {
                line++;
                lineStart = i + 1;
            }
        }
        int character = 1;
        for (int i = lineStart; i < at; i++) {
            // A character is counted at its first byte, which no continuation byte is
            if ((data[i] & 0xC0) != 0x80) {
                character++;
            }
        }
        return "line " + line + ", character " + character + " of the line";
    }

    // Where the parser last was, in characters, for a fault Woodstox gave no place to
    private long lastPlace() {
        final XMLStreamLocation2 location = reader.getLocationInfo().getCurrentLocation();
        return Math.max(0, location.getCharacterOffset());
    }

    private void finish() {
        done = true;
        if (reader != null) {
            try {
                reader.closeCompletely();
            } catch (final XMLStreamException e) {
                // Nothing is held but the region's own bytes, which are the caller's
            }
        }
    }
}
