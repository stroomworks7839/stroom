# Design 53 — Checking the branch: every ruling ledgered, every feature documented, the readers finished

Status (design 57, 2026-12-20): partly built; the ledger (§7) and slices 1 to 3 (§8 to §10) are
done, their chapters in `docs/`; slices 4 and 5 (§4) and §5 are not started, designs 54 (54 §9 Q6),
55 and 56 having come between. Amended by design 54: W1 by 54 §9 Q1, W6 by 54 §9 Q5, W7 by 54 §12,
W12 by 54 §5.2 and §12, and the zero-advance error of §10.1 S3-1 by 54 §14.2; W11 stands. By
design 57 §5.1 Q2 and Q3 the ledger of §3 is to be carried past design 52.

*Proposed 2026-12-17, from the owner's request after design 52's G3b: before the benchmark,
check that Shapeshifter is correctly designed and correctly working across everything the
`native_parsers` branch built, chiefly streaming, the native reader functions, and templates'
matches and conditions over event streams; double-check every ruling made while building them;
and write the docs that describe what Shapeshifter can do, using the writing as part of the
review. The same day the owner ruled R1 to R3 (§6), each as proposed, and named the readers still to
build, Avro and protobuf (R5); R4, where the benchmark sits, is proposed and not objected to.*

---

## 1. Why now

Forty-six design notes record what was decided and when, each as a change to what came before.
None of them says what is true now, and nothing describes the feature set to the person writing
a configuration. The README is a developer's status page. Rulings have been amended and
replaced as the model moved (design 51 removed guards, renamed `where` to `conditions`, made a
reader a call); a ruling's old spelling can survive in code, in the editor's help or in a test
long after the ruling changed, and nothing today would find it.

The benchmark measures whatever is there. It should measure something checked.

## 2. Two instruments, used together

**Docs review the design.** Writing a chapter that says what a feature does shows whether it is
coherent and explicable. A feature awkward to explain, two features that overlap, a rule with
an exception nobody ruled: each appears as a sentence that will not write.

**The ledger and the tests review the code.** A chapter does not show that the code does what it
says. So every chapter carries the rulings it rests on, each with the test that proves it, and
every example in a chapter is run as a test.

Neither alone is enough; together they check the design against the code in both directions.

## 3. The ledger

*Ruled 2026-12-20 (design 57 §5.1 Q2, Q3 and Q14), not yet built: the ledger to be carried past design 52, with rows for the rulings of designs 53 to 56 and a current-model index at its head; ruling ids are cited with their design (`54/Q1`, `53/W6`) from now on.*

One table of every ruling the branch's features rest on: design 00's decisions D1 to D58, and
the rulings of designs 09 to 52, whether set out in a rulings table or settled in prose. Ruling
ids repeat between designs (X1 and S1 each appear in more than one), so each is named in full by
its design: `00/D37`, `51/M4`, `52/X2`.

Each row records:

| Column | What it holds |
|---|---|
| Ruling | its full id and the design's section |
| Says | the ruling, in a line |
| Status | **holds**, **amended** by which, **replaced** by which, or **withdrawn** |
| Built | the commit, or *not built* (and whether it was meant to be) |
| Proved by | the test, or tests, that fail if the ruling is broken |
| Slice | which of §4's slices checks it |

A ruling with no test is a finding before any review begins. A replaced ruling is checked for
survivors: its old spelling in code, comments, the editor's help, the corpus or tests.

The ledger is built by extraction in parallel (R2), one agent per group of designs, and every
table is checked by hand against its designs before it is merged.

| Group | Designs |
|---|---|
| L1 decisions | 00 (D1 to D58), and the regex module's own design notes where a D points to them |
| L2 streaming and encodings | 19 to 24, 32, 34, 39 |
| L3 the engine's model | 09 to 11, 16, 17, 25 to 31, 33, 35, 37, 38 |
| L4 native readers | 40 to 42, 50 |
| L5 the model simplified | 51 |
| L6 XSLT | 13 to 15, 52 |
| L7 the editor and authoring | 18, 36, 43 to 49 |

## 4. The slices

Each slice is a docs chapter, its ledger rows, a correctness review and the fixes, gated and
committed like design 52's steps. The slices go in the order each depends on the last.

| Slice | Area | Starts from |
|---|---|---|
| 1 | **Streaming, input and output.** The window over the input and its refills (DS3's contract), output that leaves as it is made, input that can be read again (M1, M6), a second read starting from the beginning (M4), stored parts, encodings settled first, the sparse line index (M23). | 23, 24, 32, 51 phases 1 and 2 |
| 2 | **Native readers as functions.** JSON, XML and Parquet calls; a reader decoding only the paths its templates read (M15); a reader's events as a value; `for-each` over them; reading twice. And a second chapter, **writing a reader**, for developers: what a `RecordFormat` must do and may import. | 42, 50, 51 phase 3 |
| 3 | **Matches and conditions over event streams.** Byte patterns, `path`, `value`; `conditions`; dispatch strategies and modes; the parent's count; the warning under `any`. | 51 phase 4, 52 |
| 4 | **What a body can do.** References, `get`, `find`, `children`, copying, ancestors' values carried in variables. | 30, 35, 52 G1 to G3, 51 §6.6 |
| 5 | **Output and the editor.** Emitters and SAX output, and what the editor offers, says and refuses. | 20, 24, 43, 47 to 49, 51 phase 5 |

Within a slice:

1. **The chapter is written from the code, not from the designs.** Written from the designs it
   would repeat them; written from the code, a gap between design and code is a sentence that
   cannot be written truthfully.
2. **Every example runs.** A test reads each chapter, runs each example's configuration over its
   input and compares the output, as `TestXsltScenarios` runs the XSLT scenarios. An example that
   fails is a bug in the code or in the docs.
3. **The slice's ledger rows are checked**, a replaced ruling for its survivors.
4. **The code is reviewed independently**: the reviewer is given the code and the chapter, not
   the conclusions. The line that carries each ruling is mutated, and a test must fail.
5. **Findings are fixed in the slice**; a question of design is set out with a recommendation
   and waits for a ruling, as design 52's did.

Slice 1's review looks in particular for what the newer features hold and whether each is
bounded: the reader's stack of open nodes, records picked by path, copies, and since G3b an
element's order of children; and for any path on which a large input could be held whole. It
also checks that D37 holds: the regex library is handed a window and never asks for more, and
no feature built since lets a match wait on input not yet read (an end-anchored pattern read at
the window's edge is the case).

## 5. After the slices

1. **The concept budget recounted** (design 48), from the docs, which are by then the true list.
2. **The evening benchmark** of design 51 §11.6, against the base design 51 started from, when
   the owner asks for it.
3. **Design 50's phase 6 asked again**, as design 51 §8 says.
4. **Avro and protobuf** (R5), each built from the *writing a reader* chapter and nothing else.
   A reader that needs a change outside its own module finds a hole in the contract; finding it
   against a contract just written down is cheaper than finding it spread across three designs.
   Each joins the docs and the ledger as it is built, and the benchmark gains rows for each.

## 6. Rulings, 2026-12-17 (R4 proposed)

| # | Question | Ruling |
|---|---|---|
| R1 | Where do the docs live, and for whom? | **A reference for configuration authors, as markdown in `stroom-shapeshifter/docs/`**, beside the code so a test can run its examples, with a *writing a reader* chapter for developers. It can move to Stroom's documentation at release. |
| R2 | How is the ledger built? | **By extraction in parallel**, one agent per group of designs (§3), each table checked by hand. |
| R3 | Is output and the editor in this pass? | **Yes**, slice 5, before the benchmark, so the docs cover the whole feature set. |
| R4 | Where does the benchmark sit? | **After the slices and before the new readers**, so the comparison with design 51's base is clean; the new readers have nothing there to compare with. |
| R5 | Which readers are still to build? | **Avro and protobuf**, as design 42's phase 4 and design 50's S8 planned, after the benchmark. |

## 7. The ledger, built 2026-12-17

The ledger is [53-rulings-ledger.md](53-rulings-ledger.md): 812 rulings from designs 00 to 52,
far more than the eighty first guessed, because the earlier designs settle most of their questions
in prose and design 18 and the editor's designs settle many small ones. By status: 590 hold, 131
are amended, 63 replaced, 14 withdrawn and 14 unclear. By slice: streaming 101, readers 78,
matches 119, bodies 118, output and the editor 229, the regex library 57, the rest 110.

It is extraction, not yet checked. A spot check found *Proved by* wrong in both directions: 52/X2
(`find`) and 50/S16 (`minus`) are marked as having no test, and have them; elsewhere a test is
named because it touches the area, not because it would fail. So each slice checks its own rows
before relying on them, and the counts below are leads:

- **131 rulings built and holding with no test found**, 65 of them the editor's. The editor's
  agent searched the client's unit tests, not the workbench stories, so most of those will be
  found there.
- **70 places where a replaced or amended ruling's old wording survives**: streaming 11, readers
  4, matches 8, bodies 11, output and the editor 27, the rest 9. Three checked by hand are real:
  - the declaration form's type help still says *stream is a window onto bytes, held unread*,
    though the type is spelt `bytes` (50/S2, replaced by 51/M5);
  - `Conditions`' javadoc says conditions read *the variables and parameters in scope*, though a
    template's own are not bound yet (51/M9, §11.4 4a);
  - the settings' help for *Max sequence entries* says *per declaration*, where 16/R5 counts run-wide.
- **14 unclear**: questions flagged for a ruling and never ruled, among them 37 §5's run-lifetime
  compaction of slices, flagged as a departure from a ruling (slice 1's retention review), and
  23's run ending when nothing matches a full window with input unread.
- **14 ruled to be built later**, still unbuilt, as meant: 52/X3 (unions), 52/X6 (cost per
  scenario), 50/S15 (markers), 00/D6 (`encode` to a charset), and ten of the editor's.

Each agent recorded what it could not cover at the ledger's end; designs 16, 17, 18, 27, 29, 30,
35, 37, 44 and the regex module's notes were scanned for ruling words rather than read line by line,
so a prose ruling without one may be missing. Each slice reads its own designs in full.

## 8. Slice 1, streaming: what it found

*Done: steps 1a to 1f are built (§8.6 to §8.9). Opened 2026-12-17.* The chapter is [docs/01-input-and-streaming.md](../docs/01-input-and-streaming.md).
`TestDocs` (pipeline module) runs each example through Stroom's parser element twice, over an
input read in order (given a temporary directory to copy into) and over a stored part that seeks,
its messages taken through Stroom's own `ErrorHandlerAdaptor`, so an example shows what an author
sees in Stroom. Running the engine directly was tried first and was wrong: it skips the parser
element's encoding settlement and its copy for a project that seeks. An example marked `fault=`
shows what should happen and must fail until it does.

The 101 rows were checked by three agents reading each ruling, its code and its test; an
independent reviewer read the streaming code against the chapter. 93 rows' code agrees with the
ruling, 2 partly, 6 have no code to agree; 6 statuses were corrected (23/Ph2-parity and
37/§5-compaction are open questions, not unclear; 15/§closing-b is amended by 23 §5.1; 00/D33-c,
50/Q-T2 and 22/Ph3 hold). 81 rows have a proving test with a mutation proposed for it, not yet run.

### 8.1 Faults

| # | Fault | Found by |
|---|---|---|
| S1-1 | *Ruled the rule, not a fault (W1).* **A record exactly `buffer_size` long is FATAL when more input follows**, though complete. The match ends at the edge of a full window, and the run cannot tell a match that ended there from one the edge cut short, so it probes, finds more input, and refuses. | review; example `a-record-that-fills-the-window-then-more` |
| S1-2 | *Ruled the author's to avoid by the window's size (W1), and documented.* **A match short of the window's edge is accepted where the pattern stopped only because the window ended**: an optional, repeated or alternative part the next bytes would continue. Whether a record parses then depends on where the window falls, against E13 and 51 step 4a's "output does not depend on buffer size", which also holds only partly (a refused match filling a full window is not judged again). S1-1 and S1-2 have one cause: the matchers do not say whether they looked past the last byte they were given (Java's `hitEnd`). | review, 51/§11.4-4a-7's row; example `a-match-the-window-cuts-short` *Superseded by design 54 §5.2 and §9 Q1 (2026-12-18): a pass the window's end decided is provisional and is run again after a refill, so such a match is not accepted; the matchers report `hitEnd()`.* |
| S1-3 | **Every run in Stroom is a watched run.** `ShapeshifterReader` hands the run `InputLocations` as its instrument, and a run with any instrument opens the watched window, which allocates a new array at every refill and makes groups slices of it: a value kept in a collection holds a whole window. Memory is then bounded by `max_sequence_entries` × `buffer_size`, not by either alone; and the benchmarks, which run unwatched, measure a path Stroom does not take. Joins 37/§5-compaction, open since design 37. | review; code read |
| S1-4 | *Not reproduced (1f).* **Over an input read in order, the line index holds every byte from the outermost open match on**: a stream root whose one match spans the input makes it hold the input whole. Sampled at every event of a real run over 4 MiB, a text root and a JSON stream root each hold under two spacings: the document's own match is not held open. `TestLineIndex.aRunOverAnInputReadOnceHoldsNoMoreThanAWindowAndASpacing` pins it. | review |
| S1-5 | *Accepted and documented (W5).* **Over a stored part, the line index keeps a checkpoint every 256 KiB for the whole input**: 24 bytes each, about 100 MB for a terabyte. Bounded per input, not by the window. | review |
| S1-6 | *Not reproduced (1f).* **The encoding sniff sees what one read returns**, about 100 bytes under Stroom's processor (its preview), not the 8 KiB window the sniffer is built for. The preview stream cannot be marked, so the parser buffers it, and `BufferedInputStream` reads on while the stream under it has bytes available: a byte at offset 303 is seen. A producer with nothing available is not waited for, as 32/Ph3-a ruled. `TestShapeshifterReader.theSniffSeesPastStroomsPreview` and `TestCompiledProjects.theSniffDoesNotWaitForMoreThanIsThere` pin both. | review |
| S1-7 | **Engine messages reach Stroom with no line or column.** D10 required them; design 21 said unlocated messages stop being acceptable at its phase 3. Events are located; messages are not, and come after all the events. The ledger's "holds" was wrong. | chapter; 00/D10-b's row |
| S1-8 | **Under `auto`, input that is not UTF-8 is read as UTF-8 without a word, and its bytes reach the output as U+FFFD.** 32 §6 ruled the UTF-8 fallback; the sniffer reports that it guessed and the parser element ignores it; D38's licensed deviation lets a scan match the bytes, and the output replaces them. D38 says bytes treated as characters they are not must only ever be an explicit, logged step. | chapter |
| S1-9 | **After a FATAL the parser element leaves the document unfinished**: no `endDocument`, open elements unclosed. Stroom's error receivers record a FATAL and carry on, so the next element is handed half a document. | chapter |

### 8.2 Questions for a ruling

*The first two ruled in §8.9 (W6, W7); the third is slice 5's.*

- 23/Ph2-parity: under strict dispatch, content no template matches stops the run's reading, and
  under `ignore_errors` the rest of the input is dropped without a word. DS3 does the same; it was
  never ruled, and nothing tests the full-window case.
- The unmatched-content message for a full window does not mention `buffer_size`, the likeliest
  cause.
- A project written by hand needs a UUID for every template (slice 5).

### 8.3 Tests missing (from the rows)

*Added in 1f, all but 15/Dec1 (§8.9).*

50/S10 (a read with no limit is refused), 50/S18 (a negative `from`), 52/§10.9-c (copying through
holds nothing passed over), 52/§10.10-a (a string no UTF-8 holds, passed over under skip), 22/I5
(the filter shares the parser's pool and name pattern), 22/§3-doc (several documents through the
filter), 23/§5.3 (the element's choice of byte stream or reader), 19/Ph0-b (a raw template's
non-ASCII delimiter), 23/Ph1-lines (the line index bounded in a real run), 32/Ph3-a (the sniff
does not block), 23/Ph2-parity, and 15/Dec1 (an encoding the runtime lacks, which needs a seam).

### 8.4 Wording that outlived its ruling

Fixed: `EncodingSniffer`'s javadoc ("nothing uses this yet", §6 "open"), `SourceConfig`'s
`encoding`, the editor's help for *Max sequence entries* (per declaration; it is run-wide), the
pipeline module's README (run to a buffer and parse it). Still to fix: `InputLocations`' javadoc
(the post-run resolver), `SaxEventSink`'s parse-and-forward comment, `TestStreamedInput`'s held
output comment, `TestJsonFormat`/`TestXmlFormat`'s `aStreamNotOverMemoryIsReadWhole`, and the
declaration form's help (`stream`, now `bytes`; slice 2).

### 8.5 Rulings, 2026-12-17

| # | Question | Ruling |
|---|---|---|
| W1 | S1-1 and S1-2: how is a match the window cut short dealt with? | **By the window's size, as DS3 does; the regex library is not changed.** A match must be smaller than the window: one that fills it with input after it is an error, as now, though the record be whole (S1-1 is the rule, not a fault). A pattern stopped by the window's edge (S1-2) is the author's to avoid by a `buffer_size` well above the largest record; the docs say so, and show it. *Amended 2026-12-18 by W12:* the advice did not hold, since the window refilled only when a match reached its edge; it now refills below half full, as DS3's does, so a record up to half the buffer is matched whole wherever it falls. *Amended by design 54 §4.1 and §9 Q1 (2026-12-18): the regex library gains a reporting-only `ByteMatcher.hitEnd()`, matching unchanged; S1-2 is no longer the author's to avoid (54 §5.2: a provisional pass is run again), and a record fits when the window holds it and one byte more where input follows (54 §12). S1-1 stands.* |
| W2 | S1-8: `auto` over input that is not UTF-8? | **Warn once**: where the sniff falls back to UTF-8 over bytes that are not UTF-8, one WARNING names the first such offset and says to declare the encoding. The output is unchanged. |
| W3 | S1-7 and S1-9: unlocated messages, and a FATAL's unfinished document? | **Fix both.** Each engine message carries the input position it was raised at, shown in Stroom as a line and column (D10). After a FATAL the parser element closes what is open and ends the document; the FATAL still says the run stopped. |
| W4 | S1-3: every Stroom run is watched? | **Fixed in slice 1**: an instrument that needs only positions (Stroom's line tracking) is told apart from one that needs slices (the editor's trace), so a run in Stroom copies its groups as the benchmarks' runs do. *Amended after review, 2026-12-17:* positions need slices where a project hands on a group of a match, so only such projects keep the sliced window in Stroom; trace-only work stays off for every Stroom run. |

### 8.6 Slice 1's steps

| Step | What | Gate |
|---|---|---|
| 1a | `TestDocs`, `StoredPart`, the chapter, and the wording fixed so far (§8.4) | the chapter's examples over both inputs; the module gates |
| 1b | W4: a run in Stroom is not watched; S1-3's retention pinned by a test | a set of captured values over many windows holds no window arrays; the docs unchanged |
| 1c | W3, the document ended after a FATAL | the chapter's full-window example ends its document |
| 1d | W3, messages located | the chapter's messages carry line and column |
| 1e | W2, the warning under `auto` | an example of Latin-1 under `auto` |
| 1f | S1-4 to S1-6 reproduced and ruled on or fixed; §8.2's questions; §8.3's tests; §8.4's remaining wording; the 81 mutations run | the full gate, stories, mutations |

### 8.7 Steps 1b to 1e, as built

- **1b, W4.** `Instrument.traces()` says whether an instrument traces what a run holds; only
  `TraceRecorder` does. `Run.keepsWindow` and `Level`'s `traced` ask it rather than whether the run
  is watched at all, so `InputLocations`, which wants only where matches lie, no longer makes a run
  in Stroom keep window slices, report groups or place captures. Pinned by `TestRun`'s
  `onlyATracedRunKeepsItsWindow` and `TestInstrument`'s untraced recorder; a mutant counting any
  instrument as tracing (the old rule) is caught.
- **1c, W3.** `SaxEventSink.end()` closes an open attribute and each open element, starts the
  document where nothing was written, and ends it; `ShapeshifterReader` ends either sink after the
  run however it ended. The chapter's full-window example now closes `</lines>`.
- **1d, W3.** `Instrument.onMessage` carries the input offset a message is about:
  unmatched content where it begins, skipped content and a full-window FATAL at their record, and
  otherwise the innermost running match. `InputLocations` places each message as it is said,
  before the line index forgets the line, and the reader and the filter report it there. The
  chapter's messages now carry a line and column; `TestShapeshifterReader` and `TestFilterRun` pin
  a body's message at its match.
- **1e, W2.** Where `auto` sniffs and falls back to UTF-8 over a window that is not, the reader
  says so once, naming the first such byte and its offset (`EncodingSniffer.firstInvalidUtf8`,
  which `readUtf8` now asks rather than repeating the scan). The chapter's `latin-1-read-as-auto`
  shows it, and that "é" is written as U+FFFD.
- **Found writing 1e's example (S1-10, fixed).** The sniffer took a lead byte near the window's
  end for a character the edge cut, without looking at the bytes that were there: Latin-1's
  "café\n" was valid UTF-8 to it, its 0xE9 "continued" by a newline. A sequence is now cut by the
  edge only where every byte present continues it. `TestEncodingSniffer` pins it; its comments
  saying design 32 §6 was unruled are corrected.
- The gate: eight modules green, 2,895 tests; Checkstyle clean but for `Body.java`'s length,
  2,086 lines at the last commit too. Stories: 347 of 351 at load 14, the four failures timeouts
  mid-play in `ShapeshifterSplit` TS14–17; rerun at load 4, all 18 split stories pass.

### 8.8 The review of steps 1b to 1e

- **W4 broke nested positions (fixed; W4 amended).** A level opened on a group of a match is
  placed by the group's offset in the match, which `Body.childBase` reads from the two sharing one
  array; copied groups share none, so in Stroom every nested match was at -1:-1. The premise of
  W4, that positions need no slices, was wrong. Ruled: slice only where needed. The compile
  records whether any apply hands on a part of its match (`CompiledProject.handsOnGroups`), and a
  run watched for positions keeps its window's arrays only then (`Run.keepsWindow`). S1-3's
  retention returns for those projects alone; the trace-only work stays off for all.
  `TestShapeshifterReader.aMatchWithinAGroupIsLocatedWhereTheGroupLies` pins it, and fails under
  1b as first built.
- **`SaxEventSink.end()` after a refusal (fixed).** An element was marked started before its
  names resolved and its start went out, so `end()` could send an end without a start; and a
  handler that had refused was asked again, a second FATAL. Names now resolve before anything of
  the element is sent, an element is `delivered` once its start is, `end()` closes only those,
  and a sink whose handler refused asks nothing more (`SaxEvents.refused`).
- **RFC 3629's second-byte ranges (pre-existing, fixed).** Over-long forms, surrogates and code
  points past U+10FFFF passed for UTF-8, so Windows-1252's "à€™" (E0 80 99) drew no W2 warning.
- **Nits (fixed).** Two doc comments merged by insertion in `Run` and `TestRun`; `TestDocs` now
  removes its temporary files whatever happens and reports the example's own failure, and reads
  any fence's lines as its own, not as markdown.

### 8.9 Step 1f

**Rulings, 2026-12-17.**

| # | Question | Ruling |
|---|---|---|
| W5 | S1-5: a stored part's checkpoints, kept for the whole part? | **Accepted, and documented**: about 100 KB a gigabyte; the chapter and `LineIndex` say so. |
| W6 | 23/Ph2-parity: strict dispatch stops reading at unmatched content, and `ignore_errors` drops the rest without a word? | **DS3's behaviour, kept.** `ignore_errors` is silence; a skip is lax dispatch or a catch-all. The chapter shows it, the full-window case too (`ignore-errors-past-a-full-window`). *Amended by design 54 §9 Q5 (2026-12-18): where the window is full with input unread and no template wins, the run is FATAL whatever `ignore_errors` says; W6 stands for a window that is not full (54 §5.2).* |
| W7 | The unmatched-content message where the content fills the window? | **It names `buffer_size`**, only there: "... It fills the buffer (N bytes) with input still unread: a record larger than source buffer_size cannot match. Increase buffer_size." No DS3 golden changes. *Superseded by design 54 §12 (2026-12-18): the full-window suffix is gone; that case is the FATAL saying the template needs more than the buffer holds and the record is larger than source buffer_size.* |

**Tests added for §8.3's rows.** 50/S10 (`TestReferenceJson.bytesAreReadOnlyWithALimit`); 50/S18 on
both paths (`TestBytesValues`, held bytes and the input; the stream's refusal now said in the
author's terms, as its length's is); 52/§10.9-c (`TestXmlRecords.aPassingReadingHoldsNothingItPassesOver`,
by the bytes read a thousand events into an element on no route); 52/§10.10-a
(`TestJsonCopy.aValueNoUtf8HoldsIsPassedOverWhereNothingIsCopied`); 22/I5 and 22/§3-doc (a new
`TestShapeshifterFilter`: a configuration found by `${feed}`, and a document left open abandoned
with its warning, both ways; `ModulePipelines` now finds documents by name and hands the
elements the holders; the golden filter test already sends two documents, its split being 100 of
200); 23/§5.3 (`TestFullPipeline.theParserElementHandsTheEngineTheFeedsBytesAsStored`); 19/Ph0-b
(`TestEncodedInput.aRawTemplatesDelimiterIsEncodedAsItsInputIs`); 23/Ph1-lines and 32/Ph3-a (under
S1-4 and S1-6 above); 23/Ph2-parity (W6). Each was mutated and caught.

**Not tested: 15/Dec1**, an encoding this runtime has no charset for. On a full JDK every
encoding's charset resolves, so the refusals are reachable only on a runtime without
`jdk.charsets`, which a jlinked image may be. A test needs a child JVM started with
`--limit-modules`; a seam in the production code for it was not added.

**Wording (§8.4), fixed**: `InputLocations` (rewritten in 1d), `SaxEventSink`'s note on markup
written as text (the character sink, design 24), `TestStreamedInput`'s held-output comment, and
`TestJsonFormat`/`TestXmlFormat`'s test renamed `aStreamReadOnceInOrderIsReadAsItComes` (a stream
not over memory is read forward, `TextInput`, not held whole). The declaration form's `stream`
help is slice 2's. The chapter also now says what Stroom keeps besides the window: the line
index, and the window a project that applies templates to a group keeps (W4 amended).


**The ledger's mutations, run.** All 81 of §8's proposed mutations were run one at a time
against the tests their rows name, then against the mutated file's module. 77 were caught as
proposed. The other four:
- **22/Ph3** "survived" only because its test, `TestEventImage`, is in the pipeline module and the
  first run tried the engine module alone; run where the test lives, it is caught.
- **32/§6 and 32/§5** no longer applied as written, because the code had moved. Rewritten against
  today's code, both are caught. 32/§5's window bound now appears twice (step 1d's
  `firstInvalidUtf8` has its own), and that copy was unpinned: nothing in the pipeline hands it
  more than a window. `TestEncodingSniffer.theFirstByteThatIsNotUtf8IsLookedForInTheWindowOnly`
  now pins it.
- **50/S18 in `TypedValue.Stream.slice`** survived because `TestStream`'s `slice(-1, 2)` is on a
  stream at byte 0, where the constructor refuses the same thing. The check matters for a stream
  further into its source, where a slice from -1 would reach back before the stream. `TestStream`
  now slices one at byte 5 and expects the check's message, and the mutant is caught.

**The review (1f).** No blocking bugs; four of its five minor points were fixed, each with a test
that fails without the fix:
- **An eater's messages were placed at the enclosing match.** An eater opens no frame, so what its
  body said was placed where the match around it began, or nowhere at the root. `MessageLog`
  now carries the place unplaced messages are about: an eater sets its own for its body, and a
  match clears it for its own body (`TestShapeshifterReader.aMessageSaidInAnEatersBodyIsReportedWhereTheEaterMatched`).
- **The full-window hint could blame the buffer for a template's fault.** The hint was chosen from
  the window's state, so a template that matched without advancing in a full window was followed
  by "Increase buffer_size". The hint is now set only where nothing matched the front of a full
  window (`TestStrictDispatch.aZeroAdvanceInAFullWindowDoesNotBlameTheBuffer`; the docs example
  keeps the positive case).
- **`SaxEventSink.end()` and a half-written character.** It is now dropped deliberately and said so:
  flushing it could start an element the handler never saw, or write into an attribute `end()`
  drops.
- **TestDocs' cleanup could hide an example's failure.** It now lists what is left at any depth and
  removes it recursively, and neither step throws.

The fifth point needs no code change: `stroom-shapeshifter/docs/` and the new test files are
untracked, and the pipeline module's tests need them, so they go into the commit with the rest.

## 9. Slice 2, native readers: what it found

*Done, 2026-12-18.* The author's chapter is [docs/02-native-readers.md](../docs/02-native-readers.md),
ten examples; the developer's is [docs/writing-a-reader.md](../docs/writing-a-reader.md). `TestDocs` now
also takes `text refused`, for a project its compile refuses, as many of the readers' rules are.

The developer's chapter has a worked example, `kv` (a line of `key=value` pairs a value), in the
engine's tests (`fixture/keyvalue`): three classes built from the chapter, tested through compiled
projects by `TestKeyValueFormat`, and held to the format seam by `TestFormatSeam`, which a
reference into the engine past the seam fails. Writing it found nothing the seam lacks for a
text format; registering a format is five lines outside its module (settings, `stroom-app`'s
build and two Guice modules, the pipeline's test registry), which is wiring and not a hole. No
shipped format takes an option, so Avro's or protobuf's schema will be the first.

The 78 rows were checked by three agents reading each ruling, its code and its test; an
independent reviewer read the three readers against the chapter. 73 rows' code agrees with the
ruling, 1 partly (51/§5.5-a: a format's purity is documented, and nothing yet depends on it), 4
have none to agree; 3 statuses were corrected (42/R4 is amended by 50/S8 and 53/R5; 42/§3-b by
50 §14 1a, a failing source throws; 51/§11.3-3b-b is replaced by 4f). 69 rows have a proving test
with a mutation proposed for it (§9.5).

### 9.1 Found while writing

*All fixed but S2-5 and S2-6, which are held as they are (§9.4).*

| # | What | Where |
|---|---|---|
| S2-1 | **35 author-facing messages end with a design reference**, "(design 51 M14)" and the like, mostly the compile's refusals and warnings (`ReferenceCheck` 18, `TemplateUses`, `BodyCompiler`, `Compiler`, `Template`, `Signature`, `Comparisons`). An author cannot use one. | engine and config main |
| S2-2 | Group 0 described as the image, though design 52 F3 made it the record and `image()` separate: `ParquetFormat` ("Group 0 is never made"), `TestParquetFormat` ("Group 0 asked for, and still never made", where the helper asks for an image), `TestJsonRecords.groupZeroIsTheCompactFormOnlyWhereTheTemplateReadsIt` and `TestXmlRecords.groupZeroIsTheRecordsOwnBytesWhereItLies` (both assert `image()`), `TestShapeshifterFormats`' "its group 0 is its own bytes (X5)". Designs 42 (X5, ruling 2), 50 and 51 §6.7 say the same, unamended. | format modules, designs |
| S2-3 | `JsonFormat`, `XmlFormat` and `ParquetFormat` javadoc say JSON and XML hold a stream whole "until phase 3"; they read forward. | format modules |
| S2-4 | `Route`'s refusal of an empty route says "leave select out"; a path match has no select, and the root is `"match": "path"`. | config `Route.java` |
| S2-5 | 51/M24 says bytes are read "by the format's own reckoning (a byte order mark, then UTF-8)"; JSON refuses bytes that look like UTF-16 or UTF-32 rather than reading by their mark, and no test reads a JSON input that opens with a UTF-8 mark. | JSON reader |
| S2-6 | The JSON reader's unreadable message counts "byte N of the line", the XML reader's "character N of the line". | readers |

### 9.2 Faults

| # | Fault | Fix |
|---|---|---|
| S2-7 | **XML gathered an element's text without bound, and where nothing read it.** A value's text, its `#text`, and an element's own text were built of every text event, past Woodstox's limit, which bounds one event, not an element's many (text between children); and an element with children whose `#text` no template reads still gathered it all, against the chapter's "builds only what templates read". | Text is gathered only while it may be the value, or where `#text` is read, and is bounded by the reader's limit: past it the record is unreadable where it lies. `TestXmlRecords#aTextOfManyEventsLongerThanTheLimitIsUnreadable`, `#aTextNothingReadsBesideChildrenIsNotHeld`; each half's mutant caught. |
| S2-8 | **The chapter overstated three things**: an XML image is the input's bytes only where the input is UTF-8 (else those bytes decoded, as UTF-8); a JSON fraction is a double, as near as one holds it, the text kept only where a number overflows a long or a double; and the 256 MiB bound is JSON's and XML's, a Parquet row group being what its writer made it. | Chapter corrected. |
| S2-9 | **An encoding over text reached at run time is not refused**, as `BodyCompiler`'s comment said it was: text from a variable or a template's parameter is UTF-8 bytes by then, and is read as the encoding the call gives. The compile refuses the cases it can see (a literal, text joined, a record's field). | Comment and chapter say what happens. A run-time refusal would need a tag on bytes saying they were text, which one bytes type (51 M5) has not got; not added. The review proposed one, refusing a value that is not bytes: tried, it never fires, since text a parameter holds is the same `Utf8Bytes` a capture is. |

### 9.3 Tests missing (from the rows), added

42/R2 (Parquet makes no `image()`: `TestParquetFormat#itsReaderReadsAStreamNeverMakingAnImage`
now asks for it), 42/PQ3 (a bad page in a later row group comes after the rows before it:
`TestParquetRecords#aBadPageInALaterRowGroupComesAfterTheRowsBeforeIt`), 42/§9d-a (parquet-java
without its POMs' dependencies: `TestParquetFormat#parquetJavaBringsNothingItsPomsWouldAdd`, on
commons-pool, which turning parquet-hadoop transitive brings), and S2-5's UTF-8 mark
(`TestJsonRecords#aUtf8ByteOrderMarkIsPassedOver`).

### 9.4 Wording, and what is kept

- **S2-1**: the design references are gone from 35 messages in engine and config main code, and
  from the tests that quote them; the chapter's refused example with them.
- **S2-2, S2-3, S2-4**: fixed as the table says; the test names renamed
  (`anImageIsTheCompactFormOnlyWhereTheTemplateReadsIt`, `anImageIsTheRecordsOwnBytesWhereItLies`),
  and the empty route now says the root is `"match": "path"`.
- **50/S1's names**: `TestStreamRoot#aCallOnTheInputInTheDocumentReadsTheInput`, and
  `TestParquetRead`'s four "...ArmsGolden" tests renamed for the call; `fixtures/status.txt`'s three
  "match a json/xml arm" notes say the input is read by a call into path templates.
- **The declaration form's help** says `bytes`, not `stream`.
- **S2-5, kept**: JSON's own reckoning, as M24 has it, is RFC 8259's: JSON exchanged is UTF-8, a
  UTF-8 mark is passed over, and bytes that open as UTF-16 or UTF-32 are refused. An author with
  such bytes names their encoding on the call. M24's "a byte order mark" is read so.
- **S2-6, kept**: Jackson places a fault by byte and Woodstox by character, and each message says
  which it counts. Both are tested as they are.
- **Kept**: JSON's image buffer and XML's kept bytes keep their peak capacity for the rest of a
  reading; both are bounded by the limit.

### 9.5 The review

A review of the slice's changes found two faults, both fixed with a test that fails without the
fix: a `#text` record past the limit was placed where the record before it lay (or nowhere), not
at its element (`TestXmlRecords#aTextRecordLongerThanTheLimitIsPlacedAtItsElement`); and the `kv`
example, which the developer's chapter says to copy, held a line without bound, against the
chapter's own rule (`TestKeyValueFormat#aLineLongerThanTheLimitIsUnreadableAndTheNextIsRead`). It
also found an assertion the S2-1 strip had emptied (restored in full), refused doc examples whose
other blocks went unchecked (`TestDocs` now refuses them), and an undocumented constructor. It
re-raised S2-9, which stays as it is.

### 9.6 Mutations

The 69 proposed mutations, run one at a time against the tests each row names and then the
module: 68 caught (50/S7's by the module's other tests). 51/§11.4-4b2-1's survived, and was
equivalent: two routes ending at one state returned early as a clash, which the check after the
loop finds anyway, a route ending beside anything else. The early return is deleted.

## 10. Slice 3, matches and conditions: what it found

*Done, 2026-12-18.* The chapter is [docs/03-matches-and-conditions.md](../docs/03-matches-and-conditions.md),
seventeen examples: each kind of byte match, each dispatch, a consuming template, match limits and
the parent's count, conditions with a let, the warning under `any`, value templates, and the
refusal of conditions on the document's template. Fifteen of them ran as written first time; the
two that did not were the author's mistakes (`only_match` takes a list, and an input that met its
`min_match`), not Shapeshifter's.

The 119 rows were checked by four agents reading each ruling, its code and its test; an
independent reviewer read the level's dispatch and the condition check against the chapter. 114
rows' code agrees with the ruling and 5 partly: three where only the documentation disagreed
(17/R3, 30/R10, 51/M9, §10.4), and two where the code fell short (51/§11.4-4c-4 and 00/D36-e,
§10.2). 4 statuses were corrected (§10.5). 106 rows have a proving test with a mutation proposed
for it (§10.7).

### 10.1 Found while writing

| # | What | Fix |
|---|---|---|
| S3-1 | **Three messages of a level that cannot go on were unplaced**, against W3: a match that took nothing ("matched without advancing at input offset 2; the level cannot make progress"), a template short of its `min_match`, and a reader that does not move. The first and third gave an offset in their text instead, in the level's own terms. | Each is placed: the match where it was, a short template where the content it was handed begins, a reader where its record lay. The first and third reworded in the author's terms. The chapter's examples show the first two at their line and column. *Amended by design 54 §14.2 ruling 2, built in 54 §14.9 (2026-12-19): a match that takes nothing at the cursor is no match; the next template is tried and a WARNING names the template, the error and the level's stop gone.* |
| S3-2 | **The chapter's dispatch table said every template searches under lax and any.** Only a regex and a pattern tree search; a delimiter and a match sequence match at the cursor under every dispatch. | Chapter corrected. |

### 10.2 Faults

| # | Fault | Fix |
|---|---|---|
| S3-3 | **A condition reading `matchCount` after its parent's body had dispatched read the last count of that dispatch, not the parent's.** A level counts in the one match frame and left its own last count there. | Each level, of bytes, of a stream and of records, puts its parent's match frame back as it leaves. `TestConditions#conditionsReadTheParentsCountAfterItsBodyHasDispatchedElsewhere`; mutant caught. |
| S3-4 | **Classify ignored a template's match limits** over bytes, which a mode of records applies. | W8: applied as records do. `TestStrictDispatch#classifyAppliesMatchLimits`; each of max, only and min's mutant caught. |
| S3-5 | **Under lax, what a consuming template searched past was dropped without a word**, though the chapter (and D34) say a skip is reported. | W9: reported as any skip is, under the same `ignore_errors`. `TestStrictDispatch#laxReportsWhatAnEaterSkips`, at the input's level and one nested in a match; both mutants caught. |
| S3-6 | **Under any, a consuming template's body never ran**: its match was cut out, and nothing more. | It runs, as under every other dispatch. `TestStrictDispatch#underAnyAnEatersBodyRuns`; mutant caught. |
| S3-7 | **A template counting its parent's place was reported short of its `min_match` at a parent's match where it was no candidate.** | The minimum is judged only where the template was tried. `TestOnlyMatch#ofTheParentsCountItsMinimumIsJudgedOnlyWhereItWasTried`; mutant caught. |
| S3-8 | **Match limits on a consuming template were taken and ignored**, and a `min_match` there always failed: an eater's matches do not count. | Refused at compile, any limit but the unlimited default. `TestStrictDispatch#eatersTakeNoMatchLimits` replaces `eatersAreExemptFromMatchLimits`, which pinned the old acceptance; `TestLevel#anEaterRunsItsBodyAndCountsNothing` drops its limit. |
| S3-9 | **A body's read of a name only the conditions' `let` binds compiled, and read nothing at every match.** | Refused at compile, unless the body binds the name itself. `TestConditions#aLetBindsNamesItsTestReadsWhichAreItsOwn` now asserts the refusal where it asserted the empty read. |
| S3-10 | **The strict-dispatch lint missed the default mode at the root** (00/D36-e): with no document dispatch, the input goes to the default mode at the source's dispatch, which the lint did not count, as the `any` lint does. | Counted. The warning now says "a mode dispatched strict or lexer". `TestStrictDispatch#lineAnchoredPatternsInTheDefaultModeAtTheRootDrawAWarning`. |
| S3-11 | **A record template not at its parent's place was traced as a failed attempt at every record** (51/§11.4-4c-4); a byte level neither tries nor traces it, as 4c-1 rules. | Not tried, not traced. `TestLevel#aTemplateNotAtItsParentsPlaceIsNotTraced`; mutant caught. |

### 10.3 Rulings

| # | Question | Ruling |
|---|---|---|
| W8 | S3-4: classify over bytes and match limits? | **Applied, as a mode of records applies them.** `max_match` and `only_match` decide whether a template runs; `min_match` is judged when the content is done; a consuming template runs uncounted. A template that runs runs as its first match. |
| W9 | S3-5: what a consuming template searches past under lax? | **Reported, like any skip**, under the same `ignore_errors`. Only the eater's own match is the authored skip. |
| W10 | The chapter said `matches` matches the whole value; the code searches. | **It searches, as XPath's `matches` does**; `^` and `$` anchor it. The chapter is corrected; the code is not changed. |
| W11 | §10.8: a root dispatched `any` or `classify` was read a buffer at a time, each piece its own content. | **The buffer bounds memory and decides nothing**: it limits how much input is held, and so how much one regex is handed. Counts, limits, names and output are scoped by the parent's match, never by a buffer, and a root match that fills a buffer with input unread is an error, as in DS3. `any` and `classify` work over a content whole, which the input is not, so they are **refused as the input's dispatch**, said or inherited, and said on the apply-templates over a record's content instead. W8's "runs as its first match" keeps E19: a classify template's lists restart where it matches. |
| W12 | §10.8: a sliding-window root's matches depended on where the window fell. | **DS3's refill**: before each pass, a window under half full with input unread refills, so a record up to half the buffer is matched whole wherever it falls. W1's advice is corrected to say so. Its cost in the hot loop is for the benchmark to say. *Amended by design 54 §5.2, §9 Q4 and §12 (2026-12-18): the half-full refill stays for speed only; a record fits when the window holds it and at least one byte more where input follows, not only up to half the buffer.* |

### 10.4 Tests missing (from the rows), added, and wording

Tests: 35/EqualsRetired and 17/R3 (`TestMatchJson#theRetiredComparisonSpellingsAreRefused`, the
string-equality trio and the numeric aliases), 39/D56-b (`TestPatternJson#aMatchPartIsOneOfFour`),
39/§3 (`TestPatternJson#aReadNeedsItsCast`), 41/§6-a (`TestPatternTree#aBareTagCompilesToALiteral`),
50/S16 (`TestPatternTree#aLengthTakenBelowNothingFailsTheMatch`), 51/§11.4-4c-3's eater half
(`TestOnlyMatch#ofTheParentsCountAnEatersMatchIsNoPlace`), 4d-1 (`TestConditions#underAnyInheritedFromTheSourceConditionsAreWarnedOf`,
a document dispatch that inherits any, and the default mode at the root), 4d-5
(`#underAnyWhatASiblingWritesToItsOwnNamesIsNotWarnedOf`, a loop's `as` and a parameter), 4d-6
(`#underAnyASiblingWritingSeveralNamesIsOneWarningNamingThemAll`) and 4d-7
(`#underClassifyConditionsReadingWhatASiblingWritesAreNotWarnedOf`). Each row's named mutant is
caught. 4c-3's other half, a chunked root's place restarting with each chunk, is not tested: a
test would pin where the buffer boundary falls, not the rule.

Wording: `Condition.Compare`'s javadoc no longer names the retired spellings as aliases (17/R3);
`CompiledRefs` and the exec package's javadoc no longer name the deleted `Refs` (30/R10);
`Conditions`' javadoc says the template's own captures, declarations and parameters are not
read, and the `let`'s names not by the body (51/M9); `CompiledProjects` no longer names the
deleted `CompiledStep.Regex`; the fixtures README says `ne` and `gt`; a DS3 import message drops
its "see E18/E20"; `TestEngineBehaviour`'s recursion test no longer names the `__rec_` prefix; and
`TestConditions`' comments say conditions, not where.

### 10.5 Status corrections

- **51/§11.4-4c-4**: the "not traced" half concerned the guard's verdict, and went with the guards
  (step 4e); what is left is S3-11.
- **51/M7**: amended the same day it was ruled; the note sits in M7's own row.
- **00/D48**: amended by commit a25afd3c65 (2026-09-14), which removed the `__rec_` prefix, and not
  by a ruling. D48 now carries the amendment note.
- **11/R7**: amended within design 11 (errors in strict became warnings), as 00/D36-e has it.

### 10.6 The review

Eleven findings, all acted on: S3-3 to S3-9 are seven of them; the any level's zero-advance offset
into its closed-up working copy went with S3-1 (it is now placed at the content's start); and three
were the chapter's (W10's `matches`; `ne` across kinds, which is false, as every comparison of two
kinds is; S3-2's searching).

### 10.7 Mutations

The 106 proposed mutations, run one at a time against the tests each row names and then the
module: all 106 caught (00/D36-b's, 11/R2's and 11/R3's by the module's other tests). Five were
written against code this slice moved (the record level's candidate check, classify's body, the
skip report, the conditions' frame restore) and were rewritten against it before they ran. Each
fix in §10.2 has its own mutant as well, all caught.

### 10.8 The second review, and the buffer

`/code-review` of the slice found four faults and four slips, all fixed:
- **S3-12:** the refusal of S3-9 refused a body that bound the name first, or read a variable another template declares, which the let hid only while it lasted. Both are accepted now (the read is judged once every declaration is known), each half pinned in `TestConditions#aLetBindsNamesItsTestReadsWhichAreItsOwn` with its mutant caught.
- **S3-13:** S3-7 covered byte levels only: a record template the parent's count kept out was still judged short of its minimum. `TestLevel#aTemplateNotAtItsParentsPlaceHasNoMinimumThere`; mutant caught.
- **E19 under classify**, raised by the review, is kept (W11's last sentence): `TestStrictDispatch#classifyRestartsAMatchingTemplatesListsAsAFirstMatchDoes`.
- **A classify root's minimums judged per chunk**, raised by the review, led to W11.
- Stale comments in `Frames` and `Level`, and a test's javadoc moved onto its neighbour, corrected. A loop's `as` reusing a `let` name lifts the refusal for the rest of the body, not only within the loop: kept, since the names have no scopes for the check to follow.

The review's per-chunk finding was put to an independent review of the whole input path against W11's contract. It confirmed that a root dispatched `any` or `classify` broke every clause, by design 16 §10 rather than by accident: counts, `max_match`, `only_match`, `min_match` and `of: parent` restarted per chunk, bodies ran once per chunk, a record or a character was split where a chunk ended, and a match filling the buffer was not refused. DS3 has no counterpart: its root is always in sequence, and `any` is a group's. Nested levels, a stream handed on, and levels of records keep their counts. It also found W12's fault, which W1 had ruled the author's to avoid: the window refilled only when a winner reached its edge, so the last record of every window was matched against a cut view. Ten-byte records with continuation lines stopped after 409 of 1000 with a buffer of 4096, saying to increase it; and a shorter template won where the longer lacked only bytes, under strict, lax and lexer alike.

| # | Fault | Fix |
|---|---|---|
| S3-14 | A root dispatched `any` or `classify` made results depend on the buffer. | W11: refused at compile (`RootPlanner`), said or inherited, with or without a document template; whole-buffer runs too, so a project means one thing however it runs. The chunk loop, `Body`'s chunked-root flag and its accumulation guard (design 16 Decision 7), the `any` lint's root case and the two tests of the guard are deleted. The `classify_alerts` fixture's root takes the input whole with a strict template and dispatches classify over it, its input and output unchanged. `TestStrictDispatch#anyAndClassifyAreRefusedAsTheInputsDispatch`; the chapter shows the refusal. |
| S3-15 | A sliding window's matches depended on where it fell. | W12: `InputWindow#belowHalf`, and the stream level refills before a pass below it. `TestStrictDispatch#aRecordUpToHalfTheBufferIsMatchedWholeWhereverTheWindowFalls` and `#theWindowsEdgeDecidesNoTemplatesTurn` run each input streamed and whole and require the same; each fails without the refill. |

A second independent review, after W11 and W12, confirmed both and found what is left: a record
between half and all of the buffer, a record larger than the buffer whose match stops short of
the edge, look-ahead, and lax's search horizon, all because a matcher does not say whether it read
past the bytes it was given. [Design 54](54-the-buffer-decides-nothing.md) designs that out, with
a `hitEnd()` from the regex library, and tracks every finding of all three reviews (its §8).

Left for slice 5: the editor's classify walkthrough (`ShapeshifterClassifyStories`, design 46 §6.2) builds `classify_alerts` in its old shape, which the compile now refuses; its stories stub the engine and still pass. The walkthrough, and whether the editor offers `any` and `classify` on the document's apply at all, are slice 5's.

