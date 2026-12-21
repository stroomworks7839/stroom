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

package stroom.shapeshifter.engine;

import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Message;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/// The source's `buffer_size` bounds how much input is held in memory, and decides nothing else
/// (design 54 §1): for any input whose records each fit the buffer, the input streamed through the
/// window and the input run whole give the same output and the same messages, at every buffer
/// size; a record that does not fit is refused, at every size it does not fit.
///
/// Each case runs at every buffer size from the smallest its records fit to several times that,
/// so the window's edge falls at every place in every record. A record fits when the window holds
/// all its matching reads, itself and whatever byte after it the template looks at to know it has
/// ended, with the match not taking the window to its end: a match to the end of a full window,
/// input still unread, is refused as DS3 refuses it, whatever its pattern.
class TestBufferSize {

    // -----------------------------------------------------------------------------------
    // Records that fit: the same whatever the buffer
    // -----------------------------------------------------------------------------------

    /// A record running on over continuation lines, which its pattern knows has ended only by the
    /// next line's first byte.
    @Test
    void aRecordOverContinuationLinesIsMatchedWhole() {
        final Random random = new Random(54_301L);
        final StringBuilder input = new StringBuilder();
        int longest = 0;
        for (int r = 0; r < 120; r++) {
            final StringBuilder record = new StringBuilder("k=" + "v".repeat(random.nextInt(8)) + "\n");
            for (int c = random.nextInt(4); c > 0; c--) {
                record.append('\t').append("c".repeat(random.nextInt(6))).append('\n');
            }
            longest = Math.max(longest, record.length());
            input.append(record);
        }
        final String rows = row("02", "rec", "[a-z]=([^\\\\n]*)\\\\n(?:\\\\t[^\\\\n]*\\\\n)*", "", emit("R"));
        sameAtEveryBufferSize(rows, "strict", input.toString(), longest + 1);
    }

    /// A byte-order mark is seen at the smallest buffer allowed, which is the longest mark's length,
    /// and is no record's (design 54 R2-6).
    @Test
    void aByteOrderMarkIsSeenAtTheSmallestBuffer() {
        final byte[] mark = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        final byte[] lines = "a\nbb\nc\n".getBytes(StandardCharsets.UTF_8);
        final byte[] input = new byte[mark.length + lines.length];
        System.arraycopy(mark, 0, input, 0, mark.length);
        System.arraycopy(lines, 0, input, mark.length, lines.length);
        final String rows = row("02", "line", "([^\\\\n]*)\\\\n", "", emit("L"));

        final Run whole = saidTheSameAtEveryBufferSize(rows, "strict", input, 4);

        assertThat(whole.messages()).isEmpty();
        assertThat(whole.output()).isEqualTo(runWhole(project(4096, "strict", rows),
                Arrays.copyOfRange(input, mark.length, input.length)).output());
    }

    /// The first template is not passed over for want of bytes it would have had whole, which
    /// the window's edge must not decide: under strict, and under lexer, where the longest wins.
    @Test
    void theWindowsEdgeDecidesNoTemplatesTurn() {
        final Random random = new Random(54_302L);
        final StringBuilder input = new StringBuilder();
        int longest = 0;
        for (int r = 0; r < 60; r++) {
            final String record = "a".repeat(1 + random.nextInt(12)) + "b\n";
            longest = Math.max(longest, record.length());
            input.append(record);
        }
        final String rows = row("02", "rec", "(a+b)\\\\n", "", emit("R")) + ",\n"
                            + row("03", "a", "(a)", "", emit("A"));
        for (final String dispatch : List.of("strict", "lexer")) {
            sameAtEveryBufferSize(rows, dispatch, input.toString(), longest + 1);
        }
    }

    /// A repeat stopped short of the window's end by an incomplete repetition is not cut there.
    @Test
    void aRepeatIsNotCutWhereTheWindowEnds() {
        final Random random = new Random(54_303L);
        final StringBuilder input = new StringBuilder();
        int longest = 0;
        for (int r = 0; r < 60; r++) {
            final String record = "ab".repeat(1 + random.nextInt(8));
            longest = Math.max(longest, record.length() + 1);
            input.append(record).append(';');
        }
        final String rows = row("02", "abs", "((?:ab)+)", "", emit("R")) + ",\n"
                            + row("03", "semi", "(;)", "", "");
        sameAtEveryBufferSize(rows, "strict", input.toString(), longest + 1);
    }

    /// A look-ahead reads past its match's end, and what it reads is the window's too.
    @Test
    void aLookAheadPastTheMatchIsReadWhole() {
        final Random random = new Random(54_304L);
        final StringBuilder input = new StringBuilder();
        int longest = 0;
        for (int r = 0; r < 60; r++) {
            final String word = "w".repeat(1 + random.nextInt(8));
            final String end = random.nextBoolean() ? ";;" : ";.";
            longest = Math.max(longest, word.length() + 2);
            input.append(word).append(end);
        }
        final String rows = row("02", "word", "([a-z]+)(?=;;)", "", emit("W")) + ",\n"
                            + row("03", "other", "([a-z]+)", "", emit("O")) + ",\n"
                            + row("04", "punct", "([;.])", "", "");
        sameAtEveryBufferSize(rows, "strict", input.toString(), longest + 1);
    }

    /// Conditions judge a match whole: a match the window's end cut short, which they refuse, is
    /// not given to the next template.
    @Test
    void conditionsJudgeTheMatchWhole() {
        final Random random = new Random(54_305L);
        final StringBuilder input = new StringBuilder();
        for (int r = 0; r < 80; r++) {
            input.append(random.nextBoolean() ? "abcdef" : "abc").append(';');
        }
        final String conditions = """
                , "conditions": {"test": {"eq": {"left": {"ref": {"parts": [{"capture": {"group": 1}}]}},
                                                 "right": {"value": "abcdef"}}}}""";
        final String rows = row("02", "six", "([a-z]+)", conditions, emit("S")) + ",\n"
                            + row("03", "one", "([a-z])", "", emit("O")) + ",\n"
                            + row("04", "semi", "(;)", "", "");
        sameAtEveryBufferSize(rows, "strict", input.toString(), 8);
    }

    /// A delimited field running to the window's end has not met its delimiter, and is not cut.
    @Test
    void aDelimitedFieldIsNotCutWhereTheWindowEnds() {
        final Random random = new Random(54_306L);
        final StringBuilder input = new StringBuilder();
        int longest = 0;
        for (int r = 0; r < 80; r++) {
            final String field = "f".repeat(1 + random.nextInt(10));
            longest = Math.max(longest, field.length() + 2);
            input.append(field).append(";,");
        }
        final String rows = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "field", "mode": "row",
                 "match": {"delimiter": {"delimiter": ";,"}}, "body": [EMIT]}""".replace("EMIT", emit("F"));
        sameAtEveryBufferSize(rows, "strict", input.toString(), longest + 1);
    }

    /// A match sequence's length-prefixed take, cut by the window's end, waits for its bytes.
    @Test
    void aLengthPrefixedTakeIsNotCutWhereTheWindowEnds() {
        final Random random = new Random(54_307L);
        final StringBuilder input = new StringBuilder();
        int longest = 0;
        for (int r = 0; r < 80; r++) {
            final int length = 1 + random.nextInt(20);
            longest = Math.max(longest, length + 1);
            input.append((char) length).append("t".repeat(length));
        }
        final String rows = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "framed", "mode": "row",
                 "match": {"parts": [{"read": {"as": "uint8", "label": "len"}},
                                     {"take": {"length": {"label": "len"}, "label": "body"}}]},
                 "body": [{"value-of": {"parts": [{"text": "[T:"}, {"capture": {"label": "body"}},
                                                  {"text": "]"}]}}]}""";
        sameAtEveryBufferSize(rows, "strict", input.toString(), longest + 1);
    }

    /// A pattern tree's run, cut by the window's end, waits for the rest of it rather than missing
    /// what follows it.
    @Test
    void aPatternTreeIsNotCutWhereTheWindowEnds() {
        final Random random = new Random(54_308L);
        final StringBuilder input = new StringBuilder();
        int longest = 0;
        for (int r = 0; r < 80; r++) {
            final String word = "w".repeat(1 + random.nextInt(10));
            longest = Math.max(longest, word.length() + 1);
            input.append(word).append(';');
        }
        final String rows = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "word", "mode": "row",
                 "match": {"pattern": {"sequence": [{"take_while": "[a-z]", "label": "w"}, {"tag": ";"}]}},
                 "body": [LABELLED]}""".replace("LABELLED", labelled("W", "w"));
        sameAtEveryBufferSize(rows, "strict", input.toString(), longest + 1);
    }

    /// A match sequence's literal and seek, cut by the window's end, wait for their bytes.
    @Test
    void aSequencesLiteralAndSeekAreNotCutWhereTheWindowEnds() {
        final Random random = new Random(54_309L);
        final StringBuilder input = new StringBuilder();
        int longest = 0;
        for (int r = 0; r < 80; r++) {
            final String word = "w".repeat(1 + random.nextInt(8));
            longest = Math.max(longest, word.length() + 4);
            input.append(word).append(";;xy");
        }
        final String rows = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "word", "mode": "row",
                 "match": {"parts": [{"pattern": {"take_while": "[a-z]", "label": "w"}},
                                     {"pattern": {"tag": ";;"}}, {"seek": 2}]},
                 "body": [LABELLED]}""".replace("LABELLED", labelled("W", "w"));
        sameAtEveryBufferSize(rows, "strict", input.toString(), longest + 1);
    }

    /// A match sequence's pattern part whose look-ahead reads past it is judged by what it read.
    @Test
    void aSequencesPatternPartLookingAheadIsReadWhole() {
        final Random random = new Random(54_310L);
        final StringBuilder input = new StringBuilder();
        int longest = 0;
        for (int r = 0; r < 60; r++) {
            final String word = "w".repeat(1 + random.nextInt(8));
            final String end = random.nextBoolean() ? ";;" : ";.";
            longest = Math.max(longest, word.length() + 2);
            input.append(word).append(end);
        }
        final String rows = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "word", "mode": "row",
                 "match": {"parts": [{"pattern": {"regex": "(?=[a-z]+;;)", "label": "w"}},
                                     {"pattern": {"take_while": "[a-z]", "label": "v"}}]},
                 "body": [LABELLED]}""".replace("LABELLED", labelled("W", "v")) + ",\n"
                            + row("03", "other", "([a-z]+)", "", emit("O")) + ",\n"
                            + row("04", "punct", "([;.])", "", "");
        sameAtEveryBufferSize(rows, "strict", input.toString(), longest + 1);
    }

    /// Under lax, a single template's search is not cut where the window ends; with no match in
    /// a full window, the record is larger than the buffer.
    @Test
    void laxIsNotCutWhereTheWindowEnds() {
        final Random random = new Random(54_311L);
        final StringBuilder input = new StringBuilder();
        int longest = 0;
        for (int r = 0; r < 60; r++) {
            final String record = "-".repeat(random.nextInt(4)) + "x" + "a".repeat(random.nextInt(8)) + ";";
            longest = Math.max(longest, record.length());
            input.append(record);
        }
        final String rows = row("02", "x", "(xa*;)", "", emit("X"));
        final Run whole = runWhole(project(4096, "lax", rows), input.toString().getBytes(StandardCharsets.UTF_8));
        for (int bufferSize = longest + 1; bufferSize <= 4 * longest; bufferSize++) {
            assertThat(run(project(bufferSize, "lax", rows), input.toString()))
                    .as("lax at buffer_size %d", bufferSize).isEqualTo(whole);
        }
        final String json = project(16, "lax", rows);
        final Run tooLarge = run(json, "x" + "a".repeat(40) + ";");
        assertThat(tooLarge.messages()).extracting(Message::severity).containsExactly(Severity.FATAL);
    }

    /// Under lax the earliest match wins, a tie to the template listed first, the same at every
    /// buffer size. A template that searches and loses is the window's end's to decide only where
    /// it read the end from a start that could still have won: `long`, listed first, cut short at
    /// the start `pair` matches, is judged again against more and wins; `never` and `long`, whose
    /// reads run to the end from starts no earlier than the winner's, decide nothing, and the
    /// skips between records refill nothing. Run with short skips, and with long ones that take the
    /// pass several rounds of searches.
    @Test
    void laxsEarliestMatchIsTheSameAtEveryBufferSize() {
        final Random random = new Random(54_316L);
        earliestMatchIsTheSameAtEveryBufferSize(random, 1, 3);
        earliestMatchIsTheSameAtEveryBufferSize(random, 65, 10);
        // A winner past the cursor that the window's end cut short is judged again against more
        for (final int dashes : List.of(1, 65)) {
            final StringBuilder greedy = new StringBuilder();
            int widest = 0;
            for (int r = 0; r < 60; r++) {
                final String record = "-".repeat(dashes + random.nextInt(3)) + "x" + "a".repeat(random.nextInt(8))
                                      + ";";
                widest = Math.max(widest, record.length());
                greedy.append(record);
            }
            final String rows = row("02", "x", "(xa*)", "", emit("X")) + ",\n" + row("03", "semi", "(;)", "", "");
            saidTheSameAtEveryBufferSize(rows, "lax", greedy.toString(), widest);
        }
    }

    /// Under lax, past the starts asked one by one, a loser decides the pass by the starts it read
    /// from, judged against where the winner starts, not where the first match found did. Reading
    /// a run the window cuts from the start `dash` wins at, `dashed` ties it and decides: the run is
    /// its record, refused where the window cannot hold it. Reading it from a start past where
    /// `twoDashes` wins, it decides nothing. And a search's read from the first start it asks counts
    /// as any other's.
    @Test
    void laxJudgesALoserByTheStartsItRead() {
        final String pair = row("02", "pair", "(aa)", "", emit("P"));
        final String dashed = row("03", "dashed", "(-a+b;)", "", emit("D"));
        final String run = "a".repeat(20) + "b;";
        final String tie = pair + ",\n" + dashed + ",\n" + row("04", "dash", "(-a)", "", emit("A"));
        assertThat(run(project(80, "lax", tie), "-".repeat(70) + run).messages()).extracting(Message::text)
                .containsExactly(tooLarge("dashed", 80));
        assertThat(saidTheSameAtEveryBufferSize(tie, "lax", "-".repeat(70) + run, 93).output()).startsWith("[D:-a");
        final String past = pair + ",\n" + dashed + ",\n" + row("04", "twoDashes", "(--a)", "", emit("T"));
        assertThat(saidTheSameAtEveryBufferSize(past, "lax", "-".repeat(70) + run, 72).output())
                .startsWith("[T:--a]");
        // A round of searches begins at the 62nd dash, which `dashed` starts at
        final String first = dashed + ",\n" + pair;
        assertThat(run(project(80, "lax", first), "-".repeat(62) + run).messages()).extracting(Message::text)
                .containsExactly(tooLarge("dashed", 80));
        assertThat(saidTheSameAtEveryBufferSize(first, "lax", "-".repeat(62) + run, 85).output()).startsWith("[D:-a");
    }

    /// Under lax, what only a match past the cursor builds: a pattern tree's position cast, counted
    /// from the match's start; a regex's `advance` to a group's end; and anchors and look-behind at
    /// the first start a search asks, which see the skip before it. And a template whose first match
    /// its conditions refuse is out of the pass, though it matches further on before the winner.
    /// Each with skips that put the match at the first and the last start of a round of the pass's
    /// searches, from the first round to the sixth.
    @Test
    void laxBuildsAMatchPastTheCursorAsAtIt() {
        final String tree = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "tree", "mode": "row",
                 "match": {"pattern": {"sequence": [{"tag": "x"}, {"take_while": "[a-z]"},
                                                    {"sequence": [], "label": "here", "as": "position"},
                                                    {"tag": ";"}]}},
                 "body": [LABELLED]}""".replace("LABELLED", labelled("H", "here"));
        final String advance = """
                {"id": "00000000-0000-0000-0000-000000000003", "name": "head", "mode": "row",
                 "match": {"regex": {"pattern": "(y)(b+);", "advance": 1}}, "body": [EMIT]},
                {"id": "00000000-0000-0000-0000-000000000004", "name": "rest", "mode": "row",
                 "match": {"regex": {"pattern": "(b+;)"}}, "body": [REST]}"""
                .replace("EMIT", emit("Y")).replace("REST", emit("B"));
        final String lineStart = row("05", "line", "(?m)^(z+)", "", emit("Z")) + ",\n"
                                 + row("06", "zs", "(z+)", "", emit("S"));
        final String conditions = """
                , "conditions": {"test": {"eq": {"left": {"ref": {"parts": [{"capture": {"group": 1}}]}},
                                                 "right": {"value": "wb;"}}}}""";
        final String refused = row("07", "last", "(v+)", "", emit("V")) + ",\n"
                               + row("08", "w", "(w[a-z];)", conditions, emit("W"));
        for (final int skip : List.of(1, 3, 4, 5, 12, 13, 28, 29, 60, 61, 70, 124, 125)) {
            final String dashes = "-".repeat(skip);
            assertThat(runWhole(project(4096, "lax", tree), (dashes + "xabc;").getBytes(StandardCharsets.UTF_8))
                    .output()).as("skip %d", skip).isEqualTo("[H:4]");
            assertThat(runWhole(project(4096, "lax", advance), (dashes + "ybb;").getBytes(StandardCharsets.UTF_8))
                    .output()).as("skip %d", skip).isEqualTo("[Y:y][B:bb;]");
            assertThat(runWhole(project(4096, "lax", lineStart), (dashes + "zz").getBytes(StandardCharsets.UTF_8))
                    .output()).as("skip %d", skip).isEqualTo("[S:zz]");
            assertThat(runWhole(project(4096, "lax", refused), (dashes + "wa;wb;vv").getBytes(StandardCharsets.UTF_8))
                    .output()).as("skip %d", skip).isEqualTo("[V:vv]");
        }
        // Refused at the cursor itself, it is out of the pass as much
        assertThat(runWhole(project(4096, "lax", refused), "wa;wb;vv".getBytes(StandardCharsets.UTF_8)).output())
                .isEqualTo("[V:vv]");
    }

    // Seeded records and skips of `dashes` to `dashes + spread - 1` dashes, run whole and streamed at
    // every size from the longest skip and record after it, and again with `pair` listed first
    private static void earliestMatchIsTheSameAtEveryBufferSize(final Random random,
                                                                final int dashes,
                                                                final int spread) {
        final StringBuilder input = new StringBuilder();
        // What a pass searches past is in the window while it decides: the skip before a record is
        // as much its to fit as the record, with the byte after that says the match ends there
        int longest = 0;
        int skip = 0;
        for (int r = 0; r < 80; r++) {
            final String record = switch (random.nextInt(4)) {
                case 0 -> "-".repeat(dashes + random.nextInt(spread));
                case 1 -> "a".repeat(2 + random.nextInt(6)) + "b;";
                case 2 -> "c" + "1".repeat(random.nextInt(4)) + ";";
                default -> "aa-";
            };
            input.append(record);
            if (record.startsWith("-")) {
                skip += record.length();
            } else {
                longest = Math.max(longest, skip + record.length() + 1);
                skip = record.endsWith("-") ? 1 : 0;
            }
        }
        final String rows = row("02", "never", "(Q[a-z]*;)", "", emit("Q")) + ",\n"
                            + row("03", "long", "(a+b;)", "", emit("L")) + ",\n"
                            + row("04", "pair", "(aa)", "", emit("P")) + ",\n"
                            + row("05", "count", "(c1*;)", "", emit("C"));
        final Run whole = saidTheSameAtEveryBufferSize(rows, "lax", input.toString(), longest);
        assertThat(whole.output()).contains("[L:aab;]", "[P:aa]", "[C:c;]");
        // With `pair` listed first it wins every tie, and `long`, cut short at the start it loses
        // there, decides nothing; it takes only an odd run's last `ab;`, and the `b;` it leaves of
        // an even run is skipped, two bytes more before a record
        final String pairFirst = row("02", "pair", "(aa)", "", emit("P")) + ",\n"
                                 + row("03", "long", "(a+b;)", "", emit("L")) + ",\n"
                                 + row("04", "count", "(c1*;)", "", emit("C"));
        assertThat(saidTheSameAtEveryBufferSize(pairFirst, "lax", input.toString(), longest + 2).output())
                .doesNotContain("[L:aa");
        // The first window full, `long` cut short at the start `pair` wins past the cursor
        saidTheSameAtEveryBufferSize(pairFirst, "lax", "-".repeat(dashes) + "a".repeat(20) + "b;", dashes + 3);
        // `dashed` starts a byte before `pair`, so its read of a run the window cuts crosses the start
        // `pair` wins at, listed after it or before
        final String dashed = row("05", "dashed", "(-a+b;)", "", emit("D"));
        saidTheSameAtEveryBufferSize(pairFirst + ",\n" + dashed, "lax", input.toString(), longest + 2);
        saidTheSameAtEveryBufferSize(dashed + ",\n" + pairFirst, "lax", input.toString(), longest + 2);
    }

    /// Under lax, a template anchored to the content's end loses every pass but the last without its
    /// read deciding the window: the same at every buffer size, either way round, whether its search is
    /// accelerated from the end (an unbounded match) or from a window before it (a bounded one).
    @Test
    void laxEndAnchoredLosersAreTheSameAtEveryBufferSize() {
        final String record = row("02", "record", "(ab;)", "", emit("R"));
        for (final String trailer : List.of("(1+)$", "(1+)\\\\z", "(END)$", "((?<=;))$")) {
            final String trail = row("03", "trail", trailer, "", emit("T"));
            saidTheSameAtEveryBufferSize(record + ",\n" + trail, "lax", "..ab;".repeat(40), 8);
            saidTheSameAtEveryBufferSize(trail + ",\n" + record, "lax", "..ab;".repeat(40) + "11", 8);
        }
    }

    /// Under lax, a loser whose shortest match is long, read from starts within that length of the
    /// window's end, decides it only by what it read there: the same at every buffer size the skip
    /// and the record fit, either way round.
    /// A template that takes nothing, listed after one the window's end decided, is said of only once
    /// the pass stands: the pass asked again with more may go to the first, and then the second was
    /// never asked there.
    @ParameterizedTest
    @ValueSource(strings = {"strict", "lax"})
    void aMatchThatTakesNothingIsSaidOfOnlyWhereThePassStands(final String dispatch) {
        final String rows = row("02", "rec", "(\\\\w+);", "", emit("R")) + ",\n"
                + row("03", "zero", "()", "", emit("Z"));
        final Run fits = saidTheSameAtEveryBufferSize(rows, dispatch, "aaaa;aaaaaaaaaaaaaa;bb;", 16);
        assertThat(fits.messages()).isEmpty();
        // Said where the whole run says it, not where a provisional pass met it
        final Run said = saidTheSameAtEveryBufferSize(rows, dispatch, "aaaa;aaaaaaaaaaaaaa;!", 16);
        assertThat(said.messages().getFirst().text()).startsWith("Template 'zero' matched but took nothing");
        // And not before a record too large for the buffer
        if ("strict".equals(dispatch)) {
            assertRefusedAsTooLarge(rows, "aaaa;aaaaaaaaaaaaaa;bb;", 8, "rec");
        }
    }

    /// Under lax, a search's match that takes nothing is said of only where it could have won, in a
    /// pass that stands: one found past the winner, or by a read the window's end decided, may take
    /// something given the rest.
    @Test
    void aLaxSearchsMatchThatTakesNothingIsSaidOfOnlyWhereItCouldHaveWon() {
        final String advancing = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "t0", "mode": "row",
                 "match": {"regex": {"pattern": "(?<=(q?)ab)c(?!d)|(?<=ab)c(?=d)", "advance": 1}},
                 "body": [{"value-of": {"parts": [{"text": "[T]"}]}}]}""";
        final Run past = saidTheSameAtEveryBufferSize(advancing + ",\n" + row("03", "x", "(x)", "", emit("X")),
                "lax", "xxxabcdxx", 6);
        assertThat(past.messages()).extracting(Message::text).noneMatch(text -> text.contains("took nothing"));
        final Run beyond = saidTheSameAtEveryBufferSize(advancing + ",\n" + row("03", "b", "(b)", "", emit("B")),
                "lax", "-abcd", 4);
        assertThat(beyond.output()).isEqualTo("[B:b]");
        // One before the winner's start could have won, and is said of where it lay
        final String before = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "t0", "mode": "row",
                 "match": {"regex": {"pattern": "(?<=(q?)a.{0,5})c(?!d)", "advance": 1}},
                 "body": [{"value-of": {"parts": [{"text": "[T]"}]}}]}""";
        final Run said = saidTheSameAtEveryBufferSize(before + ",\n" + row("03", "x", "(x)", "", emit("X")),
                "lax", "xxabcdcxabcdcdc", 7);
        assertThat(said.messages()).extracting(Message::text).filteredOn(text -> text.contains("took nothing"))
                .containsExactly("Template 't0' matched but took nothing, which is no match: the next template is"
                                 + " tried there.");
    }

    @Test
    void laxLosersNearTheEndAreJudgedByWhatTheyRead() {
        final String longest = row("02", "long", "(abcdefghijklmnop)", "", emit("L"));
        final String z = row("03", "z", "(z)", "", emit("Z"));
        final String input = ("-".repeat(50) + "z").repeat(6);
        saidTheSameAtEveryBufferSize(longest + ",\n" + z, "lax", input, 52);
        saidTheSameAtEveryBufferSize(z + ",\n" + longest, "lax", input, 52);
        final String digits = row("02", "digits", "(\\\\d{8})", "", emit("D"));
        saidTheSameAtEveryBufferSize(digits + ",\n" + z, "lax", input, 52);
        // A loser on the tree or automaton engines asked at the cursor, in a window shorter than its
        // shortest match, refused by its first byte, under strict as under lax
        for (final String loser : List.of("(?<=q)(abcdefghijklmnop)", "(a|ab)(cdefghijklmnopq)")) {
            final String rows = row("02", "loser", loser, "", emit("L")) + ",\n" + z;
            saidTheSameAtEveryBufferSize(rows, "lax", "z".repeat(60), 4);
            saidTheSameAtEveryBufferSize(rows, "strict", "z".repeat(60), 4);
        }
    }

    /// Under lax, `\G` holds where a search from the cursor would start, at the cursor, however far
    /// past it the match begins: a pattern led by it never matches past the cursor, one that may
    /// take it or a comma matches past it by the comma, and either is the same at every buffer size.
    @Test
    void laxHoldsASearchStartAnchorAtTheCursor() {
        final String rows = row("02", "g", "\\\\G(abc)", "", emit("G")) + ",\n"
                            + row("03", "z", "(z)", "", emit("Z"));
        assertThat(runWhole(project(4096, "lax", rows), "abc..z".getBytes(StandardCharsets.UTF_8)).output())
                .isEqualTo("[G:abc][Z:z]");
        for (int skip = 1; skip <= 30; skip++) {
            final byte[] input = ("x".repeat(skip) + "abc..z").getBytes(StandardCharsets.UTF_8);
            assertThat(runWhole(project(4096, "lax", rows), input).output()).as("skip %d", skip).isEqualTo("[Z:z]");
        }
        saidTheSameAtEveryBufferSize(rows, "lax", ("x".repeat(13) + "abc..z").repeat(6), 20);
        // Led by `\\G`, it reads nothing past the cursor, so content nothing matches decides nothing
        saidTheSameAtEveryBufferSize(row("02", "g", "\\\\G(abc)", "", emit("G")), "lax", "abc" + "-".repeat(300), 4);
        final String either = row("02", "item", "(?:\\\\G|,)(\\\\w+)", "", emit("I")) + ",\n"
                              + row("03", "z", "(z)", "", emit("Z"));
        assertThat(runWhole(project(4096, "lax", either), "ab,cd  ,ef z".getBytes(StandardCharsets.UTF_8))
                .output()).isEqualTo("[I:ab][I:cd][I:ef][Z:z]");
        saidTheSameAtEveryBufferSize(either, "lax", "ab,cd  ,ef z;".repeat(8), 8);
    }

    /// Under lax, long skips, over several rounds of a pass's searches, are the same at every buffer
    /// size: multi-byte skips; a loser listed first on a backtracking
    /// engine whose reads of a run of `a` reach the window's end; one that never matches; an eater
    /// winning past the cursor; and a lax level dispatched from a winner's body.
    @Test
    void laxLongSkipsAreTheSameAtEveryBufferSize() {
        final Random random = new Random(54_317L);
        final StringBuilder input = new StringBuilder();
        int longest = 0;
        int skip = 0;
        for (int r = 0; r < 40; r++) {
            final String record = switch (random.nextInt(5)) {
                case 0 -> "-é".repeat(20 + random.nextInt(40));
                case 1 -> "a".repeat(2 + random.nextInt(6)) + "b;";
                case 2 -> "c" + "1".repeat(random.nextInt(4)) + ";";
                case 3 -> ";;";
                default -> "aa-";
            };
            input.append(record);
            final int bytes = record.getBytes(StandardCharsets.UTF_8).length;
            if (record.startsWith("-")) {
                skip += bytes;
            } else {
                longest = Math.max(longest, skip + bytes + 1);
                skip = record.endsWith("-") ? 1 : 0;
            }
        }
        final String nested = """
                {"id": "00000000-0000-0000-0000-000000000006", "name": "count", "mode": "row",
                 "match": {"regex": {"pattern": "c(1*);"}},
                 "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]},
                                               "mode": "ones", "dispatch": "lax"}}]},
                {"id": "00000000-0000-0000-0000-000000000007", "name": "one", "mode": "ones",
                 "match": {"regex": {"pattern": "(1)"}}, "body": [EMIT]}""".replace("EMIT", emit("1"));
        final String rows = row("02", "fancy", "(a)\\\\1+c;", "", emit("F")) + ",\n"
                            + row("03", "never", "(Q[a-z]*;)", "", emit("Q")) + ",\n"
                            + row("04", "long", "(a+b;)", "", emit("L")) + ",\n"
                            + row("05", "pair", "(aa)", "", emit("P")) + ",\n"
                            + row("08", "eat", "(;;)", "", "")
                                    .replace("\"mode\": \"row\",", "\"mode\": \"row\", \"consume\": true,") + ",\n"
                            + nested;
        final Run whole = saidTheSameAtEveryBufferSize(rows, "lax", input.toString(), longest);
        assertThat(whole.output()).contains("[L:aab;]", "[P:aa]", "[1:1]").doesNotContain("[F:", "[Q:");
        assertThat(whole.messages()).extracting(Message::text)
                .anyMatch(text -> text.contains("-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é-é"))
                .anyMatch(text -> text.startsWith("Expression 'eat' failed to match from the start"));
    }

    /// Under lax, as under strict, a match taking a full window to its end is the end's to decide,
    /// whatever its engine says of what it read, whether it wins past the cursor or its conditions
    /// refuse it at a start that could have won: refused, as a record larger than the buffer.
    @Test
    void laxJudgesAMatchToTheEndOfAFullWindowAsStrictDoes() {
        final String rec = row("02", "rec", "(?=x)(x[a-z]*;)", "", emit("R"));
        final String conditions = """
                , "conditions": {"test": {"eq": {"left": {"ref": {"parts": [{"capture": {"group": 1}}]}},
                                                 "right": {"value": "xab;"}}}}""";
        final String refused = row("02", "six", "(?=x)(x[a-z]*;)", conditions, emit("S")) + ",\n"
                               + row("03", "one", "([a-z;])", "", emit("O"));
        // A skip the pass asks start by start, and one longer, where it searches
        for (final int dashes : List.of(1, 70)) {
            final String skip = "-".repeat(dashes);
            final String winning = skip + "xabcd;" + skip + "xab;";
            final int full = dashes + 6;
            assertThat(run(project(full, "lax", rec), winning).messages()).extracting(Message::text)
                    .containsExactly(tooLarge("rec", full));
            saidTheSameAtEveryBufferSize(rec, "lax", winning, full + 1);

            final String refusing = skip + "xabcd;xab;";
            assertThat(run(project(full, "lax", refused), refusing).messages()).extracting(Message::text)
                    .containsExactly(tooLarge("six", full));
            saidTheSameAtEveryBufferSize(refused, "lax", refusing, full + 1);
        }
    }

    /// A match taking a full window to its end is refused whatever its engine says of what it
    /// read: here a backtracking one, which reads no byte past the match.
    @Test
    void aMatchToTheEndOfAFullWindowIsRefusedOnEveryEngine() {
        final String rows = row("02", "rec", "(?=x)(x[a-z]*;)", "", emit("R"));
        final String input = "xabcdef;xab;";
        assertRefusedAsTooLarge(rows, input, 8, "rec");
        sameAtEveryBufferSize(rows, "strict", input, 9);
    }

    /// `all` takes the whole content; at the root that is the input, which fits the buffer or does
    /// not.
    @Test
    void allAtTheRootTakesTheInputWhenItFits() {
        final String rows = row("02", "everything", "", "", emit("E"))
                .replace("{\"regex\": {\"pattern\": \"\"}}", "{\"all\": {}}")
                .replace("{\"capture\": {\"group\": 1}}", "{\"capture\": {\"group\": 0}}");
        // Exactly the buffer's size is the input ending there, which the window says
        sameAtEveryBufferSize(rows, "strict", "one\ntwo\nthree\n", 14);
        for (int bufferSize = 4; bufferSize < 14; bufferSize++) {
            assertRefusedAsTooLarge(rows, "one\ntwo\nthree\n", bufferSize, "everything");
        }
    }

    // -----------------------------------------------------------------------------------
    // Records that do not fit: refused at every size
    // -----------------------------------------------------------------------------------

    /// A record larger than the buffer is refused, FATAL, wherever the window falls in it and
    /// whatever `ignore_errors` says, at every size it does not fit; at every size it fits, it is
    /// matched.
    @Test
    void aRecordLargerThanTheBufferIsRefusedAtEverySizeItDoesNotFit() {
        final String record = "k=" + "v".repeat(30) + "\n\tmore\n";
        final String input = "k=1\n" + record + "k=2\n";
        final String rows = row("02", "rec", "[a-z]=([^\\\\n]*)\\\\n(?:\\\\t[^\\\\n]*\\\\n)*", "", emit("R"));
        // The record, and the byte after it that says no continuation line follows: so the
        // match does not take the window to its end
        final int fits = record.length() + 1;
        for (int bufferSize = 8; bufferSize < fits; bufferSize++) {
            assertRefusedAsTooLarge(rows, input, bufferSize, "rec");
        }
        sameAtEveryBufferSize(rows, "strict", input, fits);
    }

    /// Where no template can be decided within a full window, it is the same: the record is
    /// larger than the buffer, which `ignore_errors` does not silence (design 54 Q5).
    @Test
    void aFullWindowNoTemplateCanDecideIsRefusedEvenIgnoringErrors() {
        final String rows = row("02", "rec", "(a+b)\\\\n", "", emit("R"));
        final String input = "a".repeat(40) + "b\n";
        for (final boolean ignoreErrors : List.of(false, true)) {
            final String json = project(16, "strict", rows)
                    .replace("\"ignore_errors\": false", "\"ignore_errors\": " + ignoreErrors);
            final Run streamed = run(json, input);
            assertThat(streamed.messages()).extracting(Message::severity).containsExactly(Severity.FATAL);
            assertThat(streamed.messages().getFirst().text()).startsWith("Template 'rec' needs more than the buffer");
        }
    }

    /// Content no template matches, where more input would change nothing, is unmatched content
    /// however full the window: an error, not a record larger than the buffer, said of the rest of
    /// the input as the whole run says it, its preview cut where the whole run's is.
    @Test
    void unmatchedContentIsNotABufferProblem() {
        final String rows = row("02", "rec", "(x[a-z]*)\\\\n", "", emit("R"));
        for (final int unmatched : List.of(40, 199, 200, 201, 300)) {
            final String input = "xa\n" + "?".repeat(unmatched) + "\n";
            final Run whole = saidTheSameAtEveryBufferSize(rows, "strict", input, 4);
            assertThat(whole.output()).isEqualTo("[R:xa]");
            assertThat(whole.messages()).extracting(Message::severity).containsExactly(Severity.ERROR);
        }
    }

    /// Content no template matches but whitespace is no error, however far past the window it
    /// runs before anything else; anything else after it is, however far.
    @Test
    void whitespacePastTheWindowIsNotUnmatchedContent() {
        final String rows = row("02", "rec", "([a-z]+)\\\\n", "", emit("R"));
        assertThat(saidTheSameAtEveryBufferSize(rows, "strict", "abc\n" + " ".repeat(100), 5).messages()).isEmpty();
        assertThat(saidTheSameAtEveryBufferSize(rows, "strict", "abc\n" + " ".repeat(100) + "###\n", 5).messages())
                .extracting(Message::severity).containsExactly(Severity.ERROR);
        assertThat(saidTheSameAtEveryBufferSize(rows, "strict", "abc\n" + " \n".repeat(150) + "#", 5).messages())
                .extracting(Message::severity).containsExactly(Severity.ERROR);
    }

    /// Conditions refusing a delimited field or `all` cut by the window's end judge it again
    /// against more, as they judge a regex's match: the next template does not take it apart.
    @Test
    void conditionsJudgeADelimitedFieldOrAllWhole() {
        final Random random = new Random(54_313L);
        final StringBuilder input = new StringBuilder();
        for (int r = 0; r < 60; r++) {
            input.append(random.nextBoolean() ? "abcdef" : "abc").append(';');
        }
        final String conditions = """
                , "conditions": {"test": {"eq": {"left": {"ref": {"parts": [{"capture": {"group": GROUP}}]}},
                                                 "right": {"value": "VALUE"}}}}""";
        final String delimited = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "six", "mode": "row",
                 "match": {"delimiter": {"delimiter": ";"}CONDITIONS}, "body": [EMIT]}"""
                .replace("CONDITIONS", conditions.replace("GROUP", "1").replace("VALUE", "abcdef"))
                .replace("EMIT", emit("S"));
        final String rows = delimited + ",\n" + row("03", "one", "([a-z])", "", emit("O")) + ",\n"
                            + row("04", "semi", "(;)", "", "");
        for (final String dispatch : List.of("strict", "lexer")) {
            sameAtEveryBufferSize(rows, dispatch, input.toString(), 8);
        }
        // Lax reports the separators its later templates search past, the same at every size
        saidTheSameAtEveryBufferSize(rows, "lax", input.toString(), 8);
        final String all = row("02", "everything", "", conditions.replace("GROUP", "0").replace("VALUE",
                        "abcdefghijklmnopqrstuvwxyz"), emit("E"))
                .replace("{\"regex\": {\"pattern\": \"\"}", "{\"all\": {}")
                .replace("{\"capture\": {\"group\": 1}}]}}]", "{\"capture\": {\"group\": 0}}]}}]")
                + ",\n" + row("03", "one", "([a-z])", "", emit("O"));
        final String letters = "abcdefghijklmnopqrstuvwxyz";
        sameAtEveryBufferSize(all, "strict", letters, letters.length());
        // Under lax too
        sameAtEveryBufferSize(all, "lax", letters, letters.length());
        assertThat(run(project(16, "lax", all), letters).messages()).extracting(Message::severity)
                .containsExactly(Severity.FATAL);
        for (int bufferSize = 8; bufferSize < letters.length(); bufferSize++) {
            assertRefusedAsTooLarge(all, letters, bufferSize, "everything");
        }
    }

    /// Under lax, a pass with no winner whose templates read nothing past what decides them is
    /// unmatched content, as it is whole; the FATAL for one that searched to a full window's end
    /// names the first template that did, not one never tried.
    @Test
    void laxWithNoWinnerIsJudgedByWhatItRead() {
        final String tagged = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "tagged", "mode": "row",
                 "match": {"parts": [{"pattern": {"tag": "A"}}, {"take": {"length": 2, "label": "t"}}]},
                 "body": [LABELLED]}""".replace("LABELLED", labelled("T", "t"));
        final Run whole = saidTheSameAtEveryBufferSize(tagged, "lax", "Axy" + "?".repeat(40), 4);
        assertThat(whole.output()).isEqualTo("[T:xy]");
        assertThat(whole.messages()).extracting(Message::severity).containsExactly(Severity.ERROR);

        final String once = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "h", "mode": "row",
                 "match": {"regex": {"pattern": "(h;)"}}, "match_limits": {"min_match": 0, "max_match": 1},
                 "body": [EMIT]}""".replace("EMIT", emit("H"));
        final String rows = once + ",\n" + row("03", "x", "(xa*;)", "", emit("X"));
        final Run tooLarge = run(project(16, "lax", rows), "h;x" + "a".repeat(40) + ";");
        assertThat(tooLarge.output()).isEqualTo("[H:h;]");
        assertThat(tooLarge.messages()).extracting(Message::text).containsExactly("Template 'x' needs more than the"
                + " buffer holds to decide its match, with input still unread: the record is larger than source"
                + " buffer_size (currently 16). Increase buffer_size.");
    }

    /// Under lax, a match its conditions refuse, whose pattern read to the window's end, is
    /// judged again against more: the next template does not take its record apart.
    @Test
    void laxJudgesARefusedMatchWhole() {
        final String conditions = """
                , "conditions": {"test": {"eq": {"left": {"ref": {"parts": [{"capture": {"group": 1}}]}},
                                                 "right": {"value": "abcdef;"}}}}""";
        final String rows = row("02", "six", "(ab(?:cdef;)?)", conditions, emit("S")) + ",\n"
                            + row("03", "one", "([a-z;])", "", emit("O"));
        sameAtEveryBufferSize(rows, "lax", "abcdef;".repeat(30), 8);
    }

    /// A delimited field whose escape or container token begins with the delimiter is not split
    /// where the window's end cuts that token short: the delimiter there may be the token's.
    @Test
    void aDelimiterIsNotTakenForATokenTheWindowCutsShort() {
        final Random random = new Random(54_315L);
        final StringBuilder escaped = new StringBuilder();
        final StringBuilder contained = new StringBuilder();
        int longest = 0;
        for (int r = 0; r < 80; r++) {
            // Empty fields among them leave the window anywhere between half and full
            final String field = "abcdfgh".substring(random.nextInt(8));
            final boolean token = random.nextBoolean();
            final String escapedRecord = field + (token ? ";eez" : "") + ";";
            final String containedRecord = field + (token ? ",<<ab,c>>" : "") + ",";
            longest = Math.max(longest, Math.max(escapedRecord.length(), containedRecord.length()));
            escaped.append(escapedRecord);
            contained.append(containedRecord);
        }
        final String delimited = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "field", "mode": "row",
                 "match": {"delimiter": {DELIMITER}}, "body": [EMIT]}""".replace("EMIT", emit("F"));
        final String escape = delimited.replace("DELIMITER", "\"delimiter\": \";\", \"escape\": \";ee\"");
        sameAtEveryBufferSize(escape, "strict", escaped.toString(), longest + 3);
        // The review's case: the escape cut after its first byte where the window ends, at 16
        sameAtEveryBufferSize(escape, "strict", "pqrstu;abcdefg;eez;", 13);
        sameAtEveryBufferSize(delimited.replace("DELIMITER", "\"delimiter\": \",\", \"container_start\": \",<<\","
                + " \"container_end\": \">>\""), "strict", contained.toString(), longest + 3);
    }

    /// A token the split does not test where it lies, a container's closing outside a container
    /// or one beginning on an escaped byte, decides nothing however the window's end cuts it: a
    /// record that fits is not refused for it.
    @Test
    void aTokenTheSplitDoesNotTestRefusesNothing() {
        final String delimited = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "field", "mode": "row",
                 "match": {"delimiter": {DELIMITER}}, "body": [EMIT]}""".replace("EMIT", emit("F"));
        sameAtEveryBufferSize(delimited.replace("DELIMITER", "\"delimiter\": \",\", \"container_start\": \"<<\","
                + " \"container_end\": \"x,yz\""), "strict", "abcdex,yq,rr,ss,tt,uu,", 8);
        sameAtEveryBufferSize(delimited.replace("DELIMITER", "\"delimiter\": \",\", \"container_start\": \"<<\","
                + " \"container_end\": \",>>\""), "strict", "abcde,>q,rr,ss,tt,uu,", 7);
        sameAtEveryBufferSize(delimited.replace("DELIMITER", "\"delimiter\": \",\", \"escape\": \"e,xy\""),
                "strict", "e,xye,xq,ab,cd,ef,gh,", 7);
    }

    /// Under lax, a match its conditions refuse past the cursor, where the search found it at the
    /// window's end, decides nothing where a match before it wins: it is not a record larger than
    /// the buffer.
    @Test
    void laxRefusingAMatchPastTheCursorIsNotARecordTooLarge() {
        final String conditions = """
                , "conditions": {"test": {"eq": {"left": {"ref": {"parts": [{"capture": {"group": 1}}]}},
                                                 "right": {"value": "xxx"}}}}""";
        final String rows = row("02", "x", "(x+)", conditions, emit("X")) + ",\n"
                            + row("03", "rec", "([a-z]+;)", "", emit("R"));
        final Run streamed = run(project(10, "lax", rows), "ab;ab;ab;x;ab;ab;ab;ab;ab;ab;");
        assertThat(streamed.messages()).isEmpty();
        assertThat(streamed.output()).startsWith("[R:ab;][R:ab;][R:ab;][R:x;]");
    }

    /// Under lax, a match its conditions refuse past the cursor, cut short by the window's end,
    /// is judged again against more while the window can grow: a record that fits is matched
    /// as it is whole.
    @Test
    void laxJudgesARefusedMatchPastTheCursorAgainWhileTheWindowCanGrow() {
        final String conditions = """
                , "conditions": {"test": {"eq": {"left": {"ref": {"parts": [{"capture": {"group": 1}}]}},
                                                 "right": {"value": "xxx"}}}}""";
        final String rows = row("02", "x", "(x+)", conditions, emit("X")) + ",\n"
                            + row("03", "rec", "([a-z]+;)", "", emit("R"));
        saidTheSameAtEveryBufferSize(rows, "lax", "xxx;ab;ab;xxx;ab;", 11);
    }

    /// A match sequence's literal is cut short by the window's end only if the bytes it can see
    /// agree with it: those that do not decide the miss, so a window holding the take and one
    /// byte of the literal decides it.
    @Test
    void aLiteralTheVisibleBytesRefuseIsAMiss() {
        final String framed = """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "framed", "mode": "row",
                 "match": {"parts": [{"take": {"length": 15, "label": "f"}}, {"pattern": {"tag": "XY"}}]},
                 "body": [LABELLED]}""".replace("LABELLED", labelled("F", "f"));
        final String rows = framed + ",\n" + row("03", "rec", "([a-z]{7})\\\\n", "", emit("R"));
        sameAtEveryBufferSize(rows, "strict", "abcdefg\n".repeat(10), 16);
    }

    /// A read, fixed-width or varint, cut by the window's end, waits for its bytes. The window
    /// refills while less than half full, so every pass begins with a record or half the buffer
    /// before it: only a read inside a record, with the window between half and full, can be
    /// cut. Here an eight-byte length and a nine-byte varint follow a six-byte header, and
    /// one-byte separators between the records leave the window anywhere between.
    @Test
    void aReadIsNotCutWhereTheWindowEnds() {
        final Random random = new Random(54_314L);
        final ByteArrayOutputStream fixed = new ByteArrayOutputStream();
        final ByteArrayOutputStream varint = new ByteArrayOutputStream();
        for (int r = 0; r < 80; r++) {
            final byte[] separators = ";".repeat(random.nextInt(8)).getBytes(StandardCharsets.US_ASCII);
            fixed.writeBytes(separators);
            varint.writeBytes(separators);
            final int length = 1 + random.nextInt(4);
            final byte[] body = "t".repeat(length).getBytes(StandardCharsets.US_ASCII);
            fixed.writeBytes("header".getBytes(StandardCharsets.US_ASCII));
            fixed.write(length);
            fixed.writeBytes(new byte[7]);
            fixed.writeBytes(body);
            // The length in nine bytes: its seven bits, then seven continuing zero groups, then the last
            varint.writeBytes("header".getBytes(StandardCharsets.US_ASCII));
            varint.write(length | 0x80);
            for (int i = 0; i < 7; i++) {
                varint.write(0x80);
            }
            varint.write(0);
            varint.writeBytes(body);
        }
        // The separators first: the header is any six bytes
        final String rows = row("03", "semi", "(;)", "", "") + ",\n" + """
                {"id": "00000000-0000-0000-0000-000000000002", "name": "framed", "mode": "row",
                 "match": {"parts": [{"take": 6}, {"read": {"as": "CAST", "label": "len"}},
                                     {"take": {"length": {"label": "len"}, "label": "body"}}]},
                 "body": [LABELLED]}""".replace("LABELLED", labelled("T", "body"));
        sameAtEveryBufferSize(rows.replace("CAST", "int64le"), "strict", fixed.toByteArray(), 19);
        sameAtEveryBufferSize(rows.replace("CAST", "varint"), "strict", varint.toByteArray(), 20);
    }

    // -----------------------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------------------

    // The input run whole, and streamed at every buffer size from the smallest its records fit to
    // several times that: the same output and the same messages, every time
    private static void sameAtEveryBufferSize(final String rows,
                                              final String dispatch,
                                              final String input,
                                              final int smallest) {
        sameAtEveryBufferSize(rows, dispatch, input.getBytes(StandardCharsets.UTF_8), smallest);
    }

    private static void sameAtEveryBufferSize(final String rows,
                                              final String dispatch,
                                              final byte[] input,
                                              final int smallest) {
        assertThat(saidTheSameAtEveryBufferSize(rows, dispatch, input, smallest).messages())
                .as("the whole run's messages").isEmpty();
    }

    // As sameAtEveryBufferSize, of a run that may say something: what the whole run gave
    private static Run saidTheSameAtEveryBufferSize(final String rows,
                                                    final String dispatch,
                                                    final String input,
                                                    final int smallest) {
        return saidTheSameAtEveryBufferSize(rows, dispatch, input.getBytes(StandardCharsets.UTF_8), smallest);
    }

    private static Run saidTheSameAtEveryBufferSize(final String rows,
                                                    final String dispatch,
                                                    final byte[] input,
                                                    final int smallest) {
        final Run whole = runWhole(project(4096, dispatch, rows), input);
        for (int bufferSize = smallest; bufferSize <= 4 * smallest + 8; bufferSize++) {
            final Run streamed = run(project(bufferSize, dispatch, rows), input);
            assertThat(streamed).as("%s at buffer_size %d", dispatch, bufferSize).isEqualTo(whole);
        }
        return whole;
    }

    private static void assertRefusedAsTooLarge(final String rows,
                                                final String input,
                                                final int bufferSize,
                                                final String template) {
        for (final boolean ignoreErrors : List.of(false, true)) {
            final String json = project(bufferSize, "strict", rows)
                    .replace("\"ignore_errors\": false", "\"ignore_errors\": " + ignoreErrors);
            final Run streamed = run(json, input);
            assertThat(streamed.messages()).as("buffer_size %d", bufferSize).extracting(Message::text)
                    .containsExactly(tooLarge(template, bufferSize));
        }
    }

    private static String tooLarge(final String template, final int bufferSize) {
        return "Template '" + template + "' needs more than the buffer holds to decide its match, with input"
               + " still unread: the record is larger than source buffer_size (currently " + bufferSize
               + "). Increase buffer_size.";
    }

    private static Run run(final String json, final String input) {
        return run(json, input.getBytes(StandardCharsets.UTF_8));
    }

    private static Run run(final String json, final byte[] input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(json)),
                new ByteArrayInputStream(input),
                new XmlByteSink(output));
        return new Run(output.toString(StandardCharsets.UTF_8), messages);
    }

    private static Run runWhole(final String json, final byte[] input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read(json)),
                input, new XmlByteSink(output));
        return new Run(output.toString(StandardCharsets.UTF_8), messages);
    }

    // A project of the given buffer and dispatch: one source template applying mode "row", whose
    // templates are the rows given
    private static String project(final int bufferSize, final String dispatch, final String rows) {
        return """
                {
                  "name": "buffer", "version": 5,
                  "source": {"buffer_size": BUFFER, "ignore_errors": false, "encoding": "utf-8"},
                  "templates": [
                    {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                     "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                   "mode": "row", "dispatch": "DISPATCH"}}]},
                    ROWS
                  ]
                }
                """
                .replace("BUFFER", String.valueOf(bufferSize))
                .replace("DISPATCH", dispatch)
                .replace("ROWS", rows);
    }

    private static String row(final String id, final String name, final String pattern,
                              final String extra, final String body) {
        return """
                {"id": "00000000-0000-0000-0000-0000000000ID", "name": "NAME", "mode": "row",
                 "match": {"regex": {"pattern": "PATTERN"}EXTRA},
                 "body": [BODY]}"""
                .replace("ID", id).replace("NAME", name).replace("PATTERN", pattern)
                .replace("EXTRA", extra).replace("BODY", body);
    }

    private static String labelled(final String tag, final String label) {
        return """
                {"value-of": {"parts": [{"text": "[TAG:"}, {"capture": {"label": "LABEL"}}, {"text": "]"}]}}"""
                .replace("TAG", tag).replace("LABEL", label);
    }

    private static String emit(final String tag) {
        return """
                {"value-of": {"parts": [{"text": "[TAG:"}, {"capture": {"group": 1}}, {"text": "]"}]}}"""
                .replace("TAG", tag);
    }

    private record Run(String output, List<Message> messages) {
    }
}
