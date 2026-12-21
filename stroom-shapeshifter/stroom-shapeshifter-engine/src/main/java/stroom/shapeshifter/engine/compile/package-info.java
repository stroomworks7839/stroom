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

/// Compilation: turning an authored `Project` into the executable graph.
///
/// The passes live here; what they build lives in `graph`, which uses nothing here. Patterns are
/// compiled, delimiters pre-encoded, and everything the match loop needs is put on the template
/// that needs it, so the hot path has no lookups to do. Compilation is also where a
/// configuration's errors are found, before any input has been read.
///
/// [Compiler] is the pipeline and the passes are their own classes: `MatchCompiler` interns the
/// patterns and compiles each template's match; `BodyCompiler` compiles its body against them;
/// `TemplateUses` collects what each body calls and applies to, for name resolution and the
/// dispatch lint; `ReferenceCheck` walks every body once for what reads what; `StructureCheck`
/// judges what an element's body may contain; and the model's `Holder` says which instructions
/// hold bodies (D47). The result is [stroom.shapeshifter.engine.graph.CompiledProject] (D35).
///
/// It uses the model, the graph, `pattern`, the formats' seam, the function contract, the values,
/// the encodings, `report`'s messages and the regex library; only the root uses it.

package stroom.shapeshifter.engine.compile;
