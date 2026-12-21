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

import stroom.shapeshifter.regex.MatchLimitException;

/// The step budget the unbounded backtracking engines (the tree and the unbounded backtracker) share.
///
/// Two limits, both in steps. Each start position's attempt has [#PER_START], so one
/// catastrophic attempt stops in tens of milliseconds. The search as a whole has [#forSearch], which
/// grows with the bytes searched, so an ordinary pattern that costs a few steps a byte does not
/// run out on a large region, and a search that costs more for every start, quadratic in the
/// region, is still stopped in bounded time. A single budget per search, as it was, refused
/// ordinary lookaheads and backreferences over a region of a few hundred KiB; a budget per start
/// alone let a quadratic search run for hours over a large one.
///
/// A tree search with the simulation behind it keeps one flat [#PER_START] for the whole
/// search: what it gives up on the simulation answers in linear time, so giving up early costs
/// only the rerun, where a budget growing with the region would spend up to 256 tree steps a
/// byte before handing over.
public final class StepBudget {

    /// Steps one start position's attempt may take. At the ~50 ns a step the engines measure,
    /// a pathological attempt is stopped in some tens of milliseconds; fancy-regex ships the
    /// same idea at the same order of magnitude.
    static final long PER_START = 1_000_000;

    /// Steps the search may take for each byte it searches, beyond [#PER_START].
    static final long PER_BYTE = 256;

    private StepBudget() {
    }

    /// The steps a search from `start` to `to` may take in all.
    ///
    /// @param start     the first start position.
    /// @param to        the region's end.
    /// @param fallsBack whether the simulation answers if the search gives up.
    /// @return the search's budget.
    public static long forSearch(final int start, final int to, final boolean fallsBack) {
        return fallsBack
                ? PER_START
                : PER_START + PER_BYTE * Math.max(0, to - start);
    }

    /// The steps the next attempt may take: its own budget, or what the search has left if less.
    ///
    /// @param left the steps the search has left.
    /// @return the attempt's budget.
    public static long forAttempt(final long left) {
        return Math.min(PER_START, left);
    }

    /// The exception for a budget run out; one message, wherever the budget was charged.
    ///
    /// @return the exception to throw.
    public static MatchLimitException exceeded() {
        return new MatchLimitException(
                "the search took more than " + PER_START + " steps at one position, or more in all "
                + "than " + PER_START + " and " + PER_BYTE + " more for each byte searched, which only a "
                + "pathological combination of pattern and input does; the pattern backtracks "
                + "catastrophically and needs restructuring");
    }
}
