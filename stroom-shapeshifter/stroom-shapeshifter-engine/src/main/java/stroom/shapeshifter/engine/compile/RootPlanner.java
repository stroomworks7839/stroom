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
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.Instruction;
import stroom.shapeshifter.config.Instruction.ApplyDirective;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.RefExpression.RefPart;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledOp;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.RootPlan;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.format.api.FormatRegistry;
import stroom.shapeshifter.format.api.RecordFormat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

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

    // Any and classify work over the content whole, and at the root the only whole is the input,
    // which is read a buffer at a time: the buffer bounds memory and decides nothing (design 53
    // W11), so the root reads its records in order and hands each to them.
    private static void refuseWholeContentAtTheRoot(final Dispatch dispatch, final boolean said) {
        final String name = dispatch.name().toLowerCase(Locale.ROOT);
        throw new ConfigException("The input is dispatched with " + name + (said ? "" : ", the source's dispatch")
                + ", which works over its content whole, but the input is read a buffer at a time and has no"
                + " whole to give it. Dispatch the input " + (said ? "" : "(the source's dispatch) ")
                + "strict, lax or lexer into its records, and say " + name + " on the apply-templates that"
                + " dispatches a record's content.");
    }

    /// Settle the plan for a compiled configuration.
    ///
    /// @param project   the configuration
    /// @param templates its templates, compiled
    /// @param formats   the formats the compile reads with, which say which are binary, read anywhere
    ///                  in the project
    /// @param documentReads how often the document template references its group 0, in its body and
    ///                  captures, a call counted as more than one
    /// @param reads     what each dispatch reads
    /// @return the plan
    static RootPlan plan(final Project project,
                         final CompiledTemplate[] templates,
                         final FormatRegistry formats,
                         final int documentReads,
                         final Reads reads) {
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

        if (source != null && streamRoot(source.template(), reads)) {
            InputStreams.refuseWholeContent(project, source.template());
        } else if (dispatch == Dispatch.ANY || dispatch == Dispatch.CLASSIFY) {
            refuseWholeContentAtTheRoot(dispatch, directive != null && directive.dispatch() != null);
        }
        // Any read in the project, at any depth, that names a binary format makes its input bytes
        // no encoding describes (design 50 Q-S5)
        final boolean binary = readsBinary(project, formats, reads);
        if (source == null) {
            return new RootPlan(dispatch, roots, ignoreErrors, NO_BODIES,
                    new CompiledOp.Element[0], NO_BODIES, null, binary, false, null, CompiledOp.NO_ARGS);
        }
        if (streamRoot(source.template(), reads)) {
            // The configuration's own flag alone: each apply-templates in the body adds its own, as
            // any template's does, rather than the first one's gating them all
            final boolean once = readsOnce(source.template(), documentReads, reads);
            return new RootPlan(dispatch, new CompiledTemplate[0], project.source().ignoreErrors(), NO_BODIES,
                    new CompiledOp.Element[0], NO_BODIES, source, binary, once,
                    seek(source.template(), once, formats, reads), CompiledOp.NO_ARGS);
        }
        final List<CompiledOp[]> prologues = new ArrayList<>();
        final List<CompiledOp.Element> opened = new ArrayList<>();
        final List<CompiledOp[]> tails = new ArrayList<>();
        CompiledOp.Arg[] args = CompiledOp.NO_ARGS;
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
                args = level[at] instanceof final CompiledOp.ApplyRecords records
                        ? records.apply().args()
                        : ((CompiledOp.Apply) level[at]).args();
                break;
            }
        }
        return new RootPlan(dispatch, roots, ignoreErrors,
                prologues.toArray(NO_BODIES), opened.toArray(new CompiledOp.Element[0]),
                tails.toArray(NO_BODIES), null, binary, false, null, args);
    }

    /// What makes a stream root's document seek in its input (design 51 M1, step 1a): anything it
    /// does with its input but read it once, or a format that seeks in the one read it makes.
    ///
    /// @param document  the document template, a stream root
    /// @param readsOnce whether it reads its input once and does nothing else with it
    /// @param formats   the formats the compile reads with, which say which seek
    /// @param reads     what each dispatch reads
    /// @return what seeks, or null where reading the input once, in order, is enough
    static RootPlan.Seek seek(final Template document,
                              final boolean readsOnce,
                              final FormatRegistry formats,
                              final Reads reads) {
        if (!readsOnce) {
            return new RootPlan.Seek(document.name(), null);
        }
        final String format = seekingRead(document, document.body(), Set.of(), formats, reads);
        return format == null ? null : new RootPlan.Seek(document.name(), format);
    }

    // The format of a read of the input in a body, any element or branch within it, that seeks, or
    // null; a read of a walk's item reads a value the walk built, not the input
    private static String seekingRead(final Template template,
                                      final List<Instruction> body,
                                      final Set<String> items,
                                      final FormatRegistry formats,
                                      final Reads reads) {
        for (final Instruction node : body) {
            final Reads.Read read = read(template, node, reads);
            if (read != null && !Reads.ofAnItem(read.bytes(), items)) {
                final RecordFormat format = formats.format(read.format());
                if (format != null && format.access() == StreamSource.Access.SEEKABLE) {
                    return format.name();
                }
            }
            if (node instanceof final Instruction.Holder holder) {
                final Set<String> within = reads.items(template, node, items);
                for (final List<Instruction> inner : holder.bodies()) {
                    final String seeking = seekingRead(template, inner, within, formats, reads);
                    if (seeking != null) {
                        return seeking;
                    }
                }
            }
        }
        return null;
    }

    /// Whether a stream root's document reads its input once and does nothing else with it (design
    /// 50 Q-S1): its one reference to its group 0, a capture of it counted as one, is its one
    /// apply-templates that reads, or its one walk of a reader's events (design 51 step 4f), and no
    /// for-each or for-each-group runs it more than once.
    ///
    /// @param document      the document template, a stream root
    /// @param documentReads how often its body and captures reference its group 0
    /// @param reads         what each dispatch reads
    /// @return whether its input can be handed to it read once in order
    static boolean readsOnce(final Template document, final int documentReads, final Reads reads) {
        return documentReads == 1 && reads.only(document, document.body())
               && applies(document, document.body(), false, Set.of(), reads) == 1 && !handsOn(document, reads);
    }

    // Whether a template hands a reader's events on (design 51 step 3c), to be read wherever they
    // are dispatched next, as often as they are: the compile cannot say they are read once
    private static boolean handsOn(final Template template, final Reads reads) {
        for (final Instruction.Read read : reads.readsIn(template)) {
            if (read.name() != null && Reads.handedOn(template.body(), read.name())) {
                return true;
            }
        }
        return false;
    }

    // How many apply-templates, and walks of a reader's events, a body runs that read its whole group
    // 0: any that does not, or one in a for-each or a for-each-group, which may run it again and
    // again, counts as more than one. What a dispatch or a walk reads is its read's bytes, a reader
    // call's argument where it selects one's events
    private static int applies(final Template template,
                               final List<Instruction> body,
                               final boolean repeated,
                               final Set<String> items,
                               final Reads reads) {
        int count = 0;
        for (final Instruction node : body) {
            // A dispatch, or a walk of a reader's events, which reads its bytes once as a dispatch of
            // them does (step 4f); none of the input where what it reads is a walk's item or reached
            // from one, a value the walk built
            final Reads.Read read = read(template, node, reads);
            final RefExpression bytes = read != null
                    ? read.bytes()
                    : node instanceof final Instruction.ApplyTemplates apply ? apply.directive().select() : null;
            if ((read != null || node instanceof Instruction.ApplyTemplates) && !Reads.ofAnItem(bytes, items)) {
                count += repeated || !wholeGroup(bytes) ? 2 : 1;
            }
            if (node instanceof final Instruction.Holder holder) {
                final Set<String> within = reads.items(template, node, items);
                for (final List<Instruction> inner : holder.bodies()) {
                    count += applies(template, inner, repeated || repeats(node), within, reads);
                }
            }
        }
        return count;
    }

    // What a node reads: an apply-templates' dispatch, or a for-each's walk, of a reader's events
    private static Reads.Read read(final Template template, final Instruction node, final Reads reads) {
        return switch (node) {
            case final Instruction.ApplyTemplates apply -> reads.of(template, apply.directive());
            case final Instruction.ForEach each -> reads.of(template, each);
            default -> null;
        };
    }

    // Whether a holder runs its bodies more than once
    private static boolean repeats(final Instruction node) {
        return node instanceof Instruction.ForEach || node instanceof Instruction.ForEachGroup;
    }

    // Whether an expression is the match's group 0 itself, as an apply-templates with no select is
    private static boolean wholeGroup(final RefExpression select) {
        return select != null && select.parts().size() == 1
               && select.parts().getFirst() instanceof final RefPart.Capture capture
               && capture.varId() == null && capture.label() == null && capture.group() == 0
               && capture.matchIndex() == null;
    }

    /// Whether a document template is a stream root (design 50 §15, Q-P8): it captures its group 0,
    /// the input, or one of its apply-templates reads a format, or it calls one on the input (design
    /// 51 step 3c), whose events may be dispatched elsewhere. Its body then runs once, whole,
    /// over the input held as a stream, and its apply-templates are dispatches like any other's;
    /// any other document template's apply-templates is the loop over the input's bytes.
    ///
    /// @param document the document template
    /// @param reads    what each dispatch reads
    /// @return whether it is a stream root
    static boolean streamRoot(final Template document, final Reads reads) {
        for (final CaptureBinding capture : document.captures()) {
            if (capture.select() instanceof final CaptureBinding.CaptureSource.Group group && group.group() == 0) {
                return true;
            }
        }
        if (reads.any(document, document.body())) {
            return true;
        }
        // A read of the input, whose events may be dispatched elsewhere (design 51 step 3c); a read
        // of anything else, a variable's bytes for a lookup say, leaves the input to the loop
        for (final Instruction.Read read : reads.readsIn(document)) {
            if (!read.select().isEmpty() && inputBytes(document, read.select().getFirst())) {
                return true;
            }
        }
        return false;
    }

    // Whether any template of a project reads its input's bytes as a binary format, however deep,
    // and whether or not the root reaches it: conservative, as Q-S5 rules, where a read is
    // unreachable, which a project has no reason to hold
    private static boolean readsBinary(final Project project, final FormatRegistry formats, final Reads reads) {
        for (final Template template : project.templates()) {
            if (binaryRead(template, formats, reads) != null) {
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
    /// @param reads    what each dispatch reads
    /// @return the format's name, or null where the template reads none of the input as binary
    static String binaryRead(final Template template, final FormatRegistry formats, final Reads reads) {
        if (template.match() instanceof MatchExpression.Path) {
            return null;
        }
        // A read reads its argument wherever its events are dispatched (design 51 step 3c)
        for (final Instruction.Read read : reads.readsIn(template)) {
            final RecordFormat format = formats.format(read.format());
            // A read with no argument is refused for it when its template compiles
            if (format != null && format.binary() && !read.select().isEmpty()
                && inputBytes(template, read.select().getFirst())) {
                return format.name();
            }
        }
        return binaryRead(template, template.body(), formats, reads);
    }

    // The binary format an apply-templates in a body, any element or branch within it, reads the
    // template's input bytes as, or null
    private static String binaryRead(final Template template,
                                     final List<Instruction> body,
                                     final FormatRegistry formats,
                                     final Reads reads) {
        for (final Instruction node : body) {
            final Reads.Read read = node instanceof final Instruction.ApplyTemplates apply
                    ? reads.of(template, apply.directive())
                    : null;
            if (read != null) {
                final RecordFormat format = formats.format(read.format());
                if (format != null && format.binary() && inputBytes(template, read.bytes())) {
                    return format.name();
                }
            }
            if (node instanceof final Instruction.Holder holder) {
                for (final List<Instruction> inner : holder.bodies()) {
                    final String inInner = binaryRead(template, inner, formats, reads);
                    if (inInner != null) {
                        return inInner;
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

    /// The directive of the first apply-templates in a body, searched top down and inside any
    /// `element` that encloses it — the same descent the split makes.
    static ApplyDirective applyDirective(final List<Instruction> body) {
        for (final Instruction node : body) {
            if (node instanceof final Instruction.ApplyTemplates apply) {
                return apply.directive();
            }
            if (node instanceof final Instruction.Element element) {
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
