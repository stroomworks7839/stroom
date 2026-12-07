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
import stroom.pipeline.shared.SourceLocation;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.shared.ShapeshifterMessage;
import stroom.shapeshifter.shared.ShapeshifterPreviewRequest;
import stroom.shapeshifter.shared.ShapeshifterTrace;
import stroom.shapeshifter.shared.ShapeshifterValidation;
import stroom.ui.config.shared.SourceConfig;

import org.junit.jupiter.api.Test;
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
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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
                 {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                   "read": {"format": "json", "route": "people[*]"}, "mode": "people"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "person", "mode": "people", "match": "record",
               "body": [{"element": {"name": "person", "body": [
                 {"value-of": {"parts": [{"capture": {"label": "name"}}, {"text": " is "},
                                         {"capture": {"label": "age"}}]}}]}}]}
             ]}
            """;

    private static final String INPUT = "{\"people\": [{\"name\": \"Ann\", \"age\": 41, \"tier\": \"gold\"},\n"
                                        + "            {\"name\": \"Bob\", \"age\": 7}]}";

    /// A read of `people[*]` and nothing done with what it reads: the document reading its input
    /// into one record template with no body.
    private static final String READ_ALONE = """
            {"name": "people", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                 "read": {"format": "json", "route": "people[*]"}, "mode": "people"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "person", "mode": "people", "match": "record"}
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
                {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                  "read": {"format": "json"}, "mode": "records"}},
                {"text": "</records>\\n"}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
               "match": {"record": {"fields": ["name", "age", "city", "role", "department"]}},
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
                 {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                   "read": {"format": "parquet"}, "mode": "rows"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "city", "mode": "rows", "match": "record",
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
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                 "read": {"format": "parquet"}, "mode": "rows"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "city", "mode": "rows", "match": "record",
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
                 {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                   "read": {"format": "xml", "route": "Event[*]"}, "mode": "events"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "event", "mode": "events", "match": "record",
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

    private final ShapeshifterResourceImpl resource = new ShapeshifterResourceImpl(
            null, null, () -> new StroomFunctionLibrary(Set.of()), () -> InstalledFormats.STROOM, () -> {
        throw new IllegalStateException("no stream store here");
    }, () -> new UploadedSamples(Optional.empty(), SourceConfig::new));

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

    /// A read of JSON with nothing done with what it reads (design 42 §9c, F3, design 50 §15):
    /// each record is a frame placed where it lies in the sample, which is what the sample page
    /// marks.
    @Test
    void aJsonReadAloneIsPlacedWhereItsRecordsLie() {
        final ShapeshifterTrace trace = resource.preview(new ShapeshifterPreviewRequest(READ_ALONE, INPUT));

        assertThat(trace.isCompiled()).as(trace.getMessages().toString()).isTrue();
        assertThat(trace.getMessages()).isEmpty();
        final String ann = "{\"name\": \"Ann\", \"age\": 41, \"tier\": \"gold\"}";
        final String bob = "{\"name\": \"Bob\", \"age\": 7}";
        assertThat(trace.getFrames())
                .extracting(ShapeshifterTrace.Frame::getInputOffset, ShapeshifterTrace.Frame::getInputLength)
                .containsExactly(tuple((long) INPUT.indexOf(ann), ann.length()),
                        tuple((long) INPUT.indexOf(bob), bob.length()));
    }

    /// A sample the reader cannot read says so in the preview's messages, for the sample page to
    /// show: the records before the fault are read, and none after it.
    @Test
    void aJsonReadOfASampleThatIsNoJsonSaysWhy() {
        final String broken = "{\"people\": [{\"name\": \"Ann\"}, {\"name\": ]}";
        final ShapeshifterTrace trace = resource.preview(new ShapeshifterPreviewRequest(READ_ALONE, broken));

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

        final ShapeshifterTrace asWritten = resource.preview(new ShapeshifterPreviewRequest(
                Files.readString(fixture.resolve("project.json"), StandardCharsets.UTF_8), input));
        final ShapeshifterTrace asBuilt = resource.preview(new ShapeshifterPreviewRequest(AS_THE_EDITOR_WRITES_IT,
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
        assertSpilledOnly(receiver);
    }

    /// The editor's validate compiles a parquet template, with nothing to say about it.
    @Test
    void aParquetTemplateValidatesInTheEditor() {
        final ShapeshifterValidation validation = resource.validate(CITIES);

        assertThat(validation.isValid()).as(validation.getMessages().toString()).isTrue();
        assertThat(validation.getMessages()).isEmpty();
    }

    /// A Parquet stream reaches the parser as its bytes, whatever encoding the feed declares,
    /// which means nothing to them: nothing is said about it but its spill.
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

        assertSpilledOnly(receiver);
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
    /// reads the sample's records, each a frame placed where it lies, since its group 0 is its own
    /// bytes (X5).
    @Test
    void anXmlTemplateValidatesAndRunsInTheEditor() {
        final ShapeshifterValidation validation = resource.validate(EVENTS);
        final ShapeshifterTrace trace = resource.preview(new ShapeshifterPreviewRequest(EVENTS, EVENTS_INPUT));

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
        final String undeclared = CITIES_BELOW.replace(", \"encoding\": \"utf-8\"", "");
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
                   "body": [{"element": {"name": "items", "body": [{"apply-templates": {
                     "select": {"parts": [{"capture": {"group": 0}}]},
                     "read": {"format": "json", "route": "items[*]"}, "mode": "items"}}]}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "item", "mode": "items",
                   "match": {"record": {"fields": ["v"]}},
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
        final ShapeshifterTrace trace = streaming(new StreamSamples.Sample(Files.readAllBytes(CITIES_INPUT), false))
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

        final ShapeshifterTrace trace = streaming(new StreamSamples.Sample(Files.readAllBytes(CITIES_INPUT), false))
                .preview(new ShapeshifterPreviewRequest(utf16, null, SourceLocation.builder(42L).build()));

        assertThat(trace.getMessages()).isEmpty();
        assertThat(trace.getOutput()).contains("<city>London 8900000</city>");
    }

    /// The editor's Run asks for a Parquet stream's record whole, since it is read from its end,
    /// wherever in the project it is read, and a JSON one's no further than the viewer shows.
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void theEditorsRunReadsAParquetRecordWhole() throws Exception {
        final StreamSamples samples = mock(StreamSamples.class);
        when(samples.read(any(), anyBoolean())).thenReturn(
                new StreamSamples.Sample(Files.readAllBytes(CITIES_INPUT), false));
        final ShapeshifterResourceImpl streaming = new ShapeshifterResourceImpl(null, null,
                () -> new StroomFunctionLibrary(Set.of()), () -> InstalledFormats.STROOM, () -> samples,
                () -> new UploadedSamples(Optional.empty(), SourceConfig::new));
        final SourceLocation location = SourceLocation.builder(42L).build();

        streaming.preview(new ShapeshifterPreviewRequest(CITIES, null, location));
        streaming.preview(new ShapeshifterPreviewRequest(PEOPLE, null, location));
        // Read below the root, as the document reading it itself is (design 50 Q-S5)
        streaming.preview(new ShapeshifterPreviewRequest(CITIES_BELOW, null, location));

        verify(samples, times(2)).read(location, true);
        verify(samples).read(location, false);
    }

    /// A Parquet record run whole is shown no further than the viewer fetches, and Run says so:
    /// the rows are all read, and the browser is not sent the file.
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aParquetRecordRunWholeIsShownInPart() throws Exception {
        final byte[] file = Files.readAllBytes(CITIES_INPUT);

        final ShapeshifterTrace trace = streaming(new StreamSamples.Sample(file, false, 10))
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
            streaming(new StreamSamples.Sample(file, false, 10))
                    .preview(new ShapeshifterPreviewRequest(CITIES, null, SourceLocation.builder(42L).build()));

            shownText.verify(() -> ShownText.input(argThat(bytes -> bytes.length == 10), any()));
            shownText.verify(() -> ShownText.input(argThat(bytes -> bytes.length == file.length), any()),
                    never());
        }
    }

    /// A stream sample cut short, which a Parquet file read from its footer cannot be read from,
    /// says both: that it is cut short, and why it cannot be read.
    ///
    /// @throws Exception when the fixture cannot be read
    @Test
    void aParquetStreamSampleCutShortSaysWhy() throws Exception {
        final byte[] file = Files.readAllBytes(CITIES_INPUT);
        final byte[] first = Arrays.copyOf(file, file.length / 2);

        final ShapeshifterTrace trace = streaming(new StreamSamples.Sample(first, true))
                .preview(new ShapeshifterPreviewRequest(CITIES, null, SourceLocation.builder(42L).build()));

        assertThat(trace.isCompiled()).isTrue();
        assertThat(trace.getFrames()).isEmpty();
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getSeverity)
                .containsExactly("WARNING", "FATAL");
        assertThat(trace.getMessages()).extracting(ShapeshifterMessage::getText)
                .satisfiesExactly(
                        warning -> assertThat(warning).isEqualTo("The sample is the first " + first.length
                                                                 + " bytes of the record, which holds more"),
                        fatal -> assertThat(fatal).contains(
                                "the content cannot be read as Parquet: the content is not a Parquet file"));
    }

    // The parser read Parquet's input once in order, so it was copied to seek in (design 50 S4),
    // which is all that was said
    private static void assertSpilledOnly(final LoggingErrorReceiver receiver) throws IOException {
        assertThat(receiver.getIndicatorsMap().values()).singleElement().asString().contains(
                "INFO: The parquet format seeks, and its input is read once in order: " + Files.size(CITIES_INPUT)
                + " bytes were copied to a temporary file for it");
    }

    /// A pipeline's parser over a configuration, compiled against the formats Stroom installs.
    private static XMLReader parser(final String project) {
        return new ShapeshifterParserFactory(ProjectReader.read(project), FunctionRegistry.EMPTY,
                InstalledFormats.REGISTRY).getParser();
    }

    private static ShapeshifterResourceImpl streaming(final StreamSamples.Sample sample) {
        final StreamSamples samples = mock(StreamSamples.class);
        when(samples.read(any(), anyBoolean())).thenReturn(sample);
        return new ShapeshifterResourceImpl(null, null, () -> new StroomFunctionLibrary(Set.of()),
                () -> InstalledFormats.STROOM, () -> samples,
                () -> new UploadedSamples(Optional.empty(), SourceConfig::new));
    }
}
