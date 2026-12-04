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



package stroom.shapeshifter.engine.fixture.seam.inner;

import stroom.shapeshifter.engine.fixture.seam.ShowsTwo;

/// What TestFormatSeam reads as a class of a format's own sub-package using a class of the
/// format's package: its own, and so no reach past the seam.
final class UsesParent {

    private final Class<?> parent = ShowsTwo.class;

    /// A use of the field.
    ///
    /// @return the class it names
    Class<?> parent() {
        return parent;
    }
}
