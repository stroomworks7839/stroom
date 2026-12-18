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

package stroom.shapeshifter.config;

import java.util.ArrayList;
import java.util.List;

/// A route through a tree to the records a reader's call reads (design 42 §2a, ruling 8): a
/// position, never a query. Each step is a member by name, every element of an array, or one
/// element by index, and that is the whole grammar, grown only by a ruling.
///
/// Spelt as member names joined by `.`, with `[*]` for every element, `[n]` for one, and
/// `["a.b"]` for a name the plain form cannot spell (ruling P1): `orders[*]`,
/// `payload.events[*]`, `items[0]`. There is no `$`: a route starts at the value it is read
/// from, and the route with no steps is that value itself. The steps are the parser's facts,
/// for whatever renders or walks a route, so nothing else reads route text.
///
/// @param steps the steps from the value the route starts at, in order
public record Route(List<Step> steps) {

    /// The route with no steps: the value it starts at.
    public static final Route ROOT = new Route(List.of());

    /// A route of these steps, checked: a list, and no step missing from it.
    public Route {
        if (steps == null) {
            throw new ConfigException("A route needs its steps, even none");
        }
        for (final Step step : steps) {
            if (step == null) {
                throw new ConfigException("A route's steps cannot be missing: " + steps);
            }
        }
        steps = List.copyOf(steps);
    }

    /// Read a route as a configuration spells it.
    ///
    /// @param text the route, as written
    /// @return its steps
    /// @throws ConfigException where the text is no route, saying at which character and why
    public static Route parse(final String text) {
        if (text == null || text.isEmpty()) {
            throw new ConfigException(
                    "An empty route is no route: a path match with none, \"match\": \"path\", reads the value"
                    + " a route starts at");
        }
        if (text.charAt(0) == '$') {
            throw refused(text, 0, "a route has no '$': it starts at the value it is read from, so '"
                                   + text + "' is written without it, from the first name");
        }
        final List<Step> steps = new ArrayList<>();
        int at = 0;
        while (at < text.length()) {
            final char c = text.charAt(at);
            if (c == '[') {
                at = bracket(text, at, steps);
            } else if (c == '.') {
                if (steps.isEmpty()) {
                    throw refused(text, at, "a route starts with a name or a bracket, not '.'");
                }
                at = member(text, at + 1, steps);
            } else if (steps.isEmpty()) {
                at = member(text, at, steps);
            } else {
                throw refused(text, at, "a step follows '.' or is in brackets");
            }
        }
        return new Route(steps);
    }

    /// The route as a configuration spells it, each name plainly where it can be.
    ///
    /// @return the route's text, which [#parse] reads back to this route
    public String text() {
        final StringBuilder text = new StringBuilder();
        for (final Step step : steps) {
            if (step instanceof final Step.Member member) {
                if (plain(member.name(), text.length() == 0)) {
                    if (text.length() > 0) {
                        text.append('.');
                    }
                    text.append(member.name());
                } else {
                    text.append("[\"").append(escaped(member.name())).append("\"]");
                }
            } else if (step instanceof Step.Each) {
                text.append("[*]");
            } else if (step instanceof final Step.Index index) {
                text.append('[').append(index.index()).append(']');
            }
        }
        return text.toString();
    }

    /// Whether the route has no steps, and so is the value it starts at.
    ///
    /// @return whether this is [#ROOT]
    public boolean isRoot() {
        return steps.isEmpty();
    }

    // A plain name, from `from` to the next '.' or '['.
    private static int member(final String text, final int from, final List<Step> steps) {
        int at = from;
        while (at < text.length() && text.charAt(at) != '.' && text.charAt(at) != '[') {
            final char c = text.charAt(at);
            if (c == ']' || c == '"') {
                throw refused(text, at, "'" + c + "' cannot be in a plain name; write the name as [\"...\"]");
            }
            at++;
        }
        if (at == from) {
            throw refused(text, from, "a name is missing here");
        }
        final String name = text.substring(from, at);
        if (Character.isWhitespace(name.charAt(0)) || Character.isWhitespace(name.charAt(name.length() - 1))) {
            throw refused(text, Character.isWhitespace(name.charAt(0)) ? from : at - 1,
                    "a plain name does not start or end with a space, which is likely a slip; a name that "
                    + "does is written [\"...\"]");
        }
        if ("*".equals(name)) {
            throw refused(text, from, "a name is never a wildcard: [*] is every element of an array, and a "
                                      + "member named * is written [\"*\"]");
        }
        steps.add(new Step.Member(name));
        return at;
    }

    // A bracketed step, '[' at `open`: every element, one by index, or a quoted name.
    private static int bracket(final String text, final int open, final List<Step> steps) {
        final int at = open + 1;
        if (at >= text.length()) {
            throw refused(text, open, "'[' is not closed");
        }
        final char c = text.charAt(at);
        if (c == '*') {
            close(text, at + 1);
            steps.add(new Step.Each());
            return at + 2;
        }
        if (c >= '0' && c <= '9') {
            int end = at;
            long index = 0;
            while (end < text.length() && text.charAt(end) >= '0' && text.charAt(end) <= '9') {
                index = index * 10 + (text.charAt(end) - '0');
                if (index > Integer.MAX_VALUE) {
                    throw refused(text, at, "an index this large is no element of any array");
                }
                end++;
            }
            close(text, end);
            steps.add(new Step.Index((int) index));
            return end + 1;
        }
        if (c == '"') {
            final StringBuilder name = new StringBuilder();
            int end = at + 1;
            while (end < text.length() && text.charAt(end) != '"') {
                if (text.charAt(end) == '\\') {
                    end++;
                    if (end >= text.length() || text.charAt(end) != '"' && text.charAt(end) != '\\') {
                        throw refused(text, end - 1, "in a quoted name, '\\' escapes only '\"' and '\\'");
                    }
                }
                name.append(text.charAt(end));
                end++;
            }
            if (end >= text.length()) {
                throw refused(text, at, "the quoted name is not closed");
            }
            if (name.length() == 0) {
                throw refused(text, at, "a quoted name cannot be empty");
            }
            close(text, end + 1);
            steps.add(new Step.Member(name.toString()));
            return end + 2;
        }
        throw refused(text, at, "a bracket holds *, an index or a quoted name; a route selects by "
                                + "position, never by a test of a value");
    }

    private static void close(final String text, final int at) {
        if (at >= text.length() || text.charAt(at) != ']') {
            throw refused(text, at, "']' was expected here");
        }
    }

    // Whether a name can be written plainly: what parse reads back as this one member.
    private static boolean plain(final String name, final boolean first) {
        if (name.isEmpty() || "*".equals(name) || first && name.charAt(0) == '$'
            || Character.isWhitespace(name.charAt(0)) || Character.isWhitespace(name.charAt(name.length() - 1))) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            final char c = name.charAt(i);
            if (c == '.' || c == '[' || c == ']' || c == '"') {
                return false;
            }
        }
        return true;
    }

    private static String escaped(final String name) {
        return name.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static ConfigException refused(final String text, final int at, final String why) {
        return new ConfigException("Route '" + text + "' cannot be read at character " + (at + 1)
                                   + " of the route: " + why);
    }

    /// One step of a route.
    public sealed interface Step permits Step.Member, Step.Each, Step.Index {

        /// The member of an object with this name.
        ///
        /// @param name the member's name, which may be anything a JSON key can be but empty
        record Member(String name) implements Step {

            /// A member step, checked: it has a name.
            public Member {
                if (name == null || name.isEmpty()) {
                    throw new ConfigException("A route's member name cannot be empty");
                }
            }
        }

        /// Every element of an array, each one a node the route reaches.
        record Each() implements Step {

        }

        /// One element of an array, counted from 0.
        ///
        /// @param index the element's place
        record Index(int index) implements Step {

            /// An index step, checked: it counts from 0.
            public Index {
                if (index < 0) {
                    throw new ConfigException("A route's index cannot be negative: " + index);
                }
            }
        }
    }
}
