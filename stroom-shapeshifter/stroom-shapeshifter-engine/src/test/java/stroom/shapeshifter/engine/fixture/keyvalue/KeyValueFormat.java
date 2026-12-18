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

package stroom.shapeshifter.engine.fixture.keyvalue;

import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.WholeStream;
import stroom.shapeshifter.engine.value.StreamSource;

import java.util.List;
import java.util.Map;

/// The smallest whole reader, the worked example of the author's reference's chapter on writing
/// one (`docs/writing-a-reader.md`): a line of `key=value` pairs, separated by spaces, is a value,
/// a map of its pairs. It uses the seam and the named few alone, as a format module must.
public final class KeyValueFormat implements RecordFormat {

    private final int limit;

    /// The format: it holds nothing, so one serves every compile at once.
    public KeyValueFormat() {
        this(WholeStream.LIMIT);
    }

    /// The format with a line bounded otherwise than by [WholeStream#LIMIT], as a test makes it.
    ///
    /// @param limit the most bytes a line may be
    KeyValueFormat(final int limit) {
        this.limit = limit;
    }

    @Override
    public String name() {
        return "kv";
    }

    @Override
    public StreamSource.Access access() {
        return StreamSource.Access.FORWARD;
    }

    /// A line's pairs are its value, and nothing lies inside a pair, so there is nowhere for a route
    /// to go.
    ///
    /// @return false
    @Override
    public boolean takesRoute() {
        return false;
    }

    /// @return `line`
    @Override
    public String item() {
        return "line";
    }

    /// With no route, every template of a mode is at the root, so there is one pick.
    @Override
    public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
        return new KeyValueReader(picks.getFirst(), limit);
    }
}
