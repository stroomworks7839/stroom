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

/**
 * Output: the sinks a run writes to, and {@code OutputSink}, the contract they keep.
 *
 * <p>{@code XmlByteSink} serialises the structure a run writes into bytes exactly as Saxon
 * would, and is the default sink; {@code SaxEventSink} forwards the same structure as SAX
 * events, counting events as its position; {@code CharacterSink} delivers a text
 * configuration's writes as {@code characters} events; {@code ByteSink} writes a non-UTF-8
 * target's bytes as they are and carries no structure (design 25 §4). What the three
 * structured sinks share is said once:
 * {@code Utf8.Carry} holds the bytes a write left mid-character for the next,
 * {@code SaxEvents} makes and counts the two event sinks' calls, {@code QNames} splits a
 * qualified name. This package depends on the encodings and the JDK alone; everything that writes
 * depends on its contract, and on its sinks only the body's variable buffer (design 27 §2.5,
 * ruling 8, E41).
 */
package stroom.shapeshifter.engine.output;
