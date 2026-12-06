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


package stroom.shapeshifter.shared;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The formats as the editor is told them (design 50 step 4a): a list the JSON leaves out is none.
class TestShapeshifterFormats {

    @Test
    void formatsLeftOutAreNoneAndNoNameIsFound() {
        final ShapeshifterFormats formats = new ShapeshifterFormats(null);
        assertThat(formats.getFormats()).isEmpty();
        assertThat(formats.format("json")).isNull();
    }

    @Test
    void optionsLeftOutAreNone() {
        assertThat(new ShapeshifterFormats.Format("json", true, false, null).getOptions()).isEmpty();
    }

    @Test
    void aFormatIsFoundByItsName() {
        final ShapeshifterFormats.Format json = new ShapeshifterFormats.Format("json", true, false, List.of());
        final ShapeshifterFormats.Format xml = new ShapeshifterFormats.Format("xml", true, false, List.of());
        final ShapeshifterFormats formats = new ShapeshifterFormats(List.of(json, xml));
        assertThat(formats.format("xml")).isSameAs(xml);
        assertThat(formats.format("csv")).isNull();
    }

    @Test
    void theListsAreNotTheCallersToChangeAfter() {
        final List<ShapeshifterFormats.Format> given = new ArrayList<>();
        given.add(new ShapeshifterFormats.Format("json", true, false, List.of()));
        final ShapeshifterFormats formats = new ShapeshifterFormats(given);
        given.clear();
        assertThat(formats.getFormats()).hasSize(1);
        assertThatThrownBy(() -> formats.getFormats().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
