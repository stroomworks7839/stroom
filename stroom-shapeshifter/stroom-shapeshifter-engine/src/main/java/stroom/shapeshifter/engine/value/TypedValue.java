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

package stroom.shapeshifter.engine.value;

import stroom.shapeshifter.engine.output.OutputSink;
import stroom.shapeshifter.engine.text.Encoding;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;

/// A value captured during matching.
///
/// Bytes are the default and the common case: a capture is a slice of the input, in the
/// encoding it was read under, never transcoded until a consumer asks for text (design 25, D43).
/// Most captures never need that — they are written straight back out. The numeric variants
/// exist so that a binary cast, which has already done the work of decoding an integer, does
/// not have to render it to a string and parse it again at the other end. Formatting is
/// deferred to the output boundary in every case.
///
/// **Two families.** The *scalars* are read: the byte variants ([Bytes]), [Integer],
/// [Double], [Bool] and [Instant] answer every conversion, with null where they have no such
/// reading (text that is not a number, a fraction asked for as a whole number). The *holders*
/// sit in a slot and are passed where a value is passed, but are not read as one: a [Stream]
/// is a window onto bytes read explicitly and bounded, [Events] are a reader's, dispatched or
/// walked, and a [Collection] holds values. A holder refuses every conversion by throwing, never
/// by answering null, so a holder read as a scalar fails where it is read rather than passing
/// on as absent. The compile refuses a declared holder read as a scalar, but one reached
/// through data, a collection's entry, a loop's item or a reader's member, is seen only as it
/// runs: a stream and a collection then throw [HolderRefused], and events [EventsRefused], each
/// of which the run says as FATAL and ends on.
///
/// **Each variant answers for itself** (E43): the conversions are declared here and
/// answered by the variant, rather than switched over in one place, which is the shape the model
/// took at D47 and the shape Stroom's own `Val` family has. Where an answer is the same
/// for every variant it is a `default` here, and where it is the same for both byte
/// variants it is a `default` on [Bytes]: sharing an implementation is not the same
/// as enumerating the variants. What the variants are asked is answered by them; what is done
/// *with* a variant, a collection's entries walked or a stream's bytes read, tests for it where
/// it is done.
///
/// That shape is what lets [Bytes] split by encoding: [Utf8Bytes] needs neither a
/// tag nor a memo, because its UTF-8 form is its own array and its encoding is its class, and
/// that is every fixture in the corpus and very nearly every real feed.
public sealed interface TypedValue {

    // -----------------------------------------------------------------------------------
    // What a value can be asked
    // -----------------------------------------------------------------------------------

    /// True if this value has no content. Empty captures are treated as absent by references.
    boolean isEmpty();

    /// The value as bytes: captured bytes as they are, in their own encoding.
    ///
    /// Numbers render as ASCII, which is safe in every encoding the engine supports.
    byte[] asBytes();

    /// The value as text, decoding bytes by their encoding.
    String asString();

    /// The value as a number, parsing bytes if that is what it holds.
    java.lang.Double asNumber();

    /// The value as a whole number, or null when it is not one (design/17 §3.1).
    ///
    /// A `Double` with a fraction is **absent, not truncated** — silent truncation is
    /// how a total of 9.99 becomes 9. An author who wants a whole number says which one:
    /// `round`, `floor` or `ceiling`.
    Long asInteger();

    /// The value as a boolean, or null when it is not one (design/17 §3.1).
    ///
    /// Text follows XPath's *constructor* rule — `true`/`1` and
    /// `false`/`0`, anything else absent — not its effective-boolean-value rule
    /// (non-emptiness, under which the string `"false"` would be true). The engine's
    /// only consumer of this cast is an explicit `as: "boolean"` read, and a cast is
    /// what `as` says; non-emptiness has no call site here at all.
    Boolean asBoolean();

    /// Whether an object is one of the byte variants — the three classes that share text
    /// equality. Three tests on final classes rather than one `instanceof Bytes`: on a
    /// final class the test is one klass-word compare, the same instruction as a class compare
    /// (measured, design 37 §7), but `Bytes` and [Collection] are *interfaces*,
    /// and an interface test is a secondary-supers search — half as slow again under a mixed
    /// stream, doubled when followed by a class test. The equalities below test the final classes
    /// they accept, never the interface, commonest first, and so does a function's bytes position.
    ///
    /// @param other any object, null included
    /// @return true where it is held bytes
    static boolean isBytes(final Object other) {
        return other instanceof Utf8Bytes || other instanceof EncodedBytes || other instanceof ByteSlice;
    }

    /// Whether two byte values hold the same text, compared over their UTF-8 ranges without
    /// materialising either — the one equality every byte variant answers with (design 37 §5).
    private static boolean sameText(final Bytes a, final Bytes b) {
        final int aFrom = a.utf8Offset();
        final int bFrom = b.utf8Offset();
        return Arrays.equals(a.utf8Array(), aFrom, aFrom + a.utf8Length(),
                b.utf8Array(), bFrom, bFrom + b.utf8Length());
    }

    /// Two byte values ordered by their UTF-8 ranges, unsigned, without materialising either.
    static int compareText(final Bytes a, final Bytes b) {
        final int aFrom = a.utf8Offset();
        final int bFrom = b.utf8Offset();
        return Arrays.compareUnsigned(a.utf8Array(), aFrom, aFrom + a.utf8Length(),
                b.utf8Array(), bFrom, bFrom + b.utf8Length());
    }

    /// [Arrays#hashCode(byte\[\])] over a range: what every byte variant's hash must equal.
    private static int hashText(final byte[] array, final int from, final int length) {
        int hash = 1;
        for (int i = from, end = from + length; i < end; i++) {
            hash = 31 * hash + array[i];
        }
        return hash;
    }

    /// A holder asked for a form it has none of: what a stream and a collection throw, alike, for
    /// every conversion, and the run says as FATAL.
    ///
    /// @param holder  the holder, in a message's words: `stream`, `list`, `map` or `set`
    /// @param form    the form asked for
    /// @param instead what is read instead
    /// @return the refusal, to throw
    private static HolderRefused noForm(final String holder, final String form, final String instead) {
        return new HolderRefused("A " + holder + " has no " + form + " form; " + instead);
    }

    /// The value as UTF-8 bytes: captured bytes decoded by their encoding, once; the rest ASCII,
    /// which is already UTF-8.
    default byte[] asUtf8() {
        return asBytes();
    }

    /// The value as bytes in an encoding — what a sink that declares one receives (design 25 §4).
    /// The UTF-8-compatible class is one encoding for this purpose, and `isUtf8Compatible`
    /// tests UTF-8 first, which is the compare every write to a UTF-8 sink pays. Anything else is
    /// transcoded through text, where a character the target cannot express becomes `?`
    /// ([Encoding#encode]).
    default byte[] bytes(final Encoding target) {
        return target.isUtf8Compatible() ? asUtf8() : target.encode(asString());
    }

    /// Write the value to a sink in the sink's encoding. Each variant answers for itself (E43):
    /// here, by asking for its bytes in that encoding; [Bytes] overrides to write its
    /// UTF-8 *range* to a UTF-8 sink, so a slice goes out without a copy (design 37 §5).
    /// The method is small on purpose — it is the body of `Output.write`, and that must
    /// stay under the JIT's inline size at every one of its call sites.
    default void writeTo(final OutputSink sink, final Encoding target) {
        sink.write(bytes(target));
    }

    // -----------------------------------------------------------------------------------
    // Bytes: what a capture holds
    // -----------------------------------------------------------------------------------

    /// Bytes as they were read, and the encoding they are in (design 25, D43). Nothing is
    /// transcoded when a value is captured, stored, bound or passed; a consumer that needs text
    /// asks for [#asUtf8()]. Two values are equal when their text is.
    ///
    /// Three variants. The common one needs less (E43): a UTF-8-compatible feed's bytes are
    /// already their own UTF-8 form, so [Utf8Bytes] holds the array alone. [ByteSlice]
    /// holds a range of an array it does not own (design 37 §5) — a group of a match below the
    /// root, over the array the root copied — and materialises a whole array only when asked.
    ///
    /// **The UTF-8 form is a range**: [#utf8Array()], [#utf8Offset()],
    /// [#utf8Length()]. A whole value's range is its array from zero; a slice's is the
    /// slice. The consumers that matter — the output write, comparison, equality, hashing — read
    /// the range and never ask for the array, so a slice written out or looked up costs no copy.
    sealed interface Bytes extends TypedValue permits Utf8Bytes, EncodedBytes, ByteSlice {

        /// The bytes as read, in [#encoding()]; a slice answers a copy of its range.
        byte[] value();

        /// The bytes as read, as a range: array, offset, length. A whole value's is its array
        /// from zero; a slice's is the slice. This — not the UTF-8 form — is what a nested match
        /// runs over (design 38): a binary template's patterns are compiled for the bytes as
        /// they are, and a byte above 0x7F transcoded to UTF-8 would be two.
        default byte[] readArray() {
            return value();
        }

        default int readOffset() {
            return 0;
        }

        default int readLength() {
            return value().length;
        }

        /// These bytes as what a nested match runs over (design 37 §5): the bytes as read, which
        /// never move, answering a group with a slice of itself — where the input window, whose
        /// bytes do move, answers with a copy. Positions a match reports are in
        /// [#readArray()], so that is the array the source is over.
        default ByteSource source() {
            return new ByteSource.Slicing(readArray());
        }

        /// A part of these bytes as a value: positions relative to this value, in the bytes as
        /// read, the same encoding (design 37 §5, phase 3d). This is how a match's groups are
        /// made — the match makes one value, its span, and every group is a range of that.
        Bytes range(int from, int to);

        /// The array the UTF-8 form lives in; read it with [#utf8Offset()] and [#utf8Length()].
        default byte[] utf8Array() {
            return asUtf8();
        }

        /// Where the UTF-8 form starts in [#utf8Array()].
        default int utf8Offset() {
            return 0;
        }

        /// How long the UTF-8 form is.
        default int utf8Length() {
            return asUtf8().length;
        }

        /// The UTF-8 range to a UTF-8 sink, uncopied; anything else transcodes as the interface does.
        @Override
        default void writeTo(final OutputSink sink, final Encoding target) {
            if (target.isUtf8Compatible()) {
                sink.write(utf8Array(), utf8Offset(), utf8Length());
            } else {
                sink.write(bytes(target));
            }
        }

        /// The transcoding class these bytes are in, not the label the author wrote: the
        /// UTF-8-compatible three collapse to [Encoding#UTF_8] on [Utf8Bytes]
        /// (design 25 §2, E43). Nothing in the engine reads it — the tag's work is done by
        /// [#asUtf8()] and [#bytes(Encoding)] — so it is here for an
        /// `Instrument` and for a reader of a heap dump.
        Encoding encoding();

        @Override
        default boolean isEmpty() {
            return value().length == 0;
        }

        @Override
        default byte[] asBytes() {
            return value();
        }

        @Override
        default String asString() {
            return new String(asUtf8(), StandardCharsets.UTF_8);
        }

        @Override
        default java.lang.Double asNumber() {
            // E26: the parse that answers "no" without throwing (Numbers).
            return Numbers.real(asString().trim());
        }

        @Override
        default Long asInteger() {
            return Numbers.whole(asString().trim());
        }

        @Override
        default Boolean asBoolean() {
            return lexical(asString());
        }
    }

    /// Bytes already in the engine's text form: a UTF-8, ASCII or auto feed's capture, a literal,
    /// a composite, a function's result. One field, because its UTF-8 form is itself and its
    /// encoding is its class — sixteen bytes against the tagged value's twenty-four, which is
    /// what E43 is for.
    ///
    /// The three UTF-8-compatible encodings collapse to one here, as design 25 §2 says they do
    /// for transcoding: a byte above 0x7F on an ASCII-declared feed passes through unchanged
    /// either way. What is lost is which of the three the author wrote, and nothing reads it.
    ///
    /// Having no mutable field, an instance is safe to share across runs, which the values
    /// held by compiled literals are.
    final class Utf8Bytes implements Bytes {

        private final byte[] value;

        private Utf8Bytes(final byte[] value) {
            this.value = value;
        }

        @Override
        public byte[] value() {
            return value;
        }

        @Override
        public Encoding encoding() {
            return Encoding.UTF_8;
        }

        @Override
        public Bytes range(final int from, final int to) {
            return new ByteSlice(value, from, to, Encoding.UTF_8);
        }

        /// The array itself: one hop on the accessor every read and every write goes through.
        @Override
        public byte[] asUtf8() {
            return value;
        }

        @Override
        public boolean equals(final Object other) {
            // The commonest case — a key against a key — is one klass compare and one array
            // compare. Thirty-seven bytes, which inlines at its one hot site (a map's key
            // compare, under the hot-method limit) and not at cold ones; 54 with the other two
            // variants written in here, which is why they are behind a call.
            if (this == other) {
                return true;
            }
            if (other instanceof final Utf8Bytes same) {
                return Arrays.equals(value, same.value);
            }
            return equalsOtherText(other);
        }

        /// The other two byte variants, reached through their UTF-8 range.
        private boolean equalsOtherText(final Object other) {
            return isBytes(other) && sameText(this, (Bytes) other);
        }

        @Override
        public int hashCode() {
            // Not cached: a field would grow every captured value from 16 to 24 bytes, and a
            // capture is the engine's commonest allocation. A key is hashed once per put now,
            // and a literal key's few bytes hash faster than a field read would save.
            return Arrays.hashCode(value);
        }

        @Override
        public String toString() {
            return asString();
        }
    }

    /// Bytes in an encoding that is not the engine's text form: a Windows-1252 or Latin-1 feed's
    /// capture, a `raw` payload. Carries the encoding, and the UTF-8 form once a consumer
    /// asks for it — the run is single-threaded, so the memo needs no volatile, and only a value
    /// of this variant can be mid-decode.
    ///
    /// The factory never makes one with a UTF-8-compatible encoding, which is what lets
    /// [Utf8Bytes] answer for that class alone.
    final class EncodedBytes implements Bytes {

        private final byte[] value;
        private final Encoding encoding;
        private byte[] utf8;

        private EncodedBytes(final byte[] value, final Encoding encoding) {
            this.value = value;
            this.encoding = encoding;
        }

        @Override
        public byte[] value() {
            return value;
        }

        @Override
        public Encoding encoding() {
            return encoding;
        }

        @Override
        public Bytes range(final int from, final int to) {
            return new ByteSlice(value, from, to, encoding);
        }

        @Override
        public byte[] asUtf8() {
            if (utf8 == null) {
                utf8 = encoding.decode(value).getBytes(StandardCharsets.UTF_8);
            }
            return utf8;
        }

        /// As the interface, plus the one case it cannot know: bytes already in the target.
        @Override
        public byte[] bytes(final Encoding target) {
            if (target.isUtf8Compatible()) {
                return asUtf8();
            }
            return target == encoding ? value : target.encode(asString());
        }

        @Override
        public boolean equals(final Object other) {
            if (this == other) {
                return true;
            }
            // The same bytes in the same encoding decode the same way; no need to find out.
            if (other instanceof final EncodedBytes encoded
                && encoding == encoded.encoding && Arrays.equals(value, encoded.value)) {
                return true;
            }
            return isBytes(other) && sameText(this, (Bytes) other);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(asUtf8());
        }

        @Override
        public String toString() {
            return asString();
        }
    }

    /// A range of an array the value does not own (design 37 §5): a group of a match made below
    /// the root, over the array the root copied out of the input window. Nothing is copied to
    /// make one, and nothing is copied to write one out, compare it, look it up or hash it —
    /// those read the range. A whole array is made only when a consumer asks for one
    /// ([#value()], [#asUtf8()]), and then once, memoised, since the run is
    /// single-threaded.
    ///
    /// The array is stable for as long as the value is reachable: the root copies what the
    /// window presents, and every match below it runs over that copy or a range of it. A slice
    /// therefore keeps its whole parent array alive, which is bounded by one root match; a store
    /// that outlives the root match compacts it (phase 3d).
    ///
    /// Thirty-two bytes with compressed references against `Utf8Bytes`' sixteen, and
    /// no `byte[]` beside it — the trade the whole phase is about.
    final class ByteSlice implements Bytes {

        private final byte[] array;
        private final int from;
        private final int to;
        private final Encoding encoding;

        /// The whole-array form, made on the first ask and kept.
        private byte[] whole;

        private ByteSlice(final byte[] array, final int from, final int to, final Encoding encoding) {
            this.array = array;
            this.from = from;
            this.to = to;
            this.encoding = encoding;
        }

        /// The array this is a range of, and the range: what a match over the slice reads.
        public byte[] array() {
            return array;
        }

        @Override
        public byte[] readArray() {
            return array;
        }

        @Override
        public int readOffset() {
            return from;
        }

        @Override
        public int readLength() {
            return to - from;
        }

        public int from() {
            return from;
        }

        public int to() {
            return to;
        }

        @Override
        public byte[] value() {
            // For a UTF-8-compatible encoding this is also asUtf8(); share the memo.
            return encoding.isUtf8Compatible() ? asUtf8() : Arrays.copyOfRange(array, from, to);
        }

        @Override
        public Encoding encoding() {
            return encoding;
        }

        /// A range of this range: the same array, positions rebased — a slice never nests.
        @Override
        public Bytes range(final int rangeFrom, final int rangeTo) {
            return new ByteSlice(array, from + rangeFrom, from + rangeTo, encoding);
        }

        @Override
        public boolean isEmpty() {
            return to == from;
        }

        @Override
        public byte[] asUtf8() {
            if (whole == null) {
                whole = encoding.isUtf8Compatible()
                        ? Arrays.copyOfRange(array, from, to)
                        : encoding.decode(array, from, to - from).getBytes(StandardCharsets.UTF_8);
            }
            return whole;
        }

        @Override
        public byte[] utf8Array() {
            return encoding.isUtf8Compatible() ? array : asUtf8();
        }

        @Override
        public int utf8Offset() {
            return encoding.isUtf8Compatible() ? from : 0;
        }

        @Override
        public int utf8Length() {
            return encoding.isUtf8Compatible() ? to - from : asUtf8().length;
        }

        @Override
        public String asString() {
            return encoding.isUtf8Compatible()
                    ? new String(array, from, to - from, StandardCharsets.UTF_8)
                    : encoding.decode(array, from, to - from);
        }

        @Override
        public byte[] bytes(final Encoding target) {
            if (target.isUtf8Compatible()) {
                return asUtf8();
            }
            return target == encoding ? Arrays.copyOfRange(array, from, to) : target.encode(asString());
        }

        @Override
        public boolean equals(final Object other) {
            if (this == other) {
                return true;
            }
            return isBytes(other) && sameText(this, (Bytes) other);
        }

        @Override
        public int hashCode() {
            return hashText(utf8Array(), utf8Offset(), utf8Length());
        }

        @Override
        public String toString() {
            return asString();
        }
    }

    // -----------------------------------------------------------------------------------
    // The kinds a cast produces
    // -----------------------------------------------------------------------------------

    /// A whole number, as XSLT 2.0's `xs:integer`; held in a `long` (D49).
    record Integer(long value) implements TypedValue {

        /// Numbers compare numerically (design 35 §5): a whole `Double` equals the
        /// `Integer` of the same value, and the hash codes agree because a whole double
        /// hashes as its long.
        @Override
        public boolean equals(final Object other) {
            if (this == other) {
                return true;
            }
            if (other instanceof final Integer whole) {
                return value == whole.value;
            }
            if (other instanceof final Double real) {
                final Long exact = real.asInteger();
                return exact != null && exact == value;
            }
            return false;
        }

        @Override
        public int hashCode() {
            return Long.hashCode(value);
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public byte[] asBytes() {
            return Long.toString(value).getBytes(StandardCharsets.US_ASCII);
        }

        @Override
        public String asString() {
            return Long.toString(value);
        }

        @Override
        public java.lang.Double asNumber() {
            return (double) value;
        }

        @Override
        public Long asInteger() {
            return value;
        }

        @Override
        public Boolean asBoolean() {
            return value != 0;
        }
    }

    /// A number with a fractional part, as XSLT 2.0's `xs:double` (D49).
    record Double(double value) implements TypedValue {

        /// As [Integer#equals]: a whole double is the integer of the same value. Exactness is
        /// [#asInteger()]'s, so a long that a double would round is not equal to that double.
        @Override
        public boolean equals(final Object other) {
            if (this == other) {
                return true;
            }
            if (other instanceof final Double real) {
                // Numerically, so the two zeros are one number, as both are the integer 0; NaN is
                // itself, as a key must be
                return value == real.value || java.lang.Double.compare(value, real.value) == 0;
            }
            if (other instanceof final Integer whole) {
                final Long exact = asInteger();
                return exact != null && exact == whole.value();
            }
            return false;
        }

        @Override
        public int hashCode() {
            final Long exact = asInteger();
            return exact != null ? Long.hashCode(exact) : java.lang.Double.hashCode(value);
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public byte[] asBytes() {
            return format(value).getBytes(StandardCharsets.US_ASCII);
        }

        @Override
        public String asString() {
            return format(value);
        }

        @Override
        public java.lang.Double asNumber() {
            return value;
        }

        @Override
        public Long asInteger() {
            // -2^63 is a long exactly, as Long.MIN_VALUE; 2^63 is one past the largest
            return value == Math.rint(value)
                   && value >= -0x1p63
                   && value < 0x1p63
                    ? (long) value
                    : null;
        }

        @Override
        public Boolean asBoolean() {
            return value != 0.0;
        }
    }

    /// True or false.
    record Bool(boolean value) implements TypedValue {

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public byte[] asBytes() {
            return Boolean.toString(value).getBytes(StandardCharsets.US_ASCII);
        }

        @Override
        public String asString() {
            return Boolean.toString(value);
        }

        @Override
        public java.lang.Double asNumber() {
            return value ? 1.0 : 0.0;
        }

        @Override
        public Long asInteger() {
            return value ? 1L : 0L;
        }

        @Override
        public Boolean asBoolean() {
            return value;
        }
    }

    /// A point on the timeline (design/17 §§3, 9): epoch second and nanosecond, plus the
    /// offset the value arrived with — carried as formatting provenance and **inert in
    /// comparison and arithmetic**. Two parses of one moment through different offsets are
    /// equal, sort together and subtract to zero; the offset's sole job is being
    /// `format-date`'s default rendering zone. A null offset means none was parsed and
    /// none is claimed.
    record Instant(long epochSecond,
                   int nano,
                   java.lang.Integer offsetSeconds) implements TypedValue {

        /// The timeline point alone: the offset is inert in comparison, as this class's javadoc
        /// says, and the record's generated equality was contradicting it (design 35 §5).
        @Override
        public boolean equals(final Object other) {
            if (this == other) {
                return true;
            }
            return other instanceof final Instant instant
                   && epochSecond == instant.epochSecond && nano == instant.nano;
        }

        @Override
        public int hashCode() {
            return Long.hashCode(epochSecond) * 31 + nano;
        }

        public Instant {
            if (nano < 0 || nano > 999_999_999) {
                throw new IllegalArgumentException("Nanos out of range: " + nano);
            }
        }

        /// The timeline point, for the `java.time` boundary.
        public java.time.Instant toJavaInstant() {
            return java.time.Instant.ofEpochSecond(epochSecond, nano);
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public byte[] asBytes() {
            return iso(this).getBytes(StandardCharsets.US_ASCII);
        }

        @Override
        public String asString() {
            return iso(this);
        }

        @Override
        public java.lang.Double asNumber() {
            // Epoch milliseconds, documented lossy: the escape hatch that keeps date
            // arithmetic ordinary without every numeric site learning about nanoseconds.
            // In doubles, because approximation is a double's whole job — an instant too
            // wide for exact millis still has a numeric reading. The nano division stays
            // integral first: the table says milliseconds truncate, and the two numeric
            // casts must agree wherever both answer.
            return epochSecond * 1000.0 + nano / 1_000_000;
        }

        @Override
        public Long asInteger() {
            // Absent when exact millis do not fit a long — the same refusal as a Double too
            // wide for the cast: unrepresentable is absent, never a throw (§2).
            return millis(this);
        }

        /// A timestamp has no boolean reading; absent beats a meaningless true.
        @Override
        public Boolean asBoolean() {
            return null;
        }
    }

    // -----------------------------------------------------------------------------------
    // Streams: a window onto a source, holding no bytes (design 50 §3)
    // -----------------------------------------------------------------------------------

    /// A stream: a window onto a [StreamSource] by its start and length, holding none of its
    /// bytes. Slicing one is another window onto the same source, and copies nothing; reading one
    /// asks the source. It is never text or bytes by itself, as a collection is not (S3): asked
    /// for either it refuses, and its bytes are read explicitly and bounded, by [#read].
    final class Stream implements TypedValue {

        private final StreamSource source;
        private final long start;
        private final long length;
        private final Encoding encoding;

        private Stream(final StreamSource source, final long start, final long length, final Encoding encoding) {
            this.source = java.util.Objects.requireNonNull(source, "source");
            this.encoding = java.util.Objects.requireNonNull(encoding, "encoding");
            if (start < 0 || length < StreamSource.UNKNOWN) {
                throw new IllegalArgumentException("A stream starts at a place and has a length or none: "
                                                   + start + ", " + length);
            }
            this.start = start;
            this.length = length;
        }

        /// The whole of a source.
        ///
        /// @param source the source
        /// @return a stream over all of it, its length the source's where known
        public static Stream over(final StreamSource source) {
            return new Stream(source, 0, source.length(), Encoding.UTF_8);
        }

        /// The bytes of a region of an array, as a stream over memory.
        ///
        /// @param array the bytes, which nothing may change while the stream is reachable
        /// @param from  where the region starts
        /// @param to    where it ends, exclusive
        /// @return the stream
        public static Stream of(final byte[] array, final int from, final int to) {
            return over(StreamSource.memory(array, from, to));
        }

        /// The same window, its bytes read as text in another encoding: what a capture's bytes were
        /// in, so that reading them back with `bytes` gives the text they were.
        ///
        /// @param text the encoding the bytes are text in
        /// @return the stream so read: this one where it is already read in that encoding, since a
        ///         capture handed on is read once for every line that hands it on
        public Stream in(final Encoding text) {
            return text == encoding ? this : new Stream(source, start, length, text);
        }

        /// @return the encoding the stream's bytes are text in, when they are read as bytes
        public Encoding encoding() {
            return encoding;
        }

        /// @return what the stream reads
        public StreamSource source() {
            return source;
        }

        /// @return where the stream starts in its source
        public long start() {
            return start;
        }

        /// How many bytes the stream holds.
        ///
        /// @return its length, or [StreamSource#UNKNOWN] where it runs to the end of a source that
        ///         has not said how long it is
        public long length() {
            return length;
        }

        /// A window onto part of this one, over the same source: nothing is read or copied.
        ///
        /// @param from  where the slice starts, from this stream's start
        /// @param count how many bytes it holds, or [StreamSource#UNKNOWN] for the rest of this one
        /// @return the slice
        /// @throws IllegalArgumentException where the slice is not within this stream, where its
        ///                                  length is known
        public Stream slice(final long from, final long count) {
            if (from < 0 || count < StreamSource.UNKNOWN) {
                throw new IllegalArgumentException("A slice starts at a place and has a length or none: "
                                                   + from + ", " + count);
            }
            // Counted from what is left, not summed, which a count near a long's range would wrap
            if (length != StreamSource.UNKNOWN && (from > length || count != StreamSource.UNKNOWN
                                                                    && count > length - from)) {
                throw new IllegalArgumentException(length + " bytes have no slice of "
                                                   + (count == StreamSource.UNKNOWN ? "the rest" : count + " bytes")
                                                   + " from byte " + from);
            }
            final long rest = length == StreamSource.UNKNOWN ? StreamSource.UNKNOWN : length - from;
            return new Stream(source, start + from, count == StreamSource.UNKNOWN ? rest : count, encoding);
        }

        /// A reader of the stream's bytes, from its start to its end, which the caller closes.
        ///
        /// @return the reader
        /// @throws IllegalStateException where the source is read once and has passed the start
        public java.io.InputStream open() {
            final java.io.InputStream from = source.open(start);
            return length == StreamSource.UNKNOWN ? from : new BoundedInput(from, length);
        }

        /// The stream's bytes, read whole where there are no more than a limit (S10). Where the
        /// length is known, one past the limit is known without reading; where it is not, the read
        /// takes up to one byte past the limit to know, so a stream over an input read in order is
        /// used up by a read it refuses. Past the limit is an error (S10), so nothing is given back.
        ///
        /// @param limit the most bytes to read
        /// @return the bytes, or null where the stream holds more than `limit`
        /// @throws IllegalArgumentException where the limit is negative
        /// @throws IllegalStateException    where the source ends short of a length the stream knows
        /// @throws java.io.UncheckedIOException where the source cannot be read
        public byte[] read(final int limit) {
            if (limit < 0) {
                throw new IllegalArgumentException("A read's limit is a count of bytes, not " + limit);
            }
            if (length != StreamSource.UNKNOWN && length > limit) {
                return null;
            }
            final byte[] bytes;
            try (java.io.InputStream in = open()) {
                bytes = in.readNBytes(limit == java.lang.Integer.MAX_VALUE ? limit : limit + 1);
            } catch (final java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            if (length != StreamSource.UNKNOWN && bytes.length < length) {
                throw new IllegalStateException("The stream's source ended " + bytes.length + " bytes into it, short "
                                                + "of its " + length);
            }
            return bytes.length > limit ? null : bytes;
        }

        @Override
        public boolean isEmpty() {
            return length == 0;
        }

        @Override
        public byte[] asBytes() {
            throw refused("byte");
        }

        @Override
        public String asString() {
            throw refused("text");
        }

        @Override
        public java.lang.Double asNumber() {
            throw refused("number");
        }

        @Override
        public Long asInteger() {
            throw refused("integer");
        }

        @Override
        public Boolean asBoolean() {
            throw refused("boolean");
        }

        // Asked for a form it has none of by itself
        private static HolderRefused refused(final String form) {
            return noForm("stream", form, "read it with bytes and a limit");
        }

        // The same window onto the same source
        @Override
        public boolean equals(final Object other) {
            return other instanceof final Stream stream && stream.source.equals(source) && stream.start == start
                   && stream.length == length && stream.encoding == encoding;
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(source, start, length, encoding);
        }

        @Override
        public String toString() {
            return "stream of " + (length == StreamSource.UNKNOWN ? "unknown length" : length + " bytes")
                   + " from byte " + start + " of " + source;
        }
    }

    /// A reader's events, unread (design 51 M16): what a read binds, the bytes it reads
    /// in the encoding the read says they are in, and what reads them. Nothing is read until a
    /// dispatch reads them: with the reader made for its mode when the project compiled, where the
    /// compile followed them there, or one made as it runs, told the same fields, where they were
    /// handed on (step 3c); or until a `for-each` walks them, by a reader of the format's items made
    /// the first time they are walked (step 4f). Unlike a stream it is never text, bytes, a number or
    /// a truth.
    ///
    /// @param bytes   the bytes the reader reads: held, a stream, or what has none to read
    /// @param reading what reads them, the format's read
    record Events(TypedValue bytes, Reading reading) implements TypedValue {

        /// Events, checked however they are made.
        ///
        /// @throws NullPointerException where there are no bytes or nothing reads them
        public Events {
            java.util.Objects.requireNonNull(bytes, "bytes");
            java.util.Objects.requireNonNull(reading, "reading");
        }

        @Override
        public boolean isEmpty() {
            return bytes.isEmpty();
        }

        @Override
        public byte[] asBytes() {
            throw refused();
        }

        @Override
        public String asString() {
            throw refused();
        }

        @Override
        public java.lang.Double asNumber() {
            throw refused();
        }

        @Override
        public Long asInteger() {
            throw refused();
        }

        @Override
        public Boolean asBoolean() {
            throw refused();
        }

        @Override
        public String toString() {
            return reading.formatName() + " events read from " + bytes;
        }

        // Read as text, bytes, a number or a truth, which they have no form as
        private EventsRefused refused() {
            return new EventsRefused("a reader's events, read as " + reading.formatName() + ", were read as a"
                                     + " value, which they have no form as: they are dispatched with"
                                     + " apply-templates or walked with for-each");
        }

        /// What reads a reader's events: the format's read, which the engine's graph knows and this
        /// package, below the formats, does not.
        public interface Reading {

            /// The format that reads them, by name.
            ///
            /// @return the name of the format that reads them, for what is said of them
            String formatName();
        }
    }

    // -----------------------------------------------------------------------------------
    // Collections: values that hold values (design 35 §5)
    // -----------------------------------------------------------------------------------

    /// A value that holds other values. A collection is a `TypedValue` so that it can sit in
    /// a slot, be appended to another collection, and be passed where a value is passed. It is
    /// **mutable**, deliberately: a parser accumulates, and an immutable append is quadratic
    /// (design 35 §5). It has no text or numeric reading — asking is a programming error the
    /// compiler is meant to have refused by the declared type — and it is refused as a map key and
    /// a set member, so that membership stays a hash rather than a walk.
    sealed interface Collection extends TypedValue permits List, Map, Set {

        /// How many entries.
        int size();

        /// Drop every entry.
        void clear();

        /// The word for this collection in a message.
        String kind();

        @Override
        default boolean isEmpty() {
            return size() == 0;
        }

        @Override
        default byte[] asBytes() {
            throw noForm(kind(), "byte", "read an entry");
        }

        @Override
        default String asString() {
            throw noForm(kind(), "text", "read an entry");
        }

        @Override
        default java.lang.Double asNumber() {
            throw noForm(kind(), "number", "read an entry");
        }

        @Override
        default Long asInteger() {
            throw noForm(kind(), "integer", "read an entry");
        }

        @Override
        default Boolean asBoolean() {
            throw noForm(kind(), "boolean", "read an entry");
        }

        /// A deep copy: what a store makes of a collection, so that every one has one owner (design 35 §11).
        TypedValue copy();

        /// How many elements this holds, nested collections' elements included: what the live
        /// count counts. A loop over what is held, allocating nothing, because it runs on every
        /// store of a collection and on every scope exit that discards one.
        long elements();

        /// The elements a stored value brings with it: none for a scalar, all of them for a collection.
        static long elementsOf(final TypedValue value) {
            return value instanceof final Collection collection ? collection.elements() : 0;
        }

        /// The value a store keeps: a scalar as it is, a collection copied.
        static TypedValue stored(final TypedValue value) {
            return value instanceof final Collection collection ? collection.copy() : value;
        }

        /// Refuse a collection, or a stream (design 50 S3), where a scalar key or member is required.
        static TypedValue scalar(final TypedValue value, final String role) {
            // Two type tests and a cold call: small enough to inline at every put and add, as
            // the one test it replaced was
            if (value instanceof Collection || value instanceof Stream) {
                throw notScalar(value, role);
            }
            return value;
        }

        private static IllegalArgumentException notScalar(final TypedValue value, final String role) {
            final String kind = value instanceof final Collection collection ? collection.kind() : "stream";
            return new IllegalArgumentException("A " + kind + " cannot be a " + role + "; only a scalar can");
        }
    }

    /// Values in order, addressed by position. An array and a count — the shape design 33 moved
    /// the run state to — and it may hold **absence** as an entry, because a failed capture
    /// appends one to keep positions aligned (design 35 §8). Positions here are 0-based as any
    /// Java array is; the configuration surface counts from 1, as XPath does, and translates at
    /// the operation.
    final class List implements Collection {

        private static final int INITIAL = 4;

        private TypedValue[] values = new TypedValue[INITIAL];
        private int size;

        @Override
        public int size() {
            return size;
        }

        /// The entry at a position, absent included, or null past the end.
        public TypedValue get(final int position) {
            return position >= 0 && position < size ? values[position] : null;
        }

        /// The last entry, absent included — it does not skip (design 35 §8).
        public TypedValue last() {
            return size == 0 ? null : values[size - 1];
        }

        /// Add at the end; null is absence and is kept.
        public void append(final TypedValue value) {
            grow(size + 1);
            values[size++] = value;
        }

        /// Add before a position, shifting what follows.
        public void insert(final int position, final TypedValue value) {
            if (position < 0 || position > size) {
                throw new IndexOutOfBoundsException(position + " of " + size);
            }
            grow(size + 1);
            System.arraycopy(values, position, values, position + 1, size - position);
            values[position] = value;
            size++;
        }

        /// Replace at a position, which must exist.
        public void put(final int position, final TypedValue value) {
            if (position < 0 || position >= size) {
                throw new IndexOutOfBoundsException(position + " of " + size);
            }
            values[position] = value;
        }

        /// Put a value at a position, growing the list to reach it with absence in between — the
        /// match-indexed write a capture makes (design 35 §8: a failed capture appends absence, so
        /// positions stay aligned with match numbers). Returns how many elements that added.
        public int set(final int position, final TypedValue value) {
            if (position < 0) {
                throw new IndexOutOfBoundsException(position + " of " + size);
            }
            final int before = size;
            if (position >= size) {
                grow(position + 1);
                size = position + 1;
            }
            values[position] = value;
            return size - before;
        }

        /// Drop a position, shifting what follows.
        public void remove(final int position) {
            if (position < 0 || position >= size) {
                throw new IndexOutOfBoundsException(position + " of " + size);
            }
            System.arraycopy(values, position + 1, values, position, size - position - 1);
            values[--size] = null;
        }

        /// Whether an entry equal to the value is present, canonically.
        public boolean contains(final TypedValue value) {
            for (int i = 0; i < size; i++) {
                if (java.util.Objects.equals(values[i], value)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public void clear() {
            Arrays.fill(values, 0, size, null);
            size = 0;
        }

        @Override
        public long elements() {
            long total = size;
            for (int i = 0; i < size; i++) {
                total += Collection.elementsOf(values[i]);
            }
            return total;
        }

        @Override
        public List copy() {
            final List made = new List();
            made.copyFrom(this);
            return made;
        }

        /// Become a deep copy of another list, in place: what a parked list is refilled with
        /// (design 37 phase 2), so the store that used to allocate a copy reuses this one.
        public void copyFrom(final List source) {
            clear();
            grow(source.size);
            for (int i = 0; i < source.size; i++) {
                values[i] = Collection.stored(source.values[i]);
            }
            size = source.size;
        }

        @Override
        public String kind() {
            return "list";
        }

        private void grow(final int needed) {
            if (needed > values.length) {
                values = Arrays.copyOf(values, Math.max(needed, values.length * 2));
            }
        }

        /// Entry by entry, canonically.
        @Override
        public boolean equals(final Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof final List list) || list.size != size) {
                return false;
            }
            for (int i = 0; i < size; i++) {
                if (!java.util.Objects.equals(values[i], list.values[i])) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public int hashCode() {
            int hash = 1;
            for (int i = 0; i < size; i++) {
                hash = 31 * hash + java.util.Objects.hashCode(values[i]);
            }
            return hash;
        }

        @Override
        public String toString() {
            return "list" + Arrays.toString(Arrays.copyOf(values, size));
        }
    }

    /// Scalar keys to values, in insertion order — so that a walk over one produces the same bytes
    /// every run. Keys compare canonically (design 35 §5), which is what the variants' `equals`
    /// and `hashCode` now are; a collection is refused as a key.
    ///
    /// Backed by `LinkedHashMap` for now. Whether that survives design 35 phase 3's
    /// run-time work is that phase's measurement to make, not a decision taken here.
    ///
    /// **An XML element is a map too** (design 42 X2, design 52 G3), and its shape is carried here
    /// on purpose: there is one value model for every reader, so a route, `children` and a copy
    /// read an element as they read any map, and no XML type reaches the engine. The shape:
    ///
    /// - Members are named as `ElementMembers` says: `@` and a name for an attribute, `#text`
    ///   for the element's text, a child element by its name. A name that repeats among the
    ///   children is a [List] of them; one that does not is the child's value itself.
    /// - [#markElement] says the map is an element's, so that a route's `[*]` or `[0]` reaches it
    ///   as it reaches a list of one (X3), and `children` leaves its attributes and text out.
    /// - [#cameNext] keeps the order children of different names came in, which grouping by name
    ///   loses, where the reader was asked to keep it (G3).
    ///
    /// What a map cannot hold, text between children, comments, processing instructions and
    /// namespaces, is the seam's `Verbatim`, the record kept as its events. Both marks are copied
    /// with the map and dropped when it is cleared, and every other reader leaves them unset.
    final class Map implements Collection {

        private final java.util.Map<TypedValue, TypedValue> entries = new java.util.LinkedHashMap<>();

        /// Whether the map is an XML element's value, which design 42 X3 reaches by `[*]` or `[0]`
        /// where its name did not repeat among its siblings, as it reaches a list's one element.
        private boolean element;
        /// The names of an element's children, one per child, in the order they came, where its reader
        /// kept it (design 52 G3); null where it did not.
        private java.util.List<TypedValue> order;

        @Override
        public int size() {
            return entries.size();
        }

        /// Say that a child of this name came after those said before it: the XML reader says it of
        /// each child of an element whose order is kept (design 52 G3).
        ///
        /// @param name the child's name, a member of the map
        public void cameNext(final TypedValue name) {
            if (order == null) {
                order = new java.util.ArrayList<>();
            }
            order.add(name);
        }

        /// The names of an element's children in the order they came, one per child, a name repeated
        /// as often as its child was.
        ///
        /// @return the names, not to be changed; or null where no order was kept
        public java.util.List<TypedValue> order() {
            return order == null ? null : java.util.Collections.unmodifiableList(order);
        }

        /// Mark the map as an XML element's value (design 42 X2): where the element's name did not
        /// repeat, X2 made it the one value rather than a list of one, and a route's `[*]` or `[0]`
        /// reaches it all the same (X3), in a value handed on as in the reader (design 52 F2).
        public void markElement() {
            element = true;
        }

        /// Whether the map is an XML element's value, which a route reaches by `[*]` or `[0]` as it
        /// reaches a list of one.
        ///
        /// @return whether [#markElement] marked it, or the map it was copied from
        public boolean isElement() {
            return element;
        }

        /// Bind a key, replacing what it held and answering it — null for a new key. The key must be a scalar.
        public TypedValue put(final TypedValue key, final TypedValue value) {
            return entries.put(Collection.scalar(key, "map key"), value);
        }

        /// The value at a key, or null when unbound.
        public TypedValue get(final TypedValue key) {
            return key == null ? null : entries.get(key);
        }

        /// Whether a key is bound.
        public boolean contains(final TypedValue key) {
            return key != null && entries.containsKey(key);
        }

        /// Unbind a key.
        public void remove(final TypedValue key) {
            if (key != null) {
                entries.remove(key);
            }
        }

        /// The keys, in insertion order, as a list.
        public List keys() {
            final List keys = new List();
            entries.keySet().forEach(keys::append);
            return keys;
        }

        /// Each key and its value, in insertion order, with no list made of them.
        ///
        /// @param action what is done with each
        public void forEach(final java.util.function.BiConsumer<TypedValue, TypedValue> action) {
            entries.forEach(action);
        }

        /// The values, in insertion order, as a list.
        public List values() {
            final List values = new List();
            entries.values().forEach(values::append);
            return values;
        }

        @Override
        public void clear() {
            entries.clear();
            // An emptied map is no element's value: a map built in it after is the author's
            element = false;
            order = null;
        }

        @Override
        public long elements() {
            long total = entries.size();
            for (final TypedValue value : entries.values()) {
                total += Collection.elementsOf(value);
            }
            return total;
        }

        @Override
        public Map copy() {
            final Map made = new Map();
            made.copyFrom(this);
            return made;
        }

        /// Become a deep copy of another map, in place — see [List#copyFrom].
        public void copyFrom(final Map source) {
            entries.clear();
            source.entries.forEach((key, value) -> entries.put(key, Collection.stored(value)));
            element = source.element;
            order = source.order == null ? null : new java.util.ArrayList<>(source.order);
        }

        @Override
        public String kind() {
            return "map";
        }

        @Override
        public boolean equals(final Object other) {
            if (this == other) {
                return true;
            }
            return other instanceof final Map map && entries.equals(map.entries);
        }

        @Override
        public int hashCode() {
            return entries.hashCode();
        }

        @Override
        public String toString() {
            return "map" + entries;
        }
    }

    /// Distinct scalar values, in insertion order. Membership is canonical equality (design 35 §5),
    /// which is what makes `DistinctValues` a set built by `add`. A collection is
    /// refused as a member, so that membership stays O(1).
    final class Set implements Collection {

        private final java.util.Set<TypedValue> members = new java.util.LinkedHashSet<>();

        @Override
        public int size() {
            return members.size();
        }

        /// Add if absent; a no-op if present. The member must be a scalar.
        public void add(final TypedValue value) {
            members.add(Collection.scalar(value, "set member"));
        }

        /// Whether an equal member is present.
        public boolean contains(final TypedValue value) {
            return value != null && members.contains(value);
        }

        /// Drop a member.
        public void remove(final TypedValue value) {
            if (value != null) {
                members.remove(value);
            }
        }

        /// The members, in insertion order, as a list.
        public List values() {
            final List values = new List();
            members.forEach(values::append);
            return values;
        }

        @Override
        public void clear() {
            members.clear();
        }

        @Override
        public long elements() {
            return members.size();
        }

        @Override
        public Set copy() {
            final Set made = new Set();
            made.copyFrom(this);
            return made;
        }

        /// Become a copy of another set, in place — see [List#copyFrom].
        public void copyFrom(final Set source) {
            members.clear();
            members.addAll(source.members);
        }

        @Override
        public String kind() {
            return "set";
        }

        @Override
        public boolean equals(final Object other) {
            if (this == other) {
                return true;
            }
            return other instanceof final Set set && members.equals(set.members);
        }

        @Override
        public int hashCode() {
            return members.hashCode();
        }

        @Override
        public String toString() {
            return "set" + members;
        }
    }

    // -----------------------------------------------------------------------------------
    // Making one
    // -----------------------------------------------------------------------------------

    /// Wrap bytes, saying what they are in: [Utf8Bytes] when that is the engine's text
    /// form already, else [EncodedBytes]. The only place either is constructed, which is
    /// what keeps a UTF-8-compatible tag off `EncodedBytes`.
    static TypedValue of(final byte[] value, final Encoding encoding) {
        return encoding.isUtf8Compatible()
                ? new Utf8Bytes(value)
                : new EncodedBytes(value, encoding);
    }

    /// A range of an array, as a value, without copying (design 37 §5). The caller vouches that
    /// the array is stable for as long as the value is reachable — it is a root match's copy or
    /// a range of one, never the input window itself.
    static TypedValue slice(final byte[] array, final int from, final int to, final Encoding encoding) {
        return new ByteSlice(array, from, to, encoding);
    }

    /// Wrap bytes that are UTF-8 already: a literal, a composite, a function's result.
    static TypedValue utf8(final byte[] value) {
        return new Utf8Bytes(value);
    }

    /// Wrap text, as UTF-8 bytes.
    static TypedValue of(final String value) {
        return new Utf8Bytes(value.getBytes(StandardCharsets.UTF_8));
    }

    // -----------------------------------------------------------------------------------
    // Shared renderings
    // -----------------------------------------------------------------------------------

    /// XPath's constructor rule for text to boolean, shared by both byte variants.
    private static Boolean lexical(final String text) {
        return switch (text.trim()) {
            case "true", "1" -> true;
            case "false", "0" -> false;
            default -> null;
        };
    }

    /// Render a double as the value language does (design/17 §16.8): whole numbers without a
    /// trailing `.0` — but only
    /// while they fit a long, beyond which the cast saturates and would render the wrong number.
    private static String format(final double value) {
        if (value == Math.rint(value) && !java.lang.Double.isInfinite(value)
                && Math.abs(value) < 0x1p63) {
            return Long.toString((long) value);
        }
        return java.lang.Double.toString(value);
    }

    /// Exact epoch milliseconds, truncating nanos, or null when a long cannot hold them.
    private static Long millis(final Instant value) {
        try {
            return Math.addExact(Math.multiplyExact(value.epochSecond(), 1000L),
                    value.nano() / 1_000_000);
        } catch (final ArithmeticException tooWide) {
            return null;
        }
    }

    /// ISO-8601, in the carried offset else `Z`, seconds always present, trailing zero
    /// nanos trimmed — a deterministic rendering rather than `java.time`'s, which drops
    /// `:00` seconds entirely.
    private static String iso(final Instant value) {
        final ZoneOffset offset = value.offsetSeconds() == null
                ? ZoneOffset.UTC
                : ZoneOffset.ofTotalSeconds(value.offsetSeconds());
        final OffsetDateTime dateTime = OffsetDateTime.ofInstant(value.toJavaInstant(), offset);
        final StringBuilder out = new StringBuilder(35);
        // The sign is written separately: %04d would spend the field width on it and render
        // year -44 as "-044".
        final int year = dateTime.getYear();
        if (year < 0) {
            out.append('-');
        }
        out.append(String.format("%04d-%02d-%02dT%02d:%02d:%02d",
                Math.abs(year), dateTime.getMonthValue(), dateTime.getDayOfMonth(),
                dateTime.getHour(), dateTime.getMinute(), dateTime.getSecond()));
        if (value.nano() != 0) {
            String fraction = String.format(".%09d", value.nano());
            while (fraction.endsWith("0")) {
                fraction = fraction.substring(0, fraction.length() - 1);
            }
            out.append(fraction);
        }
        out.append(offset.getTotalSeconds() == 0 ? "Z" : offset.getId());
        return out.toString();
    }
}
