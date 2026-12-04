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

package stroom.shapeshifter.formats.xml;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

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
            assertThat(groups).containsExactly(TypedValue.of("<u name=\"ann\"/>"), TypedValue.of("ann"));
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
            final TypedValue.Bytes image = (TypedValue.Bytes) groups[0];
            assertThat(image.readArray()).isSameAs(data);
            assertThat(image.readOffset()).isEqualTo(4 + USERS.indexOf("<u"));
            assertThat(records.next(groups)).isEqualTo(Records.END);
        }
    }

    @Test
    void aStreamNotOverMemoryIsReadWhole() {
        final TypedValue.Stream stream = TypedValue.Stream.over(StreamSource.forward(
                new ByteArrayInputStream(USERS.getBytes(StandardCharsets.UTF_8))));
        final TypedValue[] groups = new TypedValue[2];

        try (Records records = reader().open(stream)) {
            assertThat(records.next(groups)).isEqualTo(Records.RECORD);
            assertThat(groups[1]).isEqualTo(TypedValue.of("ann"));
            assertThat(records.next(groups)).isEqualTo(Records.END);
        }
    }

    private static RecordReader reader() {
        return new XmlFormat().reader(Route.parse("u[*]"), Map.of(), List.of("@name"), false);
    }
}
