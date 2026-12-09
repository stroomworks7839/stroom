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

package stroom.shapeshifter.engine.compile;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// What each dispatch reads, from a read on it or the reader's events it selects (design 51 M16).
class TestReads {

    private static final FormatRegistry FORMATS = FormatRegistry.builder().register(new JsonFormat()).build();

    // The input, as a reference
    private static final String INPUT = "{\"parts\": [{\"capture\": {\"group\": 0}}]}";

    // A reader's call of the input as JSON at `people[*]`, in UTF-16, its events bound to `events`
    private static final String CALL = "{\"call\": {\"function\": \"json\", \"select\": [" + INPUT + "],"
                                       + " \"route\": \"people[*]\", \"encoding\": \"utf-16\", \"name\": \"events\"}}";

    // A call of a function, which is no reader, binding its result to `events`
    private static final String FUNCTION_CALL = "{\"call\": {\"function\": \"upper\", \"select\": [" + INPUT + "],"
                                                + " \"name\": \"events\"}}";

    // A dispatch of the events bound to `events`
    private static final String DISPATCH = "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\":"
                                           + " {\"var_id\": \"events\"}}]}, \"mode\": \"rows\"}}";

    // A dispatch of the input with a read of it as JSON
    private static final String READ = "{\"apply-templates\": {\"select\": " + INPUT + ", \"read\": {\"format\":"
                                       + " \"json\", \"route\": \"items[*]\"}, \"mode\": \"rows\"}}";

    // A dispatch of the input to a byte mode
    private static final String BYTES = "{\"apply-templates\": {\"select\": " + INPUT + ", \"mode\": \"lines\"}}";

    @Test
    void aReadOnADispatchIsWhatItReads() {
        final List<Template> templates = templates("[" + READ + "]");

        final Reads.Read read = Reads.of(templates, FORMATS).of(templates.get(1), directive(templates, 0));

        assertThat(read).isEqualTo(new Reads.Read("json", Route.parse("items[*]"), Map.of(), null,
                RefExpression.group(0), null));
    }

    @Test
    void aDispatchOfAReadersEventsReadsWhatItsCallSays() {
        final List<Template> templates = templates("[" + CALL + ", " + DISPATCH + "]");

        final Reads.Read read = Reads.of(templates, FORMATS).of(templates.get(1), directive(templates, 1));

        assertThat(read).isEqualTo(new Reads.Read("json", Route.parse("people[*]"), Map.of(), "utf-16",
                RefExpression.group(0), "events"));
    }

    @Test
    void aReadersCallWithNoRouteReadsFromTheRoot() {
        final List<Template> templates = templates("[" + CALL.replace(" \"route\": \"people[*]\",", "") + ", "
                                                   + DISPATCH + "]");

        assertThat(Reads.of(templates, FORMATS).of(templates.get(1), directive(templates, 1)).route())
                .isEqualTo(Route.ROOT);
    }

    @Test
    void aByteDispatchAndADispatchOfAFunctionsResultReadNothing() {
        final List<Template> bytes = templates("[" + BYTES + "]");
        final List<Template> function = templates("[" + FUNCTION_CALL + ", " + DISPATCH + "]");

        assertThat(Reads.of(bytes, FORMATS).of(bytes.get(1), directive(bytes, 0))).isNull();
        assertThat(Reads.of(function, FORMATS).of(function.get(1), directive(function, 1))).isNull();
    }

    @Test
    void aReadersEventsAreTheirTemplatesAlone() {
        final List<Template> templates = templates("[" + CALL + ", " + DISPATCH + "]");
        final Reads reads = Reads.of(templates, FORMATS);

        assertThat(reads.reader(templates.get(1), "events")).isNotNull();
        assertThat(reads.reader(templates.get(0), "events")).isNull();
        assertThat(reads.of(templates.get(0), directive(templates, 1))).isNull();
        assertThat(reads.boundBy("events")).isEqualTo("source");
        assertThat(reads.boundBy("other")).isNull();
    }

    @Test
    void aReaderDeepInABodyIsFound() {
        final List<Template> templates = templates("[{\"element\": {\"name\": \"rows\", \"body\": [" + CALL + ", "
                                                   + DISPATCH + "]}}]");

        assertThat(Reads.of(templates, FORMATS).reader(templates.get(1), "events")).isNotNull();
    }

    @Test
    void anyAndOnlySayWhetherABodysDispatchesRead() {
        final List<Template> reading = templates("[" + CALL + ", " + DISPATCH + "]");
        final List<Template> mixed = templates("[" + READ + ", " + BYTES + "]");
        final List<Template> bytes = templates("[" + BYTES + "]");

        assertThat(Reads.of(reading, FORMATS).any(reading.get(1), reading.get(1).body())).isTrue();
        assertThat(Reads.of(reading, FORMATS).only(reading.get(1), reading.get(1).body())).isTrue();
        assertThat(Reads.of(mixed, FORMATS).any(mixed.get(1), mixed.get(1).body())).isTrue();
        assertThat(Reads.of(mixed, FORMATS).only(mixed.get(1), mixed.get(1).body())).isFalse();
        assertThat(Reads.of(bytes, FORMATS).any(bytes.get(1), bytes.get(1).body())).isFalse();
    }

    @Test
    void whetherAReadersEventsAreDispatched() {
        final List<Template> dispatched = templates("[" + CALL + ", " + DISPATCH + "]");
        final List<Template> not = templates("[" + CALL + "]");

        assertThat(Reads.dispatched(dispatched.get(1).body(), "events")).isTrue();
        assertThat(Reads.dispatched(not.get(1).body(), "events")).isFalse();
    }

    @Test
    void twoReadersEventsBoundToOneNameAreRefused() {
        assertThatThrownBy(() -> Reads.of(templates("[" + CALL + ", " + CALL + "]"), FORMATS))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' binds two readers' events to 'events': each reader's events have a"
                            + " name of their own");
    }

    @Test
    void aTemplateSharingAnothersNameHasNoneOfItsReaders() {
        // The record template named as the document, which binds the reader: each is its own
        final List<Template> templates = templates("[" + CALL + ", " + DISPATCH + "]", "source");
        final Reads reads = Reads.of(templates, FORMATS);

        assertThat(reads.reader(templates.get(1), "events")).isNotNull();
        assertThat(reads.reader(templates.get(0), "events")).isNull();
        assertThat(reads.calls(templates.get(0))).isEmpty();
        assertThat(reads.calls(templates.get(1))).hasSize(1);
    }

    @Test
    void aDispatchOfAReadersEventsWithAReadIsRefused() {
        final List<Template> templates = templates("[" + CALL + ", "
                                                   + DISPATCH.replace("\"mode\"", "\"read\": {\"format\": \"json\"},"
                                                                                  + " \"mode\"") + "]");

        assertThatThrownBy(() -> Reads.of(templates, FORMATS).of(templates.get(1), directive(templates, 1)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' dispatches 'events', a reader's events, with a read: its call reads"
                            + " them, so their dispatch takes no read");
    }

    private static List<Template> templates(final String body) {
        return templates(body, "row");
    }

    // A document with the body given, after a record template of the name given
    private static List<Template> templates(final String body, final String recordName) {
        return ProjectReader.read("""
                {"name": "reads", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "RECORD", "mode": "rows",
                   "match": "record", "body": []},
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": BODY}
                 ]}
                """.replace("RECORD", recordName).replace("BODY", body)).templates();
    }

    // The dispatch at a position in the document's body
    private static OutputNode.ApplyDirective directive(final List<Template> templates, final int position) {
        return ((OutputNode.ApplyTemplates) templates.get(1).body().get(position)).directive();
    }
}
