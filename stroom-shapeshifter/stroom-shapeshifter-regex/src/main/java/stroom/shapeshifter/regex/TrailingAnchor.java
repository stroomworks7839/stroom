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

package stroom.shapeshifter.regex;

/// Where a pattern's own trailing anchor allows a match to end — the parser's conclusion, kept
/// as `BytePattern.trailingAnchor()`, the mirror of [LeadingAnchor].
///
/// Like its mirror, this is a fact about the *pattern*: every match of an [#INPUT] pattern
/// ends exactly at the region end. That licenses the end-anchor programme's search shortcut
/// (`design/06-performance-plan.md` §6): candidate starts for such a pattern are confined to
/// the region's tail, which [ByteMatcher] reads within the library.
enum TrailingAnchor {

    /// No trailing anchor: a match may end anywhere.
    NONE,

    /// Anchored to line ends (`(?m)$`): the region end, or just before any newline.
    LINE,

    /// Anchored to the end of the input (`$` or `\z`): the region end only.
    INPUT
}
