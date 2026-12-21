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

/// Output: [OutputSink], the contract a run writes to, and the sinks that keep it.
///
/// [XmlByteSink] serialises the structure a run writes into bytes exactly as Saxon would, and is
/// the default sink; [SaxEventSink] forwards the same structure as SAX events, counting events as
/// its position; [CharacterSink] delivers a text configuration's writes as `characters` events;
/// [ByteSink] writes a non-UTF-8 target's bytes as they are and carries no structure (design 25
/// §4). What the three structured sinks share is said once: `Utf8.Carry` holds the bytes a write
/// left mid-character for the next, [SaxEvents] makes and counts the two event sinks' calls,
/// `QNames` splits a qualified name.
///
/// It uses the encodings and the JDK alone. Everything that writes uses its contract; of its
/// sinks, the engine names only `XmlByteSink`, for the body's variable buffer (design 27 §2.5,
/// ruling 8, E41).

package stroom.shapeshifter.engine.output;
