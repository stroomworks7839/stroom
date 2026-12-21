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

import jakarta.inject.Inject;
import jakarta.inject.Provider;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/// The files a user uploads for a binary read's sample (design 50 step 4d2): a binary format's
/// sample is a file chosen, not text pasted. The upload servlet keeps them in the user's resource
/// store, which holds a user's uploads for that user alone, and for an hour from when one was
/// last read.
///
/// The store is optional, as the Shapeshifter module binds it: a Stroom with no uploads, as headless is, has
/// none, and says so when asked for one.
class UploadedSamples {

    private final Optional<Provider<ResourceStore>> resourceStoreProvider;
    private final Provider<SourceConfig> sourceConfigProvider;

    @Inject
    UploadedSamples(final Optional<Provider<ResourceStore>> resourceStoreProvider,
                    final Provider<SourceConfig> sourceConfigProvider) {
        this.resourceStoreProvider = resourceStoreProvider;
        this.sourceConfigProvider = sourceConfigProvider;
    }

    /// A file the caller uploaded, as a source the run reads whole however long it is, and as much
    /// of its head as the viewer would fetch to be shown (design 50 phase 5, Q-T4).
    ///
    /// @param key The uploaded file's key.
    /// @return What the run runs over.
    /// @throws UncheckedIOException When the file is no longer held, or cannot be read.
    SampleSource read(final ResourceKey key) {
        final Path file = resourceStoreProvider
                .map(provider -> provider.get().getTempFile(key))
                .orElse(null);
        if (file == null || !Files.isRegularFile(file)) {
            throw new UncheckedIOException("the file chosen is no longer held: choose it again",
                    new IOException("no upload for " + key));
        }
        return SampleSource.over(StreamSource.file(file), sourceConfigProvider.get().getMaxCharactersPerFetch());
    }

    /// Lets go of an upload another has replaced, rather than leave it on disk for the store's
    /// hour. Only the caller's own uploads are theirs to let go of; one already gone is no
    /// matter.
    ///
    /// @param key The replaced upload's key.
    void forget(final ResourceKey key) {
        resourceStoreProvider.ifPresent(provider -> provider.get().deleteTempFile(key));
    }
}
