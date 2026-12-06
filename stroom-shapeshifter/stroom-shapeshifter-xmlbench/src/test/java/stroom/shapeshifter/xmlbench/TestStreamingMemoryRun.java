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

package stroom.shapeshifter.xmlbench;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/// The memory test of design 50's phase 3 gate (step 3g): `json_native`'s and `xml_native`'s
/// configurations, each over a gigabyte of its input repeated, piped to a run in a JVM of its own
/// with a heap of 128 MiB. A run that held its input, or a record's worth of anything for every
/// record, could not finish; each finishes, every record counted and nothing said.
class TestStreamingMemoryRun {

    private static final long GIGABYTE = 1L << 30;

    private static final Duration BOUND = Duration.ofMinutes(10);

    private static final Path PROJECTS = Path.of(System.getProperty("stroom.shapeshifter.fixtures"))
            .resolve("projects");

    @Test
    void jsonLinesAGigabyteLongAreReadInASmallHeap() throws Exception {
        assertCounted("json_to_xml_native", "input.txt", "<record>", 12);
    }

    @Test
    void xmlEventsAGigabyteLongAreReadInASmallHeap() throws Exception {
        assertCounted("win_sec_xml_native", "input.xml", "<Event>", 11);
    }

    // The fixture's input repeated past a gigabyte, piped to a run of its configuration in a JVM
    // of 128 MiB, which must count every record the units hold and say nothing. The child is
    // bounded here, not by JUnit's timeout, which interrupts a thread that a read of a process's
    // pipe never notices, and is killed however the test ends, so that a child crawling through
    // collections can neither hang the build nor outlive it
    private static void assertCounted(final String fixture,
                                      final String input,
                                      final String marker,
                                      final int perUnit) throws Exception {
        final byte[] unit = Files.readAllBytes(PROJECTS.resolve(fixture).resolve(input));
        final long units = (GIGABYTE + unit.length - 1) / unit.length;
        final Process child = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx128m", "-cp", System.getProperty("java.class.path"),
                StreamingMemoryRun.class.getName(),
                PROJECTS.resolve(fixture).resolve("project.json").toString(), marker)
                .redirectErrorStream(true)
                .start();
        try {
            Thread.ofPlatform().daemon().start(() -> feed(child, unit, units));
            final CompletableFuture<String> said = new CompletableFuture<>();
            Thread.ofPlatform().daemon().start(() -> said.complete(output(child)));

            assertThat(child.waitFor(BOUND.toSeconds(), TimeUnit.SECONDS))
                    .as("the run finished within %s", BOUND)
                    .isTrue();
            final String output = said.get();
            assertThat(child.exitValue()).as(output).isZero();
            assertThat(output).contains("records=" + units * perUnit, "messages=[]");
            assertThat(units * unit.length).isGreaterThanOrEqualTo(GIGABYTE);
        } finally {
            child.destroyForcibly();
        }
    }

    // The units written to the child's input, which is then closed; a child that ends early ends
    // the writing, and its output says why
    private static void feed(final Process child, final byte[] unit, final long units) {
        try (OutputStream in = child.getOutputStream()) {
            for (long i = 0; i < units; i++) {
                in.write(unit);
            }
        } catch (final IOException e) {
            // The child has gone, which the test's assertions report
        }
    }

    // All the child says, to its end, which its exit or its killing brings
    private static String output(final Process child) {
        try {
            return new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } catch (final IOException e) {
            return "unreadable: " + e;
        }
    }
}
