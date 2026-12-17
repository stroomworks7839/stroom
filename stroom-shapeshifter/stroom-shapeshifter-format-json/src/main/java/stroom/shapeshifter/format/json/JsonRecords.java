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

import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordFields;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.Routes;
import stroom.shapeshifter.engine.format.TextInput;
import stroom.shapeshifter.engine.format.Verbatim;
import stroom.shapeshifter.engine.format.WholeStream;
import stroom.shapeshifter.engine.value.TypedValue;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.ObjectWriteContext;
import tools.jackson.core.TokenStreamLocation;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.core.json.JsonFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.regex.Pattern;

/// One region read as JSON (design 42 §9b step 1c, rulings P2–P4): each top-level value in turn,
/// the routes walked within it at once ([Routes], design 51 step 4b2), and each node a route
/// reaches a record at that route's pick, in the order the document holds them.
///
/// **The walk.** The routes' steps are the containers to go into, a member by name in an object
/// and an element, or every element, of an array; whatever is on no route is skipped by Jackson
/// unbuilt, and a value that is not a container a step goes into is passed over, so a route finds
/// what is there and nothing else. A member named twice on a route is gone into at each, being what
/// the document holds, where a field named twice keeps the last.
///
/// **A record** fills the groups its pick reads, by member name, and skips every other member
/// unbuilt. A string is UTF-8 bytes; an integer an integer, or its text where a `long` cannot hold
/// it (P4); a fraction or exponent a double, or its text where a `double` cannot; `true` and
/// `false` booleans; an object a map and an array a list, filled all the way down; and `null`
/// absence, held as an entry in a map or a list as a failed capture's is. A record that is not an
/// object has no fields, and is its image alone. An item, a top-level value a `for-each` walks
/// (design 51 M16), is built whole as group 1, whatever it is.
///
/// **Group 0**, where the template reads it, is the record itself, built whole, its fields its
/// members (design 52 F3). **Its image**, `image()`, where the template reads that, is the record's
/// compact form, Jackson's, written as the record is read and so in the one pass, with every number
/// as its text came, so an identifier prints as it was sent. It is never the record's own bytes, so
/// what a record's body hands on is not placed in the input; where the record lies is its byte
/// offsets alone.
///
/// **As it stood** (design 52 §10.2), a record whose pick copies is kept as the events Stroom's
/// `JSONParser` would write it as, while it is read: an object a `map`, an array an `array`, and a
/// string, number, boolean or null a `string`, `number`, `boolean` or `null` element holding its
/// text, a number as it was written; each a member's element with its name as `key`, and all in
/// `http://www.w3.org/2013/XSL/json`, which a sink declares wherever it is not in scope.
///
/// **Copying through** (design 52 §10.3), a reading made passing says what it passes over as
/// [Records#PASSED], in the same form and in document order among its records, as it reads it,
/// holding none of it: the start and end of each container a route goes into, and each value on no
/// route, token by token. A reading that ends
/// unreadable closes every element whose start it passed before it says [Records#END].
///
/// **What cannot be read** is [Records#UNREADABLE] once, with Jackson's reason and the byte and line
/// it gave, and then [Records#END] (P3): Jackson cannot find its feet in a document it has lost,
/// and guessing at where the next value starts would be the format's shape lost. Three cases are
/// answered here, not left to Jackson: a region whose first bytes Jackson takes for UTF-16 or UTF-32,
/// since the bytes are read as they are and an embedded reader opens UTF-8 (§2, D38), and a
/// Jackson that read another encoding has no byte offsets to place a record by; a prefix Jackson
/// cannot decide an encoding for at all, which it throws on as the parser is made, and which is
/// why the parser is made in [#next]; and a string the record's values would hold with an
/// unpaired surrogate, an escape of D800 to DFFF without its partner, which no UTF-8 holds, and
/// which would otherwise become `?` in the value and stay the escape in the image. Jackson refuses
/// one in a member's name itself.
final class JsonRecords implements Records {

    // Jackson's account of where an unclosed container started, whose source it redacts: noise
    // beside the place the reading failed, which the problem gives.
    private static final Pattern START_MARKER = Pattern.compile(" \\(start marker at \\[Source: [^\\]]*\\]\\)");

    /// The namespace Stroom's `JSONParser` writes JSON in, which a copy is written in (design 52 C5).
    private static final String NAMESPACE = "http://www.w3.org/2013/XSL/json";
    /// The attribute a member's element names it by.
    private static final String KEY = "key";
    /// An element's end, passed as it is: written, never changed.
    private static final Verbatim END_TAG = endTag();

    private final JsonFactory factory;
    private final Function<JsonFactory, JsonParser> source;
    private final LongFunction<String> shortfall;
    private final Routes routes;
    private final RecordFields[] fields;
    private final boolean[] images;
    /// By pick, whether a record is kept as it stood, to be copied (design 52 §10.2).
    private final boolean[] copies;
    /// Whether what is passed over is said, as [Records#PASSED], to be copied through.
    private final boolean passing;
    private final Image compact;
    /// The most characters a record kept as it stood may hold, past which it is unreadable.
    private final int limit;
    /// What a token passed over is, used again for each, since the level writes it at once.
    private final Verbatim passedEvents = new Verbatim();

    /// Made at the first [#next], where what Jackson throws making it is an answer, not a throw.
    private JsonParser parser;

    /// The containers entered on the routes, outermost first: the state of each, and within each
    /// array, how many elements have gone by.
    private final int[] states;
    private final int[] elements;
    private int entered;
    /// Passing, how deep the reading is in a container no route goes into, passed as it is read.
    private int skipped;
    /// The record being kept as it stood, while it is read; null where it is not kept.
    private Verbatim keep;

    private boolean done;
    private long start = NOWHERE;
    private long end = NOWHERE;
    private String problem;
    private TypedValue image;
    private Verbatim verbatim;

    /// A reading of a region, held or read forward: the parser is made from what is read, and
    /// every place it gives is a byte from the region's start, whichever it is.
    ///
    /// @param factory   what makes the parser and the image's writer
    /// @param source    what makes the parser on the region, given the factory: over an array's
    ///                  bytes, or a stream's read in order (design 50 step 3b), whose source failing
    ///                  to read throws unchecked, through the parser and out of [#next], the input's
    ///                  failure and not the content's
    /// @param shortfall why the region cannot be read past where its text ended, where Jackson has
    ///                  read to a place in it ([TextInput#problemAt]): its source short of its
    ///                  length, or bytes not text in its encoding; or null where it ended whole, or
    ///                  past the place. Asked at its end, and where Jackson cannot read it, which a
    ///                  region cut short in a value is
    /// @param routes    the routes from each top-level value to its records, by pick
    /// @param fields    by pick, the group of each field its templates name, and what is built of
    ///                  each (design 51 M15)
    /// @param images    by pick, whether each record's compact form is made, as its image
    /// @param copies    by pick, whether each record is kept as it stood, to be copied
    /// @param passing   whether what is passed over is said, to be copied through (design 52 §10.3)
    /// @param limit     the most bytes a record's compact form may be, past which it is unreadable
    JsonRecords(final JsonFactory factory,
                final Function<JsonFactory, JsonParser> source,
                final LongFunction<String> shortfall,
                final Routes routes,
                final RecordFields[] fields,
                final boolean[] images,
                final boolean[] copies,
                final boolean passing,
                final int limit) {
        this.factory = factory;
        this.source = source;
        this.shortfall = shortfall;
        this.routes = routes;
        this.fields = fields;
        this.images = images;
        this.copies = copies;
        this.passing = passing;
        this.limit = limit;
        boolean any = false;
        for (final boolean made : images) {
            any |= made;
        }
        this.compact = any ? new Image(limit) : null;
        this.states = new int[routes.depth()];
        this.elements = new int[routes.depth()];
    }

    @Override
    public int next(final TypedValue[] groups) {
        image = null;
        verbatim = null;
        keep = null;
        if (done) {
            return passing ? closed() : END;
        }
        try {
            if (parser == null && !opened()) {
                return UNREADABLE;
            }
            final int pick = seek();
            if (pick == Routes.NONE) {
                return ended();
            }
            if (pick == PASSED) {
                return PASSED;
            }
            read(groups, pick);
            problem = null;
            return pick;
        } catch (final Verbatim.TooLarge e) {
            // A record kept from a stream read forward, past what it may hold, as its image is
            problem = "the JSON cannot be read at byte " + start + " of its content: " + e.getMessage();
            end = start;
            finish();
            return UNREADABLE;
        } catch (final JacksonException e) {
            // Where Jackson had read to: the text's end, where the fault is what ended it; before
            // it, Jackson's own
            final long reached = parser == null ? 0 : parser.currentLocation().getByteOffset();
            unreadable(e);
            final String cut = shortfall.apply(reached);
            if (cut != null) {
                problem = cut;
            }
            return UNREADABLE;
        }
    }

    // Counted from the region's start, which is the stream's, as Jackson counts its bytes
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

    /// The record last read as it stood, where its pick copies, or what was passed over.
    ///
    /// @return the events, or null where none were kept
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

    // Make the parser, and refuse a region Jackson reads as other than UTF-8: its parser for those
    // counts characters, and has no byte offset to give.
    private boolean opened() {
        parser = source.apply(factory);
        if (parser.currentLocation().getByteOffset() < 0) {
            start = 0;
            end = 0;
            problem = "the JSON cannot be read: its first bytes are UTF-16 or UTF-32, and JSON is read as UTF-8";
            finish();
            return false;
        }
        return true;
    }

    // Move to the first token of the next node a route reaches: the route's pick, PASSED where
    // passing passed something over, or NONE at the end of the region.
    private int seek() {
        while (true) {
            if (skipped > 0) {
                final int passed = passedToken();
                if (passed != Routes.NONE) {
                    return passed;
                }
                continue;
            }
            if (entered == 0) {
                if (parser.nextToken() == null) {
                    return Routes.NONE;
                }
                final int pick = reached(Routes.START);
                if (pick != Routes.NONE) {
                    return pick;
                }
                continue;
            }
            final int level = entered - 1;
            final JsonToken token = parser.nextToken();
            if (token == JsonToken.END_OBJECT || token == JsonToken.END_ARRAY) {
                entered = level;
                if (passing) {
                    return passed(END_TAG);
                }
                continue;
            }
            final int state;
            if (token == JsonToken.PROPERTY_NAME) {
                state = routes.member(states[level], parser.currentName());
                parser.nextToken();
            } else {
                state = routes.element(states[level], elements[level]++);
            }
            if (state == Routes.NONE) {
                if (passing) {
                    return passOver();
                }
                parser.skipChildren();
                continue;
            }
            final int pick = reached(state);
            if (pick != Routes.NONE) {
                return pick;
            }
        }
    }

    // The parser is at a value the walk is in `state` at: a record where a route ends, else entered
    // when it is a container a route goes into, and passed over when not. The route's pick, or NONE.
    private int reached(final int state) {
        final int pick = routes.ends(state);
        if (pick != Routes.NONE) {
            return pick;
        }
        final JsonToken token = parser.currentToken();
        if (token == JsonToken.START_OBJECT && routes.goesIntoMembers(state)
            || token == JsonToken.START_ARRAY && routes.goesIntoElements(state)) {
            states[entered] = state;
            elements[entered] = 0;
            entered++;
            if (passing) {
                final Verbatim start = scratch();
                open(start, token);
                return passed(start);
            }
        } else if (passing) {
            return passOver();
        } else {
            parser.skipChildren();
        }
        return Routes.NONE;
    }

    // Passing, the value the parser is at, on no route: a scalar passed whole, and a container's
    // start, what it holds and its end then passed as they are read
    private int passOver() {
        final JsonToken token = parser.currentToken();
        final Verbatim events = scratch();
        open(events, token);
        if (token == JsonToken.START_OBJECT || token == JsonToken.START_ARRAY) {
            skipped = 1;
        } else {
            scalar(events, token);
            events.endElement();
        }
        return passed(events);
    }

    // Passing, inside a container on no route: the next token passed, or NONE for a member's name,
    // which its value's element says as its key
    private int passedToken() {
        final JsonToken token = parser.nextToken();
        if (token == JsonToken.END_OBJECT || token == JsonToken.END_ARRAY) {
            skipped--;
            return passed(END_TAG);
        }
        if (token == JsonToken.PROPERTY_NAME) {
            return Routes.NONE;
        }
        final Verbatim events = scratch();
        open(events, token);
        if (token == JsonToken.START_OBJECT || token == JsonToken.START_ARRAY) {
            skipped++;
        } else {
            scalar(events, token);
            events.endElement();
        }
        return passed(events);
    }

    // What was passed over, answered now
    private int passed(final Verbatim events) {
        verbatim = events;
        return PASSED;
    }

    // The events a token passed over is, emptied of the last
    private Verbatim scratch() {
        passedEvents.clear();
        return passedEvents;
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
        verbatim = END_TAG;
        return PASSED;
    }

    // The element of the value the parser is at, as Stroom's JSONParser starts it: its kind's name, in
    // JSON's namespace, and its key where it is a member
    private void open(final Verbatim events, final JsonToken token) {
        events.startElement(elementOf(token), NAMESPACE);
        final String key = parser.currentName();
        if (key != null) {
            events.attribute(KEY, key);
        }
    }

    // The text of the scalar the parser is at, as Stroom's JSONParser writes it: a string's, a
    // number's as it was written, true or false, and nothing for null
    private void scalar(final Verbatim events, final JsonToken token) {
        switch (token) {
            case VALUE_STRING -> events.text(utf8(parser.getString()));
            case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> events.text(parser.getString());
            case VALUE_TRUE -> events.text("true");
            case VALUE_FALSE -> events.text("false");
            default -> {
                // null holds no text
            }
        }
    }

    // The name of the element Stroom's JSONParser writes a value as
    private static String elementOf(final JsonToken token) {
        return switch (token) {
            case START_OBJECT -> "map";
            case START_ARRAY -> "array";
            case VALUE_STRING -> "string";
            case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> "number";
            case VALUE_TRUE, VALUE_FALSE -> "boolean";
            default -> "null";
        };
    }

    // Read the record the parser is at into the groups, as its pick reads it, and note where it lies.
    private void read(final TypedValue[] groups, final int pick) {
        Arrays.fill(groups, null);
        final JsonToken first = parser.currentToken();
        start = parser.currentTokenLocation().getByteOffset();
        final JsonGenerator out = images[pick] ? imageWriter() : null;
        keep = copies[pick] ? Verbatim.keyed(limit) : null;
        final RecordFields read = fields[pick];
        if (read.item()) {
            // An item, built whole (design 51 M16): JSON's null is absent, as anywhere
            groups[1] = value(out, Projection.WHOLE);
        } else if (read.record()) {
            // The record itself, built whole as group 0, and its fields its members (design 52 F3)
            groups[0] = value(out, Projection.WHOLE);
            read.fill(groups[0], groups);
        } else if (first == JsonToken.START_OBJECT && !read.isEmpty()) {
            if (out != null) {
                out.writeStartObject();
            }
            if (keep != null) {
                open(keep, first);
            }
            while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
                final String name = parser.currentName();
                if (out != null) {
                    out.writeName(name);
                }
                parser.nextToken();
                final int group = read.group(name);
                if (group != 0 && group < groups.length) {
                    groups[group] = value(out, read.built(group));
                } else {
                    value(out, null);
                }
            }
            if (out != null) {
                out.writeEndObject();
            }
            if (keep != null) {
                keep.endElement();
            }
        } else {
            value(out, null);
        }
        end = end(first);
        verbatim = keep;
        keep = null;
        if (out != null) {
            out.close();
            image = TypedValue.utf8(compact.toByteArray());
        }
    }

    private JsonGenerator imageWriter() {
        compact.reset();
        return factory.createGenerator(ObjectWriteContext.empty(), compact);
    }

    // The value the parser is at, built as its projection says, written to `out` where there is
    // one, kept as it stood where the record is, and skipped by Jackson where it is none of these
    // (design 51 M15).
    private TypedValue value(final JsonGenerator out, final Projection projection) {
        if (projection == null && out == null && keep == null) {
            parser.skipChildren();
            return null;
        }
        if (keep == null) {
            return built(out, projection);
        }
        final JsonToken token = parser.currentToken();
        open(keep, token);
        if (token != JsonToken.START_OBJECT && token != JsonToken.START_ARRAY) {
            scalar(keep, token);
        }
        final TypedValue made = built(out, projection);
        keep.endElement();
        return made;
    }

    // The value the parser is at, built as its projection says and written to `out` where there is
    // one; a container's members kept as they stood through [#value]
    private TypedValue built(final JsonGenerator out, final Projection projection) {
        final boolean build = projection != null;
        if (!build && out == null && keep == null) {
            parser.skipChildren();
            return null;
        }
        final JsonToken token = parser.currentToken();
        switch (token) {
            case START_OBJECT -> {
                return object(out, projection);
            }
            case START_ARRAY -> {
                return array(out, projection);
            }
            case VALUE_STRING -> {
                final String text = parser.getString();
                if (out != null) {
                    out.writeString(text);
                }
                return build ? TypedValue.of(utf8(text)) : null;
            }
            case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> {
                if (out != null) {
                    out.writeNumber(parser.getString());
                }
                return build ? number(token) : null;
            }
            case VALUE_TRUE, VALUE_FALSE -> {
                if (out != null) {
                    out.writeBoolean(token == JsonToken.VALUE_TRUE);
                }
                return build ? new TypedValue.Bool(token == JsonToken.VALUE_TRUE) : null;
            }
            default -> {
                // null, the one token left at a value: absence.
                if (out != null) {
                    out.writeNull();
                }
                return null;
            }
        }
    }

    // An object, of which the members its projection reads are built, the rest skipped or written
    private TypedValue object(final JsonGenerator out, final Projection projection) {
        final TypedValue.Map map = projection != null ? new TypedValue.Map() : null;
        if (out != null) {
            out.writeStartObject();
        }
        while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
            final String name = parser.currentName();
            if (out != null) {
                out.writeName(name);
            }
            parser.nextToken();
            final Projection read = map == null ? null : projection.member(name);
            final TypedValue member = value(out, read);
            if (read != null) {
                map.put(TypedValue.of(name), member);
            }
        }
        if (out != null) {
            out.writeEndObject();
        }
        return map;
    }

    // An array, each element built as its projection says, so that it keeps its length
    private TypedValue array(final JsonGenerator out, final Projection projection) {
        final TypedValue.List list = projection != null ? new TypedValue.List() : null;
        if (out != null) {
            out.writeStartArray();
        }
        while (parser.nextToken() != JsonToken.END_ARRAY) {
            final TypedValue element = value(out, projection);
            if (list != null) {
                list.append(element);
            }
        }
        if (out != null) {
            out.writeEndArray();
        }
        return list;
    }

    // Text the record's values hold as UTF-8, which an unpaired surrogate escape cannot be.
    private String utf8(final String text) {
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                i++;
            } else if (Character.isSurrogate(c)) {
                throw new StreamReadException(parser, "the string holds an unpaired surrogate, \\u"
                        + Integer.toHexString(c).toUpperCase(Locale.ROOT) + ", which no UTF-8 holds",
                        parser.currentTokenLocation());
            }
        }
        return text;
    }

    // A number as the kinds can hold it exactly, and its text where they cannot (P4).
    private TypedValue number(final JsonToken token) {
        if (token == JsonToken.VALUE_NUMBER_INT) {
            return parser.getNumberType() == JsonParser.NumberType.BIG_INTEGER
                    ? TypedValue.of(parser.getString())
                    : new TypedValue.Integer(parser.getLongValue());
        }
        final double value = parser.getDoubleValue();
        if (Double.isInfinite(value) || value == 0 && !zero(parser.getString())) {
            return TypedValue.of(parser.getString());
        }
        return new TypedValue.Double(value);
    }

    // Whether a number's text is a zero, which a double that read it as 0 holds; any other
    // digit before the exponent is a value too small for a double, read as 0 and so not held.
    private static boolean zero(final String text) {
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            if (c == 'e' || c == 'E') {
                return true;
            }
            if (c >= '1' && c <= '9') {
                return false;
            }
        }
        return true;
    }

    // Where the record ends, the parser being at its last token: just past a container's close,
    // and past a scalar's text, which for a string Jackson has read once it is asked for.
    private long end(final JsonToken first) {
        return switch (first) {
            case START_OBJECT, START_ARRAY -> parser.currentTokenLocation().getByteOffset() + 1;
            case VALUE_STRING -> {
                parser.getString();
                yield parser.currentLocation().getByteOffset();
            }
            case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> start + parser.getString().length();
            case VALUE_TRUE -> start + "true".length();
            case VALUE_FALSE -> start + "false".length();
            default -> start + "null".length();
        };
    }

    private void unreadable(final JacksonException e) {
        final TokenStreamLocation at = e.getLocation();
        final String why = START_MARKER.matcher(e.getOriginalMessage()).replaceAll("");
        if (at == null || at.getByteOffset() < 0) {
            start = parser == null ? 0 : Math.max(0, parser.currentLocation().getByteOffset());
            problem = "the JSON cannot be read: " + why;
        } else {
            start = at.getByteOffset();
            // Jackson's column counts bytes in a UTF-8 document, so it is called a byte here, and
            // from 0 as the content's byte is, where Jackson counts it from 1.
            problem = "the JSON cannot be read at byte " + at.getByteOffset() + " of its content (line "
                      + at.getLineNr() + ", byte " + (at.getColumnNr() - 1) + " of the line): " + why;
        }
        end = start;
        finish();
    }

    // The region's end: the end of the records, or unreadable once where its source ended short of
    // the length it knows, as a region held whole is, and then the end
    private int ended() {
        final String cut = shortfall.apply(Long.MAX_VALUE);
        if (cut == null) {
            finish();
            return END;
        }
        start = Math.max(0, parser.currentLocation().getByteOffset());
        end = start;
        problem = cut;
        finish();
        return UNREADABLE;
    }

    private void finish() {
        done = true;
        if (parser != null) {
            parser.close();
        }
    }

    /// A record's image as it is written, refused past a limit, [WholeStream#LIMIT] but in tests: a
    /// record read forward is bounded by nothing else, and one past it is unreadable, where it would
    /// otherwise take the heap. The refusal is an I/O failure of the writer, which Jackson makes its
    /// own exception.
    private static final class Image extends OutputStream {

        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final int limit;

        Image(final int limit) {
            this.limit = limit;
        }

        @Override
        public void write(final int b) throws IOException {
            room(1);
            bytes.write(b);
        }

        @Override
        public void write(final byte[] buffer, final int offset, final int length) throws IOException {
            room(length);
            bytes.write(buffer, offset, length);
        }

        byte[] toByteArray() {
            return bytes.toByteArray();
        }

        void reset() {
            bytes.reset();
        }

        private void room(final int length) throws IOException {
            if (length > limit - bytes.size()) {
                throw new IOException("the record's compact form is more than " + limit
                                      + " bytes, the most a record's image holds");
            }
        }
    }
}
