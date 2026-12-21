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

package stroom.shapeshifter.engine.output;

import java.util.Arrays;

/// The namespace bookkeeping the two structured sinks share, [XmlByteSink] and [SaxEventSink],
/// over what each sink's open element holds: its declarations and attributes as flat
/// `prefix, uri, …` and `qName, value, …` pairs, null until there is one, and a count of each.
///
/// The elements themselves stay apart: the byte sink makes one per element written and the event
/// sink reuses its spares, so what is shared is what is done with the pairs, not the element that
/// holds them. **There is no scope map**: a prefix's binding is found by walking the open
/// elements, innermost first, each sink over its own, asking [#declaredIn] of each and
/// [#always] where none binds it. The chain is short, the declarations few, and a document with
/// no namespaces touches nothing.
final class Bindings {

    /// The namespace the specification binds `xml` to.
    static final String XML_NS = "http://www.w3.org/XML/1998/namespace";

    private Bindings() {
    }

    /// Adds a name and value to a flat pair array, growing it.
    ///
    /// @param pairs the pairs, or null for none yet
    /// @param count how many names and values it holds, two to a pair
    /// @param name  the name
    /// @param value the value
    /// @return the array the pairs are now in: the one given where it had room
    static String[] append(final String[] pairs, final int count, final String name, final String value) {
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

    /// A prefix's binding among one element's own declarations.
    ///
    /// @param declarations the element's declarations, or null for none
    /// @param count        how many names and values they hold
    /// @param prefix       the prefix, empty for the default namespace
    /// @return the namespace it is bound to there, or null where the element does not bind it
    static String declaredIn(final String[] declarations, final int count, final String prefix) {
        for (int i = 0; i < count; i += 2) {
            if (declarations[i].equals(prefix)) {
                return declarations[i + 1];
            }
        }
        return null;
    }

    /// The bindings every document has, where no element binds the prefix: the empty prefix to
    /// no namespace, and `xml` to the specification's.
    ///
    /// @param prefix the prefix
    /// @return the empty string, [#XML_NS], or null where the prefix is unbound
    static String always(final String prefix) {
        if (prefix.isEmpty()) {
            return "";
        }
        return "xml".equals(prefix) ? XML_NS : null;
    }

    /// Whether binding a prefix anew on an open element would move a name already fixed there.
    ///
    /// A binding that differs from the one in scope is a new scope for what follows, unless
    /// something already fixed here is named by the prefix: an element given its namespace, an
    /// attribute, or a declaration of its own. Rebinding it then would move that name, or declare
    /// the prefix twice, which no parser accepts; Saxon refuses the same (XTDE0430). `xml` is the
    /// specification's. An element written as told takes the namespace its prefix ends up bound
    /// to, as it always has.
    ///
    /// @param prefix           the prefix to be bound
    /// @param qName            the element's name
    /// @param namespace        the namespace the element was given, or null where it is written
    ///                         as told
    /// @param declarations     the element's own declarations, or null for none
    /// @param declarationCount how many names and values they hold
    /// @param attributes       the element's attributes, or null for none
    /// @param attributeCount   how many names and values they hold
    /// @return whether the prefix names something the element has already fixed
    static boolean fixedHere(final String prefix,
                             final String qName,
                             final String namespace,
                             final String[] declarations,
                             final int declarationCount,
                             final String[] attributes,
                             final int attributeCount) {
        boolean named = "xml".equals(prefix) || namespace != null && prefix.equals(QNames.prefixOf(qName));
        for (int i = 0; i < declarationCount && !named; i += 2) {
            named = declarations[i].equals(prefix);
        }
        for (int i = 0; i < attributeCount && !named && !prefix.isEmpty(); i += 2) {
            named = prefix.equals(QNames.prefixOf(attributes[i]));
        }
        return named;
    }

    /// The refusal of a binding [#fixedHere] says would move a name.
    ///
    /// @param prefix the prefix
    /// @param uri    the namespace it was to be bound to
    /// @param qName  the element's name
    /// @param bound  the namespace it is bound to in scope
    /// @return the refusal, to throw
    static OutputSink.StructureException rebinding(final String prefix,
                                                   final String uri,
                                                   final String qName,
                                                   final String bound) {
        return new OutputSink.StructureException("namespace '" + prefix + "' = '" + uri
                                                 + "' would rebind a prefix <" + qName
                                                 + "> already uses for '" + bound + "'");
    }
}
