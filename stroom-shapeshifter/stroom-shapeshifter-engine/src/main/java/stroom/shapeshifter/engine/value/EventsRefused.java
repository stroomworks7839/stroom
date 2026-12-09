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

/// A reader's events read as text or bytes at run time (design 51 step 3c), which they have no form
/// as: the compile refuses it where it sees it, and a collection that holds them hides it until it
/// is written. The run's message, FATAL, and its end, as a refused stream's is.
public final class EventsRefused extends RuntimeException {

    /// Events refused, saying what was asked of them.
    ///
    /// @param message what was asked of the events
    public EventsRefused(final String message) {
        super(message);
    }
}
