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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.engine.fixture.EngineHarness;

import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// One bytes type (design 51 M5, step 2a): bytes held, as a match makes them, and bytes over a
/// source, the input a stream root holds, are one declared type. Either is measured, sliced and
/// read within a limit, compared equal or not, and handed to a called template's parameter as it
/// is.
class TestBytesValues {

    // A stream root holding its input as `file`, its body and the templates it calls as a test says
    private static final String ROOT = """
            {"name": "bytes_root", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "ENCODING"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "declarations": [{"name": "file", "type": "bytes"}],
               "captures": [{"name": "file", "select": {"group": 0}}],
               "body": BODY},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "show",
               "param": [{"name": "p"}],
               "body": SHOW},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "pass",
               "param": [{"name": "q"}],
               "body": [{"call-template": {"name": "show", "with-param": [["p", @q]]}}]}
             ]}
            """;

    // Each line's payload, its group 1, captured into `payload`, held as the match made it
    private static final String LINES = """
            {"name": "bytes_lines", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "ENCODING"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
               "declarations": [{"name": "payload", "type": "bytes"}],
               "match": {"regex": {"pattern": "<p>(.*)</p>\\\\n"}},
               "captures": [{"name": "payload", "select": {"group": 1}}],
               "body": BODY},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "show",
               "param": [{"name": "p"}],
               "body": SHOW}
             ]}
            """;

    // What `show` writes of its parameter: its size, its first two bytes and the whole, read as text
    private static final String SHOW_ALL = """
            [{"value-of": {"parts": [{"size": {"of": "p"}}, {"text": "|"},
              {"bytes": {"of": {"parts": [{"slice": {"of": "p", "from": 0, "length": 2}}]}, "limit": 10}},
              {"text": "|"}, {"bytes": {"of": "p", "limit": 100}}, {"text": ";"}]}}]""";

    private static final String NONE = "[]";

    @Test
    void heldBytesAreCountedInTheBytesAsRead() {
        // A single-byte feed's group is held as it was read: its size is its bytes there, not the
        // UTF-8 form's, and a slice is a part of those bytes, read back as that encoding's text
        final String body = """
                [{"value-of": {"parts": [{"size": {"of": "payload"}}, {"text": "|"},
                  {"bytes": {"of": {"parts": [{"slice": {"of": "payload", "from": 1, "length": 3}}]}, "limit": 10}},
                  {"text": "\\n"}]}}]""";

        final EngineHarness.Outcome outcome = run(LINES, "windows-1252", body, NONE, "<p>café €1</p>\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(text(outcome)).isEqualTo("7|afé\n");
    }

    /// A slice of held bytes from before their first is refused, as a slice of a stream is
    /// (design 50 S18): the run ends saying so, rather than reading what is not there.
    @Test
    void aSliceOfHeldBytesFromBeforeTheirFirstEndsTheRunSayingSo() {
        final String body = """
                [{"value-of": {"parts": [
                  {"bytes": {"of": {"parts": [{"slice": {"of": "payload", "from": -1, "length": 2}}]}, "limit": 10}},
                  {"text": ";"}]}}]""";

        final EngineHarness.Outcome outcome = run(LINES, "utf-8", body, NONE, "<p>abcd</p>\n");

        assertThat(text(outcome)).isEmpty();
        assertThat(outcome.messages()).extracting(EngineHarness.Message::toString).containsExactly(
                "Fatal\tReading bytes: 4 bytes have no slice of 2 bytes from byte -1");
    }

    /// A slice of the input from before its first byte is refused (design 50 S18): the run ends
    /// saying so.
    @Test
    void aSliceOfTheInputFromBeforeItsStartEndsTheRunSayingSo() {
        final String body = """
                [{"value-of": {"parts": [
                  {"bytes": {"of": {"parts": [{"slice": {"of": "file", "from": -1, "length": 2}}]},
                             "limit": 10}}]}}]""";

        final EngineHarness.Outcome outcome = run(ROOT, "utf-8", body, NONE, "PK..PK");

        assertThat(text(outcome)).isEmpty();
        assertThat(outcome.messages()).extracting(EngineHarness.Message::toString).containsExactly(
                "Fatal\tReading bytes: slice starts at byte -1, and a slice starts at byte 0 or after it");
    }

    @Test
    void heldBytesAreReadToTheirLimitAndRefusedOnePast() {
        final String body = """
                [{"value-of": {"parts": [{"bytes": {"of": @payload, "limit": 4}}, {"text": ";"}]}}]""";

        final EngineHarness.Outcome outcome = run(LINES, "utf-8", body, NONE, "<p>abcd</p>\n<p>abcde</p>\n");

        assertThat(text(outcome)).isEqualTo("abcd;");
        assertThat(outcome.messages()).extracting(EngineHarness.Message::toString).containsExactly(
                "Fatal\tReading bytes: bytes reads at most 4 bytes, and these are 5");
    }

    @Test
    void bytesOverTheInputCompareEqualOrNot() {
        final String body = """
                [{"if": {"test": {"eq": {"left": {"ref": {"parts": [{"slice": {"of": "file", "from": 0,
                  "length": 2}}]}}, "right": {"value": "PK"}}}, "then": [{"text": "zip;"}]}},
                 {"if": {"test": {"ne": {"left": {"ref": @file}, "right": {"value": "PK"}}},
                  "then": [{"text": "not just PK;"}]}},
                 {"if": {"test": {"eq": {"left": {"ref": {"parts": [{"slice": {"of": "file", "from": 0,
                  "length": 2}}]}}, "right": {"ref": {"parts": [{"slice": {"of": "file", "from": 4, "length": 2}}]}}}},
                  "then": [{"text": "twice;"}]}}]""";

        assertThat(text(run(ROOT, "utf-8", body, NONE, "PK..PK"))).isEqualTo("zip;not just PK;twice;");
        assertThat(text(run(ROOT, "utf-8", body, NONE, "PZ..PK"))).isEqualTo("not just PK;");
        assertThat(text(run(ROOT, "utf-8", body, NONE, "PK"))).isEqualTo("zip;");
    }

    @Test
    void bytesOverTheInputCompareAsTheTextTheyAreInTheirEncoding() {
        // The stream is the input as stored, in windows-1252, and its text is what is compared
        final String body = """
                [{"if": {"test": {"eq": {"left": {"ref": @file}, "right": {"value": "café"}}},
                  "then": [{"text": "same"}]}}]""";

        assertThat(text(run(ROOT, "windows-1252", body, NONE, "café"))).isEqualTo("same");
        assertThat(text(run(ROOT, "windows-1252", body, NONE, "cafe"))).isEmpty();
    }

    @Test
    void heldBytesCompareEqualOrNot() {
        final String body = """
                [{"if": {"test": {"eq": {"left": {"ref": @payload}, "right": {"value": "abc"}}},
                  "then": [{"text": "abc;"}]}},
                 {"if": {"test": {"ne": {"left": {"ref": @payload}, "right": {"value": "abc"}}},
                  "then": [{"text": "other;"}]}}]""";

        assertThat(text(run(LINES, "utf-8", body, NONE, "<p>abc</p>\n<p>abd</p>\n"))).isEqualTo("abc;other;");
    }

    @Test
    void aParameterIsHandedBytesOverTheInputAsTheyAre() {
        final String body = """
                [{"call-template": {"name": "show", "with-param": [["p", @file]]}},
                 {"call-template": {"name": "show", "with-param": [["p",
                   {"parts": [{"slice": {"of": "file", "from": 2}}]}]]}},
                 {"call-template": {"name": "pass", "with-param": [["q", @file]]}}]""";

        final EngineHarness.Outcome outcome = run(ROOT, "utf-8", body, SHOW_ALL, "abcdef");

        assertThat(outcome.messages()).isEmpty();
        assertThat(text(outcome)).isEqualTo("6|ab|abcdef;4|cd|cdef;6|ab|abcdef;");
    }

    @Test
    void aParameterIsHandedHeldBytesAsTheyWereRead() {
        // Handed on as text, they would be their UTF-8 form, ten bytes long
        final String body = """
                [{"call-template": {"name": "show", "with-param": [["p", @payload]]}}]""";

        final EngineHarness.Outcome outcome = run(LINES, "windows-1252", body, SHOW_ALL, "<p>café €1</p>\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(text(outcome)).isEqualTo("7|ca|café €1;");
    }

    @Test
    void aParameterHandedTextIsStillText() {
        final String body = """
                [{"call-template": {"name": "show", "with-param": [["p", {"parts": [{"text": "x"},
                  {"capture": {"group": 1}}]}]]}}]""";
        final String show = """
                [{"value-of": {"parts": [{"capture": {"var_id": "p"}}, {"text": ";"}]}}]""";

        assertThat(text(run(LINES, "utf-8", body, show, "<p>abc</p>\n"))).isEqualTo("xabc;");
    }

    @Test
    void sizeSliceAndBytesOfTextAnswerAsBefore() {
        // The review of 2a: a parameter handed text is no bytes, and its size is no count of them
        final String body = """
                [{"call-template": {"name": "show", "with-param": [["p", {"parts": [{"capture": {"group": 1}}]}]]}}]""";
        final String show = """
                [{"value-of": {"parts": [{"size": {"of": "p"}}, {"text": ";"}]}}]""";

        assertThat(text(run(LINES, "utf-8", body, show, "<p>abc</p>\n"))).isEqualTo("0;");
    }

    @Test
    void aLoopsAsIsTextWhereItsNameIsDeclaredBytes() {
        // The review of 2a: `payload` is declared bytes, and the loop's `payload` is each word
        final String body = """
                [{"tokenize": {"select": [{"parts": [{"capture": {"group": 1}}]}], "delimiter": " ", "name": "words"}},
                 {"for-each": {"select": "words", "as": "payload", "body": [
                   {"if": {"test": {"lt": {"left": {"ref": @payload}, "right": {"value": "m"}}},
                     "then": [{"value-of": @payload}, {"text": ";"}]}}]}}]""";

        final EngineHarness.Outcome outcome = run(LINES.replace("\"name\": \"payload\", \"type\": \"bytes\"",
                "\"name\": \"payload\", \"type\": \"bytes\"}, {\"name\": \"words\", \"type\": \"list\""),
                "utf-8", body, NONE, "<p>apple pear fig</p>\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(text(outcome)).isEqualTo("apple;fig;");
    }

    @Test
    void bytesGoOnlyToADeclaredParameter() {
        assertThat(refusal("""
                [{"call-template": {"name": "show", "with-param": [["x", @file]]}}]"""))
                .isEqualTo("Template 'source' hands bytes to 'x', which template 'show' declares no parameter of:"
                           + " bytes go only to a parameter, which reads them as bytes (design 51 M5).");
    }

    @Test
    void bytesAreNeverOrderedNorCastInAComparison() {
        assertThat(refusal("""
                [{"if": {"test": {"lt": {"left": {"ref": @file}, "right": {"value": "b"}}}, "then": []}}]"""))
                .isEqualTo("Template 'source' orders bytes with lt: bytes compare equal or not, with eq or ne; read"
                           + " them with bytes and a limit to order them as text.");
        assertThat(refusal("""
                [{"if": {"test": {"ge": {"left": {"value": "b"}, "right": {"ref": {"parts": [{"slice": {"of": "file",
                  "from": 1}}]}}}}, "then": []}}]"""))
                .startsWith("Template 'source' orders bytes with ge");
        assertThat(refusal("""
                [{"if": {"test": {"eq": {"left": {"ref": @file, "as": "number"}, "right": {"value": 1}}},
                  "then": []}}]"""))
                .isEqualTo("Template 'source' casts bytes to number in a comparison: bytes are compared as they"
                           + " are; read them with bytes and a limit to cast them.");
    }

    @Test
    void bytesInAComparisonAreTheWholeOperand() {
        // Beside other parts, a reference is text, which bytes are not
        assertThat(refusal("""
                [{"if": {"test": {"eq": {"left": {"ref": {"parts": [{"text": "x"}, {"capture": {"var_id": "file"}}]}},
                  "right": {"value": "x"}}}, "then": []}}]"""))
                .startsWith("Template 'source' reads 'file', which is declared as bytes, where text is wanted");
    }

    @Test
    void aParameterHandedBytesIsReadAsBytesAre() {
        final String show = """
                [{"value-of": {"parts": [{"capture": {"var_id": "p"}}]}}]""";

        assertThatThrownBy(() -> EngineHarness.runProjectSought(project(ROOT, "utf-8",
                "[{\"call-template\": {\"name\": \"pass\", \"with-param\": [[\"q\", @file]]}}]", show), new byte[0]))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'show' reads 'p', a parameter template 'pass' hands bytes, where"
                                        + " text is wanted: bytes are captured into bytes");
    }

    private static String refusal(final String body) {
        try {
            EngineHarness.runProjectSought(project(ROOT, "utf-8", body, NONE), new byte[0]);
        } catch (final ConfigException e) {
            return e.getMessage();
        }
        throw new AssertionError("compiled: " + body);
    }

    // The project, each `@name` in it a reference to the name, read whole
    private static String project(final String project, final String encoding, final String body, final String show) {
        return project.replace("ENCODING", encoding).replace("BODY", body).replace("SHOW", show)
                .replaceAll("@(\\w+)", "{\"parts\": [{\"capture\": {\"var_id\": \"$1\"}}]}");
    }

    private static EngineHarness.Outcome run(final String project,
                                             final String encoding,
                                             final String body,
                                             final String show,
                                             final String input) {
        final Charset charset = Charset.forName(encoding);
        return EngineHarness.runProjectSought(project(project, encoding, body, show), input.getBytes(charset));
    }

    private static String text(final EngineHarness.Outcome outcome) {
        return new String(outcome.output(), StandardCharsets.UTF_8);
    }
}
