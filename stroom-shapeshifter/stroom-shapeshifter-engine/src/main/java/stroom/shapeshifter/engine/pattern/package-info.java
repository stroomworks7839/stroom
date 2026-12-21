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

/// A pattern tree, the configuration's alternative to a regex: [PatternCompiler] lowers it to the
/// regex library's composition, [PatternKey] is what an interned pattern is looked up by,
/// [PatternPrint] and [PatternExplode] show a tree as its regex and its parts, and [PatternInfo]
/// says what a pattern is for whoever is writing one.
///
/// It depends on the configuration, the regex library and the encodings alone; the compiler
/// uses it, and the pipeline's resource uses its print, explode and introspection for the
/// editor.

package stroom.shapeshifter.engine.pattern;
