# Design 29 — The compiled graph decides: configuration read once, not per record

Status (design 57, 2026-12-20): built (five phases, complete 2026-09-09, D51); partly superseded.
Current: phases 1, 3 and 5 in substance, and §9's method. Not current: phase 2, the compiled step
(the step layer was deleted by design 38 §7 'What phase 4 deleted', D52) and its two compiled
readings for a byte-order mark (removed by design 32 §7 phase 4); phase 4's deferral of the
conditions (compiled after all, design 30 §8 rulings 2 and 10); and §2's rule for guards (guards are
gone, design 51 M3).

*Proposed 2026-09-08, from the survey that followed design 25's full-suite gate; ruled the same
day by the owner (D51), every question as recommended. Engine only. Touches no golden and no
configuration: every change here replaces a decision with its own answer.*

*Complete 2026-09-09: five building phases built, gated and audited, and the record written (§8).
**Both phases that closed unmeasured are now measured** — phase 2 wins 20.3% on the step
vocabulary and phase 5 wins 35.8% on a sink-bound row, each six interleaved rounds out of six —
once the suite gained rows that run the code they change. §9 is what the measuring taught, which
outlasts what was built.*

## 1. Where it stands

D35 says the `CompiledProject` **is** the executable graph, and design 10 §1 says what that
buys: the configuration is read at compile time, and the record loop runs over what compiling
concluded. The engine mostly does this. Matchers are fields of compiled nodes, references are
compiled strategies, the model's instructions are classified rather than enumerated (D47), and
since design 25 phase 3 a capture binding is compiled too.

Then the user asked a plain question of the value model — *is there a switch at run time, or is
the model compiled properly to supply the right factory?* — and the answer for that path was
the former. A survey of the whole run path found **twenty-five sites** of the same shape: a
question the configuration settles, asked again per record, per match, per group, per character
or per write. Every one was read at `file:line` and confirmed; three of them sit directly under
a comment claiming the opposite.

This is not twenty-five ideas. It is one idea in twenty-five places, and the fix is the same
sentence each time: *decide it where it is known, hold the answer on the node.*

**What the survey left out, and this design has since taken in.** The first draft fenced off
three things that are the same idea. The **step interpreter's shape** — it switches over the
authored `MatchStep` model, and two of the survey's hottest sites live inside it with nowhere to
put their answers, so §5's phase 2 compiles the steps and closes design 10 §2's remaining step
rows with them. **E39's conditions half** — the last place that resolves an authored expression
per evaluation, its capture half having gone to design 25 phase 3 by this design's argument; it
is phase 4, with the measurement ruling 7 asked for as the phase's opening act rather than a
precondition. And **E43's dispatch**, measured at about half of `csv_header`'s residue, which
belongs in phase 1's seam rather than as a special case landed ahead of it.

**Why now.** E43 measured design 25's tagged value at one to four per cent of the run rows and
recorded it as the price of the type model. That price is worth naming beside these: several of
the sites below are of the same order or larger, and none of them buys anything.

**But E43 goes first, and §5 says why.** The draft of this design had it the other way, on the
argument that the value model was the smaller problem. That confuses two questions. *What does
the tagged value cost?* can be answered at any baseline by building the counterfactual and
interleaving. *Did we get back to where we were?* can only be answered against the pre-design-25
point, and that point means something only while the code around it is otherwise unchanged.
Strip twenty-five per-record decisions out first and the same allocation reads as a larger share
of a smaller total, so the figure would move without the value moving. Percentages on a shifting
baseline do not compose.

## 2. The shape

A finding is a decision whose answer is fixed for the life of a compiled node or a run, computed
again inside a loop. The fix takes one of three forms.

- **A field on the compiled node.** The configuration's answer, resolved when the node compiles.
  `CompiledTemplate` already carries the compiled match, body, encoding and captures; it should
  carry the rest of what the match loop asks of `Template`.
- **A strategy bound at run start.** Where the answer needs something the run settles — the
  source encoding after a byte-order mark — the binding happens once when the run begins, as
  design 26 binds the function registry and design 25's seam pairs the sink with its encoding.
- **A pre-built structure.** A map where there is a scan, a parsed form where there is a parse,
  a pre-encoded array where there is an encode.

*Amended by design 51 M3 (built 2026-12-14): guards are gone; a test is `conditions` in the match.
The rest of the paragraph stands.*

**What is not a finding.** A decision that depends on the record. `Splitter`'s one-byte fast
path asks a question about the data at the point it has the data. `Body`'s sort resolves keys
once per entry rather than per comparison, which is the same principle already applied. Guards
are evaluated on the way into a level rather than per pass, deliberately, because re-reading
them mid-level would compare a template against its own counter. The survey separated these and
they stay as they are.

## 3. The sites

Grouped by the fix rather than the file, with the phase each belongs to. Hotness is the loop the
site sits in.

### 3.1 The compiled node reads the authored model in the match loop — phase 1

The compiled form exists and the loop reads through it to `Template` anyway.

| Site | What is read | Hotness |
|---|---|---|
| `exec/Level.java:144` | `matchLimits().maxMatch()`, `consume()` | per template, per pass, per record |
| `exec/Level.java:236` | `matchLimits().onlyMatch()` null check, then a `Set` probe | per counting match |
| `exec/Level.java:570` | `template.match() instanceof MatchExpression.Delimiter` to pick the content group | per wanted match, per eater match |
| `exec/Level.java:508` | `template.guard() == null` per template, and a `boolean[]` allocated | per level entry |
| `exec/Level.java:223` | the first-match store clear walks the **authored** captures, tests `instanceof KeyValue`, and reaches each store by name | per template's first match |
| `exec/Body.java:1024` | a recursive apply walks the authored captures and shadows each by name | per recursive apply |

*Fix:* `int maxMatch`, `boolean consume`, `int contentGroup`, a bound predicate for `onlyMatch`,
a `boolean guarded`, and pre-built `Store[]` and `String[]` for the clear and the shadow, all on
`CompiledTemplate`. The match loop should not hold a `Template` reference at all.

### 3.2 A lookup by name or text where a reference would do — phases 1, 2 and 3

| Site | What is looked up | Hotness | Phase |
|---|---|---|---|
| `match/Steps.java:260` | the step's pattern, **by its text**, rebuilding `PatternKey` from the pattern string, its flags and the encoding | per regex step, per match attempt — the innermost loop of `progressive` | 2 |
| `exec/Body.java:1017` | the level, by the mode string, through a `HashMap` — under a comment reading "a compile-time fact read as a field" | per apply-templates | 1 |
| `exec/Body.java:939` | the target template, by name | per call-template | 3 |
| `exec/FunctionRuntime.java:112` | the bound call, by function name | per call-function | 3 |

*Fix:* the compiled op holds the thing. `CompiledOp.Apply` holds its `List<CompiledTemplate>`;
`CallTemplate` holds its target; the function call holds its binding; and the regex step holds
its `BytePattern`, which is phase 2's because there is nowhere to hold it until the steps have
a compiled form. `PatternKey`'s own javadoc admits keys are built at match time.

### 3.3 A per-run constant recomputed per record — phases 1, 2 and 3

| Site | What is recomputed | Hotness | Phase |
|---|---|---|---|
| `match/Steps.java:452` | `decode()` re-selects its decoder: two identity tests, `isUtf8Compatible()`, `isSingleByte()`, a twenty-arm switch, and for single-byte feeds a `ConcurrentHashMap.computeIfAbsent` for the table | **per character** in `TakeWhile` and `AnyChar` | 2 |
| `exec/Level.java:742` | `effective(candidate)` resolves the template's encoding against the run's | per match attempt, on every arm of `match()`, so failed attempts pay too | 1 |
| `value/TypedValue.java` factory | `encoding.isUtf8Compatible()` when a value is constructed | per group, per match | 1 |
| `exec/Output.java:42` | the write seam asks the value to convert, through calls E43 gave more than one implementation | per write | 1 |
| `exec/Body.java:441`, `:520` | `project().source().strictValues()`, `maxSequenceEntries()` | per arithmetic transform, per append | 3 |

*Fix:* a resolved `Encoding` and a value factory bound to each compiled template when the run's
encoding settles; a decoder strategy bound with them, held by the compiled step; two fields on
`Body` for the source's flags; and the seam holding what it needs so the common write is a field
read (E43's measured residue, §5 phase 1).

### 3.4 Work built eagerly for a path that rarely runs — phase 5

| Site | What is built | Hotness |
|---|---|---|
| `output/XmlByteSink.java:102` and four more; `output/SaxEventSink.java:71` and four more | the description string for a structural refusal that almost never fires, concatenated before the check | per element, attribute and namespace call |
| `exec/Body.java:221`; `exec/Run.java:193` | the same one level up: `"element '" + name + "'"` per structural write | per structural write |
| `output/XmlByteSink.java:405`; `output/SaxEventSink.java:292` | `new HashMap<>(parent.scope)` — the namespace scope copied for every element, including configurations that declare no namespaces | per element |
| `output/XmlByteSink.java:275` | the indent continuation built on every start tag, used only when a tag wraps | per start tag |

*Fix:* take the name, not the message, and build the message in the thrower; share the parent's
scope until an element declares something; hoist the continuation inside its own condition.

### 3.5 A parse or a scan that could have happened once — phases 3 and 5

| Site | What is redone | Hotness | Phase |
|---|---|---|---|
| `value/Transforms.java:436` | a fresh `ByteMatcher` allocated per `replace` call | per replace — *this row said `apache_httpd` runs 209 per record; corrected 2026-09-10, it runs **two**, and the 209 are `translate` ops, which use `String.replace`* | 3 |
| `value/Transforms.java:447` | the replacement string's `$1`, `${name}` and `$$` syntax re-parsed character by character | per match of that replace | 3 |
| `exec/Body.java:244` | `ValueMap` linear-scans the authored entries with `String.equals`, then re-encodes the mapped literal | per value-map | 3 |
| `exec/Body.java:202` | `Switch` linear-scans its cases | per switch | 3 |
| `exec/Body.java:962` | call-template's unsupplied parameters: a stream `anyMatch` per declared parameter, then a string encoded to bytes | per call-template | 3 |
| `output/SaxEventSink.java:224` | the qualified name re-split for the element and for each attribute | per element, per attribute | 5 |
| `output/XmlByteSink.java:364` | tags and indents encoded to bytes on every write | per tag | 5 |
| `exec/Run.java:156` | the prologue re-finds the source template, re-walks its body for the apply directive, re-filters the roots and rebuilds the split | per run | 5 |

*Fix:* the matcher as a field of the compiled transform — which is design 10's change 1, landed
on the match side in August and never carried to the body side; a pre-parsed replacement; maps
of pre-encoded results for `ValueMap` and `Switch`; the defaults pre-encoded on the op;
pre-split names and pre-encoded tags for the sinks; the prologue's findings on `CompiledProject`.

### 3.6 Brought in from elsewhere — phases 2 and 4

Not from the survey, but the same idea, and each with a home that only exists once a phase here
makes one.

| Site | What is recomputed | Owner | Phase |
|---|---|---|---|
| `match/Steps.java:155` | a `Tag` step encodes its own text to bytes on every match attempt | design 10 §2, open | 2 |
| `match/Steps.java:183` | `TakeUntil` likewise | design 10 §2, open | 2 |
| `match/Steps.java:172`, `:433` | `TakeWhile` classifies each byte through a predicate switch, where a 256-entry table would answer | design 10 §2, open | 2 |
| `exec/Conditions.java:78` | a `matches` condition looks its pattern up **by text** on every evaluation | E39 | 4 |
| `exec/Conditions.java:109`, `:129`, `:140` | conditions resolve the authored `RefExpression` through `Refs` on every evaluation | E39 | 4 |
| `exec/Refs.java:85`, `:97` | literal text in a condition's reference re-encoded to UTF-8 per evaluation | E39 | 4 |
| `exec/Conditions.java:83` | a `matches` subject decoded to text and immediately re-encoded for the matcher | E39, recorded and accepted at design 27 §5.6 | 4 |

## 4. What this does not touch

- **The op interpreter, and why nothing is bought by changing it.** `Body.body` is one switch
  over `CompiledOp`, ruled deliberately at design 27 ruling 2. It is not an instance of this
  design's thesis: it switches over the *compiled* form, not over configuration, so there is no
  earlier moment at which its answer could be decided — an interpreter has to dispatch on the
  instruction in front of it. The alternative shape, ops that run themselves, replaces a
  `typeSwitch` over about twenty-five cases with an interface call over about twenty-five
  implementations, which is megamorphic and gives up inlining, so it would very likely be slower
  rather than faster; E43's own measurement is the local evidence that going from one
  implementation to three costs something on a hot path. What the arms *do* is a different
  matter, and every re-read of configuration inside them is in §3.2, §3.3 and §3.5 above.
- **Capture elimination (E10).** Ruled out here as a branch-pruning concern rather than a
  compile-time-decision one: it removes work instead of deciding it earlier, it is the
  prototype's optimiser deliberately unported, and it is deferred by D33. It stays E10's, and
  §5 phase 6 names it as the natural successor.
- **The step interpreter's *arms*** beyond what §3.6 lists. Compiling the steps (phase 2) gives
  each kind a home; whether every kind then earns a precomputed field is that phase's business
  and is measured there, not asserted here.

## 5. Phasing

Each phase is gated and audited before the next, measured as §6 says, and carries a named
workload chosen for the loop it touches — so a phase that should move a row and does not is as
interesting as one that regresses.

**Before phase 1 — E43, measured against the baseline it still has.** The tagged value takes the
shape design 25's own family already implies and Stroom's `Val` family uses: the conversions
implemented by each variant rather than switched over in the interface, and `Bytes` split into a
one-field UTF-8 variant, which is sixteen bytes, what the ported record cost, and a three-field
encoded one for everything else. Measured twice: interleaved against the head before it, which
says what the fix wins, and against `a9ca4f2853`, the commit before design 25, which says
whether the loss is recovered. The second comparison is why this comes first — it is clean now
and will not be after phase 1. If the fix does not recover it, that is worth knowing before the
phases make the question unanswerable.

*Built and measured 2026-09-08 (`f9bcef57af`), and it half worked, which is why it came first.
The fix wins `csv_header` +2.3% and `progressive` +1.8% against design 25 complete, the sign
holding in all three rounds. Against the commit before design 25, `apache_httpd`, `progressive`
and `win_sec_xml` are level or better and `csv_header` is still about two per cent down. So the
value's size is answered — under a UTF-8 feed it is now the shape the ported record had — and
something else on the delimiter row is not. E43 records it as a residue with two candidates, and
reading the fixture narrows them. The `csv_header` configuration is five delimiter templates
writing text; it opens no element, so §3.4's sink work is not in its loop at all. What is in its
loop is §3.1 — `effective()` and the content-group `instanceof` per field, the match-limit reads
per template per pass, a `boolean[]` per level entry — and §3.3's factory branch. *Those sites
were phase 2 when this was written; the phases were reordered because of it, and they are phase
1 now.* The other candidate is not a survey finding at all: `csv_header` is the write-heaviest
row in the corpus, five writes per field of which three are literals, and E43 turned every
write's conversion from a final class's method into an interface call over six implementations.
That it is the one row not to recover is consistent with the dispatch, and the survey cannot
explain it because it is not a configuration decision. The dispatch was then tested on its own:
a variant giving the write seam a monomorphic fast path reads `csv_header` +1.2% against the
head, the sign in all three rounds, and `apache_httpd` level. So about half of the residue is
the dispatch and the rest is inside the noise. The variant is not committed — buying
monomorphism with a special case in the seam is a shape decision, and the seam is phase 1's to
rebuild, so it goes in there or not at all (E43, 2026-09-08).*

*The residue is closed, read 2026-09-08 evening. `csv_header` sits at −0.8% against
`a9ca4f2853`, inside a drift envelope the same night measured at ±3.3% on run rows, having
been −2.9% at design 25 and −1.5% after E43. **Which phase closed it cannot be said**: every
step between the points is smaller than the noise, so the arc answers the question the design
asked — is design 25's cost recovered — without attributing the recovery. That is the honest
reading and it is the one E43 gets.*

**Phase 1 — the match loop and the write seam.** *Workload:* `csv_header`, `win_sec`. §3.1 in
full; §3.2's mode lookup; §3.3's effective encoding, value factory and write seam. After this
the match loop holds no `Template` reference, the run's encoding is resolved once, and the
common write is a field read rather than a call the compiler must profile. **First, not the
hottest**, because it is where `csv_header`'s live residue is: that row was −3.8% at design 25,
is −2.0% after E43, and about half of what is left is the seam. This phase should close it, and
if it does not, the accounting is wrong somewhere and that is worth knowing before four more
phases.

**Phase 2 — the compiled step.** *Workload:* `progressive`, `regex_lines`. A compiled form for
the step vocabulary — twenty-three kinds, six of them combinators; `PatternRef` needs none,
because it is inlined before anything runs — so that a step can hold what compiling knew:
§3.2's pattern, §3.3's decoder, and §3.6's encoded tag text and byte table. Today
`CompiledMatch.Progressive` holds the authored steps and its javadoc says "there is nothing to
compile them into"; design 10 §2's four open step rows say otherwise, and phase 1 of the first
draft tried to fix two of them inside an interpreter with nowhere to put the answers. **This
phase needs its own ruling** (§7.2): design 27 ruling 2 chose one interpreter over sealed records
for the *ops*, and the same choice was never made or measured for *steps*. The distinction this
design rests on is that the ops switch is over compiled forms and the steps switch is over the
authored model — but that is an argument to be ruled on, not assumed.

**Phase 3 — the body's ops.** *Workload:* `apache_httpd`. §3.5's replace matcher and replacement
parse, the `ValueMap` and `Switch` scans, call-template's parameter defaults; §3.2's template and
function lookups; §3.3's two source flags. The largest count of sites and the smallest each.

**Phase 4 — conditions.** *Workload:* `win_sec_strict`, `ausearch`. §3.6's E39 rows: the
authored expression compiled, the `matches` pattern held rather than looked up by text, and the
decode-then-re-encode of its subject removed. Design 27 ruling 7 kept both resolvers until
compiling conditions is *measured* to matter, so this phase opens with that measurement rather
than assuming it; if the probe says the conditions path does not matter, the phase closes E39
as measured-and-accepted instead of building it. Either outcome is a result.

**Phase 5 — the sinks and the prologue.** *Workload:* `win_sec_xml`. §3.4 in full, §3.5's
remaining rows. The only phase whose sites are absent from the delimiter and text workloads
entirely, which is why it is last of the building phases.

**Phase 6 — the record.** E12 pointed at what was measured; design 10 §2's table updated for the
rows phases 2 and 4 close; E39 closed or narrowed by phase 4's own answer; E43 closed or
restated, its residue having been phase 1's to explain; E10 named as the successor.

## 6. The gate, and the method

The suites as always. The measurement is where this design differs, because the design it
follows got it wrong: design 25 was probed phase by phase against adjacent commits on a subset
of rows, each probe read overlapping intervals as neutrality, and the full suite then found a
cost none of them had seen.

So, for every phase here:

- **The full suite**, all eight workloads, run and compile rows, at the benchmark's own
  fidelity, before any claim about a regression.
- **Interleaved**, alternating the two commits round by round and taking the sign across
  rounds, because measuring points in sequence lets the box's drift masquerade as a delta — it
  did on the night of 2026-09-07, and made the middle of three points look good on both sides.
- **The phase's named workload** read first, and its absence of movement treated as a finding.

Every file under `design/benchmarks`, named as the README there says.

## 7. Questions for the ruling — all four ruled 2026-09-08, each as recommended (D51)

1. **Scope.** All five building phases, or phases 1 to 3 only? *Recommended: all five.* Phases 4
   and 5 are the same idea, and leaving them makes the record say the graph decides when it half
   does. Phase 4 may close itself on its own measurement, which costs a probe rather than a
   phase.
2. **The compiled step (phase 2).** Compile the steps into their own form, or keep fixing sites
   inside the interpreter over the authored model? *Recommended: compile them.* Two of the
   survey's hottest sites and two of design 10 §2's open rows all need somewhere to put an
   answer, and there is nowhere. The counter-argument is design 27 ruling 2, which chose one
   interpreter for the ops; the reply is that ops switch over compiled forms and steps over the
   model, but this is the ruling's to settle.
   *Superseded by design 38 §7 'What phase 4 deleted' (2026-09-16, D52): the steps, `CompiledStep`
   and `StepCompiler` are deleted.*
3. **Order.** Phase 1 first as written, or hottest first as the draft had it? *Recommended: as
   written.* `csv_header`'s residue is live and unexplained, and phase 1 is what should explain
   it; an unanswered figure ages badly, as design 25's did.
4. **E39 (phase 4).** Brought in here, or left as its own entry? *Recommended: here*, with its
   measurement as the phase's opening act. Its capture half went to design 25 phase 3 by exactly
   this design's argument, and splitting one entry across two designs is how a row goes
   unmeasured.

## 8. Record

Ruled D51 on 2026-09-08, all four questions as recommended.

### Phase 1 — the match loop and the write seam

Built and committed at `5dfdabc46f`. `CompiledTemplate` grew from three components to twelve,
with a static factory that reads the authored model once; `Level` and `Body` read the compiled
node.

**Measured 2026-09-08 evening, and the question it was ordered first to answer is answered.**
`csv_header` is back inside the drift envelope and design 25's cost is fully recovered. What
phase 1 does *not* get is the credit: the per-phase steps are all smaller than the box's own
±3.3%, so the recovery is the arc's rather than any one phase's. Ruling 3 put this phase first
because an unanswered figure ages badly; the figure is answered, and the ordering did its job
even though the attribution it hoped for is not available.

Two things §3 asked for were refused while building it, and the refusals belong in the record:

- **A value factory bound per capture.** The survey wanted the choice of `TypedValue` variant
  bound at compile time rather than switched per value. E43 had already made that choice a
  constructor's, and `-XX:+PrintInlining` showed the remaining call site monomorphic and inlined
  to a field read. There was nothing left to bind.
- **A per-run decode table on the run.** Tempting because the decoder is a per-run constant, but
  the run is the wrong owner: two templates can declare two encodings. It became phase 2's
  `Decoding`, held per compiled match, which is where the constant actually is.

The guards are now walked twice at compile time — once for the flags, once for the ops. That is
a compile-time cost paid to make a per-record read a field read, and it is the trade this whole
design is making.

### Phase 2 — the compiled step

*Superseded by design 38 §7 'What phase 4 deleted' (2026-09-16, D52): the step layer this phase
compiled (`CompiledStep`, `CompiledSteps`, `StepCompiler`, `Decoding`, `Steps`) is deleted; a
match's parts lower onto the regex engine. The measurements below stand as a record.*

Built and committed at `d504945cd5`. **Measured, and it is the phase that cost rather than
paid** — 4.2% on `progressive`, six interleaved rounds out of six, distributions not
overlapping. The cause is not the step vocabulary at all: it is the load chain
`Progressive -> Compilation -> Decoding -> Encoding`, walked per match attempt, where phase 1
read the steps straight off `Progressive` and carried the encoding in a parameter.
`-XX:+PrintInlining` reported every hop as an inlined accessor and identical inlining
decisions at both commits, which is exactly the trap: inlining removes a call, not a dependent
load. Fixed at `c2ee907c1b` by `match/CompiledSteps`, one flat object per reading holding the
steps, the reading and the encoding, deriving the third from the second so they cannot
disagree. That recovers 2.6%, six of six. A flatter variant recovered the rest but passed a
`Decoding` and an `Encoding` that had to agree, in the seam that decides how every captured
value is tagged; it was discarded, and about 1.4% is the priced cost of that safety.

**What that measurement did not say is whether the phase buys anything**, because no workload
in the suite ran the vocabulary it optimised. `progressive`'s match is `ReadVarint` then
`TakeBytes`, and `regex_lines` is a regex *template*, not a regex *step* — so the phase's five
precomputed answers were all unexercised while its overhead was measured in full.

**Measured 2026-09-09, on a row built for it: +20.3%, six interleaved rounds out of six, no
overlap.** `progressive_text` runs the text vocabulary — a tag, three take-whiles, two
take-untils and a regex step — and phase 2 is worth a fifth of that row. The same run re-read
the cost on `progressive` at −3.9%, so the trade is one reading rather than two from two nights:
**a fifth gained where the phase applies, against a twenty-fifth lost where it does not**, and
`CompiledSteps` has since recovered two thirds of the loss. The phase's own record above said it
"bought nothing measurable". It bought a great deal; the suite could not see it.

What it added:

- **`match/CompiledStep`** — the sealed compiled vocabulary. Five kinds carry a precomputed
  answer: `Tag` and `MatchByte` hold their bytes *and* the `TypedValue` they produce, so a tag
  that matches now allocates nothing at all; `TakeUntil` holds its needle encoded; `Regex` holds
  its compiled pattern and its own matcher; `TakeWhile` holds a byte table.
- **`match/Decoding`** — §3.3's decoder, resolved once per encoding into a kind and, for a
  single-byte feed, its `char[]`. It replaces a per-byte cascade of two identity tests, two
  predicates, a switch over twenty constants and a `ConcurrentHashMap` lookup.
- **`match/StepCompiler`** — authored steps to compiled ones.
- **`Steps`** rewritten to switch over `CompiledStep`, with the `patterns` map parameter gone.
  `TakeWhile` now picks one of three loops *once* from the decoding's kind; the two tabular
  readings never decode a byte, and UTF-8 answers the ASCII range from the table.

Three things are worth recording beyond the row itself.

**It lives in `match`, not `compile`.** The obvious home for a compiled form is beside
`CompiledMatch`, but `compile` already imports `match` for `PatternKey` and `Codecs`, and the
reverse edge is the package cycle design 27 ruling 8 refused. `StepCompiler` sits there for a
second reason: the rule for what a character class means is used twice, once to bake a table and
once to classify a byte the table could not settle, and the two have to be the same rule.

*Superseded by design 32 §7 phase 4 (2026-09-10): the encoding is settled before anything compiles,
so there is one compiled reading; `forEncoding` and the second reading are gone.*

**A byte-order mark can move the encoding after compilation.** Baking the encoding into a step
means asking which encoding, and for a template that declares none the source's answer can still
move once: `Run.applyMark` re-declares the source from the input's first bytes. Only a UTF-8 mark
can, because the other three name transcode families and refuse the run outright. So there are
exactly two possible readings, both are compiled, and `CompiledMatch.Progressive.forEncoding`
picks between them on a reference comparison. The survey did not see this; it is the cost of
moving a decision from run time to compile time, and the honest answer was to compile both rather
than to keep the decision.

**The step interpreter's tests now compile first.** `StepsTest` built `MatchStep`s and ran them.
Left alone it would have kept passing while testing nothing about what the compiler bakes, so it
runs the real `StepCompiler`. Question 2's worry was the ops-versus-steps distinction; the
distinction held, and the switch is now over compiled forms on both sides.

*The audit* found the mark handling both too eager and untested. Too eager because the second
reading was compiled whenever the source was not UTF-8, and the default source encoding is
`auto`, which reads and encodes exactly as UTF-8 — so the common configuration was compiling
every progressive step twice, with two matchers per regex step, to reach an identical answer. It
is now compiled only when the mark could say something new, which in practice means a source that
names a single-byte encoding. Untested because the suite already had
`byteOrderMarkOverridesWhatTheConfigurationSaid` for a *delimiter* match and nothing for steps;
with the second reading suppressed the new sibling test fails `[é]` against `[Ã©]`, which is what
this phase would have silently regressed. Design 10's ledger closed its two step rows here.

Three things the audit checked and found sound, recorded because each was a plausible way to
break it: there is only one caller of the interpreter, so phase 1's miss did not repeat; the
shared tag value and the per-node matcher are new mutable state on the graph, and they hold to
`CompiledProject`'s documented one-run-at-a-time contract that `CompiledMatch.Regex` already
relied on; and the byte tables agree with the old decode-then-classify on all four readings,
including the replacement character that `raw` and `ascii` give every byte past 0x7F.

### Phase 3 — the body's ops

Built and committed at `32e7840450`. Nine sites, the largest count of any phase and the
smallest each.

**Measured 2026-09-08 evening: `apache_httpd` +0.7%, inside the envelope.** That is the small
move this phase predicted for itself, on the grounds that design 10 §2 blames that workload on
transforms working in `String`, which phase 3 does not change. The prediction held, weakly,
and nothing regressed. The compile rows for `progressive` and `csv_header` fell 9.9% and 8.8%,
traceable to phases 2 and 3 putting tables, encoded literals and matchers where there was no
work before — and it does not matter: those two configurations compile in 0.36 and 1.40 µs,
so the fall is forty and a hundred and thirty nanoseconds, once per configuration. The five
workloads whose compilation costs milliseconds all moved within ±2%.

The nine, all closed:

- **The two source flags** (§3.3) are fields on `Body`, read when the run's body is built rather
  than per arithmetic transform and per append.
- **`Switch` and `ValueMap`** (§3.5) answer from a table instead of scanning the authored
  entries with `String.equals`. Both preserve two shapes of the scan they replace: first
  declaration wins where a value is written twice, and — for a value map — an entry mapping to
  nothing produces the default, because the scan could not tell that from a miss. The mapped
  values are encoded once rather than per record.
- **The regex replace** (§3.5) became `value/Replacer`: a compiled instruction holding its
  pattern's matcher and its replacement already parsed into literals and group indices. This is
  design 10's change 1 — the matcher as a field — finally carried to the body side. *This said
  `apache_httpd` runs 209 replaces per record; corrected 2026-09-10, it runs two — the 209 are
  `translate` escaping ops, which never reach `Replacer`.* The replacement's `$1`, `${name}` and `$$` syntax
  was being re-parsed character by character *per match*, and each group re-resolved from its
  name; both are now compile-time work.
- **The apply's mode, the call's target and the function's binding** (§3.2) are held by the ops
  rather than looked up by string per call.
- **A call-template's parameters** (§3.5) are settled per call site: which the site leaves
  unsupplied, and each default encoded. It was a stream `anyMatch` per declared parameter and a
  string encoded per call.

**The forward reference, and why there is no tree walk.** Phase 1 deferred the mode lookup here
because a body compiles before the templates it names exist. The ops that need a template are
therefore collected by `BodyCompiler` as they are *built*, and linked once the project is
complete. The alternative — walking the compiled bodies afterwards to find them — is total only
if the walk knows every op that can nest another, and a switch case inside a for-each inside a
variable is exactly the kind of nesting a walk written today would miss when an op is added
tomorrow. Collecting at construction cannot miss one. `Apply` and `CallTemplate` stop being
records to hold what they are given; both are set once at compile time and read-only thereafter,
which is the same shape `CompiledMatch.Regex` has had since August.

Two notes for the record. An apply's recursive shadow list is now flattened once across its
candidates rather than walked as two nested loops per call — not a surveyed site, but the same
fix falling out of the op holding its candidates. And one site of the same shape was left: a
call-function reads `definition.signature().argKinds()` per call. The survey did not list it,
and it is noted here rather than taken quietly.

*The audit* found no correctness defect and two coverage holes, both in code this phase
rewrote. `switch` had **no execution test at all** — `EveryVariantTest` round-trips it as
configuration and nothing ran one — so the scan-to-table rewrite was unverified, including the
two shapes of the scan it was written to preserve. It now has one: a duplicated case value takes
the first branch (with `put` for `putIfAbsent` the test reads `[second a]`), a case with an empty
body is still a match and not a fall-through, and a select matching nothing reaches the default.
The value map's miss was untested for the same reason — `apache_httpd`'s month table never
misses — and now covers a declared default and an undeclared one.

The replacement parser was verified differentially rather than by inspection: the new parse
against the pre-phase-3 expander, over every combination of eight patterns, thirteen inputs and
twenty-six replacements, all 2704 agreeing. The old algorithm was carried into a throwaway test
for that run and then deleted; the branches no fixture reaches — a trailing `$`, an unclosed
`${`, an empty `${}`, a reference past the group count — are pinned in `ReplacerTest` with the
answers it gave.

Three things the audit checked and found sound. Nothing hashes or compares the two ops that
stopped being records, so losing value equality costs nothing (`Body`'s one op-keyed set is over
`Transform`, by identity). The tables cannot be handed a null key: the reader requires both a
case value and an entry's `from`, and the DS3 importer builds neither node — so `Map.copyOf` is
safe, and the lookup key is never null because `textOf` returns the empty string. And every
function slot is filled or the run aborts, because `bind` binds all of them, unconditionally,
first thing in the run.

One residual risk, named rather than fixed: an apply that is never linked would match nothing
silently rather than fail, because an empty candidate list is also the right answer for a mode
nothing answers to. There is exactly one place that builds a `CompiledProject`, and it links
immediately afterwards, so nothing today can reach that state.

### Phase 4 — conditions

*Amended by design 30 §8 rulings 2 and 10 (2026-09-09 and 2026-09-10): the conditions and their
references were compiled after all (design 30 §9 phases 2 and 6), `Refs` is deleted and E39 is
closed. The measurement below stands.*

**Closed on its own measurement, 2026-09-09, without being built.** §5 said this phase opens
with the measurement design 27 ruling 7 asked for rather than assuming it, and that either
outcome is a result. The measurement says compiling conditions does not matter.

The counting came first, because it is exact and free. Temporary instrumentation on
`Conditions.evaluate` and `Refs`, reverted afterwards, over each workload's own 256 KiB
operation:

| workload | evaluations | of which `matches` | `Refs` resolutions |
|---|---|---|---|
| `apache_httpd` | 31,488 | 624 | 24,960 |
| `win_sec`, `win_sec_strict` | 5,568 | 0 | 4,872 |
| `ausearch` | 2,730 | 0 | 2,170 |
| `win_sec_xml` | 2,652 | 0 | 2,312 |
| `regex_lines`, `progressive`, `progressive_text` | 0 | 0 | 0 |

Then the share, by sampled stacks: **0.4% of `win_sec_strict` and 0.7% of `ausearch`** — the two
workloads this phase named — and about **3.5% of `apache_httpd`**, which it did not.

**The named workloads were the wrong ones again, and this time it was caught before building.**
Phase 2's lesson was that `progressive` and `regex_lines` exercise none of what phase 2
optimised; here `win_sec_strict` and `ausearch` evaluate no `matches` condition at all, so the
row that heads E39 — a pattern looked up by its text on every evaluation — runs on exactly one
workload in the suite, 624 times per operation, and appears in no profile. A phase whose
workloads cannot see it would have been built and then measured at zero, exactly as phase 2 was.
The difference is that the design ordered the measurement first for this phase, and it paid.

**What the measurement found instead is bigger and is not E39's.** The largest single frame under
conditions on `apache_httpd` is `VarRegistry.get` walking the scope stack with a `HashMap` lookup
per level, reached through `Refs.lookup`. It is about 7.2% of that row — and 4.7 of those points
are reached through `CompiledRefs`, the *compiled* path that bodies and captures already use. So
the cost is in finding the store a reference names, not in resolving the reference, and
compiling conditions would have collected under a third of it. Filed as E44, unassigned: the fix
is a compiled reference that holds its store or a slot index, and it needs a compile-time model
of a scope stack that is pushed and popped at run time, which is a design rather than a phase.

E39 is `deferred` rather than `resolved`: the performance case is closed, but the two-resolver
seam it also names is a hygiene argument, and ruling 7 tied only the measurement to this phase.
That ruling is the owner's, not this measurement's.

Profiles and counts: `benchmarks/ph4-conditions-stack-*.txt`. The sampler is JMH's own, so these
are shares with safepoint bias, not figures — which is enough for a question whose answers are
0.4% and 7.2%, and would not be enough for a closer one.

### Phase 5 — the sinks and the prologue

Built, tests green, unmeasured — and unmeasurable by the suite as it stands, which was checked
before building rather than discovered after.

**Measured 2026-09-09: +35.8%, six interleaved rounds out of six, no overlap** — on
`element_storm`, a row built the same day, whose worst phase-5 round beats the best round before
it by 31%. The control in the same run is `win_sec_xml` at +0.03% with mixed signs and
overlapping distributions: the row that does not run the sinks does not move, which is what makes
the 35.8% the sinks rather than drift.

*What follows is the record as it stood before that, kept because how the phase came to be built
unmeasured is the useful part.* **The workload could not see this phase.** A sampled profile of
`win_sec_xml`, the row §5 named for phase 5, is about 40% regex — `NodeTree$StarClass.match` alone is 34% — with
`Level.dispatch` at 2.8% and `Level.processMatch` at 1.5%. No sink frame appears in the top
thirty at all: no `XmlByteSink`, no `SaxEventSink`, no `Body.emit`. Phase 4 was allowed to close
on a finding like that and this phase is not — §5 gives it no such clause — so it was built, and
the reading it deserves needs a sink-bound row the suite does not have. That is the same gap
`progressive_text` filled on the step side, and the same fix would work.

*Corrected 2026-09-09, when that row was built.* The paragraph above first said `win_sec_xml`
"does run the code; it is simply regex-bound, so what the sinks cost is below the noise". **That
was wrong, and the truth is worse.** No benchmark row ran the structured sinks at all. Every
fixture in the suite writes its XML as *text*, `EngineBenchmark` handed the run a bare
`OutputSink` whose `startElement` throws, and a configuration that writes elements would have
aborted on its first one. The profile showed no sink frames because no sink code executed — not
because it was quiet. The benchmark now gives a structured configuration an `XmlByteSink`, as
the harness and the pipeline always did, and `element_storm` is the row that exercises it: one
one-pass regex per record and twenty-one structural writes. The lesson is §9's, one turn sharper:
a row is evidence only about the code it exercises, and "the profile shows nothing" has two
readings — cheap, or absent — which only checking tells apart.

What it closed, all of §3.4 and two of §3.5's three rows:

- **The refusals stopped being described before they are refused.** `current`,
  `checkNoAttributeOpen` and `resolve` in both structured sinks, and `Body.structure` behind
  them, took a finished message — `"startElement " + qName`, `"element '" + name + "'"` — built
  on every element, attribute and namespace written, to describe a refusal that almost never
  fires. They now take the call and its subject separately and compose where they throw. Ten
  sites in the sinks, seven in `Body` and `Run`.
- *Amended by commit bd83c65dcc (2026-09-11; marked by design 58, 2026-12-20, K24): the mechanism
  of the bullet below is replaced; what it gives stands (a child sees its parent's bindings and
  nothing is copied per element). There is no scope map and no root constant: each element holds
  its own declarations as flat pairs, and a prefix resolves by walking the open elements, with the
  empty prefix and `xml` answered after the walk. Measured by that commit on `element_storm`:
  38,921,390 B/op before, 35,466,197 after (−8.9%); the before-number is design 33's.*
- **The namespace scope is shared until an element declares one.** Both sinks copied the
  parent's prefix bindings into a fresh `HashMap` per element, including for configurations that
  declare no namespaces at all. An element now holds the parent's map and copies on its first
  declaration; `SaxEventSink`'s root bindings became a constant instead of a map rebuilt per root
  element. Recorded honestly: this one was *also* profiled, under E44's map survey, and does not
  appear either. It is here because §3.4 lists it and because sharing is strictly less work than
  copying, not because a number asked for it.
- **The indent continuation is built only when a tag wraps**, which is the rare case, and the
  indents themselves are held rather than repeated into a fresh string per tag.
- **The qualified name is split once.** `SaxEventSink` scanned for the colon twice per element
  and twice per attribute — `prefixOf` then `localOf`, each finding it again. `QNames` gained
  forms that take the position the caller has already found.
- **The prologue is settled at compile time.** `Run.document` re-found the source template by
  stream filter, re-walked its body for the apply-templates directive, re-filtered the roots by
  mode and rebuilt the body's split, on every run. None of it depends on the input.
  `compile/RootPlan` now holds all of it, built once by `CompiledProject`; `Run` reads it. This
  is the phase's one structural change, and it is invisible to the benchmark by construction —
  one run per operation — while being per stream in a pipeline processing many.

**One row was not built: `XmlByteSink`'s tags and indents encoded to bytes on every write.** The
indents are done, as above. The tags are not, and the reason is worth recording rather than
leaving as an omission. A pre-encoded tag has to come from somewhere that knows the name before
the run, and the sink is handed a `String` qName by `OutputSink`, whose element, attribute and
namespace calls are all String-shaped and are implemented by three sinks and used by the
pipeline. Making the compiled op carry the bytes means changing that interface, which is a
design's decision and not a phase's. The alternative — a cache from qName to bytes inside the
sink — would buy the encoding back by adding exactly the run-time map lookup E44 was opened to
name. Left for E10's successor with the rest of the byte-ownership question.

*The audit* found no correctness defect and three things to fix, all of them in what this phase
wrote, and all fixed before the phase closed.

- **`RootPlan` carried three components nobody read.** `source`, `directive` and `mode` were
  needed to *compute* the plan and not to use it; carrying them made the record look like an
  answer to questions no caller asks. They are locals in `of` now. This is the standard's own
  rule — delete dead vocabulary rather than wire it up — applied to code written the same day.
- **The wrap continuation used null to mean "not wrapping".** It was read under
  `written++ == 0 || !wrap ? " " : continuation`, so the null was unreachable, which is the
  weakest kind of safe. It is a `separator` now, a space when the tag does not wrap, and the
  reader at each of the two use sites is `written++ == 0 ? " " : separator`. Same shape of
  mistake as design 29 phase 2's discarded first attempt, and worth naming twice.
- **The named refusal was unpinned.** `Body.structure`'s format turned out to be pinned already
  — `StructureTest` asserts `attribute 'late'`, which is exactly the re-composed message — but
  `current(call, subject)`'s was not, and it is reachable from three calls.
  `callsWithNoElementOpenAreRefusedByNameAndSubject` now asserts all three in full.

Two things the audit checked and found sound, recorded because each was a way this could have
been quietly wrong. **All seven re-composed messages are character-identical to what they
replaced** — the pieces concatenate in the same order with the same separators, checked against
the old text rather than assumed. And **the shared scope is covered, not merely reasoned**:
`SaxEventSinkTest` asserts a child element resolving its parent's *inherited* default namespace,
and `event_logging_structured` nests under two declarations byte for byte. The reasoning holds
too — a parent cannot declare a namespace after a child opens, because `namespace()` addresses
the innermost open element — but the tests are what settle it.

Engine 593, pipeline 154, app 5, checkstyle clean; no golden moved.

### Phase 6 — the record

Written 2026-09-09. No code; five entries and one table.

- **Design 10 §2's gap list carries a status per row.** Thirteen rows: seven closed, one closed
  in part, two deferred on a measurement, three open. The table has been the list of what this
  engine interprets rather than compiles since August, and it now says which of that is still
  true.
- **E43 is resolved and restated.** The cost is recovered — `csv_header` at −0.8% against the
  commit before design 25, against a ±3.3% envelope — and **which change recovered it cannot be
  said**, because every per-phase step is smaller than the envelope. §5 ordered phase 1 first to
  explain that figure. The arc answered the question it asked and not the attribution it hoped
  for, and the entry says so rather than crediting a phase.
- **E39 is deferred**, closed by phase 4's own measurement rather than by building it.
- **E44 is open**, and is the thing phase 4 found while measuring something else.
- **E10 is named as the successor**, with the reason written into it: the three rows design 10
  §2 still shows open are one question — who owns bytes, and when is a copy made — and design 29
  §4 ruled capture elimination out of *this* design because it removes work rather than deciding
  it earlier.
- **E12 points at what was measured.** The engine has a performance story now, in §8 here and in
  `benchmarks/points.md`.

## 9. What this design learned about measuring, which outlasts what it built

Three of the five phases could not be judged by the workload named for them, for three different
reasons, and the sequence is the useful part. *Two of the three were judged on 2026-09-09, once
rows that run their code existed: phase 2 is worth +20.3% and phase 5 +35.8%. Neither phase
changed. The suite did.*

**Phase 2 was built and then measured at zero**, because `progressive`'s two binary steps
exercise none of the five precomputed answers it added, while paying the cost of the indirection
it introduced. The suite gained `progressive_text` afterwards, and the phase then read +20.3%.

**Phase 4 measured first and did not build.** Counting the conditions path took an afternoon and
found that the workloads §5 had named for it evaluate no `matches` condition at all. The row
that heads E39 runs on one workload in the suite, 624 times per operation, and appears in no
profile.

**Phase 5 measured first and built anyway**, because §5 gave it no clause to close on and its
sites are hygiene as much as speed. Its workload was recorded as regex-bound; it was worse than
that, and the difference matters. No row exercised the structured sinks *at all* — the benchmark
handed the run a sink whose `startElement` throws, and every fixture wrote its XML as text. The
profile showed no sink frames because none ran. Given a row that does run them, the phase reads
+35.8%.

The rule that falls out is not "measure first" — everyone says that, and design 25 said it too.
It is that **a benchmark row is evidence only about the code it exercises**, and that whether it
exercises a change is a question with a cheap, exact answer: count the calls. Instrumenting
`Conditions.evaluate` and reverting it took under an hour and settled a phase. Every phase here
that went wrong went wrong by assuming a row would see something, and every one that went right
asked.

The sharper form, which only the second reading could show: **a row that does not exercise a
change does not measure it at zero, it measures nothing at all — and in a results table those
are the same picture.** Two phases sat recorded as worthless and as unmeasurable while being
worth a fifth and a third of the rows that run them. What is expensive is not the box time; it
is a suite whose silence cannot be told apart from an answer.

Two smaller things worth keeping. **Inlining removes a call, not a dependent load** — phase 2's
4.2% survived a probe that showed every hop inlining as an accessor, and was recovered by
flattening the chain those accessors walked. And **a difference smaller than the box's drift is
not a reading**: the same commit measured twice, five and a half hours apart, moved up to 3.3%.
