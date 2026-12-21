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

package stroom.shapeshifter.regex;

/// The input encoding a pattern compiles against — the `E` of the language spec's §4
/// (design/01-regex-language.md): a pattern is authored as code points, and compilation lowers
/// every literal and class into the byte sequences `E` uses for them, so that matching
/// is bytes with no decode step.
///
/// The spec names three compiled-in shapes, and this type has all three: [Utf8], the default;
/// [Table], a 256-entry single-byte table; and [Raw], identity (design/19). The sealed
/// hierarchy is the enumeration of what the compiler can lower —
/// an encoding this library cannot compile is a type that does not exist here, which is the
/// same refusal-by-name the engine's charset resolution practises (E22), enforced by the
/// type system instead of a check.
///
/// This module is dependency-free, so this type is its own: callers with a richer encoding
/// vocabulary (the engine's `text.Encoding`) map onto it and keep the transcode-or-refuse
/// decision on their side of the seam.
public sealed interface Encoding {

    /// UTF-8 — the default.
    Encoding UTF_8 = new Utf8();

    /// RAW — each byte is its own code point; the mode for binary formats (01 §4.4).
    Encoding RAW = new Raw();

    /// The UTF-8 lowering: `Utf8.sequences` for classes, multi-byte literals as bytes.
    record Utf8() implements Encoding {

        @Override
        public String toString() {
            return "UTF_8";
        }
    }

    /// RAW: the identity single-byte encoding, bytes 0–255 as code points 0–255. Its lowering
    /// is exactly a table's with the identity map; what distinguishes it is dialect semantics
    /// (01 §4.4) — `u` is forced off, `\p` is a compile error — because under RAW
    /// bytes are not text and the Unicode vocabulary would be an answer about characters the
    /// input does not have.
    record Raw() implements Encoding {

        @Override
        public String toString() {
            return "RAW";
        }
    }

    /// A single-byte encoding: each byte is one character, given by a 256-entry table — the
    /// shape 01 §4.0 calls "compiled into the pattern", covering Latin-1, the Windows-125x
    /// family, ISO-8859-x, KOI8-R and the rest of the engine's single-byte vocabulary. Byte
    /// offsets are character offsets, so every span is directly a span of the source.
    ///
    /// Three rules the factory enforces rather than documents. The low half is identity —
    /// every encoding this shape is for is ASCII-compatible, and the engines' ASCII fast
    /// paths, line-anchor bytes and delimiter handling assume it. A high entry is either
    /// `-1` (the byte encodes nothing; under D38 it is matchable by nothing) or a
    /// non-ASCII, non-surrogate code point. And the mapping is injective, because encoding
    /// must be a function: one code point, one byte.
    ///
    /// @param name           the encoding's name, for messages and identity
    /// @param byteToCodePoint 256 entries, byte value to code point, `-1` for unmapped
    record Table(String name, int[] byteToCodePoint) implements Encoding {

        public Table {
            java.util.Objects.requireNonNull(name, "name");
            if (byteToCodePoint == null || byteToCodePoint.length != 256) {
                throw new IllegalArgumentException("a table encoding needs exactly 256 entries");
            }
            byteToCodePoint = byteToCodePoint.clone();
            final boolean[] seen = new boolean[0x110000];
            for (int b = 0; b < 256; b++) {
                final int codePoint = byteToCodePoint[b];
                if (b < 0x80) {
                    if (codePoint != b) {
                        throw new IllegalArgumentException(name + ": the low half must be "
                                + "identity, but byte 0x" + Integer.toHexString(b)
                                + " maps to 0x" + Integer.toHexString(codePoint));
                    }
                    seen[b] = true;
                    continue;
                }
                if (codePoint == -1) {
                    continue;
                }
                if (codePoint < 0x80 || codePoint > 0x10FFFF
                        || (codePoint >= 0xD800 && codePoint <= 0xDFFF)) {
                    throw new IllegalArgumentException(name + ": byte 0x"
                            + Integer.toHexString(b) + " maps to an impossible code point 0x"
                            + Integer.toHexString(codePoint));
                }
                if (seen[codePoint]) {
                    throw new IllegalArgumentException(name + ": two bytes map to 0x"
                            + Integer.toHexString(codePoint) + ", so encoding is not a function");
                }
                seen[codePoint] = true;
            }
        }

        @Override
        public int[] byteToCodePoint() {
            return byteToCodePoint.clone();
        }

        /// The code point byte `b` encodes, or -1: the uncloned read for hot callers.
        public int codePointOf(final int b) {
            return byteToCodePoint[b];
        }

        @Override
        public boolean equals(final Object other) {
            if (this == other) {
                return true;
            }
            return other instanceof final Table table
                   && name.equals(table.name)
                   && java.util.Arrays.equals(byteToCodePoint, table.byteToCodePoint);
        }

        @Override
        public int hashCode() {
            return name.hashCode() * 31 + java.util.Arrays.hashCode(byteToCodePoint);
        }

        @Override
        public String toString() {
            return name;
        }
    }
}
