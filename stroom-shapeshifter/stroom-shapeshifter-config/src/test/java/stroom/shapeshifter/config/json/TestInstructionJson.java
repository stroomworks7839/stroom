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

package stroom.shapeshifter.config.json;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Instruction;
import stroom.shapeshifter.config.OnNoMatch;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// An instruction is read by its family and refused where no family has it. A read takes no
/// route, which its templates' paths say (design 51 step 4b), and a dispatch takes no read
/// (step 3e): a format is read with read. What a dispatch does with what no template takes is
/// skip or copy (design 52 §10.3).
class TestInstructionJson {

    @Test
    void aKindNoFamilyHasIsRefusedByName() {
        assertThatThrownBy(() -> InstructionJson.read(JsonText.parse("{\"teleport\": {}}")))
                .hasMessage("Unknown instruction: teleport");
    }

    @Test
    void aFamilyAnswersNothingForAnotherFamilysKindOrInstruction() {
        final JsonValue text = JsonText.parse("\"hello\"");
        final Instruction written = new Instruction.Text("hello");
        assertThat(FlowJson.read("text", text)).isNull();
        assertThat(InvokeJson.read("text", text)).isNull();
        assertThat(TextJson.read("text", text)).isNull();
        assertThat(NumberJson.read("text", text)).isNull();
        assertThat(MutationJson.read("text", text)).isNull();
        assertThat(ContentJson.read("text", text)).isEqualTo(written);
        assertThat(FlowJson.write(written)).isNull();
        assertThat(InvokeJson.write(written)).isNull();
        assertThat(TextJson.write(written)).isNull();
        assertThat(NumberJson.write(written)).isNull();
        assertThat(MutationJson.write(written)).isNull();
        assertThat(JsonText.print(ContentJson.write(written))).isEqualTo("{\"text\":\"hello\"}");
    }

    @Test
    void anInstructionIsNotAnObjectOfOneKey() {
        assertThatThrownBy(() -> InstructionJson.read(JsonText.parse("{\"text\": \"a\", \"copy\": {}}")))
                .isInstanceOf(ConfigException.class);
    }

    @Test
    void aReadTakesNoRoute() {
        // The route is the templates' now, a path on each (design 51 step 4b)
        final String read = "{\"read\": {\"format\": \"json\", \"select\": [], \"route\": \"people[*]\","
                            + " \"name\": \"events\"}}";

        assertThatThrownBy(() -> InstructionJson.read(JsonText.parse(read)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown field 'route' in read");
    }

    @Test
    void aDispatchTakesNoRead() {
        final String dispatch = "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"group\": 0}}]},"
                                + " \"read\": {\"format\": \"json\"}, \"mode\": \"records\"}}";

        assertThatThrownBy(() -> InstructionJson.read(JsonText.parse(dispatch)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown field 'read' in apply-templates");
    }

    @Test
    void aDispatchSkipsWhatNoTemplateTakesUnlessItSaysCopy() {
        assertThat(onNoMatch("")).isEqualTo(OnNoMatch.SKIP);
        assertThat(onNoMatch(", \"on-no-match\": \"skip\"")).isEqualTo(OnNoMatch.SKIP);
        assertThat(onNoMatch(", \"on-no-match\": \"copy\"")).isEqualTo(OnNoMatch.COPY);
    }

    @Test
    void onlyCopyIsWrittenSinceSkipIsWhatLeavingItOutSays() {
        assertThat(JsonText.print(InstructionJson.write(InstructionJson.read(JsonText.parse(dispatch(
                ", \"on-no-match\": \"skip\""))))))
                .doesNotContain("on-no-match");
        assertThat(JsonText.print(InstructionJson.write(InstructionJson.read(JsonText.parse(dispatch(
                ", \"on-no-match\": \"copy\""))))))
                .contains("\"on-no-match\":\"copy\"");
    }

    @Test
    void anythingButSkipOrCopyIsRefused() {
        assertThatThrownBy(() -> onNoMatch(", \"on-no-match\": \"deep\""))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("on-no-match");
    }

    private static OnNoMatch onNoMatch(final String more) {
        return ((Instruction.ApplyTemplates) InstructionJson.read(JsonText.parse(dispatch(more)))).directive()
                .onNoMatch();
    }

    private static String dispatch(final String more) {
        return "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"group\": 0}}]},"
               + " \"mode\": \"records\"" + more + "}}";
    }
}
