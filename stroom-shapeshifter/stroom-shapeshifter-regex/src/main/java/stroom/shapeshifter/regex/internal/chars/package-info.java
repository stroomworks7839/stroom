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

/// Characters as bytes: code-point sets and character classes, the Unicode and POSIX classes,
/// case folding, the byte form of each encoding ([ByteForm]) and UTF-8 stepping ([Utf8]); word
/// characters ([Words]) and backreference comparison ([Backrefs]); and the zero-width assertions,
/// their kinds ([AssertionKind]) and the one evaluation every engine delegates to
/// ([Assertions]).
///
/// It uses the public package's encodings alone. Every other package of the machinery uses it.

package stroom.shapeshifter.regex.internal.chars;

