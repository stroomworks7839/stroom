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


package stroom.shapeshifter.shared;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/// The record formats this Stroom can read on a dispatch (design 50 §5, step 4a): each by the name
/// a configuration's `read` gives, whether it takes a route, whether it reads bytes rather than
/// text, and the options it takes, so that the editor's read form is the server's and a format a
/// module adds appears in it with no change to the client.
@JsonInclude(Include.NON_NULL)
public class ShapeshifterFormats {

    @JsonProperty
    private final List<Format> formats;

    /// The formats.
    ///
    /// @param formats each format registered, in the order of their names; null for none
    @JsonCreator
    public ShapeshifterFormats(@JsonProperty("formats") final List<Format> formats) {
        this.formats = listed(formats);
    }

    /// The formats registered.
    ///
    /// @return each format, in the order of their names
    public List<Format> getFormats() {
        return formats;
    }

    /// The format of a name.
    ///
    /// @param name the name a read gives
    /// @return the format, or null where none of that name is registered
    public Format format(final String name) {
        for (final Format format : formats) {
            if (format.getName().equals(name)) {
                return format;
            }
        }
        return null;
    }

    // A list read as given, none where JSON left it out, and not the caller's to change after
    private static <T> List<T> listed(final List<T> list) {
        return list == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(list));
    }

    /// One format: its name, whether a route means anything to it, whether it is binary, and its
    /// options.
    @JsonInclude(Include.NON_NULL)
    public static class Format {

        @JsonProperty
        private final String name;
        @JsonProperty
        private final boolean takesRoute;
        @JsonProperty
        private final boolean binary;
        @JsonProperty
        private final List<Option> options;

        /// A format.
        ///
        /// @param name       the name a read gives
        /// @param takesRoute whether the read's route means anything to it
        /// @param binary     whether it reads bytes, which a sample is chosen as a file for
        /// @param options    the options it takes, in its order; null for none
        @JsonCreator
        public Format(@JsonProperty("name") final String name,
                      @JsonProperty("takesRoute") final boolean takesRoute,
                      @JsonProperty("binary") final boolean binary,
                      @JsonProperty("options") final List<Option> options) {
            this.name = name;
            this.takesRoute = takesRoute;
            this.binary = binary;
            this.options = listed(options);
        }

        /// The name a read gives.
        ///
        /// @return the name
        public String getName() {
            return name;
        }

        /// Whether a route means anything to the format.
        ///
        /// @return true where the read's route is the format's to follow
        public boolean isTakesRoute() {
            return takesRoute;
        }

        /// Whether the format reads bytes rather than text.
        ///
        /// @return true for a binary format
        public boolean isBinary() {
            return binary;
        }

        /// The options the format takes.
        ///
        /// @return the options, in the format's order, empty for none
        public List<Option> getOptions() {
            return options;
        }
    }

    /// An option a format takes: its name as a read spells it, what kind of value it is, and help
    /// for the person setting it.
    @JsonInclude(Include.NON_NULL)
    public static class Option {

        @JsonProperty
        private final String name;
        @JsonProperty
        private final OptionType type;
        @JsonProperty
        private final String help;

        /// An option.
        ///
        /// @param name the name a read's options give
        /// @param type what kind of value it takes
        /// @param help what it does, in a sentence for the form
        @JsonCreator
        public Option(@JsonProperty("name") final String name,
                      @JsonProperty("type") final OptionType type,
                      @JsonProperty("help") final String help) {
            this.name = name;
            this.type = type;
            this.help = help;
        }

        /// The name a read's options give.
        ///
        /// @return the name
        public String getName() {
            return name;
        }

        /// What kind of value the option takes.
        ///
        /// @return the kind
        public OptionType getType() {
            return type;
        }

        /// What the option does.
        ///
        /// @return a sentence for the form
        public String getHelp() {
            return help;
        }
    }

    /// What kind of value an option takes, and so how the form asks for it.
    public enum OptionType {
        /// Any text.
        TEXT,
        /// A whole number.
        INTEGER,
        /// True or false.
        BOOLEAN
    }
}
