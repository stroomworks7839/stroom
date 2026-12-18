/*
 * Copyright 2016-2026 Crown Copyright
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

package stroom.shapeshifter.engine.output;

import stroom.shapeshifter.engine.OutputSink;

import org.xml.sax.ContentHandler;
import org.xml.sax.ext.LexicalHandler;
import org.xml.sax.helpers.AttributesImpl;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/// An [OutputSink] that forwards structure as SAX events.
///
/// The same bookkeeping as [XmlByteSink], spent differently: a declaration becomes
/// `startPrefixMapping`, attribute bytes accumulate into an `Attributes` object, the
/// deferred start fires as `startElement` at the first content or child, content is
/// `characters()`, and the document begins with the root element and ends with it. Bytes at
/// document level have nowhere to go: whitespace and an XML declaration are dropped, anything else
/// is a [StructureException]. A configuration that writes its markup as text is a text
/// configuration, whose characters the character sink delivers as they are (design 24), not here.
///
/// Unlike the byte sink this one must know every URI, so a prefix that is not bound in scope
/// is refused when the element or attribute using it is emitted. [#position()] counts
/// events, which is the currency attribution speaks in for this target (design 20 S5).
public final class SaxEventSink implements OutputSink {

    private static final String XML_NS = "http://www.w3.org/XML/1998/namespace";

    private final ContentHandler handler;
    /// The element being written, or null at document level: an element knows its own parent.
    private Element innermost;
    private final SaxEvents events = new SaxEvents();
    /// The open attribute, as three fields rather than an object: its name (null when none is
    /// open), its omission rule, and its bytes in one buffer the sink keeps — an attribute per
    /// element per record was an object, a stream and a growing array each, a tenth of the
    /// XML parse row's time in `ensureCapacity` alone (design 41).
    private String attributeQName;
    private boolean attributeOmitIfEmpty;
    private byte[] attributeBytes = new byte[64];
    private int attributeLength;
    /// The one attribute list handed to every `startElement`: SAX lets a handler read it during the call only.
    private final AttributesImpl attributes = new AttributesImpl();
    /// Elements finished with, for reuse: an element per event was an eighth of the row's allocation.
    private Element spare;
    private final Utf8.Carry carry = new Utf8.Carry();
    private boolean documentStarted;
    private boolean documentEnded;
    /// The comments and processing instructions before the root, which starts the document.
    private final List<SaxEvents.Call> beforeRoot = new ArrayList<>();

    /// A sink delivering the document's events to a handler.
    public SaxEventSink(final ContentHandler handler) {
        this.handler = handler;
    }

    // -----------------------------------------------------------------------------------
    // Structure
    // -----------------------------------------------------------------------------------

    @Override
    public void startElement(final String qName, final String namespace, final boolean omitIfEmpty) {
        checkNoAttributeOpen("startElement", qName);
        flushCarry();
        final Element parent = innermost;
        if (parent == null && documentEnded) {
            throw new StructureException("element " + qName + " after the document element has closed");
        }
        // As in the byte sink: the parent starts when this child first emits, not now, so an
        // omitted child leaves it untouched — and the document starts with its root's first event.
        final Element element = spare == null ? new Element() : spare;
        spare = element.parent;
        element.open(qName, parent, omitIfEmpty);
        innermost = element;
        element.namespace = namespace;
        if (namespace != null) {
            final String prefix = QNames.prefixOf(qName);
            if (!namespace.equals(inScope(element, prefix))) {
                declare(element, prefix, namespace);
            }
        }
    }

    /// A binding the scope already holds is not declared again, as Saxon's serialiser does not: a
    /// copy declares every binding in scope where it stood (design 52 §10.2).
    @Override
    public void namespace(final String prefix, final String uri) {
        final Element element = current("namespace", prefix);
        if (element.started) {
            throw new StructureException(
                    "namespace '" + prefix + "' arrived after the content of <" + element.qName + "> had begun");
        }
        final String bound = inScope(element, prefix);
        if (!uri.equals(bound)) {
            checkNotRebinding(element, prefix, uri, bound);
            declare(element, prefix, uri);
        }
    }

    // As in the byte sink: a prefix something here already names is not bound again (XTDE0430).
    private static void checkNotRebinding(final Element element, final String prefix,
                                          final String uri, final String bound) {
        if (bound == null) {
            return;
        }
        boolean named = "xml".equals(prefix)
                        || element.namespace != null && prefix.equals(QNames.prefixOf(element.qName));
        for (int i = 0; i < element.declarationCount && !named; i += 2) {
            named = element.declarations[i].equals(prefix);
        }
        for (int i = 0; i < element.attributeCount && !named && !prefix.isEmpty(); i += 2) {
            named = prefix.equals(QNames.prefixOf(element.attributes[i]));
        }
        if (named) {
            throw new StructureException("namespace '" + prefix + "' = '" + uri + "' would rebind a prefix <"
                                         + element.qName + "> already uses for '" + bound + "'");
        }
    }

    private static void declare(final Element element, final String prefix, final String uri) {
        element.declarations = append(element.declarations, element.declarationCount, prefix, uri);
        element.declarationCount += 2;
    }

    @Override
    public void startAttribute(final String qName, final boolean omitIfEmpty) {
        final Element element = current("attribute", qName);
        checkNoAttributeOpen("startAttribute", qName);
        if (element.started) {
            throw new StructureException(
                    "attribute '" + qName + "' arrived after the content of <" + element.qName + "> had begun");
        }
        attributeQName = qName;
        attributeOmitIfEmpty = omitIfEmpty;
        attributeLength = 0;
    }

    @Override
    public void endAttribute() {
        if (attributeQName == null) {
            throw new StructureException("endAttribute with no attribute open");
        }
        if (!(attributeOmitIfEmpty && attributeLength == 0)) {
            final String value = new String(attributeBytes, 0, attributeLength, StandardCharsets.UTF_8);
            final Element holder = innermost;
            holder.attributes = append(holder.attributes, holder.attributeCount, attributeQName, value);
            holder.attributeCount += 2;
        }
        attributeQName = null;
    }

    @Override
    public void endElement() {
        final Element element = current("endElement");
        checkNoAttributeOpen("endElement", element.qName);
        flushCarry();
        if (!element.started && element.omitIfEmpty
            && element.declarationCount == 0 && element.attributeCount == 0) {
            innermost = element.parent;
            recycle(element);
            return;
        }
        ensureStarted(element);
        events.make(() -> handler.endElement(element.uri, element.localName, element.qName));
        for (int i = element.declarationCount - 2; i >= 0; i -= 2) {
            final String prefix = element.declarations[i];
            events.make(() -> handler.endPrefixMapping(prefix));
        }
        innermost = element.parent;
        recycle(element);
        if (innermost == null) {
            events.make(handler::endDocument);
            documentEnded = true;
        }
    }

    /// An element that has ended goes on the spare list, its parent link reused as the list's.
    private void recycle(final Element element) {
        element.close();
        element.parent = spare;
        spare = element;
    }

    // -----------------------------------------------------------------------------------
    // OutputSink
    // -----------------------------------------------------------------------------------

    @Override
    public void write(final byte[] data, final int offset, final int length) {
        if (attributeQName != null) {
            if (attributeLength + length > attributeBytes.length) {
                attributeBytes = Arrays.copyOf(attributeBytes,
                        Math.max(attributeBytes.length * 2, attributeLength + length));
            }
            System.arraycopy(data, offset, attributeBytes, attributeLength, length);
            attributeLength += length;
            return;
        }
        content(carry.take(data, offset, length));
    }

    @Override
    public long position() {
        return events.count();
    }

    @Override
    public Unit unit() {
        return Unit.EVENTS;
    }

    private void content(final String text) {
        if (text.isEmpty()) {
            return;
        }
        final Element element = innermost;
        if (element == null) {
            final String flat = text.strip();
            // Whitespace between top-level things is nobody's; an XML declaration is the byte
            // sink's concern and has no event — a configuration that writes one for the file
            // target is not wrong to be running here.
            if (flat.isEmpty() || (flat.startsWith("<?xml") && flat.endsWith("?>"))) {
                return;
            }
            throw new StructureException(
                    "text outside any element cannot be forwarded as events: '" + excerpt(text) + "'");
        }
        // Whitespace inside an element is the author's, delivered as written — unlike the byte
        // sink, which is a serialiser and applies Saxon's rule that an element-only element's
        // whitespace is the indenter's. On the event path there is no indenter; whatever
        // serialises the events at the end of the pipeline applies its own rule, as it does to
        // a stylesheet's text nodes (E38, ruled 2026-09-04).
        ensureStarted(element);
        final char[] chars = text.toCharArray();
        events.make(() -> handler.characters(chars, 0, chars.length));
    }

    /// A comment goes to the handler where it takes lexical events, and is dropped where it does
    /// not, as an XSLT copy into a SAX pipeline drops it (design 52 §10.4).
    @Override
    public void comment(final String text) {
        if (handler instanceof final LexicalHandler lexical) {
            final char[] chars = text.toCharArray();
            node("comment", () -> lexical.comment(chars, 0, chars.length));
        } else {
            checkNoAttributeOpen("comment", text);
        }
    }

    @Override
    public void processingInstruction(final String target, final String data) {
        node("processingInstruction", () -> handler.processingInstruction(target, data));
    }

    /// A comment or processing instruction where the output is: content of the open element, or
    /// at document level before the root, where it is held until the root starts the document.
    /// A document is its root: with none, nothing held is a document, and nothing is started that
    /// would never end. After the root has closed the document has ended and there is no event
    /// for it to be, so it is dropped.
    private void node(final String call, final SaxEvents.Call event) {
        checkNoAttributeOpen(call, "");
        flushCarry();
        final Element element = innermost;
        if (element != null) {
            ensureStarted(element);
            events.make(event);
        } else if (!documentEnded) {
            beforeRoot.add(event);
        }
    }

    /// End what a run left open (design 53 W3): each element still open whose start the handler
    /// was given, innermost first, and the document, started first where nothing was written. A run
    /// stopped by a FATAL leaves them open, and what follows the parser must not be handed half a
    /// document, nor none; a run that ended its document leaves nothing to do. An open attribute and
    /// an element whose start never went out, its name refused say, are dropped: the handler is
    /// given no end without its start, and so are the bytes of a character the run stopped part
    /// way through, which would otherwise be a replacement character at the end of what it wrote.
    /// A handler that has refused an event is not asked again, and its refusal was the run's FATAL
    /// already.
    public void end() {
        if (events.refused()) {
            return;
        }
        carry.flush();
        attributeQName = null;
        while (innermost != null) {
            final Element element = innermost;
            if (element.delivered) {
                events.make(() -> handler.endElement(element.uri, element.localName, element.qName));
                for (int i = element.declarationCount - 2; i >= 0; i -= 2) {
                    final String prefix = element.declarations[i];
                    events.make(() -> handler.endPrefixMapping(prefix));
                }
            }
            innermost = element.parent;
            recycle(element);
        }
        if (!documentStarted) {
            events.make(handler::startDocument);
            documentStarted = true;
            for (final SaxEvents.Call held : beforeRoot) {
                events.make(held);
            }
            beforeRoot.clear();
        }
        if (!documentEnded) {
            events.make(handler::endDocument);
            documentEnded = true;
        }
    }

    private void flushCarry() {
        final String rest = carry.flush();
        if (rest != null) {
            content(rest);
        }
    }

    // -----------------------------------------------------------------------------------
    // The deferred start
    // -----------------------------------------------------------------------------------

    private void ensureStarted(final Element element) {
        if (element.started) {
            return;
        }
        element.started = true;
        if (element.parent != null) {
            ensureStarted(element.parent);
        } else if (!documentStarted) {
            events.make(handler::startDocument);
            documentStarted = true;
            for (final SaxEvents.Call held : beforeRoot) {
                events.make(held);
            }
            beforeRoot.clear();
        }
        // Every name is resolved before anything of the element is made, so a name that will not
        // resolve sends the handler nothing of it (design 53 step 1c's review). Each is split
        // once, here, rather than twice — prefixOf and localOf each scanned for the colon, for the
        // element and again for every attribute.
        final int elementColon = element.qName.indexOf(':');
        element.uri = resolve(element, QNames.prefixOf(element.qName, elementColon),
                "element", element.qName);
        element.localName = QNames.localOf(element.qName, elementColon);
        attributes.clear();
        for (int i = 0; i < element.attributeCount; i += 2) {
            final String qName = element.attributes[i];
            final int colon = qName.indexOf(':');
            final String prefix = QNames.prefixOf(qName, colon);
            // An unprefixed attribute is in no namespace, whatever the default namespace is.
            final String uri = prefix.isEmpty()
                    ? ""
                    : resolve(element, prefix, "attribute", qName);
            attributes.addAttribute(uri, QNames.localOf(qName, colon), qName, "CDATA",
                    element.attributes[i + 1]);
        }
        for (int i = 0; i < element.declarationCount; i += 2) {
            final String prefix = element.declarations[i];
            final String uri = element.declarations[i + 1];
            events.make(() -> handler.startPrefixMapping(prefix, uri));
        }
        events.make(() ->
                handler.startElement(element.uri, element.localName, element.qName, attributes));
        element.delivered = true;
    }

    // The subject travels in two pieces for the same reason the guards' does: this runs per
    // element and per prefixed attribute, and the refusal it describes is the rare case.
    private static String resolve(final Element element,
                                  final String prefix,
                                  final String kind,
                                  final String name) {
        final String uri = inScope(element, prefix);
        if (uri == null) {
            throw new StructureException(
                    kind + " " + name + " uses prefix '" + prefix + "', which is not bound in scope");
        }
        return uri;
    }

    /// A prefix's binding here, or null — walked up the open elements rather than held as a map.
    ///
    /// The two the document always has are answered without walking: the empty prefix is bound
    /// to no namespace, and `xml` is bound by the specification.
    private static String inScope(final Element from, final String prefix) {
        for (Element e = from; e != null; e = e.parent) {
            for (int i = 0; i < e.declarationCount; i += 2) {
                if (e.declarations[i].equals(prefix)) {
                    return e.declarations[i + 1];
                }
            }
        }
        if (prefix.isEmpty()) {
            return "";
        }
        return "xml".equals(prefix) ? XML_NS : null;
    }

    /// Add a name and value to a flat pair array, growing it — null until the first pair.
    private static String[] append(final String[] pairs, final int count,
                                   final String name, final String value) {
        String[] grown = pairs;
        if (grown == null) {
            grown = new String[4];
        } else if (count == grown.length) {
            grown = Arrays.copyOf(grown, count * 2);
        }
        grown[count] = name;
        grown[count + 1] = value;
        return grown;
    }

    // -----------------------------------------------------------------------------------
    // Plumbing
    // -----------------------------------------------------------------------------------

    private Element current(final String call, final String subject) {
        final Element element = innermost;
        if (element == null) {
            throw new StructureException(call + " " + subject + " with no element open");
        }
        return element;
    }

    /// The same, for the one call that names no subject.
    private Element current(final String call) {
        final Element element = innermost;
        if (element == null) {
            throw new StructureException(call + " with no element open");
        }
        return element;
    }

    // As in XmlByteSink: the call and its subject travel separately, so the description of a
    // refusal that almost never fires is not concatenated on every structural write.
    private void checkNoAttributeOpen(final String call, final String subject) {
        if (attributeQName != null) {
            throw new StructureException(
                    call + " " + subject + " while attribute '" + attributeQName + "' is open");
        }
    }

    private static String excerpt(final String text) {
        final String flat = text.strip();
        return flat.length() <= 40 ? flat : flat.substring(0, 40) + "…";
    }

    private static final class Element {

        private String qName;
        private Element parent;
        private boolean omitIfEmpty;
        /// Declarations and attributes as flat `prefix, uri, …` and `qName, value, …`
        /// pairs, null until there is one, and no scope map — a prefix is looked up by walking the
        /// open elements. The byte sink says why, at length; this is the same change.
        private String[] declarations;
        private int declarationCount;
        private String[] attributes;
        private int attributeCount;
        /// The namespace the element was given, or null where it is written as told.
        private String namespace;
        private boolean started;
        /// Whether the handler was given its start: [#started] is set before the start is made,
        /// which a refused name never is.
        private boolean delivered;
        private String uri;
        private String localName;

        /// Take a spare (or a new) element into use: the arrays stay, the counts start at zero.
        void open(final String name, final Element outer, final boolean omit) {
            qName = name;
            parent = outer;
            omitIfEmpty = omit;
            declarationCount = 0;
            attributeCount = 0;
            namespace = null;
            started = false;
            delivered = false;
            uri = null;
            localName = null;
        }

        /// Drop what an ended element held, so a spare retains nothing but its arrays.
        void close() {
            qName = null;
            if (attributes != null) {
                Arrays.fill(attributes, 0, attributeCount, null);
            }
            if (declarations != null) {
                Arrays.fill(declarations, 0, declarationCount, null);
            }
        }
    }
}
