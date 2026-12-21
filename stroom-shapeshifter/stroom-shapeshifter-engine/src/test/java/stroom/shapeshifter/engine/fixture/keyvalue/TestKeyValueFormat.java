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

package stroom.shapeshifter.engine.fixture.keyvalue;

import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.exec.Run;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.StreamSource;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The worked example of writing a reader does what a reader must: records dispatched and read by
/// label, the record whole as group 0, items walked, a line that cannot be read skipped or fatal as
/// `ignore_errors` says, and text in another encoding decoded as it is read.
class TestKeyValueFormat {

    // The document calls kv on its input, ENCODING on the call, and dispatches into mode "line"
    private static final String DISPATCHED = """
            {"name": "kv", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": IGNORE, "encoding": "SOURCE"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"call": {"function": "kv", "select": [{"parts": [{"capture": {"group": 0}}]}],
                 "name": "lines"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "lines"}}]}, "mode": "line"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line", "match": "path",
               "body": [{"value-of": {"parts": [{"capture": {"label": "user"}}, {"text": "@"},
                 {"capture": {"label": "host"}}, {"text": ";"}]}}]}
             ]}
            """;

    @Test
    void eachLineIsARecordItsPairsItsFields() {
        final Outcome outcome = run(dispatched(false, "utf-8"), "user=ann host=web1\n\nhost=db2 user=bob\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("ann@web1;bob@db2;");
    }

    @Test
    void aFieldTheLineHasNotGotIsAbsent() {
        final Outcome outcome = run(dispatched(false, "utf-8"), "user=ann\nhost=db2");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("ann@;@db2;");
    }

    @Test
    void aLineThatCannotBeReadIsSkippedUnderIgnoreErrorsAndTheNextIsRead() {
        final Outcome outcome = run(dispatched(true, "utf-8"), "user=ann host=a\noops\nuser=cy host=c\n");

        assertThat(outcome.output()).isEqualTo("ann@a;cy@c;");
        assertThat(outcome.messages()).extracting(Message::toString)
                .singleElement().asString().startsWith("Error\t").contains("'oops' is not a key=value pair");
    }

    /// A line is bounded, as anything a record makes large is: one longer is unreadable and not
    /// held, and the next is read.
    @Test
    void aLineLongerThanTheLimitIsUnreadableAndTheNextIsRead() {
        final CompiledProject compiled = compile(dispatched(true, "utf-8"), new KeyValueFormat(16));
        final String input = "user=ann host=a\nuser=bob host=" + "b".repeat(100) + "\nuser=cy host=c\n";

        final Outcome outcome = run(compiled, input.getBytes(StandardCharsets.UTF_8));

        assertThat(outcome.output()).isEqualTo("ann@a;cy@c;");
        assertThat(outcome.messages()).extracting(Message::toString).singleElement().asString()
                .startsWith("Error\t").contains("the line is more than 16 bytes, the most a line may be");
    }

    @Test
    void aLineThatCannotBeReadEndsTheRunWithoutIgnoreErrors() {
        final Outcome outcome = run(dispatched(false, "utf-8"), "user=ann host=a\noops\nuser=cy host=c\n");

        assertThat(outcome.output()).isEqualTo("ann@a;");
        assertThat(outcome.messages()).extracting(Message::toString)
                .singleElement().asString().startsWith("Fatal\t").contains("'oops' is not a key=value pair");
    }

    @Test
    void textInAnotherEncodingIsDecodedAsItIsRead() {
        final byte[] latin1 = "user=zoë host=a\n".getBytes(StandardCharsets.ISO_8859_1);

        final Outcome outcome = run(dispatched(false, "iso-8859-1"), latin1);

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("zoë@a;");
    }

    @Test
    void theRecordWholeIsGroupZero() {
        // The record handed on whole to a mode of its own, which reads a field the first never names
        final String project = """
                {"name": "kv", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"call": {"function": "kv", "select": [{"parts": [{"capture": {"group": 0}}]}],
                     "name": "lines"}},
                    {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "lines"}}]}, "mode": "line"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line", "match": "path",
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "again"}}]},
                  {"id": "00000000-0000-0000-0000-000000000003", "name": "again", "mode": "again", "match": "path",
                   "body": [{"value-of": {"parts": [{"capture": {"label": "port"}}, {"text": ";"}]}}]}
                 ]}
                """;

        final Outcome outcome = run(project, "user=ann host=web1 port=22\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("22;");
    }

    @Test
    void aWalkHasEachLineWhole() {
        final String project = """
                {"name": "kv", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"call": {"function": "kv", "select": [{"parts": [{"capture": {"group": 0}}]}],
                     "name": "lines"}},
                    {"for-each": {"select": "lines", "as": "line", "body": [
                      {"value-of": {"parts": [{"get": {"of": "line", "key": "user"}}, {"text": ";"}]}}]}}]}
                 ]}
                """;

        final Outcome outcome = run(project, "user=ann\nuser=bob\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("ann;bob;");
    }

    @Test
    void aRouteIsRefusedSinceNothingLiesInsideAPair() {
        final String project = dispatched(false, "utf-8")
                .replace("\"match\": \"path\"", "\"match\": {\"path\": \"a\"}");

        assertThatThrownBy(() -> compile(project)).hasMessageContaining("The kv format takes no route");
    }

    private static String dispatched(final boolean ignoreErrors, final String encoding) {
        return DISPATCHED.replace("IGNORE", String.valueOf(ignoreErrors)).replace("SOURCE", encoding);
    }

    private static CompiledProject compile(final String project) {
        return compile(project, new KeyValueFormat());
    }

    private static CompiledProject compile(final String project, final KeyValueFormat format) {
        return Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY,
                FormatRegistry.builder().register(format).build());
    }

    private static Outcome run(final String project, final String input) {
        return run(project, input.getBytes(StandardCharsets.UTF_8));
    }

    // A run over the input read once in order, as Stroom hands a stream over
    private static Outcome run(final String project, final byte[] input) {
        return run(compile(project), input);
    }

    private static Outcome run(final CompiledProject compiled, final byte[] input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Run.stream(compiled,
                StreamSource.forward(new ByteArrayInputStream(input)), new XmlByteSink(output), Instrument.NONE,
                RunMode.NORMAL, Services.NONE);
        return new Outcome(output.toString(StandardCharsets.UTF_8), messages);
    }

    private record Outcome(String output, List<Message> messages) {
    }
}
