# Design 33 — A compiled body is a program

Status (design 57, 2026-12-20): partly built; mostly wound back. Current: phase 2 alone, a body as a
`CompiledOp[]` under the type switch (§10), and §11's rule that the compiled graph holds arrays and
fields. Not current: the opcode program of the title, §1 and §6, phases 1, 1b and 3 having been
wound back on 2026-09-11 (§10); and in §11 the step rows (the step layer was deleted by design 38 §7
'What phase 4 deleted', D52) and `Store`, the key indexes and the data-keyed `Names` and `ValueMap`
rows (design 35 §5 and §8).

*Proposed 2026-09-10, from design 31 phase 2's measurement and from the owner's reading of it:
"the big switch was better… is there another way we could optimise a switch like this with maybe
an array of ops and an op index?" That is the shape this design takes, and the reason it is a
design rather than a preference is that the same question was measured four ways first.*

*Engine only. It touches no golden and no configuration.*

## 1. What is being proposed

*Superseded by §10 (2026-09-11): the opcode array was wound back; a compiled body is a
`CompiledOp[]` dispatched by the type switch.*

**A compiled body becomes an `int[]` of opcodes beside a `CompiledOp[]` of operands**, dispatched
by an `int` switch:

```java
for (int pc = 0; pc < codes.length; pc++) {
    switch (codes[pc]) {
        case OP_TEXT -> out.write(((CompiledOp.Text) ops[pc]).value());
        ...
        default -> throw new IllegalStateException();
    }
}
```

One interpreter, over one sealed vocabulary, exactly as design 27 ruling 2 requires. Nothing
moves onto the nodes, no visitor interface appears, the records stay records. What changes is the
*selector*: an `int` the compiler wrote, rather than the node's identity discovered at run time.

## 2. Why the type switch is the thing being replaced, and not a baseline to return to

Design 31 §9 has the evidence; this is what it amounts to.

**A pattern switch over a sealed type is an `instanceof` chain.** `SwitchBootstraps
.generateTypeSwitchSkeleton` (JDK 25) emits `aload; instanceof C_i; ifeq next` per arm, in case
order. The `tableswitch` visible in the bytecode selects on the *restart index*, not on the type
— it exists so a guarded pattern that fails can re-enter the chain. So the cost is linear in the
number of arms and depends on the order the arms were written in.

**At 26 arms the chain is a call the JIT will not inline.** `Body$$TypeSwitch::typeSwitch` is 389
bytes, past `FreqInlineSize`, and `PrintInlining` reports "hot method too big" inside `Body::body`
itself. Smaller ones do inline: `Level`'s is 69 bytes, `CompiledRefs`' 109, `Conditions`' 165.
**The size depends on how many arms are declared, not on how many kinds occur** — so a 26-arm
switch pays the un-inlinable call even on a workload that only ever executes four kinds, and no
amount of arm reordering removes it.

Priced on their own, per dispatch, over 1,024 nodes:

| kinds at the site | type switch | **op index + `tableswitch`** | interface call |
|---|---|---|---|
| 1 | 1.717 | 1.585 | 0.364 |
| 4 | 2.146 | **1.617** | 4.996 |
| 8 | 2.704 | 3.566 | 5.253 |
| 26 | 3.664 | **1.893** | 1.467 |
| 32 | 4.153 | **1.858** | 1.522 |

The op index beats the type switch at every arm count sampled except eight, where both micro
readings are anomalous and neither is explained (design 31 §9 records the hole rather than
rounding it off). It has no cliff, because there is no generated method to outgrow.

## 3. The precedent, which is one module away

**The regex library already does this.** `Plan` holds `int[] op` with parallel `int[] a`, `b`, `c`
operand arrays and side tables (`literals`, `classes`, `charClasses`, `branchTables`), and
`PlanRunner`, `Nfa`, `Backtracker`, `FancyBacktracker`, `Closures` and `PikeVm` all dispatch on
`switch (op[pc])`. Seven interpreters, six to fourteen arms each, all of them the shape proposed
here.

That is the elegance argument, and it is not borrowed from VM folklore: **the engine would be
dispatching the way its own regex library already dispatches.** It also means the pattern has a
worked answer in this codebase for the questions that come next — how operands travel beside the
opcodes, how side tables are indexed, how a program is built by a compiler pass.

## 4. The survey: every switch in the codebase, classified

135 switches. 68 are over a sealed type — 609 arms. The rest select on an enum, an `int` or a
`String`, and are **not** this design's business: an enum switch is already a `tableswitch` on an
ordinal with no type test, which is what this design is trying to obtain.

**Run-time, per record — this design's subject.** Ranked by dispatches per 256 KiB operation
(design 31 §8's count), not by arms:

| site | arms | busiest row | dispatches per operation |
|---|---|---|---|
| `CompiledRefs.write` / `.resolveValue` | 6 + 6 | `progressive` | 209,724 |
| `Level.match` | 6 | `win_sec_strict` | 569,199 |
| `Body.body` | 26 | `element_storm` | 150,060 |
| `Steps.step` | 23 | `progressive` | 104,862 |
| `Conditions.evaluate` | 10 | `apache_httpd` | 30,864 |
| `Predicates.matches` | 7 | with `take-while` steps | unmeasured |
| `Comparisons` (`cast`, `compare`) | 8 + 2 | every comparison | unmeasured |
| `Level` capture sources | 3 | per capture bound | unmeasured |

*Design 31 §1's arithmetic was wrong and is corrected here*: `Steps` has **23** arms, not 32, and
`Level.match` has **6**, not 9 — those figures counted nested switches with their parents. The
five interpreters hold **71** arms, not 89.

**Compile-time, per compiled configuration.** Not this design's subject for dispatch cost, but
named because the benchmark has compile rows and they are measurable: `BodyCompiler` (54),
`ReferenceCheck` (28 + 10 + 5), `StepCompiler` (24), `StructureCheck` (12), `ConditionCompiler`
(11 + 4), `MatchCompiler` (9 + 7 + 5 + 4), `CaptureCompiler` (5), `TemplateUses` (5).

**Configuration parsing, per read.** `OutputJson` (54), `MatchJson` (24 + 9 + 7 + 2),
`ConditionJson` (10 + 4), `ReferenceJson` (5 + 2), `Ds3Migration` (7 + several).

**The regex library's own compile-time passes**: `Analysis` (eleven switches), `Normalise`,
`Reverse`, `NfaCompiler`, `PlanCompiler`, `NodeTree`, `Lowering`, `BytePattern`. Its *run-time*
interpreters already dispatch on `int` — see §3.

**Other dispatch shapes, for completeness.** There are exactly two `else if (… instanceof …)`
chains in the whole codebase, so the type switch is the only pattern of its kind at scale. And
one compiled node already carries its behaviour as data rather than as a case:
`CompiledOp.Transform` holds a `Function<List<TypedValue>, TypedValue>`, which is a megamorphic
call per execution — the opposite pattern, worth measuring under E46's heading rather than this
one.

## 5. Phasing, with B as the control that separates two effects

**Design 31's A/B changed two things at once and cannot separate them**, which is the honest
reason phase 1 exists. It replaced the dispatch *and* dissolved a 1,596-byte method into 26 small
ones. `PrintInlining` shows the second mattered on its own: `Body::emit` is 50 bytes and was
failing to inline with "already compiled into a big method" — blocked by the method it sat in,
not by anything about itself — and it inlined once the method was split. So the +5.64% measured
on `log_sessions` is of unknown composition.

**Phase 1 — B, the control.** Keep the type switch exactly as it is; extract each arm into a
method, so the arms become `case final CompiledOp.Text text -> text(text);`. A small, safe change
that dissolves the giant method and nothing else. Measure it against the same floor. Whatever it
gains is the *inlining* half, and it is available whichever dispatch wins.

*The prediction, written before the run, as this project's benchmark page requires.* Asking the
compiler first: `Body::body` goes from **1,596 bytes to 758** — halved, and still over
`FreqInlineSize` at 325, so it is still a method the JIT will not inline. `Body$$TypeSwitch` is
untouched at 389 bytes and still refuses to inline, and the count of "already compiled into a big
method" across a `log_sessions` run falls only from 62 to 57. So the mechanism §5 assumed —
lifting the budget exhaustion — is *not* what B delivers. What it can still deliver is different:
C2 inlines only the arms a workload actually executes (`text` at 9 bytes and `valueOf` at 17 both
inline hot), so the compiled hot path shrinks even though the bytecode does not.

**Predicted: a small gain on `log_sessions`, one to three points, and less than design 31 phase
2's +5.64%.** If B lands near zero, the +5.64% was dispatch and phase 3 should collect it. If B
lands near +5.64%, the dispatch was never the problem and phase 3 can be dropped — which is §7's
first bullet, and the outcome this design should be happiest to find.

### Phase 1's result, 2026-09-10: the prediction held and the design's premise did not

*Six interleaved rounds against `8b49ffd3ec`, order alternated within each round.*

| workload | median | range | agreed | body ops per operation |
|---|---|---|---|---|
| `log_sessions` | **+2.35%** | +0.76 to +3.18 | **6/6 faster** | 111,211 |
| `element_storm` | **−2.22%** | −5.17 to −0.71 | **6/6 slower** | 150,060 |
| `apache_httpd` | +0.15% | −0.85 to +0.86 | 3/6 — flat | 56,402 |
| `win_sec_strict` | +0.11% | −0.78 to +1.27 | 4/6 — flat | 11,834 |

**The prediction was right about `log_sessions`** — one to three points, and less than design 31
phase 2's +5.64% — which attributes roughly 40% of that figure to the method split and leaves the
rest to the dispatch and the registers. **It said nothing about `element_storm`, which lost 2.22%
with every round agreeing.** Six rounds on either side of zero is not drift.

**Why, from `PrintInlining` rather than from reasoning.** `Body::element` is **66 bytes** — a
fifth of `FreqInlineSize` — and fails to inline with "already compiled into a big method". The
budget exhaustion this phase existed to remove did not lift; it **moved**, off `CompiledRefs
::write` and onto the extracted arms. `element_storm`'s two hot instructions are `Element` and
`Attribute`, so code that had been inline inside `body` became a call that often is not, and the
`structure()` lambda that escape analysis had been scalar-replacing now escapes — 76,860 times per
operation on that row.

**What that establishes, and it changes this design's shape.** `Body::body` is still 758 bytes
after extraction, and what keeps it there is not the dispatch: it is **26 arms each passing eight
arguments**. An `int` switch would be no smaller. So phase 3 cannot fix this either, and design 31
phase 2 was small — 130 bytes — for a reason this design had assigned to the wrong cause: not
because the ops carried their own dispatch, but because the eight parameters had become
**registers**, leaving each arm a one-argument call.

**A phase is therefore inserted, and it is the one that isolates the parameters.**

**Phase 1b — the registers.** Keep the type switch and keep `List<CompiledOp>`; collapse the eight
parameters into fields of `Body`, saved and restored by the entry as design 31 phase 2 did.

*The estimate written here first — "twenty-six one-argument calls is roughly 200 bytes, which is
under the threshold" — was wrong, and the check it prescribed is what caught it.* Built, the
entry `body()` is **130 bytes** and inlines; the loop `run()` is **591**, still over
`FreqInlineSize` and still "hot method too big". A 26-entry `tableswitch` table plus 26 casts and
calls does not fit under 325 however few arguments each call takes. Design 31 phase 2's loop was
37 bytes because it contained **no switch at all**, which is the part of that result this design
had not accounted for: some of what looked like the register change was the absence of the table.

`element` and `attribute` still fail inside `run` with "already compiled into a big method", once
each where phase 1 showed twice — the exhaustion halved rather than lifted.

**1b was built, gated at 1,157 tests, and deliberately not benchmarked.** The check that was
written to decide whether the reading was worth taking said no, and the owner stopped the run on
the same ground. That is the rule working rather than being skipped: half an hour of box time
would have produced a number whose mechanism had already been refuted, and the project has spent
enough evenings measuring things whose explanation arrived afterwards.

*What this establishes independently of the benchmark:* **no arrangement of a 26-arm switch is
inlinable**, whatever it switches on and however many arguments its arms take. Phase 3's `int`
dispatch will not change that either. If an inlinable interpreter loop is worth having, the only
shape that delivers one is a loop with no switch in it — which is what design 31 built and what
this design rejected on other grounds.

*Phase 1's own disposition is undecided and deliberately so.* It is +2.35 and −2.22 on the two
rows that execute the most instructions, which is not a change worth keeping for itself. It is
kept in the tree as phase 1b's base, because 1b's shrinkage only works on top of it, and the pair
must be measured together as well as apart.

### The structural refusal stops being a closure, 2026-09-10

*Found by phase 1's regression rather than looked for, and separable from the rest of this
design: it is an allocation question, not a dispatch one.*

`Body.structure(Runnable, kind, name)` wrapped every `startElement`, `endElement`,
`startAttribute`, `endAttribute` and `namespace` call so that the sink's structural refusal became
the run's last message naming the instruction that broke it. **That shape is right** — the sink
knows the rule, the body knows the instruction, and deferring means the message is built only on
the path that is refused. It is also free *when it inlines*, and `PrintInlining` showed
`structure` (52 bytes) inlining at five of its ten sites and failing at the other five.

It is now a `try`/`catch` at each call, with the message built by a `refused(kind, name, e)`
helper. Identical message, identical semantics, no capturing lambda.

**Measured before the change was kept, as the gate for it:** `element_storm` allocated
**42,376,495.8 B/op** and now allocates **38,921,390.2** — **−3,455,105 bytes per operation,
−8.2%**. That row writes 40,260 elements and 36,600 attributes, at two capturing sites each, so
153,720 lambdas per operation at about 22.5 bytes apiece. The estimate offered beforehand as a
*ceiling* — "at most 3.7 MB" — turned out to be the actual figure, which means escape analysis
was scalar-replacing approximately none of them.

*Added by design 58 (2026-12-20, K24): commit bd83c65dcc (2026-09-11), which took the Java collections out of the output sinks (design 29 §8 phase 5's namespace scope among them), measured the same row from 38,921,390 B/op to 35,466,197, −8.9%.*

**The catch is at each call rather than around the interpreter's loop, and that is not
stylistic.** A loop-level handler would enclose the nested body an element runs, so a *text*
placement the sink refuses three levels down would be caught by the enclosing element's handler
and reported as that element's fault. The version first proposed in conversation had exactly that
defect; catching at the call keeps the instruction named correctly, and leaves a refusal from any
other instruction to reach `Run`, which reports it without naming one — which is what it did
before.

**Phase 2 — the ops as an array. Built 2026-09-10.** `List<CompiledOp>` becomes `CompiledOp[]`
wherever a body is executed — `If.then`, `When.body`, `Choose.otherwise` and `Choose.when` (now
`When[]`), `Switch.cases` and `defaultBody`, `Variable.body`, `Element.body`, `Attribute.body`,
`ForEach.body`, `ForEachGroup.body`, `CompiledTemplate.body`, and `RootPlan`'s prologues and
tails — with the type switch still in place. Eight files, +36/−35.

*The indicators, which are not a benchmark:* on `log_sessions`, `java.util.List::…` calls failing
to inline with "no static binding" fall from **252 to 236**, and mentions of
`ImmutableCollections$ListItr` from **31 to 18**. The iterator and the interface calls are off
the body path; the rest of the `List` traffic is stores, captures, sort keys and function
arguments, which is not this change's business.

*And it confirms 1b's constraint rather than escaping it:* `run()` is **589** bytes, against 591
before. Removing the collection did not shrink the switch, because what holds it near 590 is the
26-entry jump table and its casts.

**The audit found one real cost.** `BodyCompiler.compile` used to return `List.copyOf(ops)`,
which was **immutable** — a write threw. An array cannot be immutable in Java, so a guarantee
that was a type is now a rule. It matters because a compiled project outlives the runs that use
it and is shared between them (D35): a run that wrote into a body would be editing every later
run's program. Nothing writes to one — checked — and the rule is written into `CompiledOp`'s own
javadoc rather than left to be discovered. `CompiledTemplate` keeps its defensive copy, as
`body.clone()`; `RootPlan` keeps `List.copyOf` on the outer lists, its inner arrays shared exactly
as its inner lists were.

*Two smaller findings, both benign.* Record `equals` and `hashCode` on the body-carrying records
are now identity-based, which nothing depends on — the one `Set<CompiledOp.Transform>` is built
on an `IdentityHashMap` deliberately and no test compares a compiled op by value. And
`RootPlanner` slices with `Arrays.copyOfRange` where it used `subList`: a copy rather than a
view, at compile time only, which also stops a slice retaining the whole level.

**Phase 3 — C, the program. Built 2026-09-10.** The derived `int[]` of codes, and
`switch (codes[pc])`, on `Body`. Measured against phase 2, so what is measured is the dispatch
and nothing else.

*What it is:* `CompiledOp` gains 26 `OP_*` constants, contiguous from zero, and
`codeOf(CompiledOp)` — a switch expression over the sealed type, so javac still refuses a 27th
kind that is not mapped. `CompiledBody(int[] codes, CompiledOp[] ops)` is the program;
`CompiledBody.of` derives every code from its own op, `slice` gives `RootPlanner` its prologue and
tail, and `EMPTY` is shared. `Body.run` reads `codes[pc]` and casts `ops[pc]`.

*The dispatch is now a jump table, from `javap` rather than from hope:* `tableswitch { // 0 to
25 }` where phase 2 had an `invokedynamic` to a generated `typeSwitch`, and `Body$$TypeSwitch`
has left the inlining log entirely — **4 mentions before, 0 after**. No `instanceof` chain, no
un-inlinable bootstrap method, and the order the arms are written in stops being a performance
property.

*It does not make the loop inlinable, exactly as phase 1b said:* `run` is **532** bytes against
589, still "hot method too big". The table plus 26 casts is that size, and no arrangement of a
26-arm switch escapes it.

**What was given up, and what holds it now.** A sealed type switch is exhaustive by javac's rule;
an `int` switch is not, and a sparse set of constants would turn the `tableswitch` into a
`lookupswitch` — a binary search wearing the same syntax. `OpcodesTest` holds three properties:
the codes are dense from zero, every permitted kind has a constant named after it, and there are
no constants without a kind. All three are sabotage-verified.

*The residual, which no test covers.* Nothing proves `codeOf` returns the <i>right</i> constant
for a given type — only that the names line up. A genuine mis-mapping would survive all three
tests. What catches it is the cast in the interpreter's arm: the wrong arm receives the wrong
operand type and throws immediately on that instruction's first execution. That is a run-time
guard where the sealed switch gave a compile-time one, and it is this design's honest price.

*Three phases for three effects, because design 31 phase 2 changed two at once and could not
attribute what it measured.* That is this design's whole procedural lesson from its predecessor,
and skipping a phase to save an evening would reproduce the mistake exactly.

**Phase 4 — the rest, ranked by §4's volumes**: `CompiledRefs` and `Level.match` before
`Body`-sized work, because they are the busiest and their switches are small enough to inline
today — which means they may *not* gain, and finding that out is the point.

**Phase 5 — the record**, and a ruling on whether the compile-time and JSON switches are worth
the same treatment. The prior is no: they run once per configuration, and 54 arms of `BodyCompiler`
cost nothing per record.

## 6. What has to be decided

*Superseded by §10 (2026-09-11): no opcode shape was kept; the type switch stays.*

**Two choices, and they are independent.** *What* is switched on — a type, or an ordinal — and
*where* the ordinal comes from. The ops are in an array in every variant; a body is already a
`List<CompiledOp>`, so "an array of ops" is not the alternative to the int switch, it is what
holds the operands in all of them.

*On the ordinal's type:* an `int` and an enum are both a `tableswitch`. An enum costs one further
dereference to reach the ordinal, and buys type safety and a readable case label. There is no
reason to prefer the bare `int` here — the regex library uses one because its opcodes are packed
beside three parallel `int` operand arrays and are read in the same breath as them.

*On where it lives:* a **field on the node** (`op.opcode`) is a `getfield` with no dispatch, and a
record cannot have one — records implicitly extend `java.lang.Record`, so there is no base class
to hold it, and a record's components are read back through accessors. A **virtual accessor**
(`op.kind()`) is not an option at all: it puts a megamorphic call in front of the switch, which is
what §2 is removing, and it measured worst of the four shapes. A `static final int CODE` per
record is not an option either — statics are not virtual, so it cannot be reached through
`CompiledOp`.

**Ruled 2026-09-10: an `int`, derived, in an array beside the ops — and the ops as an array too.**

```java
static final int OP_TEXT = 0;
static final int OP_VALUE_OF = 1;
...

static int codeOf(final CompiledOp op) {
    return switch (op) {              // a sealed switch expression: javac checks exhaustiveness
        case CompiledOp.Text ignored -> OP_TEXT;
        ...
    };
}
```

The type switch survives, runs **once per op at link time**, and the run dispatches on
`codes[pc]`. Three things follow, and the first two answer objections this document raised
against the array shape in earlier drafts:

*The codes cannot drift from the ops*, because they are computed from them rather than authored.

*The compile-time exhaustiveness check survives.* It was only ever a **hand-written** code that
lost it: `codeOf` is a switch expression over a sealed type, so a 27th kind fails to compile
there. An enum was considered for this and is not needed — a compile-time `int` constant is a
legal case label, so `case OP_TEXT ->` reads exactly as `case TEXT ->` would, without the
ordinal dereference an enum switch pays.

*The codes must be contiguous from zero.* javac emits a `tableswitch` for a dense set of case
constants and a `lookupswitch` — a binary search — for a sparse one. Assigning `OP_*` from zero
with no gaps is what makes the dispatch O(1), and it is an invariant worth a comment and a test
rather than an accident of how the constants were typed.

**And the ops travel as `CompiledOp[]`, not `List<CompiledOp>`.** This is a separate ruling with
its own evidence: `PrintInlining` on `apache_httpd` reports `java.util.List::size` failing to
inline at **81** sites with "no static binding", `List::get` at 68, `List::add` at 57,
`List::iterator` at 21 and `List::isEmpty` at 17. Those are interface calls the JIT cannot bind
because the receiver profile is polluted across `List` implementations engine-wide; some sites do
resolve to `ImmutableCollections$List12` or `ListItr` and inline, and many do not. An array
turns every one of them into an `aaload` or an `arraylength`, pairs naturally with `codes[pc]`,
and removes the iterator a body allocates per execution. It is not free to make: `List<CompiledOp>`
appears throughout the vocabulary — `If.then`, `When.body`, `Element.body`, `Choose.otherwise`
and the rest — and in the passes that build them.

*The alternative, if the boilerplate is judged worth the strictness:* `abstract sealed class
CompiledOp` with a `public final int opcode` set by each subclass's constructor. It cannot drift
either, needs no second array, and leaves the compiler's signatures alone — at the cost of the
vocabulary's records, about eight lines per kind, and ~70 kinds if this extends past `Body` to
`CompiledStep`, `CompiledRef`, `CompiledCondition` and `CompiledMatch`. What records are buying
was checked rather than assumed: the only `Set<CompiledOp.…>` is `Body.warnedNumeric` and it is
built on an `IdentityHashMap`, so record `equals` is deliberately unwanted; no deconstruction
pattern exists anywhere; no test compares a compiled op by value. Concision, and nothing else in
use.

**What is lost.** The compiler no longer checks exhaustiveness: a sealed type switch fails to
compile when a kind is added, and an `int` switch does not. The mitigation is a `default` that
throws and a test asserting every kind maps to an opcode — which is weaker than the compiler and
must be said out loud rather than discovered.

**What is gained beyond speed.** The order of the arms stops being a performance property. Design
30 removed a map lookup because the compiler knew the key; this removes a linear scan for the
same reason — the compiler knows which instruction it emitted.

## 10. The result, and the wind-back — 2026-09-11

**The five-point set and an interleaved pair settled this design, and the answer is one of its
four phases.**

*The set, point 18 to each phase in turn (`design/benchmarks/points.md` carries the full table):*
point 21 — `List<CompiledOp>` becoming `CompiledOp[]`, with the type switch still in place — is
where everything moves: `apache_httpd` −0.8 → **+7.2**, `csv_header` −6.2 → **+6.2**,
`regex_lines` −5.7 → **+3.9**, `log_sessions` −0.4 → **+4.5**. Point 22's opcodes add about a
point on average and sit inside the protocol's per-row resolution.

*The pair, point 18 against point 19, six interleaved rounds:*

| workload | median | min | max | agreed |
|---|---|---|---|---|
| `progressive` | **−8.64%** | −8.95 | −8.05 | **6/6 slower** |
| `regex_lines` | **−6.55%** | −9.35 | −4.66 | **6/6 slower** |
| `csv_header` | **−5.23%** | −6.36 | −4.51 | **6/6 slower** |
| `apache_httpd` | −0.57% | −1.32 | −0.12 | 6/6 slower |

`progressive`'s six rounds span 0.9 of a point, so this is not drift: **extracting the arms and
turning the parameters into registers cost throughput on every workload it touched**, most where
a body holds fewest instructions, and bought nothing anywhere.

**So phases 1, 1b and 3 are wound back to point 18, and the design's deliverable is phase 2
alone.** The arrays are kept and rebuilt on point 18 directly, rather than reverting 19 and 22 out
from under them: phase 2 was written against extracted arms and registers, and a straight revert
would leave it entangled with code that is going.

**Rebuilt on point 18 and measured there, six interleaved rounds, no failures:**

| workload | median | min | max | agreed |
|---|---|---|---|---|
| `regex_lines` | **+12.38%** | +8.41 | +15.93 | **6/6 faster** |
| `csv_header` | **+10.37%** | +9.58 | +11.57 | **6/6 faster** |
| `apache_httpd` | **+7.84%** | +6.55 | +8.78 | **6/6 faster** |
| `log_sessions` | **+4.82%** | +3.77 | +5.87 | **6/6 faster** |
| `progressive` | −0.67% | −1.30 | −0.49 | 0/6 faster |

**Larger than the five-point set implied**, and for a reason that vindicates the wind-back: at
point 21 the arrays were measured on top of phase 1's losses, so part of their value went on
paying those back. Against a clean base, a change of eight files and fifty-two lines — four of
them in the interpreter — is worth **+12.4% on `regex_lines` and +10.4% on `csv_header`**.

*`progressive` loses two thirds of a point, consistently, and it is recorded without an
explanation.* The obvious candidate — that a one- or two-element body is better served by
`ImmutableCollections.List12`, which holds its elements in fields rather than behind an array
indirection — dies on `csv_header`, whose bodies are 1.7 instructions each and which gains 10.4%.
What is true is that `progressive` is step-bound, 104,862 steps per operation against 52,431 body
ops, so its body work is a small share of its time and this is near the harness's floor. A small
real cost of unknown cause, which is what it should be called until `CompiledSteps` is converted
and the row is read again.

**What this design got wrong, stated as plainly as it stated its predictions.** It opened by
arguing from inlining — a 389-byte chain the JIT refuses at 26 arms — and that mechanism never
fired: the loop was un-inlinable at 758, 591, 589 and 532 bytes alike. The dispatch it was named
for is worth about a point. What paid was the thing it treated as a supporting phase: **an
interface call the JIT could not bind, on every element of every body, replaced by an array
load.** The owner's reading — that arrays and ints might be worth having on their own, separately
from any inlining story — was the correct one, and the design's ordering had it as a control
rather than as the point.

**What is left unresolved, and deliberately not spent on:** whether phase 1's loss was the arm
extraction or the registers. Both are going, so separating them would buy a fact and no decision.

**What survives for later.** Phase 3's opcode work is recorded rather than deleted — `CompiledOp`'s
`OP_*` constants, `codeOf`, `CompiledBody` and `OpcodesTest` are in `86caf58748` if a site ever
justifies them. §6 shape 1, the abstract class with a `final int opcode` field, was never built and
is the only dispatch shape that gets a jump table without the second array load; its ceiling is
the point that phase 3 measured. And point 20's `try`/`catch` for `structure` stands on its own
allocation evidence — `element_storm` 42.4 → 38.9 MB/op — and is parked in `82c9c7f911` to be
re-applied as its own change with its own reading, rather than folded into the array measurement
and confusing it.


## 11. Every collection left in the compiled graph

*Inventoried 2026-09-11, after the body arrays landed, because the measured value of that change
(+12.4% on `regex_lines` for eight files) makes the rest worth doing rather than worth arguing
about. The goal is that a compiled graph holds arrays and fields, and that every surviving
collection is one whose key is **data** — which is design 30 §1's rule, arrived at from the other
direction.*

### A. Walked while a record runs — convert

*Amended by design 38 §7 'What phase 4 deleted' (2026-09-16, D52): the `CompiledSteps` and
`CompiledStep` rows went with the step layer. In the `onlyMatch` row, the guard on `__match_idx` is
now `match_limits` with `"of": "parent"` (design 51 M3, M10).*

Ranked by how often the walk happens. "per match" tops out at 569,199 per operation on
`win_sec_strict`, "per dispatch" and "per instruction" are the counts design 33 §4 took.

| site | type | walked | note |
|---|---|---|---|
| `CompiledTemplate.onlyMatch` | **`Set<Integer>`** | per match | *Converted 2026-09-11 to a sorted `int[]`.* It was `onlyMatch.contains(matchCount)` — a hash lookup and an `Integer` box — but **no corpus workload sets the field**, so the benchmark cannot see it. Two things were found doing it: the native field had **no run-time test at all** (disabling the filter passed the whole suite; `OnlyMatchTest` covers it now), and it is **not** DS3's `onlyMatch` — that attribute counts the *parent's* matches and compiles to a guard on `__match_idx`, so the two are different predicates sharing a name |
| `CompiledTemplate.captures` | `List<CompiledCapture>` | per match | bound in `Level`, and again in `Body.registerCaptures` |
| `RootPlan.roots`, `CompiledOp.Apply.candidates` | `List<CompiledTemplate>` | per dispatch | what `Level.dispatch` walks to find a winner |
| `CompiledSteps.steps` | `List<CompiledStep>` | per progressive match | 52,431/op on `progressive` — the row that lost 0.67% to the body arrays and may get it back here |
| `CompiledStep.Choice.alternatives` | `List<List<CompiledStep>>` | per choice | doubly nested; becomes `CompiledStep[][]` |
| `CompiledStep.Optional/Repeat/Sequence/Peek/Not.steps` | `List<CompiledStep>` | per step | the rest of the step vocabulary |
| `CompiledCondition.And.conditions`, `Or.conditions` | `List<CompiledCondition>` | per condition | 8,496/op on `apache_httpd`; E46 also wants the `stream()` off this path |
| `Transform.select`, `Replace.select`, `CallFunction.select`, `CallFunction.sequences` | `List<CompiledRef>`, `List<VarName>` | per instruction | 24,768 transforms/op on `apache_httpd` |
| `Replacer.pieces` | `List<Piece>` | per replace | |
| `CompiledOp.ForEach.sort` | `List<SortKey>` | per sorted walk | |
| `CallTemplate.args`, `params` | `List<Arg>`, `List<Param>` | per call | |
| `RootPlan.prologues`, `tails`, `opened` | `List<CompiledOp[]>` | once per document | already hold arrays; the outer list is cold and may stay |

### B. Keyed by data — these stay, and are not defects

*Amended by design 35 §8 'The slot array becomes genuinely fixed' and §5 'The collapse, stated'
(built 2026-09-14, §12 phase 4): the `Names` row is gone, since a key-value capture puts into a
declared map and no name arrives from the data, and the `ValueMap` row went with the instruction (a
declared map). Only `Switch.cases` remains; the byte switch of design 31 §5 was never built or
ruled.*

Design 30 §1: a map consulted at run time is a defect only when its key is **already known at
compile time**. These three are keyed by a value that arrives in the input, which is what a map is
for.

| site | key | why it stays |
|---|---|---|
| `Names.all` / `Names.keys`, via `VarRegistry` | a key-value capture's name, from the input | 14,140/op on `ausearch`. **This is the one the owner expects to be the last, and it is** — every other name is a slot |
| `CompiledOp.Switch.cases` | the selected value | data |
| `CompiledOp.ValueMap.entries` | the subject value | data |

*Two of those three could still go, but not by becoming arrays.* `Switch` and `ValueMap` both
resolve their selector to a **`String`** first — a decode and an allocation per execution — and
then hash it. Design 31 §5 is the alternative: match the selector's *bytes* against cases the
compiler knows, as a length-bucketed comparison or a trie. That removes the map as a consequence
rather than as the goal, and it removes the decode, which is the larger cost. It is a separate
change from this inventory and should be measured as one.

### C. Cold — once per run or at link time

`CompiledProject.templates` (walked by `registerCaptures` once per run, and by the compiler),
`CompiledProject.functions` (bound once per run), `CompiledProject.warnings` (emitted once).
Converting these buys nothing measurable and costs the compiler's readability; they are listed so
that a later survey does not have to rediscover that they were considered.

### D. Adjacent, and not a graph collection

`Transform.function` is a `Function<List<TypedValue>, TypedValue>`, so `Body.inputs` **allocates a
`List` per transform** — 24,768 per operation on `apache_httpd` — to call it. That is an
allocation question in E46's family rather than a collection in the graph, and changing it means
changing the `Transforms` library's signatures. Named here because a survey of collections will
otherwise keep finding it and keep setting it aside.

### E. The run state, which this inventory's scope missed

*Amended by design 35 §8 '`Store` disappears, and a slot holds a value' and §5 'The collapse,
stated' (built 2026-09-14): `Store` is deleted and a slot holds a `TypedValue`; `Body.keyIndexes`
went with the `key` instruction.*

*Added 2026-09-11, after the graph was finished and the owner asked the question the inventory
should have asked itself: **what collections are read repeatedly while a record runs?** §11 was
scoped to the compiled graph, and the two hottest collections in the engine are not in it.*

| collection | where | read per |
|---|---|---|
| `VarRegistry.slots` — `List<List<Store>>` | `get`, `store`, `entry`, `fromCurrentScope` each do `slots.get(slot)` | **every reference resolution** — 24,960 per operation on `apache_httpd`, and `log_sessions` resolved 246,266 names per operation before design 30 made them slots |
| `Store.values` — `List<TypedValue>` | `get`, `set`, `remove`, `size`, `lastIndex`, `clear` | **every capture write and every value read** |
| `Body.keyIndexes` — `List<Map<String, Filed>>` | outer by slot, inner by the key's value | per `key` / `key-get` |
| `FunctionRuntime.definitions`, `notRunInPreview`, `state` | binding and invocation | per extension-function call |

**This is design 30's unfinished half, and it is worth naming as such.** That design removed a
`HashMap` lookup per resolution and replaced it with `slots.get(name.slot())` — the lookup became
O(1), which was the point, and it is *still a collection read on the hottest path in the engine*.
`Store.values` is the same shape one level down: every capture a template binds and every value a
reference reads goes through a `List<TypedValue>`.

**Both are run state, not graph**, so the rule that governs them is different. A body is
immutable and shared between runs, which is what made `CompiledOp[]` safe and what the no-writes
comment on `CompiledOp` is for. A store is written constantly, by one run, and grows: `Store.set`
pads with nulls up to the match index. So the conversion is not a type change but a small
growable-array implementation — the thing `ArrayList` already is, minus the interface call and
minus `Integer` boxing where indices are involved.

*Order, by reads:* `VarRegistry.slots` first, `Store.values` second, and then a decision on
`keyIndexes` and the function runtime, which are per-instruction rather than per-resolution.

*And the honest prior, given what §10 measured:* the body arrays were worth +12.4% on
`regex_lines` for a change of this shape, so these two are not obviously smaller. But `slots` is
read through `ArrayList` at a site that is probably monomorphic, where the body lists were
polluted across every `List` implementation in the engine — which is the mechanism §10 says
actually paid. That difference is a reason to measure each on its own rather than to assume the
result carries over.

### The order to do them in

By walks per operation, which is the ranking that predicted the body result: **`onlyMatch` and
`captures` first** (per match, and `onlyMatch` boxes), then **`roots`/`candidates`** (per
dispatch), then **the step vocabulary** (`CompiledSteps` and the six nested step records, which
are one change), then the condition lists and the `select` lists. Each is mechanical and each
should be gated the same way: convert, run the corpus, and take one interleaved reading on the
rows the counts say can move.

## 7. What would make this a mistake

- **If phase 1 (B) collects most of the gain**, then the dispatch was never the problem, the
  giant method was, and the right answer is B alone — a change of a few dozen lines that keeps
  the sealed switch and its exhaustiveness check. This is the outcome the design should be
  happiest to find, and phase 1 is ordered first so that it can.
- **If phase 2 shows no movement over phase 1**, the same conclusion follows for the opcode
  array, and design 27 ruling 2 stands with a measurement behind it.
- **If the opcode and the node can drift apart** — an `ops[pc]` whose `codes[pc]` says something
  else — the design has traded a compiler-checked invariant for a silent wrong answer, which is
  worse than the cost it removes. neither §6 shape can do this — a derived
  code array is computed from the ops, and a field is set by the node's own constructor. The
  failure mode survives only if the codes are ever authored by hand, which is why §6 derives
  them.
