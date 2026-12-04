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



package stroom.shapeshifter.engine.fixture.seam;

import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.engine.exec.Run;
import stroom.shapeshifter.engine.function.FunctionRegistry;

import java.util.List;

/// What TestFormatSeam reads as a format that reaches past the seam: once only in a method's
/// parameters, once only in a type argument, and once by a class it names, each a reference a
/// class file keeps.
final class ReachesPast {

    private final List<MatchExpression> matches = List.of();

    /// A reach past the seam in a parameter alone.
    ///
    /// @param functions what is named
    /// @return it
    Object compile(final FunctionRegistry functions) {
        return functions;
    }

    /// A reach past the seam by a class named.
    ///
    /// @return the class
    Class<?> run() {
        return Run.class;
    }

    /// A use of the field whose type argument reaches past the seam.
    ///
    /// @return its size
    int size() {
        return matches.size();
    }
}
