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

/// The Shapeshifter engine: the layers above matching.
///
/// `stroom-shapeshifter-regex` answers one question, whether a byte region matches and what its
/// groups captured, and is a standalone library. This module is the rest (D12): the record and
/// structure layer that walks input with those matchers, the transforms over what they capture,
/// and the output that replaces what XSLT does for DS3. The pipeline adapter
/// (`stroom-shapeshifter-pipeline`, D10) sits above it and keeps Stroom's own types out of both.
///
/// This root package is the front, [Shapeshifter] and [ProjectReader], and nothing in the engine
/// uses it. Below it the packages are layered, each using only those beneath (design 55 §5.1),
/// and `TestEngineLayers` holds the order:
///
/// - `compile` turns a project into the executable graph; `exec` is one run over it. Neither
///   uses the other.
/// - `graph` is the executable graph, the vocabulary a project compiles *to* (D35).
/// - `report` is what a run says and who watches it; `match` what a match holds and how a
///   group is cast.
/// - `function` is the extension-function contract; `format` the formats' seam; `pattern` a
///   pattern tree's compile, print and introspection.
/// - `value` is what a match captures and a body computes with.
/// - `output` is the sink contract and the sinks.
/// - `text` is the encodings; `ds3` reads DS3 configurations, and uses only the model.
///
/// The model, `stroom-shapeshifter-config`, and the regex library are below them all.

package stroom.shapeshifter.engine;
