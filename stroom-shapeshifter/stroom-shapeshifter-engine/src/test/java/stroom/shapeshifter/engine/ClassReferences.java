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

package stroom.shapeshifter.engine;

import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/// What of Stroom a class uses, read from its class file with the JDK's own `java.lang.classfile`,
/// for the tests that hold a boundary: [stroom.shapeshifter.engine.format.TestFormatSeam] and
/// [TestEngineLayers].
///
/// Every class a class uses, called, made, named in a signature or a type argument, is in its
/// constant pool, and a comment or a string never is. What a class file does not keep is a
/// compile-time constant's value, a `static final` primitive or string, which the compiler copies
/// in: a class that read another's may hold the value and no reference (javac keeps the owner
/// where the constant is named through it, as `Instrument`'s alias of `FunctionContext`'s is).
public final class ClassReferences {

    /// A class named in a descriptor or a signature.
    private static final Pattern NAMED = Pattern.compile("L(stroom/[\\w/$]+)[;<]");

    private ClassReferences() {
    }

    /// The classes of Stroom a class names, by internal name, its own among them.
    ///
    /// @param model the class
    /// @return the internal names, `stroom/...`, in order
    public static Set<String> of(final ClassModel model) {
        // The text of a string literal is a Utf8 entry like any descriptor's, and is no reference
        final Set<Utf8Entry> literals = Collections.newSetFromMap(new IdentityHashMap<>());
        for (final PoolEntry entry : model.constantPool()) {
            if (entry instanceof final StringEntry literal) {
                literals.add(literal.utf8());
            }
        }
        final Set<String> named = new TreeSet<>();
        for (final PoolEntry entry : model.constantPool()) {
            if (entry instanceof final ClassEntry type) {
                final String name = type.asInternalName();
                if (name.startsWith("[")) {
                    addNamed(name, named);
                } else if (name.startsWith("stroom/")) {
                    named.add(name);
                }
            } else if (entry instanceof final Utf8Entry text && !literals.contains(text)) {
                addNamed(text.stringValue(), named);
            }
        }
        return named;
    }

    // Add what a descriptor or a signature names of Stroom
    private static void addNamed(final String descriptor, final Set<String> named) {
        final Matcher found = NAMED.matcher(descriptor);
        while (found.find()) {
            named.add(found.group(1));
        }
    }
}
