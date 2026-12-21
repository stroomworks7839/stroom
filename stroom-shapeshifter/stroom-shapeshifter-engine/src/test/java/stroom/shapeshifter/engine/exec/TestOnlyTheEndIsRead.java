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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.fixture.TrailerFile;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.StreamSource;

import org.assertj.core.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/// Only the end is read (design 50 §13.2, E8): E1's reading of a trailer over a file of E1's
/// layout that holds nothing, which counts what is asked of it. A document that seeks in a source
/// that seeks reads the trailer, the dictionary and the header where they lie, and nothing it
/// passes over.
class TestOnlyTheEndIsRead {

    private static final long MIB = 1024 * 1024;
    private static final long GIB = 1024 * MIB;

    // What E8 allows a run to read, whatever the file's size
    private static final long READ_BOUND = 64 * 1024;

    // What a run may allocate, whatever the file's size: its state and output, about 17 KiB as
    // built, which a run that held the file, or a copy of it, would pass at the first megabyte
    private static final long ALLOCATED_BOUND = 256 * 1024;

    private static final CompiledProject COMPILED = Shapeshifter.compile(ProjectReader.read(TrailerFile.PROJECT));

    @ParameterizedTest
    @ValueSource(longs = {MIB, 100 * MIB, GIB})
    void aTrailerItsDictionaryAndAHeaderAreAllThatIsRead(final long size) {
        final TrailerFile file = new TrailerFile(size);

        final Ran ran = run(file);

        assertThat(ran.messages()).isEmpty();
        assertThat(ran.output()).isEqualTo(TrailerFile.OUTPUT);
        assertThat(file.read()).isLessThan(READ_BOUND);
    }

    @Test
    void theHeapIsFlatAcrossTheFilesSize() {
        // Without a count of what a thread allocates, every reading is -1 and the bounds say nothing
        final com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        Assumptions.assumeThat(threads.isThreadAllocatedMemorySupported() && threads.isThreadAllocatedMemoryEnabled())
                .isTrue();
        // Warmed first, so what a run allocates is the run's, and not its classes' first loading
        run(new TrailerFile(MIB));

        final long small = run(new TrailerFile(MIB)).allocated();
        final long large = run(new TrailerFile(GIB)).allocated();

        assertThat(small).isLessThan(ALLOCATED_BOUND);
        // A thousand times the file, and no more allocated for it than a window's worth
        assertThat(large).isLessThan(small + 64 * 1024);
    }

    @Test
    void aFileThatHoldsItsBytesIsReadTheSameWay() {
        // The generated file's bytes, held: what the run makes of them is what it makes of E1's
        final TrailerFile file = new TrailerFile(64 * 1024);
        final byte[] held = new byte[(int) file.length()];
        for (int i = 0; i < held.length; i++) {
            held[i] = file.at(i);
        }

        assertThat(new String(held, held.length - 28, 20, StandardCharsets.US_ASCII))
                .isEqualTo(TrailerFile.DICTIONARY);
        assertThat(new String(held, 0, 14, StandardCharsets.US_ASCII)).isEqualTo("record\nrecord\n");
        assertThat(run(file).output()).isEqualTo(TrailerFile.OUTPUT);

        // Held whole, the input is addressed where it lies
        final ByteArrayOutputStream whole = new ByteArrayOutputStream();
        assertThat(Shapeshifter.runWhole(COMPILED, held, new XmlByteSink(whole))).isEmpty();
        assertThat(whole.toString(StandardCharsets.UTF_8)).isEqualTo(TrailerFile.OUTPUT);

        // In memory that seeks, it is read where it lies as the file is
        final ByteArrayOutputStream sought = new ByteArrayOutputStream();
        assertThat(Shapeshifter.run(COMPILED, StreamSource.memory(held, 0, held.length), new XmlByteSink(sought),
                Instrument.NONE, RunMode.NORMAL, Services.NONE)).isEmpty();
        assertThat(sought.toString(StandardCharsets.UTF_8)).isEqualTo(TrailerFile.OUTPUT);

        // Read once in order, it is refused before it is read: the caller copies, the engine does
        // not (design 51 step 1c)
        final ByteArrayOutputStream streamed = new ByteArrayOutputStream();
        assertThat(Shapeshifter.run(COMPILED, new ByteArrayInputStream(held), new XmlByteSink(streamed)))
                .extracting(Message::severity, Message::text)
                .containsExactly(tuple(Severity.FATAL, "Template 'source' does more with its input than read it "
                                                       + "once, and its input is read once in order: it must be "
                                                       + "handed a source that seeks, and is not run"));
        assertThat(streamed.toString(StandardCharsets.UTF_8)).isEmpty();
    }

    @Test
    void aPlaceOutsideTheFileIsRefused() throws IOException {
        final TrailerFile file = new TrailerFile(MIB);

        assertThatThrownBy(() -> file.open(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> file.open(MIB + 1)).isInstanceOf(IllegalArgumentException.class);
        assertThat(file.open(MIB).read()).isEqualTo(-1);
    }

    // The configuration over the file, what it said and wrote, and what this thread allocated
    private static Ran run(final TrailerFile file) {
        final com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final long before = threads.getCurrentThreadAllocatedBytes();
        final List<Message> messages = Shapeshifter.run(COMPILED, file, new XmlByteSink(out), Instrument.NONE,
                RunMode.NORMAL, Services.NONE);
        final long allocated = threads.getCurrentThreadAllocatedBytes() - before;
        return new Ran(messages, out.toString(StandardCharsets.UTF_8), allocated);
    }

    private record Ran(List<Message> messages, String output, long allocated) {

    }
}
