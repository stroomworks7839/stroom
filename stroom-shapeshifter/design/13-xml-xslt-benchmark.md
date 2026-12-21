# The XML head-to-head: pipeline XSLT vs shapeshifter, planned

Status (design 57, 2026-12-20): built; a historical measurement record with a live harness (the
`stroom-shapeshifter-xmlbench` module). Written 2026-08-21 as a phased plan; phases 0 to 3 landed
that day (§ The first verdict) and the catalogue was measured after. § Phases is the plan as first
written, amended by § Rulings 2 (Saxon direct, no `SplitFilter`). The last reading against Saxon
is 2026-09-15 (§ The second full reading), taken at design 37's point 50 and not repeated since;
`keys_lookup`'s challenger changed on 2026-09-16.

## The question, stated fairly

Parse XML, transform, write XML — 1M unique records. The incumbent is Stroom's own shape:
a real XML parser (SAX), a `SplitFilter` (count 1000) to bound memory, XSLT, an XML writer.
The challenger is a shapeshifter configuration doing the same whole job.

The hypothesis is *not* that shapeshifter out-parses a dedicated XML parser — it will not.
It is that the incumbent pays for parse → **event/tree handoff → XSLT walk → re-serialise**,
while shapeshifter goes bytes-in → match+capture → emit bytes in one pass with no
intermediate representation, and that skipping the middle beats the specialist's parsing
edge. The benchmark exists to find out which effect is bigger, and by how much.

## What the reconnaissance found

- `stroom-pipeline` `TestSplitFilter` assembles real pipeline elements with plain
  `setTarget()` chaining and drives them with `ProcessorUtil.processXml(input,
  errorReceiver, chain, locationFactory)` — no injection container. `SplitFilter` is
  configured with `setSplitDepth`/`setSplitCount` directly. This is the harness spine.
- `XsltFilter` appears in tests only under `stroom-app` (`F2XTestUtil`), with heavier
  wiring (stores, pools, pipeline context). Whether it can be stood up without the app
  module's Guice is Phase 0's first question; the honest fallback is Saxon driven directly
  (`TransformerHandler` in the same SAX chain) — the same engine Stroom runs, minus
  Stroom's element plumbing, and the write-up would say exactly that.
- `TestXMLWriter` shows the writer usable standalone.

## Phases

*Amended by § Rulings (2026-08-21) 1 and 2: the module is `stroom-shapeshifter-xmlbench`; Saxon direct with no `SplitFilter`, the XSLT compiled in setup, so phase 2's rows are the parse-to-write floor, identity XSLT and real XSLT. Phases 0 to 3 are built (§ The first verdict).*

**Phase 0 — wiring spike.** Stand up the full chain once, tiny input: SAX parse →
`SplitFilter(depth from schema, count 1000)` → XSLT → `XMLWriter` → counting byte sink.
Decide: Stroom `XsltFilter` if it wires without the app module, Saxon `TransformerHandler`
otherwise (recorded as a disclosed substitution). Decide module placement — proposal: a new
test-only module `stroom-shapeshifter-xmlbench` depending on `stroom-pipeline` and the
engine, so the engine module's dependencies stay clean. Exit criterion: bytes out equal a
hand-checked golden for ten records.

**Phase 1 — the corpus.** A committed, seeded *generator* (never the file): 1M records,
each unique — sequential id, hash-derived user/host values, varying optional fields, text
containing XML escapes (`&amp;`, `&lt;`) so both sides must handle escaping honestly, and
varied field order across record kinds so the transform cannot cheat positionally. Sizes as
a benchmark parameter: 10k / 100k / 1M (~2.5 MB / 25 MB / 250 MB). The transform job:
realistic normalisation — records → events, an attribute promoted to an element, two fields
concatenated, one dropped, one renamed — expressible in XSLT and in shapeshifter without
favouring either. Golden output committed at 10k; larger sizes verified by digest.

**Phase 2 — the baseline, decomposed.** JMH in single-shot mode (whole-file ops), few
forks, sizes as params, results to `design/benchmarks/` as always. Three rows, so the
comparison teaches where time goes, not just who wins:
1. parse → write (no split, no XSLT): the floor — what the XML machinery alone costs;
2. parse → split(1000) → identity XSLT → write: the plumbing tax;
3. parse → split(1000) → real XSLT → write: **the incumbent**.
Also a memory note: the run that justifies `SplitFilter` (real XSLT, no split, 1M) is
attempted once and its failure or heap use recorded — the reason the split exists deserves
evidence, not folklore.

**Phase 3 — the challenger.** A shapeshifter configuration for the same job: strict
dispatch (D36 idiom — anchored record template, field templates, eaters for structural
lines), captures → the same target XML emitted directly. The escape question is answered
honestly: values carrying `&amp;` must survive to the output identically, however the
config achieves it. Parity gate before any measurement: byte-identical to the incumbent's
output at 10k (golden), digest-equal at 1M. If byte parity founders on XSLT serializer
whitespace, the parity criterion is renegotiated *before* measuring, not after.

**Phase 4 — the measurement.** Same-run A/B, quiet box, drift controls, five-fork or
single-shot-many-iterations as Phase 2's variance dictates. Recorded win, lose, or split —
including the decomposition: if shapeshifter beats row 3 but not row 1, the hypothesis is
confirmed exactly as stated (the middle, not the parser, was the incumbent's cost). Losses
feed the performance queue (the first-byte table is the obvious lever) rather than
disappearing.

## Rulings (2026-08-21)

1. **Module**: new test-only module `stroom-shapeshifter-xmlbench`.
2. **Saxon direct, no `SplitFilter`** — with the XSLT **compiled to `Templates` in setup**,
   outside the measured region, for a fair test; memory is expected to hold and the run
   records heap use so the expectation is evidenced. (Phase 2's three rows become: parse →
   write floor; identity XSLT; real XSLT.)
3. **Transform**: something moderately complex, taken from a real example in the codebase
   where one exists. The larger intent is recorded as the framework's shape: this is not
   one benchmark but an extensible **catalogue of (input, XSLT, golden) cases**, gathered
   from across the codebase and beyond, doubling as a correctness-and-capability validation
   suite — can shapeshifter do everything XSLT does, and how fast — with cases added freely
   once the framework executes.
4. **Parity: byte-identical**, and the shapeshifter side must achieve it with ordinary
   template emission — no special writer.

## The first verdict (2026-08-21)

Phases 0–3 landed in a day; the head-to-head ran same-day
([benchmarks/2026-08-21-1555-324a9bbd25-xml.json](benchmarks/2026-08-21-1555-324a9bbd25-xml.json),
baseline decomposition [2026-08-21-1543](benchmarks/2026-08-21-1543-0ea8643364-xml.json)):

| row | 1M records, ms | MiB/s |
|---|--:|--:|
| SAX parse alone (the floor) | 1,834–2,918* | 100–160* |
| Saxon identity (parse + tree + serialise) | 6,555–8,225 | 36–45 |
| **Saxon + EVENTS stylesheet (incumbent)** | **8,383–8,448** | **~34.5** |
| **shapeshifter (challenger)** | **2,725** | **~107.5** |

*the floor and identity rows wobbled in the second run (error bars to ±1.8 s); the
challenger and incumbent rows were tight in both runs, and same-run: **3.10×**.

The hypothesis is confirmed in its strong form. The incumbent's decomposition showed 78% of
its cost in the middle — the tree and the serialisation, not the parse and not the transform
logic — and the challenger, having no middle, lands **at the parse floor itself**: it does
the entire job in roughly the time the specialist parser takes to read the input and call
handlers. Byte-identical output, parity-gated before any timing, ordinary template emission.

The challenger's shape is the D36 idiom working as designed: strict dispatch, structural
eaters, a recursive fields scope that keeps the optional field honest, and a
terminator-triggered emitter that turns capture-then-restructure into plain dispatch —
thirteen templates, none exotic.

Honest scope: one adapted case, a regular corpus, and a stylesheet without reference-data
lookups. The catalogue exists to grow — gnarlier XSLT (keys, grouping, multi-pass),
nastier XML (CDATA, comments, deep nesting, attribute-order variance), and the cases where
the challenger should lose, sought as deliberately as the ones it wins. The first-byte
candidate table remains the engine-side lever if a case ever needs it.

## The catalogue (2026-08-21): survey and framework

**The survey.** 97 stylesheets in the repository. Most carry `stroom:` extension functions
(reference-data lookups, date formatting) and need adaptation-with-disclosure to run under
Saxon direct. The notable findings:

- **Nothing in the codebase uses `xsl:key` or `for-each-group`** — the gnarly end of the
  catalogue must be authored, as anticipated by the "and beyond" ruling.
- The gnarliest extension-free stylesheet is `samples/config/Pathways/TEST_TRACES.xsl`
  (modes, `xsl:function`, `position()`) — but its input is **JSON** (OTEL traces), which
  makes it a marquee *future* case of a different kind: shapeshifter parsing the JSON
  directly against the pipeline's JSON-parser-plus-XSLT front end.
- Strong candidates with clean or adaptable features: `CommonIndexingTest/search_result.xsl`
  (modes), `TestIndexingPipeline/Indexes.xsl` (for-each), `benchmark/REFERENCE.xsl`, the
  appender family (`*_Text.xsl`/`*_XML.xsl` — the same source emitted two ways, a good
  dual-output case), and the `CommonTranslationTest` reference-building set.

**The framework.** `TestCaseCatalogue`: each case is a resource directory of `input.xml`,
`transform.xsl`, `challenger.project.json`; the contract is **byte-identical output with
Saxon run live** — no goldens to go stale — plus a clean-run requirement on the engine's
messages. Cases are listed explicitly so a broken path fails loudly.

**Case 1, `nasty_xml`, passing:** comments (one containing `<entry>` bait) dropped; CDATA
flattened to escaped text through a literal-replace chain (`&`, `<`, `>` — matching Saxon's
serializer exactly); an empty CDATA becoming a self-closed `<sql/>` via choose-on-exists;
a five-element-deep descendant pull; attribute value templates. Thirteen templates, strict
throughout, passed byte-identical on the first run.

**The backlog, in intended order:**
1. `keys_grouping` (authored): `xsl:key` + `for-each-group` over non-adjacent groups — the
   case where the challenger may hit a genuine capability wall (grouping needs whole-input
   state before first output), sought deliberately per the ruling: losses are findings.
2. `modes` (adapted from `search_result.xsl`): one input walked by two template modes.
   **Done 2026-08-21 — and no adaptation was needed**; see below.
3. `dual_output` (appender family): the same records emitted as XML and as text.
   **Done 2026-08-21 — as the second wall, per the ruling**; see below.
4. `reference` (`REFERENCE.xsl`): the clean reference-builder.
   **Done 2026-08-21 — verbatim, passed first time**; see below.
5. `json_front` (TEST_TRACES): JSON input — pipeline's JSON parser + XSLT vs shapeshifter
   reading the JSON itself. A different fight, worth its own baseline rows.
6. Deeper nastiness: processing instructions, attribute-order variance, mixed content,
   namespace prefixes differing between input documents.

**`modes`, passing (2026-08-21):** backlog item 2 delivered, and it is the catalogue's first
**unmodified production stylesheet** — `CommonIndexingTest/search_result.xsl` copied verbatim,
its extension-free XSLT running under Saxon exactly as the pipeline ships it. It proves the
two-mode walk (the default mode building records while `mode="text"` collects every text leaf
under `EventDetail` — replayed challenger-side as an eat-tag/emit-text dispatch over the
captured subtree), the sixteen-branch `xsl:choose` translated to branch-at-dispatch (one
fields-mode template per `EventDetail` shape, list order standing in for `when` order), and
`call-template` with a named record-head template — the matrix's covered-but-unproven row, now
proven. Byte-parity earned its keep twice: the stylesheet's stray literal `Authorise` text
(a real production wart) is reproduced with its exact indentation, and inter-event whitespace
copied by XSLT's built-in text rule is emitted where Saxon emits it. The first draft
exists-tested optional branch captures and hit E19's pinned stale-value case — event 2
reporting event 1's action — recorded as an addendum there; branch-at-dispatch is the idiom.

**`dual_output`, walled (2026-08-21):** backlog item 3, ruled onto the wall rather than into
engine work. The appender family's job — the same source emitted two ways — collapsed into
one stylesheet using XSLT's native routing, `xsl:result-document` (adaptation disclosed in
the stylesheet header: two pipelines become one sheet, `stroom:format-date` dropped). The
wall runner grew the one thing result-document needs, a base output URI in a scratch
directory, so the stylesheet genuinely writes its secondary document every run. One sink
today (D10/E15); the test trips the day someone authors a challenger without promoting it —
and promotion will need the runner to compare both outputs, which is tomorrow's problem by
design.

**`reference`, passing (2026-08-21):** backlog item 4, the second verbatim production
stylesheet (`stroom/benchmark/REFERENCE.xsl`, extension-free, straight from main resources).
The case's teeth are in its input, not its stylesheet: the `data` fields arrive in a
different order per record — the stylesheet selects by `@name`, and the challenger's
per-field templates dispatch in any order, which is the honest translation — and one empty
`Desk` value forces Saxon's self-closing serialization, met with choose-on-exists. Passed
first time. This closes the survey-sourced XML tranche; what remains in the backlog is
genuinely new fronts.

## The profiling surface (2026-08-21)

The catalogue is fat enough — the ruling's gate is open. Three pieces make it profilable:

- **`CaseCorpus`**: amplifies any challenger-backed case to benchmark scale by repeating its
  body units (records, events, batches) cyclically, in **whole cycles only**. The disclosure:
  repetition measures throughput, not branch surprise — content variety stays whatever the
  case authored. The whole-cycle rule was learned, not guessed: cutting `adjacent_groups`
  mid-cycle leaves a trailing empty group that Saxon self-closes where the challenger has
  already emitted its open tag — a real idiom limit (recorded in design/14), found by the
  amplifier before it could pollute a measurement.
- **`TestCaseAmplifier`**: the licence for every benchmark row — each case, amplified, must
  still pass Saxon/challenger byte-parity and run clean. The benchmark and the correctness
  catalogue cannot drift apart.
- **`CaseCatalogueBenchmark`**: seven cases × two sizes (~10k and ~100k units) × Saxon and
  shapeshifter, single-shot whole-file, both engines compiled in setup per the fair-test
  ruling. Per-capability-family numbers instead of one workload's blend; results land in
  design/benchmarks by date and commit like every other measurement.

Profiling resumes once the catalogue is fat enough to profile against — per the ruling.
**That gate is now open.**

## First per-case measurements (2026-08-21, run `1753-e2d51ac41b`)

Single-shot ms/op at ~100,000 units, two forks, on an idle machine (the 1555 run's drift
was diagnosed as contention — see benchmarks/README's comparability notes; 1543 and 1753
agree within ~2% on every untouched row):

| case | Saxon | shapeshifter | ratio |
|---|---|---|---|
| computed_names | 140.6 | 33.0 | **4.27×** |
| analyze_string | 134.6 | 44.9 | **3.00×** |
| reference | 717.9 | 312.4 | **2.30×** |
| string_functions | 211.4 | 93.3 | **2.27×** |
| adjacent_groups | 48.9 | 22.4 | **2.18×** |
| modes | 650.4 | 359.4 | **1.81×** |
| nasty_xml | 621.7 | 1005.4 | **0.62×** |

(The ~10k-unit rows agree in ordering and roughly in ratio; the events workload's baseline
rows re-ran at 3.2–3.3×, consistent with the standing 3.1× claim.)

The surface did its job: six wins from 1.8× to 4.3×, and **the first measured loss
anywhere — `nasty_xml` at 0.62×, Saxon ahead by 1.6×.** The blended events number never
showed it; the per-family split names the suspect territory immediately: nasty is the
CDATA/escape-chain case — a three-pass literal `replace` chain materialising intermediates
per entry, plus the lazy-dotall block captures (`((?s).*?)` spanning batches and entries)
that no other case leans on as hard. That is profiling target number one, and it is a
*localised* target because the other six families are measured clean of it.

**Profiled 2026-08-27, and the first-named suspect is the wrong one.** Two suspects were
listed above; pricing them by variant on the amplified 100,000-unit input (quiet box, warmed,
best-of-five) settles which:

| variant | 100k units | vs shipped |
|---|---|---|
| as shipped — three `replace` passes, `(?s).*?` block captures | 940 ms | — |
| one `replace` pass | 906 ms | −3.6% |
| **no `replace` passes at all** | 886 ms | **−5.7%** |
| **`(?s).*?` → `(?:[^\n]*\n)*?`, escape chain left intact** | **435 ms** | **2.16× faster** |
| Saxon, same input | 620 ms | |

The escape chain — the suspect named first, and the one the case is named after — is worth
**5.7%**: about 20 ms per pass, linear in the number of passes, and nowhere near the 1.6×
deficit. Deleting all three still leaves the case losing to Saxon by 1.43×.

The block captures are the whole of it. Replacing the character-by-character lazy scan with a
line-by-line one takes the case from 940 ms to **435 ms** and turns the catalogue's only
measured loss into a **1.43× win**. The output is byte-identical — verified against both the
shipped challenger and against Saxon, so this is the same job, not a cheaper one.

The mechanism is not subtle. `((?s).*?)  </batch>` asks the engine to try the tail literal at
*every byte position* in the block; `((?:[^\n]*\n)*?)  </batch>` asks it only at line
starts, and the lines here average about forty bytes. Same language on this input, ~40× fewer
tail attempts.

Two conclusions, and the second matters more than the first. **The authoring idiom is worth
2×** on block-structured input, which is a note for anyone writing a config against XML-shaped
data. But the engine should not need the author to know that: a lazy run followed by a literal
is exactly the shape a literal search collapses, and
[06-performance-plan.md §1](../stroom-shapeshifter-regex/design/06-performance-plan.md) already
carries a *deprioritised* literal-skip row whose stated condition for revisiting was "if a
sparse workload ever loses". One has. **The case stays as it is** — rewriting the challenger
to the faster idiom would delete the finding from the benchmark and make the catalogue look
better without the engine having improved.

These are scratch-harness timings, not JMH, and every number in the table above is from that
one harness — probe against probe, per
[06-performance-plan.md](../stroom-shapeshifter-regex/design/06-performance-plan.md)'s standing
note that crossing the two measurement kinds is what forced the NETWORK retraction. What
licenses reading the variants against the JMH row is that the harness **reproduces** it: the
shipped configuration probes at 940 ms against Saxon's 620 ms, a ratio of 0.66×, where JMH
reports 956 ± 10 against 620 ± 24, a ratio of 0.65×. The confirming JMH run belongs with
whatever change acts on this, not with the localisation.

**Acted on, and closed (2026-08-28).** The change is the regex engine's lazy-run skip
(`39ff2f88a4`): a lazy class run now asks its continuation what single byte it must consume
first and skips the positions that byte is not at — the literal is found rather than stepped
onto, which is exactly the mechanism the localisation above demanded, landed in the engine
rather than in the case. The plan row it reopened is closed
([06-performance-plan.md §1](../stroom-shapeshifter-regex/design/06-performance-plan.md)).
The confirming JMH run, in the same harness that recorded the loss:

| `nasty_xml`, 100k units | Saxon | shapeshifter | ratio |
|---|---|---|---|
| before (`2026-08-27-2223-45823464dc`) | 619.6 ± 24.3 ms | 956.1 ± 9.9 ms | 0.65× |
| after (`2026-08-28-1029-86b989e7d3`) | 648.9 ± 22.7 ms | 537.0 ± 10.8 ms | **1.21×** |

The 10k rows agree at 1.25×. Saxon's own movement — 620 to 649 ms for work that did not
change — is the box running ~5% slower than two nights before; both engines are measured in
one run, so the ratio does not carry it. The case itself is untouched: the 2× authoring idiom
is still in the challenger, still measured, and now costs almost nothing because the engine
collapses it — an author no longer has to know. As of the `2223-45823464dc` full set the
catalogue stood at sixteen cases with this its only loss; it now stands at sixteen wins,
1.13× to 8.71×.

## The second full reading (2026-09-15, run `2235-f54112dc94`, the new box)

*Nothing had been measured against Saxon since 2026-08-28, on the CPU replaced 2026-09-02, and
before designs 25 to 37. This is the first reading on this machine, at design 37's point 50.
Only the within-run ratio compares across the box change; the milliseconds do not.*

| case, 100k units | Saxon ms | shapeshifter ms | ratio now | ratio 2026-08-27 |
|---|--:|--:|--:|--:|
| dates | 2,781 | 288 | **9.66×** | 8.71× |
| comparison | 179 | 32 | **5.65×** | 4.62× |
| computed_names | 95 | 20 | **4.77×** | 4.00× |
| analyze_string | 98 | 27 | **3.61×** | 2.98× |
| reference | 467 | 134 | **3.49×** | 2.25× |
| modes | 432 | 148 | **2.92×** | 1.79× |
| value_types | 74 | 30 | **2.48×** | 2.13× |
| string_functions | 229 | 98 | **2.34×** | 2.18× |
| sort | 101 | 44 | **2.29×** | 1.62× |
| adjacent_groups | 32 | 14 | **2.24×** | 2.05× |
| aggregate | 37 | 22 | **1.70×** | 1.47× |
| sequence_basics | 35 | 22 | **1.62×** | 1.36× |
| arithmetic | 159 | 101 | **1.57×** | 1.53× |
| keys_grouping | 33 | 21 | **1.55×** | 1.13× |
| nasty_xml | 406 | 267 | **1.52×** | 1.21× (after the prefix skip) |
| keys_lookup | 33 | 25 | **1.33×** | 1.33× |

| events, 1M records | ms | MiB/s-equivalent |
|---|--:|--:|
| SAX parse alone (the floor) | 1,135 | — |
| Saxon identity | 4,527 | — |
| **Saxon + EVENTS stylesheet** | **5,793** | — |
| **shapeshifter** | **1,331** | — |

Sixteen cases, sixteen wins, every ratio at or above its August value; the events head-to-head
**4.35×** where it was 3.35×, the challenger 17% above the SAX floor where it was 40% above.
The largest movements are the reference-heavy and map rows — `modes` 1.79 → 2.92×, `reference`
2.25 → 3.49×, `keys_grouping` 1.13 → 1.55×, `sort` 1.62 → 2.29× — which is where designs 30,
35 and 37 did their work; `keys_lookup` alone is unmoved at 1.33×.

**What the run caught in the harness.** Four cases at 100,000 units — `sort`, `aggregate`,
`keys_grouping`, `keys_lookup` — read 5× to 22×, faster at 100k than at 10k. They were
aborting: design 35 made `max_sequence_entries` a run-wide, nested-element count, the default
is 100,000, and each of those cases holds one entry per unit; the run ended with a fatal after
a few dozen bytes of output and the benchmark, which never read the messages, timed the
abort. Two fixes, both in this reading: `CaseCatalogueBenchmark.shapeshifterTransform` throws
on a fatal, so an aborted run can never again be measured; and the four challengers declare
`max_sequence_entries` of 1,000,000, which is the size of the job they do. The four rows above
are from the re-run (`2305-f54112dc94-xml-rerun4`) with parity re-checked; the other twelve
and the events rows are from the full run.

## `keys_lookup`'s challenger promoted (2026-09-16)

Design 37 phase 8 measured the case in four configuration shapes (design 37 §9). The
challenger the catalogue had carried filed order *positions* into the map and read the ids
back through them — a design 16 idiom from before a value could be stored under a key — and
filling the map directly with the ids is 1.30× faster on the same job, byte-identical against
Saxon at amplified scale. The direct-map shape is the case's challenger from this point; the
positions shape stays beside it as `challenger-positions.project.json`, parity-gated, for the
record. **The row's history has a step here**: readings before 2026-09-16 are of the positions
idiom (1.33× on 2026-09-15), and readings after are of the direct map, expected about 1.8×.
