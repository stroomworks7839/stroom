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

package stroom.shapeshifter.format.json;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordFields;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.Routes;
import stroom.shapeshifter.engine.format.TextInput;
import stroom.shapeshifter.engine.format.WholeStream;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;

import java.util.ArrayList;
import java.util.List;

/// A json dispatch's reader: its routes, the fields read at each, and whether group 0 is, fixed
/// when the templates compile; each region it is opened on a [JsonRecords] of its own.
///
/// The Jackson factory is the one thing shared, and it is immutable: what a reading is in the
/// middle of, its parser and its place on the routes, is the reading's.
///
/// **Held or forward** (design 50 step 3b). A stream over memory whose text is UTF-8 is read where
/// it lies, as it always was. Any other stream is read forward by Jackson's byte parser on the
/// stream itself, held nowhere, so a reading's memory is its record's and Jackson's buffer,
/// whatever the stream's length; text in another encoding is decoded as it is read ([TextInput],
/// 3d), over memory too.
final class JsonReader implements RecordReader, WholeStream.Opener {

    /// How deep a document may nest before it is unreadable: Jackson's own default, named here so
    /// that it is a decision rather than an inheritance, and so that filling a record, which
    /// recurses, can never go deeper than this.
    static final int MAX_DEPTH = 500;

    // Jackson's other limits, on a number's length, a name's and a string's, are raised to
    // WholeStream.LIMIT, the most a held input ever was: past Jackson's defaults P4 reads a number
    // no long holds as its text, and past the limit a value is unreadable, where a stream read
    // forward would otherwise have it take the heap. A string passed over is not held, and is not
    // bounded. Raising them opens no slow path: a big integer is kept as its text and never made a
    // BigInteger, and a long decimal is read by the JDK's linear parser.
    private static final JsonFactory FACTORY = factory(WholeStream.LIMIT);

    private final JsonFactory factory;
    private final int limit;
    private final Routes routes;
    private final RecordFields[] fields;
    private final boolean[] images;
    /// By pick, whether a record is kept as it stood, to be copied (design 52 §10.2).
    private final boolean[] copies;
    /// Whether its readings say what they pass over, to be copied through (design 52 §10.3).
    private final boolean passing;

    /// A reader of one route.
    ///
    /// @param route  where the records are within each top-level value
    /// @param fields the fields the templates name, in group order from 1, and what they read of each
    /// @param image  whether the template reads `image()`, so that each record's compact form is made
    JsonReader(final Route route, final Projection fields, final boolean image) {
        this(route, fields, image, WholeStream.LIMIT);
    }

    /// A reader of one route, its values and images bounded by a limit of the caller's, so that a
    /// test can pass one less than the heap.
    ///
    /// @param route  where the records are within each top-level value
    /// @param fields the fields the templates name, in group order from 1, and what they read of each
    /// @param image  whether the template reads `image()`, so that each record's compact form is made
    /// @param limit  the most a value's text and a record's image may be, past which the record is
    ///               unreadable
    JsonReader(final Route route, final Projection fields, final boolean image, final int limit) {
        this(List.of(new Pick(route, fields, image)), limit);
    }

    /// A reader of routes walked at once (design 51 step 4b2), its values and images bounded by a
    /// limit.
    ///
    /// @param picks each route, within each top-level value, and what is read of the records at it
    /// @param limit the most a value's text and a record's image may be, past which the record is
    ///              unreadable
    JsonReader(final List<Pick> picks, final int limit) {
        this(picks, limit, false);
    }

    /// A reader of routes walked at once, as [#JsonReader(List, int)] makes, whose readings say what
    /// they pass over where it is passing, to be copied through (design 52 §10.3).
    ///
    /// @param picks   as [#JsonReader(List, int)] is given them
    /// @param limit   as [#JsonReader(List, int)] is given it
    /// @param passing whether its readings say what they pass over
    JsonReader(final List<Pick> picks, final int limit, final boolean passing) {
        this.passing = passing;
        this.factory = limit == WholeStream.LIMIT ? FACTORY : factory(limit);
        this.limit = limit;
        final List<Route> routes = new ArrayList<>();
        this.fields = new RecordFields[picks.size()];
        this.images = new boolean[picks.size()];
        this.copies = new boolean[picks.size()];
        for (int pick = 0; pick < picks.size(); pick++) {
            routes.add(picks.get(pick).route());
            fields[pick] = RecordFields.of(picks.get(pick));
            images[pick] = picks.get(pick).image();
            copies[pick] = picks.get(pick).copy();
        }
        this.routes = Routes.of(routes);
    }

    @Override
    public Records open(final TypedValue.Stream stream) {
        if (stream.source() instanceof StreamSource.Memory && !stream.encoding().decodesToUtf8()) {
            return WholeStream.open(stream, this);
        }
        // Opened now, so that the source is this reading's from the start, and a stream read past
        // its start is refused as one held whole is; a source that fails to read is the input's
        // failure, which Jackson must not take for the content's (design 50 §14, 1a). Text in
        // another encoding is decoded as it is read (3d), over memory too.
        final TextInput input;
        try {
            input = TextInput.open(stream);
        } catch (final IllegalStateException e) {
            return Records.unreadable("the content cannot be read: " + e.getMessage());
        }
        return new JsonRecords(factory, made -> made.createParser(ObjectReadContext.empty(), input),
                input::problemAt, routes, fields, images, copies, passing, limit);
    }

    @Override
    public Records open(final byte[] data, final int from, final int to) {
        return new JsonRecords(factory, made -> made.createParser(ObjectReadContext.empty(), data, from,
                to - from), at -> null, routes, fields, images, copies, passing, limit);
    }

    // Jackson's factory, its limits these
    private static JsonFactory factory(final int limit) {
        return JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(MAX_DEPTH)
                        .maxNumberLength(limit)
                        .maxNameLength(limit)
                        .maxStringLength(limit)
                        .build())
                .build();
    }
}
