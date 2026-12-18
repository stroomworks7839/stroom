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

import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordFields;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.Routes;
import stroom.shapeshifter.engine.format.TextInput;
import stroom.shapeshifter.engine.format.Verbatim;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.TypedValue;

import com.ctc.wstx.exc.WstxEOFException;
import com.ctc.wstx.exc.WstxException;
import com.ctc.wstx.exc.WstxLazyException;
import org.codehaus.stax2.XMLStreamLocation2;
import org.codehaus.stax2.XMLStreamReader2;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongFunction;
import java.util.regex.Pattern;
import javax.xml.stream.Location;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;

/// One region read as XML (design 42 §9e step 3b, rulings X2–X7): each document's root element in
/// turn, the routes walked within it at once as XML reads them ([XmlRoutes], design 51 step 4b2),
/// and each element, attribute or text a route reaches a record at that route's pick, in the
/// order the document holds them: an element's attributes, then its text or what lies inside it.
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
/// `@name` and `#text` reach the attribute or the text, as a record of text alone, placed at its
/// element: ending where the element ends, or where its start tag does where a route goes on into
/// it. Whatever is on no route is skipped by Woodstox unbuilt.
///
/// **A record** fills the groups its pick reads, by member name, and skips every child it
/// does not read unbuilt; a field it has not got is absent, and an element that is its text has
/// no fields. An item, the root element a `for-each` walks (design 51 M16), is built whole as
/// group 1. **Group 0**, where the pick reads it, is the record itself, the element built whole as X2
/// builds a value, its fields its members (design 52 F3). **Its image**, `image()`, is the
/// record's own bytes (X5): over a region held, a slice of it, never copied, so what a body hands on
/// from it is placed in the input; over a stream read forward (design 50 step 3c), a copy of them
/// made as they are read, only where its pick reads it (Q-S2), and a record whose bytes are more
/// than the limit is unreadable. An attribute's or text's record is that text, its image too,
/// placed at its element.
///
/// **The bytes** are read as UTF-8 (X6, D38) by [Utf8Reader], so the declaration's encoding is not
/// obeyed, and a byte order mark is passed over. The characters end at a byte that is no UTF-8:
/// the records before it are read, and the reading is unreadable where it lies. Woodstox places
/// what it reads in characters, which the [Utf8Reader] turns into bytes; at each element the
/// reading passes, what lies before it is let go, so a region read forward is held nowhere.
///
/// **Copying through** (design 52 §10.3), a reading made passing says what it passes over as
/// [Records#PASSED], in document order among its records, as it reads it, holding none of it: the
/// start tag of each element a route reaches, with the attributes no route picks, before its
/// attribute records, and its end tag after what lies inside it; each element on no route, its
/// tags and what lies inside them; and comments, processing instructions and text. Where a route
/// reaches an element's `#text` and it has one, the text is the record, joined, and what else the
/// element holds is passed after it, in its order, with the element's end: that element alone is
/// held, to its end, since its text is one record. A reading that ends unreadable closes every
/// element whose start it passed before it says [Records#END].
///
/// **What cannot be read** is [Records#UNREADABLE] once, with Woodstox's reason and place, and
/// then [Records#END], as JSON's is (P3). A document type declaration is refused where it is
/// found, before anything it declares could be expanded or fetched.
final class XmlRecords implements Records {

    // The member an element's text is, beside its children or attributes (X2)
    private static final String TEXT = XmlRoutes.TEXT;
    private static final TypedValue TEXT_KEY = TypedValue.of(TEXT);
    /// The namespace bindings of an element, or a scope, that has none: shared, as most do.
    private static final String[] NO_BINDINGS = new String[0];
    /// An element's end, passed as it is: written, never changed.
    private static final Verbatim END_TAG = endTag();

    // Woodstox's account of where a fault is, which the problem gives in bytes, not characters
    private static final Pattern PLACE = Pattern.compile("\\s*at \\[row,col[^\\]]*\\]: \\[\\d+,\\d+\\]$");


    private final XMLInputFactory factory;
    private final Utf8Reader characters;
    private final byte[] data;
    private final int from;
    private final LongFunction<String> shortfall;
    private final boolean[] images;
    private final boolean[] copies;
    /// By pick, whether a record's elements keep the order their children came in (design 52 G3).
    private final boolean[] orders;
    /// Whether what is passed over is said, as [Records#PASSED], to be copied through.
    private final boolean passing;
    private final int limit;
    private final Routes routes;
    private final int[] picks;
    private final RecordFields[] fields;

    /// Made at the first [#next], where what Woodstox throws making it is an answer, not a throw.
    private XMLStreamReader2 reader;
    /// The parser as [#reader] reads through it, keeping a record's events, where a pick copies; null
    /// where none does, the parser read directly.
    private RecordingReader recording;
    /// By level entered, the bindings the element there declares, as `prefix, uri` pairs, which a
    /// record copied within it is copied with (design 52 §10.2); kept only where a pick copies.
    private final String[][] declared;

    /// The elements entered on the routes, outermost first: the state each one's children are
    /// matched in, and how many children of each name it goes on by have gone by, by its slot.
    private final int[] states;
    private final int[][] seen;
    private int entered;
    /// Passing, how deep the reading is in an element no route goes into, passed as it is read.
    private int skipped;

    /// The records an element's start gave beyond the first, its attributes' and its text, still
    /// to be answered: their picks, values, and where they lie.
    private final int[] pendingPicks;
    private final TypedValue[] pendingValues;
    private final Verbatim[] pendingVerbatims;
    private int pending;
    private int answered;
    private long pendingStart;
    private long pendingEnd;

    /// The pick of the record last read.
    private int pick;
    /// Whether the record being built keeps the order of its elements' children, as its pick says.
    private boolean ordering;

    /// Whether the document being read has reached its root element: an input that ends before
    /// one is the end of the documents, not a document cut short.
    private boolean rooted;


    private boolean done;
    private long start = NOWHERE;
    private long end = NOWHERE;
    private String problem;
    private TypedValue image;
    private Verbatim verbatim;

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
    /// @param images    by pick, whether a record read forward is given its own bytes as its image,
    ///                  which the text then keeps as they are read where any is
    /// @param copies    by pick, whether a record's events are kept as it is read, to be copied as it
    ///                  stood (design 52 §10.2)
    /// @param orders    by pick, whether a record's elements keep the order their children came in, for
    ///                  `children` (design 52 G3)
    /// @param passing   whether what is passed over is said, to be copied through (design 52 §10.3)
    /// @param limit     the most bytes a record's image read forward may be
    /// @param routes    the routes from each document's root element to its records, as XML reads
    ///                  them
    /// @param picks     the pick each route is
    /// @param fields    by pick, the group of each field its templates name, and what is built of
    ///                  each (design 51 M15)
    XmlRecords(final XMLInputFactory factory,
               final Utf8Reader characters,
               final byte[] data,
               final int from,
               final LongFunction<String> shortfall,
               final boolean[] images,
               final boolean[] copies,
               final boolean[] orders,
               final boolean passing,
               final int limit,
               final Routes routes,
               final int[] picks,
               final RecordFields[] fields) {
        this.factory = factory;
        this.characters = characters;
        this.data = data;
        this.from = from;
        this.shortfall = shortfall;
        this.images = images;
        this.copies = copies;
        this.orders = orders;
        this.passing = passing;
        this.limit = limit;
        this.routes = routes;
        this.picks = picks;
        this.fields = fields;
        this.states = new int[routes.depth() + 1];
        this.seen = new int[routes.depth() + 1][routes.widest()];
        // Passing, an element's start tag and what follows its text are pending beside its records
        final int most = routes.widest() + 2;
        this.pendingPicks = new int[most];
        this.pendingValues = new TypedValue[most];
        this.pendingVerbatims = new Verbatim[most];
        this.declared = new String[routes.depth() + 1][];
    }

    @Override
    public int next(final TypedValue[] groups) {
        image = null;
        verbatim = null;
        if (done) {
            return passing ? closed() : END;
        }
        if (answered < pending) {
            return pended(groups);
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
            return pick;
        } catch (final Verbatim.TooLarge | TextTooLarge e) {
            // A record kept from a stream read forward, past what it may hold, as its image is; or
            // an element's text, gathered from many, past what a text may be
            problem = "the XML cannot be read at byte " + start + " of its content (" + characters.place(start)
                      + "): " + e.getMessage();
            end = start;
            finish();
            return UNREADABLE;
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
    public TypedValue image() {
        return image;
    }

    @Override
    public Verbatim verbatim() {
        return verbatim;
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
        if (passing) {
            // What is passed over whole is kept as it is read, to be copied through
            recording = new RecordingReader(reader, limit);
            reader = recording;
            return;
        }
        for (final boolean copy : copies) {
            if (copy) {
                recording = new RecordingReader(reader, limit);
                reader = recording;
                return;
            }
        }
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
                    if (skipped > 0) {
                        skipped++;
                        return passed(startTag(Routes.NONE));
                    }
                    if (element(groups)) {
                        return true;
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    characters.release(startOf());
                    if (skipped > 0) {
                        skipped--;
                        return passed(END_TAG);
                    }
                    entered--;
                    if (passing) {
                        return passed(END_TAG);
                    }
                }
                case XMLStreamConstants.END_DOCUMENT -> rooted = false;
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE -> {
                    // Text inside the root element: Woodstox reports no layout outside it, which
                    // XSLT's tree does not hold either
                    if (passing) {
                        final Verbatim text = new Verbatim();
                        text.text(reader.getText());
                        return passed(text);
                    }
                }
                case XMLStreamConstants.COMMENT -> {
                    if (passing) {
                        final Verbatim comment = new Verbatim();
                        comment.comment(reader.getText());
                        return passed(comment);
                    }
                }
                case XMLStreamConstants.PROCESSING_INSTRUCTION -> {
                    if (passing) {
                        final Verbatim instruction = new Verbatim();
                        instruction.processingInstruction(reader.getPITarget(), emptyIfNull(reader.getPIData()));
                        return passed(instruction);
                    }
                }
                default -> {
                    // Where one document ends and the next starts
                }
            }
        }
        return false;
    }

    // The parser is at an element's start: a record, an element a route goes into or reaches the
    // text of, or on no route, passed over. True where a record was read into the groups.
    private boolean element(final TypedValue[] groups) throws XMLStreamException {
        rooted = true;
        final int state;
        if (entered == 0) {
            // The root element, a list of one, which the routes start at
            state = Routes.START;
        } else {
            final int level = entered - 1;
            final int slot = routes.slot(states[level], reader.getLocalName());
            if (slot == Routes.NONE) {
                return passOver();
            }
            state = routes.element(routes.memberAt(states[level], slot), seen[level][slot]++);
            if (state == Routes.NONE) {
                return passOver();
            }
        }
        final int ends = routes.ends(state);
        if (ends != Routes.NONE) {
            pick = picks[ends];
            record(groups);
            return true;
        }
        return within(groups, state);
    }

    // The element the parser starts, which routes go on into: each attribute a route reaches a
    // record, then its text, where a route reaches that, or what lies inside it, entered where a
    // route goes into its children. True where a record was read into the groups, the first of them.
    private boolean within(final TypedValue[] groups, final int state) throws XMLStreamException {
        pending = 0;
        answered = 0;
        if (passing) {
            passPending(startTag(state));
        }
        int text = Routes.NONE;
        boolean attributes = false;
        boolean children = false;
        for (int slot = 0; slot < routes.members(state); slot++) {
            final String name = routes.name(state, slot);
            if (TEXT.equals(name)) {
                text = routes.ends(routes.memberAt(state, slot));
            } else if (XmlRoutes.attribute(name)) {
                attributes = true;
            } else {
                children = true;
            }
        }
        if (attributes) {
            attributes(state);
        }
        pendingStart = startOf();
        if (children) {
            // Its attributes lie in its start tag, and its children are read as the walk goes on
            pendingEnd = endOf();
            if (recording != null) {
                declared[entered] = declarations();
            }
            states[entered] = state;
            Arrays.fill(seen[entered], 0);
            entered++;
        } else {
            if (passing && text == Routes.NONE) {
                // What it holds is passed as it is read, and its end
                skipped = 1;
            } else if (passing) {
                passContent(text);
            } else if (text != Routes.NONE) {
                // Placed at the element, should its text be too much to read
                start = pendingStart;
                final TypedValue own = ownText();
                pend(text, own, own != null && copies(text) ? asText(own) : null);
            } else {
                reader.skipElement();
            }
            pendingEnd = endOf();
        }
        if (answered < pending) {
            pended(groups);
            return true;
        }
        return false;
    }

    // Passing, the start tag of the element the parser starts: its name, the bindings it declares,
    // and the attributes no route from its state picks, which its attribute records follow; every
    // attribute where it is on no route, its state NONE
    private Verbatim startTag(final int state) {
        final Verbatim tag = new Verbatim();
        tag.startElement(RecordingReader.qualified(reader.getPrefix(), reader.getLocalName()),
                emptyIfNull(reader.getNamespaceURI()));
        for (int i = 0; i < reader.getNamespaceCount(); i++) {
            tag.namespace(emptyIfNull(reader.getNamespacePrefix(i)), emptyIfNull(reader.getNamespaceURI(i)));
        }
        final int count = reader.getAttributeCount();
        for (int i = 0; i < count; i++) {
            final String local = reader.getAttributeLocalName(i);
            if (state == Routes.NONE || routes.slot(state, "@" + local) == Routes.NONE
                || namedAgain(local, i, count)) {
                tag.attribute(RecordingReader.qualified(reader.getAttributePrefix(i), local),
                        reader.getAttributeValue(i));
            }
        }
        return tag;
    }

    // Passing, what lies inside the element the parser starts, whose #text a route reaches: its text a
    // record where it has one, and what else it holds passed after it with its end; else all it
    // holds passed, its text too. Held to its end, since its text is one record. The parser is left
    // at its end.
    private void passContent(final int text) throws XMLStreamException {
        final boolean attributes = reader.getAttributeCount() > 0;
        // Held, so bounded as a record kept is, and placed at the element if it is too much
        start = pendingStart;
        final Verbatim all = new Verbatim(limit);
        final Verbatim rest = new Verbatim(limit);
        final StringBuilder chars = new StringBuilder();
        boolean children = false;
        while (reader.next() != XMLStreamConstants.END_ELEMENT) {
            switch (reader.getEventType()) {
                case XMLStreamConstants.START_ELEMENT -> {
                    children = true;
                    final Verbatim child = whole();
                    all.append(child);
                    rest.append(child);
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE -> {
                    chars.append(reader.getText());
                    all.text(reader.getText());
                }
                case XMLStreamConstants.COMMENT -> {
                    all.comment(reader.getText());
                    rest.comment(reader.getText());
                }
                case XMLStreamConstants.PROCESSING_INSTRUCTION -> {
                    all.processingInstruction(reader.getPITarget(), emptyIfNull(reader.getPIData()));
                    rest.processingInstruction(reader.getPITarget(), emptyIfNull(reader.getPIData()));
                }
                default -> {
                    // Nothing else lies inside an element: entities are replaced, and a DTD is refused
                }
            }
        }
        all.endElement();
        rest.endElement();
        if (text != Routes.NONE && holdsText(chars, attributes, children)) {
            final TypedValue own = TypedValue.of(chars.toString());
            pend(text, own, copies(text) ? asText(own) : null);
            passPending(rest);
        } else {
            passPending(all);
        }
    }

    // The element the parser starts, on no route: passing, its start tag passed, and what it holds
    // and its end as they are read
    private boolean passOver() throws XMLStreamException {
        if (!passing) {
            pass();
            return false;
        }
        skipped = 1;
        return passed(startTag(Routes.NONE));
    }

    private static Verbatim endTag() {
        final Verbatim end = new Verbatim();
        end.endElement();
        return end;
    }

    // Passing, once the reading is done: the end of each element whose start was passed, innermost
    // first, so that a reading ended unreadable leaves nothing open; then the end
    private int closed() {
        if (skipped > 0) {
            skipped--;
        } else if (entered > 0) {
            entered--;
        } else {
            return END;
        }
        passed(END_TAG);
        return PASSED;
    }

    // The element the parser starts, kept whole as it is read, the parser left at its end
    private Verbatim whole() throws XMLStreamException {
        recording.begin(inherited());
        recording.skipElement();
        return recording.take();
    }

    // What was passed over, answered now
    private boolean passed(final Verbatim events) {
        verbatim = events;
        pick = PASSED;
        return true;
    }

    // What was passed over, answered in turn among the records an element's start gave
    private void passPending(final Verbatim events) {
        pendingPicks[pending] = PASSED;
        pendingValues[pending] = null;
        pendingVerbatims[pending] = events;
        pending++;
    }

    // A record an element's start gave, to be answered in turn, with its events where its pick copies;
    // none where it was not there
    private void pend(final int route, final TypedValue value, final Verbatim kept) {
        if (route != Routes.NONE && value != null) {
            pendingPicks[pending] = picks[route];
            pendingValues[pending] = value;
            pendingVerbatims[pending] = kept;
            pending++;
        }
    }

    // Whether the pick a route ends at copies its records
    private boolean copies(final int route) {
        return route != Routes.NONE && copies[picks[route]];
    }

    // A text record as it stood: its text
    private static Verbatim asText(final TypedValue text) {
        final Verbatim kept = new Verbatim();
        kept.text(text.toString());
        return kept;
    }

    // An attribute record as it stood: the attribute, and its prefix's binding where it has one, which
    // the element it is copied onto must have
    private Verbatim asAttribute(final int index) {
        final Verbatim kept = new Verbatim();
        final String prefix = reader.getAttributePrefix(index);
        if (prefix == null || prefix.isEmpty()) {
            kept.attribute(reader.getAttributeLocalName(index), reader.getAttributeValue(index));
        } else {
            kept.namespace(prefix, reader.getAttributeNamespace(index));
            kept.attribute(prefix + ":" + reader.getAttributeLocalName(index), reader.getAttributeValue(index));
        }
        return kept;
    }

    // The bindings the element the parser is at declares, as prefix, uri pairs
    private String[] declarations() {
        final int count = reader.getNamespaceCount();
        if (count == 0) {
            return NO_BINDINGS;
        }
        final String[] pairs = new String[count * 2];
        for (int i = 0; i < count; i++) {
            pairs[i * 2] = emptyIfNull(reader.getNamespacePrefix(i));
            pairs[i * 2 + 1] = emptyIfNull(reader.getNamespaceURI(i));
        }
        return pairs;
    }

    // The bindings in scope from the levels entered, the innermost of a prefix's winning, as prefix,
    // uri pairs
    private String[] inherited() {
        Map<String, String> scope = null;
        for (int level = 0; level < entered; level++) {
            final String[] pairs = declared[level];
            for (int i = 0; i < pairs.length; i += 2) {
                if (scope == null) {
                    scope = new LinkedHashMap<>();
                }
                scope.put(pairs[i], pairs[i + 1]);
            }
        }
        // Most documents declare nothing above their records, and a record each is many
        if (scope == null) {
            return NO_BINDINGS;
        }
        final String[] pairs = new String[scope.size() * 2];
        int i = 0;
        for (final Map.Entry<String, String> binding : scope.entrySet()) {
            pairs[i++] = binding.getKey();
            pairs[i++] = binding.getValue();
        }
        return pairs;
    }

    private static String emptyIfNull(final String text) {
        return text == null ? "" : text;
    }

    // The next record an element's start gave, read into the groups: text, the record and its image
    // alike; or what was passed over, which has none
    private int pended(final TypedValue[] groups) {
        Arrays.fill(groups, null);
        groups[0] = pendingValues[answered];
        image = groups[0];
        verbatim = pendingVerbatims[answered];
        pendingValues[answered] = null;
        pendingVerbatims[answered] = null;
        pick = pendingPicks[answered];
        answered++;
        start = pendingStart;
        end = pendingEnd;
        problem = null;
        return pick;
    }

    // The element the parser starts is a record: its fields read, the rest skipped, and its bytes
    // its image.
    private void record(final TypedValue[] groups) throws XMLStreamException {
        Arrays.fill(groups, null);
        start = startOf();
        final boolean copy = copies[pick];
        if (copy) {
            recording.begin(inherited());
        }
        ordering = orders[pick];
        final RecordFields read = fields[pick];
        if (read.item()) {
            // An item, built whole (design 51 M16)
            groups[1] = value(Projection.WHOLE);
        } else if (read.record()) {
            // The record itself, built whole as group 0, and its fields its members (design 52 F3):
            // an element of text alone is that text, which is its one field's
            final TypedValue whole = value(Projection.WHOLE);
            groups[0] = whole;
            read.fill(whole, groups);
            final int textGroup = read.group(TEXT);
            if (!(whole instanceof TypedValue.Map) && textGroup != 0 && textGroup < groups.length) {
                groups[textGroup] = whole;
            }
        } else if (!read.isEmpty()) {
            final boolean attributes = reader.getAttributeCount() > 0;
            for (int i = 0; i < reader.getAttributeCount(); i++) {
                final int group = read.group("@" + reader.getAttributeLocalName(i));
                if (group != 0 && group < groups.length && read.built(group) != null) {
                    groups[group] = TypedValue.of(reader.getAttributeValue(i));
                }
            }
            final int textGroup = read.group(TEXT);
            final StringBuilder text = textGroup == 0 || read.built(textGroup) == null ? null : new StringBuilder();
            boolean children = false;
            while (reader.next() != XMLStreamConstants.END_ELEMENT) {
                switch (reader.getEventType()) {
                    case XMLStreamConstants.START_ELEMENT -> {
                        children = true;
                        final int group = read.group(reader.getLocalName());
                        if (group != 0 && group < groups.length && read.built(group) != null) {
                            groups[group] = repeated(groups[group], value(read.built(group)));
                        } else {
                            reader.skipElement();
                        }
                    }
                    case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE -> {
                        if (text != null) {
                            gather(text);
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
        verbatim = copy ? recording.take() : null;
        // An item has no image (design 51 M16): what a walk binds is the value alone
        final TypedValue made = makeImage();
        image = read.item() ? null : made;
    }

    // The record's own bytes (X5): a slice of the region where it is held; a copy of them where it is
    // read forward and the template reads image(); else nothing. One more than the limit is the
    // problem, placed at the record, not a fault Woodstox found, which a byte read ahead past the
    // record could be taken for.
    private TypedValue makeImage() {
        problem = null;
        image = null;
        if (data != null) {
            return TypedValue.slice(data, from + (int) start, from + (int) end, Encoding.UTF_8);
        }
        if (!images[pick]) {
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

    // Pass over the element the parser starts, which is on no route, letting go of what lies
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
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE -> gather(text);
                default -> {
                    // Comments and instructions are nothing
                }
            }
        }
        return holdsText(text, attributes, children) ? TypedValue.of(text.toString()) : null;
    }

    // The records of the attributes a route ends at, queued in the order the start tag holds them,
    // so that they come as the input holds them whatever order the routes name them in
    private void attributes(final int state) {
        final int count = reader.getAttributeCount();
        for (int i = 0; i < count; i++) {
            final String local = reader.getAttributeLocalName(i);
            final int slot = routes.slot(state, "@" + local);
            if (slot != Routes.NONE && !namedAgain(local, i, count)) {
                final int route = routes.ends(routes.memberAt(state, slot));
                pend(route, TypedValue.of(reader.getAttributeValue(i)), copies(route) ? asAttribute(i) : null);
            }
        }
    }

    // Whether a later attribute of the start tag has the same local name, in another namespace: the
    // last of a name is the one read, as an element's fields read it
    private boolean namedAgain(final String local, final int at, final int count) {
        for (int i = at + 1; i < count; i++) {
            if (local.equals(reader.getAttributeLocalName(i))) {
                return true;
            }
        }
        return false;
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
                        if (projection.member(TEXT) == null) {
                            // A map now, whose #text nothing reads: what was gathered is let go
                            text.setLength(0);
                        }
                    }
                    final Projection child = projection.member(reader.getLocalName());
                    if (child == null) {
                        reader.skipElement();
                    } else {
                        final TypedValue key = TypedValue.of(reader.getLocalName());
                        map.put(key, repeated(map.get(key), value(child)));
                        if (ordering) {
                            map.cameNext(key);
                        }
                    }
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE -> {
                    // Text is the element's value while it has no attributes or children, and its
                    // #text beside them only where that is read: else it is passed over unheld
                    if (map == null || projection.member(TEXT) != null) {
                        gather(text);
                    }
                }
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
        map.markElement();
        return map;
    }

    // The text event the parser is at, added to an element's text, which may be no longer than the
    // limit: Woodstox bounds a text, joined across comments, and an element's text is any number of
    // them, one between each of its children
    private void gather(final StringBuilder text) {
        final String more = reader.getText();
        if ((long) text.length() + more.length() > limit) {
            throw new TextTooLarge(limit);
        }
        text.append(more);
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

    // An element's text, gathered, past the most a text may be: the record is unreadable where it lies
    private static final class TextTooLarge extends RuntimeException {

        private TextTooLarge(final int limit) {
            super("an element's text is more than " + limit + " characters, the most a text read holds");
        }
    }
}
