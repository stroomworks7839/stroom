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

package stroom.shapeshifter.engine.match;

import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.ByteSource;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.Arrays;

/// Splitting on a delimiter, with quoting and escaping.
///
/// This is the CSV problem generalised: a separator that stops being a separator inside a
/// quoted region, and an escape character that makes the next character literal wherever it
/// appears. Doing it with a regex is possible and miserable; doing it with a scan is neither.
///
/// Every split produces three groups, which is what lets one configuration ask for the raw
/// field and another for the cleaned one:
/// - **0** — everything consumed, delimiter included
/// - **1** — the content before the delimiter, with any surrounding quotes removed
/// - **2** — the same, with escape characters removed too
/// The last field of a region has no delimiter after it, and is still a field.
public final class Splitter {

    private Splitter() {
    }

    /// Find the next field.
    ///
    /// @param data           the buffer
    /// @param from           where to start
    /// @param to             where the searchable region ends
    /// @param delimiter      the separator
    /// @param escape         makes the next character literal, or null
    /// @param containerStart opens a region where the delimiter is literal, or null
    /// @param containerEnd   closes that region, or null
    /// @param encoding       what the bytes are in: the tag on every group
    /// @return the field, or null if there is nothing left to read
    public static MatchResult split(final byte[] data,
                                    final int from,
                                    final int to,
                                    final byte[] delimiter,
                                    final byte[] escape,
                                    final byte[] containerStart,
                                    final byte[] containerEnd,
                                    final Encoding encoding,
                                    final ByteSource source) {
        return split(data, from, to, delimiter, escape, containerStart, containerEnd, encoding, source, null);
    }

    /// Find the next field, and say whether the end of the content may have decided it: whether
    /// a token the scan tested, an escape, a container's opening or closing or the delimiter, ran
    /// past the end with every byte before it agreeing, so more bytes could have made it the
    /// token. The field found is the same either way; over a window onto longer input, one the
    /// end may have decided is provisional (design 54 §5.1).
    ///
    /// @param data           the buffer
    /// @param from           where to start
    /// @param to             where the searchable region ends
    /// @param delimiter      the separator
    /// @param escape         makes the next character literal, or null
    /// @param containerStart opens a region where the delimiter is literal, or null
    /// @param containerEnd   closes that region, or null
    /// @param encoding       what the bytes are in: the tag on every group
    /// @param cutShort       set to whether a token tested was cut short by the end, in its first
    ///                       element; or null, where nobody asks
    /// @return the field, or null if there is nothing left to read
    public static MatchResult split(final byte[] data,
                                    final int from,
                                    final int to,
                                    final byte[] delimiter,
                                    final byte[] escape,
                                    final byte[] containerStart,
                                    final byte[] containerEnd,
                                    final Encoding encoding,
                                    final ByteSource source,
                                    final boolean[] cutShort) {
        if (cutShort != null) {
            cutShort[0] = false;
        }
        if (from >= to || delimiter.length == 0) {
            return null;
        }

        // The overwhelmingly common case — a one-byte separator, nothing quoted, nothing
        // escaped — is a single scan for a byte, and worth not paying the general machinery for.
        if (delimiter.length == 1 && escape == null && containerStart == null) {
            return splitOnByte(data, from, to, delimiter[0], encoding, source);
        }

        boolean inContainer = false;
        boolean hasStartContainer = false;
        int scan = from;

        if (containerStart != null && tested(data, from, to, containerStart, cutShort)) {
            hasStartContainer = true;
            inContainer = true;
            scan = from + containerStart.length;
        }

        // An int[] and a count, not a List<Integer>: this runs per field of every delimited
        // row, and a boxed Integer per escape is a lot of objects for a value that is an offset.
        // Null until the field has an escape in it, which most do not.
        int[] escapes = null;
        int escapeCount = 0;
        boolean escaped = false;
        int lastContainerEnd = -1;

        while (scan < to) {
            if (escape != null && !escaped && tested(data, scan, to, escape, cutShort)) {
                if (escapes == null) {
                    escapes = new int[4];
                } else if (escapeCount == escapes.length) {
                    escapes = Arrays.copyOf(escapes, escapeCount * 2);
                }
                escapes[escapeCount++] = scan;
                escaped = true;
                scan += escape.length;
                continue;
            }
            if (escaped) {
                escaped = false;
                scan++;
                continue;
            }
            if (inContainer && containerEnd != null && tested(data, scan, to, containerEnd, cutShort)) {
                inContainer = false;
                lastContainerEnd = scan;
                scan += containerEnd.length;
                continue;
            }
            if (!inContainer && containerStart != null && tested(data, scan, to, containerStart, cutShort)) {
                inContainer = true;
                scan += containerStart.length;
                continue;
            }
            if (!inContainer && tested(data, scan, to, delimiter, cutShort)) {
                return build(data, from, scan, delimiter.length, hasStartContainer,
                        containerStart, containerEnd, escape, escapes, escapeCount, false,
                        lastContainerEnd, encoding, source);
            }
            scan++;
        }

        return build(data, from, to, 0, hasStartContainer,
                containerStart, containerEnd, escape, escapes, escapeCount, true, lastContainerEnd,
                encoding, source);
    }

    private static MatchResult splitOnByte(final byte[] data,
                                           final int from,
                                           final int to,
                                           final byte delimiter,
                                           final Encoding encoding,
                                           final ByteSource source) {
        for (int i = from; i < to; i++) {
            if (data[i] == delimiter) {
                // Groups 1 and 2 are the same bytes here, so they are the same value: one
                // object per field fewer on the hottest delimiter path.
                // One value for the field and its delimiter, and the field is a range of it
                // (design 37 §5, phase 3d): one copy over the window where there were two.
                final TypedValue.Bytes whole = (TypedValue.Bytes) source.slice(from, i + 1, encoding);
                final TypedValue content = whole.range(0, i - from);
                return new MatchResult(new TypedValue[]{whole, content, content}, i + 1 - from, 0);
            }
        }
        final TypedValue content = source.slice(from, to, encoding);
        return new MatchResult(new TypedValue[]{content, content, content}, to - from, 0);
    }

    private static MatchResult build(final byte[] data,
                                     final int from,
                                     final int delimiterPos,
                                     final int delimiterLength,
                                     final boolean hasStartContainer,
                                     final byte[] containerStart,
                                     final byte[] containerEnd,
                                     final byte[] escape,
                                     final int[] escapes,
                                     final int escapeCount,
                                     final boolean isLast,
                                     final int lastContainerEnd,
                                     final Encoding encoding,
                                     final ByteSource source) {
        final int matchEnd = isLast ? delimiterPos : delimiterPos + delimiterLength;

        final int contentStart = hasStartContainer ? from + containerStart.length : from;
        int contentEnd = delimiterPos;

        // A closing quote immediately before the delimiter closes the field. If the bytes there
        // are not the closing quote, fall back to the last one seen — which is how a field like
        // "a","b" still ends where the quoting says it does rather than where the scan stopped.
        //
        // Only a field that opened with the container has a closing quote to trim. An unquoted
        // field that merely happens to end in the container byte — a"b" — is text, and trimming
        // it would silently eat a byte the author wrote.
        if (hasStartContainer && containerEnd != null && contentEnd >= containerEnd.length + contentStart) {
            final int candidate = contentEnd - containerEnd.length;
            if (matchesAt(data, candidate, delimiterPos + containerEnd.length, containerEnd)) {
                contentEnd = candidate;
            } else if (lastContainerEnd >= 0) {
                contentEnd = lastContainerEnd;
            }
        }

        // One value for the match, and the field is a range of it (design 37 §5, phase 3d).
        // Group 2 is group 1 with the escapes stripped, and the same value when there are none;
        // a stripped field is a new array whatever the source, so it is a whole value.
        final TypedValue.Bytes whole = (TypedValue.Bytes) source.slice(from, matchEnd, encoding);
        final TypedValue content = whole.range(contentStart - from, Math.max(contentStart, contentEnd) - from);
        final TypedValue unescaped = escapeCount == 0
                ? content
                : TypedValue.of(stripEscapes(data, contentStart, contentEnd, escape.length,
                        escapes, escapeCount), encoding);

        return new MatchResult(new TypedValue[]{whole, content, unescaped}, matchEnd - from, 0);
    }

    private static byte[] stripEscapes(final byte[] data,
                                       final int start,
                                       final int end,
                                       final int escapeLength,
                                       final int[] escapes,
                                       final int escapeCount) {
        final byte[] result = new byte[Math.max(0, end - start)];
        int written = 0;
        int cursor = 0;
        int i = start;
        while (i < end) {
            while (cursor < escapeCount && escapes[cursor] < i) {
                cursor++;
            }
            if (cursor < escapeCount && escapes[cursor] == i) {
                i += escapeLength;
                cursor++;
            } else {
                result[written++] = data[i++];
            }
        }
        return Arrays.copyOf(result, written);
    }

    // Whether a token is at a position; where it runs past the end with every byte before the end
    // agreeing, the end decided that it is not, which is said in cutShort
    private static boolean tested(final byte[] data,
                                  final int pos,
                                  final int to,
                                  final byte[] token,
                                  final boolean[] cutShort) {
        if (cutShort != null && pos + token.length > to && !cutShort[0]) {
            cutShort[0] = agreesToTheEnd(data, pos, to, token);
        }
        return matchesAt(data, pos, to, token);
    }

    private static boolean agreesToTheEnd(final byte[] data, final int pos, final int to, final byte[] token) {
        for (int i = pos; i < to; i++) {
            if (data[i] != token[i - pos]) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesAt(final byte[] data, final int pos, final int to, final byte[] pattern) {
        if (pos + pattern.length > to) {
            return false;
        }
        for (int i = 0; i < pattern.length; i++) {
            if (data[pos + i] != pattern[i]) {
                return false;
            }
        }
        return true;
    }
}
