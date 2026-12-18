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
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.value.StreamSource;

import java.util.List;
import java.util.Map;

/// Parquet as a format (design 42 §9d step 2c, design 50 §5): one of the two classes of the package
/// anything outside it can name, the other its Guice module, [ParquetFormatModule]. The reader is
/// parquet-java's, and it and everything it does are the package's own (ruling 3). It seeks,
/// reading its footer first, in a stream that seeks ([ParquetStream]); a stream read once in order
/// it holds whole, which a run never hands it: the engine refuses a run that would (design 51 M1).
public final class ParquetFormat implements RecordFormat {

    /// The format, as Stroom's Guice or a test's registry makes it: it holds nothing, so one serves
    /// every compile at once.
    public ParquetFormat() {
    }

    @Override
    public String name() {
        return "parquet";
    }

    @Override
    public boolean binary() {
        return true;
    }

    @Override
    public StreamSource.Access access() {
        return StreamSource.Access.SEEKABLE;
    }

    @Override
    public boolean takesRoute() {
        return true;
    }

    /// A row is a struct and never a list, so a route starts with a column's name (ruling PQ1).
    @Override
    public String check(final Route route, final Map<String, String> options) {
        final String refused = RecordFormat.super.check(route, options);
        if (refused != null) {
            return refused;
        }
        if (!route.isRoot() && !(route.steps().get(0) instanceof Route.Step.Member)) {
            return "A parquet route starts with a column's name, since a row is never a list: " + route.text();
        }
        return null;
    }

    /// A Parquet file's items are its rows (design 51 M16), each read whole, every column.
    ///
    /// @return `row`
    @Override
    public String item() {
        return "row";
    }

    @Override
    public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
        // No image is made, a row having no bytes of its own (ruling 2), so whether a template reads
        // one does not matter; group 0, the row, is made where a pick reads it (design 52 F3)
        return new ParquetReader(picks);
    }
}
