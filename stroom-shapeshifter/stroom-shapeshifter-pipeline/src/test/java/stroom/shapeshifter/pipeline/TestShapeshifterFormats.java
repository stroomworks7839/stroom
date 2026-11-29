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
import stroom.shapeshifter.shared.ShapeshifterMessage;
import stroom.shapeshifter.shared.ShapeshifterPreviewRequest;
import stroom.shapeshifter.shared.ShapeshifterTrace;
import stroom.shapeshifter.shared.ShapeshifterValidation;

import org.junit.jupiter.api.Test;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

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

    /// The workbench's trial of the person template: its match alone at the root, with no body,
    /// as `Templates.experiment` makes it.
    private static final String TRIAL = """
            {"name": "people", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000002", "name": "person",
               "match": {"json": {"select": "people[*]"}}}
             ]}
            """;

    /// `json_to_xml_native` as the editor writes it (design 46's seventh rung): `text` cards for the
    /// envelope, and the record's line as the cards a typed line splits into. The twin of
    /// `ShapeshifterJsonNativeStories.PROJECT`, which the walkthrough builds: the client module
    /// cannot be read from here, so a change to either is made to both.
    private static final String AS_THE_EDITOR_WRITES_IT = """
            {
             "name": "json_to_xml_native",
             "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [
                {"text": "<records>\\n"},
                {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "records"}},
                {"text": "</records>\\n"}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
               "match": {"json": {"fields": ["name", "age", "city", "role", "department"]}},
               "body": [
                {"text": "<record><name>"},
                {"value-of": {"parts": [{"capture": {"label": "name"}}]}},
                {"text": "</name><age>"},
                {"value-of": {"parts": [{"capture": {"label": "age"}}]}},
                {"text": "</age><city>"},
                {"value-of": {"parts": [{"capture": {"label": "city"}}]}},
                {"text": "</city><role>"},
                {"value-of": {"parts": [{"capture": {"label": "role"}}]}},
                {"text": "</role><department>"},
                {"value-of": {"parts": [{"capture": {"label": "department"}}]}},
                {"text": "</department></record>\\n"}]}
             ]
            }""";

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

    /// The workbench's trial of a json match (design 42 §9c, F3): the match alone at the root,
    /// with no body, as `Templates.experiment` makes it. Each record is a frame placed where it
    /// lies in the sample, which is what the sample page marks.
    @Test
    void aJsonMatchTriedAloneIsPlacedWhereItsRecordsLie() {
        final ShapeshifterTrace trace = resource.preview(new ShapeshifterPreviewRequest(TRIAL, INPUT));

        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getMessages()).isEmpty();
        final String ann = "{\"name\": \"Ann\", \"age\": 41, \"tier\": \"gold\"}";
        final String bob = "{\"name\": \"Bob\", \"age\": 7}";
        assertThat(trace.getFrames())
                .extracting(ShapeshifterTrace.Frame::getInputOffset, ShapeshifterTrace.Frame::getInputLength)
                .containsExactly(tuple((long) INPUT.indexOf(ann), ann.length()),
                        tuple((long) INPUT.indexOf(bob), bob.length()));
    }

    /// A sample the reader cannot read says so in the trial's messages, for the sample page to
    /// show: the records before the fault are read, and none after it.
    @Test
    void aJsonTrialOfASampleThatIsNoJsonSaysWhy() {
        final String broken = "{\"people\": [{\"name\": \"Ann\"}, {\"name\": ]}";
        final ShapeshifterTrace trace = resource.preview(new ShapeshifterPreviewRequest(TRIAL, broken));

        assertThat(trace.isCompiled()).isTrue();
        assertThat(trace.getFrames()).hasSize(1);
        // Fatal, as the trial's project does not ignore errors
        assertThat(trace.getMessages()).singleElement().satisfies(message -> {
            assertThat(message.getSeverity()).isEqualTo("FATAL");
            assertThat(message.getText()).contains("the JSON cannot be read");
        });
    }

    /// `json_to_xml_native` as the editor writes it (design 46's seventh rung, design 42 §9c F4):
    /// `text` cards for the envelope, and the record's line as the eleven cards a typed line
    /// splits into, where the fixture writes one `value-of` of seventeen parts. The workbench's
    /// walkthrough builds its twin, `ShapeshifterJsonNativeStories.PROJECT`, so this pins that
    /// the twin writes what the fixture writes for as long as the two are kept the same.
    @Test
    void theNativeFixtureAsTheEditorWritesItWritesTheFixturesOutput() throws Exception {
        final Path fixture = Paths.get("..", "stroom-shapeshifter-engine", "src", "test", "resources",
                "fixtures", "projects", "json_to_xml_native");
        final String input = Files.readString(fixture.resolve("input.txt"), StandardCharsets.UTF_8);

        final ShapeshifterTrace asWritten = resource.preview(new ShapeshifterPreviewRequest(
                Files.readString(fixture.resolve("project.json"), StandardCharsets.UTF_8), input));
        final ShapeshifterTrace asBuilt = resource.preview(new ShapeshifterPreviewRequest(AS_THE_EDITOR_WRITES_IT,
                input));

        assertThat(asBuilt.getMessages()).isEmpty();
        assertThat(asBuilt.getOutput()).isEqualTo(asWritten.getOutput())
                .isEqualTo(Files.readString(fixture.resolve("example_output.xml"), StandardCharsets.UTF_8));
    }
}
