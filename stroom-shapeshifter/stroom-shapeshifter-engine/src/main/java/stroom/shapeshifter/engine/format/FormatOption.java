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

package stroom.shapeshifter.engine.format;

import java.util.Objects;

/// An option a format takes (design 50 §5, S7): its name, as a configuration spells it, what kind
/// of value it is, and help for the person setting it. The editor renders a format's options as a
/// form from these, so the form is the format's and not a list compiled into the client.
///
/// @param name the option's name
/// @param type what kind of value it takes
/// @param help what it does, in a sentence for the form
public record FormatOption(String name, Type type, String help) {

    /// An option, checked however it is made.
    ///
    /// @throws NullPointerException     where any part is null
    /// @throws IllegalArgumentException where the name is blank
    public FormatOption {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(help, "help");
        if (name.isBlank()) {
            throw new IllegalArgumentException("A format's option has a name");
        }
    }

    /// What kind of value an option takes, and so how the editor asks for it.
    public enum Type {
        /// Any text.
        TEXT,
        /// A whole number.
        INTEGER,
        /// True or false.
        BOOLEAN
    }
}
