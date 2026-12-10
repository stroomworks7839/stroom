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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A call takes no route, which its templates' paths say (design 51 step 4b), and a dispatch takes no
/// read (step 3e): a reader is called.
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
}
