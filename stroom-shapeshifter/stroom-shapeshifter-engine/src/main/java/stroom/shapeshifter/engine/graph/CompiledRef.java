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

package stroom.shapeshifter.engine.graph;

import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.EngineFunction;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.engine.value.TypedValue;

/// A reference expression with its resolution strategy already decided.
///
/// The authored [RefExpression] is a list of parts to be interpreted; this is what the
/// interpretation concluded, once, at compile time. Literal text is **a value made once**,
/// UTF-8-tagged (design 25) — a UTF-8 sink writes its array without re-encoding the string —
/// and the common one-part shapes are named so the body interpreter dispatches on what an
/// expression *is* rather than walking what it says. Kept as compiled nodes rather than
/// annotations on the model, because the model stays the model (D35).
public sealed interface CompiledRef {

    /// An expression with no parts. Resolves to nothing, writes nothing.
    record Empty() implements CompiledRef {

    }

    /// Pure literal text: a UTF-8-tagged value (design 25).
    record Bytes(TypedValue value) implements CompiledRef {

    }

    /// One group of the current match.
    record LocalGroup(int group) implements CompiledRef {

    }

    /// A named variable's value, with the reference's index rule.
    ///
    /// No group travels. A reference names one group, and which group it named is settled when
    /// the configuration is compiled — a migrated `$h$2` binds a capture of its own (E48) —
    /// so by the time the graph exists there is one slot per name and nothing to select within
    /// it. A non-zero group is refused in `RefCompiler` rather than carried here and
    /// silently resolved to nothing.
    record RemoteVar(VarName varId, CompiledIndex matchIndex) implements CompiledRef {

    }

    /// One value out of the execution context: a frame read rather than a name (design 30
    /// phase 4).
    ///
    /// Named for where the value comes from, as [LocalGroup] and [RemoteVar] are
    /// — the run's context, rather than the current match or a variable. That it is the engine
    /// which writes it is true and is not the distinction the other kinds are drawn on.
    ///
    /// Which frame is a compile-time fact, and was already being treated as one — the
    /// compiler's `ReferenceCheck` warns about reading `position()` outside a
    /// `for-each` precisely because it knows. This carries the same knowledge into the run
    /// instead of resolving the name against the scope stack on every read. The index rule
    /// travels because an author may still write one; a scalar answers to index one and to
    /// nothing else, which is what the single-valued store of design 30 did. No group travels, for the same
    /// reason it does not on [RemoteVar].
    record Context(EngineFunction var, CompiledIndex matchIndex) implements CompiledRef {

    }

    /// A function over a collection (design 35 §5), or a stream (design 50 S11): the kind decided
    /// at authoring, the collection and its argument resolved at run time — a nested collection is
    /// a run-time fact, typed one level deep.
    ///
    /// @param length `slice`'s length, or null for the rest of the stream
    /// @param limit  `bytes`' limit, or -1 for an accessor that has none
    /// @param bytes  whether it is `size`, `slice` or `bytes` of what the compiler knows is bytes,
    ///               which held are answered as a stream is (design 51 M5); a scalar's text is
    ///               not, and is answered as before
    /// @param value  `find`'s value, which the member its key names has in the entry it finds, or
    ///               null for an accessor that has none (design 52 G2)
    record Accessor(RefExpression.RefPart.Accessor.Kind kind,
                    CompiledRef of,
                    CompiledRef key,
                    CompiledRef orElse,
                    Cast as,
                    CompiledRef length,
                    int limit,
                    boolean bytes,
                    CompiledRef value) implements CompiledRef {

    }

    /// Several parts, concatenated. Each element is one of the three shapes above.
    record Composite(CompiledRef[] parts) implements CompiledRef {

    }
}
