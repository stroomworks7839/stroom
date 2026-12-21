/*
 * Copyright 2016-2026 Crown Copyright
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

/// Values: what a match captures and a body computes with.
///
/// `TypedValue` is the captured value and its readings, bytes, text, number, whole and boolean,
/// with bytes the default and the common case; `Numbers` reads numbers out of text without
/// throwing; `Comparisons` is the one strict ordering and the explicit cast table (design 17
/// §8); `Transforms` are the pure functions a body applies, and `Codecs` the recodings its
/// `decode` names; `Dates` parse and format the date pair (design 17 §9); `StreamSource` is a
/// stream a run reads.
///
/// Nothing here knows a match, a level or a run. It uses the model, the encodings and the output
/// contract (a value writes itself to a sink), and every package above it but `pattern` uses it.

package stroom.shapeshifter.engine.value;
