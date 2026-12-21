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
import stroom.gwt.workbench.client.app.screen.ScreenHarness;
import stroom.gwt.workbench.client.app.screen.StroomDom;
import stroom.gwt.workbench.framework.client.play.Play;
import stroom.gwt.workbench.framework.client.play.TextMatch;
import stroom.gwt.workbench.framework.client.story.StoryContext;
import stroom.gwt.workbench.framework.client.story.StoryLayout;
import stroom.gwt.workbench.framework.client.story.StoryRegistry;
import stroom.shapeshifter.shared.ShapeshifterDoc;

import com.google.gwt.user.client.ui.Widget;

import java.util.List;

/// The engine's answers in the editor, when they do not arrive as asked (design 59 T2): a run that
/// fails, and a validation answered after a later one.
///
/// | Route | What it answers |
/// |---|---|
/// | `POST /shapeshifter/v1/preview` | the strict_kv trace once, then a server error |
/// | `POST /shapeshifter/v1/validate` | the project as opened slowly, with a message; a later one at once |
/// | the editor's own | as `ShapeshifterEditorStories` answers them |
public final class ShapeshifterRunStories {

    private static final String TITLE = "App/Shapeshifter/ShapeshifterRun";
    private static final String DOC_ROUTE = "/shapeshifter/v1/ss-strict-kv";
    private static final String STATE = ".breadcrumb__state";
    private static final String OLD_MESSAGE = "said of the project as it was opened";
    private static final String NEW_MESSAGE = "said of the project as it was edited";
    private static final String SAMPLE_MARK = ".sample__read .mark";
    // Longer than a slowed reply takes
    private static final int SLOW = 5_000;
    // The end of the project's name, on the second line of the Source tab's text
    private static final String END_OF_NAME =
            "{Control>}{Home}{/Control}{ArrowDown}{End}{ArrowLeft}{ArrowLeft}";

    private ShapeshifterRunStories() {
        // Static utility
    }

    /// Adds the stories to the registry.
    ///
    /// @param registry The registry to add to.
    public static void addTo(final StoryRegistry registry) {
        registry.component(TITLE, ShapeshifterRunStories.class)
                .layout(StoryLayout.FULLSCREEN)
                // A run that fails leaves the trace shown an earlier project's, and the crumb says
                // so; it said nothing, and the trace read as current (design 59 E5)
                .story("ARunThatFailsSaysTheTraceShownIsAnEarlierOnes", ShapeshifterRunStories::renderFailing)
                .withPlay(play -> {
                    // The first run has answered: the crumb has its trace's path
                    play.waitFor(() -> play.expect(play.querySelector(".breadcrumb__segment")).toBeInTheDocument());
                    play.expect(play.spy(ScreenHarness.ALERT_SPY)).not().toHaveBeenCalled();
                    rename(play, "x");
                    play.waitFor(() -> play.expect(play.spy(ScreenHarness.ALERT_SPY)).toHaveBeenCalled());
                    play.waitFor(() -> play.expect(play.querySelector(STATE)).toHaveTextContent(
                            "the last run failed — this is an earlier run's; Run to try again"));
                })
                // A validation answered after a later one was asked says nothing: its messages
                // were of the project before the edit, and were shown over the edit's (design 59 E4)
                .story("ALateValidationSaysNothing", ShapeshifterRunStories::renderSlowValidation)
                .withPlay(play -> {
                    // The edit is made, and answered, while the first answer is on its way; it
                    // lands after, which is what an unguarded answer is shown for
                    rename(play, "x");
                    play.waitFor(() -> play.expect(play.getByText(TextMatch.containing(NEW_MESSAGE)))
                            .toBeInTheDocument());
                    play.sleep(5_000);
                    play.expect(play.queryByText(TextMatch.containing(OLD_MESSAGE))).toBeNull();
                    play.expect(play.getByText(TextMatch.containing(NEW_MESSAGE))).toBeInTheDocument();
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // An edit made while a run that fails is on its way is still run, as it would be
                // after a run that answered; it was dropped with the failure (design 59 E5)
                .story("AnEditDuringARunThatFailsIsRun", ShapeshifterRunStories::renderFailingOnce)
                .withPlay(play -> {
                    play.waitFor(() -> play.expect(play.querySelector(".breadcrumb__segment")).toBeInTheDocument());
                    rename(play, "x");
                    // Past the 600 ms the editor waits before running an edit, so the run of x
                    // is on its way when y is made, and y is not run with it
                    play.sleep(1_000);
                    rename(play, "y");
                    // The failure is slowed, past the second edit
                    play.waitFor(SLOW, () -> play.expect(play.spy(ScreenHarness.ALERT_SPY)).toHaveBeenCalled());
                    // y was run: before, the failure dropped it, and x's failure stood
                    play.waitFor(SLOW, () -> play.expect("a run of the project as y left it", () ->
                            previewed(play, "strict_kvxy")).toEqual(true));
                    play.waitFor(SLOW, () -> play.expect(play.queryByText(TextMatch.containing("the last run failed")))
                            .toBeNull());
                    play.waitFor(SLOW, () -> play.expect(play.queryByText(TextMatch.containing("stale —"))).toBeNull());
                })
                // A trial of the workbench's sample that answers slowly is drawn when it lands,
                // with the template selected again meanwhile (design 59 E6). Selecting the template
                // shown does not try it again, so this does not reach its review's H1, a second try
                // of the same subject while the first is on its way; nothing here does (§6.2)
                .story("ASlowTrialIsDrawn", ShapeshifterRunStories::renderSlowTrial)
                .withPlay(play -> {
                    ShapeshifterEditorStories.selectTemplate(play, "pair");
                    play.click(ShapeshifterEditorStories.workbenchButton(play));
                    play.waitFor(() -> play.expect(play.getByRole("button",
                            TextMatch.regex("close the workbench", "i"))).toBeInTheDocument());
                    ShapeshifterEditorStories.selectTemplate(play, "pair");
                    play.waitFor(SLOW, () -> play.expect(play.querySelector(SAMPLE_MARK)).toBeInTheDocument());
                    ShapeshifterEditorStories.expectNoProblems(play);
                });
    }

    // The strict_kv document, run once and then failing
    private static Widget renderFailing(final StoryContext context) {
        final int[] runs = {0};
        return ShapeshifterEditorStories.render(context, RestFixtures.builder()
                .post("/shapeshifter/v1/preview", (final RecordedRequest request) -> runs[0]++ == 0
                        ? ShapeshifterEditorStories.preview(request)
                        : RestReply.error(500, "The engine is down"))
                .build());
    }

    // The strict_kv document whose second run fails, slowly, and whose others answer
    private static Widget renderFailingOnce(final StoryContext context) {
        final int[] runs = {0};
        return ShapeshifterEditorStories.render(context, RestFixtures.builder()
                .post("/shapeshifter/v1/preview", (final RecordedRequest request) -> runs[0]++ == 1
                        ? RestReply.error(500, "The engine is down").delayed(3_000)
                        : ShapeshifterEditorStories.preview(request))
                .build());
    }

    // The strict_kv document whose workbench trials answer slowly, the document's run at once
    private static Widget renderSlowTrial(final StoryContext context) {
        return ShapeshifterEditorStories.render(context, RestFixtures.builder()
                .post("/shapeshifter/v1/preview", (final RecordedRequest request) ->
                        request.getBody().contains("00000000-0000-0000-0000-000000000001")
                                ? ShapeshifterEditorStories.preview(request)
                                : ShapeshifterEditorStories.preview(request).delayed(1_500))
                .build());
    }

    // The strict_kv project with no sample, so each edit is validated: the project as opened is
    // answered slowly, with a message, and any other at once, with none
    private static Widget renderSlowValidation(final StoryContext context) {
        final String doc = "{\"type\": \"" + ShapeshifterDoc.TYPE + "\","
                           + " \"uuid\": \"ss-strict-kv\", \"name\": \"Key Value Lines\","
                           + " \"data\": " + ShapeshifterEditorStories.asJsonString(ShapeshifterEditorStories.PROJECT)
                           + "}";
        final String old = "{\"valid\": true, \"messages\": [{\"severity\": \"ERROR\", \"text\": \""
                           + OLD_MESSAGE + "\"}], \"canonical\": null}";
        final String fresh = old.replace(OLD_MESSAGE, NEW_MESSAGE);
        return ShapeshifterEditorStories.render(context, RestFixtures.builder()
                .get(DOC_ROUTE, RestReply.json(doc))
                .post(ShapeshifterEditorStories.VALIDATE_PATH, (final RecordedRequest request) ->
                        request.getBody().contains("strict_kvx")
                                ? RestReply.json(fresh)
                                : RestReply.json(old).delayed(4_000))
                .build());
    }

    // Whether a run was asked of a project holding the text
    private static boolean previewed(final Play play, final String text) {
        for (final List<Object> call : play.spy(ScreenHarness.REQUEST_SPY).getCalls()) {
            final RecordedRequest request = RecordedRequest.parse(String.valueOf(call.get(0)));
            if ("/shapeshifter/v1/preview".equals(request.getPath()) && request.getBody().contains(text)) {
                return true;
            }
        }
        return false;
    }

    // The project renamed in the Source tab, which is an edit, then back to the Design tab
    private static void rename(final Play play, final String added) {
        play.waitFor(() -> play.expect(play.getByText("Source", StroomDom.LINK_TAB_LABEL)).toBeVisible());
        play.click(play.getByText("Source", StroomDom.LINK_TAB_LABEL));
        play.waitFor(() -> play.expect(play.querySelector(".ace_content")).toBeVisible());
        play.click(play.querySelector(".ace_content"));
        play.keyboard(END_OF_NAME + added);
        play.waitFor(() -> play.expect(play.getByRole("button", "Save")).not().toHaveAttribute("aria-disabled"));
        play.click(play.getByText("Design", StroomDom.LINK_TAB_LABEL));
    }
}
