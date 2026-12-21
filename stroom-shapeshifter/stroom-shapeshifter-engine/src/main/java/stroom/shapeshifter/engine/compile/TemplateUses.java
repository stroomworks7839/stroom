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
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.format.Routes;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.regex.LeadingAnchor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/// What one template's body refers to — the templates it calls and the applies it makes —
/// collected in one walk per body, and the two checks that read the collection: every name
/// must exist, and D36's dispatch lint must know which modes are strict.
record TemplateUses(Template template, List<String> calls, List<OutputNode.ApplyDirective> applies) {

    /// One walk per body for both kinds of reference; name resolution and the dispatch lint read it.
    static List<TemplateUses> of(final Project project) {
        return of(project.templates());
    }

    /// One walk per body, over the templates given.
    ///
    /// @param templates the templates whose bodies are walked
    /// @return each template's uses, in the order given
    static List<TemplateUses> of(final List<Template> templates) {
        final List<TemplateUses> uses = new ArrayList<>(templates.size());
        for (final Template template : templates) {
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
    /// make it search line starts. It reads the compiled matches, so it runs after them. The
    /// default mode the input goes to when no document template dispatches it is one such level
    /// where the source's dispatch is.
    static void lintDispatch(final Project project,
                             final Reads reads,
                             final List<CompiledTemplate> templates,
                             final List<TemplateUses> uses,
                             final List<Message> warnings) {
        final Set<String> strictModes = new HashSet<>();
        final Dispatch atTheRoot = Dispatch.effective(null, project);
        if (defaultModeFromTheRoot(project, reads) && (atTheRoot == Dispatch.STRICT || atTheRoot == Dispatch.LEXER)) {
            strictModes.add(null);
        }
        for (final TemplateUses use : uses) {
            for (final OutputNode.ApplyDirective directive : use.applies()) {
                final Dispatch effective = Dispatch.effective(directive.dispatch(), project);
                if (effective == Dispatch.STRICT || effective == Dispatch.LEXER) {
                    strictModes.add(directive.mode());
                }
            }
        }
        for (final CompiledTemplate compiledTemplate : templates) {
            // A pattern tree compiles to one pattern, whose leading anchor the library publishes as
            // a regex's: a tree opening on a line-anchored regex is the same mistake
            final CompiledMatch match = compiledTemplate.match();
            final CompiledMatch.Regex regex = match instanceof CompiledMatch.Pattern tree
                    ? tree.regex()
                    : match instanceof CompiledMatch.Regex plain ? plain : null;
            if (strictModes.contains(compiledTemplate.template().mode())
                && regex != null
                && regex.pattern().leadingAnchor() == LeadingAnchor.LINE) {
                warnings.add(new Message(Severity.WARNING, "Template '"
                        + compiledTemplate.template().name()
                        + "' uses a line-anchored pattern in a mode dispatched strict or lexer: it matches at"
                        + " the cursor only, and the line anchor does not make it search line"
                        + " starts. If line iteration is intended, add a line eater."));
            }
        }
    }

    /// Design 51 M13: under `any` dispatch, `conditions` that read a variable a sibling template
    /// writes draw a warning naming both. `any` tries the templates in list order, each over what
    /// the ones before it left, so the value the conditions read is the last the sibling wrote anywhere
    /// in the content, not the one before this match in the data. What the sibling writes includes
    /// what the templates it calls or dispatches into write, which run within its body, the reader
    /// among them where the sibling dispatches back into its mode. Strict and lax levels, and
    /// readers', go in data order and are not warned; nor is `classify`, whose templates all run on
    /// the one content in list order by design. The document template is no one's sibling: it runs
    /// once, before any level.
    ///
    /// @param project    the configuration
    /// @param conditionsReads the names each template's conditions read, by template name, its own left out
    /// @param writes     the names each template writes, by template name, its own left out
    /// @param warnings   where the warnings go
    static void lintAnyConditions(final Project project,
                              final Map<String, Set<String>> conditionsReads,
                              final Map<String, Set<String>> writes,
                              final List<Message> warnings) {
        if (conditionsReads.isEmpty()) {
            return;
        }
        final List<TemplateUses> uses = of(project);
        final Set<String> anyModes = new HashSet<>();
        for (final TemplateUses use : uses) {
            for (final OutputNode.ApplyDirective directive : use.applies()) {
                if (Dispatch.effective(directive.dispatch(), project) == Dispatch.ANY) {
                    anyModes.add(directive.mode());
                }
            }
        }
        // The input itself is never dispatched with any, which the root refuses: only an apply-templates
        // puts a mode under any
        final Map<Template, Set<String>> within = new HashMap<>();
        for (final Template reader : project.templates()) {
            final Set<String> read = conditionsReads.get(reader.name());
            if (read == null || !levelled(reader) || !anyModes.contains(reader.mode())) {
                continue;
            }
            for (final Template sibling : project.templates()) {
                if (sibling == reader || !levelled(sibling) || !Objects.equals(sibling.mode(), reader.mode())) {
                    continue;
                }
                final Set<String> both = new TreeSet<>(read);
                both.retainAll(within.computeIfAbsent(sibling, template -> writtenWithin(template, uses, writes)));
                if (!both.isEmpty()) {
                    warnings.add(new Message(Severity.WARNING, "The conditions of template '" + reader.name()
                            + "' read "
                            + String.join(", ", both.stream().map(name -> "'" + name + "'").toList())
                            + ", which template '" + sibling.name() + "' writes, in " + modeName(reader.mode())
                            + ", dispatched with any: any tries its templates in list order, each over what"
                            + " the ones before it left, so the conditions read the last value written anywhere in"
                            + " the content, not the one before its match in the data."));
                }
            }
        }
    }

    // Whether the root plan sends the input to the default mode at the source's dispatch: with no
    // document template, or one that is no stream root and applies no templates where the plan
    // finds them. A stream root's dispatches are its body's, counted as any template's are
    private static boolean defaultModeFromTheRoot(final Project project, final Reads reads) {
        for (final Template template : project.templates()) {
            if (template.match() instanceof MatchExpression.Source
                && (RootPlanner.streamRoot(template, reads) || RootPlanner.applyDirective(template.body()) != null)) {
                return false;
            }
        }
        return true;
    }

    // Whether a template is matched in a level: neither a named template nor the document's
    private static boolean levelled(final Template template) {
        return template.match() != null && !(template.match() instanceof MatchExpression.Source);
    }

    // What a template writes, and every template it calls or dispatches into, which run within its body
    private static Set<String> writtenWithin(final Template from,
                                             final List<TemplateUses> uses,
                                             final Map<String, Set<String>> writes) {
        final Map<Template, TemplateUses> usesOf = new HashMap<>();
        for (final TemplateUses use : uses) {
            usesOf.put(use.template(), use);
        }
        final Set<String> written = new HashSet<>();
        final Set<Template> seen = new HashSet<>();
        final List<Template> pending = new ArrayList<>(List.of(from));
        while (!pending.isEmpty()) {
            final Template template = pending.removeLast();
            if (!seen.add(template)) {
                continue;
            }
            written.addAll(writes.getOrDefault(template.name(), Set.of()));
            final TemplateUses use = usesOf.get(template);
            if (use == null) {
                continue;
            }
            for (final TemplateUses other : uses) {
                final Template next = other.template();
                final boolean called = next.match() == null && use.calls().contains(next.name());
                final boolean dispatched = levelled(next) && use.applies().stream()
                        .anyMatch(directive -> Objects.equals(directive.mode(), next.mode()));
                if (called || dispatched) {
                    pending.add(next);
                }
            }
        }
        return written;
    }

    /// A mode is all byte templates or all records (design 42 §3), since a level of records runs a
    /// loop of its own; and a document's input it loops over is bytes, so that root's mode is not
    /// one of records, which are handed values. A stream root's dispatches are any template's
    /// (design 50 Q-P8), and checked as theirs are.
    ///
    /// @param project the configuration
    /// @param reads   what each dispatch reads, which says whether the document is a stream root
    /// @throws ConfigException naming the template that mixes a mode, or the root's mode
    static void refuseMixedModes(final Project project, final Reads reads) {
        final Set<String> recordModes = BodyCompiler.recordModes(project);
        for (final Template template : project.templates()) {
            if (recordModes.contains(template.mode()) && matchesBytes(template.match())) {
                throw new ConfigException("Template '" + template.name() + "' " + matches(template.match()) + " in "
                                          + modeName(template.mode()) + ", whose other templates read records:"
                                          + " a mode reads one kind");
            }
        }
        final Template document = project.templates().stream()
                .filter(template -> template.match() instanceof MatchExpression.Source)
                .findFirst()
                .orElse(null);
        final OutputNode.ApplyDirective root = document == null ? null : RootPlanner.applyDirective(document.body());
        // With no document template, or none that applies templates, the input goes to the
        // default mode, as the root plan sends it.
        final String rootMode = root == null ? null : root.mode();
        if (document != null && RootPlanner.streamRoot(document, reads)) {
            // A stream root's apply-templates are dispatches like any other's (design 50 Q-P8)
            return;
        }
        for (final Template template : project.templates()) {
            if (template.match() instanceof MatchExpression.Value && Objects.equals(template.mode(), rootMode)) {
                throw new ConfigException("Template '" + template.name() + "' matches plain values in "
                                          + modeName(rootMode) + ", which the document dispatches its input into:"
                                          + " the input is bytes, and a value template is handed a value");
            }
        }
        if (recordModes.contains(rootMode)) {
            throw new ConfigException("The document dispatches its input into " + modeName(rootMode)
                                      + ", whose templates are records: the input is bytes, and a record is"
                                      + " handed a value");
        }
    }

    /// The paths of a mode pick records no two of their routes reach together (design 51 M14): the
    /// record is what the outermost pick picks, and what lies inside it is reached by dispatching it
    /// to a mode of its own, so a path inside another's is refused, and so is one that would reach a
    /// record another reaches, an element by its position beside every element. Paths at routes
    /// apart are walked at once (design 51 step 4b2). What clashes is what [Routes#clash] says, the
    /// walk's own account.
    ///
    /// @param project the configuration
    /// @throws ConfigException naming both templates
    static void refuseRoutes(final Project project) {
        // By mode, each route its paths pick and the template that first picks it
        final Map<String, Map<Route, Template>> picks = new LinkedHashMap<>();
        for (final Template template : project.templates()) {
            if (template.match() instanceof final MatchExpression.Path path) {
                picks.computeIfAbsent(template.mode(), mode -> new LinkedHashMap<>())
                        .putIfAbsent(path.route(), template);
            }
        }
        for (final Map<Route, Template> mode : picks.values()) {
            final List<Route> routes = new ArrayList<>(mode.keySet());
            final int[] clash = Routes.clash(routes);
            if (clash == null) {
                continue;
            }
            final Route outer = routes.get(clash[0]);
            final Route inner = routes.get(clash[1]);
            final Template picksOuter = mode.get(outer);
            final Template picksInner = mode.get(inner);
            if (outer.steps().size() < inner.steps().size()) {
                throw new ConfigException("Template '" + picksInner.name() + "' picks " + shown(inner) + " in "
                                          + modeName(picksInner.mode()) + ", inside " + shown(outer)
                                          + ", which template '" + picksOuter.name() + "' picks: a mode's record"
                                          + " is its outermost pick, and what lies inside it is reached by"
                                          + " dispatching the record to a mode of its own");
            }
            throw new ConfigException("Templates '" + picksOuter.name() + "' and '" + picksInner.name() + "' pick "
                                      + shown(outer) + " and " + shown(inner) + " in "
                                      + modeName(picksInner.mode()) + ", which reach a record together: a record"
                                      + " is at one route of its mode, offered to the paths at it");
        }
    }

    private static String shown(final Route route) {
        return route.isRoot() ? "the value dispatched" : "'" + route.text() + "'";
    }

    /// A read hands a mode records (design 50 §15): a mode a read reaches holds `record`
    /// templates, and the named or document templates a mode may share. And a dispatch into a mode
    /// of records is strict, lax or classify (Q-P7): `any` excises and `lexer` takes the longest
    /// match, and both are about bytes at a cursor, where a record is offered whole.
    ///
    /// @param project the configuration
    /// @param uses    each template's applies
    /// @param reads   what each dispatch reads, by the reader's events it selects
    /// @throws ConfigException naming the template a reader cannot hand records to, or the dispatch
    static void refuseReads(final Project project, final List<TemplateUses> uses, final Reads reads) {
        final Set<String> recordModes = BodyCompiler.recordModes(project);
        for (final TemplateUses use : uses) {
            for (final OutputNode.ApplyDirective directive : use.applies()) {
                final String mode = directive.mode();
                final Reads.Read read = reads.of(use.template(), directive);
                if (read != null) {
                    refuseNonRecords(project, use.template(), directive, read.format());
                }
                if (read == null && !recordModes.contains(mode)) {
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
                    if (declaration.name().equals(capture.name()) && declaration.type() != Declaration.Type.BYTES) {
                        throw new ConfigException("Template '" + template.name() + "' captures group 0 into "
                                                  + declaration.type().name().toLowerCase(Locale.ROOT) + " '"
                                                  + capture.name() + "': the document's group 0 is the input,"
                                                  + " which is captured into bytes, read where it lies");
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

    // A template in the mode a reader's events reach that is not a record, nor a named or the document's
    private static void refuseNonRecords(final Project project,
                                         final Template reading,
                                         final OutputNode.ApplyDirective directive,
                                         final String format) {
        for (final Template template : project.templates()) {
            if (Objects.equals(template.mode(), directive.mode()) && matchesBytes(template.match())) {
                throw new ConfigException("Template '" + template.name() + "' " + matches(template.match()) + " in "
                                          + modeName(directive.mode()) + ", which template '" + reading.name()
                                          + "' dispatches the events of its " + format + " reader into: a reader"
                                          + " hands a mode records, and only record templates match them");
            }
        }
    }

    // Whether a template matches bytes, or a plain value handed as one: neither a path, nor the
    // document's, nor a named one, with no match, which read nothing and may share any mode
    private static boolean matchesBytes(final MatchExpression match) {
        return match != null
               && !(match instanceof MatchExpression.Path)
               && !(match instanceof MatchExpression.Source);
    }

    // What a template that is no path matches, in words
    private static String matches(final MatchExpression match) {
        return match instanceof MatchExpression.Value ? "matches plain values" : "matches bytes";
    }

    private static String modeName(final String mode) {
        return mode == null ? "the default mode" : "mode '" + mode + "'";
    }
}
