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

/// The functions as the editor is told them (design 51 step 5b): a list the JSON leaves out is
/// none, and the pure ones are those a `conditions`' `let` may call.
class TestShapeshifterFunctions {

    /// A list left out is none, and names nothing impure.
    @Test
    void functionsLeftOutAreNone() {
        final ShapeshifterFunctions functions = new ShapeshifterFunctions(null);
        assertThat(functions.getFunctions()).isEmpty();
        assertThat(functions.pureNames()).isEmpty();
        assertThat(functions.impure("fetch-json")).isFalse();
    }

    /// The pure names leave the impure out, in the functions' order, and only a registered impure
    /// function is said to be impure.
    @Test
    void thePureNamesLeaveTheImpureOut() {
        final ShapeshifterFunctions functions = new ShapeshifterFunctions(List.of(
                new ShapeshifterFunctions.Function("add-meta", true),
                new ShapeshifterFunctions.Function("lookup", false),
                new ShapeshifterFunctions.Function("source", false)));
        assertThat(functions.pureNames()).containsExactly("lookup", "source");
        assertThat(functions.impure("add-meta")).isTrue();
        assertThat(functions.impure("lookup")).isFalse();
        assertThat(functions.impure("unknown")).isFalse();
        assertThat(functions.registered("lookup")).isTrue();
        assertThat(functions.registered("add-meta")).isTrue();
        assertThat(functions.registered("unknown")).isFalse();
    }

    /// The list is a copy, which the caller cannot change after.
    @Test
    void theListIsNotTheCallersToChangeAfter() {
        final List<ShapeshifterFunctions.Function> given = new ArrayList<>();
        given.add(new ShapeshifterFunctions.Function("lookup", false));
        final ShapeshifterFunctions functions = new ShapeshifterFunctions(given);
        given.clear();
        assertThat(functions.getFunctions()).hasSize(1);
        assertThatThrownBy(() -> functions.getFunctions().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
