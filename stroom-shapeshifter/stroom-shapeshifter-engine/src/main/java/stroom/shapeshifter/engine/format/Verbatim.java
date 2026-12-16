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

package stroom.shapeshifter.engine.format;

import stroom.shapeshifter.engine.OutputSink;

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

    private byte[] kinds = new byte[16];
    private String[] firsts = new String[16];
    private String[] seconds = new String[16];
    private int count;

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

    /// Write the record as it stood.
    ///
    /// @param sink where it is written: at document level, or inside an open element, where an
    ///             attribute alone is written on that element
    public void writeTo(final OutputSink sink) {
        for (int i = 0; i < count; i++) {
            switch (kinds[i]) {
                case START -> sink.startElement(firsts[i], seconds[i]);
                case NAMESPACE -> sink.namespace(firsts[i], seconds[i]);
                case ATTRIBUTE -> {
                    sink.startAttribute(firsts[i]);
                    sink.write(seconds[i]);
                    sink.endAttribute();
                }
                case TEXT -> sink.write(firsts[i]);
                case COMMENT -> sink.comment(firsts[i]);
                case INSTRUCTION -> sink.processingInstruction(firsts[i], seconds[i]);
                case END -> sink.endElement();
                default -> throw new IllegalStateException("No such event: " + kinds[i]);
            }
        }
    }

    /// How many events are kept.
    ///
    /// @return the count
    public int size() {
        return count;
    }

    private void add(final byte kind, final String first, final String second) {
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
}
