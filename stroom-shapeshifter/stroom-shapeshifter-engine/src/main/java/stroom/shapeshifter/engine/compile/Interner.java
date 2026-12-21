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

package stroom.shapeshifter.engine.compile;

import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.engine.graph.Names;
import stroom.shapeshifter.engine.graph.VarName;

import java.util.HashMap;
import java.util.Map;

/// Assigning a slot to every name a configuration uses (design 30 phases 5 and 7).
///
/// Names are interned as the graph is built rather than by a walk of their own: whatever
/// compiles a node that names something asks for the [VarName], and the
/// first ask assigns the slot. That is the same shape the match compiler interns patterns with,
/// and it means there is no second walk to keep in step with the first (E27).
///
/// **One namespace** (design 35 §4): a key is a declared map and a sequence a declared list,
/// so a name is a slot and nothing else, whatever it holds.
///
/// **It is a builder and nothing else.** What a run holds is [Names], which this
/// hands over once and is then discarded — so a name cannot be interned after compilation because
/// there is nothing left to intern into. Not being able to is better than being told not to.
///
/// What the template compiling reads of its match, and which instruction is reading it, is
/// [TemplateScope]'s, which the same compilers are handed through [#scope()].
final class Interner {

    private final Map<String, VarName> byName = new HashMap<>();

    /// What each declared name holds, recorded before any body compiles (design 35 §5).
    private final Map<String, Declaration.Type> types = new HashMap<>();

    private final TemplateScope scope = new TemplateScope();

    /// The scope of the template compiling, whose references each compiler notes as it builds them.
    ///
    /// @return the scope, one for the compile
    TemplateScope scope() {
        return scope;
    }

    /// Record a declaration: its name gets a slot, and its type travels with the table.
    VarName declare(final Declaration declaration) {
        types.put(declaration.name(), declaration.type());
        return intern(declaration.name());
    }

    /// What a name was declared to hold, or a scalar for one declared in place.
    Declaration.Type typeOf(final String name) {
        final Declaration.Type declared = types.get(name);
        return declared == null ? Declaration.Type.SCALAR : declared;
    }

    /// The slot a name holds, the first ask assigning it.
    ///
    /// @param name the name, or null
    /// @return its slot, or null for a null name
    VarName intern(final String name) {
        if (name == null) {
            return null;
        }
        return byName.computeIfAbsent(name, key -> new VarName(key, byName.size()));
    }

    /// The table, finished. The interner is done with once this is taken.
    Names names() {
        return new Names(byName, types);
    }
}
