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


package stroom.shapeshifter.engine.value;

import stroom.shapeshifter.engine.report.TraceRecorder;
import stroom.shapeshifter.engine.text.Encoding;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The stream value (design 50 §3, step 0a): a window onto a source by its start and length,
/// holding no bytes, sliced without copying, and read only explicitly and bounded (S3, S10).
class TestStream {

    private static final byte[] TEXT = "<a>one</a><b>two</b>".getBytes(StandardCharsets.UTF_8);

    @Test
    void aStreamOverMemoryKnowsItsLengthAndReadsItsBytes() throws IOException {
        final TypedValue.Stream stream = TypedValue.Stream.of(TEXT, 0, TEXT.length);

        assertThat(stream.length()).isEqualTo(TEXT.length);
        assertThat(stream.start()).isZero();
        assertThat(stream.isEmpty()).isFalse();
        assertThat(read(stream.open())).isEqualTo("<a>one</a><b>two</b>");
    }

    @Test
    void aSliceIsAWindowOntoTheSameSourceAndCopiesNothing() throws IOException {
        final TypedValue.Stream stream = TypedValue.Stream.of(TEXT, 0, TEXT.length);

        final TypedValue.Stream b = stream.slice(10, 10);
        final TypedValue.Stream two = b.slice(3, 3);
        final TypedValue.Stream rest = stream.slice(10, StreamSource.UNKNOWN);

        assertThat(b.source()).isSameAs(stream.source());
        assertThat(two.start()).isEqualTo(13);
        assertThat(read(two.open())).isEqualTo("two");
        assertThat(rest.length()).isEqualTo(10);
        assertThat(read(rest.open())).isEqualTo("<b>two</b>");
        assertThat(stream.slice(20, 0).isEmpty()).isTrue();
    }

    @Test
    void aSliceOutsideAStreamOfKnownLengthIsRefused() {
        final TypedValue.Stream stream = TypedValue.Stream.of(TEXT, 0, TEXT.length);

        assertThatThrownBy(() -> stream.slice(15, 6))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("20 bytes have no slice of 6 bytes from byte 15");
        assertThatThrownBy(() -> stream.slice(21, StreamSource.UNKNOWN))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("20 bytes have no slice of the rest from byte 21");
        assertThatThrownBy(() -> stream.slice(-1, 2)).isInstanceOf(IllegalArgumentException.class);
        // A stream further into its source has bytes before it, which a slice must not reach back to
        assertThatThrownBy(() -> TypedValue.Stream.of(TEXT, 5, 10).slice(-1, 2))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A slice starts at a place and has a length or none: -1, 2");
    }

    @Test
    void aStreamIsReadWholeOnlyWithinALimit() {
        final TypedValue.Stream stream = TypedValue.Stream.of(TEXT, 0, TEXT.length);

        assertThat(stream.read(20)).isEqualTo(TEXT);
        assertThat(stream.read(19)).as("one byte past the limit").isNull();
        // A forward input of no known length is read up to the limit and one more, to know
        final TypedValue.Stream forward = TypedValue.Stream.over(StreamSource.forward(new ByteArrayInputStream(TEXT)));
        assertThat(forward.length()).isEqualTo(StreamSource.UNKNOWN);
        assertThat(forward.read(5)).isNull();
    }

    @Test
    void aSliceOfAForwardInputReadsItsWindowAndNoMore() throws IOException {
        final TypedValue.Stream forward = TypedValue.Stream.over(StreamSource.forward(new ByteArrayInputStream(TEXT)));

        assertThat(read(forward.slice(3, 3).open())).isEqualTo("one");
        assertThat(read(forward.slice(13, 3).open())).isEqualTo("two");
        assertThatThrownBy(() -> forward.slice(0, 3).open()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aStreamRefusesEveryConversionAsACollectionDoes() {
        // S3: read only explicitly, and bounded; and a holder refuses by throwing (55/C27)
        final TypedValue.Stream stream = TypedValue.Stream.of(TEXT, 0, TEXT.length);

        assertThatThrownBy(stream::asString)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("A stream has no text form; read it with bytes and a limit");
        assertThatThrownBy(stream::asBytes).isInstanceOf(IllegalStateException.class)
                .hasMessage("A stream has no byte form; read it with bytes and a limit");
        assertThatThrownBy(stream::asNumber).isInstanceOf(IllegalStateException.class)
                .hasMessage("A stream has no number form; read it with bytes and a limit");
        assertThatThrownBy(stream::asInteger).isInstanceOf(IllegalStateException.class)
                .hasMessage("A stream has no integer form; read it with bytes and a limit");
        assertThatThrownBy(stream::asBoolean).isInstanceOf(IllegalStateException.class)
                .hasMessage("A stream has no boolean form; read it with bytes and a limit");
    }

    @Test
    void twoStreamsAreEqualAsTheSameWindowOntoTheSameSource() {
        final TypedValue.Stream stream = TypedValue.Stream.of(TEXT, 0, TEXT.length);

        assertThat(stream.slice(3, 3)).isEqualTo(stream.slice(3, 3)).hasSameHashCodeAs(stream.slice(3, 3));
        assertThat(stream.slice(3, 3)).isNotEqualTo(stream.slice(3, 4));
        assertThat(stream.slice(3, 3)).isNotEqualTo(TypedValue.Stream.of(TEXT.clone(), 0, TEXT.length).slice(3, 3));
    }

    @Test
    void theTraceShowsAStreamByWhatItIsAndNeverReadsIt() {
        // A watched run, as the editor's, renders every capture's value
        final TraceRecorder recorder = new TraceRecorder();
        final TypedValue.Stream stream = TypedValue.Stream.of(TEXT, 0, TEXT.length).slice(10, 10);

        recorder.onCapture(1, "t", "payload", stream, 1, -1, 0);

        assertThat(recorder.captures().getFirst().value()).isEqualTo("stream of 10 bytes from byte 10 of memory of "
                                                                     + "20 bytes");
        assertThat(recorder.captures().getFirst().type()).isEqualTo("bytes");
    }

    @Test
    void aSliceFarPastAStreamIsRefusedNotWrappedRound() {
        // 0a's review: from + count overflowed, and let the slice through
        final TypedValue.Stream stream = TypedValue.Stream.of(TEXT, 0, TEXT.length);

        assertThatThrownBy(() -> stream.slice(1, Long.MAX_VALUE)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aStreamsReaderHasNoMarkSoCannotBeCutShortByOne() throws IOException {
        // 0a's review: mark and reset passed through, and the window's count was not restored
        try (InputStream in = TypedValue.Stream.of(TEXT, 0, TEXT.length).slice(0, 10).open()) {
            assertThat(in.markSupported()).isFalse();
            assertThatThrownBy(in::reset).isInstanceOf(IOException.class);
            assertThat(in.readAllBytes()).hasSize(10);
        }
    }

    @Test
    void aReadOfNoBytesIsNoBytesNotTheEnd() throws IOException {
        // InputStream's contract: a read of length 0 returns 0, at the end or not
        try (InputStream in = TypedValue.Stream.of(TEXT, 0, TEXT.length).slice(0, 2).open()) {
            in.readAllBytes();
            assertThat(in.read(new byte[4], 0, 0)).isZero();
        }
    }

    @Test
    void aStreamOfKnownLengthWhoseSourceEndsShortIsAnErrorNotAShortRead() {
        // 0a's review: a slice of a forward input past its end read short, in silence
        final TypedValue.Stream past = TypedValue.Stream.over(StreamSource.forward(new ByteArrayInputStream(TEXT)))
                .slice(13, 100);

        assertThatThrownBy(() -> past.read(200))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The stream's source ended 7 bytes into it, short of its 100");
    }

    @Test
    void aNegativeLimitIsRefusedByName() {
        final TypedValue.Stream forward = TypedValue.Stream.over(StreamSource.forward(new ByteArrayInputStream(TEXT)));

        assertThatThrownBy(() -> forward.read(-2))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A read's limit is a count of bytes, not -2");
    }

    @Test
    void aForwardStreamReadPastItsLimitIsUsedUpByTheRead() {
        // S10: past the limit is an error, so the bytes the read took to know are not given back
        final TypedValue.Stream forward = TypedValue.Stream.over(StreamSource.forward(new ByteArrayInputStream(TEXT)));

        assertThat(forward.read(5)).isNull();
        assertThatThrownBy(forward::open).isInstanceOf(IllegalStateException.class).hasMessageContaining("is gone");
    }

    @Test
    void aStreamIsNoMapKeyNorSetMemberNorCastToText() {
        // 0a's review: a stream passed for a scalar where a collection is refused (S3)
        final TypedValue.Stream stream = TypedValue.Stream.of(TEXT, 0, TEXT.length);

        assertThatThrownBy(() -> new TypedValue.Map().put(stream, TypedValue.of("x")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A stream cannot be a map key; only a scalar can");
        assertThatThrownBy(() -> new TypedValue.Set().add(stream))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A stream cannot be a set member; only a scalar can");
        assertThatThrownBy(() -> Comparisons.cast(stream, stroom.shapeshifter.config.Cast.STRING))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("A stream cannot be cast to STRING");
    }

    private static String read(final InputStream in) throws IOException {
        try (in) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void aStreamReadInTheEncodingItIsAlreadyReadInIsItself() {
        // A capture handed on is read once for every line that hands it on (design 50 step 2e)
        final TypedValue.Stream stream = TypedValue.Stream.of("abc".getBytes(StandardCharsets.UTF_8), 0, 3);

        assertThat(stream.in(stream.encoding())).isSameAs(stream);
        final TypedValue.Stream latin = stream.in(Encoding.LATIN_1);
        assertThat(latin).isNotSameAs(stream);
        assertThat(latin.encoding()).isEqualTo(Encoding.LATIN_1);
        assertThat(latin.in(Encoding.LATIN_1)).isSameAs(latin);
    }
}
