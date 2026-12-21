# Open issues

Everything the port left open, in one place. A finding buried in a completed plan is a finding
nobody reads again, and all of these were deliberately *not* fixed while the port was running —
a port that improves things as it goes cannot be checked against the thing it is porting
([D33](../design/00-decisions.md)).

Each entry says what was seen, where to see it again, and what resolving it would involve. Refer
to them by id in commits and tests.

**Status** is one of: `open` — decided against nothing yet; `deferred` — decided, with a reason,
and revisitable; `blocked` — needs something that does not exist; `resolved` — done, the
finding's text kept below; `superseded` — a resolution overtaken by a later ruling, which stays
below it.

---

## Ported behaviour worth deciding about

These are things the Rust engine does that look wrong. They are reproduced exactly, and the
fixtures encode them, so changing any of them means changing a golden and saying why.

### E1 — A `maxMatch` template warned about everything it was told not to consume
**`resolved` 2026-08-20, by E17.**

An artifact of the inherited `A*B*C*` dispatch plus per-template reporting: the header stopped
at its limit, as instructed, and was then accused of failing to consume the rest of the file.
Under D34's `(A|B|C)*` dispatch the pass after the limit lets the next template consume, and
unmatched content is reported once per level. `001`'s message golden is now empty and `003`'s
went from nineteen false warnings to eleven.

*Corrected 2026-08-21 by the audit: those eleven were called "true errors naming genuinely
unparsed audit lines". They were not. Ten of them were a second defect this note's own framing
hid — the DS3 importer gave each sibling expression its own dispatch level, so the siblings
rescanned the same content and each accused what the other had eaten. The audit fixed the
migration shape (siblings now share one mode, as they already did at the root and in a group),
and `003`'s messages golden went from eleven to one: the first record's stray `----` line,
which the configuration's own `^----\n` cannot match once the split has stripped the newline.
The output golden did not move a byte under either shape, which is what let the false
accusations survive being frozen.*

### E2 — Both `ignoreErrors` fixtures warned anyway
**`resolved` 2026-08-20, by E17.**

The question this asked — does `ignoreErrors` on a group cover the expression that contains it
— turned out to be the wrong shape. In DS3 the flag belongs to the *container* and gates the
level it dispatches, inheriting downward; the ported engine had it on templates and gated
nothing an author would expect. Now the group's flag rides the `ApplyDirective` it generates,
the root's rides the source configuration, and both inherit down the dispatch tree. `011`
(group flag) and `012` (root flag) are both silent, matching Stroom.

### E3 — `Template.encoding` is never read
**`resolved` 2026-08-21: implemented, per the user's ruling.** A template's declared encoding
now governs its own content end to end: its delimiters are encoded to bytes in it at compile
time, its captures are normalised from it, its body's reads of the current match's groups
convert from it, and its progressive steps classify characters under it (E5). Unknown labels
are a compile-time error naming the template. The implementation also split value conversion
by provenance — only the current match's bytes are converted; stored values were normalised
at capture and now pass through untouched — which quietly fixed a latent double-conversion of
variable reads under non-UTF-8 runs. Pinned by `TestEncodedInput`: one stream, two encodings,
0xE9 is é only where declared.

*Amended 2026-09-07 by design 25 phase 1 (D43): the normalisation at capture is gone. A
captured value carries the encoding it was matched under and decodes itself, once, when a
consumer asks for text; the write path's split by provenance — a local group converts, a
stored value passes through — is gone with it, since the value carries the rule. What this
entry guaranteed stands: a template's declared encoding governs its own content, now as the
tag on every group of its match rather than as a conversion at bind. Pinned in
`TestEncodedInput` (a raw capture holds the bytes it matched; a value captured under one
template's encoding is written right by another) and `TestTypedValue`.*

Original text:

The model has it, the format writes it, no engine reads it — a per-template encoding override
does not work and never has in either implementation. Ported as modelled, because silently
dropping a field would be worse than carrying a dead one.

Resolving it means either implementing the override, or removing the field and the format's
support for it.

### E4 — A `Regex` step consumes only its match, not what it skipped
**`resolved` 2026-08-21: the step is anchored.** The user's ruling restored the design's own
intent: the step vocabulary exists so grammar can be described with atoms and combinators
instead of regexes, and the `Regex` step is a pre-compiled fragment of that grammar — an atom
beside `Tag` and `TakeWhile` (the vendored combinator design says exactly this), so it matches
at the cursor and never skips. The old behaviour was traced to its source and found to be an
API accident, not a design: the prototype's `find_bytes` returned matched bytes without their offsets,
so its caller could only advance by the match's length from the wrong place. Never used by any
configuration in either codebase. Pinned by `StepsTest`, which now asserts the atom refuses a
pattern it would have found by searching.

Original text, kept for the record:

Inside a progressive sequence, a `Regex` step searches forward for its pattern but advances the
cursor only by the length of the match — so the bytes it skipped over are neither consumed nor
part of any group, and the next step starts in the middle of them.

Pinned by `StepsTest`. Every other step is anchored at the cursor, which is what makes this one
surprising.

Resolving it means deciding whether the step should anchor, or consume through the match, or stay
as it is with the behaviour documented at the configuration level.

### E5 — `TakeWhile` predicates are ASCII, on UTF-8 input
**`resolved` 2026-08-21, per the user's ruling: accurate byte matches, dependent on template
or source encoding.** Predicates classify characters, and a character is what the effective
encoding says it is: multi-byte UTF-8 letters are letters, single-byte encodings decode
through a cached table, UTF-16 and the CJK encodings decode through their charset, and RAW
keeps the ASCII reading — bytes with no declared meaning earn none. Pinned by `StepsTest`:
0xE9 is a letter under windows-1252 and ends the run under raw.

Original text:

`alphabetic`, `alphanumeric`, `numeric` and `whitespace` are Unicode-aware over characters in the
Rust source, but it takes its byte path for every byte-oriented encoding — UTF-8 included — so in
practice an accented letter ends an "alphabetic" run.

Pinned by `StepsTest`. The matching layer already has correct Unicode classes
([D23](../design/00-decisions.md)), so the fix is cheap; it is a semantic change, not a bug fix.

---

## Fixtures whose goldens are wrong

Found when the corpus was first audited. **All four are now diagnosed, fixed at the
configuration and re-frozen under review** — the quarantine is empty. Every one turned out to be
a configuration defect; the engine needed no changes beyond what D34 had already decided.

### E6 — `win_sec` lost group identity to two dot-all flags
**`resolved` 2026-08-20. Not an engine defect; the fixture's configuration was wrong.**

The golden said `<Id></Id><Name></Name>` where the input plainly says `S-1-5-32-551` and
`Backup Operators`. The Java engine reproduced that golden byte for byte, so both
implementations agreed and neither was at fault; the `Group` template's pattern extracted all
three groups when run against the record on its own, so the pattern was not at fault either.

The templates *around* it were. Templates of a mode share one cursor, each consuming from where
the last stopped, and two patterns ended in a greedy dot under `(?ms)`:

| Template | Effect of dot-all |
|---|---|
| `Member` | `(.+)$` ran to the end of the record, consuming the Group block before `Group` was tried — and filing its text inside the `MemberDN` attribute, where the old golden preserved all of it |
| `Group` | `(.+)$` swallowed the record's tail into `GroupDomain`, which is why the second flag had to go too — the first fix alone produced `Value="Builtin\n"` |

Both are now `(?m)`. Neither pattern needs `.` to cross a newline: they spell their newlines out.

**Fixed and frozen.** The regenerated golden differs from the old one in exactly three places, all
corrections, each traceable to the input: the group id and name now appear, `MemberDN` no longer
carries the Group block, and `GroupDomain` is `Builtin` rather than empty. It is well-formed, has
the same 11 records, no raw ampersands, and its two remaining multi-line attribute values
(`Privileges`, `Accesses`) were in the old golden too and are genuine multi-valued Windows
fields. Promoted to `PASS`.

*The second flag is the reason this needed regenerating rather than reasoning about. Fixing
`Member` alone looked right and produced a newline inside an attribute; only the diff showed
it.*

*Corrected 2026-08-25 by E25: this note's "two remaining multi-line attribute values
(`Privileges`, `Accesses`) ... are genuine multi-valued Windows fields" observed the output
of a broken cleaning chain, not an authored rendering — the configuration's own
newline-and-tab replaces read a name nothing wrote. The fields are genuinely multi-valued;
their multi-line spelling was a defect, now repaired and re-frozen.*

### E16 — `win_sec`'s templates were listed out of data order
**`resolved` 2026-08-20, both halves: `win_sec` by reordering, `win_sec_xml` by anchoring —
the two fixes D34's dispatch offers, each matched to its configuration's shape.**

*Reframed by [D34](../design/00-decisions.md), then corrected: an earlier version of this note
claimed real DS3's `(A|B|C)*` "cannot strand content across a pass". Overstated. A pass is won
by list order, not buffer position, and the skip is consumed — so real DS3 SEQUENCE strands the
same blocks and merely* reports *them. The configuration was wrong under both models, the fixes
below are correct under both, and the engine's contribution was the silence that let the defect
fossilise into a generated golden. The fixes therefore stay. True order-insensitivity exists
only as `matchOrder="any"` excision (E18).*

With E6 fixed, nine empty elements and eighteen empty values remained. The cause is not dot-all
this time but something more structural, and worth understanding because it will recur in any
configuration of this shape.

**Sibling templates share a cursor, and an unanchored match consumes the prefix it skipped.** A
template matching at byte 616 when the cursor is at 441 consumes 441–616 as well, so everything
between is gone before any later template is tried. The list order therefore has to match the
order the fields appear in the data.

It did not. `ProcessID` was listed 20th but appears at byte 616; `ObjectServer` was listed 45th
but appears at byte 451 — so the entire Object block was consumed by a template looking for
something after it. The same happened three more times: the credentials block in event 4648, the
elevation and creator fields in 4688, and the password and expiry fields in 4720.

**Fixed by reordering, not rewriting.** Thirteen templates moved so that each block precedes the
one that follows it in the data. The section order is identical in all eleven records — `Subject`,
then the event-specific block, then `Process Information`, then the rest — so one order serves
them all. One further `(?ms)` had to go at the same time: `AccountWhoseCredentialsWereUsed` was
E6's defect a third time, invisible until reordering let it match at all.

Verified: 61 templates before and after, exactly one whose *content* changed, everything else
byte-identical and merely moved. The golden goes from 11 empty elements and 19 empty values to
**none of either**, is well-formed, keeps its 11 records, and every value in it is traceable to
the input.

*An approach that did not work, recorded so it is not retried: sorting all 57 field templates by
the average position of their field across records. It moved 48 of them and fixed nothing —
averaging across event types blurs exactly the section order that makes a single ordering
possible. The targeted moves are both smaller and correct.*

**`win_sec_xml` resolved 2026-08-20, by anchoring rather than reordering.** Its record types
disagree about field order — 4624 puts Subject before Target, 4720 and 4732 the reverse — so no
single unanchored order can serve them all, which is exactly the case D34's decision 2
anticipated. All 55 field patterns are now start-anchored (`^\s*<Data Name="X">…`), so a
template only matches when its field is at the cursor, with a listed-last `unclaimed_line`
template consuming any line the specific templates did not claim. Dispatch then picks whichever
field is next in the data regardless of list position: order-independent, skip-free, and the
cheap path — an anchored failure costs a prefix comparison, not a scan.

The regenerated golden fixed more than the eleven empties. **The old golden also contained
plausible-looking wrong values leaked from other records**: `administrator` (from the 4625
records) sat in the 4720 and 4732 outputs where `svc_backup` and `Backup Operators` belong, and
a stale `CORP` where the group domain `Builtin` belongs. Emptiness is detectable by an audit;
wrongness of this kind was only visible by diffing a corrected implementation's output — see
E19, which the discovery raises. Every corrected value was verified against its own record in
the input; the config diff is anchor-prefixes only, order preserved, one template added.

### E7 — `apache_httpd`'s golden was not well-formed XML
**`resolved` 2026-08-20. Both defects were the configuration's, and the repair is provably
minimal.**

Two problems, two fixes. Fifty-six of the configuration's text nodes carried a literal
backslash-n where a newline was meant — a double-escaping accident, faithfully reproduced by
both engines — now real newlines. And captured data was written into XML markup unescaped,
which is how a URL's `&` broke the document; every one of the 209 places a capture is written
into output now routes through XML escaping first, the same construction the DS3 importer
generates. Escaping happens at the output boundary, deliberately: `urlFull` is re-parsed by
five child modes, and escaping it in storage would corrupt the matching.

The verification is the strong part: the regenerated golden is **byte-for-byte equal to the old
golden with exactly the two defects repaired** — every literal `\n` made real, the single `&`
escaped — which simultaneously proves the golden's continuity and that all 209 escape routes
are transparent for values that need no escaping.

### E8 — `xml_to_json`'s golden was not valid JSON
**`resolved` 2026-08-20. One missing pair of braces in the configuration.**

The `element` template's nested branch wrote `"name":` and recursed into the children without
`{` and `}` around them — `"address":"city":"London"`, a key whose value is a key. Two text
nodes inserted around the recursion. All four lines are now valid JSON, the triple-nested
`org.dept.team` record included, and every value traces to the input. The two sibling fixtures
always did this correctly, which is what made the defect legible as a configuration slip rather
than an engine limitation.

---

## Scope deliberately not ported

### E9 — Avro, Parquet and Protobuf
**`resolved` 2026-11-24 for Avro and protobuf; `deferred` for Parquet, to
[design 42](../design/42-native-records.md).** Design 38 parses an Avro object container and
protobuf's wire format with templates and no library: `avro_users` and `protobuf_events` pass, and
`TestAvroAmplified` and `TestProtobufAmplified` hold the engine to the libraries' own reading. What
a library adds to those two — a reader schema, descriptors, nested and repeated messages — is
design 42's phase 4. Parquet is a file and not a stream, templates cannot read it, and
`parquet_cities` is the one skipped fixture; it is design 42's phase 2. The three match kinds are
not modelled any more: design 38 phase 4 deleted them, so what follows is how it was.

Each needs a large third-party library. The match variants are modelled and refused at compile
time with a clear message; their three fixtures stay vendored and are reported as skipped.
The prototype's own default-features build skips the same three.

### E10 — The compile-time optimiser
**`deferred` — and named as design 29's successor, 2026-09-09 (phase 6).**

The prototype eliminates unused captures and prunes statically-false branches. It changes work, not
output, and D33 ruled out performance work during the port. Its fourteen tests are not ported
either. Revisit alongside E12.

*Why it is next.* Design 29 moved every decision it could from run time to compile time and then
stopped at a wall it could name: the three rows still open in design 10 §2 are captures copied
whether or not anything reads them, transforms that convert bytes to `String` and back, and
sinks that encode their tags per write. Those are one question — who owns bytes, and when is a
copy made — and design 29 §4 ruled capture elimination out of *that* design on the grounds that
it removes work rather than deciding it earlier. It is the largest measured allocation the
engine makes (E43's row: 5 to 18 MB per operation of churn, `progressive` at 62× its own input),
and it is the exit E43 lists first. E44's compiled reference — one that holds its store rather
than looking it up by name — was the design beside it, and design 30 built it; the allocation
question this entry is about is untouched by that and stands as written.

### E11 — `RecordingInstrument`
**`superseded` 2026-11-24 by `TraceRecorder`** (design 18 §7, 2026-09-18), which is the shape the
authoring tool wanted: what `preview` runs with.

The `Instrument` seam is ported and tested; the recording implementation is not. Its only
consumer was the the prototype node editor, which is not being ported. Whatever authoring tool Stroom
grows will want its own shape rather than that one.

---

## Decisions the port sets up

### E12 — The engine has no performance story at all
**`resolved` 2026-11-24, by what "Where the story is now" below says: it has one, written down,
measured and gated. Of the costs listed last, the `Tag` step's is gone with the step interpreter
(design 38) and the captured copies are E10's. `open` until then — baseline recorded 2026-08-20** ([10-engine-compilation.md §5](../design/10-engine-compilation.md)):
1.5–67.6 MiB/s across the seven workloads, and one inversion — the anchored `win_sec_xml` is
3.6× *slower* than its unanchored sibling, because `^`-anchored patterns are dispatched as
unanchored searches and every attempt allocates a matcher. The two fixes are the named first
optimisation: anchored patterns dispatched `ANCHORED`, and the matcher held as a field of the
compiled node — the `CompiledProject` *is* the per-run executable graph. That first change
landed 2026-08-20 (`6582e96cd9`): `win_sec_xml` moved 1.5 → 16.2 MiB/s, the predicted order of
magnitude, with `ausearch` 3.25× and `apache_httpd` 1.38× as unpredicted bonuses from the same
mechanism and the controls flat. Change 2 (`d4935f1ddc`, dispatch
indexes owned by the graph) added 2–18% everywhere — cumulative vs baseline: `win_sec_xml`
11.2×, `ausearch` 3.8×, `apache_httpd` 1.5×. Change 3 (`08879108ae`, compiled
bodies: pre-encoded literals, classified references, transforms closed over their parameters)
added 12–31% on body-heavy workloads. Cumulative vs baseline after three changes:
`win_sec_xml` 11.0×, `ausearch` 4.0×, `apache_httpd` 1.67×, `regex_lines` 1.65× (112 MiB/s).
The outlier is `win_sec` at 5.8 MiB/s — unanchored `(?m)` scans.
Change 4 (`6131d1a371`, 2026-08-21) then retired change 1's anchor sniff: the regex library
now exits early for input-anchored patterns on its own parsed knowledge (its
06-performance-plan §1, an issue this port surfaced), and the engine asks the one honest
unanchored question — DS3's own shape — for 0–5% on the previously fast-pathed rows.
[10-engine-compilation.md §9](../design/10-engine-compilation.md) closes the arc; the next
choice stands: attack `win_sec`'s scan cost, or price E13 buffer-spanning.**

*Where the story is now, 2026-09-09.* The engine has one, and it is written down rather than
remembered. [Design 29](../design/29-compiled-decisions.md) §8 records five phases, each gated
and audited, with what each was measured to be worth; `design/benchmarks/points.md` holds the
readings, the drift envelope they have to clear, and the method — the full suite at each point,
interleaved rounds where a difference matters, and the compiler asked directly where the
question is about inlining. Design 10 §2's gap list now carries a status per row. Two things
that story says are worth repeating here, because they are about the *benchmark* rather than the
engine: a workload that does not exercise a change measures it at zero, which happened to phase 2
and was caught before building in phases 4 and 5; and a difference smaller than the box's own
drift is not a reading, which is why three of the arc's phases are recorded as unattributed
rather than credited. `EngineBenchmark` runs seven
whole configurations over 256 KiB of repeated real records, five forks, results to
`design/benchmarks/` — the regex module's discipline. The status it measures against, and the
gap list of what is interpreted rather than compiled, is
[10-engine-compilation.md](../design/10-engine-compilation.md).

Correct as far as 198 tests can show, and entirely unmeasured. The matching layer has a benchmark
suite, checked-in results and a scoreboard ([D21](../design/00-decisions.md),
[05-engine-benchmarks.md](../stroom-shapeshifter-regex/design/05-engine-benchmarks.md)); this layer has none of it. D33
deferred it until the suite was green, which it now is.

Measured since: the tagged value's one to four per cent (E43, 2026-09-08). Twenty-five places
where the graph re-reads its configuration per record are surveyed and grouped in design 29
(2026-09-08), several of them of the same order and none buying anything. Known costs nobody
has measured, listed so they are not re-derived: `Tag` steps encode their text
on every match rather than once at compile time; `apply-templates` filters the template list per
call instead of grouping by mode once; and every captured group is copied out of the buffer even
when nothing reads it — which is what E10's optimiser was for.

### E23 — Sequences: iteration, grouping, sorting and aggregation
**`resolved` 2026-08-27 — designed, ruled, built in six audited phases, and closed.**
The coverage matrix's **last** gap family; with it gone, that document no longer names a
capability this engine cannot do for log transformation or data extraction, only a routing
question (D10/E15), two unrequested XPath functions and a list of deliberate refusals.

Built: `for-each` with `as`/`sort`, `sequence`, `append`, `for-each-group` with `group-by`,
`key`/`key-get`, the five folds, `distinct-values`, `tokenize` binding a sequence, the
restored `is-first`/`is-last`, and the engine names `__index`/`__position`/`__last`/
`__group`/`__group_key`/`__group_size`. Five catalogue cases prove it byte-for-byte against
Saxon — `sequence_basics`, `aggregate`, `sort`, `keys_lookup`, and `keys_grouping`, which was
**promoted from the suite's `WALLS` to its `CASES`**: the wall documented executably in 2021
terms came down exactly as designed, by starting to fail on the day a challenger existed.

**The design's central claim held.** No third layer ([D35](../design/00-decisions.md)):
sorting is an `int[]` of store indexes, grouping and keys are one index builder read two ways,
and the folds are folds. Everything is the existing two layers with a walk over them.

**Six phases, six audits, five real defects** — which is the argument for auditing each phase
rather than the tranche. In order: a lint that covered the conditions and not the variables;
an empty `select` that crashed the compiler by the name of nothing; a sort key that could read
the enclosing walk's position; a group key treated as though it were inside the group it
forms; and — the worst kind — a **false refusal**, the chunked-root guard firing on every
sequence read rather than only on `append`, which rejected a `tokenize`-and-walk that crosses
no record boundary. Phase 5 found no defect but two decisions that were undocumented and
untested, which for a decision is the same problem: nothing distinguished them from accidents.

**One defect escaped all six audits and was found by a fixture**: [E28](#e28--an-instruction-that-named-a-variable-did-not-always-bind-it),
`tokenize` skipping its binding when its input was absent. Every phase test fed values that
were present; the catalogue cases feed XML where no field is ever absent. It took writing a
fixture in log shape — `projects/log_sessions` — and putting an empty field in it.

**Measured** (2026-08-27, quiet box, `4160bf7c1c` against `45823464dc`): the requirement is
met — all eight `run` workloads indistinguishable, so a configuration using none of this pays
nothing. Compilation costs a fixed **90–290 ns**, which is −24% of the configuration that
compiles in 292 ns and invisible in the ones that take milliseconds; `BodyScan` seeds eight
engine names instead of two and carries two more namespaces. Left alone deliberately, with the
cheaper seeding named in [16 §14.3](../design/16-sequences-and-aggregation.md) if it ever
matters. Against Saxon the result is **weaker than the design predicted and is recorded as
such**: 1.13–1.62× on the five new cases, only `sort` clearing its error bars, and
`keys_grouping` a tie — because those cases spend under 1.5 µs per unit and almost all of it
parsing and writing, so the grouping is not the dominant cost and the measurement does not
test it.

**The memory contract**, the one architectural cost, is enforced rather than described: a
configuration that accumulates nothing keeps the sliding window's bound exactly, one that
accumulates is bounded by `max-sequence-entries` (100,000 per sequence by default), and
`append` under a root that reads in chunks is refused fatally — a per-chunk summary being a
number that looks like an answer.

Original entry:

**`open` — designed and ruled in full 2026-08-25, unbuilt**
([16-sequences-and-aggregation.md](../design/16-sequences-and-aggregation.md)). The coverage
matrix's first gap family — `xsl:sort`, `for-each-group group-by`, `xsl:key`, `sum`/`count`/
`avg`/`min`/`max`, `distinct-values` — designed as `for-each`, `for-each-group`, `key`/
`key-get`, `append` and the folds, all over **store indices**. The design's own finding is
why this is smaller than it looks: the accumulator the matrix said did not exist is the
store, which has been there since the port, and post-`apply` ordering already works — what
is missing is iteration. Sorting is an `int[]`, not a reorder buffer.

Eight decisions ruled, two against the draft's recommendation (`xsl:key` built rather than
deferred; the `is-first`/`is-last` conditions E21 deleted return alongside `__position`/
`__last`). Blocked on nothing — [17](../design/17-value-computation.md)'s phase 3 landed the
comparison spine it needs for `sort`/`min`/`max`.

**The plan was refreshed 2026-08-27** ([16 §14](../design/16-sequences-and-aggregation.md)),
after design/17 shipped underneath it. Three of the changes would have stopped phase 1 on its
first afternoon: the unknown-reference refusal (17 §10) rejects this design's own six engine
names until they are seeded, so `keys_grouping`'s challenger — its acceptance test — cannot
compile before that lands; sequence names are a second kind of name the refusal has to be
taught, and §9's two checks belong inside E27's single walk rather than adding two more; and
`BodyScan.visit` is exhaustive, so every instruction this design adds is a compile error
until its reads, writes and lints are considered. One item moved in: `tokenize` binding a
sequence, ruled in 17 §16.4 and blocked on exactly this work, is now phase 2. One
scheduling constraint: **E27's compile-time measurement must be taken before this starts**,
or the merge's recovery and this design's new checks are confounded in the same walk.

### E24 — Value computation: types, casting and the function library
**`resolved` 2026-08-27 — designed, ruled, built, audited and measured**
([17-value-computation.md](../design/17-value-computation.md)). The matrix's second gap
family, closed. The engine's type system existed and was discarded at every boundary: four
`TypedValue` variants, and every transform a `List<String> → String` that erased them. Seven
phases, each audited before the next began:

| Phase | What landed |
|---|---|
| 0 | Baseline at `8286556d1d`, pinned to a commit so implementation could start ahead of the run |
| 1 | `TypedValue` through `Transforms`, `CompiledOp` and `emit`; **no golden moved** |
| 2 | Arithmetic and the string additions; `arithmetic` and `value_types` cases |
| 3 | The strict comparison spine, `as`-casts, the `eq`–`ge` naming, legacy aliases |
| 4 | The `Instant` variant and the `parse-date`/`format-date` pair |
| 5 | The unknown-reference refusal, `strict-values`, **version 5** |
| 6 | Fixture migration to 1-based, and the §16 ruling-by-ruling sweep |
| 7 | The A/B, this closure, and the matrix rescored |

**What it cost to get right.** Each phase's audit found something the tests could not: the
legacy-alias mapping was wrong twice — first on typed counters (`__match_count` binds `Integer`,
so equality must cast to string), then on the *absent* rule, where three legacy truth tables
would have silently flipped and no golden could have caught it because the corpus never
exercises them. `divide` wrapped silently on `MIN_VALUE / -1`, the one long division Java
does not throw for. `asInteger` threw mid-record on an extreme `Instant`, against the
never-throws contract. Version 5's degenerate `substring` start diverged from the XPath it
exists to align with. And phase 5's unknown-reference check, on its first corpus run, found
24 dead reads in the `win_sec` family — the privilege-cleaning chains dead since the port
(E25).

**What it is worth, measured** ([17](../design/17-value-computation.md) §13): the gate held —
every configuration using none of this vocabulary measures unchanged — and of the four new
catalogue cases, `dates` runs **8.78× faster than Saxon** and `arithmetic` **4× slower**. Two
of the design's own predictions were refuted, which is why they were written down first.

**What survives it, open:** E26 (the arithmetic exception, the one real loss) and E27 (three
compile-time body walks). Neither is a capability gap; both want a ruling and their own
measured change. Also open from the design's §16 sweep: `tokenize` is ruled to bind a
sequence and cannot until E23 lands, and run-time parameters are deferred to D10 after the
draft's premise was checked against the pipeline and found wrong — `XsltFilter` injects none,
and Stroom's context arrives through extension functions.

### E26 — The numeric casts answer "not a number" by throwing
**`resolved` 2026-08-27 — fixed and measured in `229c9dbd63`, completed in `594079468f`
after the audit found three sibling sites still paying it; the three losses became wins.**

*Filed as "arithmetic on fractional text pays a thrown exception per operand" — the symptom
the closing A/B surfaced. Retitled once the audit established the mechanism: it is the
numeric casts, which conditions and the function library reach as readily as arithmetic
does. The entry's own lesson, applied to the entry.*

`asInteger` now parses without throwing (Java's own algorithm, accumulating negatively so
`MIN_VALUE` stays representable) and `asNumber` gates its parser on the first character,
since every string `Double.valueOf` accepts begins with a digit, sign, point, `N` or `I` —
so the gate refuses only what would have thrown. Neither the contract nor what parses moves:
a differential test asserts equivalence against the two parsers it replaced across ~4050
inputs — both `long` boundaries and one past each, hex floats, `NaN`, `Infinity`, the
`d`/`f` suffixes, and non-ASCII digits, which Java reads and which `Character.digit` keeps
reading rather than an ASCII range check quietly narrowing them.

Measured, `2026-08-27-0749-37825da20d-xml` → `2026-08-27-1048-229c9dbd63-xml`:

| Case (100k) | Before | After | | vs Saxon before | vs Saxon after |
|---|---|---|---|---|---|
| `arithmetic` | 897 ms | 149 ms | **−83%** | 0.25× (4× slower) | **1.50× faster** |
| `comparison` | 289 ms | 56 ms | **−81%** | 0.93× | **4.73× faster** |
| `value_types` | 138 ms | 50 ms | **−64%** | 0.77× | **2.17× faster** |
| `string_functions` | 183 ms | 142 ms | −22% | 1.66× | 2.18× faster |

**The issue was filed too narrowly, and the numbers say so.** It was written up as an
*arithmetic* defect because that is the case the A/B surfaced; it was really a defect in the
two numeric *casts*, which conditions reach as readily as arithmetic does. `comparison` — a
case with no arithmetic instruction in it, only `as: "number"` reads and a legacy
`greater-than` alias — improved by 81%, the largest relative gain of the four, and
`string_functions` improved without being suspected at all. The lesson for the next one:
name the mechanism, not the symptom that found it.

The engine corpus is flat and **provably so**: no fixture in it uses a numeric condition or
an arithmetic instruction, so the changed casts are unreachable there. Three rows separated
at ~1.5% (`win_sec_xml` compile, `apache_httpd` run, `progressive` run) with no causal path —
one of them a compile-path row the fix does not touch — which is the same small
harness-variance separation seen in both directions across all four runs of this tranche.

*Audited 2026-08-27 (`594079468f`), and the audit found the fix incomplete — for exactly the
reason the paragraph above had just given. Having written "name the mechanism, not the
symptom", the fix then reached only the two casts the benchmark pointed at, leaving three
sibling sites answering "not a number" by throwing: `Transforms.number`, a published
instruction of the function library one method away in the same file; the
replacement-expansion group index, which cost an exception on **every** `$name` expansion,
per match; and `parse-date`'s epoch arms, once per record. The root cause was structural
rather than inattention — the non-throwing parse was a **private helper inside
`TypedValue`**, so no other site could reach the cheap answer even in principle. It is now
`Numbers`: one home, four callers, with the class comment recording why it lives there.
Equivalence is asserted differentially across all four sites. The DS3 config-load parses
(`Ds3Parser`, `LegacyRefs`) are deliberately left throwing — once per load is not the same
problem, and sweeping them up for symmetry would be a change with no reason behind it.*

*The completion is **not measurable on the current corpus, by construction**, and its
attempted measurement is void: no catalogue case feeds malformed input to any of the three
sites — `string_functions` and `value_types` hand `number` only well-formed text (and
`value_types` guards it behind a `[0-9]` match), `dates` parses valid epoch millis, and no
case uses a named-group regex replace — so the throwing path is never reached and there is
nothing to speed up. The run taken to check this (`2026-08-27-1231-594079468f-xml`) landed on
a busy box and is recorded as a comparability break in the benchmarks README rather than
read. The value here is latent: it appears on real data with malformed fields, which the
corpus does not have, and the headline numbers above — which came from the casts — are
unaffected either way.*

Original text:

**`open` — found and priced 2026-08-27 by design/17's closing A/B**
([17-value-computation.md §13](../design/17-value-computation.md)). The `arithmetic`
catalogue case runs **4× slower than Saxon** (897 ms against 223 ms at 100k units), the one
loss in a tranche whose other rows are wins or parity, and the cause is measured rather than
supposed. A probe over identical shapes:

```
whole-text operands  ("3", "20")     42 ns/op
fractional operands  ("3", "19.5") 3450 ns/op     <-- 82x
already-typed        (Int, Real)      27 ns/op
```

`TypedValue.asInteger()` honours the total-cast contract — every cast is total and never
throws (design/17 §2) — by calling `Long.valueOf` inside a `try`. So an operand that is not
*integral text* constructs a `NumberFormatException`, fills in its stack trace, and has it
discarded; `Transforms.fold()` then re-parses the whole operand list through `numbers()`,
paying it a second time. `19.5` and `-2.5` are ordinary log data — prices, rates, durations —
so this is the common path for fractional arithmetic, not an exotic one.

The contract is right and should not change: absent-not-throwing is what makes messy data
survivable. What is wrong is implementing it with an exception. Resolving it means deciding
the numeric kind *before* committing to a parse that can throw — inspecting the text for a
decimal point and exponent, or a non-throwing parse — so the fractional path costs a scan
rather than a stack trace. Local to `TypedValue`, with `TestTypedValue`'s casting table
already pinning the behaviour that must not move.

Recorded rather than fixed at the point of discovery, per the engine's own rule that
optimisation follows the baseline one measured change at a time (E12): the fix wants its own
before-and-after, and the before is `2026-08-27-0749-37825da20d-xml.json`.

### E27 — Compilation walks every template body three times
**`resolved` 2026-08-27 (`3dd0d3cc9a`) — one `BodyScan` pass. Measured 2026-08-27, and the
merge recovered what it was meant to:** at `4160bf7c1c` against the post-merge
`2026-08-27-0738-37825da20d-engine` run, `csv_header` compile is **+20.5%** and `regex_lines`
**+1.9%**, both clear of their error bars, with `progressive` indistinguishable and every
run-side workload unchanged. This was the measurement [16 §14.2](../design/16-sequences-and-aggregation.md)
pinned to a commit rather than to the calendar, so that E23 could start without waiting for a
quiet box; the pin worked, and the number was taken four days of work later against exactly
the commit it named.

Original entry, written when the number was still owed: one `BodyScan` pass, with the
compile-time number deliberately unmeasured. Two of the three checks decide as they go; the refusal cannot,
since a read in the first template may name what the last one writes, so reads are collected
and judged against the finished write set afterwards — which is also what lets one walk
replace the two that check needed by itself. The observable order is preserved: every lint is
emitted before any reference error is thrown, and the substring warning still comes last,
after the refusal that can prevent it.

**The repair is not the microseconds.** `BodyScan.visit` is exhaustive over the sealed
`Instruction` hierarchy with **no `default` arm**, so an instruction added to the vocabulary
without being considered here is a compile error — where before it was three separate
switches that would each ignore it in silence. The vocabulary grew by sixteen instructions
during design/17, which is precisely when three silently-incomplete switches would have
bitten. The same now holds for `Condition`.

*Audited 2026-08-27. One drift found and corrected: the merged walk read a template's
**captures before its guard**, where the three separate checks read guard first — which
decides nothing about whether a configuration compiles, but does decide *which* unknown name
a template with two of them reports. Restored, with the reason written at the site so a
later tidy does not undo it. Everything else compared clean, path by path against each of
the three originals: the same names bound, the same references collected (including guards
and both capture-source shapes), the same lint sites, the same key-value stand-down, and the
same reporting order — lints during the walk, the refusal in `report()` before the substring
warning that the refusal can prevent. Coverage is now pinned rather than reasoned about:
`TestReferenceCheckBindings` (then `BodyScanBindingsTest`) compiles one configuration per binding instruction, each writing a
name and reading it straight back, and was mutation-checked — dropping `format-date`'s bind
fails it by name. 362 engine tests.*

**What is not verified:** the −38% this issue was filed for. The box was busy when the fix
landed, and the previous run taken on a busy box is already checked in as unreadable
(`2026-08-27-1231`); taking another would repeat a mistake this repository has now documented
twice. Resolved on the shape it was filed for — three walks becoming one, verified by
reading the code and by the tests — with the timing owed on a quiet box. If it is ever taken
and the compile rows have not recovered, this entry is where to reopen from.

Original text:

**`open` — found 2026-08-27 by the same A/B.** `Compiler.compile` now makes three
independent full walks of every template body — `comparisonChecks` (design/17 §8's lint),
`referenceChecks` (§10's unknown-name refusal) and `substringVersionCheck` (§7's bump
warning) — each added by a different phase, each visiting the same tree.

On configurations whose compile is otherwise trivial it is plainly visible:

| Config | Baseline `8286556d1d` | Close `37825da20d` | |
|---|---|---|---|
| `csv_header` | 1008 ns | 1634 ns | **−38%** |
| `progressive` | 203 ns | 284 ns | −28% |
| `regex_lines` | 6807 ns | 7231 ns | −6% |

Every configuration where real regex compilation dominates — `apache_httpd`, the `win_sec`
family, `ausearch` — is indistinguishable, and compile is a once-per-load cost by design
("compile once, run per input"), so 0.6 µs added to a pipeline load is nothing anybody will
feel. This is filed for the **shape**, not the magnitude: three walks is where a fourth check
becomes four walks, and the checks are only going to accumulate as the vocabulary grows.

Resolving it means one walk that feeds several visitors, which is also the natural home for
any later check. Cheap, and worth doing before the next check is written rather than after.

### E13 — The window should slide, as DS3's does; the bounded contract stays
**`resolved` 2026-08-21.** The root level streams through a sliding window: consumption
advances an offset, and the window compacts and refills only when a match runs into its edge
with input unread, or when a pass finds nothing and more input might complete a record — DS3's
semantics at none of DS3's per-match compaction cost. Match counts live for the whole stream,
so minimum-match is judged once at the end; the truncation warning fires exactly as before for
a match that swallows a full window. Whole-buffer inputs and the non-consuming root dispatches
(classify, any) keep the window-at-a-time path. Pinned by three behavioural tests, including a
record that straddles a read boundary and parses. The zero-advance error replaces DS3's
recovery mode, per D36: no silent half-buffer skips. Known price, convicted by a same-hour
A/B ([10-engine-compilation.md §12](../design/10-engine-compilation.md)): 8% on
`apache_httpd` alone, six workloads flat, mechanism undiagnosed after two eliminated
theories — an open profiler-diff item, not a mystery to forget.

Original scoping note, kept for the record:

The desirable contract is DS3's and is not in question: memory bounded by a user-set buffer
size, a single match must fit the buffer's capacity or fail (DS3 pairs the failure with its
recovery mode), and those bounds are behaviour and performance guarantees. What differs is
the window's motion. DS3 consumes from the front and **refills to capacity every round**
(`reader.fillBuffer()` inside the pass loop) — a sliding window, so chunk boundaries are
invisible and only genuinely oversized matches fail. Our port reads **fixed independent
chunks** and abandons each unconsumed tail: a record well within capacity fails if it merely
straddles where a chunk happened to end, making failures depend on stream *position* rather
than record *size* — something no author can reason about.

Resolving it means a sliding refill under the same bounded contract: carry the unconsumed
tail, refill behind it, report unmatched content only when the window is full and nothing
matches or at end of stream — DS3's own shape. One D36 interplay to decide during
implementation: DS3's recovery advance is an implicit cursor movement, which the strict
world would express as an error (or fatal) rather than a silent half-buffer skip. Compaction
cost gets the usual treatment: benchmark either side.

Input is read in buffers and a match never crosses one, so a configuration's buffer size is also
the largest record it can handle. This is the prototype's limitation, kept on purpose so that golden
parity meant something. (The matching layer's `NEED_MORE_INPUT` answer that once served
exactly this case retired with D37; a sliding-refill fix now has to detect the boundary
itself, which the executor's own buffering already does.)

Pinned by `TestEngineBehaviour`, so the current behaviour is a test rather than an assumption,
which is what makes the change safe to attempt.

### E14 — Whether the textual step subset should be lowered onto the combinator layer
**`resolved` 2026-11-24, by [design 38](../design/38-one-composition-library.md): it was, and the
step interpreter was retired (phase 4, `2f56daf088`).** Before that:
**`open`, reframed by [D34](../design/00-decisions.md) — now purely an optimisation question.
Waited for E17, which resolved 2026-08-20; nothing gates it now but E12's ordering.**

The original framing said the steps "could not" be lowered because they are possessive. Wrong:
**atoms are semantics-neutral** — `comb` compiles the same vocabulary into the HIR and gets full
backtracking, while the step interpreter drives the same atoms with PEG commitment. The
semantics belongs to the driver, and D34 has now *chosen* PEG commitment for the step layer as
the design, not an accident.

So what remains is speed: lowering the textual subset (`Tag`, `TakeWhile`, `Choice`, `Repeat`…)
onto `comb` would reach the tiered engines instead of an interpreter, and would need the
lowered form to preserve PEG semantics — atomic groups and possessive quantifiers express
exactly that, and the fancy tier supports both. `StepsTest` pins the commitment behaviour so a
lowering that silently widened what matches fails loudly. The binary atoms cannot lower and stay
interpreted regardless.

### E15 — What the output sink's other implementation is
**`resolved` 2026-09-03 — answered by [design 20](../design/20-sax-output.md): SAX, and the
second implementation is `ShapeshifterParser`'s parse-and-forward (design 21 phase 1), with the
native event sink to follow in phase 2 under E31. Was `blocked` on
[D10](../design/00-decisions.md) since 2026-08-17.**

Configurations describe their output as bytes that happen to be XML. A Stroom pipeline element
will want something else — SAX events are the obvious candidate and explicitly not the only one.
Every write already funnels through `OutputSink`, so this is one place to answer rather than
twenty, but the question itself belongs to the pipeline module that does not exist yet.

---

## From the semantics discussion (D34)

### E17 — Implement `(A|B|C)*` dispatch and DS3-shaped reporting
**`resolved` 2026-08-20.** The write-up is [09-engine-semantics.md](../design/09-engine-semantics.md),
including what landing it taught.

The executor dispatches each level as iterated ordered choice; skips and unmatched content are
reported in DS3's shape, gated by the container's `ignoreErrors` (directive or source), which
now inherits down the tree. Every output golden survived — the ratchet caught one dependency
(`018`), which exposed that guards must be evaluated at level entry, while the scope still
describes the parent, exactly as DS3's parent-count parameter implies. Message goldens
regenerated under review: `005` and `014` now match Stroom's own record in count, severity and
substance. E1 and E2 closed with it. Three new tests pin the semantics: interleaved records
dispatch `[A:1][B:2][A:3]`, a pass is won by list order with the skip reported, and the
original `win_sec` configuration strands loudly — with real data.

### E18 — `matchOrder="any"` (excision) is not modelled
**`resolved` 2026-08-21.** The mode itself landed with E20 (`dispatch: "any"`, DS3's excision
semantics, behaviourally pinned). The original-order win_sec fixture question is closed by the
user's ruling: the current fixture stays as E16 left it — ordering is an authoring concern for
whoever writes the next version — and `win_sec_strict` already serves as the optimally-authored
comparison fixture, byte-identical output included.

Original text:

Real DS3 has a second dispatch mode in which the matched span is *excised* from the buffer and
the skipped prefix survives for other expressions. The the prototype importer silently dropped the
attribute, no corpus configuration uses it, and D34 defers it until a real configuration needs
it. If it arrives, it is a dispatch variant, not a new engine.

**The acceptance fixture already half-exists.** `win_sec`'s original template order — the one
E16 replaced — reads like it was authored *assuming* order-insensitive dispatch, which is
exactly what excision provides. So when this is implemented: take the current patterns in the
original order (`git show 6907ad310c:…/win_sec/project.json` for the order; the three dot-all
fixes must stay, because excision cannot rescue a swallow that happens *inside* a match). Under
`matchOrder="any"` that config must extract everything; under D34's sequence dispatch the same
config strands, with reports (E17's test). One config, both modes pinned. No commit ever held
exactly this combination — the third flag fix landed with the reorder — so it is reconstructed,
not restored.

### E19 — A capture not re-matched keeps the previous record's value
**`resolved` 2026-08-20 — half fixed, half pinned, split exactly where DS3 splits it.**

Reading DS3's `storeData` settled the lifecycle: a var's stores are cleared on the **first store
of a new match sequence** (`parentMatchCount == 0 → clearStores()`), and never otherwise. That
divides the leak into two cases with different verdicts:

- **Fewer matches than the previous record** — DS3's clear wipes the old sequence before the
  new one stores, so the previous record's tail is unreadable. Our engine only overwrote index
  by index, leaving the tail for `latest()` to find. **A real divergence, fixed**: a template's
  first match of a dispatch now clears its captures' stores, mirroring DS3 exactly. The fix is
  mutation-tested — with the clear disabled, the regression test reads the stale tail.
- **No match at all** — DS3's clear lives inside the store path, and a template that never
  stores never clears. **DS3 leaks here too.** The behaviour is faithful and is now pinned by a
  test as documented semantics rather than an accident: `administrator` in the old
  `win_sec_xml` golden was this case. A configuration that does not want it anchors its
  patterns or guards its references.

No fixture golden changed, which is itself confirmation: the legacy goldens came from Stroom,
which has the clear — a fixture exercising the divergence would have been failing parity since
phase 4.

Residual, deliberately out of scope: `Variable` and named transform results are stored the same
way and can tail-leak in the same shape, but they are XSLT-side constructs with no DS3
counterpart to be faithful to, and every corpus use reads them at the current match index where
no leak is possible. If one ever reads `latest()` across records, this entry is the precedent
for what to do.

**That happened. See [E28](#e28--an-instruction-that-named-a-variable-did-not-always-bind-it).**
Design/16's iteration removed the "reads at the current match index" premise this residual
rested on, and design/17 multiplied the instructions that name a result. E28 is that precedent
being applied.

**Addendum 2026-08-21, from the coverage catalogue's `modes` case:** the pinned no-match case
is now demonstrated at authoring level. A first draft captured each `EventDetail` branch into
its own optional variable and `exists`-tested them at a trailing emit template; a record whose
branch template never matched read the *previous* record's value straight through the test
(event 2 reported event 1's `Logon` as its action). The idiom that avoids the trap: decide the
branch at dispatch time — the matching template emits its own output from current-match groups
— rather than exists-testing optional captures after the fact. `nasty_xml`'s `deep` variable
is the same shape and passes only because its optional field sits on the last entry; the live
byte-parity contract would catch any reordering, so it stays as-is, noted here.

**Addendum 2026-09-14: the pinned half is being replaced, not un-pinned.** This entry was
rediscovered as [E49](#e49--a-capture-holds-the-previous-records-value-when-this-record-did-not-overwrite-it),
which proposed clearing at dispatch entry instead. That was built, broke four golden fixtures —
`win_sec`, `win_sec_strict`, `win_app`, `win_app_xml` — and was reverted, because the pinned half is
DS3's own behaviour and the goldens record it. **Read E49 before reopening this.**

The real answer is that the lifetime should be *declared* rather than inferred from where a
template sits, which is what `design/35-one-binding-with-a-lifetime.md` does: the DS3 migration
declares on the source, giving run lifetime and reproducing `root.clear()`-once-per-parse exactly,
while a native configuration wanting per-record lifetime declares on the record template. Both
become statable, and the split this entry had to make — half fixed, half pinned — stops being a
split. The residual above about `Variable` and transform results tail-leaking is the same missing
declaration, and design 35 covers it too.

**Addendum 2026-09-14, design 35 phase 3.** The two halves are now two declarations. The clear
stays as the capture's own rule on a *list*: a template's first match of a sequence restarts the
lists its captures fill, which is DS3's `parentMatchCount == 0` and cannot be replaced by
restore-on-exit for a list declared for the run. The pinned half is a declaration on the source —
a scalar declared there lasts the run, and a record that never binds it reads what the last one
bound. The test that pinned it says so, and a list-declared twin holds the clear.

**Closing addendum 2026-09-14, design 35 phase 5.** Closed by construction. There is no store to
leak from: a name holds what its declaration says, for as long as the execution it is declared on.
DS3's carry-over — a field a record does not write reads the last one that did — is what a
declaration on the source means, and `win_sec` rewritten under the model keeps it that way with
two maps declared there; the per-sequence restart of a capture's list is the capture's own rule
and is pinned. Nothing about a lifetime is inferred any more, so nothing about one can surprise.

### E20 — Strict dispatch: the cursor moves only by matching at it
**`resolved` 2026-11-24: what it lists as remaining, the E18 original-order fixture question, E18
records as closed by ruling on 2026-08-21.** Before that:
**`in progress` — core implemented 2026-08-21: modes strict/lax/classify/lexer live, `consume`
and `emit-error` live, zero-advance errors, version-gated defaults (v4+ strict), validation
and lints; `TestStrictDispatch` covers it behaviourally. Update, same day: `any` implemented
(DS3's excision, list-priority over data position, attribution goes dark after the first
excision rather than lying); four fixtures landed — `win_sec_strict` (the lax config converted
with two dispatch attributes and two line eaters, **byte-identical output**), `strict_kv`,
`classify_alerts`, `lexer_tokens`; benchmark workload `win_sec_strict` added as the direct
A/B. The measurement landed clean
(2026-08-21-1323): strict 1.36× over lax on win_sec, byte-identical output — the
order-of-magnitude expectation amended honestly in both design docs, the headroom now named
(the library's anchored entry refuting on its first byte before setup — regex 07 Phase 5,
nothing published; the compiled-level candidate table first named here is withdrawn unless
the per-call scaffolding is what remains after that). Remaining: the E18 original-order fixture
question only**
([design/11-strict-dispatch.md](../design/11-strict-dispatch.md)). Implicit cursor movement —
skip consumption, recovery advance, the zero-advance quirk — replaced by authored eaters
(`consume: line` / `bytes(n)` / `until`) and authored error-emitting paths; dispatch asks only
the anchored question in strict groups, dissolving the unanchored-search cost structure
instead of engineering around it. Key constraint found while drafting: migration cannot
silently replace search mode, because DS3's winner selection is template-priority-over-
position while a strict group with an eater is position-priority-over-template — the E16/E18
territory. Blocked on the doc's seven numbered decisions.

### E21 — `is-first`/`is-last` conditions read a flag nothing sets
**`resolved` 2026-08-21 — ruled: deleted, both same-day.**
Found by the coverage catalogue's `adjacent_groups` case: `Conditions` evaluated
`IsFirst`/`IsLast` against `__foreach_is_first`/`__foreach_is_last`, variables no dispatch
mode ever sets — ported vocabulary whose the prototype context did not survive the port. **Ruling:
delete until a case needs for-each positional index and count semantics.** The conditions,
their evaluator arm and its flag reader, and the `is-first`/`is-last` codec spellings are
gone; the `equals`-on-`__match_count` idiom (proven by `adjacent_groups`) is the documented
way to test position. If a case ever demands richer positional vocabulary, this entry is
where the deleted shape is recorded.

The same ruling settled the case's second finding: **`substring` stays 0-based, documented,
not aligned** to XSLT's 1-based — faithful to the ported transform library and existing
configurations. The trap note lives in `Instruction.Substring`'s javadoc and the matrix.

### E25 — The win_sec family read names nothing wrote; the cleaning chains were dead
**`resolved` 2026-08-25, found by design/17 §10's unknown-reference check on its first corpus
run — repaired at the configurations and re-frozen, per the user's ruling.** All three
win_sec configurations carried reads of the prototype node-editor display names — `Var:
privilegesClean`, `Var: subjectSID` and eight more, 24 read sites — where the port should
have carried the variable ids they aliased. Every one read absent forever: the
privilege/access cleaning chains (newlines to a space, tabs deleted) had been authored,
ported, and dead the whole time, and the six trim templates trimmed nothing. The output
consequence was exactly the multi-line attribute values E6's audit note called "genuine
multi-valued Windows fields ... in the old golden too" — true about the fields, wrong about
the spelling: the cleaner that would have flattened them was broken, in the prototype as here, so
both engines agreed on defective output and the golden froze it. Repaired by mapping each
display name to its intended source (the adjacent UUID variable for the cleaning chains, the
template's own capture for the trims), goldens regenerated and diffed: the only movement is
the four multi-line values collapsing to clean single lines — the trim repairs are
output-neutral because the capture groups already exclude the whitespace. The historical
copy under `e17/` is patched identically, since its subject is stranding, not references.
The check that found this stands down for configurations with key-value captures, whose
names are read out of the data and cannot be known statically.

*The phase 5 audit added the second layer: the six trim templates' repaired reads bind
names that nothing reads either — the artifact ran in both directions, display-name reads
and unread binds — which is why their repair was provably output-neutral. The trims stay
as faithful ported shape; deleting them is beyond the repair ruling's scope.*

### E22 — Charset fallback chains substitute near-equivalents silently
**`resolved` 2026-08-21: pinned and made loud, per the user's ruling.** the prototype parity is no
longer a constraint — the port is done, and divergence from here is a choice this
implementation gets to make — and exotic encodings are accepted as something to be dealt with
outside the engine. That removes the only argument for keeping an approximate fallback. The
approximating names are gone: `SHIFT_JIS` resolves `Shift_JIS` or nothing, `WINDOWS_874`
resolves its own spellings or nothing, and the remaining multi-name entries are alternative
spellings of one charset rather than neighbours. A declared encoding this runtime lacks is now
refused by name at compile time from the template path too, which is where the hole actually
was: the source path already refused it, a template's `encoding=` did not, and would have
reached `new String(bytes, null)` at run time. An encoding now decodes exactly what it says, or
the configuration naming it does not compile.

Original text:

`Encoding`'s multi-name entries treat their later names as interchangeable, and they are not:
`SHIFT_JIS` falls back to `windows-31j` (differs on the NEC/IBM vendor rows) and
`WINDOWS_874` to `TIS-620` (lacks the 0x80–0x9F assignments), so a slim runtime without
`jdk.charsets` decodes differently from a full JDK with no message — at odds with the
compile-time refusal of unavailable encodings. Also worth settling against the prototype: if it used
`encoding_rs`, its `shift_jis` *is* windows-31j, so preferring JDK `Shift_JIS` first may
itself diverge from ported parity on extension characters. The approximation is now documented
on `Encoding.charset()`; the open question is whether to pin one name per encoding and fail
loud, and which Shift JIS mapping parity actually requires.

### E28 — An instruction that named a variable did not always bind it
**`resolved` 2026-08-27, found by the `log_sessions` fixture on the day it was written.**

A log line whose `tags` field was empty was given the **previous** line's tags. `tokenize` with
a `name` skipped its binding when its input resolved absent, so the name still held the last
record's pieces and the `for-each` over it walked them. Every existing test missed it: the unit
tests bind from values that are always present, and the nine catalogue cases feed well-formed
XML where every element carries every attribute, so no field is ever absent in them.

The rule it exposed is one line — **naming a variable binds it, absence included** — and the
engine already kept it in the sequence arms and not in the scalar ones. `distinct-values` and
`key-get` bind unconditionally; `tokenize`, `parse-date`, the folds and every `Transform` (the
whole design/17 function library) guarded the *bind* with the same `!= null` that correctly
guards the *write*. Writing nothing is right — that is the "empty is absent" rule. Leaving the
name alone is not: a reference with no index reads `latest()`, so an untouched name answers
with whatever answered last.

Fixed in one place, `Executor.emit`, which now clears the name at the match index when the
value is absent instead of returning; the four arms call it unconditionally. `tokenize` binds
the empty sequence, which a walk runs over zero times. Two regression tests, both
mutation-checked; no golden moved, which is the confirmation that nothing depended on the
stale read.

Design/16's iteration is what made this reachable and what makes the fix sufficient where it
matters: inside a walk the enclosing match index does not move, so every entry binds the same
cell, and clearing that cell is a real clear. Across *records* the index advances and
`latest()` still falls back to the previous match — a named result now behaves exactly as a
capture that did not match already does (`Store.remove`), which is E19's pinned, DS3-faithful
half. That is deliberately not changed here: it is one rule for both, rather than a special
case for one. A configuration that does not want it uses the idiom E19's `modes` addendum
names — decide at dispatch time rather than testing an optional value after the fact.

**Swept the same day.** One bug caught by accident says nothing about its neighbours, so the
whole design/17 library was put through the case that caught this one:
`TestAbsentAndMalformedValues` runs all 28 value-producing instructions over a present value, an
absent one and a malformed one, written and bound, with the absent record between two that have
values. Nothing else was wrong — every instruction writes nothing and binds nothing for an
absent input, answers a malformed one with absence rather than an exception, and raises no
message at all. The edges are pinned in the same file (division by zero, `MIN_VALUE / -1` and
overflow, code-point counting and cutting, XPath's substring bounds, `round` half towards
positive infinity). Mutation-checked: reverting the fix in `Executor.emit` fails 24 of the 28.

**Addendum 2026-09-14, design 35 phase 3.** Subsumed: a named result assigns the scalar it names,
absence included, so there is no match index to fall back across. `Body.emit` binds through one
method for scalars and lists alike; the "reads at the current match index" premise is gone with
the store.

**Closing addendum 2026-09-14, design 35 phase 5.** Closed by construction. Naming a result binds
it — absence included — because a named result is a `put` into a declared scalar, or a value
appended at the match's position of a declared list, and there is no other cell for a stale answer
to sit in. The fold and transform results that the DS3-shaped fixtures had declared as lists and
read at the current match are declared as the scalars they are.

### E29 — Regex steps ignore the template's declared encoding
**`resolved` 2026-08-28, same day it was found — phase 3 of design 19.** The regex library
took its encoding parameter and its single-byte table lowering, `RegexEncodings` maps this
vocabulary onto the library's at one seam, the interned patterns key by (text, encoding)
because one source text under two encodings is two byte machines, and a windows-1252
template's regex now matches the `E9` its feed actually carries — pinned by
`TestEncodedInput`, whose old refusal cases became the capability tests the refusal was
holding the door for. The refusal itself narrows rather than retires — twice, the second
by the same-day audit: RAW until phase 4 and the transcode family by design, and only for
the match vocabulary, because guards' conditions and body replaces match resolved values
whose internal form is UTF-8 whatever the feed carries — two of phase 0's four carriers
never needed refusing. Originally: found 2026-08-28, during the D38 encoding discussion. E3 gave templates a declared
encoding, and two of the three matching vocabularies honour it: delimiters compile their byte
forms through it, progressive steps classify characters under it at run time (E5). The third
does not: `Compiler.compileMatch` receives the resolved template charset and compiles regex
steps with `BytePattern.compile(pattern, flags)` — no encoding, because the regex module's API
has nowhere to put one; its lowering is hardwired UTF-8. So a `windows-1252` template's regex
matches UTF-8 byte sequences against 1252 bytes: `[é]` compiles to `C3 A9` and can never match
the `E9` the feed actually carries — and under D38's strictness `.` refuses the byte outright,
since a lone `E9` is not well-formed UTF-8. `RAW` templates are mis-served the same way. This
is a silent approximation of exactly the kind E22 rules out: the configuration asked for one
thing and got a neighbour, with "no match" standing in for "cannot do that".

Resolving it is the regex module's encoding parameter (regex design 01 §4.0–4.5: UTF-8, a
256-entry single-byte table, or `RAW` identity — the module is dependency-free, so it takes its
own encoding shape and the engine maps its `Encoding` onto it). Until that lands, the honest
stopgap is a compile-time refusal by name in `compileMatch` for any template whose effective
match encoding is not UTF-8-compatible and whose match or steps carry a regex — pending a check
of what existing fixtures that breaks, which is itself evidence of how much the gap is leaned on.
The phased plan for the whole of it, stopgap through `\BHH`, is
[design 19](../design/19-encoding-plan.md); this issue is its driver, closes at its phase 3,
and carries the stopgap from its phase 0.

---

## What Stroom integration needs (opened 2026-08-28, the owner)

Three capabilities the engine does not have and a Stroom deployment will want. Each needs a
design before code; each is recorded here so the shape of the gap is written down rather than
remembered. They are independent of one another and of the port's own backlog.

### E30 — SAX events as input
**`resolved` 2026-09-04 for the mid-pipeline shape; the input *streaming* contract it assumed
is corrected in [design 23](../design/23-streaming-contract.md) (the elements held input whole
where the engine streams — a terabyte-scale defect). Designed, ruled and built in
[design 22](../design/22-sax-input.md),
all three phases the same day: `ShapeshifterFilter`, events in through a bounded pipe to the
engine on a worker thread and events out on the pipeline's; the native event path for
structured configurations in both elements, streaming at both ends; and `preserveWhitespace`,
the faithful image for a document whose whitespace is its own.**

The engine reads bytes: `Shapeshifter.run` takes an `InputStream`, and `Executor` *pulls* —
filling a `bufferSize` window, probing exhaustion through a `PushbackInputStream`. SAX pushes.
Something has to invert that, and the choice is the design's first question:

- **Serialise first.** Write the events into a byte array, then run as today. Simplest, and the
  engine's contract is unchanged; the cost is holding the whole document.
- **Adapt with back-pressure.** A bounded queue or pipe between the SAX producer and the
  executor's pull, on its own thread. The pull design survives; the costs are a thread per run,
  error propagation across it, and instrument-ordering care.
- **Make the executor feedable.** Invert the engine itself. This is the shape D37 retired for
  the regex library, and for the same reason — every consumer paid for a mode with no user.

The harder question is not the plumbing, though, and the design should lead with it: **what byte
image does an event stream have?** The configuration matches text. Once the original bytes are
gone, the serialisation has to choose prefix bindings, attribute order, whitespace, entity forms
and self-closing versus paired tags — and configurations will be written against whatever it
chooses, so it is a compatibility contract, not a formatting preference. Canonical XML (C14N) is
the obvious candidate precisely because it has already answered these questions.

The alternative worth naming and rejecting explicitly rather than silently: matching the *event
stream* — element names, paths, attributes — as a second matching vocabulary beside bytes. That
is a much larger design, it splits the engine's model in two, and the fixtures show the text
route already works (`xml_to_json` matches serialised XML today).

### E31 — SAX events as output
**`resolved` 2026-09-04 for the vocabulary and the sinks; the output *streaming* contract —
text output held whole, and where the text→SAX bridge belongs — is reopened by
[design 23](../design/23-streaming-contract.md) §3b for a separate output round.
Design 21's five phases are done: parse-and-forward, the document
and element, the two sinks and the structural instructions, the migration on them, and
attribution by currency with input locations for stepping. Designed 2026-08-28 in
[design 20](../design/20-sax-output.md); ruled in full
2026-09-03 (design 20 §10, eleven rulings); planned in [design 21](../design/21-sax-bridge-plan.md),
five phases with tests and gates. Phase 1 done 2026-09-03: `ShapeshifterReader` in
`stroom-shapeshifter-pipeline` parses and forwards, and produces live DS3's events for 20 of 22
legacy fixtures, the two exceptions being E33's. Phase 1b done the same day: `ShapeshifterDoc`,
its store and resource, and the `ShapeshifterParser` pipeline element, proven in a real pipeline.
Phase 2 done 2026-09-04: `element`, `attribute`, `namespace` in the model, `XmlByteSink` and
`SaxEventSink` interpreting `write` by container, the compiler's ordering check, and the
structured `event-logging:3` fixture agreeing event for event on both sinks. Phase 3 done the
same day: the migration writes structure, no configuration in the corpus escapes XML by hand,
every legacy fixture is byte- and event-identical to Stroom's DS3. Both paths, phased: parse-and-forward first (design 21
phase 1), structured emitters second — `element` and `attribute` containers, `namespace` a
leaf, `text`/`value-of` untouched with `OutputSink` interpreting `write` by the container it
is in — byte-identical to today's goldens as the gate. Bridging to SAX is optional — the
deployment picks the sink, the byte path stays for every non-XML configuration. E15 unblocks
on this.**

`OutputSink` exists for exactly this and says so in its javadoc: every write funnels through one
interface so the second implementation is one place to answer. What it does not solve is that
**the instructions emit text** — and design 20 found the cost of that twice over while it was
being written: `apache_httpd`'s configuration carries **244 `translate` steps** whose only job
is to escape `& " < >` by hand, and `Ds3Migration` generates a `translate` per captured
attribute value to do the same (correct — goldens 002/007 pin it — but machinery Stroom's own
DS3 never needed, because it emits events and the serialiser escapes by construction). `Text` and `ValueOf` write bytes that happen to be XML; nothing
in the model names an element, an attribute or a namespace. So the design chooses:

- **Parse and forward.** Serialise as today, parse the bytes, emit events. Configurations are
  unchanged and the whole corpus keeps working; the cost is a parse of everything the engine
  just wrote, and ill-formed output becomes an error at a confusing distance from its cause.
- **Structured emitters.** New instructions (`element`, `attribute`, `namespace`, `text`) that
  emit events directly, with the byte sink serialising them when the target is bytes. Real
  fidelity, prefix control and well-formedness enforced where the mistake is made — at the cost
  of a second output vocabulary, and of configurations that behave differently on the two
  targets unless the mapping both ways is defined.

Two things the design must not skip. **Namespace handling**: prefix binding and scope are the
part of SAX that a text-emitting configuration currently gets to ignore. And **attribution**:
`OutputSink.position()` is a byte count, `Instrument.onOutput` reports byte spans, and the
editor's output pane (design 18 §5.4) colours those spans by the instruction that wrote them.
Under events there are no byte offsets — the trace needs an event-indexed span, or a synthesised
one, and that decision reaches the UI.

### E32 — An extensible function library
**`resolved` 2026-09-05, by design 26 (D44, ruled 2026-09-04):** a registry and contract in
`stroom.shapeshifter.engine.function`, a `call` instruction, purity with a preview mode, and the
pipeline module carrying a variant of each of Stroom's functions but `split-document`, built in
four phases the same night and each audited before the next; the last audit landed 2026-09-05.
What the design left undecided is its §8.

Original status (found open): design 26 written 2026-09-04 on the user's direction: a registry
and contract in the engine mirrored on Stroom's Saxon library, a `call` instruction, purity with
a preview mode, and the pipeline module carrying a variant of each of Stroom's fifty-eight
functions (fifty-seven; `split-document` has no counterpart). Awaiting its §7 rulings.

There is no registry, and the shape of the code is the reason: transform functions are a
**closed** set of records in `Instruction` (`Translate`, `StringJoin`, `Replace`, `LowerCase`, …),
compiled by an exhaustive `switch` in `CompiledOp`, and implemented as static methods in
`exec/Transforms`, `Numbers`, `Dates`, `Codecs`. Adding one means editing the config model, the
JSON codec, the compiler and the runtime — four edits inside the engine module. Stroom cannot
contribute a function at all, which is what `http-call` and the rest of its XSLT integrations
would need. Saxon's `ExtensionFunctionDefinition` is the comparison to draw.

What the design has to settle:

- **Resolution.** A name-dispatched `Function(name, args…)` node beside the sealed built-ins, or
  the built-ins migrated onto the same mechanism. Unknown names must fail at compile time, by
  name, as unknown match kinds already do.
- **Signatures and types.** Arity and argument types over doc 17's `TypedValue` model, checked
  at compile time, so a wrong call is a configuration error rather than a runtime surprise.
- **A call context.** Registered functions need services — an HTTP client, feed and stream
  metadata, a cache — passed in rather than reached for.
- **Purity, and this is the one with teeth.** `http-call` is impure, and the editor
  (design 18, Q6) **re-runs the whole configuration on every edit, debounced**, with the preview
  endpoint re-running it again to draw the trace. A configuration carrying an impure function
  would fire it on every keystroke. The registry has to let a function declare itself impure and
  the engine has to do something honest with that: memoise per run, refuse in preview mode, or
  gate the editor's auto-run — a ruling that belongs to this design and reaches design 18.
- **Failure semantics and limits.** What a timeout or a 500 does to the record being built
  (message and continue, or fatal), and whether a configuration may reach arbitrary URLs at all
  — a pipeline that can call out is a security surface, not only a feature.

### E33 — DS3 trims every data name and value; the migration does not
**`resolved` 2026-09-04 by design 21 phase 3: the migration's `<data>` attributes are
`attribute { omit-if-empty; trim(…) }`, 007, 009 and 021 pass Stroom's goldens. Found
2026-09-03 by phase 0, fixture `legacy/021_trimmed_values`; ruled under D41: Stroom's behaviour
is matched.** Lands structurally in design 21
phase 3 — the trim and the drop-if-empty become properties of the structured `attribute` the
migration generates — rather than as a generated `trim` step that phase 3 would then remove.
Until then 007, 009 and 021 hold Stroom's goldens as `PENDING`.**

`DS3Parser.normaliseBuffer` runs every `<data>` name and value through `CharBuffer.trim()` —
which strips anything at or below U+0020 from both ends, so spaces, tabs and carriage returns
alike — and if nothing is left the element is not written at all. `Ds3Migration` emits the
captured bytes as they are. No legacy golden noticed because no legacy input has a padded
value: phase 0's escaping fixture put a `\r` before its line ending to pin `&#xD;` and got
`value="cr"` back from Stroom, which is where this was found.

**Phase 1 of design 21 then found that the vendored goldens are not DS3's output on this
point.** Driven live (`TestDs3EventIdentity`), Stroom's DS3 trims `007_regex_dotall`'s message
values and `009_multiline_regex_2`'s `User `/`Query ` names; `stroom-pipeline`'s own copies of
those goldens carry the trimmed forms, and the vendored copies — the prototype's — carry the untrimmed
ones the engine reproduces. The trim has been in `DS3Parser` since 2019-01-23 and the
stroom-pipeline goldens were last touched 2020-07-07, so the prototype vendored an older output or
regenerated it with its own engine. Either way the corpus README's "golden output produced by
Java Stroom's own DS3" is true of 17 of 19 fixtures on content, and of none on serialisation
(Stroom's serialiser wraps long attributes onto their own line; every vendored golden is
unwrapped). The event test holds 007 and 009 as must-differ until this is ruled.

This is a fidelity question for the legacy family, whose goldens are DS3's output by
definition (D33) — a definition that now has two candidates, the prototype's bytes and Stroom's — and it
is not a SAX question: whatever the answer, it belongs to the migration
or to the engine's capture path, not to the sink. Three shapes, for the ruling: the migration
wraps each data reference in a `trim` (one more generated instruction per value, beside the
`translate` design 20 wants gone); a `trim` attribute on the structured `attribute` instruction
design 21 phase 3 will generate; or DS3's behaviour is declared a quirk the port does not
copy, and `021_trimmed_values` is `QUARANTINED` with that reason. The first is the faithful
one and the cheapest; the second is the right one if phase 3 lands first, since it makes the
trim a property of the emitted attribute rather than a step. Either way the fixture already
holds the golden, and the ratchet fails the build the day the engine agrees with it.

### E34 — An empty run writes `<records …>\n</records>`; DS3 writes `<records …/>`
**`resolved` 2026-09-04 by design 21 phase 3: the root is an element and the sink self-closes
it when nothing arrived. Found 2026-09-03 by the phase 0 audit, fixture `legacy/022_empty_input`.**

The census in design 21 Appendix A asserted that the root is always paired; no vendored golden
has zero records, so nothing had checked. Stroom's serialiser self-closes an element with no
content, and DS3's root is one when no record was written. `Ds3Migration` emits
`RECORDS_HEADER` and `RECORDS_FOOTER` as unconditional `Text`, so the engine always pairs.

Under design 21 phase 3 this costs nothing: `element records { … }` on the sink's deferred
start self-closes when its body wrote nothing (Appendix A's rule for `<data>`, now for the
root too). Until then the fix would be a conditional footer in the migration — the same
buffered-body shape `wrapAsRecord` uses — and it is not worth building twice; the fixture holds
the golden and the ratchet decides when.

### E35 — Stroom's serialiser wraps long attributes; the engine's text output does not
**`resolved` 2026-09-04 by design 21 phase 3: the migration writes structure and `XmlByteSink`
wraps as Saxon does; 003, 007 and 019 pass Stroom's goldens in both families. The text path
does not wrap by default — `projects/text_003…019` pin what it produces as written — but it
can: `projects/text_007_regex_dotall_exact` reaches Stroom's golden with the wrap arithmetic,
the trim and the escaping written as instructions, which is the cost D40 moved into the sink. Found
2026-09-03 by phase 1 under D41; the rule was read from Saxon's bytecode in phase 2a.**

The DS3 goldens are written by Saxon (`XMLUtil.createTransformerHandler(true)`: indent, amount
3, XML 1.1). Saxon's indenter keeps a start tag on one line until it would pass the 80th
column, and then puts each attribute after the first on its own line, aligned under the first —
the goldens' longest single-line `<data>` is 80 characters and the shortest wrapped one would
have been 93. `Ds3Migration` writes `<data>` as text, one line always, and a text
configuration cannot know a captured value's length at conversion time. So this is not a
migration fix: it is the byte serialiser design 21 phase 2a builds, which reproduces Saxon's
rule, and phase 3 moves the migration onto it. D41 accepts configuration tweaks to match
Stroom's whitespace; here none would suffice, and the serialiser is the honest place.

### E36 — A binary vocabulary: framing, integer fields, slicing, and a byte-writing element
**`open` 2026-09-04, and in part done: reviewed 2026-11-24.** Framing and integer fields are built —
a match sequence's `take`, `read` and `seek` with a declared width and endianness (designs 38 and
39), which read real Avro and protobuf. The element that writes bytes is not, and slicing a value
already captured by offset and length was not looked for. Design 25 (D43) makes a captured value carry its encoding, so a `raw`
capture written to a `raw` sink is the bytes it matched and a binary payload passes through
untouched. That is the carrier. What genuinely binary data — a JPEG was the example — needs
beyond it, and DS3 cannot do at all, is vocabulary: a match step that takes N bytes where N is
an integer just captured (every JPEG segment is a marker, a 2-byte big-endian length, then that
many bytes); integer fields read from bytes with a declared endianness (segment lengths, TIFF's
byte-order mark, IFD counts and offsets); slicing a captured value by offset and length (EXIF
offsets are relative to the TIFF header inside the segment); and, on the Stroom side, an
element in the writer role that holds destinations and writes bytes, since `TextWriter` is
character-based by nature and design 24 rightly does not bypass it for text. Text functions on
a `raw` value keep decoding to the byte-as-code-point image, which is what makes byte
operations expressible through character ones until real byte functions exist beside them.
Not started; design after the streaming contract (23, 24) and the carrier (25) have landed.
*2026-09-07: the carrier landed — design 25 built, phases 1 to 3. A capture's `as` (§9, D50)
is the slot the binary readings go in, an integer of a declared width and endianness beside
the decimal parse, and the framing step needs the captured `Integer` it provides; re-tagging
a capture under a named encoding belongs here too (design 25 §8).*

### E37 — A capture referenced from the root template's body is silently empty
**`resolved` 2026-09-05, in the compiler.** The reference checker knows the document template
(its match is `source`) and refuses a capture read in its body by name and group — a positional
group, or one of the document template's own declared captures — in a value-of, a condition, a
parameter value, anywhere a reference is read. The one exemption is the apply-templates select,
which is the idiom that hands the input to a mode and is never read. A variable the body binds
itself is readable there as anywhere. *Audited the same day:* a named template the document
template calls, directly or through other calls, runs over the same no-match, so the refusal
follows call-template edges from the document template and names the chain. Pinned in
`TestStructure`; every fixture in the corpus still compiles, which says no migrated DS3
configuration relied on the silence.

*As opened.* Seen during design 24 phase 1's audit, in a probe configuration whose
root `source` template wrote `{"value-of": {"parts": [{"capture": {"group": 0}}]}}` and got
nothing. The root body runs against an empty match — `Executor.run` splits it into prologues
and tails around its `apply-templates` and runs each with `MatchResult.empty()` — so a
reference to a capture there resolves to nothing, in the streamed and the whole run alike. The
reason is sound (under design 23 the root has no match; the input is the windows), but the
silence is not: the compiler knows which template is the root and can see a capture reference
in its body, and should refuse it by name, as it refuses captures on an eater. Not started.

### E38 — A structured configuration cannot author a whitespace-only text node inside an element
**`resolved` 2026-09-04, the same day, by the user's ruling:** the event sink delivers whitespace
as the author wrote it; the byte sink keeps Saxon's rule, because it is a serialiser and an
indenting serialiser at the end of a pipeline applies that rule anyway, while a non-indenting
one writes the author's text as authored — the serialiser decides, which is Stroom's existing
behaviour for a stylesheet's text nodes. `SaxEventSink` lost its pending-whitespace logic;
`TestFullPipeline`'s text shape now matches Stroom's golden byte for byte. One consequence
named: `omit-if-empty` on an element whose only content is whitespace omits it on the byte
path and emits it with that whitespace on the event path, by the same division.

Original text (found open): Found by the module's full-pipeline tests (`TestFullPipeline`), which
mirror Stroom's `TestFileAppender` with Shapeshifter where the DS3 configuration and the
stylesheets were. Stroom's *text* stylesheet builds the same event-logging tree as its XML one
and ends each `Event` with a text node of one newline — `<xsl:text>&#010;</xsl:text>` — which
the schema filter accepts as whitespace and the `TextWriter` writes, so the text golden is one
line per event. A structured Shapeshifter configuration writes the same text node, and both
sinks drop it: under design 21 phase 2b's rule, whitespace-only text in an element that has no
text of its own is the indenter's, not the author's (`TestXmlByteSink.
childrenIndentByThreeAndWhitespaceContentIsTheIndentersNotTheAuthors`,
`TestSaxEventSink.whitespaceInsideTextIsKeptAndWhitespaceBeforeAChildIsNot`). The rule exists
so that a configuration pretty-printed by hand does not get its whitespace twice on the byte
path; on the event path there is no indenter, and the rule only loses authored text. Options:
keep the rule on the byte path and drop it on the event path (a text node an author wrote is
delivered; the byte sink's indentation stays its own); or an explicit escape — a `text` that
declares itself content; or leave it, and accept that this shape of Stroom pipeline cannot be
reproduced. Until ruled, `TestFullPipeline` pins the text golden without its newlines. *(Ruled the same day; see above.)*

### E39 — Conditions resolve the authored expression at run time
**`resolved` 2026-09-10, design 30 phase 6 — on the structural half this entry left open, not
on the measurement.** `CompiledCondition` holds `CompiledRef`s and a `Compare`'s operands are
`CompiledOperand`s, so `Conditions` resolves through `CompiledRefs`; **`Refs` is deleted** and
the engine has one reference resolver, which is what this entry said would happen when it was
done. A `Compare`'s literal operand is also finished at compile time — it was allocating a
`TypedValue` and applying its declared cast on every evaluation, and both are constant.

*What changed was the argument, not the measurement.* The figures below still stand: the path is
0.4% of `win_sec_strict` and 0.7% of `ausearch`, and that is not a reason to move anything. The
reason is that design 30 phase 5 made every other name in the engine a slot, leaving a condition
the **only** place that resolved a name by string while a record ran. Counted after phase 6, per
256 KiB operation: `apache_httpd` 0, `log_sessions` 0, `win_sec_strict` 0, `element_storm` 0, and
`ausearch` 14,140 — every one of those a key-value capture's name read out of the data, which
design 30 §1 exempts because its key *is* data. The entry's own words: "two resolvers for one
question, which is a hygiene argument and stays open as a ruling rather than a measurement."
The ruling went that way.

*The measurement that opened it, kept:*

**`deferred` 2026-09-09, measured and accepted (design 29 phase 4).** Design 27 ruling 7 kept
both resolvers until compiling conditions was *measured* to matter. It was measured, and on
the two workloads design 29 named for the phase it does not: the conditions path is **0.4% of
`win_sec_strict`** and **0.7% of `ausearch`** by sampled stacks. On `apache_httpd`, which the
phase did not name and which evaluates conditions twelve times more densely, it reaches about
**3.5%** — and more than two thirds of that is a variable-name lookup the *compiled* resolver
pays too, so compiling conditions would not collect it (see E44). The pattern-lookup-by-text
row that heads this entry runs 624 times per operation on `apache_httpd` and on no other
workload, and does not appear in any profile.

Counted exactly, per 256 KiB operation, by temporary instrumentation reverted afterwards:

| workload | `Conditions.evaluate` | of which `matches` | `Refs` resolutions |
|---|---|---|---|
| `apache_httpd` | 31,488 | 624 | 24,960 |
| `win_sec`, `win_sec_strict` | 5,568 | 0 | 4,872 |
| `ausearch` | 2,730 | 0 | 2,170 |
| `win_sec_xml` | 2,652 | 0 | 2,312 |
| `regex_lines`, `progressive`, `progressive_text` | 0 | 0 | 0 |

So the performance case for compiling conditions is closed: it is not there. What is *not*
settled by this measurement is the structural half — two resolvers for one question, which is
a hygiene argument and stays open as a ruling rather than a measurement. Reopen this entry if
that ruling goes the other way, or if a configuration appears whose conditions are its hot
path. Profiles: `design/benchmarks/ph4-conditions-stack-*.txt`; the sampler is JMH's own and
carries safepoint bias, so read these as shares, not as figures.

Original text (found open): Bodies and, since design 25 phase 3, capture bindings resolve
compiled references (`CompiledRefs`, design 10's third change); `Conditions` still resolves the
authored `RefExpression` through `Refs` on every evaluation, and a `matches` condition looks its
pattern up by text. Design 10 §2's row, left half open there and named as the two-resolver seam
in design 27 §2.7 (ruling 7): both resolvers stay until compiling conditions is measured to
matter, and this entry is that measurement's owner. When it is done, `Refs`' resolution goes and
`CompiledRefs` is the one resolver. *2026-09-07: its byte helper went with design 25 phase 1 — a
value decodes itself, and `Refs` no longer takes an encoding — and the capture half went with
design 25 phase 3 (D50, `fe0849b7b2`): a compiled capture is where the declared cast lives, so
the `select` and key-value sources compile with it and `Level` no longer calls `Refs`. What
remains is conditions: `Conditions` and the lookup `CompiledRefs` shares are `Refs`' callers,
and this entry owns their measurement.*

### E45 — A `matches` condition decodes its subject and re-encodes it
**`resolved` 2026-09-10 — on D38's ground, and the round trip turned out to be breaking a
ruling rather than merely wasting work.** `Conditions` hands the pattern the value's bytes.

*The check that was owed first said the question was real.* Nothing validates a UTF-8 feed's
bytes: `TypedValue.of(bytes, encoding)` wraps them as read, so an ordinary log with a truncated
write or a stray byte puts undecodable bytes in a `Utf8Bytes`. And the behaviour was pinned before
it was changed, which is what made it worth doing: over an input of one `0xFF` byte, the pattern
`^.$` **matched** — the byte had become U+FFFD, and a replacement character is a character. D38
says undecodable bytes match nothing. `TestMalformedBytes` pins both directions, and **no golden
moved**, so nothing in the corpus depended on the substitution.

*What it also removes*, and what the entry was originally about: a `String` and an array allocated
per evaluation, 624 times per operation on `apache_httpd` and nowhere else.

**`contains` and `starts-with` still decode**, deliberately: a `matches` test runs a byte pattern,
while those compare text against authored text, so they still see a replacement character where
the input had an undecodable byte. Making them byte operations would be *equivalent* for
well-formed input — UTF-8 is self-synchronising, so byte containment and character containment
agree — and stricter for the rest, which is the same ruling again on two more instructions.
**Left as the follow-on**, unruled, because it should be decided rather than inherited from what
one change happened to touch.

*Original text (found open):*

**`open` 2026-09-10, found auditing design 30 phase 6.** `Conditions.evaluate` resolves a
`matches` subject to a `String` and immediately calls `getBytes(UTF_8)` to hand it to a
`BytePattern`. The resolver already returns UTF-8 bytes, so the round trip is a `String`
allocation and a re-encode per evaluation — 624 per operation on `apache_httpd` and none
elsewhere — and design 25's whole thesis is that a value is not decoded until a consumer asks
for text. A byte matcher is not such a consumer.

**Not fixed with phase 6, because it is not only an optimisation.** The round trip is lossy: a
malformed byte sequence decodes to U+FFFD and re-encodes as `EF BF BD`, so the pattern currently
sees substitution characters where the input had undecodable bytes.

*Reframed 2026-09-10, having first framed it wrongly.* This entry originally implied that a
`matches` test should see what a template's `match` regex sees, which is **feed bytes**. It should
not, and the engine already says so: `PatternKey.ofValue` compiles a value pattern for UTF-8
always, because "a value's internal form is UTF-8 whatever the feed's encoding, so the compilation
is the UTF-8 one; only the match vocabulary sees feed bytes" (design 19 phase 3). The two paths are
separated deliberately, and consistency between them is not an argument for anything.

**What survives is narrower, and is one question.** `EncodedBytes.asUtf8()` transcodes, so for a
non-UTF-8 feed the round trip is provably a no-op — decode, to text, to UTF-8, to text, to UTF-8,
lands in the same place. `Utf8Bytes.asUtf8()` returns its array unvalidated. So the round trip
changes exactly one case: **malformed bytes on a UTF-8-compatible feed**, where it silently
substitutes. Which makes the question:

> Does `Utf8Bytes` guarantee well-formed UTF-8, or does it hold what was read and call it UTF-8?

`TypedValue.of(bytes, encoding)` wraps a UTF-8-compatible feed's bytes without validating, so
today it is the second: the "internal form is UTF-8" line is an assumption rather than an
invariant. If it were meant to hold, this round trip is pure waste and its removal changes nothing
— but then something should be validating, and nothing is. If it is not meant to hold, the round
trip is sanitising a value on one path and not on others, and D38's "undecodable bytes match
nothing" says a pattern should not be handed a substitution character to match against; leniency
arriving by accident is what that ruling refuses.

**Recommended: pass the bytes through**, on D38's ground rather than on any consistency argument.
Before that, one cheap thing worth knowing, because it may dissolve the question entirely: *can a
malformed sequence actually reach a `Utf8Bytes`?* UTF-8 is self-synchronising, so delimiter
splitting cannot cut a character; a byte-offset `substring` or a truncated input could. If it
cannot happen, this is a free deletion and not a behaviour decision at all. Either way it needs a
fixture with malformed input, since nothing in the corpus distinguishes the two behaviours.

### E47 — A `matches` condition allocates a matcher per evaluation
**`open`, still so 2026-11-24 (`Conditions.evaluateRare`). 2026-09-10, found auditing E45's fix.** `Conditions` calls
`value.pattern().matcher()` on every evaluation, and `BytePattern.matcher()` is
`new ByteMatcher(this)`. So a `matches` test allocates a matcher per record — 624 per operation
on `apache_httpd`, the same order as the `String` and array that E45 just removed from the very
same line.

**Design 10's change 1 was exactly this**, "a matcher held as a *field* of the compiled node", and
it is held everywhere else it was applied: `CompiledMatch.Regex` has one, and `Replacer` has one,
whose javadoc explains that a matcher as a field is safe because a replacer "runs under the
graph's one-run-at-a-time contract". `CompiledCondition.Matches` holds the `BytePattern` and
stops there — design 30 phase 2 gave it the pattern, which was that phase's subject, and the
matcher was not noticed.

So the fix is to hold the matcher, on the same contract that lets `Replacer` hold one, and the
work is one field. Not folded into E45 because that entry was a *behaviour* ruling and this is an
allocation: keeping them apart keeps the reason each was done legible, and this one wants its own
count first (§7's rule) since 624 per operation on one workload may well measure at nothing.

### E46 — `and` and `or` allocate a stream and a capturing lambda per evaluation
**`resolved`, seen 2026-11-24: both are loops over the node's own children (`Conditions.evaluate`),
and both still short-circuit. Not measured here. `open` 2026-09-10, found auditing design 30 phase 6.** `Conditions.evaluate` runs its `and` and
`or` arms through `Stream.allMatch` and `anyMatch` over a lambda capturing the match, the match
count and the registry, so each evaluation of a composite condition allocates. A plain loop over
the list would not, and short-circuiting is the same either way.

Pre-existing rather than introduced, and unmeasured — recorded because it sits on the path phase
6 has just claimed to have improved, and because leaving it unsaid would let the next profile of
that path look like a surprise. Design 30 §7's rule applies before it is built: count the
evaluations first. The figures E39 carries are the starting point (31,488 condition evaluations
per operation on `apache_httpd`), but they do not say how many are composites.

### E40 — The three sinks duplicate the carry splice, the SAX call and the qname rule
**`resolved` 2026-09-06, the same day.** `Utf8.Carry` owns the bytes a sink holds back between
writes and the flush at the structural call that ends the content, one per sink; `SaxEvents`
makes and counts the SAX calls for the two event sinks and turns the handler's refusal into the
sink's; `QNames` holds both halves of the qualified-name rule. The `Element`/`Attribute`
bookkeeping the two structured sinks share stays with each, because the byte sink's element
carries the indenter's state and the event sink's carries the resolved URI, and a shared base
would be a third thing for two fields. Under the three sink tests and the pipeline's goldens;
no behaviour moved.

Original text (found open): Named at design 27's entry review and left alone by phase 6 so its move
commit stayed a move: the carry-splice-decode sequence is written in `XmlByteSink`,
`SaxEventSink` and `CharacterSink`; `SaxCall` and the counting `sax()` are verbatim in the two
event sinks; `XmlByteSink.prefixOf` and `SaxEventSink.localOf` are halves of one qname rule; and
the two structured sinks carry the same `Element`/`Attribute` bookkeeping by their own
admission. Smallest shape: `Utf8.splice` returning the completed prefix and the new carry, a
package-private holder for the SAX call and its counter, and the qname halves side by side.
Pure hygiene, under the sink tests and the pipeline's goldens; no behaviour moves.

### E41 — A variable's body is serialised with Saxon's indenting layout
**`resolved` 2026-09-06, the same day, by the user's ruling (D46):** a variable is a value, not
a document, so its text is the bytes its body wrote — the buffer sink takes the faithful layout,
and a body that writes elements leaves no serialiser newlines or indent inside the value. Typed
values were never affected: a transform bound by name never touches a sink, and a value bound
inside the body is promoted with its type. Pinned in `TestEngineBehaviour`; no corpus fixture
writes structure into a variable, so no golden moved.

Original text (found open): A `variable` body runs through an `XmlByteSink` over a buffer with the
indented layout, so a body that writes elements gets Saxon's newlines and three-space indent
inside the variable's value. Design 27 ruling 8 filed the question (why a variable's text takes
a serialiser's layout at all) as a behaviour question, not the structure design's; this entry
is its owner. The exits: a raw layout for the buffer sink, or an `exec`-owned buffer sink that
carries structure without a layout. Decide against a fixture that writes structure into a
variable, if one exists; none in the corpus does today.

### E42 — An apply-templates naming a template is a silent no-op at run time
**`superseded` 2026-09-07 (D48):** the form is removed — the field, its reading, the compiler's
checks, the graph's one-template mode and the pin. Nothing produced it and modes express every
recursive case; D46's definition below stands as the record of the day it held.

**`resolved` 2026-09-06, the same day, by the user's ruling (D46):** `template_ref` is defined
as shorthand for an apply-templates whose level holds the named template alone. The compiler
resolves the name, reserves the mode's spelling (an authored template in a `__rec_<name>` mode
that a `template_ref` to that name would dispatch to is refused), and the graph registers the
mode with its one template; the interpreter's skip is gone. The named template's match still
runs against the content, its captures still bind, `max-depth` still guards the recursion and
the form still runs in a scope of its own. It is not `call-template`, which invokes a body with
parameters and matches nothing, and not a library reference, resolved at import as D11
resolves patterns. Pinned in `TestEngineBehaviour` with a template that hands the rest of its
match back to itself.

Original text (found open): `apply-templates` accepts `template_ref` — "invoke this named template
rather than dispatching, while still matching content", the model says — and the reader reads
it, `TemplateUses` checks the name exists, and the body interpreter then skips the directive on
the strength of a comment saying the compiler had inlined it. Nothing inlines it: no pass
reads `templateRef` beyond the existence check, and the `__rec_` mode `effectiveMode()` mints
for it has no templates unless an author spelt them so by hand (the xmlbench challenger
fixture does, and reaches the recursive scope through the mode, not the reference). Found by
design 27's exit review. The exits: define the form and execute it — dispatch the named
template's level under its own scope, which `ApplyDirective.recursive()` already provides for —
or refuse it at compile time as ruling 10 refused the `field` capture source, until it is
defined. Until ruled, the skip stands and the comment says what it is.

### E43 — The tagged value costs one to four per cent on the run rows
**`resolved` 2026-09-09, and restated rather than simply closed (design 29 phase 6).** The cost
is recovered: `csv_header`, the worst row, reads −0.8% against `a9ca4f2853` — the commit before
design 25 — on a night whose drift envelope was ±3.3%, having been −2.9% at design 25 and −1.5%
after this entry's own fix. Every other run row is level or better.

**What cannot be said is which change recovered it.** The fix below (the split `Bytes`, taken as
the second exit) is measured and real: +2.3% on `csv_header` and +1.8% on `progressive` against
design 25 complete, the sign holding in all three rounds. The rest closed across design 29's
phases, and every per-phase step is smaller than the envelope, so no phase can claim it. Design
29 §5 ordered phase 1 first precisely to explain this figure, and the honest outcome is that the
arc answered the question — is design 25's cost recovered — without answering the attribution.
That is a real result and not a failure of measurement: an interleaved control can price a
change against its own neighbour, and none of these steps was large enough for one to separate.

The entry stays below in full, because the exits it lists are still the exits, and the first of
them is now this arc's named successor (E10).

*Found open 2026-09-08:* Design 25's `Bytes` carries the encoding its bytes are in and a memo of
their UTF-8 form: three fields where the ported record had one, allocated per group per match,
which is the engine's hottest allocation (design 10's row — every captured group is copied out
of the buffer whether or not anything reads it). The full suite reads the whole design at one
to four per cent off the run rows, worst on `csv_header` and `ausearch`, and an interleaved
control confirms the sign twelve times out of twelve; allocation per operation is up 6.1% on
`apache_httpd` and 2.2% on `csv_header`. Design 25 §7's full-suite paragraph has the figures and
the files.

This is the price of the type model D43 ruled for, not a defect, and it is recorded rather than
paid back by unpicking the design. The exits, in the order they would be tried:

- **Capture elimination (E10).** A group nobody reads need not be copied out or wrapped at all.
  That removes the allocation rather than shrinking it, and it was the prototype's optimiser,
  deliberately unported. The largest win available and the one already designed for.
- **The encoding in the class rather than a field**, which is this codebase's own idiom (D47
  did it for the model). Not for the reason it first looks: with compressed ordinary object
  pointers and eight-byte alignment, a twelve-byte header takes one reference to sixteen bytes
  and both two and three references to twenty-four, so dropping the tag field alone saves
  nothing. The win is a UTF-8 variant that needs neither field — its UTF-8 form is its own
  array, so no memo and no tag — which is one field, sixteen bytes, exactly what the ported
  record cost, on every fixture in the corpus and almost every real feed. A sealed `Bytes`
  over a one-field UTF-8 class and a three-field encoded one. The risk is the other way and
  has to be measured, not argued: `utf8()` is monomorphic today and would become bimorphic on
  the path every read takes, which could cost more than the eight bytes saves; and equality
  would have to hold across the two classes. The tag is read in exactly two places outside the
  value itself, so little else would notice.
- **The memo's field.** A value written straight out never fills it. Splitting the memo off,
  or holding the UTF-8 form only where a consumer asked for it, trades a field for an
  indirection on the text path.

Not to be taken by reverting the tag: the byte identity, the sink declaration and the capture's
cast all rest on it, and the consistency argument the design was ruled on does not weaken
because the row moved. Owner of the measurement when one of the above is tried.

*Ordering, 2026-09-08:* this was fixed before design 29's phases, not after. The cost of the
tagged value can be attributed at any baseline by building the counterfactual and interleaving,
but whether the loss is *recovered* can only be asked against `a9ca4f2853`, the commit before
design 25, and that comparison means what it says only while the surrounding code is unchanged.
Design 29 §5 has the order and the reason.

**`resolved` in shape 2026-09-08 (`f9bcef57af`), with a residue named.** The encoding is in the
class: `Bytes` is a sealed interface over a one-field `Utf8Bytes` — sixteen bytes, what the
ported record cost, and what every corpus fixture and very nearly every real feed makes — and a
three-field `EncodedBytes`. The conversions moved onto the variants. Measured as design 29 §6
requires, interleaved three rounds a side, files under `design/benchmarks`
(`…-run-rows-f5-won-r<n>` and `…-back-r<n>`):

- *What the fix wins*, against design 25 complete: `csv_header` +2.3% and `progressive` +1.8%,
  both with the sign in all three rounds; `apache_httpd` +0.8% and `win_sec_xml` level, signs
  mixed. It wins most where the loss was worst, which is what the allocation argument predicted.
- *Whether the loss is recovered*, against the commit before design 25: `apache_httpd`,
  `progressive` and `win_sec_xml` are level or better — recovered. `csv_header` is still about
  2% down, its rounds −3.4, +1.3, −3.9, so the sign is not clean but it leans negative, and it
  is consistent with the +2.3% the fix won against the −3.8% it had lost.

So roughly half to two thirds of design 25's cost is back, three of the four sampled rows are
level, and the delimiter row keeps about two per cent whose cause is **not established**. It is
not the value's size — under a UTF-8 feed the value is now exactly the shape the ported record
had. The candidates are the interface dispatch this change introduced, which the entry warned
about, and the per-record work design 29 §3 surveys, of which `csv_header`'s loop has more than
its share. Reading the fixture narrows it. `csv_header` is five delimiter templates writing text
and opening no element, so the sinks' per-element work is not in its loop; what is there is
design 29 §3.1's reads of the authored model per field and §3.3's factory branch, which are that
design's **phase 2**, and the dispatch above, which is no part of it. The residue is design 29's
to explain where it is §3's, and this entry's where it is the dispatch's — §5's phase 5 says E43
is closed or restated once the phases have run, and this is the restatement it will read.

*The dispatch, tested 2026-09-08 (`…-run-rows-f5-mono-r<n>`).* The claim wanted sharpening
first: the write path called an interface method before E43 too, and what changed is that
`bytes` and `asUtf8` each had exactly one implementation, so the compiler could inline them from
the hierarchy without profiling, and now have two and three. A variant of the head giving
`Output.write` a monomorphic fast path — an exact type test for `Utf8Bytes`, whose class is
final, then its field — was interleaved against the head over three rounds. `csv_header` +1.2%,
the sign in all three rounds (+2.4, +0.9, +0.2); `apache_httpd` level, as a row that writes
little per record should be. *Withdrawn the same day, and the reading with it.* The interleave
always ran the head first and the variant second within a round, so anything systematic within a
round — warming, boost decay — biased one side every time, and the three readings decayed 2.4,
0.9, 0.2, which is what that looks like. Asked directly rather than benchmarked again:
`-XX:+PrintInlining` on the delimiter workload shows `Output.write` inlining hot,
`TypedValue::bytes` devirtualised on a type profile of 4728 counts out of 4728 for `Utf8Bytes`,
`Encoding.isUtf8Compatible` inlined, and `Utf8Bytes.asUtf8` inlined as an accessor. The whole
chain is already a field read, so the mechanism the fast path was supposed to remove is not
there and a type test would buy one guard in place of another. **The dispatch is not the
residue.** What `csv_header` still owes against the commit before design 25 is unexplained, and
design 29 phase 1 — the match loop — is what should now explain it. The script in `bin`
alternates the order within a round since.

The full suite over all eight workloads, run and compile rows, was taken at both ends the same
day (`…-1249-a9ca4f2853-full`, `…-1301-f9bcef57af-full`). It agrees on the shape and disagrees
on the size — `csv_header` −4.5%, `regex_lines` −4.0% on an interval of ±35 — which is what a
sequential pair does and why the interleaved rounds are the reading to believe.

### E44 — A variable's store is found by name, through a map per scope, on every resolution
**`resolved` 2026-09-10 by design 30, phases 4 to 7.** A compiled reference now holds a slot
number, and the registry is an array indexed by it.

*The finding, kept because the next survey should be able to read what the shape looked like
before it was closed.* `VarRegistry.get` walked the scope stack from the innermost outwards doing
a `HashMap` lookup at each level, and both resolvers called it per resolution: `Refs.lookup` for
conditions, and `CompiledRefs.lookup` — the *compiled* path — for bodies and captures. On
`apache_httpd` that lookup was about **7.2%** of sampled run time, and **4.7 of those 7.2 points
were on the compiled path**, so it was not E39's and compiling conditions would not have
collected it. On `ausearch` the same shape read about 5.6% including compiled capture resolution;
on `win_sec_strict` it was 0.4%, because that row is regex-bound. It was design 10's third change
carried one step short: the *reference* was compiled, and the *store it named* was still found by
string at run time.

*What made it an entry rather than a fix*, and what turned out to answer it. The objection was
that scoping is dynamic — `push`/`pop` run per body and per for-each, and a name resolves to the
innermost scope that happens to hold it, so an index is only sound if the compiler can prove the
same slot is meant every time. Design 30 §5.5 resolved that without proving lexical nesting: a
name interns to a slot **globally**, one slot per name for the whole configuration, and the
dynamic part moves into an undo log that `pop` replays. Shadowing is then a write to a slot the
scope records, not a second map. Names the compiler never saw — a key-value capture's, out of the
input — extend the table on first use and copy it once, so a data-derived name costs the same one
lookup a compiled one used to.

**Measured**, full suite, six interleaved rounds with the order alternated within each round:
`apache_httpd` **+13.9%** (6/6 faster, +13.2 to +15.7) and `log_sessions` **+11.8%** (5/6, −1.3
to +15.1), against `element_storm` as a control at −1.8 to +1.5. Re-measured over four more
rounds after phase 5's audit, because the audit changed hot-path code: **+15.9%** and **+11.9%**,
both 4/4, against a control at −0.2%. The earlier figures are not restated as improved — the
difference is inside what the rounds themselves spread. Phase 6 then moved `apache_httpd` about
another **7%** against a stated prediction that it would barely move, because the literal operands
it also compiles were never in the path the 0.4%-to-0.7% profile covered. `apache_httpd` is the
largest gain the design produced, on the row that opened this entry.

`ausearch` measures flat, and the right answer for it *is* flat: its names genuinely arrive as
strings from the input, so the lookup is irreducible and the slot indirection is added after it.
That is the boundary of the design's own rule, and what the data-key exemption costs where the
data-keyed path is the whole workload.

**The lookups themselves**, counted per 256 KiB operation by temporary instrumentation: phase 5
took `apache_httpd` from 140,892 to 19,440, `log_sessions` from 252,553 to 8,792,
`win_sec_strict` from 45,023 to 4,872 and `ausearch` from 24,022 to 16,310. Everything left was a
condition resolving an *authored* expression, which phase 6 removed. What remains in the engine
is `ausearch`'s 14,140 key-value capture names per operation, every one of them read out of the
input.

**The survey's other three sites are closed too**, each in its own phase: `templatesByMode` and
`templatesByName` at link time (phase 1); `Conditions`' `patterns.get(PatternKey.ofValue(...))`,
which hashed a pattern's *text* on every evaluation against a map the compiler had already
interned (phase 2, and it makes "a compiled node holds its pattern" true without exception);
`Body.keyIndexes`, the last authored-key lookup, whose *inner* index is data-keyed and stays a
map (phase 7).

**What remains, read rather than probed, so the next survey starts from here.** Within the engine
every run-time map lookup that is left is keyed by *data*, which is what a map is for:
`VarRegistry`'s extended table (a capture's name from the input), `Switch.cases` (the selected
value), `ValueMap.entries` (the subject), the grouping index in `Body.file` and a key's inner
index, and `FunctionRuntime.state` — a state bag published to extension authors rather than
engine dispatch. Consulted at compile time only, and therefore not candidates:
`MatchCompiler.patterns`, `MatcherLibrary.definitions`, `Encoding.BY_LABEL`,
`RegexEncodings.CACHE`, `UnicodeClasses.CACHE`, `Lowering.library`, `ByteForm.inverse`, and the
interner's own table (`Interner` in `compile`, handing `Names` to the graph). Named-group
resolution looked like a candidate — `BytePattern.groupIndex` is a linear `List.indexOf` — and is
not: `Replacer` resolves it at compile time and nothing calls the by-name form at run time.

**The claim carries a boundary, because the last time it was made without one it was wrong by
exactly one site.** It is "within the engine". The pipeline's extension functions keep
string-keyed maps by contract — `FunctionContext.state()` *is* a `Map<String, Object>` in the
published interface, and `stroom:get`, `stroom:meta` and `stroom:dictionary` look up whatever
argument they are handed, which may well be a literal the compiler knew. Those are an interface
for extension authors, not the compiled model.

One suspicion was raised and refuted rather than left hanging: the two structured sinks build
each element's namespace scope with `new HashMap<>(parent.scope)`, an allocation and a copy per
element written, which looked like a per-element cost on the XML row. It does not appear in a
sampled profile of `win_sec_xml` at all. Not a finding.

Profiles: `design/benchmarks/ph4-conditions-stack-apache-lines8.txt`. Design:
`design/30-references-not-names.md`.

### E50 — The step output buffer cost 4% and nobody knows why
**`superseded` 2026-11-24: the step interpreter it changed was retired by design 38 (phase 4), so
there is no code to explain it in. `open` from 2026-09-12.** Design 34 replaced the step interpreter's two output lists with one buffer.
It measured **worse**, twice, and the one mechanism that explained it was probed and refuted. The
code is reverted; this entry exists so the change can be inspected on its own.

**The commit to look at is `dee6788ea0`** — "Design 34: the step interpreter's outputs are one
buffer". Its `Steps.java` hunk is the whole of what regressed; the other three files in it
(`StepRef.java`'s javadoc, the design, two tests) were kept and are not suspects.

```
git show dee6788ea0 -- '*/exec/Steps.java'
```

**Reverted by** `7e06e6c529` — `Steps.java` only, restored byte-for-byte to `64033f380c`.

**What it measured.** Interleaved, six rounds, order alternating within each round, `64033f380c`
against `dee6788ea0`:

| row | r1 | r2 | r3 | r4 | r5 | r6 | mean | sign |
|---|---|---|---|---|---|---|---|---|
| `progressive` | −4.51 | −3.60 | −5.09 | −4.12 | −3.45 | −3.78 | **−4.09%** | 0/6 |
| `progressive_text` | −3.69 | −3.29 | −3.00 | −2.87 | −3.76 | −3.54 | **−3.36%** | 0/6 |

Twelve readings, twelve negative, no round within a per-cent of zero. The full-suite sequential
set had already shown −4.2 and −3.7 percentage-point steps at that point; the interleave confirmed
them rather than discovering them.

**What was probed, and why it was wrong.** `PrintInlining` on the `progressive` row showed exactly
one difference between the two sides:

```
before   java.util.ArrayList::add     (23 bytes)  inline
after    Steps$Outputs::add           (50 bytes)  failed to inline: callee is too large
```

`MaxInlineSize` is 35. `Outputs.add` had the `Arrays.copyOf` inline with the store, making it 50
bytes, so an un-inlined call landed on every step output — and these are the only two rows that
produce any. `ArrayList.add(E)` is 23 bytes precisely because the JDK keeps its growth in a
separate method. Splitting `grow()` out took `add` to 33 bytes and restored the inlining, verified
in both worktrees' bytecode.

*It bought nothing.* Interleaved six rounds, `7506d62981` against `47886b55dd`:

| row | mean | sign |
|---|---|---|
| `progressive` | **−0.16%** | 3/6 |
| `progressive_text` | **+0.03%** | 3/6 |

Both inside a quarter of a per-cent and sign-split. **The inlining difference was real and was not
the cause.** That commit (`47886b55dd`) is reverted with the rest.

**What the search space actually is, which is the useful part of this entry.** Design 34 §5
established that **no fixture and no benchmark row nests** — so `sequence(...)`, the method the
design is actually about and the only place the mark-and-truncate runs, is **never called on
either row**. Whatever cost the 4% is on the flat path, and the flat path changed in only four
ways:

1. `new ArrayList<>(steps.length)` became `new Outputs(steps.length)` — one object plus a
   `TypedValue[Math.max(4, steps.length)]` instead of one object plus an `Object[steps.length]`.
2. `outputs.add(v)` became `Outputs.add` (the inlining candidate — refuted).
3. Reads went from `at(index, prior, local)` — a size compare against the first list, then
   `ArrayList.get` — to `Outputs.at`, two bounds compares and an array load. This was expected to
   be *faster*.
4. The result loop built `groups` from `outputs.at(i)` instead of `outputs.get(i)`.

One of those four costs 4%, and 3 is the one that was supposed to pay.

**What has not been tried.** `-prof gc` on the pair, to see whether allocation moved at all —
`Math.max(4, …)` over-allocates for a short step list, and `progressive`'s templates are short.
And a four-way bisect of the changes above, each applied alone to the old file, which is a cheap
sequence of one-minute probe runs rather than another evening.

**The lesson, which E43 taught once already.** `PrintInlining` answers *what the compiler did*, not
*what cost the time*. A single real difference is not a cause, and the gap between those two is
where a plausible mechanism becomes a wrong one. Two evenings were spent on this; the second was
spent confirming a guess instead of narrowing the space.

Sites: `exec/Steps.java` (reverted), `design/34-the-step-output-buffer.md`,
`design/benchmarks/points.md` (point 34 and its two interleaves).

### E48 — A reference to a group of a named variable reads group 1, whatever group it asked for
**`resolved` 2026-09-11. Rewritten twice the same day; both earlier versions were wrong, and how they
were wrong is the useful part.**

**What actually happens.** A DS3 `<var id="h"/>` binds **exactly one** store, and every `$h$N` read
is forced to group 0, so all of them land on that one store. The two hardcodes cancel out at N=1
and silently collapse every other N onto the same value. Run against `H:alpha,beta`, with a var
declared on a regex with two groups:

```xml
<data name="zero" value="$h$0"/>   <!-- expected H:alpha,beta -->
<data name="one"  value="$h$1"/>   <!-- expected alpha        -->
<data name="two"  value="$h$2"/>   <!-- expected beta         -->
```

```xml
<data name="zero" value="alpha"/>
<data name="one"  value="alpha"/>
<data name="two"  value="alpha"/>
```

**All three read `alpha`** — group 1. Not empty: *wrong*, which is the worse failure mode.

**The two hardcodes.**

*Binding.* `Ds3Migration.expression` rewrites every valueless var's `Group(0)` to `Group(1)`,
with a comment saying "group 1 of a split rather than group 0 — group 0 still carries the quotes".
The comment describes a split; the code is in `expression`, which handles **regex too**, so a regex
var silently binds capture group 1 rather than the whole match.

*Reading.* `Ds3Migration.indexVarReads` forces the group of every `$var$N` to 0, with a comment
that is exactly right about the intent: "the `$1` in `$heading$1` chose which group to *store*,
not which to read back."

Each is defensible alone. Together they mean the stored group is a constant and the requested
group is discarded.

**Why the corpus cannot see it.** The whole corpus contains **three** var-group references and
they are all `$heading$1` — the one value of N the hardcodes get right. `019_single_line_split`
passes, and correctly: for a split, group 1 *is* the container-stripped field, which is what
`$heading$1` means.

**The ruling (owner, 2026-09-11): bind whatever groups are used, to unique vars.** The migration
scans the configuration for every `$var$N` reference, emits one capture binding per distinct
`(var, group)` pair under a derived name, and rewrites the reference to that name at group 0. Then
`$h$0`, `$h$1` and `$h$2` are three bindings with `Group(0)`, `Group(1)` and `Group(2)`, each read
group-free; today's behaviour becomes the N=1 special case; and the `Group(0)` → `Group(1)` rewrite
is deleted, because the reference now says which group it wants. **For native configurations,
which owe DS3 nothing, a regex var binds group 0 by default.**

**Consequences.**

- The per-group dimension in `VarRegistry` — `slots` as `Store[][]` — becomes provably dead, since
  the group is resolved entirely at migration time. It collapses to `Store[]`, removing an
  indirection from **every reference resolution** (24,960/op on `apache_httpd`). A native
  reference naming a non-zero group must then be refused at compile time rather than read as null.
- `Ds3Migration:337` — `<group value="...">` parses without `indexed()`, so
  `<group value="$h$1">` keeps its group and is the one read the forcing never reached. It must go
  through the same rewrite.
- **Unreferenced vars are not pruned.** They could be, but that is E10's ground —
  unused-capture elimination and dead-branch pruning — and design 30 twice records that it has to
  be a *mode*, because the trace editor needs a capture present even when nothing consumes it.

**How the two wrong versions got written, which is worth more than the issue.** The first said the
reference "always reads nothing", on the strength of reading the resolution path — `stores[group]`
with nothing ever writing above 0 — without running it. The second concluded there was no defect
at all, on finding `indexVarReads` forcing the group to 0 and a passing fixture, and stopped there.
Both were reasoning about the code; neither ran a configuration that asked a question the corpus
does not ask. Three lines of scratch DS3 settled it in under a minute. The first version also
claimed "no fixture in either corpus uses the form, both greps come back empty" — a bad grep, and
`019_single_line_split` uses it in both families.

**Built 2026-09-11, migration half.** A pre-pass walks the configuration before a template is
emitted and records which groups of which vars are read. Each referenced `(var, group)` pair binds
its own capture named `id$group`; `indexVarReads` spends the group on that name and reads at group
0; `<group value="…">` goes through the same rewrite; and the `Group(0)` → `Group(1)` hack is gone.
A valued `<var>` — a Shapeshifter extension, since DS3's `<var>` takes an id and nothing else —
keeps its own name, because it holds one computed value and has no group to spend.

*The pre-pass is provably complete against DS3's source.* DS3 has exactly three reference-bearing
attributes: `GroupFactory:67` and `DataFactory:69–70` are the only callers of
`RefResolver.create`, so `<group value>`, `<data name>` and `<data value>` are the whole set. The
pre-pass scans those three plus `<var value>`.

*The derived name cannot collide.* `$` ends the id in both `LegacyRefs` and DS3's `RefParser`, so
`h$1` is unauthorable.

*Sabotage.* The old `Group(0)` → `Group(1)` hack restored: 3 tests. The old group-forcing restored:
5 tests, plus golden `001_csv_with_header` and `019_single_line_split`. `<group value>` skipping the
rewrite: 1. Binding every group rather than the read ones: 2.

**A correction worth keeping: `$h` is not the group-0 spelling.** It was described that way in
discussion. The *rule* is right — a reference naming no group reads group 0, `RefParser:139` — but
`$h` does not name no group; it names the group `h`, and both parsers refuse it as a malformed
number. The group-0 spellings are `$h$` and `@h`. Pinned by
`TestVarGroup.referenceWithNoGroupReadsGroupZero` and `bareDollarNameIsRefused`.

**Two residuals the audit found, neither built.**

- *A group the pattern does not have reads empty, silently.* `$h$9` against a two-group regex now
  yields nothing where it used to yield group 1's value — better, but still quiet. The pattern's
  group count is known at compile time, so this could be refused outright.
- *One id declared twice, once valueless and once valued, silently shadows.* Reads resolve to the
  match-storing declaration and the computed one binds a name nothing reads. Pre-existing ambiguity
  rather than something this change introduced.

**Built 2026-09-11, run-time half — and with it the issue is `resolved`.** `VarRegistry.slots` is
`Store[]`: one store per name, not an array indexed by capture group. `undoSaved` collapses with
it, and `get`, `entry`, `fromCurrentScope` and `put` all deal in a single `Store`. `store(name)` is
now exactly `entry(name)`, because a slot holds a store rather than somewhere to put one.

The group is gone from the compiled graph too — `CompiledRef.RemoteVar(varId, matchIndex)` and
`CompiledRef.Context(var, matchIndex)` no longer carry one. `CompiledRefs.indexed` lost its bounds
check and its array index, `framed` lost its `group != 0` guard, Body's four read sites went from
`stores == null || stores[0] == null` then `stores[0]` to one null check, and `noValues` — which
existed only to scan an array that never had more than one entry — is deleted.

**A native reference naming a non-zero group is now refused** rather than reading as absent for
ever: *"Reference to 'x' asks for group 2, but a variable holds one value and has no groups to
select from. Bind the group you want as its own capture."*

*One semantic shift, traced rather than assumed.* `bind()` always creates a `Store`, so a
shadowed-but-unwritten name now returns an **empty store** where it returned absent. Every reader
converges: `get` → null, `lastIndex` → −1, `latest` → null, `size` → 0. The two sites that now
proceed instead of returning early — grouping and the sorted for-each — each hit a second guard
that exits identically.

*And one allocation trade-off, measured rather than guessed.* A `Store` is two objects, itself and
`new TypedValue[2]`, where `Store[1]` was one — so the change saves an object when a shadowed name
is written and costs one when it is not. Instrumenting `bind()` and `pop()` over the suite:
**1,095 binds, 258 of them (24%) shadowed and never written**. A net saving of about half an object
per bind, so eager allocation is the right side of the trade. It is a ratio rather than a law, and
a workload that shadows far more than it writes would land the other way.

*Sabotage.* `store()` handing back a fresh store each time: 149 tests. Undo log not saving what it
replaced: 5. `bind()` recording the wrong owning depth: 3. The group refusal removed: 2.
`register()` binding at the current depth: 0 — a no-op rather than a gap, since `registerCaptures`
runs once at depth 0, where `0` and `depth` are the same expression.

**Unmeasured.** This is the hottest read in the engine — 24,960 reference resolutions per
operation on `apache_httpd` — and it has a benchmark point of its own.

Sites: `ds3/Ds3Migration.java` (`expression`'s binding rewrite, `indexVarReads`, the `<group>` path
at :337), `ds3/LegacyRefs.java`, `exec/CompiledRefs.java` `indexed`, `exec/Level.java`
`bindCaptures`, `exec/VarRegistry.java`.

### E49 — A capture holds the previous record's value when this record did not overwrite it
**`superseded` 2026-09-14 by design 35.** Opened 2026-09-11, built, measured, reverted the same
day, and then found to be two-thirds a rediscovery of a question already settled. Nothing is left
to fix here; what is left is worth reading, because how it went wrong is the useful part.

**What it claimed.** A template's captures are emptied in `Level.processMatch` only when
`matchCount == 1`, so a template that never matches on a record leaves its stores holding the last
record that did. Three demonstrations were run against the engine:

| input | output | expected |
|---|---|---|
| `k=1`, `nothing here`, `k=3` — a compiled capture | `[v=1][v=1][v=3]` | the middle record has no `k=` at all |
| `k=one`, `other=two`, `k=three` — a key-value capture | `[k=one][k=one][k=three]` | same shape |
| `a=1 b=2 key=old` then `key=new` | `[key=old][key=old]` | **the second record binds `key` and still reads `old`** |

**Why the first two are not defects.** They are E19's deliberately pinned half, resolved
2026-08-20 — *"half fixed, half pinned, split exactly where DS3 splits it"* — and this entry was
written without finding it. DS3 calls `root.clear()` once per `parse()` and **never between
records**, so carrying a capture forward is DS3's own behaviour and the golden fixtures record it.
Direct evidence: the 4625 event at `win_sec/input.txt:165` has no `Logon Type:` line at all, and
DS3's own output still emits `<LogonType>Interactive</LogonType>`, carried from the 4624 event at
line 21. There is even a test pinning it, `templateThatNeverMatchesLeavesItsStoreUntouched` (since renamed `templateThatNeverMatchesLeavesItsVariableUntouched`), whose
comment says *"Real DS3 does exactly this."*

**What the proposed fix did.** Moving the clear from first-match to dispatch entry was implemented.
It fixed the first demonstration and broke **four golden fixtures** — `win_sec`, `win_sec_strict`,
`win_app`, `win_app_xml` — because it was correcting behaviour the oracle defines. Reverted.

**The third demonstration was real, and design 35 deletes it.** `key=old` beating `key=new` is not
the pinned case: that record *did* bind `key`. It happens because a key-value capture invents a
variable name from the data and indexes it by which token of the record it was, so `old` sits at
index 3 and `new` at index 1, and an unindexed read takes the highest. Design 35 removes both
halves — a map var writes a **key into a declared variable**, so there is no dynamic name and no
positional index, and the defect has nowhere to live. See design 35 §5.

**What design 35 replaces this with.** The question E49 was really asking — *what is a capture's
lifetime?* — is answered by declaration rather than by a clearing heuristic. A variable declared on
the record template lives for the record; one declared on the source lasts the run; the DS3
migration declares everything on the source, which is provably faithful because `root.clear()`
runs once per parse. E19's pinned behaviour becomes a declaration rather than an inference, and
fidelity stops competing with correctness.

**Three things worth keeping from this.**

*Search the ledger before writing an entry.* E19 had settled two-thirds of this three weeks
earlier, and had a test with a comment saying so. An hour of implementation and an evening of
measurement bought what one grep would have.

*The golden fixtures are the oracle and they caught it.* No unit test did — the fix passed
everything it was given. Four goldens moved, and that is what §0 of design 35 now states as the
only hard constraint: a fixture's configuration may be rewritten freely, its output may not move.

*Three incompatible answers to one question is a missing concept, not three bugs.* E19's
first-match clear, the key-value captures' absence of any rule, and this entry's dispatch-entry
clear were each derived from where a template sits rather than from what its author meant. That
observation is what opened design 35.

Sites: `exec/Level.java` `processMatch`, `compile/Compiler.java` (the `KeyValue` exclusion from
`clearNames`), `exec/Store.java` `latest`. Superseded by `design/35-one-binding-with-a-lifetime.md`;
see also [E19](#e19--a-capture-not-re-matched-keeps-the-previous-records-value).

**Addendum 2026-09-14, design 35 phase 3.** Built. The key-value pairs put into the map the
capture names, read back by `{"get": {"var-id": m, "key": k}}`; the two demonstrations phase 0
pinned flipped with the phase, and the four fixtures that moved when the clear was moved did not
move now, because the migration declares on the envelope.

