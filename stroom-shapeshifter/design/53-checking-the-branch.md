# Design 53 — Checking the branch: every ruling ledgered, every feature documented, the readers finished

*Proposed 2026-12-17, from the owner's request after design 52's G3b: before the benchmark,
check that Shapeshifter is correctly designed and correctly working across everything the
`native_parsers` branch built, chiefly streaming, the native reader functions, and templates'
matches and conditions over event streams; double-check every ruling made while building them;
and write the docs that describe what Shapeshifter can do, using the writing as part of the
review. The same day the owner ruled R1 to R3 (§6), each as proposed, and named the readers still to
build, Avro and protobuf (R5); R4, where the benchmark sits, is proposed and not objected to.
Nothing is built.*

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
