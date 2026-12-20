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

package stroom.shapeshifter.regex;

/// A backtracking search exhausted its step budget.
///
/// The fancy constructs are where the linear-time guarantee does not hold — backreference
/// matching is NP-complete, so no engine could restore it — and this exception is the
/// containment: a pathological pattern-input pair costs a bounded amount of work and then fails
/// loudly, rather than hanging a pipeline thread. Both unbounded engines
/// ([Engine#TREE] and [Engine#FANCY]) enforce the same budget; a pinned tree
/// engine also reports its recursion-depth limit this way. Patterns without fancy constructs
/// never surface it unpinned: their searches fall back to the linear simulation instead.
///
/// The budget is a million steps for each start position's attempt and, for the search in all,
/// a million plus 256 for each byte searched: an ordinary pattern does not run out on a large
/// region, and one that costs more at every start is still stopped in bounded time.
///
/// Raised per search; the matcher remains usable afterwards. The engine's levels end the run
/// with a fatal message naming the mode whose pattern it was.
public final class MatchLimitException extends RuntimeException {

    public MatchLimitException(final String message) {
        super(message);
    }
}
