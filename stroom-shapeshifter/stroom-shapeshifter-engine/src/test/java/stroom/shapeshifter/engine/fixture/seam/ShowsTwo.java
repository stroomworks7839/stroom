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

/// What TestFormatSeam reads as a format that shows more than its format: a public class with a
/// public class nested in it, and one nested privately, which is not shown.
public final class ShowsTwo {

    private ShowsTwo() {
    }

    /// Public, nested, and so shown as much as the class it is in.
    public static final class Options {

        private Options() {
        }
    }

    // Not shown
    private static final class Hidden {

    }
}
