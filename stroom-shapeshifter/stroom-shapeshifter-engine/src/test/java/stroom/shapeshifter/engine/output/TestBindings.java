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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The namespace bookkeeping both structured sinks share (55/C20). How each sink uses it is held
/// by `TestXmlByteSink` and `TestSaxEventSink`; this holds the pieces.
class TestBindings {

    @Test
    void pairsStartNullAndGrowByDoubling() {
        String[] pairs = Bindings.append(null, 0, "a", "1");
        assertThat(pairs).hasSize(4).startsWith("a", "1");
        final String[] same = Bindings.append(pairs, 2, "b", "2");
        assertThat(same).isSameAs(pairs).containsExactly("a", "1", "b", "2");
        pairs = Bindings.append(same, 4, "c", "3");
        assertThat(pairs).isNotSameAs(same).hasSize(8).startsWith("a", "1", "b", "2", "c", "3");
    }

    @Test
    void aPrefixIsFoundAmongAnElementsOwnDeclarationsOnly() {
        final String[] declarations = {"", "urn:default", "p", "urn:p", "stale", "urn:stale"};
        assertThat(Bindings.declaredIn(declarations, 4, "p")).isEqualTo("urn:p");
        assertThat(Bindings.declaredIn(declarations, 4, "")).isEqualTo("urn:default");
        // Past the count is a spare's leftover, not a declaration
        assertThat(Bindings.declaredIn(declarations, 4, "stale")).isNull();
        assertThat(Bindings.declaredIn(null, 0, "p")).isNull();
    }

    @Test
    void everyDocumentBindsTheEmptyPrefixToNoNamespaceAndXmlToTheSpecifications() {
        assertThat(Bindings.always("")).isEmpty();
        assertThat(Bindings.always("xml")).isEqualTo(Bindings.XML_NS);
        assertThat(Bindings.always("p")).isNull();
    }

    @Test
    void aPrefixIsFixedByTheElementsGivenNamespaceItsDeclarationsAndItsAttributes() {
        // The element's own prefix, where it was given its namespace, and not where it is written as told
        assertThat(Bindings.fixedHere("p", "p:e", "urn:p", null, 0, null, 0)).isTrue();
        assertThat(Bindings.fixedHere("p", "p:e", null, null, 0, null, 0)).isFalse();
        // A declaration of its own
        assertThat(Bindings.fixedHere("q", "e", null, new String[]{"q", "urn:q"}, 2, null, 0)).isTrue();
        // An attribute's prefix; the empty prefix names no attribute
        assertThat(Bindings.fixedHere("q", "e", null, null, 0, new String[]{"q:a", "v"}, 2)).isTrue();
        assertThat(Bindings.fixedHere("", "e", null, null, 0, new String[]{"a", "v"}, 2)).isFalse();
        // xml is the specification's, always
        assertThat(Bindings.fixedHere("xml", "e", null, null, 0, null, 0)).isTrue();
        // Nothing here names it
        assertThat(Bindings.fixedHere("r", "p:e", "urn:p", new String[]{"q", "urn:q"}, 2,
                new String[]{"q:a", "v"}, 2)).isFalse();
    }

    @Test
    void aRebindingIsRefusedNamingThePrefixTheElementAndBothNamespaces() {
        assertThat(Bindings.rebinding("p", "urn:new", "p:e", "urn:old"))
                .isInstanceOf(OutputSink.StructureException.class)
                .hasMessage("namespace 'p' = 'urn:new' would rebind a prefix <p:e> already uses for 'urn:old'");
    }
}
