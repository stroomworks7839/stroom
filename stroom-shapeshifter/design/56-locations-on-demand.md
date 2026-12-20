# 56. Locations on demand

Status (design 57, 2026-12-20): built (L2 §8, L3 §9, L1 with L5 §10, each its own step on
2026-12-20; L4 dropped) and current for how a location is placed; Q1 to Q3 ruled 2026-12-20 as
proposed, and Q4 after the probe. Not built: L2-F (`FilterRun` stays eager, §8), and Q2, ruled but
used by no step, so a message is still placed as it is said (§4). §2 and §3 describe the engine
before this design. Design 55 Q1 reopened D35's claim that a production run does not pay for
watching, and this is the design that question asked for; 55 Q1 is closed by design 57 §5.1 Q4 (an
instrument is a run parameter, the compiled graph the same watched or not).

## 1. The requirement

The owner's words (2026-12-20), as recorded in design 55 Q1:

- Source locations are mostly useful in design and edit: the editor, stepping.
- In production their only use is error reporting.
- Timings and every other measurement are for design and edit only.

So a production run should pay for a location only when something asks for one.

## 2. What production pays now

Stroom's parser never runs unwatched. `ShapeshifterReader` watches every run with
`InputLocations`, counts the input's lines through `LineIndex` as the run reads it, and places every
event it hands on (`LiveLocatingHandler`). `FilterRun` does the same. `LocatedRunBenchmark` (2026-12-20,
`benchmarks/2026-12-20-0923-6933e5c276-located.json`) measured each row against the same row
unwatched:

| Row | Instrument only | As the reader runs it |
|---|---|---|
| regex_lines | −4.5% | −29.6% |
| ausearch_dispatch | −10.7% | −22.2% |
| apache_httpd | +1.2% | −12.9% |
| win_sec (bimodal) | −5.6% | −4.8% |
| win_sec_xml | −1.7% | −7.4% |
| log_sessions | −2.8% | −10.0% |
| element_storm | +0.2% | −16.4% |

The engine's own benchmark runs `Instrument.NONE`, so it has never seen this cost.

## 3. Where the cost lies, by reading

Four places, in the order a run meets them. None is measured on its own yet (§5).

1. **The engine, watched.** With any instrument but `NONE`, `Level` makes the per-match calls
   (`onMatch`, `onOutput`, `stopTiming`), computing their arguments. The instrument-only column
   is this plus item 2.
2. **`InputLocations`' stack.** Each match allocates an `Open` and pushes it; each close pops
   until a `templateId.equals` and a match index agree. Per match, never per byte.
3. **`LineIndex`, counting.** Every byte the run reads passes through `first()`, one call and a
   character-class step per byte, and is copied into `held`, under a `synchronized` call per
   read. This is per byte of input, whether anything ever asks for a line.
4. **`LiveLocatingHandler`, placing.** Every event peeks the stack and sets the locator. The
   position is worked out once per match and kept with it, so the per-event cost is small; the
   per-match cost is one `synchronized` `locate`, which counts forward from the last place.

The gap between the two columns (up to 25 points on regex_lines) is items 3 and 4 and the
reader's own wrapping (the copy check, the run's services). The probe in §5 separates them.

## 4. Who reads a location in production

- **Messages.** Every message the run says is placed when it is said (`InputLocations.onMessage`).
  Rare; this is the use the owner names.
- **Stroom's `SplitFilter`**, which a usual pipeline puts after the parser, reads the locator once
  per record when `storeLocations` is on, its default. The stored locations feed `stroom:source()`
  and the line and column XSLT functions. That is a production reader of a location for every
  record, not only on error.
- **Nothing reads one per event.** Every event is placed today all the same.

Q1 asks whether the record locations `SplitFilter` stores count as needed in production.

## 5. The probe first

`LocatedRunBenchmark` now has five ways of running a row: `none`, `instrument`, `counted` (the
instrument bound to a line index counting the input as the run reads it, no event placed),
`located` (each event placed, as the reader does) and `reader` (the reader's own run). Their
differences are items 3, 4 and the reader's wrapping. The proposals in §6 are ordered by what it
shows; none is built before it runs (Q3).

**Run 2026-12-20** (`benchmarks/2026-12-20-1705-67260d5641-located-probe.json`, 5 forks, load
0.6), throughput against unwatched, each way including the one before it:

| Row | Unwatched (ops/s) | Instrument | Counted | Located | Reader |
|---|---|---|---|---|---|
| regex_lines | 309.2 ± 6.7 | −6.6% | −15.4% | −31.4% | −32.4% |
| ausearch_dispatch | 398.4 ± 27.5 | −9.1% | −17.4% | −19.3% | −19.1% |
| apache_httpd | 204.4 ± 2.4 | −0.9% | −9.0% | −14.5% | −14.3% |
| win_sec (bimodal) | 67.8 ± 4.9 | −6.4% | −4.4% | −1.0% | −4.0% |
| win_sec_xml | 97.8 ± 2.0 | +1.4% | −4.9% | −4.3% | −5.3% |
| log_sessions | 118.5 ± 5.3 | −0.2% | −6.6% | −9.1% | −11.2% |
| element_storm | 110.8 ± 4.3 | −1.8% | −2.1% | −13.6% | −12.2% |

What it shows, item by item (§3):

- **The reader's wrapping costs nothing**: `located` and `reader` agree within noise on every row.
- **Placing events (item 4) is the largest single cost** where matches are many and small:
  16 points on regex_lines, 11.5 on element_storm, 5.5 on apache_httpd. Reading the code again
  for why: the first event of each match calls `LineIndex.locate`, `synchronized`, which counts
  forward over the bytes since the last place, bytes the reading already counted once, and
  allocates a `Position`. Every match pays it, though nothing in these rows reads the locator.
- **Counting (item 3)** costs 6 to 9 points on the text rows (regex_lines 8.8, ausearch 8.3,
  apache 8.1, log_sessions 6.4, win_sec_xml 6.3), little on element_storm.
- **The instrument (items 1 and 2)** costs up to 9 points (ausearch 9.1, regex_lines 6.6) and
  nothing measurable on three rows.
- win_sec is bimodal (one fast fork of five in most ways) and says nothing either way.

So the order is L2, then L3, then L1 with L5. L4 is not proposed: with L2, a run asked nothing
locates nothing, and with L3 counting is cheap enough that reading a stored part twice to avoid
it would cost more than it saves.

## 6. Proposed, after the probe

Each is independent, and each is proposed only where the probe shows its item costs something.

- **L1. A stack without allocation.** `InputLocations` keeps the open matches as a `long` array
  of input offsets, indexed by depth, closed by frame id rather than by template id and match
  index. Item 2. (Built as three arrays side by side, frame, offset and position, indexed by how
  many matches are open rather than by the engine's depth: see §10.)
- **L2. A locator that places only when asked.** The locator holds the innermost open match;
  `getLineNumber` and `getColumnNumber` work out its position when called. A SAX locator is only
  valid during the call that hands it on, when that match is still open and its bytes still
  held, so the answer is the one placed eagerly now. Item 4: a run whose events nobody locates
  places nothing.
- **L3. Lines counted by newline, a span at a time.** The index counts lines with a scan for
  the newline byte over each span it is given, rather than a character step per byte, and counts
  a column only over what follows a span's last newline. Where the run's offsets are in UTF-8 or
  a single-byte encoding, a newline is one byte and nothing else; the index's existing character
  steps remain for the encodings where it is not. Item 3, for every run. (Proposed first as
  columns worked out only when asked, from the line's start; built eagerly over the tail instead,
  since a line's start is not always held: see §9.)
- **L4, not proposed after the probe (above). Nothing counted over a source that seeks until asked.** A stored part, which is what
  Stroom usually hands a parser, can be read again. The index already reads such a source itself
  for an offset ahead of the run; it could count nothing as the run reads, and read and count
  from its last checkpoint when first asked. A run nobody asks counts nothing; a run asked once
  per record reads its input twice, which the probe would have to show is cheaper than counting
  it once. Item 3, for stored parts.
- **L5. An instrument that only locates.** An instrument could say it wants matches' offsets and
  nothing else, as `traces()` already says it wants everything, and the engine skip the rest of
  the per-match calls. Item 1, if the probe shows it is more than noise.

## 7. Questions for the owner

| Id | Question | Proposed |
|---|---|---|
| Q1 | `SplitFilter` stores a location for every record by default (at each record's end and at each element above the split depth), and `stroom:source()` and the line and column functions read them. Must a production run keep giving exact record locations? | Yes, exact: authors use them in production XSLT. L2 then makes "only when asked" mean about once per record, not per event. **Ruled 2026-12-20, as proposed.** |
| Q2 | May a message's position be worked out after the run, from a source that seeks, rather than as it is said? | Yes, where the source seeks; as said, where it does not. **Ruled 2026-12-20, as proposed.** |
| Q3 | Run the probe: `LocatedRunBenchmark` with all five ways, 35 rows of 5 forks, about 30 minutes on the shared box. | Yes, in a quiet slot. **Ruled 2026-12-20, as proposed.** |
| Q4 | After the probe (§5): build L2, then L3, then L1 with L5, each its own step with its own review and a rerun of these rows; drop L4. | **Ruled 2026-12-20, as proposed.** |

## 8. L2, built (2026-12-20)

`ShapeshifterReader` hands downstream an `AskedLocator`, which places the innermost running match
when `getLineNumber` or `getColumnNumber` is called, and not before, and hands it on itself, before
the run (see below). One locator serves every parse of a reader, attached to
each run as it is made and detached when the run is over, when it answers nothing (-1) and lets go
of the run: Stroom's XSLT filter keeps the first locator it is handed and never takes another, so
it was reading the first part's locator on every later part of a stream, frozen at its last place;
it now reads the run in hand.

`FilterRun` stays eager. Its worker places each event and the pipeline's thread delivers it, after
the match may have closed and the line index forgotten its bytes, so the filter element still pays
item 4 in full; making it lazy would carry the match's offset in each queued event and hold the
index's floor at the oldest undelivered one, a design of its own (L2-F). `LiveLocator` moved into
`FilterRun`, its only user.

**No handler between the run and the locator.** The first rerun (below) left `located`, nothing
asked, about 7 points behind `counted` on regex_lines: `LiveLocatingHandler`, kept only to hand the
locator on before the first event, was a second interface call on every event. It is deleted;
the reader hands its locator to the document's handler itself, before the run, and hands that
handler to the run.

`LocatedRunBenchmark` gained a sixth way, `asked`: the locator asked for a line and column at the
end of every element two deep, as Stroom's splitting asks at a split depth of one; `reader` now
asks the same way. `located` asks nothing.

Proved by `TestShapeshifterReader`: the locator places a match once however many times it is
asked, one nobody asks about never, and an enclosing
match first asked about after an inner one closed is placed then, at its own start; over an input
longer than the index's checkpoint spacing, so that it forgets as it goes, a record asked about only
at its end is placed at its own line, as when every event is asked; every parse is handed the same
locator, which answers -1 once the parse is over; a detached locator asks its run nothing. The
existing tests that read the locator on every element pass unchanged.

The Fable review found no way an answer asked in the call differs from the eager one, and these:

| Id | Finding | Outcome |
|---|---|---|
| L2-1 | A locator kept past its parse, as Stroom's XSLT filter keeps the first, would answer for a finished run and hold its index and messages for the pipeline's life | fixed: one locator a reader, attached per run and detached after |
| L2-2 | `located` and `reader` asked nothing, so the rerun would show only the best case; the ruled production case (Q1) had no row; stale "three ways" text | fixed: `asked`, and `reader` asks; the text corrected |
| L2-3 | Tests: the hand-on unasserted; the order only lazy produces untested; no run long enough to forget; no ask after the parse | fixed, as above. Removing the reader's `detach` fails no test: after a run no match is left open, so the answer is -1 either way; the detach is for letting go, and the detached locator's own behaviour is tested |
| L2-4 | The new tests sat after the test class's record | fixed |
| L2-5 | Nits: a line re-wrapped past 100 columns; `locate`/`located` named for what they no longer do; `LiveLocator` in the reader though only the filter uses it | fixed |
| L2-F | `FilterRun` cannot be lazy this way | recorded above, not built |
| L2-6 | Seen in passing, older, unconfirmed: an eater's entry at the top level is never popped and would pin the line index's floor; an unlocatable outermost match makes `forget` use the read position | checked with L1 (§10): the eater half is not real, an eater opens no frame; the unlocatable half is, and is fixed (L1-1) |

The gate: pipeline suite passing; Checkstyle clean but for the old warnings.

**The reruns** (5 forks each, load under 0.7), throughput against unwatched in the same run:

| Row | Before (probe): reader, asking nothing | L2: reader, asking each record | L2 without the wrapper: counted | located | asked | reader |
|---|---|---|---|---|---|---|
| regex_lines | −32.4% | −23.5% | −16.5% | −16.0% | −21.9% | −20.6% |
| ausearch_dispatch | −19.1% | −20.7% | −17.1% | −16.5% | −16.1% | −14.9% |
| apache_httpd | −14.3% | −8.8% | −11.1% | −7.9% | −9.7% | −9.2% |
| win_sec (bimodal) | −4.0% | −4.1% | −12.5% | −13.0% | −12.2% | −12.5% |
| win_sec_xml | −5.3% | −3.9% | −4.0% | −4.0% | −4.6% | −2.9% |
| log_sessions | −11.2% | −6.2% | −3.8% | −3.0% | −6.4% | −3.4% |
| element_storm | −12.2% | −14.4% | −3.7% | −6.7% | −11.8% | −11.2% |

(`benchmarks/2026-12-20-1741-67260d5641-located-l2.json`, `…-1815-…-located-l2b.json`; win_sec's
unwatched row had one fast fork of five in the last run, 71.0 ± 6.8, and says nothing.)

- Without the wrapper, `located` is `counted` within noise: a run nobody asks pays nothing to place.
- Asking at every record, as production's splitting does, costs 5 to 8 points where records are
  small and many (regex_lines, element_storm) and nothing measurable elsewhere.
- The parser's run as production makes it, asked at every record, went from 32 to 21 points below
  unwatched on regex_lines, 14 to 9 on apache_httpd, 11 to 3 on log_sessions; element_storm, a
  match a record, is where it was.
- What is left is mostly counting and the instrument: `counted` is 16 to 17 points below unwatched
  on regex_lines and ausearch_dispatch, which is L3's and L1's work.

The wrapper's removal had its own Fable review: nothing inside the run sets a locator, so the
wrapper's swallowing of one guarded nothing; the locator still reaches the handler before
`startDocument`, on a run not made too; Stroom's elements given the same locator on each part
keep or overwrite the same object. Its findings were stale wording, all fixed: the reader's class
and `parseLive` javadoc and a comment in `InputLocations` still said every event is placed as it is
made; this section's first paragraph and design 55's `pipeline.locate` row named the deleted
handler. `theLocatorAnswersNothingOnceTheParseIsOver` now pins the locator handed on before each
`startDocument`. The gate: pipeline suite passing; Checkstyle clean but for the old warnings.

## 9. L3, built (2026-12-20)

`LineIndex` counts a span at a time. `Characters` has a `span`, a byte at a time by default, which
`Utf8` and `Bytes` override: one pass counting the newlines, then the characters of what follows
the last of them, the only ones that move a column. The run's reads are counted a span at a time
between checkpoints (`firstRead`): a byte at a time over the input's first four bytes, where a mark
is looked for, and from each checkpoint's step to the first place a count can start, where one is
made. `locate`'s counting on from a checkpoint or the last place counts a span too. `Decoded`,
for a stream root over a charset of more than one byte a character, keeps the byte at a time.

A column is still counted as the input is read, over each span's tail, not worked out from the
line's start when asked, as §6 first proposed: a line's start is not always held. An input with no
newline (one line of JSON, say) is therefore passed over twice in a span, once for newlines and
once for characters.

**Rerun** (`benchmarks/2026-12-20-1921-67260d5641-located-l3.json`, 5 forks, load under 0.7),
against unwatched in the same run, after L2 (§8's last run) and now:

| Row | counted | asked | reader |
|---|---|---|---|
| regex_lines | −16.5% → −8.5% | −21.9% → −15.4% | −20.6% → −16.9% |
| ausearch_dispatch | −17.1% → −11.7% | −16.1% → −16.5% | −14.9% → −14.0% |
| apache_httpd | −11.1% → −3.9% | −9.7% → −5.7% | −9.2% → −5.5% |
| win_sec (bimodal) | −12.5% → +1.9% | −12.2% → −7.0% | −12.5% → −6.4% |
| win_sec_xml | −4.0% → −2.4% | −4.6% → −2.2% | −2.9% → −4.4% |
| log_sessions | −3.8% → −1.0% | −6.4% → −5.0% | −3.4% → −2.5% |
| element_storm | −3.7% → −2.9% | −11.8% → −7.4% | −11.2% → −8.0% |

Counting halved on the text rows (regex_lines 16.5 to 8.5 points, apache_httpd 11.1 to 3.9). The
parser's run as production makes it, asked at every record, is now 17 points below unwatched on
regex_lines (32 before L2), 14 on ausearch_dispatch (19), 5.5 on apache_httpd (14), 8 on
element_storm (12). What is left on ausearch_dispatch is mostly the instrument (L1, L5); on
regex_lines, about 7 points are the asking itself, a `synchronized` `locate`, a `Position` and a
count from the last place for each record, worth looking at with L1.

Proved by `TestLineIndex.anInputCountedASpanAtATimeIsPlacedAsAByteAtATime`: eight seeded inputs
longer than two checkpoint spacings, of short lines and lines longer than a spacing, of one- to
four-byte characters, some opening with a mark, read once in order in reads of random sizes or
from a source that seeks, read a third of the way by the run and the rest by the index, placed in
order, out of order and again, against a count by hand. Breaking UTF-8's column, the single-byte
column or the line count fails it (5, 2 and 17 of the class's tests).

The Fable review found the counting equivalent on every path (the mark, checkpoints, `Decoded`'s
state, the transcoded and seeking paths, the cursor) and these:

| Id | Finding | Outcome |
|---|---|---|
| L3-1 | A test comment left above the new test, away from its helper | fixed |
| L3-2 | The random test covered only a forward source, no mark | fixed: a source that seeks and inputs opening with a mark; the transcoded and decoded paths stay covered by their fixed tests |
| L3-3 | The mark is now looked for only over the first four bytes, an unstated limit a longer mark would break silently | fixed: the index refuses a mark longer than it looks at |
| L3-4 | §6 said columns are worked out when asked; they are counted over each span's tail | fixed: §6 and above |
| L3-5 | Two `step`s, one moving the offset and one not | fixed: a comment where it matters |

The gate: pipeline suite passing; Checkstyle clean but for the old warnings.

## 10. L1 and L5, built (2026-12-20)

**L5.** `Instrument.reportsAttempts()`, true by default, says whether an instrument is told of
each template tried. A `Level` keeps the instrument it times attempts with: the run's instrument,
or `Instrument.NONE` where it answers false, so every `startTiming` and `stopTiming` site makes the
call an unwatched run makes. `InputLocations` answers false. The editor's trace and every other
instrument keep the default and are told as before. The unwatched run is unchanged in shape: one
field read at each site where there was one, and the sites' receivers narrow from three types to
two.

**L1.** `InputLocations` keeps its open matches in three arrays side by side, the frame, where in
the input it began, and, once asked, its line and column, `open` of them, grown with the nesting
and never with the stream. `onOutput` closes by frame id, and closing a frame closes any opened
within it; a frame not open closes nothing, where a close that matched nothing used to empty the
stack. In a run that carries on, matches and outputs pair strictly in order (every exception
between them ends the run), so both are defensive. Opening a match allocates nothing.

**Rerun** (`benchmarks/2026-12-20-1957-c1350d8703-located-l1.json`, 5 forks, load under 0.7),
against unwatched in the same run; `instrument` before is the probe (§5), the rest after L3 (§9):

| Row | instrument | counted | asked | reader |
|---|---|---|---|---|
| regex_lines | −6.6% → −1.3% | −8.5% → −8.9% | −15.4% → −12.8% | −16.9% → −14.8% |
| ausearch_dispatch | −9.1% → −5.1% | −11.7% → −12.3% | −16.5% → −11.9% | −14.0% → −9.1% |
| apache_httpd | −0.9% → +0.3% | −3.9% → −1.7% | −5.7% → −0.7% | −5.5% → −1.5% |
| win_sec (bimodal) | −6.4% → +4.9% | +1.9% → +3.7% | −7.0% → −1.3% | −6.4% → +4.0% |
| win_sec_xml | +1.4% → −1.0% | −2.4% → +0.0% | −2.2% → −1.1% | −4.4% → −0.5% |
| log_sessions | −0.2% → −1.0% | −1.0% → −0.6% | −5.0% → −2.2% | −2.5% → −1.8% |
| element_storm | −1.8% → +0.0% | −2.9% → −3.3% | −7.4% → −8.7% | −8.0% → −8.2% |

The instrument alone is now within noise but on ausearch_dispatch (5 points, from 9), its most
nested row. `counted` does not move, as expected: it is the line index's own work, which L1 and L5
do not touch. The parser's run as production makes it (`reader`) is now 15 points below unwatched
on regex_lines (32 before this design), 9 on ausearch_dispatch (19), 1.5 on apache_httpd (14),
8 on element_storm (12), within noise on the Windows and session rows. What is left on regex_lines
is the counting (9) and the asking (4 to 6): a `synchronized` `locate`, a `Position` and a count
from the last place for each record. On element_storm it is the asking, at every element.

The Fable review found every attempt routed, the timing token used for nothing else, the pairing
of matches and outputs strict, `forget`'s floor as before, the arrays reset on reopen, and the
threads as before (`FilterRun`'s worker does all the instrument's work). It found:

| Id | Finding | Outcome |
|---|---|---|
| L1-1 | Older (L2-6): a record a reader cannot place, among records it can (an XML record whose start `Utf8Reader` cannot answer), closing at the top level forgot up to the read position; over an input read once, the records after it that began behind that checkpoint were placed at −1 | fixed: a match with no place forgets nothing; `InputLocationsTest.aRecordWithNoPlaceForgetsNothing`, failing before |
| L1-2 | `Instrument`'s timing javadoc did not say an instrument that reports no attempts is never called | fixed |
| L1-3 | §6's L1 said one array indexed by depth | fixed: a note there |
| L1-4 | Nothing pinned `InputLocations` asking for no attempts; the engine test exercises one root path | the first fixed (`reportsNoAttempts`); the second stands, the single `stopTiming` site being covered and a missed `startTiming` site harmless |
| L1-5 | A stray blank line in the test class | fixed |

The gate: engine and pipeline suites passing; Checkstyle clean but for the old warnings.
