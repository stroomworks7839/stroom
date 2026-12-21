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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// `only-match`: which of a template's matches produce output.
///
/// **By default this is not DS3's `onlyMatch`, and the names colliding is a trap.** A match
/// limit counts *this* template's matches: the others are taken and say nothing. DS3's attribute
/// counts the *parent's* — "only when my parent is on its second match" — which a limit says with
/// `"of": "parent"` (design 51 M10), and then the template is no candidate at the parent's other
/// matches, so the next is tried. Both are pinned here.
///
/// **Written because nothing tested it.** `TestProjectReader` pins the parsing, the
/// two fixtures named `*_only_match` carried the DS3 attribute and so compiled to guards
/// until design 51 step 4c, and no native fixture set `match-limits.only-match` at all.
/// Disabling the filter in `Level` passed the entire suite, which is how the gap was found: the conversion of the
/// compiled form to an `int[]` would have been unverifiable without this (design 33 §11).
class TestOnlyMatch {

    private static String run(final String onlyMatch, final String input) {
        final String json = """
                {
                  "name": "only", "version": 3,
                  "source": {"dispatch": "lax", "buffer-size": 2000, "ignore-errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                     "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "line"}}]},
                    {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
                     "match": {"regex": {"pattern": "[a-z]+"}}LIMITS,
                     "body": [{"value-of": {"parts": [{"text": "["},
                                                      {"capture": {"group": 0}},
                                                      {"text": "]"}]}}]}
                  ]
                }
                """.replace("LIMITS", onlyMatch == null
                ? ""
                : ", \"match-limits\": {\"only-match\": " + onlyMatch + "}");

        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        Shapeshifter.run(Shapeshifter.compile(ProjectReader.read(json)),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(output));
        return output.toString(StandardCharsets.UTF_8);
    }

    @Test
    void withoutOnlyMatchEveryMatchProducesOutput() {
        assertThat(run(null, "aa bb cc dd")).contains("[aa]", "[bb]", "[cc]", "[dd]");
    }

    @Test
    void onlyTheNamedMatchesProduceOutput() {
        final String out = run("[1, 3]", "aa bb cc dd");
        assertThat(out).contains("[aa]", "[cc]");
        assertThat(out).doesNotContain("[bb]", "[dd]");
    }

    /// One index is the common case, and the one the compiled `int[]` is sized for.
    @Test
    void oneIndexIsHonoured() {
        final String out = run("[2]", "aa bb cc");
        assertThat(out).contains("[bb]");
        assertThat(out).doesNotContain("[aa]", "[cc]");
    }

    // Lines, each a match of the line template, whose words are dispatched into a mode where the
    // first template counts its parent's matches, the line's, and the second takes any word
    private static String runOfParent(final String limits, final String input) {
        return ranOfParent(limits, input, "").getFirst().text();
    }

    // The output first, as a message's text, and then the run's messages; the line mode's templates
    // led by any given
    private static List<Message> ranOfParent(final String limits, final String input, final String before) {
        final String json = """
                {
                  "name": "parent", "version": 5,
                  "source": {"dispatch": "lax", "buffer-size": 2000, "ignore-errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                     "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "line"}}]},
                    BEFORE{"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
                     "match": {"regex": {"pattern": "[^\\n]*\\n"}},
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "word"}}]},
                    {"id": "00000000-0000-0000-0000-000000000003", "name": "chosen", "mode": "word",
                     "match": {"regex": {"pattern": "[a-z]+"}}, "match-limits": LIMITS,
                     "body": [{"value-of": {"parts": [{"text": "["}, {"capture": {"group": 0}}, {"text": "]"}]}}]},
                    {"id": "00000000-0000-0000-0000-000000000004", "name": "other", "mode": "word",
                     "match": {"regex": {"pattern": "[a-z]+"}},
                     "body": [{"value-of": {"parts": [{"text": "("}, {"capture": {"group": 0}}, {"text": ")"}]}}]}
                  ]
                }
                """.replace("LIMITS", limits).replace("BEFORE", before);
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.run(Shapeshifter.compile(ProjectReader.read(json)),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(output));
        final List<Message> ran = new ArrayList<>();
        ran.add(new Message(Severity.INFO, output.toString(StandardCharsets.UTF_8)));
        ran.addAll(messages);
        return ran;
    }

    /// Of the parent's count, a template is no candidate at the parent's other matches: the next
    /// template takes what it would have, where of its own it would have taken them in silence.
    @Test
    void ofTheParentsCountATemplateIsACandidateOnlyAtThoseOfItsParentsMatches() {
        assertThat(runOfParent("{\"only-match\": [2], \"of\": \"parent\"}", "aa\nbb\ncc\n"))
                .contains("(aa)", "[bb]", "(cc)")
                .doesNotContain("[aa]", "(bb)", "[cc]");
        // Its own count, the second match of each line, which has one: taken in silence
        assertThat(runOfParent("{\"only-match\": [2]}", "aa\nbb\ncc\n"))
                .doesNotContain("aa", "bb", "cc");
    }

    /// A template the parent's count kept from being tried has no minimum to fall short of: its
    /// min-match is judged only where it was a candidate.
    @Test
    void ofTheParentsCountItsMinimumIsJudgedOnlyWhereItWasTried() {
        final List<Message> ran = ranOfParent("{\"min-match\": 1, \"only-match\": [1], \"of\": \"parent\"}",
                "ab\ncd\n", "");
        assertThat(ran.getFirst().text()).contains("[ab]", "(cd)");
        assertThat(ran.subList(1, ran.size())).extracting(Message::text)
                .noneMatch(text -> text.contains("did not match the required number of times"));
    }

    /// An eater's match is not counted, in its own level's place either: after a comment the eater
    /// took, the second line is the parent's second match, not its third.
    @Test
    void ofTheParentsCountAnEatersMatchIsNoPlace() {
        final String eater = """
                {"id": "00000000-0000-0000-0000-000000000009", "name": "comment", "mode": "line", "consume": true,
                 "match": {"regex": {"pattern": "#[^\\n]*\\n"}}, "body": []},
                """;
        assertThat(ranOfParent("{\"only-match\": [2], \"of\": \"parent\"}", "#c\naa\nbb\ncc\n", eater)
                .getFirst().text()).contains("(aa)", "[bb]", "(cc)").doesNotContain("[aa]", "(bb)", "[cc]");
    }

    /// Its maximum still counts its own matches, here those of the parent's second, the line.
    @Test
    void ofTheParentsCountItsMaximumCountsItsOwn() {
        assertThat(runOfParent("{\"max-match\": 1, \"only-match\": [2], \"of\": \"parent\"}",
                "aa\nbb cc\ndd\n"))
                .contains("(aa)", "[bb]", "(cc)", "(dd)")
                .doesNotContain("[cc]");
    }

    /// The document's template is matched once, at no parent's match, and is refused a count of one.
    @Test
    void theDocumentsTemplateIsRefusedACountOfItsParents() {
        final String json = """
                {"name": "doc", "version": 5, "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "match-limits": {"only-match": [1], "of": "parent"}}]}
                """;
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(json)))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("the document's template");
    }

    /// The indices are one-based, so zero selects nothing at all.
    @Test
    void indicesAreOneBased() {
        assertThat(run("[4]", "aa bb cc")).doesNotContain("[aa]", "[bb]", "[cc]");
    }
}
