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

package stroom.shapeshifter.regex.internal;

import stroom.shapeshifter.regex.ByteMatcher;
import stroom.shapeshifter.regex.BytePattern;
import stroom.shapeshifter.regex.Engine;
import stroom.shapeshifter.regex.MatchLimitException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The unbounded backtracking engines' step budget ([StepBudget]): a million steps a start
/// position and, for the search in all, a million plus 256 a byte searched, or a flat million
/// where the simulation stands behind the tree.
class TestStepBudget {

    /// Enough `a`s that one attempt of `(a+)+b\1` costs more than its million steps, and few
    /// enough that the search's budget over the region behind them would allow it.
    private static final int ATTEMPT_AS = 24;

    private static final String LINE = "the quick brown fox jumps over the lazy dog\n";

    /// Over ordinary text, `\w+(?=:)` costs a few steps a byte; one budget for the whole search
    /// ran out at 256 KiB.
    @ParameterizedTest
    @EnumSource(value = Engine.class, names = {"TREE", "FANCY"})
    void anOrdinaryLookaheadSearchesALargeRegionToItsEnd(final Engine engine) {
        final ByteMatcher matcher = matcher(engine, "\\w+(?=:)");
        final String text = lines(1 << 20);
        assertThat(matcher.find(bytes(text))).isFalse();
        assertThat(matcher.find(bytes(text + "end:"))).isTrue();
        assertThat(matcher.end(0) - matcher.start(0)).isEqualTo("end".length());
    }

    /// A lookahead that reads to each line's end costs half a line's length a byte, some 90 over
    /// these lines: within 256 a byte, beyond a budget much smaller.
    @ParameterizedTest
    @EnumSource(value = Engine.class, names = {"TREE", "FANCY"})
    void aLookaheadToEachLinesEndSearchesALargeRegionOfLines(final Engine engine) {
        final ByteMatcher matcher = matcher(engine, "(?=[^\\n]*\\|)");
        final String line = "x".repeat(180) + "\n";
        final String text = line.repeat((1 << 20) / line.length() + 1);
        assertThat(matcher.find(bytes(text))).isFalse();
        assertThat(matcher.find(bytes(text + "|"))).isTrue();
    }

    /// `\b(\w+) \1\b` ran out at 1 MiB under one budget for the search.
    @ParameterizedTest
    @EnumSource(value = Engine.class, names = {"TREE", "FANCY"})
    void anOrdinaryBackreferenceSearchesALargeRegionToItsEnd(final Engine engine) {
        final ByteMatcher matcher = matcher(engine, "\\b(\\w+) \\1\\b");
        final String text = lines(2 << 20);
        assertThat(matcher.find(bytes(text))).isFalse();
        assertThat(matcher.find(bytes(text + "again again"))).isTrue();
    }

    /// Each start's attempt is cheap, but every one reads to the region's end: the search costs
    /// the square of the region, and the whole search's budget stops it.
    @ParameterizedTest
    @EnumSource(value = Engine.class, names = {"TREE", "FANCY"})
    void aSearchQuadraticInTheRegionIsStopped(final Engine engine) {
        final ByteMatcher matcher = matcher(engine, "(?=.*\\|)");
        assertThatThrownBy(() -> matcher.find(bytes("a".repeat(64 * 1024))))
                .isInstanceOf(MatchLimitException.class)
                .hasMessageContaining("steps at one position");
    }

    /// One catastrophic attempt, at the first start, is stopped at its own budget although the
    /// large region behind it leaves the whole search's budget far from spent.
    @ParameterizedTest
    @EnumSource(value = Engine.class, names = {"TREE", "FANCY"})
    void oneCatastrophicAttemptIsStoppedAtItsOwnBudget(final Engine engine) {
        final ByteMatcher matcher = matcher(engine, "(a+)+b\\1");
        final byte[] data = bytes("a".repeat(ATTEMPT_AS) + "x".repeat(1 << 20));
        assertThatThrownBy(() -> matcher.find(data))
                .isInstanceOf(MatchLimitException.class);
        assertThat(matcher.find(bytes("aabaa"))).isTrue();
    }

    @Test
    void theSearchsBudgetGrowsWithTheBytesSearched() {
        assertThat(StepBudget.forSearch(10, 10, false)).isEqualTo(StepBudget.PER_START);
        assertThat(StepBudget.forSearch(10, 110, false)).isEqualTo(StepBudget.PER_START + 25_600);
        assertThat(StepBudget.forSearch(110, 10, false)).isEqualTo(StepBudget.PER_START);
    }

    /// The simulation answers what the tree gives up on, so the tree gives up at a flat budget.
    @Test
    void aSearchWithTheSimulationBehindItHasAFlatBudget() {
        assertThat(StepBudget.forSearch(0, 1 << 20, true)).isEqualTo(StepBudget.PER_START);
    }

    @Test
    void anAttemptHasItsOwnBudgetOrWhatTheSearchHasLeft() {
        assertThat(StepBudget.forAttempt(5_000_000)).isEqualTo(StepBudget.PER_START);
        assertThat(StepBudget.forAttempt(40)).isEqualTo(40);
        assertThat(StepBudget.forAttempt(-3)).isEqualTo(-3);
    }

    private static ByteMatcher matcher(final Engine engine, final String pattern) {
        return BytePattern.compileForcing(engine, pattern, Set.of()).matcher();
    }

    private static String lines(final int atLeast) {
        return LINE.repeat(atLeast / LINE.length() + 1);
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
