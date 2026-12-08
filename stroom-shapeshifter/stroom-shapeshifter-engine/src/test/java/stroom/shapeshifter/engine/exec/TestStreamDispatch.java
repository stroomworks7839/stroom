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
import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.fixture.FakeFormat;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.Kind;
import stroom.shapeshifter.engine.function.Purity;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.function.Signature;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A stream handed to a byte mode (design 50 0c): over bytes held, dispatched where they lie; over
/// any other source, read through a window of the buffer size, so memory is the window however
/// long the stream.
class TestStreamDispatch {

    // A line's payload into a stream, handed to the mode the body names; `generated(n)` binds a
    // stream of n bytes no memory holds, for the window's tests
    private static final String PROJECT = """
            {"name": "dispatch", "version": 5,
             "source": {"buffer_size": BUFFER, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
               "declarations": [{"name": "payload", "type": "bytes"}, {"name": "raw", "type": "bytes"},
                                {"name": "loose", "type": "scalar"}],
               "match": {"regex": {"pattern": "<p>(.*)</p>\\\\n"}},
               "captures": [{"name": "payload", "select": {"group": 1}}],
               "body": BODY},
              TEMPLATES
             ]}
            """;

    private static final String LETTER = """
            {"id": "00000000-0000-0000-0000-000000000003", "name": "letter", "mode": "letters",
             "match": {"regex": {"pattern": "([a-z])"}},
             "body": [{"value-of": {"parts": [{"text": "["}, {"capture": {"group": 1}}, {"text": "]"}]}}]},
            {"id": "00000000-0000-0000-0000-000000000004", "name": "other", "mode": "letters",
             "match": {"regex": {"pattern": "[^a-z]"}}, "body": []}""";

    private static final String APPLY = """
            [{"apply-templates": {"select": SELECT, "mode": "MODE"}}, {"text": "\\n"}]""";

    @Test
    void aCapturedStreamIsHandedToAByteMode() {
        final String body = APPLY.replace("SELECT", PAYLOAD).replace("MODE", "letters");

        final Outcome outcome = run(project(4096, body, LETTER), "<p>ab,c</p>\n<p>z</p>\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("[a][b][c]\n[z]\n");
    }

    @Test
    void aSliceOfAStreamIsHandedToAByteMode() {
        final String body = APPLY.replace("SELECT",
                "{\"parts\": [{\"slice\": {\"of\": \"payload\", \"from\": 1, \"length\": 2}}]}")
                .replace("MODE", "letters");

        final Outcome outcome = run(project(4096, body, LETTER), "<p>abcd</p>\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("[b][c]\n");
    }

    @Test
    void aStreamNotHeldIsReadThroughAWindow() {
        // Records straddle the window's refills, as the input's do (design 23)
        final String body = "[{\"call\": {\"function\": \"generated\", "
                            + "\"select\": [{\"parts\": [{\"text\": \"1000\"}]}],"
                            + " \"name\": \"raw\"}}, " + APPLY.substring(1).replace("SELECT", RAW)
                                    .replace("MODE", "letters");

        final Outcome outcome = run(project(10, body, LETTER), "<p></p>\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("[a][b][c][d][e][f][g][h][i]".repeat(111) + "[a]\n");
    }

    @Test
    void aGibibyteStreamIsReadAWindowAtATime() {
        // Design 50 0c's gate: a gibibyte, in records of 64 KiB through a window of 128 KiB. The
        // source is never asked for more than the window holds, so memory is the window, whatever
        // the heap; were the stream held, it would be asked for all of it. Fixed in size, so the
        // test's cost does not follow the heap the build gives it (0c's review)
        final long records = GIBIBYTE / CHUNK;
        final String body = "[{\"call\": {\"function\": \"generated\", \"select\": [{\"parts\": [{\"text\": \""
                            + GIBIBYTE + "\"}]}], \"name\": \"raw\"}}, "
                            + "{\"apply-templates\": {\"select\": " + RAW + ", \"mode\": \"chunks\"}}]";
        final String chunks = """
                {"id": "00000000-0000-0000-0000-000000000005", "name": "chunk", "mode": "chunks",
                 "match": {"parts": [{"take": 65536}]}, "body": [{"text": "."}]}""";
        LARGEST_READ.set(0);

        final Outcome outcome = run(project(2 * CHUNK, body, chunks), "<p></p>\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).hasSize((int) records).matches("\\.+");
        assertThat(LARGEST_READ.get()).isPositive().isLessThanOrEqualTo(2 * CHUNK);
    }

    @Test
    void aSelectThatWouldRefuseAtTheDepthLimitIsSaidAsTheLimit() {
        // 0d's review: the limit came after the select, so a select that refuses, payload longer
        // than its bytes limit, ended the run FATAL where the chain had only reached its limit
        final String body = "[{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"group\": 1}}]}, "
                            + "\"mode\": \"hops\"}}]";
        final String hop = """
                {"id": "00000000-0000-0000-0000-000000000010", "name": "hop", "mode": "hops",
                 "match": {"regex": {"pattern": "(?s).+"}},
                 "body": [{"apply-templates": {"select": {"parts": [{"bytes": {"of": "payload", "limit": 2}}]},
                           "mode": "letters", "max_depth": 1}}]},
                """ + LETTER;

        final Outcome outcome = run(project(4096, body, hop), "<p>abcdef</p>\n");

        assertThat(outcome.messages()).extracting(Message::toString).containsExactly(
                "Error\tTemplate 'hop' reached apply-templates' max_depth of 1 dispatching to mode 'letters': "
                + "what it would have dispatched is not read");
    }

    @Test
    void bytesAFunctionReturnsAreJudgedWhereTheProjectCompiles() {
        // Design 51 step 2b: a function's bytes are bound to a name declared bytes, which the
        // compile follows to where they go, as it does a capture's
        final String body = GENERATE.replace("COUNT", "10") + ", {\"apply-templates\": {\"select\": " + RAW
                            + ", \"mode\": \"rows\"}}]";

        assertThatThrownBy(() -> compile(project(4096, body, READERS))).isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'line' reads 'raw', which is declared as bytes, to hand to mode"
                                        + " 'rows'");
    }

    @Test
    void aStreamThatReachesAModeOfRecordsWithNoReadAtRunTimeEndsTheRunSayingSo() {
        // 0c's review: a function that says it returns anything, and returns a stream into a scalar,
        // reaches the mode where the compile cannot see it, and is refused by the run
        final String body = GENERATE.replace("generated", "anything").replace("COUNT", "10")
                            .replace("\"raw\"", "\"loose\"")
                            + ", {\"apply-templates\": {\"select\": " + RAW.replace("raw", "loose")
                            + ", \"mode\": \"rows\"}}]";

        final Outcome outcome = run(project(4096, body, READERS), "<p></p>\n");

        assertThat(outcome.messages()).extracting(Message::text).containsExactly(
                "Reading bytes: Mode 'rows' reads records, and was handed stream of 10 bytes from byte 0 of"
                + " generated letters, with no read on the dispatch to read it");
    }

    @Test
    void aSourceFailingAsItIsOpenedIsTheStreamsFailure() {
        // 0c's review: it was said as the run's input failing
        final String body = GENERATE.replace("generated", "failing").replace("COUNT", "10")
                            + ", {\"apply-templates\": {\"select\": " + RAW + ", \"mode\": \"letters\"}}]";

        final Outcome outcome = run(project(4096, body, LETTER), "<p></p>\n");

        assertThat(outcome.messages()).extracting(Message::text).containsExactly(
                "Reading bytes: the source went away");
    }

    @Test
    void aStreamWhoseSourceEndsShortEndsTheRunSayingSo() {
        // 0c's review: read through a window, what came was taken for all of it
        final String body = GENERATE.replace("generated", "short").replace("COUNT", "20")
                            + ", {\"apply-templates\": {\"select\": " + RAW + ", \"mode\": \"letters\"}}]";

        final Outcome outcome = run(project(4096, body, LETTER), "<p></p>\n");

        // The window fills before it is matched, so the shortfall is found before anything is written
        assertThat(outcome.output()).isEmpty();
        assertThat(outcome.messages()).extracting(Message::text).containsExactly(
                "Reading bytes: The stream's source ended 10 bytes into it, short of its 20");
    }

    @Test
    void aRecordLargerThanTheWindowOfAStreamSaysItIsTheStreams() {
        // 0c's review: the message named the input, which was read without trouble
        final String body = GENERATE.replace("COUNT", "100")
                            + ", {\"apply-templates\": {\"select\": " + RAW + ", \"mode\": \"runs\"}}]";
        final String runs = """
                {"id": "00000000-0000-0000-0000-000000000007", "name": "run", "mode": "runs",
                 "match": {"regex": {"pattern": "[a-i]+"}}, "body": []}""";

        final Outcome outcome = run(project(10, body, runs), "<p></p>\n");

        assertThat(outcome.messages()).extracting(Message::text).containsExactly(
                "Template 'run' consumed the entire buffer (10 bytes) with the stream handed to it still unread: the "
                + "record is larger than source buffer_size (currently 10). Increase buffer_size.");
    }

    @Test
    void aModeThatReadsItsContentWholeIsNotHandedAStreamNotHeld() {
        final String body = "[{\"call\": {\"function\": \"generated\", \"select\": [{\"parts\": [{\"text\": \"10\"}]}],"
                            + " \"name\": \"raw\"}}, {\"apply-templates\": {\"select\": " + RAW + ", "
                            + "\"mode\": \"letters\", \"dispatch\": \"any\"}}]";

        final Outcome outcome = run(project(4096, body, LETTER), "<p></p>\n");

        assertThat(outcome.messages()).extracting(Message::text).containsExactly(
                "Reading bytes: Mode 'letters' dispatches by any, which reads its content whole, and was handed "
                + "stream of 10 bytes from byte 0 of generated letters, which is read through a window");
    }

    @Test
    void aStreamIsNotHandedToAModeOfRecordsWithNoRead() {
        final String body = APPLY.replace("SELECT", PAYLOAD).replace("MODE", "rows");
        final String rows = """
                {"id": "00000000-0000-0000-0000-000000000006", "name": "row", "mode": "rows",
                 "match": {"record": {"fields": []}}, "body": []}""";

        assertThatThrownBy(() -> compile(project(4096, body, rows))).isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' reads 'payload', which is declared as bytes, to hand to mode 'rows', "
                            + "which reads records or a format, with no read on the dispatch to read bytes: bytes "
                            + "are captured into bytes, handed to a byte mode by apply-templates or read as a format "
                            + "on one, compared with eq or ne, passed to a called template's parameter, measured "
                            + "with size, cut with slice, or read with bytes and a limit, which reads them as text "
                            + "(design 51 M5).");
    }

    @Test
    void aStreamBesideTextIsNoStreamToHandOn() {
        final String body = APPLY.replace("SELECT",
                "{\"parts\": [{\"text\": \"x\"}, {\"capture\": {\"var_id\": \"payload\"}}]}")
                .replace("MODE", "letters");

        assertThatThrownBy(() -> compile(project(4096, body, LETTER))).isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'line' reads 'payload', which is declared as bytes, where text "
                                        + "is wanted");
    }

    private static final int CHUNK = 64 * 1024;

    private static final long GIBIBYTE = 1024L * 1024 * 1024;

    // The most any one read of a generated source asked for
    private static final AtomicInteger LARGEST_READ = new AtomicInteger();

    // A call binding a test function's stream of COUNT bytes to `raw`, opening a body's list
    private static final String GENERATE = "[{\"call\": {\"function\": \"generated\", \"select\": [{\"parts\": "
                                           + "[{\"text\": \"COUNT\"}]}], \"name\": \"raw\"}}";

    // A mode of records and a mode a format reads, neither of which is handed a stream without a read
    private static final String READERS = """
            {"id": "00000000-0000-0000-0000-000000000008", "name": "row", "mode": "rows",
             "match": {"record": {"fields": []}}, "body": []}""";

    private static final String PAYLOAD = "{\"parts\": [{\"capture\": {\"var_id\": \"payload\"}}]}";

    // A test function's bytes, over a source memory does not hold, bound by a call (design 51 step 2b)
    private static final String RAW = "{\"parts\": [{\"capture\": {\"var_id\": \"raw\"}}]}";

    // A seekable source of `length` bytes, the letters a to i over and over, which holds none of them
    private static StreamSource letters(final long length) {
        return new StreamSource() {
            @Override
            public Access access() {
                return Access.SEEKABLE;
            }

            @Override
            public long length() {
                return length;
            }

            @Override
            public InputStream open(final long position) {
                return new InputStream() {
                    private long at = position;

                    @Override
                    public int read() {
                        return at < length ? 'a' + (int) (at++ % 9) : -1;
                    }

                    @Override
                    public int read(final byte[] buffer, final int offset, final int count) {
                        LARGEST_READ.accumulateAndGet(count, Math::max);
                        if (at >= length) {
                            return -1;
                        }
                        final int n = (int) Math.min(count, length - at);
                        for (int i = 0; i < n; i++) {
                            buffer[offset + i] = (byte) ('a' + (int) (at++ % 9));
                        }
                        return n;
                    }
                };
            }

            @Override
            public String toString() {
                return "generated letters";
            }
        };
    }

    // A source that says it holds `length` bytes and gives half of them
    private static StreamSource shortOf(final long length) {
        final StreamSource half = letters(length / 2);
        return new StreamSource() {
            @Override
            public Access access() {
                return Access.SEEKABLE;
            }

            @Override
            public long length() {
                return length;
            }

            @Override
            public InputStream open(final long position) {
                return half.open(position);
            }
        };
    }

    // A source whose every opening fails, as one reached over a network can
    private static StreamSource failing(final long length) {
        return new StreamSource() {
            @Override
            public Access access() {
                return Access.SEEKABLE;
            }

            @Override
            public long length() {
                return length;
            }

            @Override
            public InputStream open(final long position) {
                throw new UncheckedIOException(new IOException("the source went away"));
            }
        };
    }

    private static final FunctionRegistry FUNCTIONS = FunctionRegistry.of(
            FunctionDefinition.of("generated", Signature.of(Kind.BYTES, Kind.INTEGER), Purity.PURE,
                    context -> args -> TypedValue.Stream.over(letters(args.integer(0)))),
            FunctionDefinition.of("short", Signature.of(Kind.BYTES, Kind.INTEGER), Purity.PURE,
                    context -> args -> TypedValue.Stream.over(shortOf(args.integer(0)))),
            FunctionDefinition.of("anything", Signature.of(Kind.ANY, Kind.INTEGER), Purity.PURE,
                    context -> args -> TypedValue.Stream.over(letters(args.integer(0)))),
            FunctionDefinition.of("failing", Signature.of(Kind.BYTES, Kind.INTEGER), Purity.PURE,
                    context -> args -> TypedValue.Stream.over(failing(args.integer(0)))));

    // The formats the engine registers none of: json, whose reader no test here reaches
    private static final FormatRegistry FORMATS = FormatRegistry.builder()
            .register(FakeFormat.regions("json", (route, fields, image) -> (data, from, to) -> {
                throw new AssertionError("a stream reached the json reader");
            }))
            .build();

    private static String project(final int buffer, final String body, final String templates) {
        return PROJECT.replace("BUFFER", String.valueOf(buffer)).replace("BODY", body)
                .replace("TEMPLATES", templates);
    }

    private static CompiledProject compile(final String project) {
        return Shapeshifter.compile(ProjectReader.read(project), FUNCTIONS, FORMATS);
    }

    private static Outcome run(final String project, final String input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Run.stream(compile(project),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, Services.NONE);
        return new Outcome(output.toString(StandardCharsets.UTF_8), messages);
    }

    private record Outcome(String output, List<Message> messages) {

    }
}
