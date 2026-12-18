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

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// XML as a format (design 50 §5): what it says of itself, and its reader opened on a stream,
/// whole, a slice of one, or one not over memory.
class TestXmlFormat {

    private static final String USERS = "<r><u name=\"ann\"/><x/></r>";

    @Test
    void itIsNamedXmlReadsInOrderAndTakesARoute() {
        final XmlFormat xml = new XmlFormat();

        assertThat(xml.name()).isEqualTo("xml");
        assertThat(xml.access()).isEqualTo(StreamSource.Access.FORWARD);
        assertThat(xml.takesRoute()).isTrue();
        assertThat(xml.options()).isEmpty();
        assertThat(xml.check(Route.ROOT, Map.of("dtd", "true"))).isEqualTo("The xml format takes no option 'dtd'");
        assertThat(FormatRegistry.builder().register(xml).build().format("xml")).isSameAs(xml);
    }

    @Test
    void itsReaderReadsAStreamItsRouteAndFieldsSay() {
        final byte[] data = USERS.getBytes(StandardCharsets.UTF_8);
        final TypedValue[] groups = new TypedValue[2];

        try (Records records = reader().open(TypedValue.Stream.of(data, 0, data.length))) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(records.image()).isEqualTo(TypedValue.of("<u name=\"ann\"/>"));
            assertThat(groups).containsExactly(null, TypedValue.of("ann"));
            assertThat(records.next(groups)).isEqualTo(Records.END);
        }
    }

    @Test
    void aSliceOfAStreamOverMemoryIsReadInPlaceItsRecordsPlacedFromItsStart() {
        final byte[] data = ("<a/>" + USERS + "<b/>").getBytes(StandardCharsets.UTF_8);
        final TypedValue.Stream slice = TypedValue.Stream.of(data, 0, data.length).slice(4, USERS.length());
        final TypedValue[] groups = new TypedValue[2];

        try (Records records = reader().open(slice)) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(records.start()).isEqualTo(USERS.indexOf("<u"));
            assertThat(records.end()).isEqualTo(USERS.indexOf("<x"));
            // The image is the record's own bytes in the array the stream is over: not copied (P1)
            final TypedValue.Bytes image = (TypedValue.Bytes) records.image();
            assertThat(image.readArray()).isSameAs(data);
            assertThat(image.readOffset()).isEqualTo(4 + USERS.indexOf("<u"));
            assertThat(records.next(groups)).isEqualTo(Records.END);
        }
    }

    /// A stream read once, in order, is read as it comes, its records taken as they are found
    /// (design 23), not read whole into memory first.
    @Test
    void aStreamReadOnceInOrderIsReadAsItComes() {
        final TypedValue.Stream stream = TypedValue.Stream.over(StreamSource.forward(
                new ByteArrayInputStream(USERS.getBytes(StandardCharsets.UTF_8))));
        final TypedValue[] groups = new TypedValue[2];

        try (Records records = reader().open(stream)) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(groups[1]).isEqualTo(TypedValue.of("ann"));
            assertThat(records.next(groups)).isEqualTo(Records.END);
        }
    }

    @Test
    void aRouteThatGoesOnPastAnAttributeOrItsTextIsRefused() {
        // 3e's review, moved from the xml match in step 2d: an attribute or #text is text, so a
        // step after it reached nothing in silence
        final XmlFormat xml = new XmlFormat();

        assertThat(xml.check(Route.parse("Event[*].@Id.Value"), Map.of()))
                .isEqualTo("An xml route reaches nothing past an attribute or an element's #text, which are text"
                           + " and hold no members: Event[*].@Id.Value");
        assertThat(xml.check(Route.parse("Data.#text[1]"), Map.of())).endsWith(": Data.#text[1]");
        // Over one value, [*] and [0] are that value, so they may follow
        assertThat(xml.check(Route.parse("Data.@Name[*][0]"), Map.of())).isNull();
        assertThat(xml.check(Route.parse("System.Provider.@Name"), Map.of())).isNull();
        // An element's children may be one or many, so a route may start at an element too
        assertThat(xml.check(Route.parse("[*]"), Map.of())).isNull();
    }

    @Test
    void routesApartAsWrittenButNotAsXmlReadsThemAreRefused() {
        // design 51 step 4b2: a name without an index is each element of it
        final XmlFormat xml = new XmlFormat();

        assertThat(xml.checkRoutes(List.of(Route.parse("e.v"), Route.parse("e[*].v")))).isEqualTo(
                "the xml routes 'e.v' and 'e[*].v' reach an element together, or one inside the other's, as xml"
                + " reads them: a name without an index is each element of that name, and one element a list of one");
        assertThat(xml.checkRoutes(List.of(Route.parse("e"), Route.parse("e[0].v")))).startsWith(
                "the xml routes 'e' and 'e[0].v' reach an element together");
        assertThat(xml.checkRoutes(List.of(Route.parse("e[0]"), Route.parse("e[1]"), Route.parse("f.@a"))))
                .isNull();
    }

    @Test
    void aRouteToAnElementsTextBesideOneIntoItsChildrenIsRefused() {
        final XmlFormat xml = new XmlFormat();

        assertThat(xml.checkRoutes(List.of(Route.parse("p.#text"), Route.parse("p[*].v")))).isEqualTo(
                "an xml route to an element's #text cannot go beside one into its children, as 'p.#text' and"
                + " 'p[*].v' do: its text is known only at its end, after them");
        // Its attributes are known at its start, and another element's children are no matter
        assertThat(xml.checkRoutes(List.of(Route.parse("p.#text"), Route.parse("p.@id")))).isNull();
        assertThat(xml.checkRoutes(List.of(Route.parse("p[0].#text"), Route.parse("p[1].v")))).isNull();
    }

    @Test
    void aNameWithAPrefixIsRefusedForALaterRuling() {
        // X7: a name is its local name; a prefix is kept free to mean something later
        final XmlFormat xml = new XmlFormat();

        assertThat(xml.check(Route.parse("System.ev:Provider"), Map.of()))
                .isEqualTo("An xml read names elements and attributes by their local name, without a prefix, so"
                           + " 'ev:Provider' in its route System.ev:Provider names nothing: write it without the"
                           + " prefix");
        assertThat(xml.check(Route.parse("[\"xsi:type\"]"), Map.of())).contains("'xsi:type'");
        assertThat(xml.checkFields(List.of("EventID", "ev:Level")))
                .isEqualTo("An xml read names elements and attributes by their local name, without a prefix, so"
                           + " 'ev:Level' in the fields its record templates read names nothing: write it without"
                           + " the prefix");
        assertThat(xml.checkFields(List.of("@Name", "#text"))).isNull();
    }

    @Test
    void aPrefixedFieldIsRefusedAtCompileNamingTheTemplateThatReads() {
        final String project = """
                {"name": "prefixed", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"call": {"function": "xml", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                      "name": "read"}},
                            {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "read"}}]},
                     "mode": "events"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "event", "mode": "events",
                   "match": "path", "body": [{"value-of": {"parts": [{"capture": {"label": "ev:Level"}}]}}]}]}
                """;

        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY,
                FormatRegistry.builder().register(new XmlFormat()).build()))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'source' dispatches 'read', read as xml: An xml read names"
                                        + " elements and attributes by their local name");
    }

    private static RecordReader reader() {
        return new XmlFormat().reader(Route.parse("u[*]"), Map.of(), Projection.whole(List.of("@name")), false);
    }
}
