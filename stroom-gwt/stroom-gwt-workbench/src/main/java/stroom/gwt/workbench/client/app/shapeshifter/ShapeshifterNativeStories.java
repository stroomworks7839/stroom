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

import stroom.gwt.workbench.client.app.rest.JsonValues;
import stroom.gwt.workbench.client.app.rest.RequestMatcher;
import stroom.gwt.workbench.client.app.rest.RestFixtures;
import stroom.gwt.workbench.client.app.rest.RestReply;
import stroom.gwt.workbench.client.app.rest.UploadReply;
import stroom.gwt.workbench.client.app.screen.ScreenHarness;
import stroom.gwt.workbench.client.app.screen.StroomDom;
import stroom.gwt.workbench.framework.client.play.Play;
import stroom.gwt.workbench.framework.client.play.Spy;
import stroom.gwt.workbench.framework.client.play.TextMatch;
import stroom.gwt.workbench.framework.client.story.StoryContext;
import stroom.gwt.workbench.framework.client.story.StoryLayout;
import stroom.gwt.workbench.framework.client.story.StoryRegistry;
import stroom.shapeshifter.shared.ShapeshifterDoc;

import com.google.gwt.user.client.ui.Widget;

/// A format read on a dispatch, in the editor (design 50 step 4b; design 42 §9c's F1 and F2): the
/// `apply-templates` card's form picks the format from those the server has, types the route
/// where the format takes one and sets each option it lists, and a read of a format this Stroom
/// does not have is said and kept as it is written. The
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
    // The line template's reader's call, as its card's summary says what it reads
    private static final String READ_SUMMARY = "(people[*]) → events";
    // The call card's function, which a format may be named in, and a reader's route
    private static final String FUNCTION = "Function";
    private static final String ROUTE = "Route";
    // The line template's reader, delimited, as its card's summary says what it reads
    private static final String DELIMITED_SUMMARY = "(rows[*] header=false quote=' separator=";
    // The dispatch card's select and mode picker, and what it says beneath the mode where what is
    // dispatched and the mode disagree
    private static final String SELECT = "Select";
    private static final String MODE = "Mode";
    private static final String BYTES_NOTE = "matches bytes, and a reader's events hand the mode records";
    private static final String RECORDS_NOTE = "unless it is a reader's events, what is selected is handed to it as"
                                               + " records";
    // What the call card says where a reader's route has no form to show it
    private static final String KEPT_NOTE = "its route and options are kept as written: people[*]";
    // The call card's way to try its reader, the sample's field, and what the trial's subject says
    private static final String TRY = "try this reader on a sample";
    private static final String SAMPLE_REGION = "Sample, its matches marked: Enter to edit it";
    private static final String SAMPLE_FIELD = "Sample text to match against";
    // A binary read's sample, a file chosen, and the file
    private static final String FILE_REGION = "Sample, the file chosen, its records marked";
    private static final String PARQUET_FILE = "orders.parquet";
    private static final String NO_UPLOAD = "No file uploaded.";
    private static final String FORGET_PATH = "/shapeshifter/v1/forgetSample";
    // What is pasted for the line's reader, and the two records the trial finds in it, where they lie
    private static final String PAYLOAD = "{\"people\": [{\"name\": \"Ann\", \"items\": []}, {\"name\": \"Bob\"}]}";
    private static final String TRIAL_TRACE = """
            {"compiled": true, "sampleRead": true, "input": INPUT, "output": "",
             "frames": [
              {"id": 1, "parentId": 0, "templateId": "00000000-0000-0000-0000-00000000ec0d", "templateName": "record",
               "matchIndex": 1, "depth": 0, "inputOffset": 12, "inputLength": 28, "contentOffset": -1,
               "contentLength": 0, "content": ""},
              {"id": 2, "parentId": 0, "templateId": "00000000-0000-0000-0000-00000000ec0d", "templateName": "record",
               "matchIndex": 2, "depth": 0, "inputOffset": 42, "inputLength": 15, "contentOffset": -1,
               "contentLength": 0, "content": ""}],
             "captures": [],
             "groups": [
              {"frameId": 1, "index": 0, "contentOffset": -1, "contentLength": 0},
              {"frameId": 1, "index": 1, "name": "name", "contentOffset": -1, "contentLength": 0},
              {"frameId": 1, "index": 2, "name": "items", "contentOffset": -1, "contentLength": 0},
              {"frameId": 2, "index": 0, "contentOffset": -1, "contentLength": 0},
              {"frameId": 2, "index": 1, "name": "name", "contentOffset": -1, "contentLength": 0},
              {"frameId": 2, "index": 2, "name": "items", "contentOffset": -1, "contentLength": 0}],
             "attempts": [], "guards": [], "attemptsSeen": 0, "timings": [], "outputs": [], "instructions": [],
             "messages": [], "runNanos": 0}""".replace("INPUT", ShapeshifterEditorStories.asJsonString(PAYLOAD));
    // Ann's name as the trial's trace has it, and given an offset within her record, as a reader
    // whose fields are slices of its own image could give it
    private static final String ANNS_NAME =
            "{\"frameId\": 1, \"index\": 1, \"name\": \"name\", \"contentOffset\": -1, \"contentLength\": 0}";
    private static final String ANNS_NAME_AT =
            "{\"frameId\": 1, \"index\": 1, \"name\": \"name\", \"contentOffset\": 0, \"contentLength\": 3}";
    // The line's reader as the project a trial sends calls it, and dispatches its events
    private static final String TRIAL_SENT = """
            {"templates": [{"match": "source", "body": [
               {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                         "route": "people[*]", "name": "trial"}},
               {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "trial"}}]},
                                    "mode": "records", "dispatch": "strict"}}]},
             {"mode": "records", "match": {"record": {"fields": ["name", "items"]}}}]}""";

    // What the fields list says when it lists none
    private static final String NONE_LISTED = "None listed: the fields are the labels the body reads";

    // Lines of bytes, each called as JSON and its events dispatched, whose people hand their items to
    // records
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
               "body": [{"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                  "route": "people[*]", "name": "events"}},
                        {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                                             "mode": "people"}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "person", "mode": "people",
               "match": {"record": {"fields": ["name", "items"]}},
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"label": "items"}}]},
                                             "mode": "items"}}]},
              {"id": "00000000-0000-0000-0000-000000000004", "name": "item", "mode": "items", "match": "record",
               "body": [{"value-of": {"parts": [{"capture": {"label": "sku"}}]}}]}
             ]
            }""";

    // Lines of bytes, each called as JSON and its events dispatched into a mode no template is in
    // yet (design 51 step 3b), the record templates in another
    private static final String CALLED = """
            {
             "name": "native",
             "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
               "match": {"regex": {"pattern": "[^\\\\n]*\\\\n"}},
               "body": [{"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                  "route": "people[*]", "name": "events"}},
                        {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                                             "mode": "people"}}]},
              {"id": "00000000-0000-0000-0000-000000000004", "name": "item", "mode": "items", "match": "record",
               "body": [{"value-of": {"parts": [{"capture": {"label": "sku"}}]}}]}
             ]
            }""";

    private static final String DOC = "{\n"
                                      + "  \"type\": \"" + ShapeshifterDoc.TYPE + "\","
                                      + " \"uuid\": \"ss-strict-kv\", \"name\": \"Native\",\n"
                                      + "  \"data\": " + ShapeshifterEditorStories.asJsonString(PROJECT) + "\n"
                                      + "}";

    // A sample of people, read by the line template's reader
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
                // A reader's call, on its card (design 51 step 3e): the summary says what it reads,
                // and the card's form holds its format, as its function, and its route
                .story("AReadersCallShowsItsForm", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    expectSummary(play, READ_SUMMARY);
                    final Play card = openCall(play);
                    play.expect(card.getByLabelText(FUNCTION)).toHaveValue("json");
                    play.waitFor(() -> play.expect(card.getByLabelText(ROUTE)).toHaveValue("people[*]"));
                    play.expect(card.getByRole("button", TRY)).toBeVisible();
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // The card's kind changed and changed back, and the format named again: the
                // reader's form is as it was left, as OK keeps it
                .story("AReadersFormStaysWhenItsKindComesBack", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    select(play, "line");
                    final Play card = openCall(play);
                    play.waitFor(() -> play.expect(card.getByLabelText(ROUTE)).toHaveValue("people[*]"));
                    ShapeshifterEditorStories.pickFromBox(play, screen, card.getByLabelText("Instruction"), "text");
                    play.waitFor(() -> play.expect(card.queryByLabelText(ROUTE)).not().toBeVisible());
                    ShapeshifterEditorStories.pickFromBox(play, screen, card.getByLabelText("Instruction"), "call");
                    name(card, "json");
                    play.waitFor(() -> play.expect(card.getByLabelText(ROUTE)).toHaveValue("people[*]"));
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                })
                // A call naming a function has no reader's form: no route, and nothing to try
                .story("AFunctionsCallHasNoReadersForm", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openCall(play);
                    play.waitFor(() -> play.expect(card.getByLabelText(ROUTE)).toBeVisible());
                    name(card, "upper");
                    play.waitFor(() -> play.expect(card.queryByLabelText(ROUTE)).not().toBeVisible());
                    play.expect(card.queryByRole("button", TRY)).toBeNull();
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                })
                // A reader's call saved keeps its route (OK)
                .story("AReadersCallSavedKeepsItsRoute", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openCall(play);
                    play.waitFor(() -> play.expect(card.getByLabelText(ROUTE)).toHaveValue("people[*]"));
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, READ_SUMMARY);
                })
                // A format named and a route typed are the reader the card saves
                .story("AFormatNamedIsTheReader", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openCall(play);
                    play.waitFor(() -> play.expect(card.getByLabelText(ROUTE)).toBeVisible());
                    name(card, "xml");
                    card.clear(card.getByLabelText(ROUTE));
                    card.type(card.getByLabelText(ROUTE), Walkthrough.typed("Event[*]"));
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, "(Event[*]) → events");
                })
                // A function named in the format's place takes the reader's route off with it
                .story("AFunctionNamedTakesTheRouteOff", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openCall(play);
                    play.waitFor(() -> play.expect(card.getByLabelText(ROUTE)).toBeVisible());
                    name(card, "upper");
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    play.waitFor(() -> play.expect(play.queryByText(TextMatch.containing(READ_SUMMARY),
                            ".body-card__literal")).toBeNull());
                })
                // A format of options asks for each, as its kind is: text, a whole number, true or
                // false; it takes no route, so none is asked for
                .story("AReadersOptionsAreSet", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    select(play, "line");
                    final Play card = openCall(play);
                    name(card, "delimited");
                    play.waitFor(() -> play.expect(card.getByLabelText("separator")).toBeVisible());
                    play.expect(card.queryByLabelText(ROUTE)).not().toBeVisible();
                    card.type(card.getByLabelText("separator"), ",");
                    card.type(card.getByLabelText("skip"), "2");
                    ShapeshifterEditorStories.pickFromBox(play, screen, card.getByLabelText("header"), "true");
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, "(header=true separator=, skip=2) → events");
                })
                // A whole number's option holding anything else is refused, said, and the card
                // stays open with what was typed
                .story("AWholeNumberOptionIsRefused", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openCall(play);
                    name(card, "delimited");
                    play.waitFor(() -> play.expect(card.getByLabelText("skip")).toBeVisible());
                    card.type(card.getByLabelText("skip"), "two");
                    final Spy alert = play.spy(ScreenHarness.ALERT_SPY);
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    play.waitFor(() -> play.expect("told the option is a whole number",
                            () -> String.valueOf(alert.getCalls()).contains("skip is a whole number: two"))
                            .toEqual(true));
                    play.expect(card.getByLabelText("skip")).toHaveValue("two");
                })
                // A reader changed and the card dropped (Cancel) leaves the reader as it was
                .story("ACancelledReaderIsAsItWas", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openCall(play);
                    play.waitFor(() -> play.expect(card.getByLabelText(ROUTE)).toBeVisible());
                    name(card, "xml");
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, READ_SUMMARY);
                })
                // A reader written with options opens with them in their fields, and is saved with
                // them as written: a separator of a space, a false, an option the format does not
                // list and a route on a format that takes none
                .story("AWrittenReaderKeepsItsOptions", ShapeshifterNativeStories::renderDelimited)
                .withPlay(play -> {
                    select(play, "line");
                    expectSummary(play, DELIMITED_SUMMARY);
                    final Play card = openCall(play);
                    play.waitFor(() -> play.expect(card.getByLabelText("separator")).toHaveValue(" "));
                    play.expect(card.getByLabelText("header")).toHaveValue("false");
                    play.expect(card.getByLabelText("skip")).toHaveValue("");
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, DELIMITED_SUMMARY);
                    final Play again = openCall(play);
                    play.waitFor(() -> play.expect(again.getByLabelText("separator")).toHaveValue(" "));
                    play.expect(again.getByLabelText("header")).toHaveValue("false");
                })
                // A format named away from and back finds its fields as they were left
                .story("AFormatNamedBackKeepsItsFields", ShapeshifterNativeStories::renderDelimited)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openCall(play);
                    play.waitFor(() -> play.expect(card.getByLabelText("separator")).toHaveValue(" "));
                    card.type(card.getByLabelText("skip"), "3");
                    name(card, "xml");
                    play.waitFor(() -> play.expect(card.queryByLabelText("skip")).toBeNull());
                    name(card, "delimited");
                    play.waitFor(() -> play.expect(card.getByLabelText("skip")).toHaveValue("3"));
                    play.expect(card.getByLabelText("separator")).toHaveValue(" ");
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                })
                // The formats not fetched: said, and a reader's call kept as it is written
                .story("AFailedFetchIsSaid", ShapeshifterNativeStories::renderFormatsFailing)
                .withPlay(play -> {
                    final Spy alert = play.spy(ScreenHarness.ALERT_SPY);
                    select(play, "line");
                    final Play card = openCall(play);
                    play.waitFor(() -> play.expect("told the formats could not be fetched",
                            () -> String.valueOf(alert.getCalls()).contains("could not be fetched"))
                            .toEqual(true));
                    play.expect(card.queryByLabelText(ROUTE)).not().toBeVisible();
                    play.expect(card.getByText(TextMatch.containing(KEPT_NOTE))).toBeVisible();
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, READ_SUMMARY);
                })
                // A call of a format this Stroom does not have has no form to say what it takes, and
                // is kept as it is written when the card is saved
                .story("AnUnknownFormatIsKept", ShapeshifterNativeStories::renderWithoutJson)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openCall(play);
                    play.expect(card.getByLabelText(FUNCTION)).toHaveValue("json");
                    play.expect(card.queryByLabelText(ROUTE)).not().toBeVisible();
                    play.expect(card.queryByRole("button", TRY)).toBeNull();
                    // Its route has no form, so it is said to be kept, and is
                    play.waitFor(() -> play.expect(card.getByText(TextMatch.containing(KEPT_NOTE))).toBeVisible());
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, READ_SUMMARY);
                })
                // A format this Stroom has shows its form, and says nothing is kept unseen
                .story("AKnownFormatKeepsNothingUnseen", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openCall(play);
                    play.waitFor(() -> play.expect(card.getByLabelText(ROUTE)).toHaveValue("people[*]"));
                    play.expect(card.queryByText(TextMatch.containing(KEPT_NOTE))).toBeNull();
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                })
                // A reader's events dispatched into a mode of byte templates is said beneath the
                // mode, and the card still saves (design 50 Q-E4)
                .story("AReadersEventsIntoByteTemplatesIsSaid", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    select(play, "line");
                    final Play card = openDispatch(play);
                    play.expect(card.queryByText(TextMatch.containing(BYTES_NOTE))).toBeNull();
                    ShapeshifterEditorStories.pickFromBox(play, screen, card.getByLabelText(MODE), "lines");
                    play.waitFor(() -> play.expect(card.getByText(TextMatch.containing(
                            "Template 'line' in mode 'lines' " + BYTES_NOTE))).toBeVisible());
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, "in mode lines");
                })
                // Something other than a reader's events dispatched into a mode of record templates
                // is said beneath the mode as it is typed; the events selected again, the note goes
                .story("NoReadersEventsIntoRecordTemplatesIsSaid", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openDispatch(play);
                    play.expect(card.getByLabelText(SELECT)).toHaveValue("events");
                    card.clear(card.getByLabelText(SELECT));
                    card.type(card.getByLabelText(SELECT), "$0");
                    play.waitFor(() -> play.expect(card.getByText(TextMatch.containing(
                            "Mode 'people' holds record template 'person': " + RECORDS_NOTE))).toBeVisible());
                    card.clear(card.getByLabelText(SELECT));
                    card.type(card.getByLabelText(SELECT), "events");
                    play.waitFor(() -> play.expect(card.queryByText(TextMatch.containing(RECORDS_NOTE)))
                            .toBeNull());
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                })
                // A card opened on a dispatch that disagrees with its mode says so at once
                .story("ADisagreementIsSaidOnOpening", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "person");
                    final Play card = openDispatch(play);
                    play.waitFor(() -> play.expect(card.getByText(TextMatch.containing(
                            "Mode 'items' holds record template 'item': " + RECORDS_NOTE))).toBeVisible());
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                })
                // A new template in a mode only a reader's events reach is a record, which is what
                // the reader hands it, before any card has asked for the formats that say the call is
                // a reader's (design 51 M20); with no pattern to type, Enter on its name goes on into
                // its empty body
                .story("ANewTemplateInAModeACallReachesIsARecord", ShapeshifterNativeStories::renderCalled)
                .withPlay(play -> {
                    addToMode(play, "people", "row");
                    expectNewRecord(play);
                })
                // A new template in a mode that holds a record template, which no reader's events
                // reach, is a record too: a template there that matched bytes would be refused
                .story("ANewTemplateBesideARecordIsARecord", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    addToMode(play, "items", "row");
                    expectNewRecord(play);
                })
                // And one in a mode no reader's events reach is a regex, as it always was
                .story("ANewTemplateInAByteModeIsARegex", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    addToMode(play, "lines", "row");
                    play.waitFor(() -> play.expect(play.getByLabelText(LINE_PATTERN)).toHaveFocus());
                    play.expect(play.querySelector(".template-strip__match-kind")).toHaveTextContent("regex");
                })
                // The reader tried on a sample pasted for it (design 50 step 4d): the workbench opens
                // on the reader, what it reads and the fields of the records it hands the mode its
                // events are dispatched into on the left; the records it finds are marked where they
                // lie and listed with their fields. Closed, the card is still open behind it, as it
                // was left
                .story("AReaderIsTriedOnAPastedSample", context -> renderTrial(context, TRIAL_TRACE))
                .withPlay(play -> {
                    final Spy requests = play.spy(ScreenHarness.REQUEST_SPY);
                    tryLinesRead(play);
                    play.expect(play.getByText(TextMatch.containing("json, its records at people[*]"))).toBeVisible();
                    play.expect(play.getByText("person: name, items")).toBeVisible();
                    paste(play, PAYLOAD);
                    play.waitFor(() -> play.expect(play.querySelectorAll(".sample__read .mark").count())
                            .toEqual(2));
                    play.expect(play.querySelector(".sample__read .mark[title='Record 2']")).not().toBeNull();
                    play.expect(play.getByText(TextMatch.regex("^2 records$"))).toBeVisible();
                    play.expect(play.querySelector(".sample__table")).toHaveTextContent(
                            TextMatch.containing("name—items—"));
                    play.waitFor(() -> play.expect("the reader sent as the trial's call",
                            () -> JsonValues.jsonContains(Walkthrough.readTried(requests), TRIAL_SENT))
                            .toEqual(true));
                    play.click(play.getByRole("button", TextMatch.regex("close the workbench", "i")));
                    final Play card = ShapeshifterEditorStories.cardEditor(play);
                    play.waitFor(() -> play.expect(card.getByLabelText(FUNCTION)).toHaveValue("json"));
                    play.expect(card.getByLabelText(ROUTE)).toHaveValue("people[*]");
                })
                // A reader whose events nothing dispatches, its name changed on the card, is tried
                // as one dispatched nowhere yet: no mode is named, and no mode's fields listed
                .story("AReaderNotDispatchedIsTriedAsSuch", context -> renderTrial(context, TRIAL_TRACE))
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openCall(play);
                    play.waitFor(() -> play.expect(card.getByLabelText(ROUTE)).toHaveValue("people[*]"));
                    card.clear(card.getByLabelText("Name"));
                    card.type(card.getByLabelText("Name"), "rows");
                    play.click(card.getByRole("button", TRY));
                    play.waitFor(() -> play.expect(play.getByText("json, its events not dispatched yet"))
                            .toBeVisible());
                    play.expect(play.getByText(TextMatch.containing("Nothing dispatches 'rows' yet"))).toBeVisible();
                    play.expect(play.queryByText("person: name, items")).toBeNull();
                })
                // A record's fields have no place in the sample, whatever offset within the record
                // the trace gives one: listed, and nothing marked for them
                .story("ARecordsFieldsAreListedNotPlaced", context -> renderTrial(context,
                        TRIAL_TRACE.replace(ANNS_NAME, ANNS_NAME_AT)))
                .withPlay(play -> {
                    tryLinesRead(play);
                    paste(play, PAYLOAD);
                    play.waitFor(() -> play.expect(play.querySelectorAll(".sample__read .mark").count())
                            .toEqual(2));
                    play.expect(play.querySelector(".sample__read [data-cap]")).toBeNull();
                    play.expect(play.querySelector(".sample__table")).toHaveTextContent(
                            TextMatch.containing("name—items—"));
                })
                // A reader the format refuses, its route here, is said where the records would be
                .story("ATrialsRefusalIsSaid", context -> renderTrial(context, """
                        {"compiled": false, "sampleRead": true, "input": INPUT,
                         "frames": [], "groups": [], "attempts": [],
                         "messages": [{"severity": "FATAL", "text": "json cannot follow the route people[*]/@x",
                                       "frameId": -1}]}""".replace("INPUT",
                        ShapeshifterEditorStories.asJsonString(PAYLOAD))))
                .withPlay(play -> {
                    tryLinesRead(play);
                    paste(play, PAYLOAD);
                    play.waitFor(() -> play.expect(play.getByText(TextMatch.containing(
                            "The read cannot be tried: json cannot follow the route"))).toBeVisible());
                })
                // A sample the reader cannot read is said over it
                .story("ASampleTheReaderCannotReadIsSaid", context -> renderTrial(context, """
                        {"compiled": true, "sampleRead": true, "input": "not json", "output": "", "frames": [],
                         "groups": [], "attempts": [],
                         "messages": [{"severity": "ERROR", "text": "not JSON at offset 0", "frameId": -1}]}"""))
                .withPlay(play -> {
                    tryLinesRead(play);
                    paste(play, "not json");
                    play.waitFor(() -> play.expect(play.getByText(TextMatch.containing("not JSON at offset 0")))
                            .toBeVisible());
                    play.expect(play.getByText(TextMatch.regex("^No records$"))).toBeVisible();
                })
                // A binary format's sample is a file chosen beside the reader (design 50 step 4d2):
                // asked for, uploaded as it is chosen, tried by its key, and shown, not edited
                .story("ABinaryReaderIsTriedOnAFileChosen", context -> renderFileTrial(context,
                        UploadReply.success("res-1", PARQUET_FILE)))
                .withPlay(play -> {
                    tryParquetRead(play);
                    play.expect(play.getByText(TextMatch.containing(NO_UPLOAD))).toBeVisible();
                    play.upload(play.querySelector(StroomDom.FILE_INPUT), PARQUET_FILE, PAYLOAD, "");
                    play.waitFor(() -> play.expect(play.getByText(TextMatch.regex("^2 records$"))).toBeVisible());
                    // Let go of once sent, so the same file can be chosen again; its name still shown
                    play.expect(play.querySelector(StroomDom.FILE_INPUT)).toHaveValue("");
                    play.expect(play.getByText(PARQUET_FILE)).toBeVisible();
                    play.expect(play.spy(ScreenHarness.UPLOAD_SPY))
                            .toHaveBeenCalledWith("importfile.rpc", PARQUET_FILE, PAYLOAD);
                    play.expect(play.spy(ScreenHarness.REQUEST_SPY)).toHaveBeenCalledWith(
                            RequestMatcher.post(Walkthrough.PREVIEW_PATH)
                                    .withJsonBodyContaining("{\"sampleFile\": {\"key\": \"res-1\"}}")
                                    .toSpyMatcher());
                    // A file's sample is shown as the run read it, and not opened to be typed in
                    play.click(play.getByLabelText(FILE_REGION));
                    play.keyboard("{Enter}");
                    play.expect(play.getByLabelText(SAMPLE_FIELD)).not().toBeVisible();
                })
                // An upload that fails is said, and nothing is tried
                .story("AFailedUploadIsSaid", context -> renderFileTrial(context,
                        UploadReply.failure("the disk is full")))
                .withPlay(play -> {
                    tryParquetRead(play);
                    final Spy alert = play.spy(ScreenHarness.ALERT_SPY);
                    play.upload(play.querySelector(StroomDom.FILE_INPUT), PARQUET_FILE, PAYLOAD, "");
                    play.waitFor(() -> play.expect("told the upload failed",
                            () -> String.valueOf(alert.getCalls()).contains(
                                    "The sample could not be uploaded: the disk is full")).toEqual(true));
                    play.expect(play.getByText(TextMatch.containing(NO_UPLOAD))).toBeVisible();
                })
                // A file replaced by one whose upload fails: the first let go of, on the server too,
                // and nothing tried, rather than the first file under the second's name
                .story("AFileReplacedIsLetGoOf", context -> renderFileTrial(context,
                        UploadReply.success("res-1", PARQUET_FILE), UploadReply.failure("the disk is full")))
                .withPlay(play -> {
                    tryParquetRead(play);
                    play.upload(play.querySelector(StroomDom.FILE_INPUT), PARQUET_FILE, PAYLOAD, "");
                    play.waitFor(() -> play.expect(play.getByText(TextMatch.regex("^2 records$"))).toBeVisible());
                    play.upload(play.querySelector(StroomDom.FILE_INPUT), "other.parquet", PAYLOAD, "");
                    play.waitFor(() -> play.expect(play.getByText(TextMatch.containing(NO_UPLOAD))).toBeVisible());
                    play.expect(play.queryByText(TextMatch.regex("^2 records$"))).toBeNull();
                    play.waitFor(() -> play.expect(play.spy(ScreenHarness.REQUEST_SPY)).toHaveBeenCalledWith(
                            RequestMatcher.post(FORGET_PATH).withJsonBodyContaining("{\"key\": \"res-1\"}")
                                    .toSpyMatcher()));
                })
                // A file the server no longer holds is said as the sample's fault, not the reader's
                .story("AFileNoLongerHeldIsSaid", context -> renderFileTrial(context, """
                        {"compiled": false, "sampleRead": false, "input": "", "frames": [], "groups": [],
                         "attempts": [], "messages": [{"severity": "FATAL", "frameId": -1, "text":
                         "The sample could not be read: the file chosen is no longer held: choose it again"}]}""",
                        UploadReply.success("res-1", PARQUET_FILE)))
                .withPlay(play -> {
                    tryParquetRead(play);
                    play.upload(play.querySelector(StroomDom.FILE_INPUT), PARQUET_FILE, PAYLOAD, "");
                    play.waitFor(() -> play.expect(play.getByText(TextMatch.regex(
                            "^The sample could not be read: the file chosen is no longer held"))).toBeVisible());
                })
                // An empty file, uploaded and run over, is said to be empty, not missing
                .story("AnEmptyFileIsSaid", context -> renderFileTrial(context, """
                        {"compiled": true, "sampleRead": true, "input": "", "frames": [], "groups": [],
                         "attempts": [], "messages": []}""", UploadReply.success("res-1", PARQUET_FILE)))
                .withPlay(play -> {
                    tryParquetRead(play);
                    play.upload(play.querySelector(StroomDom.FILE_INPUT), PARQUET_FILE, "", "");
                    play.waitFor(() -> play.expect(play.getByText("The file chosen is empty.")).toBeVisible());
                    play.expect(play.queryByText(TextMatch.containing(NO_UPLOAD))).toBeNull();
                })
                // A reader that cannot be written is not tried: refused as OK refuses it, and the
                // workbench stays shut
                .story("AReaderThatCannotBeWrittenIsNotTried", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openCall(play);
                    name(card, "delimited");
                    play.waitFor(() -> play.expect(card.getByLabelText("skip")).toBeVisible());
                    card.type(card.getByLabelText("skip"), "two");
                    final Spy alert = play.spy(ScreenHarness.ALERT_SPY);
                    play.click(card.getByRole("button", TRY));
                    play.waitFor(() -> play.expect("told the option is a whole number",
                            () -> String.valueOf(alert.getCalls()).contains("skip is a whole number: two"))
                            .toEqual(true));
                    play.expect(play.queryByRole("button", TextMatch.regex("close the workbench", "i"))).toBeNull();
                })
                // A record template a reader hands its records to: its kind named, and its fields
                // in group order
                .story("AReadersRecordTemplateIsShown", ShapeshifterNativeStories::render)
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
                            "A record match is handed the records of a reader's events dispatched"))).toBeVisible();
                })
                // Read-only, the kind cannot be changed nor a field listed, and the reader is shown
                // as it is when the document can be changed
                .story("ReadOnly", context -> render(context, true))
                .withPlay(play -> {
                    select(play, "line");
                    expectSummary(play, READ_SUMMARY);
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

    // The template's apply-templates card opened, its form scoped
    private static Play openDispatch(final Play play) {
        play.click(ShapeshifterEditorStories.cardLine(play, "apply-templates"));
        return ShapeshifterEditorStories.cardEditor(play);
    }

    // The template's call card opened, its form scoped
    private static Play openCall(final Play play) {
        play.click(ShapeshifterEditorStories.cardLine(play, "call"));
        return ShapeshifterEditorStories.cardEditor(play);
    }

    // The function or format the open call card names, typed in place of what it named
    private static void name(final Play card, final String function) {
        card.clear(card.getByLabelText(FUNCTION));
        card.type(card.getByLabelText(FUNCTION), function);
    }

    // The line template's call card opened on its reader, and the reader tried: the workbench open
    // on it, the mode its events are dispatched into named
    private static void tryLinesRead(final Play play) {
        select(play, "line");
        final Play card = openCall(play);
        play.waitFor(() -> play.expect(card.getByLabelText(ROUTE)).toHaveValue("people[*]"));
        play.click(card.getByRole("button", TRY));
        play.waitFor(() -> play.expect(play.getByText("json into mode people")).toBeVisible());
    }

    // The line template's reader made a Parquet one on its card, and tried: the workbench open on
    // it, asking for a file
    private static void tryParquetRead(final Play play) {
        select(play, "line");
        final Play card = openCall(play);
        play.waitFor(() -> play.expect(card.getByLabelText(ROUTE)).toBeVisible());
        name(card, "parquet");
        play.waitFor(() -> play.expect(card.getByRole("button", TRY)).toBeVisible());
        play.click(card.getByRole("button", TRY));
        play.waitFor(() -> play.expect(play.getByText("parquet into mode people")).toBeVisible());
        play.expect(play.getByText("Sample file")).toBeVisible();
    }

    // A sample pasted into the workbench's empty sample, and the field left
    private static void paste(final Play play, final String text) {
        play.click(play.getByLabelText(SAMPLE_REGION));
        play.waitFor(() -> play.expect(play.getByLabelText(SAMPLE_FIELD)).toHaveFocus());
        play.type(play.getByLabelText(SAMPLE_FIELD), Walkthrough.typed(text));
        play.keyboard("{Escape}");
    }

    // A template added to a mode from its own pane, and named
    private static void addToMode(final Play play, final String mode, final String name) {
        final String heading = "mode: " + mode;
        play.waitFor(() -> play.expect(play.getByText(heading, ".template-panel__mode-name")).toBeInTheDocument());
        play.click(play.getByText(heading, ".template-panel__mode-name"));
        play.waitFor(() -> play.expect(play.getByText(mode, ShapeshifterEditorStories.STRIP_NAME)).toBeVisible());
        play.click(Walkthrough.modeAddLink(play));
        Walkthrough.named(play, name);
    }

    // A template just named that is a record: the keyboard gone on into its empty body, and the
    // card dropped, its kind is a record and its fields as read
    private static void expectNewRecord(final Play play) {
        play.waitFor(() -> play.expect(play.getByLabelText(Walkthrough.ENTRY)).toHaveFocus());
        play.keyboard("{Escape}");
        play.waitFor(() -> play.expect(play.querySelector(".template-strip__match-kind"))
                .toHaveTextContent("record"));
        expectChip(play, "fields as read");
    }

    // The body's card summary reads the text
    private static void expectSummary(final Play play, final String text) {
        play.waitFor(() -> play.expect(play.getByText(TextMatch.containing(text), ".body-card__literal"))
                .toBeVisible());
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

    // The document, its line's reader a call to JSON whose events its dispatch selects (design 51
    // step 3b), and no record template yet in the mode they reach
    private static Widget renderCalled(final StoryContext context) {
        final String doc = "{\n"
                           + "  \"type\": \"" + ShapeshifterDoc.TYPE + "\","
                           + " \"uuid\": \"ss-strict-kv\", \"name\": \"Native\",\n"
                           + "  \"data\": " + ShapeshifterEditorStories.asJsonString(CALLED) + "\n"
                           + "}";
        return ShapeshifterEditorStories.renderOverriding(context, false, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(doc))
                .build());
    }

    // The document, its line's reader a delimited one written with options
    private static Widget renderDelimited(final StoryContext context) {
        final String project = PROJECT.replace("\"function\": \"json\"", "\"function\": \"delimited\"")
                .replace("\"route\": \"people[*]\"", "\"route\": \"rows[*]\", \"options\": {\"separator\": \" \","
                                                       + " \"header\": \"false\", \"quote\": \"'\"}");
        return ShapeshifterEditorStories.renderOverriding(context, false, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(doc(project)))
                .build());
    }

    // The document, a reader's trial answered with the trace given
    private static Widget renderTrial(final StoryContext context, final String trace) {
        return ShapeshifterEditorStories.renderOverriding(context, false, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(DOC))
                .post(Walkthrough.PREVIEW_PATH, RestReply.json(trace))
                .build());
    }

    // The document, a file's upload answered with the reply given and a reader's trial with the
    // trial's trace
    private static Widget renderFileTrial(final StoryContext context, final UploadReply upload,
                                          final UploadReply... more) {
        return renderFileTrial(context, TRIAL_TRACE, upload, more);
    }

    // The document, a file's uploads answered with the replies given, a reader's trial with the
    // trace given, and an upload replaced let go of
    private static Widget renderFileTrial(final StoryContext context, final String trace, final UploadReply upload,
                                          final UploadReply... more) {
        return ShapeshifterEditorStories.renderOverriding(context, false, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(DOC))
                .upload(upload, more)
                .post(Walkthrough.PREVIEW_PATH, RestReply.json(trace))
                .post(FORGET_PATH, RestReply.noContent())
                .build());
    }

    // The document, on a Stroom whose formats cannot be fetched
    private static Widget renderFormatsFailing(final StoryContext context) {
        return ShapeshifterEditorStories.renderOverriding(context, false, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(DOC))
                .get("/shapeshifter/v1/formats", RestReply.error(500, "the formats are elsewhere"))
                .build());
    }

    private static String doc(final String project) {
        return "{\n"
               + "  \"type\": \"" + ShapeshifterDoc.TYPE + "\","
               + " \"uuid\": \"ss-strict-kv\", \"name\": \"Native\",\n"
               + "  \"data\": " + ShapeshifterEditorStories.asJsonString(project) + "\n"
               + "}";
    }

    // The document, on a Stroom whose formats do not include json, which its reader names
    private static Widget renderWithoutJson(final StoryContext context) {
        return ShapeshifterEditorStories.renderOverriding(context, false, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(DOC))
                .get("/shapeshifter/v1/formats", RestReply.json("""
                        {"formats": [{"name": "xml", "takesRoute": true, "binary": false, "options": []}]}"""))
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
