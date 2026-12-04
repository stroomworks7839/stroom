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

package stroom.shapeshifter.format.parquet;

import stroom.shapeshifter.engine.format.RecordFormat;

import com.google.inject.AbstractModule;
import com.google.inject.multibindings.Multibinder;

/// Parquet as a format under Stroom's Guice (design 50 §5, S7): installed, it adds [ParquetFormat] to the
/// formats every configuration compiles against, so that a format is a module and its jar, with
/// no change to the model, the client or the pipeline.
public final class ParquetFormatModule extends AbstractModule {

    /// Adds [ParquetFormat] to the set of formats.
    @Override
    protected void configure() {
        // One format holds nothing, so one serves every compile
        Multibinder.newSetBinder(binder(), RecordFormat.class).addBinding().toInstance(new ParquetFormat());
    }
}
