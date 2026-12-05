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

package stroom.shapeshifter.engine.compile;

import stroom.shapeshifter.config.CaptureBinding;
import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.OutputNode.ApplyDirective;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledOp;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.RootPlan;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/// Settling how a run begins and ends, once, when the project compiles.
///
/// The document template's body is split at its apply-templates: what comes before is written
/// once at the start, what comes after once at the end, and the apply-templates itself is the loop
/// over the input. None of that depends on the input, so none of it belongs in a run — it was
/// recomputed per run, which is per stream in a pipeline processing many, and design 29 §3.5 is the
/// entry that says so.
final class RootPlanner {

    /// Shared empty, so a level with nothing after its apply allocates no array.
    private static final CompiledOp[] EMPTY = new CompiledOp[0];

    /// Shared empty, and the array template the plan's levels collect into.
    private static final CompiledOp[][] NO_BODIES = new CompiledOp[0][];

    private RootPlanner() {
    }

    /// Settle the plan for a compiled configuration.
    ///
    /// @param project   the configuration
    /// @param templates its templates, compiled
    /// @param formats   the formats the compile reads with, which say which are binary
    /// @return the plan
    static RootPlan plan(final Project project, final CompiledTemplate[] templates, final FormatRegistry formats) {
        final CompiledTemplate source = Arrays.stream(templates)
                .filter(t -> t.match() instanceof CompiledMatch.Source)
                .findFirst()
                .orElse(null);
        final ApplyDirective directive = source == null
                ? null
                : applyDirective(source.template().body());
        final String mode = directive == null ? null : directive.mode();
        final Dispatch dispatch = Dispatch.effective(
                directive == null ? null : directive.dispatch(), project);
        final CompiledTemplate[] roots = Arrays.stream(templates)
                .filter(t -> !(t.match() instanceof CompiledMatch.Source))
                .filter(t -> Objects.equals(t.template().mode(), mode))
                .toArray(CompiledTemplate[]::new);
        // The root level's gate is the configuration's own ignoreErrors — DS3's flag on the
        // dataSplitter element itself — or the document template's directive saying so.
        final boolean ignoreErrors = project.source().ignoreErrors()
                                     || (directive != null && directive.ignoreErrors());

        if (source == null) {
            return new RootPlan(dispatch, roots, ignoreErrors, NO_BODIES,
                    new CompiledOp.Element[0], NO_BODIES, null, false);
        }
        if (streamRoot(source.template())) {
            // The configuration's own flag alone: each apply-templates in the body adds its own, as
            // any template's does, rather than the first one's gating them all
            return new RootPlan(dispatch, new CompiledTemplate[0], project.source().ignoreErrors(), NO_BODIES,
                    new CompiledOp.Element[0], NO_BODIES, source, readsBinary(source.template().body(), formats));
        }
        final List<CompiledOp[]> prologues = new ArrayList<>();
        final List<CompiledOp.Element> opened = new ArrayList<>();
        final List<CompiledOp[]> tails = new ArrayList<>();
        CompiledOp[] level = source.body();
        while (true) {
            final int at = indexOfApplyOrEnclosingElement(level);
            if (at < 0) {
                prologues.add(level);
                tails.add(EMPTY);
                break;
            }
            prologues.add(Arrays.copyOfRange(level, 0, at));
            tails.add(Arrays.copyOfRange(level, at + 1, level.length));
            if (level[at] instanceof final CompiledOp.Element element) {
                opened.add(element);
                level = element.body();
            } else {
                break;
            }
        }
        return new RootPlan(dispatch, roots, ignoreErrors,
                prologues.toArray(NO_BODIES), opened.toArray(new CompiledOp.Element[0]),
                tails.toArray(NO_BODIES), null, false);
    }

    /// Whether a document template is a stream root (design 50 §15, Q-P8): it captures its group 0,
    /// the input, or one of its apply-templates reads a format. Its body then runs once, whole,
    /// over the input held as a stream, and its apply-templates are dispatches like any other's;
    /// any other document template's apply-templates is the loop over the input's bytes.
    ///
    /// @param document the document template
    /// @return whether it is a stream root
    static boolean streamRoot(final Template document) {
        for (final CaptureBinding capture : document.captures()) {
            if (capture.select() instanceof final CaptureBinding.CaptureSource.Group group && group.group() == 0) {
                return true;
            }
        }
        return reads(document.body());
    }

    // Whether a body, any element or branch within it, holds an apply-templates that reads a binary
    // format: a stream root's whose does is handed its input as the bytes stored, as a binary
    // format's arm was
    private static boolean readsBinary(final List<OutputNode> body, final FormatRegistry formats) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.ApplyTemplates apply && apply.directive().read() != null) {
                final RecordFormat format = formats.format(apply.directive().read().format());
                if (format != null && format.binary()) {
                    return true;
                }
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    if (readsBinary(inner, formats)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /// Whether every apply-templates in a body, any element or branch within it, reads a format.
    ///
    /// @param body the body
    /// @return true where none hands what it selects to a byte mode or a mode of values
    static boolean onlyReads(final List<OutputNode> body) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.ApplyTemplates apply && apply.directive().read() == null) {
                return false;
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    if (!onlyReads(inner)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    // Whether a body, any element or branch within it, holds an apply-templates that reads
    private static boolean reads(final List<OutputNode> body) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.ApplyTemplates apply && apply.directive().read() != null) {
                return true;
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    if (reads(inner)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /// The directive of the first apply-templates in a body, searched top down and inside any
    /// `element` that encloses it — the same descent the split makes.
    static ApplyDirective applyDirective(final List<OutputNode> body) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.ApplyTemplates apply) {
                return apply.directive();
            }
            if (node instanceof final OutputNode.Element element) {
                final ApplyDirective inside = applyDirective(element.body());
                if (inside != null) {
                    return inside;
                }
            }
        }
        return null;
    }

    private static int indexOfApplyOrEnclosingElement(final CompiledOp[] body) {
        for (int i = 0; i < body.length; i++) {
            final CompiledOp op = body[i];
            if (isApply(op)
                || (op instanceof final CompiledOp.Element element && containsApply(element.body()))) {
                return i;
            }
        }
        return -1;
    }

    private static boolean containsApply(final CompiledOp[] body) {
        for (final CompiledOp op : body) {
            if (isApply(op)
                || (op instanceof final CompiledOp.Element element && containsApply(element.body()))) {
                return true;
            }
        }
        return false;
    }

    /// An apply-templates in any of its instructions: into bytes, a format or records.
    private static boolean isApply(final CompiledOp op) {
        return op instanceof CompiledOp.Apply || op instanceof CompiledOp.ApplyNative
               || op instanceof CompiledOp.ApplyRecords;
    }
}
