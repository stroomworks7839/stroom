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

package stroom.shapeshifter.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// How a template's mode is named in the compile's refusals and the run's messages.
class TestTemplate {

    @Test
    void aModeIsNamedAtTheStartOfASentenceOrWithinOne() {
        assertThat(Template.modeName(null, true)).isEqualTo("The default mode");
        assertThat(Template.modeName(null, false)).isEqualTo("the default mode");
        assertThat(Template.modeName("kv", true)).isEqualTo("Mode 'kv'");
        assertThat(Template.modeName("kv", false)).isEqualTo("mode 'kv'");
    }
}
