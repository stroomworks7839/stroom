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
import stroom.gwt.workbench.framework.client.play.Query;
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
    // The strip's match line: its kind, and a json match's route on it
    private static final String LINE_KIND = "Kind of match";
    private static final String LINE_ROUTE = "Match route";
    // A mark the sample page draws
    private static final String SAMPLE_MARK = ".sample__read .mark";
    // A place the sample page marks as tried with no match
    private static final String SAMPLE_TRIED = ".sample__read .mark--tried";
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

    // The project with the line template's regex replaced by a parquet match
    private static final String PARQUET_PROJECT = PROJECT.replaceFirst("\\{\"regex\": \\{[^}]*\\}\\}",
            "{\"parquet\": {\"select\": \"orders[*]\", \"fields\": [\"sku\"]}}");

    // The project with the line template's regex replaced by an xml match
    private static final String XML_PROJECT = PROJECT.replaceFirst("\\{\"regex\": \\{[^}]*\\}\\}",
            "{\"xml\": {\"select\": \"EventData.Data[*]\", \"fields\": [\"@Name\"]}}");

    // Two Windows events, three Data elements, each a record the line template's xml route reaches
    private static final String XML_SAMPLE = "<Event><EventData><Data Name=\"User\">ann</Data>"
                                             + "<Data Name=\"Host\">web1</Data></EventData></Event>\n"
                                             + "<Event><EventData><Data Name=\"User\">bob</Data></EventData></Event>\n";

    // A sample the XML reader cannot read past its second record: an EventData not closed
    private static final String XML_BROKEN = "<Event><EventData><Data Name=\"User\">ann</Data></EventData></Event>\n"
                                             + "<Event><EventData><Data Name=\"User\">bob</Data></Event>\n";

    private static final String XML_BROKEN_SAID = "Template 'line' could not read a record: the XML cannot be read "
                                                  + "at byte 119 of its content (line 2, character 53 of the line): "
                                                  + "Unexpected close tag </Event>; expected </EventData>.";

    // ShapeshifterResource.preview() of the line template's xml trial over XML_SAMPLE, as the
    // server answers it (design 42 3f): each record a frame placed where it lies, its content its
    // own bytes and so a slice of the sample, its @Name a group with no place
    private static final String XML_TRIAL = """
            {
              "compiled": true, "sampleRead": true,
              "input": INPUT,
              "output": "",
              "frames": [
                {"id": 1, "parentId": 0, "templateId": "00000000-0000-0000-0000-000000000002",
                 "templateName": "line", "matchIndex": 1, "depth": 0,
                 "inputOffset": 18, "inputLength": 28, "contentOffset": 18, "contentLength": 28},
                {"id": 2, "parentId": 0, "templateId": "00000000-0000-0000-0000-000000000002",
                 "templateName": "line", "matchIndex": 2, "depth": 0,
                 "inputOffset": 46, "inputLength": 29, "contentOffset": 46, "contentLength": 29},
                {"id": 3, "parentId": 0, "templateId": "00000000-0000-0000-0000-000000000002",
                 "templateName": "line", "matchIndex": 3, "depth": 0,
                 "inputOffset": 114, "inputLength": 28, "contentOffset": 114, "contentLength": 28}
              ],
              "captures": [],
              "groups": [
                {"frameId": 1, "index": 0, "contentOffset": 0, "contentLength": 28},
                {"frameId": 1, "index": 1, "name": "@Name", "contentOffset": -1, "contentLength": 0},
                {"frameId": 2, "index": 0, "contentOffset": 0, "contentLength": 29},
                {"frameId": 2, "index": 1, "name": "@Name", "contentOffset": -1, "contentLength": 0},
                {"frameId": 3, "index": 0, "contentOffset": 0, "contentLength": 28},
                {"frameId": 3, "index": 1, "name": "@Name", "contentOffset": -1, "contentLength": 0}
              ],
              "attempts": [
                {"parentFrameId": 0, "templateId": "00000000-0000-0000-0000-000000000002", "matched": true,
                 "inputOffset": 18, "contentOffset": 18, "nanos": 0},
                {"parentFrameId": 0, "templateId": "00000000-0000-0000-0000-000000000002", "matched": true,
                 "inputOffset": 46, "contentOffset": 46, "nanos": 0},
                {"parentFrameId": 0, "templateId": "00000000-0000-0000-0000-000000000002", "matched": true,
                 "inputOffset": 114, "contentOffset": 114, "nanos": 0}
              ],
              "messages": [],
              "guards": [], "instructions": [], "outputs": [], "timings": [],
              "attemptsSeen": 3, "runNanos": 1000
            }""".replace("INPUT", ShapeshifterEditorStories.asJsonString(XML_SAMPLE));

    // The same over XML_BROKEN, as the server answers it: two records read, then the reader's
    // fault, fatal, tried where it stopped
    private static final String XML_BROKEN_TRIAL = """
            {
              "compiled": true, "sampleRead": true,
              "input": INPUT,
              "output": "",
              "frames": [
                {"id": 1, "parentId": 0, "templateId": "00000000-0000-0000-0000-000000000002",
                 "templateName": "line", "matchIndex": 1, "depth": 0,
                 "inputOffset": 18, "inputLength": 28, "contentOffset": 18, "contentLength": 28},
                {"id": 2, "parentId": 0, "templateId": "00000000-0000-0000-0000-000000000002",
                 "templateName": "line", "matchIndex": 2, "depth": 0,
                 "inputOffset": 85, "inputLength": 28, "contentOffset": 85, "contentLength": 28}
              ],
              "captures": [],
              "groups": [
                {"frameId": 1, "index": 0, "contentOffset": 0, "contentLength": 28},
                {"frameId": 1, "index": 1, "name": "@Name", "contentOffset": -1, "contentLength": 0},
                {"frameId": 2, "index": 0, "contentOffset": 0, "contentLength": 28},
                {"frameId": 2, "index": 1, "name": "@Name", "contentOffset": -1, "contentLength": 0}
              ],
              "attempts": [
                {"parentFrameId": 0, "templateId": "00000000-0000-0000-0000-000000000002", "matched": true,
                 "inputOffset": 18, "contentOffset": 18, "nanos": 0},
                {"parentFrameId": 0, "templateId": "00000000-0000-0000-0000-000000000002", "matched": true,
                 "inputOffset": 85, "contentOffset": 85, "nanos": 0},
                {"parentFrameId": 0, "templateId": "00000000-0000-0000-0000-000000000002", "matched": false,
                 "inputOffset": 119, "contentOffset": 119, "nanos": 0}
              ],
              "messages": [{"severity": "FATAL", "text": MESSAGE, "frameId": 0}],
              "guards": [], "instructions": [], "outputs": [], "timings": [],
              "attemptsSeen": 3, "runNanos": 1000
            }""".replace("INPUT", ShapeshifterEditorStories.asJsonString(XML_BROKEN))
            .replace("MESSAGE", ShapeshifterEditorStories.asJsonString(XML_BROKEN_SAID));

    private static final String DOC = "{\n"
                                      + "  \"type\": \"" + ShapeshifterDoc.TYPE + "\","
                                      + " \"uuid\": \"ss-strict-kv\", \"name\": \"Native\",\n"
                                      + "  \"data\": " + ShapeshifterEditorStories.asJsonString(PROJECT) + "\n"
                                      + "}";

    // A sample of people, each a record the person template's route reaches
    private static final String PEOPLE = "{\"people\": [{\"name\": \"Ann\", \"items\": []},\n"
                                         + "            {\"name\": \"Bob\"}]}";

    // A sample the JSON reader cannot read past its first record
    private static final String BROKEN = "{\"people\": [{\"name\": \"Ann\"}, {\"name\": ]}";

    // ShapeshifterResource.preview() of the person template's trial over PEOPLE, as the server
    // answers it: each record a frame placed where it lies in the input (inputOffset), its
    // content the reader's image and so no slice of the sample (contentOffset -1), its fields
    // groups with no place
    private static final String PEOPLE_TRIAL = """
            {
              "compiled": true, "sampleRead": true,
              "input": "{\\"people\\": [{\\"name\\": \\"Ann\\", \\"items\\": []},\\n\
                        {\\"name\\": \\"Bob\\"}]}",
              "output": "",
              "frames": [
                {"id": 1, "parentId": 0, "templateId": "00000000-0000-0000-0000-000000000003",
                 "templateName": "person", "matchIndex": 1, "depth": 0,
                 "inputOffset": 12, "inputLength": 28, "contentOffset": -1, "contentLength": 0, "content": ""},
                {"id": 2, "parentId": 0, "templateId": "00000000-0000-0000-0000-000000000003",
                 "templateName": "person", "matchIndex": 2, "depth": 0,
                 "inputOffset": 54, "inputLength": 15, "contentOffset": -1, "contentLength": 0, "content": ""}
              ],
              "captures": [],
              "groups": [
                {"frameId": 1, "index": 0, "contentOffset": -1, "contentLength": 0},
                {"frameId": 1, "index": 1, "name": "name", "contentOffset": -1, "contentLength": 0},
                {"frameId": 1, "index": 2, "name": "items", "contentOffset": -1, "contentLength": 0},
                {"frameId": 2, "index": 0, "contentOffset": -1, "contentLength": 0},
                {"frameId": 2, "index": 1, "name": "name", "contentOffset": -1, "contentLength": 0},
                {"frameId": 2, "index": 2, "name": "items", "contentOffset": -1, "contentLength": 0}
              ],
              "attempts": [
                {"parentFrameId": 0, "templateId": "00000000-0000-0000-0000-000000000003", "matched": true,
                 "inputOffset": 12, "contentOffset": 12, "nanos": 0},
                {"parentFrameId": 0, "templateId": "00000000-0000-0000-0000-000000000003", "matched": true,
                 "inputOffset": 54, "contentOffset": 54, "nanos": 0}
              ],
              "guards": [], "instructions": [], "outputs": [], "messages": [], "timings": [],
              "attemptsSeen": 2, "runNanos": 1000
            }""";

    // The same over BROKEN, as the server answers it: the first record read, then the reader's
    // fault, fatal, tried where it stopped
    private static final String BROKEN_TRIAL = """
            {
              "compiled": true, "sampleRead": true,
              "input": "{\\"people\\": [{\\"name\\": \\"Ann\\"}, {\\"name\\": ]}",
              "output": "",
              "frames": [
                {"id": 1, "parentId": 0, "templateId": "00000000-0000-0000-0000-000000000003",
                 "templateName": "person", "matchIndex": 1, "depth": 0,
                 "inputOffset": 12, "inputLength": 15, "contentOffset": -1, "contentLength": 0, "content": ""}
              ],
              "captures": [],
              "groups": [
                {"frameId": 1, "index": 0, "contentOffset": -1, "contentLength": 0},
                {"frameId": 1, "index": 1, "name": "name", "contentOffset": -1, "contentLength": 0},
                {"frameId": 1, "index": 2, "name": "items", "contentOffset": -1, "contentLength": 0}
              ],
              "attempts": [
                {"parentFrameId": 0, "templateId": "00000000-0000-0000-0000-000000000003", "matched": true,
                 "inputOffset": 12, "contentOffset": 12, "nanos": 0},
                {"parentFrameId": 0, "templateId": "00000000-0000-0000-0000-000000000003", "matched": false,
                 "inputOffset": 38, "contentOffset": 38, "nanos": 0}
              ],
              "guards": [], "instructions": [], "outputs": [], "timings": [],
              "messages": [{"severity": "FATAL", "frameId": 0,
                "text": "Template 'person' could not read a record: the JSON cannot be read at byte 38 \
            of its content (line 1, byte 38 of the line): Unexpected character (']' (code 93)): \
            expected a valid value"}],
              "attemptsSeen": 2, "runNanos": 1000
            }""";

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
                // Json chosen on the match line for a regex someone wrote (F5): asked about, since
                // the regex goes, then the route typed there; the fields are the workbench's
                .story("AJsonMatchIsChosenOnTheMatchLine", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    openLine(play, "line", "Match pattern");
                    ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText(LINE_KIND), "json");
                    play.waitFor(() -> play.expect(play.getByLabelText(LINE_ROUTE)).toHaveFocus());
                    play.type(play.getByLabelText(LINE_ROUTE), "people[[*]");
                    play.keyboard("{Enter}");
                    play.click(confirmation(play, screen, "Make the match a json").getByRole("button",
                            StroomDom.button("OK")));
                    expectChip(play, "select people[*] · fields as read");
                })
                // A json match opens on the line as its route, and a route changed there keeps the
                // fields the workbench listed
                .story("AJsonMatchOpensOnTheLineAsItsRoute", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    openLine(play, "person", LINE_ROUTE);
                    play.expect(play.getByLabelText(LINE_KIND)).toHaveValue("json");
                    play.expect(play.getByLabelText(LINE_ROUTE)).toHaveValue("people[*]");
                    play.clear(play.getByLabelText(LINE_ROUTE));
                    play.type(play.getByLabelText(LINE_ROUTE), "people[[*].orders[[*]");
                    play.keyboard("{Enter}");
                    expectChip(play, "select people[*].orders[*] · fields name, items");
                    play.expect(play.spy(ScreenHarness.CONFIRM_SPY)).not().toHaveBeenCalled();
                })
                // Text on the line that is no route is refused where it is, with the parser's
                // reason; Escape leaves the route as it was
                .story("ARouteOnTheLineIsRefusedWithWhy", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    openLine(play, "person", LINE_ROUTE);
                    play.clear(play.getByLabelText(LINE_ROUTE));
                    play.type(play.getByLabelText(LINE_ROUTE), "people[[?(@.age)]");
                    play.keyboard("{Enter}");
                    play.waitFor(() -> play.expect(play.querySelector(".template-strip__match-error"))
                            .toHaveTextContent(TextMatch.regex("never by a test of a value")));
                    play.expect(play.getByLabelText(LINE_ROUTE)).toHaveAttribute("aria-invalid", "true");
                    play.expect(play.getByLabelText(LINE_ROUTE)).toHaveValue("people[?(@.age)]");
                    play.keyboard("{Escape}");
                    expectChip(play, "select people[*] · fields name, items");
                })
                // A record is its kind alone on the line, so choosing it takes it; the fields the
                // json match listed would go, so it is asked about first
                .story("ARecordIsChosenOnTheMatchLine", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    openLine(play, "person", LINE_ROUTE);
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
                    openLine(play, "person", LINE_ROUTE);
                    recordByKeyboard(play, screen);
                    final Play question = confirmation(play, screen, "Make the match a record");
                    play.waitFor(() -> play.expect(question.getByRole("button", StroomDom.button("Cancel")))
                            .toHaveFocus());
                    play.keyboard("{Enter}");
                    play.waitFor(() -> play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_OPEN))
                            .toHaveFocus());
                    expectChip(play, "select people[*] · fields name, items");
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
                    play.waitFor(() -> play.expect(play.getByLabelText("Match pattern")).toHaveFocus());
                    recordByKeyboard(play, screen);
                    play.waitFor(() -> play.expect(play.getByLabelText(Walkthrough.ENTRY)).toHaveFocus());
                    play.expect(play.spy(ScreenHarness.CONFIRM_SPY)).not().toHaveBeenCalled();
                    play.keyboard("{Escape}");
                    play.waitFor(() -> play.expect(play.querySelector(".template-strip__match-kind"))
                            .toHaveTextContent("record"));
                })
                // Json refused at the question: the line stays open on what was typed, with the
                // keyboard back in the route, and Escape leaves the regex as it was
                .story("AJsonRefusedAtTheQuestionStaysOnTheLine", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    openLine(play, "line", "Match pattern");
                    ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText(LINE_KIND), "json");
                    play.waitFor(() -> play.expect(play.getByLabelText(LINE_ROUTE)).toHaveFocus());
                    play.type(play.getByLabelText(LINE_ROUTE), "people[[*]");
                    play.keyboard("{Enter}");
                    play.click(confirmation(play, screen, "Make the match a json").getByRole("button",
                            StroomDom.button("Cancel")));
                    play.waitFor(() -> play.expect(play.getByLabelText(LINE_ROUTE)).toHaveFocus());
                    play.expect(play.getByLabelText(LINE_ROUTE)).toHaveValue("people[*]");
                    play.keyboard("{Escape}");
                    play.waitFor(() -> play.expect(play.querySelector(".template-strip__match-kind"))
                            .toHaveTextContent("regex"));
                })
                // Record refused at the question: with no field to put right, the line closes on
                // the match as it was, and is not asked about again
                .story("ARecordRefusedAtTheQuestionLeavesTheMatch", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    openLine(play, "person", LINE_ROUTE);
                    ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText(LINE_KIND), "record");
                    play.click(confirmation(play, screen, "Make the match a record").getByRole("button",
                            StroomDom.button("Cancel")));
                    play.waitFor(() -> play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_OPEN))
                            .toHaveFocus());
                    expectChip(play, "select people[*] · fields name, items");
                    play.expect(play.spy(ScreenHarness.CONFIRM_SPY)).toHaveBeenCalledTimes(1);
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
                // Refused text left behind when the workbench closes is gone with it: nothing is
                // open to take or cancel, so a redo that changes the template is made
                .story("ARefusedRouteLeftBehindHoldsUpNoRedo", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    play.click(play.getByRole("button", "+ field"));
                    nameIt(play, "New Field", "id");
                    play.waitFor(() -> play.expect(play.getByText("$3")).toBeVisible());
                    play.click(undo(play));
                    play.waitFor(() -> play.expect(play.queryByText("$3")).toBeNull());
                    typeRoute(play, "people[[");
                    play.waitFor(() -> play.expect(play.getByLabelText(ROUTE)).toHaveAttribute("aria-invalid", "true"));
                    closeWorkbench(play);
                    play.click(redo(play));
                    expectChip(play, "select people[*] · fields name, items, id");
                })
                // The route of a template the workbench has moved off is not written by an undo:
                // the person's route changed in the Source tab while the workbench is on another
                // template, an undo takes that change away, and nothing else
                .story("AnUndoWritesNoRouteLeftBehind", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "person");
                    ShapeshifterEditorStories.selectTemplate(play, "line");
                    play.waitFor(() -> play.expect(play.getByLabelText(KIND)).toHaveValue("regex"));
                    play.click(play.getByText("Source", StroomDom.LINK_TAB_LABEL));
                    play.waitFor(() -> play.expect(play.querySelector(".ace_content")).toBeVisible());
                    play.click(play.querySelector(".ace_content"));
                    // Found with the editor's own search, which leaves the route selected
                    play.keyboard("{Control>}f{/Control}");
                    play.waitFor(() -> play.expect(play.querySelector(".ace_search_field")).toBeVisible());
                    play.type(play.querySelector(".ace_search_field"), "people[[*]");
                    play.keyboard("{Enter}{Escape}");
                    play.keyboard("folk[[*]");
                    // The text is parsed a moment after it is typed
                    play.waitFor(() -> play.expect(play.getByRole("button", "Save"))
                            .not().toHaveAttribute("aria-disabled", "true"));
                    play.click(play.getByText("Design", StroomDom.LINK_TAB_LABEL));
                    play.waitFor(() -> play.expect(undo(play)).not().toHaveAttribute("aria-disabled", "true"));
                    play.click(undo(play));
                    play.waitFor(() -> play.expect(undo(play)).toHaveAttribute("aria-disabled", "true"));
                    closeWorkbench(play);
                    select(play, "person");
                    expectChip(play, "select people[*] · fields name, items");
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
                // A json match is tried on the sample, as a pattern is: each record the route
                // reaches is marked where it lies, and the bar counts them (design 42 §9c, F3)
                .story("AJsonMatchIsTriedOnTheSample", context -> renderWithSample(context, PEOPLE))
                .withPlay(play -> {
                    open(play, "person");
                    play.waitFor(() -> play.expect(play.querySelector(SAMPLE_MARK)).toBeVisible());
                    play.expect(play.querySelector(SAMPLE_MARK))
                            .toHaveTextContent("{\"name\": \"Ann\", \"items\": []}");
                    play.expect(pane(play, "Sample")).toHaveTextContent(TextMatch.regex("^Sample 2 matches"));
                })
                // A sample the reader cannot read: the records before the fault are marked, the
                // place it failed is marked as tried, and why is said under the sample
                .story("ASampleThatIsNoJsonSaysWhy", context -> renderWithSample(context, BROKEN))
                .withPlay(play -> {
                    open(play, "person");
                    play.waitFor(() -> play.expect(pane(play, "Sample"))
                            .toHaveTextContent(TextMatch.regex("^Sample 1 match · tried at 2 places")));
                    play.expect(play.querySelector(SAMPLE_TRIED)).toBeInTheDocument();
                    play.expect(play.getByText(TextMatch.regex("the JSON cannot be read at byte 38")))
                            .toBeVisible();
                })
                // A record match has nothing in a sample to try: it is handed values
                .story("ARecordMatchHasNothingToTry", context -> renderWithSample(context, PEOPLE))
                .withPlay(play -> {
                    open(play, "item");
                    play.expect(play.getByText(TextMatch.regex("A record match is handed values, never text")))
                            .toBeVisible();
                })
                // A parquet match is edited in the reader's form, as a json one is (design 42 2f):
                // its route starts at each row, and one that starts with a list, which a row never
                // is, is refused in place with the match's own reason
                .story("AParquetMatchIsEditedInTheReadersForm", ShapeshifterNativeStories::renderParquet)
                .withPlay(play -> {
                    select(play, "line");
                    expectChip(play, "select orders[*] · fields sku");
                    play.expect(play.querySelector(".template-strip__match-kind")).toHaveTextContent("parquet");
                    openWorkbench(play);
                    play.expect(play.getByLabelText(KIND)).toHaveValue("parquet");
                    play.expect(play.getByLabelText(ROUTE)).toHaveValue("orders[*]");
                    play.expect(play.getByLabelText(ROUTE)).toHaveAttribute("placeholder", "each row");
                    play.expect(play.getByText("each row › orders › every element")).toBeVisible();
                    play.expect(play.getByText("$1")).toBeVisible();
                    typeRoute(play, "[[*]");
                    play.waitFor(() -> play.expect(play.getByLabelText(ROUTE)).toHaveAttribute("aria-invalid", "true"));
                    play.expect(play.getByText(TextMatch.regex("A parquet route starts with a column's name")))
                            .toBeVisible();
                    typeRoute(play, "items[[*]");
                    play.waitFor(() -> play.expect(play.getByText("each row › items › every element")).toBeVisible());
                    closeWorkbench(play);
                    expectChip(play, "select items[*] · fields sku");
                })
                // A route parquet refused is read again when json is chosen: json takes `[*]`, so
                // the box drops parquet's reason and shows json's own route, and closing the
                // workbench writes nothing the author never saw accepted
                .story("ARouteParquetRefusedIsReadAgainAsJson", ShapeshifterNativeStories::renderParquet)
                .withPlay(play -> {
                    select(play, "line");
                    openWorkbench(play);
                    typeRoute(play, "[[*]");
                    play.waitFor(() -> play.expect(play.getByLabelText(ROUTE)).toHaveAttribute("aria-invalid", "true"));
                    choose(play, "json");
                    play.waitFor(() -> play.expect(play.getByLabelText(ROUTE)).toHaveValue(""));
                    play.expect(play.getByLabelText(ROUTE)).not().toHaveAttribute("aria-invalid", "true");
                    play.expect(play.queryByText(TextMatch.regex("A parquet route starts with a column's name")))
                            .toBeNull();
                    play.expect(play.getByLabelText(ROUTE)).toHaveAttribute("placeholder", "each top-level value");
                    closeWorkbench(play);
                    expectChip(play, "select each top-level value · fields as read");
                })
                // Parquet is offered by the picker beside json, and chosen for a regex template
                // arrives blank: each row, its fields as read. Its fields' note gives no reason to
                // list them for a trial, since a parquet match is never tried on a sample
                .story("AParquetMatchIsChosenHereAndArrivesBlank", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "line");
                    choose(play, "parquet");
                    play.expect(play.getByLabelText(ROUTE)).toHaveValue("");
                    play.expect(play.getByText("each row")).toBeVisible();
                    play.expect(play.getByText(TextMatch.regex(NONE_LISTED))).toBeVisible();
                    play.expect(play.queryByText(TextMatch.regex("see them in a trial"))).toBeNull();
                    closeWorkbench(play);
                    expectChip(play, "select each row · fields as read");
                })
                // Parquet chosen on the match line, as json is: asked about, since the regex goes,
                // the route typed there starting at each row
                .story("AParquetMatchIsChosenOnTheMatchLine", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    openLine(play, "line", "Match pattern");
                    ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText(LINE_KIND), "parquet");
                    play.waitFor(() -> play.expect(play.getByLabelText(LINE_ROUTE)).toHaveFocus());
                    play.expect(play.getByLabelText(LINE_ROUTE)).toHaveAttribute("placeholder", "each row");
                    play.type(play.getByLabelText(LINE_ROUTE), "orders[[*]");
                    play.keyboard("{Enter}");
                    play.click(confirmation(play, screen, "Make the match a parquet").getByRole("button",
                            StroomDom.button("OK")));
                    expectChip(play, "select orders[*] · fields as read");
                })
                // A parquet route on the line that starts with a list is refused there, with the
                // match's own reason; Escape leaves the route as it was
                .story("AParquetRouteOnTheLineIsRefusedWithWhy", ShapeshifterNativeStories::renderParquet)
                .withPlay(play -> {
                    openLine(play, "line", LINE_ROUTE);
                    play.expect(play.getByLabelText(LINE_KIND)).toHaveValue("parquet");
                    play.clear(play.getByLabelText(LINE_ROUTE));
                    play.type(play.getByLabelText(LINE_ROUTE), "[[*]");
                    play.keyboard("{Enter}");
                    play.waitFor(() -> play.expect(play.querySelector(".template-strip__match-error"))
                            .toHaveTextContent(TextMatch.regex("A parquet route starts with a column's name")));
                    play.expect(play.getByLabelText(LINE_ROUTE)).toHaveAttribute("aria-invalid", "true");
                    play.keyboard("{Escape}");
                    expectChip(play, "select orders[*] · fields sku");
                })
                // A parquet match has nothing in a pasted sample to try: a sample is text (PQ5)
                .story("AParquetMatchHasNothingToTry", context -> renderWithSample(context, PARQUET_PROJECT, PEOPLE))
                .withPlay(play -> {
                    open(play, "line");
                    play.expect(play.getByText(TextMatch.regex("A parquet match reads a Parquet file, and a sample "
                                                               + "is text")))
                            .toBeVisible();
                })
                // An xml match is edited in the reader's form, as json and parquet are (design 42
                // 3f): its route starts at each root element, and one the model refuses, with a
                // prefix or a step past an attribute, is refused in place with the model's reason
                .story("AnXmlMatchIsEditedInTheReadersForm", context -> renderProject(context, XML_PROJECT))
                .withPlay(play -> {
                    select(play, "line");
                    expectChip(play, "select EventData.Data[*] · fields @Name");
                    play.expect(play.querySelector(".template-strip__match-kind")).toHaveTextContent("xml");
                    openWorkbench(play);
                    play.expect(play.getByLabelText(KIND)).toHaveValue("xml");
                    play.expect(play.getByLabelText(KIND)).toBeEnabled();
                    play.expect(play.getByLabelText(ROUTE)).toHaveValue("EventData.Data[*]");
                    play.expect(play.getByLabelText(ROUTE)).toHaveAttribute("placeholder", "each root element");
                    play.expect(play.getByText("each root element › EventData › Data › every element"))
                            .toBeVisible();
                    typeRoute(play, "ev:Event[[*]");
                    play.waitFor(() -> play.expect(play.getByLabelText(ROUTE)).toHaveAttribute("aria-invalid", "true"));
                    play.expect(play.getByText(TextMatch.regex("by their local name, without a prefix"))).toBeVisible();
                    typeRoute(play, "Event.@id.x");
                    play.waitFor(() -> play.expect(play.getByText(
                            TextMatch.regex("An xml route reaches nothing past an attribute"))).toBeVisible());
                    typeRoute(play, "Event[[*]");
                    play.waitFor(() -> play.expect(play.getByText("each root element › Event › every element"))
                            .toBeVisible());
                    closeWorkbench(play);
                    expectChip(play, "select Event[*] · fields @Name");
                })
                // A field the xml match's model refuses, a name with a prefix, is refused by the
                // prompt with the model's reason, where it threw past the prompt (3f's review)
                .story("AnXmlFieldWithAPrefixIsRefusedWithWhy", context -> renderProject(context, XML_PROJECT))
                .withPlay(play -> {
                    final Play screen = play.screen();
                    open(play, "line");
                    play.click(play.getByRole("button", "+ field"));
                    nameIt(play, "New Field", "ev:Name");
                    play.waitFor(() -> play.expect(screen.getByText(
                            TextMatch.regex("by their local name, without a prefix"))).toBeVisible());
                })
                // Xml is offered by the picker with the other readers, and chosen for a regex
                // template arrives blank: each root element, its fields as read. Unlike parquet it
                // is tried on a sample, so its fields' note says why to list them
                .story("AnXmlMatchIsChosenHereAndArrivesBlank", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    open(play, "line");
                    choose(play, "xml");
                    play.expect(play.getByLabelText(ROUTE)).toHaveValue("");
                    play.expect(play.getByText("each root element")).toBeVisible();
                    play.expect(play.getByText(TextMatch.regex("see them in a trial"))).toBeVisible();
                    closeWorkbench(play);
                    expectChip(play, "select each root element · fields as read");
                })
                // Xml chosen on the match line, as the other readers are: asked about, since the
                // regex goes, in words that say "an xml"
                .story("AnXmlMatchIsChosenOnTheMatchLine", ShapeshifterNativeStories::render)
                .withPlay(play -> {
                    final Play screen = play.screen();
                    openLine(play, "line", "Match pattern");
                    ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText(LINE_KIND), "xml");
                    play.waitFor(() -> play.expect(play.getByLabelText(LINE_ROUTE)).toHaveFocus());
                    play.expect(play.getByLabelText(LINE_ROUTE)).toHaveAttribute("placeholder", "each root element");
                    play.type(play.getByLabelText(LINE_ROUTE), "Event[[*]");
                    play.keyboard("{Enter}");
                    play.click(confirmation(play, screen, "Make the match an xml").getByRole("button",
                            StroomDom.button("OK")));
                    expectChip(play, "select Event[*] · fields as read");
                })
                // An xml match is tried on the sample, as a json one is, a sample being text: each
                // element the route reaches is marked where it lies, its own bytes (X5)
                .story("AnXmlMatchIsTriedOnTheSample", context -> renderWithSample(context, XML_PROJECT, XML_SAMPLE))
                .withPlay(play -> {
                    open(play, "line");
                    play.waitFor(() -> play.expect(play.querySelector(SAMPLE_MARK)).toBeVisible());
                    play.expect(play.querySelector(SAMPLE_MARK)).toHaveTextContent("<Data Name=\"User\">ann</Data>");
                    play.expect(pane(play, "Sample")).toHaveTextContent(TextMatch.regex("^Sample 3 matches"));
                })
                // A sample that is no XML past its first document: the records before the fault
                // are marked, the place it failed is tried, and why is said under the sample
                .story("AnXmlSampleThatIsNoXmlSaysWhy", context -> renderWithSample(context, XML_PROJECT, XML_BROKEN))
                .withPlay(play -> {
                    open(play, "line");
                    play.waitFor(() -> play.expect(pane(play, "Sample"))
                            .toHaveTextContent(TextMatch.regex("^Sample 2 matches · tried at 3 places")));
                    play.expect(play.querySelector(SAMPLE_TRIED)).toBeInTheDocument();
                    play.expect(play.getByText(TextMatch.regex("Unexpected close tag </Event>"))).toBeVisible();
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

    // The template selected and its match opened on the strip's line, the keyboard in the field
    // its kind shows
    private static void openLine(final Play play, final String name, final String field) {
        select(play, name);
        play.click(play.querySelector(ShapeshifterEditorStories.MATCH_OPEN));
        play.waitFor(() -> play.expect(play.getByLabelText(field)).toHaveFocus());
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
                .toHaveTextContent(text));
    }

    private static Widget render(final StoryContext context) {
        return render(context, false);
    }

    // The document with a sample pasted, the trial of the person template answered as the
    // server answers it
    private static Widget renderWithSample(final StoryContext context, final String sample) {
        return renderWithSample(context, PROJECT, sample);
    }

    // A project, with a sample pasted
    private static Widget renderWithSample(final StoryContext context, final String project, final String sample) {
        final String doc = "{\n"
                           + "  \"type\": \"" + ShapeshifterDoc.TYPE + "\","
                           + " \"uuid\": \"ss-strict-kv\", \"name\": \"Native\",\n"
                           + "  \"data\": " + ShapeshifterEditorStories.asJsonString(project) + ",\n"
                           + "  \"sampleText\": " + ShapeshifterEditorStories.asJsonString(sample) + ",\n"
                           + "  \"sampleKind\": \"PASTED\"\n"
                           + "}";
        return ShapeshifterEditorStories.renderOverriding(context, false, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(doc))
                .post("/shapeshifter/v1/preview", ShapeshifterNativeStories::trial)
                .build());
    }

    // The trial over whichever sample the request carries: the person template's over the people,
    // the line template's over the events
    private static RestReply trial(final RecordedRequest request) {
        if (request.getBody().contains("web1")) {
            return RestReply.json(XML_TRIAL);
        }
        if (request.getBody().contains("bob")) {
            return RestReply.json(XML_BROKEN_TRIAL);
        }
        return request.getBody().contains("Bob")
                ? RestReply.json(PEOPLE_TRIAL)
                : RestReply.json(BROKEN_TRIAL);
    }

    // The editor's undo button
    private static Query undo(final Play play) {
        return play.getByRole("button", "Undo (Ctrl+Z)");
    }

    // The editor's redo button
    private static Query redo(final Play play) {
        return play.getByRole("button", "Redo (Ctrl+Shift+Z)");
    }

    // A pane of the workbench by its name, whose button carries its summary
    private static Query pane(final Play play, final String name) {
        return play.getByRole("button", TextMatch.regex("^" + name + "( |$)"));
    }

    // The document with the line template's regex replaced by a parquet match
    private static Widget renderParquet(final StoryContext context) {
        return renderProject(context, PARQUET_PROJECT);
    }

    // The document holding this project, editable
    private static Widget renderProject(final StoryContext context, final String project) {
        final String doc = "{\n"
                           + "  \"type\": \"" + ShapeshifterDoc.TYPE + "\","
                           + " \"uuid\": \"ss-strict-kv\", \"name\": \"Native\",\n"
                           + "  \"data\": " + ShapeshifterEditorStories.asJsonString(project) + "\n"
                           + "}";
        return ShapeshifterEditorStories.renderOverriding(context, false, RestFixtures.builder()
                .get("/shapeshifter/v1/ss-strict-kv", RestReply.json(doc))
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
