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

import stroom.gwt.workbench.client.app.rest.RecordedRequest;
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

/// What the compile says a project's parts cost, where the author may not expect it, said where
/// each part is (design 51 step 5d): on a read, its events read again (M4) or decoded
/// whole (§5.4), and why when pointed at; on a template, the nodes of its records built whole
/// (M15), a line for each reason, and why its records are kept as they stood (design 52 G1e). The
/// notes are the compile's, from a validation or a run, so
/// they follow the project as it is edited.
///
/// | Route | What it answers |
/// |---|---|
/// | `GET /shapeshifter/v1/ss-strict-kv` | events dispatched twice and walked; a template reading its image |
/// | `POST /shapeshifter/v1/validate` | the notes the compile gives the project, fewer once a dispatch is gone |
/// | `POST /shapeshifter/v1/preview` | a run with the same notes; or, after the first, one unable to read it |
/// | the editor's own | as `ShapeshifterEditorStories` answers them |
public final class ShapeshifterNotesStories {

    private static final String DOC_ROUTE = "/shapeshifter/v1/ss-strict-kv";
    private static final String COST = ".body-card__cost";
    private static final String REMOVE = "Remove the selected instruction";

    // A JSON reader's events dispatched twice into `records` and walked, and the record template
    // of that mode reading its image
    private static final String PROJECT = """
            {"name": "notes", "version": 5,
             "source": {"buffer-size": 20000, "ignore-errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [
                {"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]}, "mode": "records"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]}, "mode": "records"}},
                {"for-each": {"select": "events", "as": "item", "body": []}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
               "match": "path",
               "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}},
                        {"copy": {"select": {"parts": [{"capture": {"group": 0}}]}}}]}]}""";

    // What the server's compile says of the project (ProjectNotes): the events read twice and
    // decoded whole, the record built whole, and kept as it stood for its copy
    private static final String READ_TWICE = """
            {"template": "source", "kind": "READ_AGAIN", "subject": "events", "said": "read twice",
             "why": "each dispatch or walk of it reads its bytes again, and nothing read is held between",
             "templateId": "00000000-0000-0000-0000-000000000001"}""";
    private static final String DECODED_WHOLE = """
            {"template": "source", "kind": "DECODED_WHOLE", "subject": "events", "said": "decoded whole",
             "why": "a for-each walks it, and each value is built whole, so its reader decodes every field",
             "templateId": "00000000-0000-0000-0000-000000000001"}""";
    private static final String BUILT_WHOLE = """
            {"template": "record", "kind": "BUILT_WHOLE", "subject": "", "said": "built whole",
             "why": "it reads its record's image, group 0", "templateId": "00000000-0000-0000-0000-000000000002"}""";
    private static final String KEPT = """
            {"template": "record", "kind": "KEPT", "subject": "", "said": "kept as it stood",
             "why": "it copies its record as it stood, or calls a template that does",
             "templateId": "00000000-0000-0000-0000-000000000002"}""";

    // A run over the sample, which says the same of the project as a validation does
    private static final String TRACE = """
            {"compiled": true, "sampleRead": true, "input": "{}", "output": "", "frames": [], "captures": [],
             "groups": [], "outputs": [], "attempts": [], "attemptsSeen": 0, "timings": [], "instructions": [],
             "messages": [], "runNanos": 0, "notes": [NOTES]}""";

    // A run whose sample could not be read, which still says what the compile did (design 59 E8):
    // the project left with one dispatch, its events no longer read twice
    private static final String UNREAD = """
            {"compiled": true, "sampleRead": false, "input": "", "frames": [], "groups": [], "attempts": [],
             "messages": [{"severity": "FATAL", "frameId": -1, "text": "The sample could not be read: gone"}],
             "notes": [NOTES]}""".replace("NOTES", DECODED_WHOLE + ", " + BUILT_WHOLE + ", " + KEPT);

    private static final String BOTH = "read twice · decoded whole";

    private ShapeshifterNotesStories() {
        // Static utility
    }

    /// Adds the stories to the registry.
    ///
    /// @param registry The registry to add to.
    public static void addTo(final StoryRegistry registry) {
        registry.component("App/Shapeshifter/Notes", ShapeshifterNotesStories.class)
                .layout(StoryLayout.FULLSCREEN)
                // The call says its events are read twice and decoded whole, and why when pointed
                // at; the record template, that it builds its record whole, and why
                .story("Default", context -> render(context, false, false))
                .withPlay(play -> {
                    expectReadSays(play, BOTH);
                    play.expect(cost(play)).toHaveAttribute("title", "read twice: each dispatch or walk of it"
                            + " reads its bytes again, and nothing read is held between\ndecoded whole: a for-each"
                            + " walks it, and each value is built whole, so its reader decodes every field");
                    expectBuiltWhole(play);
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // Read only, the notes are said as they are: they are the compile's, not an edit
                .story("ReadOnly", context -> render(context, true, false))
                .withPlay(play -> {
                    expectReadSays(play, BOTH);
                    expectBuiltWhole(play);
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // With a sample the editor runs rather than validates, and the run's compile says
                // the same
                .story("TheRunSaysThemToo", context -> render(context, false, true))
                .withPlay(play -> {
                    expectReadSays(play, BOTH);
                    expectBuiltWhole(play);
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A card taken with OK and then removed: one dispatch is left, so the events are
                // no longer read twice, and the read says only what is still so
                .story("ANoteFollowsAnEditTakenWithOk", context -> render(context, false, false))
                .withPlay(play -> {
                    expectReadSays(play, BOTH);
                    play.click(play.getAllByText("apply-templates", ShapeshifterEditorStories.CARD_KIND).nth(1)
                            .closest(".body-card__card"));
                    final Play card = ShapeshifterEditorStories.cardEditor(play);
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    play.click(play.getByRole("button", REMOVE));
                    play.waitFor(() -> play.expect(play.getAllByText("apply-templates",
                            ShapeshifterEditorStories.CARD_KIND).textContents()).toHaveLength(1));
                    play.waitFor(() -> play.expect(cost(play)).toHaveTextContent("decoded whole"));
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A run whose sample could not be read still compiled the project, and what it
                // says of it is said (design 59 E8): one dispatch is left, so no longer read twice
                .story("ANoteFollowsTheCompileWhenTheSampleCannotBeRead",
                        context -> render(context, false, true, true))
                .withPlay(play -> {
                    expectReadSays(play, BOTH);
                    play.click(play.getAllByText("apply-templates", ShapeshifterEditorStories.CARD_KIND).nth(1)
                            .closest(".body-card__card"));
                    play.click(ShapeshifterEditorStories.cardEditor(play).getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    play.click(play.getByRole("button", REMOVE));
                    // The run's message is in the grid, whether or not its pane is open
                    play.waitFor(() -> play.expect(play.getByText(TextMatch.containing(
                            "The sample could not be read: gone"))).toBeInTheDocument());
                    play.waitFor(() -> play.expect(cost(play)).toHaveTextContent("decoded whole"));
                    play.expect(cost(play)).not().toHaveTextContent(TextMatch.containing("read twice"));
                    // The crumb says so as well, and aloud: a polite status a screen reader
                    // speaks once, whole (design 18 §5.9)
                    final Query state = play.querySelector(".breadcrumb__state");
                    play.waitFor(() -> play.expect(state).toHaveTextContent(
                            "the sample could not be read — see the messages"));
                    play.expect(state).toHaveAttribute("role", "status");
                    play.expect(state).toHaveAttribute("aria-live", "polite");
                    play.expect(state).toHaveAttribute("aria-atomic", "true");
                })
                // The read's card opened and let go with Cancel: nothing changed, and the note is
                // said as it was
                .story("ANoteStaysWhenACardIsCancelled", context -> render(context, false, false))
                .withPlay(play -> {
                    expectReadSays(play, BOTH);
                    play.click(ShapeshifterEditorStories.cardLine(play, "read"));
                    final Play card = ShapeshifterEditorStories.cardEditor(play);
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    play.expect(cost(play)).toHaveTextContent(BOTH);
                    play.expect(play.getByRole("button", "Save")).toHaveAttribute("aria-disabled", "true");
                    ShapeshifterEditorStories.expectNoProblems(play);
                });
    }

    private static Widget render(final StoryContext context, final boolean readOnly, final boolean sample) {
        return render(context, readOnly, sample, false);
    }

    // The editor, its runs after the first unable to read the sample where `unread`
    private static Widget render(final StoryContext context,
                                 final boolean readOnly,
                                 final boolean sample,
                                 final boolean unread) {
        final String run = TRACE.replace("NOTES", READ_TWICE + ", " + DECODED_WHOLE + ", " + BUILT_WHOLE + ", "
                                                  + KEPT);
        final int[] runs = {0};
        return ShapeshifterEditorStories.renderOverriding(context, readOnly, RestFixtures.builder()
                .get(DOC_ROUTE, RestReply.json(doc(sample)))
                .post("/shapeshifter/v1/validate", ShapeshifterNotesStories::validate)
                .post("/shapeshifter/v1/preview", request -> RestReply.json(unread && runs[0]++ > 0
                        ? UNREAD
                        : run))
                .build());
    }

    // The compile's notes on the project sent: the events read twice while two dispatches read
    // them, and decoded whole while they are walked
    private static RestReply validate(final RecordedRequest request) {
        final String body = request.getBody();
        final int dispatches = body.split("apply-templates", -1).length - 1;
        return RestReply.json("{\"valid\": true, \"messages\": [], \"notes\": ["
                              + (dispatches > 1 ? READ_TWICE + ", " : "") + DECODED_WHOLE + ", " + BUILT_WHOLE
                              + ", " + KEPT + "]}");
    }

    private static String doc(final boolean sample) {
        return "{\"type\": \"" + ShapeshifterDoc.TYPE + "\","
               + " \"uuid\": \"ss-strict-kv\", \"name\": \"Key Value Lines\","
               + " \"data\": " + ShapeshifterEditorStories.asJsonString(PROJECT)
               + (sample ? ", \"sampleText\": \"{}\", \"sampleKind\": \"PASTED\"" : "") + "}";
    }

    // The read's note, which is the only card with one
    private static Query cost(final Play play) {
        return play.getByText(TextMatch.containing("decoded whole"), COST);
    }

    // The document shown, and its read saying what it costs
    private static void expectReadSays(final Play play, final String said) {
        ShapeshifterEditorStories.selectTemplate(play, "document");
        play.waitFor(() -> play.expect(cost(play)).toHaveTextContent(said));
        play.expect(cost(play)).toBeVisible();
    }

    // The record template shown, saying it builds its record whole, and keeps it as it stood for
    // its copy, and why
    private static void expectBuiltWhole(final Play play) {
        ShapeshifterEditorStories.selectTemplate(play, "record");
        play.waitFor(() -> play.expect(play.getByText("Built whole")).toBeVisible());
        play.expect(play.getByText("the record: it reads its record's image, group 0")).toBeVisible();
        play.expect(play.getByText("Kept as it stood")).toBeVisible();
        play.expect(play.getByText("it copies its record as it stood, or calls a template that does"))
                .toBeVisible();
    }
}
