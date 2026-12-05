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

package stroom.shapeshifter.engine.exec;

import java.nio.file.Path;
import java.util.Objects;

/// Where a run copies an input it must seek in and is handed read once in order, and how much of
/// one it copies (design 50 S4, Q-S3): a stream root that captures its input or reads it more than
/// once, and a format that seeks, Parquet's, handed a stream read once. The run finds it among its
/// services; Stroom gives its temporary directory and `stroom.shapeshifter.spillLimit`, and a run
/// outside Stroom is given its own, `Run` having none.
///
/// @param directory where the temporary files are made, which must exist
/// @param bound     the most bytes copied of one input
public record SpillPlace(Path directory, long bound) {

    /// The bound a run outside Stroom is given, as Stroom's own is by default: 10 GiB.
    public static final long DEFAULT_BOUND = 10L << 30;

    /// A place to spill to.
    ///
    /// @param directory where the temporary files are made
    /// @param bound     the most bytes copied of one input
    /// @throws IllegalArgumentException where the bound is negative
    public SpillPlace {
        Objects.requireNonNull(directory, "directory");
        if (bound < 0) {
            throw new IllegalArgumentException("A spill's bound is a count of bytes, not " + bound);
        }
    }

    /// The JDK's temporary directory, and [#DEFAULT_BOUND]: what the engine's own entry points
    /// give a run their callers give no services to.
    ///
    /// @return the place
    public static SpillPlace temporary() {
        return new SpillPlace(Path.of(System.getProperty("java.io.tmpdir")), DEFAULT_BOUND);
    }
}
