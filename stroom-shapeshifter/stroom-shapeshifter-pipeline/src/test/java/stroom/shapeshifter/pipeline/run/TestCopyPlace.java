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

import stroom.shapeshifter.engine.function.Services;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Where Stroom copies an input a project seeks in (design 51 steps 1b and 1c), found among a
/// run's services.
class TestCopyPlace {

    /// A bound is a count of bytes: none is a bound, less than none is not.
    @Test
    void aBoundIsACountOfBytes() {
        assertThat(new CopyPlace(Path.of("/tmp"), 0).bound()).isZero();
        assertThatThrownBy(() -> new CopyPlace(Path.of("/tmp"), -1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A copy's bound is a count of bytes, not -1");
    }

    /// A place is somewhere.
    @Test
    void aPlaceHasADirectory() {
        assertThatThrownBy(() -> new CopyPlace(null, 10)).isInstanceOf(NullPointerException.class);
    }

    /// A place given as the only service is found among them, and none where they give none.
    @Test
    void aPlaceIsFoundAmongTheServicesGiven() {
        final CopyPlace place = new CopyPlace(Path.of("/tmp"), 10);

        assertThat(CopyPlace.in(CopyPlace.only(place))).isSameAs(place);
        assertThat(CopyPlace.only(place).lookup(String.class)).isNull();
        assertThat(CopyPlace.in(Services.NONE)).isNull();
    }

    /// Alone, outside Stroom, the place is the JDK's temporary directory, up to 10 GiB.
    @Test
    void alonePlacesTheJdksTemporaryDirectoryUpToTenGib() {
        assertThat(CopyPlace.in(CopyPlace.ALONE)).isEqualTo(new CopyPlace(
                Path.of(System.getProperty("java.io.tmpdir")), 10L << 30));
    }
}
