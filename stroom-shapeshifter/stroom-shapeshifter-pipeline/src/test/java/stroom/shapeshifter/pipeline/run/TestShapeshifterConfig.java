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

import stroom.util.io.ByteSize;
import stroom.util.json.JsonUtil;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// `stroom.shapeshifter`: the most of one input Stroom copies for a project that seeks in it
/// (design 51 step 1b), 10 GiB unless it is set.
class TestShapeshifterConfig {

    @Test
    void theSpillLimitIsTenGibibytesByDefault() {
        assertThat(new ShapeshifterConfig().getSpillLimit()).isEqualTo(ByteSize.ofGibibytes(10));
        assertThat(new ShapeshifterConfig(null).getSpillLimit()).isEqualTo(ByteSize.ofGibibytes(10));
    }

    @Test
    void theSpillLimitIsReadAsItIsSet() {
        final ShapeshifterConfig config = JsonUtil.readValue("{\"spillLimit\": \"512MiB\"}",
                ShapeshifterConfig.class);

        assertThat(config.getSpillLimit().getBytes()).isEqualTo(512L * 1024 * 1024);
    }
}
