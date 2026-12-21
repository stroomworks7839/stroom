/*
 * Copyright 2016 Crown Copyright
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

import stroom.shapeshifter.client.component.Regex;
import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.Condition;
import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.Instruction;
import stroom.shapeshifter.config.Instruction.ApplyDirective;
import stroom.shapeshifter.config.Instruction.ApplyTemplates;
import stroom.shapeshifter.config.Instruction.Call;
import stroom.shapeshifter.config.Instruction.Choose;
import stroom.shapeshifter.config.Instruction.Element;
import stroom.shapeshifter.config.Instruction.If;
import stroom.shapeshifter.config.Instruction.Read;
import stroom.shapeshifter.config.Instruction.WhenBranch;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OnNoMatch;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.config.json.ProjectJson;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// Modes exist through templates and apply sites; the editor's rewrites reach both, at any depth.
class ModesTest {

    // The formats the server has, as far as a test needs: a call to json is a reader's

    private static ApplyTemplates apply(final String mode) {
        return new ApplyTemplates(new ApplyDirective(ProjectJson.readRefOrName("x"), mode, null,
                ApplyDirective.DEFAULT_MAX_DEPTH, false, null));
    }

    private static ApplyTemplates apply(final String mode, final Dispatch dispatch) {
        return new ApplyTemplates(new ApplyDirective(ProjectJson.readRefOrName("x"), mode, null,
                ApplyDirective.DEFAULT_MAX_DEPTH, false, dispatch));
    }

    private static Template documentTemplate(final List<Instruction> body) {
        return new Template(ProjectText.newId(), "document", null, false, null, null,
                new MatchExpression.Source(), null, null, null, body, null, false);
    }

    private static Template template(final String name, final String mode, final List<Instruction> body) {
        return new Template(ProjectText.newId(), name, mode, false, null, null,
                new MatchExpression.Regex("a", null, 0), null, null, null, body, null, false);
    }

    private static final Project PROJECT = new Project("p", 5, null, List.of(
            template("root", null, List.of(
                    apply("fields"),
                    new If(new Condition.IsFirst(), List.of(apply("route"))),
                    new Choose(List.of(new WhenBranch(new Condition.IsLast(), List.of(
                            new Element("e", null, false, List.of(apply("fields")))))), List.of()))),
            template("kv", "fields", List.of()),
            template("r", "route", List.of())), null);

    @Test
    void aModeWithTemplatesAndNoSiteIsTheHalfFinishedEdit() {
        // The panel says "nothing dispatches into this" on exactly this predicate (design 46
        // §5.4, ruled): a mode holding templates that nothing dispatches into never runs, and
        // the author is halfway through a two-part edit rather than mistaken.
        final Project halfway = new Project("p", 5, null, List.of(
                template("root", null, List.of()),
                template("pair", "kv", List.of())), null);
        assertThat(Modes.templateCount(halfway, "kv")).isEqualTo(1);
        assertThat(Modes.applySiteCount(halfway, "kv")).isZero();
        // And finishing the edit settles it
        final Project dispatched = new Project("p", 5, null, List.of(
                template("root", null, List.of(apply("kv"))),
                template("pair", "kv", List.of())), null);
        assertThat(Modes.applySiteCount(dispatched, "kv")).isEqualTo(1);
    }

    @Test
    void modesAreTheTemplatesAndTheSitesInFirstAppearanceOrder() {
        assertThat(Modes.of(PROJECT)).containsExactly("fields", "route");
        assertThat(Modes.templateCount(PROJECT, "fields")).isEqualTo(1);
        assertThat(Modes.applySiteCount(PROJECT, "fields")).isEqualTo(2);
        assertThat(Modes.applySiteCount(PROJECT, "route")).isEqualTo(1);
        final Project orphan = new Project("p", 5, null, List.of(template("root", null, List.of(apply("gone")))),
                null);
        assertThat(Modes.of(orphan)).containsExactly("gone");
        assertThat(Modes.templateCount(orphan, "gone")).isZero();
    }

    @Test
    void renameMovesTheTemplatesAndFollowsEverySiteIntoBranches() {
        final Project renamed = Modes.rename(PROJECT, "fields", "pairs");
        assertThat(Modes.of(renamed)).containsExactly("pairs", "route");
        assertThat(Modes.templateCount(renamed, "pairs")).isEqualTo(1);
        assertThat(Modes.applySiteCount(renamed, "pairs")).isEqualTo(2);
        assertThat(Modes.applySiteCount(renamed, "fields")).isZero();
        // Untouched sites and templates keep their identity, so the rewrite is minimal.
        assertThat(renamed.templates().get(2)).isEqualTo(PROJECT.templates().get(2));
        assertThat(renamed.templates().get(1).id()).isEqualTo(PROJECT.templates().get(1).id());
        // And the whole thing still prints and reads: the rewrite stays inside the vocabulary.
        assertThat(ProjectText.parse(ProjectText.print(renamed))).isEqualTo(renamed);
    }

    @Test
    void removingAnEmptyModeTurnsItsSitesIntoRootDispatches() {
        final Project orphan = new Project("p", 5, null, List.of(
                template("root", null, List.of(new If(new Condition.IsFirst(), List.of(apply("gone")))))), null);
        final Project removed = Modes.removeSites(orphan, "gone");
        assertThat(Modes.of(removed)).isEmpty();
        final If i = (If) removed.templates().get(0).body().get(0);
        assertThat(((ApplyTemplates) i.then().get(0)).directive().mode()).isNull();
    }

    @Test
    void aModesOrderMeansWhateverItsDispatchSiteSays() {
        // The one finding where a mistake is silent rather than laborious (design 46 §10 W4):
        // the same ordered list means priority, a tie-break, or nothing, and the strategy that
        // decides is a picker on a card in another pane. The panel says which, from this.
        assertThat(Modes.dispatchOf(dispatching(Dispatch.STRICT), "kv")).isEqualTo(Dispatch.STRICT);
        assertThat(Modes.dispatchOf(dispatching(Dispatch.LEXER), "kv")).isEqualTo(Dispatch.LEXER);
        assertThat(Modes.dispatchOf(dispatching(Dispatch.CLASSIFY), "kv"))
                .isEqualTo(Dispatch.CLASSIFY);
    }

    @Test
    void aSiteThatNamesNoStrategyTakesTheProjects() {
        // Blank means "the project's" (InstructionEdit's own help), so the panel must resolve it
        // the way the engine does rather than reading the card alone.
        final Project project = new Project("p", 5,
                new Project.SourceConfig(20_000, false, "utf-8", Dispatch.LEXER, false, 100_000),
                List.of(template("root", null, List.of(apply("kv", null))),
                        template("pair", "kv", List.of())), null);
        assertThat(Modes.dispatchOf(project, "kv")).isEqualTo(Dispatch.LEXER);
    }

    @Test
    void aModeWithNoSiteHasNoStrategyToReport() {
        final Project halfway = new Project("p", 5, null, List.of(
                template("root", null, List.of()),
                template("pair", "kv", List.of())), null);
        // Null, and applySiteCount is what tells the caller why: the panel has its own note for
        // this case and must not also claim the order means nothing.
        assertThat(Modes.dispatchOf(halfway, "kv")).isNull();
        assertThat(Modes.applySiteCount(halfway, "kv")).isZero();
    }

    @Test
    void sitesThatDisagreeHaveNoOneAnswer() {
        // No configuration in the corpus does this — of 80 modes with a site, six have more than
        // one and none of those mixes strategies — but a sentence that is sometimes false is
        // worse than none, so the panel is told there is no answer rather than given the first.
        final Project mixed = new Project("p", 5, null, List.of(
                template("root", null, List.of(apply("kv", Dispatch.STRICT))),
                template("other", null, List.of(apply("kv", Dispatch.LEXER))),
                template("pair", "kv", List.of())), null);
        assertThat(Modes.applySiteCount(mixed, "kv")).isEqualTo(2);
        assertThat(Modes.dispatchOf(mixed, "kv")).isNull();
    }

    @Test
    void theRootLevelIsEnteredByTheRunWithTheProjectsOwnStrategy() {
        // No card dispatches into the root group, so its strategy is the project's. It matters:
        // library_parts and progressive_len_records have no source template at all and their
        // root mode holds the templates the run enters directly (design 46 §6.3).
        final Project project = new Project("p", 5,
                new Project.SourceConfig(20_000, false, "utf-8", Dispatch.CLASSIFY, false, 100_000),
                List.of(template("a", null, List.of()), template("b", null, List.of())), null);
        assertThat(Modes.dispatchOf(project, null)).isEqualTo(Dispatch.CLASSIFY);
    }

    @Test
    void theDefaultGroupDispatchedByTheDocumentHasTheStrategyItsCardSays() {
        // Design 59 E3: the project's default is strict and the document's card says lexer, which
        // the run uses; the panel said strict, and so said nothing
        final Project project = new Project("p", 5,
                new Project.SourceConfig(20_000, false, "utf-8", Dispatch.STRICT, false, 100_000),
                List.of(document(List.of(new Element("records", null, false, List.of(apply(null, Dispatch.LEXER))))),
                        template("a", null, List.of())), null);
        assertThat(Modes.dispatchOf(project, null)).isEqualTo(Dispatch.LEXER);
        // Dispatching into a mode instead, the default group is entered by no one, and its own
        // sites say nothing; the mode's strategy is the card's
        final Project intoAMode = new Project("p", 5,
                new Project.SourceConfig(20_000, false, "utf-8", Dispatch.STRICT, false, 100_000),
                List.of(document(List.of(apply("kv", Dispatch.LEXER))), template("pair", "kv", List.of())), null);
        assertThat(Modes.dispatchOf(intoAMode, "kv")).isEqualTo(Dispatch.LEXER);
        assertThat(Modes.dispatchOf(intoAMode, null)).isNull();
    }

    @Test
    void theDefaultGroupEnteredByTheRunAndDispatchedByASiteThatDisagreesHasNoOneStrategy() {
        // Design 59 E3's review: the document's only dispatch is in an `if`, which the run does
        // not take as the root's, so the run enters the group strictly and the site dispatches
        // into it by lexer; the panel must not say strict alone
        final Project project = new Project("p", 5,
                new Project.SourceConfig(20_000, false, "utf-8", Dispatch.STRICT, false, 100_000),
                List.of(document(List.of(new If(new Condition.IsFirst(), List.of(apply(null, Dispatch.LEXER))))),
                        template("a", null, List.of())), null);
        assertThat(Modes.dispatchOf(project, null)).isNull();
    }

    private static Template document(final List<Instruction> body) {
        return new Template(ProjectText.newId(), "source", null, false, null, null,
                new MatchExpression.Source(), null, null, null, body, null, false);
    }

    @Test
    void aModeNothingDispatchesIntoIsDispatchedFromTheDocumentInOneStep() {
        // Design 47 C: every rung walked made a mode and then had to go to the document, open
        // its card and point it at the mode. The mode's pane offers that as one action, when
        // the document's own dispatch names no mode and nothing else needs it.
        final Project halfway = new Project("p", 5, null, List.of(
                document(List.of(apply(null))),
                template("pair", "kv", List.of())), null);
        final Modes.DispatchState before = Modes.dispatchState(halfway, "kv");
        assertThat(before.sites()).isZero();
        assertThat(before.offered()).isTrue();
        assertThat(before.reason()).isNull();
        final Project done = Modes.dispatchFromDocument(halfway, "kv");
        assertThat(Modes.applySiteCount(done, "kv")).isEqualTo(1);
        // The card is the card it was, pointed at the mode: what it selects is untouched
        final ApplyTemplates card = (ApplyTemplates) done.templates().get(0).body().get(0);
        assertThat(card.directive().select()).isEqualTo(apply(null).directive().select());
        assertThat(card.directive().dispatch()).isNull();
        final Modes.DispatchState after = Modes.dispatchState(done, "kv");
        assertThat(after.sites()).isEqualTo(1);
        assertThat(after.agreed()).isTrue();
        assertThat(after.offered()).isFalse();
    }

    @Test
    void theDocumentIsNotRepointedWhenThatWouldBeADecision() {
        // It already dispatches somewhere: a second mode wants a second dispatch, and where
        // that goes is the author's to say
        final Project elsewhere = new Project("p", 5, null, List.of(
                document(List.of(apply("kv"))),
                template("pair", "kv", List.of()),
                template("field", "fields", List.of())), null);
        final Modes.DispatchState second = Modes.dispatchState(elsewhere, "fields");
        assertThat(second.offered()).isFalse();
        assertThat(second.reason()).startsWith("the document dispatches into kv");
        assertThat(Modes.dispatchFromDocument(elsewhere, "fields")).isSameAs(elsewhere);

        // The root has templates of its own, which the mode-less dispatch is what runs
        final Project rooted = new Project("p", 5, null, List.of(
                document(List.of(apply(null))),
                template("line", null, List.of()),
                template("pair", "kv", List.of())), null);
        assertThat(Modes.dispatchState(rooted, "kv").offered()).isFalse();
        assertThat(Modes.dispatchState(rooted, "kv").reason()).startsWith("the default mode has templates of its own");
        assertThat(Modes.dispatchFromDocument(rooted, "kv")).isSameAs(rooted);

        // Nothing to point: no dispatch at all, or more than one that names no mode
        final Project none = new Project("p", 5, null, List.of(
                document(List.of()),
                template("pair", "kv", List.of())), null);
        assertThat(Modes.dispatchState(none, "kv").reason()).startsWith("the document has no apply-templates");
        final Project two = new Project("p", 5, null, List.of(
                document(List.of(apply(null), apply(null))),
                template("pair", "kv", List.of())), null);
        assertThat(Modes.dispatchState(two, "kv").reason()).startsWith("the document has 2 dispatches");

        // and no document to dispatch from
        final Project headless = new Project("p", 5, null, List.of(
                template("pair", "kv", List.of())), null);
        assertThat(Modes.dispatchState(headless, "kv").offered()).isFalse();
    }

    @Test
    void aModesStrategyIsSetOnEverySiteWhereTheSitesAgree() {
        final Project project = new Project("p", 5, null, List.of(
                document(List.of(apply("kv"), new If(new Condition.IsFirst(), List.of(apply("kv"))))),
                template("pair", "kv", List.of(apply("fields")))), null);
        final Modes.DispatchState state = Modes.dispatchState(project, "kv");
        assertThat(state.sites()).isEqualTo(2);
        assertThat(state.agreed()).isTrue();
        // Neither names one: they take the project's
        assertThat(state.dispatch()).isNull();
        final Project lexed = Modes.withDispatch(project, "kv", Dispatch.LEXER);
        assertThat(Modes.dispatchState(lexed, "kv").dispatch()).isEqualTo(Dispatch.LEXER);
        assertThat(Modes.dispatchOf(lexed, "kv")).isEqualTo(Dispatch.LEXER);
        // Another mode's site is left alone, and so is a template with no site of this mode
        assertThat(Modes.dispatchState(lexed, "fields").dispatch()).isNull();
        assertThat(lexed.templates().get(1)).isSameAs(project.templates().get(1));
        // Back to the project's
        assertThat(Modes.dispatchState(Modes.withDispatch(lexed, "kv", null), "kv").dispatch()).isNull();
    }

    @Test
    void copyingThroughIsKeptByEveryRewriteOfASite() {
        // on-no-match has no control yet (design 52 G1e), so no edit of a site may lose it
        final ApplyTemplates through = new ApplyTemplates(new ApplyDirective(ProjectJson.readRefOrName("x"), "kv",
                null, ApplyDirective.DEFAULT_MAX_DEPTH, false, null, OnNoMatch.COPY));
        final Project project = new Project("p", 5, null, List.of(
                document(List.of(through)),
                template("pair", "kv", List.of())), null);

        assertThat(onNoMatch(Modes.rename(project, "kv", "pairs"))).isEqualTo(OnNoMatch.COPY);
        assertThat(onNoMatch(Modes.withDispatch(project, "kv", Dispatch.LEXER))).isEqualTo(OnNoMatch.COPY);
        assertThat(onNoMatch(Modes.removeSites(project, "kv"))).isEqualTo(OnNoMatch.COPY);
        final Project unpointed = Modes.removeSites(new Project("p", 5, null, List.of(document(List.of(through)),
                template("pair", "other", List.of())), null), "kv");
        assertThat(onNoMatch(Modes.dispatchFromDocument(unpointed, "other"))).isEqualTo(OnNoMatch.COPY);
    }

    // What the document's first dispatch does with what no template takes
    private static OnNoMatch onNoMatch(final Project project) {
        return ((ApplyTemplates) project.templates().getFirst().body().getFirst()).directive().onNoMatch();
    }

    @Test
    void sitesThatDifferHaveNoStrategyForThePaneToSet() {
        final Project mixed = new Project("p", 5, null, List.of(
                document(List.of(apply("kv", Dispatch.STRICT))),
                template("other", "x", List.of(apply("kv", Dispatch.LEXER))),
                template("pair", "kv", List.of())), null);
        final Modes.DispatchState state = Modes.dispatchState(mixed, "kv");
        assertThat(state.sites()).isEqualTo(2);
        assertThat(state.agreed()).isFalse();
        assertThat(state.dispatch()).isNull();
        assertThat(state.offered()).isFalse();
    }

    private static Project dispatching(final Dispatch dispatch) {
        return new Project("p", 5, null, List.of(
                template("root", null, List.of(apply("kv", dispatch))),
                template("pair", "kv", List.of()),
                template("junk", "kv", List.of())), null);
    }

    @Test
    void theTemplatesWithNoModeAreCalledDefault() {
        // Design 47 §7.3, ruled 2026-11-19: never `root`, which is an ordinary name
        assertThat(Modes.label(null)).isEqualTo("default");
        assertThat(Modes.label("root")).isEqualTo("root");
        assertThat(Modes.label("kv")).isEqualTo("kv");
    }

    @Test
    void aModeCannotBeCalledDefaultOrNothing() {
        assertThat(Modes.whyNotName("default")).contains("templates with no mode");
        assertThat(Modes.whyNotName("")).isEqualTo("A mode needs a name");
        assertThat(Modes.whyNotName("root")).isNull();
        assertThat(Modes.whyNotName("Default")).isNull();
    }

    @Test
    void aModesSitesAreNamedByTemplateAndPlace() {
        // Design 47 §7.2, item 16: the mode pane names where it is dispatched from, at any
        // depth, by the top-level instruction the site is or sits inside
        final Project project = new Project("p", 5, null, List.of(
                template("doc", null, List.of(new Instruction.Text("x"), apply("kv"))),
                template("rec", "kv", List.of(new If(null, List.of(apply("cols"))))),
                template("col", "cols", List.of())), null);

        assertThat(Modes.dispatchSites(project, "kv")).containsExactly("doc");
        assertThat(Modes.dispatchSites(project, "cols")).containsExactly("rec");
        assertThat(Modes.dispatchSites(project, "nowhere")).isEmpty();
    }

    @Test
    void theDocumentsTemplateIsEnteredNotDispatched() {
        // A blank project's document dispatches into its own mode, the default; the engine never
        // dispatches into the document's template, so that is no site of it (design 48 §9)
        final Template document = documentTemplate(List.of(apply(null)));
        final Template pair = template("pair", null, List.of());
        final Project project = new Project("p", 5, null, List.of(document, pair), null);

        assertThat(Modes.reachedFrom(project, document)).isEmpty();
        assertThat(Modes.reachedNote(project, document)).isEqualTo("entered as the document");
        // A template it dispatches into is reached from it, by its name, and not from the document
        // a second time
        assertThat(Modes.reachedNote(project, pair)).isEqualTo("dispatched from document");
    }

    @Test
    void withoutADocumentTemplateTheTemplatesWithNoModeAreTheRoots() {
        final Template root = template("root", null, List.of(apply("kv")));
        final Template pair = template("pair", "kv", List.of(apply(null)));
        final Project project = new Project("p", 5, null, List.of(root, pair), null);

        assertThat(Modes.reachedFrom(project, root)).containsExactly("the document", "pair");
        assertThat(Modes.reachedFrom(project, pair)).containsExactly("root");
    }

    @Test
    void aDocumentThatDispatchesNowhereTheEngineLooksLeavesTheRootsToTheDocument() {
        // The engine takes the root's dispatch from the document's top level or its elements
        // alone (Instruction.rootDispatch); without one there, it dispatches the input into the
        // templates with no mode, whatever else the document's body holds
        final Template pair = template("pair", null, List.of());
        final Project empty = new Project("p", 5, null, List.of(
                documentTemplate(List.of(new Element("records", null, false, List.of()))), pair), null);
        final Project guarded = new Project("p", 5, null, List.of(
                documentTemplate(List.of(new If(null, List.of(apply("kv"))))), pair), null);

        assertThat(Modes.reachedNote(empty, pair)).isEqualTo("dispatched from the document");
        assertThat(Modes.reachedNote(guarded, pair)).isEqualTo("dispatched from the document");
    }

    @Test
    void aDispatchInsideTheDocumentsElementIsTheRootsOwn() {
        // `element records { apply-templates in kv }`: the input goes to kv, not the default mode
        final Template stray = template("stray", null, List.of());
        final Project project = new Project("p", 5, null, List.of(
                documentTemplate(List.of(new Element("records", null, false, List.of(apply("kv"))))), stray), null);

        assertThat(Modes.reachedNote(project, stray)).isEqualTo("nothing applies into mode default");
    }

    @Test
    void aTemplateCalledByNameIsNotDispatched() {
        // No match: it runs by call-template alone, though the root dispatches into its mode
        final Template helper = new Template(ProjectText.newId(), "helper", null, false, null, null,
                null, null, null, null, List.of(), null, false);
        final Project project = new Project("p", 5, null, List.of(
                template("root", null, List.of(apply(null))), helper), null);

        assertThat(Modes.reachedFrom(project, helper)).isEmpty();
        assertThat(Modes.reachedNote(project, helper)).isEqualTo("called by name");
    }

    @Test
    void aTemplateNothingDispatchesIntoIsReachedFromNothing() {
        final Project project = new Project("p", 5, null, List.of(
                documentTemplate(List.of(apply("kv"))), template("stray", "lost", List.of())), null);

        assertThat(Modes.reachedNote(project, project.templates().get(1))).isEqualTo("nothing applies into mode lost");
    }

    @Test
    void aPlaceIsNamedOnlyToTellTwoSitesInOneBodyApart() {
        // Design 48 C10: the position is the engine's words, and said only where it is needed
        final Project project = new Project("p", 5, null, List.of(
                template("doc", null, List.of(apply("kv"), new Instruction.Text("x"), apply("kv"))),
                template("rec", "kv", List.of(apply("kv")))), null);

        assertThat(Modes.dispatchSites(project, "kv")).containsExactly("doc (body pos 1)", "doc (body pos 3)", "rec");
    }

    @Test
    void aModesDispatchNamesItsFirstSitesAndCountsTheRest() {
        // Five templates each dispatching into kv: three named, two counted, every one in the
        // tooltip's
        final Project project = new Project("p", 5, null, List.of(
                template("a", null, List.of(apply("kv"))), template("b", null, List.of(apply("kv"))),
                template("c", null, List.of(apply("kv"))), template("d", null, List.of(apply("kv"))),
                template("e", null, List.of(new Instruction.Text("x"), apply("kv")))), null);
        final Modes.DispatchState state = Modes.dispatchState(project, "kv");

        assertThat(Modes.dispatchNote(state, false))
                .isEqualTo("dispatched from a, b, c and 2 more");
        assertThat(Modes.dispatchNote(state, true)).endsWith("e");
    }

    @Test
    void twoDispatchesInOneInstructionAreOneSiteAndCanStillDiffer() {
        // An if holding two dispatches into kv with different strategies: named once, and
        // the note says the dispatches differ without speaking of other sites
        final Project project = new Project("p", 5, null, List.of(
                template("rec", null, List.of(new If(null, List.of(apply("kv"), apply("kv", Dispatch.LEXER)))))),
                null);
        final Modes.DispatchState state = Modes.dispatchState(project, "kv");

        assertThat(state.sites()).isEqualTo(2);
        assertThat(state.named()).containsExactly("rec");
        assertThat(Modes.dispatchNote(state, false))
                .isEqualTo("dispatched from rec — the dispatches differ: set it on each card");
    }

    @Test
    void aNewDispatchGoesToTheOneModeNothingDispatchesInto() {
        // Design 47 I: rung 5 adds header_columns and goes straight to the card dispatching it
        final Project project = new Project("p", 5, null, List.of(
                template("pair", "kv", List.of()),
                template("doc", null, List.of(apply("kv")))), null);

        assertThat(Modes.onlyUndispatched(project, List.of("kv", "header_columns"), "kv"))
                .isEqualTo("header_columns");
        // Two waiting is no one answer, and none is none
        assertThat(Modes.onlyUndispatched(project, List.of("kv", "a", "b"), null)).isNull();
        assertThat(Modes.onlyUndispatched(project, List.of("kv"), null)).isNull();
        assertThat(Modes.onlyUndispatched(null, List.of("a"), null)).isNull();
    }

    @Test
    void aNewDispatchNeverGoesToItsOwnTemplatesMode() {
        // A template in data_columns, opened before anything dispatches into its mode: a card
        // there dispatching into data_columns would recurse until the engine stopped it
        final Project project = new Project("p", 5, null, List.of(
                template("data_column", "data_columns", List.of()),
                template("doc", null, List.of(apply("kv")))), null);

        assertThat(Modes.onlyUndispatched(project, List.of("kv", "data_columns"), "data_columns")).isNull();
        // Another template's card may start there
        assertThat(Modes.onlyUndispatched(project, List.of("kv", "data_columns"), "kv")).isEqualTo("data_columns");
    }

    @Test
    void aModeNamedDefaultIsNeverShownAsTheTemplatesWithNoMode() {
        // A project written elsewhere can hold one; the panel headed both `mode: default` and
        // merged them, and the pickers listed `default` twice
        assertThat(Modes.label("default")).isEqualTo("default (reserved)");
        assertThat(Modes.label("default")).isNotEqualTo(Modes.label(null));
        assertThat(Modes.label("Default")).isEqualTo("Default");
    }

    @Test
    void removingAModeSaysItsDispatchesGoToTheDefaultMode() {
        // `root` is an ordinary mode name now: the question must not say the dispatches go there
        assertThat(Modes.removeQuestion("kv", 1))
                .isEqualTo("Remove mode 'kv'? 1 apply-templates site still dispatches into it; those"
                           + " become dispatches into mode default, and the messages will say so.")
                .doesNotContain("root");
        assertThat(Modes.removeQuestion("kv", 2)).contains("2 apply-templates sites still dispatch into it");
    }

    // A read of the match with the format named, its events bound to `x`
    private static Read reader(final String format) {
        return new Read(format, List.of(ProjectJson.readRefOrName("$0")), "x");
    }

    // A call of the function named, of the match, its result bound to `x`
    private static Call called(final String function) {
        return new Call(function, List.of(ProjectJson.readRefOrName("$0")), "x");
    }

    // A JSON read of the match, its events bound to `events`
    private static Read events() {
        return new Read("json", List.of(ProjectJson.readRefOrName("$0")), "events");
    }

    // A dispatch of the events bound to `events` into the mode named
    private static ApplyTemplates reading(final String mode) {
        return new ApplyTemplates(new ApplyDirective(ProjectJson.readRefOrName("events"), mode, null,
                ApplyDirective.DEFAULT_MAX_DEPTH, false, null));
    }

    private static Template matching(final String name, final String mode, final MatchExpression match) {
        return Templates.withMatch(template(name, mode, List.of()), match);
    }

    private static final MatchExpression PATH = new MatchExpression.Path(Route.ROOT);

    @Test
    void aReadersEventsIntoAModeOfByteTemplatesIsSaidNamingTheTemplate() {
        final Project project = new Project("p", 5, null, List.of(
                matching("rec", "rows", PATH),
                template("line", "rows", List.of())), null);
        assertThat(Modes.readNote(project, "rows", true))
                .isEqualTo("Template 'line' in mode 'rows' matches bytes, and a reader's events hand the mode"
                           + " records, which only path templates match.");
    }

    @Test
    void aReadersEventsIntoAModeOfValueTemplatesIsSaidNamingTheTemplate() {
        final Project project = new Project("p", 5, null, List.of(
                matching("rec", "rows", PATH),
                matching("number", "rows", new MatchExpression.Value(Cast.INTEGER))), null);
        assertThat(Modes.readNote(project, "rows", true))
                .isEqualTo("Template 'number' in mode 'rows' matches plain values, and a reader's events hand the"
                           + " mode records, which only path templates match.");
    }

    @Test
    void noReadersEventsIntoAModeOfPathTemplatesIsSaid() {
        final Project project = new Project("p", 5, null, List.of(matching("rec", "rows", PATH)), null);
        assertThat(Modes.readNote(project, "rows", false))
                .isEqualTo("Mode 'rows' holds path template 'rec': unless it is a reader's events, what is"
                           + " selected is handed to it as a value, so it should be a list or a map.");
    }

    @Test
    void theDispatchOfANameIsTheFirstThatSelectsItAtAnyDepth() {
        // Design 51 step 3e: a reader's trial lists the fields of the mode its events go into
        final ApplyTemplates rows = reading("rows");
        final Template template = template("root", null, List.of(
                events(),
                apply("lines"),
                new If(new Condition.IsFirst(), List.of(rows, reading("later")))));

        assertThat(Modes.dispatchOfName(template, "events")).isSameAs(rows.directive());
        assertThat(Modes.dispatchOfName(template, "other")).isNull();
        assertThat(Modes.dispatchOfName(template, null)).isNull();
        assertThat(Modes.dispatchOfName(null, "events")).isNull();
    }

    @Test
    void aReadersEventsAndTheirModeThatAgreeSayNothing() {
        final Project project = new Project("p", 5, null, List.of(
                matching("rec", "rows", PATH),
                template("line", "lines", List.of())), null);
        assertThat(Modes.readNote(project, "rows", true)).isNull();
        assertThat(Modes.readNote(project, "lines", false)).isNull();
    }

    @Test
    void aModeWithNoTemplatesOrOnlyOnesThatReadNothingSaysNothing() {
        // The document's and named templates read nothing, and may share any mode, as the
        // engine says; a mode with nothing in it yet is still being written
        final Project project = new Project("p", 5, null, List.of(
                matching("document", null, new MatchExpression.Source()),
                matching("helper", "parts", null)), null);
        for (final boolean reads : List.of(true, false)) {
            assertThat(Modes.readNote(project, null, reads)).isNull();
            assertThat(Modes.readNote(project, "parts", reads)).isNull();
            assertThat(Modes.readNote(project, "empty", reads)).isNull();
        }
        assertThat(Modes.readNote(null, "rows", true)).isNull();
    }

    @Test
    void theDefaultModeIsSaidByItsName() {
        final Project project = new Project("p", 5, null, List.of(template("line", null, List.of())), null);
        assertThat(Modes.readNote(project, null, true)).startsWith("Template 'line' in mode 'default' matches bytes");
    }

    @Test
    void aModeAReadersEventsReachAtAnyDepthIsOne() {
        final Project project = new Project("p", 5, null, List.of(
                template("root", null, List.of(
                        apply("lines"),
                        new If(new Condition.IsFirst(), List.of(events(), reading("rows")))))), null);
        assertThat(Modes.readInto(project, "rows")).isTrue();
        assertThat(Modes.readInto(project, "lines")).isFalse();
        assertThat(Modes.readInto(project, null)).isFalse();
        assertThat(Modes.readInto(null, "rows")).isFalse();
    }

    @Test
    void aModeOfRecordsIsOneAReadersEventsReachOrThatHoldsARecord() {
        // The compile counts a mode of records by its record templates, which a list or a map
        // selected is handed; and a reader's events make one before it has a template
        final Project project = new Project("p", 5, null, List.of(
                template("root", null, List.of(events(), reading("rows"), apply("items"), apply("lines"))),
                matching("item", "items", PATH),
                template("line", "lines", List.of())), null);
        assertThat(Modes.ofRecords(project, "rows")).isTrue();
        assertThat(Modes.ofRecords(project, "items")).isTrue();
        assertThat(Modes.ofRecords(project, "lines")).isFalse();
        assertThat(Modes.ofRecords(project, null)).isFalse();
        assertThat(Modes.ofRecords(null, "rows")).isFalse();
    }

    @Test
    void aModeAReadersEventsReachIsOneOfRecords() {
        // A read binds `x`, which the dispatch selects (design 51 M16)
        final Project project = new Project("p", 5, null, List.of(
                template("root", null, List.of(reader("json"), apply("rows"))),
                template("other", null, List.of(apply("lines")))), null);

        assertThat(Modes.readInto(project, "rows")).isTrue();
        assertThat(Modes.ofRecords(project, "rows")).isTrue();
        // Another template's `x` is its own, and nothing reads it
        assertThat(Modes.readInto(project, "lines")).isFalse();
    }

    @Test
    void aFunctionsResultDispatchedIsNoReadersEvents() {
        final Project project = new Project("p", 5, null, List.of(
                template("root", null, List.of(called("upper"), apply("rows")))), null);

        assertThat(Modes.readInto(project, "rows")).isFalse();
    }

    @Test
    void aDispatchSelectsAReadersEventsByTheirNameAlone() {
        final Template template = template("root", null,
                List.of(new Element("e", null, false, List.of(reader("json")))));

        assertThat(Modes.readsEvents(template, ProjectJson.readRefOrName("x"))).isTrue();
        assertThat(Modes.readsEvents(template, ProjectJson.readRefOrName("y"))).isFalse();
        assertThat(Modes.readsEvents(template, ProjectJson.readRefOrName("$1"))).isFalse();
        assertThat(Modes.readsEvents(template, null)).isFalse();
        assertThat(Modes.readsEvents(null, ProjectJson.readRefOrName("x"))).isFalse();
    }

    @Test
    void aModesPathTemplatesAreItsOwnInOrder() {
        final Project project = new Project("p", 5, null, List.of(
                matching("person", "people", new MatchExpression.Path(Route.parse("people[*]"))),
                template("line", "people", List.of()),
                matching("staff", "people", PATH),
                matching("item", "items", PATH)), null);
        assertThat(Modes.pathTemplates(project, "people")).extracting(Template::name)
                .containsExactly("person", "staff");
        assertThat(Modes.pathTemplates(project, "lines")).isEmpty();
        assertThat(Modes.pathTemplates(null, "people")).isEmpty();
    }
}
