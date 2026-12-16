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

package stroom.shapeshifter.format.parquet;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.Routes;
import stroom.shapeshifter.engine.format.WholeStream;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.ArrayList;
import java.util.List;

/// A parquet dispatch's reader: its routes and the fields read at each, fixed when the templates
/// compile; each region it is opened on a [ParquetRecords] of its own. Nothing is shared between
/// readings but these, which are immutable.
final class ParquetReader implements RecordReader, WholeStream.Opener {

    private final Routes routes;
    private final Projection[] fields;
    private final List<String>[] names;
    private final boolean[] records;

    /// A reader of one route.
    ///
    /// @param route  where the records are within each row
    /// @param fields the fields the templates name, in group order from 1, and what they read of each
    ParquetReader(final Route route, final Projection fields) {
        this(List.of(new Pick(route, fields, false)));
    }

    /// A reader of routes walked at once (design 51 step 4b2).
    ///
    /// @param picks each route, within each row, and what is read of the records at it
    @SuppressWarnings("unchecked")
    ParquetReader(final List<Pick> picks) {
        final List<Route> routes = new ArrayList<>();
        this.fields = new Projection[picks.size()];
        this.names = new List[picks.size()];
        this.records = new boolean[picks.size()];
        for (int pick = 0; pick < picks.size(); pick++) {
            final Pick each = picks.get(pick);
            routes.add(each.route());
            // An item is a row read whole (design 51 M16), which is what a whole projection is, and
            // so is a record read as group 0 (design 52 F3), whose fields are its members
            fields[pick] = each.item() || each.record() ? Projection.WHOLE : each.fields();
            names[pick] = each.fields().names();
            records[pick] = each.record();
        }
        this.routes = Routes.of(routes);
    }

    /// The records of a stream: one held in memory read in place, one that seeks read by seeking
    /// in it ([ParquetStream]), and one read once in order held whole, which only a caller of the
    /// reader itself hands it: the engine refuses a run that would (design 51 M1).
    @Override
    public Records open(final TypedValue.Stream stream) {
        if (stream.source() instanceof StreamSource.Memory
            || stream.source().access() != StreamSource.Access.SEEKABLE
            || stream.length() == StreamSource.UNKNOWN) {
            return WholeStream.open(stream, this);
        }
        return new ParquetRecords(new ParquetStream(stream), routes, fields, names, records);
    }

    @Override
    public Records open(final byte[] data, final int from, final int to) {
        return new ParquetRecords(new ParquetBuffer(data, from, to), routes, fields, names, records);
    }
}
