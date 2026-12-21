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

import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.format.json.JsonFormat;
import stroom.shapeshifter.format.xml.XmlFormat;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/// One run of a configuration over standard input, its output counted and thrown away (design 50
/// step 3g): the child [TestStreamingMemoryRun] forks with a small heap and pipes a gigabyte
/// through, so a run that held its input, or anything that grows with it, ends with the heap
/// exhausted rather than a count.
public final class StreamingMemoryRun {

    private StreamingMemoryRun() {
    }

    /// Run a configuration over standard input and say what it wrote.
    ///
    /// @param args the configuration's path, and the text that starts each record in its output
    /// @throws IOException where the configuration cannot be read
    public static void main(final String[] args) throws IOException {
        final CompiledProject compiled = Shapeshifter.compile(
                ProjectReader.read(Files.readString(Path.of(args[0]), StandardCharsets.UTF_8)),
                FunctionRegistry.EMPTY,
                FormatRegistry.builder().register(new JsonFormat()).register(new XmlFormat()).build());
        final Counting counted = new Counting(args[1].getBytes(StandardCharsets.UTF_8));
        final List<Message> messages = Shapeshifter.run(compiled, new BufferedInputStream(System.in, 1 << 16),
                new XmlByteSink(counted));
        System.out.println("records=" + counted.count());
        System.out.println("messages=" + messages);
    }

    /// An output that counts how often a text starts in it, holding nothing.
    private static final class Counting extends OutputStream {

        private final byte[] marker;
        private int matched;
        private long count;

        private Counting(final byte[] marker) {
            this.marker = marker;
        }

        @Override
        public void write(final int b) {
            // The marker starts with a byte it holds nowhere else, so a mismatch restarts it
            if (b == marker[matched]) {
                matched++;
                if (matched == marker.length) {
                    count++;
                    matched = 0;
                }
            } else {
                matched = b == marker[0] ? 1 : 0;
            }
        }

        @Override
        public void write(final byte[] data, final int offset, final int length) {
            for (int i = offset; i < offset + length; i++) {
                write(data[i]);
            }
        }

        /// How often the marker has started in what was written, so far.
        ///
        /// @return the count
        long count() {
            return count;
        }
    }
}
