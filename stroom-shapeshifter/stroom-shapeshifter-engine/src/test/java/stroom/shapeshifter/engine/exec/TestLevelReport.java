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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// What a level says of its content (design 55 S11): a skip where a match searched past the cursor,
/// and at the level's end a template short of its minimum, or else what no pass matched.
class TestLevelReport {

    private static final CompiledProject PROJECT = Shapeshifter.compile(ProjectReader.read("""
            {"name": "report", "version": 5,
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "m"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "needed", "mode": "m",
               "match": {"regex": {"pattern": "z"}}, "match-limits": {"min-match": 2}, "body": []},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "free", "mode": "m",
               "match": {"regex": {"pattern": "y"}}, "body": []},
              {"id": "00000000-0000-0000-0000-000000000004", "name": "quiet", "mode": "q", "ignore-errors": true,
               "match": {"regex": {"pattern": "y"}}, "body": []}]}
            """));

    private final List<Object[]> said = new ArrayList<>();
    private final MessageLog messages = new MessageLog(new Instrument() {
        @Override
        public void onMessage(final long frameId, final Message message, final long inputOffset) {
            said.add(new Object[]{message.severity(), message.text(), inputOffset});
        }
    });
    private final LevelReport report = new LevelReport(messages, Encoding.UTF_8);

    /// A match from the cursor searched past nothing, and says nothing.
    @Test
    void aMatchFromTheCursorSaysNoSkip() {
        report.skipped(template("free").template(), matchAt(0), bytes("yyy"), 0, 10, false);

        assertThat(messages).isEmpty();
    }

    /// A match past the cursor says what it skipped, where the skip begins in the input.
    @Test
    void aSkipIsSaidWhereItBegins() {
        report.skipped(template("free").template(), matchAt(3), bytes("abcy"), 0, 10, false);

        assertThat(said).extracting(m -> m[0], m -> m[1], m -> m[2]).containsExactly(tuple(Severity.ERROR,
                "Expression 'free' failed to match from the start of the content. Skipped: [abc]", 10L));
    }

    /// The preview of a skip is what lies between the cursor and the match, wherever the cursor is.
    @Test
    void aSkipIsPreviewedFromTheCursor() {
        report.skipped(template("free").template(), matchAt(2), bytes("xxxxabcy"), 4, 10, false);

        assertThat(messages).singleElement().extracting(Message::text).isEqualTo(
                "Expression 'free' failed to match from the start of the content. Skipped: [ab]");
    }

    /// A skip is not said under the level's gate, nor under the template's own.
    @Test
    void aSkipIsNotSaidUnderEitherGate() {
        report.skipped(template("free").template(), matchAt(3), bytes("abcy"), 0, 10, true);
        report.skipped(template("quiet").template(), matchAt(3), bytes("abcy"), 0, 10, false);

        assertThat(messages).isEmpty();
    }

    /// A template short of its minimum is said where the level's content begins, and then what no
    /// pass matched is not: the minimum has said what went wrong.
    @Test
    void aMinimumFallenShortOfIsSaidInsteadOfTheUnmatched() {
        report.levelEnded(templates(), new int[]{1, 0}, null, false, bytes("left over"), 0, 9, 4, 7);

        assertThat(said).extracting(m -> m[0], m -> m[1], m -> m[2]).containsExactly(tuple(Severity.ERROR,
                "Expression 'needed' did not match the required number of times (match count: 1)", 4L));
    }

    /// A template the parent's count kept from being tried has no minimum to fall short of.
    @Test
    void aTemplateNotAllowedHasNoMinimum() {
        report.levelEnded(templates(), new int[]{0, 0}, new boolean[]{false, true}, false, bytes(""), 0, 0, 0, 0);

        assertThat(messages).isEmpty();
    }

    /// What no pass matched is said where it begins, unless it is only whitespace or the gate is set.
    @Test
    void theUnmatchedIsSaidUnlessBlankOrGated() {
        report.levelEnded(templates(), new int[]{2, 0}, null, false, bytes("ab\ncd"), 0, 5, 0, 3);
        report.levelEnded(templates(), new int[]{2, 0}, null, false, bytes(" \t\r\n"), 0, 4, 0, 3);
        report.levelEnded(templates(), new int[]{2, 0}, null, true, bytes("ab"), 0, 2, 0, 3);

        assertThat(said).extracting(m -> m[0], m -> m[1], m -> m[2]).containsExactly(tuple(Severity.ERROR,
                "Expressions failed to match all of the content. Unmatched: [ab\\ncd]", 3L));
    }

    /// What no pass matched is previewed from where it begins, not from the content's start.
    @Test
    void theUnmatchedIsPreviewedFromWhereItBegins() {
        report.levelEnded(templates(), new int[]{2, 0}, null, false, bytes("taken|left"), 6, 10, 0, 6);

        assertThat(messages).singleElement().extracting(Message::text)
                .isEqualTo("Expressions failed to match all of the content. Unmatched: [left]");
    }

    /// A stream's level reads on to the input's end for what it did not match, and says it once.
    @Test
    void aStreamsUnmatchedIsReadOnToTheEnd() {
        final InputWindow window = InputWindow.open(new ByteArrayInputStream(bytes("  \n tail")), 4);
        window.refill();
        report.streamEnded(templates(), new int[]{2, 0}, null, false, window, 0, 3);

        assertThat(said).extracting(m -> m[1], m -> m[2]).containsExactly(
                tuple("Expressions failed to match all of the content. Unmatched: [  \\n tail]", 3L));
    }

    /// A stream with nothing but whitespace left, or a minimum fallen short of, says no unmatched.
    @Test
    void aStreamsBlankRestSaysNothing() {
        final InputWindow blank = InputWindow.open(new ByteArrayInputStream(bytes(" \n  \n ")), 4);
        report.streamEnded(templates(), new int[]{2, 0}, null, false, blank, 0, 0);
        assertThat(messages).isEmpty();

        final InputWindow left = InputWindow.open(new ByteArrayInputStream(bytes("left")), 4);
        report.streamEnded(templates(), new int[]{0, 0}, null, false, left, 0, 0);
        assertThat(messages).singleElement().extracting(Message::text).asString().contains("'needed'");
    }

    /// A strict level of records says how many no template took, once, unless a minimum said why.
    @Test
    void recordsUntakenAreSaidOnce() {
        report.recordsEnded(templates(), new int[]{2, 0}, null, false, 1, 3, "m");
        report.recordsEnded(templates(), new int[]{2, 0}, null, false, 4, 2, "m");
        report.recordsEnded(templates(), new int[]{2, 0}, null, true, 4, 2, "m");
        report.recordsEnded(templates(), new int[]{2, 0}, null, false, 0, 0, "m");

        assertThat(messages).extracting(Message::text).containsExactly(
                "No template in mode 'm' took record 3",
                "No template in mode 'm' took 4 records, the first of them record 2");
    }

    /// A preview shows at most 200 bytes, and says it was cut.
    @Test
    void aLongPreviewIsCut() {
        final byte[] content = new byte[250];
        Arrays.fill(content, (byte) 'q');
        report.levelEnded(templates(), new int[]{2, 0}, null, false, content, 0, 250, 0, 0);

        assertThat(messages).singleElement().extracting(Message::text)
                .isEqualTo("Expressions failed to match all of the content. Unmatched: [" + "q".repeat(200)
                           + "...TRUNCATED...]");
    }

    /// Whitespace is the six ASCII blanks, and nothing else.
    @Test
    void contentIsAnythingButTheAsciiBlanks() {
        assertThat(LevelReport.hasContent(bytes(" \t\n\r\f\013"), 0, 6)).isFalse();
        assertThat(LevelReport.hasContent(bytes("  x "), 0, 4)).isTrue();
        assertThat(LevelReport.hasContent(bytes("  x "), 3, 4)).isFalse();
    }

    private static CompiledTemplate template(final String name) {
        return Arrays.stream(PROJECT.templates())
                .filter(t -> t.template().name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static CompiledTemplate[] templates() {
        return new CompiledTemplate[]{template("needed"), template("free")};
    }

    private static MatchResult matchAt(final int start) {
        return new MatchResult(new TypedValue[]{TypedValue.of("y")}, start + 1, start);
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
