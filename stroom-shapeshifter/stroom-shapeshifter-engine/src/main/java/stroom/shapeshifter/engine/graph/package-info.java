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

/// The executable graph: what a configuration compiles *to*.
///
/// A [CompiledProject] **is** the executable graph (D35), and this is the vocabulary it is built
/// from: the instructions, the references, the conditions, the matches, the interned names, and
/// the plan a run starts from.
///
/// It uses the model, because D35 keeps the authored model beside the compiled one: a compiled
/// node carries the authored one for names, identifiers and messages, and reads it nowhere. And it
/// uses the values, the functions, the formats' seam, the encodings, `report`'s messages and the
/// regex library, for what a compiled node *holds*: a pattern, a reader, a replacer, a typed
/// value.
///
/// **It uses neither `compile`, which builds it, nor `exec`, which runs it.**
///
/// - **Not the compiler.** A graph is a value, and nothing here builds one: there are no
///   factories, no `of`, no `compile`. Every node is constructed by the pass that decided its
///   contents, so a reader learns what an instruction *is* here and how it came to be in
///   `compile`. The methods that change a node after construction, an apply's or a call's
///   `link` and an apply's `linkRecords`, take what they are given rather than working it out.
/// - **Not the interpreter.** Design 27 ruling 8 removed a cycle between the compiled vocabulary
///   and the run, and this keeps it removed by construction.

package stroom.shapeshifter.engine.graph;
