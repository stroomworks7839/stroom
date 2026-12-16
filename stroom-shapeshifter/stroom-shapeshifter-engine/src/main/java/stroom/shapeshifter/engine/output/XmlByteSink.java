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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/// An [OutputSink] that serialises structure the way Stroom's own serialiser does.
///
/// Design 21 phase 2a. The structural calls — [#startElement], [#namespace],
/// [#startAttribute]/[#endAttribute], [#endElement] — tell the sink where it is,
/// and [#write] means what design 20 §4B says it means by the innermost open container: raw
/// bytes at document level, content inside an element, the value inside an attribute. Nothing
/// else in the engine changes meaning; a configuration that never opens a container gets the
/// byte-transparent sink it always had.
///
/// The bytes are Saxon's, because Stroom's DS3 goldens are Saxon's (D41, E35): XML declaration
/// left to the caller as document-level text; indent three per level; an element with element
/// children closes on its own line, one with text closes inline, one with nothing self-closes;
/// and the start tag wraps by Saxon's `XMLIndenter` rule, read from its bytecode — sum
/// `9 + uri` for a default namespace declaration, `prefix + 10 + uri` for a prefixed
/// one, `name + value + 8` for an attribute (`+ 9` with a prefix, raw value lengths),
/// and if the sum exceeds 80 every attribute after the first goes on its own line, aligned under
/// the first. Entities are Saxon's too: `&#34;` for a quote, `&#xA;`, `&#xD;`
/// and `&#x9;` for the whitespace controls in attribute values, `&#xD;` in content.
///
/// The ordering rule of design 20 §4B is enforced here for what the compiler cannot see: a
/// namespace or attribute arriving after content is refused by name. Prefixes are the author's:
/// an element whose namespace is given and whose prefix is not already bound to it declares the
/// binding itself (S3's element-declared form); one whose prefix is unbound is written as told,
/// since bytes cannot be wrong about a URI they do not carry — the event sink is where that is
/// refused.
public final class XmlByteSink implements OutputSink {

    private static final int LINE_LENGTH = 80;
    private static final int INDENT = 3;

    /// Indents for every depth a document is likely to reach; see [#spaces(int)].
    private static final String[] INDENTS = indents();

    /// How the bytes are laid out. [#INDENTED] is Saxon's: children on their own lines at
    /// three per level, long start tags wrapped, whitespace between elements the indenter's.
    /// [#FAITHFUL] adds nothing and drops nothing: every character written is written,
    /// no line is broken, which is the image a whitespace-significant document needs (design 22
    /// phase 3, `preserveWhitespace`).
    public enum Layout {
        INDENTED,
        FAITHFUL
    }

    private static final String XML_NS = "http://www.w3.org/XML/1998/namespace";

    private final OutputStream out;
    private final Layout layout;
    /// The element being written, or null at document level.
    ///
    /// This was an `ArrayDeque<Element>`, which an element pushed and popped as it opened
    /// and closed. It was redundant: an [Element] already holds its parent and its level, so
    /// the stack is the chain, and popping is following one field.
    private Element innermost;
    private long position;
    private Attribute attribute;
    /// The bytes between writes that did not finish a UTF-8 sequence; see [#write].
    private final Utf8.Carry carry = new Utf8.Carry();

    /// A sink writing Saxon's indented layout.
    public XmlByteSink(final OutputStream out) {
        this(out, Layout.INDENTED);
    }

    /// A sink writing the given layout.
    public XmlByteSink(final OutputStream out, final Layout layout) {
        this.out = out;
        this.layout = layout;
    }

    // -----------------------------------------------------------------------------------
    // Structure
    // -----------------------------------------------------------------------------------

    @Override
    public void startElement(final String qName, final String namespace, final boolean omitIfEmpty) {
        checkNoAttributeOpen("startElement", qName);
        flushCarry();
        final Element parent = innermost;
        // The parent is not started here: a child that turns out to be omitted must leave the
        // parent as empty as it found it. The child's own first emission starts the parent.
        final Element element = new Element(qName, parent == null ? 1 : parent.level + 1, parent,
                omitIfEmpty);
        innermost = element;
        element.namespace = namespace;
        if (namespace != null) {
            // Element-declared (S3): the prefix's binding in scope serves if it already says so,
            // otherwise the element declares it.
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

    /// Declare a binding on the open element as given, whether or not the scope already holds it.
    ///
    /// Stroom's `XMLWriter` writes every prefix mapping it is handed, redundant or not, and an
    /// image of the events must be what it would have written; [#namespace] is Saxon's, which
    /// writes only what the scope does not already say.
    ///
    /// @param prefix the prefix, empty for the default namespace
    /// @param uri    the namespace it is bound to
    public void declareAsGiven(final String prefix, final String uri) {
        final Element element = current("namespace", prefix);
        if (element.started) {
            throw new StructureException(
                    "namespace '" + prefix + "' arrived after the content of <" + element.qName + "> had begun");
        }
        declare(element, prefix, uri);
    }

    // A binding that differs from the one in scope is a new scope for what follows, unless something
    // already fixed here is named by the prefix: an element given its namespace, an attribute, or a
    // declaration of its own. Rebinding it then would move that name, or declare the prefix twice,
    // which no parser accepts; Saxon refuses the same (XTDE0430). `xml` is the specification's. An
    // element written as told takes the namespace its prefix ends up bound to, as it always has.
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

    /// A prefix's binding here, or null — walked up the open elements rather than held as a map.
    ///
    /// The innermost declaration wins, which is what a copied-down map said by overwriting. The
    /// two the document always has are answered as the event sink answers them: the empty prefix
    /// is bound to no namespace where nothing binds it, and `xml` is bound by the specification.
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

    @Override
    public void startAttribute(final String qName, final boolean omitIfEmpty) {
        final Element element = current("attribute", qName);
        checkNoAttributeOpen("startAttribute", qName);
        if (element.started) {
            throw new StructureException(
                    "attribute '" + qName + "' arrived after the content of <" + element.qName + "> had begun");
        }
        attribute = new Attribute(qName, omitIfEmpty);
    }

    @Override
    public void endAttribute() {
        if (attribute == null) {
            throw new StructureException("endAttribute with no attribute open");
        }
        final String value = attribute.value.toString(StandardCharsets.UTF_8);
        if (!(attribute.omitIfEmpty && value.isEmpty())) {
            final Element holder = innermost;
            holder.attributes = append(holder.attributes, holder.attributeCount,
                    attribute.qName, value);
            holder.attributeCount += 2;
        }
        attribute = null;
    }

    @Override
    public void endElement() {
        final Element element = current("endElement");
        checkNoAttributeOpen("endElement", element.qName);
        flushCarry();
        settleWhitespace(element, element.hasElementChildren && !element.hasText);
        if (!element.started) {
            if (element.omitIfEmpty && element.declarationCount == 0 && element.attributeCount == 0) {
                innermost = element.parent;
                return;
            }
            emitStartTag(element, true);
        } else if (indented() && element.hasElementChildren && !element.hasText) {
            emit("\n" + spaces((element.level - 1) * INDENT) + "</" + element.qName + ">");
        } else {
            emit("</" + element.qName + ">");
        }
        innermost = element.parent;
        if (innermost == null && indented()) {
            // Saxon ends an indented document with a newline after the root's close.
            emit("\n");
        }
    }

    @Override
    public void comment(final String text) {
        if (text.contains("--") || text.endsWith("-")) {
            throw new StructureException("a comment cannot hold '--' or end with '-': " + text);
        }
        node("comment", "<!--" + text + "-->");
    }

    @Override
    public void processingInstruction(final String target, final String data) {
        if (target.isEmpty() || target.equalsIgnoreCase("xml") || data.contains("?>")) {
            throw new StructureException("not a processing instruction: <?" + target + " " + data + "?>");
        }
        node("processingInstruction", data.isEmpty()
                ? "<?" + target + "?>"
                : "<?" + target + " " + data + "?>");
    }

    /// A comment or processing instruction, laid out as Saxon's indenter lays it: on a line of its
    /// own at document level, and inside an element only where it follows a child element (Saxon
    /// 9.9's `XMLIndenter`, probed 2026-12-16), the whitespace before it written otherwise.
    private void node(final String call, final String markup) {
        checkNoAttributeOpen(call, markup);
        flushCarry();
        final Element element = innermost;
        if (element == null) {
            emit(indented() ? markup + "\n" : markup);
            return;
        }
        ensureStarted(element);
        final boolean indentThis = indented() && element.hasElementChildren && !element.hasText;
        if (indentThis) {
            element.pendingWhitespace.setLength(0);
            emit("\n" + spaces(element.level * INDENT) + markup);
        } else {
            if (!element.pendingWhitespace.isEmpty()) {
                emit(escapeContent(element.pendingWhitespace.toString()));
                element.pendingWhitespace.setLength(0);
            }
            emit(markup);
        }
        element.afterNode = true;
    }

    // -----------------------------------------------------------------------------------
    // OutputSink
    // -----------------------------------------------------------------------------------

    @Override
    public void write(final byte[] data, final int offset, final int length) {
        if (attribute != null) {
            attribute.value.write(data, offset, length);
            return;
        }
        final Element element = innermost;
        if (element == null) {
            raw(data, offset, length);
            return;
        }
        // Content is escaped as characters; what a write leaves mid-character the carry holds.
        content(element, carry.take(data, offset, length));
    }

    private void content(final Element element, final String text) {
        if (text.isBlank() && indented()) {
            // Whitespace between elements is the indenter's to write, not the author's — but
            // whitespace inside text is the text's. Held until the next thing says which: text
            // keeps it, a child element or the close discards it. (Design 22 phase 1 audit: a
            // parser splits character data anywhere, and "a", " ", "b" is "a b".)
            element.pendingWhitespace.append(text);
            return;
        }
        ensureStarted(element);
        element.hasText = true;
        element.afterNode = false;
        if (!element.pendingWhitespace.isEmpty()) {
            emit(escapeContent(element.pendingWhitespace.toString()));
            element.pendingWhitespace.setLength(0);
        }
        emit(escapeContent(text));
    }

    /// Pending whitespace at a boundary — a child starting, the element closing. In an element that
    /// has text it is text, and is written (a parser splits one text node at line ends, so the last
    /// line of a `<pre>` arrives alone); in element-only content it is the indenter's, and goes.
    /// After a comment or processing instruction it is written where no indent follows to replace
    /// it, as Saxon's indenter leaves it.
    ///
    /// @param indentFollows whether the boundary writes an indent of its own
    private void settleWhitespace(final Element element, final boolean indentFollows) {
        if (element.pendingWhitespace.isEmpty()) {
            return;
        }
        if (element.hasText || (element.afterNode && !indentFollows)) {
            emit(escapeContent(element.pendingWhitespace.toString()));
        }
        element.pendingWhitespace.setLength(0);
    }

    private void flushCarry() {
        final String rest = carry.flush();
        if (rest != null) {
            final Element element = innermost;
            if (element != null) {
                content(element, rest);
            }
        }
    }

    @Override
    public long position() {
        return position;
    }

    // -----------------------------------------------------------------------------------
    // The start tag
    // -----------------------------------------------------------------------------------

    private void ensureStarted(final Element element) {
        if (!element.started) {
            emitStartTag(element, false);
        }
    }

    private void emitStartTag(final Element element, final boolean selfClose) {
        // Indentation is for element-only content: once a parent has text, its children sit in
        // that text as Saxon leaves them (mixed content), and in the faithful layout nothing is
        // ever added.
        final boolean indentThis = indented() && element.level > 1 && !element.parent.hasText;
        if (element.parent != null) {
            ensureStarted(element.parent);
            element.parent.hasElementChildren = true;
            settleWhitespace(element.parent, true);
            element.parent.afterNode = false;
        }
        final StringBuilder tag = new StringBuilder();
        if (indentThis) {
            tag.append('\n').append(spaces((element.level - 1) * INDENT));
        }
        tag.append('<').append(element.qName);

        final boolean wrap = indented() && saxonAttributeLength(element) > LINE_LENGTH;
        // What separates one attribute from the next: a space, or — when the tag wraps — a
        // newline and the alignment under the first. Only a wrapped tag builds the second, which
        // is the rare case, and an unwrapped tag then needs no test of its own below.
        final String separator = wrap
                ? "\n" + spaces((element.level - 1) * INDENT + element.qName.length() + 2)
                : " ";
        int written = 0;
        for (int i = 0; i < element.declarationCount; i += 2) {
            tag.append(written++ == 0 ? " " : separator)
                    .append(element.declarations[i].isEmpty()
                            ? "xmlns"
                            : "xmlns:" + element.declarations[i])
                    .append("=\"").append(escapeAttribute(element.declarations[i + 1])).append('"');
        }
        for (int i = 0; i < element.attributeCount; i += 2) {
            tag.append(written++ == 0 ? " " : separator)
                    .append(element.attributes[i]).append("=\"")
                    .append(escapeAttribute(element.attributes[i + 1])).append('"');
        }
        tag.append(selfClose ? "/>" : ">");
        emit(tag.toString());
        element.started = true;
    }

    /// Saxon's `XMLIndenter.startContent` sum, on raw lengths, which decides wrapping.
    private static int saxonAttributeLength(final Element element) {
        int total = 0;
        for (int i = 0; i < element.declarationCount; i += 2) {
            total += element.declarations[i].isEmpty()
                    ? 9 + element.declarations[i + 1].length()
                    : element.declarations[i].length() + 10 + element.declarations[i + 1].length();
        }
        for (int i = 0; i < element.attributeCount; i += 2) {
            final String qName = element.attributes[i];
            final int colon = qName.indexOf(':');
            final int prefix = colon < 0 ? 0 : colon;
            final int local = colon < 0 ? qName.length() : qName.length() - colon - 1;
            total += local + element.attributes[i + 1].length() + 4 + (prefix == 0 ? 4 : prefix + 5);
        }
        return total;
    }

    // -----------------------------------------------------------------------------------
    // Escaping — Saxon's forms
    // -----------------------------------------------------------------------------------

    private static String escapeAttribute(final String value) {
        final StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            final char c = value.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&#34;");
                case '\n' -> out.append("&#xA;");
                case '\r' -> out.append("&#xD;");
                case '\t' -> out.append("&#x9;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    private static String escapeContent(final String text) {
        final StringBuilder out = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '\r' -> out.append("&#xD;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    // -----------------------------------------------------------------------------------
    // Plumbing
    // -----------------------------------------------------------------------------------

    // The call and its subject travel separately so that the message is built where it is
    // thrown. These two run per element, per attribute and per namespace, and the refusal they
    // describe almost never fires; concatenating its description first made every structural
    // write pay for the one that does not happen.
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

    private void checkNoAttributeOpen(final String call, final String subject) {
        if (attribute != null) {
            throw new StructureException(
                    call + " " + subject + " while attribute '" + attribute.qName + "' is open");
        }
    }

    private void emit(final String text) {
        final byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        raw(bytes, 0, bytes.length);
    }

    private void raw(final byte[] data, final int offset, final int length) {
        try {
            out.write(data, offset, length);
            position += length;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private boolean indented() {
        return layout == Layout.INDENTED;
    }

    /// An indent of `n` spaces.
    ///
    /// Held rather than built. Every indented start tag and every indented end tag asks for
    /// one, the depths a document reaches are few and small, and `" ".repeat(n)` allocated
    /// a fresh string for each. Depths past the table are still built, because a document deep
    /// enough to reach it has larger problems than this allocation.
    private static String spaces(final int n) {
        return n < INDENTS.length ? INDENTS[n] : " ".repeat(n);
    }

    private static String[] indents() {
        final String[] indents = new String[64];
        for (int n = 0; n < indents.length; n++) {
            indents[n] = " ".repeat(n);
        }
        return indents;
    }

    private static final class Element {

        private final String qName;
        private final int level;
        private final Element parent;
        private final boolean omitIfEmpty;
        /// This element's own declarations and attributes, as flat `prefix, uri, …` and
        /// `qName, value, …` pairs, null until there is one.
        ///
        /// A `List<String[]>` allocated a list *and* a two-element array per entry,
        /// per element written — 40,260 elements and 36,600 attributes per operation on the
        /// element-heavy row. Most elements declare no namespace at all, so the common case is now
        /// two null fields rather than two empty lists.
        ///
        /// **There is no scope map.** A prefix's binding used to be a
        /// `Map<String, String>` shared with the parent and copied on first declaration.
        /// Looking it up walks the parent chain instead: the chain is short, the declarations are
        /// few, and a document with no namespaces touches nothing.
        private String[] declarations;
        private int declarationCount;
        private String[] attributes;
        private int attributeCount;
        /// The namespace the element was given, or null where it is written as told.
        private String namespace;
        private boolean started;
        private boolean hasElementChildren;
        private boolean hasText;
        /// The last thing written in this element was a comment or processing instruction.
        private boolean afterNode;
        private final StringBuilder pendingWhitespace = new StringBuilder();

        private Element(final String qName, final int level, final Element parent, final boolean omitIfEmpty) {
            this.qName = qName;
            this.level = level;
            this.parent = parent;
            this.omitIfEmpty = omitIfEmpty;
        }
    }

    private static final class Attribute {

        private final String qName;
        private final boolean omitIfEmpty;
        private final ByteArrayOutputStream value = new ByteArrayOutputStream();

        private Attribute(final String qName, final boolean omitIfEmpty) {
            this.qName = qName;
            this.omitIfEmpty = omitIfEmpty;
        }
    }
}
