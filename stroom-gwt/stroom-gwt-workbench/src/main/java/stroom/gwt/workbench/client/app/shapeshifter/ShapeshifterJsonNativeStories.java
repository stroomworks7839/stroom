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
import stroom.gwt.workbench.client.app.screen.ScreenHarness;
import stroom.gwt.workbench.client.app.screen.StroomDom;
import stroom.gwt.workbench.framework.client.play.Play;
import stroom.gwt.workbench.framework.client.play.Spy;
import stroom.gwt.workbench.framework.client.play.TextMatch;
import stroom.gwt.workbench.framework.client.story.StoryRegistry;

import java.util.List;

/// Design 46's seventh rung, `json_to_xml_native` (design 42 §9c, F4; design 50 step 2d): the native
/// JSON reader's fixture built in the editor, a story and a screenshot per step, on the mechanism in
/// [Walkthrough]. It is the evidence that a read is authorable on its dispatch and a record
/// template from what the read hands it: the template born a record, its fields listed, its body
/// written over them.
///
/// **It authors the read** (design 50 step 4e). Since design 50 a format is read on a dispatch: the
/// walk starts from a blank document, as every rung does, adds the `records` mode and dispatches
/// into it from the document, then chooses JSON on the dispatch's card and tries it on the
/// workbench over the records pasted for it, before the record template that is handed them is
/// made.
///
/// **The keystone is the project as the editor writes it.** The fixture's record template writes
/// its line as one `value-of` of seventeen parts; the editor writes a typed line as the cards it
/// describes (design 47 A), eleven of them, and its `<records>` as `text` cards. The output is the
/// same, byte for byte, and `TestShapeshifterFormats` pins that against the server, so the
/// keystone compares with [#PROJECT], which is the fixture in the editor's own shape.
///
/// A record has nothing in a sample to try (it is handed what the reader reads), so the one trial
/// served is the reader's, [#READ_TRIAL]: the document's runs get the empty trace until the end.
public final class ShapeshifterJsonNativeStories {

    private static final String TITLE = "App/Shapeshifter/ShapeshifterJsonNative";

    // The fixture's input, its first three records: JSON lines, each one top-level value
    private static final String SAMPLE_TEXT = "{\"name\":\"Alice\",\"age\":\"30\",\"city\":\"London\","
                                              + "\"role\":\"engineer\",\"department\":\"platform\"}\n"
                                              + "{\"name\":\"Bob\",\"age\":\"25\",\"city\":\"Paris\","
                                              + "\"role\":\"designer\",\"department\":\"product\"}\n"
                                              + "{\"name\":\"Carol\",\"age\":\"35\",\"city\":\"Berlin\","
                                              + "\"role\":\"manager\",\"department\":\"engineering\"}";

    private static final String ACE_CONTENT = ".ace_content";

    // The output pane's text, read whole: each instruction is marked as its own span
    private static final String OUTPUT_BOX = ".output-pane__box";

    // The call card's way to try its reader, and the workbench's sample and its field
    private static final String TRY = "try this reader on a sample";
    // Moves the selected card up the body
    private static final String MOVE_UP = "Move the selected instruction up";
    private static final String SAMPLE_REGION = "Sample, its matches marked: Enter to edit it";
    private static final String SAMPLE_FIELD = "Sample text to match against";

    // The fields the fixture lists, in its order, which is their groups' order
    private static final List<String> FIELDS = List.of("name", "age", "city", "role", "department");

    // fixtures/projects/json_to_xml_native, as the editor writes it: `text` cards for the
    // envelope, and the record's line as the eleven cards it splits into. The twin of
    // TestShapeshifterFormats.AS_THE_EDITOR_WRITES_IT, which pins that it writes the fixture's
    // output: a change to either is made to both
    private static final String PROJECT = """
            {
             "name": "json_to_xml_native",
             "version": 5,
             "source": {"buffer_size": 20000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [
                {"text": "<records>\\n"},
                {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}},
                {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                  "mode": "records"}},
                {"text": "</records>\\n"}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
               "match": {"record": {"fields": ["name", "age", "city", "role", "department"]}},
               "body": [
                {"text": "<record><name>"},
                {"value-of": {"parts": [{"capture": {"label": "name"}}]}},
                {"text": "</name><age>"},
                {"value-of": {"parts": [{"capture": {"label": "age"}}]}},
                {"text": "</age><city>"},
                {"value-of": {"parts": [{"capture": {"label": "city"}}]}},
                {"text": "</city><role>"},
                {"value-of": {"parts": [{"capture": {"label": "role"}}]}},
                {"text": "</role><department>"},
                {"value-of": {"parts": [{"capture": {"label": "department"}}]}},
                {"text": "</department></record>\\n"}]}
             ]
            }""";

    // The reader as the trial sends it (Templates.readExperiment): JSON with no route, its events
    // dispatched strictly into the trial's one record template, which lists no fields while the
    // mode has none, and is written as the bare word
    private static final String TRIAL_SENT = """
            {"templates": [{"match": "source", "body": [
               {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                         "name": "trial"}},
               {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "trial"}}]},
                                    "mode": "records", "dispatch": "strict"}}]},
             {"mode": "records", "match": "record"}]}""";

    // ShapeshifterResource.preview() of the read's trial (Templates.readExperiment) over
    // SAMPLE_TEXT pasted for it, as the server answers it: three records, each placed where it
    // lies, and no fields, since the mode has no record template yet
    private static final String READ_TRIAL = """
            {"compiled": true, "sampleRead": true, "input": INPUT, "output": "",
             "frames": [
              {"id": 1, "parentId": 0, "templateId": "00000000-0000-0000-0000-00000000ec0d", "templateName": "record",
               "matchIndex": 1, "depth": 0, "inputOffset": 0, "inputLength": 85, "contentOffset": -1,
               "contentLength": 0, "content": ""},
              {"id": 2, "parentId": 0, "templateId": "00000000-0000-0000-0000-00000000ec0d", "templateName": "record",
               "matchIndex": 2, "depth": 0, "inputOffset": 86, "inputLength": 81, "contentOffset": -1,
               "contentLength": 0, "content": ""},
              {"id": 3, "parentId": 0, "templateId": "00000000-0000-0000-0000-00000000ec0d", "templateName": "record",
               "matchIndex": 3, "depth": 0, "inputOffset": 168, "inputLength": 87, "contentOffset": -1,
               "contentLength": 0, "content": ""}],
             "captures": [],
             "groups": [
              {"frameId": 1, "index": 0, "contentOffset": -1, "contentLength": 0},
              {"frameId": 2, "index": 0, "contentOffset": -1, "contentLength": 0},
              {"frameId": 3, "index": 0, "contentOffset": -1, "contentLength": 0}],
             "attempts": [], "guards": [], "attemptsSeen": 0, "timings": [], "outputs": [], "instructions": [],
             "messages": [], "runNanos": 0}""".replace("INPUT", ShapeshifterEditorStories.asJsonString(SAMPLE_TEXT));

    // ShapeshifterResource.preview() of PROJECT over SAMPLE_TEXT, as the server answered it:
    // three records, each a frame placed where it lies, and the fixture's own output
    private static final String TRACE = """
            {
              "compiled": true,
              "sampleRead": true,
              "input": "{\\"name\\":\\"Alice\\",\\"age\\":\\"30\\",\\"city\\":\\"London\\",\\"role\\":\\"engine\
            er\\",\\"department\\":\\"platform\\"}\\n{\\"name\\":\\"Bob\\",\\"age\\":\\"25\\",\\"city\\":\\"Par\
            is\\",\\"role\\":\\"designer\\",\\"department\\":\\"product\\"}\\n{\\"name\\":\\"Carol\\",\\"age\\"\
            :\\"35\\",\\"city\\":\\"Berlin\\",\\"role\\":\\"manager\\",\\"department\\":\\"engineering\\"}",
              "output": "<records>\\n<record><name>Alice</name><age>30</age><city>London</city><role>engineer</\
            role><department>platform</department></record>\\n<record><name>Bob</name><age>25</age><city>Paris<\
            /city><role>designer</role><department>product</department></record>\\n<record><name>Carol</name><a\
            ge>35</age><city>Berlin</city><role>manager</role><department>engineering</department></record>\\n<\
            /records>\\n",
              "frames": [
                {"id": 1, "parentId": 0, "templateId": "00000000-0000-0000-0000-000000000002", "templateName": \
            "record", "matchIndex": 1, "depth": 0, "inputOffset": 0, "inputLength": 85, "contentOffset": -1, "c\
            ontentLength": 0, "content": ""},
                {"id": 2, "parentId": 0, "templateId": "00000000-0000-0000-0000-000000000002", "templateName": \
            "record", "matchIndex": 2, "depth": 0, "inputOffset": 86, "inputLength": 81, "contentOffset": -1, "\
            contentLength": 0, "content": ""},
                {"id": 3, "parentId": 0, "templateId": "00000000-0000-0000-0000-000000000002", "templateName": \
            "record", "matchIndex": 3, "depth": 0, "inputOffset": 168, "inputLength": 87, "contentOffset": -1, \
            "contentLength": 0, "content": ""}
              ],
              "captures": [],
              "groups": [
                {"frameId": 1, "index": 0, "contentOffset": -1, "contentLength": 0},
                {"frameId": 1, "index": 1, "name": "name", "contentOffset": -1, "contentLength": 0},
                {"frameId": 1, "index": 2, "name": "age", "contentOffset": -1, "contentLength": 0},
                {"frameId": 1, "index": 3, "name": "city", "contentOffset": -1, "contentLength": 0},
                {"frameId": 1, "index": 4, "name": "role", "contentOffset": -1, "contentLength": 0},
                {"frameId": 1, "index": 5, "name": "department", "contentOffset": -1, "contentLength": 0},
                {"frameId": 2, "index": 0, "contentOffset": -1, "contentLength": 0},
                {"frameId": 2, "index": 1, "name": "name", "contentOffset": -1, "contentLength": 0},
                {"frameId": 2, "index": 2, "name": "age", "contentOffset": -1, "contentLength": 0},
                {"frameId": 2, "index": 3, "name": "city", "contentOffset": -1, "contentLength": 0},
                {"frameId": 2, "index": 4, "name": "role", "contentOffset": -1, "contentLength": 0},
                {"frameId": 2, "index": 5, "name": "department", "contentOffset": -1, "contentLength": 0},
                {"frameId": 3, "index": 0, "contentOffset": -1, "contentLength": 0},
                {"frameId": 3, "index": 1, "name": "name", "contentOffset": -1, "contentLength": 0},
                {"frameId": 3, "index": 2, "name": "age", "contentOffset": -1, "contentLength": 0},
                {"frameId": 3, "index": 3, "name": "city", "contentOffset": -1, "contentLength": 0},
                {"frameId": 3, "index": 4, "name": "role", "contentOffset": -1, "contentLength": 0},
                {"frameId": 3, "index": 5, "name": "department", "contentOffset": -1, "contentLength": 0}
              ],
              "outputs": [
                {"frameId": 1, "offset": 10, "length": 122, "unit": "BYTES"},
                {"frameId": 2, "offset": 132, "length": 118, "unit": "BYTES"},
                {"frameId": 3, "offset": 250, "length": 124, "unit": "BYTES"}
              ],
              "attempts": [
                {"parentFrameId": 0, "templateId": "00000000-0000-0000-0000-000000000002", "matched": true, "in\
            putOffset": 0, "contentOffset": 0, "nanos": 0},
                {"parentFrameId": 0, "templateId": "00000000-0000-0000-0000-000000000002", "matched": true, "in\
            putOffset": 86, "contentOffset": 86, "nanos": 0},
                {"parentFrameId": 0, "templateId": "00000000-0000-0000-0000-000000000002", "matched": true, "in\
            putOffset": 168, "contentOffset": 168, "nanos": 0}
              ],
              "guards": [],
              "instructions": [
                {"frameId": 1, "index": 0, "offset": 10, "length": 14, "unit": "BYTES"},
                {"frameId": 1, "index": 1, "offset": 24, "length": 5, "unit": "BYTES"},
                {"frameId": 1, "index": 2, "offset": 29, "length": 12, "unit": "BYTES"},
                {"frameId": 1, "index": 3, "offset": 41, "length": 2, "unit": "BYTES"},
                {"frameId": 1, "index": 4, "offset": 43, "length": 12, "unit": "BYTES"},
                {"frameId": 1, "index": 5, "offset": 55, "length": 6, "unit": "BYTES"},
                {"frameId": 1, "index": 6, "offset": 61, "length": 13, "unit": "BYTES"},
                {"frameId": 1, "index": 7, "offset": 74, "length": 8, "unit": "BYTES"},
                {"frameId": 1, "index": 8, "offset": 82, "length": 19, "unit": "BYTES"},
                {"frameId": 1, "index": 9, "offset": 101, "length": 8, "unit": "BYTES"},
                {"frameId": 1, "index": 10, "offset": 109, "length": 23, "unit": "BYTES"},
                {"frameId": 2, "index": 0, "offset": 132, "length": 14, "unit": "BYTES"},
                {"frameId": 2, "index": 1, "offset": 146, "length": 3, "unit": "BYTES"},
                {"frameId": 2, "index": 2, "offset": 149, "length": 12, "unit": "BYTES"},
                {"frameId": 2, "index": 3, "offset": 161, "length": 2, "unit": "BYTES"},
                {"frameId": 2, "index": 4, "offset": 163, "length": 12, "unit": "BYTES"},
                {"frameId": 2, "index": 5, "offset": 175, "length": 5, "unit": "BYTES"},
                {"frameId": 2, "index": 6, "offset": 180, "length": 13, "unit": "BYTES"},
                {"frameId": 2, "index": 7, "offset": 193, "length": 8, "unit": "BYTES"},
                {"frameId": 2, "index": 8, "offset": 201, "length": 19, "unit": "BYTES"},
                {"frameId": 2, "index": 9, "offset": 220, "length": 7, "unit": "BYTES"},
                {"frameId": 2, "index": 10, "offset": 227, "length": 23, "unit": "BYTES"},
                {"frameId": 3, "index": 0, "offset": 250, "length": 14, "unit": "BYTES"},
                {"frameId": 3, "index": 1, "offset": 264, "length": 5, "unit": "BYTES"},
                {"frameId": 3, "index": 2, "offset": 269, "length": 12, "unit": "BYTES"},
                {"frameId": 3, "index": 3, "offset": 281, "length": 2, "unit": "BYTES"},
                {"frameId": 3, "index": 4, "offset": 283, "length": 12, "unit": "BYTES"},
                {"frameId": 3, "index": 5, "offset": 295, "length": 6, "unit": "BYTES"},
                {"frameId": 3, "index": 6, "offset": 301, "length": 13, "unit": "BYTES"},
                {"frameId": 3, "index": 7, "offset": 314, "length": 7, "unit": "BYTES"},
                {"frameId": 3, "index": 8, "offset": 321, "length": 19, "unit": "BYTES"},
                {"frameId": 3, "index": 9, "offset": 340, "length": 11, "unit": "BYTES"},
                {"frameId": 3, "index": 10, "offset": 351, "length": 23, "unit": "BYTES"}
              ],
              "attemptsSeen": 3,
              "timings": [
                {"templateId": "00000000-0000-0000-0000-000000000002", "attempts": 3, "matched": 3, "nanos": 0}
              ],
              "messages": [],
              "runNanos": 1000,
              "inputEncoding": "UTF-8"
            }""";

    private static final List<Walkthrough.Stage> STAGES = List.of(
            new Walkthrough.Stage("Jn01Settings", ShapeshifterJsonNativeStories::settings),
            new Walkthrough.Stage("Jn02Sample", ShapeshifterJsonNativeStories::sample),
            new Walkthrough.Stage("Jn03RootRenamed", ShapeshifterJsonNativeStories::rootRenamed),
            new Walkthrough.Stage("Jn04Mode", ShapeshifterJsonNativeStories::mode),
            new Walkthrough.Stage("Jn05Events", ShapeshifterJsonNativeStories::events),
            new Walkthrough.Stage("Jn06Reader", ShapeshifterJsonNativeStories::reader),
            new Walkthrough.Stage("Jn07ReaderTried", ShapeshifterJsonNativeStories::readerTried),
            new Walkthrough.Stage("Jn08ReaderKept", ShapeshifterJsonNativeStories::readerKept),
            new Walkthrough.Stage("Jn09RecordTemplate", ShapeshifterJsonNativeStories::recordTemplate),
            new Walkthrough.Stage("Jn10RecordKind", ShapeshifterJsonNativeStories::recordKind),
            new Walkthrough.Stage("Jn11Fields", ShapeshifterJsonNativeStories::fields),
            new Walkthrough.Stage("Jn12RecordBody", ShapeshifterJsonNativeStories::recordBody),
            new Walkthrough.Stage("Jn13OpenTag", ShapeshifterJsonNativeStories::openTag),
            new Walkthrough.Stage("Jn14Dispatch", ShapeshifterJsonNativeStories::dispatch),
            new Walkthrough.Stage("Jn15CloseTag", ShapeshifterJsonNativeStories::closeTag),
            new Walkthrough.Stage("Jn16Built", ShapeshifterJsonNativeStories::built));

    private ShapeshifterJsonNativeStories() {
        // Static utility
    }

    /// Adds the stories to the registry.
    ///
    /// @param registry The registry to add to.
    public static void addTo(final StoryRegistry registry) {
        Walkthrough.register(registry, TITLE, ShapeshifterJsonNativeStories.class, STAGES,
                Walkthrough.routes(Walkthrough.emptyTrace(SAMPLE_TEXT), READ_TRIAL),
                Walkthrough.routes(TRACE, READ_TRIAL));
    }

    /// Step 1. The project's name and its encoding.
    private static void settings(final Play play, final Play screen) {
        play.waitFor(() -> play.expect(play.getByText("document",
                ShapeshifterEditorStories.TEMPLATE_NAME)).toBeInTheDocument());
        play.click(play.getByText("Settings", ShapeshifterEditorStories.TEMPLATE_NAME));
        play.waitFor(() -> play.expect(play.getByText("Source — the document")).toBeVisible());
        play.clear(play.getByLabelText("Project name"));
        play.type(play.getByLabelText("Project name"), "json_to_xml_native");
        ShapeshifterEditorStories.pickFromBox(play, screen,
                play.getByLabelText("Encoding"), "utf-8");
    }

    /// Step 2. Three records in front of the author: JSON lines, each a top-level value, which
    /// is what a JSON reader with no route reads (ruling P2).
    private static void sample(final Play play, final Play screen) {
        ShapeshifterEditorStories.openSamplePage(play);
        play.click(play.querySelector(ACE_CONTENT));
        play.waitFor(() -> play.expect(play.querySelector(ShapeshifterEditorStories.ACE_INPUT))
                .toHaveFocus());
        play.keyboard(Walkthrough.typed(SAMPLE_TEXT).replace("\n", "{Enter}"));
        play.waitFor(() -> play.expect(play.querySelector(ACE_CONTENT).textContent())
                .toMatch("Carol"));
    }

    /// Step 3. The root, called `source` as the fixture calls it.
    private static void rootRenamed(final Play play, final Play screen) {
        ShapeshifterEditorStories.selectTemplate(play, "document");
        play.click(play.getByRole("button", ShapeshifterEditorStories.EDIT_TITLE));
        play.waitFor(() -> play.expect(play.getByLabelText("Template name")).toHaveFocus());
        play.keyboard("source{Enter}");
        play.waitFor(() -> play.expect(play.getByText("source",
                ShapeshifterEditorStories.STRIP_NAME)).toBeInTheDocument());
    }

    /// Step 4. The `records` mode, and the document's dispatch pointed into it from the mode's
    /// own pane (design 47 C), before it has a template: the dispatch is where the reader's events
    /// go.
    private static void mode(final Play play, final Play screen) {
        Walkthrough.addMode(play, "records");
        Walkthrough.dispatchFromDocument(play, screen, null);
    }

    /// Step 5. The dispatch made to select the reader's events (design 51 M16), by the name the
    /// reader's call will bind them to.
    private static void events(final Play play, final Play screen) {
        ShapeshifterEditorStories.selectTemplate(play, "document");
        play.click(ShapeshifterEditorStories.cardLine(play, "apply-templates"));
        final Play card = ShapeshifterEditorStories.cardEditor(play);
        play.waitFor(() -> play.expect(card.getByLabelText("Select")).toBeVisible());
        card.clear(card.getByLabelText("Select"));
        card.type(card.getByLabelText("Select"), "events");
        play.click(card.getByRole("button", StroomDom.button("OK")));
        ShapeshifterEditorStories.expectNoCardOpen(play);
        play.waitFor(() -> play.expect(play.getByText(TextMatch.containing("events in mode records"),
                ".body-card__literal")).toBeVisible());
    }

    /// Step 6. The reader, a call to JSON on the whole input, its events bound to `events`
    /// (design 51 step 3e): the format is named as a function is, and its form follows, JSON with
    /// no route reading each top-level value (ruling P2).
    private static void reader(final Play play, final Play screen) {
        play.click(ShapeshifterEditorStories.addLink(play));
        final Play card = ShapeshifterEditorStories.cardEditor(play);
        ShapeshifterEditorStories.pickFromBox(play, screen, card.getByLabelText("Instruction"), "call");
        play.waitFor(() -> play.expect(card.getByLabelText("Function")).toBeVisible());
        card.type(card.getByLabelText("Function"), "json");
        card.type(card.getByLabelText("Arguments, one per line"), "$0");
        card.type(card.getByLabelText("Name"), "events");
        play.waitFor(() -> play.expect(card.getByRole("button", TRY)).toBeVisible());
        play.expect(card.getByLabelText("Route")).toHaveValue("");
    }

    /// Step 7. The reader tried before it is kept (design 50 step 4d): the workbench, the card open
    /// behind it, over what the reader reads pasted for it, lists the three records where they lie,
    /// with no fields yet, as the mode its events are dispatched into has no record template to
    /// list them.
    private static void readerTried(final Play play, final Play screen) {
        final Spy requests = play.spy(ScreenHarness.REQUEST_SPY);
        final Play card = ShapeshifterEditorStories.cardEditor(play);
        play.click(card.getByRole("button", TRY));
        play.waitFor(() -> play.expect(play.getByText("json into mode records")).toBeVisible());
        play.expect(play.getByText(TextMatch.containing("Mode 'records' has no record template yet")))
                .toBeVisible();
        play.click(play.getByLabelText(SAMPLE_REGION));
        play.waitFor(() -> play.expect(play.getByLabelText(SAMPLE_FIELD)).toHaveFocus());
        play.type(play.getByLabelText(SAMPLE_FIELD), Walkthrough.typed(SAMPLE_TEXT).replace("\n", "{Enter}"));
        play.keyboard("{Escape}");
        play.waitFor(() -> play.expect(play.getByText(TextMatch.regex("^3 records$"))).toBeVisible());
        // What was tried is the reader as the card holds it: the reply is canned, so the request is
        // what says the trial was the right one
        play.waitFor(() -> play.expect("the reader sent as the trial's call",
                        () -> JsonValues.jsonContains(Walkthrough.readTried(requests), TRIAL_SENT))
                .toEqual(true));
    }

    /// Step 8. The workbench closed, the card is there as it was left, and OK keeps the reader,
    /// which is moved above the dispatch of its events: the card says what it calls and what it
    /// binds.
    private static void readerKept(final Play play, final Play screen) {
        play.click(play.getByRole("button", TextMatch.regex("close the workbench", "i")));
        final Play card = ShapeshifterEditorStories.cardEditor(play);
        play.waitFor(() -> play.expect(card.getByLabelText("Function")).toHaveValue("json"));
        play.click(card.getByRole("button", StroomDom.button("OK")));
        ShapeshifterEditorStories.expectNoCardOpen(play);
        play.waitFor(() -> play.expect(play.getByText(TextMatch.containing("$0 → events"),
                ".body-card__literal")).toBeVisible());
        play.click(play.getByRole("button", MOVE_UP));
    }

    /// Step 9. `record`, in the `records` mode the reader's events are dispatched into, which is
    /// listed for its dispatch before it has a template. A mode a reader's events reach is handed
    /// records, so the template arrives a record match (design 50 step 4c). With no pattern to type, Enter on its name
    /// goes on into its empty body with a card open (design 47 B); the fields come first, so it
    /// is closed.
    private static void recordTemplate(final Play play, final Play screen) {
        play.click(play.getByTitle("Click to add a template to mode records"));
        Walkthrough.named(play, "record");
        play.waitFor(() -> play.expect(play.getByLabelText(Walkthrough.ENTRY)).toHaveFocus());
        play.keyboard("{Escape}");
        play.waitFor(() -> play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_CHIP))
                .toHaveTextContent("fields as read"));
    }

    /// Step 10. The kind, a record already: nothing is chosen on the match line, and nothing is
    /// asked. Until design 50 step 4c this was the record chosen over the regex a template
    /// arrived with.
    private static void recordKind(final Play play, final Play screen) {
        play.expect(play.querySelector(".template-strip__match-kind")).toHaveTextContent("record");
        play.expect(play.spy(ScreenHarness.CONFIRM_SPY)).not().toHaveBeenCalled();
    }

    /// Step 11. The five fields, in the fixture's order, each through the name prompt in the
    /// workbench, where a record's fields are listed (F2).
    private static void fields(final Play play, final Play screen) {
        play.click(ShapeshifterEditorStories.workbenchButton(play));
        play.waitFor(() -> play.expect(play.getByLabelText("Match kind")).toHaveValue("record"));
        play.expect(play.getByText(TextMatch.regex("None listed: the fields are the labels the body reads")))
                .toBeVisible();
        for (final String field : FIELDS) {
            play.click(play.getByRole("button", "+ field"));
            final Play dialog = ShapeshifterEditorStories.dialogMatching(play, screen, "New Field");
            dialog.type(dialog.getByRole("textbox"), field);
            play.click(screen.getByRole("button", StroomDom.button("OK")));
            play.waitFor(() -> play.expect(play.getByRole("button", field)).toBeVisible());
        }
        play.expect(play.getByText("$5")).toBeVisible();
    }

    /// Step 12. The record's line, typed as one and split into its cards (design 47 A): the five
    /// fields read back by label.
    private static void recordBody(final Play play, final Play screen) {
        play.click(play.getByRole("button", TextMatch.regex("close the workbench", "i")));
        play.waitFor(() -> play.expect(ShapeshifterEditorStories.addLink(play)).toBeInTheDocument());
        final StringBuilder line = new StringBuilder("<record>");
        for (final String field : FIELDS) {
            line.append('<').append(field).append(">$").append(field).append("</").append(field).append('>');
        }
        Walkthrough.enter(play, line.append("</record>\\n").toString());
        play.keyboard("{Escape}");
    }

    /// Step 13. The envelope's opening tag, moved above the reader and the dispatch it wraps. The root's row is
    /// `document` in the panel whatever it is called (design 46 §5.9), so it is found by that.
    private static void openTag(final Play play, final Play screen) {
        ShapeshifterEditorStories.selectTemplate(play, "document");
        play.waitFor(() -> play.expect(ShapeshifterEditorStories.addLink(play)).toBeInTheDocument());
        Walkthrough.enter(play, "<records>\\n");
        play.keyboard("{Escape}");
        play.click(play.getByRole("button", MOVE_UP));
        play.click(play.getByRole("button", MOVE_UP));
    }

    /// Step 14. The reader and the dispatch of its events, now wrapped: the cards say what is
    /// called and where its events go.
    private static void dispatch(final Play play, final Play screen) {
        play.expect(play.getByText(TextMatch.containing("$0 → events"), ".body-card__literal")).toBeVisible();
        play.expect(play.getByText(TextMatch.containing("events in mode records"), ".body-card__literal"))
                .toBeVisible();
    }

    /// Step 15. The closing tag, which lands at the end where it belongs.
    private static void closeTag(final Play play, final Play screen) {
        Walkthrough.enter(play, "</records>\\n");
    }

    /// Step 16, the keystone (design 46 §3): the project the editor is holding, read off the wire,
    /// against the fixture in the editor's own shape; and a run of it, which writes the fixture's
    /// output for the three records.
    private static void built(final Play play, final Play screen) {
        final Spy requests = play.spy(ScreenHarness.REQUEST_SPY);
        play.waitFor(() -> play.expect("the project the editor built",
                        () -> JsonValues.jsonContains(Walkthrough.projectBuilt(requests),
                                ShapeshifterEditorStories.withoutIds(PROJECT)))
                .toEqual(true));
        play.click(ShapeshifterEditorStories.runButton(play));
        play.waitFor(() -> play.expect(play.querySelector(OUTPUT_BOX).textContent())
                .toMatch("<record><name>Alice</name><age>30</age>"));
        Walkthrough.expectTried(play, "record", "3");
    }
}
