/*
 * Copyright 2016-2026 Crown Copyright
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

package stroom.shapeshifter.pipeline.run;

import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.pipeline.InstalledFormats;
import stroom.shapeshifter.pipeline.StoredPart;
import stroom.shapeshifter.pipeline.TestParquetRead;
import stroom.shapeshifter.pipeline.locate.AskedLocator;
import stroom.shapeshifter.pipeline.locate.InputLocations;
import stroom.shapeshifter.pipeline.locate.LineIndex;
import stroom.util.io.PreviewInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.Locator;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/// Phase 0 of design 21: the module exists and sees both sides. And design 50 5b: a part of
/// Stroom's store reaches the engine as a source it can seek in, where the processor hands it over
/// as stored and the project reads a binary format.
class TestShapeshifterReader {

    /// Each character written out, through a window of four bytes.
    private static final String CHARACTERS = """
            {"name": "characters", "version": 5,
             "source": {"buffer_size": 4, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "c"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "c", "mode": "c",
               "match": {"regex": {"pattern": "."}},
               "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}]}
            """;

    private static final String MINIMAL = """
            {"name": "phase0", "version": 3,
             "source": {"buffer_size": 20000, "ignore_errors": true, "encoding": "auto"},
             "templates": []}
            """;

    /// The document reading its input as Parquet, each row written as an element.
    private static final String ELEMENTS = """
            {"name": "parquet_elements", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"element": {"name": "cities", "body": [
                 {"call": {"function": "parquet", "select": [{"parts": [{"capture": {"group": 0}}]}],
                           "name": "events"}},
                 {"apply-templates": {
                 "select": {"parts": [{"capture": {"var_id": "events"}}]}, "mode": "rows"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "parquet_row", "mode": "rows",
               "match": "path",
               "body": [{"element": {"name": "city", "body": [
                 {"value-of": {"parts": [{"capture": {"label": "city"}}]}}]}}]}]}
            """;

    /// Each line written as an element by a regex root, and a Parquet read below it, in a mode
    /// nothing dispatches to, which makes the project one that reads a binary format (Q-S5).
    // A record's `n` written
    private static final String N = "{\"value-of\": {\"parts\": [{\"capture\": {\"label\": \"n\"}}]}}";

    // A name that only a grouping sets, read outside one: a compile warning
    private static final String GROUP_KEY = "{\"value-of\": {\"parts\": [{\"function\": {\"name\": \"groupKey\"}}]}}";

    // Each word an element, in the encoding named: a space or newline between them eaten
    private static final String WORDS = """
            {"name": "words", "version": 5,
             "source": {"buffer_size": 64, "ignore_errors": false, "encoding": "ENCODING"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"element": {"name": "words", "body": [{"apply-templates": {
                 "select": {"parts": [{"capture": {"group": 0}}]}, "mode": "word"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "word", "mode": "word",
               "match": {"regex": {"pattern": "[^ \\n]+"}},
               "body": [{"element": {"name": "w", "body": [
                 {"value-of": {"parts": [{"capture": {"group": 0}}]}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "gap", "mode": "word",
               "match": {"regex": {"pattern": "[ \\n]"}}, "body": []}]}
            """;

    // A document that reads its input as JSON, READS standing for its reads, each record's `n` an
    // element
    private static final String RECORDS = """
            {"name": "records", "version": 5,
             "source": {"buffer_size": 16, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"element": {"name": "records", "body": [READS]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
               "match": "path", "body": [{"element": {"name": "r", "body": [
                 {"value-of": {"parts": [{"capture": {"label": "n"}}]}}]}}]}]}
            """;

    // A call of the input as JSON, its events bound to `name`, and their dispatch
    private static String read(final String name) {
        return "{\"call\": {\"function\": \"json\", \"select\": [{\"parts\": [{\"capture\": {\"group\": 0}}]}],"
               + " \"name\": \"" + name + "\"}}, {\"apply-templates\": {\"select\": {\"parts\": [{\"capture\":"
               + " {\"var_id\": \"" + name + "\"}}]}, \"mode\": \"records\"}}";
    }

    // Read twice, and so seeking in its input
    private static final String RECORDS_TWICE = RECORDS.replace("READS", read("events") + ", " + read("again"));

    // Read once, in order
    private static final String RECORDS_ONCE = RECORDS.replace("READS", read("events"));

    private static final String LINES = """
            {"name": "lines", "version": 5,
             "source": {"buffer_size": 64, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"element": {"name": "lines", "body": [{"apply-templates": {
                 "select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
               "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
               "body": [{"element": {"name": "line", "body": [
                 {"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "file", "mode": "never", "match": "all",
               "body": [{"call": {"function": "parquet", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                  "name": "events"}},
                        {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                 "mode": "rows"}}]}]}
            """;

    /// Each line written as an element, read once in order.
    private static final String TEXT_LINES = """
            {"name": "lines", "version": 5,
             "source": {"buffer_size": 64, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"element": {"name": "lines", "body": [{"apply-templates": {
                 "select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
               "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
               "body": [{"element": {"name": "line", "body": [
                 {"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]}]}
            """;

    @Test
    void theFactoryCompilesOnceAndTheParserIsAnXmlReader() {
        final Project project = ProjectReader.read(MINIMAL);
        final XMLReader reader = new ShapeshifterParserFactory(project).getParser();

        assertThat(reader).isInstanceOf(ShapeshifterReader.class);
        final DefaultHandler handler = new DefaultHandler();
        reader.setContentHandler(handler);
        assertThat(reader.getContentHandler()).isSameAs(handler);
    }

    /// Parquet read by the document seeks in its input: over a stored part, previewed as the
    /// processor previews it, the part is read where it lies, and the parser, given no place to
    /// copy to, needs none.
    @Test
    void aBinaryReadOfAStoredPartReadsItWhereItLies() throws IOException, SAXException {
        final StoredPart part = new StoredPart(Files.readAllBytes(TestParquetRead.CITIES.resolve("input.bin")), true);

        final Parsed parsed = parse(TestParquetRead.ROOT, previewed(part));

        assertThat(parsed.messages()).isEmpty();
        assertThat(parsed.output()).isEqualTo(Files.readString(
                TestParquetRead.CITIES.resolve("example_output.xml"), StandardCharsets.UTF_8));
        assertThat(part.seeks).isPositive();
    }

    /// A binary read that writes events reads the part where it lies as one that writes text does.
    @Test
    void aBinaryReadWritingEventsOfAStoredPartReadsItWhereItLies() throws IOException, SAXException {
        final StoredPart part = new StoredPart(Files.readAllBytes(TestParquetRead.CITIES.resolve("input.bin")), true);

        final Parsed parsed = parse(ELEMENTS, previewed(part));

        assertThat(parsed.messages()).isEmpty();
        assertThat(parsed.output())
                .startsWith("<cities><city>London</city><city>Paris</city><city>Berlin</city>")
                .endsWith("</city></cities>");
        assertThat(part.seeks).isPositive();
    }

    /// The same bytes in a stream that cannot seek are read once in order, and must be copied to a
    /// file to be sought in: given no place to copy to, the parser does not run the project, and
    /// says why (design 51 step 1b).
    @Test
    void aBinaryReadOfAnInputReadInOrderMustCopyIt() throws IOException, SAXException {
        final byte[] bytes = Files.readAllBytes(TestParquetRead.CITIES.resolve("input.bin"));

        final Parsed overStream = parse(TestParquetRead.ROOT, previewed(new ByteArrayInputStream(bytes)));
        final Parsed overPartInOrder = parse(TestParquetRead.ROOT, previewed(new StoredPart(bytes, false)));

        for (final Parsed parsed : List.of(overStream, overPartInOrder)) {
            assertThat(parsed.output()).isEmpty();
            assertThat(parsed.messages()).containsExactly("Error\tTemplate 'source' reads its input as parquet, a "
                    + "format that seeks, and its input, read once in order, cannot be copied to a temporary file, "
                    + "as there is no temporary directory: it is not read");
        }
    }

    /// Given a place, the parser copies an input read in order to a file for a project that seeks
    /// in it, says so in Stroom's words, hands the run the file, which writes the golden, and
    /// deletes it after (design 51 step 1b): the engine copies nothing.
    @Test
    void aBinaryReadOfAnInputReadInOrderIsCopiedByTheParser(@TempDir final Path directory)
            throws IOException, SAXException {
        final byte[] bytes = Files.readAllBytes(TestParquetRead.CITIES.resolve("input.bin"));

        final Parsed parsed = parse(TestParquetRead.ROOT,
                new InputSource(previewed(new ByteArrayInputStream(bytes))), placed(directory, bytes.length));

        assertThat(parsed.messages()).containsExactly("Warning\tTemplate 'source' reads its input as parquet, a "
                + "format that seeks, and its input is read once in order: Stroom copied " + bytes.length
                + " bytes of it to a temporary file");
        assertThat(parsed.output()).isEqualTo(Files.readString(
                TestParquetRead.CITIES.resolve("example_output.xml"), StandardCharsets.UTF_8));
        assertThat(files(directory)).isEmpty();
    }

    /// An input past the bound is not copied: the project is not run, an ERROR says why, the
    /// document handed on is empty, and nothing is left behind.
    @Test
    void anInputReadInOrderPastTheBoundIsNotRun(@TempDir final Path directory) throws IOException, SAXException {
        final byte[] bytes = Files.readAllBytes(TestParquetRead.CITIES.resolve("input.bin"));
        final List<String> events = new ArrayList<>();

        final Parsed parsed = parse(TestParquetRead.ROOT,
                new InputSource(previewed(new ByteArrayInputStream(bytes))), placed(directory, bytes.length - 1),
                events);

        assertThat(parsed.output()).isEmpty();
        assertThat(parsed.messages()).singleElement().asString()
                .startsWith("Error\tTemplate 'source' reads its input as parquet")
                .endsWith("is more than " + (bytes.length - 1) + " bytes, the most copied to a temporary file for "
                          + "what seeks: it is not read");
        assertThat(events).containsExactly("startDocument", "endDocument");
        assertThat(files(directory)).isEmpty();
    }

    /// A reader element's characters reach the parser as UTF-8 and are read as UTF-8 whatever the
    /// configuration declares (design 50's fault A); copied for a project that seeks, they are the
    /// same bytes, read the same way (design 51 M25).
    @Test
    void aReaderElementsCharactersCopiedForAProjectThatSeeksAreReadAsUtf8(@TempDir final Path directory)
            throws IOException, SAXException {
        final String text = "{\"n\":\"café\"}";

        final Parsed parsed = parse(twice("iso-8859-1", N), new InputSource(new StringReader(text)),
                placed(directory, 1024));

        assertThat(parsed.output()).isEqualTo("cafécafé");
        assertThat(parsed.messages()).containsExactly("Warning\tTemplate 'source' does more with its input than "
                + "read it once, and its input is read once in order: Stroom copied "
                + text.getBytes(StandardCharsets.UTF_8).length + " bytes of it to a temporary file");
        assertThat(files(directory)).isEmpty();
    }

    /// A text run is handed a stored part where it lies (design 51 step 1e): sought once to its
    /// start, the encoding having been sniffed from its head, and then read in order, every byte
    /// once, the line index counting what the run reads rather than reading the part again.
    @Test
    void aTextRunOfAStoredPartReadsItInOrderOnce() throws IOException, SAXException {
        final String text = "a run read in order, a byte at a time";
        final StoredPart part = new StoredPart(text.getBytes(StandardCharsets.UTF_8), true);

        final Parsed parsed = parse(CHARACTERS, previewed(part));

        assertThat(parsed.messages()).isEmpty();
        assertThat(parsed.output()).isEqualTo(text);
        assertThat(part.seeks).isEqualTo(1);
        assertThat(part.read).isEqualTo(text.length() + part.readBeforeSeek);
    }

    /// A text root with a binary read below it reads a stored part through the window, in order,
    /// sought once to its start, and its events are located on the lines they are on (5b's review,
    /// design 51 step 1e).
    @Test
    void aTextRootWithABinaryReadBelowItKeepsItsLines() throws IOException, SAXException {
        final StoredPart part = new StoredPart("first\nsecond\nthird\n".getBytes(StandardCharsets.UTF_8), true);
        final List<Integer> lines = new ArrayList<>();

        final ShapeshifterReader reader = reader(LINES);
        reader.setContentHandler(new DefaultHandler() {
            private Locator locator;

            @Override
            public void setDocumentLocator(final Locator locator) {
                this.locator = locator;
            }

            @Override
            public void startElement(final String uri, final String local, final String name,
                                     final Attributes attributes) {
                if (local.equals("line")) {
                    lines.add(locator.getLineNumber());
                }
            }
        });
        reader.parse(new InputSource(previewed(part)));

        assertThat(lines).containsExactly(1, 2, 3);
        assertThat(part.seeks).isEqualTo(1);
    }

    /// A part whose length the store cannot say is read in order, as before 5b.
    @Test
    void aPartWhoseLengthCannotBeReadIsReadInOrder() {
        final StoredPart part = new StoredPart("bytes".getBytes(StandardCharsets.UTF_8), true);
        part.sizeFails = true;

        assertThat(ShapeshifterReader.storedPart(new PreviewInputStream(part))).isEmpty();
    }

    /// Only the processor's preview straight over a segment stream that seeks is a stored part.
    @Test
    void onlyAPreviewOfASegmentStreamThatSeeksIsAStoredPart() {
        final byte[] bytes = "bytes".getBytes(StandardCharsets.UTF_8);

        assertThat(ShapeshifterReader.storedPart(null)).isEmpty();
        assertThat(ShapeshifterReader.storedPart(new StoredPart(bytes, true))).isEmpty();
        assertThat(ShapeshifterReader.storedPart(new PreviewInputStream(new ByteArrayInputStream(bytes))))
                .isEmpty();
        assertThat(ShapeshifterReader.storedPart(new PreviewInputStream(new StoredPart(bytes, false)))).isEmpty();
        assertThat(ShapeshifterReader.storedPart(new PreviewInputStream(new StoredPart(bytes, true))))
                .hasValueSatisfying(source -> assertThat(source.length()).isEqualTo(bytes.length));
    }

    // The input previewed as the processor previews a part before it hands it to the pipeline
    private static PreviewInputStream previewed(final InputStream input) throws IOException {
        final PreviewInputStream preview = new PreviewInputStream(input);
        preview.previewAsString(100, "UTF-8");
        return preview;
    }

    /// A project that seeks and compiles with a warning says the warning before the refusal to
    /// copy, as its run would have said it first (design 51 step 1b's review).
    @Test
    void aProjectNotRunForWantOfACopySaysItsWarningsFirst() throws IOException, SAXException {
        final Parsed parsed = parse(twice("utf-8", GROUP_KEY),
                new InputSource(previewed(new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8)))),
                type -> null);

        assertThat(parsed.messages()).hasSize(2);
        assertThat(parsed.messages().get(0)).startsWith("Warning\tTemplate 'record' reads groupKey");
        assertThat(parsed.messages().get(1)).startsWith("Error\tTemplate 'source' does more with its input")
                .endsWith("as there is no temporary directory: it is not read");
    }

    /// An input that fails as it is copied is a FATAL in the run's own words, the document handed
    /// on is empty, and what was copied is gone (design 51 step 1b's review).
    @Test
    void anInputThatFailsAsItIsCopiedIsAFatalAndAnEmptyDocument(@TempDir final Path directory)
            throws IOException, SAXException {
        final InputStream failing = new InputStream() {
            private int given;

            @Override
            public int read() throws IOException {
                if (given < 100_000) {
                    given++;
                    return ' ';
                }
                throw new IOException("The input broke");
            }
        };
        final List<String> events = new ArrayList<>();

        final Parsed parsed = parse(twice("utf-8", N), new InputSource(failing), placed(directory, 1_000_000),
                events);

        assertThat(parsed.output()).isEmpty();
        assertThat(parsed.messages())
                .containsExactly("Fatal\tReading the input failed: java.io.IOException: The input broke");
        assertThat(events).containsExactly("startDocument", "endDocument");
        assertThat(files(directory)).isEmpty();
    }

    /// A parser outside Stroom, given no services, copies an input a project seeks in to the JDK's
    /// temporary directory, as Stroom's parser copies to its own (design 51 step 1c).
    @Test
    void aParserGivenNoServicesCopiesToTheJdksTemporaryDirectory() throws IOException, SAXException {
        final Parsed parsed = parse(twice("utf-8", N),
                new InputSource(previewed(new ByteArrayInputStream("{\"n\":1}".getBytes(StandardCharsets.UTF_8)))),
                null);

        assertThat(parsed.output()).isEqualTo("11");
        assertThat(parsed.messages()).singleElement().asString().endsWith("Stroom copied 7 bytes of it to a "
                                                                          + "temporary file");
    }

    /// An event is located at the line and column its match began, the column counting characters
    /// of the run's encoding (design 51 M22, step 1d): past "café" is the ninth character, though in
    /// UTF-8 it is the tenth byte. A UTF-16 input, which the run reads as the UTF-8 it transcodes
    /// it to, is located the same, where it was once counted in bytes no line of it ends in.
    @Test
    void anEventIsLocatedInCharactersOfTheRunsEncoding() throws IOException, SAXException {
        final String text = "ab café x\nde f";
        for (final String encoding : List.of("utf-8", "windows-1252", "utf-16le", "utf-16be")) {
            final List<String> located = located(WORDS.replace("ENCODING", encoding),
                    new InputSource(new ByteArrayInputStream(text.getBytes(Charset.forName(encoding)))), null);

            assertThat(located).as(encoding).containsExactly("ab 1:1", "café 1:4", "x 1:9", "de 2:1", "f 2:4");
        }
    }

    /// A project that seeks is run over Stroom's copy of an input read once in order, and its
    /// records are located from the copy, which the index reads for itself: the copy is not counted
    /// as it is made (design 51 step 1d).
    @Test
    void recordsReadFromStroomsCopyAreLocated(@TempDir final Path directory) throws IOException, SAXException {
        final byte[] input = "{\"n\":1} {\"n\":2}\n{\"n\":3}".getBytes(StandardCharsets.UTF_8);
        final List<String> messages = new ArrayList<>();

        final List<String> located = located(RECORDS_TWICE,
                new InputSource(previewed(new ByteArrayInputStream(input))), placed(directory, 1024), messages);

        assertThat(located).containsExactly("1 1:1", "2 1:9", "3 2:1", "1 1:1", "2 1:9", "3 2:1");
        assertThat(messages).singleElement().asString().contains("Stroom copied " + input.length + " bytes");
        assertThat(files(directory)).isEmpty();
    }

    /// A stream root over UTF-16, which the engine reads as stored and does not transcode, is run
    /// over Stroom's copy where it seeks, not refused (design 51 step 1d review). JSON read in
    /// another encoding than UTF-8 has no byte offsets to place a record by (`JsonRecords`), so its
    /// records have no position, where it seeks and where it reads its input once alike.
    @Test
    void aStreamRootOverUtf16IsRunOverTheCopy(@TempDir final Path directory) throws IOException, SAXException {
        final byte[] input = "{\"n\":1} {\"n\":2}\n{\"n\":3}".getBytes(StandardCharsets.UTF_16LE);
        final List<String> messages = new ArrayList<>();

        final List<String> twice = located(RECORDS_TWICE.replace("utf-8", "utf-16le"),
                new InputSource(previewed(new ByteArrayInputStream(input))), placed(directory, 1024), messages);
        final List<String> once = located(RECORDS_ONCE.replace("utf-8", "utf-16le"),
                new InputSource(new ByteArrayInputStream(input)), null);

        assertThat(twice).containsExactly("1 -1:-1", "2 -1:-1", "3 -1:-1", "1 -1:-1", "2 -1:-1", "3 -1:-1");
        assertThat(messages).singleElement().asString().contains("Stroom copied " + input.length + " bytes");
        assertThat(once).containsExactly("1 -1:-1", "2 -1:-1", "3 -1:-1");
    }

    /// A match nested in a group of its parent's is located where the group lies in the input, not
    /// at the parent's start: each word of a line's second field is at its own column (design 53
    /// step 1b's review: an untraced run copies its groups, and must still place them).
    @Test
    void aMatchWithinAGroupIsLocatedWhereTheGroupLies() throws IOException, SAXException {
        final String fields = """
                {"name": "fields", "version": 5,
                 "source": {"buffer_size": 64, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"element": {"name": "lines", "body": [{"apply-templates": {
                     "select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
                   "match": {"regex": {"pattern": "(\\\\w+),([^\\n]*)\\n"}},
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 2}}]}, "mode": "word"}}]},
                  {"id": "00000000-0000-0000-0000-000000000003", "name": "word", "mode": "word",
                   "match": {"regex": {"pattern": "[^ ]+"}},
                   "body": [{"element": {"name": "w", "body": [
                     {"value-of": {"parts": [{"capture": {"group": 0}}]}}]}}]},
                  {"id": "00000000-0000-0000-0000-000000000004", "name": "gap", "mode": "word",
                   "match": {"regex": {"pattern": " "}}, "body": []}]}
                """;

        final List<String> located = located(fields,
                new InputSource(new ByteArrayInputStream("a,bc de\nfgh,i\n".getBytes(StandardCharsets.UTF_8))),
                null);

        assertThat(located).containsExactly("bc 1:3", "de 1:6", "i 2:5");
    }

    /// The encoding is sniffed from as much of the input as the sniffer looks at, not from what one
    /// read returns: Stroom's processor hands the parser a stream it has previewed, whose first read
    /// returns the preview alone (design 53 S1-6). The parser buffers a stream that cannot be marked,
    /// and the buffer reads on while more is available, so a Latin-1 byte past the preview is seen.
    @Test
    void theSniffSeesPastStroomsPreview() throws IOException, SAXException {
        final byte[] input = ("ab ".repeat(100) + "caf" + (char) 0xE9 + "\n").getBytes(StandardCharsets.ISO_8859_1);
        final List<String> messages = new ArrayList<>();

        located(WORDS.replace("ENCODING", "auto"), new InputSource(previewed(new ByteArrayInputStream(input))),
                null, messages);

        assertThat(messages).singleElement().asString().startsWith("Warning -1:-1\tThe input is not UTF-8")
                .contains("offset 303");
    }

    /// A message said in a match's body is reported at the line and column the match began, as its
    /// events are (design 53 W3): the engine says its messages after the events, by which time the
    /// match has long closed, so the reader places each as it is said.
    @Test
    void aMessageSaidInABodyIsReportedWhereItsMatchBegan() throws IOException, SAXException {
        final String warns = WORDS.replace("ENCODING", "utf-8").replace("""
                "body": [{"element": {"name": "w", "body": [""", """
                "body": [{"emit-error": {"severity": "warning", "message": {"parts": [{"text": "a word"}]}}},
                         {"element": {"name": "w", "body": [""");
        final List<String> messages = new ArrayList<>();

        final List<String> located = located(warns,
                new InputSource(new ByteArrayInputStream("ab cd\nef".getBytes(StandardCharsets.UTF_8))), null,
                messages);

        assertThat(located).containsExactly("ab 1:1", "cd 1:4", "ef 2:1");
        assertThat(messages).containsExactly("Warning 1:1\ta word", "Warning 1:4\ta word", "Warning 2:1\ta word");
    }

    /// An eater opens no frame, so what its body says is placed where the eater matched, not where
    /// the match it lies within began.
    @Test
    void aMessageSaidInAnEatersBodyIsReportedWhereTheEaterMatched() throws IOException, SAXException {
        final String eats = WORDS.replace("ENCODING", "utf-8").replace("""
                "match": {"regex": {"pattern": "[ \\n]"}}, "body": []}]}""", """
                "match": {"regex": {"pattern": "[ \\n]"}}, "consume": true,
                 "body": [{"emit-error": {"severity": "warning", "message": {"parts": [{"text": "a gap"}]}}}]}]}""");
        assertThat(eats).contains("\"consume\": true");
        final List<String> messages = new ArrayList<>();

        located(eats, new InputSource(new ByteArrayInputStream("ab cd\nef".getBytes(StandardCharsets.UTF_8))), null,
                messages);

        assertThat(messages).containsExactly("Warning 1:3\ta gap", "Warning 1:6\ta gap");
    }

    /// A byte order mark opening the input is no column: the first word after it, which the engine
    /// matches without the mark, is at the first.
    @Test
    void aByteOrderMarkIsNoColumn() throws IOException, SAXException {
        for (final String encoding : List.of("utf-8", "utf-16le")) {
            final byte[] input = "\uFEFFab cd\nef".getBytes(Charset.forName(encoding));

            final List<String> located = located(WORDS.replace("ENCODING", encoding),
                    new InputSource(new ByteArrayInputStream(input)), null);

            assertThat(located).as(encoding).containsExactly("ab 1:1", "cd 1:4", "ef 2:1");
        }
    }

    // Each element's text, at the line and column the locator gave when it started
    private static List<String> located(final String project, final InputSource input, final Services services)
            throws IOException, SAXException {
        return located(project, input, services, new ArrayList<>());
    }

    private static List<String> located(final String project,
                                        final InputSource input,
                                        final Services services,
                                        final List<String> messages) throws IOException, SAXException {
        final ShapeshifterReader reader = new ShapeshifterReader(new CompiledProjects(
                ProjectReader.read(project), FunctionRegistry.EMPTY, InstalledFormats.REGISTRY));
        reader.setServices(services == null ? type -> null : services);
        final List<String> located = new ArrayList<>();
        reader.setContentHandler(new DefaultHandler() {
            private Locator locator;
            private String at;
            private StringBuilder text;

            @Override
            public void setDocumentLocator(final Locator locator) {
                this.locator = locator;
            }

            @Override
            public void startElement(final String uri, final String local, final String name,
                                     final Attributes attributes) {
                at = locator.getLineNumber() + ":" + locator.getColumnNumber();
                text = new StringBuilder();
            }

            @Override
            public void characters(final char[] chars, final int start, final int length) {
                if (text != null) {
                    text.append(chars, start, length);
                }
            }

            @Override
            public void endElement(final String uri, final String local, final String name) {
                if (text != null) {
                    located.add(text + " " + at);
                    text = null;
                }
            }
        });
        reader.setErrorHandler(new DefaultHandler() {
            @Override
            public void warning(final SAXParseException exception) {
                messages.add("Warning " + exception.getLineNumber() + ":" + exception.getColumnNumber() + "\t"
                        + exception.getMessage());
            }

            @Override
            public void error(final SAXParseException exception) {
                messages.add("Error " + exception.getLineNumber() + ":" + exception.getColumnNumber() + "\t"
                        + exception.getMessage());
            }

            @Override
            public void fatalError(final SAXParseException exception) {
                messages.add("Fatal " + exception.getLineNumber() + ":" + exception.getColumnNumber() + "\t"
                        + exception.getMessage());
            }
        });
        reader.parse(input);
        return located;
    }

    // A document that reads its input as JSON twice, and so seeks in it, in the encoding given,
    // writing each record with the instruction given
    private static String twice(final String encoding, final String record) {
        return """
                {"name": "twice", "version": 5,
                 "source": {"buffer_size": 16, "ignore_errors": false, "encoding": "ENCODING"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [TWICE]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
                   "match": "path", "body": [RECORD]}]}
                """.replace("TWICE", read("events") + ", " + read("again")).replace("ENCODING", encoding)
                .replace("RECORD", record);
    }

    // A parse of the input under the project, given no place to copy to
    private static Parsed parse(final String project, final PreviewInputStream input)
            throws IOException, SAXException {
        return parse(project, new InputSource(input), type -> null);
    }

    private static Parsed parse(final String project, final InputSource input, final Services services)
            throws IOException, SAXException {
        return parse(project, input, services, new ArrayList<>());
    }

    // A parse of the input under the project, with the services given, or the parser's own where
    // they are null, the document's start and end kept in the events
    private static Parsed parse(final String project,
                                final InputSource input,
                                final Services services,
                                final List<String> events) throws IOException, SAXException {
        final ShapeshifterReader reader = new ShapeshifterReader(new CompiledProjects(
                ProjectReader.read(project), FunctionRegistry.EMPTY, InstalledFormats.REGISTRY));
        if (services != null) {
            reader.setServices(services);
        }
        final StringBuilder output = new StringBuilder();
        final List<String> messages = new ArrayList<>();
        reader.setContentHandler(new DefaultHandler() {
            @Override
            public void startDocument() {
                events.add("startDocument");
            }

            @Override
            public void endDocument() {
                events.add("endDocument");
            }

            @Override
            public void characters(final char[] chars, final int start, final int length) {
                output.append(chars, start, length);
            }

            @Override
            public void startElement(final String uri, final String local, final String name,
                                     final Attributes attributes) {
                output.append('<').append(local).append('>');
            }

            @Override
            public void endElement(final String uri, final String local, final String name) {
                output.append("</").append(local).append('>');
            }
        });
        reader.setErrorHandler(new DefaultHandler() {
            @Override
            public void warning(final SAXParseException exception) {
                messages.add("Warning\t" + exception.getMessage());
            }

            @Override
            public void error(final SAXParseException exception) {
                messages.add("Error\t" + exception.getMessage());
            }

            @Override
            public void fatalError(final SAXParseException exception) {
                messages.add("Fatal\t" + exception.getMessage());
            }
        });
        reader.parse(input);
        return new Parsed(output.toString(), messages);
    }

    // Services giving only a place to copy to, up to a bound
    private static Services placed(final Path directory, final long bound) {
        final CopyPlace place = new CopyPlace(directory, bound);
        return type -> type == CopyPlace.class ? place : null;
    }

    private static List<Path> files(final Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.toList();
        }
    }

    // A reader of the project, given no place to copy to
    private static ShapeshifterReader reader(final String project) {
        final ShapeshifterReader reader = new ShapeshifterReader(new CompiledProjects(
                ProjectReader.read(project), FunctionRegistry.EMPTY, InstalledFormats.REGISTRY));
        reader.setServices(type -> null);
        return reader;
    }

    /// The locator places the innermost running match when asked, and a match once however many
    /// times it is asked; an enclosing match first asked about after an inner one closed is placed
    /// then, at its own start, and one nobody asks about is never placed.
    @Test
    void theLocatorPlacesAMatchOnceWhenAsked() {
        final InputLocations locations = new InputLocations();
        final List<Long> placed = new ArrayList<>();
        final AskedLocator locator = attached(locations, placed);
        final List<String> seen = new ArrayList<>();

        locations.onMatch(1, 0, "outer", "outer", 4, 20, 0, 20, 1, 0);
        locations.onMatch(2, 1, "inner", "inner", 9, 2, 5, 2, 1, 1);
        seen.add(locator.getLineNumber() + ":" + locator.getColumnNumber());
        seen.add(locator.getLineNumber() + ":" + locator.getColumnNumber());
        locations.onOutput(2, "inner", 1, 0, 0, null);
        seen.add(locator.getLineNumber() + ":" + locator.getColumnNumber());
        locations.onMatch(3, 1, "quiet", "quiet", 12, 2, 8, 2, 2, 1);
        locations.onOutput(3, "quiet", 2, 0, 0, null);
        seen.add(locator.getLineNumber() + ":" + locator.getColumnNumber());

        assertThat(seen).containsExactly("9:1", "9:1", "4:1", "4:1");
        assertThat(placed).containsExactly(9L, 4L);
    }

    /// Over an input longer than the line index's checkpoints are apart, so that it forgets as the
    /// run goes, a record asked about only at its end, as Stroom's splitting asks, is placed where
    /// one asked about at every event is: at its own line.
    @Test
    void aRecordAskedAboutAtItsEndIsPlacedAtItsLine() throws IOException, SAXException {
        final StringBuilder text = new StringBuilder();
        int count = 0;
        while (text.length() <= LineIndex.SPACING + 4096) {
            text.append("line ").append(count++).append(" ").append("x".repeat(count % 37)).append('\n');
        }
        final List<Integer> expected = new ArrayList<>();
        for (int line = 1; line <= count; line++) {
            expected.add(line);
        }

        assertThat(recordLines(text.toString(), false)).isEqualTo(expected);
        assertThat(recordLines(text.toString(), true)).isEqualTo(expected);
    }

    /// The reader hands every parse the same locator, which answers nothing once the parse is over,
    /// so an element downstream that keeps the first it is handed, as Stroom's XSLT filter does, is
    /// answered for the run in hand.
    @Test
    void theLocatorAnswersNothingOnceTheParseIsOver() throws IOException, SAXException {
        final List<Locator> handedOn = new ArrayList<>();
        final List<String> order = new ArrayList<>();
        final ShapeshifterReader reader = reader(TEXT_LINES);
        reader.setContentHandler(new DefaultHandler() {
            @Override
            public void setDocumentLocator(final Locator locator) {
                handedOn.add(locator);
                order.add("locator");
            }

            @Override
            public void startDocument() {
                order.add("start");
            }
        });
        reader.parse(new InputSource(previewed(new ByteArrayInputStream("a\nb\n".getBytes(StandardCharsets.UTF_8)))));
        reader.parse(new InputSource(previewed(new ByteArrayInputStream("c\n".getBytes(StandardCharsets.UTF_8)))));

        assertThat(order).containsExactly("locator", "start", "locator", "start");
        assertThat(handedOn).hasSize(2);
        assertThat(handedOn.get(1)).isSameAs(handedOn.get(0));
        assertThat(handedOn.get(0).getLineNumber()).isEqualTo(-1);
        assertThat(handedOn.get(0).getColumnNumber()).isEqualTo(-1);
    }

    /// A locator pointed at no run answers nothing, and asks the run it was pointed at nothing.
    @Test
    void aDetachedLocatorAsksNothing() {
        final InputLocations locations = new InputLocations();
        final List<Long> placed = new ArrayList<>();
        final AskedLocator locator = attached(locations, placed);
        locations.onMatch(1, 0, "t", "t", 4, 2, 0, 2, 1, 0);

        locator.detach();

        assertThat(locator.getLineNumber()).isEqualTo(-1);
        assertThat(locator.getColumnNumber()).isEqualTo(-1);
        assertThat(placed).isEmpty();
    }

    /// A reader element's characters, encoded to UTF-8 a chunk at a time, keep a surrogate pair
    /// that a chunk boundary splits (design 23 phase 1 audit).
    @Test
    void surrogatePairSplitAcrossAChunkBoundaryIsEncodedWhole() throws Exception {
        // 4096 characters per chunk: 4095 filler characters put the pair's high half at the end
        // of the first chunk and its low half at the start of the next.
        final String text = "a".repeat(4095) + "\uD800\uDF48" + "b"; // U+10348, four bytes in UTF-8
        final ShapeshifterReader.ReaderBytes bytes = new ShapeshifterReader.ReaderBytes(new StringReader(text));
        final String decoded = new String(bytes.readAllBytes(), StandardCharsets.UTF_8);
        assertThat(decoded).isEqualTo(text);
        assertThat(decoded).doesNotContain("\uFFFD"); // U+FFFD, the replacement character
    }

    // The line each record of a text input is placed at, asked at its end only or at every event
    private static List<Integer> recordLines(final String text, final boolean askEveryEvent)
            throws IOException, SAXException {
        final List<Integer> lines = new ArrayList<>();
        final ShapeshifterReader reader = reader(TEXT_LINES);
        reader.setContentHandler(new DefaultHandler() {
            private Locator locator;

            @Override
            public void setDocumentLocator(final Locator locator) {
                this.locator = locator;
            }

            @Override
            public void startElement(final String uri, final String local, final String name,
                                     final Attributes attributes) {
                if (askEveryEvent) {
                    locator.getLineNumber();
                }
            }

            @Override
            public void characters(final char[] chars, final int start, final int length) {
                if (askEveryEvent) {
                    locator.getColumnNumber();
                }
            }

            @Override
            public void endElement(final String uri, final String local, final String name) {
                if (local.equals("line")) {
                    lines.add(locator.getLineNumber());
                    assertThat(locator.getColumnNumber()).isEqualTo(1);
                }
            }
        });
        reader.parse(new InputSource(previewed(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)))));
        return lines;
    }

    // A locator attached to the open matches, whose lines say each offset they are asked to place
    private static AskedLocator attached(final InputLocations locations, final List<Long> placed) {
        final AskedLocator locator = new AskedLocator();
        locator.attach(locations, offset -> {
            placed.add(offset);
            return new InputLocations.Position((int) offset, 1);
        });
        return locator;
    }

    /// What a parse wrote, and what it said.
    private record Parsed(String output, List<String> messages) {
    }

    /// The index's memory is bounded in a real run over an input read once (design 23 phase 1,
    /// its lines; design 53 S1-4): sampled at every event, it holds the window and a checkpoint's
    /// spacing, not the input, for a text root that dispatches its lines and for a stream root
    /// that reads its input as JSON.
    @Test
    void aRunOverAnInputReadOnceHoldsNoMoreThanAWindowAndASpacing() throws IOException, SAXException {
        final StringBuilder lines = new StringBuilder();
        final StringBuilder records = new StringBuilder();
        for (int i = 0; lines.length() < 4 << 20; i++) {
            lines.append("line ").append(i).append('\n');
            records.append("{\"n\":").append(i).append("}\n");
        }
        final String text = """
                {"name": "lines", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"element": {"name": "lines", "body": [{"apply-templates": {
                     "select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
                   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
                   "body": [{"element": {"name": "line", "body": [
                     {"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]}]}
                """;
        final String stream = """
                {"name": "records", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"element": {"name": "records", "body": [
                     {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                       "name": "events"}},
                     {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                       "mode": "records"}}]}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
                   "match": "path", "body": [{"element": {"name": "r", "body": [
                     {"value-of": {"parts": [{"capture": {"label": "n"}}]}}]}}]}]}
                """;

        assertThat(mostHeld(text, lines.toString())).isLessThan(2L * LineIndex.SPACING);
        assertThat(mostHeld(stream, records.toString())).isLessThan(2L * LineIndex.SPACING);
    }

    // The most the index held at any event of a run of the project over the input, read once
    private static long mostHeld(final String json, final String input) throws IOException, SAXException {
        final ShapeshifterReader reader = new ShapeshifterReader(new CompiledProjects(
                ProjectReader.read(json), FunctionRegistry.EMPTY, InstalledFormats.REGISTRY));
        final ShapeshifterReader.Chosen chosen = reader.chooseUtf8(
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
        final LineIndex index = LineIndex.of(chosen.project());
        final InputLocations locations = new InputLocations();
        locations.bound(index);
        final long[] most = new long[1];
        final List<Message> messages = reader.runInto(chosen.project(), chosen.stream(), index, locations,
                new DefaultHandler() {
                    @Override
                    public void startElement(final String uri, final String local, final String name,
                                             final Attributes attributes) {
                        most[0] = Math.max(most[0], index.heldBytes());
                    }
                });
        assertThat(messages).isEmpty();
        assertThat(most[0]).isPositive();
        return most[0];
    }
}
