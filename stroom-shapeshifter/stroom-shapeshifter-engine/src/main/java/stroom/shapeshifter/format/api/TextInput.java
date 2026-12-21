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

package stroom.shapeshifter.format.api;

import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

/// A stream's text as UTF-8, read forward for a parser that reads UTF-8 (design 50 step 3d): its
/// own bytes where its text is UTF-8 already, and where it is in another encoding, a single-byte
/// one or UTF-16, decoded as it is read (design 42 X6), never held whole. Its records are counted
/// in what was decoded, which is why a reading of such text is placed nowhere in the input.
///
/// **What cannot be read** ends the bytes, those before it handed over, so the records before it
/// are read: the source ending short of the stream's length, as [UncheckedInput] says, or bytes
/// that are not text in the stream's encoding. [#problem] says which, in the words a stream held
/// whole said it in, and [#problemAt] says whether it is what a parser's fault at a place is: only
/// where the parser had read all the text, so a fault before the end is the parser's own. The
/// source's failures pass through unchecked, as [UncheckedInput]'s do.
public final class TextInput extends InputStream {

    private static final int CHUNK = 8192;

    private final UncheckedInput source;
    private final Encoding encoding;

    // Where the text is in another encoding: its bytes read, the characters they are, and those
    // as UTF-8 ready to hand over
    private final CharsetDecoder decoder;
    private final CharsetEncoder encoder;
    private final ByteBuffer read;
    private final CharBuffer chars;
    private final ByteBuffer utf8;
    private long handed;
    private boolean hungry = true;
    private boolean sourceEnded;
    private boolean ended;
    private String notText;

    private TextInput(final UncheckedInput source, final Encoding encoding) {
        this.source = source;
        this.encoding = encoding;
        if (encoding.decodesToUtf8()) {
            decoder = encoding.charset().newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            encoder = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            read = ByteBuffer.allocate(CHUNK).flip();
            chars = CharBuffer.allocate(CHUNK).flip();
            utf8 = ByteBuffer.allocate(CHUNK * 3).flip();
        } else {
            decoder = null;
            encoder = null;
            read = null;
            chars = null;
            utf8 = null;
        }
    }

    /// A stream's text, opened on it now, as [UncheckedInput#open] opens it.
    ///
    /// @param stream the stream, its text in the encoding it says
    /// @return the text as UTF-8, which closes the source when it is closed
    /// @throws IllegalStateException where the stream is read once and has passed its start
    public static TextInput open(final TypedValue.Stream stream) {
        return new TextInput(UncheckedInput.open(stream), stream.encoding());
    }

    /// A text format's records of a stream (design 50 steps 3b to 3d): a stream over memory whose
    /// text is UTF-8 read where it lies, by the opener, and any other read forward as UTF-8, its
    /// text decoded as it is read where it is in another encoding, over memory too. The source is
    /// opened now, so that it is this reading's from the start, and a stream read past its start
    /// is refused as one held whole is; a source that fails to read is the input's failure, which
    /// the parser must not take for the content's (design 50 §14, 1a).
    ///
    /// @param stream  the stream
    /// @param whole   what reads a stream over memory where it lies
    /// @param forward what reads the text forward
    /// @return the records; [Records#unreadable] where the stream has passed its start
    public static Records records(final TypedValue.Stream stream,
                                  final WholeStream.Opener whole,
                                  final Function<TextInput, Records> forward) {
        if (stream.source() instanceof StreamSource.Memory && !stream.encoding().decodesToUtf8()) {
            return WholeStream.open(stream, whole);
        }
        final TextInput input;
        try {
            input = open(stream);
        } catch (final IllegalStateException e) {
            return Records.unreadable("the content cannot be read: " + e.getMessage());
        }
        return forward.apply(input);
    }

    /// Why the text cannot be read past where it ended: the source ending short of the stream's
    /// length, or bytes that are not text in its encoding, once what lies before them is handed
    /// over.
    ///
    /// @return the problem, or null where the text has not ended, or ended whole
    public String problem() {
        final String shortfall = source.shortfall();
        if (shortfall != null) {
            return shortfall;
        }
        return ended && !utf8.hasRemaining() ? notText : null;
    }

    /// Why the text cannot be read, where a parser that has read to a place in it found a fault:
    /// the [#problem], where the place is where the text ended, as all of it had been read; else
    /// none, the fault the parser's own.
    ///
    /// @param at how many bytes of the UTF-8 the parser had read
    /// @return the problem, or null where the text has not ended, ended whole, or ended past `at`
    public String problemAt(final long at) {
        final String problem = problem();
        return problem != null && at >= handed ? problem : null;
    }

    /// Read a byte of the text as UTF-8.
    ///
    /// @return the byte, or -1 at its end
    /// @throws UncheckedIOException where the source fails to read
    @Override
    public int read() {
        final int b = decoder == null
                ? source.read()
                : ready() ? utf8.get() & 0xFF : -1;
        if (b >= 0) {
            handed++;
        }
        return b;
    }

    /// Read bytes of the text as UTF-8 into a buffer.
    ///
    /// @param buffer where they go
    /// @param offset where in it the first goes
    /// @param count  the most to read
    /// @return how many were read, or -1 at its end
    /// @throws UncheckedIOException where the source fails to read
    @Override
    public int read(final byte[] buffer, final int offset, final int count) {
        if (decoder == null) {
            final int n = source.read(buffer, offset, count);
            handed += Math.max(0, n);
            return n;
        }
        if (count == 0) {
            return 0;
        }
        if (!ready()) {
            return -1;
        }
        final int n = Math.min(count, utf8.remaining());
        utf8.get(buffer, offset, n);
        handed += n;
        return n;
    }

    /// Close the source.
    ///
    /// @throws UncheckedIOException where the source fails to close
    @Override
    public void close() {
        source.close();
    }

    // Whether there are bytes of UTF-8 to hand over: decoded from the source as they run out, until
    // the source ends or what it holds is not text in its encoding. The characters are encoded only
    // into an empty buffer three times their room, which holds them all, a character at most three
    // bytes of UTF-8 and a surrogate pair four for its two; but for the first of a pair whose second
    // is not yet decoded, which waits for it.
    private boolean ready() {
        while (!utf8.hasRemaining() && !ended) {
            if (hungry && !sourceEnded) {
                fill();
            }
            chars.compact();
            CoderResult result = decoder.decode(read, chars, sourceEnded);
            if (sourceEnded && result.isUnderflow()) {
                result = decoder.flush(chars);
            }
            chars.flip();
            utf8.clear();
            final CoderResult encoded = encoder.encode(chars, utf8, false);
            utf8.flip();
            hungry = result.isUnderflow();
            if (encoded.isError()) {
                // A character the decoder handed over that UTF-8 cannot hold, a surrogate alone,
                // which none of the JDK's decoders give: the text ends there, as at bytes that are
                // not text, rather than waiting on it for good
                notText = refusal(encoded);
                ended = true;
            } else if (result.isError()) {
                // What was decoded before the bytes is handed over, and then the text ends
                notText = refusal(result);
                ended = true;
            } else if (sourceEnded && result.isUnderflow()) {
                ended = true;
            }
        }
        return utf8.hasRemaining();
    }

    // More of the source's bytes, after those not yet decoded: the start of a character the last
    // read cut
    private void fill() {
        read.compact();
        final int n = source.read(read.array(), read.position(), read.remaining());
        if (n < 0) {
            sourceEnded = true;
        } else {
            read.position(read.position() + n);
        }
        read.flip();
    }

    // Bytes that are not text in the encoding, in the words a stream held whole said it in, when it
    // was decoded before it was read
    private String refusal(final CoderResult result) {
        try {
            result.throwException();
            return null;
        } catch (final CharacterCodingException e) {
            return "the content is not " + encoding.label() + " text: " + e.getMessage();
        }
    }
}
