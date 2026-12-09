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

package stroom.shapeshifter.format.parquet;

import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.OutputSink;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.value.StreamSource;

import org.apache.parquet.example.data.Group;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.schema.MessageType;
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
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/// The Parquet row of design 50's phase 3 gate (step 3g): a generated file of rows, read by a
/// document that reads its input as Parquet and writes each row's three columns as text. `onDisk`
/// is a pipeline's run, the input a file that the reader seeks in, as a stored part or Stroom's
/// copy of an input read once in order is (design 51 M1); `held` is the editor's, the same file
/// held in memory. The two are the reading from disk against a reading of the same bytes in place.
/// The copy is Stroom's, not the engine's, and is not measured here.
///
/// The file is written to `java.io.tmpdir`, and where that is a tmpfs, as `/tmp` often is, the
/// row measures no disk: name a directory on the disk Stroom's temporary directory would be on,
/// `-jvmArgsAppend -Djava.io.tmpdir=<directory>`.
@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3)
@Measurement(iterations = 5)
@Fork(value = 2, jvmArgsAppend = {"-Xmx2g"})
@State(Scope.Benchmark)
public class ParquetReadBenchmark {

    private static final MessageType CITIES = ParquetFiles.schema("""
            message city {
              required int64 id;
              required binary name (STRING);
              required int64 population;
            }""");

    private static final String PROJECT = """
            {"name": "parquet_read", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"call": {"function": "parquet", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                  "name": "events"}},
                        {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                 "mode": "rows"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "city", "mode": "rows",
               "match": {"record": {"fields": ["id", "name", "population"]}},
               "body": [{"value-of": {"parts": [{"capture": {"label": "id"}}, {"text": ","},
                 {"capture": {"label": "name"}}, {"text": ","}, {"capture": {"label": "population"}},
                 {"text": "\\n"}]}}]}
             ]}
            """;

    /// How many rows the file holds.
    @Param({"1000000"})
    public int rows;

    private byte[] file;
    private Path onDisk;
    private CompiledProject compiled;

    /// Write the file, in memory and to disk, and compile the configuration, and check each row
    /// says only what it should.
    ///
    /// @throws IOException where the file cannot be written
    @Setup
    public void setup() throws IOException {
        file = generate(rows);
        onDisk = Files.createTempFile("parquet-read-benchmark-", ".parquet");
        Files.write(onDisk, file);
        compiled = Shapeshifter.compile(ProjectReader.read(PROJECT), FunctionRegistry.EMPTY,
                FormatRegistry.builder().register(new ParquetFormat()).build());
        final Counted read = onDiskRun();
        final Counted held = heldRun();
        if (held.lines() != rows || read.bytes() != held.bytes() || read.lines() != held.lines()
            || !held.messages().isEmpty() || !read.messages().isEmpty()) {
            throw new IllegalStateException("The rows do not read the same file the same way: on disk "
                                            + read + ", held " + held);
        }
    }

    /// Delete the file on disk.
    ///
    /// @throws IOException where it cannot be deleted
    @TearDown
    public void tearDown() throws IOException {
        Files.deleteIfExists(onDisk);
    }

    /// The file on disk, sought in, as a pipeline's parser hands it a stored part or its copy.
    ///
    /// @return how many bytes were written
    @Benchmark
    public long onDisk() {
        return onDiskRun().bytes();
    }

    /// The file held in memory, as the editor holds it, read in place.
    ///
    /// @return how many bytes were written
    @Benchmark
    public long held() {
        return heldRun().bytes();
    }

    private Counted onDiskRun() {
        final Counting sink = new Counting();
        final List<Message> messages = Shapeshifter.run(compiled, new StreamSource.File(onDisk, file.length), sink,
                Instrument.NONE, RunMode.NORMAL, Services.NONE);
        return new Counted(sink.bytes, sink.lines, messages);
    }

    private Counted heldRun() {
        final Counting sink = new Counting();
        final List<Message> messages = Shapeshifter.runWhole(compiled, file, sink);
        return new Counted(sink.bytes, sink.lines, messages);
    }

    /// A file of rows of a city each, Snappy-compressed in row groups of 8 MiB, as a writer of a
    /// real feed might leave them.
    ///
    /// @param rows how many rows
    /// @return the file's bytes
    @SuppressWarnings("unchecked")
    static byte[] generate(final int rows) {
        final Consumer<Group>[] filled = new Consumer[rows];
        for (int i = 0; i < rows; i++) {
            final long id = i;
            filled[i] = row -> {
                row.add("id", id);
                row.add("name", "City " + (id % 5000));
                row.add("population", 1000 + id * 37 % 9_000_000);
            };
        }
        return ParquetFiles.write(CITIES, CompressionCodecName.SNAPPY, 8 << 20, filled);
    }

    /// What a run wrote, its bytes and its lines counted, and what it said.
    private record Counted(long bytes, long lines, List<Message> messages) {

    }

    /// A sink that counts what it is handed, and the lines in it, and keeps none of it.
    private static final class Counting implements OutputSink {

        private long bytes;
        private long lines;

        @Override
        public void write(final byte[] data, final int offset, final int length) {
            bytes += length;
            for (int i = offset; i < offset + length; i++) {
                if (data[i] == '\n') {
                    lines++;
                }
            }
        }

        @Override
        public long position() {
            return bytes;
        }
    }
}
