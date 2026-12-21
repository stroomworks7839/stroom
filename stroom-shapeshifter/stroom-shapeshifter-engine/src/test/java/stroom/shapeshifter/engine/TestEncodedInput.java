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

package stroom.shapeshifter.engine;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.output.ByteSink;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Input that is not UTF-8, run end to end.
///
/// [stroom.shapeshifter.engine.text.TestEncoding] shows the conversions are right;
/// this shows they are actually reached. Every configuration in the fixture corpus is UTF-8 or
/// `auto`, so without these the whole encoding path could be wired up backwards and every
/// fixture would still pass.
class TestEncodedInput {

    // A row's group 1 handed to the mode below as it is
    private static final String HAND_ON = """
            {"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "inner"}}""";

    /// A configuration that splits on a comma and writes each field out.
    private static String config(final String encoding) {
        return """
                {
                  "name": "encoded",
                  "version": 3,
                  "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "ENCODING"},
                  "templates": [
                    {
                      "id": "00000000-0000-0000-0000-000000000001",
                      "name": "source",
                      "match": "source",
                      "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                    "mode": "row"}}]
                    },
                    {
                      "id": "00000000-0000-0000-0000-000000000002",
                      "name": "field",
                      "mode": "row",
                      "match": {"delimiter": {"delimiter": ","}},
                      "body": [{"value-of": {"parts": [
                        {"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]
                    }
                  ]
                }
                """.replace("ENCODING", encoding);
    }

    private static String run(final String encoding, final byte[] input) {
        return runConfig(config(encoding), input);
    }

    /// Run a configuration compiled **for a reading** (design 32): the caller settles the
    /// encoding, because a graph carries it in every pattern, delimiter and step and cannot follow
    /// the input to another one.
    private static String runFor(final String config, final byte[] input, final Encoding source) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config),
                        stroom.shapeshifter.engine.function.FunctionRegistry.EMPTY, source),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        return output.toString(StandardCharsets.UTF_8);
    }

    private static String runConfig(final String config, final byte[] input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config)),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        return output.toString(StandardCharsets.UTF_8);
    }

    @Test
    void templateEncodingOverridesTheSourcesForItsOwnContent() {
        // E3: one stream, two encodings — a legacy line whose template declares windows-1252
        // beside a UTF-8 line under the source default. 0xE9 is é only where declared.
        final String config = """
                {
                  "name": "override", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "legacy_line", "mode": "row",
                     "encoding": "windows-1252",
                     "match": {"pattern": {"sequence": [
                       {"tag": "L:"}, {"take_until": "\\n", "label": "line"}, {"tag": "\\n"}]}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"label": "line"}}, {"text": "]"}]}}]},
                    {"id": "00000000-0000-0000-0000-000000000003", "name": "utf8_line", "mode": "row",
                     "match": {"regex": {"pattern": "U:([^\\n]*)\\n"}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]}
                  ]
                }
                """;
        final byte[] input = {'L', ':', (byte) 0xE9, '\n', 'U', ':', (byte) 0xC3, (byte) 0xA9, '\n'};
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config)),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("[é][é]");
    }

    @Test
    void patternsReadUnderTheEncodingTheGraphWasCompiledFor() {
        // This pinned the engine re-choosing a compiled form mid-run when a mark re-declared the
        // source — the step interpreter's steps were compiled twice, and only steps, so a mark
        // moved a progressive template and left every regex and delimiter template on the old
        // reading. Design 32 removed the machinery and the asymmetry with it: a graph is
        // compiled for one reading.
        //
        // So a mark is the *caller's* to act on, before compiling, which the pipeline now does —
        // see TestCompiledProjects. Here, over the raw engine API, the caller is the test, and
        // this is what settling the encoding first looks like from the inside.
        final String config = """
                {
                  "name": "marked", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "windows-1252"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "row",
                     "match": {"pattern": {"sequence": [
                       {"tag": "L:"}, {"take_until": "\\n", "label": "line"}, {"tag": "\\n"}]}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"label": "line"}}, {"text": "]"}]}}]}
                  ]
                }
                """;
        // 0xC3 0xA9 is é in UTF-8 and Ã© in windows-1252, so the two readings disagree about
        // what the pattern captured.
        final byte[] line = {'L', ':', (byte) 0xC3, (byte) 0xA9, '\n'};
        assertThat(runConfig(config, line)).isEqualTo("[Ã©]");

        // The same bytes, compiled for the reading the mark names: the pattern reads them as
        // UTF-8, and so would a regex or a delimiter in the same configuration, which is the
        // half that never worked before.
        final byte[] marked = new byte[line.length + 3];
        marked[0] = (byte) 0xEF;
        marked[1] = (byte) 0xBB;
        marked[2] = (byte) 0xBF;
        System.arraycopy(line, 0, marked, 3, line.length);
        assertThat(runFor(config, marked, Encoding.UTF_8)).isEqualTo("[é]");
    }

    @Test
    void readsLatin1InputAndWritesUtf8() {
        // café,naïve in Latin-1: one byte per accented character.
        final byte[] input = {'c', 'a', 'f', (byte) 0xE9, ',', 'n', 'a', (byte) 0xEF, 'v', 'e'};
        assertThat(run("iso-8859-1", input)).isEqualTo("[café][naïve]");
    }

    @Test
    void theSameBytesReadAsUtf8AreNotTheSameText() {
        // The point of declaring an encoding: these bytes are not valid UTF-8, and reading them
        // as if they were produces replacement characters rather than an error.
        final byte[] input = {'c', 'a', 'f', (byte) 0xE9};
        assertThat(run("utf-8", input)).isEqualTo("[caf\uFFFD]"); // U+FFFD REPLACEMENT CHARACTER
    }

    @Test
    void readsWindows1252WhereItDiffersFromLatin1() {
        // 0x93 and 0x94 are curly quotes in Windows-1252 and control characters in Latin-1, so
        // this is a case where naming the wrong one of the two produces silent nonsense.
        final byte[] input = {(byte) 0x93, 'h', 'i', (byte) 0x94};
        assertThat(run("windows-1252", input)).isEqualTo("[“hi”]");
        assertThat(run("iso-8859-1", input)).isEqualTo("[\u0093hi\u0094]");
    }

    @Test
    void markedInputReadsAsItsMarkOnceTheGraphIsCompiledForIt() {
        // "The input is better evidence than the declaration" — still the rule, and the pipeline
        // still applies it (TestCompiledProjects). What moved is where: a mark is acted on before
        // compiling, so the whole graph follows it, rather than mid-run where only the old
        // step interpreter's templates could.
        final byte[] utf8 = "café".getBytes(StandardCharsets.UTF_8);
        final byte[] input = new byte[utf8.length + 3];
        input[0] = (byte) 0xEF;
        input[1] = (byte) 0xBB;
        input[2] = (byte) 0xBF;
        System.arraycopy(utf8, 0, input, 3, utf8.length);

        assertThat(runFor(config("iso-8859-1"), input, Encoding.UTF_8)).isEqualTo("[café]");
    }

    @Test
    void delimitersAreEncodedTheSameWayTheInputIs() {
        // The separator has to be looked for as bytes, so it is encoded the way the input is —
        // otherwise a non-ASCII delimiter would never be found.
        final String withPilcrow = config("iso-8859-1").replace("\"delimiter\": \",\"", "\"delimiter\": \"\\u00b6\"");
        final byte[] input = {'a', (byte) 0xB6, 'b'};

        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(withPilcrow)),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("[a][b]");
    }

    /// Under `raw` too a delimiter is encoded as the input is, a character to a byte, and not as
    /// UTF-8 (design 19 phase 0): "¶" is the byte B6, which the input holds, not C2 B6.
    @Test
    void aRawTemplatesDelimiterIsEncodedAsItsInputIs() {
        final String withPilcrow = config("raw").replace("\"delimiter\": \",\"", "\"delimiter\": \"\\u00b6\"");
        assertThat(withPilcrow).contains("\\u00b6");
        final byte[] input = {'a', (byte) 0xB6, 'b'};

        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(withPilcrow)),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("[a][b]");
    }

    /// A delimiter or a literal part holding a character the template's encoding cannot is
    /// refused at compile, as a regex holding one is: encoded, it would be a question mark, and
    /// match a real one in the input.
    @Test
    void aDelimiterOrLiteralTheEncodingCannotHoldIsRefused() {
        final String euroDelimiter = config("iso-8859-1").replace("\"delimiter\": \",\"", "\"delimiter\": \"\\u20ac\"");
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(euroDelimiter)))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining(
                        "Template 'field' has a delimiter '€' whose '€' has no encoding under iso-8859-1");

        final String euroLiteral = config("iso-8859-1").replace(
                "{\"delimiter\": {\"delimiter\": \",\"}}",
                "{\"parts\": [{\"pattern\": {\"tag\": \"5\\u20ac\"}}]}");
        assertThat(euroLiteral).contains("\\u20ac\"}}]}");
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(euroLiteral)))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("has a literal '5€' whose '€' has no encoding under iso-8859-1");

        final String rawEscape = config("raw").replace(
                "{\"delimiter\": {\"delimiter\": \",\"}}",
                "{\"delimiter\": {\"delimiter\": \",\", \"escape\": \"\\u0100\"}}");
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(rawEscape)))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("has an escape 'Ā' whose 'Ā' has no encoding under raw");

        // What the encoding holds compiles as before
        assertThat(Shapeshifter.compile(ProjectReader.read(
                config("iso-8859-1").replace("\"delimiter\": \",\"", "\"delimiter\": \"\\u00b6\"")))).isNotNull();
    }

    @Test
    void refusesAnEncodingItDoesNotKnow() {
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(config("klingon"))))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("Unknown encoding: klingon");
    }

    // ------------------------------------------------------------------------------------
    // E29 stopgap (design 19 phase 0): regex compiles for UTF-8 only, so a template whose
    // effective encoding is anything else is refused by name rather than silently searched
    // for UTF-8 byte sequences it can never contain. The census note that belongs with
    // these: the E3 override fixture above originally matched with a regex, and passed only
    // because its pure-ASCII pattern landed in the byte-permissive plan tier — the exact
    // licensed deviation of D38. It now says the same thing in steps, the vocabulary that
    // honours the declaration.
    // ------------------------------------------------------------------------------------

    /// Phase 0 refused this exact configuration; phase 3 is what the refusal was holding the
    /// door for (design 19). The regex compiles for the table, so its classes mean 1252
    /// characters: `[^\n]` consumes the `E9` byte as the character é, and the
    /// capture decodes through the same table on the way out.
    @Test
    void matchesWithARegexUnderADeclaredSingleByteEncoding() {
        final String config = """
                {
                  "name": "single-byte", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "windows-1252"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "row",
                     "match": {"regex": {"pattern": "L:([^\\n]*)\\n"}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]}]
                }
                """;
        final byte[] input = {'L', ':', (byte) 0xE9, (byte) 0x93, '\n'};
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config)),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("[é“]"); // U+201C, left double quotation mark
    }

    /// Phase 6 (design 19): a transcode-family source is decoded whole to UTF-8 before the
    /// window machinery reads it, so a UTF-16LE feed compiles and matches as a UTF-8 feed —
    /// regex included. Spans are offsets into the transcoded bytes, by 01 §4.0's own trade.
    @Test
    void utf16SourceIsTranscodedAndMatchesEndToEnd() {
        final String config = """
                {
                  "name": "transcoded", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-16le"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "row",
                     "match": {"regex": {"pattern": "L:([^\\n]*)\\n"}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]}]
                }
                """;
        final byte[] input = "L:é中\n".getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config)),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("[é中]");
    }

    @Test
    void malformedUtf16ReportsByDefaultAndReplacesUnderIgnoreErrors() {
        final String config = """
                {
                  "name": "malformed", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": IGNORE, "encoding": "utf-16le"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "row",
                     "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
                     "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}]
                }
                """;
        // A lone high surrogate: no UTF-16 decoding can honour it. The engine's contract for
        // a failing stream is a FATAL message, not a throw — everything already said stands.
        final byte[] input = {'a', 0, (byte) 0x00, (byte) 0xD8, 'b', 0, '\n', 0};
        final List<Message> reported = Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config.replace("IGNORE", "false"))),
                new ByteArrayInputStream(input),
                new XmlByteSink(new ByteArrayOutputStream()));
        assertThat(reported).anyMatch(m -> m.severity() == Severity.FATAL
                && m.text().contains("UTF-16LE"));
        final ByteArrayOutputStream replaced = new ByteArrayOutputStream();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config.replace("IGNORE", "true"))),
                new ByteArrayInputStream(input),
                new XmlByteSink(replaced));
        // How many code units the decoder folds into one replacement is its own business;
        // what matters is that data flowed and the malformed span became U+FFFD, not a loss.
        assertThat(replaced.toString(StandardCharsets.UTF_8)).contains("a�"); // U+FFFD, the replacement character
    }

    @Test
    void regexNodeCompilesUnderATemplateEncodingOverride() {
        final String config = """
                {
                  "name": "override", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "line",
                     "encoding": "iso-8859-1",
                     "match": {"pattern": {"sequence": [{"tag": "L:"}, {"regex": "([a-zé]+)"}]}}}]
                }
                """;
        assertThat(Shapeshifter.compile(ProjectReader.read(config))).isNotNull();
    }

    @Test
    void refusesATranscodeFamilyTemplateOverride() {
        final String config = """
                {
                  "name": "refused", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "line",
                     "encoding": "utf-16le",
                     "match": {"pattern": {"sequence": [{"tag": "L:"}, {"regex": "([a-z]+)"}]}}}]
                }
                """;
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(config)))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("utf-16le")
                .hasMessageContaining("declare it on the source");
    }

    /// The phase-3 audit's model: conditions match resolved values, whose internal form is
    /// UTF-8 whatever the feed's encoding — so a `matches` under RAW compiles and is
    /// not the match vocabulary's business. Phase 0 refused this conservatively; the audit
    /// split the domains.
    @Test
    void matchesConditionCompilesUnderRawBecauseValuesAreInternal() {
        final String config = """
                {
                  "name": "value-domain", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "raw"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "line",
                     "match": {"delimiter": {"delimiter": ","}},
                     "body": [{"choose": {"when": [
                       {"test": {"matches": {"select": {"parts": [{"capture": {"group": 0}}]},
                                             "pattern": "^[a-z]+$"}},
                        "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}]}}]}]
                }
                """;
        assertThat(Shapeshifter.compile(ProjectReader.read(config))).isNotNull();
    }

    /// Phase 4 (design 19): RAW lowers as the identity table, so a regex match over binary
    /// bytes works — every byte its own character, byte spans, no text pretence. The capture
    /// decodes through the engine's RAW reading (byte as code point) on the way out.
    @Test
    void matchesWithARegexUnderRaw() {
        final String config = """
                {
                  "name": "raw", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "raw"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "rec", "mode": "row",
                     "match": {"regex": {"pattern": "X([\\\\x80-\\\\xff]+)X"}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]}]
                }
                """;
        final byte[] input = {'X', (byte) 0x93, (byte) 0xE9, 'X'};
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config)),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        // RAW reads each byte as its own code point: 0x93 is U+0093, 0xE9 is é.
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("[\u0093é]");
    }

    /// Found by the phase-0 audit, and the refusal was the smaller half: the step interpreter's
    /// walkers saw a library reference where the steps saw the inlined sequence, so a regex
    /// inside a referenced pattern was never interned — every use crashed at match time. The
    /// library is the regex library's own now (design 38), inlined as it lowers; this pins that
    /// a reference runs under the template's encoding and the one below pins the refusal.
    @Test
    void referencedLibraryPatternRuns() {
        final String config = """
                {
                  "name": "library", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "match": {"pattern": {"sequence": [{"ref": "word", "label": "w"}, {"tag": "\\n"}]}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"label": "w"}}, {"text": "]"}]}}]}
                  ]
                }
                """;
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config)),
                new ByteArrayInputStream("abc\n".getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(output));
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("[abc]");
    }

    @Test
    void refusesALibraryPatternUnderATranscodeFamilyOverride() {
        final String config = """
                {
                  "name": "refused", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "line",
                     "encoding": "utf-16le", "match": {"pattern": {"ref": "word"}}}]
                }
                """;
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(config)))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("utf-16le")
                .hasMessageContaining("declare it on the source");
    }

    /// Found by the phase-3 audit, on the guard the conditions replaced: a condition was evaluated
    /// with the run's project-level encoding while its patterns were interned under the
    /// template-effective one, so a `matches` on an encoding-overridden template missed the map at
    /// run time and died with "Pattern was not compiled". The conditions evaluate under the same
    /// effective encoding their patterns were compiled for.
    @Test
    void aMatchesConditionHonoursTheTemplateEncodingOverride() {
        final String config = """
                {
                  "name": "conditional", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "row",
                     "encoding": "windows-1252",
                     "match": {"regex": {"pattern": "L:([^\\n]*)\\n"},
                               "conditions": {"test": {"matches": {"select": {"parts": [{"text": "é"}]},
                                                                   "pattern": "é"}}}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]}]
                }
                """;
        final byte[] input = {'L', ':', (byte) 0xE9, '\n'};
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config)),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("[é]");
    }

    /// The phase-6 audit's rule: E3's per-template encodings describe rows of a mixed byte
    /// stream, and a transcoded source has none left — every template sees the decoder's
    /// UTF-8. An override that would compile a machine for bytes no template can see is
    /// refused, not silently mis-aimed.
    @Test
    void refusesAnyTemplateEncodingOverrideUnderATranscodedSource() {
        final String config = """
                {
                  "name": "mixed", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-16le"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "line",
                     "encoding": "windows-1252",
                     "match": {"delimiter": {"delimiter": ","}}}]
                }
                """;
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(config)))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("transcoded whole")
                .hasMessageContaining("windows-1252");
    }

    /// Astral characters through the whole pipeline, end to end. The audit note that keeps
    /// this honest: `InputStreamReader` never splits a pair across reads, so this test
    /// cannot reach the transcoder's hold-back — `TestTranscode` pins that directly,
    /// with a reader that splits pairs on purpose. This one pins the pipeline.
    @Test
    void surrogatePairsSurviveTheTranscoderChunkBoundary() {
        final String config = """
                {
                  "name": "chunks", "version": 4,
                  "source": {"buffer_size": 200000, "ignore_errors": false, "encoding": "utf-16le"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "row",
                     "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
                     "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}]
                }
                """;
        final String line = "x".repeat(8191) + "𐍈" + "y\n" // U+10348, a supplementary character: four bytes
                            + "tail𐍈\n";
        final byte[] input = line.getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config)),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        final String out = output.toString(StandardCharsets.UTF_8);
        assertThat(out).contains("𐍈y");
        assertThat(out).contains("tail𐍈");
    }

    // -----------------------------------------------------------------------------------
    // Design 25 phase 1: a capture is the bytes it matched, tagged; nothing is transcoded
    // until a consumer asks
    // -----------------------------------------------------------------------------------

    /// Keeps what each capture was bound to.
    private static final class CaptureRecorder implements Instrument {

        private final List<TypedValue> bound = new ArrayList<>();

        @Override
        public boolean traces() {
            return true;
        }

        @Override
        public void onCapture(final long frameId, final String templateId, final String name,
                              final TypedValue value, final int matchIndex, final int contentOffset,
                              final int contentLength) {
            bound.add(value);
        }
    }

    @Test
    void rawCaptureHoldsTheBytesItMatched() {
        final String config = """
                {
                  "name": "raw-capture", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "raw"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "rec", "mode": "row",
                     "declarations": [{"name": "payload", "type": "scalar"}],
                     "match": {"regex": {"pattern": "X([\\\\x80-\\\\xff]+)X"}},
                     "captures": [{"name": "payload", "select": {"group": 1}}],
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"var_id": "payload", "group": 0}}, {"text": "]"}]}}]}]
                }
                """;
        final byte[] input = {'X', (byte) 0x93, (byte) 0xE9, 'X'};
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final CaptureRecorder recorder = new CaptureRecorder();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config)),
                new ByteArrayInputStream(input),
                new XmlByteSink(output), recorder);
        // The store holds the two bytes read, tagged raw — not their four-byte UTF-8 image.
        assertThat(recorder.bound).singleElement()
                .isInstanceOfSatisfying(TypedValue.Bytes.class, bytes -> {
                    assertThat(bytes.value()).containsExactly(0x93, 0xE9);
                    assertThat(bytes.encoding()).isEqualTo(Encoding.RAW);
                });
        // Written to the UTF-8 sink, it decodes by its tag on the way out: the same answer as
        // before, now computed at the write rather than at the capture.
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("[\u0093é]");
    }

    /// The case E3's write-path split answered by provenance and the tag now answers by itself:
    /// a value captured under one template's encoding, written by a template with another.
    @Test
    void valueCapturedUnderOneEncodingIsWrittenRightByAnother() {
        final String config = """
                {
                  "name": "cross", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "windows-1252"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                     "declarations": [{"name": "held", "type": "scalar"}],
                     "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "a", "mode": "row",
                     "match": {"regex": {"pattern": "A:([^\\\\n]*)\\\\n"}},
                     "captures": [{"name": "held", "select": {"group": 1}}],
                     "body": []},
                    {"id": "00000000-0000-0000-0000-000000000003", "name": "b", "mode": "row",
                     "encoding": "iso-8859-1",
                     "match": {"regex": {"pattern": "B:\\\\n"}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"var_id": "held", "group": 0}}, {"text": "]"}]}}]}]
                }
                """;
        final byte[] input = {'A', ':', (byte) 0x93, '\n', 'B', ':', '\n'};
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config)),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        // 0x93 is U+201C under windows-1252, which captured it, and U+0093 under the writer's
        // Latin-1; the value's own tag decides.
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("[“]");
    }

    // -----------------------------------------------------------------------------------
    // Design 25 phase 2: the sink declares what it accepts, and a write transcodes to it
    // -----------------------------------------------------------------------------------

    private static byte[] runInto(final String config, final byte[] input, final Encoding target) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config)),
                new ByteArrayInputStream(input),
                new ByteSink(output, target));
        assertThat(messages).noneMatch(m -> m.severity() == Severity.FATAL);
        return output.toByteArray();
    }

    @Test
    void rawIntoARawSinkIsTheBytesItMatched() {
        final byte[] input = {(byte) 0x93, (byte) 0xE9};
        assertThat(runInto(config("raw"), input, Encoding.RAW))
                .containsExactly('[', 0x93, 0xE9, ']');
    }

    @Test
    void latin1IntoALatin1SinkIsTheBytesItMatched() {
        final byte[] input = {(byte) 0xE9, (byte) 0xC7};
        assertThat(runInto(config("iso-8859-1"), input, Encoding.LATIN_1))
                .containsExactly('[', 0xE9, 0xC7, ']');
        // The same feed into the UTF-8 sink is the decoded text, as before.
        assertThat(run("iso-8859-1", input)).isEqualTo("[éÇ]");
    }

    @Test
    void windows1252IntoAWindows1252SinkIsTheBytesItMatched() {
        // A JDK charset on both sides: the tags are equal, so the value's own array is written.
        final byte[] input = {(byte) 0x93, (byte) 0xE9};
        assertThat(runInto(config("windows-1252"), input, Encoding.WINDOWS_1252))
                .containsExactly('[', 0x93, 0xE9, ']');
    }

    @Test
    void literalTheSinkCannotExpressBecomesAQuestionMark() {
        // Only a literal can put a character above 0xFF into a raw sink; a raw capture never
        // has one.
        final byte[] input = {(byte) 0xE9};
        final String config = config("raw").replace("\"text\": \"[\"", "\"text\": \"€\"");
        assertThat(runInto(config, input, Encoding.RAW)).containsExactly('?', 0xE9, ']');
    }

    @Test
    void aCompositeHandedToAByteModeIsTextInTheRunsEncoding() {
        // The capture and the composite of it are the same text, and each is matched by a
        // template compiled for ISO-8859-1; the composite was made UTF-8, "café!" other bytes
        final String config = handing("iso-8859-1", "", "", "café!?", """
                {"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "inner"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}, {"text": "!"}]},
                 "mode": "inner"}}""");
        assertThat(xml(config, "café\n".getBytes(StandardCharsets.ISO_8859_1)))
                .contains("<seen>café</seen>", "<seen>café!</seen>");
    }

    @Test
    void aTemplateReadsTheEncodingOfTheRowThatHandsItText() {
        // A UTF-8 row of an ISO-8859-1 feed: what it hands on is UTF-8, which the template below it
        // read as ISO-8859-1, so "é" was two letters and "café" matched nothing. Converted to
        // ISO-8859-1 instead, the euro, which it cannot hold, would be lost
        final String config = handing("iso-8859-1", "\"encoding\": \"utf-8\",", "", "café €5", HAND_ON);
        assertThat(xml(config, "café €5\n".getBytes(StandardCharsets.UTF_8))).contains("<seen>café €5</seen>");
    }

    @Test
    void textHandedToAModeDeclaringAnotherEncodingIsConvertedToIt() {
        // A UTF-8 feed handing a field, and a composite of it, to a mode declaring ISO-8859-1
        final String config = handing("utf-8", "", "\"encoding\": \"iso-8859-1\",", "café!?", """
                {"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "inner"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}, {"text": "!"}]},
                 "mode": "inner"}}""");
        assertThat(xml(config, "café\n".getBytes(StandardCharsets.UTF_8)))
                .contains("<seen>café</seen>", "<seen>café!</seen>");
    }

    @Test
    void aFieldOfARawRowIsReadInTheRunsEncoding() {
        // Raw is bytes and no text, so it is not passed on: read as raw, 0x80 would be U+0080
        // rather than the euro windows-1252 makes it, and "€5" would match nothing
        final String config = handing("windows-1252", "\"encoding\": \"raw\",", "", "€5", HAND_ON);
        assertThat(xml(config, new byte[]{(byte) 0x80, '5', '\n'})).contains("<seen>€5</seen>");
    }

    @Test
    void decodedBytesHandedToARawModeAreHandedAsTheyAre() {
        // The decoder's bytes are tagged UTF-8, and were made "text" in the run's encoding: 0xFF,
        // no UTF-8, became "?", and the raw template matching it matched nothing
        final String config = handing("raw", "\"declarations\": [{\"name\": \"decoded\", \"type\": \"scalar\"}],",
                "", "ÿ", """
                {"decode": {"select": [{"parts": [{"capture": {"group": 1}}]}], "codec": "base64",
                 "name": "decoded"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "decoded", "group": 0}}]},
                 "mode": "inner"}}""");
        assertThat(xml(config, "/w==\n".getBytes(StandardCharsets.US_ASCII))).contains("<seen>");
    }

    @Test
    void aTemplateHandedTextInTwoEncodingsReadsEachAsItIs() {
        // Which row a line is, and so which encoding the templates below it are handed, is the
        // data's to say: they are compiled for both, and each line's text read as it is. Read as
        // the run's ISO-8859-1 instead, the UTF-8 row's euro would be lost
        final String config = """
                {"name": "mixed", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "iso-8859-1"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "latin",
                   "match": {"regex": {"pattern": "L([^\\n]*)\\n"}},
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]},
                     "mode": "inner"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "unicode", "encoding": "utf-8",
                   "match": {"regex": {"pattern": "U([^\\n]*)\\n"}},
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]},
                     "mode": "inner"}}]},
                  {"id": "00000000-0000-0000-0000-000000000003", "name": "inner", "mode": "inner",
                   "match": {"regex": {"pattern": ".+"}},
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                     "mode": "deeper"}}]},
                  {"id": "00000000-0000-0000-0000-000000000004", "name": "deeper", "mode": "deeper",
                   "match": {"regex": {"pattern": "café.*"}},
                   "body": [{"element": {"name": "seen", "body": [{"value-of": {"parts":
                     [{"capture": {"group": 0}}]}}]}}]}
                 ]}
                """;
        final byte[] latin = "Lcafé 5\n".getBytes(StandardCharsets.ISO_8859_1);
        final byte[] unicode = "Ucafé €5\n".getBytes(StandardCharsets.UTF_8);
        final byte[] both = new byte[latin.length + unicode.length];
        System.arraycopy(latin, 0, both, 0, latin.length);
        System.arraycopy(unicode, 0, both, latin.length, unicode.length);
        assertThat(Shapeshifter.compile(ProjectReader.read(config)).warnings()).isEmpty();
        assertThat(xml(config, both)).contains("<seen>café 5</seen>", "<seen>café €5</seen>");
    }

    @Test
    void aStreamHandedToAModeCompiledForTwoEncodingsGoesToItsOwn() {
        // A stream is not converted, so it is handed to the candidates compiled for the encoding
        // it is in; handed to the run's, the UTF-8 row's "é" was two ISO-8859-1 letters
        final String config = """
                {"name": "streamed", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "iso-8859-1"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "latin",
                   "match": {"regex": {"pattern": "L([^\\n]*)\\n"}},
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]},
                     "mode": "inner"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "unicode", "encoding": "utf-8",
                   "declarations": [{"name": "payload", "type": "bytes"}],
                   "match": {"regex": {"pattern": "U([^\\n]*)\\n"}},
                   "captures": [{"name": "payload", "select": {"group": 1}}],
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "payload"}}]},
                     "mode": "inner"}}]},
                  {"id": "00000000-0000-0000-0000-000000000003", "name": "inner", "mode": "inner",
                   "match": {"regex": {"pattern": "café.*"}},
                   "body": [{"element": {"name": "seen", "body": [{"value-of": {"parts":
                     [{"capture": {"group": 0}}]}}]}}]}
                 ]}
                """;
        assertThat(xml(config, "Ucafé €5\n".getBytes(StandardCharsets.UTF_8))).contains("<seen>café €5</seen>");
    }

    @Test
    void theRootsAreHandedTheInputAsTheRunReadsItWhateverTheDocumentDeclares() {
        // The root's templates are handed the input itself; inheriting the document template's
        // UTF-8, the rows were compiled for bytes an ISO-8859-1 feed does not have
        final String config = handing("iso-8859-1", "", "", "café", HAND_ON)
                .replace("\"name\": \"source\", \"match\": \"source\"",
                        "\"name\": \"source\", \"encoding\": \"utf-8\", \"match\": \"source\"");
        assertThat(xml(config, "café\n".getBytes(StandardCharsets.ISO_8859_1))).contains("<seen>café</seen>");
    }

    @Test
    void aPatternAnInheritedEncodingCannotHoldIsRefusedSayingWhereTheEncodingCameFrom() {
        // The euro has no ISO-8859-1 byte, so the template's ISO-8859-1 compiling cannot match it;
        // its author never wrote that encoding, and is told where it came from
        final String config = """
                {"name": "refused", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "latin", "encoding": "iso-8859-1",
                   "match": {"regex": {"pattern": "L([^\\n]*)\\n"}},
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]},
                     "mode": "inner"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "unicode",
                   "match": {"regex": {"pattern": "U([^\\n]*)\\n"}},
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]},
                     "mode": "inner"}}]},
                  {"id": "00000000-0000-0000-0000-000000000003", "name": "inner", "mode": "inner",
                   "match": {"regex": {"pattern": "€5"}}, "body": []}
                 ]}
                """;
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(config)))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("has no encoding under iso-8859-1")
                .hasMessageContaining("(compiled for iso-8859-1, which it inherits from the templates handing it"
                                      + " text, 'latin', 'unicode': declare the template's encoding to say which"
                                      + " it reads)");
    }

    @Test
    void textHandedToAsciiAndUtf8CandidatesIsConvertedToUtf8() {
        // ASCII text is UTF-8 already, so candidates reading either read one encoding for what is
        // converted to them; counted as two, nothing was converted, and 0xE9 matched nothing
        final String config = handing("utf-8", "\"encoding\": \"iso-8859-1\",", "\"encoding\": \"utf-8\",",
                "café", HAND_ON).replace("\"templates\": [", """
                "templates": [
                  {"id": "00000000-0000-0000-0000-000000000004", "name": "plain", "mode": "inner",
                   "encoding": "us-ascii", "match": {"regex": {"pattern": "x"}}, "body": []},""");
        assertThat(xml(config, "café\n".getBytes(StandardCharsets.ISO_8859_1))).contains("<seen>café</seen>");
    }

    // A feed of lines in the source encoding given, each a row, whose body is the one given, and an
    // inner template matching the pattern given, which says what it saw. Each template's
    // declarations — an encoding, say — go before its match.
    private static String handing(final String source,
                                  final String row,
                                  final String inner,
                                  final String pattern,
                                  final String body) {
        return """
                {"name": "handing", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "%s"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"element": {"name": "rows", "body": [{"apply-templates": {"select": {"parts":
                     [{"capture": {"group": 0}}]}, "mode": "rows"}}]}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "rows", %s
                   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
                   "body": [%s]},
                  {"id": "00000000-0000-0000-0000-000000000003", "name": "inner", "mode": "inner", %s
                   "match": {"regex": {"pattern": "%s"}},
                   "body": [{"element": {"name": "seen", "body": [{"value-of": {"parts":
                     [{"capture": {"group": 0}}]}}]}}]}
                 ]}
                """.formatted(source, row, body, inner, pattern);
    }

    // The run's XML, once it has said nothing
    private static String xml(final String config, final byte[] input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.run(Shapeshifter.compile(ProjectReader.read(config)),
                new ByteArrayInputStream(input), new XmlByteSink(output));
        assertThat(messages).isEmpty();
        return output.toString(StandardCharsets.UTF_8);
    }

    @Test
    void structureIntoANonUtf8SinkIsRefused() {
        final String config = """
                {
                  "name": "structured", "version": 4,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "raw"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"element": {"name": "doc", "body": [{"text": "x"}]}}]}]
                }
                """;
        final List<Message> messages = Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(config)),
                new ByteArrayInputStream(new byte[]{'a'}),
                new ByteSink(new ByteArrayOutputStream(), Encoding.RAW));
        assertThat(messages).anyMatch(m -> m.severity() == Severity.FATAL
                && m.text().contains("does not carry structure"));
    }
}
