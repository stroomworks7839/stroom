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

/// Parquet as a format, over parquet-java (design 42 §9d; design 50 §5a): a module and a package of
/// its own.
///
/// [ParquetFormat] and its Guice module, [ParquetFormatModule], are the classes anything outside
/// can name; the reader, its reading of a file held in memory or sought in, and the codecs it
/// decompresses with are the package's own (ruling 3), and reach the engine through its seam
/// alone, which the engine's `TestFormatSeam` holds it to.

package stroom.shapeshifter.format.parquet;
