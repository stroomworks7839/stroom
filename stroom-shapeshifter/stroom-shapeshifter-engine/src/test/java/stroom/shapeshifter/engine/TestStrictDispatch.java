/*
 * Copyright 2016-2026 Crown Copyright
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

package stroom.shapeshifter.engine;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Message;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/// D36's dispatch modes, behaviourally: the cursor moves only by matching at it, skipping is
/// authored, and the modes are named points in the unbundled control-flow space
/// (`design/11-strict-dispatch.md`).
class TestStrictDispatch {

    private record Run(String output, List<Message> messages) {

    }

    private static Run run(final String json, final String input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(json)),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(output));
        return new Run(output.toString(StandardCharsets.UTF_8), messages);
    }

    /// A version-4 project: one source template applying mode "row", plus the given rows. Any and
    /// classify work over a content whole, which the input is not: under them the input is taken
    /// whole by a strict template first, which hands its match to mode "row".
    private static String project(final int version, final String dispatch, final String rows) {
        if ("any".equals(dispatch) || "classify".equals(dispatch)) {
            return project(version, null, """
                    {"id": "00000000-0000-0000-0000-0000000000aa", "name": "whole", "mode": "row",
                     "match": {"all": {}},
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "item", "dispatch": "DISPATCH"}}]},
                    """.replace("DISPATCH", dispatch) + rows.replace("\"mode\": \"row\"", "\"mode\": \"item\""));
        }
        return """
                {
                  "name": "dispatch", "version": VERSION,
                  "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row"DISPATCH}}]},
                    ROWS
                  ]
                }
                """
                .replace("VERSION", String.valueOf(version))
                .replace("DISPATCH", dispatch == null ? "" : ", \"dispatch\": \"" + dispatch + "\"")
                .replace("ROWS", rows);
    }

    private static String row(final String id, final String name, final String pattern,
                              final String extra, final String body) {
        return """
                {"id": "00000000-0000-0000-0000-0000000000ID", "name": "NAME", "mode": "row",
                 "match": {"regex": {"pattern": "PATTERN"}}EXTRA,
                 "body": [BODY]}"""
                .replace("ID", id).replace("NAME", name).replace("PATTERN", pattern)
                .replace("EXTRA", extra).replace("BODY", body);
    }

    private static String emit(final String tag) {
        return """
                {"value-of": {"parts": [{"text": "[TAG:"}, {"capture": {"group": 1}}, {"text": "]"}]}}"""
                .replace("TAG", tag);
    }

    // -----------------------------------------------------------------------------------
    // The dispatch default and the strict rule
    // -----------------------------------------------------------------------------------

    @Test
    void laxSkipsWithAReport() {
        // What a migrated DS3 configuration asks for by saying so: an unanchored match past the
        // cursor consumes the skip, reported. It was the version that chose this until design/11
        // §10; now only the word does, which is why this test says "lax" and not "version 3".
        final Run result = run(project(4, "lax",
                row("02", "field", "x=([0-9])", "", emit("X"))), "junk x=1");
        assertThat(result.output()).isEqualTo("[X:1]");
        assertThat(result.messages()).anyMatch(m ->
                m.text().contains("failed to match from the start"));
    }

    /// Under lax a pattern tree searches past the cursor, but the same pattern as the one part of a
    /// match sequence frames a record at the cursor and never searches: a sequence is not the
    /// one-part case of a single pattern.
    @Test
    void underLaxAOnePartSequenceMatchesOnlyAtTheCursor() {
        final String single = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "field", "mode": "row",
                 "match": {"pattern": {"regex": "x=[0-9]"}},
                 "body": [{"text": "[S]"}]}""";
        final String sequence = single.replace("{\"pattern\": {\"regex\": \"x=[0-9]\"}}",
                "{\"parts\": [{\"pattern\": {\"regex\": \"x=[0-9]\"}}]}");

        assertThat(run(project(4, "lax", single), "junk x=1").output()).isEqualTo("[S]");
        assertThat(run(project(4, "lax", sequence), "junk x=1").output()).isEmpty();
        assertThat(run(project(4, "lax", sequence), "x=1").output()).isEqualTo("[S]");
    }

    /// What an eater searches past under lax was not eaten, and is reported as any skip is (design 53
    /// W9): only its own match is the authored skip.
    @Test
    void laxReportsWhatAnEaterSkips() {
        final Run result = run(project(4, "lax",
                row("02", "comment", "#[a-z]+;", ", \"consume\": true", emit("C"))
                + ",\n" + row("03", "field", "x=([0-9]);", "", emit("X"))), "junk#c;x=1;");
        assertThat(result.output()).isEqualTo("[C:][X:1]");
        assertThat(result.messages()).extracting(Message::text)
                .containsExactly("Expression 'comment' failed to match from the start of the content. Skipped: [junk]");
        // And a level nested in a match, as the input's own is not
        final String nested = project(4, null, """
                {"id": "00000000-0000-0000-0000-000000000009", "name": "line", "mode": "row",
                 "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
                 "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "in",
                                               "dispatch": "lax"}}]},
                """ + row("02", "comment", "#[a-z]+;", ", \"consume\": true", emit("C")).replace("\"row\"", "\"in\"")
                + ",\n" + row("03", "field", "x=([0-9]);", "", emit("X")).replace("\"row\"", "\"in\""));
        final Run inner = run(nested, "junk#c;x=1;\n");
        assertThat(inner.output()).isEqualTo("[C:][X:1]");
        assertThat(inner.messages()).extracting(Message::text)
                .containsExactly("Expression 'comment' failed to match from the start of the content. Skipped: [junk]");
    }

    /// Under any, an eater's match is cut out and its body runs, as under every other dispatch.
    @Test
    void underAnyAnEatersBodyRuns() {
        final Run result = run(project(4, "any",
                row("02", "comment", "(#[a-z]+);", ", \"consume\": true",
                        "{\"value-of\": {\"parts\": [{\"text\": \"<\"}, {\"capture\": {\"group\": 1}},"
                        + " {\"text\": \">\"}]}}")
                + ",\n" + row("03", "field", "x=([0-9]);", "", emit("X"))), "x=1;#c;x=2;");
        assertThat(result.output()).isEqualTo("<#c>[X:1][X:2]");
        assertThat(result.messages()).isEmpty();
    }

    // A project of the given buffer and dispatch whose templates are the rows given, in mode "row"
    private static String windowed(final int bufferSize, final String dispatch, final String rows) {
        return project(4, dispatch, rows).replace("\"buffer_size\": 2000", "\"buffer_size\": " + bufferSize);
    }

    // The same input run whole, and streamed through the window, which must make no difference
    private static void sameWholeAndStreamed(final String json, final String input, final String expected) {
        final ByteArrayOutputStream whole = new ByteArrayOutputStream();
        final List<Message> wholeMessages = Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read(json)),
                input.getBytes(StandardCharsets.UTF_8), new XmlByteSink(whole));
        final Run streamed = run(json, input);
        assertThat(whole.toString(StandardCharsets.UTF_8)).isEqualTo(expected);
        assertThat(streamed.output()).isEqualTo(expected);
        assertThat(streamed.messages()).isEqualTo(wholeMessages);
    }

    /// The buffer bounds memory and decides nothing: a record up to half of it is matched whole
    /// wherever the window falls, as DS3's half-full refill has it (design 53 W12). A record that
    /// may run on over continuation lines is not cut where the window ends.
    @Test
    void aRecordUpToHalfTheBufferIsMatchedWholeWhereverTheWindowFalls() {
        final String json = windowed(4096, null,
                row("02", "rec", "[a-z]=([^\\n]*)\\n(?:\\t[^\\n]*\\n)*", "", emit("R")));
        sameWholeAndStreamed(json, "x=1\n\tcont\n".repeat(1000), "[R:1]".repeat(1000));
    }

    /// Nor does the window's edge decide which template wins: the first template is not passed over
    /// for want of bytes it would have had whole, under strict, lax or lexer.
    @Test
    void theWindowsEdgeDecidesNoTemplatesTurn() {
        for (final String dispatch : List.of("strict", "lax", "lexer")) {
            final String json = windowed(20, dispatch,
                    row("02", "rec", "(a+b)\\n", "", emit("R")) + ",\n" + row("03", "a", "(a)", "", emit("A")));
            sameWholeAndStreamed(json, "aaaaaaab\n".repeat(4), "[R:aaaaaaab]".repeat(4));
        }
    }

    /// Under classify a template that matches runs as its first match (design 53 W8), so the lists its
    /// captures fill restart there, as E19 restarts them at a first match under any dispatch: a second
    /// template capturing into the same list leaves only its own.
    @Test
    void classifyRestartsAMatchingTemplatesListsAsAFirstMatchDoes() {
        final String json = """
                {"name": "lists", "version": 5,
                 "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
                   "declarations": [{"name": "tags", "type": "list"}],
                   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "tag",
                                                 "dispatch": "classify"}},
                            {"value-of": {"parts": [{"size": {"of": "tags"}}]}}]},
                  {"id": "00000000-0000-0000-0000-000000000003", "name": "a", "mode": "tag",
                   "match": {"regex": {"pattern": "a"}}, "captures": [{"name": "tags", "select": {"group": 0}}],
                   "body": []},
                  {"id": "00000000-0000-0000-0000-000000000004", "name": "b", "mode": "tag",
                   "match": {"regex": {"pattern": "b"}}, "captures": [{"name": "tags", "select": {"group": 0}}],
                   "body": []}]}
                """;
        assertThat(run(json, "ab\na\n").output()).isEqualTo("11");
    }

    /// Any and classify work over a content whole, which the input, read a buffer at a time, is not:
    /// the input dispatched with either is refused, said on the document's apply-templates or
    /// inherited from the source's dispatch, with a document template or without (design 53 W11).
    @Test
    void anyAndClassifyAreRefusedAsTheInputsDispatch() {
        final String document = """
                {"name": "dispatch", "version": 5,
                 "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"SOURCE},
                 "templates": [DOCUMENT
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "field", "mode": "row",
                   "match": {"regex": {"pattern": "x"}}, "body": []}]}
                """;
        final String apply = """
                {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                 "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                               "mode": "row"DISPATCH}}]},""";
        for (final String dispatch : List.of("any", "classify")) {
            final String said = "The input is dispatched with " + dispatch + ", which works over its content whole,"
                                + " but the input is read a buffer at a time and has no whole to give it. Dispatch"
                                + " the input strict, lax or lexer into its records, and say " + dispatch + " on the"
                                + " apply-templates that dispatches a record's content.";
            final String inherited = "The input is dispatched with " + dispatch + ", the source's dispatch, which"
                                     + " works over its content whole, but the input is read a buffer at a time and"
                                     + " has no whole to give it. Dispatch the input (the source's dispatch) strict,"
                                     + " lax or lexer into its records, and say " + dispatch + " on the"
                                     + " apply-templates that dispatches a record's content.";
            final String onTheApply = document.replace("SOURCE", "").replace("DOCUMENT",
                    apply.replace("DISPATCH", ", \"dispatch\": \"" + dispatch + "\""));
            final String fromTheSource = document.replace("SOURCE", ", \"dispatch\": \"" + dispatch + "\"")
                    .replace("DOCUMENT", apply.replace("DISPATCH", ""));
            final String noDocument = document.replace("SOURCE", ", \"dispatch\": \"" + dispatch + "\"")
                    .replace("DOCUMENT", "").replace("\"mode\": \"row\",", "");
            assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(onTheApply))).as(dispatch)
                    .isInstanceOf(ConfigException.class).hasMessage(said);
            assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(fromTheSource))).as(dispatch)
                    .isInstanceOf(ConfigException.class).hasMessage(inherited);
            assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(noDocument))).as(dispatch)
                    .isInstanceOf(ConfigException.class).hasMessage(inherited);
            // Said on the document's apply, strict, the source's any or classify is every nested one's
            assertThat(Shapeshifter.compile(ProjectReader.read(document
                    .replace("SOURCE", ", \"dispatch\": \"" + dispatch + "\"")
                    .replace("DOCUMENT", apply.replace("DISPATCH", ", \"dispatch\": \"strict\""))))
                    .templates()).hasSize(2);
        }
    }

    /// Classify applies a template's limits as a mode of records does (design 53 W8): max_match 0
    /// and an only_match its one match is not run no body, and a min_match it falls short of is
    /// said; the template that runs, runs as its first match.
    @Test
    void classifyAppliesMatchLimits() {
        final Run result = run(project(4, "classify",
                row("02", "never", "(a)", ", \"match_limits\": {\"max_match\": 0}", emit("N"))
                + ",\n" + row("03", "second", "(a)", ", \"match_limits\": {\"only_match\": [2]}", emit("S"))
                + ",\n" + row("04", "needed", "(z)", ", \"match_limits\": {\"min_match\": 1}", emit("Z"))
                + ",\n" + row("05", "first", "(a)", "",
                        "{\"value-of\": {\"parts\": [{\"text\": \"[F:\"}, {\"function\": {\"name\":"
                        + " \"matchCount\"}}, {\"text\": \"]\"}]}}")), "abc");
        assertThat(result.output()).isEqualTo("[F:1]");
        assertThat(result.messages()).extracting(Message::text)
                .containsExactly("Expression 'needed' did not match the required number of times (match count: 0)");
    }

    @Test
    void strictIsTheDefaultAndTheCursorNeverMovesImplicitly() {
        // The same configuration saying nothing: nothing matches at the cursor, nothing moves,
        // and the content is reported unmatched instead of silently searched. The version is
        // immaterial to this now — a configuration that says nothing is strict at any version.
        final Run result = run(project(4, null,
                row("02", "field", "x=([0-9])", "", emit("X"))), "junk x=1");
        assertThat(result.output()).isEmpty();
        assertThat(result.messages()).anyMatch(m ->
                m.text().contains("failed to match all of the content"));
    }

    @Test
    void aVersionThreeConfigurationSayingNothingIsStrictToo() {
        // The regression the change could have left behind: before design/11 §10 this exact
        // configuration ran lax because of its version alone, and silently searched.
        final Run result = run(project(3, null,
                row("02", "field", "x=([0-9])", "", emit("X"))), "junk x=1");
        assertThat(result.output()).isEmpty();
        assertThat(result.messages()).anyMatch(m ->
                m.text().contains("failed to match all of the content"));
    }

    @Test
    void strictLevelIteratesWithAnAuthoredLineEater() {
        // The idiomatic strict shape: anchored fields, and a consume-marked line eater whose
        // body says what it swallowed. Skipping is visible, intentional, and reported by the
        // author rather than the engine.
        final Run result = run(project(4, null,
                row("02", "field", "a=([0-9])\\n", "", emit("A")) + ",\n"
                + row("03", "junk_line", "[^\\n]*\\n", ", \"consume\": true",
                        """
                        {"emit-error": {"severity": "warning",
                         "message": {"parts": [{"text": "unrecognised line: "},
                                               {"capture": {"group": 0}}]}}}""")),
                "a=1\nzzz\na=2\n");
        assertThat(result.output()).isEqualTo("[A:1][A:2]");
        assertThat(result.messages()).anyMatch(m ->
                m.severity() == Severity.WARNING && m.text().equals("unrecognised line: zzz\n"));
        assertThat(result.messages()).noneMatch(m ->
                m.text().contains("failed to match all of the content"));
    }

    @Test
    void eatersTakeNoMatchLimits() {
        // An eater's matches do not count, so a limit would limit nothing, and an eater is never
        // pruned (11/R3): any limit on one is refused, each kind alone
        for (final String limits : List.of("{\"max_match\": 1}", "{\"min_match\": 1}", "{\"only_match\": [1]}",
                "{\"only_match\": [1], \"of\": \"parent\"}")) {
            final String json = project(4, null,
                    row("02", "eat", "x;", ", \"match_limits\": " + limits + ", \"consume\": true", ""));
            assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(json)))
                    .as(limits)
                    .isInstanceOf(ConfigException.class)
                    .hasMessage("Template 'eat' is marked consume but has match limits: an eater's matches do not"
                                + " count, so there is nothing for them to limit");
        }
        // Unlimited, as a template with none is written, is no limit
        assertThat(run(project(4, null, row("02", "eat", "x;",
                ", \"match_limits\": {\"min_match\": 0, \"max_match\": -1}, \"consume\": true", "")),
                "x;x;x;").output()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"strict", "lexer", "lax", "any"})
    void aMatchThatTakesNothingIsNoMatchAndTheNextTemplateIsTried(final String dispatch) {
        // Taken, it could not move the level; as DS3 has it, it is no match there. The author is
        // warned once, however often it is asked.
        final Run result = run(project(5, dispatch,
                row("02", "empty", "x*", "", emit("X")) + ",\n" + row("03", "y", "(y)", "", emit("Y"))), "yyy");
        assertThat(result.output()).isEqualTo("[Y:y][Y:y][Y:y]");
        assertThat(result.messages()).extracting(Message::severity, Message::text).containsExactly(tuple(
                Severity.WARNING,
                "Template 'empty' matched but took nothing, which is no match: the next template is tried there."));
    }

    @ParameterizedTest
    @ValueSource(strings = {"strict", "lexer", "lax", "any"})
    void aMatchThatTakesNothingIsNoMatchInALevelNestedInAMatch(final String dispatch) {
        final String nested = project(5, null, """
                {"id": "00000000-0000-0000-0000-000000000009", "name": "line", "mode": "row",
                 "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
                 "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "in",
                                               "dispatch": "DISPATCH"}}]},
                """.replace("DISPATCH", dispatch)
                + row("02", "empty", "x*", "", emit("X")).replace("\"row\"", "\"in\"")
                + ",\n" + row("03", "y", "(y)", "", emit("Y")).replace("\"row\"", "\"in\""));
        final Run result = run(nested, "yy\ny\n");
        assertThat(result.output()).isEqualTo("[Y:y][Y:y][Y:y]");
        // Once for each content the level is handed
        assertThat(result.messages()).extracting(Message::severity).containsExactly(Severity.WARNING, Severity.WARNING);
    }

    @ParameterizedTest
    @ValueSource(strings = {"strict", "lexer", "lax", "any"})
    void aMatchThatTakesNothingAndNothingElseLeavesTheContentUnmatched(final String dispatch) {
        final Run result = run(project(5, dispatch, row("02", "empty", "x*", "", emit("X"))), "yyy");
        assertThat(result.output()).isEmpty();
        assertThat(result.messages()).extracting(Message::text)
                .containsExactly(
                        "Template 'empty' matched but took nothing, which is no match: the next template is"
                        + " tried there.",
                        "Expressions failed to match all of the content. Unmatched: [yyy]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"strict", "lexer", "lax"})
    void aMatchWithEmptyContentRunsItsBody(final String dispatch) {
        final Run result = run(project(5, dispatch, row("02", "field", "([a-z]*);", "", emit("F"))), "a;;b;");
        assertThat(result.output()).isEqualTo("[F:a][F:][F:b]");
        assertThat(result.messages()).isEmpty();
    }

    @Test
    @Timeout(30)
    void aLaxMatchPastTheCursorWhoseAdvanceEndsAtItTakesNothing() {
        // Found by a search, it would leave the cursor where it was, for ever
        final String rows = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "c", "mode": "row",
                 "match": {"regex": {"pattern": "(?<=^(q?)ab)(c)", "advance": 1}},
                 "body": [{"value-of": {"parts": [{"text": "[C]"}]}}]}""";
        final Run result = run(project(5, "lax", rows), "abcabc");
        assertThat(result.output()).isEmpty();
        assertThat(result.messages()).extracting(Message::text).containsExactly(
                "Template 'c' matched but took nothing, which is no match: the next template is tried there.",
                "Expressions failed to match all of the content. Unmatched: [abcabc]");
    }

    @Test
    void anEaterWithEmptyContentRunsItsBody() {
        final Run result = run(project(5, "lax",
                row("02", "eat", "((?=b))", ", \"consume\": true", emit("E")) + ",\n"
                + row("03", "b", "(b)", "", emit("B"))), "cab");
        assertThat(result.output()).isEqualTo("[E:][B:b]");
    }

    @Test
    void aLaxMatchThatTakesNothingPastTheCursorRunsItsBody() {
        final Run result = run(project(5, "lax",
                row("02", "z", "((?=b))", "", emit("Z")) + ",\n" + row("03", "b", "(b)", "", emit("B"))), "cab");
        assertThat(result.output()).isEqualTo("[Z:][B:b]");
    }

    // -----------------------------------------------------------------------------------
    // The other modes
    // -----------------------------------------------------------------------------------

    @Test
    void classifyRunsEveryMatchingTemplateAndConsumesNothing() {
        final Run result = run(project(4, "classify",
                row("02", "has_a", "a", "", "{\"value-of\": {\"parts\": [{\"text\": \"[A]\"}]}}") + ",\n"
                + row("03", "has_b", "b", "", "{\"value-of\": {\"parts\": [{\"text\": \"[B]\"}]}}") + ",\n"
                + row("04", "has_c", "c", "", "{\"value-of\": {\"parts\": [{\"text\": \"[C]\"}]}}")),
                "xaxb");
        assertThat(result.output()).isEqualTo("[A][B]");
        // A mode that consumes nothing cannot leave anything unmatched.
        assertThat(result.messages()).noneMatch(m -> m.severity() == Severity.ERROR);
    }

    /// Under classify, a template's conditions see what an earlier sibling captured for the same
    /// content: every template runs on the one content in list order, and reading what an earlier
    /// one set is what classify is for (design 51, step 4d). This replaces design 27 ruling 11,
    /// which had the guard decided once on the way in. Without has_a's match, has_b's conditions
    /// fail, so the capture is what lets has_b run.
    @Test
    void classifyConditionsSeeAnEarlierSiblingsCapture() {
        final String json = project(4, "classify",
                row("02", "has_a", "a", ", \"captures\": [{\"name\": \"seen\", \"select\": {\"group\": 0}}]",
                        "{\"value-of\": {\"parts\": [{\"text\": \"[A]\"}]}}") + ",\n"
                + row("03", "has_b", "b", "", "{\"value-of\": {\"parts\": [{\"text\": \"[B]\"}]}}")
                        .replace("{\"pattern\": \"b\"}}", "{\"pattern\": \"b\"}, \"conditions\": {\"test\":"
                                 + " {\"exists\": {\"select\": {\"parts\": [{\"capture\": {\"var_id\": \"seen\","
                                 + " \"group\": 0}}]}}}}}"))
                .replace("\"match\": \"source\",",
                        "\"match\": \"source\", \"declarations\": [{\"name\": \"seen\", \"type\": \"scalar\"}],");
        assertThat(run(json, "xaxb").output()).isEqualTo("[A][B]");
        assertThat(run(json, "xb").output()).isEmpty();
    }

    @Test
    void lexerTakesTheLongestMatchAndTiesGoToListOrder() {
        // "ab" then "a": under strict's first-match the short template would shadow the long
        // one; maximal munch picks the longest at each position.
        final Run result = run(project(4, "lexer",
                row("02", "short", "a", "", "{\"value-of\": {\"parts\": [{\"text\": \"[A]\"}]}}") + ",\n"
                + row("03", "long", "ab", "", "{\"value-of\": {\"parts\": [{\"text\": \"[AB]\"}]}}")),
                "aba");
        assertThat(result.output()).isEqualTo("[AB][A]");
    }

    @Test
    void fatalEmissionAbortsTheRun() {
        final Run result = run(project(4, null,
                row("02", "field", "a=([0-9])\\n", "", emit("A") + ",\n"
                        + """
                        {"emit-error": {"severity": "fatal",
                         "message": {"parts": [{"text": "stop everything"}]}}}""")),
                "a=1\na=2\n");
        // The first match emitted, the fatal fired, the second record never ran.
        assertThat(result.output()).isEqualTo("[A:1]");
        assertThat(result.messages().getLast().severity()).isEqualTo(Severity.FATAL);
        assertThat(result.messages().getLast().text()).isEqualTo("stop everything");
    }

    // -----------------------------------------------------------------------------------
    // Compile-time rules
    // -----------------------------------------------------------------------------------

    @Test
    void consumeTemplatesMayNotDeclareCaptures() {
        final String json = project(4, null,
                row("02", "eater", "[^\\n]*\\n",
                        ", \"consume\": true, \"captures\": [{\"name\": \"junk\", \"select\": {\"group\": 0}}]", ""));
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(json)))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("eater")
                .hasMessageContaining("no index to bind");
    }

    @Test
    void anyModeExcisesTheMatchAndKeepsThePrefix() {
        // List priority over data position: A is listed first, so it wins the first pass even
        // though B sits earlier in the buffer — and B's content survives the excision to win
        // the second. The leftover that matched nobody is reported.
        final Run result = run(project(4, "any",
                row("02", "a", "a=([0-9]);", "", emit("A")) + ",\n"
                + row("03", "b", "b=([0-9]);", "", emit("B"))),
                "b=1;a=2;x");
        assertThat(result.output()).isEqualTo("[A:2][B:1]");
        assertThat(result.messages()).anyMatch(m ->
                m.severity() == Severity.ERROR && m.text().contains("Unmatched: [x]"));
    }

    /// A match that cannot move a full window is the template's fault, said so, and not the
    /// window's: what is left is reported without telling the author to grow the buffer.
    @Test
    void aZeroAdvanceInAFullWindowDoesNotBlameTheBuffer() {
        final Run result = run(project(5, null, row("02", "empty", "x*", "", emit("X")))
                .replace("\"buffer_size\": 2000", "\"buffer_size\": 16"), "y".repeat(40));

        assertThat(result.messages()).extracting(Message::text)
                .anyMatch(text -> text.contains("matched but took nothing"))
                .anyMatch(text -> text.startsWith("Expressions failed to match all of the content."))
                .noneMatch(text -> text.contains("buffer_size"));
    }

    @Test
    void lineAnchoredPatternsInStrictLevelsDrawAWarning() {
        final Run result = run(project(4, null,
                row("02", "field", "(?m)^a=([0-9])\\n", "", emit("A"))), "a=1\n");
        // The pattern still works — ^ holds at the cursor — but the compiler says what the
        // line anchor does not do here.
        assertThat(result.output()).isEqualTo("[A:1]");
        assertThat(result.messages()).anyMatch(m ->
                m.severity() == Severity.WARNING && m.text().contains("line-anchored"));
    }

    /// With no document template, the input goes to the default mode under the source's dispatch,
    /// strict unless it says otherwise, and its templates are linted as any strict mode's are.
    @Test
    void lineAnchoredPatternsInTheDefaultModeAtTheRootDrawAWarning() {
        final String json = """
                {"name": "rootless", "version": 5,
                 "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"DISPATCH},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "field",
                   "match": {"regex": {"pattern": "(?m)^a=([0-9])\\n"}},
                   "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}]}
                """;
        assertThat(run(json.replace("DISPATCH", ""), "a=1\n").messages()).extracting(Message::text)
                .containsExactly("Template 'field' uses a line-anchored pattern in a mode dispatched strict or lexer:"
                                 + " it matches at the cursor only, and the line anchor does not make it search"
                                 + " line starts. If line iteration is intended, add a line eater.");
        assertThat(run(json.replace("DISPATCH", ", \"dispatch\": \"lax\""), "a=1\n").messages()).isEmpty();
    }

    /// A pattern tree opening on a line-anchored regex draws the warning a regex template does:
    /// the tree is one pattern, and its line anchor holds at the cursor only as a regex's does.
    @Test
    void aPatternTreeOpeningOnALineAnchorDrawsTheWarning() {
        final String json = """
                {"name": "rootless", "version": 5,
                 "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "field",
                   "match": {"pattern": {"sequence": [{"regex": "LEAD"}, {"regex": "[0-9]\\n"}]}},
                   "body": [{"value-of": {"parts": [{"text": "hit"}]}}]}]}
                """;
        final Run anchored = run(json.replace("LEAD", "(?m)^a="), "a=1\n");
        assertThat(anchored.output()).isEqualTo("hit");
        assertThat(anchored.messages()).extracting(Message::text)
                .containsExactly("Template 'field' uses a line-anchored pattern in a mode dispatched strict or lexer:"
                                 + " it matches at the cursor only, and the line anchor does not make it search"
                                 + " line starts. If line iteration is intended, add a line eater.");
        assertThat(run(json.replace("LEAD", "a="), "a=1\n").messages()).isEmpty();
    }
}
