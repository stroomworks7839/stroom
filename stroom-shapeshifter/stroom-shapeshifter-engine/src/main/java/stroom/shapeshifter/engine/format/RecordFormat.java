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

package stroom.shapeshifter.engine.format;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.function.Kind;
import stroom.shapeshifter.engine.function.Signature;
import stroom.shapeshifter.engine.value.StreamSource;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// A format a configuration can read records from, as a plug-in (design 50 §5, S7): registered by
/// name, it says what it needs of a stream and what it takes, checks what it is given, and makes
/// each template that reads it a [RecordReader].
///
/// The engine holds this and names no format: formats live with the libraries they wrap, each in
/// a module of its own, and reach the engine through this package and a few value classes alone
/// (S9, P2). A format is shared by every compile that registers it, at once, so it holds nothing a
/// compile or a reading changes.
///
/// To an author a format is a function, called by its name as a registered function is (design 51
/// M20): it takes bytes and returns its events, [#SIGNATURE], reading those bytes and nothing else.
public interface RecordFormat {

    /// What a format is called with and returns: one argument, bytes, and its events.
    Signature SIGNATURE = Signature.of(Kind.EVENTS, Kind.BYTES);

    /// The format's name, as a configuration says it: `json`, `xml`, `parquet`.
    ///
    /// @return the name, unique in a registry
    String name();

    /// How the format reads a stream: [StreamSource.Access#FORWARD] where it reads in order,
    /// buffering what it must; [StreamSource.Access#SEEKABLE] where it must seek, as Parquet does
    /// to read its footer first.
    ///
    /// @return the access it needs
    StreamSource.Access access();

    /// Whether what the format reads is bytes no encoding describes, as Parquet's are: a document
    /// that reads it from its input (design 50 §15) is handed the input as stored, never text that
    /// a reader element before it decoded, nor transcoded.
    ///
    /// @return true for a binary format; false by default, a text format's
    default boolean binary() {
        return false;
    }

    /// Whether a route means anything to the format: where its records are within each value it
    /// reads. A format whose records are its values has none.
    ///
    /// @return true where it takes a route
    boolean takesRoute();

    /// The options the format takes, which the editor renders as its form.
    ///
    /// @return the options, none by default
    default List<FormatOption> options() {
        return List.of();
    }

    /// Whether the format's reader keeps a record's events as it reads it, where a pick asks, so that
    /// a template may copy it as it stood (design 52 §10.2).
    ///
    /// @return false by default: a format with no form as it stands keeps nothing to copy
    default boolean keepsRecords() {
        return false;
    }

    /// Whether a name, copied, writes an attribute: a template's label of its record, or the last
    /// name of the route it matches. The compile judges by it where a copy may stand in an element
    /// (design 52 §10.10), since which names are attributes' is the format's own convention.
    ///
    /// @param name the name, as a route or a label writes it
    /// @return false by default: a format of no attributes copies content
    default boolean copiesAttribute(final String name) {
        return false;
    }

    /// Why a route or options are no good for the format, said at compile time and in the editor.
    /// By default an option the format does not take, and a route where it takes none, are
    /// refused; a format that checks more says so and asks this too.
    ///
    /// @param route   where the records are, as the template says
    /// @param options the options the template gives, by name
    /// @return why they are refused, in words for the person who wrote them; null where they will do
    default String check(final Route route, final Map<String, String> options) {
        if (!takesRoute() && !route.isRoot()) {
            return "The " + name() + " format takes no route, and was given " + route.text();
        }
        final Set<String> taken = new HashSet<>();
        for (final FormatOption option : options()) {
            taken.add(option.name());
        }
        for (final String given : options.keySet()) {
            if (!taken.contains(given)) {
                return "The " + name() + " format takes no option '" + given + "'";
            }
        }
        return null;
    }

    /// Why routes are no good walked at once by the format, said at compile time once [#check] has
    /// taken each: a mode's paths at several routes are read by one reader (design 51 step 4b2). By
    /// default any will do that do not [Routes#clash], which the compile has refused already.
    ///
    /// @param routes the routes, each distinct
    /// @return why they are refused, in words for the person who wrote them; null where they will do
    default String checkRoutes(final List<Route> routes) {
        return null;
    }

    /// Why the fields a read fills are no good for the format, said at compile time: the fields are
    /// the labels of the path templates at one route the read is offered to, known once they have
    /// compiled, after [#check] has taken the route and options. By default any name will do.
    ///
    /// @param fields the fields the read fills, in group order from 1
    /// @return why they are refused, in words for the person who wrote them; null where they will do
    default String checkFields(final List<String> fields) {
        return null;
    }

    /// A reader as [#reader] makes, that also says what it passes over between and around its
    /// records ([Records#PASSED]), so that a dispatch copies through what no template takes
    /// (design 52 §10.3); its records are kept as they stood where their picks say.
    ///
    /// @param picks   as [#reader] is given them
    /// @param options as [#reader] is given them
    /// @return the reader, or null by default: a format with no form as it stands has nothing to pass
    default RecordReader passing(final List<Pick> picks, final Map<String, String> options) {
        return null;
    }

    /// A reader for one dispatch of a reader's events, made once when the apply-templates compiles,
    /// or as it runs for events handed on, and given only what [#check], [#checkRoutes] and
    /// [#checkFields] took. It is shared by every path template in the mode the events are
    /// dispatched into, so it holds nothing of any one of them.
    ///
    /// Its records are at each pick's route, walked at once, and each is told by the pick's index
    /// ([Records#next]): its fields are that pick's, by that pick's groups.
    ///
    /// @param picks   each route the mode's paths are at, distinct and none clashing with another
    ///                ([Routes#clash]), and what they read of the records it reaches
    /// @param options the options the read gives, by name
    /// @return the reader
    RecordReader reader(List<Pick> picks, Map<String, String> options);

    /// What the format's items are, as a message names one: what a `for-each` over its events
    /// yields (design 51 M16), each built whole, a Parquet file's rows, a JSON document's top-level
    /// values, an XML document's root element.
    ///
    /// @return the item, in the singular: `row`, `value`, `element`; `item` by default
    default String item() {
        return "item";
    }

    /// A reader of the format's items, for a `for-each` over its events (design 51 M16): each is a
    /// record at the root, the format's own value read, built whole as group 1 and no image, so
    /// the items are decoded whole. A format whose items lie elsewhere says so here.
    ///
    /// @param options the options the call gives, by name
    /// @return the reader
    default RecordReader items(final Map<String, String> options) {
        return reader(List.of(Pick.items(Route.ROOT)), options);
    }

    /// A reader of the records at one route, as [#reader(List, Map)] makes it.
    ///
    /// @param route   where the records are within each value read
    /// @param options the options the read gives, by name
    /// @param fields  the fields the mode's path templates name, together, in group order from 1,
    ///                and what they read of each (design 51 M15)
    /// @param image   whether any of them reads its records' images
    /// @return the reader
    default RecordReader reader(final Route route,
                                final Map<String, String> options,
                                final Projection fields,
                                final boolean image) {
        return reader(List.of(new Pick(route, fields, image)), options);
    }
}
