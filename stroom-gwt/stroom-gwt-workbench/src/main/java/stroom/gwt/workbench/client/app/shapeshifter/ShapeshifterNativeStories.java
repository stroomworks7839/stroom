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
import stroom.gwt.workbench.framework.client.play.Play;
import stroom.gwt.workbench.framework.client.play.TextMatch;
import stroom.gwt.workbench.framework.client.story.StoryContext;
import stroom.gwt.workbench.framework.client.story.StoryLayout;
import stroom.gwt.workbench.framework.client.story.StoryRegistry;
import stroom.shapeshifter.shared.ShapeshifterDoc;

import com.google.gwt.user.client.ui.Widget;

/// A match a library's reader brings, in the editor (design 42 step 0d, ruling S1): a `json`
/// template and a `record` one are shown for what they are and left alone. Their kind is named and
/// cannot be changed, what they are is said under it and in the strip, and neither kind is offered
/// for another template: both are written in the Source tab until they have forms of their own.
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
               "match": {"json": {"select": "$.people[*]", "fields": ["name", "items"]}},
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
                // A json template in the workbench: its kind named and locked, and what it is said
                .story("AJsonMatchIsShownAndLeftAlone", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    // The strip says which records, not the kind twice
                    select(play, "person");
                    play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_CHIP))
                            .toHaveTextContent("select $.people[*] · fields name, items");
                    openWorkbench(play);
                    play.expect(play.getByLabelText(KIND)).toHaveValue("json");
                    play.expect(play.getByLabelText(KIND)).toBeDisabled();
                    play.expect(play.getByText(TextMatch.regex("each record's fields its labels"))).toBeVisible();
                    play.expect(play.getByText(TextMatch.regex("It is written in the Source tab"))).toBeVisible();
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A record template the same: named, locked and said
                .story("ARecordMatchIsShownAndLeftAlone", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "item");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("record");
                    play.expect(play.getByLabelText(KIND)).toBeDisabled();
                    play.expect(play.getByText(TextMatch.regex("the maps handed to it as values"))).toBeVisible();
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // Neither kind is offered for a template of another: they are written in the
                // Source tab
                .story("AReadersKindIsNotOfferedHere", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    open(play, "line");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("regex");
                    play.expect(play.getByLabelText(KIND)).toBeEnabled();
                    play.click(play.getByLabelText(KIND));
                    play.waitFor(() -> play.expect(
                            screen.findByText("delimiter", ShapeshifterEditorStories.SELECTION_ITEM)).toBeVisible());
                    play.expect(screen.queryByText("json", ShapeshifterEditorStories.SELECTION_ITEM)).toBeNull();
                    play.expect(screen.queryByText("record", ShapeshifterEditorStories.SELECTION_ITEM)).toBeNull();
                    play.keyboard("{Escape}");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("regex");
                });
    }

    private static Widget render(final StoryContext context) {
        return ShapeshifterEditorStories.render(context, RestFixtures.builder()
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
