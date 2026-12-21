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

package stroom.shapeshifter.engine.value;

/// A holder, a stream or a collection, read as a scalar: as text, bytes, a number, an integer or
/// a truth, which it has no form as (55/C27). The compile refuses it where it sees a declared
/// holder read so, but a holder reached through data, a collection's entry, a loop's item or a
/// reader's member, is seen only as it runs. The run's message, FATAL, and its end, as a refused
/// stream's read and a reader's events read as a value are.
public final class HolderRefused extends IllegalStateException {

    /// A holder refused, saying what was asked of it.
    ///
    /// @param message what was asked of the holder, and what is read instead
    public HolderRefused(final String message) {
        super(message);
    }
}
