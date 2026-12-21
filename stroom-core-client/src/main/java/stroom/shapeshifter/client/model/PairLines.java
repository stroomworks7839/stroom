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

package stroom.shapeshifter.client.model;

import stroom.shapeshifter.config.ConfigException;

import java.util.ArrayList;
import java.util.List;

/// Pairs of text as a form shows them, one `from = to` a line: a translate's replacements and a
/// map declaration's entries (design 59 E2).
///
/// The spelling is exact both ways, so a pair shown and read back is the pair it was: one space
/// either side of the first `=` and no more, so a value that is a space, or ends in one (`, ` for
/// `,`), survives; and control characters spelt as [ControlEscapes] spells them, because a text
/// area cannot hold them. A `=` in a `from` is spelt `\=`, so the first `=` not so spelt
/// separates, and a key holding one survives too.
public final class PairLines {

    private PairLines() {
    }

    /// Pairs as the form shows them.
    ///
    /// @param pairs the pairs
    /// @return one `from = to` a line, with no line after the last
    public static String print(final List<Pair> pairs) {
        final StringBuilder out = new StringBuilder();
        for (final Pair pair : pairs) {
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(ControlEscapes.escape(pair.from()).replace("=", "\\="))
                    .append(" = ")
                    .append(ControlEscapes.escape(pair.to()));
        }
        return out.toString();
    }

    /// The form's lines as pairs, blank lines skipped.
    ///
    /// @param text the lines
    /// @param what what a line is, for a refusal: `A replacement`, `A map entry`
    /// @return the pairs, in the order written
    /// @throws ConfigException where a line has no `=`
    public static List<Pair> read(final String text, final String what) {
        final List<Pair> pairs = new ArrayList<>();
        for (final String raw : text.split("\r?\n", -1)) {
            if (raw.trim().isEmpty()) {
                continue;
            }
            final int at = separator(raw);
            if (at < 0) {
                throw new ConfigException(what + " is 'from = to': " + raw.trim());
            }
            pairs.add(new Pair(ControlEscapes.unescape(unescapeEquals(dropOneSpaceBefore(raw.substring(0, at)))),
                    ControlEscapes.unescape(dropOneSpaceAfter(raw.substring(at + 1)))));
        }
        return pairs;
    }

    // The first `=` that is not escaped: a backslash takes the character after it, so `\\=` is a
    // backslash and then the separator
    private static int separator(final String line) {
        for (int i = 0; i < line.length(); i++) {
            final char c = line.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '=') {
                return i;
            }
        }
        return -1;
    }

    // A `from` with its `\=` back to `=`, every other escape left for ControlEscapes
    private static String unescapeEquals(final String text) {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                final char next = text.charAt(i + 1);
                if (next != '=') {
                    out.append(c);
                }
                out.append(next);
                i++;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    // The text before the separator, less the single space the form writes there
    private static String dropOneSpaceBefore(final String text) {
        return text.endsWith(" ")
                ? text.substring(0, text.length() - 1)
                : text;
    }

    // The text after the separator, less the single space the form writes there
    private static String dropOneSpaceAfter(final String text) {
        return text.startsWith(" ")
                ? text.substring(1)
                : text;
    }

    /// A pair of text.
    ///
    /// @param from what is replaced, or a map's key
    /// @param to   what replaces it, or the key's value
    public record Pair(String from, String to) {

    }
}
