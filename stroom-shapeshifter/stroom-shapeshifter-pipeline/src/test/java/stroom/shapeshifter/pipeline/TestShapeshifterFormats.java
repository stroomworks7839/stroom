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

package stroom.shapeshifter.pipeline;

import stroom.pipeline.errorhandler.LoggingErrorReceiver;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.shared.ShapeshifterPreviewRequest;
import stroom.shapeshifter.shared.ShapeshifterTrace;
import stroom.shapeshifter.shared.ShapeshifterValidation;

import org.junit.jupiter.api.Test;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/// The native formats registered wherever a configuration compiles (design 42 §9b step 1d): a
/// json template runs in a pipeline's parser, and validates and previews in the editor.
class TestShapeshifterFormats {

    /// A document of people, each a `<person>` with its name and its age.
    private static final String PEOPLE = """
            {"name": "people", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "root", "match": "source",
               "body": [{"element": {"name": "people", "body": [
                 {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "people"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "person", "mode": "people",
               "match": {"json": {"select": "people[*]"}},
               "body": [{"element": {"name": "person", "body": [
                 {"value-of": {"parts": [{"capture": {"label": "name"}}, {"text": " is "},
                                         {"capture": {"label": "age"}}]}}]}}]}
             ]}
            """;

    private static final String INPUT = "{\"people\": [{\"name\": \"Ann\", \"age\": 41, \"tier\": \"gold\"},\n"
                                        + "            {\"name\": \"Bob\", \"age\": 7}]}";

    private final ShapeshifterResourceImpl resource = new ShapeshifterResourceImpl(
            null, null, () -> new StroomFunctionLibrary(Set.of()), () -> {
        throw new IllegalStateException("no stream store here");
    });

    /// A parser from a factory made the ordinary way reads the json template's records.
    @Test
    void aJsonTemplateRunsInAPipelinesParser() throws Exception {
        final EventRecorder recorder = new EventRecorder();
        final LoggingErrorReceiver receiver = new LoggingErrorReceiver();
        final XMLReader parser = new ShapeshifterParserFactory(ProjectReader.read(PEOPLE)).getParser();
        parser.setContentHandler(recorder);
        parser.setErrorHandler(Ds3Oracle.errorHandler("ShapeshifterParser", receiver));

        parser.parse(new InputSource(new ByteArrayInputStream(INPUT.getBytes(StandardCharsets.UTF_8))));

        assertThat(String.join("", recorder.events()))
                .isEqualTo("startDocument" + "startElement {}people []"
                           + "startElement {}person []characters \"Ann is 41\"endElement {}person"
                           + "startElement {}person []characters \"Bob is 7\"endElement {}person"
                           + "endElement {}people" + "endDocument");
        assertThat(receiver.getIndicatorsMap()).isEmpty();
    }

    /// The editor's validate compiles a json template, with nothing to say about it.
    @Test
    void aJsonTemplateValidatesInTheEditor() {
        final ShapeshifterValidation validation = resource.validate(PEOPLE);

        assertThat(validation.isValid()).as(validation.getMessages().toString()).isTrue();
        assertThat(validation.getMessages()).isEmpty();
    }

    /// The editor's Run reads the sample's records, one frame each.
    @Test
    void aJsonTemplateRunsInTheEditorsPreview() {
        final ShapeshifterTrace trace = resource.preview(new ShapeshifterPreviewRequest(PEOPLE, INPUT));

        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getMessages()).isEmpty();
        assertThat(trace.getOutput()).contains("<person>Ann is 41</person>").contains("<person>Bob is 7</person>");
        assertThat(trace.getFrames()).extracting(ShapeshifterTrace.Frame::getTemplateName)
                .containsExactly("person", "person");
    }
}
