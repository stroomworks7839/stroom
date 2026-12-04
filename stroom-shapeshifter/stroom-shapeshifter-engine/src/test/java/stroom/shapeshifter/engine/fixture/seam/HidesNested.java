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

/// What TestFormatSeam reads as a class nothing outside its package can reach, holding a type
/// declared public that is no more reachable than it.
final class HidesNested {

    private HidesNested() {
    }

    /// Public in its declaration, and in its class file's flags, and still not shown.
    public static final class Visible {

        private Visible() {
        }
    }
}
