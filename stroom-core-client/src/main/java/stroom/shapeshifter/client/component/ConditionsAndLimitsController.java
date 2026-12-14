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

package stroom.shapeshifter.client.component;

import stroom.shapeshifter.client.model.GuardClause;
import stroom.shapeshifter.client.model.ProjectHost;
import stroom.shapeshifter.client.model.Templates;
import stroom.shapeshifter.config.Condition;
import stroom.shapeshifter.config.Conditions;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.EngineVars;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.config.Template.MatchLimits;
import stroom.shapeshifter.config.Template.ParamDecl;
import stroom.shapeshifter.config.json.JsonText;
import stroom.shapeshifter.config.json.ProjectJson;
import stroom.widget.component.client.Contexts;
import stroom.widget.component.client.Controller;

import com.google.inject.Inject;
import com.google.web.bindery.event.shared.EventBus;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/// A template's `conditions` and limits (design 51 §6.3, §6.5, step 5b): mechanism-independent, decided
/// whatever the match kind, so they belong to the workbench, not to any kind of match. The conditions'
/// test is condition rows, as the body's `if` has them (variable · operator · value), joined by
/// *all* or *any*, the names in scope offered; a test the rows cannot express is edited as its
/// wire form. Its let is a card list of the transforms that bind the names the test reads, shown
/// once there is a test. Limits are three fields with their semantics stated inline, and whether
/// the only matches count the parent's. Everything commits as a field is left.
public class ConditionsAndLimitsController extends Controller {

    // From Contexts.READ_ONLY: true until the document says otherwise, so a
    // controller with no owner fails closed rather than editable.
    private boolean readOnly = true;

    private final ConditionsAndLimits view;
    private final BodyController let;

    private ProjectHost host;
    private String templateId;
    // The limits the fields were last filled from: while the model's are these, what the author
    // has typed or ticked there is kept, a refusal and its reason with it, until they put it right
    private MatchLimits shownLimits;
    // Why the test was last refused, and why the limits were: the card says one line, the test's
    // first, and each stays until what it is about is put right
    private String testError;
    private String limitsError;
    private Runnable onChange = () -> {
    };

    @Inject
    public ConditionsAndLimitsController(final EventBus eventBus,
                                         final ConditionsAndLimits view,
                                         final BodyController let) {
        super(eventBus);
        this.view = view;
        this.let = own(let);
        initWidget(view);
        let.setLet(true);
        view.setLet(let);
        watch(Contexts.READ_ONLY, readOnly -> {
            this.readOnly = readOnly;
            applyReadOnly();
        });
        view.setOnClauseChange(this::onClauseChange);
        view.setOnClauseRemove(this::onClauseRemove);
        view.setOnClauseAdd(this::onClauseAdd);
        view.setOnConditionsJson(this::onConditionsJson);
        // Changing all/any rewrites the test exactly as editing a row does
        view.setOnJoin(join -> commitClauses(view.getClauses()));
        view.setOnLimitsChange(this::onLimitsChange);
    }

    /// @param host The project the template is in.
    public void setHost(final ProjectHost host) {
        this.host = host;
        let.setHost(host);
    }

    /// @param onChange Told when the template's conditions or limits have been changed here.
    public void setOnChange(final Runnable onChange) {
        this.onChange = onChange;
    }

    /// Shows a template's conditions and limits.
    ///
    /// @param id The template's id.
    public void setTemplate(final String id) {
        final boolean sameTemplate = id.equals(templateId);
        this.templateId = id;
        final Template template = host.template(id);
        if (template == null) {
            return;
        }
        applyReadOnly();
        view.setNames(namesInScope(template));
        final Conditions conditions = template.conditions();
        final Condition test = conditions == null
                ? null
                : conditions.test();
        final GuardClause.Rows read = GuardClause.read(test);
        final List<GuardClause> clauses = read == null
                ? null
                : read.rows();
        if (clauses != null) {
            // The rows are rebuilt only when the model disagrees with them: a commit of the
            // rows' own state - the blur before a click on ✕, say - must not replace the widgets
            // under the pointer, and a row added and not yet filled is not in the model to
            // rebuild from.
            // The join only matters where there is more than one row to join: a test that has
            // just been cut back to a single clause reads as ALL whatever the picker held, and
            // rebuilding on that would take the row out from under the pointer — which is what
            // the note above forbids.
            if (!sameTemplate || view.isWireForm() || !clauses.equals(filled(view.getClauses()))
                || (clauses.size() > 1 && read.join() != view.getJoin())) {
                view.setClauses(clauses, read.join());
            }
        } else {
            view.setConditionsJson(JsonText.printPretty(ProjectJson.writeCondition(test)));
        }
        // A let serves a test: with none, there is nothing for it to bind names for
        view.setLetShown(conditions != null);
        let.setTemplate(id);
        final MatchLimits limits = template.matchLimits();
        if (!sameTemplate) {
            testError = null;
        }
        if (!sameTemplate || !limits.equals(shownLimits)) {
            limitsError = null;
            shownLimits = limits;
            view.setLimits(limits.minMatch() == 0
                    ? ""
                    : String.valueOf(limits.minMatch()), limits.maxMatch() == MatchLimits.UNLIMITED
                    ? ""
                    : String.valueOf(limits.maxMatch()), only(limits), limits.ofParent());
        }
        showErrors();
    }

    /// The template is about to give way to another, or to go off screen: the let's open card is
    /// taken if it can be, as the body's is ([BodyController#leave()]).
    public void leave() {
        let.leave();
    }

    /// Whether the let has a card open that is not yet in the project.
    ///
    /// @return Whether the let has a card open with something in it that is not in the project.
    public boolean isTyped() {
        return let.isTyped();
    }

    /// What a clause's variable can name: the template's declarations and params, the names its
    /// conditions' let binds, and the functions.
    private static List<String> namesInScope(final Template template) {
        final Set<String> names = new LinkedHashSet<>();
        for (final Declaration declaration : template.declarations()) {
            names.add(declaration.name());
        }
        for (final ParamDecl param : template.param()) {
            names.add(param.name());
        }
        if (template.conditions() != null) {
            for (final OutputNode node : template.conditions().let()) {
                if (node instanceof final OutputNode.Binding binding && binding.name() != null) {
                    names.add(binding.name());
                }
            }
        }
        for (final EngineVars function : EngineVars.values()) {
            names.add(function.spelling());
        }
        return new ArrayList<>(names);
    }

    private static String only(final MatchLimits limits) {
        if (limits.onlyMatch() == null || limits.onlyMatch().isEmpty()) {
            return "";
        }
        final List<Integer> sorted = new ArrayList<>(limits.onlyMatch());
        sorted.sort(null);
        final StringBuilder sb = new StringBuilder();
        for (final Integer index : sorted) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(index);
        }
        return sb.toString();
    }

    /// A row of the test changed.
    ///
    /// @param index  The row.
    /// @param clause What it says now.
    public void onClauseChange(final int index, final GuardClause clause) {
        final List<GuardClause> clauses = view.getClauses();
        if (index < 0 || index >= clauses.size()) {
            return;
        }
        clauses.set(index, clause);
        commitClauses(clauses);
    }

    /// A row of the test removed.
    ///
    /// @param index The row.
    public void onClauseRemove(final int index) {
        final List<GuardClause> clauses = view.getClauses();
        if (index < 0 || index >= clauses.size()) {
            return;
        }
        clauses.remove(index);
        // The row goes whether or not the test changes: a row never filled was never in it. A
        // removal refused puts the rows back as the model has them
        view.setClauses(clauses, view.getJoin());
        if (!commitClauses(clauses)) {
            final Template template = host.template(templateId);
            final GuardClause.Rows read = template == null || template.conditions() == null
                    ? null
                    : GuardClause.read(template.conditions().test());
            if (read != null) {
                view.setClauses(read.rows(), read.join());
            }
        }
    }

    /// A row asked for.
    public void onClauseAdd() {
        final List<GuardClause> clauses = view.getClauses();
        clauses.add(new GuardClause("", GuardClause.Op.EQ, "", null));
        // An empty clause is not yet a condition: show the row, commit when it is filled in.
        view.setClauses(clauses, view.getJoin());
    }

    private static List<GuardClause> filled(final List<GuardClause> clauses) {
        final List<GuardClause> filled = new ArrayList<>();
        for (final GuardClause clause : clauses) {
            if (!clause.isBlank()) {
                filled.add(clause);
            }
        }
        return filled;
    }

    // Whether the rows are what the model holds now: false where they were refused, which has
    // been said
    private boolean commitClauses(final List<GuardClause> clauses) {
        if (host.template(templateId) == null || readOnly) {
            return true;
        }
        // A row just added and not yet touched is not a clause: it is skipped, not refused, and
        // an unchanged test is not written back.
        final Condition test;
        try {
            test = GuardClause.write(filled(clauses), view.getJoin());
        } catch (final ConfigException e) {
            showTestError(e.getMessage());
            return false;
        }
        return commitTest(test);
    }

    /// The test's wire form edited.
    ///
    /// @param json What it says now: blank for no test.
    public void onConditionsJson(final String json) {
        if (host.template(templateId) == null || readOnly) {
            return;
        }
        final Condition test;
        try {
            test = json.trim().isEmpty()
                    ? null
                    : ProjectJson.readCondition(JsonText.parse(json));
        } catch (final ConfigException e) {
            showTestError(e.getMessage());
            return;
        }
        commitTest(test);
    }

    // The conditions with a new test, its let kept: no test is no conditions, which a let left behind would
    // have nothing to serve, so a test is not taken away from a let, nor from a let's card open.
    // False where it was refused, which has been said
    private boolean commitTest(final Condition test) {
        final Template template = host.template(templateId);
        final Conditions was = template.conditions();
        final List<OutputNode> lets = was == null
                ? List.of()
                : was.let();
        if (test == null && (!lets.isEmpty() || let.isTyped())) {
            showTestError("The conditions' let binds names for their test: remove the let's cards before the"
                          + " test's last row");
            return false;
        }
        showTestError(null);
        final Conditions conditions = test == null
                ? null
                : new Conditions(lets, test);
        if (!Objects.equals(conditions, was)) {
            host.replace(host.withTemplate(Templates.withConditions(template, conditions)));
            onChange.run();
        }
        return true;
    }

    /// A limit changed.
    ///
    /// @param min      The fewest, as typed.
    /// @param max      The most, as typed.
    /// @param only     The only matches, as typed.
    /// @param ofParent Whether the only matches count the parent's.
    public void onLimitsChange(final String min, final String max, final String only, final boolean ofParent) {
        final Template template = host.template(templateId);
        if (template == null || readOnly) {
            return;
        }
        final MatchLimits limits;
        try {
            final Set<Integer> onlySet = new LinkedHashSet<>();
            for (final String part : only.split(",")) {
                if (!part.trim().isEmpty()) {
                    onlySet.add(Integer.parseInt(part.trim()));
                }
            }
            // The parent's count is said of the only matches: ticked with none, it is refused, not
            // dropped, and the tick stays for the author to give them or untick it
            limits = new MatchLimits(min.trim().isEmpty()
                    ? 0
                    : Integer.parseInt(min.trim()), max.trim().isEmpty()
                    ? MatchLimits.UNLIMITED
                    : Integer.parseInt(max.trim()), onlySet.isEmpty()
                    ? null
                    : onlySet, ofParent);
        } catch (final NumberFormatException e) {
            showLimitsError("Limits are whole numbers: min, max, and the only indexes separated by commas");
            return;
        } catch (final ConfigException e) {
            showLimitsError(e.getMessage());
            return;
        }
        showLimitsError(null);
        if (limits.equals(template.matchLimits())) {
            return;
        }
        host.replace(host.withTemplate(Templates.withLimits(template, limits)));
        onChange.run();
    }

    private void showTestError(final String error) {
        testError = error;
        showErrors();
    }

    private void showLimitsError(final String error) {
        limitsError = error;
        showErrors();
    }

    private void showErrors() {
        view.setError(testError != null
                ? testError
                : limitsError);
    }

    // One place that says what read-only means here, called when the context changes and
    // when the pane is filled, so a lock change alone reaches the view.
    private void applyReadOnly() {
        view.setReadOnly(readOnly);
    }
}
