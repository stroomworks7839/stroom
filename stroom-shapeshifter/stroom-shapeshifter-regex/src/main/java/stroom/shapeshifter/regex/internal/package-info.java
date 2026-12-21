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

/// The machinery, none of it API: [Parser] and [Lowering] produce [Hir], which compiles to one of
/// the executable forms, a [Plan] for one-pass patterns, an [Nfa] for the rest, a [NodeTree] for
/// the fancy tier and the ambiguous patterns it runs first for (D31, D32).
///
/// Four machines execute them: [PlanRunner] (a straight-line scan), [PikeVm] (the linear-time
/// simulation and the guarantee), [Backtracker] (bounded, retired from the default path, kept as
/// a differential witness) and [FancyBacktracker] (unbounded with a step budget, the tree's
/// structural fallback). Every engine must give identical answers, which `TestDifferential` and
/// the corpus suites hold them to, and shared semantics live in one place each: assertions in
/// [Words], UTF-8 stepping in [Utf8], length and anchor facts in [Analysis].
///
/// The module's three packages use one another (design 55 K5): this one uses the public
/// package's flags, encodings and exceptions and lowers the composition layer's matcher tree;
/// the public package's `BytePattern` and `ByteMatcher` compile and run through this one, and
/// `BytePattern` compiles a composition's matcher tree; and the composition layer compiles to a
/// `BytePattern` with the public flags and encodings, and explodes a tree through [Explode].

package stroom.shapeshifter.regex.internal;
