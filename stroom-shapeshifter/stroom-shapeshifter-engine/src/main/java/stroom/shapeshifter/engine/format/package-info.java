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

/// The seam between the engine and the formats it reads records from (design 50 §5, S9): what a
/// format implements, [RecordFormat], [RecordReader] and [Records]; what it may publish,
/// [FormatOption]; how the engine is given formats, [FormatRegistry]; and how a format that reads
/// whole is handed a stream's bytes, [WholeStream].
///
/// **A format may use this package, and of the rest of the engine only `TypedValue`,
/// `StreamSource` and `Encoding`** (P2), with the model's `Route`. From design 50's step 1b, a test
/// in each format's module holds it to that.

package stroom.shapeshifter.engine.format;
