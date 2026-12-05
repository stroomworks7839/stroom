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
import stroom.gwt.workbench.framework.client.play.TextMatch;
import stroom.gwt.workbench.framework.client.story.StoryContext;
import stroom.gwt.workbench.framework.client.story.StoryLayout;
import stroom.gwt.workbench.framework.client.story.StoryRegistry;
import stroom.shapeshifter.shared.ShapeshifterDoc;

import com.google.gwt.user.client.ui.Widget;

/// A format read on a dispatch, in the editor (design 50 §15, Q-P4; design 42 §9c's F1 and F2):
/// the `apply-templates` card shows its read as a line of its own, format and route, read-only, so
/// a configuration that reads opens and saves as it was; authoring a read is phase 4's form. The
/// templates the read hands its records to are `record` matches, shown for what they are and chosen
/// in the workbench or on the match line as any other kind is, their fields a list added to,
/// renamed and removed from.
public final class ShapeshifterNativeStories {

    private static final String TITLE = "App/Shapeshifter/ShapeshifterNative";
    private static final String KIND = "Match kind";
    // The strip's match line: its kind, and a regex's pattern on it
    private static final String LINE_KIND = "Kind of match";
    private static final String LINE_PATTERN = "Match pattern";
    // The line template's regex, as its chip shows it
    private static final String LINE_REGEX = "[^\\n]*\\n";
    // The line template's dispatch, as its card's summary says it
    private static final String READ_SUMMARY = "read as json people[*] in mode people";
    // The apply-templates card's read line, by its group's identity
    private static final String READ_LINE = "#ssInstrRead";
    // What the fields list says when it lists none
    private static final String NONE_LISTED = "None listed: the fields are the labels the body reads";

    // Lines of bytes, each read as JSON on its dispatch, whose people hand their items to records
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
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "people",
                                             "read": {"format": "json", "route": "people[*]"}}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "person", "mode": "people",
               "match": {"record": {"fields": ["name", "items"]}},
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

    // A sample of people, read by the line template's dispatch
    private static final String PEOPLE = "{\"people\": [{\"name\": \"Ann\", \"items\": []}, {\"name\": \"Bob\"}]}\n";

    private ShapeshifterNativeStories() {
        // Static utility
    }

    /// Adds the stories to the registry.
    ///
    /// @param registry The registry to add to.
    public static void addTo(final StoryRegistry registry) {
        registry.component(TITLE, ShapeshifterNativeStories.class)
                .layout(StoryLayout.FULLSCREEN)
                // A read on a dispatch, on its card: the summary says it, and the card shows it as
                // a line of its own, which nothing on the card edits
                .story("AReadIsShownOnItsDispatch", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    play.expect(play.getByText(TextMatch.containing(READ_SUMMARY), ".body-card__literal"))
                            .toBeVisible();
                    play.click(ShapeshifterEditorStories.cardLine(play, "apply-templates"));
                    final Play card = ShapeshifterEditorStories.cardEditor(play);
                    play.waitFor(() -> play.expect(card.querySelector(READ_LINE)).toBeVisible());
                    play.expect(card.querySelector(READ_LINE)).toHaveTextContent("json people[*]");
                    // Shown, not edited: no box on the card holds it
                    play.expect(card.queryByRole("textbox", "json people[*]")).toBeNull();
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // The card's kind changed and changed back: the read is still shown, as OK still
                // keeps it
                .story("AReadStaysShownWhenItsKindComesBack", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    select(play, "line");
                    play.click(ShapeshifterEditorStories.cardLine(play, "apply-templates"));
                    final Play card = ShapeshifterEditorStories.cardEditor(play);
                    play.waitFor(() -> play.expect(card.querySelector(READ_LINE)).toBeVisible());
                    ShapeshifterEditorStories.pickFromBox(play, screen, card.getByLabelText("Instruction"), "text");
                    play.waitFor(() -> play.expect(card.querySelector(READ_LINE)).not().toBeVisible());
                    ShapeshifterEditorStories.pickFromBox(play, screen, card.getByLabelText("Instruction"),
                            "apply-templates");
                    play.waitFor(() -> play.expect(card.querySelector(READ_LINE)).toBeVisible());
                    play.expect(card.querySelector(READ_LINE)).toHaveTextContent("json people[*]");
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                })
                // A dispatch with no read shows no read line
                .story("ADispatchWithNoReadShowsNone", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "person");
                    play.click(ShapeshifterEditorStories.cardLine(play, "apply-templates"));
                    final Play card = ShapeshifterEditorStories.cardEditor(play);
                    play.waitFor(() -> play.expect(card.getByLabelText("Ignore errors")).toBeInTheDocument());
                    play.expect(card.querySelector(READ_LINE)).not().toBeVisible();
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                })
                // A dispatch's card saved keeps its read: the editor writes back what it cannot edit
                .story("ADispatchSavedKeepsItsRead", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    play.click(ShapeshifterEditorStories.cardLine(play, "apply-templates"));
                    final Play card = ShapeshifterEditorStories.cardEditor(play);
                    play.click(card.getByLabelText("Ignore errors"));
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    play.waitFor(() -> play.expect(play.getByText(TextMatch.containing(READ_SUMMARY),
                            ".body-card__literal")).toBeVisible());
                    play.click(ShapeshifterEditorStories.cardLine(play, "apply-templates"));
                    play.waitFor(() -> play.expect(ShapeshifterEditorStories.cardEditor(play)
                            .querySelector(READ_LINE)).toHaveTextContent("json people[*]"));
                })
                // A record template the read hands its records to: its kind named, and its fields
                // in group order
                .story("ARecordReadOnADispatchIsShown", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "person");
                    expectChip(play, "fields name, items");
                    openWorkbench(play);
                    play.expect(play.getByLabelText(KIND)).toHaveValue("record");
                    play.expect(play.getByLabelText(KIND)).toBeEnabled();
                    play.expect(play.getByRole("button", "name")).toBeVisible();
                    play.expect(play.getByText("$2")).toBeVisible();
                    play.expect(play.getByText(TextMatch.regex("the body may read no others"))).toBeVisible();
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A record handed values the same: named and said
                .story("ARecordMatchIsShown", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "item");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("record");
                    play.expect(play.getByLabelText(KIND)).toBeEnabled();
                    play.expect(play.getByText(TextMatch.regex("the maps handed to it as values"))).toBeVisible();
                    play.expect(play.getByText(TextMatch.regex(NONE_LISTED))).toBeVisible();
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A format is no kind of match: the workbench's picker offers none (design 50 2d)
                .story("AFormatIsNoKindOfMatch", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    open(play, "line");
                    play.click(play.getByLabelText(KIND));
                    play.waitFor(() -> play.expect(screen.getByRole("option", "record")).toBeInTheDocument());
                    play.expect(screen.queryByRole("option", "json")).toBeNull();
                    play.keyboard("{Escape}");
                })
                // Moving through another kind loses nothing for the session: a regex through record
                .story("AMoveThroughAnotherKindLosesNothing", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "line");
                    choose(play, "record");
                    choose(play, "regex");
                    closeWorkbench(play);
                    play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_CHIP))
                            .toHaveTextContent(TextMatch.containing(LINE_REGEX));
                })
                // A record is its kind alone on the line, so choosing it takes it; the regex would
                // go, so it is asked about first
                .story("ARecordIsChosenOnTheMatchLine", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    openLine(play, "line");
                    ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText(LINE_KIND), "record");
                    play.click(confirmation(play, screen, "Make the match a record").getByRole("button",
                            StroomDom.button("OK")));
                    play.waitFor(() -> play.expect(play.querySelector(".template-strip__match-kind"))
                            .toHaveTextContent("record"));
                    expectChip(play, "fields as read");
                })
                // Record chosen from the keyboard: the question takes the keyboard from the list,
                // on Cancel as a dialog puts it, so Enter answers it rather than reopening the list
                // behind it. Refused, the line closes on the match as it was, with the keyboard on
                // it.
                .story("ARecordChosenByKeyboardIsAnsweredByKeyboard", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    openLine(play, "line");
                    recordByKeyboard(play, screen);
                    final Play question = confirmation(play, screen, "Make the match a record");
                    play.waitFor(() -> play.expect(question.getByRole("button", StroomDom.button("Cancel")))
                            .toHaveFocus());
                    play.keyboard("{Enter}");
                    play.waitFor(() -> play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_OPEN))
                            .toHaveFocus());
                    expectChip(play, LINE_REGEX);
                    play.expect(play.spy(ScreenHarness.CONFIRM_SPY)).toHaveBeenCalledTimes(1);
                })
                // Record chosen from the keyboard where nothing is asked: taken as Enter takes the
                // other kinds, so in a template whose body is empty the keyboard goes on into it
                .story("ARecordChosenByKeyboardGoesOnIntoAnEmptyBody", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    select(play, "item");
                    Walkthrough.addMode(play, "parts");
                    play.click(Walkthrough.modeAddLink(play));
                    Walkthrough.named(play, "part");
                    play.waitFor(() -> play.expect(play.getByLabelText(LINE_PATTERN)).toHaveFocus());
                    recordByKeyboard(play, screen);
                    play.waitFor(() -> play.expect(play.getByLabelText(Walkthrough.ENTRY)).toHaveFocus());
                    play.expect(play.spy(ScreenHarness.CONFIRM_SPY)).not().toHaveBeenCalled();
                    play.keyboard("{Escape}");
                    play.waitFor(() -> play.expect(play.querySelector(".template-strip__match-kind"))
                            .toHaveTextContent("record"));
                })
                // Record refused at the question: with no field to put right, the line closes on
                // the match as it was, and is not asked about again
                .story("ARecordRefusedAtTheQuestionLeavesTheMatch", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    openLine(play, "line");
                    ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText(LINE_KIND), "record");
                    play.click(confirmation(play, screen, "Make the match a record").getByRole("button",
                            StroomDom.button("Cancel")));
                    play.waitFor(() -> play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_OPEN))
                            .toHaveFocus());
                    expectChip(play, LINE_REGEX);
                    play.expect(play.spy(ScreenHarness.CONFIRM_SPY)).toHaveBeenCalledTimes(1);
                })
                // A field added through the name prompt goes to the end, the next group
                .story("AFieldIsAdded", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    play.click(play.getByRole("button", "+ field"));
                    nameIt(play, "New Field", "id");
                    play.waitFor(() -> play.expect(play.getByText("$3")).toBeVisible());
                    closeWorkbench(play);
                    expectChip(play, "fields name, items, id");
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
                    expectChip(play, "fields fullName, items");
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
                    expectChip(play, "fields as read");
                })
                // A record handed values lists its fields the same way
                .story("ARecordsFieldIsAdded", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "item");
                    play.click(play.getByRole("button", "+ field"));
                    nameIt(play, "New Field", "sku");
                    play.waitFor(() -> play.expect(play.getByText("$1")).toBeVisible());
                    closeWorkbench(play);
                    expectChip(play, "fields sku");
                })
                // A record match has nothing in a sample to try: it is handed records or values
                .story("ARecordMatchHasNothingToTry", ShapeshifterNativeStories::renderWithSample)
                .withPlay(play -> {
                    open(play, "person");
                    play.expect(play.getByText(TextMatch.regex(
                            "A record match is handed the records a read on a dispatch read"))).toBeVisible();
                })
                // Read-only, the kind cannot be changed nor a field listed, and the read is shown
                // as it is when the document can be changed
                .story("ReadOnly", context -> render(context, true))
                .withPlay(play -> {
                    select(play, "line");
                    play.expect(play.getByText(TextMatch.containing(READ_SUMMARY), ".body-card__literal"))
                            .toBeVisible();
                    open(play, "person");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("record");
                    play.expect(play.getByLabelText(KIND)).toBeDisabled();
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

    // The template selected and its regex opened on the strip's line, the keyboard in it
    private static void openLine(final Play play, final String name) {
        select(play, name);
        play.click(play.querySelector(ShapeshifterEditorStories.MATCH_OPEN));
        play.waitFor(() -> play.expect(play.getByLabelText(LINE_PATTERN)).toHaveFocus());
    }

    // Record chosen on the open line from the keyboard alone: back from the field to the kind
    // box, its list opened at its last option, which is record, and Enter once the list has the
    // keyboard
    private static void recordByKeyboard(final Play play, final Play screen) {
        play.keyboard("{Shift>}{Tab}{/Shift}");
        play.waitFor(() -> play.expect(play.getByLabelText(LINE_KIND)).toHaveFocus());
        play.keyboard("{End}");
        play.waitFor(() -> play.expect(screen.getByRole("option", "record")).toBeInTheDocument());
        play.waitFor(() -> play.expect(play.getByLabelText(LINE_KIND)).not().toHaveFocus());
        play.keyboard("{Enter}");
    }

    // The question asked before a match is replaced by another kind on the line
    private static Play confirmation(final Play play, final Play screen, final String question) {
        return play.within(screen.findByText(TextMatch.containing(question)).closest(StroomDom.DIALOG));
    }

    // The strip's match chip reads the text
    private static void expectChip(final Play play, final String text) {
        play.waitFor(() -> play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_CHIP))
                .toHaveTextContent(TextMatch.containing(text)));
    }

    private static Widget render(final StoryContext context) {
        return render(context, false);
    }

    // The document with a sample pasted, its runs answered with a run that matched nothing
    private static Widget renderWithSample(final StoryContext context) {
        final String doc = "{\n"
                           + "  \"type\": \"" + ShapeshifterDoc.TYPE + "\","
                           + " \"uuid\": \"ss-strict-kv\", \"name\": \"Native\",\n"
                           + "  \"data\": " + ShapeshifterEditorStories.asJsonString(PROJECT) + ",\n"
                           + "  \"sampleText\": " + ShapeshifterEditorStories.asJsonString(PEOPLE) + ",\n"
                           + "  \"sampleKind\": \"PASTED\"\n"
                           + "}";
        return ShapeshifterEditorStories.renderOverriding(context, false, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(doc))
                .post(Walkthrough.PREVIEW_PATH, RestReply.json(Walkthrough.emptyTrace(PEOPLE)))
                .build());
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
