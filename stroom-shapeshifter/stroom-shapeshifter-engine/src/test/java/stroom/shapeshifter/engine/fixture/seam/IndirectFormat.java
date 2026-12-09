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



package stroom.shapeshifter.engine.fixture.seam;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.value.StreamSource;

import java.util.List;
import java.util.Map;

/// What TestFormatSeam reads as a format that is a [stroom.shapeshifter.engine.format.RecordFormat]
/// through the base it extends, not by naming it.
public final class IndirectFormat extends BaseFormat {

    @Override
    public String name() {
        return "indirect";
    }

    @Override
    public StreamSource.Access access() {
        return StreamSource.Access.FORWARD;
    }

    @Override
    public RecordReader reader(final Route route,
                               final Map<String, String> options,
                               final Projection fields,
                               final boolean image) {
        throw new UnsupportedOperationException("A fixture's format reads nothing");
    }
}
