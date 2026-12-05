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

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/// A stream's reader for a parser that reads it forward (design 50 step 3b), which says what a
/// parser cannot: whether a failure is the source's, and whether the stream ended short.
///
/// **Failures unchecked.** A parser catches what its source throws and calls it its own, as
/// Jackson calls a prefix it cannot decode an I/O failure too: where the source failing to read
/// is the input's failure, not the content's (§14, 1a), it must pass through the parser untouched,
/// to end the run rather than be skipped as a record that cannot be read. An unchecked exception
/// does.
///
/// **Ending short.** A stream that knows its length and whose source ends before it is content
/// that cannot be read, as [TypedValue.Stream#read] refuses it when the stream is held whole; a
/// parser sees only the end. The bytes handed over are counted, and [#shortfall] says so.
public final class UncheckedInput extends InputStream {

    private final InputStream source;
    private final long length;
    private long handed;
    private boolean ended;

    private UncheckedInput(final InputStream source, final long length) {
        this.source = source;
        this.length = length;
    }

    /// A reader of a stream, opened on it now, so that a stream read in order that has been read
    /// past its start is known before any record is asked for.
    ///
    /// @param stream the stream
    /// @return the reader, which closes the source when it is closed
    /// @throws IllegalStateException where the stream is read once and has passed its start
    public static UncheckedInput open(final TypedValue.Stream stream) {
        return new UncheckedInput(stream.open(), stream.length());
    }

    /// Why the stream cannot be read, where its source ended short of the length it knows.
    ///
    /// @return the problem, as a stream held whole would give it, or null where the source has not
    ///         ended, the stream's length is unknown, or the source held all of it
    public String shortfall() {
        return ended && length != StreamSource.UNKNOWN && handed < length
                ? "the content cannot be read: The stream's source ended " + handed + " bytes into it, short of its "
                  + length
                : null;
    }

    /// Read a byte of the source.
    ///
    /// @return the byte, or -1 at the end
    /// @throws UncheckedIOException where the source fails to read
    @Override
    public int read() {
        try {
            final int b = source.read();
            count(b < 0 ? -1 : 1);
            return b;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /// Read bytes of the source into a buffer.
    ///
    /// @param buffer where they go
    /// @param offset where in it the first goes
    /// @param count  the most to read
    /// @return how many were read, or -1 at the end
    /// @throws UncheckedIOException where the source fails to read
    @Override
    public int read(final byte[] buffer, final int offset, final int count) {
        try {
            final int n = source.read(buffer, offset, count);
            count(n);
            return n;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /// Close the source.
    ///
    /// @throws UncheckedIOException where the source fails to close
    @Override
    public void close() {
        try {
            source.close();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void count(final int n) {
        if (n < 0) {
            ended = true;
        } else {
            handed += n;
        }
    }
}
