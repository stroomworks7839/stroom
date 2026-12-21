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

package stroom.shapeshifter.engine.bench;

import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.fixture.TrailerFile;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.OutputSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import java.util.List;
import java.util.concurrent.TimeUnit;

/// Only the end is read, timed (design 50 §13.2, E8, step 5d): E8's configuration over a file of
/// E1's layout that seeks and holds nothing ([TrailerFile]), at 1 MiB, 100 MiB and 1 GiB. One op
/// reads the trailer, the dictionary and the header where they lie, so the file's size is no part
/// of it, and its time should be flat across the three; a run that read what it passes over would
/// be a thousand times slower at the last. Apart from [EngineBenchmark], whose every workload is
/// measured compiling too, since the three sizes compile one configuration. The engine's `jmh`
/// task runs both.
@Fork(5)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@State(Scope.Benchmark)
public class TrailerSeekBenchmark {

    /// How long the file is.
    @Param({"1mib", "100mib", "1gib"})
    public String size;

    private CompiledProject compiled;
    private TrailerFile file;

    /// The configuration compiled, and the file of the size made.
    @Setup
    public void setup() {
        compiled = Shapeshifter.compile(ProjectReader.read(TrailerFile.PROJECT));
        file = new TrailerFile(bytes(size));
    }

    // How many bytes a size names
    private static long bytes(final String size) {
        return switch (size) {
            case "1mib" -> 1L << 20;
            case "100mib" -> 100L << 20;
            case "1gib" -> 1L << 30;
            default -> throw new IllegalArgumentException(size);
        };
    }

    /// E8's configuration over the file, its output counted.
    ///
    /// @param blackhole what keeps the output from being optimised away
    /// @return how many bytes were written
    @Benchmark
    public long trailerSeek(final Blackhole blackhole) {
        final long[] position = {0};
        final OutputSink counting = new OutputSink() {
            @Override
            public void write(final byte[] data, final int offset, final int length) {
                position[0] += length;
                blackhole.consume(data);
            }

            @Override
            public long position() {
                return position[0];
            }
        };
        final List<Message> messages = Shapeshifter.run(compiled, file, counting, Instrument.NONE, RunMode.NORMAL,
                Services.NONE);
        blackhole.consume(messages);
        return position[0];
    }
}
