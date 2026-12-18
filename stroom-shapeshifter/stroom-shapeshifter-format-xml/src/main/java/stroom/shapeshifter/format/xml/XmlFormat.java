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
import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.WholeStream;
import stroom.shapeshifter.engine.value.StreamSource;

import java.util.List;
import java.util.Map;

/// XML as a format (design 42 §9e step 3b, design 50 §5): one of the two classes of the package
/// anything outside it can name, the other its Guice module, [XmlFormatModule]. The reader is
/// Woodstox's, and it and everything it does are the package's own (ruling 3). It reads in order: a
/// stream over memory where it lies, any other forward, held nowhere (design 50 step 3c).
public final class XmlFormat implements RecordFormat {

    /// The format, as Stroom's Guice or a test's registry makes it: it holds nothing, so one serves
    /// every compile at once.
    public XmlFormat() {
    }

    /// The XML reader keeps a record's events as it reads it, where a pick copies (design 52 §10.2).
    @Override
    public boolean keepsRecords() {
        return true;
    }

    /// An XML name with `@` is an attribute's, and a copy of it writes the attribute.
    ///
    /// @param name the name, as a route or a label writes it
    /// @return whether it names an attribute
    @Override
    public boolean copiesAttribute(final String name) {
        return XmlRoutes.attribute(name);
    }

    @Override
    public String name() {
        return "xml";
    }

    @Override
    public StreamSource.Access access() {
        return StreamSource.Access.FORWARD;
    }

    @Override
    public boolean takesRoute() {
        return true;
    }

    /// A route is JSON's grammar, but an attribute or `#text` holds no members, so no step after one
    /// reaches anything but that one value (3e's review); and a name is an element's or attribute's
    /// local name (X7), so one with a prefix is refused, to be free to mean something later.
    @Override
    public String check(final Route route, final Map<String, String> options) {
        final String refused = RecordFormat.super.check(route, options);
        if (refused != null) {
            return refused;
        }
        boolean text = false;
        for (final Route.Step step : route.steps()) {
            if (text && (step instanceof Route.Step.Member
                         || step instanceof final Route.Step.Index index && index.index() != 0)) {
                return "An xml route reaches nothing past an attribute or an element's #text, which are text and"
                       + " hold no members: " + route.text();
            }
            if (step instanceof final Route.Step.Member member) {
                if (prefixed(member.name())) {
                    return unprefixed(member.name(), "its route " + route.text());
                }
                text = XmlRoutes.text(member.name());
            }
        }
        return null;
    }

    /// A field is an element's or attribute's local name (X7), so one with a prefix is refused.
    @Override
    public String checkFields(final List<String> fields) {
        for (final String field : fields) {
            if (prefixed(field)) {
                return unprefixed(field, "the fields its record templates read");
            }
        }
        return null;
    }

    /// Routes that could be walked at once as written may not be as XML reads them ([XmlRoutes]): a
    /// name without an index is each element of it, so `a.b` and `a[*].b` reach the same elements;
    /// and an element's `#text` is known only at its end, so a route to it cannot go beside one into
    /// its children.
    ///
    /// @param routes the routes a mode's paths pick
    /// @return why they cannot be read at once, naming the two that clash, or null where they can
    @Override
    public String checkRoutes(final List<Route> routes) {
        return XmlRoutes.clash(routes);
    }

    /// An XML document's item is its root element (design 51 M16), built whole as its value is (X2).
    ///
    /// @return `element`
    @Override
    public String item() {
        return "element";
    }

    @Override
    public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
        // A record's image is its own bytes (X5): free over a region held, and copied as read, where
        // a template reads it, over a stream read forward (Q-S2); group 0 is the record (design 52 F3)
        return new XmlReader(picks, WholeStream.LIMIT);
    }

    /// The XML reader says what it passes over, and keeps a record as it stood where its pick says
    /// (design 52 §10.3).
    ///
    /// @param picks   each route the mode's paths are at, and what they read of the records
    /// @param options the options the read gives, by name
    /// @return a reader whose readings say what they pass over
    @Override
    public RecordReader passing(final List<Pick> picks, final Map<String, String> options) {
        return new XmlReader(picks, WholeStream.LIMIT, true);
    }

    // Whether a name has a prefix, which a local name has not (X7)
    private static boolean prefixed(final String name) {
        return name.indexOf(':') >= 0;
    }

    // Why a prefixed name names nothing
    private static String unprefixed(final String name, final String where) {
        return "An xml read names elements and attributes by their local name, without a prefix, so '" + name
               + "' in " + where + " names nothing: write it without the prefix";
    }
}
