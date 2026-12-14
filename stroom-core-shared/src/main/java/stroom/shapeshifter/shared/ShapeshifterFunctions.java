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

/// The functions this Stroom has registered, which a call may name (design 51 step 5b): each by
/// its name and whether it is impure, writing or changing something beyond the run, so that a
/// `conditions`' `let`, which binds names with pure functions only (M21), offers none that is.
@JsonInclude(Include.NON_NULL)
public class ShapeshifterFunctions {

    @JsonProperty
    private final List<Function> functions;

    /// The functions.
    ///
    /// @param functions each function registered, in the order of their names; null for none
    @JsonCreator
    public ShapeshifterFunctions(@JsonProperty("functions") final List<Function> functions) {
        this.functions = functions == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(functions));
    }

    /// The functions registered.
    ///
    /// @return each function, in the order of their names
    public List<Function> getFunctions() {
        return functions;
    }

    /// The names of the functions a `conditions`' `let` may call: every one that is not impure.
    ///
    /// @return the names, in the order of the functions
    public List<String> pureNames() {
        final List<String> names = new ArrayList<>();
        for (final Function function : functions) {
            if (!function.isImpure()) {
                names.add(function.getName());
            }
        }
        return names;
    }

    /// Whether a name is a function registered here.
    ///
    /// @param name the name a call gives
    /// @return true where it names a registered function
    public boolean registered(final String name) {
        for (final Function function : functions) {
            if (function.getName().equals(name)) {
                return true;
            }
        }
        return false;
    }

    /// Whether a name is a function registered here as impure.
    ///
    /// @param name the name a call gives
    /// @return true where it names an impure function
    public boolean impure(final String name) {
        for (final Function function : functions) {
            if (function.getName().equals(name)) {
                return function.isImpure();
            }
        }
        return false;
    }

    /// One function: its name, and whether it is impure.
    @JsonInclude(Include.NON_NULL)
    public static class Function {

        @JsonProperty
        private final String name;
        @JsonProperty
        private final boolean impure;

        /// A function.
        ///
        /// @param name   the name a call gives
        /// @param impure whether it writes or changes something beyond the run
        @JsonCreator
        public Function(@JsonProperty("name") final String name,
                        @JsonProperty("impure") final boolean impure) {
            this.name = name;
            this.impure = impure;
        }

        /// The name a call gives.
        ///
        /// @return the name
        public String getName() {
            return name;
        }

        /// Whether the function writes or changes something beyond the run.
        ///
        /// @return true for an impure function
        public boolean isImpure() {
            return impure;
        }
    }
}
