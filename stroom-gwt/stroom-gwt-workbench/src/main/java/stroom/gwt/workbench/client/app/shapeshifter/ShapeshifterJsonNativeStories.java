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

/// Design 46's seventh rung, `json_to_xml_native` (design 42 §9c, F4): the native JSON reader's
/// fixture built from a blank project in the editor, a story and a screenshot per step, on the
/// mechanism in [Walkthrough]. It is the evidence that the json match's form (F2) and its trial on
/// the sample (F3) make the kind authorable: until this rung, a json template could be shown and
/// edited, but no author had been walked from nothing to one that runs.
///
/// **The keystone is the project as the editor writes it.** The fixture's record template writes
/// its line as one `value-of` of seventeen parts; the editor writes a typed line as the cards it
/// describes (design 47 A), eleven of them, and its `<records>` as `text` cards. The output is the
/// same, byte for byte, and `TestShapeshifterFormats` pins that against the server, so the
/// keystone compares with [#PROJECT], which is the fixture in the editor's own shape.
///
/// **The trial is served what the server answers.** The workbench's sample page tries the json
/// match alone on the sample (F3), and this rung is the first whose walk includes that, so its
/// trials are answered with [#TRIAL] while the document's runs get the empty trace until the end.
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

    // A record the sample page marks
    private static final String SAMPLE_MARK = ".sample__read .mark";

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
                {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "records"}},
                {"text": "</records>\\n"}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "records",
               "match": {"json": {"fields": ["name", "age", "city", "role", "department"]}},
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

    // ShapeshifterResource.preview() of the record template's trial over SAMPLE_TEXT, as the
    // server answered it: its match alone at the root, each record placed where it lies
    private static final String TRIAL = """
            {
              "compiled": true,
              "sampleRead": true,
              "input": "{\\"name\\":\\"Alice\\",\\"age\\":\\"30\\",\\"city\\":\\"London\\",\\"role\\":\\"engine\
            er\\",\\"department\\":\\"platform\\"}\\n{\\"name\\":\\"Bob\\",\\"age\\":\\"25\\",\\"city\\":\\"Par\
            is\\",\\"role\\":\\"designer\\",\\"department\\":\\"product\\"}\\n{\\"name\\":\\"Carol\\",\\"age\\"\
            :\\"35\\",\\"city\\":\\"Berlin\\",\\"role\\":\\"manager\\",\\"department\\":\\"engineering\\"}",
              "output": "",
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
                {"frameId": 1, "offset": 0, "length": 0, "unit": "BYTES"},
                {"frameId": 2, "offset": 0, "length": 0, "unit": "BYTES"},
                {"frameId": 3, "offset": 0, "length": 0, "unit": "BYTES"}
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
              "instructions": [],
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
            new Walkthrough.Stage("Jn04RecordTemplate", ShapeshifterJsonNativeStories::recordTemplate),
            new Walkthrough.Stage("Jn05JsonKind", ShapeshifterJsonNativeStories::jsonKind),
            new Walkthrough.Stage("Jn06Fields", ShapeshifterJsonNativeStories::fields),
            new Walkthrough.Stage("Jn07Trial", ShapeshifterJsonNativeStories::trial),
            new Walkthrough.Stage("Jn08RecordBody", ShapeshifterJsonNativeStories::recordBody),
            new Walkthrough.Stage("Jn09OpenTag", ShapeshifterJsonNativeStories::openTag),
            new Walkthrough.Stage("Jn10Dispatch", ShapeshifterJsonNativeStories::dispatch),
            new Walkthrough.Stage("Jn11CloseTag", ShapeshifterJsonNativeStories::closeTag),
            new Walkthrough.Stage("Jn12Built", ShapeshifterJsonNativeStories::built));

    private ShapeshifterJsonNativeStories() {
        // Static utility
    }

    /// Adds the stories to the registry.
    ///
    /// @param registry The registry to add to.
    public static void addTo(final StoryRegistry registry) {
        Walkthrough.register(registry, TITLE, ShapeshifterJsonNativeStories.class, STAGES,
                Walkthrough.routes(Walkthrough.emptyTrace(SAMPLE_TEXT), TRIAL),
                Walkthrough.routes(TRACE, TRIAL));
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
    /// is what a json match with no route reads (ruling P2).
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

    /// Step 4. The `records` mode, dispatched from the document where it is made (design 47 C),
    /// and `record` in it. The template arrives with an empty regex and its match line open;
    /// Escape leaves the line, since its match is not to be a pattern at all.
    private static void recordTemplate(final Play play, final Play screen) {
        Walkthrough.addMode(play, "records");
        Walkthrough.dispatchFromDocument(play, screen, null);
        play.click(Walkthrough.modeAddLink(play));
        Walkthrough.named(play, "record");
        play.waitFor(() -> play.expect(play.getByLabelText("Match pattern")).toHaveFocus());
        play.keyboard("{Escape}");
    }

    /// Step 5. The kind, chosen on the match line (F5): json arrives as each top-level value, with
    /// its fields as read, which for JSON lines is already the right route (F2). Enter takes it,
    /// and replacing a regex no one had written is not asked about. The body being empty, Enter
    /// goes on into it with a card open (design 47 B); the fields come first, so it is closed.
    private static void jsonKind(final Play play, final Play screen) {
        play.click(play.querySelector(ShapeshifterEditorStories.MATCH_OPEN));
        play.waitFor(() -> play.expect(play.getByLabelText("Match pattern")).toHaveFocus());
        ShapeshifterEditorStories.pickFromBox(play, screen, play.getByLabelText("Kind of match"), "json");
        play.waitFor(() -> play.expect(play.getByLabelText("Match route")).toHaveFocus());
        play.expect(play.getByLabelText("Match route")).toHaveValue("");
        play.keyboard("{Enter}");
        play.waitFor(() -> play.expect(play.getByLabelText(Walkthrough.ENTRY)).toHaveFocus());
        play.keyboard("{Escape}");
        play.waitFor(() -> play.expect(play.querySelector(ShapeshifterEditorStories.MATCH_CHIP))
                .toHaveTextContent("select each top-level value · fields as read"));
        play.expect(play.spy(ScreenHarness.CONFIRM_SPY)).not().toHaveBeenCalled();
    }

    /// Step 6. The five fields, in the fixture's order, each through the name prompt in the
    /// workbench, where a reader's fields are listed (F2).
    private static void fields(final Play play, final Play screen) {
        play.click(ShapeshifterEditorStories.workbenchButton(play));
        play.waitFor(() -> play.expect(play.getByLabelText("Match kind")).toHaveValue("json"));
        play.expect(play.getByText("each top-level value", ".edit-form__hint")).toBeVisible();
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

    /// Step 7. The match tried on the sample (F3): every record the reader reads is marked where it
    /// lies, before a line of output is written.
    private static void trial(final Play play, final Play screen) {
        play.waitFor(() -> play.expect(play.querySelector(SAMPLE_MARK)).toBeVisible());
        play.waitFor(() -> play.expect(play.getByRole("button", TextMatch.regex("^Sample 3 matches")))
                .toBeVisible());
    }

    /// Step 8. The record's line, typed as one and split into its cards (design 47 A): the five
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

    /// Step 9. The envelope's opening tag, moved above the dispatch it wraps. The root's row is
    /// `document` in the panel whatever it is called (design 46 §5.9), so it is found by that.
    private static void openTag(final Play play, final Play screen) {
        ShapeshifterEditorStories.selectTemplate(play, "document");
        play.waitFor(() -> play.expect(ShapeshifterEditorStories.addLink(play)).toBeInTheDocument());
        Walkthrough.enter(play, "<records>\\n");
        play.keyboard("{Escape}");
        play.click(play.getByRole("button", "Move the selected instruction up"));
    }

    /// Step 10. The dispatch, made from the mode at step 4: the card says where it goes.
    private static void dispatch(final Play play, final Play screen) {
        play.expect(play.getByText(TextMatch.containing("in mode records"), ".body-card__literal")).toBeVisible();
    }

    /// Step 11. The closing tag, which lands at the end where it belongs.
    private static void closeTag(final Play play, final Play screen) {
        Walkthrough.enter(play, "</records>\\n");
    }

    /// Step 12, the keystone (design 46 §3): the project the editor is holding, read off the wire,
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
