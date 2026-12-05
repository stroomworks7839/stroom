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
import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Assumptions;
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
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A stream read once in order, copied to a temporary file for a reader that seeks (design 50 S4,
/// step 1d): copied and read, the bound met and passed, the files gone when the spill closes, a
/// run ended by an error included.
class TestSpill {

    /// What seeks, as the messages say it.
    private static final String SEEKS = "The parquet format seeks";

    private static final String TEXT = "0123456789";

    @TempDir
    private Path directory;

    private final MessageLog messages = new MessageLog(Instrument.NONE);

    @Test
    void aStreamThatSeeksIsHandedOnAsItIsAndNothingIsSaid() throws IOException {
        final TypedValue.Stream held = TypedValue.Stream.of(bytes(TEXT), 0, 10);

        try (Spill spill = new Spill(directory, 4, messages)) {
            assertThat(spill.seekable(held, SEEKS)).isSameAs(held);
        }
        assertThat(messages).isEmpty();
        assertThat(files()).isEmpty();
    }

    @Test
    void aStreamReadInOrderIsCopiedToAFileAndReadFromAnyPlace() throws IOException {
        try (Spill spill = new Spill(directory, 1000, messages)) {
            final TypedValue.Stream spilled = spill.seekable(forward(TEXT), SEEKS);

            assertThat(spilled.source().access()).isEqualTo(StreamSource.Access.SEEKABLE);
            assertThat(spilled.length()).isEqualTo(10);
            assertThat(read(spilled.slice(7, 3))).isEqualTo("789");
            assertThat(read(spilled.slice(0, 4))).isEqualTo("0123");
            assertThat(files()).hasSize(1);
        }
        assertThat(messages).containsExactly(new Message(Severity.INFO, "The parquet format seeks, and its input is "
                + "read once in order: 10 bytes were copied to a temporary file for it"));
    }

    @Test
    void aSliceOfAStreamReadInOrderIsCopiedAloneAndKeepsItsEncoding() throws IOException {
        final TypedValue.Stream slice = forward(TEXT).slice(3, 4).in(Encoding.UTF_16LE);

        try (Spill spill = new Spill(directory, 1000, messages)) {
            final TypedValue.Stream spilled = spill.seekable(slice, SEEKS);

            assertThat(read(spilled)).isEqualTo("3456");
            assertThat(spilled.encoding()).isEqualTo(Encoding.UTF_16LE);
        }
    }

    @Test
    void theBoundMetIsCopied() throws IOException {
        try (Spill spill = new Spill(directory, 10, messages)) {
            assertThat(read(spill.seekable(forward(TEXT), SEEKS))).isEqualTo(TEXT);
        }
        assertThat(messages).extracting(Message::severity).containsExactly(Severity.INFO);
    }

    @Test
    void theBoundPassedIsAnErrorTheStreamIsNotReadAndNoFileIsLeft() throws IOException {
        final Counting input = new Counting(bytes(TEXT + TEXT + TEXT));

        try (Spill spill = new Spill(directory, 9, messages)) {
            assertThat(spill.seekable(TypedValue.Stream.over(StreamSource.forward(input)), SEEKS)).isNull();
            assertThat(files()).isEmpty();
        }
        assertThat(messages).containsExactly(new Message(Severity.ERROR, "The parquet format seeks, and its input, "
                + "read once in order, is more than 9 bytes, the most copied to a temporary file for what seeks: "
                + "it is not read"));
        // One byte past the bound says it is passed, and the rest is never read
        assertThat(input.read).isEqualTo(10);
    }

    @Test
    void aBoundOfNothingCopiesOnlyAnEmptyStream() throws IOException {
        try (Spill spill = new Spill(directory, 0, messages)) {
            assertThat(read(spill.seekable(forward(""), SEEKS))).isEmpty();
            assertThat(spill.seekable(forward("x"), SEEKS)).isNull();
        }
        assertThatThrownBy(() -> new Spill(directory, -1, messages)).isInstanceOf(IllegalArgumentException.class);
    }

    // Summed past a long's range, the bound once asked the input for no bytes at a time, for ever
    @Test
    @Timeout(10)
    void aBoundOfTheLongestThereIsIsNoBound() throws IOException {
        try (Spill spill = new Spill(directory, Long.MAX_VALUE, messages)) {
            assertThat(read(spill.seekable(forward(TEXT), SEEKS))).isEqualTo(TEXT);
        }
        assertThat(messages).extracting(Message::severity).containsExactly(Severity.INFO);
    }

    @Test
    void aStreamKnownToPassTheBoundIsRefusedWithNothingRead() throws IOException {
        final Counting input = new Counting(bytes(TEXT));

        try (Spill spill = new Spill(directory, 3, messages)) {
            assertThat(spill.seekable(TypedValue.Stream.over(StreamSource.forward(input)).slice(0, 5), SEEKS))
                    .isNull();
        }
        assertThat(input.read).isZero();
        assertThat(messages).extracting(Message::severity).containsExactly(Severity.ERROR);
    }

    @Test
    void aStreamThatEndsShortOfItsLengthIsAnErrorAndNoFileIsLeft() throws IOException {
        try (Spill spill = new Spill(directory, 1000, messages)) {
            assertThat(spill.seekable(forward("01234").slice(0, 8), SEEKS)).isNull();
            assertThat(files()).isEmpty();
        }
        assertThat(messages).containsExactly(new Message(Severity.ERROR, "The parquet format seeks, and its input, "
                + "read once in order, ended 5 bytes into it, short of its 8: it is not read"));
    }

    @Test
    void aSourceThatSeeksButDoesNotKnowItsLengthIsCopied() throws IOException {
        final StreamSource unknown = new StreamSource() {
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
                return new ByteArrayInputStream(bytes(TEXT), (int) position, TEXT.length() - (int) position);
            }
        };

        try (Spill spill = new Spill(directory, 1000, messages)) {
            final TypedValue.Stream spilled = spill.seekable(TypedValue.Stream.over(unknown), SEEKS);

            assertThat(spilled.length()).isEqualTo(10);
            assertThat(read(spilled.slice(4, 2))).isEqualTo("45");
        }
        assertThat(messages).extracting(Message::severity).containsExactly(Severity.INFO);
    }

    @Test
    void everyFileIsGoneWhenTheSpillCloses() throws IOException {
        final Spill spill = new Spill(directory, 1000, messages);
        spill.seekable(forward(TEXT), SEEKS);
        spill.seekable(forward(TEXT), SEEKS);
        assertThat(files()).hasSize(2);

        spill.close();

        assertThat(files()).isEmpty();
        spill.close();
        assertThat(messages).extracting(Message::severity).containsExactly(Severity.INFO, Severity.INFO);
    }

    @Test
    void aFileThatWillNotBeDeletedIsWarnedOfOnce() throws IOException {
        // A directory that cannot be written to keeps its files, but not from the superuser
        Assumptions.assumeFalse("root".equals(System.getProperty("user.name")));
        final Spill spill = new Spill(directory, 1000, messages);
        spill.seekable(forward(TEXT), SEEKS);
        final Set<PosixFilePermission> was = Files.getPosixFilePermissions(directory);
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("r-x------"));
        try {
            spill.close();
            spill.close();
        } finally {
            Files.setPosixFilePermissions(directory, was);
        }

        assertThat(messages).extracting(Message::severity).containsExactly(Severity.INFO, Severity.WARNING);
        assertThat(messages.get(1).text()).startsWith("The temporary file " + directory);
    }

    @Test
    void aRunEndedByAnErrorAfterACopyLeavesNoFile() throws IOException {
        assertThatThrownBy(() -> {
            try (Spill spill = new Spill(directory, 1000, messages)) {
                spill.seekable(forward(TEXT), SEEKS);
                assertThat(files()).hasSize(1);
                throw new AbortRun();
            }
        }).isInstanceOf(AbortRun.class);

        assertThat(files()).isEmpty();
    }

    @Test
    void anInputThatFailsPartWayIsTheInputsFailureAndItsCopyIsGoneWhenTheSpillCloses() throws IOException {
        // Five bytes, then a failure
        final InputStream failing = new InputStream() {
            private boolean given;

            @Override
            public int read() {
                throw new UnsupportedOperationException();
            }

            @Override
            public int read(final byte[] buffer, final int offset, final int length) throws IOException {
                if (given) {
                    throw new IOException("the disk went away");
                }
                given = true;
                System.arraycopy(bytes("xxxxx"), 0, buffer, offset, 5);
                return 5;
            }
        };

        try (Spill spill = new Spill(directory, 1000, messages)) {
            assertThatThrownBy(() -> spill.seekable(TypedValue.Stream.over(StreamSource.forward(failing)), SEEKS))
                    .isInstanceOf(UncheckedIOException.class)
                    .hasMessageContaining("the disk went away");
            assertThat(files()).hasSize(1);
        }
        assertThat(files()).isEmpty();
        assertThat(messages).isEmpty();
    }

    @Test
    void aDirectoryThatIsNotThereIsAnErrorAndTheStreamIsNotRead() throws IOException {
        final Path missing = directory.resolve("missing");

        try (Spill spill = new Spill(missing, 1000, messages)) {
            assertThat(spill.seekable(forward(TEXT), SEEKS)).isNull();
        }
        assertThat(messages).singleElement().satisfies(message -> {
            assertThat(message.severity()).isEqualTo(Severity.ERROR);
            assertThat(message.text()).startsWith("The parquet format seeks, and its input, read once in order, "
                                                  + "cannot be copied to a temporary file in " + missing);
        });
    }

    private List<Path> files() throws IOException {
        try (Stream<Path> listed = Files.list(directory)) {
            return listed.toList();
        }
    }

    private static TypedValue.Stream forward(final String text) {
        return TypedValue.Stream.over(StreamSource.forward(new ByteArrayInputStream(bytes(text))));
    }

    private static String read(final TypedValue.Stream stream) throws IOException {
        try (InputStream in = stream.open()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /// An input that counts the bytes read from it.
    private static final class Counting extends ByteArrayInputStream {

        private int read;

        private Counting(final byte[] bytes) {
            super(bytes);
        }

        @Override
        public synchronized int read(final byte[] buffer, final int offset, final int length) {
            final int n = super.read(buffer, offset, length);
            if (n > 0) {
                read += n;
            }
            return n;
        }
    }
}
