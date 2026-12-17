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
import stroom.gwt.workbench.client.app.screen.StroomDom;
import stroom.gwt.workbench.framework.client.play.Play;
import stroom.gwt.workbench.framework.client.play.Query;
import stroom.gwt.workbench.framework.client.play.TextMatch;
import stroom.gwt.workbench.framework.client.story.StoryContext;
import stroom.gwt.workbench.framework.client.story.StoryLayout;
import stroom.gwt.workbench.framework.client.story.StoryRegistry;
import stroom.shapeshifter.shared.ShapeshifterDoc;

import com.google.gwt.user.client.ui.Widget;

/// A record copied as it stood, and what no template takes copied through, in the editor (design 52
/// G1e): the `copy` card's one field is the label it copies, blank for the record, and the
/// `apply-templates` card ticks whether its dispatch copies through what no template takes.
///
/// | Route | What it answers |
/// |---|---|
/// | `GET /shapeshifter/v1/ss-strict-kv` | XML dispatched into `decorate`, copying through; copies by label and whole |
/// | the editor's own | as `ShapeshifterEditorStories` answers them |
public final class ShapeshifterCopyStories {

    private static final String TITLE = "App/Shapeshifter/ShapeshifterCopy";
    private static final String SUMMARY = ".body-card__literal";
    private static final String LABEL = "Label";
    private static final String THROUGH = "Copy through what no template takes";

    // XML's events dispatched into `decorate`, copying through: the record template wraps a copy of
    // each record's `id` attribute, and the head template copies its record whole
    private static final String PROJECT = """
            {"name": "copies", "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [
                {"call": {"function": "xml", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]}, "mode": "decorate",
                  "on_no_match": "copy"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "decorate",
               "match": {"path": "record[*]"},
               "body": [{"element": {"name": "kept", "omit-if-empty": false, "body": [
                 {"copy": {"select": {"parts": [{"capture": {"label": "@id"}}]}}}]}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "head", "mode": "decorate",
               "match": {"path": "head"},
               "body": [{"copy": {"select": {"parts": [{"capture": {"group": 0}}]}}}]}]}""";

    private ShapeshifterCopyStories() {
        // Static utility
    }

    /// Adds the stories to the registry.
    ///
    /// @param registry The registry to add to.
    public static void addTo(final StoryRegistry registry) {
        registry.component(TITLE, ShapeshifterCopyStories.class)
                .layout(StoryLayout.FULLSCREEN)
                // A copy by label: the card says what it copies, and its form holds the label and
                // says what a copy writes. Opening it is not an edit
                .story("ACopyShowsItsLabel", context -> render(context, false))
                .withPlay(play -> {
                    ShapeshifterEditorStories.selectTemplate(play, "record");
                    expectSummary(play, "@id, as it stood");
                    final Play card = openCopy(play);
                    play.expect(card.getByLabelText(LABEL)).toHaveValue("@id");
                    play.expect(card.getByText(TextMatch.containing("as it was read"))).toBeVisible();
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    play.expect(play.getByRole("button", "Save")).toHaveAttribute("aria-disabled", "true");
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A copy of the record is the field left blank, which says so
                .story("ACopyOfTheRecordIsBlank", context -> render(context, false))
                .withPlay(play -> {
                    ShapeshifterEditorStories.selectTemplate(play, "head");
                    expectSummary(play, "the record, as it stood");
                    final Play card = openCopy(play);
                    play.expect(card.getByLabelText(LABEL)).toHaveValue("");
                    play.expect(card.getByLabelText(LABEL)).toHaveAttribute("placeholder", "the record");
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // Another label taken with OK, then none: each is what the card then copies
                .story("ALabelTakenWithOk", context -> render(context, false))
                .withPlay(play -> {
                    ShapeshifterEditorStories.selectTemplate(play, "record");
                    Play card = openCopy(play);
                    play.clear(card.getByLabelText(LABEL));
                    card.type(card.getByLabelText(LABEL), "ip");
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, "ip, as it stood");
                    play.expect(play.getByRole("button", "Save")).not().toHaveAttribute("aria-disabled");
                    card = openCopy(play);
                    play.expect(card.getByLabelText(LABEL)).toHaveValue("ip");
                    play.clear(card.getByLabelText(LABEL));
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, "the record, as it stood");
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A copy added as a new card, which copies the record until a label is given
                .story("ANewCopyIsOfTheRecord", context -> render(context, false))
                .withPlay(play -> {
                    ShapeshifterEditorStories.selectTemplate(play, "head");
                    ShapeshifterEditorStories.newCard(play, play.screen(), "copy");
                    final Play card = ShapeshifterEditorStories.cardEditor(play);
                    play.waitFor(() -> play.expect(card.getByLabelText(LABEL)).toBeVisible());
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    play.waitFor(() -> play.expect(play.getAllByText("the record, as it stood", SUMMARY).count())
                            .toEqual(2));
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // The dispatch says it copies through, on its card and ticked in its form
                .story("TheDispatchSaysItCopiesThrough", context -> render(context, false))
                .withPlay(play -> {
                    ShapeshifterEditorStories.selectTemplate(play, "document");
                    expectSummary(play, "copying through");
                    final Play card = openDispatch(play);
                    play.expect(card.getByLabelText(THROUGH)).toBeChecked();
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    play.expect(play.getByRole("button", "Save")).toHaveAttribute("aria-disabled", "true");
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // Untick it and the dispatch skips what no template takes; tick it and it copies it
                // through again, each taken with OK
                .story("CopyingThroughIsTickedOffAndOn", context -> render(context, false))
                .withPlay(play -> {
                    ShapeshifterEditorStories.selectTemplate(play, "document");
                    Play card = openDispatch(play);
                    // The tick box's input is drawn by its own mark, so it is clicked by its label
                    play.click(card.getByText(THROUGH));
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    play.waitFor(() -> play.expect(play.queryByText(TextMatch.containing("copying through"),
                            SUMMARY)).toBeNull());
                    play.expect(play.getByRole("button", "Save")).not().toHaveAttribute("aria-disabled");
                    card = openDispatch(play);
                    play.expect(card.getByLabelText(THROUGH)).not().toBeChecked();
                    play.click(card.getByText(THROUGH));
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, "copying through");
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // Read only, each card says what it does, and none opens
                .story("ReadOnly", context -> render(context, true))
                .withPlay(play -> {
                    ShapeshifterEditorStories.selectTemplate(play, "document");
                    expectSummary(play, "copying through");
                    play.click(ShapeshifterEditorStories.cardLine(play, "apply-templates"));
                    ShapeshifterEditorStories.selectTemplate(play, "record");
                    expectSummary(play, "@id, as it stood");
                    play.click(ShapeshifterEditorStories.cardLine(play, "copy"));
                    play.expect(play.queryByLabelText("Instruction")).toBeNull();
                    ShapeshifterEditorStories.expectNoProblems(play);
                });
    }

    private static Widget render(final StoryContext context, final boolean readOnly) {
        final String doc = "{\"type\": \"" + ShapeshifterDoc.TYPE + "\","
                           + " \"uuid\": \"ss-strict-kv\", \"name\": \"Copies\","
                           + " \"data\": " + ShapeshifterEditorStories.asJsonString(PROJECT) + "}";
        return ShapeshifterEditorStories.renderOverriding(context, readOnly, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(doc))
                .build());
    }

    // The template's copy card, opened
    private static Play openCopy(final Play play) {
        play.click(ShapeshifterEditorStories.cardLine(play, "copy"));
        return ShapeshifterEditorStories.cardEditor(play);
    }

    // The document's dispatch card, opened
    private static Play openDispatch(final Play play) {
        play.click(ShapeshifterEditorStories.cardLine(play, "apply-templates"));
        return ShapeshifterEditorStories.cardEditor(play);
    }

    private static void expectSummary(final Play play, final String text) {
        final Query summary = play.getByText(TextMatch.containing(text), SUMMARY);
        play.waitFor(() -> play.expect(summary).toBeVisible());
    }
}
