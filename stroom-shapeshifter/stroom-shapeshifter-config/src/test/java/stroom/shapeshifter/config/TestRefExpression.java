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

/// Facts a reference's parts say of themselves.
class TestRefExpression {

    @Test
    void sizeSliceAndBytesAreTheAccessorsThatReadBytes() {
        for (final RefExpression.RefPart.Accessor.Kind kind : RefExpression.RefPart.Accessor.Kind.values()) {
            assertThat(kind.readsBytes())
                    .as("%s", kind)
                    .isEqualTo(kind == RefExpression.RefPart.Accessor.Kind.SIZE
                               || kind == RefExpression.RefPart.Accessor.Kind.SLICE
                               || kind == RefExpression.RefPart.Accessor.Kind.BYTES);
        }
    }
}
