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

/// The automaton and its engines: [NfaCompiler] compiles an [Nfa], with its [Closures]; [PikeVm]
/// simulates it in linear time, the guarantee; [Backtracker] runs it bounded, a differential
/// witness; [FancyBacktracker] runs it unbounded with a step budget, the tree's structural
/// fallback; and [Reverse] and [ReverseScanner] find where an end-anchored match starts.
///
/// It uses `syntax`, `chars` and the machinery's shared [stroom.shapeshifter.regex.internal.Search]
/// and [stroom.shapeshifter.regex.internal.StepBudget]; the public package uses it.

package stroom.shapeshifter.regex.internal.nfa;

