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

package stroom.shapeshifter.pipeline.run;

import stroom.shapeshifter.engine.function.Services;

import java.nio.file.Path;
import java.util.Objects;

/// Where Stroom copies an input that a project seeks in and that can be read only once, in order,
/// and how much of one it copies ([InputCopy], design 51 step 1b). A run finds it among its
/// services; Stroom gives its temporary directory and `stroom.shapeshifter.spillLimit`, and a
/// parser or preview outside Stroom the JDK's own ([#ALONE]). The engine copies nothing, and
/// never looks for one (design 51 M1, step 1c).
///
/// @param directory where the temporary files are made, which must exist
/// @param bound     the most bytes copied of one input
public record CopyPlace(Path directory, long bound) {

    /// The bound a parser outside Stroom is given, as Stroom's own is by default: 10 GiB.
    static final long DEFAULT_BOUND = 10L << 30;

    /// What a parser or preview outside Stroom reaches where nothing else is given it: nothing but
    /// the JDK's temporary directory to copy to, up to [#DEFAULT_BOUND].
    public static final Services ALONE = only(new CopyPlace(Path.of(System.getProperty("java.io.tmpdir")),
            DEFAULT_BOUND));

    /// A place to copy to.
    ///
    /// @param directory where the temporary files are made
    /// @param bound     the most bytes copied of one input
    /// @throws IllegalArgumentException where the bound is negative
    public CopyPlace {
        Objects.requireNonNull(directory, "directory");
        if (bound < 0) {
            throw new IllegalArgumentException("A copy's bound is a count of bytes, not " + bound);
        }
    }

    /// Services that give nothing but a place to copy to.
    ///
    /// @param place the place
    /// @return the services
    static Services only(final CopyPlace place) {
        return type -> type == CopyPlace.class ? place : null;
    }

    /// The place among a run's services, or null where they give none.
    ///
    /// @param services the run's services
    /// @return the place, or null
    public static CopyPlace in(final Services services) {
        return services.lookup(CopyPlace.class) instanceof final CopyPlace place ? place : null;
    }
}
