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

/// The wire format: the JSON a configuration is stored as, read into a `Project` and written back
/// from one.
///
/// [ProjectJson] is the way in and out; the families a template is made of have a class each,
/// [MatchJson], [PatternJson], [ReferenceJson], [ConditionJson] and [InstructionJson], which hands
/// each instruction to a class of its family. A family's reader and writer are together, because
/// the round trip is the property that matters; [JsonFields] holds the primitives they all use and
/// states the format's rules. The model's records do not
/// use this package, so the model stays a plain tree of records that a different serialiser, or
/// none, could carry.
///
/// The mapping reads and writes [JsonValue], a tree of this package's own, not a JSON library's:
/// the module is shared with the GWT client, which has no Jackson, and the engine, which has no
/// GWT. The engine's `ProjectReader` adapts Jackson's tree at the edge; the client parses text
/// with [JsonText], because a JavaScript `JSON.parse` makes every number a double and
/// [JsonNumber] keeps the spelling, which is a literal's declared type.

package stroom.shapeshifter.config.json;
