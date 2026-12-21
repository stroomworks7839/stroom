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

/// What a match produces, and the pieces the run makes one with.
///
/// [MatchResult] is what any match produced: the groups, how far the cursor moves, where the match
/// began. [Splitter] splits on a delimiter with quoting and escaping, the CSV problem generalised.
/// [BinaryCasts] reads a labelled group's bytes as its cast says (design 38 §3, D56).
///
/// It uses the values, the encodings, the formats' seam (a result's verbatim record) and the
/// model; only the run uses it.

package stroom.shapeshifter.engine.match;
