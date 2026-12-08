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

import stroom.shapeshifter.config.Dispatch;

/// How a run begins and ends, settled once when the project compiles.
///
/// The document template's body is split at its apply-templates: what comes before is written
/// once at the start, what comes after once at the end, and the apply-templates itself is the loop
/// over the input. Running the prologues in order with each level's element opened after its
/// prologue, then the loop, then the tails in reverse with each element closed after its tail, is
/// the body run in one piece with the loop where the apply-templates was. A body with no
/// apply-templates is all prologue.
///
/// None of that depends on the input, so none of it belongs in a run. It was recomputed per
/// run — the source template found by a stream filter, its body walked for the directive, the
/// roots filtered, and the split rebuilt — which is per stream in a pipeline processing many, and
/// design 29 §3.5 is the entry that says so.
///
/// @param dispatch         the dispatch the root level runs under
/// @param roots            the templates the loop dispatches to, in authored order
/// @param ignoreErrors     the root level's gate: the configuration's own flag, or the directive's
/// @param prologues        each level's ops before the apply-templates, outermost first
/// @param opened           the elements enclosing the apply-templates, outermost first
/// @param tails            each level's ops after the apply-templates, outermost first
/// @param stream           the document template of a stream root (design 50 Q-P8), whose body runs
///                         once, whole, over the input held as a stream, its group 0; null for a
///                         root that loops over the input's bytes, as the rest of the plan says
/// @param readsBinary      whether any template of the project, at any depth, reads a binary
///                         format (design 50 Q-S5): the input is then bytes as stored, which no
///                         encoding describes
/// @param streamReadsBinary whether the stream root's document itself reads its input as a binary
///                         format (design 50 5b's review): the input is then read where it lies,
///                         by a reader that may seek, and has no lines a run in order would count
/// @param readsOnce        whether the stream root's document reads its input once and does nothing
///                         else with it (design 50 Q-S1): it captures nothing, has no guard,
///                         and its one apply-templates, run once, reads its group 0. Its input is then handed
///                         to it read once in order, held nowhere, unless the format of that one
///                         read seeks, which [#seek] says; any other stream root seeks in its
///                         input, and a run of it is refused one read once in order
/// @param seek             what makes a run of the project seek in its input (design 51 M1), or
///                         null where reading it once, in order, is enough
public record RootPlan(Dispatch dispatch,
                       CompiledTemplate[] roots,
                       boolean ignoreErrors,
                       CompiledOp[][] prologues,
                       CompiledOp.Element[] opened,
                       CompiledOp[][] tails,
                       CompiledTemplate stream,
                       boolean readsBinary,
                       boolean streamReadsBinary,
                       boolean readsOnce,
                       Seek seek) {

    /// What makes a run of a project seek in its input, settled when it compiles (design 51 M1,
    /// step 1a): the one place that says so, which the caller asks before it hands the input over.
    ///
    /// Only a stream root's input is ever sought in: a root that loops over the input reads it
    /// once, in order, through the window, and every stream a run makes below the root is a region
    /// of the root's input or of bytes held. A stream root's document seeks where it does anything
    /// with its input but read it once, or where the one read it makes is a format that seeks.
    ///
    /// @param template the name of the template whose reading seeks, the stream root's document
    /// @param format   the format that seeks, where the document's one read is what seeks; null
    ///                 where the document captures its input, references it again, reads it more
    ///                 than once or may, calls a template, or has a guard
    public record Seek(String template, String format) {

        /// What seeks, as a message says it.
        ///
        /// @return the template, and why it seeks
        public String reason() {
            return format == null
                    ? "Template '" + template + "' does more with its input than read it once"
                    : "Template '" + template + "' reads its input as " + format + ", a format that seeks";
        }
    }
}
