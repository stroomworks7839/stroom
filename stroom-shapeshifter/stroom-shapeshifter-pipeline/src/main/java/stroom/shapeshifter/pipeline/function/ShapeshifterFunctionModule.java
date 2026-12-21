/*
 * Copyright 2016-2026 Crown Copyright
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

package stroom.shapeshifter.pipeline.function;

import stroom.shapeshifter.engine.function.FunctionDefinition;

/// Binds every one of Stroom's functions ([StroomFunctions#all()]) for `StroomFunctionLibrary` to
/// collect (design 26 §5).
public class ShapeshifterFunctionModule extends AbstractShapeshifterFunctionModule {

    @Override
    protected void configureFunctions() {
        for (final FunctionDefinition function : StroomFunctions.all()) {
            bindFunction(function.getClass());
        }
    }
}
