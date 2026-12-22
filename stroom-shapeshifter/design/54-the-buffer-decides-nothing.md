# Design 54 — The buffer decides nothing: hit-end from the matchers

Status (design 57, 2026-12-20): built (phases 1 to 6, 2026-12-18 to 20; the benchmarks of §13 and
§14.10 run) and current: the authority for what the buffer and the window decide. It is a running
log, so where sections differ the later is as built: the stream level's rule is §5.2 as built in
§12; lax's pass is §14.3, which replaces §5.3's mechanism, §14 and §14.1; a match that takes
nothing is §14.2 as built in §14.9; the buffer's minimum of 4 and the step budget are §15. Open:
SB-2 and SB-3 (§8). W ids cited bare are design 53's (53/W1, 53/W6, 53/W7, 53/W11, 53/W12).

*Proposed 2026-12-18, from design 53 slice 3. The owner stated the contract (design 53 W11), two
independent reviews tested the engine against it, and the owner asked for the remaining
departures to be designed out with the matchers reporting what they read, and for every
reviewer's finding to be tracked here. The same day the owner ruled Q1 to Q4 (§9), each as
proposed. Built since, 2026-12-18 to 20 (§10 to §16).*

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

*Amended by design 54 §12 (built 2026-12-18): W11 and W12 stand (W12's refill for speed only, §9 Q4); the departures listed as left are designed out and built, and the edge test named at the end is gone, replaced by §5.2's rule.*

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

*Amended by design 54 §12 (built 2026-12-18): a delimited field and `all` do not flag the end themselves; both end at the content's end, which the full-window rule judges. §11 has each matcher as built.*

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
   A winner is refused FATAL, as today, and so is a pass with no winner (Q5): a record larger
   than the buffer is a limit of the buffer, not bad data, so `ignore_errors` does not silence
   it. The message names the template that ran out of buffer and says the record is larger
   than `buffer_size`, which is now always true when it is said. Content no template matches
   in a window that is not full stays an ERROR under `ignore_errors` (W6).

A non-provisional outcome is final whatever follows. At the end of the input no outcome is
provisional. The probe byte (`InputWindow.probeExhausted`) stays for one question only: whether
a window filled exactly to its capacity is the end of the input.

This replaces `edgeCanRecede`, `reachesEdge` and the conditions' `refused` flag with one rule.
The half-full refill of W12 stays, for speed: it makes a provisional pass rare, so a retry is the
exception. Correctness no longer depends on it.

### 5.3 Lax's horizon

*Amended by design 54 §14 and §14.3 (built 2026-12-19): (b) as built asks every template at the cursor first, then searches past it in rounds over spans of starts that double, each search bounded by its last start in the library.*

Until phase 4, lax tried its templates in list order, each searching forward, and the first to
match anywhere won (D34). Under the rule, a template that searched the whole window without matching hit the
end, so a later template's win is provisional: the earlier one might match further on. Honouring
that means reading until it matches or the input ends, which no bounded buffer can hold. This is
inherent in "anywhere", and DS3 has the same horizon. **Ruled (Q2): (b), earliest match wins**,
unless the DS3 fixtures show a configuration it changes, in which case (a). None did, so (b)
stands (§14). The alternatives were:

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

*Amended by design 54 §12 (built 2026-12-18): a record fits when the buffer holds it, all it reads to decide it, and at least one byte more where input follows; one exactly `buffer_size` long is read only as the input's last.*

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
7. **The benchmark**, run after phase 3 (Q7), not at the end: the regex rows for the flag's cost, the stream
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
| R1-2 | The window refilled only at its edge; W1's remedy did not work | fixed: up to half the buffer by W12, the rest by phase 3 (§12) |
| R1-3a | Nothing matches a full window: ERROR, rest unread | superseded (§12): where the end decided it, the record is larger than the buffer, FATAL (Q5); where more input would mend nothing, it is unmatched content, and W7's suffix is gone |
| R1-3b | A complete record exactly `buffer_size` long, more input after: FATAL | ruled (S1-1, W1) |
| R1-3c | Conditions refusing a match filling a full window are not judged again | fixed (§12) |
| R1-3d | Lax search bounded by the window | here, §5.3 |
| R1-3e | DS3 does not make a full-buffer match fatal | ruled: Shapeshifter's is stricter (design 23 §5.1) |
| R2-1 | A record between half and all of the buffer is still matched by where the window falls; a 10-byte record is reported as larger than a 19-byte buffer | fixed (§12) |
| R2-2 | A record larger than the buffer is refused only if its match ends at the edge; `(ab)+` split silently at odd buffers; conditions on a full window let the next template take it apart | fixed (§12) |
| R2-3 | Lax searching reaches only as far as the window, undocumented | here, §5.3, §6 |
| R2-4 | Look-ahead past a match's end is not covered | fixed: phase 1's flag, phase 3's tests (§12) |
| R2-5 | `any`/`classify` over a stream root's input compiles, runs whole, and is FATAL streamed | fixed (§15): refused at compile, as at the root (W11), wherever the apply-templates sits in the document's body |
| R2-6 | A byte-order mark is not recognised when `buffer_size` is under its length | fixed (§15): `buffer_size` is at least 4, the longest mark (Q3 as amended) |
| R2-7 | `docs/01` lines 44-46 untrue; stale comments in `Run.java:319-321`, `InputWindow.java:282-284`, `Level.java:380-384`; `Run`'s whole-buffer loop now runs once | `docs/01`'s window section, `Level` and `InputWindow` fixed (§12); `Run`'s comment and loop fixed in phase 5 (§15) |
| R2-n1 | DS3's half refill not verified by R2 | verified, `DS3Reader.fillBuffer` |
| R2-n2 | Levels of records with a real reader not run | fixed: `TestShapeshifterFormats.aReadersLevelsAreTheSameAtEveryBufferSize` (§12) |
| R2-n3 | The refill's cost not benchmarked | phase 7, when the owner says so |
| — | The editor's classify walkthrough builds `classify_alerts` in the shape W11 refuses; the editor offers `any`/`classify` on the document's apply | slice 5 |
| P1-1 | The flat backtracker's greedy and lazy class-run flags are necessary but untested: those runs exist only in a program the compiler chose and run only after the tree's bail-out, which no test reached | fixed: bail-out cases (a 1,500-iteration loop prefix), both flags caught by mutation |
| P1-2 | Hot methods grew (`OneChar.accept` 73→104 bytes with P1-4's guard, `Assert.match` 73→101, `PikeVm.addThread` 160→187, `ByteMatcher.attempt` 60→91, the two `match` entries +12, `PlanRunner.run` 758→798); none crosses the 325-byte inlining limit | measured (§13): no cliff was crossed, but the growth on the scan plan's chain cost CSV 31% in register spills (B1) |
| P1-3 | `hitEnd()` reads false after a match that threw (`MatchLimitException`) | fixed: documented as saying nothing after a throw; a throw is no outcome |
| P1-4 | In RAW, the tree's character test treated a UTF-8 lead byte as a cut character, over-reporting | fixed: guarded on the form, pinned |
| P1-5 | A match ending exactly at the end reports true on the scan plan and simulation, false on the backtrackers; folded backreferences report any undecodable character as cut | ruled within the allowance: over-reporting only, at the end itself |
| P1-6 | The property test never completed a cut character, used only blank or continuation stale bytes, never quantified a non-capturing group, and lacked four-byte characters | fixed: extensions may begin with continuation bytes, stale bytes are any, `(?:…)` takes quantifiers, a four-byte character is drawn |
| P1-7 | The second check: a fixed case (`x\w*` after the bail-out prefix) pinned no flag; a four-byte character cut after its lead could not be completed; §10 and P1-2 out of date | fixed: the case deleted, extensions may lead with three continuation bytes, the note corrected |
| P3-1 | Conditions refusing a delimited field or `all` cut by the window's end let the next template take it apart: phase 3 judged only the winner's match by where it ended, and HEAD's `edgeCanRecede` check on refusals had gone | fixed: every attempt's match is judged by where it ends, refused or not (§12.1) |
| P3-2 | Pre-existing: the stream level's unmatched-content report was of the window, not the input: whitespace filling the window hid an ERROR the whole run gave, and the preview was cut where the window ended | fixed: the report reads on past the window, keeping only the preview's bytes (§12.1) |
| P3-3 | Under lax, the FATAL for a pass with no winner named the first template, tried or not | fixed: it names the first whose search ran to the end |
| P3-4 | Under lax, every pass with no winner in a full window was FATAL, even where no template read to its end (a match sequence that does not search) | fixed: only a pass a template's read ran to the end of; a regex search always does, which is lax's horizon until phase 4 |
| P3-5 | A sequence's literal past the end was cut short before its visible bytes were compared, refusing a record that fits | fixed: the visible bytes decide a miss first |
| P3-6 | Tests: a read wider than a byte pinned only by the unit test; the refusal assertions loose; no streamed run compared with a whole run that says something | fixed: a `uint16le` sweep, refusals asserted exactly, message-bearing cases compared whole |
| P3-7 | A retried pass repeats its attempts' instrument timings and its conditions' evaluation, so a trace's attempt count depends on the buffer | kept: a retried attempt is work done and the trace records it; output and messages, the contract, are unchanged, and conditions bind nothing before the pass is final |
| P3-8 | Nits: the `hitEnd` field split a comment from its arrays; `patternPart`'s parameters misaligned; mixed `||`/`&&` unparenthesised; `refill`'s result read by no caller | fixed (the result is read by the report now) |
| P3-9 | Unprobed: a multi-byte escape or container token holding the delimiter, straddling the window's end two or more bytes before it, might let `Splitter` decide a field early; the handed-stream path and transcoded sources not probed | the second check confirmed the first (pre-existing): fixed, `Splitter.tokenCutShort` (§12.2); the others probed and found sound |
| P3-10 | The second check: under lax, a match its conditions refused whose pattern read to the window's end (not to its very end) let the next template take its record apart; P3-1's fix covered only a refused match reaching the end | fixed: under lax, any match's reads decide, refused or not |
| P3-12 | The third check: P3-9's `tokenCutShort` looked for cut tokens at every position whatever the scan's state, so a container's closing outside a container, or a token beginning on an escaped byte, refused a record that fits at one buffer size | fixed: the split's own scan says whether a token it tested was cut short; `tokenCutShort` deleted |
| P3-13 | The third check: P3-10's fix made a lax match its conditions refuse far past the cursor, found at a full window's end, a FATAL for records of three bytes | fixed: under lax a refused match decides only at the cursor; past it is lax's horizon, phase 4's |
| P3-14 | The fourth check: under lax, a refused match past the cursor cut short by the window's end went to the next template even where the window could refill, silently differing for records that fit at two sizes | fixed: such a pass is judged again while the window can grow, and never refused as too large |
| P3-15 | The fifth check (pre-existing): under lax, a winner found past the cursor that the window's end cut short, into a match its conditions accept, takes a full window to its end and is refused as too large, though every record fits | fixed in phase 4 (§14): the earliest match wins, so a winner past the cursor has nothing before it that could match; cut short, it is judged again as a strict winner is |
| P3-16 | The fifth check's nits: P3-14's retry can refill on every record where a conditioned greedy search runs to the window's end each pass; its comment overstated "never refused" | the cost to the benchmark (Q7); the comment fixed |
| B1 | The benchmark after phase 3 (§13): the regex CSV row fell 31% in every round, datetime 3%; phase 1's hit-end rules, wrapped around the search in `match()` and inlined per attempt, left `searchPlan`'s skip loop reloading and spilling the region's fields on every byte (52% more instructions, the same branches) | fixed: the rules applied at each path's own exit, the plan attempt carrying one comparison inline; work per operation back to base's (§13) |
| B1-1 | B1's Fable check (low): a scan-plan match ending at the region's end, or in UTF-8 just before a cut character, reports hit-end though its last op never looked past it (`ab` anchored on `ab`); PikeVm does the same for the first | ruled: allowed by the contract's one-way soundness; the level judges a match ending at the content's end by where it ends, so no consumer pays; removing it needs `PlanRunner` to tell "accepted" from "stopped by the end" on the hot path |
| B1-2 | B1's check (low): `notePlanReachedEnd`'s loop looks redundant, a single test at `last` surviving the suite and fuzzing, a caller matching exact fields paying the call on every match | ruled: kept, as fuzz-backed is not proved for every byte-level plan op and the call is out of the search loop |
| B1-3 | B1's check (low): no test called the five-argument `match`, whose missing reset would leave a stale true on plan paths; few reuse a matcher | fixed: a reuse test through the five-argument overload, which the missing reset fails |
| B1-4 | B1's check (informational, the automaton engines): an anchored miss with fewer than the shortest match's bytes left reports hit-end even where the first byte decides (`abc` anchored on `x`) | ruled: sound, costing at most one refill near a window's end |
| B2 | The rerun (§13.1): `ausearch_dispatch` lower in seven rounds of eight across both runs, 3–4% more instructions per operation; phase 3's recording of the flag in `Level.match()` had grown it until `regexMatch` compiled apart, no longer inlined into the dispatch loop (*design 55 §6.2: into `match`, which is compiled on its own*) (its 3d form's cliff again) | fixed: the stream loop asks the template after the match (`ranOut`), `match()` as HEAD's but the splitter's argument; `regexMatch` inlines again. The 2–3% left is the flags' own work, half the regex engines', half the splitter's: ruled 2026-12-19: accepted as the price of the contract, which must stand |
| B2-1 | B2's Fable check (low): `match()` is 4 bytes over HEAD's, the splitter's argument; `partsMatch` 281→302, `patternPart` 61→83 | ruled: `perfasm` shows `regexMatch` inlined into `match` again, so no limit is crossed |
| B2-2 | B2's check (low, latent): `ranOut` would read a stale flag after `match()` returned at once on empty content; the stream loop never attempts on an empty window | fixed: the precondition stated on `ranOut` |
| B2-3 | B2's check (nit): link syntax in a `//` comment | fixed |
| P3-11 | The second check's nits: `NO_BYTES` dead; `reportStream`'s javadoc misdescribed when it stops reading; `partsMatch`'s comment omitted `TRUNCATED`; a broken line in the `hitEnd` javadoc; no test can pin a message's input offset, as `Message` carries none (the probes found them equal) | fixed, but the offset: recorded |
| P4-1 | Phase 4's Fable review: once nothing matched at the cursor, every searching template ran an unbounded search, so one that never matches scanned the whole window or content on every skipping pass, those listed after the winner included: quadratic over a level (a one-byte skip per record, 160 KB: 3 ms at HEAD, 909 ms) | fixed (§14.1): starts asked one by one, nearest first, up to 64 past the cursor; past that, searches until one matches and the rest asked only before it. The same probe: 2 ms; never-matching first, 3 ms where HEAD took 739 ms |
| P4-2 | The review (nit): the searches ran after the cursor's attempts had already decided a window that grows | fixed: the pass returns at once there |
| P4-3 | The review (nit): a searching template reported two attempts, both at the cursor; the start-by-start checks were timed by nothing | fixed: each attempt is reported where it was made, as the instrument's contract asks. The end checks are not attempts and stay untimed |
| P4-4 | The review (nits): a javadoc sentence that did not parse; the lax `take` overloaded an unrelated one; §5.3 described list order in the present tense; `LaxPass` allocated per level, once per record for a nested lax level | fixed, but the allocation: three arrays of the level's template count, as `counts` already is |
| P4-5 | The review (test gaps): a fancy-engine loser, an eater winning past the cursor, a pattern tree, `advance`, a nested lax level, multi-byte skips, all probed sound but unpinned | fixed: pinned in `TestBufferSize` |
| P4-6 | The review (outside the change, pre-existing): a zero-length match past the cursor (`((?<=a))` on `cab`) counts as progress, consumes the skip with a report, and its body emitted nothing | ruled 2026-12-19 (§14.2): every match runs its body, empty content included, as DS3's do; a zero-length match at the cursor is no match, the next template tried there as DS3 tries it, with a warning naming the template once per level |
| P4-7 | `Level` is 2,441 lines, past `FileLength`'s 2,000 (a warning); `Body` is at 2,046 | ruled 2026-12-19: left as it is; a component breakdown of Shapeshifter, its classes and package dependencies, is to follow this round of work |
| P4-8 | The second check: past the sweep, a template listed before the winner still searched to the content's or window's end every pass, quadratic once skips passed 64 bytes (20 templates that never match, 65-byte gaps, 400 KB: 13 s whole); the `laxMatch` javadoc claimed a pass cost what it skipped | ruled 2026-12-19: a start limit in the regex library. Fixed (§14.3) |
| P4-9 | The second check (note, linear): the sweep cost about 13 ns per template per skipped byte, an attempt event each, and a failed search's starts were asked again one by one on stream passes | fixed with P4-8: no sweep; asking again is one bounded search |
| P4-10 | The second check (nits): `takeLax`'s parameters misindented; a search's attempt reported at the first start it asked; the timing of an attempt the pass returned on left open | fixed: the indentation; reported at the match's start where one was found. The timing is a token with no state, and the pass is asked again, so it stays |
| P4-11 | The second check found no correctness fault: the winner against a `java.util.regex` oracle (6,200 cases, ASCII and multi-byte), stream against whole at every size, the tight fit across the boundary, starts inside a character, empty matches at the end | n/a |
| P4-12 | The third check: a bounded search on an unbounded end-anchored pattern (`(1+)$`, `(1+)\z`) still asked the reverse finder, whose miss says the end was hit; streamed under lax beside any record template, every buffer size was FATAL | fixed: a bounded search skips the finder for the bounded scan (§14.4) |
| P4-13 | The third check: the same finder read the whole region on every bounded search, so such a template kept lax quadratic (96 KB, 65-byte gaps: 3.5 s) and the `search()` javadoc's cost claim false | fixed with P4-12: 2.7 ms |
| P4-14 | The third check: `\G` held at the first start of each round of searches, so where a `\G` template matched past the cursor depended on `FIRST_SPAN` (and, before the rounds, matched at every start) | fixed (§14.5): a bounded search is one begun at the region's start, so `\G` holds at the cursor. The first fix, keeping every pattern containing `\G` from searching, was too broad (P4-17) |
| P4-15 | The third check (gaps and nits): no end-anchored or `\G` template under lax; nothing pinned a useful bounded `hitEnd()` on the accelerated paths; `hitEnd()`'s javadoc said every failed search hits the end and named only `match`; `LaxPass` spoke of two rounds | fixed: tests for each; the javadoc |
| P4-16 | The fourth check: a zero-width end-anchored pattern on a tree or automaton engine (`(?<=;)$`) still hit the end on every bounded search: the tail window jumped past the bound to the end, where an attempt counts as reading it; FATAL at 97 of 105 sizes beside a record template | fixed: a bounded search whose tail window lies past its last start misses at once without hitting the end, since no start it may try can reach a longer region's end either |
| P4-17 | The fourth check: the `\G` fix kept every pattern containing `\G` from searching, so `(?:\G\|,)(\w+)`, `(?!\G)(abc)` and `(?:\G;)?(abc)` lost matches a search from the cursor finds | fixed: as P4-14; the exclusion and the public `anchorsToSearchStart()` are gone |
| P4-18 | The fourth check (gaps and nits): the end-anchored test had no zero-width case and used the compiler's choice only; the `\G` test was whole-content and leading `\G` only; `search`'s javadoc lacked its parameters and exceptions | fixed: per-engine zero-width and `\G` cases, `\G` in alternation and lookahead, streamed against whole; the javadoc |
| P4-19 | The fifth check: a failed bounded search still hit the end wherever it might try a start within the shortest match's length of it, though nothing it read was there; under lax a long loser (`(abcdefghijklmnop)`) moved the FATAL from 51 to 65 on a 52-byte record | fixed: a bounded search tries those starts as well, and an attempt there that dies reports what it read; only a start at the end itself hits it unread |
| P4-20 | The fifth check: a template led by `\G` now searched, and decided windows it could never match in (`\G(abc)` before 300 unmatched bytes: FATAL at 292 of 313 sizes) | fixed: the parser publishes `LeadingAnchor.SEARCH_START` where every match begins at `\G`, and such a template is asked anchored, as one led by `^` is; one that only contains `\G` still searches |
| P4-21 | The fifth check (gaps and nit): the `\G` test's tight fit one byte high; no long loser, no `\G`-led template over an unmatched tail; the `\G` test's region always began at 0; `Integer.MAX_VALUE` as a bound read as none | fixed: the tests; the bound is clamped to the region's end |
| P4-22 | The sixth check (pre-existing): the tree engine took `(?m)^` after an optional item that may consume a newline as fixing where the match begins, so `(?m)\n?^b(?=c)` on `x\nbc` matched from 2, the JDK from 1 | fixed: the leading-anchor walk ranks a line start met after such an item as no anchor; `\A` and `\G`, which hold at one position, still lead |
| P4-23 | The sixth check (pre-existing): an anchored attempt at the cursor on the tree and automaton engines took any start within its shortest match of the end as reading it; a loser such as `(?<=q)(abcdefghijklmnop)` made buffers 4 to 15 FATAL under strict and lax where the scan plan's twin did not | fixed: an anchored attempt tries such a start, as a bounded search does, and says what it read |
| P4-24 | The sixth check (perf, unconfirmed): one probe row, `(\.+)$` over 2,000-byte skips, 61 ms before and 84 to 88 ms after, multimodal by JIT state, 33 ms either way in a fresh JVM | the benchmark reads the scan-plan rows per fork |
| P4-25 | The sixth check (nit): `SEARCH_START` takes precedence over a line anchor, so `(?m)^\Gab` no longer draws the line-anchored warning | left: the pattern is asked anchored either way, and only an author combining both loses the lint |
| P4-26 | The seventh check (test gaps): the leading-anchor test passed before the fix, as only the tree engine reads that analysis and the test compiled with the compiler's choice; nothing pinned an input anchor kept after an optional item | fixed: the cases forced onto the tree; `a?\Ab` pinned as INPUT, `(?m)(?=a)^b` as LINE |
| P4-27 | The seventh check (nit): the engines' "too few bytes" rule was dead where it remained, as an unbounded unanchored miss hits the end in `ByteMatcher` anyway; `NodeTree.Machine.search` stood at 305 bytecodes of the 325 inlining limit | fixed: deleted; the last start is one expression |
| P4-28 | The seventh check (nit, pre-existing): `leadingAnchor()`'s javadoc said every compiled artifact reaches the same answer; `a?\Ab` is INPUT on the tree and NONE elsewhere, both sound | fixed: the javadoc |
| P4-29 | The seventh check (nit, pre-existing): a match ending exactly at the region's end hits it on the scan plan and the simulation only | left: sound, and the engine already takes such a match as the end's to decide |
| P4-30 | The seventh check (pre-existing, outside the phase): the one-pass check admits a repetition followed by an anchor that holds at more than one of the places it could stop (`(?m)a?^` on `a`, `[a1]?\A` on `1`, `(?m)\n{0,2}$`), and the scan plan then matches wrongly or not at all | ruled: fix now; fixed: the check refuses a repetition followed by any assertion that may hold short of its run (§14.8) |
| P4-31 | The eighth check (pre-existing, low): forced onto the flat fancy engine, a capture inside a negative lookahead wrapping a repeated lookahead leaks out (`ab(?!(?=([a1]*?\w*[^a]{2}))+)…` on `1aaab111` sets group 1; the tree leaves it unset) | left: reached only when the fancy engine is forced or the tree bails out; a later step |
| P4-32 | The ninth check: the anchor rule sound over 71 million comparisons against the JDK; one older wrong capture of the same family: an optional part that can match empty and captures (`(?m)(^)?a`, `(\b)?a`, `()?a`) is never entered by the scan, so its group stays unset where the JDK sets it empty | fixed: the check refuses such a part; the span was always right |
| P4-33 | The ninth check (perf, correct): of 2,131 corpus, bench and fixture patterns, one moved off the scan plan, the bench's multiline CSV row `^([^,]+),…,([^,]+)$`, whose last field may take a newline; on its newline-joined fixture the scan plan had found only the last record | left: the row now times the right answer; the benchmark reads it as such, not as a regression |
| P4-34 | The ninth check (aside, pre-existing): compiling short patterns with nested `{2,}` over bodies that can match empty runs out of memory in the automaton's closures rather than failing with a size limit | left: a later step |
| P4-35 | The tenth check: the optional-capture rule complete over about 59 million checks, no corpus pattern moved by it; the JDK keeps a group set by an attempt that failed at an earlier start (`(?:,(;))*b` on `,;;b`: group 1 at 1, outside the match at 3), where every engine here leaves it unset | kept, as the JDK itself answers asked from the match's start afresh; pinned in `TestKnownDivergence` |
| P4-36 | The tenth check (precision): lazy optional empty-capable captures (`(^)??a`) are refused though the scan agrees with the JDK there | left: no corpus pattern has the shape, and the narrower rule was not fuzzed |
| P4-37 | The P4-6 review: under lax, a match found past the cursor whose `advance` group ends at the cursor took nothing and was taken, the cursor never moving: `(?<=^(q?)ab)(c)` with advance 1 on `abcabc` ran for ever, whole and streamed | fixed: such a search's match is no match and out of the pass, as one at the cursor; DS3's rule, checked live |
| P4-38 | The P4-6 review: streamed under strict, a template taking nothing listed after one the window's end decided was warned of on the provisional pass (`(\w+);` then `()`: a warning at buffers 16 to 19 the whole run never gives, or at the wrong place, deduplicating the right one away); likewise before a FATAL, strict and lax | fixed: a pass's notes are said only once it stands, dropped when it is asked again; lax, which returns at once when the end decides, needs no drop |
| P4-39 | The P4-6 review: an eater still ran no body on empty content | fixed: every match runs its body, an eater's included |
| P4-40 | The P4-6 review (nit): §14.9 said classify unchanged; a classify template matching empty now runs its body | fixed: §14.9 |
| P4-41 | The P4-6 review (nit): D36 still said a zero-advance match is an error | fixed: a superseding note |
| P4-42 | The P4-6 review (pre-existing): a nested level over empty content is never entered, so its `min_match` is not judged where DS3 reports the count | left: output identical; a later step |
| P4-43 | The P4-6 review (pre-existing): an `advance` group that did not take part falls back to the match's end, where DS3 has no match (`a(x)?` advance 1 on `aaxa`: DS3 writes nothing, the engine three records) | left: a later step |
| P4-44 | The P4-6 review (volume): a nested level warns once per run, so once per record on a large file | left: as ruled |
| P4-45 | The P4-6 fixes' check: under lax, a search noted a match that took nothing before its round was judged, so a note outlived a pass asked again (`(?<=(q?)ab)c(?!d)\|(?<=ab)c(?=d)` advance 1 on `xxxabcdxx` at buffer 6), and one found past the winner, by a read the window's end decided, was said of a pass that stood (`abcd` at buffer 3) | fixed: a search's such match is noted when its pass stands, and only where it could have won, before the winner's start or at it from a template listed first; the at-cursor notes need no forgetting |
| P4-46 | The same check (for the owner, open): in a whole run, whether a search-found match that takes nothing is warned of depended on list order where it lay past the winner | settled by P4-45's rule: never, as it could not have won |
| P4-47 | The last check: P4-45 sound by reading and over some 60,000 streamed-versus-whole cases, lax-heavy with advance groups; only negative cases pinned a search's note | fixed: a case said before the winner, at every buffer size |
| B3 | The benchmark after phase 4 (§14.10): engine rows 2–9% below HEAD, `csv_header` worst | each row's cause probed (§14.10); one fix to the lax pass built, a second dropped (B5); `csv_header` is ruling P4-6's cost; `apache_httpd`'s remaining 5% ruled 2026-12-20 the known cost of the earliest-match pass |
| B4 | The component analysis (design 55 C1): a pattern that ran out of its step budget threw `MatchLimitException` out of the run, uncaught, losing its messages | fixed 2026-12-20 on the owner's word: the level whose pattern it was ends the run with a FATAL naming its mode, `Run` with one for a pattern outside any level |
| B5 | The check of B3 and B4: the single searcher's one search to the content's end is not neutral, as the step budget is per search: a fancy pattern that found nothing over a large content in rounds could run out of steps in one search, and now end the run | fixed: the change dropped (it measured about a point); the budget is now per start and per search scaled to the region (§15, design 55 Q2) |
| B6 | The same check: the default mode named as `'null'`; a pattern run in a record level named the mode around it | fixed: `Body.modeName`'s wording; `Level.offer` catches as `dispatch` and `stream` do |
| B7 | The same check (low): the instrument would have seen one attempt per pass from a single searcher | moot with B5 |
| P5-1 | Phase 5's Fable review: R2-5's check walked only the document's body and knew only group 0 and a name captured from it, so the input sliced, captured again by `select`, applied in a template the document calls, or handed to one as a parameter still compiled, ran whole and was FATAL streamed | fixed: `InputStreams` follows the input through captures, slices, calls and parameters to every apply-templates in the project; a test per route, each rule's mutant caught |
| P5-2 | The review (risk): a streamed run over a source held in memory dispatched the input by `any` and now compiles no more | intended: what compiles may not depend on how the input is handed over, and the buffer decides nothing |
| P5-3 | The review (risk): DS3 accepts any positive `bufferSize`, and one below 4 now failed migration with a message naming a JSON field | fixed: the migration raises it to 4, as the buffer decides nothing (`TestDs3Import`) |
| P5-4 | The review (test): P4-45's `abcd` sweep, started at 4, met no window edge | fixed: `-abcd`, so a window of 4 ends before the `d` |
| P5-5 | The review (test): `TestConditions` lost the warning `any` gives a stream root's nested dispatch | fixed: pinned again over the input held by `bytes`, beside the refusal |
| P5-6 | The review (nit): the refusal named no remedy for a stream root, and for an inherited dispatch pointed at the source's | fixed: its own message, naming the template, saying where the dispatch came from and offering `bytes` with a limit |
| P5-7 | The review (nit): no test of a held input dispatched by `any`, nor of `classify` inherited over the input | fixed: both pinned |
| P5-8 | The review (nit): no test of a 4-byte mark at buffer 4 | not needed: the engine reads UTF-8's and UTF-16's marks, three and two bytes, both pinned at 4 by the UTF-8 case and the minimum; the javadoc said UTF-32's was read, and is corrected |
| SB-1 | The step budget's review: the larger search budget delayed the simulation's answer for an ambiguous pattern, the tree spending up to 256 steps a byte before handing over (about 68M steps on `TestRunLoop`'s 256 KiB) | fixed: a tree with the simulation behind it keeps one flat million for the search (`StepBudget.forSearch`'s `fallsBack`), as before |
| SB-2 | The review: a lookbehind's window starts are charged nothing (fancy) or one step (tree), so `(?<=x.{0,5000})y` does some 5000 child attempts a start nearly free | open, older than the change: a constant a pattern, not quadratic in the region, since an unbounded lookbehind is refused; fix by a step a window start |
| SB-3 | The review: the fancy engine charges a backreference a step a byte compared and the tree one step, unchecked at the charge | open, older than the change: the overshoot is one reference's length an attempt, and the next checked step throws |
| SB-4 | The review: the search's budget grows with the region, not the starts tried, so a bounded search, each lax round and the fancy engine after a tree bailout each get a whole region's allowance | accepted: each is still bounded, at most a few times one search's |
| SB-5 | The review: one message for both limits, and hard to read | fixed: reworded; which limit fired is not said |
| SB-6 | The review: tests miss the per-byte constant (16 would have passed) and `StepBudget` itself | fixed: lines of 180 bytes under a lookahead to the line's end (16 a byte fails three tests), and the budget's three rules tested directly |
| SB-7 | The review: stale statements (design 55 §9 and C1, a `FancyBacktracker` comment claiming sub-matches are charged, `MatchLimitException` promising the record unmatched) and the new files' copyright line | fixed |

## 9. Questions for the owner

| # | Question | Ruled 2026-12-18 |
|---|---|---|
| Q1 | Amend W1 to allow a reporting-only `hitEnd()` in the regex library? | **Yes**: matching is unchanged; the flag says what it read. |
| Q2 | Lax's horizon (§5.3): (a) the buffer, loudly; (b) earliest match wins; (c) the buffer, silently? | **(b)**: the earliest match wins, ties to list order, so a record that fits the buffer decides it. The DS3 fixtures are run first: if any differs, (a). |
| Q3 | A minimum `buffer_size`? | **64 bytes**: above a byte-order mark's 4 and any useful record, refused below it at compile. *Amended 2026-12-20 to **4 bytes**, the longest mark: the window's tests sweep buffers from a few bytes, and a buffer that decides nothing costs only speed when small (§15).* |
| Q4 | Keep W12's half-full refill once correctness no longer depends on it? | **Yes**, for speed: it keeps a provisional pass, and so a retry, rare. |
| Q5 | A record larger than the buffer where no template wins: ERROR silenced by `ignore_errors` (W6), or FATAL? | **Always FATAL**, as a winner that fills the buffer is; W6 is amended for this case only. |
| Q6 | Design 54 before slices 4 and 5? | **Yes**: the remaining slices check the engine as it will be. |
| Q7 | When does the benchmark run? | **Once, after phase 3**, measuring W12's refill and the flag and rule together. A change past 2% beyond the noise on any regex or stream row is investigated before phase 4. |
| Q8 | Independent review? | **A Fable review after each phase**, its findings added to §8. |

## 10. Phase 1, built (2026-12-18)

*Amended by design 54 §14.3 and §14.8: the library gained a search bounded by its last start, and the engines' flag for a search with fewer bytes left than its shortest match is deleted, `ByteMatcher` counting every such miss as hitting the end.*

`ByteMatcher.hitEnd()` is in the regex library, every engine reporting it; nothing reads it yet.

**How each engine says it.** The automaton engines and the tree set a flag where they find
themselves at the end: the Pike VM when a thread is live at the region's end; the backtrackers
when a path dies at or past the end (a consuming op wanted a byte the region lacks), and the
fancy one also when a greedy class run stops at the end or a lazy one grows into it; the tree in
each node that reads (a literal run out, a character at or cut by the end, a run loop or class
run stopped by the end, a backreference cut short). Lookaround and atomic bodies share their
search's flag, so what they read counts. End assertions (`$`, `\z`, and `(?m)$`) at the end, and
word boundaries whose next character the end cuts, set it in every engine through one helper,
`Words.examinesEnd`. The scan plan, kept free of new state on its hot path, says it through its
return: a miss returns the furthest position it examined, encoded negative, and
`ByteMatcher` judges that, or a match's end, against the region's end and any character the end
cuts (`Utf8.reachesEnd`).

**Rules above the engines** (`ByteMatcher.settleHitEnd`): a failed unanchored search hit the end,
since a match could begin past it; and a match, or anchored attempt, beginning at the end did,
since it reads the byte after the end to know no character continues there. Each engine also
flags a search starting with fewer bytes left than its shortest match, which it skips without
reading; the property test found this one (§4.3: `.+.` anchored over `a`).

**Precision.** A character is "cut by the end" only when its lead byte announces more bytes than
remain, so a match ending a few bytes short of the end does not report true unless it really
looked there; the scan plan looks at most three positions back from the end to decide.

**Proof.**
- `TestByteMatcher` (33 tests): the soundness property for each engine pinned, for the compiler's
  choice (where the end-anchored accelerations run), and in the single-byte RAW form, over 400
  generated patterns each; the short region's array runs on with stale bytes, blanked or of
  any value, as a reused buffer's may. A local soak of 6,000 patterns per run on fresh seeds
  was clean. Fixed cases pin false for a match or miss decided inside the region on every
  engine, and true for each way the end can decide an outcome.
- Mutations: 43 proposed, one per flag write and rule; after the deletions below and new targeted
  cases, the 38 remaining were run again and all caught, the flat backtracker's class runs once
  the review (P1-1) showed how to reach them.
- Five sites first written were found redundant by the mutations and deleted: `skipTo`'s flag
  (the next node reads its leading byte there), the fancy lazy resume at the end (the
  continuation died there), the end-anchored clause in `settleHitEnd` (the end assertion
  reports it), the plan's early `last >= regionTo` (the cut-character loop covers it), and the
  literal mismatch's offset (comparing bytes decodes nothing).
- The gate: config 67, engine 1825, format-json 58, format-parquet 90, format-xml 117,
  pipeline 447, regex 335, xmlbench 74; Checkstyle clean but for the old warnings.
- The Fable review (findings P1-1 to P1-6, §8): sound, no hole in about eight million generated
  cases across the engines, the fallback and RAW; matching unchanged (1.5 million outcomes
  hash-identical with the committed build); on 36 log-style patterns over a 36 KB window, 44 of
  173,546 calls decided 512 bytes or more inside it reported true, each one a lazy line idiom
  that really scanned to the end.

**Cost.** The flag is written only in branches taken at the end; the scan plan's misses return an
encoded position instead of a constant; `ByteMatcher`'s two entry points gained a field reset and
one call. Measured with the benchmark after phase 3 (Q7).

## 11. Phase 2, built (2026-12-18)

*Amended by design 54 §12 (built 2026-12-18): a delimited field, `all` and empty content no longer flag the end themselves; the full-window rule judges them.*

The level now knows, after every `Level.match`, whether the answer was decided by the end of
the content it was given (`Level.hitEnd`, set by every call and read straight after it):

- a regex or pattern tree: its matcher's `hitEnd()` (phase 1);
- a delimited field: it ran to the end, so it has not met its delimiter, or met it only there;
- `all`: always;
- a match sequence: a part short of bytes, or a pattern part whose matcher hit the end, matched
  or not. The verbs now tell a part the end cut short (`BinaryCasts.TRUNCATED`: a literal, take,
  seek target or read past the end, a varint still unfinished there) from a miss no bytes
  would mend (an absent length, a backwards seek, a varint past ten bytes);
- no content at all (`from >= to`): true, since more may come;
- value, source, named and path matches: false, as they are not over bytes.

Nothing reads it yet. A level's own state cannot be reached from a test without a run, and the
flag changes no outcome until phase 3 reads it, so its sites are proved there, end to end and by
mutation; `TestBinaryCasts` pins the read's three outcomes now. On this ground the owner's
per-phase review (Q8) covers phases 2 and 3 together.

## 12. Phase 3, built (2026-12-18)

`Level.streamLevel` now judges each pass by one rule (§5.2). After every attempt it reads the
level's `hitEnd`; the first template whose attempt the window's end decided is remembered,
whether it won, lost, or was refused by its conditions. A pass is provisional when one was, or
when the winner's match takes the window to its very end, or, under lax with no winner, always.
A provisional pass with input unread is run again after a refill; a window that cannot grow,
the probe finding input after it, is FATAL whatever `ignore_errors` says (Q5), naming that
template.

- **Under lax**, until phase 4, only the winner's reads decide: a template searching past the
  winner to the window's end does not make the pass provisional (§5.3's (c), as before). A lax
  pass with no winner in a full window is now FATAL, as it is under strict.
- **A match to the end of a full window is refused whatever its engine reports.** A
  backtracking engine reads no byte past a match that stops where the pattern does, so its
  `hitEnd` is false there; DS3 refuses such a match all the same, and so does the rule. A record
  therefore fits when the window holds it, all it reads to decide it, and at least one byte more
  where input follows; one exactly the window's size is read only as the input's last.
- **Gone:** `InputWindow.edgeCanRecede` and `reachesEdge`, the conditions' `refused` flag,
  `report`'s full-window suffix (W7), and the "consumed the entire buffer" FATAL, whose new
  wording says why: "Template 'T' needs more than the buffer holds to decide its match, with
  input still unread: the record is larger than source buffer_size (currently N). Increase
  buffer_size." The probe now answers at once once the end is seen.
- **Simplified in the build:** a delimited field and `all` no longer flag the end themselves:
  both end at the content's end when they ran to it, which the full-window rule already judges,
  and mutation showed their own flags changed nothing. Nor does empty content: a pass with no
  content left is the end of the input or a window that refills first.
- **`docs/01`'s window section** is rewritten here, not in phase 6, as its examples are tested:
  the "twice the largest record" advice is gone, the cut-short example now shows the record
  matched whole (its twin at a 32-byte window deleted), and the two too-large examples, one under
  `ignore_errors`, are FATAL. Lax's horizon and `docs/03` stay for phases 4 and 6.

Proved by:

- **`TestBufferSize`** (16 tests): each case run whole, then streamed at every buffer size from
  the smallest its records fit to four times that and more, seeded, must give the same output
  and messages. The cases are the reviews' probes: continuation lines, the window's edge deciding
  the template (strict and lexer), `(ab)+` at every size, a look-ahead, conditions refusing a cut
  match, a delimited field, a length-prefixed take, a pattern tree, a sequence's literal and
  seek, a sequence's pattern part looking ahead, lax, `all`, and a backtracker's match to the
  window's end. Too-large records are refused at every size they do not fit, with
  `ignore_errors` on or off; content more input would not mend is still an ERROR.
- **`TestShapeshifterFormats.aReadersLevelsAreTheSameAtEveryBufferSize`**: lines of JSON and of
  XML, each read by its reader and dispatched by path, the same at every buffer size (R2-n2).
- **Mutation**: 16 mutations of the phase 2 sites and the rule, every one caught. A first round
  of 19 left 10 alive; the delimiter, `all` and empty-content flags were deleted as redundant,
  the winner flags folded into the one remembered template, and tests added for the pattern
  tree, the sequence's literal, seek and pattern part, lax, the full-window match and the probe.
- **The gate**: config 67, engine 1846, format-json 58, format-parquet 90, format-xml 117,
  pipeline 447, regex 337, xmlbench 74, all passing, Checkstyle clean.

### 12.1 The joint review of phases 2 and 3

Fable's review (Q8) found three faults in the change, one older, one nit and gaps in the tests:
P3-1 to P3-9 in §8. Probing found nothing amiss in the regex flag's use under strict and lexer
(22 loser shapes, look-around, backreferences, `\X`, folding), multi-byte input with a byte-order
mark, match sequences of every verb, eaters, match limits, nested levels under the root's
match, or loops: every refill leaves the window full or at the input's end, so a pass is
retried at most once per refill, and nothing is emitted, counted or bound before it is final.

The fixes:

- **Every attempt's match is judged by where it ends** (P3-1): one that takes the window to its
  end is the end's to decide, whether it wins, loses or its conditions refuse it. This replaces
  phase 3's winner-only check.
- **Under lax, a pass with no winner is provisional only where a template's read ran to the
  end** (P3-4), and the FATAL names the first that did (P3-3).
- **The stream level's report is of the input, not the window** (P3-2). `report` is split:
  `reportMinimums` says the minimum-match errors, which `reportRecords` now shares rather than
  recomputing, and `reportStream` judges the unmatched content by reading on past the window to
  the first byte that is not whitespace and the preview's 201 bytes, keeping only those.
- **A literal's visible bytes decide a miss** before the end can cut it short (P3-5).

Mutating each fix back was caught by a test. Two of the new tests needed a particular shape:

- **A read is cut only inside a record, with the window between half and full.** W12's refill
  starts every pass with the window full or at least half full, so a part at a record's front,
  or any part of a record over half the buffer, always has its bytes. The read sweep therefore
  puts its read after a six-byte header and scatters one-byte separators between records.
  Without them, reverting `BinaryCasts.TRUNCATED` survived every buffer size.
- **Under lax, a refused match reaching the end is reached by `all`,** which conditions refuse
  and no search follows: the lax sweep of `conditionsJudgeADelimitedFieldOrAllWhole` pins it.

The gate after the fixes: config 67, engine 1851, format-json 58, format-parquet 90, format-xml
117, pipeline 447, regex 337, xmlbench 74, all passing, Checkstyle clean.

### 12.2 The second check

A Fable check of the fixes (the owner's rule) found P3-1's fix complete under strict and lexer
but not lax (P3-10), confirmed P3-9's delimiter case, and found nits (P3-11). It probed and found
sound: the stream report at every buffer size, text and offset, including a preview cut inside
a multi-byte character, a byte-order mark, a document tail after the level, a failed minimum,
`ignore_errors`, a no-progress stop, UTF-16LE and ISO-8859-1 sources, and the handed-stream path
with two applies of one stream; and fuzzing of 5,750 regex, 3,000 conditions-and-limits and
3,000 match-sequence cases under strict and lexer.

- **Under lax, a match its conditions refuse decides by its reads** as a winner's does (P3-10).
- **A delimiter is not taken for a token the window's end cut short** (P3-9). Where a field has
  an escape or container token and ends short of the content's end, `Splitter.tokenCutShort`
  says whether a token the bytes agree with, as far as they go, begins at or before its
  delimiter and runs past the end; the field is then the end's to decide. A whole run's split
  is unchanged, and the one-byte delimiter's fast path asks nothing. As with reads, only a
  window between half and full shows it, so the sweep has empty fields and the review's case
  is pinned at its own size; `TestSplitter` pins the method.

Reverting either fix fails a test.

### 12.3 The third check

A Fable check of P3-9 and P3-10's fixes found no silent difference from a whole run in 1,142
fuzzed delimiter configurations at every buffer size, but both fixes erred the other way, each
refusing records that fit (P3-12, P3-13).

- **The split says what it tested** (P3-12). `Splitter.split` takes an optional one-element
  flag, which the level owns, one for the run, and sets it where a token its scan tested, in
  the state it tested it, ran past the end with every byte before the end agreeing. The
  separate after-the-fact check is gone. A whole run's split is unchanged; the flag costs a
  comparison only at positions within a token's length of the end.
- **Under lax, a refused match decides only at the cursor** (P3-13). Found further on, its
  being cut is the search's horizon, which phase 4's earliest-match rule bounds.

Each fix's reversion fails a test: the review's three spurious refusals and its lax case are
pinned in `TestBufferSize`, and `TestSplitter` pins the flag in each scan state.

### 12.4 The fourth check

The fourth Fable check found nothing in the split's flag: 400,000 fuzzed configurations at every
truncation point, about 2.6 million splits, with the flag set exactly where a continuation could
change the field; and 2,500 delimiter configurations and 3,000 lax-with-conditions ones run
against whole runs at every size, none differing. It found one thing P3-13 left (P3-14): under
lax, a refused match past the cursor cut by the window's end went to the next template even
where the window could refill. Such a pass is now judged again while the window can grow, and
never refused as too large. The retry is not extended to every lax search that misses, which
would refill on nearly every pass: that is phase 4's to settle. Reverting it fails a test.

The fifth check found no fault in it: no loop (a refill leaves the window full or at the end, so
the retry fires once per position), strict and lexer untouched, and, against a copy of the level
without it, 234 differences from whole runs in a horizon-free lax probe became none. What it
raised is lax's horizon (P3-15, phase 4) and nits (P3-16). Phase 3 is done.

## 13. The benchmark after phase 3 (2026-12-19)

Q7's run: HEAD (45ae47d485) against the working tree, four interleaved rounds with the order
alternating, on the 15 engine workloads and the regex CSV and datetime canaries
(`/home/dev1/bin/ss54-bench.sh`, results in `/home/dev1/engine-bench/d54/`). The baseline is the
live classpath with HEAD's changed main classes compiled into a directory placed first, so the
sides differ by the change alone; every one of the 24 runs completed.

| Row | Median live vs base | Rounds | Noise (±) |
|---|---|---|---|
| regex CSV `shapeshifter` | **−31.1%** | −31.2 −32.1 −30.8 −31.0 | 0.3% |
| regex datetime `shapeshifter` | **−3.0%** | −1.9 −2.8 −3.1 −4.3 | 0.4% |
| engine `ausearch_dispatch` | −3.7% | −3.1 −4.2 −6.8 −2.4 | 3.9% |
| engine `win_sec_xml` | −1.9% | −1.6 −3.1 −1.7 −2.2 | 6.9% |
| engine `progressive_text` | −1.8% | −1.8 +0.2 −1.9 −1.8 | 0.9% |
| the other 12 engine rows and the JDK comparands | within ±2.4% | mixed signs | |

The CSV and datetime rows breach Q7's 2%, so they were investigated before phase 4 (B1).

**What it was.** Overlaying HEAD's classes one at a time put all of it in `ByteMatcher`:
HEAD's `ByteMatcher` over the live engines measured at base. Variants of the live file
narrowed it to the hit-end rules `match()` wrapped around every search, and to how much of the
plan attempt's bookkeeping sat inline. It was not an inlining cliff (the C2 inlining trees of
the slow and fast forms are the same, everything from the benchmark loop to `attempt` inlined
and `PlanRunner.run` called). `perfnorm` showed the slow form running 7.06 M instructions per
operation against base's 4.64 M on the same 1.00 M branches, and `perfasm` the cause:
`searchPlan`'s skip loop, which tests each byte for a line start, reloading `regionTo`,
`regionFrom`, `contextEnd` and `data` and spilling them to the stack on every byte, its
registers taken by what the inlined attempt carried. Moving the rules into `hitEnd()` instead
did not help: the two fields it needed stored in `match()` spilled the same way.

**The fix.** The rules are applied where each search ends, by the path that ran it: the
automaton engines' paths (`settled`), the plan's unanchored miss at `searchPlan`'s exit, the
plan's anchored attempt in its own method, and the reverse finder's miss in `endgameSearch`.
`attempt` keeps one comparison inline, whether the attempt got within a character of the
region's end, and calls out of line only then. `match()` carries only the flag's reset.

**After.** `perfnorm` on CSV: 4.655 M instructions and 638.5 k cycles per operation against
base's 4.640 M and 633.8 k, IPC 7.29 against 7.32. In three interleaved single-fork probes
datetime is level (median 327.7 k against 328.5 k) and CSV 6,800–7,040 against 7,220–7,260,
about 5%, though the work is the same; whether that is code placement or real is for the
interleaved suite to say, rerun on the owner's word. Every moved rule is pinned: eight
mutations of them, each caught by `TestByteMatcher`. The gate is unchanged (config 67, engine
1867, format-json 58, format-parquet 90, format-xml 117, pipeline 447, regex 337, xmlbench 74).

P3-16's retry cost and W12's refill show nowhere: no stream row moved past the noise but
`ausearch_dispatch`, whose loss is inside its own noise, though of one sign in every round; the
rerun says whether B1's fix, which every pattern match passes through, takes it too.

B1's Fable check found no soundness defect: about 3 million fuzzed matches over every engine,
both overloads, RAW and table encodings, malformed and cut input and the endgame and bail-out
paths, with no case of hit-end false where a longer region changed the outcome or groups; the
results identical to HEAD's over about 60,000 patterns; a reused matcher no different from a
fresh one. It raised B1-1 to B1-4: one test added, the rest ruled. What is left of B1 is the
interleaved rerun.

### 13.1 The rerun, and B2

The rerun on the owner's word (2026-12-19, `/home/dev1/engine-bench/d54-b1/`), the same four
interleaved rounds with B1's fix, all 24 runs complete:

| Row | Median live vs base | Rounds | Noise (±) |
|---|---|---|---|
| regex CSV `shapeshifter` | −1.6% | −0.8 −1.9 −3.2 −1.3 | 0.3% |
| regex datetime `shapeshifter` | −0.9% | −0.8 −0.9 −0.1 −1.9 | 0.9% |
| engine `ausearch_dispatch` | −5.6% | −4.7 −7.7 −6.4 +0.1 | 6.2% |
| engine `avro_users` | −5.0% | −0.9 −6.1 −3.9 −6.5 | 9.8% |
| engine `regex_lines` | −5.3% | +2.6 −8.8 −1.7 −8.9 | 9.1% |
| engine `csv_header` | −2.8% | −1.7 −3.0 −3.5 −2.6 | 4.4% |

B1 is settled: both regex rows inside Q7's 2%. The run was noisier than the first (the JDK
comparands, which share no changed code, moved up to ±15% a round), and no engine row is past
its noise; but `ausearch_dispatch`, lower in seven rounds of eight across the two runs, was
checked. `perfnorm`: 2–4% more instructions per operation than base, at the same IPC.
`perfasm`: base spends 25% in `Level::match` with `regexMatch` inlined; live split it into
`Level::match` 6% and a separately compiled `Level::regexMatch` 19% (B2). Phase 3's
recording of the flag in `match()` (a block per arm, the matcher read after each) had grown it
past the point `regexMatch`'s comment records its 3d form crossing.

The fix: `match()` is HEAD's again but for the splitter's extra argument, and the stream loop,
the flag's one reader, asks the template straight after the match (`ranOut`): its matcher's
`hitEnd()`, the splitter's flag, or the match sequence's own, which `partsMatch` sets.
`regexMatch` inlines into `match` again (22.6%). Five of six mutations of `ranOut` were caught;
the sixth, a guard against an empty window the loop never attempts on, was dead and is deleted.

What is left is 2–3% more instructions on `ausearch_dispatch`. Overlaying HEAD's regex classes
under the live engine halves it, so half is the regex engines' hit-end bookkeeping (phase 1)
and half the engine's, mostly the splitter's per-token flag: the work the contract asks for,
with no cliff in it. Ruled 2026-12-19: accepted as the price of the contract, which must stand; it is within the run-to-run noise of every
engine row.

B2's Fable check found no correctness defect: nothing runs between the match and the read; no
two templates, nor a template and a sequence part, share a matcher; `partsMatch` cannot be
re-entered; the splitter's flag is reset on every split. It raised B2-1 to B2-3.

## 14. Phase 4, built (2026-12-19)

*Amended by design 54 §14.1, then §14.3: the pass past the cursor was reworked twice and is as §14.3 has it, rounds over doubling spans with bounded searches; the first round at the cursor, the fixtures' result and the goldens stand.*

**The DS3 fixtures first.** A temporary probe in both lax loops logged every pass where a template
later in the list matched strictly earlier than the list-order winner, across the engine and
pipeline suites. None of the 22 DS3 configurations, run as legacy and as native, had one, so Q2's
(b) stands. Three things outside them did:

- **The `win_app` golden.** One record reads `Connection made using SQL Server authentication.
  [CLIENT: 192.168.1.25]`. Under list order `client_address` won, and the cursor jumped past the
  connection phrase, so the golden had `AuthMethod` empty. It now has `SQL Server
  authentication`, which is what the input says: a defect of list order recorded in a golden, of
  E6 and E16's kind. Changed on the owner's word, 2026-12-19.
- **Two `TestEngineBehaviour` tests pinned list order.** `late`/`early` now asserts that `early`
  takes the head it was named for, with no skip. The original `win_sec` configuration, kept to
  show list order stranding the Object block loudly, now reads the block: the test asserts both
  `ObjectServer` values the fixed configuration's golden has. A new test pins a tie going to list
  order, with the skip reported.

**The pass** (`Level.laxMatch`; since design 55 S11 `LaxLevel.pass`), one method for content held
whole (`laxLevel`, now `LaxLevel.dispatch`) and for a stream (`laxStream`, now `LaxLevel.stream`),
both split out of the strict and lexer loops, which lose their lax bookkeeping
(`everyAttemptDecides`, `searchedOut`, the refused-past-the-cursor retry):

1. **At the cursor.** Every template is asked anchored at the cursor, in list order, and the
   first whose match its conditions accept wins, since nothing can start earlier. This is the
   common pass, and it costs less than list order did: a template that fails there no longer
   searches the rest of the window first. Each attempt's report is exact, as under strict.
2. **Past it.** Only if nothing matched there, the templates that search (a regex or pattern
   tree not anchored to the content's start, which did not match at the cursor) each search for
   their first match. The earliest accepted start wins, a tie to the template listed first. One
   whose first match its conditions refuse is out of the pass (M18).

**What decides a provisional pass.** A search reports hit-end for every start it tried, and a
failed one always does, so taken as it stands every skip would refill, and in a full window be
FATAL. Only starts that could still win matter: up to the winner's start for a template listed
before it, one short of it for one listed after. A search that stopped there or earlier (the
winner's own, or a first match refused at such a start) is taken as it stands, with the full-window
rule (P3-1) for a match ending at the window's end. A later search's report is checked start by
start (`attemptsReachEnd`): an anchored attempt at each start up to the bound, the content still
beginning at the cursor so look-behind and anchors see what the search saw. With no winner, any
search's report decides, as before. Nothing is checked once the window holds the input's end
(`InputWindow.ended()`).

Design §5.3's "each template's search need only look as far as the best start found so far" was
not built: the library has no search bounded by its start, and adding one to five engines is the
kind of change B1 showed the hot path does not forgive. The start-by-start check costs only in a
pass that skips, and only for a template whose search read to the end. A pass that wins at the
cursor pays nothing for it.

**What a skip costs the window.** What a pass searches past stays in the window while the match
after it is decided, so the skip and the record after it must fit together. This was as true
under list order; `docs/01`'s lax paragraph now says so.

**Docs:** `docs/03`'s lax row, and a tested example, `lax-takes-the-earliest`, beside `any`'s,
whose templates and content it shares and whose output it reverses. `docs/01`'s lax paragraph.
`Dispatch.LAX`'s javadoc, the engine README, and D34, marked superseded in part. Phase 6 keeps
the rest of §6.

Proved by:

- **`TestBufferSize.laxsEarliestMatchIsTheSameAtEveryBufferSize`**: seeded records and skips,
  run whole and streamed at every size from the longest skip plus record to four times that.
  `long` listed before `pair`, cut short at the start where `pair` matches, is judged again and
  wins. `never`, which matches nothing, and `long` where it loses, decide nothing. Again with
  `pair` first, so `long`, listed after and cut at the winner's start, decides nothing, with a
  fixed case for the first full window. Again with a greedy winner past the cursor cut by the
  window's end.
- **`laxJudgesAMatchToTheEndOfAFullWindowAsStrictDoes`**: a backtracking-engine winner past the
  cursor, and a refused match at a start that could have won, each taking a full window to its
  end: refused as too large, and the same as whole at every size they fit.
- **Mutation:** 20 mutations of the pass, 14 caught at first. Three survivors needed the tests
  above: the tie bound for a template after the winner, the search shortcut, and the
  winner's own report. Three are equivalent, removing only shortcuts: a template refused at the
  cursor searching again, which refinds the same match; an input-anchored pattern searching,
  whose search is its attempt at the cursor; and the checks at the input's end, which then
  probe and return.
- **The gate:** config 67, engine 1870, format-json 58, format-parquet 90, format-xml 117,
  pipeline 448, regex 338, xmlbench 74, all passing, Checkstyle clean but for `Level`'s length.
  `Level` is now 2,271 lines, past the 2,000 at which `FileLength` warns; `Body` is already at
  2,046.

The benchmark has not been run on phase 4; it changes only lax levels, and the strict and lexer
stream loop only by losing lax's bookkeeping.

### 14.1 The review, and the pass reworked

*Superseded by design 54 §14.3: the sweep (`SWEEP`) and the open search are gone; past the cursor, templates search in rounds over spans of starts that double.*

Fable's review (Q8) found no correctness fault: 4,900 random lax configurations against an
independent reference of the rule, and the same streamed at every buffer size, multi-byte skips
among them, gave no difference but the dialect's `$`. It found a performance regression (P4-1),
nits (P4-2 to P4-4) and test gaps (P4-5).

P4-1 was real: the first round of the pass, every template at the cursor, was cheap, but a pass
that skipped ran every searching template's search to its first match, which for a template that
never matches is the whole window, every pass. List order paid the same, but only for templates
before the winner; earliest-match asks them all. The second round is now:

1. **Start by start**, nearest first, up to `SWEEP` (64) past the cursor: at each start, every
   template still searching is asked anchored, in list order, the content still beginning at the
   cursor. The first match accepted is the earliest, so the pass costs what it skips. Every
   attempt is at a start no later than the winner's, so each that read the end decides the pass,
   exactly.
2. **Past that**, a skip rare enough to search: each template searches from the first start not
   yet asked until one finds a match; those after it are asked start by start only before it.
   Each remembers the first start whose attempt read the end, or that its search read it from
   somewhere. The pass is decided by one whose read began no later than the winner's start: a
   search's report is taken as it stands where it stopped there or earlier, and checked start by
   start where it ran past.

The match a template gives past the cursor is built by `searchingMatch`, which asks the matcher
with the content beginning at the cursor, so anchors and look-behind see the skip. It builds the
groups as `regexMatch` and `patternMatch` do, casts and `advance` included, rather than
changing them, for `match()`'s inlining (B2).

The reviewer's probe, rerun: `-x1;` repeated, 160 KB, whole, `x` then a template that never
matches, 909 ms became 2 ms, and with the never-matching template first, 739 ms at HEAD became
3 ms. Every row is now at or below HEAD's.

Mutation: 32 of the pass, every one caught but four equivalent by construction, which change
what the pass costs, not what it decides: the sweep's size (0, 1, unbounded), an input-anchored
pattern counted as searching, and the early return in a window that grows. The survivors of the
first round needed tests with skips past the sweep, so `laxsEarliestMatchIsTheSameAtEveryBufferSize`
runs with both; `laxJudgesALoserByTheStartsItRead` pins a loser's read at the winner's start,
past a later winner's, and at the first start a search asks; `laxBuildsAMatchPastTheCursorAsAtIt`
pins casts, `advance`, `(?m)^` at the search's first start and a refused first match, by their
output, which a streamed-against-whole comparison cannot see.

The gate: config 67, engine 1873, format-json 58, format-parquet 90, format-xml 117, pipeline
448, regex 338, xmlbench 74, all passing, Checkstyle clean but for the file lengths (P4-7).

### 14.2 P4-6 investigated: a match with empty content runs no body

The owner asked for P4-6 to be investigated before deciding. Probed whole and streamed under
every dispatch, and against Stroom's own DS3 driven live (`Ds3Oracle`, a temporary probe test,
deleted):

- **The cause is not lax's.** `Level.runBody` returns at once where a match's content is empty:
  the match counts, but binds nothing and runs no body. The rule came with the prototype's port
  (phase 2, 2026-08-20). A zero-length match past the cursor is one such match; strict and lexer
  never meet it, as a zero-length match at the cursor is the no-progress error.
- **An empty delimited field is another, and there DS3 differs.** `<split delimiter=",">` over
  `a,,b,` gives three records in DS3, the middle one `<data name="f"/>`, its children included;
  migrated, the engine gives two, the empty field's record gone. A regex whose content group is
  non-empty, `([a-z]*),`, agrees with DS3, as fixture `021` shows for an empty value. No fixture
  has an empty delimited field.
- **A zero-length match past the cursor** (`(?=b)` or `(?<=a)` on `cab`): DS3 reports the skip,
  runs the body (`<data name="z" value="hit"/>`), and moves on; at the cursor a zero-length match
  is no match to DS3, which then reports the content unmatched. The engine reports the skip and
  runs no body; with `(?=b)` it then adds the no-progress error before the unmatched content.

**Ruled 2026-12-19:**

1. **Every match runs its body**, its content empty or not, so an empty field and a zero-length
   match past the cursor write what DS3's write.
2. **A zero-length match at the cursor is no match**, as DS3 has it: the next template is tried
   there, where today the level stops and the templates after it never see the content. Neither
   loops, as a pass that takes nothing ends the level. The author still learns the cause: a
   warning names the template, once per level.

To build after phase 4's second check, before the benchmark.

### 14.3 The second check, and the searches bounded

The second Fable check of the reworked pass (P4-8 to P4-11) found no correctness fault and one
quadratic left: past the sweep, a template listed before the winner searched to the end, so one
that never matches, or whose first match is far off, scanned the whole window every pass. HEAD
was worse in the same shape, but this was the cost the rework set out to remove. The owner ruled
for the start limit in the library.

**The library.** `ByteMatcher.search(data, regionFrom, from, lastStart, to)` is the unanchored
search trying no start past `lastStart`. Each engine (the simulation, both backtrackers, the tree)
takes the bound beside its input-anchor bound, once per search, and so does the scan plan; the
reverse finder's start past the bound falls back to the bounded scan. `match()`'s entries are
unchanged. `hitEnd()` answers for the bounded search: one that fails hit the end only where a start
it may try lies within the fewest bytes a match spans of the end, or at the end, or an attempt
examined it. Unbounded, that is the old rule. `TestByteMatcher` holds bounded searches to the
soundness property, per engine and on the compiler's choice, and to finding exactly the unbounded
match wherever that begins no later than the bound, scan plans and the end-anchored accelerations
included. A start exactly at the end was the one case the first version missed (four generated
failures): an attempt there reads the byte after it whatever the pattern.

**The pass.** The sweep and the open search are gone. Past the cursor, templates search in rounds
over spans of starts that double, 4 first (`FIRST_SPAN`): each still searching is asked for its
first match in the span, and once one is found, those after it only before its start. A pass
searches about twice what it skips per template, and a few calls more per round. The end decides
the pass from what a round read: a template whose search stopped no later than the winner's start
is taken at its report, and one that ran past it is asked again, bounded at the winner's start.
A template after the winner was only searched before it, so ties need no telling apart; a
mutation proved the clause that told them apart dead, and it went.

The reviewer's probe, 400 KB: 20 templates that never match then `x`, 65-byte gaps, 13,089 ms
whole became 17 ms, and 3,183 ms streamed through 64 KB became 18 ms; the far trailer its
conditions refuse, 679 ms, became 2 ms. At 800 KB each doubles, no more. The first span was measured at 64, 16, 4 and 1 over gaps of 0 to
2,000 bytes: 64 cost 251 ms at 1-byte gaps, where every template before the winner searched 64
starts for a match one byte away; 4 cost 113 ms there and 34 ms at 65-byte gaps, the best balance
for the short skips lax usually meets.

Mutation: 14 of the pass and 12 of the library, every one caught but two equivalent by
construction in the pass, which change only its cost: spans that do not double, and the early
return once a round decides a window that grows. The tests that pinned the sweep's edge now pin
the rounds': `laxBuildsAMatchPastTheCursorAsAtIt` puts its match at the first and last start of
each of the first six rounds, and `laxJudgesALoserByTheStartsItRead` the decided read at the first
start of the fifth.

The gate: config 67, engine 1873, format-json 58, format-parquet 90, format-xml 117, pipeline
448, regex 362, xmlbench 74, all passing, Checkstyle clean but for the file lengths (P4-7).

### 14.4 The third check

The third Fable check found three defects, each reproduced by running, and no output that
streaming changed: P4-12 to P4-15. 1.99 million generated bounded searches over 44,000 patterns,
every engine, agreed with the unbounded search and kept `hitEnd()` sound; the bound never leaked
into a later `match()`; the winner rule held against the oracle over 4,400 cases at about 150 to
350 buffer sizes each.

The defects were the reverse finder and `\G`. A bounded search now skips the finder: it reads the
whole region, and its miss says nothing of where the bounded starts read. The bounded scan is the
plain search the finder accelerates, so the answer is the same and the cost is the starts tried.
The reviewer's probe, 96 KB, `(Q.*)$` then `(x)`, 65-byte gaps: 3,494 ms became 2.7 ms, and 3-byte
gaps at 93 KB, 10.8 s, became 3.1 ms. Its fuzzer's FATALs at a size above one that worked, 34 of
400 cases, all from `$` templates, became none.

A `\G` template under lax now matches only at the cursor, as a search from the cursor would.
Each regression test was checked to
fail with its fix taken out.

The gate: config 67, engine 1875, format-json 58, format-parquet 90, format-xml 117, pipeline
448, regex 363, xmlbench 74, all passing, Checkstyle clean but for the file lengths (P4-7).

### 14.5 The fourth check

The fourth Fable check (P4-16 to P4-18) found fixes 1 and 2 of §14.4 right on their cases and
nothing they broke over 328,040 generated bounded searches, but a sibling of the first and a
second fix too broad.

The tail window: for a pattern no longer than its distance from the end, a search jumps to
`regionTo - tailSpan`. Bounded, that jump can land past the last start, where nothing is tried
and a start at the end counts as reading it. The bounded search now misses there at once and
says it did not hit the end: every start it may try is more than the longest match from the end
of this region, and so of any longer one.

`\G`: rather than keep patterns that contain it from searching, a bounded search is defined as a
search begun at the region's start, asked only of the starts from `from` to `lastStart`. So `\G`
holds at the region's start, which under lax is the cursor, and `(?:\G|,)(\w+)` takes `ab` at the
cursor and `,cd` past it, as a search from the cursor does. The two engines that run `\G` (the
tree and the fancy backtracker) take their `\G` reference from the region's start when bounded,
from the search's start otherwise, so unbounded matching is unchanged. Each regression test was
checked to fail with its fix taken out; the first `\G` test did not, as its matches never began
at `from`, and was rewritten until it did.

The gate: config 67, engine 1875, format-json 58, format-parquet 90, format-xml 117, pipeline
448, regex 370, xmlbench 74, all passing, Checkstyle clean but for the file lengths (P4-7).

### 14.6 The fifth check

The fifth Fable check (P4-19 to P4-21) found both §14.5 fixes right over about 2.4 million
generated cases, with no wrong match and no unsound `hitEnd()`, and two places where `hitEnd()`
was true though more input could change nothing, each a FATAL whole content did not give.

The first was the bounded search's own rule: it treated a start too near the end for the
shortest match as reading the end, as an unbounded search must, since it skips such starts. A
bounded search now tries them (each engine and the scan plan, a branch on the bound once per
search), and an attempt there that dies says what it read, as every attempt already does; only a
start at the end itself, which a non-nullable search does not try, hits the end unread. The
soundness properties, which run every engine with bounds up to and past the end, held.

The second: a template led by `\G`, now searching, read its window's end at every start. The
parser publishes a fourth leading anchor, `SEARCH_START`, where every match begins at `\G`
(the walk `startAnchor` uses, ranked by a second test), and `CompiledMatch` asks such a template
anchored, as it asks one led by `^`; the unanchored and anchored questions agree for both. A
pattern that only contains `\G`, `(?:\G|,)b`, still searches.

The gate: config 67, engine 1876, format-json 58, format-parquet 90, format-xml 117, pipeline
448, regex 371, xmlbench 74, all passing, Checkstyle clean but for the file lengths (P4-7).

### 14.7 The sixth check

The sixth Fable check found the three changes of §14.6 sound over about 2.3 million cases at
every engine and `to`, with no wrong result and unbounded matching unchanged, and two defects
older than this phase (P4-22, P4-23), a timing it could not attribute (P4-24) and a nit (P4-25).

P4-22 was a wrong match. `Analysis.startAnchor` looked through a nullable item to an anchor after
it, which is sound for an anchor that holds at one position (`\A`, `\G`): once the item consumes,
that anchor fails, so a match took nothing there. A line start holds at many, and the newline the
item consumes is what makes it hold. The shared walk now ranks an anchor met after an item that
may consume again (`afterConsuming`), and a line start falls to none. Only the tree engine read
this; the automaton's own analysis already said none.

P4-23 was the near-end rule of §14.6 in its anchored form: an attempt at the cursor too near the
end for the shortest match was taken as reading the end. It is now tried, as it is when bounded;
the scan plan already did so.

The gate: config 67, engine 1876, format-json 58, format-parquet 90, format-xml 117, pipeline
448, regex 373, xmlbench 74, all passing, Checkstyle clean but for the file lengths (P4-7).

### 14.8 The seventh check

The seventh Fable check found the two changes of §14.7 correct over about 14 million match calls
on every engine and some 20,000 streamed configurations, lax and strict, with no FATAL a template
without conditions did not need. It found the new leading-anchor test blind (P4-26), dead code
the changes had left (P4-27), and three older matters (P4-28 to P4-30).

The engines' "too few bytes" rule survived only where it could not matter: an unbounded
unanchored search that tries no start misses, and `ByteMatcher` counts every such miss as hitting
the end. Deleting it makes the last start one expression and gives the tree's search back the
bytecode margin §14.6 spent.

P4-30 is a wrong match in the scan plan, older than the phase: the one-pass check refused a
repetition followed by a word boundary, which needs give-back, but took an end or start anchor
after one to hold only where a scan would stop, which is false for `^`, `\A` and `(?m)$` after an
optional item or a run of newlines. Ruled to fix now. The check now collects every assertion met
after a repetition before anything is consumed and asks of each whether it may hold where the
repetition stops short of its run: a stop short is the start of an iteration the scan took, so
the byte after it is one the body begins with, and the byte before it one the body may take or,
with no iteration, whatever came before. A word boundary may hold at any such stop; `(?m)$` only
where the body may begin with a newline; `(?m)^` where the body may take one or take nothing;
`\A` and `\G` only where it may take nothing; `\z` never. Common shapes keep the scan plan:
`[^,]*$`, `(?m)^[a-z]*$`.

The eighth check, of the dead-code removal, found the argument sound on every path, 83.6 million
calls with no unsound end, and the streaming fuzzers' output byte-identical to before; it also
reproduced P4-30 and found an older capture leak on the forced fancy engine (P4-31).

The ninth check found the anchor rule sound for every kind, nested repetitions and alternations
included, and the scan plan's only remaining mismatch an optional empty-capable capture (P4-32),
now refused as well. One bench row moved to the automaton, rightly (P4-33). The gate after both:
regex 385, every other module as above, all passing.

The gate: config 67, engine 1876, format-json 58, format-parquet 90, format-xml 117, pipeline
448, regex 381, xmlbench 74, all passing, Checkstyle clean but for the file lengths (P4-7).

### 14.9 P4-6's rulings built

**Every match runs its body.** `Level.runBody` no longer returns where a match's content is
empty. An empty delimited field and a zero-length match past the cursor now write what DS3's
write, checked live against Stroom's DS3 (`TestEmptyMatchesAgainstDs3`: `a,,b,` split plain and
grouped, `(?=b)` on `cab`).

**A match that takes nothing at the cursor is no match.** In every dispatch that takes content
(strict, lexer, lax's attempt at the cursor, `any`), such an attempt is set aside before its
conditions are asked, the next template tried there, and a warning names the template once per
template in a level's run (`tookNothing`). Streamed, the warning waits until the pass stands. The
error it replaces, and the level stopping, are gone (`noProgress`, and `takeLax`'s -1). Neither
loops: a pass that takes nothing ends the level, as before. Classify takes nothing, and
changes only as every dispatch does: a template matching empty now runs its body. Checked against DS3
(`^x*` before `^y` on `yyy`).

**Goldens.** No golden output changed. Two native projects written by hand relied on an empty
content running no body: `native/002_csv_without_header` (blank trailing lines wrote empty
`<record>`s, which DS3's lazy record never writes; the migration already says so with
`omit-if-empty`) and `projects/ausearch` with its two challengers (the input's leading `----`
delimits an empty first section, which wrote an empty `<Event>`). Each template's body is now
guarded by a `choose` on non-empty content, as an author now writes it.

**Docs.** The chapter on matches says what such a match now does, its example's message a
warning.

**Proof.** Regression tests in `TestStrictDispatch` per dispatch, top-level and nested; each change
reverted (six mutants: the empty-content return, the set-aside in each of the four paths, the
warning's once) is caught. The gate: config 67, engine 1892, format-json 58, format-parquet 90,
format-xml 117, pipeline 452, regex 385, xmlbench 74, all passing.

The P4-6 review found two faults in the build (P4-37, P4-38), now fixed with the notes of a pass
held until it stands (`TookNothing`), and the eater's guard left behind (P4-39); two older DS3
differences are left for a later step (P4-42, P4-43). The gate after the fixes: config 67,
engine 1896, format-json 58, format-parquet 90, format-xml 117, pipeline 453, regex 386,
xmlbench 74, all passing.

The check of those fixes found the lax search's note made too early (P4-45), fixed by holding a
search's notes until its pass stands and keeping only those that could have won. The gate:
config 67, engine 1897, format-json 58, format-parquet 90, format-xml 117, pipeline 453, regex
386, xmlbench 74, all passing.

### 14.10 The benchmark after phase 4 (2026-12-19 and 20)

The suite on the owner's word, four interleaved rounds (`/home/dev1/bin/ss54-bench.sh`, results in
`/home/dev1/engine-bench/d54-p4/`), live against HEAD:

| Row | Median live vs base | At phase 3 (§13.1) |
|---|---|---|
| engine `csv_header` | −8.8% | −2.8% |
| engine `win_sec_xml` | −6.9% | −1.9% |
| engine `ausearch_dispatch` | −6.0% | −5.6% |
| engine `apache_httpd` | −5.6% | ±0 |
| engine `win_sec` | −3.8% | |
| engine `regex_lines` | −3.6% | −5.3% |
| engine `win_sec_strict` | −2.4% | |
| regex CSV `shapeshifter` | −19.2% | −1.6% |
| regex CSV tree | −9.8%, bimodal both sides, main mode about −5% | |
| regex datetime tree | −3.1% | |

**Probed** (the owner's word, `/home/dev1/bin/ss54-probe.sh`, `/home/dev1/engine-bench/d54-probe/`):
class overlays of HEAD over live, and live with one change undone, two rounds of three forks each.

- `csv_header` is P4-6's first ruling. A quarter of its input's lines are blank, and each now runs
  the row's body, as DS3's do; live with the empty-content return put back measured at base.
- The regex CSV row is P4-33: the multiline pattern rightly left the scan plan.
- `win_sec_xml`: HEAD's engine over the live regex library recovers about half; the rest is the
  lax pass. The walk over every template's search notes, on each of the row's 60-template lines,
  is skipped where the pass noted none: about −4.4% against −6.6% live, measured in a variant
  that also worked out once which templates search, which is not built; the change as built is not
  re-measured. A second change, a pass with
  one template left searching searching to the content's end at once, measured about a point
  more, and was dropped when its check found it not neutral under the step budget (B5).
- `ausearch_dispatch` dispatches strict, not lax. Within a point and a half of the −5.6% accepted
  at §13.1; HEAD's engine over the live library leaves −5%, the hit-end bookkeeping accepted
  there. Neither the empty-content return nor the took-nothing bookkeeping moved it.
- `apache_httpd`: five candidates ruled out (the took-nothing bookkeeping, the empty-content
  return, the notes' walk, the rounds, the pass's allocations, the last of which restored base's
  allocation per operation but measured one point). What is left is taken to be the
  earliest-match pass itself: each line's five one-template levels ask at the cursor and then
  search, where HEAD searched once. Ruled 2026-12-20: accepted as that pass's cost, and recorded;
  the `Level` split design 55 proposes is where to look again.
- Not regressions of this phase: the inlining of `match()` and `regexMatch` is as at HEAD
  (LogCompilation), as are the allocation sites but the lax pass's.

**Built.** The skipped walk (`Level.laxMatch`, `foundNothing`), and design 55's C1 (B4):
`Level.dispatch`, `Level.stream` and `Level.offer` catch `MatchLimitException` and end the run with
a FATAL naming the level's mode, before an `AbortRun` the levels around pass on; `Run` catches
what a pattern outside any level throws. Caught around the level and not at each match, so the
matching methods are byte for byte as they were; the three entries grew by their handlers, 10
bytes each.

**Proof.** `TestRun` pins the step budget in the root level, a nested level, the default mode
under `ignore_errors`, a lax search past the cursor, a record level and a document's own
condition; the first three failed before the fix. Six mutants (the note's flag never set, the
notes not started as unsearched, each of the four catches removed) are each caught; the first
mistake of the build, the notes starting at zero, was caught by `TestBufferSize`. The skipped
walk changes no outcome, so no test can tell it apart; the existing lax tests, streamed against
whole at every buffer size, pin that. Not re-measured.

The Fable check (B5–B7) found the single searcher not neutral, the default mode misnamed and
the record level uncaught; all three are fixed as above. The gate: config 67,
engine 1903, format-json 58, format-parquet 90, format-xml 117, pipeline 453, regex 386, xmlbench
74, all passing; Checkstyle clean but for the old warnings and the file lengths (P4-7).

## 15. Phase 5, built (2026-12-20)

**R2-5.** A stream root's input is refused `any` and `classify` at compile, as a root that is
not a stream root is (W11), wherever the project hands it to an apply-templates
(`InputStreams`): the document's group 0, in the document and the templates it calls, whose match
is the document's; a name captured from it by group or by `select`; a slice of it; a parameter a
call hands one; inside any element or branch. A value `bytes` holds is in memory and goes free,
and a reader's events are records, never the input's bytes. The refusal names the template, says
where the dispatch came from, and offers `bytes` with a limit. `TestStreamRoot` pins each route,
the source's `any` and `classify` over group 0, strict, lax and lexer still allowed, the input
held by `bytes` dispatched by `any`, and a reader's events still dispatched by the source's
`classify`; the first refusals failed before the change, and a mutant of each rule (slice,
capture by select, calls, parameters, nesting) is caught. `TestConditions`' stream-root test
keeps its warning over the held input and pins the refusal beside it. The first build checked
the document's own body only; the review found the rest (P5-1).

**R2-6.** `buffer_size` below 4, the longest byte-order mark (UTF-32's; the engine reads UTF-8's
three bytes and UTF-16's two), is refused where the source is read (`SourceConfig.MIN_BUFFER_SIZE`),
so the window always holds a mark whole; the
clamps to 1 in `Run` and `Body` are gone. Q3 ruled 64; building it found the window's tests sweep
buffers from 2, and the owner amended it to 4. Three tests below 4 now start at 4: `TestLevel`'s
fixture, and two sweeps in `TestBufferSize` (P4-23's losers, which failed from 4, and P4-45's
`abcd` case, whose buffer 3 can no longer be asked). `TestProject` pins the refusal, and
`TestBufferSize` a UTF-8 mark seen at buffer 4 and up, streamed as whole. A DS3 `bufferSize`
below 4 is raised to it by the migration (P5-3). P4-45's sweep now reads `-abcd`, so a window of 4
still ends before the `d` (P5-4).

**R2-7.** `Run`'s whole-input read is one read and one dispatch (`InputWindow.readAll`), its
loop and the chunked reader that had no other caller deleted, and its javadoc no longer speaks
of chunked roots. A stream root's input, read whole for a run over it held whole, now has its
reader closed, as the input's is; it was left open.

**Q2 of design 55, the test it asked for first.** Searched once over ordinary text with no match
(`the quick brown fox...` lines), the tree engine ran out of its million steps at 256 KiB for
`\w+(?=:)` and `[a-z]+(?=\d{3}!)`, at 1 MiB for `\b(\w+) \1\b`, at 4 MiB for `(\w)\1x`, and at
the default buffer's 20 KB for `(?=.*\|)`; `(?<=,)\d+;`, `(?<!\\)\|`, `foo(?=bar)` and
`(?<=\s)ERROR\b` did not at 4 MiB. Ordinary patterns, linear in the region, run out on regions a
whole run, a record's content or a condition hands them. The probe was a throwaway test and is
deleted.

**Ruled 2026-12-20: a budget per start position, and one for the search that grows with the
region.** A budget per start alone was proposed first, and dropped before it was built: a search
whose every start reads to the region's end, `(?=.*\|)` over a long line or `TestRunLoop`'s
pinned tree, costs the square of the region and would have run for hours where it is now refused.
Both engines take their budget from `StepBudget`: each attempt a million steps, so one
catastrophic attempt stops in milliseconds; the search a million plus 256 a byte searched, so a
pattern costing a few steps a byte never runs out and a quadratic one stops in seconds over a
MiB. `TestStepBudget` pins each half on both engines: the lookahead over 1 MiB and the
backreference over 2 MiB run to the end, `(?=.*\|)` over 64 KiB is refused, and `(a+)+b\1`
before 1 MiB of other bytes is refused by its attempt's budget. Each of the three rules,
broken in turn, fails a test (per search only: 4; no cap for the search: 2; no cap per start: 2). A tree with the simulation behind it, an ambiguous pattern's, keeps one flat million for the
search, as before: the simulation answers what it gives up on, so giving up early costs only the
rerun (SB-1). The review's other findings are SB-2 to SB-7; SB-2 and SB-3 are open and older than
the change.

The Fable review (P5-1 to P5-8) found R2-5's first check incomplete, the DS3 migration
refusing small buffers, and three gaps in the tests; all are fixed as above. The gate: config 72,
engine 1914, format-json 58, format-parquet 90, format-xml 117, pipeline 453, regex 386, xmlbench
74, all passing; Checkstyle clean but for the old warnings and the file lengths (P4-7).


The step budget (design 55 Q2) and its review's fixes (SB-1 to SB-7) gate: config 72, engine
1914, format-json 58, format-parquet 90, format-xml 117, pipeline 453, regex 399, xmlbench 74,
all passing; Checkstyle clean but for the old warnings.

## 16. Phase 6, built (2026-12-20)

Most of §6 was written with the phases whose examples it needed: `docs/01`'s window section in
phase 3 (§12), the lax paragraph and `docs/03`'s lax row in phase 4 (§14). What was left, and what
phase 5 added:

- **`docs/01`, the window:** `buffer_size` is at least 4, which holds the longest byte-order mark.
- **`docs/01`, reading the input as a whole:** a stream root is handed its input a buffer at a
  time, so `any` and `classify` cannot dispatch it unless it is first held.
- **`docs/03`, any and classify are not for the input itself:** the same of a stream root,
  however it hands its input on, with two tested examples: `a-stream-root-dispatches-its-input-with-any`,
  refused, and `a-stream-root-holds-its-input-for-any`, the input held with `bytes` and a limit,
  which a streamed input is first copied for.
- **`docs/03`, a regex:** the step budget (design 55 Q2) in an author's terms, and the FATAL a
  pattern out of steps ends the run with, tested as `a-pattern-out-of-steps`.

`TestDocs` passes, 48 examples.

The Fable review of the docs found no claim false against the code, and these to fix, all fixed:

| Id | Finding | Outcome |
|---|---|---|
| D6-1 | The held example blamed `bytes` for the copy; any use of a captured input makes a stream root seek (`RootPlanner.readsOnce`), and `docs/01`'s list of "does more" left that out | fixed: the reason is the capture used, and `docs/01` lists it |
| D6-2 | "holds the longest byte-order mark" implied UTF-32's is read; a smaller size's refusal unsaid | fixed: "room for any byte-order mark", and a smaller one refused |
| D6-3 | One unwrapped line in `docs/01` | fixed |
| D6-4 | `docs/01` said a stream root's input is never held in memory | fixed: not unless the document asks for it |
| D6-5 | The budget's patterns left out `\G`, and did not say every other pattern is linear and cannot run out | fixed |
| D6-6 | "a FATAL naming the mode" is not so for a pattern outside a level; a condition's `matches` is budgeted too; `ignore_errors` does not silence it | fixed |
| D6-7 | "a million and 256 for each byte" reads as 1,000,256 a byte, in the docs and the engine's message | fixed in both: "and 256 more for each byte searched" |
| D6-8 | `bytes` unintroduced; "at most `limit` bytes" read as truncation | fixed: its form shown, and nothing read short, a FATAL past the limit |
| D6-9 | A reader's records may still be dispatched `any` or `classify`, unsaid | fixed, in both chapters |
| D6-10 | Outside the diff: `docs/README.md` named a design; it did not explain `text refused` or `run=stream`; `docs/02` wrote "byte order mark" | fixed |

`TestDocs` passes; regex, engine and pipeline suites pass after the message's rewording.
