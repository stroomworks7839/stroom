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

package stroom.shapeshifter.regex.internal;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/// The machinery's packages are layered, and every reference between them points down (design 55
/// §5.2, S9): `chars` and this package at the bottom, `syntax` above them, and the three engines,
/// `plan`, `nfa` and `tree`, at the top, none using another. Read from the module's class files,
/// so a reference the source spells out in full counts as an import does, and a comment never
/// does.
///
/// The engine module's `ClassReferences` reads the same way, but the engine builds on this module
/// and not the reverse, so its test classes are out of reach; this reads only the machinery's
/// own names, which is all the layering needs.
///
/// A new package must be given its tier here before the walk passes, which is the point: where a
/// package goes is a decision, made once, where the order is written down.
class TestInternalLayers {

    private static final String INTERNAL = "stroom/shapeshifter/regex/internal/";
    // The machinery's own package: what every engine says alike
    private static final String ROOT = "";
    // The public package's entry points, which hold the engines: a package of the machinery that
    // reached one would reach every engine through it
    private static final Set<String> FACADE = Set.of("stroom/shapeshifter/regex/BytePattern",
            "stroom/shapeshifter/regex/ByteMatcher");
    // A name of the module, wherever a class file spells one
    private static final Pattern NAMED = Pattern.compile("stroom/shapeshifter/regex/[\\w/$]+");

    /// Each package's tier, from the bottom. A package may use those of a lower tier alone.
    private static final Map<String, Integer> TIERS = Map.of(
            // Characters, encodings and assertions; the engines' shared answers and step budget
            "chars", 0,
            ROOT, 0,
            // The HIR, read and analysed
            "syntax", 1,
            // The three engines
            "plan", 2,
            "nfa", 2,
            "tree", 2);

    /// No class of the machinery uses a package of it beside or above its own.
    @Test
    void everyReferenceBetweenTheMachinerysPackagesPointsDown() {
        final Map<String, Set<String>> upward = new TreeMap<>();
        for (final ClassModel model : internalClasses()) {
            final String type = model.thisClass().asInternalName();
            final Set<String> found = upward(type, named(model));
            if (!found.isEmpty()) {
                upward.put(type, found);
            }
        }

        assertThat(upward).as("references to a package beside or above, by class").isEmpty();
    }

    /// No class of the machinery names the public package's entry points, which would reach every
    /// engine past the tiers (a nested type of theirs counts as theirs).
    @Test
    void noClassOfTheMachineryReachesTheFacade() {
        final Map<String, Set<String>> reaching = new TreeMap<>();
        for (final ClassModel model : internalClasses()) {
            final Set<String> found = facade(named(model));
            if (!found.isEmpty()) {
                reaching.put(model.thisClass().asInternalName(), found);
            }
        }

        assertThat(reaching).as("references to BytePattern or ByteMatcher, by class").isEmpty();
        assertThat(facade(Set.of("stroom/shapeshifter/regex/ByteMatcher$Run", "stroom/shapeshifter/regex/Encoding")))
                .containsExactly("stroom/shapeshifter/regex/ByteMatcher$Run");
    }

    /// Every package the walk finds has a tier, and the walk finds the machinery.
    @Test
    void everyPackageOfTheMachineryHasATier() {
        final Set<String> packages = new TreeSet<>();
        for (final ClassModel model : internalClasses()) {
            packages.add(packageOf(model.thisClass().asInternalName()));
        }

        assertThat(TIERS.keySet()).containsExactlyInAnyOrderElementsOf(packages);
    }

    /// The rule itself, on names given: down passes; across, up and untiered are caught.
    @Test
    void aReferenceDownPassesAndOneUpOrAcrossIsCaught() {
        final String hir = INTERNAL + "syntax/Hir";

        assertThat(upward(INTERNAL + "tree/NodeTree", Set.of(hir, INTERNAL + "chars/Utf8", INTERNAL + "Search",
                INTERNAL + "tree/Nodes$Loop"))).isEmpty();
        assertThat(upward(INTERNAL + "tree/NodeTree", Set.of(INTERNAL + "nfa/PikeVm")))
                .containsExactly(INTERNAL + "nfa/PikeVm");
        assertThat(upward(INTERNAL + "chars/Words", Set.of(hir, INTERNAL + "Search")))
                .containsExactly(INTERNAL + "Search", hir);
        assertThat(upward(INTERNAL + "syntax/Hir", Set.of(INTERNAL + "unplaced/Thing")))
                .containsExactly(INTERNAL + "unplaced/Thing");
    }

    /// A string literal that spells a class of the machinery is text, not a reference; a field of
    /// that class's type is one.
    @Test
    void aNameInAStringIsNoReferenceAndAFieldTypeIs() {
        final String pikeVm = INTERNAL + "nfa/PikeVm";
        final byte[] fixture = ClassFile.of().build(ClassDesc.of("stroom.shapeshifter.regex.internal.tree.Fixture"),
                type -> type
                        .withField("named", ClassDesc.of("stroom.shapeshifter.regex.internal.plan.Plan"),
                                ClassFile.ACC_PRIVATE)
                        .withMethodBody("spelt", MethodTypeDesc.of(ConstantDescs.CD_String), ClassFile.ACC_STATIC,
                                code -> code.ldc(pikeVm).areturn()));
        final ClassModel model = ClassFile.of().parse(fixture);

        assertThat(named(model)).containsExactly(INTERNAL + "plan/Plan", INTERNAL + "tree/Fixture");
        assertThat(upward(INTERNAL + "tree/Fixture", named(model))).containsExactly(INTERNAL + "plan/Plan");
    }

    // What of the machinery a class uses in its own tier or above, its own package aside
    private static Set<String> upward(final String type, final Set<String> named) {
        final String own = packageOf(type);
        final int tier = TIERS.getOrDefault(own, -1);
        final Set<String> upward = new TreeSet<>();
        for (final String name : named) {
            if (name.startsWith(INTERNAL) && !packageOf(name).equals(own)) {
                final Integer theirs = TIERS.get(packageOf(name));
                if (theirs == null || theirs >= tier) {
                    upward.add(name);
                }
            }
        }
        return upward;
    }

    // The module's classes a class names, in its constant pool and not in a string literal
    private static Set<String> named(final ClassModel model) {
        final Set<Utf8Entry> literals = Collections.newSetFromMap(new IdentityHashMap<>());
        for (final PoolEntry entry : model.constantPool()) {
            if (entry instanceof final StringEntry literal) {
                literals.add(literal.utf8());
            }
        }
        final Set<String> named = new TreeSet<>();
        for (final PoolEntry entry : model.constantPool()) {
            if (entry instanceof final Utf8Entry text && !literals.contains(text)) {
                final Matcher found = NAMED.matcher(text.stringValue());
                while (found.find()) {
                    named.add(found.group());
                }
            }
        }
        return named;
    }

    // The names of the facade's classes, or of a type nested in one
    private static Set<String> facade(final Set<String> named) {
        final Set<String> found = new TreeSet<>();
        for (final String name : named) {
            final int nested = name.indexOf('$');
            if (FACADE.contains(nested < 0 ? name : name.substring(0, nested))) {
                found.add(name);
            }
        }
        return found;
    }

    // A machinery class's package below the machinery's own, ROOT for the machinery's own
    private static String packageOf(final String type) {
        final String within = type.substring(INTERNAL.length());
        final int slash = within.lastIndexOf('/');
        return slash < 0 ? ROOT : within.substring(0, slash).replace('/', '.');
    }

    // The machinery's compiled main classes, where the build put them
    private static List<ClassModel> internalClasses() {
        try (final Stream<Path> files = Files.walk(classes().resolve(INTERNAL))) {
            return files.filter(file -> file.toString().endsWith(".class"))
                    .sorted()
                    .map(TestInternalLayers::parse)
                    .toList();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path classes() {
        final Path classes;
        try {
            classes = Path.of(Search.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (final URISyntaxException e) {
            throw new IllegalStateException(e);
        }
        assertThat(classes).as("the module's classes, as a directory").isDirectory();
        return classes;
    }

    private static ClassModel parse(final Path file) {
        try {
            return ClassFile.of().parse(Files.readAllBytes(file));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
