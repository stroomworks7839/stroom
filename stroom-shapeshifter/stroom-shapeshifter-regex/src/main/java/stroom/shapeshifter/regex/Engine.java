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

/// The engines a pattern can run on, in order of how much machinery they need.
/// An engine's ordinal is the tier [BytePattern#explain()] reports. Machinery is not cost: [#TREE],
/// the biggest machine, measured faster than every flat engine on the corpus (D32).
///
/// The compiler picks the cheapest engine that can give the right answer, and says which through
/// [BytePattern#explain()]. That is a deliberate part of the design rather than an internal
/// detail: a pattern falling to a more expensive engine is usually an authoring mistake, and an
/// author who can see it is an author who can fix it.
public enum Engine {

    /// A straight-line scan plan with no automaton, for a pattern whose next byte always determines
    /// its next step. Around 1.5 to 9.5 nanoseconds per input byte.
    SCAN_PLAN("scan plan"),

    /// Depth-first matching with backtracking, bounded by a bitset of every (instruction, position)
    /// already tried so that it cannot take exponential time, at the price of memory proportional
    /// to program size × input length. It runs only when pinned, as the differential suite's
    /// witness from a second algorithm family; [#TREE] measured faster on every corpus pattern
    /// (D32).
    BACKTRACK("bounded backtracking"),

    /// Breadth-first simulation of a Thompson NFA, a Pike VM, advancing every live thread in
    /// lockstep. Linear time whatever the input, so catastrophic backtracking is unrepresentable,
    /// but it pays a fixed cost at every input position: around 21 to 27 nanoseconds per byte
    /// regardless of the pattern. It is the guarantee beneath [#TREE] for an ambiguous pattern:
    /// whatever the tree gives up on, this finishes.
    SIMULATE("NFA simulation"),

    /// Unbounded backtracking over the flat program, for the constructs that are not regular:
    /// backreferences, lookaround, atomic groups and possessive quantifiers, and `\G`. A
    /// backreference's future depends on capture state, which a simulation's state cannot carry
    /// and which invalidates [#BACKTRACK]'s visited-set bound, so this trades the linear-time
    /// guarantee for the capability and contains the loss with a step budget: a pathological
    /// pattern-input pair raises [MatchLimitException] rather than hanging. It is [#TREE]'s
    /// structural fallback for a fancy pattern, since an explicit stack cannot run out of
    /// call-stack depth, and is pinnable for the differential suite.
    FANCY("unbounded backtracking"),

    /// The JDK's architecture over this dialect and byte input: the pattern compiles to a tree of
    /// node objects, each construct with its own `match()`, recursion serving as the undo log. It
    /// measured at or ahead of the JDK across the board (`05-engine-benchmarks.md` §10.3, §10.4),
    /// and runs first for every fancy pattern, with [#FANCY] as its fallback (D31), and for every
    /// ambiguous one, with [#SIMULATE] as the fallback that keeps the linear-time promise (D32).
    /// Its one structural limit is recursion depth on long records with stateful loops, contained
    /// by a loop-depth guard that hands the search to the fallback instead of meeting
    /// `StackOverflowError`.
    TREE("node-tree backtracking");

    private final String description;

    Engine(final String description) {
        this.description = description;
    }

    /// How this engine is named in [BytePattern#explain()] and in reports.
    public String description() {
        return description;
    }
}
