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


package stroom.shapeshifter.regex.internal.chars;

/// The one evaluation of the zero-width assertions, which every engine delegates to: an assertion
/// depends only on the data and the position, so one implementation serves them all.
public final class Assertions {

    private Assertions() {
    }

    /// Whether evaluating `kind` at `pos` examines the region's end, so that its answer could
    /// differ were the region longer: an end assertion at the end, or a word boundary whose
    /// following character the end cuts. The start assertions look backwards and never do.
    ///
    /// @param kind  the assertion
    /// @param data  the input
    /// @param pos   where it is evaluated
    /// @param to    the region's end
    /// @param reach the form's [ByteForm#reach()].
    /// @return true if the answer may depend on what lies past `to`.
    public static boolean examinesEnd(final AssertionKind kind,
                                      final byte[] data,
                                      final int pos,
                                      final int to,
                                      final int reach) {
        return switch (kind) {
            case START_INPUT, START_LINE, PREVIOUS_MATCH_END -> false;
            case END_INPUT, END_LINE -> pos >= to;
            // A word boundary reads the character after it.
            case WORD_BOUNDARY, NOT_WORD_BOUNDARY, WORD_BOUNDARY_ASCII, NOT_WORD_BOUNDARY_ASCII -> reach == 1
                    ? pos >= to
                    : Utf8.reachesEnd(data, pos, to);
        };
    }

    /// Whether `kind` holds at `pos`. Shared by every engine — an assertion depends
    /// only on the data and the position, so one implementation serves them all — except
    /// `\G`, which depends on the search and is evaluated by the engines that support it
    /// before delegating here.
    ///
    /// @param kind       the assertion, never `\G`
    /// @param data       the input
    /// @param regionFrom the region's start
    /// @param to         the region's end
    /// @param pos        where it is evaluated
    /// @param form       the encoding's byte form, which says what a word character is
    /// @return true if the assertion holds at `pos`
    public static boolean holds(final AssertionKind kind,
                                final byte[] data,
                                final int regionFrom,
                                final int to,
                                final int pos,
                                final ByteForm form) {
        return switch (kind) {
            case START_INPUT -> pos == regionFrom;
            case START_LINE -> pos == regionFrom || data[pos - 1] == '\n';
            case END_INPUT -> pos == to;
            case END_LINE -> pos == to || data[pos] == '\n';
            case WORD_BOUNDARY -> Words.atBoundary(data, regionFrom, to, pos, true, form);
            case NOT_WORD_BOUNDARY -> !Words.atBoundary(data, regionFrom, to, pos, true, form);
            case WORD_BOUNDARY_ASCII -> Words.atBoundary(data, regionFrom, to, pos, false, form);
            case NOT_WORD_BOUNDARY_ASCII -> !Words.atBoundary(data, regionFrom, to, pos, false, form);
            // Depends on the search, not only the data; the engines that support it evaluate
            // it before delegating here, and no other engine ever receives it.
            case PREVIOUS_MATCH_END -> throw new IllegalStateException(
                    "\\G reached an engine that cannot evaluate it");
        };
    }
}
