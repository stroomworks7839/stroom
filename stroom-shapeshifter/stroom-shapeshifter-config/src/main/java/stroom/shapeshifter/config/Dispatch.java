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

package stroom.shapeshifter.config;

/// How a level's templates are dispatched against its content — D36's named points in the
/// unbundled control-flow space (design/11-strict-dispatch.md). Chosen per apply site, with
/// a source-level default; when nothing says otherwise the answer is [#STRICT].
///
/// It was the configuration's version that decided, version 4 and later strict and earlier
/// versions lax, which is how "migration marks migrated configurations lax" was spelt without
/// editing them. That went in design/11 §10: a migrated configuration now says
/// `"dispatch": "lax"` itself, written by `Ds3Migration`, so no configuration's
/// semantics turn on a number it does not mention.
public enum Dispatch {

    /// The cursor moves only by matching at it. Every template is asked the anchored
    /// question; skipping is authored (a `consume`-marked template) or an error.
    STRICT,

    /// DS3's search-and-skip: templates search the remaining region, the match that starts
    /// earliest wins, a tie to list order, and the skipped prefix is consumed with a report.
    /// DS3 took the first template in list order to match anywhere; the earliest start is what
    /// lets a record that fits the buffer decide the pass (design 54 Q2).
    LAX,

    /// DS3's `matchOrder="any"`: templates search a working copy of the content, and each
    /// match's span is excised — the matched bytes leave and the pieces close up before the next
    /// pass. List priority beats data position: the first template in order that matches
    /// anywhere wins, however far into the content its match lies. After the first excision,
    /// offsets in the working copy no longer correspond to the input, so match attribution goes
    /// dark from there on.
    ANY,

    /// One pass, every matching template runs, nothing consumes. Classification and
    /// validation sweeps over the same content.
    CLASSIFY,

    /// Maximal munch: every template attempts at the cursor, the longest match wins, ties go
    /// to list order.
    LEXER;

    /// The dispatch in force at an apply site: the directive's, else the source's, else
    /// [#STRICT]. A configuration that wants DS3's search-and-skip says so (design/11 §10).
    ///
    /// @param project the configuration, for its source-level default
    public static Dispatch effective(final Dispatch declared, final Project project) {
        if (declared != null) {
            return declared;
        }
        if (project.source().dispatch() != null) {
            return project.source().dispatch();
        }
        return STRICT;
    }
}
