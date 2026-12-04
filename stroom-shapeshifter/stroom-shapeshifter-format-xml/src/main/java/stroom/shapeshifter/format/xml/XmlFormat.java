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
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.value.StreamSource;

import java.util.List;
import java.util.Map;

/// XML as a format (design 42 §9e step 3b, design 50 §5): one of the two classes of the package
/// anything outside it can name, the other its Guice module, [XmlFormatModule]. The reader is
/// Woodstox's, and it and everything it does are the package's own (ruling 3). It reads in order,
/// holding a stream whole until phase 3 (P1).
public final class XmlFormat implements RecordFormat {

    /// The format, as Stroom's Guice or a test's registry makes it: it holds nothing, so one serves
    /// every compile at once.
    public XmlFormat() {
    }

    @Override
    public String name() {
        return "xml";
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
                               final List<String> fields,
                               final boolean image) {
        // Group 0 is always the record's own bytes (X5), so whether the template reads it is not asked
        return new XmlReader(route, fields);
    }
}
