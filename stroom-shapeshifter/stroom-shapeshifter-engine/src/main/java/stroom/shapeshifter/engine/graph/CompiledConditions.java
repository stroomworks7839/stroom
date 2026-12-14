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

package stroom.shapeshifter.engine.graph;

/// A template's `conditions`, compiled (design 51 §6.3): the instructions its `let` runs, the names
/// they bind, which are the `conditions`' own and unset again once they are decided, and its test.
///
/// @param let   the `let`'s instructions, each binding a name
/// @param names the names they bind, declared for the `conditions` alone
/// @param test  the test
/// @param early whether it reads no group and no field of the item, only variables and
///              parameters, so that it is decided before the match is tried and a match it would
///              refuse is never tried (§6.3)
public record CompiledConditions(CompiledOp[] let, VarName[] names, CompiledCondition test, boolean early) {

}
