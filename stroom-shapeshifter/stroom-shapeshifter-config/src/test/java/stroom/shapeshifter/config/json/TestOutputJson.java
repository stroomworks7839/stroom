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
import stroom.shapeshifter.config.OnNoMatch;
import stroom.shapeshifter.config.OutputNode;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A call takes no route, which its templates' paths say (design 51 step 4b), and a dispatch takes no
/// read (step 3e): a reader is called. What a dispatch does with what no template takes is skip or
/// copy (design 52 §10.3).
class TestOutputJson {

    @Test
    void aCallTakesNoRoute() {
        // The route is the templates' now, a path on each (design 51 step 4b)
        final String call = "{\"call\": {\"function\": \"json\", \"select\": [], \"route\": \"people[*]\","
                            + " \"name\": \"events\"}}";

        assertThatThrownBy(() -> OutputJson.readOutput(JsonText.parse(call)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown field 'route' in call");
    }

    @Test
    void aDispatchTakesNoRead() {
        final String dispatch = "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"group\": 0}}]},"
                                + " \"read\": {\"format\": \"json\"}, \"mode\": \"records\"}}";

        assertThatThrownBy(() -> OutputJson.readOutput(JsonText.parse(dispatch)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown field 'read' in apply-templates");
    }

    @Test
    void aDispatchSkipsWhatNoTemplateTakesUnlessItSaysCopy() {
        assertThat(onNoMatch("")).isEqualTo(OnNoMatch.SKIP);
        assertThat(onNoMatch(", \"on_no_match\": \"skip\"")).isEqualTo(OnNoMatch.SKIP);
        assertThat(onNoMatch(", \"on_no_match\": \"copy\"")).isEqualTo(OnNoMatch.COPY);
    }

    @Test
    void onlyCopyIsWrittenSinceSkipIsWhatLeavingItOutSays() {
        assertThat(JsonText.print(OutputJson.writeOutput(OutputJson.readOutput(JsonText.parse(dispatch(
                ", \"on_no_match\": \"skip\""))))))
                .doesNotContain("on_no_match");
        assertThat(JsonText.print(OutputJson.writeOutput(OutputJson.readOutput(JsonText.parse(dispatch(
                ", \"on_no_match\": \"copy\""))))))
                .contains("\"on_no_match\":\"copy\"");
    }

    @Test
    void anythingButSkipOrCopyIsRefused() {
        assertThatThrownBy(() -> onNoMatch(", \"on_no_match\": \"deep\""))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("on_no_match");
    }

    private static OnNoMatch onNoMatch(final String more) {
        return ((OutputNode.ApplyTemplates) OutputJson.readOutput(JsonText.parse(dispatch(more)))).directive()
                .onNoMatch();
    }

    private static String dispatch(final String more) {
        return "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"group\": 0}}]},"
               + " \"mode\": \"records\"" + more + "}}";
    }
}
