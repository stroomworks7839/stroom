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

/// The machinery, none of it API, in five packages by role, and what every engine shares.
///
/// [stroom.shapeshifter.regex.internal.syntax] reads a pattern or a composition into the HIR and
/// analyses it; it compiles to one of three engines, each its own package and none using
/// another: [stroom.shapeshifter.regex.internal.plan], a straight-line scan for one-pass
/// patterns; [stroom.shapeshifter.regex.internal.nfa], the automaton the linear-time
/// simulation and both backtrackers run, with the reverse start-finder; and
/// [stroom.shapeshifter.regex.internal.tree], the node tree, first for fancy and ambiguous
/// patterns (D31, D32). Beneath them all, [stroom.shapeshifter.regex.internal.chars] holds
/// characters, encodings and the one evaluation of the zero-width assertions. The engines use
/// `syntax` and `chars`, `syntax` uses `chars`, and `chars` uses none of them.
///
/// This package itself holds what the engines say alike, so that none reaches into another for
/// it: [Search]'s answer for no match and leading-anchor strengths, and the [StepBudget] the
/// unbounded backtrackers share. It uses none of the five.
///
/// Every engine must give identical answers, which `TestDifferential` and the corpus suites
/// hold them to, under UTF-8, RAW and a table encoding.
///
/// The module's three top-level packages use one another (design 55 K5): the machinery uses the
/// public package's flags, encodings, exceptions and `Ambiguity`, and lowers the composition
/// layer's matcher tree; the public package's `BytePattern` and `ByteMatcher` compile and run
/// through the machinery, and `BytePattern` compiles a composition's matcher tree; and the
/// composition layer compiles to a `BytePattern` with the public flags and encodings, and
/// explodes a tree through `syntax`'s `Explode`.

package stroom.shapeshifter.regex.internal;
