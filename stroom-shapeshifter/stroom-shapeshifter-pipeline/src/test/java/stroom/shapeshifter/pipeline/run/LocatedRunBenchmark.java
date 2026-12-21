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

package stroom.shapeshifter.pipeline.run;

import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.CharacterSink;
import stroom.shapeshifter.engine.output.SaxEventSink;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.pipeline.SaxToSink;
import stroom.shapeshifter.pipeline.locate.AskedLocator;
import stroom.shapeshifter.pipeline.locate.InputLocations;
import stroom.shapeshifter.pipeline.locate.LineIndex;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.RunnerException;
import org.openjdk.jmh.runner.options.OptionsBuilder;
import org.xml.sax.Attributes;
import org.xml.sax.ContentHandler;
import org.xml.sax.Locator;
import org.xml.sax.SAXException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/// What locating a run's output in its input costs: the engine's rows as Stroom runs them, against
/// the same rows as the engine's own benchmark runs them (design 55 Q1).
///
/// The engine's benchmark runs unwatched ([Instrument#NONE]), where every call to the instrument
/// is empty. Stroom's parser never does: [ShapeshifterReader] watches each run with
/// [InputLocations], which opens and closes an entry per match, and counts the input's lines and
/// places each event it hands on when asked (design 56). Six ways of running a row separate those
/// costs:
///
/// - `none`: unwatched, as the engine's benchmark runs it;
/// - `instrument`: watched by [InputLocations] bound to no line index, so only the per-match
///   calls and what the instrument does with them are added;
/// - `counted`: as `instrument`, bound to a line index that counts and holds the input as the run
///   reads it, but no event located;
/// - `located`: as `counted`, the events handed on with the reader's locator, which nothing asks;
/// - `asked`: as `located`, the locator asked for a line and column at the end of every element
///   two deep, a record under the document's root, as Stroom's splitting asks at a split depth of
///   one (a text project's output has no elements, so nothing is asked);
/// - `reader`: the reader's own run ([ShapeshifterReader#runInto]), asked as `asked` is, as a
///   pipeline runs it.
///
/// All six hand their events to the same serialiser, and [#setup()] refuses a row whose ways
/// disagree on the output or on what was said. One op is [#TARGET_SIZE] of input, the
/// engine benchmark's unit, so the `none` rows can be read beside it.
@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(5)
public class LocatedRunBenchmark {

    /// One op processes this much input, so ops/s reads as quarter-MiB/s of real records.
    private static final int TARGET_SIZE = 256 * 1024;

    private static final Path FIXTURES = Paths.get(
            "..", "stroom-shapeshifter-engine", "src", "test", "resources", "fixtures");

    /// The engine benchmark's rows by its names, those whose configuration and input are a
    /// fixture as they stand.
    @Param({"regex_lines", "ausearch_dispatch", "apache_httpd", "win_sec", "win_sec_xml",
            "log_sessions", "element_storm"})
    public String workload;

    /// How the run is watched: `none`, `instrument`, `counted`, `located`, `asked` or `reader`.
    @Param({"none", "instrument", "counted", "located", "asked", "reader"})
    public String watch;

    private Project project;
    private CompiledProject compiled;
    private byte[] input;
    private ShapeshifterReader reader;

    @Setup
    public void setup() {
        switch (workload) {
            case "regex_lines" -> row("native/004_simple_regex/project.json", "legacy/004_simple_regex.in");
            case "ausearch_dispatch" -> row("projects/ausearch/challenger-dispatch.project.json",
                    "projects/ausearch/input.txt");
            case "apache_httpd" -> row("projects/apache_httpd/project.json", "projects/apache_httpd/input.txt");
            case "win_sec" -> row("projects/win_sec/project.json", "projects/win_sec/input.txt");
            case "win_sec_xml" -> row("projects/win_sec_xml/project.json", "projects/win_sec_xml/input.xml");
            case "log_sessions" -> row("projects/log_sessions/project.json", "projects/log_sessions/input.txt");
            case "element_storm" -> row("projects/element_storm/project.json",
                    "projects/element_storm/input.txt");
            default -> throw new IllegalArgumentException(workload);
        }
        reader = new ShapeshifterReader(new CompiledProjects(project, FunctionRegistry.EMPTY, FormatRegistry.EMPTY));

        // The guard the comparison rests on: ways that differ in what they write or say are
        // doing different jobs. Paid once per row, outside the measured code.
        final ByteArrayOutputStream unwatched = new ByteArrayOutputStream();
        final List<Message> unwatchedSaid = run("none", unwatched);
        final ByteArrayOutputStream watched = new ByteArrayOutputStream();
        final List<Message> watchedSaid = run(watch, watched);
        if (!Arrays.equals(unwatched.toByteArray(), watched.toByteArray())
            || unwatchedSaid.size() != watchedSaid.size()) {
            throw new IllegalStateException(workload + ": run as '" + watch + "' it writes or says something"
                                            + " other than unwatched, so the rows would not measure one job: "
                                            + unwatchedSaid + " against " + watchedSaid);
        }
    }

    @Benchmark
    public List<Message> run(final Blackhole blackhole) {
        return run(watch, new OutputStream() {
            @Override
            public void write(final int b) {
                blackhole.consume(b);
            }

            @Override
            public void write(final byte[] data, final int offset, final int length) {
                blackhole.consume(data);
            }
        });
    }

    // The row run one way, its events serialised to the stream
    private List<Message> run(final String how, final OutputStream out) {
        final ContentHandler handler = new SaxToSink(new XmlByteSink(out));
        final ByteArrayInputStream stream = new ByteArrayInputStream(input);
        return switch (how) {
            case "none" -> runAlone(handler, stream, Instrument.NONE);
            case "instrument" -> runAlone(handler, stream, new InputLocations());
            case "counted", "located", "asked" -> {
                // The reader's line index, instrument and locator, without the reader's copy or services
                final InputLocations locations = new InputLocations();
                final AskedLocator locator = new AskedLocator();
                try (LineIndex lines = LineIndex.of(compiled)) {
                    locations.bound(lines);
                    locator.attach(locations, lines);
                    final ContentHandler watched = how.equals("asked")
                            ? new Asking(handler)
                            : handler;
                    if (!how.equals("counted")) {
                        watched.setDocumentLocator(locator);
                    }
                    yield runAlone(watched, lines.reading(StreamSource.forward(stream)), locations);
                }
            }
            case "reader" -> {
                // As the reader's live parse makes them: one of each per document
                final InputLocations locations = new InputLocations();
                final LineIndex lines = LineIndex.of(compiled);
                final AskedLocator locator = new AskedLocator();
                locations.bound(lines);
                locator.attach(locations, lines);
                final ContentHandler asking = new Asking(handler);
                asking.setDocumentLocator(locator);
                yield reader.runInto(compiled, stream, lines, locations, asking);
            }
            default -> throw new IllegalArgumentException(how);
        };
    }

    // The engine's run into the sink the reader would choose, ended as the reader ends it
    private List<Message> runAlone(final ContentHandler handler,
                                   final ByteArrayInputStream stream,
                                   final Instrument instrument) {
        if (compiled.structured()) {
            final SaxEventSink sink = new SaxEventSink(handler);
            return ended(Shapeshifter.run(compiled, stream, sink, instrument, RunMode.NORMAL, Services.NONE),
                    sink::end);
        }
        final CharacterSink sink = new CharacterSink(handler);
        return ended(Shapeshifter.run(compiled, stream, sink, instrument, RunMode.NORMAL, Services.NONE),
                sink::end);
    }

    // The same, over a source the line index reads through, as the reader's run is
    private List<Message> runAlone(final ContentHandler handler,
                                   final StreamSource stream,
                                   final Instrument instrument) {
        if (compiled.structured()) {
            final SaxEventSink sink = new SaxEventSink(handler);
            return ended(Shapeshifter.run(compiled, stream, sink, instrument, RunMode.NORMAL, Services.NONE),
                    sink::end);
        }
        final CharacterSink sink = new CharacterSink(handler);
        return ended(Shapeshifter.run(compiled, stream, sink, instrument, RunMode.NORMAL, Services.NONE),
                sink::end);
    }

    private static List<Message> ended(final List<Message> said, final Runnable end) {
        end.run();
        return said;
    }

    private void row(final String configPath, final String inputPath) {
        project = ProjectReader.read(text(configPath));
        compiled = Shapeshifter.compile(project);
        input = repeat(bytes(inputPath));
    }

    private static byte[] repeat(final byte[] unit) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream(TARGET_SIZE + unit.length);
        while (out.size() < TARGET_SIZE) {
            out.writeBytes(unit);
        }
        return out.toByteArray();
    }

    private static byte[] bytes(final String path) {
        try {
            return Files.readAllBytes(FIXTURES.resolve(path));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String text(final String path) {
        return new String(bytes(path), StandardCharsets.UTF_8);
    }

    public static void main(final String[] args) throws RunnerException {
        new Runner(new OptionsBuilder()
                .include(LocatedRunBenchmark.class.getSimpleName())
                .build()).run();
    }

    /// Hands every event on, and asks the locator for a line and column at the end of every element
    /// two deep, as Stroom's splitting asks at the end of each record.
    private static final class Asking implements ContentHandler {

        private final ContentHandler target;
        private Locator locator;
        private int depth;
        private long asked;

        private Asking(final ContentHandler target) {
            this.target = target;
        }

        @Override
        public void setDocumentLocator(final Locator locator) {
            this.locator = locator;
        }

        @Override
        public void startDocument() throws SAXException {
            target.startDocument();
        }

        @Override
        public void endDocument() throws SAXException {
            target.endDocument();
        }

        @Override
        public void startPrefixMapping(final String prefix, final String uri) throws SAXException {
            target.startPrefixMapping(prefix, uri);
        }

        @Override
        public void endPrefixMapping(final String prefix) throws SAXException {
            target.endPrefixMapping(prefix);
        }

        @Override
        public void startElement(final String uri, final String localName, final String qName,
                                 final Attributes atts) throws SAXException {
            depth++;
            target.startElement(uri, localName, qName, atts);
        }

        @Override
        public void endElement(final String uri, final String localName, final String qName) throws SAXException {
            if (depth == 2) {
                // What is asked is kept, so the asking is not optimised away
                asked += locator.getLineNumber() + locator.getColumnNumber();
            }
            depth--;
            target.endElement(uri, localName, qName);
        }

        @Override
        public void characters(final char[] ch, final int start, final int length) throws SAXException {
            target.characters(ch, start, length);
        }

        @Override
        public void ignorableWhitespace(final char[] ch, final int start, final int length) throws SAXException {
            target.ignorableWhitespace(ch, start, length);
        }

        @Override
        public void processingInstruction(final String piTarget, final String data) throws SAXException {
            target.processingInstruction(piTarget, data);
        }

        @Override
        public void skippedEntity(final String name) throws SAXException {
            target.skippedEntity(name);
        }
    }

}
