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

/// What a run says and who watches it: [Message], the messages a compile or a run gives; and
/// [Instrument], the seam a run reports to as it goes, with [TraceRecorder], the instrument the
/// editor's trace is.
///
/// It depends on the model (a message's severity), the values, the output contract and the
/// functions' (whose unlocatable offset an instrument is told), and is used by the compiled
/// graph, the compiler, the run and the root.

package stroom.shapeshifter.engine.report;
