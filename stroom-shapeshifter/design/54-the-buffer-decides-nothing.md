# Design 54 — The buffer decides nothing: hit-end from the matchers

*Proposed 2026-12-18, from design 53 slice 3. The owner stated the contract (design 53 W11), two
independent reviews tested the engine against it, and the owner asked for the remaining
departures to be designed out with the matchers reporting what they read, and for every
reviewer's finding to be tracked here. The same day the owner ruled Q1 to Q4 (§9), each as
proposed. Nothing is built.*

---

## 1. The contract

The source's `buffer_size` bounds how much input is held in memory, and so how much one regex
can be handed at once. **It decides nothing else.** What matches, a template's count, its
`match_limits` (`min_match`, `max_match`, `only_match`, `of: parent`), names and variables, and
the output are scoped by the parent's context or match, never by where a buffer fell. A root
match that runs to the end of a full buffer with input still unread is an error, whatever the
match's shape: the record is larger than the buffer. This is how DS3 is meant to work, and how
Shapeshifter must.

Stated as a test: **for any input whose records each fit the buffer, a streamed run and a
whole run give the same output and the same messages, at every buffer size.** A record that
does not fit is refused, loudly, at every buffer size it does not fit.

## 2. Where the engine stands (2026-12-18, uncommitted, design 53 §10.8)

Done in slice 3:

- **W11.** `any` and `classify` are refused as the input's dispatch; the chunked root, its
  per-chunk counts and design 16's accumulation guard are deleted.
- **W12.** The sliding window refills before each pass when under half full, as DS3's
  `DS3Reader.fillBuffer` does (`stroom-pipeline/.../ds3/DS3Reader.java:83-101`, confirmed). A
  record up to half the buffer is matched whole wherever it falls.

The second review (§8, R2) confirmed both, and found what is left. All of it has one cause
except lax's horizon: **a matcher does not say whether its answer depended on bytes it was not
given.** A match's bounds cannot say it:

- **A match that stops short of the edge.** `(ab)+` over a window ending `…abab|a` ends one
  byte before the edge; it stopped because the next byte was missing.
- **A template that fails for want of bytes.** `a+b\n` over a window ending inside its `a`s
  has no match, so no bounds, and the next template wins.
- **Look-ahead.** `([a-z]{2})(?=ab|cd)` ends two bytes in but read four.

The engine's present test, a match ending exactly at the window's end
(`InputWindow.edgeCanRecede`, `reachesEdge`), catches only the case the bounds do show.

## 3. Which content is bounded

Only content read through a window can end before its data does:

- the input at the root, read by `Level.stream` over an `InputWindow`;
- a stream handed to a nested level and read through a window (`Body`, the handed-stream path),
  which uses the same loop.

Everything else is whole: a nested level gets its parent's whole match; a captured value, a
slice, a reader's field are whole; a whole-buffer run is whole. There the end of the content
is the end of the data, and hit-end means nothing. **The rule of §5 applies only in the stream
level.** Every other caller ignores the flag.

## 4. The library: `ByteMatcher.hitEnd()`

### 4.1 What it says

After any call to `match`, `matchesAt` or `find`, matched or not:

> `hitEnd()` is true when the outcome may differ had the region continued past `to`: when
> matching read the byte at `to` or beyond, or tested whether the position `to` is the end.

This is Java's `Matcher.hitEnd`. It is **sound one way**: false means the same call over any
longer region (the same bytes, more after them) gives the same outcome and the same groups. True
promises nothing; an engine may report true where a cleverer one would not, at the cost of a
retry, never of a wrong answer. Matching itself does not change: no engine matches any
differently, and the flag is read only by callers that ask.

W1 (design 53) ruled "the regex library is not changed" against teaching it to match across
windows (as D37 dropped regex-library streaming). A flag that only reports what matching already
did is not that; **W1 is amended to allow it** (§9, Q1).

### 4.2 Where each engine sets it

Each engine already compares its position with the region's end before reading; the flag is set
in the branch that finds the position at the end, which is off the hot path for a match that
ends inside the region. A per-call reset is one field write.

| Engine | Where the end is reached | Note |
|---|---|---|
| `SCAN_PLAN` (`PlanRunner`) | each step's bound check; a run (`take_while`, repeats) stopped by the end | the runs are the common case: a greedy run that ends at `to` hit it |
| `BACKTRACK` (`Backtracker`) | the byte fetch and the `$`/`\z` tests | any branch reaching `to`, even one later abandoned |
| `SIMULATE` (`PikeVm`) | the step loop running to `to` with threads alive | a live thread at `to` is a read past it |
| `FANCY` (`FancyBacktracker`) and `TREE` (`NodeTree`) | byte fetches, end assertions, look-ahead bodies, `requireEnd` | look-behind reads backwards and never sets it |
| Unanchored search and its prefilters (the literal scans, the endgame search, `ReverseScanner`) | a scan for a start that reached the end without a candidate | a failed search always hit the end; the endgame's end-anchored search did by definition |
| UTF-8 decoding at the boundary (`Utf8`, and `contextEnd` reads past `to`) | a character straddling `to`, or the byte after `to` read for context | the context read is a read past the region, and counts |
| `\b`, `\B` (`Words`) at `to` | the boundary test at the end | |

### 4.3 How it is proved

- **Soundness, by property.** For each engine, pinned, over generated patterns and inputs: when
  `hitEnd()` is false, matching the same region with random bytes appended past `to` gives the
  same outcome and groups. A seeded generator, so a failure replays.
- **Usefulness, by example.** A match ending well inside the region with no look-ahead reports
  false, or the stream level would retry every match. One test per engine pins the false.
- **Differential.** The engines' outcomes are already compared; their flags need not agree, only
  each be sound.

## 5. The stream level: a provisional result is never final

### 5.1 The engine's own matchers

The engine matches with more than regexes, and each must report the same fact:

- **delimiters** (`Splitter`): a field that ran to the end without its delimiter;
- **match sequences** (`partsMatch`): a `take`, `read` or `seek` short of bytes, a literal
  compared against too few;
- **pattern trees** (`patternMatch`): as the regex engines;
- **`all`**: always hit the end.

`MatchResult`, or the level's attempt record, carries the flag beside the match.

### 5.2 The rule

In a window that is not yet the end of the input, a pass's outcome is **provisional** if any
attempt that decided it hit the end: the winner, a template tried before it and refused (by its
pattern or by its conditions), or, under lexer, any template whose match it outlived. Then:

1. **If the window can grow** (consumed bytes to compact away, or capacity unfilled): refill, and
   run the pass again from the same cursor. Nothing has been emitted, counted or bound.
2. **If it cannot** (the live region is the whole buffer): the record is larger than the buffer.
   A winner is refused FATAL, as today; a pass with no winner gives today's full-window ERROR,
   which now also says which template ran out of buffer. The message says the record is larger
   than `buffer_size`, which is now always true when it is said.

A non-provisional outcome is final whatever follows. At the end of the input no outcome is
provisional. The probe byte (`InputWindow.probeExhausted`) stays for one question only: whether
a window filled exactly to its capacity is the end of the input.

This replaces `edgeCanRecede`, `reachesEdge` and the conditions' `refused` flag with one rule.
The half-full refill of W12 stays, for speed: it makes a provisional pass rare, so a retry is the
exception. Correctness no longer depends on it.

### 5.3 Lax's horizon

Lax tries its templates in list order, each searching forward, and the first to match anywhere
wins (D34). Under the rule, a template that searched the whole window without matching hit the
end, so a later template's win is provisional: the earlier one might match further on. Honouring
that means reading until it matches or the input ends, which no bounded buffer can hold. This is
inherent in "anywhere", and DS3 has the same horizon. **Ruled (Q2): (b), earliest match wins**,
unless the DS3 fixtures show a configuration it changes, in which case (a). The alternatives were:

- **(a) The search horizon is the buffer**, said plainly in the docs: lax finds a template's match
  only within the buffer from the cursor. Under the rule, a provisional lax pass in a full window
  becomes the full-window error rather than a silent win, so the horizon is loud, not silent. A
  migrated DS3 configuration could now stop where DS3 carried on.
- **(b) Earliest match wins, ties to list order.** Each template's search need only look as far
  as the best start found so far, which bounds the search by the record, not the input. Buffer
  independent, but not DS3's order; the DS3 fixtures say whether any configuration differs.
- **(c) As (a), but a lax template's search hitting the end of a full window is not
  provisional**: the horizon is the buffer, silently, as now and as DS3. Least change; breaks the
  contract's letter.

### 5.4 What this design does not change

Levels over whole content (§3), levels of records (readers do not take `buffer_size`), and the
FATAL for a record larger than the buffer, which stays FATAL (design 23 §5.1; DS3 logs and tries
to recover, which was not adopted).

## 6. Docs

- `docs/01-input-and-streaming.md`: the window section rewritten for the contract. A record up to
  `buffer_size` is matched whole, wherever it falls; a record larger is refused, always. The
  "twice the largest record" advice of W12 goes (§2), and lines 44-46 (R2-7) become true.
  Look-ahead is part of the record. Lax's horizon, as ruled.
- `docs/03-matches-and-conditions.md`: the lax row says what "anywhere" reaches.

## 7. Phases

1. **The library flag**, engine by engine, each with its soundness property and its false-case
   test; the differential suite runs pinned engines with the flag on.
2. **The engine's matchers** (§5.1).
3. **The stream level's rule** (§5.2), replacing the edge checks; the streamed-versus-whole
   differential test of §1 across buffer sizes from the largest record to many times it,
   seeded, with the reviews' probes (§8) as fixed cases.
4. **Lax**, as Q2 rules.
5. **The smaller items** (§8, those marked *here*).
6. **Docs** (§6).
7. **The benchmark**, when the owner says so: the regex rows for the flag's cost, the stream
   rows for the rule's. The flag is a write in a cold branch, and a retry only follows a
   provisional pass, so both should be lost in the noise; the benchmark says whether they are.

## 8. Every reviewer's finding, tracked

The reviews of design 53 slice 3: the code review (CR), the first independent review of the
buffer (R1), and the second, after W11 and W12 (R2). Status: *fixed* (in slice 3), *here* (this
design), *slice 5*, or *ruled*.

| # | Finding | Status |
|---|---|---|
| CR-1 | S3-9's let refusal refused a body that bound the name first, or read another template's declared variable | fixed (S3-12) |
| CR-2 | S3-7's minimum rule covered byte levels only, not records | fixed (S3-13) |
| CR-3 | Classify now runs E19's list restart | ruled: kept (W11) |
| CR-4 | A classify root judged minimums per chunk | fixed by W11 |
| CR-5 | `Frames.match` javadoc said levels do not restore the count | fixed |
| CR-6 | Stale eater and classify comments in `Level` | fixed |
| CR-7 | A test's javadoc moved onto its neighbour | fixed |
| CR-8 | A loop's `as` reusing a `let` name lifts the refusal for the rest of the body | ruled: kept, recorded in 53 §10.8 |
| R1-1 | Root `any`/`classify` read per chunk: counts, limits, bodies, split records and characters, no full-buffer refusal | fixed (W11, S3-14) |
| R1-2 | The window refilled only at its edge; W1's remedy did not work | fixed for records up to half the buffer (W12); the rest here, §5 |
| R1-3a | Nothing matches a full window: ERROR, rest unread | ruled (W6, W7); its message improved here, §5.2 |
| R1-3b | A complete record exactly `buffer_size` long, more input after: FATAL | ruled (S1-1, W1) |
| R1-3c | Conditions refusing a match filling a full window are not judged again | here, §5.2 |
| R1-3d | Lax search bounded by the window | here, §5.3 |
| R1-3e | DS3 does not make a full-buffer match fatal | ruled: Shapeshifter's is stricter (design 23 §5.1) |
| R2-1 | A record between half and all of the buffer is still matched by where the window falls; a 10-byte record is reported as larger than a 19-byte buffer | here, §5 |
| R2-2 | A record larger than the buffer is refused only if its match ends at the edge; `(ab)+` split silently at odd buffers; conditions on a full window let the next template take it apart | here, §5.2 |
| R2-3 | Lax searching reaches only as far as the window, undocumented | here, §5.3, §6 |
| R2-4 | Look-ahead past a match's end is not covered | here, §4 |
| R2-5 | `any`/`classify` over a stream root's input compiles, runs whole, and is FATAL streamed | here: refused at compile, as at the root (W11) |
| R2-6 | A byte-order mark is not recognised when `buffer_size` is under its length | here: `buffer_size` has a minimum (Q3) |
| R2-7 | `docs/01` lines 44-46 untrue; stale comments in `Run.java:319-321`, `InputWindow.java:282-284`, `Level.java:380-384`; `Run`'s whole-buffer loop now runs once | here, §6 and phase 5 |
| R2-n1 | DS3's half refill not verified by R2 | verified, `DS3Reader.fillBuffer` |
| R2-n2 | Levels of records with a real reader not run | here: phase 3's differential test runs a JSON and an XML reader's levels across buffer sizes |
| R2-n3 | The refill's cost not benchmarked | phase 7, when the owner says so |
| — | The editor's classify walkthrough builds `classify_alerts` in the shape W11 refuses; the editor offers `any`/`classify` on the document's apply | slice 5 |

## 9. Questions for the owner

| # | Question | Ruled 2026-12-18 |
|---|---|---|
| Q1 | Amend W1 to allow a reporting-only `hitEnd()` in the regex library? | **Yes**: matching is unchanged; the flag says what it read. |
| Q2 | Lax's horizon (§5.3): (a) the buffer, loudly; (b) earliest match wins; (c) the buffer, silently? | **(b)**: the earliest match wins, ties to list order, so a record that fits the buffer decides it. The DS3 fixtures are run first: if any differs, (a). |
| Q3 | A minimum `buffer_size`? | **64 bytes**: above a byte-order mark's 4 and any useful record, refused below it at compile. |
| Q4 | Keep W12's half-full refill once correctness no longer depends on it? | **Yes**, for speed: it keeps a provisional pass, and so a retry, rare. |
