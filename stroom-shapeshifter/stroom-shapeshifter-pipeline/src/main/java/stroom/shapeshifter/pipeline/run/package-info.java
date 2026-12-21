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

/// A Shapeshifter run under Stroom: one run over a copy of the input ([PipelineRun]), as the
/// parser element makes it ([ShapeshifterReader]) or the filter does from the XML it is handed
/// ([FilterRun]); the compiled projects a document makes, one per encoding
/// ([CompiledProjects]), and their pool; the services a run is given ([ShapeshifterServices])
/// and the configuration that bounds its copy ([ShapeshifterConfig]).

package stroom.shapeshifter.pipeline.run;
