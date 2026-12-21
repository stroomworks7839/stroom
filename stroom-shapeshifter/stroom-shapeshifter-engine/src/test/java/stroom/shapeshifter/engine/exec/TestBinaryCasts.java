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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.BinaryCast;
import stroom.shapeshifter.engine.match.BinaryCasts;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/// [BinaryCasts#read]: a read at the cursor tells a record the content's end cut short, which
/// more bytes would mend, from one no bytes would.
class TestBinaryCasts {

    @Test
    void aFixedWidthReadWithItsBytesReadsThem() {
        final TypedValue[] into = new TypedValue[1];
        final byte[] data = {1, 0, 0, 0, 9};
        assertThat(BinaryCasts.read(BinaryCast.UINT32LE, data, 0, 0, data.length, into, 0)).isEqualTo(4);
        assertThat(into[0]).isEqualTo(new TypedValue.Integer(1));
    }

    @Test
    void aFixedWidthReadCutByTheEndIsTruncated() {
        final byte[] data = {1, 0, 0};
        assertThat(BinaryCasts.read(BinaryCast.UINT32LE, data, 0, 0, data.length, new TypedValue[1], 0))
                .isEqualTo(BinaryCasts.TRUNCATED);
    }

    @Test
    void aVarintCutByTheEndIsTruncated() {
        // Every byte so far says another follows.
        final byte[] data = {(byte) 0x81, (byte) 0x82};
        assertThat(BinaryCasts.read(BinaryCast.VARINT, data, 0, 0, data.length, new TypedValue[1], 0))
                .isEqualTo(BinaryCasts.TRUNCATED);
    }

    @Test
    void aVarintThatNeverEndsIsAMissNoBytesMend() {
        // Ten bytes, each saying another follows, with more after them.
        final byte[] data = new byte[12];
        Arrays.fill(data, (byte) 0x80);
        assertThat(BinaryCasts.read(BinaryCast.VARINT, data, 0, 0, data.length, new TypedValue[1], 0))
                .isEqualTo(-1);
        // The same ten, ending the content: still past any varint's length, so still a miss.
        assertThat(BinaryCasts.read(BinaryCast.VARINT, data, 0, 0, 10, new TypedValue[1], 0))
                .isEqualTo(-1);
    }

    @Test
    void aVarintEndingInsideTheContentIsRead() {
        final byte[] data = {(byte) 0x81, 0x01, 7};
        assertThat(BinaryCasts.read(BinaryCast.VARINT, data, 0, 0, data.length, new TypedValue[1], 0))
                .isEqualTo(2);
    }
}
