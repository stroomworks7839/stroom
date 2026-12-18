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

import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.WholeStream;
import stroom.shapeshifter.engine.value.StreamSource;

import java.util.List;
import java.util.Map;

/// JSON as a format (design 42 §9b step 1c, design 50 §5): one of the two classes of the package
/// anything outside it can name, the other its Guice module, [JsonFormatModule]. The reader is
/// Jackson's streaming parser, and it and everything it does are the package's own (ruling 3). It
/// reads in order: a stream over memory where it lies, any other forward, held nowhere (design 50
/// step 3b).
public final class JsonFormat implements RecordFormat {

    /// The format, as Stroom's Guice or a test's registry makes it: it holds nothing, so one serves
    /// every compile at once.
    public JsonFormat() {
    }

    @Override
    public String name() {
        return "json";
    }

    @Override
    public StreamSource.Access access() {
        return StreamSource.Access.FORWARD;
    }

    @Override
    public boolean takesRoute() {
        return true;
    }

    /// A JSON document's items are its top-level values (design 51 M16), each built whole.
    ///
    /// @return `value`
    @Override
    public String item() {
        return "value";
    }

    /// The JSON reader keeps a record as Stroom's `JSONParser` writes it, where a pick copies
    /// (design 52 §10.2).
    ///
    /// @return true
    @Override
    public boolean keepsRecords() {
        return true;
    }

    @Override
    public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
        return new JsonReader(picks, WholeStream.LIMIT);
    }

    /// The JSON reader says what it passes over, in the form a copy is written in (design 52
    /// §10.3).
    ///
    /// @param picks   each route the mode's paths are at, and what they read of the records
    /// @param options the options the read gives, by name
    /// @return a reader whose readings say what they pass over
    @Override
    public RecordReader passing(final List<Pick> picks, final Map<String, String> options) {
        return new JsonReader(picks, WholeStream.LIMIT, true);
    }
}
