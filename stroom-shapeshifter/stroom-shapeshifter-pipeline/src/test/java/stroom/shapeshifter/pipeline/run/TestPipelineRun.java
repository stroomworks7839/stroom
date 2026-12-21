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

import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.pipeline.InstalledFormats;

import org.junit.jupiter.api.Test;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The one launcher: a run over a copy of the input, made or said why not, the copy let go of
/// last; and a run refused before it began.
class TestPipelineRun {

    // A call of the document's input as JSON, and a dispatch of its events
    private static final String READ = "{\"call\": {\"function\": \"json\", \"select\": [{\"parts\":"
                                       + " [{\"capture\": {\"group\": 0}}]}], \"name\": \"events\"}},"
                                       + " {\"apply-templates\": {\"select\": {\"parts\": [{\"capture\":"
                                       + " {\"var_id\": \"events\"}}]}, \"mode\": \"records\"}}";

    // A document whose body is BODY, its records' `n` written
    private static final String PROJECT = """
            {"name": "launched", "version": 5,
             "source": {"buffer_size": 16, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": BODY},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
               "match": "path", "body": [{"value-of": {"parts": [{"capture": {"label": "n"}}]}}]}]}
            """;

    private static final String ONCE = PROJECT.replace("BODY", "[" + READ + "]");
    private static final String TWICE = PROJECT.replace("BODY",
            "[" + READ + ", " + READ.replace("\"events\"", "\"again\"") + "]");

    private static final Message RAN = new Message(Severity.WARNING, "the run");
    private static final Message WHY = new Message(Severity.FATAL, "not run");

    /// A project that reads its input once in order is run over it as it is: the run's messages
    /// are what is said, and what the run held is let go of after it.
    @Test
    void aRunOverWhatItCanReadSaysItsMessagesAndClosesAfter() {
        final List<String> happened = new ArrayList<>();

        final PipelineRun.Outcome outcome = PipelineRun.copied(compile(ONCE), input(), null,
                source -> {
                    happened.add("ran");
                    return List.of(RAN);
                },
                () -> {
                    happened.add("not run");
                    return List.of(WHY);
                },
                () -> happened.add("closed"));

        assertThat(outcome.ran()).isTrue();
        assertThat(outcome.said()).containsExactly(RAN);
        assertThat(happened).containsExactly("ran", "closed");
    }

    /// A project that seeks, with nowhere to copy its input to, is not run: the copy says why,
    /// then the caller does, and what the run would have held is still let go of.
    @Test
    void anInputThatCannotBeCopiedIsNotRunAndTheCopySaysWhyFirst() {
        final List<String> happened = new ArrayList<>();

        final PipelineRun.Outcome outcome = PipelineRun.copied(compile(TWICE), input(), null,
                source -> {
                    happened.add("ran");
                    return List.of(RAN);
                },
                () -> {
                    happened.add("not run");
                    return List.of(WHY);
                },
                () -> happened.add("closed"));

        assertThat(outcome.ran()).isFalse();
        assertThat(happened).containsExactly("not run", "closed");
        assertThat(outcome.said()).hasSizeGreaterThan(1).last().isEqualTo(WHY);
        assertThat(outcome.said().getFirst().text()).contains("no temporary directory");
    }

    /// A refused run still writes its document, empty, and says why.
    @Test
    void aRefusedRunWritesAnEmptyDocumentAndSaysWhy() throws SAXException {
        final List<String> events = new ArrayList<>();

        final List<Message> said = PipelineRun.refusedBinary(new DefaultHandler() {
            @Override
            public void startDocument() {
                events.add("start");
            }

            @Override
            public void endDocument() {
                events.add("end");
            }
        }, "the input was text");

        assertThat(events).containsExactly("start", "end");
        assertThat(said).singleElement().satisfies(message -> {
            assertThat(message.severity()).isEqualTo(Severity.FATAL);
            assertThat(message.text()).endsWith("but the input was text");
        });
        assertThat(PipelineRun.refusedBinary(null, "nothing to write to")).hasSize(1);
    }

    /// A handler that will not take the document fails the parse, as from any run.
    @Test
    void aHandlerThatRefusesTheDocumentFailsTheRefusal() {
        assertThatThrownBy(() -> PipelineRun.refusedBinary(new DefaultHandler() {
            @Override
            public void startDocument() throws SAXException {
                throw new SAXException("closed");
            }
        }, "the input was text")).isInstanceOf(SAXException.class).hasMessage("closed");
    }

    private static StreamSource input() {
        return StreamSource.forward(new ByteArrayInputStream(
                "{\"n\":1}{\"n\":2}".getBytes(StandardCharsets.UTF_8)));
    }

    private static CompiledProject compile(final String project) {
        return Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY, InstalledFormats.REGISTRY);
    }
}
