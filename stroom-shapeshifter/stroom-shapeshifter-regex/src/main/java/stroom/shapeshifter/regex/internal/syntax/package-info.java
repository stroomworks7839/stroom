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

/// A pattern read and reasoned about: [Parser] reads the dialect, and [Lowering] a composition's
/// matcher tree, into the [Hir]; [Normalise] factors it; [Analysis] says what it is (one-pass or
/// ambiguous, fancy, its anchors and lengths); and [Explode] writes a pattern back as a
/// composition.
///
/// It uses `chars`, the public package's flags, exceptions and `Ambiguity`, and the composition
/// layer's matcher tree. The three engines and the public package use it.

package stroom.shapeshifter.regex.internal.syntax;

