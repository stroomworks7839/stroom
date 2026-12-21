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

package stroom.shapeshifter.format.api;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/// The formats a compile may read, by name (design 42 §4, design 50 §5): a compile-time input, as
/// [stroom.shapeshifter.engine.function.FunctionRegistry] is, built once by whoever owns the run
/// and not changed after.
///
/// The engine registers nothing, so [#EMPTY] is its default and a template that reads a format
/// compiles nowhere the format has not been registered: formats live with the libraries they
/// wrap, outside the engine.
public final class FormatRegistry {

    /// No formats: what a compile is given when its caller registers none.
    public static final FormatRegistry EMPTY = builder().build();

    private final Map<String, RecordFormat> formats;

    private FormatRegistry(final Map<String, RecordFormat> formats) {
        this.formats = Map.copyOf(formats);
    }

    /// Start a registry.
    ///
    /// @return an empty builder
    public static Builder builder() {
        return new Builder();
    }

    /// A registry of every format given.
    ///
    /// @param formats the formats, each of a name of its own, as a Guice multibinding collects them
    /// @return the registry
    /// @throws IllegalArgumentException where two formats have one name
    public static FormatRegistry of(final Collection<? extends RecordFormat> formats) {
        final Builder builder = builder();
        for (final RecordFormat format : formats) {
            builder.register(format);
        }
        return builder.build();
    }

    /// The format of a name.
    ///
    /// @param name the name a configuration gives
    /// @return the format, or null where none of that name is registered
    public RecordFormat format(final String name) {
        return formats.get(name);
    }

    /// Refuse a format and a function of one name (design 51 M20): a name is read or called, never
    /// both, and one name for two would make a configuration mean different things where different
    /// plug-ins are installed.
    ///
    /// @param isFunction whether a name is a function's, of the functions registered beside these
    ///                   formats
    /// @throws IllegalArgumentException naming every name both have
    public void refuseNamesOf(final Predicate<String> isFunction) {
        final Set<String> both = new TreeSet<>();
        for (final String name : formats.keySet()) {
            if (isFunction.test(name)) {
                both.add(name);
            }
        }
        if (!both.isEmpty()) {
            throw new IllegalArgumentException("A format and a function are both named " + both
                                               + ": a format is read and a function called, so each name is one"
                                               + " or the other");
        }
    }

    /// The names of the formats registered.
    ///
    /// @return the names, in order
    public Set<String> names() {
        return new TreeSet<>(formats.keySet());
    }

    /// Builds a [FormatRegistry], one format at a time.
    public static final class Builder {

        private final Map<String, RecordFormat> formats = new HashMap<>();

        private Builder() {
        }

        /// Register a format. A format is taken to be its class, so a second of a name and a class
        /// registered already is the same format again, as two Guice modules that each bind it
        /// make, and is let go: the first is kept.
        ///
        /// @param format the format
        /// @return this builder
        /// @throws IllegalArgumentException where a format of another class is registered under its
        ///                                  name already: two readers of one name would make the
        ///                                  one a configuration reads a matter of order
        public Builder register(final RecordFormat format) {
            final RecordFormat before = formats.putIfAbsent(format.name(), format);
            if (before != null && before.getClass() != format.getClass()) {
                throw new IllegalArgumentException("Two formats are named '" + format.name() + "': "
                                                   + before.getClass().getName() + " and "
                                                   + format.getClass().getName());
            }
            return this;
        }

        /// The registry, which nothing changes after.
        ///
        /// @return the registry
        public FormatRegistry build() {
            return new FormatRegistry(formats);
        }
    }
}
