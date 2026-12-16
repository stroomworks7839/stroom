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

package stroom.shapeshifter.engine.fixture;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.WholeStream;
import stroom.shapeshifter.engine.value.StreamSource;

import java.util.List;
import java.util.Map;

/// A format a test makes up, of a name it chooses, whose readers are what the test says: what the
/// engine's tests register in place of the formats that live outside it.
///
/// @param name    the format's name
/// @param readers what makes each template's reader
public record FakeFormat(String name, Readers readers) implements RecordFormat {

    /// A format whose readers read a region of an array, as one handed a stream over memory does.
    ///
    /// @param name    the format's name
    /// @param regions what makes each template's reader of a region
    /// @return the format
    public static FakeFormat regions(final String name, final Regions regions) {
        return new FakeFormat(name, (route, fields, image) -> {
            final WholeStream.Opener opener = regions.reader(route, fields, image);
            return stream -> WholeStream.open(stream, opener);
        });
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
    public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
        if (picks.size() != 1) {
            throw new UnsupportedOperationException("A fake format reads at one route");
        }
        return readers.reader(picks.getFirst());
    }

    /// Makes a template's reader.
    @FunctionalInterface
    public interface Readers {

        /// A template's reader.
        ///
        /// @param route  the template's route
        /// @param fields the fields it names, and what it reads of each
        /// @param image  whether it reads its records' images
        /// @return the reader
        RecordReader reader(Route route, Projection fields, boolean image);

        /// A template's reader, of the whole pick, for a test that asks what else it says.
        ///
        /// @param pick the template's pick
        /// @return the reader
        default RecordReader reader(final Pick pick) {
            return reader(pick.route(), pick.fields(), pick.image());
        }
    }

    /// Makes a template's reader of a region of an array.
    @FunctionalInterface
    public interface Regions {

        /// A template's reader of a region.
        ///
        /// @param route  the template's route
        /// @param fields the fields it names, and what it reads of each
        /// @param image  whether it reads its records' images
        /// @return the reader
        WholeStream.Opener reader(Route route, Projection fields, boolean image);
    }
}
