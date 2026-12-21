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
/// [Compiler] is the pipeline and the passes are their own classes, each with one job:
/// `TemplateCompiler` compiles one template at a time; `MatchCompiler` interns the patterns and
/// compiles each template's match; `BodyCompiler` emits its body against them, registering what
/// names a template with the `Linker`, which finishes it once every template exists and has
/// `RecordLevels` plan each level of records; `Interner` is the name table, and `TemplateScope`
/// what the template compiling reads of its match; `TemplateUses` collects what each body calls
/// and applies to, which `DispatchChecks` resolves and lints; `ReferenceCheck` walks every body
/// once for what reads what; and `StructureCheck` judges what an element's body may contain. The
/// model's `Holder` says which instructions hold bodies (D47), and its `walk` is how a question
/// that needs nothing around an instruction visits them. The result is
/// [stroom.shapeshifter.engine.graph.CompiledProject] (D35).
///
/// It uses the model, the graph, `pattern`, the formats' seam, the function contract, the values,
/// the encodings, `report`'s messages and the regex library; only the root uses it.

package stroom.shapeshifter.engine.compile;
