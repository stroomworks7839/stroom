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

    /// Why the fields a read fills are no good for the format, said at compile time: the fields are
    /// the labels of the record templates the read is offered to, known once they have compiled,
    /// after [#check] has taken the route and options. By default any name will do.
    ///
    /// @param fields the fields the read fills, in group order from 1
    /// @return why they are refused, in words for the person who wrote them; null where they will do
    default String checkFields(final List<String> fields) {
        return null;
    }

    /// A reader for one dispatch of a reader's events, made once when the apply-templates compiles,
    /// or as it runs for events handed on, and given only what [#check] and [#checkFields] took. It
    /// is shared by every record template in the mode the events are dispatched into, so it holds
    /// nothing of any one of them.
    ///
    /// @param route   where the records are within each value read
    /// @param options the options the read gives, by name
    /// @param fields  the fields the mode's record templates name, together, in group order from 1,
    ///                and what they read of each (design 51 M15): only that is to be built, and
    ///                every other member skipped as the reader streams past it
    /// @param image   whether any of them reads group 0. An image that has to be made, a
    ///                serialisation of what was read, is made only where it is; one that costs
    ///                nothing, the record's own bytes in the stream, is given either way, since it
    ///                is what places the record and what its body hands on (design 42 §3)
    /// @return the reader
    RecordReader reader(Route route, Map<String, String> options, Projection fields, boolean image);
}
