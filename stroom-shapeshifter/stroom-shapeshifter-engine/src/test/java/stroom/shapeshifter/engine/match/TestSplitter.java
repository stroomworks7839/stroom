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

package stroom.shapeshifter.engine.match;

import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.ByteSource;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/// [Splitter#split] says whether the end of the content may have decided the field it found: a
/// token its scan tested ran past the end, every byte before the end agreeing with it. Only the
/// tests the scan makes count, in the state it makes them in.
class TestSplitter {

    private static final byte[] COMMA = bytes(",");

    @Test
    void anEscapeCutAtTheDelimiterIsCutShort() {
        // The scan tests the escape ";ee" at 3 before the delimiter there: the end cut it
        assertThat(cutShort("abc;e", bytes(";"), bytes(";ee"), null, null)).isTrue();
    }

    @Test
    void bytesThatDisagreeWithTheTokenDecideIt() {
        assertThat(cutShort("abc;x", bytes(";"), bytes(";ee"), null, null)).isFalse();
    }

    @Test
    void aTokenFarFromTheEndIsNotCutShort() {
        assertThat(cutShort("abc;eez;dd", bytes(";"), bytes(";ee"), null, null)).isFalse();
    }

    @Test
    void aTokenAfterTheDelimiterFoundIsNotTested() {
        // The field ends at 3; the escape cut at 5 is the next field's
        assertThat(cutShort("abc;d;", bytes(";"), bytes(";ee"), null, null)).isFalse();
    }

    @Test
    void aContainerOpeningCutShortIsCutShort() {
        assertThat(cutShort("ab,<", COMMA, null, bytes(",<<"), bytes(">>"))).isTrue();
        assertThat(cutShort("ab,x", COMMA, null, bytes(",<<"), bytes(">>"))).isFalse();
    }

    @Test
    void aContainerClosingOutsideAContainerIsNotTested() {
        // Outside a container the scan tests the opening, not the closing ",>>"
        assertThat(cutShort("abcde,>", COMMA, null, bytes("<<"), bytes(",>>"))).isFalse();
    }

    @Test
    void aContainerClosingInsideAContainerIsTested() {
        assertThat(cutShort("<<ab,>", COMMA, null, bytes("<<"), bytes(",>>"))).isTrue();
    }

    @Test
    void anEscapedByteIsNotTestedForAToken() {
        // The escape at 0 makes the byte at 4 literal; the escape that would begin there is not tested
        assertThat(cutShort("e,xye,x", COMMA, bytes("e,xy"), null, null)).isFalse();
    }

    @Test
    void aFieldWithNoTokensIsNeverCutShort() {
        assertThat(cutShort("abc,", COMMA, null, null, null)).isFalse();
    }

    @Test
    void theFieldIsTheSameWhetherAskedOrNot() {
        final byte[] data = bytes("abc;e");
        final MatchResult asked = Splitter.split(data, 0, data.length, bytes(";"), bytes(";ee"), null, null,
                Encoding.UTF_8, new ByteSource.Slicing(data), new boolean[1]);
        final MatchResult unasked = Splitter.split(data, 0, data.length, bytes(";"), bytes(";ee"), null, null,
                Encoding.UTF_8, new ByteSource.Slicing(data));
        assertThat(asked.advance()).isEqualTo(unasked.advance()).isEqualTo(4);
        assertThat(asked.group(1).asString()).isEqualTo(unasked.group(1).asString()).isEqualTo("abc");
    }

    @Test
    void eachSplitSaysAfresh() {
        final boolean[] cut = {true};
        final byte[] data = bytes("abc,");
        Splitter.split(data, 0, data.length, COMMA, null, null, null, Encoding.UTF_8,
                new ByteSource.Slicing(data), cut);
        assertThat(cut[0]).isFalse();
    }

    private static boolean cutShort(final String content,
                                    final byte[] delimiter,
                                    final byte[] escape,
                                    final byte[] containerStart,
                                    final byte[] containerEnd) {
        final byte[] data = bytes(content);
        final boolean[] cut = new boolean[1];
        Splitter.split(data, 0, data.length, delimiter, escape, containerStart, containerEnd, Encoding.UTF_8,
                new ByteSource.Slicing(data), cut);
        return cut[0];
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
