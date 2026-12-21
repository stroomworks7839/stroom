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

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/// The engine's packages are layered, and every reference between them points down (design 55
/// §5.1, S4): a package uses only those in a tier below its own, and none beside it. It holds
/// the order, not §5.1's list of edges: a new edge downward passes. Read from
/// the engine's class files ([ClassReferences]), so a reference the source spells out in full
/// counts as an import does, and a comment never does.
///
/// A new package must be given its tier here before the walk passes, and a deleted one's tier
/// removed, which is the point: where a package goes is a decision, made once, where the order
/// is written down.
class TestEngineLayers {

    private static final String ENGINE = "stroom/shapeshifter/engine/";
    // The seam the formats implement, which the engine's module holds outside the engine's
    // packages, beside the format modules' own, and which is a tier of the engine's like any
    private static final String SEAM = "stroom/shapeshifter/format/api/";
    private static final String SEAM_PACKAGE = "format.api";
    // The root package, the engine's front: Shapeshifter and ProjectReader
    private static final String ROOT = "";

    /// Each package's tier, from the bottom. A package may use those of a lower tier alone.
    private static final Map<String, Integer> TIERS = Map.ofEntries(
            // Encodings and text, and the DS3 reader, which reads the configuration alone
            Map.entry("text", 0),
            Map.entry("ds3", 0),
            // Where output goes: the sink contract and its sinks
            Map.entry("output", 1),
            // What a run holds: values, their transforms and codecs, the streams read
            Map.entry("value", 2),
            // The functions' contract; the formats' seam; a pattern tree's compile and print
            Map.entry("function", 3),
            Map.entry(SEAM_PACKAGE, 3),
            Map.entry("pattern", 3),
            // What a run says and is watched by, above the functions for their unlocatable offset;
            // what a match holds and how a group is cast
            Map.entry("report", 4),
            Map.entry("match", 4),
            // The compiled project, the vocabulary compile writes and a run reads
            Map.entry("graph", 5),
            // The compiler, and the run
            Map.entry("compile", 6),
            Map.entry("exec", 6),
            // The front, which uses everything and which nothing uses
            Map.entry(ROOT, 7));

    @Test
    void everyReferenceBetweenTheEnginesPackagesPointsDown() {
        final Map<String, Set<String>> upward = new TreeMap<>();
        for (final ClassModel model : engineClasses()) {
            final String type = model.thisClass().asInternalName();
            final Set<String> found = upward(type, ClassReferences.of(model));
            if (!found.isEmpty()) {
                upward.put(type, found);
            }
        }

        assertThat(upward).as("references to a package beside or above, by class").isEmpty();
    }

    @Test
    void everyPackageOfTheEngineHasATier() {
        final Set<String> packages = new TreeSet<>();
        for (final ClassModel model : engineClasses()) {
            packages.add(packageOf(model.thisClass().asInternalName()));
        }

        assertThat(packages).as("the engine's packages").hasSizeGreaterThan(10);
        assertThat(TIERS.keySet()).containsExactlyInAnyOrderElementsOf(packages);
    }

    @Test
    void aReferenceDownPassesAndOneUpOrAcrossIsCaught() {
        final String value = ENGINE + "value/TypedValue";

        assertThat(upward(ENGINE + "exec/Level", Set.of(value, ENGINE + "exec/Body",
                "stroom/shapeshifter/config/Template", "stroom/shapeshifter/regex/BytePattern"))).isEmpty();
        assertThat(upward(value, Set.of(ENGINE + "exec/Run", ENGINE + "Shapeshifter",
                ENGINE + "text/Encoding"))).containsExactly(ENGINE + "Shapeshifter", ENGINE + "exec/Run");
        assertThat(upward(ENGINE + "compile/Compiler", Set.of(ENGINE + "exec/Run$Nested")))
                .containsExactly(ENGINE + "exec/Run$Nested");
    }

    /// The seam lies outside the engine's packages and is held as one of them: it may not use the
    /// run, and the run may use it.
    @Test
    void theSeamIsATierThoughItLiesOutsideTheEnginesPackages() {
        assertThat(upward(SEAM + "Records", Set.of(ENGINE + "exec/Run", ENGINE + "value/TypedValue")))
                .containsExactly(ENGINE + "exec/Run");
        assertThat(upward(ENGINE + "exec/Run", Set.of(SEAM + "Records"))).isEmpty();
        assertThat(upward(ENGINE + "value/TypedValue", Set.of(SEAM + "Records"))).containsExactly(SEAM + "Records");
    }

    /// A class of the module outside the engine's packages and the seam, or below the seam, has no
    /// tier, and so is caught by [#everyPackageOfTheEngineHasATier].
    @Test
    void aClassBesideOrBelowTheSeamHasNoTier() {
        assertThat(TIERS).doesNotContainKeys(
                packageOf("stroom/shapeshifter/format/Other"),
                packageOf(SEAM + "inner/Other"));
        assertThat(packageOf(SEAM + "Records")).isEqualTo(SEAM_PACKAGE);
    }

    @Test
    void aPackageWithoutATierIsCaughtNotPassed() {
        assertThat(upward(ENGINE + "value/TypedValue", Set.of(ENGINE + "unplaced/Thing")))
                .containsExactly(ENGINE + "unplaced/Thing");
    }

    // What of the engine a class uses in its own tier or above, its own package aside
    private static Set<String> upward(final String type, final Set<String> named) {
        final String own = packageOf(type);
        final int tier = TIERS.getOrDefault(own, -1);
        final Set<String> upward = new TreeSet<>();
        for (final String name : named) {
            if ((name.startsWith(ENGINE) || name.startsWith(SEAM)) && !packageOf(name).equals(own)) {
                final Integer theirs = TIERS.get(packageOf(name));
                if (theirs == null || theirs >= tier) {
                    upward.add(name);
                }
            }
        }
        return upward;
    }

    // An engine class's package below the engine's own, ROOT for the engine's own; the seam's for
    // a class of the seam itself. A class of the module anywhere else, or in a package below the
    // seam, is named by its whole package, which no tier has, so that it is caught
    private static String packageOf(final String type) {
        if (type.startsWith(SEAM) && type.indexOf('/', SEAM.length()) < 0) {
            return SEAM_PACKAGE;
        }
        if (!type.startsWith(ENGINE)) {
            return type.substring(0, type.lastIndexOf('/')).replace('/', '.');
        }
        final String within = type.substring(ENGINE.length());
        final int slash = within.lastIndexOf('/');
        return slash < 0 ? ROOT : within.substring(0, slash).replace('/', '.');
    }

    // Every compiled main class of the engine's module, the seam's among them, where the build put
    // them
    private static List<ClassModel> engineClasses() {
        final Path classes;
        try {
            classes = Path.of(Shapeshifter.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (final URISyntaxException e) {
            throw new IllegalStateException(e);
        }
        assertThat(classes).as("the engine's classes, as a directory").isDirectory();
        try (final Stream<Path> files = Files.walk(classes)) {
            return files.filter(file -> file.toString().endsWith(".class"))
                    .sorted()
                    .map(TestEngineLayers::parse)
                    .toList();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ClassModel parse(final Path file) {
        try {
            return ClassFile.of().parse(Files.readAllBytes(file));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
