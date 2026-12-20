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

package stroom.shapeshifter.regex;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// [ByteMatcher#hitEnd()]: whether a match's outcome may depend on what lies past its region.
///
/// Soundness is the property that matters, since a caller trusts a false to treat an answer
/// as final: whenever `hitEnd()` is false, the same region with more bytes after it gives the
/// same outcome and the same groups. It is checked for each engine pinned, for the compiler's
/// own choice (where the end-anchored accelerations run) and in a single-byte form, over generated
/// patterns, inputs and regions; a seeded generator, so a failure replays. The flat
/// backtracker's class runs, which only the compiler's choice emits and only the tree's
/// bail-out reaches, are pinned by fixed cases.
///
/// Usefulness is the other half: an engine that always said true would be sound and useless,
/// because a caller reading through a window would retry every match. The fixed cases pin that
/// a match or a miss decided well inside the region says false on every engine.
///
/// A bounded search ([ByteMatcher#search]) is held to both, and to finding what the unbounded
/// search finds wherever that begins no later than its last start, and nothing otherwise.
class TestByteMatcher {

    // No bound on the starts: the outcome is the unbounded match's.
    private static final int UNBOUNDED = -1;

    // Bytes the inputs and the extensions are drawn from: ASCII the patterns name, a space and
    // a newline for the classes and the line anchors, and the lead and continuation bytes of
    // two-, three- and four-byte characters, so a region can end inside one.
    private static final String[] PIECES = {
            "a", "b", "c", "x", " ", "\n", "1", "é", "€", "_", "\uD83D\uDE00"};

    // Bytes an extension may begin with besides whole pieces: continuations, which complete a
    // character the end cut, and a lone lead byte.
    private static final byte[] RAW_BYTES = {(byte) 0x82, (byte) 0xAC, (byte) 0xA9, (byte) 0xE2};

    // A long run of a stateful loop, past the tree engine's iteration limit, so a fancy
    // pattern led by it falls back to the flat backtracker and its class runs.
    private static final String BAIL_OUT = "ab".repeat(1500);

    private static final String[] ATOMS = {
            "a", "b", "c", "x", " ", ".", "[ab]", "[^a]", "\\w", "\\s", "\\d", "é", "[a-cé]",
            "\\p{L}", "\\b", "\\B", "$", "^", "\\n"};

    private static final String[] FANCY_ATOMS = {
            "(?=a)", "(?!b)", "(?=ab)", "(?<=a)", "(?<!b)", "(?>a+)", "a++", "(a)\\1",
            "(?=\\w+ )", "(?!x*$)"};

    private static final List<Set<Flag>> FLAG_SETS = List.of(
            EnumSet.noneOf(Flag.class),
            EnumSet.of(Flag.MULTILINE),
            EnumSet.of(Flag.CASE_INSENSITIVE),
            EnumSet.of(Flag.DOT_ALL));

    private static final int PATTERNS = 400;
    private static final int INPUTS_PER_PATTERN = 12;
    private static final int EXTENSIONS = 4;

    @ParameterizedTest
    @EnumSource(Engine.class)
    void aFalseHitEndMeansMoreInputChangesNothing(final Engine engine) {
        final Random random = new Random(54_001L + engine.ordinal());
        int checked = 0;
        for (int p = 0; p < PATTERNS; p++) {
            final String pattern = pattern(random, engine == Engine.FANCY || engine == Engine.TREE);
            final Set<Flag> flags = FLAG_SETS.get(random.nextInt(FLAG_SETS.size()));
            final BytePattern compiled = compileOrNull(engine, pattern, flags);
            if (compiled == null) {
                continue;
            }
            checked += checkSoundness(compiled, pattern + " on " + engine, random, false);
        }
        // Enough cases decided inside their regions that a false was really tested.
        assertThat(checked).as("cases with hitEnd false").isGreaterThan(200);
    }

    @ParameterizedTest
    @EnumSource(Engine.class)
    void aFalseHitEndFromABoundedSearchMeansMoreInputChangesNothing(final Engine engine) {
        final Random random = new Random(54_301L + engine.ordinal());
        int checked = 0;
        for (int p = 0; p < PATTERNS; p++) {
            final String pattern = pattern(random, engine == Engine.FANCY || engine == Engine.TREE);
            final Set<Flag> flags = FLAG_SETS.get(random.nextInt(FLAG_SETS.size()));
            final BytePattern compiled = compileOrNull(engine, pattern, flags);
            if (compiled == null) {
                continue;
            }
            checked += checkSoundness(compiled, pattern + " on " + engine, random, true);
        }
        assertThat(checked).as("cases with hitEnd false").isGreaterThan(200);
    }

    @Test
    void aFalseHitEndFromABoundedSearchMeansMoreInputChangesNothingOnTheCompilersChoice() {
        final Random random = new Random(54_400L);
        int checked = 0;
        for (int p = 0; p < PATTERNS; p++) {
            final String pattern = pattern(random, random.nextBoolean());
            final Set<Flag> flags = FLAG_SETS.get(random.nextInt(FLAG_SETS.size()));
            final BytePattern compiled = compileOrNull(null, pattern, flags);
            if (compiled == null) {
                continue;
            }
            checked += checkSoundness(compiled, pattern, random, true);
        }
        assertThat(checked).as("cases with hitEnd false").isGreaterThan(200);
    }

    @ParameterizedTest
    @EnumSource(Engine.class)
    void aBoundedSearchFindsTheSearchsMatchUpToItsLastStart(final Engine engine) {
        final Random random = new Random(54_500L + engine.ordinal());
        int found = 0;
        for (int p = 0; p < PATTERNS; p++) {
            final String pattern = pattern(random, engine == Engine.FANCY || engine == Engine.TREE);
            final Set<Flag> flags = FLAG_SETS.get(random.nextInt(FLAG_SETS.size()));
            final BytePattern compiled = compileOrNull(engine, pattern, flags);
            if (compiled == null) {
                continue;
            }
            found += checkBoundedAgainstUnbounded(compiled, pattern + " on " + engine, random);
        }
        // Enough matches inside their bounds that agreement on one was really tested.
        assertThat(found).as("cases matched within the bound").isGreaterThan(200);
    }

    @Test
    void aBoundedSearchFindsTheSearchsMatchUpToItsLastStartOnTheCompilersChoice() {
        // The compiler's choice takes in the scan plans and the end-anchored accelerations.
        final Random random = new Random(54_600L);
        int found = 0;
        for (int p = 0; p < PATTERNS; p++) {
            final String pattern = pattern(random, random.nextBoolean())
                                   + (random.nextInt(4) == 0 ? "$" : "");
            final Set<Flag> flags = FLAG_SETS.get(random.nextInt(FLAG_SETS.size()));
            final BytePattern compiled = compileOrNull(null, pattern, flags);
            if (compiled == null) {
                continue;
            }
            found += checkBoundedAgainstUnbounded(compiled, pattern, random);
        }
        assertThat(found).as("cases matched within the bound").isGreaterThan(200);
    }

    @ParameterizedTest
    @EnumSource(Engine.class)
    void aBoundedSearchTriesNoStartPastItsLast(final Engine engine) {
        final ByteMatcher matcher = BytePattern.compileForcing(engine, "abc", EnumSet.noneOf(Flag.class)).matcher();
        final byte[] data = bytes("xxabcxxabc");
        assertThat(matcher.search(data, 0, 0, 1, data.length)).isFalse();
        assertThat(matcher.search(data, 0, 0, 2, data.length)).isTrue();
        assertThat(matcher.start()).isEqualTo(2);
        assertThat(matcher.search(data, 0, 3, 6, data.length)).isFalse();
        assertThat(matcher.search(data, 0, 3, 7, data.length)).isTrue();
        assertThat(matcher.start()).isEqualTo(7);
    }

    @ParameterizedTest
    @EnumSource(Engine.class)
    void aBoundedMissShortOfTheEndDoesNotHitIt(final Engine engine) {
        final ByteMatcher matcher = BytePattern.compileForcing(engine, "abc", EnumSet.noneOf(Flag.class)).matcher();
        final byte[] data = bytes("xxxxxxxx");
        // Every start tried was refused by its first byte, even those too near the end for a match
        assertThat(matcher.search(data, 0, 0, 5, data.length)).isFalse();
        assertThat(matcher.hitEnd()).isFalse();
        assertThat(matcher.search(data, 0, 0, 7, data.length)).isFalse();
        assertThat(matcher.hitEnd()).isFalse();
        // A start at the end: given more, a match might begin there
        assertThat(matcher.search(data, 0, 0, 8, data.length)).isFalse();
        assertThat(matcher.hitEnd()).isTrue();
        // An attempt that ran to the end examined it
        final byte[] cut = bytes("xxxxxxab");
        assertThat(matcher.search(cut, 0, 0, 5, cut.length)).isFalse();
        assertThat(matcher.hitEnd()).isFalse();
        assertThat(matcher.search(cut, 0, 0, 6, cut.length)).isFalse();
        assertThat(matcher.hitEnd()).isTrue();
        // A long pattern's starts within its length of the end are judged by what they read
        final ByteMatcher longer = BytePattern.compileForcing(engine, "abcdefghijklmnop", EnumSet.noneOf(Flag.class))
                .matcher();
        final byte[] dashes = bytes("-".repeat(60));
        assertThat(longer.search(dashes, 0, 5, 59, dashes.length)).isFalse();
        assertThat(longer.hitEnd()).isFalse();
    }

    @Test
    void aBoundedMissShortOfTheEndDoesNotHitItWhenTheSearchIsAcceleratedFromTheEnd() {
        // Unbounded, the reverse finder reads from the end; bounded, only the starts tried count
        final byte[] data = bytes("..1..ab;....ab;.....");
        for (final String pattern : List.of("(1+)$", "(1+)\\z", "(END)$")) {
            final ByteMatcher matcher = BytePattern.compile(pattern).matcher();
            assertThat(matcher.search(data, 0, 1, 4, data.length)).as(pattern).isFalse();
            assertThat(matcher.hitEnd()).as(pattern).isFalse();
        }
    }

    @ParameterizedTest
    @EnumSource(Engine.class)
    void aBoundedMissNoStartOfWhichCanReachTheEndDoesNotHitIt(final Engine engine) {
        // A zero-width end anchor: the tail window lies at the end, past every start tried
        final byte[] data = bytes("x1;" + "~".repeat(40));
        for (final String pattern : List.of("$", "\\z", "\\b$", "(?<=;)$")) {
            final BytePattern compiled = compileOrNull(engine, pattern, EnumSet.noneOf(Flag.class));
            if (compiled == null) {
                continue;
            }
            final ByteMatcher matcher = compiled.matcher();
            assertThat(matcher.search(data, 3, 4, 7, data.length)).as("%s on %s", pattern, engine).isFalse();
            assertThat(matcher.hitEnd()).as("%s on %s", pattern, engine).isFalse();
        }
    }

    @ParameterizedTest
    @EnumSource(value = Engine.class, names = {"FANCY", "TREE"})
    void aBoundedSearchIsOneBegunAtTheRegionsStart(final Engine engine) {
        // `\G` holds where the region begins, not at `from`: each case starts its match at `from`
        final byte[] twice = bytes("abab");
        final ByteMatcher leading = BytePattern.compileForcing(engine, "\\Gab", EnumSet.noneOf(Flag.class)).matcher();
        assertThat(leading.search(twice, 0, 0, 3, twice.length)).isTrue();
        assertThat(leading.start()).isZero();
        assertThat(leading.search(twice, 0, 2, 3, twice.length)).isFalse();
        final ByteMatcher either = BytePattern.compileForcing(engine, "(?:\\G|,)b", EnumSet.noneOf(Flag.class))
                .matcher();
        final byte[] list = bytes("xb,b");
        assertThat(either.search(list, 0, 1, 3, list.length)).isTrue();
        assertThat(either.start()).isEqualTo(2);
        final ByteMatcher notThere = BytePattern.compileForcing(engine, "(?!\\G)ab", EnumSet.noneOf(Flag.class))
                .matcher();
        assertThat(notThere.search(twice, 0, 2, 3, twice.length)).isTrue();
        assertThat(notThere.start()).isEqualTo(2);
        // A region begun past the array's start, and a bound past the region's end, which is no
        // bound left off: `\G` at the region's start, behind the match
        final ByteMatcher behind = BytePattern.compileForcing(engine, "(?<=\\Ga)b", EnumSet.noneOf(Flag.class))
                .matcher();
        final byte[] after = bytes("xab");
        assertThat(behind.search(after, 1, 2, 2, after.length)).isTrue();
        assertThat(behind.search(after, 1, 2, Integer.MAX_VALUE, after.length)).isTrue();
        assertThat(behind.start()).isEqualTo(2);
    }

    @Test
    void aBoundedSearchLeavesTheMatcherUnbounded() {
        final ByteMatcher matcher = BytePattern.compile("abc").matcher();
        final byte[] data = bytes("xxxxabc");
        assertThat(matcher.search(data, 0, 0, 2, data.length)).isFalse();
        assertThat(matcher.match(data, 0, data.length, Anchoring.UNANCHORED)).isTrue();
        assertThat(matcher.start()).isEqualTo(4);
    }

    @Test
    void aBoundedSearchEndingBeforeItBeginsIsRefused() {
        final ByteMatcher matcher = BytePattern.compile("abc").matcher();
        assertThatThrownBy(() -> matcher.search(bytes("abc"), 0, 2, 1, 3))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aFalseHitEndMeansMoreInputChangesNothingOnTheCompilersChoice() {
        final Random random = new Random(54_100L);
        int checked = 0;
        for (int p = 0; p < PATTERNS; p++) {
            final String pattern = pattern(random, random.nextBoolean());
            final Set<Flag> flags = FLAG_SETS.get(random.nextInt(FLAG_SETS.size()));
            final BytePattern compiled = compileOrNull(null, pattern, flags);
            if (compiled == null) {
                continue;
            }
            checked += checkSoundness(compiled, pattern, random, false);
        }
        assertThat(checked).as("cases with hitEnd false").isGreaterThan(200);
    }

    @Test
    void aFalseHitEndMeansMoreInputChangesNothingInASingleByteForm() {
        // A byte is a character, so nothing is cut by the end but the end itself.
        final Random random = new Random(54_200L);
        int checked = 0;
        for (int p = 0; p < PATTERNS; p++) {
            final String pattern = pattern(random, random.nextBoolean());
            final Set<Flag> flags = FLAG_SETS.get(random.nextInt(FLAG_SETS.size()));
            final BytePattern compiled;
            try {
                compiled = BytePattern.compile(pattern, flags, Encoding.RAW);
            } catch (final RuntimeException e) {
                continue;
            }
            checked += checkSoundness(compiled, pattern + " in RAW", random, false);
        }
        assertThat(checked).as("cases with hitEnd false").isGreaterThan(200);
    }

    @Test
    void inASingleByteFormNoByteIsACutCharacter() {
        // A UTF-8 lead byte near the end is just a byte, so a miss decided before it stands.
        final ByteMatcher matcher = BytePattern.compile("(?=a)a[bc]d?",
                EnumSet.noneOf(Flag.class), Encoding.RAW).matcher();
        final byte[] data = {'a', (byte) 0xF0, 'z', 'z'};
        assertThat(matcher.match(data, 0, data.length, Anchoring.ANCHORED)).isFalse();
        assertThat(matcher.hitEnd()).isFalse();
    }

    @Test
    void endAnchoredSearchesAlwaysHitTheEnd() {
        // The accelerated searches for an end-anchored pattern ask where the region ends.
        for (final String pattern : List.of("abc$", "a+$", "[a-z]+\\z")) {
            final ByteMatcher matcher = BytePattern.compile(pattern).matcher();
            final byte[] data = bytes("xx abc");
            matcher.match(data, 0, data.length, Anchoring.UNANCHORED);
            assertThat(matcher.hitEnd()).as(pattern).isTrue();
        }
    }

    @ParameterizedTest
    @EnumSource(Engine.class)
    void aMatchDecidedInsideTheRegionDoesNotHitTheEnd(final Engine engine) {
        final String fancy = engine == Engine.FANCY || engine == Engine.TREE
                ? "(?=a)"
                : "";
        assertHitEnd(engine, fancy + "ab+c", "abbbc and more", Anchoring.ANCHORED, false);
        assertHitEnd(engine, fancy + "ab+c", "xxabbbc and more", Anchoring.UNANCHORED, false);
        assertHitEnd(engine, fancy + "a[^,]*,", "abc,def", Anchoring.ANCHORED, false);
        assertHitEnd(engine, fancy + "a\\b", "a bc", Anchoring.ANCHORED, false);
    }

    @ParameterizedTest
    @EnumSource(Engine.class)
    void aMissDecidedInsideTheRegionDoesNotHitTheEnd(final Engine engine) {
        assertHitEnd(engine, "ab+c", "abbbx and more", Anchoring.ANCHORED, false);
        assertHitEnd(engine, "a[^,]*,", "xbc,def", Anchoring.ANCHORED, false);
        // Refused by its first byte, in a region shorter than its shortest match
        assertHitEnd(engine, "abcdefghijklmnop", "zz", Anchoring.ANCHORED, false);
        assertHitEnd(engine, "(a|ab)(cdefghijklmnopq)", "zz", Anchoring.ANCHORED, false);
    }

    @ParameterizedTest
    @EnumSource(Engine.class)
    void aResultTheRegionsEndCouldChangeHitsTheEnd(final Engine engine) {
        // A greedy run stopped by the end, and a miss for want of bytes.
        assertHitEnd(engine, "ab+", "abbb", Anchoring.ANCHORED, true);
        assertHitEnd(engine, "ab+c", "abbb", Anchoring.ANCHORED, true);
        // A match stopping short of the end because the next repeat was incomplete.
        assertHitEnd(engine, "(?:ab)+", "ababa", Anchoring.ANCHORED, true);
        // A failed search: a match could begin past the end.
        assertHitEnd(engine, "abc", "xxxxx", Anchoring.UNANCHORED, true);
        // A character cut by the end of the region: the lead byte of a two-byte one.
        assertHitEnd(engine, "a.", new byte[] {'a', (byte) 0xC3}, Anchoring.ANCHORED, true);
        // A word boundary before a cut character, which may be a letter or not.
        assertHitEnd(engine, "a\\b", new byte[] {'a', (byte) 0xC3}, Anchoring.ANCHORED, true);
        // A literal run out part way, well after the attempt began.
        assertHitEnd(engine, "xabcdefgh", "xabcd", Anchoring.ANCHORED, true);
    }

    @ParameterizedTest
    @EnumSource(value = Engine.class, names = {"FANCY", "TREE"})
    void lookaheadPastAMatchsEndHitsTheEnd(final Engine engine) {
        // The match is two bytes; the lookahead read the rest.
        assertHitEnd(engine, "[a-z]{2}(?=ab|cd)", "xya", Anchoring.ANCHORED, true);
        assertHitEnd(engine, "[a-z]{2}(?=ab|cd)", "xyab and more", Anchoring.ANCHORED, false);
        // A miss decided by the lookahead reading to the end.
        assertHitEnd(engine, "x(?!y*$)", "xyy", Anchoring.ANCHORED, true);
    }

    @ParameterizedTest
    @EnumSource(value = Engine.class, names = {"FANCY", "TREE"})
    void aRunOfAClassStoppedByTheEndHitsTheEnd(final Engine engine) {
        // Greedy: the run reaches the end and the match ends with it.
        assertHitEnd(engine, "(?=a)a[a-z]*", "abc", Anchoring.ANCHORED, true);
        // The line idiom's run loop: a line with no newline yet.
        assertHitEnd(engine, "((?:[^\\n]*\\n)*?)x", "ab\ncd", Anchoring.ANCHORED, true);
    }

    @Test
    void theFlatBacktrackersClassRunsStoppedByTheEndHitTheEnd() {
        // The class runs exist only in a fancy program the compiler chose, and run only when
        // the tree gives up, which a long stateful loop makes it do.
        final String loop = "(?=a)(?:(a)|b)*";
        assertCompilersChoice(loop + "x[a-z]*", BAIL_OUT + "xabc", true);
        assertCompilersChoice(loop + "x[a-z]*,", BAIL_OUT + "xabc,d", false);
        // Lazy, meeting a three-byte character cut after its second byte.
        final byte[] cut = (BAIL_OUT + "x\u20ac").getBytes(StandardCharsets.UTF_8);
        assertCompilersChoice(loop + "x[^,]*?,", Arrays.copyOf(cut, cut.length - 1), true);
    }

    @ParameterizedTest
    @EnumSource(value = Engine.class, names = {"FANCY", "TREE"})
    void aBackreferenceCutByTheEndHitsTheEnd(final Engine engine) {
        assertHitEnd(engine, "(ab)\\1", "aba", Anchoring.ANCHORED, true);
        assertHitEnd(engine, "(ab)\\1", "abxb", Anchoring.ANCHORED, false);
    }

    @Test
    void aMatchBeginningAtTheEndHitsTheEnd() {
        // An empty match at the end reads the byte after it, to know no character continues
        // there; a window's blanked tail says none does, and the input may say otherwise.
        final byte[] data = {'a', '\n', 0};
        final ByteMatcher matcher = BytePattern.compile("(?m)^").matcher();
        assertThat(matcher.match(data, 2, 2, Anchoring.ANCHORED)).isTrue();
        assertThat(matcher.hitEnd()).isTrue();
    }

    @Test
    void eachCallReportsItsOwnHitEnd() {
        final ByteMatcher matcher = BytePattern.compile("ab+").matcher();
        matcher.match(bytes("abbb"), 0, 4, Anchoring.ANCHORED);
        assertThat(matcher.hitEnd()).isTrue();
        matcher.match(bytes("abbbx"), 0, 5, Anchoring.ANCHORED);
        assertThat(matcher.hitEnd()).isFalse();
    }

    @Test
    void eachCallReportsItsOwnHitEndWithContextBeforeTheSearch() {
        final ByteMatcher matcher = BytePattern.compile("ab+").matcher();
        matcher.match(bytes("xxabbb"), 1, 2, 6, Anchoring.ANCHORED);
        assertThat(matcher.hitEnd()).isTrue();
        matcher.match(bytes("xxabbbx"), 1, 2, 7, Anchoring.ANCHORED);
        assertThat(matcher.hitEnd()).isFalse();
    }

    private static void assertCompilersChoice(final String pattern,
                                              final String input,
                                              final boolean expected) {
        assertCompilersChoice(pattern, bytes(input), expected);
    }

    private static void assertCompilersChoice(final String pattern,
                                              final byte[] data,
                                              final boolean expected) {
        final ByteMatcher matcher = BytePattern.compile(pattern).matcher();
        matcher.match(data, 0, data.length, Anchoring.ANCHORED);
        assertThat(matcher.hitEnd()).as("%s over %d bytes", pattern, data.length)
                .isEqualTo(expected);
    }

    // Checks every generated case for one pattern; returns how many had hitEnd false.
    private static int checkSoundness(final BytePattern compiled,
                                      final String label,
                                      final Random random,
                                      final boolean bounded) {
        int checked = 0;
        for (int i = 0; i < INPUTS_PER_PATTERN; i++) {
            final byte[] input = bytes(input(random, 1 + random.nextInt(12)));
            final int to = random.nextInt(input.length + 1);
            final int from = random.nextInt(to + 1);
            // Bounded anywhere from the search's start to past the region's end
            final int lastStart = bounded
                    ? from + random.nextInt(to - from + 3)
                    : UNBOUNDED;
            // A bounded search is unanchored
            final Anchoring anchoring = !bounded && random.nextBoolean()
                    ? Anchoring.ANCHORED
                    : Anchoring.UNANCHORED;
            // The short region's array runs on past it with stale bytes, as a reused buffer's
            // may: what lies there is no part of the input, and the extension replaces it.
            final byte[] shortData = Arrays.copyOf(input, to + random.nextInt(3));
            for (int stale = to; stale < shortData.length; stale++) {
                // A blanked tail, as the engine's window leaves, or any old byte.
                shortData[stale] = random.nextBoolean()
                        ? 0
                        : (byte) random.nextInt(0x100);
            }
            final Outcome before = outcome(compiled, shortData, from, to, anchoring, lastStart);
            if (before == null || before.hitEnd()) {
                continue;
            }
            checked++;
            for (int e = 0; e < EXTENSIONS; e++) {
                final byte[] more = extension(random);
                final byte[] longData = Arrays.copyOf(shortData, to + more.length);
                // Copied over the stale bytes, so the array is exactly the longer region.
                System.arraycopy(more, 0, longData, to, more.length);
                final Outcome after = outcome(compiled, longData, from, longData.length,
                        anchoring, lastStart);
                if (after == null) {
                    continue;
                }
                assertThat(after.groups())
                        .as("%s, %s from %d to start %d over \"%s\", then with \"%s\" after it", label,
                                anchoring, from, lastStart, text(Arrays.copyOf(shortData, to)), text(more))
                        .isEqualTo(before.groups());
            }
        }
        return checked;
    }

    // Checks bounded searches of one pattern against unbounded ones; returns how many matched.
    private static int checkBoundedAgainstUnbounded(final BytePattern compiled,
                                                    final String label,
                                                    final Random random) {
        int found = 0;
        for (int i = 0; i < INPUTS_PER_PATTERN; i++) {
            final byte[] data = bytes(input(random, 1 + random.nextInt(16)));
            final int to = random.nextInt(data.length + 1);
            final int regionFrom = random.nextInt(to + 1);
            final int from = regionFrom + random.nextInt(to - regionFrom + 1);
            final int lastStart = from + random.nextInt(to - from + 2);
            final ByteMatcher unbounded = compiled.matcher();
            final ByteMatcher bounded = compiled.matcher();
            final boolean all;
            final boolean some;
            try {
                all = unbounded.match(data, regionFrom, from, to, Anchoring.UNANCHORED);
                some = bounded.search(data, regionFrom, from, lastStart, to);
            } catch (final MatchLimitException | IllegalStateException e) {
                continue;
            }
            final String as = String.format("%s from %d to start %d in [%d, %d) of \"%s\"", label, from,
                    lastStart, regionFrom, to, text(data));
            final boolean within = all && unbounded.start() <= lastStart;
            assertThat(some).as(as).isEqualTo(within);
            if (within) {
                found++;
                for (int g = 0; g <= compiled.groupCount(); g++) {
                    assertThat(bounded.start(g)).as(as + ", group " + g).isEqualTo(unbounded.start(g));
                    assertThat(bounded.end(g)).as(as + ", group " + g).isEqualTo(unbounded.end(g));
                }
            }
        }
        return found;
    }

    // The match's outcome: a lone -2 when it matched nothing, otherwise every group's span.
    // Bounded to `lastStart` unless it is UNBOUNDED, which a bounded search's must be unanchored.
    private static Outcome outcome(final BytePattern compiled,
                                   final byte[] data,
                                   final int from,
                                   final int to,
                                   final Anchoring anchoring,
                                   final int lastStart) {
        final ByteMatcher matcher = compiled.matcher();
        final boolean found;
        try {
            found = lastStart == UNBOUNDED
                    ? matcher.match(data, from, to, anchoring)
                    : matcher.search(data, from, from, lastStart, to);
        } catch (final MatchLimitException | IllegalStateException e) {
            // The step budget refused the input, or a pinned bounded backtracker cannot run
            // the program: no outcome to compare.
            return null;
        }
        final List<Integer> groups = new ArrayList<>();
        if (found) {
            for (int g = 0; g <= compiled.groupCount(); g++) {
                groups.add(matcher.start(g));
                groups.add(matcher.end(g));
            }
        } else {
            groups.add(-2);
        }
        return new Outcome(groups, matcher.hitEnd());
    }

    private static void assertHitEnd(final Engine engine,
                                     final String pattern,
                                     final String input,
                                     final Anchoring anchoring,
                                     final boolean expected) {
        assertHitEnd(engine, pattern, bytes(input), anchoring, expected);
    }

    private static void assertHitEnd(final Engine engine,
                                     final String pattern,
                                     final byte[] data,
                                     final Anchoring anchoring,
                                     final boolean expected) {
        final BytePattern compiled = compileOrNull(engine, pattern, EnumSet.noneOf(Flag.class));
        if (compiled == null) {
            return; // the engine cannot run this pattern; the others cover it
        }
        final ByteMatcher matcher = compiled.matcher();
        matcher.match(data, 0, data.length, anchoring);
        assertThat(matcher.hitEnd())
                .as("%s on %s over \"%s\", %s", pattern, engine, text(data), anchoring)
                .isEqualTo(expected);
    }

    // Null when the engine refuses the pattern, or nothing compiles it.
    private static BytePattern compileOrNull(final Engine engine,
                                             final String pattern,
                                             final Set<Flag> flags) {
        try {
            return engine == null
                    ? BytePattern.compile(pattern, flags)
                    : BytePattern.compileForcing(engine, pattern, flags);
        } catch (final RuntimeException e) {
            return null;
        }
    }

    private static String pattern(final Random random, final boolean fancy) {
        final StringBuilder pattern = new StringBuilder();
        final int terms = 1 + random.nextInt(4);
        for (int t = 0; t < terms; t++) {
            pattern.append(term(random, fancy, 2));
        }
        return pattern.toString();
    }

    private static String term(final Random random, final boolean fancy, final int depth) {
        final String atom;
        final int kind = random.nextInt(10);
        if (fancy && kind == 0) {
            atom = FANCY_ATOMS[random.nextInt(FANCY_ATOMS.length)];
        } else if (depth > 0 && kind == 1) {
            atom = "(" + term(random, fancy, depth - 1) + "|" + term(random, fancy, depth - 1)
                   + ")";
        } else if (depth > 0 && kind == 2) {
            atom = "(?:" + term(random, fancy, depth - 1) + term(random, fancy, depth - 1) + ")";
        } else {
            atom = ATOMS[random.nextInt(ATOMS.length)];
        }
        if (atom.startsWith("\\b") || atom.startsWith("\\B") || atom.equals("$")
            || atom.equals("^") || atom.startsWith("(?") && !atom.startsWith("(?:")) {
            return atom; // an assertion takes no quantifier
        }
        return atom + switch (random.nextInt(9)) {
            case 0 -> "*";
            case 1 -> "+";
            case 2 -> "?";
            case 3 -> "{1,3}";
            case 4 -> "*?";
            case 5 -> "+?";
            default -> "";
        };
    }

    private static String input(final Random random, final int pieces) {
        final StringBuilder input = new StringBuilder();
        for (int i = 0; i < pieces; i++) {
            input.append(PIECES[random.nextInt(PIECES.length)]);
        }
        return input.toString();
    }

    // More input: whole pieces, sometimes led by bytes completing a character the end cut.
    private static byte[] extension(final Random random) {
        final byte[] pieces = bytes(input(random, 1 + random.nextInt(6)));
        if (random.nextInt(3) != 0) {
            return pieces;
        }
        // Up to three, so a four-byte character cut after its lead byte can be completed.
        final int lead = 1 + random.nextInt(3);
        final byte[] more = new byte[lead + pieces.length];
        for (int i = 0; i < lead; i++) {
            more[i] = RAW_BYTES[random.nextInt(RAW_BYTES.length)];
        }
        System.arraycopy(pieces, 0, more, lead, pieces.length);
        return more;
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String text(final byte[] data) {
        return new String(data, StandardCharsets.UTF_8).replace("\n", "\\n");
    }

    private record Outcome(List<Integer> groups, boolean hitEnd) {
    }
}
