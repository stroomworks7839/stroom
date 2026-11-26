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

package stroom.shapeshifter.engine.match;

import stroom.shapeshifter.config.MatchExpression;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/// The readers a compile may use, one per native format (design 42 §4): a compile-time input, as
/// [stroom.shapeshifter.engine.function.FunctionRegistry] is, built once by whoever owns the run
/// and not changed after.
///
/// The engine registers nothing, so [#EMPTY] is its default and a template that reads a format
/// compiles nowhere a reader for it has not been registered: the readers live with the libraries
/// they wrap, outside the engine.
public final class FormatRegistry {

    /// No formats: what a compile is given when its caller registers none.
    public static final FormatRegistry EMPTY = builder().build();

    private final Map<Class<? extends MatchExpression.Native>, ReaderFactory<?>> factories;

    private FormatRegistry(final Map<Class<? extends MatchExpression.Native>, ReaderFactory<?>> factories) {
        this.factories = Map.copyOf(factories);
    }

    /// Start a registry.
    ///
    /// @return an empty builder
    public static Builder builder() {
        return new Builder();
    }

    /// A reader for a template's match, configured with what it selects and the fields it reads.
    ///
    /// @param match  the template's match
    /// @param fields the fields it reads, in group order from 1
    /// @return the reader, or null when no reader for the match's format is registered
    public RecordReader reader(final MatchExpression.Native match, final List<String> fields) {
        return create(factories.get(match.getClass()), match, fields);
    }

    @SuppressWarnings("unchecked")
    private static <T extends MatchExpression.Native> RecordReader create(final ReaderFactory<T> factory,
                                                                         final MatchExpression.Native match,
                                                                         final List<String> fields) {
        // The factory was registered for the match's own class, so the cast holds.
        return factory == null ? null : factory.reader((T) match, fields);
    }

    /// Makes a format's reader for a template.
    ///
    /// @param <T> the model variant the reader reads
    @FunctionalInterface
    public interface ReaderFactory<T extends MatchExpression.Native> {

        /// A reader for one template, made once when the template compiles.
        ///
        /// @param match  the template's match: what it selects, in the format's own terms
        /// @param fields the fields the template reads, in group order from 1; only these are
        ///               to be read, and every other member skipped
        /// @return the reader
        RecordReader reader(T match, List<String> fields);
    }

    /// Builds a [FormatRegistry], one format at a time.
    public static final class Builder {

        private final Map<Class<? extends MatchExpression.Native>, ReaderFactory<?>> factories = new HashMap<>();

        private Builder() {
        }

        /// Register the reader for a format, replacing any registered before.
        ///
        /// @param variant the model variant it reads
        /// @param factory what makes a reader for a template
        /// @param <T>     the variant's type
        /// @return this builder
        public <T extends MatchExpression.Native> Builder register(final Class<T> variant,
                                                                   final ReaderFactory<T> factory) {
            factories.put(variant, factory);
            return this;
        }

        /// The registry, which nothing changes after.
        ///
        /// @return the registry
        public FormatRegistry build() {
            return new FormatRegistry(factories);
        }
    }
}
