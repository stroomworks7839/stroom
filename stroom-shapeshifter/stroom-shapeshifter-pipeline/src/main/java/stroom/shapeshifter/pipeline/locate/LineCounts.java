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

package stroom.shapeshifter.pipeline.locate;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;

/// How a [LineIndex] counts: where a counting has got ([Count]), how the bytes of the offsets'
/// space make characters ([Characters]: UTF-8, a byte a character, or decoded), and the step taken
/// for each byte. Every byte of a run's input is counted through here, so these stay together, and
/// apart from the index's bookkeeping.
final class LineCounts {

    private LineCounts() {
    }

    /// One byte counted, and the count moved past it: the step the index takes for every byte
    /// it first reads, kept beside the counts and strategies it calls into.
    ///
    /// @param count what is counted on
    /// @param b     the byte
    static void step(final Count count, final byte b) {
        count.characters.step(count, b);
        count.offset++;
    }

    // The newlines among the bytes added to the count's line, and where the last is, or one before
    // `from` where there is none. A newline is one byte, and no other byte is one, in the
    // encodings that count a span at a time.
    private static int newlines(final Count count, final byte[] bytes, final int from, final int to) {
        int lastNewline = from - 1;
        int newlines = 0;
        for (int i = from; i < to; i++) {
            if (bytes[i] == '\n') {
                newlines++;
                lastNewline = i;
            }
        }
        count.line += newlines;
        return lastNewline;
    }

    /// Where a counting has got: an offset, the zero-based line and column it is at, and how its
    /// bytes make characters.
    static final class Count {

        long offset;
        long line;
        long column;
        final Characters characters;

        Count(final long offset, final long line, final long column, final Characters characters) {
            this.offset = offset;
            this.line = line;
            this.column = column;
            this.characters = characters;
        }
    }

    /// How the bytes of the offsets' space make characters, moving a count's line and column.
    interface Characters {

        /// Whether a count may start at the byte: a checkpoint is made only where one can.
        boolean startsBefore(byte b);

        /// One byte counted: a newline ends the line, a character finished moves the column.
        void step(Count count, byte b);

        /// Bytes counted, the count's offset moved past them.
        ///
        /// @param count what is counted on
        /// @param bytes the bytes
        /// @param from  the first
        /// @param to    past the last
        default void span(final Count count, final byte[] bytes, final int from, final int to) {
            for (int i = from; i < to; i++) {
                // This step, the characters', moves no offset; the index's own moves it as well
                step(count, bytes[i]);
                count.offset++;
            }
        }

        /// The characters for a count starting where none has been counted yet.
        Characters fresh();

        /// The characters for a count starting again where this one has got, or null where one
        /// cannot: in the middle of a character a decoder holds, or in a shifted encoding's state.
        Characters restart();
    }

    /// UTF-8, a character a byte that does not continue one: a newline is a byte, and nothing of
    /// a count is kept between bytes.
    enum Utf8 implements Characters {
        INSTANCE;

        @Override
        public boolean startsBefore(final byte b) {
            return (b & 0xC0) != 0x80;
        }

        @Override
        public void step(final Count count, final byte b) {
            if (b == '\n') {
                count.line++;
                count.column = 0;
            } else if ((b & 0xC0) != 0x80) {
                count.column++;
            }
        }

        // The newlines first, in one pass with nothing else in it, then the characters of the
        // last line's tail: a column is moved only by what follows the last newline
        @Override
        public void span(final Count count, final byte[] bytes, final int from, final int to) {
            final int lastNewline = newlines(count, bytes, from, to);
            int characters = 0;
            for (int i = lastNewline + 1; i < to; i++) {
                if ((bytes[i] & 0xC0) != 0x80) {
                    characters++;
                }
            }
            count.column = lastNewline >= from
                    ? characters
                    : count.column + characters;
            count.offset += to - from;
        }

        @Override
        public Characters fresh() {
            return this;
        }

        @Override
        public Characters restart() {
            return this;
        }
    }

    /// A byte a character.
    enum Bytes implements Characters {
        INSTANCE;

        @Override
        public boolean startsBefore(final byte b) {
            return true;
        }

        @Override
        public void step(final Count count, final byte b) {
            if (b == '\n') {
                count.line++;
                count.column = 0;
            } else {
                count.column++;
            }
        }

        @Override
        public void span(final Count count, final byte[] bytes, final int from, final int to) {
            final int lastNewline = newlines(count, bytes, from, to);
            count.column = lastNewline >= from
                    ? to - lastNewline - 1
                    : count.column + to - from;
            count.offset += to - from;
        }

        @Override
        public Characters fresh() {
            return this;
        }

        @Override
        public Characters restart() {
            return this;
        }
    }

    /// Bytes as stored in a charset of more than one byte a character, decoded a byte at a time:
    /// slow, and only for a stream root over such a charset, which the engine reads as stored. A
    /// count starts again with a fresh decoder between characters, except in a charset that shifts
    /// (ISO-2022-JP), whose state is known only at a line's start, where it is back in ASCII.
    static final class Decoded implements Characters {

        private final Charset charset;
        private final boolean shifts;
        private final CharsetDecoder decoder;
        private final ByteBuffer pending = ByteBuffer.allocate(16);
        private final CharBuffer out = CharBuffer.allocate(4);
        private boolean lineStart = true;

        Decoded(final Charset charset) {
            this.charset = charset;
            this.shifts = charset.name().startsWith("ISO-2022");
            this.decoder = charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE);
        }

        @Override
        public boolean startsBefore(final byte b) {
            return pending.position() == 0 && (!shifts || lineStart);
        }

        @Override
        public void step(final Count count, final byte b) {
            pending.put(b).flip();
            out.clear();
            decoder.decode(pending, out, false);
            pending.compact();
            out.flip();
            lineStart = false;
            while (out.hasRemaining()) {
                final char c = out.get();
                if (c == '\n') {
                    count.line++;
                    count.column = 0;
                    lineStart = true;
                } else if (!Character.isLowSurrogate(c)) {
                    count.column++;
                }
            }
        }

        @Override
        public Characters fresh() {
            return new Decoded(charset);
        }

        @Override
        public Characters restart() {
            return pending.position() == 0 && (!shifts || lineStart)
                    ? new Decoded(charset)
                    : null;
        }
    }
}
