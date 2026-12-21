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
import stroom.util.io.ByteSize;
import stroom.util.io.TempDirProvider;

import jakarta.inject.Provider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// Where an element's parser copies an input a project seeks in (design 51 step 1b): Stroom's
/// temporary directory, up to `stroom.shapeshifter.spillLimit`; nowhere where a build has no
/// temporary directory.
class TestShapeshifterServices {

    @Test
    void anInputIsCopiedToStroomsTemporaryDirectoryUpToTheConfiguredLimit(@TempDir final Path directory) {
        final TempDirProvider temp = () -> directory;
        final ShapeshifterConfig config = new ShapeshifterConfig(ByteSize.ofMebibytes(3));

        final Services services = services(() -> temp, () -> config);

        assertThat(services.lookup(CopyPlace.class)).isEqualTo(new CopyPlace(directory, 3L * 1024 * 1024));
    }

    @Test
    void anInputIsCopiedUpToTheDefaultWithNoConfiguration(@TempDir final Path directory) {
        final TempDirProvider temp = () -> directory;

        final Services services = services(() -> temp, null);

        assertThat(services.lookup(CopyPlace.class)).isEqualTo(new CopyPlace(directory, 10L << 30));
    }

    @Test
    void aBuildWithNoTemporaryDirectoryGivesNoPlace() {
        assertThat(services(null, ShapeshifterConfig::new).lookup(CopyPlace.class)).isNull();
    }

    @Test
    void aPreviewCopiesWhereAnElementsParserWouldAndReachesNothingElse(@TempDir final Path directory) {
        final TempDirProvider temp = () -> directory;
        final ShapeshifterServices services = new ShapeshifterServices(null, null, null, null, null, null, null,
                null, null, null, null, null, null, () -> temp,
                () -> new ShapeshifterConfig(ByteSize.ofMebibytes(3)));

        final Services preview = services.forPreview();

        assertThat(preview.lookup(CopyPlace.class)).isEqualTo(new CopyPlace(directory, 3L * 1024 * 1024));
        assertThat(preview.lookup(TempDirProvider.class)).isNull();
    }

    @Test
    void aPreviewInABuildWithNoTemporaryDirectoryCopiesToTheJdksOwn() {
        final ShapeshifterServices services = new ShapeshifterServices(null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, ShapeshifterConfig::new);

        assertThat(services.forPreview().lookup(CopyPlace.class)).isEqualTo(new CopyPlace(
                Path.of(System.getProperty("java.io.tmpdir")), CopyPlace.DEFAULT_BOUND));
    }

    // An element's services, from a build with only a temporary directory and a configuration
    private static Services services(final Provider<TempDirProvider> temp,
                                     final Provider<ShapeshifterConfig> config) {
        return new ShapeshifterServices(null, null, null, null, null, null, null, null, null, null, null, null, null,
                temp, config).forElement(null, null, null, List.of(), null);
    }
}
