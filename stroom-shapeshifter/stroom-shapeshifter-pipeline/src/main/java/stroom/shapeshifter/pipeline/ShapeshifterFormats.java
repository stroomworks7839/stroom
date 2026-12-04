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

import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.formats.json.JsonFormat;
import stroom.shapeshifter.formats.parquet.ParquetFormat;
import stroom.shapeshifter.formats.xml.XmlFormat;

/// The native formats a configuration may read under Stroom (design 42 §4, §9b step 1d, §9d step
/// 2d, §9e step 3c): every reader the formats modules have, registered once, and compiled against wherever a
/// configuration is: a pipeline's parser, stepping, and the editor's validate and Run.
///
/// A constant, where the functions are a Guice multibinding ([StroomFunctionLibrary]): functions
/// come from every module that contributes one, and formats from the formats modules alone, each
/// registered here by name, so there is nothing to collect. A registry is immutable and makes a
/// fresh reader for each compile, so one serves every compile at once. Binding it is the step to
/// take when formats come from modules this one does not name.
final class ShapeshifterFormats {

    /// JSON, Parquet and XML.
    static final FormatRegistry REGISTRY = FormatRegistry.builder()
            .register(new JsonFormat())
            .register(new ParquetFormat())
            .register(new XmlFormat())
            .build();

    private ShapeshifterFormats() {
    }
}
