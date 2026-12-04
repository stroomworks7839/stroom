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

/// What TestFormatSeam reads as an interface nothing outside its package can reach, whose nested
/// types are public because an interface's are, and still not shown.
interface Shapes {

    /// A type nested in the interface, public and static whatever it says.
    ///
    /// @param side its side
    record Square(int side) implements Shapes {

    }
}
