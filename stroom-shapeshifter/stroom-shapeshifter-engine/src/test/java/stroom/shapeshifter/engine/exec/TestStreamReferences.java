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
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.TraceRecorder;
import stroom.shapeshifter.engine.fixture.EngineHarness;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.output.XmlByteSink;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/// Bytes as a configuration declares and reads them (design 50 step 0b, S3, S10, S11, design 51
/// M5): a capture into bytes holds what it captured, a group as the match made it; `size`,
/// `slice` and `bytes` are what a configuration asks of them; and every use that wants text or a
/// value is refused when the configuration compiles, naming the template and the name.
class TestStreamReferences {

    // Each line's payload captured into bytes, and the line's body the test's
    private static final String PROJECT = """
            {"name": "streams", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "ENCODING"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
               "declarations": [{"name": "payload", "type": "bytes"}, {"name": "part", "type": "bytes"},
                                {"name": "seen", "type": "list"}, {"name": "text", "type": "scalar"}],
               "match": {"regex": {"pattern": "<p>(.*)</p>\\\\n"}},
               "captures": CAPTURES,
               "body": BODY}
             ]}
            """;

    private static final String PAYLOAD = "[{\"name\": \"payload\", \"select\": {\"group\": 1}}]";

    @Test
    void aStreamIsMeasuredSlicedAndReadWithinALimit() {
        final String body = """
                [{"value-of": {"parts": [{"size": {"of": "payload"}}, {"text": "|"},
                  {"bytes": {"of": {"parts": [{"slice": {"of": "payload", "from": 2, "length": 3}}]}, "limit": 10}},
                  {"text": "|"}, {"bytes": {"of": "payload", "limit": 100}}, {"text": "\\n"}]}}]""";

        final EngineHarness.Outcome outcome = run(project("utf-8", PAYLOAD, body), "<p>abcdefgh</p>\n<p>xyzzy</p>\n",
                StandardCharsets.UTF_8);

        assertThat(outcome.messages()).isEmpty();
        assertThat(text(outcome)).isEqualTo("8|cde|abcdefgh\n5|zzy|xyzzy\n");
    }

    @Test
    void aStreamCapturedFromAStreamOrASliceIsTheSameWindow() {
        final String captures = """
                [{"name": "payload", "select": {"group": 1}},
                 {"name": "part", "select": {"select": {"parts": [{"slice": {"of": "payload", "from": 1}}]}}}]""";
        final String body = """
                [{"value-of": {"parts": [{"bytes": {"of": "part", "limit": 10}}, {"text": "\\n"}]}}]""";

        final EngineHarness.Outcome outcome = run(project("utf-8", captures, body), "<p>abc</p>\n",
                StandardCharsets.UTF_8);

        assertThat(outcome.messages()).isEmpty();
        assertThat(text(outcome)).isEqualTo("bc\n");
    }

    @Test
    void aStreamsBytesAreTheTextTheyWereInTheEncodingTheyWereRead() {
        // A single-byte feed is matched as it is, so the stream holds its bytes; read back, they
        // are that encoding's text, and written out as the output's
        final String body = """
                [{"value-of": {"parts": [{"bytes": {"of": "payload", "limit": 100}}, {"text": "\\n"}]}}]""";

        final EngineHarness.Outcome outcome = run(project("windows-1252", PAYLOAD, body), "<p>café €1</p>\n",
                Charset.forName("windows-1252"));

        assertThat(outcome.messages()).isEmpty();
        assertThat(text(outcome)).isEqualTo("café €1\n");
    }

    @Test
    void aReadPastItsLimitEndsTheRunSayingSo() {
        // S10: the limit is the configuration's, and what it asked for cannot be given
        final String body = """
                [{"value-of": {"parts": [{"bytes": {"of": "payload", "limit": 4}}, {"text": "\\n"}]}}]""";

        final EngineHarness.Outcome outcome = run(project("utf-8", PAYLOAD, body), "<p>abc</p>\n<p>abcdefgh</p>\n",
                StandardCharsets.UTF_8);

        assertThat(text(outcome)).isEqualTo("abc\n");
        assertThat(outcome.messages()).extracting(EngineHarness.Message::toString).containsExactly(
                "Fatal\tReading bytes: bytes reads at most 4 bytes, and these are 8");
    }

    @Test
    void aSliceOutsideItsStreamEndsTheRunSayingSo() {
        final String body = """
                [{"value-of": {"parts": [{"bytes": {"of": {"parts": [{"slice": {"of": "payload", "from": 2,
                  "length": 5}}]}, "limit": 10}}]}}]""";

        final EngineHarness.Outcome outcome = run(project("utf-8", PAYLOAD, body), "<p>abc</p>\n",
                StandardCharsets.UTF_8);

        assertThat(outcome.messages()).extracting(EngineHarness.Message::toString).containsExactly(
                "Fatal\tReading bytes: 3 bytes have no slice of 5 bytes from byte 2");
    }

    @Test
    void aStreamIsNeverTextNorAValueACollectionOrACallHolds() {
        // S3, refused when the configuration compiles, each naming the template and the name
        assertThat(refusal(PAYLOAD, "[{\"value-of\": {\"parts\": [{\"capture\": {\"var_id\": \"payload\"}}]}}]"))
                .isEqualTo("Template 'line' reads 'payload', which is declared as bytes, where text is wanted: "
                           + "bytes are captured into bytes, handed to a byte mode by apply-templates or read as a "
                           + "format on one, compared with eq or ne, passed to a called template's parameter, "
                           + "measured with size, cut with slice, or read with bytes and a limit, which reads them as "
                           + "text (design 51 M5).");
        assertThat(refusal(PAYLOAD, "[{\"value-of\": {\"parts\": [{\"slice\": {\"of\": \"payload\", \"from\": 1}}]}}]"))
                .startsWith("Template 'line' slices bytes where text is wanted");
        assertThat(refusal(PAYLOAD, "[{\"append\": {\"name\": \"seen\", \"select\": {\"parts\": "
                                    + "[{\"capture\": {\"var_id\": \"payload\"}}]}}}]"))
                .startsWith("Template 'line' reads 'payload', which is declared as bytes, as a value");
        assertThat(refusal(PAYLOAD, "[{\"for-each\": {\"select\": \"payload\", \"as\": \"b\", \"body\": []}}]"))
                .contains("'payload'").contains("declared as bytes");
        assertThat(refusal(PAYLOAD, "[{\"value-of\": {\"parts\": [{\"get\": {\"of\": \"payload\", \"key\": 1}}]}}]"))
                .contains("'payload'").contains("declared as bytes");
        assertThat(refusal(PAYLOAD, "[{\"variable\": {\"name\": \"payload\", \"body\": [{\"text\": \"x\"}]}}]"))
                .isEqualTo("Template 'line' writes a body into 'payload', which is declared as bytes; that "
                           + "takes list or map or scalar or set.");
        // Whether one is there is asked with size, as of a collection
        assertThat(refusal(PAYLOAD, "[{\"if\": {\"test\": {\"exists\": {\"select\": {\"parts\": "
                                    + "[{\"capture\": {\"var_id\": \"payload\"}}]}}}, \"then\": []}}]"))
                .startsWith("Template 'line' reads 'payload', which is declared as bytes, where text is wanted");
        // Into a scalar, a stream is text wanted
        assertThat(refusal("[{\"name\": \"payload\", \"select\": {\"group\": 1}}, {\"name\": \"text\", \"select\": "
                           + "{\"select\": {\"parts\": [{\"capture\": {\"var_id\": \"payload\"}}]}}}]", "[]"))
                .startsWith("Template 'line' reads 'payload', which is declared as bytes, where text is wanted");
        // A cast has nothing to convert
        assertThat(refusal("[{\"name\": \"payload\", \"select\": {\"group\": 1}, \"as\": \"number\"}]", "[]"))
                .isEqualTo("Template 'line' casts its capture into 'payload', which is declared as bytes: bytes "
                           + "are kept as they are, with nothing for a cast to convert (design 51 M5).");
    }

    @Test
    void anIndexedStreamIsRefusedAsABareOneIs() {
        // The review of 0b: an index is a list's, and a stream has no positions
        assertThat(refusal(PAYLOAD, "[{\"value-of\": {\"parts\": [{\"capture\": {\"var_id\": \"payload\", "
                                    + "\"match_index\": {\"index\": 1}}}]}}]"))
                .contains("'payload'").contains("declared as bytes");
    }

    @Test
    void aSliceOrBytesOfWhatIsNotAStreamIsRefused() {
        // The review of 0b: a match's group or a reference of several parts is no stream, and was
        // read as nothing, or as text a stream has not
        assertThat(refusal(PAYLOAD, "[{\"value-of\": {\"parts\": [{\"bytes\": {\"of\": {\"parts\": "
                                    + "[{\"capture\": {\"group\": 1}}]}, \"limit\": 10}}]}}]"))
                .startsWith("Template 'line' reads bytes of what is not bytes");
        assertThat(refusal(PAYLOAD, "[{\"value-of\": {\"parts\": [{\"size\": {\"of\": {\"parts\": "
                                    + "[{\"text\": \"a\"}, {\"capture\": {\"var_id\": \"payload\"}}]}}}]}}]"))
                .contains("'payload'").contains("declared as bytes");
        assertThat(refusal(PAYLOAD, "[{\"value-of\": {\"parts\": [{\"bytes\": {\"of\": {\"parts\": "
                                    + "[{\"slice\": {\"of\": {\"parts\": [{\"capture\": {\"group\": 1}}]}, "
                                    + "\"from\": 1}}]}, \"limit\": 10}}]}}]"))
                .startsWith("Template 'line' slices what is not bytes");
    }

    @Test
    void aSliceOfANegativeLengthEndsTheRunSayingSo() {
        // The review of 0b: -1 was the source's unknown length, and read as the rest of the stream
        final String body = """
                [{"value-of": {"parts": [{"bytes": {"of": {"parts": [{"slice": {"of": "payload", "from": 2,
                  "length": -1}}]}, "limit": 10}}]}}]""";

        final EngineHarness.Outcome outcome = run(project("utf-8", PAYLOAD, body), "<p>abcdefgh</p>\n",
                StandardCharsets.UTF_8);

        assertThat(text(outcome)).isEmpty();
        assertThat(outcome.messages()).extracting(EngineHarness.Message::toString).containsExactly(
                "Fatal\tReading bytes: slice has a length of -1, and a length is a whole number of bytes, "
                + "none fewer than 0");
    }

    @Test
    void aSliceWhosePlaceIsNoWholeNumberEndsTheRunSayingSo() {
        // The review of 0b: it was a slice of nothing, and bytes of it wrote a hole (S10)
        final String captures = """
                [{"name": "payload", "select": {"group": 1}},
                 {"name": "text", "select": {"select": {"parts": [{"text": "x"}]}}}]""";
        final String body = """
                [{"value-of": {"parts": [{"bytes": {"of": {"parts": [{"slice": {"of": "payload",
                  "from": {"parts": [{"capture": {"var_id": "text"}}]}}}]}, "limit": 10}}]}}]""";

        final EngineHarness.Outcome outcome = run(project("utf-8", captures, body), "<p>abc</p>\n",
                StandardCharsets.UTF_8);

        assertThat(outcome.messages()).extracting(EngineHarness.Message::toString).containsExactly(
                "Fatal\tReading bytes: slice starts at 'x', which is no whole number of bytes");
    }

    @Test
    void aGroupCapturedIntoBytesIsTracedAsAWindowNeverDecoded() {
        // Design 51 M5: a group is held bytes, kept as the match made them, and traced as a window
        // onto them, as a stream is, never decoded whole for the trace (the review of 2a)
        final TraceRecorder trace = new TraceRecorder();
        Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read(project("utf-8", PAYLOAD, "[]")),
                        FunctionRegistry.EMPTY, FormatRegistry.EMPTY),
                "<p>abc</p>\n".getBytes(StandardCharsets.UTF_8), new XmlByteSink(new ByteArrayOutputStream()), trace);

        assertThat(trace.captures()).extracting(TraceRecorder.Capture::type, TraceRecorder.Capture::value)
                .containsExactly(tuple("bytes", "stream of 3 bytes from byte 0 of memory of 3 bytes"));
    }

    private static String refusal(final String captures, final String body) {
        try {
            EngineHarness.runProject(project("utf-8", captures, body), new byte[0]);
        } catch (final ConfigException e) {
            return e.getMessage();
        }
        throw new AssertionError("compiled: " + body);
    }

    private static String project(final String encoding, final String captures, final String body) {
        return PROJECT.replace("ENCODING", encoding).replace("CAPTURES", captures).replace("BODY", body);
    }

    private static EngineHarness.Outcome run(final String project, final String input, final Charset charset) {
        return EngineHarness.runProject(project, input.getBytes(charset));
    }

    private static String text(final EngineHarness.Outcome outcome) {
        return new String(outcome.output(), StandardCharsets.UTF_8);
    }
}
