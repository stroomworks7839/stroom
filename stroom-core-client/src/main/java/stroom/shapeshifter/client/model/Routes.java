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
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Route.Step;

import java.util.ArrayList;
import java.util.List;

/// A reader's route as its form shows it (design 42 §9c, F-Q1, PQ1): typed as text, read by the
/// config module's own parser, and shown back as the steps that parser found. Nothing here reads
/// route text itself, nor says which routes a format takes: the match's own constructor does,
/// which refuses a parquet route that starts anywhere but a column. An empty box is the root,
/// which a configuration says by leaving `select` out.
public final class Routes {

    /// The first crumb of a json route: where each one starts (ruling P2).
    public static final String START = "each top-level value";

    /// The first crumb of a parquet route: where each one starts (ruling PQ1).
    public static final String ROWS = "each row";

    /// The first crumb of an xml route: where each one starts (ruling X3).
    public static final String ROOTS = "each root element";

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

    /// A reader's match, made by the model's own constructor, which says which routes it takes.
    ///
    /// @param kind   [MatchKind#JSON], [MatchKind#PARQUET] or [MatchKind#XML].
    /// @param select The route.
    /// @param fields The fields it lists.
    /// @return The match.
    /// @throws ConfigException where the format takes no such route, saying why.
    public static MatchExpression.Native match(final MatchKind kind, final Route select, final List<String> fields) {
        switch (kind) {
            case PARQUET:
                return new MatchExpression.Native.Parquet(select, fields);
            case XML:
                return new MatchExpression.Native.Xml(select, fields);
            default:
                return new MatchExpression.Native.Json(select, fields);
        }
    }

    /// Why a form's text is no route for a kind, for the box to say under it.
    ///
    /// @param kind [MatchKind#JSON], [MatchKind#PARQUET] or [MatchKind#XML].
    /// @param text The text as typed.
    /// @return The parser's reason, or the match's, or null where the text is a route the kind
    ///         takes.
    public static String refusal(final MatchKind kind, final String text) {
        try {
            match(kind, read(text), List.of());
            return null;
        } catch (final ConfigException e) {
            return e.getMessage();
        }
    }

    /// Why a field's name is no field of a reader's match, for the name prompt to say: the model's
    /// own reason, as a route's is the box's (design 42 3f's review). An xml match takes no name
    /// with a prefix.
    ///
    /// @param kind [MatchKind#JSON], [MatchKind#PARQUET] or [MatchKind#XML].
    /// @param name The name as typed.
    /// @return The match's reason, or null where the kind takes the name.
    public static String fieldRefusal(final MatchKind kind, final String name) {
        try {
            match(kind, Route.ROOT, List.of(name));
            return null;
        } catch (final ConfigException e) {
            return e.getMessage();
        }
    }

    /// Where a kind's routes start, as the box's placeholder and the first crumb say it.
    ///
    /// @param kind [MatchKind#JSON], [MatchKind#PARQUET] or [MatchKind#XML].
    /// @return [#ROWS] for parquet, [#ROOTS] for xml, [#START] for json.
    public static String start(final MatchKind kind) {
        switch (kind) {
            case PARQUET:
                return ROWS;
            case XML:
                return ROOTS;
            default:
                return START;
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
    /// @param kind  [MatchKind#JSON], [MatchKind#PARQUET] or [MatchKind#XML], which says where it
    ///              starts.
    /// @param route The route.
    /// @return The crumbs, in order, the first always the kind's [#start].
    public static List<String> crumbs(final MatchKind kind, final Route route) {
        final String start = start(kind);
        final List<String> crumbs = new ArrayList<>();
        crumbs.add(start);
        for (final Step step : route.steps()) {
            if (step instanceof final Step.Member member) {
                crumbs.add(readsAsAStep(member.name(), start)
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
    private static boolean readsAsAStep(final String name, final String start) {
        if (name.equals(start) || name.equals(EVERY)) {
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
