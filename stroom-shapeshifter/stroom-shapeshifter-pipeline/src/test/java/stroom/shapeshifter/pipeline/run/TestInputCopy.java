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

package stroom.shapeshifter.pipeline.run;

import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.pipeline.InstalledFormats;

import org.assertj.core.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// The input a run is handed (design 51 step 1b): itself where the project reads it once in order
/// or it seeks already, and otherwise copied to a temporary file, up to a bound, the file gone when
/// the copy closes.
class TestInputCopy {

    // A call of the document's input as JSON, and a dispatch of its events
    private static final String READ = "{\"call\": {\"function\": \"json\", \"select\": [{\"parts\":"
                                       + " [{\"capture\": {\"group\": 0}}]}], \"name\": \"events\"}},"
                                       + " {\"apply-templates\": {\"select\": {\"parts\": [{\"capture\":"
                                       + " {\"var_id\": \"events\"}}]}, \"mode\": \"records\"}}";

    // A document whose body is BODY, its records' `n` written
    private static final String PROJECT = """
            {"name": "twice", "version": 5,
             "source": {"buffer_size": 16, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": BODY},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
               "match": "path", "body": [{"value-of": {"parts": [{"capture": {"label": "n"}}]}}]}]}
            """;

    // The document reading its input as JSON twice, and so seeking in it
    private static final String TWICE = PROJECT.replace("BODY",
            "[" + READ + ", " + READ.replace("\"events\"", "\"again\"") + "]");

    // The document reading its input once, which seeks in nothing
    private static final String ONCE = PROJECT.replace("BODY", "[" + READ + "]");

    private static final byte[] RECORDS = "{\"n\":1}{\"n\":2}{\"n\":3}".getBytes(StandardCharsets.UTF_8);

    /// An input a project reads once in order is handed over as it is, nothing copied.
    @Test
    void anInputAProjectReadsOnceInOrderIsHandedOverAsItIs(@TempDir final Path directory) throws IOException {
        final StreamSource input = forward(RECORDS);

        try (InputCopy copy = new InputCopy(new CopyPlace(directory, 0))) {
            assertThat(copy.seekable(compile(ONCE), input)).isSameAs(input);
            assertThat(copy.said()).isEmpty();
            assertThat(files(directory)).isEmpty();
        }
    }

    /// An input that seeks and says its length is handed over as it is to a project that seeks.
    @Test
    void anInputThatSeeksIsHandedOverAsItIsToAProjectThatSeeks(@TempDir final Path directory) throws IOException {
        final StreamSource input = StreamSource.memory(RECORDS, 0, RECORDS.length);

        try (InputCopy copy = new InputCopy(new CopyPlace(directory, 0))) {
            assertThat(copy.seekable(compile(TWICE), input)).isSameAs(input);
            assertThat(copy.said()).isEmpty();
            assertThat(files(directory)).isEmpty();
        }
    }

    /// An input read once in order is copied for a project that seeks, which an INFO says in
    /// Stroom's words, and the file is gone when the copy closes.
    @Test
    void anInputReadInOrderIsCopiedForAProjectThatSeeks(@TempDir final Path directory) throws IOException {
        final StreamSource copied;
        try (InputCopy copy = new InputCopy(new CopyPlace(directory, RECORDS.length))) {
            copied = copy.seekable(compile(TWICE), forward(RECORDS));

            assertThat(copied.access()).isEqualTo(StreamSource.Access.SEEKABLE);
            assertThat(copied.length()).isEqualTo(RECORDS.length);
            try (InputStream in = copied.open(2)) {
                assertThat(in.readAllBytes()).isEqualTo(Arrays.copyOfRange(RECORDS, 2, RECORDS.length));
            }
            assertThat(copy.said()).extracting(Message::severity, Message::text).containsExactly(tuple(
                    Severity.INFO, "Template 'source' does more with its input than read it once, and its input "
                                   + "is read once in order: Stroom copied 21 bytes of it to a temporary file"));
            assertThat(files(directory)).hasSize(1);
        }
        assertThat(files(directory)).isEmpty();
    }

    /// An input one byte past the bound is not copied, which an ERROR says, and nothing is left.
    @Test
    void anInputPastTheBoundIsNotCopied(@TempDir final Path directory) throws IOException {
        try (InputCopy copy = new InputCopy(new CopyPlace(directory, RECORDS.length - 1))) {
            assertThat(copy.seekable(compile(TWICE), forward(RECORDS))).isNull();
            assertThat(copy.said()).extracting(Message::severity, Message::text).containsExactly(tuple(
                    Severity.ERROR, "Template 'source' does more with its input than read it once, and its input, "
                                    + "read once in order, is more than 20 bytes, the most copied to a temporary "
                                    + "file for what seeks: it is not read"));
            assertThat(files(directory)).isEmpty();
        }
    }

    /// An input that says it is longer than the bound is refused before a byte is read.
    @Test
    void anInputKnownToBePastTheBoundIsRefusedUnread(@TempDir final Path directory) throws IOException {
        final StreamSource known = new StreamSource() {
            @Override
            public Access access() {
                return Access.FORWARD;
            }

            @Override
            public long length() {
                return RECORDS.length;
            }

            @Override
            public InputStream open(final long position) {
                throw new IllegalStateException("Read, though known to be too long");
            }
        };

        try (InputCopy copy = new InputCopy(new CopyPlace(directory, RECORDS.length - 1))) {
            assertThat(copy.seekable(compile(TWICE), known)).isNull();
            assertThat(copy.said()).extracting(Message::severity).containsExactly(Severity.ERROR);
            assertThat(files(directory)).isEmpty();
        }
    }

    /// With no temporary directory, an input that must be copied is not read.
    @Test
    void withNowhereToCopyToTheInputIsNotRead() {
        try (InputCopy copy = new InputCopy(null)) {
            assertThat(copy.seekable(compile(TWICE), forward(RECORDS))).isNull();
            assertThat(copy.said()).extracting(Message::severity, Message::text).containsExactly(tuple(
                    Severity.ERROR, "Template 'source' does more with its input than read it once, and its input, "
                                    + "read once in order, cannot be copied to a temporary file, as there is no "
                                    + "temporary directory: it is not read"));
        }
    }

    /// An input that fails part way is the input's failure, a FATAL in the run's own words, and what
    /// was copied of it is deleted at once.
    @Test
    void anInputThatFailsIsAFatalAndItsCopyDeleted(@TempDir final Path directory) throws IOException {
        final InputStream failing = new InputStream() {
            private boolean given;

            @Override
            public int read() throws IOException {
                throw new IOException("The input broke");
            }

            @Override
            public int read(final byte[] into, final int offset, final int length) throws IOException {
                if (given) {
                    throw new IOException("The input broke");
                }
                given = true;
                into[offset] = '{';
                return 1;
            }
        };

        try (InputCopy copy = new InputCopy(new CopyPlace(directory, 1024))) {
            assertThat(copy.seekable(compile(TWICE), StreamSource.forward(failing))).isNull();
            assertThat(copy.said()).extracting(Message::severity, Message::text).containsExactly(tuple(
                    Severity.FATAL, "Reading the input failed: java.io.IOException: The input broke"));
            assertThat(files(directory)).isEmpty();
        }
    }

    /// An input that will not open is the input's failure too.
    @Test
    void anInputThatWillNotOpenIsAFatal(@TempDir final Path directory) throws IOException {
        try (InputCopy copy = new InputCopy(new CopyPlace(directory, 1024))) {
            assertThat(copy.seekable(compile(TWICE), source(StreamSource.UNKNOWN, () -> {
                throw new IOException("The input is gone");
            }))).isNull();
            assertThat(copy.said()).extracting(Message::severity, Message::text).containsExactly(tuple(
                    Severity.FATAL, "Reading the input failed: java.io.IOException: The input is gone"));
            assertThat(files(directory)).isEmpty();
        }
    }

    /// An input that said how long it was and ends short of it is not whole, and is not run over,
    /// as the engine's own copy refused it.
    @Test
    void anInputEndingShortOfItsLengthIsNotCopied(@TempDir final Path directory) throws IOException {
        try (InputCopy copy = new InputCopy(new CopyPlace(directory, 1024))) {
            assertThat(copy.seekable(compile(TWICE), source(RECORDS.length + 1,
                    () -> new ByteArrayInputStream(RECORDS)))).isNull();
            assertThat(copy.said()).extracting(Message::severity, Message::text).containsExactly(tuple(
                    Severity.ERROR, "Template 'source' does more with its input than read it once, and its input, "
                                    + "read once in order, ended 21 bytes into it, short of its 22: it is not read"));
            assertThat(files(directory)).isEmpty();
        }
    }

    /// An input that says its length and gives it all is copied whole.
    @Test
    void anInputGivingTheLengthItSaidIsCopied(@TempDir final Path directory) throws IOException {
        try (InputCopy copy = new InputCopy(new CopyPlace(directory, 1024))) {
            final StreamSource copied = copy.seekable(compile(TWICE), source(RECORDS.length,
                    () -> new ByteArrayInputStream(RECORDS)));
            assertThat(copied.length()).isEqualTo(RECORDS.length);
            assertThat(copy.said()).extracting(Message::severity).containsExactly(Severity.INFO);
        }
    }

    /// An input exactly as long as the bound is copied.
    @Test
    void anInputAsLongAsTheBoundIsCopied(@TempDir final Path directory) throws IOException {
        try (InputCopy copy = new InputCopy(new CopyPlace(directory, RECORDS.length))) {
            assertThat(read(copy.seekable(compile(TWICE), forward(RECORDS)))).isEqualTo(RECORDS);
            assertThat(copy.said()).extracting(Message::severity).containsExactly(Severity.INFO);
        }
    }

    /// Past the bound, one byte past it is all that is read of the input, the rest never.
    @Test
    void anInputPastTheBoundIsReadOnlyOneBytePastIt(@TempDir final Path directory) throws IOException {
        final Counting input = new Counting(new byte[1000]);

        try (InputCopy copy = new InputCopy(new CopyPlace(directory, 9))) {
            assertThat(copy.seekable(compile(TWICE), StreamSource.forward(input))).isNull();
        }
        assertThat(input.read).isEqualTo(10);
    }

    /// A bound of nothing copies an empty input, and nothing more.
    @Test
    void aBoundOfNothingCopiesOnlyAnEmptyInput(@TempDir final Path directory) throws IOException {
        try (InputCopy copy = new InputCopy(new CopyPlace(directory, 0))) {
            assertThat(read(copy.seekable(compile(TWICE), forward(new byte[0])))).isEmpty();
            assertThat(copy.seekable(compile(TWICE), forward(new byte[]{'x'}))).isNull();
        }
    }

    /// The longest bound there is is no bound: what is left of it, and a byte past it, is summed
    /// only where that cannot wrap, which once asked the input for no bytes at a time, for ever.
    @Test
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void aBoundOfTheLongestThereIsIsNoBound(@TempDir final Path directory) throws IOException {
        try (InputCopy copy = new InputCopy(new CopyPlace(directory, Long.MAX_VALUE))) {
            assertThat(read(copy.seekable(compile(TWICE), forward(RECORDS)))).isEqualTo(RECORDS);
        }
    }

    /// A source that seeks but cannot say how long it is is read once in order, as the engine
    /// takes it, and so is copied, its length then known.
    @Test
    void aSourceThatSeeksWithoutALengthIsCopied(@TempDir final Path directory) throws IOException {
        final StreamSource unmeasured = new StreamSource() {
            @Override
            public Access access() {
                return Access.SEEKABLE;
            }

            @Override
            public long length() {
                return UNKNOWN;
            }

            @Override
            public InputStream open(final long position) {
                return new ByteArrayInputStream(RECORDS, (int) position, RECORDS.length - (int) position);
            }
        };

        try (InputCopy copy = new InputCopy(new CopyPlace(directory, 1024))) {
            final StreamSource copied = copy.seekable(compile(TWICE), unmeasured);

            assertThat(copied).isNotSameAs(unmeasured);
            assertThat(copied.length()).isEqualTo(RECORDS.length);
            assertThat(copy.said()).extracting(Message::severity).containsExactly(Severity.INFO);
        }
    }

    /// A temporary directory that is not there is an ERROR naming it, and the input is not read.
    @Test
    void aDirectoryThatIsNotThereIsAnError(@TempDir final Path directory) {
        final Path missing = directory.resolve("missing");

        try (InputCopy copy = new InputCopy(new CopyPlace(missing, 1024))) {
            assertThat(copy.seekable(compile(TWICE), forward(RECORDS))).isNull();
            assertThat(copy.said()).singleElement().satisfies(message -> {
                assertThat(message.severity()).isEqualTo(Severity.ERROR);
                assertThat(message.text()).contains("cannot be copied to a temporary file in " + missing);
            });
        }
    }

    /// A file that will not be deleted is a WARNING naming it, said once however often the copy is
    /// closed.
    @Test
    void aFileThatWillNotBeDeletedIsWarnedOfOnce(@TempDir final Path directory) throws IOException {
        // A directory that cannot be written to keeps its files, but not from the superuser
        Assumptions.assumeThat(System.getProperty("user.name")).isNotEqualTo("root");
        final InputCopy copy = new InputCopy(new CopyPlace(directory, 1024));
        copy.seekable(compile(TWICE), forward(RECORDS));
        copy.said();
        final Set<PosixFilePermission> was = Files.getPosixFilePermissions(directory);
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("r-x------"));
        try {
            copy.close();
            copy.close();
        } finally {
            Files.setPosixFilePermissions(directory, was);
        }

        assertThat(copy.said()).singleElement().satisfies(message -> {
            assertThat(message.severity()).isEqualTo(Severity.WARNING);
            assertThat(message.text()).startsWith("The temporary file " + directory);
        });
    }

    private static byte[] read(final StreamSource source) throws IOException {
        try (InputStream in = source.open(0)) {
            return in.readAllBytes();
        }
    }

    // A source read once in order that says the length given, opened as given
    private static StreamSource source(final long length, final Opening opening) {
        return new StreamSource() {
            @Override
            public Access access() {
                return Access.FORWARD;
            }

            @Override
            public long length() {
                return length;
            }

            @Override
            public InputStream open(final long position) {
                try {
                    return opening.open();
                } catch (final IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };
    }

    private static StreamSource forward(final byte[] bytes) {
        return StreamSource.forward(new ByteArrayInputStream(bytes));
    }

    private static CompiledProject compile(final String project) {
        return Shapeshifter.compile(ProjectReader.read(project), FunctionRegistry.EMPTY, InstalledFormats.REGISTRY);
    }

    private static List<Path> files(final Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.toList();
        }
    }

    /// An input read once in order that counts the bytes taken of it, every read going through
    /// the two counted here.
    private static final class Counting extends InputStream {

        private final byte[] bytes;
        private int at;
        private int read;

        private Counting(final byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public int read() {
            if (at == bytes.length) {
                return -1;
            }
            read++;
            return bytes[at++] & 0xFF;
        }

        @Override
        public int read(final byte[] into, final int offset, final int length) {
            if (length == 0) {
                return 0;
            }
            if (at == bytes.length) {
                return -1;
            }
            final int taken = Math.min(length, bytes.length - at);
            System.arraycopy(bytes, at, into, offset, taken);
            at += taken;
            read += taken;
            return taken;
        }
    }

    // How a test's source opens
    private interface Opening {

        /// The input opened.
        ///
        /// @return the input
        /// @throws IOException where it will not open
        InputStream open() throws IOException;
    }
}
