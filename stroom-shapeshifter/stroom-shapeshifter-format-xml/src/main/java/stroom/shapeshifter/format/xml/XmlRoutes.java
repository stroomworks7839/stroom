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


package stroom.shapeshifter.format.xml;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.format.ElementMembers;
import stroom.shapeshifter.engine.format.Routes;

import java.util.ArrayList;
import java.util.List;

/// Routes as XML reads them (X3), written out so that they are walked as any format's are
/// ([Routes]): each step that names an element followed by the step over the elements of that name
/// among their siblings, an index where the route gives one and every element where it does not,
/// since a name repeated is gone into at each; and no step over one element, which is a list of
/// one: `[*]` and `[0]` are that element, and any other index nothing. The root element is a list
/// of one too, and an attribute or `#text`, text, is one value.
///
/// So `a.b` is read as `a[*].b[*]`, `a[1][0]` as `a[1]`, and `@id[*]` as `@id`; `a[*][1]` reaches
/// nothing.
final class XmlRoutes {

    /// The member an element's text is, beside its children or attributes (X2).
    static final String TEXT = ElementMembers.TEXT;

    private XmlRoutes() {
    }

    /// A route as XML reads it.
    ///
    /// @param route the route as written, which [XmlFormat#check] took
    /// @return the route written out, or null where it reaches nothing
    static Route asRead(final Route route) {
        final List<Route.Step> steps = route.steps();
        final List<Route.Step> read = new ArrayList<>();
        int at = overOne(steps, 0);
        while (at >= 0 && at < steps.size()) {
            final Route.Step.Member member = (Route.Step.Member) steps.get(at);
            read.add(member);
            at++;
            if (text(member.name())) {
                // Text is one value, and nothing lies past it but steps over a list of one
                at = overOne(steps, at);
                return at < 0 || at < steps.size() ? null : new Route(read);
            }
            if (at < steps.size() && !(steps.get(at) instanceof Route.Step.Member)) {
                read.add(steps.get(at));
                at++;
            } else {
                read.add(new Route.Step.Each());
            }
            at = overOne(steps, at);
        }
        return at < 0 ? null : new Route(read);
    }

    /// Why routes cannot be walked at once as XML reads them, though they could as written: two
    /// that reach an element together or one inside the other's once a name is each element of it,
    /// and one to an element's `#text` beside one into its children, whose text is known only at
    /// its end, after them.
    ///
    /// @param routes the routes as written, each taken by [XmlFormat#check]
    /// @return why, or null where they will do
    static String clash(final List<Route> routes) {
        final List<Route> read = new ArrayList<>();
        final List<Route> written = new ArrayList<>();
        for (final Route route : routes) {
            final Route asRead = asRead(route);
            if (asRead != null) {
                read.add(asRead);
                written.add(route);
            }
        }
        final int[] clash = Routes.clash(read);
        if (clash != null) {
            return "the xml routes " + shown(written.get(clash[0])) + " and " + shown(written.get(clash[1]))
                   + " reach an element together, or one inside the other's, as xml reads them: a name"
                   + " without an index is each element of that name, and one element a list of one";
        }
        for (int text = 0; text < read.size(); text++) {
            final List<Route.Step> steps = read.get(text).steps();
            if (steps.isEmpty() || !(steps.getLast() instanceof final Route.Step.Member last)
                || !TEXT.equals(last.name())) {
                continue;
            }
            // The element whose text it is, and any route that goes on into its children
            final Route element = new Route(steps.subList(0, steps.size() - 1));
            for (int into = 0; into < read.size(); into++) {
                final List<Route.Step> along = read.get(into).steps();
                if (along.size() > element.steps().size()
                    && along.get(element.steps().size()) instanceof final Route.Step.Member child
                    && !text(child.name()) && Routes.clash(List.of(element, read.get(into))) != null) {
                    return "an xml route to an element's #text cannot go beside one into its children, as "
                           + shown(written.get(text)) + " and " + shown(written.get(into)) + " do: its text is"
                           + " known only at its end, after them";
                }
            }
        }
        return null;
    }

    /// Whether a name is an attribute's.
    ///
    /// @param name the member's name
    /// @return true where it is
    static boolean attribute(final String name) {
        return ElementMembers.isAttribute(name);
    }

    /// Whether a name is text, an attribute or an element's `#text`, which holds no members.
    ///
    /// @param name the member's name
    /// @return true where it is
    static boolean text(final String name) {
        return attribute(name) || TEXT.equals(name);
    }

    // Past the steps over one value from `at`, to the next that names a member or the route's end;
    // -1 where one of them is an index other than 0, which reaches nothing
    private static int overOne(final List<Route.Step> steps, final int from) {
        int at = from;
        while (at < steps.size() && !(steps.get(at) instanceof Route.Step.Member)) {
            if (steps.get(at) instanceof final Route.Step.Index index && index.index() != 0) {
                return -1;
            }
            at++;
        }
        return at;
    }

    private static String shown(final Route route) {
        return "'" + route.text() + "'";
    }
}
