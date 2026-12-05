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
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.WholeStream;
import stroom.shapeshifter.engine.value.TypedValue;

import com.ctc.wstx.api.WstxInputProperties;
import com.ctc.wstx.stax.WstxInputFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.xml.stream.XMLInputFactory;

/// An xml template's reader: its route and the fields it reads, fixed when the template compiles;
/// each region it is opened on an [XmlRecords] of its own.
///
/// The Woodstox factory is the one thing shared, configured once and never again, which is what
/// makes it safe to share: what a reading is in the middle of, its parser and its place on the
/// route, is the reading's. Group 0 is always the record's own bytes (X5), which cost nothing to
/// give, so whether the template reads it is not asked.
final class XmlReader implements RecordReader, WholeStream.Opener {

    /// How deep a document may nest before it is unreadable: JSON's bound, so that building a
    /// record, which recurses, can never go deeper than this.
    static final int MAX_DEPTH = 500;

    /// Hardened as Stroom's own SAX factory is: no document type is read, so no entity beyond the
    /// five XML predefines is ever expanded and nothing outside the input is ever fetched. A
    /// document that declares one is refused by the reading, which sees it first. The documents
    /// of an input are read in turn (X4); names are local, a namespace bound but not part of one
    /// (X7); text, CDATA and entities are one run of text.
    private static final XMLInputFactory FACTORY = factory();

    private final Route.Step[] route;
    private final Map<String, Integer> groups;

    /// A reader for one template.
    ///
    /// @param route  where the records are within each document's root element
    /// @param fields the fields the template reads, in group order from 1
    XmlReader(final Route route, final List<String> fields) {
        this.route = route.steps().toArray(new Route.Step[0]);
        this.groups = new HashMap<>();
        for (int i = 0; i < fields.size(); i++) {
            this.groups.putIfAbsent(fields.get(i), i + 1);
        }
    }

    @Override
    public Records open(final TypedValue.Stream stream) {
        return WholeStream.openText(stream, this);
    }

    @Override
    public Records open(final byte[] data, final int from, final int to) {
        return new XmlRecords(FACTORY, data, from, to, route, groups);
    }

    private static XMLInputFactory factory() {
        final WstxInputFactory factory = new WstxInputFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        factory.setProperty(WstxInputProperties.P_INPUT_PARSING_MODE, WstxInputProperties.PARSING_MODE_DOCUMENTS);
        factory.setProperty(WstxInputProperties.P_MAX_ELEMENT_DEPTH, MAX_DEPTH);
        return factory;
    }
}
