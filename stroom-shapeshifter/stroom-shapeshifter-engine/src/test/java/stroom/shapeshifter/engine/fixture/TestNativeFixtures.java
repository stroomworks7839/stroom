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

package stroom.shapeshifter.engine.fixture;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// What the native fixtures hold beyond their output (design 42 §9b step 1e): the golden runner
/// compares a project's output alone.
class TestNativeFixtures {

    /// The native twin is read against its original's input and golden, so that a body written
    /// over a reader's records is shown to be the job the regex one does (§6's first test); they
    /// are copies, so that the golden runner reads each fixture's own, and this keeps them so.
    @Test
    void theNativeTwinReadsTheOriginalsInputAgainstItsGolden() {
        for (final String file : new String[]{"input.txt", "example_output.xml"}) {
            assertThat(FixtureLedger.bytes("projects/json_to_xml_native/" + file))
                    .as(file)
                    .isEqualTo(FixtureLedger.bytes("projects/json_to_xml/" + file));
        }
        assertThat(run("json_to_xml_native").messages()).isEmpty();
    }

    /// A line whose JSON will not read is one error, and the next line is read: each region the
    /// regex hands on is a reading of its own (P3's embedding form). The error is placed in the
    /// JSON; a watched run, as the editor's preview is, also places the JSON in the input, line
    /// 4's at byte 342. An unwatched run's groups are copies, with no place in the input to give.
    @Test
    void aLogLineWhoseJsonWillNotReadIsOneErrorAndTheNextLineReads() {
        final String said = "Error\tTemplate 'detail' could not read a record: the JSON cannot be read at byte 41 "
                            + "of its content (line 1, byte 42 of the line): Unexpected end-of-input "
                            + "within/between Object entries";
        assertThat(run("json_in_log_line").messages()).extracting(EngineHarness.Message::toString)
                .containsExactly(said);
        assertThat(EngineHarness.runProjectWatched(project("json_in_log_line"), input("json_in_log_line"))
                .messages()).extracting(EngineHarness.Message::toString)
                .containsExactly(said + "; the content starts at input byte 342");
    }

    /// The XML a JSON string holds is read whole by the byte path, with nothing left over.
    @Test
    void theXmlInAJsonStringIsReadWithNothingLeftOver() {
        assertThat(run("xml_in_json_string").messages()).isEmpty();
    }

    private static EngineHarness.Outcome run(final String name) {
        return EngineHarness.runProject(project(name), input(name));
    }

    private static String project(final String name) {
        return FixtureLedger.text("projects/" + name + "/project.json");
    }

    private static byte[] input(final String name) {
        return FixtureLedger.bytes("projects/" + name + "/input.txt");
    }
}
