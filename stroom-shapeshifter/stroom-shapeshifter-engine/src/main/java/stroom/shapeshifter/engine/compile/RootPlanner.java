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
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.OutputNode.ApplyDirective;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.RefExpression.RefPart;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledOp;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.RootPlan;
import stroom.shapeshifter.engine.value.StreamSource;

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
    /// @param formats   the formats the compile reads with, which say which are binary, read anywhere
    ///                  in the project
    /// @param documentReads how often the document template references its group 0, in its body and
    ///                  captures, a call counted as more than one
    /// @return the plan
    static RootPlan plan(final Project project,
                         final CompiledTemplate[] templates,
                         final FormatRegistry formats,
                         final int documentReads) {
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

        // Any read in the project, at any depth, that names a binary format makes its input bytes
        // no encoding describes (design 50 Q-S5)
        final boolean binary = readsBinary(project, formats);
        if (source == null) {
            return new RootPlan(dispatch, roots, ignoreErrors, NO_BODIES,
                    new CompiledOp.Element[0], NO_BODIES, null, binary, false, false, null);
        }
        if (streamRoot(source.template())) {
            // The configuration's own flag alone: each apply-templates in the body adds its own, as
            // any template's does, rather than the first one's gating them all
            final boolean once = readsOnce(source.template(), documentReads);
            return new RootPlan(dispatch, new CompiledTemplate[0], project.source().ignoreErrors(), NO_BODIES,
                    new CompiledOp.Element[0], NO_BODIES, source, binary,
                    binaryRead(source.template(), formats) != null, once, seek(source.template(), once, formats));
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
                tails.toArray(NO_BODIES), null, binary, false, false, null);
    }

    /// What makes a stream root's document seek in its input (design 51 M1, step 1a): anything it
    /// does with its input but read it once, or a format that seeks in the one read it makes.
    ///
    /// @param document  the document template, a stream root
    /// @param readsOnce whether it reads its input once and does nothing else with it
    /// @param formats   the formats the compile reads with, which say which seek
    /// @return what seeks, or null where reading the input once, in order, is enough
    static RootPlan.Seek seek(final Template document, final boolean readsOnce, final FormatRegistry formats) {
        if (!readsOnce) {
            return new RootPlan.Seek(document.name(), null);
        }
        final String format = seekingRead(document.body(), formats);
        return format == null ? null : new RootPlan.Seek(document.name(), format);
    }

    // The format of a read in a body, any element or branch within it, that seeks, or null
    private static String seekingRead(final List<OutputNode> body, final FormatRegistry formats) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.ApplyTemplates apply && apply.directive().read() != null) {
                final RecordFormat format = formats.format(apply.directive().read().format());
                if (format != null && format.access() == StreamSource.Access.SEEKABLE) {
                    return format.name();
                }
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    final String seeking = seekingRead(inner, formats);
                    if (seeking != null) {
                        return seeking;
                    }
                }
            }
        }
        return null;
    }

    /// Whether a stream root's document reads its input once and does nothing else with it (design
    /// 50 Q-S1): it has no guard, its one reference to its group 0, a capture of it counted as one,
    /// is its one apply-templates, which reads, and no for-each or for-each-group runs it more than
    /// once.
    ///
    /// @param document      the document template, a stream root
    /// @param documentReads how often its body and captures reference its group 0
    /// @return whether its input can be handed to it read once in order
    static boolean readsOnce(final Template document, final int documentReads) {
        return document.guard() == null && documentReads == 1 && onlyReads(document.body())
               && applies(document.body(), false) == 1;
    }

    // How many apply-templates a body runs that read its whole group 0: any that does not, or one
    // in a for-each or a for-each-group, which may run it again and again, counts as more than one
    private static int applies(final List<OutputNode> body, final boolean repeated) {
        int count = 0;
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.ApplyTemplates apply) {
                count += repeated || !wholeGroup(apply.directive().select()) ? 2 : 1;
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    count += applies(inner, repeated || repeats(node));
                }
            }
        }
        return count;
    }

    // Whether a holder runs its bodies more than once
    private static boolean repeats(final OutputNode node) {
        return node instanceof OutputNode.ForEach || node instanceof OutputNode.ForEachGroup;
    }

    // Whether an expression is the match's group 0 itself, as an apply-templates with no select is
    private static boolean wholeGroup(final RefExpression select) {
        return select != null && select.parts().size() == 1
               && select.parts().getFirst() instanceof final RefPart.Capture capture
               && capture.varId() == null && capture.label() == null && capture.group() == 0
               && capture.matchIndex() == null;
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

    // Whether any template of a project reads its input's bytes as a binary format, however deep,
    // and whether or not the root reaches it: conservative, as Q-S5 rules, where a read is
    // unreachable, which a project has no reason to hold
    private static boolean readsBinary(final Project project, final FormatRegistry formats) {
        for (final Template template : project.templates()) {
            if (binaryRead(template, formats) != null) {
                return true;
            }
        }
        return false;
    }

    /// The binary format a template reads the input's bytes as, where it does (design 50 Q-S5, 3f's
    /// review): an apply-templates in its body, however deep, that reads a binary format from what
    /// the template matched of the input as stored, a group or label of its match, or a variable it
    /// captured one into. A record template's groups are a reading's values, and a transform's or a
    /// variable's result is what it made: neither is the input's bytes, so a payload decoded from a
    /// text feed, base64 Parquet in a JSON field say, does not make the feed binary.
    ///
    /// @param template the template
    /// @param formats  the formats the compile reads with, which say which are binary
    /// @return the format's name, or null where the template reads none of the input as binary
    static String binaryRead(final Template template, final FormatRegistry formats) {
        if (template.match() instanceof MatchExpression.Record) {
            return null;
        }
        return binaryRead(template, template.body(), formats);
    }

    // The binary format an apply-templates in a body, any element or branch within it, reads the
    // template's input bytes as, or null
    private static String binaryRead(final Template template,
                                     final List<OutputNode> body,
                                     final FormatRegistry formats) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.ApplyTemplates apply && apply.directive().read() != null) {
                final RecordFormat format = formats.format(apply.directive().read().format());
                if (format != null && format.binary() && inputBytes(template, apply.directive().select())) {
                    return format.name();
                }
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    final String read = binaryRead(template, inner, formats);
                    if (read != null) {
                        return read;
                    }
                }
            }
        }
        return null;
    }

    // Whether an expression is the input's bytes as a template matched them: one part, a group or
    // label of its match, or a variable the template captured a group or label into
    private static boolean inputBytes(final Template template, final RefExpression select) {
        if (select == null || select.parts().size() != 1
            || !(select.parts().getFirst() instanceof final RefPart.Capture capture)) {
            return false;
        }
        if (capture.varId() == null) {
            return true;
        }
        for (final CaptureBinding binding : template.captures()) {
            if (binding.name().equals(capture.varId())
                && (binding.select() instanceof CaptureBinding.CaptureSource.Group
                    || binding.select() instanceof CaptureBinding.CaptureSource.Label)) {
                return true;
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

    /// An apply-templates in either of its instructions: into bytes, or into records.
    private static boolean isApply(final CompiledOp op) {
        return op instanceof CompiledOp.Apply || op instanceof CompiledOp.ApplyRecords;
    }
}
