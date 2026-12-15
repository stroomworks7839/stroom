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

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/// What the native fixtures hold beyond their output (design 42 §9b step 1e, §9e step 3d): the
/// golden runner compares a project's output alone.
class TestNativeFixtures {

    /// The native twin is read against its original's input and golden, so that a body written
    /// over a reader's records is shown to be the job the regex one does (§6's first test); they
    /// are copies, so that the golden runner reads each fixture's own, and this keeps them so.
    @Test
    void theNativeTwinReadsTheOriginalsInputAgainstItsGolden() {
        twin("json_to_xml", "input.txt");
    }

    /// XML's twins (design 42 §9e step 3d, ruling 7): `xml_to_json`'s, each record's fields by
    /// name and each nested element walked as a map; and `win_sec_xml`'s, its 55 regex extractors
    /// read from `System` and each `Data` by its name, and its body the original's.
    @Test
    void theXmlTwinsReadTheOriginalsInputsAgainstTheirGoldens() {
        twin("xml_to_json", "input.txt");
        twin("win_sec_xml", "input.xml");
    }

    /// The walked twins (design 51 step 4f): each a native fixture's job with its reader's events
    /// walked by `for-each` rather than dispatched, over the same input and against the same
    /// golden. JSON's reads each item's fields by `get`; XML's dispatches each item, a root
    /// element built whole, to the native's own record templates as a value.
    @Test
    void theWalkedTwinsReadTheNativesInputsAgainstTheirGoldens() {
        walked("json_to_xml_native", "json_to_xml_walked", "input.txt");
        walked("xml_to_json_native", "xml_to_json_walked", "input.txt");
        for (final String file : new String[]{"input.bin", "example_output.xml"}) {
            assertThat(FixtureLedger.bytes("projects/parquet_cities_walked/" + file)).as("parquet_cities' " + file)
                    .isEqualTo(FixtureLedger.bytes("projects/parquet_cities/" + file));
        }
    }

    /// `xml_to_json_native` lists the fields a record may have, the native way, and writes those
    /// present in the list's order, a comma before all but the first written: a record without
    /// the first is still JSON (3d's review).
    @Test
    void theXmlToJsonTwinWritesACommaBeforeAllButTheFirstFieldPresent() {
        final EngineHarness.Outcome outcome = EngineHarness.runProject(project("xml_to_json_native"),
                "<record><age>3</age><org><team>a</team></org></record>\n".getBytes(StandardCharsets.UTF_8));

        assertThat(new String(outcome.output(), StandardCharsets.UTF_8))
                .isEqualTo("{\"age\":\"3\",\"org\":{\"team\":\"a\"}}\n");
        assertThat(outcome.messages()).isEmpty();
    }

    /// The XML a JSON string holds, read by the xml reader where 1e left it to the byte path:
    /// the second payload's `a & b.txt` has a bare `&`, which is no XML. The byte path read it;
    /// the reader says so, at the place it stopped, and the next record is read.
    @Test
    void aPayloadThatIsNoXmlIsOneErrorWhereTheBytePathReadIt() {
        assertThat(run("xml_in_json_string_native").messages()).extracting(EngineHarness.Message::toString)
                .containsExactly("Error\tTemplate 'event' could not read a record: the XML cannot be read at byte 55 "
                                 + "of its content (line 1, character 56 of the line): Unexpected character ' ' (code "
                                 + "32) (missing name?)");
        assertThat(FixtureLedger.bytes("projects/xml_in_json_string_native/input.txt"))
                .isEqualTo(FixtureLedger.bytes("projects/xml_in_json_string/input.txt"));
        // Under ignore_errors, where the original is not: without it the error ends the run
        assertThat(project("xml_in_json_string_native")).contains("\"ignore_errors\": true");
        assertThat(project("xml_in_json_string")).contains("\"ignore_errors\": false");
    }

    /// The phase's reason (§7 item 3): CDATA, a comment and entities in the values, a namespace
    /// prefix and a default namespace, and an entry commented out, read with nothing to say.
    @Test
    void markupInTheValuesIsReadWithNothingToSay() {
        assertThat(EngineHarness.runProject(project("xml_markup_in_values"),
                FixtureLedger.bytes("projects/xml_markup_in_values/input.xml")).messages()).isEmpty();
    }

    /// A line whose JSON will not read is one error, and the next line is read: each region the
    /// regex hands on is a reading of its own (P3's embedding form). The error is placed in the
    /// JSON; a watched run, as the editor's preview is, also places the JSON in the input, line
    /// 4's at byte 342. An unwatched run's groups are copies, with no place in the input to give.
    @Test
    void aLogLineWhoseJsonWillNotReadIsOneErrorAndTheNextLineReads() {
        final String said = "Error\tTemplate 'detail' could not read a record: the JSON cannot be read at byte 41 "
                            + "of its content (line 1, byte 41 of the line): Unexpected end-of-input "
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

    // A native twin is its original's input and golden, copies held identical, read in silence
    private static void twin(final String original, final String input) {
        for (final String file : new String[]{input, "example_output.xml"}) {
            assertThat(FixtureLedger.bytes("projects/" + original + "_native/" + file))
                    .as(original + "'s " + file)
                    .isEqualTo(FixtureLedger.bytes("projects/" + original + "/" + file));
        }
        assertThat(EngineHarness.runProject(project(original + "_native"),
                FixtureLedger.bytes("projects/" + original + "_native/" + input)).messages()).as(original).isEmpty();
    }

    private static void walked(final String original, final String twin, final String input) {
        for (final String file : new String[]{input, "example_output.xml"}) {
            assertThat(FixtureLedger.bytes("projects/" + twin + "/" + file))
                    .as(original + "'s " + file)
                    .isEqualTo(FixtureLedger.bytes("projects/" + original + "/" + file));
        }
        assertThat(project(twin)).contains("\"for-each\"").doesNotContain("\"var_id\": \"events\"");
        assertThat(EngineHarness.runProject(project(twin), FixtureLedger.bytes("projects/" + twin + "/" + input))
                .messages()).as(twin).isEmpty();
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
