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

package stroom.shapeshifter.client.model;

import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.OutputNode.ApplyDirective;
import stroom.shapeshifter.config.OutputNode.ApplyTemplates;
import stroom.shapeshifter.config.OutputNode.Attribute;
import stroom.shapeshifter.config.OutputNode.Call;
import stroom.shapeshifter.config.OutputNode.Choose;
import stroom.shapeshifter.config.OutputNode.Element;
import stroom.shapeshifter.config.OutputNode.ForEach;
import stroom.shapeshifter.config.OutputNode.ForEachGroup;
import stroom.shapeshifter.config.OutputNode.If;
import stroom.shapeshifter.config.OutputNode.Switch;
import stroom.shapeshifter.config.OutputNode.SwitchCase;
import stroom.shapeshifter.config.OutputNode.Variable;
import stroom.shapeshifter.config.OutputNode.WhenBranch;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.Template;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/// Modes are not declared anywhere: a mode exists through the templates in it and the
/// apply-templates sites that dispatch into it (design 18 §5.6). So the mode editor's operations
/// are rewrites over both — a rename touches every template of the mode and every site naming
/// it, a removal is only of a mode with no templates — and this is where those rewrites live.
public final class Modes {

    /// What a mode's name means, beneath the field that asks for one.
    public static final String HELP =
            "Templates in a mode are dispatched only by apply-templates sites naming it.";

    // How the strip names the document as a site
    private static final String THE_DOCUMENT = "the document";

    private Modes() {
    }

    /// A mode's name as the editor shows it: the name, or [Template#DEFAULT_MODE] for the
    /// templates with no mode, which is reserved so that it means only that (design 47 §7.3,
    /// ruled 2026-11-19). A mode that is nonetheless named `default` — the editor will not name
    /// one so, but a project written elsewhere can hold one, and the engine refuses it — says
    /// so, so that it is never shown as the templates with no mode.
    ///
    /// @param mode The mode, or null for none.
    /// @return What to call it.
    public static String label(final String mode) {
        if (mode == null) {
            return Template.DEFAULT_MODE;
        }
        return Template.DEFAULT_MODE.equals(mode)
                ? mode + " (reserved)"
                : mode;
    }

    /// What removing a mode that dispatches still point at asks first: the dispatches lose
    /// their mode, so go to the templates with no mode.
    ///
    /// @param mode The mode.
    /// @param sites How many apply-templates sites still dispatch into it.
    /// @return The question.
    public static String removeQuestion(final String mode, final int sites) {
        return "Remove mode '" + mode + "'? " + sites + (sites == 1
                ? " apply-templates site still dispatches"
                : " apply-templates sites still dispatch")
               + " into it; those become dispatches into mode " + label(null)
               + ", and the messages will say so.";
    }

    /// Why a mode cannot be called a name, or null when it can: the reserved name is the
    /// templates with no mode, and the engine refuses it as a mode.
    ///
    /// @param name The name, trimmed.
    /// @return The reason, or null.
    public static String whyNotName(final String name) {
        if (name.isEmpty()) {
            return "A mode needs a name";
        }
        if (Template.DEFAULT_MODE.equals(name)) {
            return "'" + Template.DEFAULT_MODE + "' is what the templates with no mode are called";
        }
        return null;
    }

    /// Whether any template is dispatched in a mode (null for the root).
    public static boolean hasTemplates(final Project project, final String mode) {
        if (project == null) {
            return false;
        }
        for (final Template template : project.templates()) {
            if (Objects.equals(template.mode(), mode)) {
                return true;
            }
        }
        return false;
    }

    /// The modes the project has, templates' first then sites', in first-appearance order.
    public static List<String> of(final Project project) {
        final Set<String> modes = new LinkedHashSet<>();
        for (final Template template : project.templates()) {
            if (template.mode() != null) {
                modes.add(template.mode());
            }
        }
        for (final Template template : project.templates()) {
            mapApply(template.body(), directive -> {
                if (directive.mode() != null) {
                    modes.add(directive.mode());
                }
                return directive;
            });
        }
        return new ArrayList<>(modes);
    }

    public static int templateCount(final Project project, final String mode) {
        int count = 0;
        for (final Template template : project.templates()) {
            if (Objects.equals(template.mode(), mode)) {
                count++;
            }
        }
        return count;
    }

    /// The mode a new `apply-templates` dispatches into before the author says (design 47 I): the
    /// one mode nothing dispatches into yet, where there is exactly one. A mode just added and not
    /// yet dispatched is what the next dispatch is for; with two such, or none, there is no one
    /// answer, and the card starts at the default. Never the mode of the template the card is
    /// in: a template dispatching into its own mode recurses until the engine calls it a runaway.
    ///
    /// @param project The project, or null for none.
    /// @param modes Every mode the editor knows, each once: the project's and those named with no
    ///              template yet.
    /// @param own The mode of the template the card is in, or null.
    /// @return The mode, or null.
    public static String onlyUndispatched(final Project project, final List<String> modes, final String own) {
        if (project == null) {
            return null;
        }
        final Set<String> dispatched = dispatchedModes(project);
        String only = null;
        for (final String mode : modes) {
            if (mode != null && !mode.equals(own) && !dispatched.contains(mode)) {
                if (only != null) {
                    return null;
                }
                only = mode;
            }
        }
        return only;
    }

    /// What a dispatch's card says beneath its mode where what it dispatches and the mode's
    /// templates disagree (design 50 Q-E4), or null where they do not. A reader's events dispatched
    /// hand a mode records, which only path templates match, so a template there that matches bytes
    /// or plain values is named, as the compile will refuse it; and a mode of path templates handed
    /// anything else is handed what is selected as it is, which is records only where it is a list
    /// or a map, so that is said as what the dispatch rests on rather than as a fault. A mode with no
    /// templates yet, or only the document's or named ones, which read nothing, says nothing. It
    /// is said and not refused, so that an author may call a reader before rewriting the mode.
    ///
    /// @param project The project, or null for none.
    /// @param mode The mode dispatched into, or null for the templates with no mode.
    /// @param reads Whether the dispatch dispatches a reader's events.
    /// @return What is said, or null.
    public static String readNote(final Project project, final String mode, final boolean reads) {
        if (project == null) {
            return null;
        }
        for (final Template template : project.templates()) {
            if (!Objects.equals(template.mode(), mode)) {
                continue;
            }
            if (reads && matchesBytes(template.match())) {
                return "Template '" + template.name() + "' in mode '" + label(mode) + "' matches "
                       + (template.match() instanceof MatchExpression.Value ? "plain values" : "bytes")
                       + ", and a reader's events hand the mode records, which only path templates match.";
            }
            if (!reads && template.match() instanceof MatchExpression.Path) {
                return "Mode '" + label(mode) + "' holds path template '" + template.name() + "': unless it is"
                       + " a reader's events, what is selected is handed to it as a value, so it should be a list or"
                       + " a map.";
            }
        }
        return null;
    }

    /// Whether any dispatch into a mode dispatches a reader's events: a template added to the mode
    /// is then for the records the reader hands it (design 50 step 4c, design 51 M16).
    ///
    /// @param project The project, or null for none.
    /// @param mode The mode, or null for the templates with no mode.
    /// @param formats The names of the formats a call may name, as far as they are known.
    /// @return Whether a reader's events reach it.
    public static boolean readInto(final Project project, final String mode, final Collection<String> formats) {
        if (project == null) {
            return false;
        }
        final boolean[] found = {false};
        for (final Template template : project.templates()) {
            mapApply(template.body(), directive -> {
                if (Objects.equals(directive.mode(), mode)
                    && readsEvents(template, directive.select(), formats)) {
                    found[0] = true;
                }
                return directive;
            });
        }
        return found[0];
    }

    /// Whether a dispatch's select is a reader's events: a name alone, which a call to a format in
    /// the dispatch's template binds (design 51 M16). The compile reads them with the format's
    /// reader, made for the mode dispatched into.
    ///
    /// @param template The template the dispatch is in, or null for none.
    /// @param select The dispatch's select, or null for none.
    /// @param formats The names of the formats a call may name, as far as they are known.
    /// @return Whether it selects a reader's events.
    public static boolean readsEvents(final Template template,
                                      final RefExpression select,
                                      final Collection<String> formats) {
        final String name = select == null ? null : select.bareName();
        return template != null && name != null && bindsReader(template.body(), name, formats);
    }

    /// Whether a mode is one of records: a reader's events reach it, or it already holds a path
    /// template, as the compile counts a mode of records. A template added to it is then a path, since
    /// a template that matches bytes there is refused (design 50 step 4c).
    ///
    /// @param project The project, or null for none.
    /// @param mode The mode, or null for the templates with no mode.
    /// @param formats The names of the formats a call may name, as far as they are known.
    /// @return Whether a template added to it is a path.
    public static boolean ofRecords(final Project project, final String mode, final Collection<String> formats) {
        if (project == null) {
            return false;
        }
        for (final Template template : project.templates()) {
            if (Objects.equals(template.mode(), mode) && template.match() instanceof MatchExpression.Path) {
                return true;
            }
        }
        return readInto(project, mode, formats);
    }

    /// The first dispatch in a template, however deep, that selects a name alone: where a reader's
    /// events bound to the name are dispatched, and so the mode a trial of the reader lists the
    /// fields of (design 50 step 4d).
    ///
    /// @param template The template, or null for none.
    /// @param name The name, or null for none.
    /// @return The dispatch, or null where none selects it.
    public static ApplyDirective dispatchOfName(final Template template, final String name) {
        if (template == null || name == null) {
            return null;
        }
        final ApplyDirective[] found = {null};
        mapApply(template.body(), directive -> {
            if (found[0] == null && directive.select() != null && name.equals(directive.select().bareName())) {
                found[0] = directive;
            }
            return directive;
        });
        return found[0];
    }

    // Whether a call to a format in a body, however deep, binds its events to the name
    private static boolean bindsReader(final List<OutputNode> body,
                                       final String name,
                                       final Collection<String> formats) {
        for (final OutputNode node : body) {
            if (node instanceof final Call call && name.equals(call.name()) && formats.contains(call.function())) {
                return true;
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    if (bindsReader(inner, name, formats)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /// The path templates in a mode, in the project's order.
    ///
    /// @param project The project, or null for none.
    /// @param mode The mode, or null for the templates with no mode.
    /// @return The templates.
    public static List<Template> pathTemplates(final Project project, final String mode) {
        final List<Template> paths = new ArrayList<>();
        if (project != null) {
            for (final Template template : project.templates()) {
                if (Objects.equals(template.mode(), mode) && template.match() instanceof MatchExpression.Path) {
                    paths.add(template);
                }
            }
        }
        return paths;
    }

    // Whether a template matches bytes, or plain values, as the engine says a reader cannot hand it
    // records: neither a path, nor the document's, nor a named one, which has no match, reads
    // nothing and may share any mode
    private static boolean matchesBytes(final MatchExpression match) {
        return match != null
               && !(match instanceof MatchExpression.Path)
               && !(match instanceof MatchExpression.Source);
    }

    /// How a template is reached, as its strip says it: entered as the document, called by name,
    /// or dispatched from the sites [#reachedFrom] names.
    ///
    /// @param project The project.
    /// @param template The template.
    /// @return The note.
    public static String reachedNote(final Project project, final Template template) {
        if (template.match() instanceof MatchExpression.Source) {
            return "entered as the document";
        }
        if (template.named()) {
            return "called by name";
        }
        final List<String> sites = reachedFrom(project, template);
        return sites.isEmpty()
                ? "nothing applies into mode " + label(template.mode())
                : "dispatched from " + String.join(", ", sites);
    }

    /// The sites a template is dispatched from: those dispatching into its mode, and the document
    /// itself where the engine dispatches the input into the templates with no mode.
    ///
    /// The document's own template is entered, not dispatched: the engine sets it apart from every
    /// mode's templates, so its own dispatch into its mode is not a site of it. A template called
    /// by name is not dispatched either. The engine dispatches the input into the templates with no
    /// mode unless the document's template dispatches it elsewhere, by an `apply-templates` at its
    /// top level or inside its elements (`RootPlanner.applyDirective`); where it does so into no
    /// mode, that dispatch is already one of the sites.
    ///
    /// @param project The project.
    /// @param template The template.
    /// @return The sites, the document first where it is one; none where nothing dispatches it.
    public static List<String> reachedFrom(final Project project, final Template template) {
        if (template.match() instanceof MatchExpression.Source || template.named()) {
            return List.of();
        }
        final List<String> sites = new ArrayList<>(dispatchSites(project, template.mode()));
        if (template.mode() == null && documentDispatchesNowhere(project)) {
            sites.add(0, THE_DOCUMENT);
        }
        return sites;
    }

    // Whether the engine dispatches the input into the templates with no mode by itself: there
    // is no document template, or its body has no dispatch where the engine looks for the root's
    private static boolean documentDispatchesNowhere(final Project project) {
        final Template document = document(project);
        return document == null || rootDispatch(document.body()) == null;
    }

    // The document's dispatch as the engine finds it: the first apply-templates at the top of the
    // body, or inside its elements; one inside any other instruction is not the root's
    private static ApplyDirective rootDispatch(final List<OutputNode> body) {
        for (final OutputNode node : body) {
            if (node instanceof final ApplyTemplates apply) {
                return apply.directive();
            }
            if (node instanceof final Element element) {
                final ApplyDirective inside = rootDispatch(element.body());
                if (inside != null) {
                    return inside;
                }
            }
        }
        return null;
    }

    /// The sites that dispatch into a mode, as the strip names them, in the project's order: the
    /// template, and where one template dispatches into the mode from more than one of its
    /// top-level instructions, the position of each — `rec (body pos 1)`, `rec (body pos 3)`.
    ///
    /// The position was said of every site, and it is engine's words the author has to read past
    /// on every template; it is needed only to tell two sites in one body apart (design 48 C10).
    ///
    /// @param project The project.
    /// @param mode The mode, or null for the templates with no mode.
    /// @return The sites; none where nothing dispatches into the mode.
    public static List<String> dispatchSites(final Project project, final String mode) {
        final List<String> sites = new ArrayList<>();
        for (final Template template : project.templates()) {
            final List<Integer> at = new ArrayList<>();
            for (int i = 0; i < template.body().size(); i++) {
                if (appliesInto(template.body().get(i), mode)) {
                    at.add(i + 1);
                }
            }
            sites.addAll(siteNames(template, at));
        }
        return sites;
    }

    // A template's sites into a mode by name, at the positions given: the name alone for one,
    // and with each position where there are more, to tell them apart
    private static List<String> siteNames(final Template template, final List<Integer> positions) {
        if (positions.size() == 1) {
            return List.of(template.name());
        }
        final List<String> names = new ArrayList<>();
        for (final int position : positions) {
            names.add(template.name() + " (body pos " + position + ")");
        }
        return names;
    }

    // Whether an instruction is, or holds, an apply-templates into a mode
    private static boolean appliesInto(final OutputNode node, final String mode) {
        if (node instanceof final OutputNode.ApplyTemplates apply) {
            return Objects.equals(apply.directive().mode(), mode);
        }
        if (node instanceof final OutputNode.Holder holder) {
            for (final List<OutputNode> body : holder.bodies()) {
                for (final OutputNode inner : body) {
                    if (appliesInto(inner, mode)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /// Every mode something dispatches into, in one walk of the project.
    ///
    /// @param project The project.
    /// @return The modes named by an apply-templates anywhere in it; the root is null.
    public static Set<String> dispatchedModes(final Project project) {
        final Set<String> modes = new HashSet<>();
        for (final Template template : project.templates()) {
            mapApply(template.body(), directive -> {
                modes.add(directive.mode());
                return directive;
            });
        }
        return modes;
    }

    public static int applySiteCount(final Project project, final String mode) {
        final int[] count = {0};
        for (final Template template : project.templates()) {
            mapApply(template.body(), directive -> {
                if (Objects.equals(directive.mode(), mode)) {
                    count[0]++;
                }
                return directive;
            });
        }
        return count[0];
    }

    /// How the templates in a mode are chosen at the sites that dispatch into it, or null where
    /// that has no single answer (design 46 §10 W4).
    ///
    /// A mode's ordered list means three different things depending on the strategy at the site
    /// that dispatches into it — priority under `STRICT`, `LAX` and `ANY`, a tie-break under
    /// `LEXER`, and nothing at all under `CLASSIFY` — and the strategy is chosen on a card in
    /// another pane. The panel says which, and this is the fact it says it from.
    ///
    /// Resolved with [Dispatch#effective(Dispatch, Project)], the engine's own answer, because a
    /// site that names no strategy takes the project's and there should be one reading of that.
    ///
    /// Null has two causes and the caller can tell them apart with [#applySiteCount]: no site
    /// dispatches into the mode at all, or several do and they disagree. The corpus has no
    /// example of the second — of 80 modes with a site, six have more than one and none of those
    /// mixes strategies — but a sentence that is sometimes false is worse than none.
    ///
    /// @param project The project.
    /// @param mode The mode, or null for the root group.
    /// @return The one strategy its sites use, or null.
    public static Dispatch dispatchOf(final Project project, final String mode) {
        if (mode == null) {
            // The root level is not dispatched by a card: the run enters it, with the project's
            // own setting.
            return Dispatch.effective(null, project);
        }
        final Set<Dispatch> found = new HashSet<>();
        for (final Template template : project.templates()) {
            mapApply(template.body(), directive -> {
                if (Objects.equals(directive.mode(), mode)) {
                    found.add(Dispatch.effective(directive.dispatch(), project));
                }
                return directive;
            });
        }
        return found.size() == 1
                ? found.iterator().next()
                : null;
    }

    /// What a mode's own pane says about how the mode is dispatched, and what it offers to do
    /// about it (design 47 C, ruled 2026-11-18).
    ///
    /// **Finishing the two-part edit where it is noticed.** A mode with templates and nothing
    /// dispatching into it never runs, and in every rung walked the way out was the same: point
    /// the document's own `apply-templates` at it. That is offered, as one action, exactly when
    /// it is a completion and not a decision —
    ///
    /// - the document has one `apply-templates` that names no mode, so there is no question
    ///   which is meant; and
    /// - the root has no templates of its own, because a dispatch that names no mode is what
    ///   runs those, and pointing it elsewhere would stop them.
    ///
    /// Anywhere else a second dispatch is wanted, which is for the author to place, and the
    /// state says why nothing is offered rather than leaving them to wonder.
    ///
    /// **The strategy** is the one its sites share, as each site holds it — null for a site
    /// that takes the project's. Sites that differ have no one value, and the pane sets none.
    ///
    /// @param project The project.
    /// @param mode The mode.
    /// @return The state.
    public static DispatchState dispatchState(final Project project, final String mode) {
        final List<Dispatch> held = new ArrayList<>();
        final List<String> named = new ArrayList<>();
        for (final Template template : project.templates()) {
            final List<OutputNode> body = template.body();
            final List<Integer> at = new ArrayList<>();
            for (int i = 0; i < body.size(); i++) {
                // One walk names the sites as it counts them: the top-level instruction a site
                // is, or sits inside, named once however many it holds
                final int before = held.size();
                mapApply(List.of(body.get(i)), directive -> {
                    if (Objects.equals(directive.mode(), mode)) {
                        held.add(directive.dispatch());
                    }
                    return directive;
                });
                if (held.size() > before) {
                    at.add(i + 1);
                }
            }
            if (!at.isEmpty()) {
                named.addAll(siteNames(template, at));
            }
        }
        if (!held.isEmpty()) {
            final boolean agreed = new HashSet<>(held).size() == 1;
            return new DispatchState(held.size(), agreed, agreed
                    ? held.get(0)
                    : null, false, null, named);
        }
        final String whyNot = whyNotFromDocument(project);
        return new DispatchState(0, true, null, whyNot == null, whyNot, List.of());
    }

    /// The most sites the line beside a mode's dispatch names before it counts the rest.
    public static final int SITES_NAMED = 3;

    /// What is true of a mode's dispatch, said beside its picker: that nothing dispatches into
    /// it — the half of the two-part edit still to do (design 46 §5.4) — and, where the
    /// document cannot simply be pointed at it, why not; or where it is dispatched from, the
    /// first sites by name and the rest counted (design 47 §7.2, item 16); and that the
    /// dispatches differ, which is why the picker sets nothing.
    ///
    /// @param state The mode's dispatch.
    /// @param all Whether to name every site — for the line's tooltip — rather than the first.
    /// @return What is said.
    public static String dispatchNote(final DispatchState state, final boolean all) {
        if (state.sites() == 0) {
            return "nothing dispatches into this" + (state.reason() == null
                    ? ""
                    : " — " + state.reason());
        }
        final List<String> named = state.named();
        final String sites = all || named.size() <= SITES_NAMED
                ? String.join(", ", named)
                : String.join(", ", named.subList(0, SITES_NAMED)) + " and "
                  + (named.size() - SITES_NAMED) + " more";
        return "dispatched from " + sites + (state.agreed()
                ? ""
                : " — the dispatches differ: set it on each card");
    }

    // Why the document's own dispatch cannot simply be pointed at a mode, or null when it can.
    private static String whyNotFromDocument(final Project project) {
        final Template document = document(project);
        if (document == null) {
            return "there is no document template to dispatch from";
        }
        final List<String> into = new ArrayList<>();
        final int[] blank = {0};
        mapApply(document.body(), directive -> {
            if (directive.mode() == null) {
                blank[0]++;
            } else if (!into.contains(directive.mode())) {
                into.add(directive.mode());
            }
            return directive;
        });
        final String next = "add an apply-templates where this mode is to be dispatched from";
        if (blank[0] == 0) {
            return (into.isEmpty()
                    ? "the document has no apply-templates"
                    : "the document dispatches into " + String.join(", ", into)) + "; " + next;
        }
        if (blank[0] > 1) {
            return "the document has " + blank[0] + " dispatches that name no mode; " + next;
        }
        for (final Template template : project.templates()) {
            if (template.mode() == null && template != document) {
                return "the " + Template.DEFAULT_MODE + " mode has templates of its own, which the document's"
                       + " dispatch runs; " + next;
            }
        }
        return null;
    }

    private static Template document(final Project project) {
        for (final Template template : project.templates()) {
            if (template.match() instanceof MatchExpression.Source) {
                return template;
            }
        }
        return null;
    }

    /// The project with the document's own `apply-templates` pointed at a mode: the second
    /// half of the two-part edit, done from the mode (design 47 C).
    ///
    /// @param project The project.
    /// @param mode The mode.
    /// @return The project as it is then, or the project given when that is not on offer
    ///         ([#dispatchState]).
    public static Project dispatchFromDocument(final Project project, final String mode) {
        final Template document = document(project);
        if (document == null || !dispatchState(project, mode).offered()) {
            return project;
        }
        final List<OutputNode> body = mapApply(document.body(), directive -> directive.mode() == null
                ? new ApplyDirective(directive.select(), mode, directive.withParam(), directive.maxDepth(),
                directive.ignoreErrors(), directive.dispatch(), directive.onNoMatch())
                : directive);
        return Templates.replace(project, Templates.withBody(document, body));
    }

    /// The project with every site that dispatches into a mode given a strategy: what the
    /// mode's pane sets, where the sites agree.
    ///
    /// @param project The project.
    /// @param mode The mode.
    /// @param dispatch The strategy, or null for the project's.
    /// @return The project as it is then.
    public static Project withDispatch(final Project project, final String mode, final Dispatch dispatch) {
        final List<Template> templates = new ArrayList<>();
        for (final Template t : project.templates()) {
            final List<OutputNode> body = mapApply(t.body(), directive -> Objects.equals(directive.mode(), mode)
                                                                           && directive.dispatch() != dispatch
                    ? new ApplyDirective(directive.select(), directive.mode(), directive.withParam(),
                    directive.maxDepth(), directive.ignoreErrors(), dispatch, directive.onNoMatch())
                    : directive);
            templates.add(body == t.body()
                    ? t
                    : Templates.withBody(t, body));
        }
        return project.withTemplates(templates);
    }

    /// The project with a mode renamed: its templates move, and every site naming it follows.
    public static Project rename(final Project project, final String from, final String to) {
        final List<Template> templates = new ArrayList<>();
        for (final Template t : project.templates()) {
            final String mode = Objects.equals(t.mode(), from)
                    ? to
                    : t.mode();
            final List<OutputNode> body = mapApply(t.body(), directive -> Objects.equals(directive.mode(), from)
                    ? new ApplyDirective(directive.select(), to, directive.withParam(), directive.maxDepth(),
                    directive.ignoreErrors(), directive.dispatch(), directive.onNoMatch())
                    : directive);
            templates.add(new Template(t.id(), t.name(), mode, t.consume(), t.param(), t.declarations(),
                    t.match(), t.conditions(), t.matchLimits(), t.captures(), body, t.encoding(), t.ignoreErrors()));
        }
        return project.withTemplates(templates);
    }

    /// The project without the sites that dispatch into a mode: what removing an empty mode
    /// means, since a mode with no templates lives on only in the sites naming it. The sites
    /// themselves become dispatches with no mode - into mode default - which the messages will say.
    public static Project removeSites(final Project project, final String mode) {
        final List<Template> templates = new ArrayList<>();
        for (final Template t : project.templates()) {
            final List<OutputNode> body = mapApply(t.body(), directive -> Objects.equals(directive.mode(), mode)
                    ? new ApplyDirective(directive.select(), null, directive.withParam(), directive.maxDepth(),
                    directive.ignoreErrors(), directive.dispatch(), directive.onNoMatch())
                    : directive);
            templates.add(new Template(t.id(), t.name(), t.mode(), t.consume(), t.param(),
                    t.declarations(), t.match(), t.conditions(), t.matchLimits(), t.captures(), body, t.encoding(),
                    t.ignoreErrors()));
        }
        return project.withTemplates(templates);
    }

    /// A body with every apply-templates directive mapped, into every branch of every holder.
    /// The one walk over the body vocabulary the editor needs; a holder it does not know is
    /// left as it is, which a new holder kind would make a compile error here, not a silent skip.
    static List<OutputNode> mapApply(final List<OutputNode> body, final Function<ApplyDirective, ApplyDirective> f) {
        List<OutputNode> out = null;
        for (int i = 0; i < body.size(); i++) {
            final OutputNode node = body.get(i);
            final OutputNode mapped = mapApply(node, f);
            // Nothing is copied until something changes: a walk that only reads — counting the
            // sites of a mode, which the panel does on every refresh — then allocates nothing
            // and leaves the project's own nodes in place.
            if (mapped != node && out == null) {
                out = new ArrayList<>(body.subList(0, i));
            }
            if (out != null) {
                out.add(mapped);
            }
        }
        return out == null
                ? body
                : out;
    }

    private static OutputNode mapApply(final OutputNode node, final Function<ApplyDirective, ApplyDirective> f) {
        if (node instanceof ApplyTemplates apply) {
            final ApplyDirective mapped = f.apply(apply.directive());
            return mapped == apply.directive()
                    ? apply
                    : new ApplyTemplates(mapped);
        } else if (node instanceof If i) {
            final List<OutputNode> then = mapApply(i.then(), f);
            return then == i.then()
                    ? i
                    : new If(i.test(), then);
        } else if (node instanceof Choose choose) {
            final List<WhenBranch> when = new ArrayList<>();
            boolean changed = false;
            for (final WhenBranch branch : choose.when()) {
                final List<OutputNode> body = mapApply(branch.body(), f);
                changed |= body != branch.body();
                when.add(body == branch.body()
                        ? branch
                        : new WhenBranch(branch.test(), body));
            }
            final List<OutputNode> otherwise = mapApply(choose.otherwise(), f);
            return !changed && otherwise == choose.otherwise()
                    ? choose
                    : new Choose(when, otherwise);
        } else if (node instanceof Switch s) {
            final List<SwitchCase> cases = new ArrayList<>();
            boolean changed = false;
            for (final SwitchCase c : s.cases()) {
                final List<OutputNode> body = mapApply(c.body(), f);
                changed |= body != c.body();
                cases.add(body == c.body()
                        ? c
                        : new SwitchCase(c.value(), body));
            }
            final List<OutputNode> defaultBody = mapApply(s.defaultBody(), f);
            return !changed && defaultBody == s.defaultBody()
                    ? s
                    : new Switch(s.select(), cases, defaultBody);
        } else if (node instanceof Variable v) {
            final List<OutputNode> body = mapApply(v.body(), f);
            return body == v.body()
                    ? v
                    : new Variable(v.name(), body);
        } else if (node instanceof Element e) {
            final List<OutputNode> body = mapApply(e.body(), f);
            return body == e.body()
                    ? e
                    : new Element(e.name(), e.namespace(), e.omitIfEmpty(), body);
        } else if (node instanceof Attribute a) {
            final List<OutputNode> body = mapApply(a.body(), f);
            return body == a.body()
                    ? a
                    : new Attribute(a.name(), a.omitIfEmpty(), body);
        } else if (node instanceof ForEach fe) {
            final List<OutputNode> body = mapApply(fe.body(), f);
            return body == fe.body()
                    ? fe
                    : new ForEach(fe.select(), fe.as(), fe.asKey(), fe.sort(), body);
        } else if (node instanceof ForEachGroup fg) {
            final List<OutputNode> body = mapApply(fg.body(), f);
            return body == fg.body()
                    ? fg
                    : new ForEachGroup(fg.select(), fg.groupBy(), body);
        }
        return node;
    }

    /// How a mode is dispatched, as its own pane says it ([#dispatchState]).
    ///
    /// @param sites How many `apply-templates` dispatch into it.
    /// @param agreed Whether those sites hold one strategy between them; true when there are
    ///               none.
    /// @param dispatch The strategy they hold, where they agree: null for the project's.
    /// @param offered Whether pointing the document's own dispatch at the mode is on offer.
    /// @param reason Why it is not, where nothing dispatches into the mode and it is not.
    public record DispatchState(int sites, boolean agreed, Dispatch dispatch, boolean offered, String reason,
                                List<String> named) {

    }
}
