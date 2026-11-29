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

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// What a match's declared fields may be (design 42 §2), checked when the match is made.
class TestMatchExpression {

    @Test
    void aMissingFieldNameIsRefusedAsAnEmptyOneIs() {
        assertThatThrownBy(() -> new MatchExpression.Record(Arrays.asList("a", null)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("A record match's field names cannot be empty");
        assertThatThrownBy(() -> new MatchExpression.Native.Json(null, Arrays.asList(null, "b")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("A json match's field names cannot be empty");
        assertThatThrownBy(() -> new MatchExpression.Native.Parquet(null, Arrays.asList("a", null)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("A parquet match's field names cannot be empty");
        assertThatThrownBy(() -> new MatchExpression.Native.Xml(null, Arrays.asList("a", "")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("An xml match's field names cannot be empty");
    }

    @Test
    void anXmlMatchReadsItsRecordsAsText() {
        // X6: decoded by the feed's encoding, as JSON is; Parquet alone is read as stored bytes
        final MatchExpression.Native xml = new MatchExpression.Native.Xml(null, null);
        assertThat(xml.binary()).isFalse();
        assertThat(xml.format()).isEqualTo("xml");
        assertThat(xml.select()).isEqualTo(Route.ROOT);
        assertThat(xml.fields()).isEmpty();
    }
}
