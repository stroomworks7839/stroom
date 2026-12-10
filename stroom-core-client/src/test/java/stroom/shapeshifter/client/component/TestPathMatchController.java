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

package stroom.shapeshifter.client.component;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Route;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The route a path form shows and reads (design 51 step 4b1): blank is what is dispatched
/// itself, and text that is no route is refused, saying why.
class TestPathMatchController {

    @Test
    void theRouteIsShownAsWrittenAndTheRootAsNothing() {
        assertThat(PathMatchController.routeText(Route.ROOT)).isEmpty();
        assertThat(PathMatchController.routeText(Route.parse("people[*]"))).isEqualTo("people[*]");
    }

    @Test
    void aBlankRouteIsWhatIsDispatchedItself() {
        assertThat(PathMatchController.route("")).isEqualTo(Route.ROOT);
        assertThat(PathMatchController.route("   ")).isEqualTo(Route.ROOT);
        assertThat(PathMatchController.route(null)).isEqualTo(Route.ROOT);
    }

    @Test
    void aRouteIsReadTrimmed() {
        assertThat(PathMatchController.route(" Event[*] ")).isEqualTo(Route.parse("Event[*]"));
    }

    @Test
    void textThatIsNoRouteIsRefused() {
        assertThatThrownBy(() -> PathMatchController.route("$.people"))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("a route has no '$'");
    }
}
