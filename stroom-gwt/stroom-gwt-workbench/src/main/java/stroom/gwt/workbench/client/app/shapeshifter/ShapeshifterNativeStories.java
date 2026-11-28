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
/// the session when the author moves through them to another kind and back. Their form (§9c's F2)
/// is a route typed and refused in place where it is no route, with its steps beneath it, and a
/// list of fields added to, renamed and removed from.
public final class ShapeshifterNativeStories {

    private static final String TITLE = "App/Shapeshifter/ShapeshifterNative";
    private static final String KIND = "Match kind";
    private static final String ROUTE = "Route";
    // What the fields list says when it lists none
    private static final String NONE_LISTED = "None listed: the fields are the labels the body reads";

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
                    // The form: the route as the parser spells it, its steps, and the fields in
                    // group order
                    play.expect(play.getByLabelText(ROUTE)).toHaveValue("people[*]");
                    play.expect(play.getByText("each top-level value › people › every element")).toBeVisible();
                    play.expect(play.getByRole("button", "name")).toBeVisible();
                    play.expect(play.getByText("$2")).toBeVisible();
                    play.expect(play.getByText(TextMatch.regex("the body may read no others"))).toBeVisible();
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A record template the same: named and said
                .story("ARecordMatchIsShown", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "item");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("record");
                    play.expect(play.getByLabelText(KIND)).toBeEnabled();
                    play.expect(play.getByText(TextMatch.regex("the maps handed to it as values"))).toBeVisible();
                    // No route: a record is handed to it, not found
                    play.expect(play.getByLabelText(ROUTE)).not().toBeVisible();
                    play.expect(play.getByText(TextMatch.regex(NONE_LISTED)))
                            .toBeVisible();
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
                // A json match moved to another kind and back keeps its route and fields for the
                // session
                .story("AJsonMatchIsKeptThroughAnotherKind", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    choose(play, "record");
                    choose(play, "json");
                    play.expect(play.getByLabelText(ROUTE)).toHaveValue("people[*]");
                    closeWorkbench(play);
                    expectChip(play, "select people[*] · fields name, items");
                })
                // A route typed is read by the parser when the box is left, its steps shown
                .story("ARouteIsTyped", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    typeRoute(play, "people[[*].orders[[*]");
                    play.waitFor(() -> play.expect(play.getByText(
                            "each top-level value › people › every element › orders › every element"))
                            .toBeVisible());
                    closeWorkbench(play);
                    expectChip(play, "select people[*].orders[*] · fields name, items");
                })
                // A route the plain form can spell is shown as the parser spells it
                .story("ARouteIsShownAsTheParserSpellsIt", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    typeRoute(play, "[[\"people\"][[*]");
                    play.waitFor(() -> play.expect(play.getByLabelText(ROUTE)).toHaveValue("people[*]"));
                })
                // An empty route is each top-level value
                .story("AnEmptyRouteIsEachTopLevelValue", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    play.clear(play.getByLabelText(ROUTE));
                    play.keyboard("{Tab}");
                    play.waitFor(() -> play.expect(play.getByText("each top-level value")).toBeVisible());
                    closeWorkbench(play);
                    expectChip(play, "select each top-level value · fields name, items");
                })
                // Text that is no route is refused in place with the parser's reason, and nothing
                // is written: a filter, which is a query, never a route
                .story("ARouteIsRefusedInPlace", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    typeRoute(play, "people[[?(@.age)]");
                    play.waitFor(() -> play.expect(play.getByLabelText(ROUTE)).toHaveAttribute("aria-invalid", "true"));
                    play.expect(play.getByText(TextMatch.regex("never by a test of a value"))).toBeVisible();
                    play.expect(play.getByLabelText(ROUTE)).toHaveValue("people[?(@.age)]");
                    closeWorkbench(play);
                    expectChip(play, "select people[*] · fields name, items");
                })
                // Refused text the author is still putting right stays, reason and all, while an
                // edit elsewhere in the match redraws the form
                .story("ARefusedRouteSurvivesAnotherEdit", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    typeRoute(play, "people[[?(@.age)]");
                    play.waitFor(() -> play.expect(play.getByLabelText(ROUTE)).toHaveAttribute("aria-invalid", "true"));
                    play.click(play.getByRole("button", "+ field"));
                    nameIt(play, "New Field", "id");
                    play.waitFor(() -> play.expect(play.getByText("$3")).toBeVisible());
                    play.expect(play.getByLabelText(ROUTE)).toHaveValue("people[?(@.age)]");
                    play.expect(play.getByLabelText(ROUTE)).toHaveAttribute("aria-invalid", "true");
                })
                // Opened again, the form shows the match afresh, and says nothing of text it no
                // longer holds
                .story("ARefusedRouteIsGoneWhenReopened", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    typeRoute(play, "people[[?(@.age)]");
                    play.waitFor(() -> play.expect(play.getByLabelText(ROUTE)).toHaveAttribute("aria-invalid", "true"));
                    closeWorkbench(play);
                    openWorkbench(play);
                    play.expect(play.getByLabelText(ROUTE)).toHaveValue("people[*]");
                    play.expect(play.getByLabelText(ROUTE)).not().toHaveAttribute("aria-invalid", "true");
                    play.expect(play.queryByText(TextMatch.regex("never by a test of a value"))).toBeNull();
                })
                // A route typed and not yet read is taken when the workbench closes, as leaving
                // its box would take it
                .story("ARouteTypedIsTakenWhenTheWorkbenchCloses", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    play.clear(play.getByLabelText(ROUTE));
                    play.type(play.getByLabelText(ROUTE), "people[[*].orders[[*]");
                    play.keyboard("{Escape}");
                    expectChip(play, "select people[*].orders[*] · fields name, items");
                })
                // A '$' is refused with its own word, since it reads as JSONPath
                .story("ADollarIsRefusedWithItsOwnWord", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    typeRoute(play, "$.people[[*]");
                    play.waitFor(() -> play.expect(play.getByText(TextMatch.regex("a route has no '\\$'")))
                            .toBeVisible());
                })
                // A field added through the name prompt goes to the end, the next group
                .story("AFieldIsAdded", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    play.click(play.getByRole("button", "+ field"));
                    nameIt(play, "New Field", "id");
                    play.waitFor(() -> play.expect(play.getByText("$3")).toBeVisible());
                    closeWorkbench(play);
                    expectChip(play, "select people[*] · fields name, items, id");
                })
                // A name the match already lists is refused, and the prompt stays open
                .story("AListedNameIsRefused", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    open(play, "person");
                    play.click(play.getByRole("button", "+ field"));
                    nameIt(play, "New Field", "items");
                    play.waitFor(() -> play.expect(screen.getByText(
                            TextMatch.regex("There is already a field named 'items'"))).toBeVisible());
                })
                // A field is renamed by pressing it, and keeps its place
                .story("AFieldIsRenamed", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    play.click(play.getByRole("button", "name"));
                    nameIt(play, "Rename Field", "fullName");
                    play.waitFor(() -> play.expect(play.getByRole("button", "fullName")).toBeVisible());
                    closeWorkbench(play);
                    expectChip(play, "select people[*] · fields fullName, items");
                })
                // A field removed; the last removed leaves the fields as read
                .story("AFieldIsRemoved", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    play.click(play.getByRole("button", "✕ remove field name"));
                    play.waitFor(() -> play.expect(play.queryByRole("button", "name")).toBeNull());
                    play.click(play.getByRole("button", "✕ remove field items"));
                    play.waitFor(() -> play.expect(play.getByText(
                            TextMatch.regex(NONE_LISTED))).toBeVisible());
                    closeWorkbench(play);
                    expectChip(play, "select people[*] · fields as read");
                })
                // A record's fields are listed the same way
                .story("ARecordsFieldIsAdded", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "item");
                    play.click(play.getByRole("button", "+ field"));
                    nameIt(play, "New Field", "sku");
                    play.waitFor(() -> play.expect(play.getByText("$1")).toBeVisible());
                    closeWorkbench(play);
                    expectChip(play, "fields sku");
                })
                // Read-only, neither kind can be changed: read-only is what keeps the match
                .story("ReadOnly", context -> render(context, true))
                .withPlay(play -> {
                    open(play, "person");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("json");
                    play.expect(play.getByLabelText(KIND)).toBeDisabled();
                    play.expect(play.getByLabelText(ROUTE)).toBeDisabled();
                    play.expect(play.queryByRole("button", "+ field")).toBeNull();
                    closeWorkbench(play);
                    open(play, "item");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("record");
                    play.expect(play.getByLabelText(KIND)).toBeDisabled();
                    // Nothing can be listed here, so the note does not ask for it
                    play.expect(play.getByText(TextMatch.regex(NONE_LISTED))).toBeVisible();
                    play.expect(play.queryByText(TextMatch.regex("List them"))).toBeNull();
                });
    }

    // The route box's text replaced and the box left, which is when it is read
    private static void typeRoute(final Play play, final String text) {
        play.clear(play.getByLabelText(ROUTE));
        play.type(play.getByLabelText(ROUTE), text);
        play.keyboard("{Tab}");
    }

    // The name prompt answered with a name, and OK pressed
    private static void nameIt(final Play play, final String caption, final String name) {
        final Play screen = play.screen();
        final Play dialog = ShapeshifterEditorStories.dialogMatching(play, screen, caption);
        dialog.clear(dialog.getByRole("textbox"));
        dialog.type(dialog.getByRole("textbox"), name);
        play.click(screen.getByRole("button", StroomDom.button("OK")));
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
