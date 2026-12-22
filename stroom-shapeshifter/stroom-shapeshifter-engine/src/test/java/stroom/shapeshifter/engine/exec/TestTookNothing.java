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

import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// A level's matches that took nothing (design 55 S11): noted per pass, said once a pass stands, each
/// template warned of once in the run, and a pass asked again forgotten.
class TestTookNothing {

    private static final CompiledTemplate[] TEMPLATES = Shapeshifter.compile(ProjectReader.read("""
            {"name": "nothing", "version": 5,
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "first", "match": {"regex": {"pattern": "a*"}},
               "body": []},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "second", "match": {"regex": {"pattern": "b*"}},
               "body": []}]}
            """)).templates();

    private final List<Object[]> said = new ArrayList<>();
    private final MessageLog messages = new MessageLog(new Instrument() {
        @Override
        public void onMessage(final long frameId, final Message message, final long inputOffset) {
            said.add(new Object[]{message.severity(), message.text(), inputOffset});
        }
    });

    /// A pass that noted nothing says nothing.
    @Test
    void aPassThatNotedNothingSaysNothing() {
        new TookNothing(TEMPLATES).say(messages);

        assertThat(messages).isEmpty();
    }

    /// Each template a pass noted is warned of where it was first noted in the pass, in list order.
    @Test
    void aPassThatStandsWarnsWhereEachFirstTookNothing() {
        final TookNothing nothing = new TookNothing(TEMPLATES);
        nothing.note(1, 7);
        nothing.note(0, 3);
        nothing.note(1, 9);
        nothing.say(messages);

        assertThat(said).extracting(m -> m[0], m -> m[1], m -> m[2]).containsExactly(
                tuple(Severity.WARNING, warning("first"), 3L),
                tuple(Severity.WARNING, warning("second"), 7L));
    }

    /// A template is warned of once in the run, however many passes it takes nothing in.
    @Test
    void aTemplateIsWarnedOfOnce() {
        final TookNothing nothing = new TookNothing(TEMPLATES);
        nothing.note(0, 3);
        nothing.say(messages);
        nothing.note(0, 5);
        nothing.say(messages);
        nothing.note(1, 6);
        nothing.say(messages);

        assertThat(messages).extracting(Message::text).containsExactly(warning("first"), warning("second"));
    }

    /// A pass asked again forgets what it noted: the pass that stands is the one said.
    @Test
    void aPassAskedAgainForgetsItsNotes() {
        final TookNothing nothing = new TookNothing(TEMPLATES);
        nothing.note(0, 3);
        nothing.drop();
        nothing.note(1, 4);
        nothing.say(messages);

        assertThat(said).extracting(m -> m[1], m -> m[2]).containsExactly(tuple(warning("second"), 4L));
    }

    private static String warning(final String name) {
        return "Template '" + name + "' matched but took nothing, which is no match: the next template is tried there.";
    }
}
