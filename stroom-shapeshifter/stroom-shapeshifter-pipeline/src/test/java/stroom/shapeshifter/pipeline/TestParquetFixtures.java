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

import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Message;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// The engine's fixtures its ledger marks `ELSEWHERE`, run here (design 42 PQ4): they read
/// Parquet, whose reader this module registers and the engine's tests are kept free of. Each is
/// its input read whole, as a native root's is, against its golden byte for byte, and says
/// nothing as it runs. The ledger is read rather than the fixtures named, so one marked to run
/// elsewhere is run.
class TestParquetFixtures {

    private static final Path FIXTURES = Path.of(System.getProperty("stroom.shapeshifter.fixtures"));

    /// Each fixture the ledger marks to run elsewhere, against its golden.
    ///
    /// @return a test for each
    /// @throws IOException when the ledger cannot be read
    @TestFactory
    List<DynamicTest> eachFixtureRunElsewhereWritesItsGolden() throws IOException {
        return elsewhere().stream()
                .map(name -> DynamicTest.dynamicTest(name, () -> check(name)))
                .toList();
    }

    /// The ledger's Parquet fixtures are all run here, and nothing else is marked to be.
    ///
    /// @throws IOException when the ledger cannot be read
    @Test
    void theLedgerMarksTheParquetFixturesToRunHere() throws IOException {
        assertThat(elsewhere()).containsExactly("parquet_cities", "parquet_cities_walked", "parquet_nested",
                "parquet_logical_types");
    }

    private static void check(final String name) throws IOException {
        final Path dir = FIXTURES.resolve("projects").resolve(name);
        final CompiledProject compiled = Shapeshifter.compile(
                ProjectReader.read(Files.readString(dir.resolve("project.json"), StandardCharsets.UTF_8)),
                FunctionRegistry.EMPTY, InstalledFormats.REGISTRY);
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        final List<Message> messages = Shapeshifter.runWhole(compiled, Files.readAllBytes(dir.resolve("input.bin")),
                new XmlByteSink(output));

        assertThat(messages).as(name + "'s messages").isEmpty();
        assertThat(output.toString(StandardCharsets.UTF_8)).as(name + "'s output")
                .isEqualTo(Files.readString(dir.resolve("example_output.xml"), StandardCharsets.UTF_8));
    }

    // The projects the ledger marks ELSEWHERE, in its order; any other family so marked is refused
    private static List<String> elsewhere() throws IOException {
        return Files.readAllLines(FIXTURES.resolve("status.txt"), StandardCharsets.UTF_8).stream()
                .map(String::strip)
                .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .map(line -> line.split("\\s+", 3))
                .filter(fields -> fields.length > 1 && fields[1].equals("ELSEWHERE"))
                .map(fields -> {
                    // Only a project fixture has its own input and golden to run here
                    if (!fields[0].startsWith("projects/")) {
                        throw new IllegalStateException(fields[0] + " is marked ELSEWHERE, but only a "
                                                        + "projects/ fixture is run here");
                    }
                    return fields[0].substring("projects/".length());
                })
                .toList();
    }
}
