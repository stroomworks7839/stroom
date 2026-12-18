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



package stroom.shapeshifter.engine.format;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.attribute.InnerClassInfo;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The seam held (design 50 S9, P2): every format module the build includes, each
/// `stroom-shapeshifter-format-<name>`, lies in its package `stroom.shapeshifter.format.<name>`,
/// reaches the rest of Stroom through this package and a named few classes alone, and shows the
/// world its [RecordFormat] and, at most, a Guice module of it. The engine's `formatSeam` task
/// runs this, handing it each format's compiled classes, and each format module's `check`
/// depends on that task.
///
/// Read from the class files, with the JDK's own `java.lang.classfile`: every class a class
/// uses, called, made, named in a signature or a type argument, is in its constant pool, and a
/// comment or a string never is. What a class file does not keep is a compile-time constant,
/// a `static final` primitive or string, which the compiler copies in: a format that read one of
/// the engine's would pass here, holding the value and no reference.
class TestFormatSeam {

    /// What of the rest of Stroom a format may use, besides the seam and its own package, with the
    /// types nested in them.
    private static final Set<String> NAMED_FEW = Set.of(
            "stroom/shapeshifter/engine/value/TypedValue",
            "stroom/shapeshifter/engine/value/StreamSource",
            "stroom/shapeshifter/engine/text/Encoding",
            "stroom/shapeshifter/config/Route");
    private static final String SEAM = "stroom/shapeshifter/engine/format/";
    private static final Set<String> RECORD_FORMAT = Set.of(SEAM + "RecordFormat");
    /// What a Guice module of a format may be, whichever it extends or implements.
    private static final Set<String> GUICE_MODULE = Set.of(
            "com/google/inject/Module",
            "com/google/inject/AbstractModule",
            "com/google/inject/PrivateModule");
    private static final String MODULE_PREFIX = "stroom-shapeshifter-format-";
    /// A class named in a descriptor or a signature.
    private static final Pattern NAMED = Pattern.compile("L(stroom/[\\w/$]+)[;<]");
    private static final String FIXTURES = "stroom/shapeshifter/engine/fixture/seam/";

    @Test
    void everyFormatModuleIsFoundWithItsClasses() {
        final Map<String, List<ClassModel>> formats = formats();

        assertThat(formats.keySet()).contains("stroom-shapeshifter-format-json",
                "stroom-shapeshifter-format-parquet", "stroom-shapeshifter-format-xml");
        formats.forEach((name, models) -> assertThat(models).as("the classes of %s", name).isNotEmpty());
    }

    @Test
    void aFormatsClassesLieInItsOwnPackage() {
        formats().forEach((name, models) -> assertThat(models)
                .extracting(model -> model.thisClass().asInternalName())
                .as("the classes of %s", name)
                .allSatisfy(type -> assertThat(type).startsWith(modulePackage(name))));
    }

    @Test
    void aFormatReachesTheRestOfStroomThroughTheSeamAndTheNamedFewAlone() {
        final Map<String, Set<String>> outside = new TreeMap<>();
        formats().forEach((name, models) -> {
            for (final ClassModel model : models) {
                final Set<String> found = outsideTheSeam(model, modulePackage(name));
                if (!found.isEmpty()) {
                    outside.put(name + ": " + model.thisClass().asInternalName(), found);
                }
            }
        });

        assertThat(outside).as("classes past the seam, by format and class").isEmpty();
    }

    @Test
    void aFormatShowsItsRecordFormatAndAtMostAGuiceModule() {
        formats().forEach((name, models) -> {
            final Map<Kind, List<String>> shown = kinds(models);

            assertThat(shown.get(Kind.FORMAT)).as("the RecordFormat %s shows", name).hasSize(1);
            assertThat(shown.get(Kind.GUICE_MODULE)).as("the Guice modules %s shows", name).hasSizeLessThanOrEqualTo(1);
            assertThat(shown.get(Kind.OTHER)).as("what else %s shows", name).isEmpty();
        });
    }

    @Test
    void aModulesPackageIsItsNameAfterTheFormatPrefix() {
        assertThat(modulePackage("stroom-shapeshifter-format-json")).isEqualTo("stroom/shapeshifter/format/json/");
        assertThat(modulePackage("stroom-shapeshifter-format-key-value"))
                .isEqualTo("stroom/shapeshifter/format/keyvalue/");
    }

    /// The worked example of writing a reader (`docs/writing-a-reader.md`), a format in the engine's
    /// tests, keeps to the seam a format module is held to, so that it is a model to copy.
    @Test
    void theWorkedExampleKeepsToTheSeam() {
        final String example = "stroom/shapeshifter/engine/fixture/keyvalue/";
        final List<ClassModel> models = Stream.of("KeyValueFormat", "KeyValueReader", "KeyValueRecords")
                .map(name -> testClass(example + name))
                .toList();

        assertThat(models).allSatisfy(model -> assertThat(outsideTheSeam(model, example))
                .as(model.thisClass().asInternalName()).isEmpty());
        assertThat(kinds(models).get(Kind.FORMAT)).containsExactly(example + "KeyValueFormat");
        assertThat(kinds(models).get(Kind.OTHER)).isEmpty();
    }

    @Test
    void theSeamTheModulesPackageTheNamedFewAndTheirNestedTypesPassAndCommentsAndTextAreNoReference() {
        assertThat(outsideTheSeam(fixture("StaysInside"), FIXTURES)).isEmpty();
    }

    @Test
    void aClassOfASubPackageUsingTheModulesPackageIsItsOwn() {
        assertThat(outsideTheSeam(fixture("inner/UsesParent"), FIXTURES)).isEmpty();
    }

    @Test
    void theOwnPackageIsTheModulesNotTheClasss() {
        // The same class, read as a module's whose package is another: the class itself and its
        // helper are now past it
        assertThat(outsideTheSeam(fixture("StaysInside"), "stroom/shapeshifter/format/csv/"))
                .containsExactly(FIXTURES + "StaysInside", FIXTURES + "StaysInsideToo");
    }

    @Test
    void anythingElseOfStroomIsCaughtThoughItIsNamedOnlyInASignatureOrATypeArgument() {
        assertThat(outsideTheSeam(fixture("ReachesPast"), FIXTURES)).containsExactly(
                "stroom/shapeshifter/config/MatchExpression",
                "stroom/shapeshifter/engine/exec/Run",
                "stroom/shapeshifter/engine/function/FunctionRegistry");
    }

    @Test
    void aTypeIsShownWhereItAndEveryTypeItIsInArePublic() {
        final List<ClassModel> models = Stream.of("ShowsTwo", "ShowsTwo$Options", "ShowsTwo$Hidden",
                        "HidesNested", "HidesNested$Visible", "Shapes", "Shapes$Square", "StaysInside")
                .map(TestFormatSeam::fixture)
                .toList();

        assertThat(shown(models)).extracting(model -> model.thisClass().asInternalName())
                .containsExactly(FIXTURES + "ShowsTwo", FIXTURES + "ShowsTwo$Options");
    }

    @Test
    void aFormatThroughTheBaseItExtendsIsAFormat() {
        final Map<Kind, List<String>> kinds = kinds(List.of(fixture("BaseFormat"), fixture("IndirectFormat")));

        assertThat(kinds.get(Kind.FORMAT)).containsExactly(FIXTURES + "IndirectFormat");
        assertThat(kinds.get(Kind.OTHER)).isEmpty();
    }

    @Test
    void whatTheTaskHandsOverIsReadByModuleAndRefusedWhereItIsNoneOrMalformed() {
        assertThat(directories("stroom-shapeshifter-format-a=/x/a|stroom-shapeshifter-format-a=/x/b"
                               + "|stroom-shapeshifter-format-b=/y:z"))
                .containsExactly(
                        Map.entry("stroom-shapeshifter-format-a", List.of(Path.of("/x/a"), Path.of("/x/b"))),
                        Map.entry("stroom-shapeshifter-format-b", List.of(Path.of("/y:z"))));
        assertThatThrownBy(() -> directories(null)).hasMessageContaining("run this test through it");
        assertThatThrownBy(() -> directories("")).hasMessageContaining("names no format module");
        assertThatThrownBy(() -> directories("stroom-shapeshifter-format-a")).hasMessageContaining("module=directory");
    }

    /// The classes of Stroom a class uses that are neither the seam, the named few nor its
    /// module's package or one below it.
    private static Set<String> outsideTheSeam(final ClassModel model, final String modulePackage) {
        // The text of a string literal is a Utf8 entry like any descriptor's, and is no reference
        final Set<Utf8Entry> literals = Collections.newSetFromMap(new IdentityHashMap<>());
        for (final PoolEntry entry : model.constantPool()) {
            if (entry instanceof final StringEntry literal) {
                literals.add(literal.utf8());
            }
        }
        final Set<String> outside = new TreeSet<>();
        for (final PoolEntry entry : model.constantPool()) {
            if (entry instanceof final ClassEntry named) {
                final String name = named.asInternalName();
                if (name.startsWith("[")) {
                    addNamed(name, modulePackage, outside);
                } else if (name.startsWith("stroom/") && !allowed(name, modulePackage)) {
                    outside.add(name);
                }
            } else if (entry instanceof final Utf8Entry text && !literals.contains(text)) {
                addNamed(text.stringValue(), modulePackage, outside);
            }
        }
        return outside;
    }

    /// Add what a descriptor or a signature names of Stroom that is not allowed.
    private static void addNamed(final String descriptor, final String modulePackage, final Set<String> outside) {
        final Matcher named = NAMED.matcher(descriptor);
        while (named.find()) {
            if (!allowed(named.group(1), modulePackage)) {
                outside.add(named.group(1));
            }
        }
    }

    private static boolean allowed(final String name, final String modulePackage) {
        if (name.startsWith(SEAM) || name.startsWith(modulePackage)) {
            return true;
        }
        for (final String few : NAMED_FEW) {
            if (name.equals(few) || name.startsWith(few + "$")) {
                return true;
            }
        }
        return false;
    }

    /// The package a format module's classes lie in: `stroom/shapeshifter/format/` and the
    /// module's name after its prefix, a package name having no hyphens.
    private static String modulePackage(final String module) {
        return "stroom/shapeshifter/format/" + module.substring(MODULE_PREFIX.length()).replace("-", "") + "/";
    }

    /// What each type a module shows is: its format, a Guice module, or something else.
    private static Map<Kind, List<String>> kinds(final List<ClassModel> models) {
        final Map<String, ClassModel> byName = byName(models);
        final Map<Kind, List<String>> kinds = new TreeMap<>();
        for (final Kind kind : Kind.values()) {
            kinds.put(kind, new ArrayList<>());
        }
        for (final ClassModel model : shown(models)) {
            final Kind kind = isA(model, RECORD_FORMAT, byName)
                    ? Kind.FORMAT
                    : isA(model, GUICE_MODULE, byName) ? Kind.GUICE_MODULE : Kind.OTHER;
            kinds.get(kind).add(model.thisClass().asInternalName());
        }
        return kinds;
    }

    /// Whether a class extends or implements any of `types`, directly or through the module's
    /// own classes it extends or implements.
    private static boolean isA(final ClassModel model, final Set<String> types, final Map<String, ClassModel> byName) {
        final List<String> supertypes = new ArrayList<>();
        model.superclass().map(ClassEntry::asInternalName).ifPresent(supertypes::add);
        model.interfaces().forEach(entry -> supertypes.add(entry.asInternalName()));
        for (final String supertype : supertypes) {
            if (types.contains(supertype)) {
                return true;
            }
            final ClassModel own = byName.get(supertype);
            if (own != null && isA(own, types, byName)) {
                return true;
            }
        }
        return false;
    }

    /// The types anything outside a format can name: those public, and nested in none or only in
    /// types shown. A class file marks a public type nested in one that is not, or any type nested
    /// in an interface, public too, so the nesting is read from its InnerClasses attribute.
    private static List<ClassModel> shown(final List<ClassModel> models) {
        final Map<String, ClassModel> byName = byName(models);
        return models.stream()
                .filter(model -> !model.thisClass().asInternalName().endsWith("/package-info"))
                .filter(model -> shown(model, byName))
                .toList();
    }

    private static boolean shown(final ClassModel model, final Map<String, ClassModel> byName) {
        if (!model.flags().has(AccessFlag.PUBLIC)) {
            return false;
        }
        final String self = model.thisClass().asInternalName();
        final Optional<InnerClassInfo> nested = model.findAttribute(Attributes.innerClasses())
                .flatMap(attribute -> attribute.classes().stream()
                        .filter(info -> info.innerClass().asInternalName().equals(self))
                        .findFirst());
        if (nested.isEmpty()) {
            return true;
        }
        // A local or an anonymous class has no outer class, and is shown nowhere
        final Optional<ClassEntry> outer = nested.get().outerClass();
        if (!nested.get().has(AccessFlag.PUBLIC) || outer.isEmpty()) {
            return false;
        }
        final ClassModel enclosing = byName.get(outer.get().asInternalName());
        return enclosing != null && shown(enclosing, byName);
    }

    private static Map<String, ClassModel> byName(final List<ClassModel> models) {
        return models.stream().collect(Collectors.toMap(model -> model.thisClass().asInternalName(),
                Function.identity()));
    }

    /// The format modules' compiled classes, by module, as the `formatSeam` task hands them over.
    private static Map<String, List<ClassModel>> formats() {
        final Map<String, List<ClassModel>> formats = new TreeMap<>();
        directories(System.getProperty("stroom.shapeshifter.format.classes")).forEach((name, directories) -> {
            final List<ClassModel> models = new ArrayList<>();
            directories.forEach(directory -> models.addAll(models(directory)));
            formats.put(name, models);
        });
        return formats;
    }

    /// What the task hands over, `module=directory` entries with `|` between, by module.
    private static Map<String, List<Path>> directories(final String given) {
        assertThat(given).as("stroom.shapeshifter.format.classes, which the engine's formatSeam task sets; "
                             + "run this test through it").isNotNull();
        assertThat(given).as("stroom.shapeshifter.format.classes names no format module").isNotBlank();
        final Map<String, List<Path>> directories = new TreeMap<>();
        for (final String entry : given.split(Pattern.quote("|"))) {
            final int equals = entry.indexOf('=');
            assertThat(equals).as("a module=directory entry, not '%s'", entry).isPositive();
            directories.computeIfAbsent(entry.substring(0, equals), name -> new ArrayList<>())
                    .add(Path.of(entry.substring(equals + 1)));
        }
        return directories;
    }

    private static List<ClassModel> models(final Path classes) {
        if (!Files.isDirectory(classes)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(classes)) {
            return files.filter(file -> file.toString().endsWith(".class"))
                    .sorted()
                    .map(file -> {
                        try {
                            return ClassFile.of().parse(Files.readAllBytes(file));
                        } catch (final IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    })
                    .toList();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ClassModel fixture(final String name) {
        return testClass(FIXTURES + name);
    }

    // A class of the engine's tests, by its internal name
    private static ClassModel testClass(final String name) {
        try (InputStream in = TestFormatSeam.class.getResourceAsStream("/" + name + ".class")) {
            assertThat(in).as("the test class %s", name).isNotNull();
            return ClassFile.of().parse(in.readAllBytes());
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /// What a type a format shows is.
    private enum Kind {
        FORMAT,
        GUICE_MODULE,
        OTHER
    }
}
