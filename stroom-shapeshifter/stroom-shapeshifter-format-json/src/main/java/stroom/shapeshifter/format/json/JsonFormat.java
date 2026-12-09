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
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.value.StreamSource;

import java.util.Map;

/// JSON as a format (design 42 §9b step 1c, design 50 §5): one of the two classes of the package
/// anything outside it can name, the other its Guice module, [JsonFormatModule]. The reader is
/// Jackson's streaming parser, and it and everything it does are the package's own (ruling 3). It
/// reads in order, holding a stream whole until phase 3 (P1).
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

    @Override
    public RecordReader reader(final Route route,
                               final Map<String, String> options,
                               final Projection fields,
                               final boolean image) {
        return new JsonReader(route, fields, image);
    }
}
