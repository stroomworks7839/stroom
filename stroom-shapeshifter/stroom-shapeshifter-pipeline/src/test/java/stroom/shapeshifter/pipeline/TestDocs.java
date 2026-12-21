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

import stroom.pipeline.DefaultLocationFactory;
import stroom.pipeline.errorhandler.ErrorHandlerAdaptor;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.pipeline.run.CompiledProjects;
import stroom.shapeshifter.pipeline.run.CopyPlace;
import stroom.shapeshifter.pipeline.run.ShapeshifterReader;
import stroom.util.io.FileUtil;
import stroom.util.io.PreviewInputStream;
import stroom.util.shared.ElementId;
import stroom.util.shared.Location;
import stroom.util.shared.Severity;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.xml.sax.ContentHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.sax.SAXTransformerFactory;
import javax.xml.transform.sax.TransformerHandler;
import javax.xml.transform.stream.StreamResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Every example in the author's reference, `stroom-shapeshifter/docs`, run as Stroom runs it
/// (design 53 §4): an example that fails is a bug in the code or in the docs.
///
/// An example is an HTML comment naming it, `<!-- example: name -->`, followed by fenced blocks
/// whose info strings say what each is: `json project`, `text input`, `xml output` (or `text
/// output` for a project that writes text) and, where the run says anything, `text messages`, one
/// message a line: its severity, its line and column where it has them, and its text; or, for a
/// project its compile refuses, `text refused`, the refusal, and no output. An input
/// block may say `encoding=` to be written in a charset other than UTF-8, or `hex` to be written as
/// bytes.
///
/// Each example is parsed by Stroom's parser element twice: over an input read once in order, as
/// a stream reaches it, with a temporary directory to copy into; and over a part of Stroom's store
/// that seeks. Both must give the output and messages shown. Where they differ, a block may say
/// `run=stream` or `run=part` to be the one run's; the comment may say either to run only that one.
/// A `json project` block outside an example fails the suite, so nothing in the docs goes unrun.
///
/// An example marked `fault=` in its comment shows what Shapeshifter should do and does not yet:
/// a known fault, recorded in design 53. It must fail, so the suite says when the fault is fixed.
class TestDocs {

    private static final Pattern EXAMPLE = Pattern.compile("<!--\\s*example:\\s*([\\w-]+)(.*?)-->");
    private static final Pattern FENCE = Pattern.compile("^```(\\w*)\\s*(.*)$");

    @TestFactory
    Stream<DynamicTest> everyExampleRuns() {
        return examples().stream().map(example -> DynamicTest.dynamicTest(
                example.file() + ": " + example.name(), () -> check(example)));
    }

    @Test
    void theDocsHaveExamplesAndNoneIsLeftUnrun() {
        assertThat(examples()).isNotEmpty();
        assertThat(examples()).allSatisfy(example -> {
            assertThat(example.blocks()).as(example.name()).containsKeys("project", "input");
            assertThat(example.blocks().keySet()).as(example.name()).allMatch(key -> key.matches(
                    "project|input|refused|(output|messages)(@stream|@part)?"));
        });
    }

    @Test
    void aBadExampleFailsRatherThanPasses() {
        final Example example = parse("bad.md", """
                <!-- example: wrong -->
                ```json project
                {"name": "wrong", "version": 5, "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"text": "<a/>"}]}]}
                ```
                ```text input
                x
                ```
                ```xml output
                <b/>
                ```
                """).get(0);

        assertThatThrownBy(() -> check(example))
                .isInstanceOf(AssertionError.class);
    }

    private static void check(final Example example) throws IOException, SAXException {
        final String fault = example.options().get("fault");
        if (fault == null) {
            runs(example);
        } else {
            // A known fault (design 53): the example shows what Shapeshifter should do, and the
            // suite fails the day it does, so that the mark comes off
            assertThatThrownBy(() -> runs(example))
                    .as(example.name() + " is marked as fault " + fault + " and now passes: take the mark off")
                    .isInstanceOf(AssertionError.class);
        }
    }

    private static void runs(final Example example) throws IOException, SAXException {
        final byte[] input = example.blocks().get("input").bytes();
        if (example.blocks().containsKey("refused")) {
            // A project its compile refuses runs over nothing, and says why once, as the editor
            // and Stroom's parser element say it
            // nor shows anything a run would, which no run checks
            assertThat(example.blocks().keySet()).as(example.name() + ", refused, shows only why")
                    .isSubsetOf("project", "input", "refused");
            assertThat(example.options()).as(example.name() + ", refused, runs nothing").doesNotContainKey("run");
            assertThatThrownBy(() -> parse(example.blocks().get("project").text(),
                    new PreviewInputStream(new ByteArrayInputStream(input))))
                    .as(example.name() + ", refused")
                    .isInstanceOf(ConfigException.class)
                    .hasMessage(withoutFinalNewline(example.blocks().get("refused").text()));
            return;
        }
        final String only = example.options().get("run");
        assertThat(only).as(example.name() + ", run=").isIn(null, "stream", "part");
        for (final String run : List.of("stream", "part")) {
            if (only == null || only.equals(run)) {
                final Outcome outcome = parse(example.blocks().get("project").text(), run.equals("stream")
                        ? new PreviewInputStream(new ByteArrayInputStream(input))
                        : new PreviewInputStream(new StoredPart(input, true)));
                final String over = run.equals("stream") ? "an input read in order" : "a stored part";
                assertThat(outcome.messages()).as(example.name() + ", messages over " + over)
                        .containsExactlyElementsOf(example.text("messages", run).lines().toList());
                assertThat(withoutFinalNewline(outcome.output())).as(example.name() + ", output over " + over)
                        .isEqualTo(withoutFinalNewline(example.text("output", run)));
            }
        }
    }

    // A parse by Stroom's parser element, given a temporary directory to copy an input into for a
    // project that seeks; its output serialised, or its characters as they are for a project that
    // writes text
    private static Outcome parse(final String json, final PreviewInputStream input)
            throws IOException, SAXException {
        final Project project = ProjectReader.read(json);
        final ShapeshifterReader reader = new ShapeshifterReader(
                new CompiledProjects(project, FunctionRegistry.EMPTY, InstalledFormats.REGISTRY));
        final Path directory = Files.createTempDirectory("docs");
        final CopyPlace place = new CopyPlace(directory, 1L << 30);
        reader.setServices(type -> type == CopyPlace.class ? place : null);
        final StringWriter output = new StringWriter();
        final List<String> messages = new ArrayList<>();
        reader.setContentHandler(Shapeshifter.writesText(project) ? characters(output) : serialiser(output));
        reader.setErrorHandler(new ErrorHandlerAdaptor(new ElementId("parser"), new DefaultLocationFactory(),
                (severity, location, elementId, message, errorType, e) -> messages.add(message(
                        severity, location, message))));
        final List<String> left = new ArrayList<>();
        try {
            input.previewAsString(100, "UTF-8");
            reader.parse(new InputSource(input));
        } finally {
            // What the parse left, at any depth, and then removed. Neither throws, so a failing
            // example leaves nothing behind and its own failure is the one reported.
            try (Stream<Path> files = Files.walk(directory)) {
                files.filter(path -> !path.equals(directory))
                        .forEach(path -> left.add(directory.relativize(path).toString()));
            } catch (final IOException | UncheckedIOException e) {
                left.add("(not listed: " + e.getMessage() + ")");
            }
            if (!FileUtil.deleteDir(directory)) {
                left.add("(not removed: " + directory + ")");
            }
        }
        assertThat(left).as("files left behind").isEmpty();
        return new Outcome(output.toString(), messages);
    }

    // A message as Stroom records it: its severity, its line and column where it has them, and its
    // text
    private static String message(final Severity severity, final Location location, final String text) {
        final String name = severity == Severity.FATAL_ERROR ? "FATAL" : severity.name();
        return name + (location != null && location.getLineNo() > 0
                ? " " + location.getLineNo() + ":" + location.getColNo()
                : "") + " " + text;
    }

    private static ContentHandler characters(final StringWriter output) {
        return new DefaultHandler() {
            @Override
            public void characters(final char[] chars, final int start, final int length) {
                output.write(chars, start, length);
            }
        };
    }

    private static ContentHandler serialiser(final StringWriter output) {
        try {
            final TransformerHandler handler = ((SAXTransformerFactory) TransformerFactory.newInstance())
                    .newTransformerHandler();
            handler.getTransformer().setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
            handler.setResult(new StreamResult(output));
            return handler;
        } catch (final TransformerConfigurationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String withoutFinalNewline(final String text) {
        return text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
    }

    private static List<Example> examples() {
        final Path docs = Path.of(System.getProperty("stroom.shapeshifter.docs"));
        try (Stream<Path> files = Files.list(docs)) {
            final List<Example> examples = new ArrayList<>();
            for (final Path file : files.filter(path -> path.toString().endsWith(".md")).sorted().toList()) {
                examples.addAll(parse(file.getFileName().toString(), Files.readString(file)));
            }
            return examples;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // Reads a file's examples: each comment opens one, and the fenced blocks up to the next
    // comment or heading are its parts. A project block with no example open is refused.
    private static List<Example> parse(final String file, final String markdown) {
        final List<Example> examples = new ArrayList<>();
        String name = null;
        Map<String, String> options = Map.of();
        Map<String, Block> blocks = new LinkedHashMap<>();
        final List<String> lines = markdown.lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            final String line = lines.get(i);
            final Matcher example = EXAMPLE.matcher(line);
            final Matcher fence = FENCE.matcher(line);
            if (example.find()) {
                if (name != null) {
                    examples.add(new Example(file, name, options, blocks));
                }
                name = example.group(1);
                options = options(example.group(2));
                blocks = new LinkedHashMap<>();
            } else if (line.startsWith("#")) {
                if (name != null) {
                    examples.add(new Example(file, name, options, blocks));
                }
                name = null;
            } else if (fence.matches()) {
                // Every fence's lines are its own, read as no markdown, whether or not it is a part
                final StringBuilder text = new StringBuilder();
                i++;
                while (i < lines.size() && !lines.get(i).startsWith("```")) {
                    text.append(lines.get(i)).append('\n');
                    i++;
                }
                if (fence.group(2).isBlank()) {
                    continue;
                }
                final String[] words = fence.group(2).trim().split("\\s+", 2);
                if (name == null) {
                    assertThat(words[0]).as(file + ": a project outside an example").isNotEqualTo("project");
                } else {
                    final Map<String, String> blockOptions = options(words.length > 1 ? words[1] : "");
                    blocks.put(blockOptions.containsKey("run") ? words[0] + "@" + blockOptions.get("run") : words[0],
                            new Block(text.toString(), blockOptions));
                }
            }
        }
        if (name != null) {
            examples.add(new Example(file, name, options, blocks));
        }
        return examples;
    }

    private static Map<String, String> options(final String text) {
        final Map<String, String> options = new LinkedHashMap<>();
        for (final String word : text.trim().split("[\\s;]+")) {
            if (!word.isEmpty()) {
                final int equals = word.indexOf('=');
                options.put(equals < 0 ? word : word.substring(0, equals),
                        equals < 0 ? "true" : word.substring(equals + 1));
            }
        }
        return options;
    }

    private record Example(String file, String name, Map<String, String> options, Map<String, Block> blocks) {

        // The text of a kind of block for a run: the run's own where it has one, else the
        // example's, else nothing
        String text(final String kind, final String run) {
            final Block block = blocks.getOrDefault(kind + "@" + run, blocks.get(kind));
            return block == null ? "" : block.text();
        }
    }

    private record Block(String text, Map<String, String> options) {

        // A text input is written as it stands, its last line ending with a newline; a hex input is
        // its bytes, whitespace between them ignored.
        byte[] bytes() {
            if (options.containsKey("hex")) {
                return HexFormat.of().parseHex(text.replaceAll("\\s+", ""));
            }
            final Charset charset = Charset.forName(options.getOrDefault("encoding", "UTF-8"));
            return text.getBytes(charset);
        }
    }

    private record Outcome(String output, List<String> messages) {
    }
}
