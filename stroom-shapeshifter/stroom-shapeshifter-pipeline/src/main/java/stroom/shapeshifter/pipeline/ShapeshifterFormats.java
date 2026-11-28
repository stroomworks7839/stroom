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

package stroom.shapeshifter.pipeline;

import stroom.shapeshifter.engine.match.FormatRegistry;
import stroom.shapeshifter.formats.json.JsonFormat;

/// The native formats a configuration may read under Stroom (design 42 §4, §9b step 1d): every
/// reader the formats module has, registered once, and compiled against wherever a configuration
/// is: a pipeline's parser, stepping, and the editor's validate and Run.
///
/// A constant, where the functions are a Guice multibinding ([StroomFunctionLibrary]): functions
/// come from every module that contributes one, and formats from the formats module alone, so
/// there is nothing to collect. A registry is immutable and makes a fresh reader for each compile,
/// so one serves every compile at once. Binding it is the step to take when a second source of
/// formats exists.
final class ShapeshifterFormats {

    /// JSON, the formats module's one reader so far.
    static final FormatRegistry REGISTRY = JsonFormat.register(FormatRegistry.builder()).build();

    private ShapeshifterFormats() {
    }
}
