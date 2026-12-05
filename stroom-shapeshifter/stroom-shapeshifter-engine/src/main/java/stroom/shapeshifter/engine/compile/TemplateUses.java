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
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.regex.LeadingAnchor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/// What one template's body refers to — the templates it calls and the applies it makes —
/// collected in one walk per body, and the two checks that read the collection: every name
/// must exist, and D36's dispatch lint must know which modes are strict.
record TemplateUses(Template template, List<String> calls, List<OutputNode.ApplyDirective> applies) {

    /// One walk per body for both kinds of reference; name resolution and the dispatch lint read it.
    static List<TemplateUses> of(final Project project) {
        final List<TemplateUses> uses = new ArrayList<>(project.templates().size());
        for (final Template template : project.templates()) {
            final List<String> calls = new ArrayList<>();
            final List<OutputNode.ApplyDirective> applies = new ArrayList<>();
            collectUses(template.body(), calls, applies);
            uses.add(new TemplateUses(template, List.copyOf(calls), List.copyOf(applies)));
        }
        return uses;
    }

    private static void collectUses(final List<OutputNode> body,
                                    final List<String> calls,
                                    final List<OutputNode.ApplyDirective> applies) {
        for (final OutputNode node : body) {
            switch (node) {
                case OutputNode.CallTemplate value -> calls.add(value.name());
                case OutputNode.ApplyTemplates apply -> applies.add(apply.directive());
                case OutputNode.Holder holder -> {
                    for (final List<OutputNode> nested : holder.bodies()) {
                        collectUses(nested, calls, applies);
                    }
                }
                case OutputNode.Binding ignored -> {
                    // Refers to no template.
                }
                case OutputNode.Leaf ignored -> {
                    // Refers to no template.
                }
            }
        }
    }

    /// Resolve every name that points at a template — a `call-template`'s target — against
    /// the templates that exist.
    ///
    /// Compilation is where a configuration's mistakes are found. Left to run time, a name
    /// with a typo in it finds nothing, and finding nothing is spelt the same as a template that
    /// legitimately wrote nothing: the run completes, the output is short, and the configuration
    /// looks correct.
    static void resolveNames(final Project project, final List<TemplateUses> uses) {
        final Set<String> names = new HashSet<>();
        for (final Template template : project.templates()) {
            names.add(template.name());
        }
        for (final TemplateUses use : uses) {
            for (final String name : use.calls()) {
                if (!names.contains(name)) {
                    throw new ConfigException("Template '" + use.template().name() + "' refers to a"
                                              + " template named '" + name + "', which does not exist");
                }
            }
        }
    }

    /// Refuse a mode called [Template#DEFAULT_MODE], on a template or on a dispatch. It is what
    /// the templates with no mode are called, so a mode of that name would be shown exactly as
    /// having none is, and a dispatch into it would read as a dispatch into the default level.
    ///
    /// @param uses Every template's uses, one per template, as [#of] gives them.
    /// @throws ConfigException Naming the first template that is in the mode or dispatches into it.
    static void refuseReservedMode(final List<TemplateUses> uses) {
        final String reserved = "a mode named '" + Template.DEFAULT_MODE + "', which is reserved: it is"
                                + " what the templates with no mode are called. Leave the mode out to";
        for (final TemplateUses use : uses) {
            final String name = use.template().name();
            if (Template.DEFAULT_MODE.equals(use.template().mode())) {
                throw new ConfigException("Template '" + name + "' is in " + reserved
                                          + " put the template there, or give the mode another name");
            }
            for (final OutputNode.ApplyDirective directive : use.applies()) {
                if (Template.DEFAULT_MODE.equals(directive.mode())) {
                    throw new ConfigException("Template '" + name + "' dispatches into " + reserved
                                              + " dispatch there, or give the mode another name");
                }
            }
        }
    }

    /// D36's dispatch lint: a line-anchored pattern in a strict or lexer level draws a warning —
    /// the anchored question means it matches at the cursor only, and a line anchor does not
    /// make it search line starts. It reads the compiled matches, so it runs after them.
    static void lintDispatch(final Project project,
                             final List<CompiledTemplate> templates,
                             final List<TemplateUses> uses,
                             final List<Message> warnings) {
        final Set<String> strictModes = new HashSet<>();
        for (final TemplateUses use : uses) {
            for (final OutputNode.ApplyDirective directive : use.applies()) {
                final Dispatch effective = Dispatch.effective(directive.dispatch(), project);
                if (effective == Dispatch.STRICT || effective == Dispatch.LEXER) {
                    strictModes.add(directive.mode());
                }
            }
        }
        for (final CompiledTemplate compiledTemplate : templates) {
            if (strictModes.contains(compiledTemplate.template().mode())
                && compiledTemplate.match() instanceof CompiledMatch.Regex regex
                && regex.pattern().leadingAnchor() == LeadingAnchor.LINE) {
                warnings.add(new Message(Severity.WARNING, "Template '"
                        + compiledTemplate.template().name()
                        + "' uses a line-anchored pattern in a strict level: it matches at the"
                        + " cursor only, and the line anchor does not make it search line"
                        + " starts. If line iteration is intended, add a line eater."));
            }
        }
    }

    /// A mode is all byte templates, all records, or all native templates of one format (design 42
    /// §3), since a level of readers or of records runs a loop of its own; and a document's input
    /// it loops over is bytes, so that root's mode is not one of records, which are handed values. A
    /// stream root's dispatches are any template's (design 50 Q-P8), and checked as theirs are.
    ///
    /// @param project the configuration
    /// @throws ConfigException naming the template that mixes a mode, or the root's mode
    static void refuseMixedModes(final Project project) {
        final Map<String, String> kinds = new HashMap<>();
        final Map<String, String> byteTemplates = new HashMap<>();
        for (final Template template : project.templates()) {
            final String mode = template.mode();
            final String kind = kindOf(template.match());
            if (kind != null) {
                final String before = kinds.putIfAbsent(mode, kind);
                if (before != null && !before.equals(kind)) {
                    throw new ConfigException("Template '" + template.name() + "' reads " + described(kind)
                                              + " in " + modeName(mode) + ", whose other templates read "
                                              + described(before) + ": a mode reads one kind");
                }
            } else if (!(template.match() instanceof MatchExpression.Source)
                       && !(template.match() instanceof MatchExpression.Named)) {
                byteTemplates.putIfAbsent(mode, template.name());
            }
        }
        for (final Map.Entry<String, String> mode : kinds.entrySet()) {
            final String byteTemplate = byteTemplates.get(mode.getKey());
            if (byteTemplate != null) {
                throw new ConfigException("Template '" + byteTemplate + "' matches bytes in "
                                          + modeName(mode.getKey()) + ", whose other templates read "
                                          + described(mode.getValue()) + ": a mode reads one kind");
            }
        }
        final Template document = project.templates().stream()
                .filter(template -> template.match() instanceof MatchExpression.Source)
                .findFirst()
                .orElse(null);
        if (document != null && RootPlanner.streamRoot(document)) {
            // A stream root's apply-templates are dispatches like any other's (design 50 Q-P8)
            return;
        }
        final OutputNode.ApplyDirective root = document == null ? null : RootPlanner.applyDirective(document.body());
        // With no document template, or none that applies templates, the input goes to the
        // default mode, as the root plan sends it.
        final String rootMode = root == null ? null : root.mode();
        if (BodyCompiler.RECORD.equals(kinds.get(rootMode))) {
            throw new ConfigException("The document dispatches its input into " + modeName(rootMode)
                                      + ", whose templates are records: the input is bytes, and a record is"
                                      + " handed a value");
        }
    }

    /// A read hands a mode records (design 50 §15): a mode a read reaches holds `record`
    /// templates, and the named or document templates a mode may share. And a dispatch into a mode
    /// of records is strict, lax or classify (Q-P7): `any` excises and `lexer` takes the longest
    /// match, and both are about bytes at a cursor, where a record is offered whole.
    ///
    /// @param project the configuration
    /// @param uses    each template's applies
    /// @throws ConfigException naming the template a read cannot hand records to, or the dispatch
    static void refuseReads(final Project project, final List<TemplateUses> uses) {
        final Map<String, String> kinds = BodyCompiler.modeKinds(project);
        for (final TemplateUses use : uses) {
            for (final OutputNode.ApplyDirective directive : use.applies()) {
                final String mode = directive.mode();
                if (directive.read() != null) {
                    refuseNonRecords(project, use.template(), directive);
                }
                if (directive.read() == null && !BodyCompiler.RECORD.equals(kinds.get(mode))) {
                    continue;
                }
                final Dispatch effective = Dispatch.effective(directive.dispatch(), project);
                if (effective == Dispatch.ANY || effective == Dispatch.LEXER) {
                    final String as = "'" + effective.name().toLowerCase(Locale.ROOT) + "'";
                    throw new ConfigException("Template '" + use.template().name() + "' dispatches into "
                                              + modeName(mode) + ", whose templates are records, as "
                                              + (directive.dispatch() == null
                                                      ? as + ", the source's default"
                                                      : as)
                                              + ": a record is offered whole, and any and lexer are about bytes"
                                              + " at a cursor; strict, lax or classify choose between records"
                                              + (directive.dispatch() == null
                                                      ? ", and one set on the apply-templates overrides the"
                                                        + " default"
                                                      : ""));
                }
            }
        }
    }

    /// A stream root's input is captured only into a stream (design 50 Q-P8): into a scalar or a list
    /// it would be read whole as text, which is what holding it as a stream is for not doing.
    ///
    /// @param project the configuration
    /// @throws ConfigException naming the document template and what it captures the input into
    static void refuseDocumentCaptures(final Project project) {
        for (final Template template : project.templates()) {
            if (!(template.match() instanceof MatchExpression.Source)) {
                continue;
            }
            for (final CaptureBinding capture : template.captures()) {
                if (!(capture.select() instanceof final CaptureBinding.CaptureSource.Group group)
                    || group.group() != 0) {
                    continue;
                }
                // A name is declared once, by whichever template, so its declaration is looked for in all
                for (final Declaration declaration : declarations(project)) {
                    if (declaration.name().equals(capture.name()) && declaration.type() != Declaration.Type.STREAM) {
                        throw new ConfigException("Template '" + template.name() + "' captures group 0 into "
                                                  + declaration.type().name().toLowerCase(Locale.ROOT) + " '"
                                                  + capture.name() + "': the document's group 0 is the input,"
                                                  + " which is captured into a stream, read where it lies");
                    }
                }
            }
        }
    }

    // Every template's declarations
    private static List<Declaration> declarations(final Project project) {
        final List<Declaration> declarations = new ArrayList<>();
        for (final Template template : project.templates()) {
            declarations.addAll(template.declarations());
        }
        return declarations;
    }

    // A template in the mode a read reaches that is not a record, nor a named or the document's
    private static void refuseNonRecords(final Project project,
                                         final Template reading,
                                         final OutputNode.ApplyDirective directive) {
        for (final Template template : project.templates()) {
            final MatchExpression match = template.match();
            if (Objects.equals(template.mode(), directive.mode())
                && !(match instanceof MatchExpression.Record)
                && !(match instanceof MatchExpression.Source)
                && !(match instanceof MatchExpression.Named)) {
                final String kind = kindOf(match);
                throw new ConfigException("Template '" + template.name() + "' "
                                          + (kind == null ? "matches bytes" : "reads " + kind) + " in "
                                          + modeName(directive.mode()) + ", which template '" + reading.name()
                                          + "' reads " + directive.read().format() + " into: a read hands a"
                                          + " mode records, and only record templates match them");
            }
        }
    }

    /// What a match reads, where it is not bytes: a format's name, or records.
    private static String kindOf(final MatchExpression match) {
        if (match instanceof final MatchExpression.Native format) {
            return format.format();
        }
        return match instanceof MatchExpression.Record ? BodyCompiler.RECORD : null;
    }

    private static String described(final String kind) {
        return BodyCompiler.RECORD.equals(kind) ? "records" : kind;
    }

    private static String modeName(final String mode) {
        return mode == null ? "the default mode" : "mode '" + mode + "'";
    }
}
