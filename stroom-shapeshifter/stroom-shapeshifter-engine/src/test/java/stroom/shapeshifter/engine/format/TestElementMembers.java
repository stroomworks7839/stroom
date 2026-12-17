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

package stroom.shapeshifter.engine.format;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// X2's naming of an element's members (design 51): an attribute by `@`, the text by `#text`, and
/// a child by its name, which is everything else.
class TestElementMembers {

    /// An attribute is `@` and its name, and is no child.
    @Test
    void anAttributeIsNamedByItsAtAndIsNoChild() {
        assertThat(ElementMembers.isAttribute("@id")).isTrue();
        assertThat(ElementMembers.isAttribute("id")).isFalse();
        assertThat(ElementMembers.isChild("@id")).isFalse();
    }

    /// The text is `#text`, and is no child; any other name is a child's.
    @Test
    void theTextIsNoChildAndAnyOtherNameIs() {
        assertThat(ElementMembers.isChild(ElementMembers.TEXT)).isFalse();
        assertThat(ElementMembers.isAttribute(ElementMembers.TEXT)).isFalse();
        assertThat(ElementMembers.isChild("to")).isTrue();
        assertThat(ElementMembers.isChild("text")).isTrue();
    }
}
