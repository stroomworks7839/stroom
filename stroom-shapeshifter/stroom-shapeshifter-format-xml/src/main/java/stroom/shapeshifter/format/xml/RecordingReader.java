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

import stroom.shapeshifter.format.api.Verbatim;

import org.codehaus.stax2.XMLStreamReader2;
import org.codehaus.stax2.util.StreamReader2Delegate;

import java.util.LinkedHashMap;
import java.util.Map;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;

/// The parser, keeping the events of a record as they are read, where a pick copies it (design 52
/// §10.2). [XmlRecords] reads through it as it reads through the parser, and between [#begin] and
/// the record's end every event it pulls, passed over or built, is kept as well: one read, and
/// whatever the record's fields ask of it.
///
/// Only a reading with a pick that copies is wrapped, so a reading without one pays nothing.
final class RecordingReader extends StreamReader2Delegate {

    /// The namespace bindings of an element, or a scope, that has none: shared, as most do.
    private static final String[] NO_BINDINGS = new String[0];

    private final long limit;
    /// By level entered on the routes, the bindings the element there declares, as `prefix, uri`
    /// pairs, which a record kept within it is kept with.
    private final String[][] declared;
    private Verbatim kept;
    private int depth;

    /// The parser, wrapped.
    ///
    /// @param parser the parser
    /// @param limit  the most characters a record kept may hold ([Verbatim#Verbatim(long)]), past
    ///               which keeping it throws [Verbatim.TooLarge]
    /// @param levels how many levels the routes may enter
    RecordingReader(final XMLStreamReader2 parser, final long limit, final int levels) {
        super(parser);
        this.limit = limit;
        this.declared = new String[levels][];
    }

    /// The element the parser is at is entered on the routes at a level: the bindings it declares
    /// are in scope for a record kept within it.
    ///
    /// @param level the level, counted from 0 at the outermost
    void declared(final int level) {
        final int count = getNamespaceCount();
        if (count == 0) {
            declared[level] = NO_BINDINGS;
            return;
        }
        final String[] pairs = new String[count * 2];
        for (int i = 0; i < count; i++) {
            pairs[i * 2] = nullToEmpty(getNamespacePrefix(i));
            pairs[i * 2 + 1] = nullToEmpty(getNamespaceURI(i));
        }
        declared[level] = pairs;
    }

    /// Keep the element the parser is at, from its start to its end, with the bindings in scope
    /// from the elements entered around it besides its own; those it declares again are its own.
    ///
    /// @param entered how many levels are entered around it, whose bindings [#declared] kept
    void begin(final int entered) {
        final String[] inherited = inherited(entered);
        kept = new Verbatim(limit);
        depth = 0;
        start();
        for (int i = 0; i < inherited.length; i += 2) {
            if (!declaresItself(inherited[i])) {
                kept.namespace(inherited[i], inherited[i + 1]);
            }
        }
        attributes();
    }

    /// The events kept since [#begin], the record's end among them.
    ///
    /// @return the record as it stood
    Verbatim take() {
        final Verbatim taken = kept;
        kept = null;
        return taken;
    }

    @Override
    public int next() throws XMLStreamException {
        final int event = super.next();
        if (kept != null && depth > 0) {
            keep(event);
        }
        return event;
    }

    /// Passed over through [#next], so that what a record's fields do not read is kept: the parser's
    /// own skip reads past this wrapper. Left at the element's end, as the parser's is.
    @Override
    public void skipElement() throws XMLStreamException {
        if (kept == null) {
            super.skipElement();
            return;
        }
        int open = 1;
        while (open > 0) {
            final int event = next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                open++;
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                open--;
            }
        }
    }

    private void keep(final int event) {
        switch (event) {
            case XMLStreamConstants.START_ELEMENT -> {
                start();
                attributes();
            }
            case XMLStreamConstants.END_ELEMENT -> {
                kept.endElement();
                depth--;
            }
            case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE, XMLStreamConstants.CDATA -> {
                kept.text(getText());
            }
            case XMLStreamConstants.COMMENT -> kept.comment(getText());
            case XMLStreamConstants.PROCESSING_INSTRUCTION -> {
                kept.processingInstruction(getPITarget(), nullToEmpty(getPIData()));
            }
            default -> {
                // Nothing else lies inside an element: entities are replaced, and a DTD is refused
            }
        }
    }

    // The element the parser is at starts, with the bindings it declares
    private void start() {
        depth++;
        kept.startElement(qualified(getPrefix(), getLocalName()), nullToEmpty(getNamespaceURI()));
        for (int i = 0; i < getNamespaceCount(); i++) {
            kept.namespace(nullToEmpty(getNamespacePrefix(i)), nullToEmpty(getNamespaceURI(i)));
        }
    }

    private void attributes() {
        for (int i = 0; i < getAttributeCount(); i++) {
            kept.attribute(qualified(getAttributePrefix(i), getAttributeLocalName(i)), getAttributeValue(i));
        }
    }

    // The bindings in scope from the levels entered, the innermost of a prefix's winning, as prefix,
    // uri pairs
    private String[] inherited(final int entered) {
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

    private boolean declaresItself(final String prefix) {
        for (int i = 0; i < getNamespaceCount(); i++) {
            if (prefix.equals(nullToEmpty(getNamespacePrefix(i)))) {
                return true;
            }
        }
        return false;
    }

    /// A name as it is written, its prefix before it where it has one.
    ///
    /// @param prefix its prefix, null or empty for none
    /// @param local  its local name
    /// @return the name written
    static String qualified(final String prefix, final String local) {
        return prefix == null || prefix.isEmpty() ? local : prefix + ":" + local;
    }

    private static String nullToEmpty(final String text) {
        return text == null ? "" : text;
    }
}
