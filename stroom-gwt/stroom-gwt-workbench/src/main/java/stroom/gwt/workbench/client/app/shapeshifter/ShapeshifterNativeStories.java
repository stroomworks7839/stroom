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

import java.util.Arrays;
import java.util.List;

/// A read, in the editor (design 50 step 4b; design 42 §9c's F1 and F2; design 51 steps 3e
/// and 4b1): the `read` card's form picks the format from those the server has and sets each
/// option it lists, and a read of a format this Stroom does not have is said and kept as it is
/// written. The templates the read's events are dispatched to are `path` matches, shown for what
/// they are and chosen in the workbench or on the match line as any other kind is, the route to
/// the records they take typed in the workbench.
public final class ShapeshifterNativeStories {

    private static final String TITLE = "App/Shapeshifter/ShapeshifterNative";
    private static final String KIND = "Match kind";
    // The strip's match line: its kind, and a regex's pattern on it
    private static final String LINE_KIND = "Kind of match";
    private static final String LINE_PATTERN = "Match pattern";
    // The line template's regex, as its chip shows it
    private static final String LINE_REGEX = "[^\\n]*\\n";
    // The line template's read, as its card's summary says what it reads
    private static final String READ_SUMMARY = "$0 → events";
    // The read card's format, and a path's route in the workbench
    private static final String FORMAT = "Format";
    private static final String ROUTE = "Route";
    private static final String TYPE = "Type";
    private static final String ANY_VALUE = "any plain value";
    private static final String NAMED = "no match, called by name";
    // The line template's reader, delimited, as its card's summary says what it reads
    private static final String DELIMITED_SUMMARY = "(header=false quote=' separator=";
    // The dispatch card's select and mode picker, and what it says beneath the mode where what is
    // dispatched and the mode disagree
    private static final String SELECT = "Select";
    private static final String MODE = "Mode";
    private static final String BYTES_NOTE = "matches bytes, and a reader's events hand the mode records";
    private static final String RECORDS_NOTE = "unless it is a reader's events, what is selected is handed to it as"
                                               + " a value";
    // What the read card says where a reader's options have no form to show them
    private static final String KEPT_NOTE = "its options are kept as written: header=false quote='";
    // The read card's way to try its reader, the sample's field, and what the trial's subject says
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
              {"id": 1, "parentId": 0, "templateId": "00000000-0000-0000-0000-000000000003", "templateName": "person",
               "matchIndex": 1, "depth": 0, "inputOffset": 12, "inputLength": 28, "contentOffset": -1,
               "contentLength": 0, "content": ""},
              {"id": 2, "parentId": 0, "templateId": "00000000-0000-0000-0000-000000000003", "templateName": "person",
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
             "attempts": [], "attemptsSeen": 0, "timings": [], "outputs": [], "instructions": [],
             "messages": [], "runNanos": 0}""".replace("INPUT", ShapeshifterEditorStories.asJsonString(PAYLOAD));
    // Ann's name as the trial's trace has it, and given an offset within her record, as a reader
    // whose fields are slices of its own image could give it
    private static final String ANNS_NAME =
            "{\"frameId\": 1, \"index\": 1, \"name\": \"name\", \"contentOffset\": -1, \"contentLength\": 0}";
    private static final String ANNS_NAME_AT =
            "{\"frameId\": 1, \"index\": 1, \"name\": \"name\", \"contentOffset\": 0, \"contentLength\": 3}";
    // The line's reader as the project a trial sends calls it, and dispatches its events into the
    // mode the line dispatches them into, whose own templates take them (design 51 step 4b1)
    private static final String TRIAL_SENT = """
            {"templates": [{"match": "source", "body": [
               {"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                         "name": "trial"}},
               {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "trial"}}]},
                                    "mode": "people", "dispatch": "strict"}}]},
             {"name": "line"},
             {"name": "person", "mode": "people", "match": {"path": "people[*]"}},
             {"name": "item"}]}""";

    // The person template's line in the trial, saying where it takes records
    private static final String PERSON_LINE = "person, at people[*]: its fields the labels it reads";
    // What a path's form says its fields are
    private static final String LABELS_READ = "Its fields are the labels its body reads";

    // Lines of bytes, each called as JSON and its events dispatched, whose people hand their items to
    // records
    private static final String PROJECT = """
            {
             "name": "native",
             "version": 5,
             "source": {"buffer-size": 20000, "ignore-errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
               "match": {"regex": {"pattern": "[^\\\\n]*\\\\n"}},
               "body": [{"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                  "name": "events"}},
                        {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]},
                                             "mode": "people"}}]},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "person", "mode": "people",
               "match": {"path": "people[*]"},
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"label": "items"}}]},
                                             "mode": "items"}}]},
              {"id": "00000000-0000-0000-0000-000000000004", "name": "item", "mode": "items", "match": "path",
               "body": [{"value-of": {"parts": [{"capture": {"label": "sku"}}]}}]}
             ]
            }""";

    // Lines of bytes, each called as JSON and its events dispatched into a mode no template is in
    // yet (design 51 step 3b), the path templates in another
    private static final String CALLED = """
            {
             "name": "native",
             "version": 5,
             "source": {"buffer-size": 20000, "ignore-errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
               "match": {"regex": {"pattern": "[^\\\\n]*\\\\n"}},
               "body": [{"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                  "name": "events"}},
                        {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]},
                                             "mode": "people"}}]},
              {"id": "00000000-0000-0000-0000-000000000004", "name": "item", "mode": "items", "match": "path",
               "body": [{"value-of": {"parts": [{"capture": {"label": "sku"}}]}}]}
             ]
            }""";

    // The same, with a byte template in the mode of people the author has yet to make a path
    private static final String LOOSE = PROJECT.replace(
            "{\"id\": \"00000000-0000-0000-0000-000000000004\"",
            "{\"id\": \"00000000-0000-0000-0000-000000000005\", \"name\": \"loose\", \"mode\": \"people\","
            + " \"match\": {\"regex\": {\"pattern\": \"x+\"}}, \"body\": []},\n"
            + "{\"id\": \"00000000-0000-0000-0000-000000000004\"");

    // The same, its line's reader a delimited one written with options: a separator of a space, a
    // false, and an option the format does not list
    private static final String DELIMITED = PROJECT.replace("\"format\": \"json\"",
            "\"format\": \"delimited\", \"options\": {\"separator\": \" \", \"header\": \"false\","
            + " \"quote\": \"'\"}");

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
                // A read, on its card (design 51 step 3e): the summary says what it reads,
                // and the card's form holds its format and no route, which is its templates' paths'
                // (step 4b1)
                .story("AReadShowsItsForm", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    expectSummary(play, READ_SUMMARY);
                    final Play card = openRead(play);
                    play.expect(card.getByLabelText(FORMAT)).toHaveValue("json");
                    play.waitFor(() -> play.expect(card.getByRole("button", TRY)).toBeVisible());
                    play.expect(card.queryByLabelText(ROUTE)).toBeNull();
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // The card's kind changed and changed back, and the format named again: the
                // reader's form is as it was left, as OK keeps it
                .story("AReadersFormStaysWhenItsKindComesBack", ShapeshifterNativeStories::renderDelimited)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    select(play, "line");
                    final Play card = openRead(play);
                    play.waitFor(() -> play.expect(card.getByLabelText("separator")).toHaveValue(" "));
                    ShapeshifterEditorStories.pickFromBox(play, screen, card.getByLabelText("Instruction"), "text");
                    play.waitFor(() -> play.expect(card.queryByLabelText("separator")).not().toBeVisible());
                    ShapeshifterEditorStories.pickFromBox(play, screen, card.getByLabelText("Instruction"), "read");
                    name(card, "delimited");
                    play.waitFor(() -> play.expect(card.getByLabelText("separator")).toHaveValue(" "));
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                })
                // A read naming a format this Stroom does not have has no form: nothing to try
                .story("AnUnknownFormatHasNothingToTry", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openRead(play);
                    play.waitFor(() -> play.expect(card.getByRole("button", TRY)).toBeVisible());
                    name(card, "avro");
                    play.waitFor(() -> play.expect(card.queryByRole("button", TRY)).toBeNull());
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                })
                // A read saved is as it was (OK)
                .story("AReadSavedIsAsItWas", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openRead(play);
                    play.waitFor(() -> play.expect(card.getByRole("button", TRY)).toBeVisible());
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, READ_SUMMARY);
                })
                // A format named is the reader the card saves
                .story("AFormatNamedIsTheReader", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openRead(play);
                    play.waitFor(() -> play.expect(card.getByRole("button", TRY)).toBeVisible());
                    name(card, "xml");
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, READ_SUMMARY);
                    play.click(ShapeshifterEditorStories.cardLine(play, "read"));
                    final Play again = ShapeshifterEditorStories.cardEditor(play);
                    play.waitFor(() -> play.expect(again.getByLabelText(FORMAT)).toHaveValue("xml"));
                    play.click(again.getByRole("button", StroomDom.button("Cancel")));
                })
                // Another format named takes the first format's options off with it
                .story("AnotherFormatNamedTakesTheOptionsOff", ShapeshifterNativeStories::renderDelimited)
                .withPlay(play -> {
                    select(play, "line");
                    expectSummary(play, DELIMITED_SUMMARY);
                    final Play card = openRead(play);
                    play.waitFor(() -> play.expect(card.getByLabelText("separator")).toBeVisible());
                    name(card, "json");
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    play.waitFor(() -> play.expect(play.queryByText(TextMatch.containing(DELIMITED_SUMMARY),
                            ".body-card__literal")).toBeNull());
                    expectSummary(play, READ_SUMMARY);
                })
                // A format of options asks for each, as its kind is: text, a whole number, true or
                // false
                .story("AReadersOptionsAreSet", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    select(play, "line");
                    final Play card = openRead(play);
                    name(card, "delimited");
                    play.waitFor(() -> play.expect(card.getByLabelText("separator")).toBeVisible());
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
                    final Play card = openRead(play);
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
                    final Play card = openRead(play);
                    play.waitFor(() -> play.expect(card.getByRole("button", TRY)).toBeVisible());
                    name(card, "xml");
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, READ_SUMMARY);
                })
                // A reader written with options opens with them in their fields, and is saved with
                // them as written: a separator of a space, a false, and an option the format does not
                // list
                .story("AWrittenReaderKeepsItsOptions", ShapeshifterNativeStories::renderDelimited)
                .withPlay(play -> {
                    select(play, "line");
                    expectSummary(play, DELIMITED_SUMMARY);
                    final Play card = openRead(play);
                    play.waitFor(() -> play.expect(card.getByLabelText("separator")).toHaveValue(" "));
                    play.expect(card.getByLabelText("header")).toHaveValue("false");
                    play.expect(card.getByLabelText("skip")).toHaveValue("");
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, DELIMITED_SUMMARY);
                    final Play again = openRead(play);
                    play.waitFor(() -> play.expect(again.getByLabelText("separator")).toHaveValue(" "));
                    play.expect(again.getByLabelText("header")).toHaveValue("false");
                })
                // A format named away from and back finds its fields as they were left
                .story("AFormatNamedBackKeepsItsFields", ShapeshifterNativeStories::renderDelimited)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openRead(play);
                    play.waitFor(() -> play.expect(card.getByLabelText("separator")).toHaveValue(" "));
                    card.type(card.getByLabelText("skip"), "3");
                    name(card, "xml");
                    play.waitFor(() -> play.expect(card.queryByLabelText("skip")).toBeNull());
                    name(card, "delimited");
                    play.waitFor(() -> play.expect(card.getByLabelText("skip")).toHaveValue("3"));
                    play.expect(card.getByLabelText("separator")).toHaveValue(" ");
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                })
                // The formats not fetched: said, and a read kept as it is written
                .story("AFailedFetchIsSaid", ShapeshifterNativeStories::renderFormatsFailing)
                .withPlay(play -> {
                    final Spy alert = play.spy(ScreenHarness.ALERT_SPY);
                    select(play, "line");
                    final Play card = openRead(play);
                    play.waitFor(() -> play.expect("told the formats could not be fetched",
                            () -> String.valueOf(alert.getCalls()).contains("could not be fetched"))
                            .toEqual(true));
                    play.expect(card.queryByLabelText("separator")).toBeNull();
                    play.expect(card.getByText(TextMatch.containing(KEPT_NOTE))).toBeVisible();
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, DELIMITED_SUMMARY);
                })
                // A read of a format this Stroom does not have has no form to say what it takes, and
                // is kept as it is written when the card is saved
                .story("AnUnknownFormatIsKept", ShapeshifterNativeStories::renderWithoutDelimited)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openRead(play);
                    play.expect(card.getByLabelText(FORMAT)).toHaveValue("delimited");
                    play.expect(card.queryByLabelText("separator")).toBeNull();
                    play.expect(card.queryByRole("button", TRY)).toBeNull();
                    // Its options have no form, so they are said to be kept, and are
                    play.waitFor(() -> play.expect(card.getByText(TextMatch.containing(KEPT_NOTE))).toBeVisible());
                    play.click(card.getByRole("button", StroomDom.button("OK")));
                    ShapeshifterEditorStories.expectNoCardOpen(play);
                    expectSummary(play, DELIMITED_SUMMARY);
                })
                // A format this Stroom has shows its form, and says nothing is kept unseen
                .story("AKnownFormatKeepsNothingUnseen", ShapeshifterNativeStories::renderDelimited)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openRead(play);
                    play.waitFor(() -> play.expect(card.getByLabelText("separator")).toHaveValue(" "));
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
                // Something other than a reader's events dispatched into a mode of path templates is
                // said beneath the mode as it is typed; the events selected again, the note goes
                .story("NoReadersEventsIntoPathTemplatesIsSaid", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openDispatch(play);
                    play.expect(card.getByLabelText(SELECT)).toHaveValue("events");
                    card.clear(card.getByLabelText(SELECT));
                    card.type(card.getByLabelText(SELECT), "$0");
                    play.waitFor(() -> play.expect(card.getByText(TextMatch.containing(
                            "Mode 'people' holds path template 'person': " + RECORDS_NOTE))).toBeVisible());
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
                            "Mode 'items' holds path template 'item': " + RECORDS_NOTE))).toBeVisible());
                    play.click(card.getByRole("button", StroomDom.button("Cancel")));
                })
                // A new template in a mode only a reader's events reach is a path, which is what
                // takes the records the reader hands it, before any card has asked for the formats,
                // a read being a reader's whatever they are (design 55 Q8); with no pattern to type, Enter on
                // its name goes on into its empty body. No path in the mode names a route, so it is
                // at the root
                .story("ANewTemplateInAModeAReadReachesIsAPath", ShapeshifterNativeStories::renderCalled)
                .withPlay(play -> {
                    addToMode(play, "people", "row");
                    expectNewPath(play, "what is dispatched");
                })
                // A new template in a mode that holds a path template, which no reader's events
                // reach, is a path too: a template there that matched bytes would be refused
                .story("ANewTemplateBesideAPathIsAPath", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    addToMode(play, "items", "row");
                    expectNewPath(play, "what is dispatched");
                })
                // A new path is at the route the mode's paths pick, the first where they pick several
                .story("ANewPathIsAtItsModesRoute", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    addToMode(play, "people", "row");
                    expectNewPath(play, "at people[*]");
                })
                // And one in a mode no reader's events reach is a regex, as it always was
                .story("ANewTemplateInAByteModeIsARegex", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    addToMode(play, "lines", "row");
                    play.waitFor(() -> play.expect(play.getByLabelText(LINE_PATTERN)).toHaveFocus());
                    play.expect(play.querySelector(".template-strip__match-kind")).toHaveTextContent("regex");
                })
                // The reader tried on a sample pasted for it (design 50 step 4d, design 51 step 4b1):
                // the workbench opens on the reader, where its records are and the templates of the
                // mode its events are dispatched into on the left, which the trial runs; the records
                // they take are marked where they lie and listed with the fields the templates read.
                // Closed, the card is still open behind it, as it was left
                .story("AReaderIsTriedOnAPastedSample", context -> renderTrial(context, TRIAL_TRACE))
                .withPlay(play -> {
                    final Spy requests = play.spy(ScreenHarness.REQUEST_SPY);
                    tryLinesRead(play);
                    play.expect(play.getByText(TextMatch.containing("json, its records at people[*]"))).toBeVisible();
                    play.expect(play.getByText(PERSON_LINE)).toBeVisible();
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
                    play.waitFor(() -> play.expect(card.getByLabelText(FORMAT)).toHaveValue("json"));
                    play.expect(card.getByRole("button", TRY)).toBeVisible();
                })
                // A reader whose events nothing dispatches, its name changed on the card, is tried
                // as one dispatched nowhere yet: no mode is named, and no mode's templates listed
                .story("AReaderNotDispatchedIsTriedAsSuch", context -> renderTrial(context, TRIAL_TRACE))
                .withPlay(play -> {
                    select(play, "line");
                    final Play card = openRead(play);
                    play.waitFor(() -> play.expect(card.getByRole("button", TRY)).toBeVisible());
                    card.clear(card.getByLabelText("Name"));
                    card.type(card.getByLabelText("Name"), "rows");
                    play.click(card.getByRole("button", TRY));
                    play.waitFor(() -> play.expect(play.getByText("json, its events not dispatched yet"))
                            .toBeVisible());
                    play.expect(play.getByText(TextMatch.containing("Nothing dispatches 'rows' yet"))).toBeVisible();
                    play.expect(play.queryByText(PERSON_LINE)).toBeNull();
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
                // A reader the format refuses, the route of its mode's paths here, is said where the
                // records would be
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
                // A file the server no longer holds is said as the sample's fault, not the reader's,
                // and as nothing read, though the project compiled (design 59 E8)
                .story("AFileNoLongerHeldIsSaid", context -> renderFileTrial(context, """
                        {"compiled": true, "sampleRead": false, "input": "", "frames": [], "groups": [],
                         "attempts": [], "messages": [{"severity": "FATAL", "frameId": -1, "text":
                         "The sample could not be read: the file chosen is no longer held: choose it again"}]}""",
                        UploadReply.success("res-1", PARQUET_FILE)))
                .withPlay(play -> {
                    tryParquetRead(play);
                    play.upload(play.querySelector(StroomDom.FILE_INPUT), PARQUET_FILE, PAYLOAD, "");
                    play.waitFor(() -> play.expect(play.getByText(TextMatch.regex(
                            "^The sample could not be read: the file chosen is no longer held"))).toBeVisible());
                    play.expect(play.queryByText(TextMatch.regex("^No records$"))).toBeNull();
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
                    final Play card = openRead(play);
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
                // A path template a reader hands its records to: its kind named, and its route
                .story("AReadersPathTemplateIsShown", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    select(play, "person");
                    expectChip(play, "at people[*]");
                    openWorkbench(play);
                    play.expect(play.getByLabelText(KIND)).toHaveValue("path");
                    play.expect(play.getByLabelText(KIND)).toBeEnabled();
                    play.expect(play.getByLabelText(ROUTE)).toHaveValue("people[*]");
                    play.expect(play.getByText(TextMatch.containing(LABELS_READ))).toBeVisible();
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A path handed values, at what is handed it: named and said
                .story("APathAtTheRootIsShown", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "item");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("path");
                    play.expect(play.getByLabelText(KIND)).toBeEnabled();
                    play.expect(play.getByLabelText(ROUTE)).toHaveValue("");
                    play.expect(play.getByText(TextMatch.containing("a list's elements each at the root")))
                            .toBeVisible();
                    ShapeshifterEditorStories.expectNoProblems(play);
                })
                // A format is no kind of match: the workbench's picker offers none (design 50 2d)
                .story("AFormatIsNoKindOfMatch", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    open(play, "line");
                    play.click(play.getByLabelText(KIND));
                    play.waitFor(() -> play.expect(screen.getByRole("option", "path")).toBeInTheDocument());
                    play.expect(screen.queryByRole("option", "json")).toBeNull();
                    play.keyboard("{Escape}");
                })
                // Moving through another kind loses nothing for the session: a regex through path
                .story("AMoveThroughAnotherKindLosesNothing", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "line");
                    choose(play, "path");
                    choose(play, "regex");
                    closeWorkbench(play);
                    play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_CHIP))
                            .toHaveTextContent(TextMatch.containing(LINE_REGEX));
                })
                // A value is chosen in the workbench, and says what it takes (design 51 M19)
                .story("AValueIsChosenInTheWorkbench", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "item");
                    choose(play, "value");
                    play.expect(play.getByText(TextMatch.containing("A plain value dispatched"))).toBeVisible();
                    closeWorkbench(play);
                    expectChip(play, "any plain value");
                })
                // A value of one type is chosen in its form, and put back to any (design 51 M19)
                .story("AValueOfOneTypeIsChosenAndPutBackToAny", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    open(play, "item");
                    choose(play, "value");
                    play.waitFor(() -> play.expect(play.getByLabelText(TYPE)).toHaveValue(ANY_VALUE));
                    ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText(TYPE), "integer");
                    play.waitFor(() -> play.expect(play.getByLabelText(TYPE)).toHaveValue("integer"));
                    play.expect(play.getByRole("button", "Save")).not().toHaveAttribute("aria-disabled");
                    closeWorkbench(play);
                    expectChip(play, "a value of type integer");
                    openWorkbench(play);
                    play.waitFor(() -> play.expect(play.getByLabelText(TYPE)).toHaveValue("integer"));
                    ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText(TYPE), ANY_VALUE);
                    play.waitFor(() -> play.expect(play.getByLabelText(TYPE)).toHaveValue(ANY_VALUE));
                    closeWorkbench(play);
                    expectChip(play, "any plain value");
                })
                // A value of one type is shown as it is, and cannot be changed, read-only
                .story("AValueOfOneTypeReadOnly", context -> renderTyped(context, true))
                .withPlay(play -> {
                    open(play, "item");
                    play.waitFor(() -> play.expect(play.getByLabelText(KIND)).toHaveValue("value"));
                    play.expect(play.getByLabelText(TYPE)).toHaveValue("date");
                    play.expect(play.getByLabelText(TYPE)).toBeDisabled();
                    play.expect(play.getByLabelText(KIND)).toBeDisabled();
                })
                // Named is no match at all: the picker offers it last, set apart under a rule, and
                // chosen it says what it is (design 51 M11)
                .story("NamedIsSetApartAtTheFootOfTheKinds", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    open(play, "item");
                    play.click(play.getByLabelText(KIND));
                    play.waitFor(() -> play.expect(screen.querySelector(".match-editor__apart")).toBeVisible());
                    // Each kind is rendered, so each is one item's content
                    play.expect(screen.querySelectorAll(".selection-item-cell__content").textContents())
                            .toEqual(Arrays.asList("regex", "pattern tree", "framed sequence", "delimiter", "path",
                                    "value", "source", "all", NAMED));
                    play.expect(screen.querySelectorAll(".match-editor__apart").textContents())
                            .toEqual(List.of(NAMED));
                    play.click(screen.findByText(NAMED, ShapeshifterEditorStories.SELECTION_ITEM));
                    play.waitFor(() -> play.expect(play.getByLabelText(KIND)).toHaveValue(NAMED));
                    play.expect(play.getByText(TextMatch.containing("No match: invoked by name only")))
                            .toBeVisible();
                    closeWorkbench(play);
                    expectChip(play, "named");
                })
                // A path is its kind alone on the line, so choosing it takes it; the regex would go,
                // so it is asked about first
                .story("APathIsChosenOnTheMatchLine", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    openLine(play, "line");
                    ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText(LINE_KIND), "path");
                    play.click(confirmation(play, screen, "Make the match a path").getByRole("button",
                            StroomDom.button("OK")));
                    play.waitFor(() -> play.expect(play.querySelector(".template-strip__match-kind"))
                            .toHaveTextContent("path"));
                    expectChip(play, "what is dispatched");
                })
                // Path chosen from the keyboard: the question takes the keyboard from the list, on
                // Cancel as a dialog puts it, so Enter answers it rather than reopening the list
                // behind it. Refused, the line closes on the match as it was, with the keyboard on
                // it.
                .story("APathChosenByKeyboardIsAnsweredByKeyboard", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    openLine(play, "line");
                    pathByKeyboard(play, screen);
                    final Play question = confirmation(play, screen, "Make the match a path");
                    play.waitFor(() -> play.expect(question.getByRole("button", StroomDom.button("Cancel")))
                            .toHaveFocus());
                    play.keyboard("{Enter}");
                    play.waitFor(() -> play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_OPEN))
                            .toHaveFocus());
                    expectChip(play, LINE_REGEX);
                    play.expect(play.spy(ScreenHarness.CONFIRM_SPY)).toHaveBeenCalledTimes(1);
                })
                // Path chosen from the keyboard where nothing is asked: taken as Enter takes the
                // other kinds, so in a template whose body is empty the keyboard goes on into it
                .story("APathChosenByKeyboardGoesOnIntoAnEmptyBody", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    select(play, "item");
                    Walkthrough.addMode(play, "parts");
                    play.click(Walkthrough.modeAddLink(play));
                    Walkthrough.named(play, "part");
                    play.waitFor(() -> play.expect(play.getByLabelText(LINE_PATTERN)).toHaveFocus());
                    pathByKeyboard(play, screen);
                    play.waitFor(() -> play.expect(play.getByLabelText(Walkthrough.ENTRY)).toHaveFocus());
                    play.expect(play.spy(ScreenHarness.CONFIRM_SPY)).not().toHaveBeenCalled();
                    play.keyboard("{Escape}");
                    play.waitFor(() -> play.expect(play.querySelector(".template-strip__match-kind"))
                            .toHaveTextContent("path"));
                })
                // Path refused at the question: with no field to put right, the line closes on the
                // match as it was, and is not asked about again
                .story("APathRefusedAtTheQuestionLeavesTheMatch", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    openLine(play, "line");
                    ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText(LINE_KIND), "path");
                    play.click(confirmation(play, screen, "Make the match a path").getByRole("button",
                            StroomDom.button("Cancel")));
                    play.waitFor(() -> play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_OPEN))
                            .toHaveFocus());
                    expectChip(play, LINE_REGEX);
                    play.expect(play.spy(ScreenHarness.CONFIRM_SPY)).toHaveBeenCalledTimes(1);
                })
                // A template made a path on the line joins its mode's route, as a new one does: a
                // path at the root beside the others would hold theirs, which the compile refuses
                .story("APathMadeOnTheLineJoinsItsModesRoute", ShapeshifterNativeStories::renderLoose)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    openLine(play, "loose");
                    ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText(LINE_KIND), "path");
                    play.click(confirmation(play, screen, "Make the match a path").getByRole("button",
                            StroomDom.button("OK")));
                    play.waitFor(() -> play.expect(play.querySelector(".template-strip__match-kind"))
                            .toHaveTextContent("path"));
                    expectChip(play, "at people[*]");
                })
                // And made a path in the workbench, the same
                .story("APathMadeInTheWorkbenchJoinsItsModesRoute", ShapeshifterNativeStories::renderLoose)
                .withPlay(play -> {
                    open(play, "loose");
                    choose(play, "path");
                    play.expect(play.getByLabelText(ROUTE)).toHaveValue("people[*]");
                    closeWorkbench(play);
                    expectChip(play, "at people[*]");
                })
                // A route typed in the workbench is the path's as it is left
                .story("ARouteIsTyped", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    typeRoute(play, "staff[*]");
                    closeWorkbench(play);
                    expectChip(play, "at staff[*]");
                })
                // A route cleared is what is dispatched itself
                .story("ARouteClearedIsTheRoot", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    typeRoute(play, "");
                    closeWorkbench(play);
                    expectChip(play, "what is dispatched");
                })
                // Text that is no route is refused where it is typed, saying why, and the path is
                // as it was
                .story("ARouteThatIsNoRouteIsRefused", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    typeRoute(play, "$.people");
                    play.waitFor(() -> play.expect(play.getByText(TextMatch.containing("a route has no '$'")))
                            .toBeVisible());
                    closeWorkbench(play);
                    expectChip(play, "at people[*]");
                })
                // A path match has nothing in a sample to try: it is handed records or values
                .story("APathMatchHasNothingToTry", ShapeshifterNativeStories::renderWithSample)
                .withPlay(play -> {
                    open(play, "person");
                    play.expect(play.getByText(TextMatch.regex(
                            "A path match is handed the records of a reader's events dispatched"))).toBeVisible();
                })
                // Read-only, neither the kind nor the route can be changed, and the reader is shown
                // as it is when the document can be changed
                .story("ReadOnly", context -> render(context, true))
                .withPlay(play -> {
                    select(play, "line");
                    expectSummary(play, READ_SUMMARY);
                    open(play, "person");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("path");
                    play.expect(play.getByLabelText(KIND)).toBeDisabled();
                    play.expect(play.getByLabelText(ROUTE)).toHaveValue("people[*]");
                    play.expect(play.getByLabelText(ROUTE)).toBeDisabled();
                    closeWorkbench(play);
                    open(play, "item");
                    play.expect(play.getByLabelText(KIND)).toHaveValue("path");
                    play.expect(play.getByLabelText(KIND)).toBeDisabled();
                    play.expect(play.getByLabelText(ROUTE)).toBeDisabled();
                });
    }

    // The template's apply-templates card opened, its form scoped
    private static Play openDispatch(final Play play) {
        play.click(ShapeshifterEditorStories.cardLine(play, "apply-templates"));
        return ShapeshifterEditorStories.cardEditor(play);
    }

    // The template's read card opened, its form scoped
    private static Play openRead(final Play play) {
        play.click(ShapeshifterEditorStories.cardLine(play, "read"));
        return ShapeshifterEditorStories.cardEditor(play);
    }

    // The format the open read card names, typed in place of what it named
    private static void name(final Play card, final String format) {
        card.clear(card.getByLabelText(FORMAT));
        card.type(card.getByLabelText(FORMAT), format);
    }

    // The line template's read card opened on its reader, and the reader tried: the workbench open
    // on it, the mode its events are dispatched into named
    private static void tryLinesRead(final Play play) {
        select(play, "line");
        final Play card = openRead(play);
        play.waitFor(() -> play.expect(card.getByRole("button", TRY)).toBeVisible());
        play.click(card.getByRole("button", TRY));
        play.waitFor(() -> play.expect(play.getByText("json into mode people")).toBeVisible());
    }

    // The line template's reader made a Parquet one on its card, and tried: the workbench open on
    // it, asking for a file
    private static void tryParquetRead(final Play play) {
        select(play, "line");
        final Play card = openRead(play);
        play.waitFor(() -> play.expect(card.getByRole("button", TRY)).toBeVisible());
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

    // A template just named that is a path: the keyboard gone on into its empty body, and the card
    // dropped, its kind is a path and its chip says where it is
    private static void expectNewPath(final Play play, final String where) {
        play.waitFor(() -> play.expect(play.getByLabelText(Walkthrough.ENTRY)).toHaveFocus());
        play.keyboard("{Escape}");
        play.waitFor(() -> play.expect(play.querySelector(".template-strip__match-kind"))
                .toHaveTextContent("path"));
        expectChip(play, where);
    }

    // A route typed over the path's in the workbench, as a person replaces it, its text selected
    // and typed over so that no empty route is left between, and the box left
    private static void typeRoute(final Play play, final String route) {
        play.click(play.getByLabelText(ROUTE));
        play.waitFor(() -> play.expect(play.getByLabelText(ROUTE)).toHaveFocus());
        play.keyboard("{Control>}a{/Control}" + (route.isEmpty() ? "{Delete}" : Walkthrough.typed(route)));
        play.keyboard("{Tab}");
    }

    // The body's card summary reads the text
    private static void expectSummary(final Play play, final String text) {
        play.waitFor(() -> play.expect(play.getByText(TextMatch.containing(text), ".body-card__literal"))
                .toBeVisible());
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

    // Path chosen on the open line from the keyboard alone: back from the field to the kind box,
    // its list opened at its last option, which is path, and Enter once the list has the keyboard
    private static void pathByKeyboard(final Play play, final Play screen) {
        play.keyboard("{Shift>}{Tab}{/Shift}");
        play.waitFor(() -> play.expect(play.getByLabelText(LINE_KIND)).toHaveFocus());
        play.keyboard("{End}");
        play.waitFor(() -> play.expect(screen.getByRole("option", "path")).toBeInTheDocument());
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

    // The document, its line's reader a read with JSON whose events its dispatch selects (design 51
    // step 3b), and no path template yet in the mode they reach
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

    // The document, a byte template among the paths of its mode of people
    private static Widget renderLoose(final StoryContext context) {
        return ShapeshifterEditorStories.renderOverriding(context, false, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(doc(LOOSE)))
                .build());
    }

    // The document, its line's reader a delimited one written with options
    private static Widget renderDelimited(final StoryContext context) {
        return ShapeshifterEditorStories.renderOverriding(context, false, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(doc(DELIMITED)))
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

    // The document, its line's reader a delimited one written with options, on a Stroom whose
    // formats cannot be fetched
    private static Widget renderFormatsFailing(final StoryContext context) {
        return ShapeshifterEditorStories.renderOverriding(context, false, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(doc(DELIMITED)))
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

    // The document, its line's reader a delimited one written with options, on a Stroom whose
    // formats do not include delimited
    private static Widget renderWithoutDelimited(final StoryContext context) {
        return ShapeshifterEditorStories.renderOverriding(context, false, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(doc(DELIMITED)))
                .get("/shapeshifter/v1/formats", RestReply.json("""
                        {"formats": [{"name": "xml", "takesRoute": true, "binary": false, "options": []}]}"""))
                .build());
    }

    private static Widget render(final StoryContext context, final boolean readOnly) {
        return ShapeshifterEditorStories.renderOverriding(context, readOnly, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(DOC))
                .build());
    }

    // The document, its item a value of one type
    private static Widget renderTyped(final StoryContext context, final boolean readOnly) {
        final String typed = PROJECT.replace("\"name\": \"item\", \"mode\": \"items\", \"match\": \"path\"",
                "\"name\": \"item\", \"mode\": \"items\", \"match\": {\"value\": {\"type\": \"date\"}}");
        final String doc = "{\n"
                           + "  \"type\": \"" + ShapeshifterDoc.TYPE + "\","
                           + " \"uuid\": \"ss-strict-kv\", \"name\": \"Native\",\n"
                           + "  \"data\": " + ShapeshifterEditorStories.asJsonString(typed) + "\n"
                           + "}";
        return ShapeshifterEditorStories.renderOverriding(context, readOnly, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(doc))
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
