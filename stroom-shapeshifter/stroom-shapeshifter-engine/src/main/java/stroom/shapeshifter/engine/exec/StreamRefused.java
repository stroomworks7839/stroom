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

/// A stream's read refused at run time (design 50 S10): its bytes past the limit the configuration
/// stated, a slice outside it, or a source that ended short of the length it knew. The run's
/// message, FATAL, and its end: what the configuration asked for cannot be given, and writing on
/// without it would write a hole.
final class StreamRefused extends RuntimeException {

    /// @param message what was refused, and why
    StreamRefused(final String message) {
        super(message);
    }
}
