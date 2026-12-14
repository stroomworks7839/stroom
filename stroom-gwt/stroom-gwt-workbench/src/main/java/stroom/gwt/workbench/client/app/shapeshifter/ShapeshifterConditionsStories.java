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


package stroom.gwt.workbench.client.app.shapeshifter;

import stroom.gwt.workbench.client.app.rest.RestFixtures;
import stroom.gwt.workbench.client.app.rest.RestReply;
import stroom.gwt.workbench.client.app.screen.ScreenHarness;
import stroom.gwt.workbench.client.app.screen.StroomDom;
import stroom.gwt.workbench.framework.client.play.Play;
import stroom.gwt.workbench.framework.client.play.Query;
import stroom.gwt.workbench.framework.client.play.TextMatch;
import stroom.gwt.workbench.framework.client.story.StoryContext;
import stroom.gwt.workbench.framework.client.story.StoryLayout;
import stroom.gwt.workbench.framework.client.story.StoryRegistry;
import stroom.shapeshifter.shared.ShapeshifterDoc;

import com.google.gwt.user.client.ui.Widget;

/// A template's `conditions` and limits in the pattern workbench (design 51 §6.3, step 5b):
/// `ConditionsAndLimitsController`, the conditions' test as condition rows, its let as a card list of the
/// transforms that bind the names the test reads, offering no writing instruction and no impure
/// function, and the limits.
///
/// | Route | What it answers |
/// |---|---|
/// | `GET /shapeshifter/v1/ss-strict-kv` | the strict_kv document, its pair's match given conditions |
/// | `GET /shapeshifter/v1/functions` | one impure function and one pure |
/// | the editor's own | as `ShapeshifterEditorStories` answers them |
public final class ShapeshifterConditionsStories {

    private static final String DOC_ROUTE = "/shapeshifter/v1/ss-strict-kv";
    private static final String EXPANDED = "aria-expanded";

    // The pair's match taken only where the first two letters of its key are not zz, which the
    // conditions' let cuts out as prefix
    private static final String CONDITIONS = ShapeshifterEditorStories.PROJECT.replace(
            "\"match\": {\"regex\": {\"pattern\": \"([a-z]+)=([^\\\\n]*)\\\\n\"}},",
            "\"match\": {\"regex\": {\"pattern\": \"([a-z]+)=([^\\\\n]*)\\\\n\"},"
            + " \"conditions\": {\"let\": [{\"substring\": {\"select\": [{\"parts\": [{\"capture\": {\"group\": 1}}]}],"
            + " \"start\": 1, \"length\": 2, \"name\": \"prefix\"}}],"
            + " \"test\": {\"ne\": {\"left\": {\"ref\": {\"parts\": [{\"capture\": {\"var_id\": \"prefix\"}}]}},"
            + " \"right\": {\"value\": \"zz\"}}}}},");

    // ShapeshifterResource.functions(): one that writes beyond the run, and one that does not
    private static final String FUNCTIONS = """
            {"functions": [{"name": "add-meta", "impure": true}, {"name": "hash", "impure": false}]}""";

    // The conditions and limits' title bar, which says what they hold
    private static final String HOLDS = "prefix ne \"zz\" (let prefix) · no limits";

    private ShapeshifterConditionsStories() {
        // Static utility
    }

    /// Adds the stories to the registry.
    ///
    /// @param registry The registry to add to.
    public static void addTo(final StoryRegistry registry) {
        registry.component("App/Shapeshifter/ConditionsAndLimits", ShapeshifterConditionsStories.class)
                .layout(StoryLayout.FULLSCREEN)
                // The strip says the conditions on its line, and the workbench opens them, as
                // there are some: the test's row, and the let's card beneath it
                .story("Default", context -> render(context, false))
                .withPlay(play -> {
                    ShapeshifterEditorStories.selectTemplate(play, "pair");
                    play.waitFor(() -> play.expect(play.getByText(HOLDS)).toBeInTheDocument());
                    openWorkbench(play);
                    play.waitFor(() -> play.expect(conditionsAndLimits(play, HOLDS)).toHaveAttribute(EXPANDED, "true"));
                    final Play card = conditionsCard(play);
                    play.expect(card.getByText("substring", ShapeshifterEditorStories.CARD_KIND)).toBeVisible();
                    play.expect(card.getByTitle(ShapeshifterEditorStories.ADD_LINK)).toBeVisible();
                    play.expect(card.getByLabelText("Match at most")).toBeEnabled();
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // Read only: the conditions and their let are shown, and nothing in them can be changed
                .story("ReadOnly", context -> render(context, true))
                .withPlay(play -> {
                    ShapeshifterEditorStories.selectTemplate(play, "pair");
                    openWorkbench(play);
                    play.waitFor(() -> play.expect(conditionsAndLimits(play, HOLDS)).toHaveAttribute(EXPANDED, "true"));
                    final Play card = conditionsCard(play);
                    play.expect(card.getByText("substring", ShapeshifterEditorStories.CARD_KIND)).toBeVisible();
                    play.expect(card.queryByTitle(ShapeshifterEditorStories.ADD_LINK)).toBeNull();
                    play.expect(card.getByLabelText("Match at most")).toBeDisabled();
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A let's card offers the transforms alone: what binds a name and writes nothing.
                // A new one is a call, which it most often is
                .story("ALetOffersNoWritingInstruction", context -> render(context, false))
                .withPlay(play -> {
                    final Play screen = play.screen();
                    final Play letCard = newLetCard(play);
                    play.expect(letCard.getByLabelText("Instruction")).toHaveValue("call");
                    play.click(letCard.getByLabelText("Instruction"));
                    play.waitFor(() -> play.expect(screen.getByText("substring",
                            ShapeshifterEditorStories.SELECTION_ITEM)).toBeVisible());
                    for (final String writes : new String[]{"text", "value-of", "variable", "append",
                            "apply-templates", "emit-error"}) {
                        play.expect(screen.queryByText(writes, ShapeshifterEditorStories.SELECTION_ITEM)).toBeNull();
                    }
                    play.keyboard("{Escape}");
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A let's call offers the functions that are not impure, and refuses one that is,
                // saying why: the card stays open and nothing is changed
                .story("ALetOffersNoImpureFunction", context -> render(context, false))
                .withPlay(play -> {
                    final Play letCard = newLetCard(play);
                    // In the document rather than visible: Stroom keeps a field's help behind the
                    // form group's own help button
                    play.waitFor(() -> play.expect(letCard.getByText(
                            TextMatch.containing("a pure function to call: hash"))).toBeInTheDocument());
                    play.expect(letCard.queryByText(TextMatch.containing("add-meta"))).toBeNull();
                    letCard.type(letCard.getByLabelText("Function"), "add-meta");
                    letCard.type(letCard.getByLabelText("Name"), "m");
                    play.click(letCard.getByRole("button", StroomDom.button("OK")));
                    play.waitFor(() -> play.expect(play.spy(ScreenHarness.ALERT_SPY)).toHaveBeenCalled());
                    play.expect(play.getByLabelText("Instruction")).toBeInTheDocument();
                    play.expect(play.getByRole("button", "Save")).toHaveAttribute("aria-disabled", "true");
                })
                // OK takes the card into the let, whose name the title bar then says beside
                // prefix
                .story("ALetCardIsTakenWithOk", context -> render(context, false))
                .withPlay(play -> {
                    final Play letCard = newLetCard(play);
                    fillHash(letCard);
                    play.click(letCard.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    play.waitFor(() -> play.expect(conditionsAndLimits(play,
                            "prefix ne \"zz\" (let prefix, h) · no limits")).toBeVisible());
                    play.expect(play.getByRole("button", "Save")).not().toHaveAttribute("aria-disabled");
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // Cancel drops it: the let as it was, nothing to save
                .story("ALetCardIsDroppedWithCancel", context -> render(context, false))
                .withPlay(play -> {
                    final Play letCard = newLetCard(play);
                    fillHash(letCard);
                    play.click(letCard.getByRole("button", StroomDom.button("Cancel")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    play.expect(conditionsAndLimits(play, HOLDS)).toBeVisible();
                    play.expect(play.getByRole("button", "Save")).toHaveAttribute("aria-disabled", "true");
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A let's card open with something typed is what is open: a redo that would change
                // the template it is in says so, and the card stays as it is
                .story("ARedoSaysALetCardIsOpen", context -> render(context, false))
                .withPlay(play -> {
                    ShapeshifterEditorStories.selectTemplate(play, "pair");
                    openWorkbench(play);
                    final Play card = conditionsCard(play);
                    play.waitFor(() -> play.expect(card.getByLabelText("Match at most")).toBeVisible());
                    card.type(card.getByLabelText("Match at most"), "1");
                    play.keyboard("{Tab}");
                    play.waitFor(() -> play.expect(conditionsAndLimits(play,
                            "prefix ne \"zz\" (let prefix) · max 1")).toBeVisible());
                    play.click(play.getByRole("button", "Undo (Ctrl+Z)"));
                    play.waitFor(() -> play.expect(conditionsAndLimits(play, HOLDS)).toBeVisible());
                    play.click(card.getByTitle(ShapeshifterEditorStories.ADD_LINK));
                    final Play letCard = ShapeshifterEditorStories.cardEditor(play);
                    letCard.type(letCard.getByLabelText("Function"), "hash");
                    play.click(play.getByRole("button", "Redo (Ctrl+Shift+Z)"));
                    play.waitFor(() -> play.expect(play.spy(ScreenHarness.ALERT_SPY)).toHaveBeenCalled());
                    play.expect(letCard.getByLabelText("Function")).toHaveValue("hash");
                    play.expect(conditionsAndLimits(play, HOLDS)).toBeVisible();
                })
                // The test's last row is not taken away from a let, which would have nothing to
                // serve: the card says so, and the row stays as the template holds it
                .story("TheLastRowIsKeptForALet", context -> render(context, false))
                .withPlay(play -> {
                    ShapeshifterEditorStories.selectTemplate(play, "pair");
                    openWorkbench(play);
                    final Play card = conditionsCard(play);
                    play.waitFor(() -> play.expect(card.getByLabelText("Remove this clause")).toBeVisible());
                    play.click(card.getByLabelText("Remove this clause"));
                    play.waitFor(() -> play.expect(card.getByText(TextMatch.containing(
                            "remove the let's cards before the test's last row"))).toBeVisible());
                    play.expect(card.getByLabelText("Value")).toHaveValue("\"zz\"");
                    play.expect(conditionsAndLimits(play, HOLDS)).toBeVisible();
                    play.expect(play.getByRole("button", "Save")).toHaveAttribute("aria-disabled", "true");
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // Of the parent's matches ticked with no only matches is refused, not dropped: the
                // tick and the reason stay while something else is edited, until it is put right
                .story("ARefusedTickStays", context -> render(context, false))
                .withPlay(play -> {
                    ShapeshifterEditorStories.selectTemplate(play, "pair");
                    openWorkbench(play);
                    final Play card = conditionsCard(play);
                    final Query tick = card.getByLabelText("Only counts the parent's matches");
                    // The tick box's input is drawn by its own mark, so it is clicked by its label
                    play.waitFor(() -> play.expect(tick).toBeInTheDocument());
                    play.click(card.getByText("the parent's matches"));
                    play.waitFor(() -> play.expect(card.getByText(TextMatch.containing(
                            "need an only"))).toBeVisible());
                    play.expect(tick).toBeChecked();
                    play.clear(card.getByLabelText("Value"));
                    card.type(card.getByLabelText("Value"), "\"yy\"");
                    play.keyboard("{Tab}");
                    play.waitFor(() -> play.expect(conditionsAndLimits(play,
                            "prefix ne \"yy\" (let prefix) · no limits")).toBeVisible());
                    play.expect(tick).toBeChecked();
                    play.expect(card.getByText(TextMatch.containing("need an only"))).toBeVisible();
                    card.type(card.getByLabelText("Match only"), "1");
                    play.keyboard("{Tab}");
                    play.waitFor(() -> play.expect(conditionsAndLimits(play,
                            "prefix ne \"yy\" (let prefix) · only [1] of the parent's")).toBeVisible());
                    ShapeshifterEditorStories.expectNoProblems(play);
                });
    }

    private static Widget render(final StoryContext context, final boolean readOnly) {
        return ShapeshifterEditorStories.renderOverriding(context, readOnly, RestFixtures.builder()
                .get(DOC_ROUTE, RestReply.json(doc()))
                .get("/shapeshifter/v1/functions", RestReply.json(FUNCTIONS))
                .build());
    }

    private static String doc() {
        return "{\"type\": \"" + ShapeshifterDoc.TYPE + "\","
               + " \"uuid\": \"ss-strict-kv\", \"name\": \"Key Value Lines\","
               + " \"data\": " + ShapeshifterEditorStories.asJsonString(CONDITIONS) + "}";
    }

    // The pair in the workbench, its conditions and limits open as it holds conditions
    private static void openWorkbench(final Play play) {
        play.click(ShapeshifterEditorStories.workbenchButton(play));
        play.waitFor(() -> play.expect(play.getByRole("button",
                TextMatch.regex("close the workbench", "i"))).toBeInTheDocument());
    }

    // The conditions and limits, by their title bar, which says what they hold
    private static Query conditionsAndLimits(final Play play, final String holds) {
        return play.getByRole("button", TextMatch.regex("^Conditions and limits " + literal(holds) + "$"));
    }

    // Text as a pattern matching it alone: each character a pattern gives a meaning to, escaped
    private static String literal(final String text) {
        final StringBuilder pattern = new StringBuilder();
        for (final char c : text.toCharArray()) {
            if (".*+?^${}()|[]\\".indexOf(c) >= 0) {
                pattern.append('\\');
            }
            pattern.append(c);
        }
        return pattern.toString();
    }

    // The card itself, as a Play to scope queries to it: the body's list is beside it, and has
    // an add link of its own
    private static Play conditionsCard(final Play play) {
        return play.within(play.getByRole("region", "Conditions and limits"));
    }

    // The pair in the workbench, and a new card in its conditions' let, open
    private static Play newLetCard(final Play play) {
        ShapeshifterEditorStories.selectTemplate(play, "pair");
        openWorkbench(play);
        final Play card = conditionsCard(play);
        play.waitFor(() -> play.expect(card.getByTitle(ShapeshifterEditorStories.ADD_LINK)).toBeVisible());
        play.click(card.getByTitle(ShapeshifterEditorStories.ADD_LINK));
        return ShapeshifterEditorStories.cardEditor(play);
    }

    // A call of the pure function, on the key, bound as h
    private static void fillHash(final Play letCard) {
        letCard.type(letCard.getByLabelText("Function"), "hash");
        letCard.type(letCard.getByLabelText("Name"), "h");
        letCard.type(letCard.getByLabelText("Arguments, one per line"), "$1");
    }
}
