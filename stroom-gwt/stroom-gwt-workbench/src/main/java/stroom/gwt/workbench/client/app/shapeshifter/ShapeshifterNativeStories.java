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
import stroom.gwt.workbench.framework.client.play.TextMatch;
import stroom.gwt.workbench.framework.client.story.StoryContext;
import stroom.gwt.workbench.framework.client.story.StoryLayout;
import stroom.gwt.workbench.framework.client.story.StoryRegistry;
import stroom.shapeshifter.shared.ShapeshifterDoc;

import com.google.gwt.user.client.ui.Widget;

/// A match a library's reader brings, in the editor (design 42 step 0d, and §9c's F1): a `json`
/// template and a `record` one are shown for what they are, and both kinds are chosen in the
/// workbench as any other is: offered for every template, arriving blank, and kept as a draft for
/// the session when the author moves through them to another kind and back. Until the form exists
/// (§9c's F2), a match holding a route or fields is not converted, since they could be lost with no
/// way to type them back.
public final class ShapeshifterNativeStories {

    private static final String TITLE = "App/Shapeshifter/ShapeshifterNative";
    private static final String KIND = "Match kind";

    // Lines of bytes, each handed to a JSON reader, whose records hand their items to records
    private static final String PROJECT = """
            {
             "name": "native",
             "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
               "match": {"regex": {"pattern": "[^\\\\n]*\\\\n"}},
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "people"}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "person", "mode": "people",
               "match": {"json": {"select": "people[*]", "fields": ["name", "items"]}},
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"label": "items"}}]},
                                             "mode": "items"}}]},
              {"id": "00000000-0000-0000-0000-000000000004", "name": "item", "mode": "items", "match": "record",
               "body": [{"value-of": {"parts": [{"capture": {"label": "sku"}}]}}]}
             ]
            }""";

    private static final String DOC = "{\n"
                                      + "  \"type\": \"" + ShapeshifterDoc.TYPE + "\","
                                      + " \"uuid\": \"ss-strict-kv\", \"name\": \"Native\",\n"
                                      + "  \"data\": " + ShapeshifterEditorStories.asJsonString(PROJECT) + "\n"
                                      + "}";

    private ShapeshifterNativeStories() {
        // Static utility
    }

    /// Adds the stories to the registry.
    ///
    /// @param registry The registry to add to.
    public static void addTo(final StoryRegistry registry) {
        registry.component(TITLE, ShapeshifterNativeStories.class)
                .layout(StoryLayout.FULLSCREEN)
                // A json template in the workbench: its kind named, and what it is said
                .story("AJsonMatchIsShown", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    // The strip says which records, not the kind twice
                    select(play, "person");
                    expectChip(play, "select people[*] · fields name, items");
                    openWorkbench(play);
                    play.expect(play.getByLabelText(KIND)).toHaveValue("json");
                    play.expect(play.getByLabelText(KIND)).toBeEnabled();
                    play.expect(play.getByText(TextMatch.regex("the values its route selects"))).toBeVisible();
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A record template the same: named and said
                .story("ARecordMatchIsShown", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "item");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("record");
                    play.expect(play.getByLabelText(KIND)).toBeEnabled();
                    play.expect(play.getByText(TextMatch.regex("the maps handed to it as values"))).toBeVisible();
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A reader's kind chosen for a regex template arrives blank
                .story("AReadersKindIsChosenHereAndArrivesBlank", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "line");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("regex");
                    choose(play, "json");
                    closeWorkbench(play);
                    expectChip(play, "select each top-level value · fields as read");
                })
                // Moving through another kind loses nothing for the session: a regex through json
                .story("AMoveThroughAnotherKindLosesNothing", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "line");
                    choose(play, "json");
                    choose(play, "regex");
                    closeWorkbench(play);
                    play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_CHIP))
                            .toHaveTextContent(TextMatch.containing("[^\\n]*\\n"));
                })
                // A json match with a route and fields is not converted while no form here can
                // write them back: the author is told, and the match is as it was
                .story("AJsonMatchWithARouteIsNotConverted", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    open(play, "person");
                    ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText(KIND), "record");
                    play.waitFor(() -> play.expect(screen.getByText(
                            TextMatch.regex("route or fields are written in the Source tab"))).toBeVisible());
                    play.click(screen.getByRole("button", StroomDom.button("Close")));
                    play.waitFor(() -> play.expect(play.getByLabelText(KIND)).toHaveValue("json"));
                    closeWorkbench(play);
                    expectChip(play, "select people[*] · fields name, items");
                })
                // Read-only, neither kind can be changed: read-only is what keeps the match
                .story("ReadOnly", context -> render(context, true))
                .withPlay(play -> {
                    open(play, "person");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("json");
                    play.expect(play.getByLabelText(KIND)).toBeDisabled();
                    closeWorkbench(play);
                    open(play, "item");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("record");
                    play.expect(play.getByLabelText(KIND)).toBeDisabled();
                });
    }

    // A kind chosen in the workbench's picker, and the picker showing it
    private static void choose(final Play play, final String kind) {
        ShapeshifterEditorStories.pickFromBox(play, play.screen(), play.getByLabelText(KIND), kind);
        play.waitFor(() -> play.expect(play.getByLabelText(KIND)).toHaveValue(kind));
    }

    // The workbench closed, so the strip shows again
    private static void closeWorkbench(final Play play) {
        play.click(play.getByRole("button", TextMatch.regex("close the workbench", "i")));
        play.waitFor(() -> play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_CHIP)).not().toBeNull());
    }

    // The strip's match chip reads the text
    private static void expectChip(final Play play, final String text) {
        play.waitFor(() -> play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_CHIP))
                .toHaveTextContent(text));
    }

    private static Widget render(final StoryContext context) {
        return render(context, false);
    }

    private static Widget render(final StoryContext context, final boolean readOnly) {
        return ShapeshifterEditorStories.renderOverriding(context, readOnly, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(DOC))
                .build());
    }

    // The template selected and its match opened in the workbench, where the kind is
    private static void open(final Play play, final String name) {
        select(play, name);
        openWorkbench(play);
    }

    // The template selected, its strip shown
    private static void select(final Play play, final String name) {
        ShapeshifterEditorStories.selectTemplate(play, name);
        play.waitFor(() -> play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_CHIP)).not().toBeNull());
    }

    // The selected template's match opened in the workbench
    private static void openWorkbench(final Play play) {
        play.click(ShapeshifterEditorStories.workbenchButton(play));
        play.waitFor(() -> play.expect(play.getByLabelText(KIND)).toBeInTheDocument());
    }
}
