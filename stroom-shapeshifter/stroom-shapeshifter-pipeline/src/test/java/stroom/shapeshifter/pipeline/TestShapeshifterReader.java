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

package stroom.shapeshifter.pipeline;

import stroom.data.store.api.SegmentInputStream;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.Services;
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
               "body": [{"element": {"name": "cities", "body": [{"apply-templates": {
                 "select": {"parts": [{"capture": {"group": 0}}]}, "read": {"format": "parquet"},
                 "mode": "rows"}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "parquet_row", "mode": "rows",
               "match": {"record": {"fields": ["id", "city", "population"]}},
               "body": [{"element": {"name": "city", "body": [
                 {"value-of": {"parts": [{"capture": {"label": "city"}}]}}]}}]}]}
            """;

    /// Each line written as an element by a regex root, and a Parquet read below it, in a mode
    /// nothing dispatches to, which makes the project one that reads a binary format (Q-S5).
    // A record's `n` written
    private static final String N = "{\"value-of\": {\"parts\": [{\"capture\": {\"label\": \"n\"}}]}}";

    // A name that only a grouping sets, read outside one: a compile warning
    private static final String GROUP_KEY = "{\"value-of\": {\"parts\": [{\"function\": {\"name\": \"groupKey\"}}]}}";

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
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                 "read": {"format": "parquet"}, "mode": "rows"}}]}]}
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
        final Part part = new Part(Files.readAllBytes(TestParquetRead.CITIES.resolve("input.bin")), true);

        final Parsed parsed = parse(TestParquetRead.ROOT, previewed(part));

        assertThat(parsed.messages()).isEmpty();
        assertThat(parsed.output()).isEqualTo(Files.readString(
                TestParquetRead.CITIES.resolve("example_output.xml"), StandardCharsets.UTF_8));
        assertThat(part.seeks).isPositive();
    }

    /// A binary read that writes events reads the part where it lies as one that writes text does.
    @Test
    void aBinaryReadWritingEventsOfAStoredPartReadsItWhereItLies() throws IOException, SAXException {
        final Part part = new Part(Files.readAllBytes(TestParquetRead.CITIES.resolve("input.bin")), true);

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
        final Parsed overPartInOrder = parse(TestParquetRead.ROOT, previewed(new Part(bytes, false)));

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

    /// A text run is located by the lines of its input as it is read in order: over a stored part
    /// it reads the preview and the part on from it, and never seeks.
    @Test
    void aTextRunOfAStoredPartReadsItInOrder() throws IOException, SAXException {
        final String text = "a run read in order, a byte at a time";
        final Part part = new Part(text.getBytes(StandardCharsets.UTF_8), true);

        final Parsed parsed = parse(CHARACTERS, previewed(part));

        assertThat(parsed.messages()).isEmpty();
        assertThat(parsed.output()).isEqualTo(text);
        assertThat(part.seeks).isZero();
    }

    /// A text root with a binary read below it reads a stored part through the window, in order,
    /// and its events are located on the lines they are on (5b's review).
    @Test
    void aTextRootWithABinaryReadBelowItKeepsItsLines() throws IOException, SAXException {
        final Part part = new Part("first\nsecond\nthird\n".getBytes(StandardCharsets.UTF_8), true);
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
        assertThat(part.seeks).isZero();
    }

    /// A part whose length the store cannot say is read in order, as before 5b.
    @Test
    void aPartWhoseLengthCannotBeReadIsReadInOrder() {
        final Part part = new Part("bytes".getBytes(StandardCharsets.UTF_8), true);
        part.sizeFails = true;

        assertThat(ShapeshifterReader.storedPart(new PreviewInputStream(part))).isEmpty();
    }

    /// Only the processor's preview straight over a segment stream that seeks is a stored part.
    @Test
    void onlyAPreviewOfASegmentStreamThatSeeksIsAStoredPart() {
        final byte[] bytes = "bytes".getBytes(StandardCharsets.UTF_8);

        assertThat(ShapeshifterReader.storedPart(null)).isEmpty();
        assertThat(ShapeshifterReader.storedPart(new Part(bytes, true))).isEmpty();
        assertThat(ShapeshifterReader.storedPart(new PreviewInputStream(new ByteArrayInputStream(bytes))))
                .isEmpty();
        assertThat(ShapeshifterReader.storedPart(new PreviewInputStream(new Part(bytes, false)))).isEmpty();
        assertThat(ShapeshifterReader.storedPart(new PreviewInputStream(new Part(bytes, true))))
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

    // A document that reads its input as JSON twice, and so seeks in it, in the encoding given,
    // writing each record with the instruction given
    private static String twice(final String encoding, final String record) {
        final String read = "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"group\": 0}}]}, "
                            + "\"read\": {\"format\": \"json\"}, \"mode\": \"records\"}}";
        return """
                {"name": "twice", "version": 5,
                 "source": {"buffer_size": 16, "ignore_errors": false, "encoding": "ENCODING"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [READ, READ]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
                   "match": "record", "body": [RECORD]}]}
                """.replace("READ", read).replace("ENCODING", encoding).replace("RECORD", record);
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

    /// What a parse wrote, and what it said.
    private record Parsed(String output, List<String> messages) {

    }

    /// A segment stream over bytes held, which counts how often it is sought.
    private static final class Part extends SegmentInputStream {

        private final byte[] bytes;
        private final boolean seekable;
        private int at;
        private int seeks;
        private boolean sizeFails;

        private Part(final byte[] bytes, final boolean seekable) {
            this.bytes = bytes;
            this.seekable = seekable;
        }

        @Override
        public boolean canSeek() {
            return seekable;
        }

        @Override
        public long includedSize() throws IOException {
            if (sizeFails) {
                throw new IOException("The segment index cannot be read");
            }
            return bytes.length;
        }

        @Override
        public void seek(final long position) {
            seeks++;
            at = (int) position;
        }

        @Override
        public int read() {
            return at < bytes.length ? bytes[at++] & 0xff : -1;
        }

        @Override
        public int read(final byte[] into, final int offset, final int length) {
            if (length == 0) {
                return 0;
            }
            if (at >= bytes.length) {
                return -1;
            }
            final int n = Math.min(length, bytes.length - at);
            System.arraycopy(bytes, at, into, offset, n);
            at += n;
            return n;
        }

        @Override
        public long size() {
            return bytes.length;
        }

        @Override
        public long count() {
            return 1;
        }

        @Override
        public void include(final long segment) {
        }

        @Override
        public void includeAll() {
        }

        @SuppressWarnings("deprecation")
        @Override
        public void exclude(final long segment) {
        }

        @SuppressWarnings("deprecation")
        @Override
        public void excludeAll() {
        }
    }
}
