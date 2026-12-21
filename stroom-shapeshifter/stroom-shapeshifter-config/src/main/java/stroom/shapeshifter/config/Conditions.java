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

package stroom.shapeshifter.config;

import java.util.List;

/// A template's conditions, written beside its match (design 51 §6.3, design 55 Q6): a match whose
/// `conditions` fail is no match, and the next template is tried. It is an `if` test that runs before
/// the template takes the item, and can neither write nor change anything (M9): `let` binds the
/// names its `test` needs with pure functions, which the compiler checks, and they are the
/// `conditions`' own, unset again once they are decided, and the body cannot read them. It reads the
/// item, the match's groups or a record's fields, and the variables in scope, but not the template's
/// own captures, declarations or parameters, which are bound only once the conditions have taken
/// the match.
///
/// @param let  the function instructions the test needs, each binding a name; empty for none
/// @param test the condition, as an `if` takes
public record Conditions(List<Instruction> let, Condition test) {

    /// @throws ConfigException where there is no test
    public Conditions {
        let = let == null ? List.of() : List.copyOf(let);
        if (test == null) {
            throw new ConfigException("Conditions need a test");
        }
    }
}
