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
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Route.Step;

import java.util.ArrayList;
import java.util.List;

/// A json match's route as its form shows it (design 42 §9c, F-Q1): typed as text, read by the
/// config module's own parser, and shown back as the steps that parser found. Nothing here reads
/// route text itself; an empty box is the root, which a configuration says by leaving `select` out.
public final class Routes {

    /// The first crumb of every route: where each one starts (ruling P2).
    public static final String START = "each top-level value";

    // The crumb of a [*] step
    private static final String EVERY = "every element";
    // The start of the crumb of an [n] step
    private static final String ELEMENT = "element ";

    private Routes() {
    }

    /// The route a form's text says.
    ///
    /// @param text The text as typed.
    /// @return The route, [Route#ROOT] for an empty box or one of spaces alone: the author emptied
    ///         it, where the parser would read a name with a space at its end.
    /// @throws ConfigException where the text is no route, saying at which character and why.
    public static Route read(final String text) {
        return text == null || text.trim().isEmpty()
                ? Route.ROOT
                : Route.parse(text);
    }

    /// Why a form's text is no route, for the box to say under it.
    ///
    /// @param text The text as typed.
    /// @return The parser's reason, or null where the text is a route.
    public static String refusal(final String text) {
        try {
            read(text);
            return null;
        } catch (final ConfigException e) {
            return e.getMessage();
        }
    }

    /// The text a form shows for a route: what [Route#text()] writes, and empty for the root.
    ///
    /// @param route The route.
    /// @return Its text.
    public static String written(final Route route) {
        return route.isRoot()
                ? ""
                : route.text();
    }

    /// The route as a breadcrumb: where it starts, then a crumb per step. A member's crumb is its
    /// name, quoted where it would read as a step's or the start's.
    ///
    /// @param route The route.
    /// @return The crumbs, in order, the first always [#START].
    public static List<String> crumbs(final Route route) {
        final List<String> crumbs = new ArrayList<>();
        crumbs.add(START);
        for (final Step step : route.steps()) {
            if (step instanceof final Step.Member member) {
                crumbs.add(readsAsAStep(member.name())
                        ? "\"" + member.name() + "\""
                        : member.name());
            } else if (step instanceof Step.Each) {
                crumbs.add(EVERY);
            } else if (step instanceof final Step.Index index) {
                crumbs.add(ELEMENT + index.index());
            }
        }
        return crumbs;
    }

    // Whether a member's name is a crumb another step, or the start, is shown as
    private static boolean readsAsAStep(final String name) {
        if (name.equals(START) || name.equals(EVERY)) {
            return true;
        }
        if (!name.startsWith(ELEMENT) || name.length() == ELEMENT.length()) {
            return false;
        }
        for (int i = ELEMENT.length(); i < name.length(); i++) {
            if (!Character.isDigit(name.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
