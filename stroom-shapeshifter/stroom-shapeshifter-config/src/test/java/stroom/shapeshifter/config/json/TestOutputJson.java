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
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Route;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A call's route as it is written (design 51 step 3b): the root is written as no route, since an
/// empty route reads back as none. A dispatch takes no read (step 3e): a reader is called.
class TestOutputJson {

    @Test
    void aCallsRouteIsWrittenAndReadBack() {
        final OutputNode.Call call = new OutputNode.Call("json", List.of(), Route.parse("people[*]"), Map.of(), null,
                "events");

        assertThat(JsonText.print(OutputJson.writeOutput(call))).contains("\"route\":\"people[*]\"");
        assertThat(OutputJson.readOutput(OutputJson.writeOutput(call))).isEqualTo(call);
    }

    @Test
    void aCallFromTheRootIsWrittenWithNoRoute() {
        final OutputNode.Call call = new OutputNode.Call("json", List.of(), Route.ROOT, Map.of(), null, "events");

        assertThat(JsonText.print(OutputJson.writeOutput(call))).doesNotContain("route");
        assertThat(OutputJson.readOutput(OutputJson.writeOutput(call)))
                .isEqualTo(new OutputNode.Call("json", List.of(), null, Map.of(), null, "events"));
    }

    @Test
    void aDispatchTakesNoRead() {
        final String dispatch = "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\": {\"group\": 0}}]},"
                                + " \"read\": {\"format\": \"json\"}, \"mode\": \"records\"}}";

        assertThatThrownBy(() -> OutputJson.readOutput(JsonText.parse(dispatch)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown field 'read' in apply-templates");
    }
}
