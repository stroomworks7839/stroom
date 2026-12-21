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
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.RootPlan;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.StreamSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/// The input a run is handed, copied to a file where the project seeks in it and it can be read
/// only once, in order (design 51 M1, step 1b).
///
/// Whether a project seeks is the compile's to say ([CompiledProject#seeks()]); whether the input
/// can be sought in is the source's. Where both are so, nothing is copied: a stored part is read
/// where it lies. Where the project seeks and the input cannot be sought in, a reader element's
/// characters, a filter's image, a record read in order, the input is copied to a temporary file
/// in the place Stroom gives, up to its bound, and the run is handed the file. The copy is said
/// with an INFO in Stroom's words: the engine copies nothing, and refuses a project that seeks over
/// an input that does not (design 51 M1). An input that cannot be copied is an ERROR, and is not
/// read.
///
/// The copy holds the input's bytes as they are. Characters a reader element decoded reach the
/// parser encoded as UTF-8, and the project is compiled for UTF-8 to read them, whatever its
/// configuration declares (design 50's fault A); copied, they are the same bytes, read the same
/// way (M25).
///
/// The file is deleted when the copy closes, which the caller does however the run ends.
final class InputCopy implements AutoCloseable {

    /// How much is copied at a time.
    private static final int CHUNK = 64 * 1024;

    private final CopyPlace place;
    private final List<Message> said = new ArrayList<>();
    private Path file;

    /// A copy for one run.
    ///
    /// @param place where the temporary file is made, and the most copied to it; null where Stroom
    ///              has no temporary directory
    InputCopy(final CopyPlace place) {
        this.place = place;
    }

    /// The source a run of the project reads: the input itself, where the project reads it once in
    /// order or the input can be sought in already; otherwise the input copied to a temporary
    /// file, which an INFO says.
    ///
    /// @param compiled the project, which says whether it seeks
    /// @param input    the input, as it reaches the parser
    /// @return the source to run over; null where the input could not be copied, which an ERROR
    ///         says, or failed as it was read, which a FATAL says as a run says it; the run is then
    ///         not to be made
    StreamSource seekable(final CompiledProject compiled, final StreamSource input) {
        final Optional<RootPlan.Seek> seek = compiled.seeks();
        if (seek.isEmpty()
            || (input.access() == StreamSource.Access.SEEKABLE && input.length() != StreamSource.UNKNOWN)) {
            return input;
        }
        final String needs = seek.get().reason();
        if (place == null) {
            refuse("cannot be copied to a temporary file, as there is no temporary directory", needs);
            return null;
        }
        // Known to be too long without a byte copied
        if (input.length() != StreamSource.UNKNOWN && input.length() > place.bound()) {
            refuse(tooLong(), needs);
            return null;
        }
        try {
            file = Files.createTempFile(place.directory(), "shapeshifter-input-", ".tmp");
        } catch (final IOException e) {
            refuse(cannotCopy(e), needs);
            return null;
        }
        final long copied;
        try (InputStream in = input.open(0); OutputStream out = Files.newOutputStream(file)) {
            copied = copy(in, out);
        } catch (final UncheckedIOException e) {
            // The input failed to open or to be read, not the copy: said in the run's own words
            delete();
            said.add(new Message(Severity.FATAL, "Reading the input failed: " + e.getCause()));
            return null;
        } catch (final IOException e) {
            delete();
            refuse(cannotCopy(e), needs);
            return null;
        }
        if (copied > place.bound()) {
            delete();
            refuse(tooLong(), needs);
            return null;
        }
        // An input that said how long it was and ended short of it is not whole
        if (input.length() != StreamSource.UNKNOWN && copied < input.length()) {
            delete();
            refuse("ended " + copied + " bytes into it, short of its " + input.length(), needs);
            return null;
        }
        said.add(new Message(Severity.INFO, needs + ", and its input is read once in order: Stroom copied "
                                            + copied + " bytes of it to a temporary file"));
        // Its length the count copied, which nothing need read the file to know
        return new StreamSource.File(file, copied);
    }

    /// What the copy has said since it was last asked, in order: the copy or the refusal, and a
    /// file that could not be deleted.
    ///
    /// @return the messages, which are not given again
    List<Message> said() {
        final List<Message> messages = List.copyOf(said);
        said.clear();
        return messages;
    }

    /// Delete the file, where one was made. A file that cannot be deleted is a WARNING naming it.
    @Override
    public void close() {
        delete();
    }

    // Copies up to one byte past the bound, so that an input longer than it is known without
    // reading the rest. A read that fails is the input's failure, thrown unchecked to be told
    // apart; a write that fails is the copy's.
    private long copy(final InputStream in, final OutputStream out) throws IOException {
        final byte[] buffer = new byte[CHUNK];
        long copied = 0;
        while (copied <= place.bound()) {
            // What is left of the bound, and one byte past it: summed only where that cannot wrap
            final long room = place.bound() - copied;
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
        return "is more than " + place.bound() + " bytes, the most copied to a temporary file for what seeks";
    }

    private String cannotCopy(final IOException e) {
        return "cannot be copied to a temporary file in " + place.directory() + ": " + e;
    }

    private void refuse(final String why, final String needs) {
        said.add(new Message(Severity.ERROR, needs + ", and its input, read once in order, " + why
                                             + ": it is not read"));
    }

    // Tried once: a file that will not go is warned of here, and not again
    private void delete() {
        if (file == null) {
            return;
        }
        final Path deleting = file;
        file = null;
        try {
            Files.deleteIfExists(deleting);
        } catch (final IOException e) {
            said.add(new Message(Severity.WARNING, "The temporary file " + deleting + " could not be deleted: "
                                                   + e));
        }
    }
}
