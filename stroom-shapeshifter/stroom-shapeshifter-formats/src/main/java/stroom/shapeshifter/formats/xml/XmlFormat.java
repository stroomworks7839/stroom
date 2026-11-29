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


package stroom.shapeshifter.formats.xml;

import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.engine.match.FormatRegistry;

/// XML as a native format (design 42 §9e step 3b): the one class of the package anything outside
/// it can name. The reader is Woodstox's, and it and everything it does are the package's own
/// (ruling 3).
public final class XmlFormat {

    private XmlFormat() {
    }

    /// Register the XML reader, for the `xml` match.
    ///
    /// @param formats the registry being built
    /// @return the same builder, for the next format
    public static FormatRegistry.Builder register(final FormatRegistry.Builder formats) {
        return formats.register(MatchExpression.Native.Xml.class,
                (match, fields, image) -> new XmlReader(match.select(), fields));
    }
}
