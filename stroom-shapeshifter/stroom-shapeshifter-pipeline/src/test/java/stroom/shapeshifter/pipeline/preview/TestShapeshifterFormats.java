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

package stroom.shapeshifter.pipeline.preview;

import stroom.pipeline.errorhandler.LoggingErrorReceiver;
import stroom.pipeline.shared.SourceLocation;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.pipeline.Ds3Oracle;
import stroom.shapeshifter.pipeline.EventRecorder;
import stroom.shapeshifter.pipeline.InstalledFormats;
import stroom.shapeshifter.pipeline.doc.StroomFunctionLibrary;
import stroom.shapeshifter.pipeline.run.ShapeshifterConfig;
import stroom.shapeshifter.pipeline.run.ShapeshifterParserFactory;
import stroom.shapeshifter.pipeline.run.ShapeshifterReader;
import stroom.shapeshifter.pipeline.run.ShapeshifterServices;
import stroom.shapeshifter.shared.ShapeshifterMessage;
import stroom.shapeshifter.shared.ShapeshifterNote;
import stroom.shapeshifter.shared.ShapeshifterPreviewRequest;
import stroom.shapeshifter.shared.ShapeshifterTrace;
import stroom.shapeshifter.shared.ShapeshifterValidation;
import stroom.ui.config.shared.SourceConfig;
import stroom.util.io.ByteSize;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

/// The native formats registered wherever a configuration compiles (design 42 §9b step 1d, §9d
/// step 2d, §9e step 3c): a json, parquet or xml template runs in a pipeline's parser, and
/// validates and previews in the editor.
class TestShapeshifterFormats {

    /// A document of people, each a `<person>` with its name and its age.
    private static final String PEOPLE = """
            {"name": "people", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "root", "match": "source",
               "body": [{"element": {"name": "people", "body": [
                 {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                           "name": "events"}},
                 {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                   "mode": "people"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "person", "mode": "people",
               "match": {"path": "people[*]"},
               "body": [{"element": {"name": "person", "body": [
                 {"value-of": {"parts": [{"capture": {"label": "name"}}, {"text": " is "},
                                         {"capture": {"label": "age"}}]}}]}}]}
             ]}
            """;

    private static final String INPUT = "{\"people\": [{\"name\": \"Ann\", \"age\": 41, \"tier\": \"gold\"},\n"
                                        + "            {\"name\": \"Bob\", \"age\": 7}]}";

    /// Each line's JSON read by a reader's call in the encoding it names, and dispatched: its
    /// events are held bytes, a group of the line (design 51 step 3b).
    private static final String LINES = """
            {"name": "lines", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "root", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
               "match": {"regex": {"pattern": "(\\\\S+) ([^\\\\n]*)\\\\n"}},
               "body": [{"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 2}}]}],
                 "encoding": "utf-8", "name": "events"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]}, "mode": "people"}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "person", "mode": "people", "match": "path",
               "body": [{"value-of": {"parts": [{"capture": {"label": "name"}}]}}]}
             ]}
            """;

    /// A read of `people[*]` and nothing done with what it reads: the document reading its input
    /// into one record template with no body.
    private static final String READ_ALONE = """
            {"name": "people", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                  "name": "events"}},
                        {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                 "mode": "people"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "person", "mode": "people",
               "match": {"path": "people[*]"}}
             ]}
            """;

    /// JSON's `people[*]` called, its events handed to a template called, which dispatches them, and
    /// nothing done with what they read (design 51 step 3c).
    private static final String HANDED_ON = """
            {"name": "people", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                 "name": "events"}},
                {"call-template": {"name": "handed", "with-param": [["rows", {"parts": [{"capture":
                  {"var_id": "events"}}]}]]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "person", "mode": "people",
               "match": {"path": "people[*]"}},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "handed",
               "param": [{"name": "rows"}],
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "rows"}}]},
                 "mode": "people"}}]}
             ]}
            """;

    /// `json_to_xml_native` as the editor writes it (design 46's seventh rung): `text` cards for the
    /// envelope, and the record's line as the cards a typed line splits into, the document reading
    /// its input as JSON (design 50 §15), the read authored on the dispatch's card (design 50 step
    /// 4e). The twin of `ShapeshifterJsonNativeStories.PROJECT`: the client module cannot be read
    /// from here, so a change to either is made to both.
    private static final String AS_THE_EDITOR_WRITES_IT = """
            {
             "name": "json_to_xml_native",
             "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [
                {"text": "<records>\\n"},
                {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                  "mode": "records"}},
                {"text": "</records>\\n"}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
               "match": "path",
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

    /// The cities, each row a `<city>` with its name and population (design 42 §9d step 2d).
    private static final String CITIES = """
            {"name": "cities", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "root", "match": "source",
               "body": [{"element": {"name": "cities", "body": [
                 {"call": {"function": "parquet", "select": [{"parts": [{"capture": {"group": 0}}]}],
                           "name": "events"}},
                 {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                   "mode": "rows"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "city", "mode": "rows", "match": "path",
               "body": [{"element": {"name": "city", "body": [
                 {"value-of": {"parts": [{"capture": {"label": "city"}}, {"text": " "},
                                         {"capture": {"label": "population"}}]}}]}}]}
             ]}
            """;

    /// The cities read by a byte template below the root, from the input it is handed whole: a
    /// binary read the document does not make itself (design 50 Q-S5).
    private static final String CITIES_BELOW = """
            {"name": "cities_below", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "root", "match": "source",
               "body": [{"element": {"name": "cities", "body": [
                 {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "file"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "file", "mode": "file", "match": "all",
               "body": [{"call": {"function": "parquet", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                  "name": "events"}},
                        {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                 "mode": "rows"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "city", "mode": "rows", "match": "path",
               "body": [{"element": {"name": "city", "body": [
                 {"value-of": {"parts": [{"capture": {"label": "city"}}, {"text": " "},
                                         {"capture": {"label": "population"}}]}}]}}]}
             ]}
            """;

    /// Events, each an `<event>` with its id, its code and its user (design 42 §9e step 3c).
    private static final String EVENTS = """
            {"name": "events", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "root", "match": "source",
               "body": [{"element": {"name": "events", "body": [
                 {"call": {"function": "xml", "select": [{"parts": [{"capture": {"group": 0}}]}],
                           "name": "read"}},
                 {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "read"}}]},
                   "mode": "events"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "event", "mode": "events",
               "match": {"path": "Event[*]"},
               "body": [{"element": {"name": "event", "body": [
                 {"value-of": {"parts": [{"capture": {"label": "@id"}}, {"text": " "},
                                         {"capture": {"label": "EventID"}}, {"text": " by "},
                                         {"capture": {"label": "User"}}]}}]}}]}
             ]}
            """;

    private static final String EVENTS_INPUT = "<Events xmlns=\"urn:events\">\n"
                                               + "<Event id=\"1\"><EventID>4624</EventID><User>bob</User></Event>\n"
                                               + "<Other/>\n"
                                               + "<Event id=\"2\"><EventID>4625</EventID><User>&amp;ann</User>"
                                               + "</Event>\n</Events>\n";

    /// The engine's fixture projects, wherever the tests are run from.
    private static final Path PROJECTS = Path.of(System.getProperty("stroom.shapeshifter.fixtures"), "projects");

    /// parquet_cities' input, written by parquet-rs: three rows of id, city and population.
    private static final Path CITIES_INPUT = PROJECTS.resolve("parquet_cities").resolve("input.bin");

    private final ShapeshifterEditorService service = new ShapeshifterEditorService(

            () -> new StroomFunctionLibrary(Set.of()), () -> InstalledFormats.STROOM, () -> {

                throw new IllegalStateException("no stream store here");

            }, () -> new UploadedSamples(Optional.empty(), SourceConfig::new), null);

    /// A parser from a factory made the ordinary way reads the json template's records.
    @Test
    void aJsonTemplateRunsInAPipelinesParser() throws Exception {
        final EventRecorder recorder = new EventRecorder();
        final LoggingErrorReceiver receiver = new LoggingErrorReceiver();
        final XMLReader parser = parser(PEOPLE);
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
        final ShapeshifterValidation validation = service.validate(PEOPLE);

        assertThat(validation.isValid()).as(validation.getMessages().toString()).isTrue();
        assertThat(validation.getMessages()).isEmpty();
    }

    /// The editor's validate says what the project's parts cost (design 51 step 5d): a node built
    /// whole where a template reads it as a value, by its path, and its record where it reads its
    /// image; events read again where they are dispatched twice, by the name they are bound to. A
    /// run's trace carries them too.
    @Test
    void theEditorsValidateSaysWhatThePartsCost() {
        assertThat(service.validate(PEOPLE).getNotes())
                .extracting(ShapeshifterNote::getTemplate, ShapeshifterNote::getKind, ShapeshifterNote::getSubject,
                        ShapeshifterNote::getWhy)
                .containsExactly(
                        tuple("person", ShapeshifterNote.BUILT_WHOLE, "name", "its value-of reads it as a value"),
                        tuple("person", ShapeshifterNote.BUILT_WHOLE, "age", "its value-of reads it as a value"));
        final String costly = PEOPLE
                .replace("\"mode\": \"people\"}}]}}]},", "\"mode\": \"people\"}},"
                         + " {\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"var_id\":"
                         + " \"events\"}}]}, \"mode\": \"people\"}}]}}]},")
                .replace("{\"text\": \" is \"},", "{\"text\": \" is \"}, {\"function\": {\"name\": \"image\"}},");

        final ShapeshifterValidation validation = service.validate(costly);

        assertThat(validation.isValid()).as(validation.getMessages().toString()).isTrue();
        assertThat(validation.getNotes())
                .extracting(ShapeshifterNote::getTemplate, ShapeshifterNote::getKind, ShapeshifterNote::getSubject,
                        ShapeshifterNote::getSaid)
                .containsExactly(tuple("root", ShapeshifterNote.READ_AGAIN, "events", "read twice"),
                        tuple("person", ShapeshifterNote.BUILT_WHOLE, "", "built whole"),
                        tuple("person", ShapeshifterNote.BUILT_WHOLE, "name", "built whole"),
                        tuple("person", ShapeshifterNote.BUILT_WHOLE, "age", "built whole"));
        // A run's compile says the same, as the editor runs rather than validates with a sample
        assertThat(service.preview(new ShapeshifterPreviewRequest(costly, INPUT)).getNotes())
                .isEqualTo(validation.getNotes());
    }

    /// The editor's Run reads the sample's records, one frame each.
    @Test
    void aJsonTemplateRunsInTheEditorsPreview() {
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(PEOPLE, INPUT));

        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getMessages()).isEmpty();
        assertThat(trace.getOutput()).contains("<person>Ann is 41</person>").contains("<person>Bob is 7</person>");
        assertThat(trace.getFrames()).extracting(ShapeshifterTrace.Frame::getTemplateName)
                .containsExactly("person", "person");
    }

    /// A read of JSON with nothing done with what it reads (design 42 §9c, F3, design 50 §15):
    /// each record is a frame placed where it lies in the sample, which is what the sample page
    /// marks.
    @Test
    void aJsonReadAloneIsPlacedWhereItsRecordsLie() {
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(READ_ALONE, INPUT));

        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getMessages()).isEmpty();
        final String ann = "{\"name\": \"Ann\", \"age\": 41, \"tier\": \"gold\"}";
        final String bob = "{\"name\": \"Bob\", \"age\": 7}";
        assertThat(trace.getFrames())
                .extracting(ShapeshifterTrace.Frame::getInputOffset, ShapeshifterTrace.Frame::getInputLength)
                .containsExactly(tuple((long) INPUT.indexOf(ann), ann.length()),
                        tuple((long) INPUT.indexOf(bob), bob.length()));
    }

    /// A reader's call dispatched from the input is placed where its records lie, as the read on
    /// the dispatch was (design 51 step 3b).
    @Test
    void aJsonReadersCallIsPlacedWhereItsRecordsLie() {
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(READ_ALONE,
                INPUT));

        assertThat(trace.getMessages()).isEmpty();
        final String ann = "{\"name\": \"Ann\", \"age\": 41, \"tier\": \"gold\"}";
        final String bob = "{\"name\": \"Bob\", \"age\": 7}";
        assertThat(trace.getFrames())
                .extracting(ShapeshifterTrace.Frame::getInputOffset, ShapeshifterTrace.Frame::getInputLength)
                .containsExactly(tuple((long) INPUT.indexOf(ann), ann.length()),
                        tuple((long) INPUT.indexOf(bob), bob.length()));
    }

    /// A reader's events handed to a template called, and dispatched there by a reader made as the
    /// run goes, are placed where their records lie, as those dispatched where they were bound are
    /// (design 51 step 3c).
    @Test
    void aJsonReadersEventsHandedOnArePlacedWhereTheirRecordsLie() {
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(HANDED_ON, INPUT));

        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getText).singleElement().asString()
                .contains("hands its events, 'events', on");
        final String ann = "{\"name\": \"Ann\", \"age\": 41, \"tier\": \"gold\"}";
        final String bob = "{\"name\": \"Bob\", \"age\": 7}";
        assertThat(trace.getFrames())
                .extracting(ShapeshifterTrace.Frame::getInputOffset, ShapeshifterTrace.Frame::getInputLength)
                .containsExactly(tuple((long) INPUT.indexOf(ann), ann.length()),
                        tuple((long) INPUT.indexOf(bob), bob.length()));
    }

    /// A reader's call of a line's group, in the encoding it names, is placed where its records lie
    /// in the input: the group retagged is the same bytes.
    @Test
    void aReadersCallOfAGroupInAnEncodingIsPlacedWhereItsRecordsLie() {
        final String ann = "{\"name\": \"Ann\", \"age\": 41}";
        final String bob = "{\"name\": \"Bob\", \"age\": 7}";
        final String input = "a " + ann + "\nb " + bob + "\n";

        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(LINES, input));

        assertThat(trace.getMessages()).isEmpty();
        assertThat(trace.getFrames()).filteredOn(frame -> "person".equals(frame.getTemplateName()))
                .extracting(ShapeshifterTrace.Frame::getInputOffset, ShapeshifterTrace.Frame::getInputLength)
                .containsExactly(tuple((long) input.indexOf(ann), ann.length()),
                        tuple((long) input.indexOf(bob), bob.length()));
    }

    /// A sample the reader cannot read says so in the preview's messages, for the sample page to
    /// show: the records before the fault are read, and none after it.
    @Test
    void aJsonReadOfASampleThatIsNoJsonSaysWhy() {
        final String broken = "{\"people\": [{\"name\": \"Ann\"}, {\"name\": ]}";
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(READ_ALONE, broken));

        assertThat(trace.isCompiled()).isTrue();
        assertThat(trace.getFrames()).hasSize(1);
        // Fatal, as the project does not ignore errors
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
        final Path fixture = PROJECTS.resolve("json_to_xml_native");
        final String input = Files.readString(fixture.resolve("input.txt"), StandardCharsets.UTF_8);

        final ShapeshifterTrace asWritten = service.preview(new ShapeshifterPreviewRequest(
                Files.readString(fixture.resolve("project.json"), StandardCharsets.UTF_8), input));
        final ShapeshifterTrace asBuilt = service.preview(new ShapeshifterPreviewRequest(AS_THE_EDITOR_WRITES_IT,
                input));

        assertThat(asBuilt.getMessages()).isEmpty();
        assertThat(asBuilt.getOutput()).isEqualTo(asWritten.getOutput())
                .isEqualTo(Files.readString(fixture.resolve("example_output.xml"), StandardCharsets.UTF_8));
    }

    /// Parquet registered beside JSON (design 42 §9d step 2d): a pipeline's parser reads a
    /// stream's rows, each a record.
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aParquetTemplateRunsInAPipelinesParser() throws Exception {
        final EventRecorder recorder = new EventRecorder();
        final LoggingErrorReceiver receiver = new LoggingErrorReceiver();
        final XMLReader parser = parser(CITIES);
        parser.setContentHandler(recorder);
        parser.setErrorHandler(Ds3Oracle.errorHandler("ShapeshifterParser", receiver));

        parser.parse(new InputSource(new ByteArrayInputStream(Files.readAllBytes(CITIES_INPUT))));

        assertThat(String.join("", recorder.events()))
                .isEqualTo("startDocument" + "startElement {}cities []"
                           + "startElement {}city []characters \"London 8900000\"endElement {}city"
                           + "startElement {}city []characters \"Paris 2100000\"endElement {}city"
                           + "startElement {}city []characters \"Berlin 3700000\"endElement {}city"
                           + "endElement {}cities" + "endDocument");
        assertCopiedOnly(receiver);
    }

    /// The editor's validate compiles a parquet template, with nothing to say about it.
    @Test
    void aParquetTemplateValidatesInTheEditor() {
        final ShapeshifterValidation validation = service.validate(CITIES);

        assertThat(validation.isValid()).as(validation.getMessages().toString()).isTrue();
        assertThat(validation.getMessages()).isEmpty();
    }

    /// A Parquet stream reaches the parser as its bytes, whatever encoding the feed declares,
    /// which means nothing to them: nothing is said about it but Stroom's copy of it.
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aParquetStreamIsNotAskedItsEncoding() throws Exception {
        final LoggingErrorReceiver receiver = new LoggingErrorReceiver();
        final XMLReader parser = parser(CITIES);
        parser.setContentHandler(new EventRecorder());
        parser.setErrorHandler(Ds3Oracle.errorHandler("ShapeshifterParser", receiver));
        final InputSource input = new InputSource(new ByteArrayInputStream(Files.readAllBytes(CITIES_INPUT)));
        input.setEncoding("windows-1252");

        parser.parse(input);

        assertCopiedOnly(receiver);
    }

    /// A parser from a factory made the ordinary way reads the xml template's records.
    ///
    /// @throws Exception when the parser cannot be made or run
    @Test
    void anXmlTemplateRunsInAPipelinesParser() throws Exception {
        final EventRecorder recorder = new EventRecorder();
        final LoggingErrorReceiver receiver = new LoggingErrorReceiver();
        final XMLReader parser = parser(EVENTS);
        parser.setContentHandler(recorder);
        parser.setErrorHandler(Ds3Oracle.errorHandler("ShapeshifterParser", receiver));

        parser.parse(new InputSource(new ByteArrayInputStream(EVENTS_INPUT.getBytes(StandardCharsets.UTF_8))));

        assertThat(String.join("", recorder.events()))
                .isEqualTo("startDocument" + "startElement {}events []"
                           + "startElement {}event []characters \"1 4624 by bob\"endElement {}event"
                           + "startElement {}event []characters \"2 4625 by &ann\"endElement {}event"
                           + "endElement {}events" + "endDocument");
        assertThat(receiver.getIndicatorsMap()).isEmpty();
    }

    /// The editor's validate compiles an xml template, with nothing to say about it, and its Run
    /// reads the sample's records, each a frame placed where it lies, since its image is its own
    /// bytes (X5).
    @Test
    void anXmlTemplateValidatesAndRunsInTheEditor() {
        final ShapeshifterValidation validation = service.validate(EVENTS);
        final ShapeshifterTrace trace = service.preview(new ShapeshifterPreviewRequest(EVENTS, EVENTS_INPUT));

        assertThat(validation.isValid()).as(validation.getMessages().toString()).isTrue();
        assertThat(validation.getMessages()).isEmpty();
        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getMessages()).isEmpty();
        assertThat(trace.getOutput()).contains("<event>1 4624 by bob</event>")
                .contains("<event>2 4625 by &amp;ann</event>");
        final String first = "<Event id=\"1\"><EventID>4624</EventID><User>bob</User></Event>";
        final String second = "<Event id=\"2\"><EventID>4625</EventID><User>&amp;ann</User></Event>";
        assertThat(trace.getFrames()).extracting(ShapeshifterTrace.Frame::getTemplateName,
                        ShapeshifterTrace.Frame::getInputOffset, ShapeshifterTrace.Frame::getInputLength)
                .containsExactly(tuple("event", (long) EVENTS_INPUT.indexOf(first), first.length()),
                        tuple("event", (long) EVENTS_INPUT.indexOf(second), second.length()));
    }

    /// A Parquet stream a reader element has decoded as text is no longer its bytes, and the
    /// parser says so, naming the reader element, rather than that it is no Parquet file.
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aParquetStreamDecodedUpstreamNamesTheReaderElement() throws Exception {
        final EventRecorder recorder = new EventRecorder();
        final LoggingErrorReceiver receiver = new LoggingErrorReceiver();
        final XMLReader parser = parser(CITIES);
        parser.setContentHandler(recorder);
        parser.setErrorHandler(Ds3Oracle.errorHandler("ShapeshifterParser", receiver));
        final String decoded = new String(Files.readAllBytes(CITIES_INPUT), StandardCharsets.UTF_8);

        parser.parse(new InputSource(new StringReader(decoded)));

        // A document still, empty, as a run that fails says it in: what follows the parser is
        // never left waiting for one (design 42 2d's review)
        assertThat(recorder.events()).containsExactly("startDocument", "endDocument");
        assertThat(receiver.toString())
                .contains("a reader element before this parser has decoded them as text")
                .doesNotContain("not a Parquet file");
    }

    /// A byte template that reads Parquet below the root reads binary as the document would (design
    /// 50 Q-S5): behind a reader element it is refused, naming the reader element, as the document
    /// reading Parquet itself is; given the bytes, it reads the rows.
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aParquetReadBelowTheRootIsRefusedBehindAReaderElement() throws Exception {
        final EventRecorder recorder = new EventRecorder();
        final LoggingErrorReceiver receiver = new LoggingErrorReceiver();
        final XMLReader parser = parser(CITIES_BELOW);
        parser.setContentHandler(recorder);
        parser.setErrorHandler(Ds3Oracle.errorHandler("ShapeshifterParser", receiver));
        final String decoded = new String(Files.readAllBytes(CITIES_INPUT), StandardCharsets.UTF_8);

        parser.parse(new InputSource(new StringReader(decoded)));

        assertThat(recorder.events()).containsExactly("startDocument", "endDocument");
        assertThat(receiver.toString())
                .contains("a reader element before this parser has decoded them as text")
                .doesNotContain("not a Parquet file");

        final EventRecorder bytes = new EventRecorder();
        final LoggingErrorReceiver quiet = new LoggingErrorReceiver();
        final XMLReader read = parser(CITIES_BELOW);
        read.setContentHandler(bytes);
        read.setErrorHandler(Ds3Oracle.errorHandler("ShapeshifterParser", quiet));
        read.parse(new InputSource(new ByteArrayInputStream(Files.readAllBytes(CITIES_INPUT))));

        assertThat(quiet.getIndicatorsMap()).isEmpty();
        assertThat(bytes.events()).contains("characters \"London 8900000\"", "characters \"Berlin 3700000\"");
    }

    /// A configuration that reads binary and declares no encoding is read as the bytes as stored:
    /// nothing is sniffed from a binary file's bytes to decode them by (design 50 3f's review).
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aBinaryReadWithNoEncodingDeclaredIsNotSniffed() throws Exception {
        assertBinaryReadNotSniffed(CITIES_BELOW);
    }

    /// A binary format's reader called, with no encoding declared, is no more sniffed than its read
    /// on a dispatch (design 51 step 3b).
    ///
    /// @throws Exception when the parser fails
    @Test
    void aBinaryReadersCallWithNoEncodingDeclaredIsNotSniffed() throws Exception {
        assertBinaryReadNotSniffed(CITIES_BELOW);
    }

    /// A document that reads JSON from its input as a stream (design 50 step 2b) reads text: a
    /// reader element before the parser hands it the text, which is checked as any text is, and
    /// not refused as a binary format's bytes decoded.
    ///
    /// @throws Exception when the parser fails
    @Test
    void aStreamRootReadingTextReadsWhatAReaderElementDecoded() throws Exception {
        final EventRecorder recorder = new EventRecorder();
        final LoggingErrorReceiver receiver = new LoggingErrorReceiver();
        final XMLReader parser = parser("""
                {"name": "json_root", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"element": {"name": "items", "body": [
                     {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                               "name": "events"}},
                     {"apply-templates": {
                     "select": {"parts": [{"capture": {"var_id": "events"}}]},
                     "mode": "items"}}]}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "item", "mode": "items",
                   "match": {"path": "items[*]"},
                   "body": [{"element": {"name": "v",
                     "body": [{"value-of": {"parts": [{"capture": {"label": "v"}}]}}]}}]}
                 ]}
                """);
        parser.setContentHandler(recorder);
        parser.setErrorHandler(Ds3Oracle.errorHandler("ShapeshifterParser", receiver));

        parser.parse(new InputSource(new StringReader("{\"items\": [{\"v\": \"1\"}, {\"v\": \"2\"}]}")));

        assertThat(receiver.toString()).doesNotContain("binary");
        assertThat(recorder.events()).contains("characters \"1\"", "characters \"2\"");
    }

    /// The editor's Run over a stream's record, which reaches it as its bytes (PQ5): a frame for
    /// each row, which lies nowhere in the input.
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aParquetTemplateRunsInTheEditorsPreviewOfAStream() throws Exception {
        final ShapeshifterTrace trace = streaming(Files.readAllBytes(CITIES_INPUT))
                .preview(new ShapeshifterPreviewRequest(CITIES, null, SourceLocation.builder(42L).build()));

        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getMessages()).isEmpty();
        assertThat(trace.getOutput()).contains("<city>London 8900000</city>", "<city>Paris 2100000</city>",
                "<city>Berlin 3700000</city>");
        assertThat(trace.getFrames()).extracting(ShapeshifterTrace.Frame::getTemplateName)
                .containsExactly("city", "city", "city");
        assertThat(trace.getFrames())
                .extracting(ShapeshifterTrace.Frame::getInputOffset, ShapeshifterTrace.Frame::getInputLength)
                .as("no bytes are a row's own (ruling 2)")
                .containsOnly(tuple(-1L, 0));
    }

    /// A Parquet project's declared encoding is never applied to the file: one that would be
    /// transcoded, as UTF-16 is, still reads the rows.
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aParquetFileIsNeverTranscoded() throws Exception {
        final String utf16 = CITIES.replace("\"encoding\": \"utf-8\"", "\"encoding\": \"utf-16le\"");
        assertThat(utf16).isNotEqualTo(CITIES);

        final ShapeshifterTrace trace = streaming(Files.readAllBytes(CITIES_INPUT))
                .preview(new ShapeshifterPreviewRequest(utf16, null, SourceLocation.builder(42L).build()));

        assertThat(trace.getMessages()).isEmpty();
        assertThat(trace.getOutput()).contains("<city>London 8900000</city>");
    }

    /// The editor's Run reads a JSON record longer than is shown of it whole, as a Parquet one is
    /// (design 50 5c; design 42 3c's finding): the document is read to its end, where it was cut
    /// at what the viewer shows and ended in "Unexpected EOF".
    @Test
    void aJsonRecordLongerThanIsShownIsRunWhole() {
        final StringBuilder json = new StringBuilder("{\"people\": [");
        for (int i = 0; i < 5000; i++) {
            json.append(i == 0 ? "" : ", ").append("{\"name\": \"p").append(i).append("\", \"age\": ").append(i)
                    .append('}');
        }
        final byte[] record = json.append("]}").toString().getBytes(StandardCharsets.UTF_8);

        final ShapeshifterTrace trace = streaming(record, 1000)
                .preview(new ShapeshifterPreviewRequest(PEOPLE, null, SourceLocation.builder(42L).build()));

        assertThat(trace.getInput()).hasSize(1000);
        assertThat(trace.getOutput()).contains("<person>p0 is 0</person>", "<person>p4999 is 4999</person>");
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getSeverity).containsOnly("INFO");
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getText).contains(
                "The input shown is the first 1000 bytes of the " + record.length + " the record was run over");
    }

    /// The output of a run over a record is kept to [PreviewRun#OUTPUT_LIMIT], cut where a
    /// character ends, and Run says how much more it wrote.
    @Test
    void anOutputLongerThanIsKeptIsShownInPart() {
        final StringBuilder json = new StringBuilder("{\"people\": [");
        for (int i = 0; i < 60_000; i++) {
            json.append(i == 0 ? "" : ", ").append("{\"name\": \"é").append(i).append("\", \"age\": 1}");
        }
        final byte[] record = json.append("]}").toString().getBytes(StandardCharsets.UTF_8);

        final ShapeshifterTrace trace = streaming(record, 1000)
                .preview(new ShapeshifterPreviewRequest(PEOPLE, null, SourceLocation.builder(42L).build()));

        final int kept = trace.getOutput().getBytes(StandardCharsets.UTF_8).length;
        assertThat(kept).isBetween(PreviewRun.OUTPUT_LIMIT - 3, PreviewRun.OUTPUT_LIMIT);
        assertThat(trace.getOutput()).startsWith("<people>").contains("<person>é0 is 1</person>")
                .doesNotContain(String.valueOf((char) 0xFFFD));
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getText)
                .anyMatch(text -> text.startsWith("The output shown is the first " + kept + " bytes of the ")
                                  && text.endsWith(" the run wrote"));
    }

    /// Wherever in the project Parquet is read, the editor's Run reads the record over its source
    /// (design 50 Q-S5): read below the root as by the document itself.
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aParquetReadBelowTheRootRunsInTheEditorsPreview() throws Exception {
        final ShapeshifterTrace trace = streaming(Files.readAllBytes(CITIES_INPUT))
                .preview(new ShapeshifterPreviewRequest(CITIES_BELOW, null, SourceLocation.builder(42L).build()));

        assertThat(trace.getMessages()).isEmpty();
        assertThat(trace.getOutput()).contains("<city>London 8900000</city>", "<city>Berlin 3700000</city>");
    }

    /// A Parquet record the store can only read once in order is copied where Stroom copies, to no
    /// more than `stroom.shapeshifter.spillLimit`, as an element's parser would copy it.
    ///
    /// @param directory Stroom's temporary directory
    /// @throws Exception when the fixture cannot be read
    @Test
    void aParquetRecordReadInOrderIsCopiedWhereStroomCopies(@TempDir final Path directory) throws Exception {
        final byte[] file = Files.readAllBytes(CITIES_INPUT);
        final ShapeshifterServices services = new ShapeshifterServices(null, null, null, null, null, null, null,
                null, null, null, null, null, null, () -> () -> directory,
                () -> new ShapeshifterConfig(ByteSize.ofBytes(file.length - 1)));

        final ShapeshifterTrace trace = streamingInOrder(file, services)
                .preview(new ShapeshifterPreviewRequest(CITIES, null, SourceLocation.builder(42L).build()));

        // Refused at Stroom's limit, one byte short of the record, by the copy Stroom makes: the
        // project compiled, and is not run
        assertThat(trace.isCompiled()).isTrue();
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getSeverity).contains("ERROR");
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getText)
                .anySatisfy(text -> assertThat(text).contains("read once in order"));
        assertThat(trace.getOutput()).doesNotContain("<city>London 8900000</city>");
    }

    /// A Parquet record run whole is shown no further than the viewer fetches, and Run says so:
    /// the rows are all read, and the browser is not sent the file.
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aParquetRecordRunWholeIsShownInPart() throws Exception {
        final byte[] file = Files.readAllBytes(CITIES_INPUT);

        final ShapeshifterTrace trace = streaming(file, 10)
                .preview(new ShapeshifterPreviewRequest(CITIES, null, SourceLocation.builder(42L).build()));

        assertThat(trace.getInput()).hasSize(10);
        assertThat(trace.getOutput()).contains("<city>London 8900000</city>", "<city>Berlin 3700000</city>");
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getSeverity, ShapeshifterMessage::getText)
                .containsExactly(tuple("INFO", "The input shown is the first 10 bytes of the " + file.length
                                               + " the record was run over"));
    }

    /// A Parquet record run whole is decoded and indexed for the client only as far as it is shown:
    /// a record read whole may be hundreds of megabytes, and its index four bytes to each of its
    /// own, all for the first megabyte to be sent (design 42 2e's review).
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aParquetRecordRunWholeIsDecodedOnlyAsFarAsItIsShown() throws Exception {
        final byte[] file = Files.readAllBytes(CITIES_INPUT);

        try (MockedStatic<ShownText> shownText = mockStatic(ShownText.class, CALLS_REAL_METHODS)) {
            streaming(file, 10)
                    .preview(new ShapeshifterPreviewRequest(CITIES, null, SourceLocation.builder(42L).build()));

            shownText.verify(() -> ShownText.input(argThat(bytes -> bytes.length == 10), any()));
            shownText.verify(() -> ShownText.input(argThat(bytes -> bytes.length == file.length), any()),
                    never());
        }
    }

    /// A record that is no Parquet file says why it cannot be read, and nothing else.
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aRecordThatIsNoParquetFileSaysWhy() throws Exception {
        final byte[] file = Files.readAllBytes(CITIES_INPUT);
        final byte[] first = Arrays.copyOf(file, file.length / 2);

        final ShapeshifterTrace trace = streaming(first)
                .preview(new ShapeshifterPreviewRequest(CITIES, null, SourceLocation.builder(42L).build()));

        assertThat(trace.isCompiled()).isTrue();
        assertThat(trace.getFrames()).isEmpty();
        assertThat(trace.getMessages()).singleElement().satisfies(message -> {
            assertThat(message.getSeverity()).isEqualTo("FATAL");
            assertThat(message.getText())
                    .contains("the content cannot be read as Parquet: the content is not a Parquet file");
        });
    }

    /// The encoding on a reader's call is what it reads by, ahead of what the bytes carry (design 51
    /// M24): UTF-16 the configuration declares as UTF-8 is read as UTF-16.
    ///
    /// @throws Exception when the parser cannot be made or run
    @Test
    void aJsonReadersCallReadsByItsEncodingAheadOfTheBytesOwn() throws Exception {
        assertThat(run(encoded(PEOPLE, "utf-16le"), INPUT.getBytes(StandardCharsets.UTF_16LE)))
                .isEqualTo(run(PEOPLE, INPUT.getBytes(StandardCharsets.UTF_8)));
    }

    /// With no encoding on the call, a json reader reads by the encoding the bytes carry: the one
    /// the configuration declares its input in.
    ///
    /// @throws Exception when the parser cannot be made or run
    @Test
    void aJsonReadersCallReadsByTheBytesOwnEncoding() throws Exception {
        assertThat(run(declaring(PEOPLE, "utf-16le"), INPUT.getBytes(StandardCharsets.UTF_16LE)))
                .isEqualTo(run(PEOPLE, INPUT.getBytes(StandardCharsets.UTF_8)));
    }

    /// With no encoding on the call or declared, a json reader reads a raw input by its byte order
    /// mark.
    ///
    /// @throws Exception when the parser cannot be made or run
    @Test
    void aJsonReadersCallReadsARawInputByItsByteOrderMark() throws Exception {
        assertThat(run(declaring(PEOPLE, "auto"), marked(INPUT)))
                .isEqualTo(run(PEOPLE, INPUT.getBytes(StandardCharsets.UTF_8)));
    }

    /// The encoding on an xml reader's call is what it reads by, ahead of what the bytes carry.
    ///
    /// @throws Exception when the parser cannot be made or run
    @Test
    void anXmlReadersCallReadsByItsEncodingAheadOfTheBytesOwn() throws Exception {
        assertThat(run(encoded(EVENTS, "utf-16le"), EVENTS_INPUT.getBytes(StandardCharsets.UTF_16LE)))
                .isEqualTo(run(EVENTS, EVENTS_INPUT.getBytes(StandardCharsets.UTF_8)));
    }

    /// With no encoding on the call, an xml reader reads by the encoding the bytes carry.
    ///
    /// @throws Exception when the parser cannot be made or run
    @Test
    void anXmlReadersCallReadsByTheBytesOwnEncoding() throws Exception {
        assertThat(run(declaring(EVENTS, "utf-16le"), EVENTS_INPUT.getBytes(StandardCharsets.UTF_16LE)))
                .isEqualTo(run(EVENTS, EVENTS_INPUT.getBytes(StandardCharsets.UTF_8)));
    }

    /// With no encoding on the call or declared, an xml reader reads a raw input by its byte order
    /// mark.
    ///
    /// @throws Exception when the parser cannot be made or run
    @Test
    void anXmlReadersCallReadsARawInputByItsByteOrderMark() throws Exception {
        assertThat(run(declaring(EVENTS, "auto"), marked(EVENTS_INPUT)))
                .isEqualTo(run(EVENTS, EVENTS_INPUT.getBytes(StandardCharsets.UTF_8)));
    }

    /// A Parquet reader's call reads its bytes as they are, whatever encoding the feed declares:
    /// nothing is said but Stroom's copy of them.
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aParquetReadersCallIsNotAskedItsEncoding() throws Exception {
        final LoggingErrorReceiver receiver = new LoggingErrorReceiver();
        final XMLReader parser = parser(CITIES);
        parser.setContentHandler(new EventRecorder());
        parser.setErrorHandler(Ds3Oracle.errorHandler("ShapeshifterParser", receiver));
        final InputSource input = new InputSource(new ByteArrayInputStream(Files.readAllBytes(CITIES_INPUT)));
        input.setEncoding("windows-1252");

        parser.parse(input);

        assertCopiedOnly(receiver);
    }

    // The parser read Parquet's input once in order, so Stroom copied it to seek in (design 51
    // step 1b), which is all that was said
    private static void assertCopiedOnly(final LoggingErrorReceiver receiver) throws IOException {
        assertThat(receiver.getIndicatorsMap().values()).singleElement().asString().contains(
                "INFO: Template 'root' reads its input as parquet, a format that seeks, and its input is read once "
                + "in order: Stroom copied " + Files.size(CITIES_INPUT) + " bytes of it to a temporary file");
    }

    // A configuration whose one reader's call names an encoding
    private static String encoded(final String project, final String encoding) {
        assertThat(project).containsOnlyOnce("{\"call\": {");
        return project.replace("{\"call\": {", "{\"call\": {\"encoding\": \"" + encoding + "\", ");
    }

    // A configuration declaring its input in another encoding
    private static String declaring(final String project, final String encoding) {
        return project.replace("\"encoding\": \"utf-8\"", "\"encoding\": \"" + encoding + "\"");
    }

    // Text in UTF-16, little-endian, behind its byte order mark
    private static byte[] marked(final String text) {
        final byte[] body = text.getBytes(StandardCharsets.UTF_16LE);
        final byte[] marked = new byte[body.length + 2];
        marked[0] = (byte) 0xFF;
        marked[1] = (byte) 0xFE;
        System.arraycopy(body, 0, marked, 2, body.length);
        return marked;
    }

    // A project reading its input as Parquet below its root, declaring no encoding, is run without
    // a sniff, and a head a sniffer would take for UTF-16 is still read as its bytes
    private static void assertBinaryReadNotSniffed(final String project) throws Exception {
        final String undeclared = project.replace(", \"encoding\": \"utf-8\"", "");
        assertThat(undeclared).doesNotContain("encoding");
        final EventRecorder recorder = new EventRecorder();
        final LoggingErrorReceiver receiver = new LoggingErrorReceiver();
        final ShapeshifterReader parser = (ShapeshifterReader) parser(undeclared);
        parser.setContentHandler(recorder);
        parser.setErrorHandler(Ds3Oracle.errorHandler("ShapeshifterParser", receiver));

        parser.parse(new InputSource(new ByteArrayInputStream(Files.readAllBytes(CITIES_INPUT))));

        assertThat(receiver.getIndicatorsMap()).isEmpty();
        assertThat(recorder.events()).contains("characters \"London 8900000\"");
        assertThat(parser.compiled().size()).isEqualTo(1);
        // A head a sniffer would take for UTF-16, as a binary file's zeros between bytes may be
        final byte[] utf16Like = "a\u0000b\u0000c\u0000d\u0000e\u0000f\u0000g\u0000h\u0000"
                .repeat(64).getBytes(StandardCharsets.ISO_8859_1);
        final ShapeshifterReader.Chosen chosen = parser.choose(new ByteArrayInputStream(utf16Like), null);

        assertThat(chosen.project().encoding()).isEqualTo(Encoding.UTF_8);
        assertThat(chosen.project().transcodeFrom()).isNull();
    }

    /// The buffer decides nothing for the levels a reader reads from a record either: lines of JSON
    /// and of XML, each read by its reader and dispatched by path, write the same at every buffer
    /// size their lines fit as they do whole.
    ///
    /// @throws Exception when a run cannot be made
    @Test
    void aReadersLevelsAreTheSameAtEveryBufferSize() throws Exception {
        final Random random = new Random(54_312L);
        final StringBuilder json = new StringBuilder();
        final StringBuilder xml = new StringBuilder();
        int longestJson = 0;
        int longestXml = 0;
        for (int r = 0; r < 40; r++) {
            final String name = "n".repeat(1 + random.nextInt(12));
            final String jsonLine = "{\"people\": [{\"name\": \"" + name + "\"}, {\"name\": \"" + r + "\"}]}\n";
            final String xmlLine = "<Events><Event id=\"" + r + "\"><User>" + name + "</User></Event></Events>\n";
            longestJson = Math.max(longestJson, jsonLine.length());
            longestXml = Math.max(longestXml, xmlLine.length());
            json.append(jsonLine);
            xml.append(xmlLine);
        }
        // Each line read by a reader, and what it reads dispatched by path
        final String lines = """
                {"name": "lines", "version": 5,
                 "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "root", "match": "source",
                   "body": [{"element": {"name": "out", "body": [
                     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
                   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
                   "body": [{"call": {"function": "READER", "select": [{"parts": [{"capture": {"group": 1}}]}],
                             "name": "read"}},
                    {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "read"}}]}, "mode": "read"}}]},
                  {"id": "00000000-0000-0000-0000-000000000003", "name": "item", "mode": "read",
                   "match": {"path": "PATH"},
                   "body": [{"value-of": {"parts": [{"capture": {"label": "FIRST"}}, {"text": ":"},
                                                   {"capture": {"label": "SECOND"}}, {"text": ";"}]}}]}
                 ]}
                """;
        assertSameAtEveryBufferSize(lines.replace("READER", "json").replace("PATH", "people[*]")
                .replace("FIRST", "name").replace("SECOND", "name"), json.toString(), longestJson, "39:39;");
        assertSameAtEveryBufferSize(lines.replace("READER", "xml").replace("PATH", "Event[*]")
                .replace("FIRST", "@id").replace("SECOND", "User"), xml.toString(), longestXml, "39:n");
    }

    // The input run with the project's own large buffer, and at every buffer size from the
    // smallest its lines fit to several times that: the same events and messages, every time
    private static void assertSameAtEveryBufferSize(final String project,
                                                    final String input,
                                                    final int longest,
                                                    final String lastRead) throws Exception {
        final byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        final List<String> whole = run(project, bytes);
        assertThat(whole.getFirst()).as("what the whole run writes").contains(lastRead);
        assertThat(whole.get(1)).as("what the whole run says").isEqualTo("[]");
        for (int bufferSize = longest + 1; bufferSize <= 3 * longest; bufferSize++) {
            assertThat(run(project.replace("\"buffer_size\": 20000", "\"buffer_size\": " + bufferSize), bytes))
                    .as("buffer_size %d", bufferSize).isEqualTo(whole);
        }
    }

    // What a pipeline's parser over a configuration writes from an input, and what it says
    private static List<String> run(final String project, final byte[] input) throws Exception {
        final EventRecorder recorder = new EventRecorder();
        final LoggingErrorReceiver receiver = new LoggingErrorReceiver();
        final XMLReader parser = parser(project);
        parser.setContentHandler(recorder);
        parser.setErrorHandler(Ds3Oracle.errorHandler("ShapeshifterParser", receiver));

        parser.parse(new InputSource(new ByteArrayInputStream(input)));

        return List.of(String.join("", recorder.events()), receiver.getIndicatorsMap().values().toString());
    }

    /// A pipeline's parser over a configuration, compiled against the formats Stroom installs.
    private static XMLReader parser(final String project) {
        return new ShapeshifterParserFactory(ProjectReader.read(project), FunctionRegistry.EMPTY,
                InstalledFormats.REGISTRY).getParser();
    }

    // The service with a record store that answers every location with one record, all shown
    private static ShapeshifterEditorService streaming(final byte[] record) {
        return streaming(record, record.length);
    }

    // The service with a record store that answers every location with one record it can read
    // only once in order, all shown, and the services a preview is given
    @SuppressWarnings("unchecked")
    private static ShapeshifterEditorService streamingInOrder(final byte[] record,
                                                             final ShapeshifterServices services) {
        final StreamSamples samples = mock(StreamSamples.class);
        when(samples.withRecord(any(), any())).thenAnswer(call -> ((Function<SampleSource, Object>)
                call.getArgument(1)).apply(SampleSource.inOrder(new ByteArrayInputStream(record), record.length)));
        return new ShapeshifterEditorService(() -> new StroomFunctionLibrary(Set.of()),
                () -> InstalledFormats.STROOM, () -> samples,
                () -> new UploadedSamples(Optional.empty(), SourceConfig::new), () -> services);
    }

    // The service with a record store that answers every location with one record, of which no
    // more is shown than a number of bytes
    @SuppressWarnings("unchecked")
    private static ShapeshifterEditorService streaming(final byte[] record, final long shownUpTo) {
        final StreamSamples samples = mock(StreamSamples.class);
        when(samples.withRecord(any(), any())).thenAnswer(call -> ((Function<SampleSource, Object>)
                call.getArgument(1)).apply(SampleSource.over(StreamSource.memory(record, 0, record.length),
                shownUpTo)));
        return new ShapeshifterEditorService(() -> new StroomFunctionLibrary(Set.of()),
                () -> InstalledFormats.STROOM, () -> samples,
                () -> new UploadedSamples(Optional.empty(), SourceConfig::new), null);
    }
}
