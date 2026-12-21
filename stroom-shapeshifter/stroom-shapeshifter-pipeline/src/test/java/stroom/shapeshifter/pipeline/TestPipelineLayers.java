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

package stroom.shapeshifter.pipeline;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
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

/// The module's packages are layered, and every reference between them points down (design 55
/// §5.3, S7): a package uses only those in a tier below its own, and none beside it. Read from
/// the module's class files, as the engine's own layering test reads the engine's, so a reference
/// the source spells out in full counts as an import does, and a comment never does.
///
/// A new package must be given its tier here before the walk passes, and a deleted one's tier
/// removed: where a package goes is a decision, made once, where the order is written down.
class TestPipelineLayers {

    private static final String PIPELINE = "stroom/shapeshifter/pipeline/";
    // The root package: the elements and the wiring
    private static final String ROOT = "";
    // A class named in a descriptor or a signature
    private static final Pattern NAMED = Pattern.compile("L(stroom/[\\w/$]+)[;<]");

    /// Each package's tier, from the bottom. A package may use those of a lower tier alone.
    private static final Map<String, Integer> TIERS = Map.ofEntries(
            // Stroom's functions, and the document as stored with what it compiles against
            Map.entry("function", 0),
            Map.entry("doc", 0),
            // Where an event came from: lines, columns and the open matches
            Map.entry("locate", 1),
            // A run, as the parser and the filter make it
            Map.entry("run", 2),
            // The editor's resource and its preview runs
            Map.entry("preview", 3),
            // The elements and the wiring, which use everything and which nothing uses
            Map.entry(ROOT, 4));

    @Test
    void everyReferenceBetweenTheModulesPackagesPointsDown() {
        final Map<String, Set<String>> upward = new TreeMap<>();
        for (final ClassModel model : moduleClasses()) {
            final String type = model.thisClass().asInternalName();
            final Set<String> found = upward(type, referencesOf(model));
            if (!found.isEmpty()) {
                upward.put(type, found);
            }
        }

        assertThat(upward).as("references to a package beside or above, by class").isEmpty();
    }

    @Test
    void everyPackageOfTheModuleHasATier() {
        final Set<String> packages = new TreeSet<>();
        for (final ClassModel model : moduleClasses()) {
            packages.add(packageOf(model.thisClass().asInternalName()));
        }

        assertThat(TIERS.keySet()).containsExactlyInAnyOrderElementsOf(packages);
    }

    @Test
    void aReferenceDownPassesAndOneUpOrAcrossIsCaught() {
        final String reader = PIPELINE + "run/ShapeshifterReader";

        assertThat(upward(reader, Set.of(PIPELINE + "locate/LineIndex", PIPELINE + "function/RunLocations",
                PIPELINE + "doc/StroomFormats", "stroom/shapeshifter/engine/Shapeshifter"))).isEmpty();
        assertThat(upward(reader, Set.of(PIPELINE + "preview/PreviewRun", PIPELINE + "ShapeshifterParser",
                PIPELINE + "run/PipelineRun")))
                .containsExactly(PIPELINE + "ShapeshifterParser", PIPELINE + "preview/PreviewRun");
        assertThat(upward(PIPELINE + "doc/StroomFormats", Set.of(PIPELINE + "function/Holders")))
                .containsExactly(PIPELINE + "function/Holders");
    }

    @Test
    void aPackageWithoutATierIsCaughtNotPassed() {
        assertThat(upward(PIPELINE + "run/PipelineRun", Set.of(PIPELINE + "unplaced/Thing")))
                .containsExactly(PIPELINE + "unplaced/Thing");
    }

    /// This class spells `Spelt` as a descriptor only in a string, which its constant pool holds as
    /// text as it holds a real descriptor: read as the module's classes are, it is no reference.
    @Test
    void aStringLiteralIsNoReference() {
        final String descriptor = "Lstroom/shapeshifter/pipeline/unplaced/Spelt;";
        final Set<String> named = referencesOf(parse(ownClassFile()));

        assertThat(descriptor).matches(NAMED.pattern() + ".*");
        assertThat(named).contains(PIPELINE + "ShapeshifterParser");
        assertThat(named).doesNotContain(PIPELINE + "unplaced/Spelt");
    }

    // What of the module a class uses in its own tier or above, its own package aside
    private static Set<String> upward(final String type, final Set<String> named) {
        final String own = packageOf(type);
        final int tier = TIERS.getOrDefault(own, -1);
        final Set<String> upward = new TreeSet<>();
        for (final String name : named) {
            if (name.startsWith(PIPELINE) && !packageOf(name).equals(own)) {
                final Integer theirs = TIERS.get(packageOf(name));
                if (theirs == null || theirs >= tier) {
                    upward.add(name);
                }
            }
        }
        return upward;
    }

    // A module class's package below the module's own, ROOT for the module's own
    private static String packageOf(final String type) {
        final String within = type.substring(PIPELINE.length());
        final int slash = within.lastIndexOf('/');
        return slash < 0 ? ROOT : within.substring(0, slash).replace('/', '.');
    }

    // The classes of Stroom a class names, by internal name, from its constant pool: every class
    // it calls, makes or names in a signature is there, and a comment or a string never is
    private static Set<String> referencesOf(final ClassModel model) {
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

    // The module's compiled main classes, where the build put them
    private static List<ClassModel> moduleClasses() {
        final Path classes = locationOf(ShapeshifterParser.class);
        assertThat(classes).as("the module's classes, as a directory").isDirectory();
        try (final Stream<Path> files = Files.walk(classes.resolve(PIPELINE))) {
            return files.filter(file -> file.toString().endsWith(".class"))
                    .sorted()
                    .map(TestPipelineLayers::parse)
                    .toList();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path ownClassFile() {
        return locationOf(TestPipelineLayers.class).resolve(PIPELINE + "TestPipelineLayers.class");
    }

    private static Path locationOf(final Class<?> type) {
        try {
            return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (final URISyntaxException e) {
            throw new IllegalStateException(e);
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
