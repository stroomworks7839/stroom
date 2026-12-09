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
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.TextInput;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.TypedValue;

import com.ctc.wstx.exc.WstxEOFException;
import com.ctc.wstx.exc.WstxException;
import com.ctc.wstx.exc.WstxLazyException;
import org.codehaus.stax2.XMLStreamLocation2;
import org.codehaus.stax2.XMLStreamReader2;

import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.function.LongFunction;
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
/// no fields. **Group 0** is the record's own bytes (X5): over a region held, a slice of it, never
/// copied, so what a body hands on from it is placed in the input; over a stream read forward
/// (design 50 step 3c), a copy of them made as they are read, only where the template reads it
/// (Q-S2), and a record whose bytes are more than the limit is unreadable. An attribute's or
/// text's record is that text, placed at its element.
///
/// **The bytes** are read as UTF-8 (X6, D38) by [Utf8Reader], so the declaration's encoding is not
/// obeyed, and a byte order mark is passed over. The characters end at a byte that is no UTF-8:
/// the records before it are read, and the reading is unreadable where it lies. Woodstox places
/// what it reads in characters, which the [Utf8Reader] turns into bytes; at each element the
/// reading passes, what lies before it is let go, so a region read forward is held nowhere.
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


    private final XMLInputFactory factory;
    private final Utf8Reader characters;
    private final byte[] data;
    private final int from;
    private final LongFunction<String> shortfall;
    private final boolean image;
    private final int limit;
    private final Route.Step[] route;
    private final Map<String, Integer> fields;
    private final Projection[] built;

    /// Made at the first [#next], where what Woodstox throws making it is an answer, not a throw.
    private XMLStreamReader2 reader;

    /// The elements entered along the route, outermost first: the step each one's children are
    /// matched by, and how many children of that name have gone by.
    private final int[] steps;
    private final int[] seen;
    private int entered;

    /// Whether the document being read has reached its root element: an input that ends before
    /// one is the end of the documents, not a document cut short.
    private boolean rooted;


    private boolean done;
    private long start = NOWHERE;
    private long end = NOWHERE;
    private String problem;

    /// A reading of a region, held or read forward.
    ///
    /// @param factory   what makes the parser
    /// @param characters the region's characters, which place them among its bytes
    /// @param data      the array the region lies in, where it is held, its records' images slices
    ///                  of it; null where it is read forward
    /// @param from      where the region starts in the array, where it is held
    /// @param shortfall why the region cannot be read past where its text ended ([TextInput#problemAt]),
    ///                  asked with the most a place can be: its source short of its length, or
    ///                  bytes not text in its encoding; or null where it ended whole. Asked at its
    ///                  end, where Woodstox ran out, and for a fault in what the end cut short
    /// @param image     whether a record read forward is given its own bytes as group 0, which
    ///                  the text then keeps as they are read
    /// @param limit     the most bytes a record's image read forward may be
    /// @param route     the steps from each document's root element to its records
    /// @param fields    the group of each field the templates name, by name
    /// @param built     what is built of each field, by group from 1: its projection, or null where
    ///                  no template reads it (design 51 M15)
    XmlRecords(final XMLInputFactory factory,
               final Utf8Reader characters,
               final byte[] data,
               final int from,
               final LongFunction<String> shortfall,
               final boolean image,
               final int limit,
               final Route.Step[] route,
               final Map<String, Integer> fields,
               final Projection[] built) {
        this.factory = factory;
        this.characters = characters;
        this.data = data;
        this.from = from;
        this.shortfall = shortfall;
        this.image = image;
        this.limit = limit;
        this.route = route;
        this.fields = fields;
        this.built = built;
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
                if (textEnded() != null) {
                    return endedShort();
                }
                if (characters.notUtf8() >= 0) {
                    return notUtf8();
                }
                finish();
                return END;
            }
            if (problem != null) {
                // A record whose own bytes are more than the limit, unreadable where it lies
                finish();
                return UNREADABLE;
            }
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

    // Woodstox ran out of input: where the source ended short of its length, which a character
    // it cut short is no UTF-8 for; at the byte that is no UTF-8, which it was not given; between
    // documents, which is the end of them; or in a document cut short
    private int ranOut(final WstxEOFException e) {
        if (textEnded() != null) {
            return endedShort();
        }
        if (characters.notUtf8() >= 0) {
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

    // A fault Woodstox found where the characters ended, in the markup or text their end cut short,
    // which Woodstox may call a missing semicolon or a bad name, or with no place: the end's, the
    // text's where its source ended short or its bytes were not text in its encoding, else the byte
    // that is no UTF-8's. Before that, the fault is Woodstox's own.
    private int fault(final XMLStreamException e) {
        final Location at = e.getLocation();
        final boolean unplaced = at == null || at.getCharacterOffset() < 0;
        if (characters.ended() && (unplaced || characters.byteAt(at.getCharacterOffset()) >= characters.cut())) {
            if (textEnded() != null) {
                return endedShort();
            }
            if (characters.notUtf8() >= 0) {
                return notUtf8();
            }
        }
        unreadable(e, at);
        return UNREADABLE;
    }

    // Why the text cannot be read past where it ended, or null where it ended whole: asked once
    // Woodstox has read all of it, as it has at its end and in what its end cut short
    private String textEnded() {
        return shortfall.apply(Long.MAX_VALUE);
    }

    // Counted from the region's start, which is the stream's, as the text counts its bytes
    @Override
    public long start() {
        return start;
    }

    @Override
    public long end() {
        return end;
    }

    @Override
    public String problem() {
        return problem;
    }

    @Override
    public void close() {
        finish();
    }

    // The parser, over the region's characters: UTF-8, a byte order mark passed over, and ending
    // at the first byte that is no UTF-8, so that the records before it are read and it is refused
    // where it lies, not read as a replacement character
    private void open() throws XMLStreamException {
        reader = (XMLStreamReader2) factory.createXMLStreamReader(characters);
    }

    // The byte that is no UTF-8, once the records before it are read
    private int notUtf8() {
        start = characters.notUtf8();
        end = start;
        problem = "the XML cannot be read at byte " + start + " of its content (" + characters.place(start)
                  + "): its bytes are not UTF-8, which XML is read as here";
        finish();
        return UNREADABLE;
    }

    // A region that ended short of the length it knows, unreadable where it ended, as a region held
    // whole is
    private int endedShort() {
        start = characters.decoded();
        end = start;
        problem = textEnded();
        finish();
        return UNREADABLE;
    }

    // Whether Woodstox ran out where one document may end and another start: in a prolog or
    // epilog, its words, and with nothing after the last markup but whitespace. An input cut
    // short in a start tag, a declaration, a comment or an instruction ends otherwise.
    private boolean betweenDocuments(final WstxEOFException e) {
        final String said = String.valueOf(e.getMessage());
        return (said.contains("EOF in prolog") || said.contains("EOF in epilog")) && characters.endsBetweenMarkup();
    }

    // Move to the next record and read it into the groups; false at the end of the region.
    private boolean seek(final TypedValue[] groups) throws XMLStreamException {
        while (reader.hasNext()) {
            switch (reader.next()) {
                case XMLStreamConstants.DTD -> throw new WstxException(
                        "it declares a document type, which is never read: what it declares could fetch "
                        + "what is outside the input or expand without bound", reader.getLocation());
                case XMLStreamConstants.START_ELEMENT -> {
                    characters.release(startOf());
                    if (element(groups)) {
                        return true;
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    characters.release(startOf());
                    entered--;
                }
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
                pass();
                return false;
            }
            final int place = seen[entered - 1]++;
            step = parent + 1;
            if (step < route.length && route[step] instanceof final Route.Step.Index index) {
                if (index.index() != place) {
                    pass();
                    return false;
                }
                step++;
            }
        }
        // One element is a list of one to whatever steps over a list follow it
        while (step < route.length && !(route[step] instanceof Route.Step.Member)) {
            if (route[step] instanceof final Route.Step.Index index && index.index() != 0) {
                pass();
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
                if (group != null && group < groups.length && built[group] != null) {
                    groups[group] = TypedValue.of(reader.getAttributeValue(i));
                }
            }
            final Integer textGroup = fields.get(TEXT);
            final StringBuilder text = textGroup == null || built[textGroup] == null ? null : new StringBuilder();
            boolean children = false;
            while (reader.next() != XMLStreamConstants.END_ELEMENT) {
                switch (reader.getEventType()) {
                    case XMLStreamConstants.START_ELEMENT -> {
                        children = true;
                        final Integer group = fields.get(reader.getLocalName());
                        if (group != null && group < groups.length && built[group] != null) {
                            groups[group] = repeated(groups[group], value(built[group]));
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
        groups[0] = image();
    }

    // The record's own bytes (X5): a slice of the region where it is held; a copy of them where it is
    // read forward and the template reads group 0; else nothing. One more than the limit is the
    // problem, placed at the record, not a fault Woodstox found, which a byte read ahead past the
    // record could be taken for.
    private TypedValue image() {
        problem = null;
        if (data != null) {
            return TypedValue.slice(data, from + (int) start, from + (int) end, Encoding.UTF_8);
        }
        if (!image) {
            return null;
        }
        final byte[] bytes = characters.take(start, end);
        if (bytes == null) {
            problem = "the XML cannot be read at byte " + start + " of its content (" + characters.place(start)
                      + "): the record's bytes are more than " + limit + ", the most a record's image holds";
            return null;
        }
        return TypedValue.utf8(bytes);
    }

    // Pass over the element the parser starts, which is not on the route, letting go of what lies
    // before each element within it, so that passing over one is held nowhere
    private void pass() throws XMLStreamException {
        int depth = 1;
        while (depth > 0) {
            final int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                depth++;
                characters.release(startOf());
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                depth--;
                characters.release(startOf());
            }
        }
    }

    // The element the parser starts reaches its attribute or its text, which is the record where
    // nothing but steps over a list of one follow; true where it was.
    private boolean text(final TypedValue[] groups, final String name, final int after) throws XMLStreamException {
        for (int step = after; step < route.length; step++) {
            if (route[step] instanceof Route.Step.Member
                || route[step] instanceof final Route.Step.Index index && index.index() != 0) {
                pass();
                return false;
            }
        }
        final long at = startOf();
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
        problem = null;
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

    // The value of the element the parser starts (X2), built as its projection says, the parser left
    // at its end: an attribute or a child it does not read is passed over, and the element is the
    // same kind of value however little of it is built, a map where it has attributes or children
    // and its text where it has neither (design 51 M15).
    private TypedValue value(final Projection projection) throws XMLStreamException {
        TypedValue.Map map = null;
        for (int i = 0; i < reader.getAttributeCount(); i++) {
            if (map == null) {
                map = new TypedValue.Map();
            }
            final String name = "@" + reader.getAttributeLocalName(i);
            if (projection.member(name) != null) {
                map.put(TypedValue.of(name), TypedValue.of(reader.getAttributeValue(i)));
            }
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
                    final Projection child = projection.member(reader.getLocalName());
                    if (child == null) {
                        reader.skipElement();
                    } else {
                        final TypedValue key = TypedValue.of(reader.getLocalName());
                        map.put(key, repeated(map.get(key), value(child)));
                    }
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
        if (projection.member(TEXT) != null && holdsText(text, attributes, children)) {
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
    private long startOf() throws XMLStreamException {
        return characters.byteAt(reader.getLocationInfo().getStartingCharOffset());
    }

    private long endOf() throws XMLStreamException {
        return characters.byteAt(reader.getLocationInfo().getEndingCharOffset());
    }

    private void unreadable(final XMLStreamException e, final Location at) {
        final String why = PLACE.matcher(String.valueOf(e.getMessage())).replaceFirst("");
        final long placed = at == null || at.getCharacterOffset() < 0
                ? NOWHERE
                : characters.byteAt(at.getCharacterOffset());
        if (placed == NOWHERE) {
            start = reader == null ? characters.begin() : characters.byteAt(lastPlace());
            problem = "the XML cannot be read: " + why;
        } else {
            start = placed;
            problem = "the XML cannot be read at byte " + start + " of its content (" + characters.place(start)
                      + "): " + why;
        }
        end = start;
        finish();
    }

    // A document cut short: placed where the input ran out, its content's end, where Woodstox
    // places it at the last character it read
    private void cutShort(final WstxEOFException e) {
        start = characters.decoded();
        end = start;
        problem = "the XML cannot be read at byte " + start + " of its content (" + characters.place(start) + "): "
                  + PLACE.matcher(String.valueOf(e.getMessage())).replaceFirst("");
        finish();
    }

    // Where the parser last was, in characters, for a fault Woodstox gave no place to
    private long lastPlace() {
        final XMLStreamLocation2 location = reader.getLocationInfo().getCurrentLocation();
        return Math.max(0, location.getCharacterOffset());
    }

    // Done, and the source closed: by the parser, or, where the parser was never made, as when
    // Woodstox refused the declaration it reads making it, here
    private void finish() {
        done = true;
        try {
            if (reader != null) {
                reader.closeCompletely();
            } else {
                characters.close();
            }
        } catch (final XMLStreamException | IOException e) {
            // Nothing is held: a region held is the caller's, and a stream's source has been
            // let go of as far as it can be, a failure of it the input's, which is unchecked
        }
    }
}
