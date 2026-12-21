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

package stroom.shapeshifter.pipeline.preview;

import stroom.resource.api.ResourceStore;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.ui.config.shared.SourceConfig;
import stroom.util.shared.ResourceKey;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.multibindings.OptionalBinder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// A binary read's sample, a file the user uploaded (design 50 step 4d2)
class TestUploadedSamples {

    private static final ResourceKey KEY = new ResourceKey("k-1", "orders.parquet");
    private static final String NOT_HELD = "the file chosen is no longer held: choose it again";

    private final ResourceStore store = mock(ResourceStore.class);
    private final UploadedSamples samples = new UploadedSamples(Optional.of(() -> store), SourceConfig::new);

    @Test
    void anUploadedFileIsASourceReadWholeAndShownAsTheViewerWould(@TempDir final Path dir) throws IOException {
        // A file that seeks, run whole however long it is (design 50 Q-T4), and shown no further
        // than the viewer fetches
        final byte[] bytes = new byte[(int) new SourceConfig().getMaxCharactersPerFetch() + 10];
        Arrays.fill(bytes, (byte) 0x80);
        when(store.getTempFile(KEY)).thenReturn(Files.write(dir.resolve("upload"), bytes));

        final SampleSource sample = samples.read(KEY);

        assertThat(sample.source().access()).isEqualTo(StreamSource.Access.SEEKABLE);
        assertThat(sample.length()).isEqualTo(bytes.length);
        try (InputStream reader = sample.source().open(0)) {
            assertThat(reader.readAllBytes()).isEqualTo(bytes);
        }
        assertThat(sample.shown()).hasSize(bytes.length - 10);
    }

    @Test
    void anUploadNoLongerHeldIsSaid() {
        // The store keeps an upload an hour from when it was last read, and a user's for that
        // user alone: past that, or another's, it has none
        assertThatThrownBy(() -> samples.read(KEY)).isInstanceOf(UncheckedIOException.class)
                .hasMessage(NOT_HELD);
    }

    @Test
    void anUploadWhoseFileHasGoneIsSaid(@TempDir final Path dir) {
        when(store.getTempFile(KEY)).thenReturn(dir.resolve("deleted"));

        assertThatThrownBy(() -> samples.read(KEY)).isInstanceOf(UncheckedIOException.class)
                .hasMessage(NOT_HELD);
    }

    @Test
    void aStroomWithNoUploadsHoldsNone() {
        final UploadedSamples none = new UploadedSamples(Optional.empty(), SourceConfig::new);

        assertThatThrownBy(() -> none.read(KEY)).isInstanceOf(UncheckedIOException.class)
                .hasMessage(NOT_HELD);
        none.forget(KEY);
    }

    @Test
    void theStoreStroomBindsIsTheOneUsedAndAStroomWithoutOneStillStarts() {
        // ShapeshifterModule's optional binding: Stroom binds the store plainly (ResourceModule),
        // and headless binds none (CliModule), which must not stop it starting
        final UploadedSamples bound = Guice.createInjector(new Uploads(true)).getInstance(UploadedSamples.class);
        final UploadedSamples unbound = Guice.createInjector(new Uploads(false)).getInstance(UploadedSamples.class);

        bound.forget(KEY);
        unbound.forget(KEY);

        verify(store).deleteTempFile(KEY);
        assertThatThrownBy(() -> unbound.read(KEY)).hasMessage(NOT_HELD);
    }

    @Test
    void anUploadReplacedIsLetGoOf() {
        samples.forget(KEY);

        verify(store).deleteTempFile(KEY);
    }

    // ShapeshifterModule's binding of the store, with Stroom's own binding of it or without
    private final class Uploads extends AbstractModule {

        private final boolean stroomBindsAStore;

        private Uploads(final boolean stroomBindsAStore) {
            this.stroomBindsAStore = stroomBindsAStore;
        }

        @Override
        protected void configure() {
            OptionalBinder.newOptionalBinder(binder(), ResourceStore.class);
            if (stroomBindsAStore) {
                bind(ResourceStore.class).toInstance(store);
            }
        }
    }
}
