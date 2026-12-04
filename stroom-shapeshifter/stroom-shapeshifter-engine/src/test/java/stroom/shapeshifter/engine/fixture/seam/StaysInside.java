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
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.WholeStream;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.List;

/// What TestFormatSeam reads as a format that keeps to the seam: the seam's package, the named
/// few with their nested types, its own package, and the JDK. A comment may name what it likes,
/// as [stroom.shapeshifter.engine.exec.Run] here, since a comment is no part of a class, and so
/// may text, even text written as a class file writes a type.
final class StaysInside {

    private final Route route = Route.ROOT;
    private final StreamSource.Access access = StreamSource.Access.FORWARD;
    private final List<TypedValue.Stream> streams = List.of();

    /// A use of the seam.
    ///
    /// @param stream the stream
    /// @param opener what opens it
    /// @return its records
    Records open(final TypedValue.Stream stream, final WholeStream.Opener opener) {
        return WholeStream.open(stream, opener);
    }

    /// A use of one of the named few.
    ///
    /// @return an encoding
    Encoding encoding() {
        return Encoding.UTF_8;
    }

    /// A use of the class's own package.
    ///
    /// @return a class of it
    StaysInsideToo helper() {
        return new StaysInsideToo();
    }

    @Override
    public String toString() {
        return "stroom.shapeshifter.engine.exec.Run and Lstroom/shapeshifter/engine/exec/Run;, in text, which is no "
               + "reference " + route + access + streams;
    }
}
