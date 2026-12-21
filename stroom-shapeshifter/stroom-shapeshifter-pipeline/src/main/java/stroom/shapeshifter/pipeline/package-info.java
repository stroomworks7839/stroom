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

/// Shapeshifter under Stroom: the parser and filter pipeline elements, the document each is
/// configured with ([ConfiguredDocument]), what decides the text they write ([TextTargets]), and
/// the Guice modules that wire the rest together. The top of the module: it uses every package
/// below it, and none uses it.

package stroom.shapeshifter.pipeline;
