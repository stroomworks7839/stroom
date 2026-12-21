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

package stroom.shapeshifter.engine.fixture;

import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.ds3.Ds3Migration;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.TraceRecorder;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.format.json.JsonFormat;
import stroom.shapeshifter.format.xml.XmlFormat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;

/// The single place the fixture suites touch the engine.
///
/// Every golden runner goes through these four methods, so the production API can take
/// whatever shape each phase of the port decides without the corpus tests moving. The ones the
/// port has not reached yet throw [PortPendingException], so that "not written" and
/// "written and wrong" stay different words.
///
/// Filling these in is what each phase of the work does; the ledger in
/// `src/test/resources/fixtures/status.txt` records where it stands.
public final class EngineHarness {

    /// The native formats a fixture may read (design 42 P5): JSON and XML, each from its format's
    /// module (design 50 §5a), as a pipeline registers them. Parquet's are run in the pipeline module instead (PQ4).
    private static final FormatRegistry FORMATS = FormatRegistry.builder()
            .register(new JsonFormat())
            .register(new XmlFormat())
            .build();

    private EngineHarness() {
    }

    /// A message the engine emitted during a run — severity and text, in emission order.
    public record Message(String severity, String text) {

        @Override
        public String toString() {
            return severity + "\t" + text;
        }
    }

    /// What a run produced: the output bytes, and the messages raised on the way.
    public record Outcome(byte[] output, List<Message> messages) {
    }

    /// Run a `project.json` configuration over streamed input, as the engine would in a
    /// pipeline: fixed-size chunks, matches never spanning a chunk boundary (D33).
    public static Outcome runProject(final String projectJson, final byte[] input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<stroom.shapeshifter.engine.report.Message> messages = Shapeshifter.run(
                compile(projectJson),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        return outcome(output, messages);
    }

    /// Run a `project.json` configuration streamed over the input in memory, a source that seeks, as
    /// a caller hands a project that seeks (design 51 M1): the input is read where it lies.
    ///
    /// @param projectJson the configuration
    /// @param input       the input
    /// @return the output and the messages
    public static Outcome runProjectSought(final String projectJson, final byte[] input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<stroom.shapeshifter.engine.report.Message> messages = Shapeshifter.run(compile(projectJson),
                StreamSource.memory(input, 0, input.length), new XmlByteSink(output), Instrument.NONE,
                RunMode.NORMAL, Services.NONE);
        return outcome(output, messages);
    }

    /// Run a `project.json` configuration over the whole input as a single buffer. The
    /// binary fixtures need this: absolute seeks and positions are only meaningful when the
    /// whole input is addressable.
    public static Outcome runProjectWholeBuffer(final String projectJson, final byte[] input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<stroom.shapeshifter.engine.report.Message> messages = Shapeshifter.runWhole(
                compile(projectJson), input, new XmlByteSink(output));
        return outcome(output, messages);
    }

    /// Run a `project.json` configuration over the whole input as a single buffer, watched as the
    /// editor's preview is: a watched run places what it hands on in the input.
    ///
    /// @param projectJson the configuration
    /// @param input       the input
    /// @return the output and the messages
    public static Outcome runProjectWatched(final String projectJson, final byte[] input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<stroom.shapeshifter.engine.report.Message> messages = Shapeshifter.runWhole(
                compile(projectJson), input, new XmlByteSink(output), new TraceRecorder());
        return outcome(output, messages);
    }

    /// Import a DS3 XML configuration and run it over streamed input.
    public static Outcome runDs3(final String ds3Xml, final byte[] input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<stroom.shapeshifter.engine.report.Message> messages = Shapeshifter.run(
                Shapeshifter.compile(Ds3Migration.importXml(ds3Xml)),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        return outcome(output, messages);
    }

    /// Import a DS3 XML configuration and discard it. Used by the one fixture whose expectation
    /// is that the config is rejected, so there is nothing to run.
    public static void importDs3(final String ds3Xml) {
        Ds3Migration.importXml(ds3Xml);
    }

    /// A fixture's project, compiled with the native formats registered.
    private static CompiledProject compile(final String projectJson) {
        return Shapeshifter.compile(ProjectReader.read(projectJson), FunctionRegistry.EMPTY, FORMATS);
    }

    private static Outcome outcome(final ByteArrayOutputStream output,
                                   final List<stroom.shapeshifter.engine.report.Message> messages) {
        return new Outcome(
                output.toByteArray(),
                messages.stream()
                        .map(m -> new Message(name(m.severity()), m.text()))
                        .toList());
    }

    /// The goldens spell severities the way the Rust engine's message dump does.
    private static String name(final stroom.shapeshifter.config.Severity severity) {
        final String name = severity.name();
        return name.charAt(0) + name.substring(1).toLowerCase(java.util.Locale.ROOT);
    }
}
