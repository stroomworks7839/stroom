# Strict dispatch — the cursor moves only by matching at it

Status (design 57, 2026-12-20): built (decided 2026-08-21 in full, [D36](00-decisions.md); E20),
partly superseded. Current: the five modes with strict the default whatever the version (§10.3),
eaters and the `consume` marker (§3; Rulings 2, 3, 8), a fatal `emit-error` stopping the run (Ruling
4), lints as warnings (§8; only the line-anchor lint is built, for a regex template, and the `.*`
lint never was: design 58 K15, with Q11 ruled, not built). Not current: zero-advance as error-and-exit (§7, Ruling 6) is no match
and a warning (design 54 §14.2); lax's first-in-list winner (§5, §7, §10.1) is the earliest-starting
match (design 54 Q2); an `any` or `classify` root (§8b) is refused (53/W11); guards (§6, §7) went
with design 51 M3 and the `Peek` step with design 38 phase 4; `substring`'s version gate (§10.3) is
ruled to go (design 57 Q6, not yet built).

Written out of the
anchoring investigation ([06-performance-plan.md §1](../stroom-shapeshifter-regex/design/06-performance-plan.md),
[10-engine-compilation.md §§6–10](10-engine-compilation.md)); the rulings at the end are the
user's. Implementation tracked as E20.

## 1. Why

Today's dispatch has three ways to move the cursor without any template matching at it, and
none of them was chosen — all are inherited:

1. **Skip consumption.** An unanchored match landing at cursor+N consumes the N unmatched
   bytes as a side effect, with a warning (unless `ignoreErrors`). The skip is an accident
   with an advisory note, not an authored decision.
2. **Buffer-exhaustion recovery.** DS3's level-0 `RECOVERY_MODE` advances by half the buffer
   to survive a match that swallowed everything.
3. **The zero-advance quirk.** A match with `advance() == 0` runs its body, counts as a
   match, and silently ends the level — behaviour by accident of loop shape.

These mechanics were authored into DS3 for two legitimate goals: **survive corrupted input**
and **guarantee the stream reaches its end**. The goals stay. The proposal replaces the
mechanism: both become things an author writes down, not things the engine does behind their
back. DS3 is precedent here, not oracle — its author says so.

Performance is the second motive, and the measurement (2026-08-21, clean box: `win_sec_strict`
1.36× over `win_sec`, byte-identical output) sized it honestly at a solid third rather than
the order of magnitude first imagined — because by the time strict landed, the regex
library's own work (first-byte tables, anchor gates, the early exit) had already cheapened
the searches strict dissolves. The remaining performance headroom is the compiled level's
first-byte candidate table ([10-engine-compilation.md §11](10-engine-compilation.md)). The
first motive — nothing skipped silently — was never about speed.

## 2. The rule

A **strict group** moves its cursor only by a template matching at it.

- Dispatch asks every template the anchored question. The pattern's own text need not start
  with `^` — the *question* anchors it. First match in list order wins; the choice reopens.
- When no template matches at the cursor: the group's authored failure path runs if one
  exists (an eater, §3, possibly emitting an error, §4); otherwise the engine reports
  *unmatched content at offset X* — today's trailing warning, arriving earlier, pointing at
  an exact byte — and the group exits.
- Nothing else moves the cursor. No skip consumption, no recovery advance.

## 3. Explicit consumption — eaters (decided: a marker, not a vocabulary)

The replacement for implicit skipping is a template that *matches* the content to be
discarded, authored at the end of the group where its priority is lowest. **There is no new
atom vocabulary**: an eater uses the same match expressions as every other template — regex,
delimiter, steps, whatever fits — and carries a **`consume` marker** telling the engine this
match exists to advance, not to count. One mechanism for matching; the marker only changes
what the match *means*:

- a consume-marked match does **not** advance `__match_count` / the match number — counting
  belongs to real matches, and an author who wants an eater to count simply removes the
  marker;
- its body still runs (usually empty, often one `emit_error`), its captures still bind;
- the optimiser must never prune it (its side effect *is* the cursor movement — an E10 note).

The idiomatic eater is a line consumer (`^[^\n]*\n?`); a one-byte consumer is the honest
spelling of DS3's advance-by-one, priced visibly at one pass per byte.

## 4. Error-emitting paths

*Amended (ledger row 11/R4; the author documentation): the example below is in its first spelling.
`consume` is a marker on the template, `"consume": true`, not a kind of match, and the instruction
is spelt `emit-error`. The rule stands.*

A body instruction that emits into the run's message stream exactly as `value-of` emits into
output: severity, message text built from refs — so the message can quote the offending
content — and the engine's location attribution attached. The cautionary eater becomes:

```
{ "match": { "consume": "line" },
  "body": [ { "emit_error": { "severity": "warn",
              "message": ["unrecognised line: ", {"group": 0}] } } ] }
```

This is the authored replacement for DS3's engine-generated skip warnings — same
information, but written where it applies, hittable-by-design for paths added out of caution.
**Decided:** severities include `fatal`, and a fatal emission aborts the run (scope — record
vs stream — refinable when records exist as an engine concept).

## 5. Backward compatibility — decided: both modes, strict by default

*Amended by 11 §10.3 (2026-11-12) and design 54 Q2 (§5.3; ruled 2026-12-18): strict is the default
whatever the version, and `lax` is no longer DS3's selection: the match that starts earliest wins
each pass, list order breaking a tie. "DS3-faithful" holds where the two rules agree, as they did
for every DS3 fixture (54 §14); the subtlety below describes DS3, not lax as it now is.*

The engine keeps two dispatch modes. **`strict`** is the default for newly authored
configurations; **`lax`** is today's DS3-faithful search dispatch, and migration marks
migrated DS3 configurations `lax` so their goldens stay frozen. An author converting a group
to strict deliberately simulates the old non-match advance with a trailing one-byte
`consume` eater (plus an `emit_error` if they want the old warnings) — accepting the
winner-selection change below with their eyes open:

**The subtlety: B is not semantics-preserving in multi-template groups.** DS3's winner
selection is *template-priority over position* — the first template in list order that
matches **anywhere** wins, even if a later-listed template matches earlier in the buffer. A
strict group with a byte eater is *position-priority over template*: the first cursor
position where any template matches decides, and only list order among templates at that
position. Where list order used to beat buffer position (exactly the E16/E18 territory —
win_sec's ordering bugs came from here), migrated configs would select different winners and
goldens would shift. That is why migration marks configs `lax` rather than rewriting them,
and why conversion to strict is an authoring act with audited output changes, not a mapping.
`matchOrder="any"` needs lax dispatch regardless (§6).

## 6. What is preserved

- **Advance-to-group** (`advance` attribute): match a whole line, advance only to the end of
  group *g*. Unchanged — it is explicit, authored, and often essential.
- **`matchOrder="any"`** is search-shaped by definition (matched spans removed from the
  middle, prefix retained). Strict applies to sequence groups only; the two flags exclude
  each other, and any-mode templates are not expected to be anchored.
- **Guards, match limits, captures, stores, refs** — untouched.

## 7. The control-flow space — dispatch modes, not markers

*Amended by design 54 Q2 (§5.3): `lax`'s selection in the table below is the earliest-starting
match, list order breaking a tie, not first-in-list. Where this section says guards, read
`conditions` and `match_limits` (design 51 M3, M10).*

The `peek` proposal was withdrawn on the user's observation that it put control flow at two
levels: the group's match mode *and* per-template markers, clashing with `matchOrder="any"`
and failing shapes like "several matchers all inspect the same input, all have a go, then
exit." The underlying problem is that DS3's `matchOrder` was a **bundle** of independent
choices. Unbundled, a group's dispatch has four dimensions:

| Dimension | Choices |
|---|---|
| **Binding** | at-cursor (the anchored question) / search (leftmost) |
| **Iteration** | until-no-progress (the `*`) / once |
| **Selection** | first-in-list / every-matching-template / (longest-match, deferred) |
| **Consumption** | advance-to-end / excise-the-span / none |

Most of the 36 combinations are incoherent, and saying why prunes the space fast:
*consumption none* with *iteration until-no-progress* cannot terminate; *selection every*
with any consumption has no defined cursor; *excise* only means anything under *search*.
What survives is a short list of named modes:

| Mode | Binding | Iteration | Selection | Consumption | Standing |
|---|---|---|---|---|---|
| **`strict`** | cursor | until-no-progress | first | advance | new default (§2) |
| **`lax`** | search | until-no-progress | first | advance + skip | DS3 sequence, compat |
| **`any`** | search | until-no-progress | first | excise | DS3 any, compat |
| **`classify`** | search | **once** | **every** | **none** | **new** — the missing shape |
| **`lexer`** | cursor | until-no-progress | **longest** | advance | **accepted** — maximal-munch tokenising |

**`lexer`** is maximal munch: every template attempts at the cursor, the longest match
wins, ties go to list order — the classic tokeniser rule. Counting, guards and limits apply
as in strict; the zero-advance rule applies unchanged.

**`classify`** is the user's scenario as a first-class mode: one pass over the region, every
template whose match succeeds runs its body and binds its captures (each at most once, its
leftmost match), nothing consumes, then the group exits. Classification, validation sweeps,
multi-angle flag-setting — shapes DS3 could not express at all. And *classify-then-consume*
needs no per-template marker either: it is **composition** — apply the same content to a
`classify` group, then to a `strict` group, two `apply-templates` in a row. Control flow
stays at exactly one level: the group.

Per-template markers that remain are precisely the ones that do not alter control flow:
`consume` (counting semantics, §3), guards, match limits.

### Zero-advance, resolved by the above

*Superseded by design 54 §14.2 (ruled 2026-12-19, built §14.9): a match that takes nothing at the
cursor is no match. The next template is tried there, and a warning names the template once per
template in a level's run; the error and the level's stop are gone. The progressive `Peek` step went
with design 38 phase 4.*

With legitimate non-consuming matching now owning proper homes — `classify` mode, the
progressive `Peek` step, composition — a zero-advance match in a consuming mode has no
innocent reading left. **Ruling proposed: error and exit the group, no exceptions, in strict
and lax alike** (lax today ends the level silently on zero-advance; the error is strictly
better diagnostics for the same halt). The self-healing scenario is served by fixing the
pattern or restructuring as classify-then-consume — both of which say what they mean.

## 8. What this does to the published anchor fact

In strict groups, `leadingAnchor()` stops buying speed — the anchored *question* carries the
anchoring, whatever the pattern says. It becomes a **validator**:

*Amended by design 58 (2026-12-20, K15): the `.*` lint of the first bullet below was not built. The one lint is the line-anchor lint: a regex template whose pattern is LINE-anchored, in a mode dispatched strict or lexer, draws a warning (`TemplateUses.lintDispatch`). It did not look inside a pattern tree until design 58 Q11, below.*

*Built 2026-12-20 (design 58 Q11): a pattern tree whose leading node is a line-anchored regex draws the same warning as a regex template.*

- A strict-group pattern that opens `.*` or is LINE-anchored (`(?m)^`) probably expects to
  search; warn with the template's name: *in a strict group this matches at the cursor only —
  did you mean a line eater above it?*
- A lax-group pattern that is INPUT-anchored gets today's fast path, unchanged.

The performance role survives wherever lax dispatch survives. **Decided:** the lints are
errors in strict mode, warnings in lax. **Ruling amended (2026-08-21, user-approved):**
the line-anchor lint ships as a *warning* even in strict mode, because erroring
would prohibit a legitimate idiom — a `(?m)^` pattern asked the anchored question is
well-defined (`^` holds at the region start), and strict line-iteration configs converted
from lax will commonly carry the prefix. The error-strength lint set is currently empty; a
lint that can prove author confusion rather than suspect it can join it.

## 8b. Where the mode lives, and the match-number contract

*Amended by 53/W11 (53-checking-the-branch §10.3, 2026-12-18): `any` and `classify` are refused as
the input's dispatch, said or inherited, so the root's mode is authorable only among the modes that
take the input in order. The stores below are declared variables since design 35.*

**DS3's placement, verified in source:** `matchOrder` sits on the **`group` element**
(`GroupFactory`, default `SEQUENCE`); the root level is hard-wired to `SEQUENCE` in
`DS3Parser.parse`, with only `ignoreErrors` configurable there. And the group element is
double-jobbed exactly as remembered: `Group extends StoreNode` — the same element that picks
the dispatch mode is the scope for positional variable storage, with `storeData(group, …,
parentMatchCount)` writing the group's value at the *parent's* match index and
`LocalStore.set(index, value)` making every variable an array indexed by match number.

**Our placement:** the port flattened DS3's nested groups into mode-named levels invoked by
`apply-templates`, and the group's roles split accordingly. The dispatch-container role —
including group-level `ignoreErrors`, already moved to `ApplyDirective` during E17 — lands
the new attribute in the same place: **`dispatch: strict|lax|any|classify` on the apply
directive**, defaulting from a source-level setting (strict for new configurations). The
behavioural choice tree is therefore just apply nesting, which already exists: a strict
level's template bodies can apply an `any` level, whose bodies apply `classify` levels, each
site choosing independently. One improvement falls out free: our root level is dispatched
through the source template's own apply, so the root's mode is authorable rather than
hard-wired as DS3's is.

**The match-number contract, mode by mode.** The stores' positional indexing is untouched by
strict-vs-lax — binding changes which question is asked, never how winners are counted.
The worked CSV case confirms ruling 3's shape rather than undermining it: in a data-row
level, a *consume*-marked eater swallowing a malformed field does **not** advance the column
counter, so the following field would read the wrong header — and that is correct behaviour
for stream-shaped grammars and wrong for positional ones, which is precisely why the marker
is the author's choice: a positional grammar skips a bad field with an ordinary counting
match (empty body), keeping alignment; a log grammar skips junk with a non-counting eater,
keeping its counters meaningful. `classify` templates count trivially (each at most one
match, stores at index 1). `any`-mode excision leaves counting untouched (counts increment
per match as today); its open questions are positional *attribution* after excision, which
belongs to E18's implementation.

**One contradiction found by this analysis, now resolved in §3's terms:** §3 originally said
an eater's captures still bind — but a non-counting match has no index to bind them at, and
worse, a binding at index 1 would trip E19's first-match store clearing. Proposed refinement:
**consume-marked templates may not declare captures** (compile-time error naming the
template); their bodies may still reference the match's own groups directly (an
`emit_error` quoting the swallowed content needs no store), and E19's clearing ignores them.

## Rulings (2026-08-21)

*Amended: Ruling 6's error-and-exit is superseded by design 54 §14.2 (2026-12-19), no match and one
warning; Ruling 1's `lax` selects the earliest-starting match since design 54 Q2 and the version no
longer picks the dispatch default since §10.3; `emit_error` is spelt `emit-error`; `any` and
`classify` are refused at the root (53/W11).*

1. **Compat**: both modes, in-engine — `strict` (default for new configs) and `lax`
   (DS3-faithful; migration marks migrated configs lax). Strict conversion is an authoring
   act using a trailing one-byte `consume` eater, with audited output changes.
2. **Eaters**: no new vocabulary — any match expression plus a `consume` marker meaning
   "advance, don't count".
3. **Counting**: follows from 2 — consume-marked matches don't advance the match number;
   want counting, drop the marker. The engine's only obligation is never to prune them.
4. **Error paths**: severities with `fatal`; fatal aborts the run.
5. **`minLength()` publication**: no — `*`-authored patterns legitimately smell empty;
   handle zero-advance at run time instead.
6. **Zero-advance**: resolved via §7's control-flow unbundling — `peek` withdrawn;
   `classify` mode covers legitimate non-consuming matching; zero-advance in consuming
   modes is error-and-exit. Mode table confirmed, with `lexer` promoted from deferred to
   accepted.
7. **Lints**: errors in strict, warnings in lax — *amended*: warnings everywhere until a
   lint can prove author confusion rather than suspect it (§8); the error tier is reserved
   for provable mistakes.
8. **Mode placement** (§8b): `dispatch` on the apply directive, source-level default —
   confirmed, together with §8b's refinement that consume-marked templates may not declare
   captures.

## 10. How much lax is actually load-bearing — measured 2026-11-12

Design 46 §3.2 ruled that the authoring walkthroughs teach **strict only**, lax being for
migrated DS3 configurations. That raised the question §5 never had to answer: how much of the
corpus actually depends on lax, as against merely inheriting it. The version default
(`Dispatch.effective`: strict from version 4, lax before) means no configuration has to say,
so the answer was not readable from the files.

**Method.** Every fixture project that ran lax *only* by version default — 45 of them — had an
explicit `"dispatch": "strict"` added to its `source`, and `GoldenFixtureTest` was run. The
field was set rather than the version bumped, because `version` also gates the v5 substring
base ([17-value-computation.md §7](17-value-computation.md)) and would confound the result.
Reverted afterwards; this is a measurement, not a change.

**Result: 37 of the 45 are byte-identical under strict.** The lax default is doing nothing for
them. Eight regress:

| Fixture | Shape |
|---|---|
| `native/003_multiline_regex` | field-finders in sequence |
| `projects/text_003_multiline_regex` | its text-output sibling |
| `projects/json_to_xml` | field-finders in sequence |
| `projects/win_sec`, `win_sec_xml`, `win_sec_strict` | tail extraction in a sub-parse level |
| `projects/win_app`, `win_app_xml` | as above |

A further five declared `"dispatch": "lax"` outright and were left alone by that sweep: the
`xml_to_json` trio and the `apache_httpd` pair. **Probed in turn 2026-11-12**, by removing the
declaration from all five: four of them need it — `apache_httpd`, its `challenger-switch`,
`xml_to_json_attrs` and `xml_to_json_unified` — and **`xml_to_json` does not**, its goldens
matching byte for byte under strict. Its declaration has gone; the other four keep theirs on
evidence. So the corpus now divides cleanly: **fifteen configurations say lax because they need
it** — the `win_sec` family's six including `e17/win_sec-original`, the `win_app` pair, the
`apache_httpd` pair, `json_to_xml`, the two `xml_to_json` variants, and `003_multiline_regex`
with its text sibling — and every other one is strict and says nothing.

### 10.1 The three shapes, and whether each converts

**Field-finders in sequence.** `json_to_xml`'s extractor is `"(\w+)":"([^"]+)"` applied to a
whole line; `003_multiline_regex`'s is `argc=(.+) a0=([^\s]+) (.+)`. Lax searches the line
repeatedly, picking off each field; strict finds nothing, because the line does not start with
one. **Converts idiomatically** — this is what §3's eater is for: a trailing `consume`
template eating to the next plausible start, and the strict level walks the line. No pattern
rewriting, no model change.

**Tail extraction.** `win_sec_strict`'s `filename_extract` is `([^\\]+)$` applied to a whole
path: the cursor is at the head, the wanted text at the end. **Converts by rewriting the
pattern** to `(?:.*\\)([^\\]+)$` — group 1 keeps its number, the prefix being non-capturing,
so bodies are untouched. But group 0 changes meaning, from the filename to the whole path,
which matters wherever a body selects group 0 — and `apply-templates` selects it everywhere.

*Amended by design 54 Q2 (§5.3): lax itself no longer selects by template priority over position; it
takes the earliest-starting match. What follows is DS3's selection, which no fixture was found to
depend on (54 §14).*

**Template priority over position** (§5's subtlety). **Expressible, and not advisable.**
Prefixing every pattern in the level with `(?:[\s\S]*?)` reproduces DS3's selection exactly:
asked the anchored question, a lazy-prefix match succeeds iff its body matches anywhere ahead,
and consumes prefix plus match, which is DS3's advance precisely. The costs are what rule it
out: every `group: 0` reference in the level has to be rewritten; the skip reports vanish,
the prefix now being inside a successful match, so they would have to be re-authored as
`emit_error` guarded on a non-empty prefix; `[\s\S]` is needed rather than `.` because
`dot_all` is pattern-wide; and `(?:[\s\S]*?)P` is the pathological shape — §8's lint flags
exactly it, and it defeats the anchor gates and first-byte work that §1 credits for strict's
1.36×. Converting this shape forfeits the reason to convert.

### 10.2 What is not expressible, and what already converted

`matchOrder="any"` cannot be expressed in any cursor-based mode — after the first excision the
offsets stop corresponding to the input. It is not lax, though: it is `Dispatch.ANY`, and
`Ds3Parser` refuses `matchOrder` by name, so no importable DS3 configuration reaches it.
DS3's buffer-exhaustion `RECOVERY_MODE` (§1 item 2) was never ported, so it blocks nothing.

`win_sec_strict` is the existing proof: a hand conversion of `win_sec` whose root level and
58-template `event_fields` level both declare strict, byte-identical output, 1.36× faster
(§1). Its two sub-parse levels, `filename_parse` and `cn_parse`, were left to inherit lax —
the conversion was taken where the value was and stopped where it was fiddly. One of those
two, `cn_extract`, is `^CN=([^,]+)`: already anchored, so it would convert for free. It is lax
only because nothing ever said otherwise.

### 10.3 The version default came out — ruled and done 2026-11-12

*Ruled 2026-12-20 (design 57 Q6), not yet built: `substring` becomes 1-based outright, the DS3
migration rewriting a version-3 configuration's calls, and `version` will gate nothing, where below
it still gates the substring base.*

`LAX` earns its place: eight fixtures depend on it and DS3 fidelity is an invariant. The
**version-based default** did not. It was an artefact of the kind design 46 §3.4 hunts —
semantics decided silently by a number, with 45 configurations inheriting a mode 37 of them do
not use, and one level (`cn_parse`) inheriting it against an already-anchored pattern.

**Ruled:** the version no longer decides. `Dispatch.effective` returns `STRICT` when neither the
apply site nor the source says otherwise; a configuration that wants DS3's search-and-skip says
`"dispatch": "lax"`; and `Ds3Migration` writes that word into everything it migrates, so a
migrated configuration states what it is instead of implying it. `version` now gates exactly one
thing, the v5 substring base (§10.2's note, `BodyCompiler`).

**What it took, which was more than the eight fixtures.** The first run of the engine suite after
the default flipped gave **21 failures**, and they were worth reading rather than patching:

| What failed | Why, and what it needed |
|---|---|
| `ConfigurationShapesTest` on `win_sec`'s two challenger variants, and `EngineBehaviourTest.theOriginalWinSecConfigurationStrandsLoudlyNow` | Three more lax-dependent fixtures than §10's measurement found — `challenger-perkey`, `challenger-switch` and `e17/win_sec-original`. The measurement had run `GoldenFixtureTest` only, which does not reach them. They now declare lax. |
| 13 tests across `OnlyMatchTest`, `TrailingHoleReadTest`, `KeyValueCaptureTest`, `VariablePromotionTest`, `SpanGroupsTest`, `InstrumentTest` | Tests of *other* features whose inline configurations are written in the DS3 search idiom and said `"version": 3` to get it. Each now says `"dispatch": "lax"`, so what the test pins is unchanged and the reason is legible. |
| `EngineBehaviourTest.passIsWonByListOrderAndTheSkipIsReported`, `.multilineAnchorsAreNotMistakenForStartAnchors` | Tests *of* lax semantics, which still exist. They say lax now. |
| `StrictDispatchTest.versionThreeStaysLaxAndSkipsWithAReport` | A test of the removed behaviour. Rewritten as `laxSkipsWithAReport`, keeping the half that still holds, and joined by `aVersionThreeConfigurationSayingNothingIsStrictToo` — the regression this change could otherwise have left behind. |

The lesson for the measurement, recorded because it nearly went unnoticed: **a corpus sweep that
runs one test class measures one test class.** The inline configurations in the engine's own unit
tests are part of the corpus too, and there were thirteen of them.

**Gate:** engine 1,124 tests green (one more than before, the new regression test), config,
pipeline, xmlbench, regex and `stroom-core-client` all green, checkstyle clean. The legacy family
still migrates and matches Stroom's own DS3 output, which is the invariant that mattered.
