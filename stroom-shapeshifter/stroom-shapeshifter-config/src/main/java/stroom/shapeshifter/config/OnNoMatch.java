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

package stroom.shapeshifter.config;

/// What a dispatch of a reader's events does with what no template takes (design 52 §10.3): said
/// on the `apply-templates`, beside `dispatch`, since a mode has no declaration to say it on.
public enum OnNoMatch {

    /// Pass over it, writing nothing: what a dispatch has always done.
    SKIP,

    /// Copy it to the output as it stands, as XSLT 3's `on-no-match="shallow-copy"` does: the
    /// elements around and between the records, the records no template takes, text, comments
    /// and processing instructions; a record a template takes is replaced by what it writes.
    COPY
}
