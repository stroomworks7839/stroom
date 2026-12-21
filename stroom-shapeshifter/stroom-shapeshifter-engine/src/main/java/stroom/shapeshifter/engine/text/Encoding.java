/*
 * Copyright 2016-2026 Crown Copyright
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

package stroom.shapeshifter.engine.text;

import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/// How the bytes of an input are meant to be read as text.
///
/// The engine matches bytes, not characters (D13), so an encoding matters at exactly two
/// boundaries: turning a configuration's delimiters into bytes to look for, and turning a
/// captured value into what a sink declares it accepts at the write (design 25). In between, a
/// value carries its own tag and nothing else needs to know.
///
/// Three encodings are handled here rather than by the JDK, because each has a definition
/// simpler than a lookup table. [#LATIN_1] and [#RAW] map every byte to the code point
/// of the same number — so a `raw` capture written to a `raw` sink is the bytes it
/// matched, and a text function on it sees one character per byte (design 25).
/// [#ASCII] is the same for the low half and a replacement character above it.
///
/// [#AUTO] is not an encoding; it is an instruction to look at the input's byte-order
/// mark and, failing that, to assume UTF-8.
public enum Encoding {

    /// UTF-8. The default, and the tag of every literal, composite and function result.
    UTF_8("utf-8", "UTF-8"),
    /// UTF-16, least significant byte first.
    UTF_16LE("utf-16le", "UTF-16LE"),
    /// UTF-16, most significant byte first.
    UTF_16BE("utf-16be", "UTF-16BE"),

    /// ISO-8859-1. Every byte is the code point of the same number.
    LATIN_1("iso-8859-1", "ISO-8859-1"),
    /// Windows-1252 — Latin-1 plus a euro sign and typographic quotes where Latin-1 has controls.
    WINDOWS_1252("windows-1252", "windows-1252"),
    /// ISO-8859-15 — Latin-1 with a euro sign.
    ISO_8859_15("iso-8859-15", "ISO-8859-15"),

    /// ISO-8859-2 — Central European.
    ISO_8859_2("iso-8859-2", "ISO-8859-2"),
    /// Windows-1250 — Central European.
    WINDOWS_1250("windows-1250", "windows-1250"),
    /// ISO-8859-5 — Cyrillic.
    ISO_8859_5("iso-8859-5", "ISO-8859-5"),
    /// Windows-1251 — Cyrillic.
    WINDOWS_1251("windows-1251", "windows-1251"),
    /// KOI8-R — Russian.
    KOI8_R("koi8-r", "KOI8-R"),
    /// ISO-8859-7 — Greek.
    ISO_8859_7("iso-8859-7", "ISO-8859-7"),
    /// Windows-1253 — Greek.
    WINDOWS_1253("windows-1253", "windows-1253"),
    /// ISO-8859-9 — Turkish.
    ISO_8859_9("iso-8859-9", "ISO-8859-9"),
    /// Windows-1254 — Turkish.
    WINDOWS_1254("windows-1254", "windows-1254"),

    /// ISO-8859-6 — Arabic.
    ISO_8859_6("iso-8859-6", "ISO-8859-6"),
    /// Windows-1256 — Arabic.
    WINDOWS_1256("windows-1256", "windows-1256"),
    /// ISO-8859-8 — Hebrew.
    ISO_8859_8("iso-8859-8", "ISO-8859-8"),
    /// Windows-1255 — Hebrew.
    WINDOWS_1255("windows-1255", "windows-1255"),

    /// Shift JIS — Japanese.
    SHIFT_JIS("shift_jis", "Shift_JIS"),
    /// EUC-JP — Japanese.
    EUC_JP("euc-jp", "EUC-JP"),
    /// ISO-2022-JP — Japanese, as used in mail.
    ISO_2022_JP("iso-2022-jp", "ISO-2022-JP"),
    /// GBK — Simplified Chinese.
    GBK("gbk", "GBK"),
    /// GB18030 — Chinese, a superset of GBK.
    GB18030("gb18030", "GB18030"),
    /// Big5 — Traditional Chinese.
    BIG5("big5", "Big5"),
    /// EUC-KR — Korean.
    EUC_KR("euc-kr", "EUC-KR"),

    /// US-ASCII. Anything above 0x7F is not text.
    ASCII("us-ascii", "US-ASCII"),
    /// Windows-874 — Thai.
    WINDOWS_874("windows-874", "x-windows-874", "windows-874"),
    /// Windows-1258 — Vietnamese.
    WINDOWS_1258("windows-1258", "x-windows-1258", "windows-1258"),

    /// No text interpretation: every byte is the code point of the same number.
    RAW("raw"),
    /// Look at the byte-order mark; failing that, UTF-8.
    AUTO("auto");

    private static final Map<String, Encoding> BY_LABEL = byLabel();

    private final String label;
    private final Charset charset;

    Encoding(final String label, final String... charsetNames) {
        this.label = label;
        this.charset = resolve(charsetNames);
    }

    /// The canonical name for this encoding.
    public String label() {
        return label;
    }

    @Override
    public String toString() {
        return label;
    }

    /// True if every byte is exactly one character.
    public boolean isSingleByte() {
        return switch (this) {
            case LATIN_1, ASCII, RAW, WINDOWS_1252, ISO_8859_15, ISO_8859_2, WINDOWS_1250,
                 ISO_8859_5, WINDOWS_1251, KOI8_R, ISO_8859_7, WINDOWS_1253, ISO_8859_9,
                 WINDOWS_1254, ISO_8859_6, WINDOWS_1256, ISO_8859_8, WINDOWS_1255,
                 WINDOWS_874, WINDOWS_1258 -> true;
            default -> false;
        };
    }

    /// True if bytes in this encoding can be written out as UTF-8 unchanged.
    ///
    /// A value's UTF-8 form is its own bytes under any of these (design 25), so this is the
    /// test for whether a decode is needed at all — and for most real inputs the answer is no.
    ///
    /// ASCII qualifies as a fast path: a byte above 0x7F is not ASCII at all, and passing it
    /// through unchanged (rather than paying a conversion to substitute a replacement character,
    /// as [#decode] does) is the deliberate garbage-in-garbage-out trade for the common
    /// case where the input really is ASCII.
    public boolean isUtf8Compatible() {
        return this == UTF_8 || this == ASCII || this == AUTO;
    }

    /// The reading text in this encoding is, by which a template handed text in more than one
    /// encoding is compiled for each and a dispatch chooses among them (design 50's encoding review,
    /// step C): itself, but for `auto`, which is read as UTF-8. ASCII is a reading of its own, as
    /// a template declaring it says its text has no byte above 0x7F, which a UTF-8 row's may: a
    /// template handed both is compiled for each, its patterns for the characters each can hold.
    ///
    /// @return the reading
    public Encoding reading() {
        return this == AUTO ? UTF_8 : this;
    }

    /// Whether text in this encoding is other bytes in UTF-8, and is decoded to be read as it: not
    /// where it is UTF-8 already, nor RAW, which is bytes and no text, nor one this build cannot read.
    ///
    /// @return true where text in it is decoded to UTF-8 to be read so
    public boolean decodesToUtf8() {
        return !isUtf8Compatible() && this != RAW && isAvailable() && charset != null;
    }

    /// True if this build can actually read this encoding.
    public boolean isAvailable() {
        return charset != null || this == RAW || this == AUTO;
    }

    /// The JDK charset behind this encoding, or null if it has none ([#RAW], [#AUTO])
    /// or this runtime supports none of its names.
    ///
    /// Where an encoding lists more than one name they are alternative spellings of the same
    /// charset, tried in order because runtimes differ over which spelling is canonical. None of
    /// them is an approximation of another: an encoding decodes exactly what it says it does, or
    /// this runtime does not have it and the configuration naming it is refused at compile time
    /// (E22). Substituting a near neighbour — windows-31j for Shift_JIS, TIS-620 for
    /// windows-874 — would decode the vendor rows differently with nothing said, and a wrong
    /// character is worse than a refusal that names the problem.
    public Charset charset() {
        return charset;
    }

    private static Charset resolve(final String... names) {
        for (final String name : names) {
            if (Charset.isSupported(name)) {
                return Charset.forName(name);
            }
        }
        return null;
    }

    // -----------------------------------------------------------------------------------
    // Naming
    // -----------------------------------------------------------------------------------

    /// Find an encoding by name, forgivingly.
    ///
    /// Case, hyphens, underscores and spaces are ignored, and the common aliases are accepted,
    /// because these names are typed by people and `Windows-1252`, `windows1252` and
    /// `cp1252` all mean the same thing.
    ///
    /// @return the encoding, or null if the name is not one this engine knows
    public static Encoding fromLabel(final String name) {
        return name == null ? null : BY_LABEL.get(normalise(name));
    }

    private static String normalise(final String name) {
        final StringBuilder result = new StringBuilder(name.length());
        for (final char c : name.toLowerCase(Locale.ROOT).toCharArray()) {
            if (c != '-' && c != '_' && c != ' ') {
                result.append(c);
            }
        }
        return result.toString();
    }

    private static Map<String, Encoding> byLabel() {
        final Map<String, Encoding> map = new HashMap<>();
        for (final Encoding encoding : values()) {
            map.put(normalise(encoding.label), encoding);
        }
        alias(map, UTF_8, "utf8");
        alias(map, UTF_16LE, "utf16le");
        alias(map, UTF_16BE, "utf16be");
        alias(map, LATIN_1, "latin1", "iso88591", "88591");
        alias(map, WINDOWS_1252, "cp1252", "win1252");
        alias(map, ISO_8859_15, "latin9");
        alias(map, ISO_8859_2, "latin2");
        alias(map, WINDOWS_1250, "cp1250");
        alias(map, ISO_8859_5, "cyrillic");
        alias(map, WINDOWS_1251, "cp1251");
        alias(map, KOI8_R, "koi8");
        alias(map, ISO_8859_7, "greek");
        alias(map, WINDOWS_1253, "cp1253");
        alias(map, ISO_8859_9, "latin5");
        alias(map, WINDOWS_1254, "cp1254");
        alias(map, ISO_8859_6, "arabic");
        alias(map, WINDOWS_1256, "cp1256");
        alias(map, ISO_8859_8, "hebrew");
        alias(map, WINDOWS_1255, "cp1255");
        alias(map, SHIFT_JIS, "shiftjis", "sjis");
        alias(map, ISO_2022_JP, "jis");
        alias(map, GBK, "gb2312", "chinese");
        alias(map, BIG5, "bigfive");
        alias(map, EUC_KR, "ksc5601", "korean");
        alias(map, ASCII, "ascii", "us");
        alias(map, WINDOWS_874, "cp874", "tis620", "thai");
        alias(map, WINDOWS_1258, "cp1258", "vietnamese");
        return Map.copyOf(map);
    }

    private static void alias(final Map<String, Encoding> map,
                              final Encoding encoding,
                              final String... names) {
        for (final String name : names) {
            map.put(normalise(name), encoding);
        }
    }

    // -----------------------------------------------------------------------------------
    // Detection and inheritance
    // -----------------------------------------------------------------------------------

    /// What a byte-order mark at the start of some bytes says, if anything.
    ///
    /// @param encoding the encoding it indicates
    /// @param length   how many bytes the mark occupies, which the reader must skip
    public record ByteOrderMark(Encoding encoding, int length) {

    }

    /// Read a byte-order mark, or null if there is none.
    public static ByteOrderMark detectByteOrderMark(final byte[] bytes) {
        if (bytes.length >= 3
            && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            return new ByteOrderMark(UTF_8, 3);
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
            return new ByteOrderMark(UTF_16LE, 2);
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            return new ByteOrderMark(UTF_16BE, 2);
        }
        return null;
    }

    /// The encoding in force somewhere, given what was declared there and what encloses it.
    ///
    /// Saying nothing inherits. So does saying `auto`, which is the distinction worth
    /// having: `auto` at the root means detect, and `auto` further in means "whatever
    /// was decided out there".
    public static Encoding resolve(final Encoding declared, final Encoding parent) {
        return declared == null || declared == AUTO ? parent : declared;
    }

    // -----------------------------------------------------------------------------------
    // Conversion
    // -----------------------------------------------------------------------------------

    /// Read bytes as text. Anything that cannot be read becomes a replacement character.
    public String decode(final byte[] bytes) {
        return decode(bytes, 0, bytes.length);
    }

    /// Read part of an array as text.
    public String decode(final byte[] bytes, final int from, final int length) {
        return switch (this) {
            case UTF_8, AUTO -> new String(bytes, from, length, StandardCharsets.UTF_8);
            // Byte and code point are the same number, so there is nothing to look up.
            case LATIN_1, RAW -> new String(bytes, from, length, StandardCharsets.ISO_8859_1);
            case ASCII -> {
                final char[] chars = new char[length];
                for (int i = 0; i < length; i++) {
                    final int b = bytes[from + i] & 0xFF;
                    chars[i] = b < 0x80 ? (char) b : '�';
                }
                yield new String(chars);
            }
            default -> new String(bytes, from, length, required());
        };
    }

    /// Write text as bytes. Anything this encoding cannot express becomes a question mark.
    public byte[] encode(final String text) {
        return switch (this) {
            case UTF_8, AUTO -> text.getBytes(StandardCharsets.UTF_8);
            case ASCII -> {
                final byte[] bytes = new byte[text.length()];
                for (int i = 0; i < text.length(); i++) {
                    final char c = text.charAt(i);
                    bytes[i] = c < 0x80 ? (byte) c : (byte) '?';
                }
                yield bytes;
            }
            case LATIN_1, RAW -> {
                final byte[] bytes = new byte[text.length()];
                for (int i = 0; i < text.length(); i++) {
                    final char c = text.charAt(i);
                    bytes[i] = c <= 0xFF ? (byte) c : (byte) '?';
                }
                yield bytes;
            }
            default -> text.getBytes(required());
        };
    }

    /// The first character of a text this encoding cannot express, which [#encode] would write
    /// as a question mark, or null where it can express them all.
    ///
    /// @return the character as a string, a supplementary character whole
    public String firstUnencodable(final String text) {
        final CharsetEncoder encoder = switch (this) {
            case UTF_8, AUTO, ASCII, LATIN_1, RAW -> null;
            default -> required().newEncoder();
        };
        for (int i = 0; i < text.length(); ) {
            final int codePoint = text.codePointAt(i);
            final String character = new String(Character.toChars(codePoint));
            final boolean held = switch (this) {
                case UTF_8, AUTO -> !Character.isSurrogate((char) codePoint) || codePoint > 0xFFFF;
                case ASCII -> codePoint < 0x80;
                case LATIN_1, RAW -> codePoint <= 0xFF;
                default -> encoder.canEncode(character);
            };
            if (!held) {
                return character;
            }
            i += Character.charCount(codePoint);
        }
        return null;
    }

    private Charset required() {
        final Charset charset = charset();
        if (charset == null) {
            throw new IllegalStateException("This build cannot read " + label);
        }
        return charset;
    }
}
