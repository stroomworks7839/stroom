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
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Message;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Engine behaviour the fixtures cannot reach, ported from the Rust crate's suite.
///
/// Every fixture fits in one buffer, so nothing in the corpus exercises chunking — the one
/// limitation this port deliberately kept (D33). No fixture uses `call-template` either.
/// Those are exactly the places where a port can be wrong and
/// still show 48 of 48.
class EngineBehaviourTest {

    private record Run(String output, List<Message> messages) {

    }

    private static Run run(final String json, final String input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(json)),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(output));
        return new Run(output.toString(StandardCharsets.UTF_8), messages);
    }

    /// Design 27 ruling 9: a regex node's flags are part of the pattern it compiles
    /// to, so a case-insensitive regex node matches upper case — they were read, written back
    /// and silently ignored because the interned key was text and encoding alone.
    @Test
    void regexNodeHonoursItsFlags() {
        final Run result = run("""
                {
                  "name": "flags", "version": 5,
                  "source": {"buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "declarations": [{"name": "word", "type": "scalar"}],
                     "match": {"pattern": {"sequence": [
                       {"tag": "L:"},
                       {"regex": "[a-z]+", "flags": {"case_insensitive": true}, "label": "word"},
                       {"tag": "\\n"}]}},
                     "captures": [{"name": "word", "select": {"label": "word"}}],
                     "body": [{"value-of": {"parts": [{"capture": {"var_id": "word", "group": 0}}]}},
                              {"text": ";"}]}
                  ]
                }
                """, "L:def\nL:ABC\n");
        assertThat(result.output()).as(result.messages().toString()).isEqualTo("def;ABC;");
    }

    /// Design 27 phase 2: a UTF-16 byte-order mark reaching the window means the source was
    /// declared as something else — a UTF-16 source is transcoded whole before the window sees
    /// it — so the run is refused by name rather than matching UTF-8 machines against UTF-16
    /// bytes, streamed and whole-buffer alike.
    @Test
    void utf16ByteOrderMarkOnAUtf8SourceIsRefusedByName() {
        final byte[] input = {(byte) 0xFF, (byte) 0xFE, 'a', 0, '\n', 0};
        final var compiled = Shapeshifter.compile(ProjectReader.read(lines(2000)));
        for (final boolean whole : new boolean[]{false, true}) {
            final ByteArrayOutputStream output = new ByteArrayOutputStream();
            final List<Message> messages = whole
                    ? Shapeshifter.runWhole(compiled, input, new XmlByteSink(output))
                    : Shapeshifter.run(compiled, new ByteArrayInputStream(input), new XmlByteSink(output));
            assertThat(messages).as("whole=" + whole).singleElement().satisfies(message -> {
                assertThat(message.severity()).isEqualTo(Severity.FATAL);
                assertThat(message.text()).contains("begins with a utf-16le byte-order mark")
                        .contains("declared utf-8").contains("declare utf-16le on the source");
            });
            assertThat(output.size()).as("whole=" + whole).isZero();
        }
    }

    /// A template applying its own mode to part of its match hands it back to itself, and
    /// `max_depth` cuts the recursion: no prefix marks the mode as recursive (D48, amended).
    @Test
    void recursiveModeHandsTheMatchBackToItselfUntilMaxDepth() {
        assertThat(run(recursion(64), "abc\n").output()).isEqualTo("<a><b><c>;");
        // The row's own apply is depth 0, so a limit of 2 allows the head twice.
        assertThat(run(recursion(2), "abc\n").output()).as("max_depth cuts the recursion")
                .isEqualTo("<a><b>;");
    }

    /// A template that writes its first character and hands the rest back to its own mode.
    private static String recursion(final int maxDepth) {
        return """
                {
                  "name": "rec", "version": 5,
                  "source": {"buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]},
                                                   "mode": "head", "max_depth": %d}},
                              {"text": ";"}]},
                    {"id": "00000000-0000-0000-0000-000000000003", "name": "head", "mode": "head",
                     "match": {"regex": {"pattern": "^(.)(.*)$"}},
                     "body": [{"text": "<"}, {"value-of": {"parts": [{"capture": {"group": 1}}]}}, {"text": ">"},
                              {"apply-templates": {"select": {"parts": [{"capture": {"group": 2}}]},
                                                   "mode": "head", "max_depth": %d}}]}
                  ]
                }
                """.formatted(maxDepth, maxDepth);
    }

    /// E41, ruled 2026-09-06: a variable's text is the bytes its body wrote — a body that writes
    /// elements leaves no serialiser newlines or indent inside the value.
    @Test
    void variableHoldsWhatItsBodyWroteWithoutLayout() {
        final Run result = run("""
                {
                  "name": "var", "version": 5,
                  "source": {"buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "declarations": [{"name": "v", "type": "scalar"}],
                     "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
                     "body": [{"variable": {"name": "v", "body": [
                                 {"element": {"name": "a", "body": [
                                   {"element": {"name": "b", "body": [
                                     {"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]}}]}},
                              {"element": {"name": "out", "body": [
                                 {"value-of": {"parts": [{"capture": {"var_id": "v", "group": 0}}]}}]}}]}
                  ]
                }
                """, "x\n");
        assertThat(result.output()).as(result.messages().toString())
                .contains("<out>&lt;a&gt;&lt;b&gt;x&lt;/b&gt;&lt;/a&gt;</out>");
    }

    /// A configuration that writes each line of its input in brackets.
    private static String lines(final int bufferSize) {
        return """
                {
                  "name": "lines", "version": 3,
                  "source": {"buffer_size": SIZE, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "row",
                     "match": {"delimiter": {"delimiter": "\\n"}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]}
                  ]
                }
                """.replace("SIZE", Integer.toString(bufferSize));
    }

    // -----------------------------------------------------------------------------------
    // Chunking
    // -----------------------------------------------------------------------------------

    @Test
    void readsInputLongerThanOneBuffer() {
        // Six records over a four-byte buffer: the window slides and refills as records
        // consume from its front (E13).
        final Run result = run(lines(4), "a\nb\nc\nd\ne\nf\n");
        assertThat(result.output()).isEqualTo("[a][b][c][d][e][f]");
        assertThat(result.messages()).isEmpty();
    }

    @Test
    void recordsMayStraddleWhereAReadHappenedToEnd() {
        // The E13 fix: with a six-byte window, "cdef\n" begins inside the first read and ends
        // in the second. The fixed-chunk engine failed it for its position; the sliding window
        // parses it because it fits. Failures depend on record size, never on stream position.
        final Run result = run("""
                {
                  "name": "straddle", "version": 3,
                  "source": {"buffer_size": 6, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "row",
                     "match": {"regex": {"pattern": "([a-z]+)\\n"}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]}
                  ]
                }
                """, "ab\ncdef\n");
        assertThat(result.output()).isEqualTo("[ab][cdef]");
        assertThat(result.messages()).isEmpty();
    }

    @Test
    void minimumMatchesAreCountedOverTheWholeStream() {
        // Three matches spread across several window fills satisfy min_match 3 — the counts
        // live for the stream, as DS3's do, not per read (E13).
        final Run result = run("""
                {
                  "name": "minmatch", "version": 3,
                  "source": {"buffer_size": 4, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "row",
                     "match": {"regex": {"pattern": "([a-z])\\n"}},
                     "match_limits": {"min_match": 3},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]}
                  ]
                }
                """, "a\nb\nc\n");
        assertThat(result.output()).isEqualTo("[a][b][c]");
        assertThat(result.messages()).isEmpty();
    }

    @Test
    void failsWhenARecordIsLargerThanTheBuffer() {
        // A record longer than the window cannot be matched whole, and nothing correct can follow
        // it — the next window would begin in its middle — so the run fails rather than emitting
        // half of it (design 23 §5.1: DS3's contract, sharpened from a warning to a fatal).
        final Run result = run(lines(4), "abcdefgh\n");
        assertThat(result.messages()).isNotEmpty();
        assertThat(result.messages().getFirst().severity()).isEqualTo(Severity.FATAL);
        assertThat(result.messages().getFirst().text())
                .contains("needs more than the buffer holds to decide its match")
                .contains("larger than source buffer_size");
    }

    @Test
    void ignoreErrorsDoesNotDowngradeTheTooLargeRecord() {
        // ignore_errors is for skipping past something; a record that does not fit has nowhere
        // to skip to.
        final Run result = run(lines(4).replace("\"ignore_errors\": false", "\"ignore_errors\": true"),
                "abcdefgh\n");
        assertThat(result.messages()).isNotEmpty();
        assertThat(result.messages().getFirst().severity()).isEqualTo(Severity.FATAL);
        assertThat(result.messages().getFirst().text()).contains("larger than source buffer_size");
    }

    @Test
    void refusesAnEndAnchoredMatchAgainstAFullBuffersEdge() {
        // For an end-of-input-anchored pattern the full-buffer warning case is not a maybe:
        // every match ends exactly at the region end, so matching to the edge of a full
        // buffer with input unread has provably matched the wrong end. The published
        // trailing-anchor fact upgrades the warning to an error.
        final Run result = run("""
                {
                  "name": "endanchored", "version": 3,
                  "source": {"buffer_size": 4, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "tail", "mode": "row",
                     "match": {"regex": {"pattern": "([a-z]+)$"}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]}
                  ]
                }
                """, "abcdefgh");
        // The end-anchored case is no longer special: every root match that fills the window
        // with input unread is the same fatal (design 23 §5.1).
        assertThat(result.messages()).isNotEmpty();
        assertThat(result.messages().getFirst().severity()).isEqualTo(Severity.FATAL);
        assertThat(result.messages().getFirst().text())
                .contains("larger than source buffer_size");
    }

    @Test
    void anInputExactlyTheBufferSizeIsNotTruncation() {
        // "The window is full" and "the stream is exhausted" coincided here, and the audit
        // caught the end-anchored refusal dropping a correct record for it: eof only meant
        // the -1 had not been read yet. The probe byte settles it.
        final Run result = run("""
                {
                  "name": "exact", "version": 3,
                  "source": {"buffer_size": 8, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "tail", "mode": "row",
                     "match": {"regex": {"pattern": "([a-z]+)$"}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]}
                  ]
                }
                """, "abcdefgh");
        assertThat(result.output()).isEqualTo("[abcdefgh]");
        assertThat(result.messages()).isEmpty();
    }

    @Test
    void ignoreErrorsDoesNotDowngradeTheEndAnchoredRefusalEither() {
        // Design 23 §5.1 reversed the earlier escape hatch: a record that does not fit the window
        // has nowhere to skip to, so ignore_errors leaves it fatal and nothing half-written
        // reaches the output.
        final Run result = run("""
                {
                  "name": "endanchoredlax", "version": 3,
                  "source": {"buffer_size": 4, "ignore_errors": true, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "tail", "mode": "row",
                     "match": {"regex": {"pattern": "([a-z]+)$"}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]}
                  ]
                }
                """, "abcdefgh");
        assertThat(result.output()).isEmpty();
        assertThat(result.messages()).isNotEmpty();
        assertThat(result.messages().getFirst().severity()).isEqualTo(Severity.FATAL);
        assertThat(result.messages().getFirst().text()).contains("larger than source buffer_size");
    }

    @Test
    void doesNotWarnWhenTheBufferMerelyRanOut() {
        // The last buffer of a stream is short, and consuming all of it means the input ended —
        // not that a record was cut in half.
        assertThat(run(lines(1024), "a\nb\n").messages()).isEmpty();
    }

    // -----------------------------------------------------------------------------------
    // Named templates
    // -----------------------------------------------------------------------------------

    @Test
    void switchTakesTheFirstMatchingCaseAndOtherwiseTheDefault() {
        // Design 29 phase 3 turned the authored case scan into a table. The scan took the first
        // case whose value matched, so a value written twice still runs the first branch, and a
        // select matching nothing reaches the default.
        final Run result = run("""
                {
                  "name": "switching", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "match": {"delimiter": {"delimiter": "\\n"}},
                     "body": [{"switch": {
                       "select": {"parts": [{"capture": {"group": 1}}]},
                       "cases": [
                         {"value": "a", "body": [{"value-of": {"parts": [{"text": "[A]"}]}}]},
                         {"value": "b", "body": [{"value-of": {"parts": [{"text": "[B]"}]}}]},
                         {"value": "a", "body": [{"value-of": {"parts": [{"text": "[second a]"}]}}]},
                         {"value": "quiet", "body": []}],
                       "default": [{"value-of": {"parts": [{"text": "[?]"}]}}]}}]}
                  ]
                }
                """, "a\nb\nz\nquiet\n");

        // 'a' takes the first of its two branches; 'z' matches nothing and takes the default;
        // 'quiet' matches a case with an empty body, which is not the same as not matching.
        assertThat(result.output()).isEqualTo("[A][B][?]");
    }

    @Test
    void valueMapFallsBackToItsDefault() {
        // The other half of the same rewrite: a lookup that misses produces the declared
        // default, and where none is declared, nothing.
        final Run mapped = run(valueMapConfig(", \"default\": \"none\""), "Jan\nzzz\n");
        assertThat(mapped.output()).isEqualTo("01none");

        final Run undeclared = run(valueMapConfig(""), "Jan\nzzz\n");
        assertThat(undeclared.output()).isEqualTo("01");
    }

    private static String valueMapConfig(final String defaultClause) {
        return """
                {
                  "name": "mapping", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "declarations": [{"name": "months", "type": "map",
                       "entries": [{"from": "Jan", "to": "01"}, {"from": "Feb", "to": "02"}]}],
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "match": {"delimiter": {"delimiter": "\\n"}},
                     "body": [{"value-of": {"parts": [{"get": {"of": "months",
                       "key": {"parts": [{"capture": {"group": 1}}]}DEFAULT}}]}}]}
                  ]
                }
                """.replace("DEFAULT", defaultClause);
    }

    @Test
    void callsANamedTemplateWithParameters() {
        final Run result = run("""
                {
                  "name": "call", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "match": {"delimiter": {"delimiter": "\\n"}},
                     "body": [{"call-template": {"name": "wrap", "with-param": [
                       ["label", {"parts": [{"text": "row"}]}],
                       ["value", {"parts": [{"capture": {"group": 1}}]}]]}}]},
                    {"id": "00000000-0000-0000-0000-000000000003", "name": "wrap",
                     "param": [{"name": "label"}, {"name": "sep", "default": "="}, {"name": "value"}],
                     "body": [{"value-of": {"parts": [
                       {"capture": {"var_id": "label", "group": 0}},
                       {"capture": {"var_id": "sep", "group": 0}},
                       {"capture": {"var_id": "value", "group": 0}},
                       {"text": ";"}]}}]}
                  ]
                }
                """, "a\nb\n");

        // "sep" was not supplied, so its declared default applies.
        assertThat(result.output()).isEqualTo("row=a;row=b;");
    }

    /// `image()` is the text a match was made of: a byte match's group 0, which for a delimiter is
    /// the segment with its delimiter, beside the field its body runs over (design 52 F3).
    @Test
    void aByteMatchsImageIsItsGroupZero() {
        final Run result = run("""
                {
                  "name": "image", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "match": {"delimiter": {"delimiter": ","}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"function": {"name": "image"}}, {"text": "|"},
                       {"capture": {"group": 1}}, {"text": "]"}]}}]}
                  ]
                }
                """, "a,b,");

        assertThat(result.output()).isEqualTo("[a,|a][b,|b]");
    }

    /// An apply's `with-param` binds the parameters the template it reaches declares, as a call's
    /// does; one it does not pass is the default (design 52 F1, which found both read as absent).
    @Test
    void applyTemplatesPassesItsParametersToTheTemplateItReaches() {
        final String json = """
                {
                  "name": "apply-params", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"WITH}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "param": [{"name": "label"}, {"name": "sep", "default": "="}],
                     "match": {"delimiter": {"delimiter": "\\n"}},
                     "body": [{"value-of": {"parts": [
                       {"capture": {"var_id": "label", "group": 0}},
                       {"capture": {"var_id": "sep", "group": 0}},
                       {"capture": {"group": 1}},
                       {"text": ";"}]}}]}
                  ]
                }
                """;
        final Run passed = run(json.replace("WITH",
                ", \"with-param\": [[\"label\", {\"parts\": [{\"text\": \"row\"}]}]]"), "a\nb\n");
        final Run none = run(json.replace("WITH", ""), "a\nb\n");

        assertThat(passed.output()).isEqualTo("row=a;row=b;");
        assertThat(none.output()).isEqualTo("=a;=b;");
    }

    /// An apply's arguments bind the templates its own level reaches and no deeper: a dispatch
    /// that passes none, inside one that did, finds its parameter of the same name its default
    /// (XSLT's parameters, not its tunnel parameters).
    @Test
    void applyTemplatesParametersDoNotTunnel() {
        final Run result = run("""
                {
                  "name": "no-tunnel", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                       "mode": "row", "with-param": [["label", {"parts": [{"text": "outer"}]}]]}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "param": [{"name": "label"}],
                     "match": {"delimiter": {"delimiter": "\\n"}},
                     "body": [{"value-of": {"parts": [{"capture": {"var_id": "label", "group": 0}},
                                                      {"text": ":"}]}},
                              {"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]},
                                                   "mode": "field"}}]},
                    {"id": "00000000-0000-0000-0000-000000000003", "name": "field", "mode": "field",
                     "param": [{"name": "label", "default": "none"}],
                     "match": {"regex": {"pattern": ".+"}},
                     "body": [{"value-of": {"parts": [{"capture": {"var_id": "label", "group": 0}},
                                                      {"text": ";"}]}}]}
                  ]
                }
                """, "a\nb\n");

        assertThat(result.output()).isEqualTo("outer:none;outer:none;");
    }

    @Test
    void parametersDoNotOutliveTheCall() {
        // Each call gets its own scope, so one call's arguments cannot be read by the next.
        final Run result = run("""
                {
                  "name": "scope", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "declarations": [{"name": "p", "type": "scalar"}],
                     "match": {"delimiter": {"delimiter": "\\n"}},
                     "body": [
                       {"call-template": {"name": "inner", "with-param": [
                         ["p", {"parts": [{"capture": {"group": 1}}]}]]}},
                       {"value-of": {"parts": [{"text": "<"},
                                               {"capture": {"var_id": "p", "group": 0}},
                                               {"text": ">"}]}}]},
                    {"id": "00000000-0000-0000-0000-000000000003", "name": "inner",
                     "param": [{"name": "p"}],
                     "body": [{"value-of": {"parts": [{"capture": {"var_id": "p", "group": 0}}]}}]}
                  ]
                }
                """, "a\n");

        // The parameter is visible inside the call and gone after it.
        assertThat(result.output()).isEqualTo("a<>");
    }

    @Test
    void parametersShadowCapturesOfTheSameName() {
        // The audit found call() writing through its own scope: a parameter named like any
        // capture landed in the global store and clobbered it. The parameter must shadow the
        // capture inside the call and leave it untouched after.
        final Run result = run("""
                {
                  "name": "shadow", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "declarations": [{"name": "c", "type": "scalar"}],
                     "match": {"delimiter": {"delimiter": "\\n"}},
                     "captures": [{"name": "c", "select": {"group": 1}}],
                     "body": [
                       {"call-template": {"name": "inner", "with-param": [
                         ["c", {"parts": [{"text": "X"}]}]]}},
                       {"value-of": {"parts": [{"text": "<"},
                                               {"capture": {"var_id": "c", "group": 0}},
                                               {"text": ">"}]}}]},
                    {"id": "00000000-0000-0000-0000-000000000003", "name": "inner",
                     "param": [{"name": "c"}],
                     "body": [{"value-of": {"parts": [{"capture": {"var_id": "c", "group": 0}}]}}]}
                  ]
                }
                """, "a\n");

        // Inside the call, c is the parameter; after it, c is the capture again.
        assertThat(result.output()).isEqualTo("X<a>");
    }

    // -----------------------------------------------------------------------------------
    // Conditions
    // -----------------------------------------------------------------------------------

    @Test
    void conditionsThatFailStopATemplateMatching() {
        final String config = """
                {
                  "name": "conditions", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "conditional", "mode": "row",
                     "match": {"delimiter": {"delimiter": "\\n"},
                               "conditions": {"test": {"eq": {
                                       "left": {"ref": {"parts": [{"text": "no"}]}, "as": "string"},
                                       "right": {"value": "yes", "as": "string"}}}}},
                     "body": [{"text": "matched"}]}
                  ]
                }
                """;
        final Run result = run(config, "a\nb\n");

        // Nothing is written, and the report that follows accuses nobody in particular: conditions
        // that fail are a template declining, so what gets reported is the level's
        // failure to match the content — DS3's own message — not the template's failure to
        // consume it (D34).
        assertThat(result.output()).isEmpty();
        assertThat(result.messages()).hasSize(1);
        assertThat(result.messages().getFirst().severity()).isEqualTo(Severity.ERROR);
        assertThat(result.messages().getFirst().text())
                .contains("Expressions failed to match all of the content");
    }

    // -----------------------------------------------------------------------------------
    // Messages
    // -----------------------------------------------------------------------------------

    @Test
    void unmatchedContentIsReportedOncePerLevelAndGatedByTheContainer() {
        // A template matches the first line and nothing can match the rest. The report belongs
        // to the level, fires once, and is gated the way DS3 gates it: by the container — the
        // source configuration at the root, or the dispatching directive below it — never by
        // the templates inside.
        final String config = """
                {
                  "name": "leftover", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": SOURCE_IGNORE, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"DIRECTIVE_IGNORE}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "match": {"regex": {"pattern": "^a\\n"}},
                     "body": [{"text": "[a]"}]}
                  ]
                }
                """;
        final String plain = config.replace("SOURCE_IGNORE", "false").replace("DIRECTIVE_IGNORE", "");

        final Run reported = run(plain, "a\nBAD");
        assertThat(reported.output()).isEqualTo("[a]");
        assertThat(reported.messages()).hasSize(1);
        assertThat(reported.messages().getFirst().severity()).isEqualTo(Severity.ERROR);
        assertThat(reported.messages().getFirst().text())
                .contains("Expressions failed to match all of the content")
                .contains("[BAD]");

        // The root gate: DS3's ignoreErrors on the dataSplitter element itself.
        assertThat(run(config.replace("SOURCE_IGNORE", "true").replace("DIRECTIVE_IGNORE", ""),
                "a\nBAD").messages()).isEmpty();

        // The directive gate: DS3's ignoreErrors on the group whose content is dispatched.
        assertThat(run(plain.replace("\"mode\": \"row\"", "\"mode\": \"row\", \"ignore_errors\": true"),
                "a\nBAD").messages()).isEmpty();
    }

    @Test
    void reportsWhenATemplateMatchedTooFewTimes() {
        final Run result = run("""
                {
                  "name": "min", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                     "match": {"regex": {"pattern": "^nomatch$"}},
                     "match_limits": {"min_match": 2, "max_match": -1}, "ignore_errors": true,
                     "body": [{"text": "x"}]}
                  ]
                }
                """, "abc");

        // One message, not two: the minimum-match error already explains the unmatched
        // content, so the level's own report stands down — which is exactly the shape of
        // Stroom's record for fixture 014.
        assertThat(result.messages()).hasSize(1);
        assertThat(result.messages().getFirst().severity()).isEqualTo(Severity.ERROR);
        assertThat(result.messages().getFirst().text())
                .contains("did not match the required number of times (match count: 0)");
    }

    // -----------------------------------------------------------------------------------
    // Dispatch (D34 / E17)
    // -----------------------------------------------------------------------------------

    @Test
    void dispatchReopensTheChoiceAfterEveryMatch() {
        // Interleaved record kinds, each with its own anchored template. Under per-template
        // exhaustion this cannot work — A finishes, B finishes, and the third line is stranded.
        // Under (A|B|C)* each pass re-opens the choice from the first template, which is DS3's
        // model and the whole point of E17.
        final Run result = run("""
                {
                  "name": "interleave", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "a", "mode": "row",
                     "match": {"regex": {"pattern": "^a=([0-9]+)[|]"}},
                     "body": [{"value-of": {"parts": [{"text": "[A:"}, {"capture": {"group": 1}},
                                                      {"text": "]"}]}}]},
                    {"id": "00000000-0000-0000-0000-000000000003", "name": "b", "mode": "row",
                     "match": {"regex": {"pattern": "^b=([0-9]+)[|]"}},
                     "body": [{"value-of": {"parts": [{"text": "[B:"}, {"capture": {"group": 1}},
                                                      {"text": "]"}]}}]}
                  ]
                }
                """, "a=1|b=2|a=3|");

        assertThat(result.output()).isEqualTo("[A:1][B:2][A:3]");
        assertThat(result.messages()).isEmpty();
    }

    @Test
    void passIsWonByTheEarliestMatchNotByListOrder() {
        // Lax's winner is the match that starts first in the data (design 54 Q2): 'late' is listed
        // first but matches later, so 'early' takes the head it was named for, and 'late' the rest.
        // Under list order 'late' won and the head was skipped.
        final Run result = run("""
                {
                  "name": "skip", "version": 3,
                  "source": {"dispatch": "lax", "buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "late", "mode": "row",
                     "match": {"regex": {"pattern": "ZZ"}},
                     "body": [{"text": "[late]"}]},
                    {"id": "00000000-0000-0000-0000-000000000003", "name": "early", "mode": "row",
                     "match": {"regex": {"pattern": "^head"}},
                     "body": [{"text": "[early]"}]}
                  ]
                }
                """, "headZZ");

        assertThat(result.output()).isEqualTo("[early][late]");
        assertThat(result.messages()).isEmpty();
    }

    @Test
    void aTieIsWonByListOrderAndTheSkipIsReported() {
        // Two templates whose matches start at the same place: the one listed first wins, whatever
        // either takes, and what both searched past is consumed with a report naming it.
        final Run result = run("""
                {
                  "name": "tie", "version": 3,
                  "source": {"dispatch": "lax", "buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "short", "mode": "row",
                     "match": {"regex": {"pattern": "Z"}},
                     "body": [{"text": "[short]"}]},
                    {"id": "00000000-0000-0000-0000-000000000003", "name": "long", "mode": "row",
                     "match": {"regex": {"pattern": "ZZ"}},
                     "body": [{"text": "[long]"}]}
                  ]
                }
                """, "headZZ");

        assertThat(result.output()).isEqualTo("[short][short]");
        assertThat(result.messages()).singleElement().satisfies(message -> {
            assertThat(message.severity()).isEqualTo(Severity.ERROR);
            assertThat(message.text()).contains("'short' failed to match from the start of the content")
                    .contains("[head]");
        });
    }

    @Test
    void theOriginalWinSecConfigurationNoLongerStrandsTheObjectBlock() throws Exception {
        // The configuration E6 and E16 fixed, exactly as it was before the fixes (git,
        // 6907ad310c^). Under list order a field template listed before the Object block's, and
        // matching after it, won the pass and stranded the block, which the skip report named.
        // The earliest match now wins (design 54 Q2), so the block is read in the data's order,
        // as the fixed configuration reads it.
        final String config;
        try (InputStream in = EngineBehaviourTest.class.getResourceAsStream("/e17/win_sec-original.project.json")) {
            config = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        final Run result = run(config, new String(
                stroom.shapeshifter.engine.fixture.FixtureLedger.bytes("projects/win_sec/input.txt"),
                StandardCharsets.UTF_8));

        assertThat(result.output().split("<Data Name=\"ObjectServer\" Value=\"Security\"/>", -1)).hasSize(3);
    }

    @Test
    void multilineAnchorsAreNotMistakenForStartAnchors() {
        // Compile-time anchoring detection (D35's first optimisation) dispatches provably
        // start-anchored patterns as one attempt at the cursor. (?m) turns ^ into a line
        // anchor, so this pattern can legitimately match past the cursor — the detection must
        // leave it on the search path, and the skip must be reported as ever.
        final Run result = run("""
                {
                  "name": "multiline", "version": 3,
                  "source": {"dispatch": "lax", "buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "x", "mode": "row",
                     "match": {"regex": {"pattern": "(?m)^x=([0-9])"}},
                     "body": [{"value-of": {"parts": [{"text": "[X:"}, {"capture": {"group": 1}},
                                                      {"text": "]"}]}}]}
                  ]
                }
                """, "skip\nx=7");

        assertThat(result.output()).isEqualTo("[X:7]");
        assertThat(result.messages()).anyMatch(message ->
                message.text().contains("failed to match from the start of the content"));
    }

    // -----------------------------------------------------------------------------------
    // Capture lifecycle (E19)
    // -----------------------------------------------------------------------------------

    /// Records of x= items; each record prints its most recent captured value afterwards.
    private static final String STALE_CONFIG = """
            {
              "name": "stale", "version": 3,
              "source": {"buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
              "templates": [
                {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                 "declarations": [{"name": "val", "type": "scalar"}],
                 "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                               "mode": "rec"}}]},
                {"id": "00000000-0000-0000-0000-000000000002", "name": "rec", "mode": "rec",
                 "match": {"delimiter": {"delimiter": ";"}},
                 "body": [
                   {"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]},
                                        "mode": "item"}},
                   {"value-of": {"parts": [{"text": "<"},
                                           {"capture": {"var_id": "val", "group": 0}},
                                           {"text": ">"}]}}]},
                {"id": "00000000-0000-0000-0000-000000000003", "name": "item", "mode": "item",
                 "match": {"regex": {"pattern": "x=([a-z]+),?"}},
                 "captures": [{"name": "val", "select": {"group": 1}}],
                 "body": []}
              ]
            }
            """;

    /// The same rule on a list declared for the run, which is where it is load-bearing under
    /// design 35: a capture's list restarts at the template's first match of a sequence (DS3's
    /// `parentMatchCount == 0` clear), so a record with fewer matches than the last does
    /// not read the last one's tail. Restore-on-exit cannot replace this for a run-lifetime list.
    @Test
    void newMatchSequenceRestartsTheCapturesList() {
        final String listed = STALE_CONFIG
                .replace("{\"name\": \"val\", \"type\": \"scalar\"}", "{\"name\": \"val\", \"type\": \"list\"}")
                .replace("{\"capture\": {\"var_id\": \"val\", \"group\": 0}}", "{\"last\": {\"of\": \"val\"}}");
        assertThat(run(listed, "x=a,x=b;x=c").output()).isEqualTo("<b><c>");
    }

    @Test
    void newMatchSequenceClearsTheCapturesList() {
        // Record 1 captures twice, record 2 once. Without DS3's clear-on-new-sequence rule the
        // second record's read finds record 1's tail sitting past its own single value — the
        // divergence E19 fixed.
        assertThat(run(STALE_CONFIG, "x=a,x=b;x=c").output()).isEqualTo("<b><c>");
    }

    @Test
    void templateThatNeverMatchesLeavesItsVariableUntouched() {
        // Under design 35 the leak is a declaration: val is declared on the source, so it lasts
        // the run and a record that never binds it reads what the last one bound — DS3's
        // lifetime, said by where the declaration is written rather than by a clearing rule.
        // The other half of E19, pinned as DS3-faithful rather than fixed: when the template
        // never matches at all, nothing clears, and the reference reads the previous record's
        // value. Real DS3 does exactly this — its clear only happens on the first *store* of a
        // sequence, and a template that never matches never stores. A configuration that does
        // not want the leak anchors its patterns and lets absence mean absence per record type,
        // or tests its references.
        assertThat(run(STALE_CONFIG, "x=a,x=b;y=z").output()).isEqualTo("<b><b>");
    }

    // -----------------------------------------------------------------------------------
    // Configuration errors
    // -----------------------------------------------------------------------------------

    @Test
    void refusesAPatternReferenceToNothing() {
        // A ref names the regex library's standard entries; one it does not have is refused by
        // name at compile time, not discovered as a non-match.
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read("""
                {
                  "name": "missing", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "t", "match":
                     {"pattern": {"ref": "noSuchThing"}}}]
                }
                """)))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("no matcher named 'noSuchThing'");
    }

    @Test
    void allowsALibraryPatternUsedTwiceInDifferentPlaces() {
        final String reused = """
                {
                  "name": "reuse", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "t", "match":
                     {"pattern": {"sequence": [{"ref": "digits"}, {"tag": "-"}, {"ref": "digits"}]}}}]
                }
                """;
        assertThat(Shapeshifter.compile(ProjectReader.read(reused))).isNotNull();
    }

    @Test
    void refusesACallToATemplateThatDoesNotExist() {
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read("""
                {
                  "name": "typo", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"call-template": {"name": "wrpa", "with-param": []}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "wrap",
                     "body": [{"text": "x"}]}
                  ]
                }
                """)))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("'wrpa'")
                .hasMessageContaining("does not exist");
    }

    /// The closing-quote trim belongs to fields that opened with a quote. A field that merely
    /// ends in the container byte is text, and used to lose that byte.
    @Test
    void trimsAClosingContainerOnlyForAFieldThatOpenedWithOne() {
        final String config = """
                {
                  "name": "csv", "version": 3,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "field"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "field", "mode": "field",
                     "match": {"delimiter": {"delimiter": ",", "container_start": "\\"",
                                             "container_end": "\\""}},
                     "body": [{"value-of": {"parts": [
                       {"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]}
                  ]
                }
                """;

        // Never opened a quote: every byte the author wrote survives.
        assertThat(run(config, "a\"b\",c").output()).isEqualTo("[a\"b\"][c]");

        // Opened with one: the quotes are the container, and the trim still does its job.
        assertThat(run(config, "\"a\",\"b\"").output()).isEqualTo("[a][b]");
    }
}
