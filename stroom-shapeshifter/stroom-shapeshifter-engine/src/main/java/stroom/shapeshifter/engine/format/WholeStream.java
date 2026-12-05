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

package stroom.shapeshifter.engine.format;

import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import java.io.UncheckedIOException;

/// A stream's bytes held whole, for a reader that reads them so (design 50 P1): Parquet, and JSON
/// and XML over memory where their text is UTF-8, which read any other stream forward (phase 3,
/// [TextInput]). A stream over memory is held already, and is handed on as the region of the array
/// it is over, never copied, so a reader that reads whole pays nothing for being opened on a
/// stream. Any other stream is read, up to [#LIMIT].
public final class WholeStream {

    /// The most a reader holds whole of a stream not over memory: 256 MiB, the bound design 42
    /// put on reading the input whole (ruling 5).
    public static final int LIMIT = 256 * 1024 * 1024;

    private WholeStream() {
    }

    /// Open a stream's records from its bytes held whole.
    ///
    /// @param stream the stream
    /// @param opener what opens the records on the bytes
    /// @return the records; [Records#unreadable] where the stream is longer than [#LIMIT], or its
    ///         source has been read past it or ends short of it
    /// @throws UncheckedIOException where the source fails to read: the input's failure, not the
    ///                              content's, which ends the run rather than being skipped
    public static Records open(final TypedValue.Stream stream, final Opener opener) {
        return open(stream, opener, LIMIT);
    }

    /// [#open(TypedValue.Stream, Opener)] with a limit of the caller's, so that a test can pass one.
    ///
    /// @param stream the stream
    /// @param opener what opens the records on the bytes
    /// @param limit  the most bytes to read of a stream not over memory
    /// @return the records
    /// @throws UncheckedIOException where the source fails to read
    static Records open(final TypedValue.Stream stream, final Opener opener, final int limit) {
        if (stream.source() instanceof final StreamSource.Memory memory) {
            final int from = memory.from() + (int) stream.start();
            final int to = stream.length() == StreamSource.UNKNOWN
                    ? memory.to()
                    : from + (int) stream.length();
            return opener.open(memory.array(), from, to);
        }
        final byte[] bytes;
        try {
            bytes = stream.read(limit);
        } catch (final IllegalStateException e) {
            return Records.unreadable("the content cannot be read: " + e.getMessage());
        }
        if (bytes == null) {
            return Records.unreadable("the content is more than " + limit + " bytes, the most a format reads whole");
        }
        return opener.open(bytes, 0, bytes.length);
    }

    /// Opens records on a region of an array.
    @FunctionalInterface
    public interface Opener {

        /// Open the records of a region.
        ///
        /// @param data the bytes, which the reader must not change
        /// @param from where the region starts in `data`: the stream's start, from which
        ///             [Records#start] and [Records#end] are counted
        /// @param to   where it ends, exclusive
        /// @return the region's records
        Records open(byte[] data, int from, int to);
    }
}
