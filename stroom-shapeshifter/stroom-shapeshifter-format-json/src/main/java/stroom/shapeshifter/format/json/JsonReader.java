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
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.WholeStream;
import stroom.shapeshifter.engine.value.TypedValue;

import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/// A json template's reader: its route, the fields it reads, and whether it reads group 0, fixed
/// when the template compiles; each region it is opened on a [JsonRecords] of its own.
///
/// The Jackson factory is the one thing shared, and it is immutable: what a reading is in the
/// middle of, its parser and its place on the route, is the reading's.
final class JsonReader implements RecordReader, WholeStream.Opener {

    /// How deep a document may nest before it is unreadable: Jackson's own default, named here so
    /// that it is a decision rather than an inheritance, and so that filling a record, which
    /// recurses, can never go deeper than this.
    static final int MAX_DEPTH = 500;

    // Jackson's other limits, on a number's length, a name's and a string's, are lifted: the
    // input bounds them already (Run.NATIVE_WHOLE_LIMIT at the root, the content handed on
    // elsewhere), and past one Jackson refuses the document, where P4 reads a number no long
    // holds as its text. Lifting them opens no slow path: a big integer is kept as its text and
    // never made a BigInteger, and a long decimal is read by the JDK's linear parser.
    private static final JsonFactory FACTORY = JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder()
                    .maxNestingDepth(MAX_DEPTH)
                    .maxNumberLength(Integer.MAX_VALUE)
                    .maxNameLength(Integer.MAX_VALUE)
                    .maxStringLength(Integer.MAX_VALUE)
                    .build())
            .build();

    private final Route.Step[] route;
    private final Map<String, Integer> groups;
    private final boolean image;

    /// A reader for one template.
    ///
    /// @param route  where the records are within each top-level value
    /// @param fields the fields the template reads, in group order from 1
    /// @param image  whether the template reads group 0, so that each record's compact form is made
    JsonReader(final Route route, final List<String> fields, final boolean image) {
        this.route = route.steps().toArray(new Route.Step[0]);
        this.groups = new HashMap<>();
        for (int i = 0; i < fields.size(); i++) {
            this.groups.putIfAbsent(fields.get(i), i + 1);
        }
        this.image = image;
    }

    @Override
    public Records open(final TypedValue.Stream stream) {
        return WholeStream.openText(stream, this);
    }

    @Override
    public Records open(final byte[] data, final int from, final int to) {
        return new JsonRecords(FACTORY, data, from, to, route, groups, image);
    }
}
