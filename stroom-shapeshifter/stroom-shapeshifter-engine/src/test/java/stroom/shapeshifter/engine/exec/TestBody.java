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

import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.fixture.FakeFormat;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.output.XmlByteSink;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// What a body's `apply-templates` does at its directive's `max_depth` (design 50 S19): the chain
/// stops there and says so, an error under the directive's gate as a record nothing matched is.
class TestBody {

    // A line handed to a template that writes a dot for its first character and hands the rest
    // back to itself: a chain as deep as the line is long
    private static final String PROJECT = """
            {"name": "depth", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"
                         OUTER}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
               "match": {"regex": {"pattern": "([^\\\\n]*)\\\\n"}},
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "LINE_MODE"}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "peel", "mode": "MODE",
               "match": {"regex": {"pattern": "(?s).(.*)"}},
               "body": [{"text": "."},
                        {"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "MODE",
                         "max_depth": 6 INNER}}]}
              EXTRA
             ]}
            """;

    // A mode of records and a mode a format reads, which an apply reaching the limit never opens
    private static final String READERS = """
            ,
            {"id": "00000000-0000-0000-0000-000000000004", "name": "row", "mode": "rows",
             "match": {"record": {"fields": []}}, "body": []},
            {"id": "00000000-0000-0000-0000-000000000005", "name": "doc", "mode": "docs",
             "match": "record", "body": []},
            {"id": "00000000-0000-0000-0000-000000000006", "name": "reader", "mode": "readers",
             "match": {"regex": {"pattern": "(?s).+"}},
             "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "rows",
                       "max_depth": 1}},
                      {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                "name": "events"}},
                      {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]}, "mode": "docs",
                       "max_depth": 1}}]}""";

    private static final FormatRegistry FORMATS = FormatRegistry.builder()
            .register(FakeFormat.regions("json", (route, fields, image) -> (data, from, to) -> {
                throw new AssertionError("an apply past its depth opened a reader");
            }))
            .build();

    @Test
    void aChainThatReachesTheDepthLimitStopsAndSaysSo() {
        // The source's apply is the root's dispatch, so the line is depth 0 and the peels at depths
        // 1 to 6 write six dots; the sixth's apply is at max_depth 6. Before S19 the chain stopped
        // as here, silently
        final Outcome outcome = run(project("chain", "", ""), "abcdefghij\n");

        assertThat(outcome.output()).isEqualTo("......");
        assertThat(outcome.messages()).extracting(Message::toString).containsExactly(
                "Error\tTemplate 'peel' reached apply-templates' max_depth of 6 dispatching to mode 'chain': "
                + "what it would have dispatched is not read");
    }

    @Test
    void aChainShorterThanTheLimitSaysNothing() {
        final Outcome outcome = run(project("chain", "", ""), "abc\n");

        assertThat(outcome.output()).isEqualTo("...");
        assertThat(outcome.messages()).isEmpty();
    }

    @Test
    void aChainThatEndsAtTheLimitSaysNothing() {
        // 0c+'s review: the sixth peel hands on nothing, and was said to have left something
        // unread, because the limit was tested before what it would hand on
        final Outcome outcome = run(project("chain", "", ""), "abcdef\n");

        assertThat(outcome.output()).isEqualTo("......");
        assertThat(outcome.messages()).isEmpty();
    }

    @Test
    void aChainWithOnlyWhitespaceLeftAtTheLimitSaysNothing() {
        // As a record nothing matched is judged: a blank remainder is not worth a message
        final Outcome outcome = run(project("chain", "", ""), "abcdef \t \n");

        assertThat(outcome.output()).isEqualTo("......");
        assertThat(outcome.messages()).isEmpty();
    }

    @Test
    void theDefaultModeIsNamedAsSuch() {
        final Outcome outcome = run(project("", "", "").replace("\"mode\": \"\",", "")
                .replace(", \"mode\": \"\"", ""), "abcdefghij\n");

        assertThat(outcome.output()).isEqualTo("......");
        assertThat(outcome.messages()).extracting(Message::toString).containsExactly(
                "Error\tTemplate 'peel' reached apply-templates' max_depth of 6 dispatching to the default mode: "
                + "what it would have dispatched is not read");
    }

    @Test
    void theDirectivesIgnoreErrorsSilencesIt() {
        final Outcome outcome = run(project("chain", "", ", \"ignore_errors\": true"), "abcdefghij\n");

        assertThat(outcome.output()).isEqualTo("......");
        assertThat(outcome.messages()).isEmpty();
    }

    @Test
    void anIgnoreErrorsAboveSilencesIt() {
        // DS3's gate is inherited down the tree, as it is for a record nothing matched
        final Outcome outcome = run(project("chain", ", \"ignore_errors\": true", ""), "abcdefghij\n");

        assertThat(outcome.output()).isEqualTo("......");
        assertThat(outcome.messages()).isEmpty();
    }

    @Test
    void anApplyToReadersAtTheLimitSaysSoAndOpensNothing() {
        // The line is depth 0 and the reader 1, whose applies reach their max_depth of 1
        final Outcome outcome = run(project("chain", "readers", "", "", READERS), "abc\n");

        assertThat(outcome.messages()).extracting(Message::toString).containsExactly(
                "Error\tTemplate 'reader' reached apply-templates' max_depth of 1 dispatching to mode 'rows': "
                + "what it would have dispatched is not read",
                "Error\tTemplate 'reader' reached apply-templates' max_depth of 1 dispatching to mode 'docs': "
                + "what it would have dispatched is not read");
    }

    // The project, its line handing its text to the peel's mode
    @Test
    void aStreamReadPastASkipIsWhole() throws IOException {
        // 0d's review: a skip went uncounted, so a whole stream read past one was refused as short
        try (InputStream reader = new Body.Refusing(new ByteArrayInputStream(new byte[100]), 100)) {
            assertThat(reader.skip(10)).isEqualTo(10);
            assertThat(reader.readAllBytes()).hasSize(90);
        }
    }

    @Test
    void aStreamWhoseSourceEndsShortIsRefusedPastASkipToo() {
        final InputStream reader = new Body.Refusing(new ByteArrayInputStream(new byte[60]), 100);

        assertThatThrownBy(() -> {
            reader.skip(10);
            reader.readAllBytes();
        }).isInstanceOf(StreamRefused.class)
                .hasMessage("The stream's source ended 60 bytes into it, short of its 100");
    }

    private static String project(final String mode, final String outer, final String inner) {
        return project(mode, mode, outer, inner, "");
    }

    private static String project(final String mode,
                                  final String lineMode,
                                  final String outer,
                                  final String inner,
                                  final String extra) {
        return PROJECT.replace("LINE_MODE", lineMode).replace("MODE", mode).replace("OUTER", outer)
                .replace("INNER", inner).replace("EXTRA", extra);
    }

    private static Outcome run(final String project, final String input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Run.stream(
                Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY, FORMATS),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, Services.NONE);
        return new Outcome(output.toString(StandardCharsets.UTF_8), messages);
    }

    private record Outcome(String output, List<Message> messages) {

    }
}
