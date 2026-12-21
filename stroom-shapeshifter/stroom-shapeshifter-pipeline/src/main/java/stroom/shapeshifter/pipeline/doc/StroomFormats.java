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

package stroom.shapeshifter.pipeline.doc;

import stroom.shapeshifter.format.api.FormatRegistry;
import stroom.shapeshifter.format.api.RecordFormat;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.Set;

/// The formats a Shapeshifter configuration may read under Stroom (design 50 §5, S7): every
/// [RecordFormat] the Guice multibinder collected, from each format's module Stroom installs, as
/// one registry that a pipeline's parser, stepping, and the editor's validate and Run compile
/// against. The counterpart of [StroomFunctionLibrary]; the Shapeshifter module declares the set, so
/// that a Stroom with no format installed has none and compiles every configuration that reads
/// none.
@Singleton
public class StroomFormats {

    private final FormatRegistry registry;

    /// The registry of the formats bound, built as Stroom starts, which a format named as a
    /// function stops: a name is read or called, never both (design 51 M20).
    ///
    /// @param formats   every format a module bound, two of one name refused unless one class
    /// @param functions the functions bound, none of which may share a format's name
    @Inject
    public StroomFormats(final Set<RecordFormat> formats, final StroomFunctionLibrary functions) {
        this.registry = FormatRegistry.of(formats);
        registry.refuseNamesOf(name -> functions.registry().lookup(name) != null);
    }

    /// The formats, built once and not changed after.
    ///
    /// @return the registry
    public FormatRegistry registry() {
        return registry;
    }
}
