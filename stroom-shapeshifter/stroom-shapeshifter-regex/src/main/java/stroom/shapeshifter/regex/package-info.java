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

/// A byte-oriented regular expression engine: patterns match over bytes, offsets are byte
/// offsets, and no decode happens unless the pattern itself demands one.
///
/// The dialect is an RE2-style subset spelt Rust's way, with the non-regular constructs,
/// backreferences, lookaround, atomic groups and `\G`, as an explicitly chosen fancy tier
/// (`design/01-regex-language.md`). The compiler picks the cheapest machine that can give the
/// right answer and [BytePattern#explain()] names it; forcing an engine is for tests and
/// diagnostics, which is also how the engines are held to identical answers. Facts a caller may
/// act on, the leading anchor above all, are published by the pattern itself, never re-derived
/// from its text.
///
/// [BytePattern] compiles, [ByteMatcher] matches over byte arrays and slices, complete views
/// always (D37 retired the streaming surface). This package also holds the vocabulary the
/// machinery and the composition layer share, [Flag], [Encoding], [Ambiguity] and the exceptions; the three
/// packages use one another, as `internal`'s documentation says. Known behavioural divergences from
/// `java.util.regex` are pinned in `TestKnownDivergence`, and the module's open issues are in
/// `ISSUES.md` beside it.

package stroom.shapeshifter.regex;
