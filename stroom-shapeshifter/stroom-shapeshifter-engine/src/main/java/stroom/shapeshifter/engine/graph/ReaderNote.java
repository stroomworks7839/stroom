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

package stroom.shapeshifter.engine.graph;

/// What a reader's call costs where the author may not expect it (design 51 M4, §5.4): its events
/// read again, each dispatch or walk reading its bytes once more with nothing held between, or its
/// reader decoding every field, as a walk of its items, each built whole, has it do. The compiler
/// says where, and the editor shows it on the call (step 5d).
///
/// @param template the template the call is in
/// @param name     the name the call binds its events to
/// @param reason   which cost it is
/// @param said     the cost in a few words, as the call's card says it: `read twice`
/// @param why      why, in words
/// @param templateId the template's id, which tells apart templates sharing a name
public record ReaderNote(String template, String name, Reason reason, String said, String why,
                         String templateId) {

    /// The note in words, for a message.
    ///
    /// @return the call's events, what they cost, and why
    public String message() {
        return "Template '" + template + "': '" + name + "' is " + said + ": " + why;
    }

    /// Which cost a note is of.
    public enum Reason {
        /// The events are read more than once, each time from their bytes (M4): dispatched or
        /// walked more than once, in a loop, or handed on to be read wherever they go.
        READ_AGAIN,
        /// The reader decodes every field: a for-each walks the events' items, each built whole.
        DECODED_WHOLE
    }
}
