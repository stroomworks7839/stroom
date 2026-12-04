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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// An option a format publishes: a name, a type and help, each there.
class TestFormatOption {

    @Test
    void anOptionHasItsNameTypeAndHelp() {
        final FormatOption option = new FormatOption("delimiter", FormatOption.Type.TEXT, "What separates fields");

        assertThat(option.name()).isEqualTo("delimiter");
        assertThat(option.type()).isEqualTo(FormatOption.Type.TEXT);
        assertThat(option.help()).isEqualTo("What separates fields");
    }

    @Test
    void anOptionWithoutANameOrWithAnyPartMissingIsRefused() {
        assertThatThrownBy(() -> new FormatOption(" ", FormatOption.Type.TEXT, "help"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A format's option has a name");
        assertThatThrownBy(() -> new FormatOption(null, FormatOption.Type.TEXT, "help"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FormatOption("a", null, "help"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FormatOption("a", FormatOption.Type.TEXT, null))
                .isInstanceOf(NullPointerException.class);
    }
}
