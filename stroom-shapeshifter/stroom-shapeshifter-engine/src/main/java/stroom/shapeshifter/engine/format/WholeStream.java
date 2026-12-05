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

import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/// A stream's bytes held whole, for a reader that reads them so (design 50 P1): XML until it reads
/// as it goes (phase 3, step 3c), and JSON over memory or in an encoding decoded first (3d); JSON
/// reads any other stream forward (3b). A stream over memory is held already, and is handed on as the
/// region of the array it is over, never copied, so a reader that reads whole pays nothing for
/// being opened on a stream. Any other stream is read, up to [#LIMIT]. Opened as text, a stream
/// whose bytes are text in an encoding other than UTF-8 is decoded to UTF-8 first, which JSON's and
/// XML's readers read.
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

    /// Open a stream's records from its bytes held whole, as text a reader reads as UTF-8: a stream
    /// whose bytes are text in another encoding, a single-byte one or UTF-16, is decoded to UTF-8
    /// first (design 42 X6), as a source in it once was transcoded for a format's read, and its records
    /// are counted in what was decoded. A binary format opens with [#open(TypedValue.Stream, Opener)],
    /// its bytes as stored.
    ///
    /// @param stream the stream
    /// @param opener what opens the records on the UTF-8 bytes
    /// @return the records; [Records#unreadable] as [#open(TypedValue.Stream, Opener)] says, or
    ///         where the bytes are not text in the stream's encoding
    /// @throws UncheckedIOException where the source fails to read
    public static Records openText(final TypedValue.Stream stream, final Opener opener) {
        return stream.encoding().decodesToUtf8()
                ? decoded(stream, opener, LIMIT)
                : open(stream, opener, LIMIT);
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

    // A stream whose bytes are text in another encoding than UTF-8, a single-byte one or UTF-16,
    // decoded to UTF-8 for a reader that reads UTF-8 (design 42 X6), as a source in it was decoded
    // for a format's read; its records are counted in what was decoded
    private static Records decoded(final TypedValue.Stream stream, final Opener opener, final int limit) {
        final byte[] bytes;
        try {
            bytes = stream.read(limit);
        } catch (final IllegalStateException e) {
            return Records.unreadable("the content cannot be read: " + e.getMessage());
        }
        if (bytes == null) {
            return Records.unreadable("the content is more than " + limit + " bytes, the most a format reads whole");
        }
        final Encoding encoding = stream.encoding();
        final String text;
        try {
            text = encoding.charset().newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (final CharacterCodingException e) {
            return Records.unreadable("the content is not " + encoding.label() + " text: " + e.getMessage());
        }
        final byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        return opener.open(utf8, 0, utf8.length);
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
