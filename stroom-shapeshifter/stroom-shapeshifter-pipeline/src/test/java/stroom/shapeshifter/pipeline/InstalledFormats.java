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
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.format.json.JsonFormatModule;
import stroom.shapeshifter.format.parquet.ParquetFormatModule;
import stroom.shapeshifter.format.xml.XmlFormatModule;
import stroom.shapeshifter.pipeline.doc.StroomFormats;
import stroom.shapeshifter.pipeline.function.ShapeshifterFunctionModule;

import com.google.inject.Guice;
import com.google.inject.multibindings.Multibinder;

/// The formats as Stroom installs them (design 50 S7), for the tests that compile a configuration
/// reading one: the set [ShapeshifterModule] declares and each format's own module fills, made
/// by Guice, so that what a test compiles against is what Stroom's assemblies do. Stroom's functions
/// are installed beside them, as Stroom installs them, which no format may share a name with.
public final class InstalledFormats {

    /// JSON, Parquet and XML, collected by Stroom's own [StroomFormats].
    public static final StroomFormats STROOM = Guice.createInjector(
                    binder -> Multibinder.newSetBinder(binder, RecordFormat.class),
                    new ShapeshifterFunctionModule(),
                    new JsonFormatModule(),
                    new ParquetFormatModule(),
                    new XmlFormatModule())
            .getInstance(StroomFormats.class);

    /// The same formats' registry.
    public static final FormatRegistry REGISTRY = STROOM.registry();

    private InstalledFormats() {
    }
}
