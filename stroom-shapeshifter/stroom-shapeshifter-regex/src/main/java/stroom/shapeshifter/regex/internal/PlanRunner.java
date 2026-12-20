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

package stroom.shapeshifter.regex.internal;

/// Executes a [Plan] against a byte array.
///
/// A single forward pass with no backtracking: every op either consumes bytes and continues, or
/// fails the whole attempt. That is what the one-pass analysis buys, and it is why the plan can
/// be a loop over flat arrays rather than a thread list.
public final class PlanRunner {

    /// No match: what the automaton engines return, which say whether they reached the region's
    /// end through their own flag. The plan says it through the value it returns, [#missAt].
    public static final int NO_MATCH = -1;

    private PlanRunner() {
    }

    /// Runs `plan` starting at `start`.
    ///
    /// @param regionFrom the start of the search region. Distinct from `start`: during an
    ///                   unanchored search `start` advances, but `^` and `\A`
    ///                   must still refer to where the region began, or a start-anchored pattern
    ///                   would match at any offset.
    /// @param start      the offset this attempt begins at.
    /// @param slots      capture slots, which the caller must fill with -1 before each attempt.
    /// @return the end offset of the match; or, when there is none, a negative value from which
    ///         [#furthestExamined] recovers how far the attempt looked. Every op examines its
    ///         cursor and at most a character's bytes after it, and the cursor only advances, so
    ///         a match's end, or a miss's furthest position, plus the longest character in the
    ///         plan's form, bounds every byte the attempt examined. That is how the caller knows
    ///         whether the outcome depended on the region's end (`ByteMatcher#hitEnd()`) at no
    ///         cost to an attempt that ends inside it.
    public static int run(final Plan plan,
                          final byte[] data,
                          final int regionFrom,
                          final int start,
                          final int to,
                          final int[] slots) {
        final int[] op = plan.op;
        final int[] a = plan.a;
        final int[] b = plan.b;
        final int[] c = plan.c;

        int pc = 0;
        int cursor = start;

        while (true) {
            switch (op[pc]) {
                case Plan.MATCH_BYTE -> {
                    if (cursor >= to || (data[cursor] & 0xFF) != a[pc]) {
                        return missAt(cursor);
                    }
                    cursor++;
                    pc++;
                }

                case Plan.MATCH_LITERAL -> {
                    final byte[] literal = plan.literals[a[pc]];
                    final int available = Math.min(literal.length, to - cursor);
                    for (int i = 0; i < available; i++) {
                        if (data[cursor + i] != literal[i]) {
                            return missAt(cursor); // a real mismatch; no byte is decoded
                        }
                    }
                    if (available < literal.length) {
                        return missAt(to); // ran out part way through
                    }
                    cursor += literal.length;
                    pc++;
                }

                case Plan.MATCH_CLASS -> {
                    if (cursor >= to || plan.classes[a[pc]][data[cursor] & 0xFF] == 0) {
                        return missAt(cursor);
                    }
                    cursor++;
                    pc++;
                }

                case Plan.SCAN_WHILE_BYTE -> {
                    final int value = a[pc];
                    final int max = c[pc];
                    int count = 0;
                    while (cursor < to && count < max && (data[cursor] & 0xFF) == value) {
                        cursor++;
                        count++;
                    }
                    if (count < b[pc]) {
                        return missAt(cursor);
                    }
                    pc++;
                }

                case Plan.SCAN_UNTIL_BYTE -> {
                    final int stop = a[pc];
                    final int max = c[pc];
                    int count = 0;
                    while (cursor < to && count < max && (data[cursor] & 0xFF) != stop) {
                        cursor++;
                        count++;
                    }
                    if (count < b[pc]) {
                        return missAt(cursor);
                    }
                    pc++;
                }

                case Plan.SCAN_WHILE_CLASS -> {
                    final byte[] table = plan.classes[a[pc]];
                    final int max = c[pc];
                    int count = 0;
                    while (cursor < to && count < max && table[data[cursor] & 0xFF] != 0) {
                        cursor++;
                        count++;
                    }
                    if (count < b[pc]) {
                        return missAt(cursor);
                    }
                    pc++;
                }

                case Plan.MATCH_CHAR -> {
                    final int length = plan.charClasses[a[pc]].matchAt(data, cursor, to);
                    if (length < 0) {
                        return missAt(cursor);
                    }
                    cursor += length;
                    pc++;
                }

                case Plan.SCAN_WHILE_CHAR -> {
                    final CharClass charClass = plan.charClasses[a[pc]];
                    final int max = c[pc];
                    int count = 0;
                    while (count < max) {
                        final int length = charClass.matchAt(data, cursor, to);
                        if (length < 0) {
                            break;
                        }
                        cursor += length;
                        count++;
                    }
                    if (count < b[pc]) {
                        return missAt(cursor);
                    }
                    pc++;
                }

                case Plan.SAVE -> {
                    slots[a[pc]] = cursor;
                    pc++;
                }

                case Plan.BRANCH -> {
                    final int[] table = plan.branchTables[a[pc]];
                    final int target = cursor < to
                            ? table[data[cursor] & 0xFF]
                            : Plan.NO_TARGET;
                    if (target != Plan.NO_TARGET) {
                        pc = target;
                    } else if (table[Plan.BRANCH_DEFAULT] != Plan.NO_TARGET) {
                        pc = table[Plan.BRANCH_DEFAULT];
                    } else {
                        return missAt(cursor);
                    }
                }

                case Plan.JUMP -> pc = a[pc];

                case Plan.ASSERT -> {
                    final Hir.Kind kind = Hir.Kind.VALUES[a[pc]];
                    // \G makes a pattern fancy, and a fancy pattern is never one-pass, so the
                    // shared evaluation's \G refusal is unreachable from here.
                    if (!Words.assertionHolds(kind, data, regionFrom, to, cursor, plan.form)) {
                        return missAt(cursor);
                    }
                    pc++;
                }

                case Plan.ACCEPT -> {
                    return cursor;
                }

                default -> throw new IllegalStateException("Unknown opcode " + op[pc]);
            }
        }
    }

    /// The furthest position a missed attempt examined, from what [#run] returned for it.
    ///
    /// @param miss a negative value [#run] returned.
    /// @return the position, which the attempt may have looked past by up to a character.
    public static int furthestExamined(final int miss) {
        return ~miss;
    }

    // Every position, zero included, encodes to a negative value, so a miss can never read as
    // an end offset.
    private static int missAt(final int furthest) {
        return ~furthest;
    }
}
