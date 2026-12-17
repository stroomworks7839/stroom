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
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordFields;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.Routes;
import stroom.shapeshifter.engine.format.TextInput;
import stroom.shapeshifter.engine.format.WholeStream;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import com.ctc.wstx.api.WstxInputProperties;
import com.ctc.wstx.stax.WstxInputFactory;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import javax.xml.stream.XMLInputFactory;

/// An xml dispatch's reader: its routes and the fields read at each, fixed when the templates
/// compile; each region it is opened on an [XmlRecords] of its own.
///
/// The Woodstox factory is the one thing shared, configured once and never again, which is what
/// makes it safe to share: what a reading is in the middle of, its parser and its place on the
/// routes, is the reading's.
///
/// **Held or forward** (design 50 step 3c). A stream over memory whose text is UTF-8 is read where
/// it lies, its records' images slices of it that cost nothing to give, whether the template
/// reads them or not. Any other stream is read forward, held nowhere, each record's image a copy
/// of its bytes made only where a template at its route reads `image()` (Q-S2); text in another encoding is
/// decoded as it is read ([TextInput], 3d), over memory too. A value's text and a record's image
/// are bounded, as JSON's are.
final class XmlReader implements RecordReader, WholeStream.Opener {

    /// How deep a document may nest before it is unreadable: JSON's bound, so that building a
    /// record, which recurses, can never go deeper than this.
    static final int MAX_DEPTH = 500;

    /// Hardened as Stroom's own SAX factory is: no document type is read, so no entity beyond the
    /// five XML predefines is ever expanded and nothing outside the input is ever fetched. A
    /// document that declares one is refused by the reading, which sees it first. The documents
    /// of an input are read in turn (X4); names are local, a namespace bound but not part of one
    /// (X7); text, CDATA and entities are one run of text.
    private static final XMLInputFactory FACTORY = factory(WholeStream.LIMIT);

    private final XMLInputFactory factory;
    private final int limit;
    private final Routes routes;
    private final int[] picks;
    private final RecordFields[] fields;
    private final boolean[] images;
    /// By pick, whether a record's events are kept as it is read, to be copied as it stood.
    private final boolean[] copies;
    /// By pick, whether a record's elements keep the order their children came in (design 52 G3).
    private final boolean[] orders;
    /// Whether its readings say what they pass over, to be copied through (design 52 §10.3).
    private final boolean passing;
    private final boolean image;

    /// A reader of one route.
    ///
    /// @param route  where the records are within each document's root element
    /// @param fields the fields the templates name, in group order from 1, and what they read of each
    /// @param image  whether the template reads `image()`, so that a record read forward is given its
    ///               bytes
    XmlReader(final Route route, final Projection fields, final boolean image) {
        this(route, fields, image, WholeStream.LIMIT);
    }

    /// A reader of one route, its text and images bounded by a limit of the caller's, so that a test
    /// can pass one less than the heap.
    ///
    /// @param route  where the records are within each document's root element
    /// @param fields the fields the templates name, in group order from 1, and what they read of each
    /// @param image  whether the template reads `image()`, so that a record read forward is given its
    ///               bytes
    /// @param limit  the most a text and a record's image read forward may be, past which the
    ///               record is unreadable
    XmlReader(final Route route, final Projection fields, final boolean image, final int limit) {
        this(List.of(new Pick(route, fields, image)), limit);
    }

    /// A reader of routes walked at once (design 51 step 4b2), as XML reads them ([XmlRoutes]), its
    /// text and images bounded by a limit.
    ///
    /// @param picks each route, within each document's root element, and what is read of the
    ///              records at it, which [XmlFormat#checkRoutes] took
    /// @param limit the most a text and a record's image read forward may be, past which the
    ///              record is unreadable
    XmlReader(final List<Pick> picks, final int limit) {
        this(picks, limit, false);
    }

    /// A reader of routes walked at once, as [#XmlReader(List, int)] makes, whose readings say what
    /// they pass over where it is passing, to be copied through (design 52 §10.3).
    ///
    /// @param picks   as [#XmlReader(List, int)] is given them
    /// @param limit   as [#XmlReader(List, int)] is given it
    /// @param passing whether its readings say what they pass over
    XmlReader(final List<Pick> picks, final int limit, final boolean passing) {
        this.passing = passing;
        this.factory = limit == WholeStream.LIMIT ? FACTORY : factory(limit);
        this.limit = limit;
        // A route that reaches nothing as XML reads it is walked by none
        final List<Route> read = new ArrayList<>();
        final List<Integer> walked = new ArrayList<>();
        this.fields = new RecordFields[picks.size()];
        this.images = new boolean[picks.size()];
        this.copies = new boolean[picks.size()];
        this.orders = new boolean[picks.size()];
        boolean any = false;
        for (int pick = 0; pick < picks.size(); pick++) {
            final Route asRead = XmlRoutes.asRead(picks.get(pick).route());
            if (asRead != null) {
                read.add(asRead);
                walked.add(pick);
            }
            fields[pick] = RecordFields.of(picks.get(pick));
            images[pick] = picks.get(pick).image();
            copies[pick] = picks.get(pick).copy();
            orders[pick] = picks.get(pick).ordered();
            any |= images[pick];
        }
        this.routes = Routes.of(read);
        this.picks = new int[walked.size()];
        for (int route = 0; route < walked.size(); route++) {
            this.picks[route] = walked.get(route);
        }
        this.image = any;
    }

    @Override
    public Records open(final TypedValue.Stream stream) {
        if (stream.source() instanceof StreamSource.Memory && !stream.encoding().decodesToUtf8()) {
            return WholeStream.open(stream, this);
        }
        // Opened now, so that the source is this reading's from the start, and a stream read past
        // its start is refused as one held whole is; a source that fails to read is the input's
        // failure, which Woodstox must not take for the content's (design 50 §14, 1a). Text in
        // another encoding is decoded as it is read (3d), over memory too.
        final TextInput input;
        try {
            input = TextInput.open(stream);
        } catch (final IllegalStateException e) {
            return Records.unreadable("the content cannot be read: " + e.getMessage());
        }
        return new XmlRecords(factory, new Utf8Reader(input, image, limit), null, 0, input::problemAt, images, copies,
                orders, passing, limit, routes, picks, fields);
    }

    @Override
    public Records open(final byte[] data, final int from, final int to) {
        return new XmlRecords(factory, new Utf8Reader(new ByteArrayInputStream(data, from, to - from), false, limit),
                data, from, at -> null, new boolean[images.length], copies, orders, passing, limit, routes,
                picks, fields);
    }

    // Woodstox's factory, the most text it reads at once this limit. Woodstox counts a text it passes
    // over against the limit a buffer at a time, so the limit bounds a text read, not one passed
    // over: 300 MiB, 2.1 GB and 4.4 GB of text in an element passed over were read under the
    // 256 MiB limit (design 50 step 3c), as JSON passes over a string of any length unheld
    private static XMLInputFactory factory(final int limit) {
        final WstxInputFactory factory = new WstxInputFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        factory.setProperty(WstxInputProperties.P_INPUT_PARSING_MODE, WstxInputProperties.PARSING_MODE_DOCUMENTS);
        factory.setProperty(WstxInputProperties.P_MAX_ELEMENT_DEPTH, MAX_DEPTH);
        factory.setProperty(WstxInputProperties.P_MAX_TEXT_LENGTH, limit);
        return factory;
    }
}
