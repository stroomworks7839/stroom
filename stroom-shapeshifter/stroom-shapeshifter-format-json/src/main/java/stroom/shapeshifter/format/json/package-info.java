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

/// JSON as a format, over Jackson's streaming parser (design 42 §9b step 1c; design 50 §5a): a
/// module and a package of its own.
///
/// [JsonFormat] and its Guice module, [JsonFormatModule], are the classes anything outside can
/// name; the reader and its reading are the package's own (ruling 3), and reach the engine through
/// its seam alone, which the engine's `TestFormatSeam` holds it to.

package stroom.shapeshifter.format.json;
