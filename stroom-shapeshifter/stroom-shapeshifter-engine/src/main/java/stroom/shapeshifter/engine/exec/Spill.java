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
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/// A run's streams copied to temporary files for what must seek in them (design 50 S4): a reader
/// that must seek, Parquet's, or a stream root that captures its input or reads it more than once
/// (Q-S1), cannot be handed a stream read once in order, so the stream is copied to a file in a
/// directory, up to a bound, and what seeks is handed the file. The copy is
/// said with an INFO; a stream longer than the bound is an ERROR, and is not read. Every file is
/// deleted when the spill closes, which the run does however it ends.
///
/// Built in phase 1 and tested directly (P3), and handed its streams from phase 3 (step 3e): a
/// stream root's input where it must seek, and a stream read once handed to Parquet.
final class Spill implements AutoCloseable {

    /// How much is copied at a time.
    private static final int CHUNK = 64 * 1024;

    private final Path directory;
    private final long bound;
    private final MessageLog messages;
    /// The files made and not yet deleted.
    private final List<Path> files = new ArrayList<>();

    /// A spill for one run, to a place.
    ///
    /// @param place    where the temporary files are made, and the most copied of one stream
    /// @param messages the run's messages, which the copies and refusals join
    Spill(final SpillPlace place, final MessageLog messages) {
        this(place.directory(), place.bound(), messages);
    }

    /// A spill for one run.
    ///
    /// @param directory where the temporary files are made, which must exist
    /// @param bound     the most bytes copied of one stream
    /// @param messages  the run's messages, which the copies and refusals join
    /// @throws IllegalArgumentException where the bound is negative
    Spill(final Path directory, final long bound, final MessageLog messages) {
        if (bound < 0) {
            throw new IllegalArgumentException("A spill's bound is a count of bytes, not " + bound);
        }
        this.directory = Objects.requireNonNull(directory, "directory");
        this.bound = bound;
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    /// A stream a reader can seek in: the stream itself where its source seeks and its length is
    /// known, and otherwise its bytes copied to a temporary file, which an INFO says.
    ///
    /// @param stream the stream
    /// @param needs  what must seek in it, as the messages say it: `The parquet format seeks`, or a
    ///               document template that captures its input
    /// @return the stream, seekable and of known length; null where it holds more than the bound,
    ///         ends short of a length it knows, or cannot be copied, which an ERROR says
    /// @throws UncheckedIOException  where the stream's source cannot be read, which is the
    ///                               input failing, not the spill
    /// @throws IllegalStateException where the stream's source has been read past its start
    TypedValue.Stream seekable(final TypedValue.Stream stream, final String needs) {
        final long length = stream.length();
        if (stream.source().access() == StreamSource.Access.SEEKABLE && length != StreamSource.UNKNOWN) {
            return stream;
        }
        // Known to be too long without a byte copied
        if (length != StreamSource.UNKNOWN && length > bound) {
            refuse(tooLong(), needs);
            return null;
        }
        final Path file;
        try {
            file = Files.createTempFile(directory, "shapeshifter-spill-", ".tmp");
        } catch (final IOException e) {
            refuse("cannot be copied to a temporary file in " + directory + ": " + e, needs);
            return null;
        }
        // Kept before a byte is copied, so that a copy the input ends part way is deleted too
        files.add(file);
        final long copied;
        try (InputStream in = stream.open(); OutputStream out = Files.newOutputStream(file)) {
            copied = copy(in, out);
        } catch (final IOException e) {
            delete(file);
            refuse("cannot be copied to a temporary file in " + directory + ": " + e, needs);
            return null;
        }
        if (copied > bound) {
            delete(file);
            refuse(tooLong(), needs);
            return null;
        }
        if (length != StreamSource.UNKNOWN && copied < length) {
            delete(file);
            refuse("ended " + copied + " bytes into it, short of its " + length, needs);
            return null;
        }
        messages.add(new Message(Severity.INFO, needs + ", and its input is read once in order: " + copied
                                                + " bytes were copied to a temporary file for it"));
        // Its length the count copied, which nothing need read the file to know
        return TypedValue.Stream.over(new StreamSource.File(file, copied)).in(stream.encoding());
    }

    /// Delete every file the spill made and has not tried to already. A file that cannot be
    /// deleted is a WARNING naming it, once.
    @Override
    public void close() {
        for (final Path file : List.copyOf(files)) {
            delete(file);
        }
    }

    // Copies up to one byte past the bound, so that a stream longer than it is known without
    // reading the rest. A read that fails is the input's failure, thrown on as it is; a write that
    // fails is the spill's.
    private long copy(final InputStream in, final OutputStream out) throws IOException {
        final byte[] buffer = new byte[CHUNK];
        long copied = 0;
        while (copied <= bound) {
            // What is left of the bound, and one byte past it: summed only where that cannot wrap
            final long room = bound - copied;
            final int want = room < buffer.length
                    ? (int) room + 1
                    : buffer.length;
            final int read;
            try {
                read = in.read(buffer, 0, want);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
            if (read < 0) {
                break;
            }
            out.write(buffer, 0, read);
            copied += read;
        }
        return copied;
    }

    private String tooLong() {
        return "is more than " + bound + " bytes, the most copied to a temporary file for what seeks";
    }

    private void refuse(final String why, final String needs) {
        messages.add(new Message(Severity.ERROR, needs + ", and its input, read once in order, " + why
                                                 + ": it is not read"));
    }

    // Tried once: a file that will not go is warned of here, and not again when the spill closes
    private void delete(final Path file) {
        files.remove(file);
        try {
            Files.deleteIfExists(file);
        } catch (final IOException e) {
            messages.add(new Message(Severity.WARNING, "The temporary file " + file + " could not be deleted: "
                                                       + e));
        }
    }
}
