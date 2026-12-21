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

package stroom.shapeshifter.format.api;

import stroom.shapeshifter.engine.output.OutputSink;

import java.util.Arrays;

/// A record as it stood, kept as the events it was read as, to be written again as structure
/// (design 52 §10.2). What a built record loses (X2) is here: the order of children of different
/// names, text between children, comments, processing instructions and namespaces.
///
/// A reader appends the events as it reads them, and [#writeTo] writes them through any sink, the
/// byte sink and the event sink alike. An element's namespaces follow its start, its attributes
/// them, as a sink takes them. The first element's namespaces are every binding in scope where the
/// record stood, as XSLT's `copy-of` copies them; a sink writes only those its output does not
/// already have in scope.
///
/// **Keyed** events ([#keyed]) are JSON's, as Stroom's `JSONParser` writes it (design 52 §10.2): a
/// member is an element whose `key` attribute is its name, so a label names the children of that
/// key, not of that element name.
///
/// **Bounded** where a reader says ([#Verbatim(long)]): events past the most characters they may
/// hold are refused with [TooLarge], so that a record kept from a stream read forward is
/// unreadable where it would otherwise take the heap, as its image is.
///
/// Held as three parallel arrays, an event's kind and its two strings, rather than an object an
/// event: a record copied whole is every event of it.
public final class Verbatim {

    private static final byte START = 0;
    private static final byte NAMESPACE = 1;
    private static final byte ATTRIBUTE = 2;
    private static final byte TEXT = 3;
    private static final byte COMMENT = 4;
    private static final byte INSTRUCTION = 5;
    private static final byte END = 6;
    /// The attribute a keyed child is named by.
    private static final String KEY = "key";

    private final boolean keyed;
    private final long limit;
    /// What the events hold, as [#add] counts it against the limit.
    private long weight;

    private byte[] kinds = new byte[16];
    private String[] firsts = new String[16];
    private String[] seconds = new String[16];
    private int count;

    /// Events whose children are named by their element names, as XML's are, unbounded.
    public Verbatim() {
        this(false, Long.MAX_VALUE);
    }

    /// Events whose children are named by their element names, as XML's are, bounded.
    ///
    /// @param limit the most characters the events may hold, each event counting one besides its
    ///              text, past which [TooLarge] is thrown
    public Verbatim(final long limit) {
        this(false, limit);
    }

    private Verbatim(final boolean keyed, final long limit) {
        this.keyed = keyed;
        this.limit = limit;
    }

    /// Events whose children are named by their `key` attribute, as JSON's members are in the form
    /// Stroom's `JSONParser` writes, bounded.
    ///
    /// @param limit the most characters the events may hold, as [#Verbatim(long)] counts them
    /// @return events, none yet
    public static Verbatim keyed(final long limit) {
        return new Verbatim(true, limit);
    }

    /// An element's end alone, as a reading passes it once the start it closes was passed.
    ///
    /// @return the events, unbounded
    public static Verbatim endTag() {
        final Verbatim end = new Verbatim();
        end.endElement();
        return end;
    }

    /// Every event let go of, so that the events are used again for others.
    public void clear() {
        Arrays.fill(firsts, 0, count, null);
        Arrays.fill(seconds, 0, count, null);
        count = 0;
        weight = 0;
    }

    /// An element starts.
    ///
    /// @param qName its name, its prefix included where it has one
    /// @param uri   the namespace it is in, empty for none
    public void startElement(final String qName, final String uri) {
        add(START, qName, uri);
    }

    /// A prefix is bound, on the element just started, or on the element a copied attribute lands on.
    ///
    /// @param prefix the prefix, empty for the default namespace
    /// @param uri    what it is bound to, empty to undeclare the default
    public void namespace(final String prefix, final String uri) {
        add(NAMESPACE, prefix, uri);
    }

    /// An attribute, of the element just started, or alone, a copied attribute.
    ///
    /// @param qName its name, its prefix included where it has one
    /// @param value its value
    public void attribute(final String qName, final String value) {
        add(ATTRIBUTE, qName, value);
    }

    /// Text.
    ///
    /// @param text the characters, CDATA among them
    public void text(final String text) {
        add(TEXT, text, null);
    }

    /// A comment.
    ///
    /// @param text its text, without its delimiters
    public void comment(final String text) {
        add(COMMENT, text, null);
    }

    /// A processing instruction.
    ///
    /// @param target its target
    /// @param data   its data, empty where it has none
    public void processingInstruction(final String target, final String data) {
        add(INSTRUCTION, target, data);
    }

    /// The innermost element started ends.
    public void endElement() {
        add(END, null, null);
    }

    /// Every event of another, after these.
    ///
    /// @param other what is appended; it is not changed
    public void append(final Verbatim other) {
        for (int i = 0; i < other.count; i++) {
            add(other.kinds[i], other.firsts[i], other.seconds[i]);
        }
    }

    /// Write the record as it stood.
    ///
    /// @param sink where it is written: at document level, or inside an open element, where an
    ///             attribute alone is written on that element
    public void writeTo(final OutputSink sink) {
        for (int i = 0; i < count; i++) {
            switch (kinds[i]) {
                case START -> sink.startElement(firsts[i], seconds[i]);
                case NAMESPACE -> sink.namespace(firsts[i], seconds[i]);
                case ATTRIBUTE -> attribute(sink, i);
                case TEXT -> sink.write(firsts[i]);
                case COMMENT -> sink.comment(firsts[i]);
                case INSTRUCTION -> sink.processingInstruction(firsts[i], seconds[i]);
                case END -> sink.endElement();
                default -> throw new IllegalStateException("No such event: " + kinds[i]);
            }
        }
    }

    /// Write the record's children of one name, in document order, as `copy-of select="name"`
    /// does: elements by their local name, as a record's fields are named (X2), its attributes by
    /// `@` and the name, and its text by `#text`. Each copied element and attribute is written with
    /// the bindings it had in scope where it stood, as the record is.
    ///
    /// @param sink  where they are written: inside an open element, where attributes land on it
    /// @param label the children's name; nothing is written where the record has none of it, or
    ///              is not an element
    public void writeChildrenTo(final OutputSink sink, final String label) {
        if (count == 0 || kinds[0] != START) {
            return;
        }
        // The record's own bindings, every one in scope where it stood, follow its start
        int i = 1;
        while (i < count && kinds[i] == NAMESPACE) {
            i++;
        }
        final int bindings = i;
        if (keyed) {
            writeKeyed(sink, label, bindings);
            return;
        }
        if (ElementMembers.isAttribute(label)) {
            final String local = label.substring(1);
            for (; i < count && kinds[i] == ATTRIBUTE; i++) {
                if (localOf(firsts[i]).equals(local)) {
                    // An unprefixed attribute is in no namespace; `xml` is bound by the
                    // specification, and no binding of it is kept
                    final String prefix = prefixOf(firsts[i]);
                    final String uri = prefix.isEmpty() ? null : boundIn(prefix, 1, bindings);
                    if (uri != null) {
                        sink.namespace(prefix, uri);
                    }
                    attribute(sink, i);
                }
            }
            return;
        }
        while (i < count && kinds[i] == ATTRIBUTE) {
            i++;
        }
        final boolean text = ElementMembers.TEXT.equals(label);
        int depth = 1;
        while (i < count && depth > 0) {
            switch (kinds[i]) {
                case START -> {
                    if (depth == 1 && !text && localOf(firsts[i]).equals(label)) {
                        i = writeElement(sink, i, bindings);
                        continue;
                    }
                    depth++;
                }
                case END -> depth--;
                case TEXT -> {
                    if (depth == 1 && text) {
                        sink.write(firsts[i]);
                    }
                }
                default -> {
                    // A namespace, attribute, comment or instruction of no child copied
                }
            }
            i++;
        }
    }

    // The record's children whose key is the label, its bindings ending at an index: a JSON record's
    // members of that name
    private void writeKeyed(final OutputSink sink, final String label, final int bindings) {
        int i = bindings;
        while (i < count && kinds[i] == ATTRIBUTE) {
            i++;
        }
        int depth = 1;
        while (i < count && depth > 0) {
            if (kinds[i] == START && depth == 1 && label.equals(keyOf(i))) {
                i = writeElement(sink, i, bindings);
                continue;
            }
            if (kinds[i] == START) {
                depth++;
            } else if (kinds[i] == END) {
                depth--;
            }
            i++;
        }
    }

    // The key of the element starting at an index, or null where it has none
    private String keyOf(final int start) {
        int i = start + 1;
        while (i < count && kinds[i] == NAMESPACE) {
            i++;
        }
        for (; i < count && kinds[i] == ATTRIBUTE; i++) {
            if (KEY.equals(firsts[i])) {
                return seconds[i];
            }
        }
        return null;
    }

    // One child element through its end, with the record's bindings it does not declare itself
    // after its own; the index after its end
    private int writeElement(final OutputSink sink, final int start, final int bindings) {
        sink.startElement(firsts[start], seconds[start]);
        int i = start + 1;
        final int own = i;
        for (; i < count && kinds[i] == NAMESPACE; i++) {
            sink.namespace(firsts[i], seconds[i]);
        }
        for (int b = 1; b < bindings; b++) {
            if (boundIn(firsts[b], own, i) == null) {
                sink.namespace(firsts[b], seconds[b]);
            }
        }
        int depth = 1;
        for (; i < count && depth > 0; i++) {
            switch (kinds[i]) {
                case START -> {
                    depth++;
                    sink.startElement(firsts[i], seconds[i]);
                }
                case NAMESPACE -> sink.namespace(firsts[i], seconds[i]);
                case ATTRIBUTE -> attribute(sink, i);
                case TEXT -> sink.write(firsts[i]);
                case COMMENT -> sink.comment(firsts[i]);
                case INSTRUCTION -> sink.processingInstruction(firsts[i], seconds[i]);
                case END -> {
                    depth--;
                    sink.endElement();
                }
                default -> throw new IllegalStateException("No such event: " + kinds[i]);
            }
        }
        return i;
    }

    private void attribute(final OutputSink sink, final int i) {
        sink.startAttribute(firsts[i]);
        sink.write(seconds[i]);
        sink.endAttribute();
    }

    // What a prefix is bound to among the namespace events from one index to another, or null
    private String boundIn(final String prefix, final int from, final int to) {
        for (int i = from; i < to; i++) {
            if (firsts[i].equals(prefix)) {
                return seconds[i];
            }
        }
        return null;
    }

    private static String prefixOf(final String qName) {
        final int colon = qName.indexOf(':');
        return colon < 0 ? "" : qName.substring(0, colon);
    }

    private static String localOf(final String qName) {
        return qName.substring(qName.indexOf(':') + 1);
    }

    /// How many events are kept.
    ///
    /// @return the count
    public int size() {
        return count;
    }

    private void add(final byte kind, final String first, final String second) {
        weight += 1 + (first == null ? 0 : first.length()) + (second == null ? 0 : second.length());
        if (weight > limit) {
            throw new TooLarge(limit);
        }
        if (count == kinds.length) {
            kinds = Arrays.copyOf(kinds, count * 2);
            firsts = Arrays.copyOf(firsts, count * 2);
            seconds = Arrays.copyOf(seconds, count * 2);
        }
        kinds[count] = kind;
        firsts[count] = first;
        seconds[count] = second;
        count++;
    }

    /// Events past the most characters they may hold ([Verbatim#Verbatim(long)]): a reader says the record
    /// is unreadable where it lies.
    public static final class TooLarge extends RuntimeException {

        /// The refusal of events past a limit.
        ///
        /// @param limit the most characters they may hold
        public TooLarge(final long limit) {
            super("the record as it stood is more than " + limit + " characters, the most a record kept to copy holds");
        }
    }
}
