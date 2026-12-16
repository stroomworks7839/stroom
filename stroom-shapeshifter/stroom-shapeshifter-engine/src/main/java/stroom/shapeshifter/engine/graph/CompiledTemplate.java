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

package stroom.shapeshifter.engine.graph;

import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.TypedValue;

/// A template, its compiled match, and its compiled body, together, with what the match loop
/// would otherwise ask the authored [Template] for decided here (design 29 §3.1, D51), so
/// that the match loop reads a field rather than walking to the model. Build one with
/// [#of], which derives those components; the canonical constructor takes them already
/// derived and does not check them against the template.
///
/// Inlined rather than looked up because the match loop touches this once per candidate per
/// position, which is the hottest thing the engine does — and what a match runs next is its
/// body, already compiled.
///
/// @param template     the authored template, carried for its name, its identifier, and its
///                     messages; the facts below are decided once here
///                     rather than read from it per candidate (design 29 §3.1)
/// @param match        its compiled match expression
/// @param body         its compiled body
/// @param encoding     the encoding the template reads: its declared override, parsed and
///                     validated (E3), or one the templates handing it text read, a template
///                     handed more than one being compiled once for each (design 50's encoding
///                     review, step C); null for the run's, which a byte-order mark may still have
///                     replaced
/// @param captures     its bindings, compiled: where each reads and the cast it declares (D50)
/// @param maxMatch     how many matches count before the template stops being tried, or
///                     [Template.MatchLimits#UNLIMITED]; read per candidate per pass
/// @param consume      whether this is an eater, whose matches advance without counting (D36)
/// @param contentGroup the group a match hands its body: the field for a delimiter template,
///                     which is group 1, and the whole match for every other
/// @param onlyMatch    the match indices whose bodies run, or null for all of them
/// @param parentOnly   the parent's match indices the template is a candidate at, decided on the
///                     way into a level (design 51 M10), or null for every one
/// @param conditions   the compiled `conditions` a match must hold to be one (design 51 §6.3), or null
/// @param clearNames   the captures' lists a first match restarts: every list-declared binding but a
///                     key-value one, which names its own. The compiler's array, never written;
///                     handed out rather than copied because the run iterates it per record
/// @param captureNames every binding's name, which a recursive apply shadows. The compiler's
///                     array, on the same terms
/// @param declared     the names the template's entry declares, restored on its exit: its
///                     declarations, then the names its readers' events are bound to
/// @param initial      what each declared name starts as, null for unset
/// @param readers      the names its readers' events are bound to (design 51 M16), declared too
///                     where it is called, so that a dispatch finds only the events its own call
///                     bound on this entry, never an earlier record's or a caller's
/// @param params       the parameters it declares on entry when reached by dispatch, declared too,
///                     which the dispatching apply's arguments set (design 52 F1); none for a
///                     template called by name, whose call binds them
public record CompiledTemplate(Template template,
                               CompiledMatch match,
                               CompiledOp[] body,
                               Encoding encoding,
                               CompiledCapture[] captures,
                               int maxMatch,
                               boolean consume,
                               int contentGroup,
                               int[] onlyMatch,
                               int[] parentOnly,
                               CompiledConditions conditions,
                               VarName[] clearNames,
                               VarName[] declared,
                               TypedValue[] initial,
                               VarName[] readers,
                               VarName[] params) {

    public CompiledTemplate {
        // The body is not copied, and the omission is deliberate. The line this replaced read
        // List.copyOf(body), which was a no-op: the compiler already handed over an immutable
        // list, and List.copyOf returns such a list unchanged. Cloning the array instead would
        // be a real copy per template that the old code never made — and it would buy nothing,
        // because body() hands the array straight out. A defensive copy behind a leaking
        // accessor is half a guarantee; the rule that nothing writes to a body is on
        // CompiledOp, where it can be checked.
    }
}
