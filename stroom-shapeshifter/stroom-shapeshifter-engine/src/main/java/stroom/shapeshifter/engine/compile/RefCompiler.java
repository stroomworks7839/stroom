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

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.EngineVars;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.RefExpression.MatchIndex;
import stroom.shapeshifter.config.RefExpression.RefPart;
import stroom.shapeshifter.engine.graph.CompiledIndex;
import stroom.shapeshifter.engine.graph.CompiledRef;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.ArrayList;
import java.util.List;

/// Deciding what an authored reference expression means, once.
///
/// The authored [RefExpression] is a list of parts to be interpreted; a
/// [CompiledRef] is what the interpretation concluded. Literal text becomes **a value made
/// once**, UTF-8-tagged (design 25), and the common one-part shapes are named so the body
/// interpreter dispatches on what an expression *is* rather than walking what it says.
///
/// A name becomes a slot here, and which *place* holds it — the variable registry or one
/// of the run's execution frames — is settled here too (design 30 phases 4 and 5), so nothing
/// resolves a name while a record runs.
final class RefCompiler {

    private RefCompiler() {
    }

    /// Decide an expression's strategy, interning every name it reads.
    static CompiledRef compile(final RefExpression expression, final Interner names) {
        if (expression == null || expression.parts().isEmpty()) {
            return new CompiledRef.Empty();
        }
        if (expression.parts().size() == 1) {
            return part(expression.parts().getFirst(), names);
        }
        final CompiledRef[] parts = new CompiledRef[expression.parts().size()];
        for (int i = 0; i < parts.length; i++) {
            parts[i] = part(expression.parts().get(i), names);
        }
        return new CompiledRef.Composite(parts);
    }

    private static CompiledRef part(final RefPart part, final Interner names) {
        return switch (part) {
            case final RefPart.Text text -> new CompiledRef.Bytes(TypedValue.of(text.value()));
            case final RefPart.Capture capture -> {
                if (capture.varId() == null) {
                    yield new CompiledRef.LocalGroup(capture.label() != null
                            ? names.group(capture.label())
                            : names.localGroup(capture.group()));
                }
                // A name holds one value, so there is no group to select within it. The group a
                // reference names is spent when the configuration is compiled — the DS3 migration
                // binds a capture per referenced group (E48) — and a non-zero one arriving here
                // is a native configuration asking for something no writer can produce. Refusing
                // it is the difference between a message and an empty value for ever.
                if (capture.group() != 0) {
                    throw new ConfigException(
                            "Reference to '" + capture.varId() + "' asks for group "
                            + capture.group() + ", but a variable holds one value and has no "
                            + "groups to select from. Bind the group you want as its own capture.");
                }
                yield new CompiledRef.RemoteVar(names.intern(capture.varId()), index(capture.matchIndex(), names));
            }
            case final RefPart.Accessor accessor -> {
                // A get of a constant key of a field, or of a member a get reaches, reads its path
                // alone, which is all a reader need build of it (design 51 M15); a find along it
                // reads the member it compares too (design 52 G2)
                final FieldPath path = path(accessor);
                if (path != null) {
                    names.readPath(path.group(names), path.keys());
                    for (final List<String> member : path.compared()) {
                        names.readPath(path.group(names), member);
                    }
                    yield onPath(accessor, names);
                }
                yield accessor(accessor, compile(accessor.of(), names), names);
            }
            // A function is a compile-time pointer to the frame that answers it (design 35 §6).
            case final RefPart.Counter counter -> {
                if (counter.counter() == EngineVars.IMAGE) {
                    names.readImage();
                }
                yield new CompiledRef.Context(counter.counter(), index(counter.matchIndex(), names));
            }
        };
    }

    /// A dispatch's select into a mode of records (design 51 §6.7): a field, or a member that the
    /// `get`s of constant keys reach, is dispatched on its path, and what the mode's templates read
    /// of it is added to what is read of it once they have compiled; anything else is compiled as
    /// any reference is, and read whole.
    ///
    /// @param expression the select
    /// @param names      the interner
    /// @param mode       the mode of records it is dispatched into
    /// @return the select, compiled
    static CompiledRef dispatched(final RefExpression expression, final Interner names, final String mode) {
        final FieldPath path = expression == null || expression.parts().size() != 1
                ? null
                : path(expression.parts().getFirst());
        if (path == null) {
            return compile(expression, names);
        }
        names.dispatchedPath(path.group(names), path.keys(), mode);
        for (final List<String> member : path.compared()) {
            names.readPath(path.group(names), member);
        }
        return onPath(expression.parts().getFirst(), names);
    }

    // The field and the constant keys a part reads: a group of the match by label or by a number
    // from 1, or a get of a constant key of one; null where it is anything else. A find of a
    // constant member is a step that names no member, its entries being the node it finds among,
    // and the member it compares is read of them (design 52 G2)
    private static FieldPath path(final RefPart part) {
        final List<String> keys = new ArrayList<>();
        // Each find's member, and how many keys were outside it
        final List<String> members = new ArrayList<>();
        final List<Integer> outside = new ArrayList<>();
        RefPart at = part;
        while (at instanceof final RefPart.Accessor accessor) {
            final boolean step = accessor.kind() == RefPart.Accessor.Kind.GET
                                 || accessor.kind() == RefPart.Accessor.Kind.FIND;
            if (!step
                || accessor.key().parts().size() != 1
                || !(accessor.key().parts().getFirst() instanceof final RefPart.Text key)
                || accessor.of().parts().size() != 1) {
                return null;
            }
            if (accessor.kind() == RefPart.Accessor.Kind.FIND) {
                members.add(key.value());
                outside.add(keys.size());
            } else {
                keys.addFirst(key.value());
            }
            at = accessor.of().parts().getFirst();
        }
        if (at instanceof final RefPart.Capture capture
            && capture.varId() == null
            && capture.matchIndex() == null
            && (capture.label() != null || capture.group() > 0)) {
            final List<List<String>> compared = new ArrayList<>();
            for (int i = 0; i < members.size(); i++) {
                final List<String> member = new ArrayList<>(keys.subList(0, keys.size() - outside.get(i)));
                member.add(members.get(i));
                compared.add(member);
            }
            return new FieldPath(capture.label(), capture.group(), keys, compared);
        }
        return null;
    }

    // A part on a path that is noted already, compiled as any is, but its field not read whole
    private static CompiledRef onPath(final RefPart part, final Interner names) {
        if (part instanceof final RefPart.Accessor accessor) {
            return accessor(accessor, onPath(accessor.of().parts().getFirst(), names), names);
        }
        final RefPart.Capture capture = (RefPart.Capture) part;
        return new CompiledRef.LocalGroup(capture.label() != null
                ? names.groupOnPath(capture.label())
                : capture.group());
    }

    // An accessor, what it reads compiled already
    private static CompiledRef accessor(final RefPart.Accessor accessor, final CompiledRef of, final Interner names) {
        if (accessor.kind() == RefPart.Accessor.Kind.CHILDREN) {
            // The children of what the template reads come in the order they came, where its reader
            // keeps it (design 52 G3)
            names.ordered();
        }
        return new CompiledRef.Accessor(accessor.kind(),
                of,
                accessor.key() == null ? null : compile(accessor.key(), names),
                accessor.orElse() == null ? null : compile(accessor.orElse(), names),
                accessor.as(),
                accessor.length() == null ? null : compile(accessor.length(), names),
                accessor.limit() == null ? -1 : accessor.limit(),
                readsBytes(accessor.kind()) && names.isBytes(accessor.of()),
                accessor.value() == null ? null : compile(accessor.value(), names));
    }

    /// Whether an accessor asks what bytes answer: size, slice and bytes (design 50 S11).
    private static boolean readsBytes(final RefPart.Accessor.Kind kind) {
        return kind == RefPart.Accessor.Kind.SIZE || kind == RefPart.Accessor.Kind.SLICE
               || kind == RefPart.Accessor.Kind.BYTES;
    }

    /// Compile an authored index rule, or null when the reference carries none.
    ///
    /// Its fourth form reads the index at run time, out of a variable or out of one of the
    /// engine's functions — `$heading[matchCount()]` is the common shape — so which of the
    /// two places holds it is decided here as well.
    static CompiledIndex index(final MatchIndex matchIndex, final Interner names) {
        if (matchIndex == null) {
            return null;
        }
        return new CompiledIndex(matchIndex.index(), matchIndex.isOffset(), matchIndex.isLast(),
                names.intern(matchIndex.varRef()), matchIndex.counter());
    }

    /// A path read in the match: a field, by its label or its number, and the keys of the `get`s
    /// that reach a member of it, outermost last; and the paths of the members `find`s along it
    /// compare, each read too.
    private record FieldPath(String label, int number, List<String> keys, List<List<String>> compared) {

        // The field's group
        int group(final Interner names) {
            return label != null ? names.groupOnPath(label) : number;
        }
    }
}
