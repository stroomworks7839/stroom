# Design 55 — The components: how Shapeshifter is put together, and how it should be

Status (design 57, 2026-12-20): partly built; the analysis (§1 to §5, §7) is current, but for
the cycles §2.3, §2.4 and C2 to C4, C6 and part of C8 describe, which S4 removed (§6.3). Of the plan
(§6) S1 to S5 and S9 are built (S2, S4, S3, S5 and S9 2026-12-21, §6.2 to §6.6), and S6 but for
its `Route` (§6.6), with the step budget
of Q2 (`StepBudget`, design 54 §15); Q2 to Q12 are ruled as proposed (§8) and the rest is not
built, Q7's key spelling still to be put to the owner.
The deferred measurements of the built steps were run on the night of 2026-12-21, on the owner's
word (§6.12): no step's cost is beyond the box's noise. S8's apparent 2% on the XML reader's
own row did not survive ten forks the next morning. S10, the first hot step, and S11(a), the
report and the frame tree out of `Level`, are built and measured (§6.13, §6.14): both neutral.
S11(a)'s inlining of `runBody` into `processMatch` costs nothing measurable, and its apparent 8%
on `avro_users` did not survive ten forks. S11(b), the lax and records strategies out of `Level`,
is built and measured (§6.15): neutral, an apparent 4.4% on `win_sec_strict` gone at twenty forks.
S11(c), what a winner does out of `Level` into `Winner`, is built and measured (§6.16): inlining
unchanged, every row neutral but `ausearch`, about 2% slower over 35 forks a side. S11(d),
what a template matches out of `Level` into `Matching`, is built and measured (§6.17): neutral
against S11(c); `ausearch`, rerun over all three, is about 2% below S11(b), its cause open.
S12's first part, the walks out of `Body` into `Walks`, is built (§6.18).
Q1 is closed by design 57 §5.1 Q4 (an instrument is a run parameter), its cost answered by design
56.

*Proposed 2026-12-19, from the owner's request after design 54's round for a whole-codebase
component analysis: how the code, classes and package dependencies are organised today, what
would organise them better, and an explanation of the design for readers. Five read-only
analyses (regex; engine execution; engine compilation; model, values and output; pipeline and
formats) were merged here, and the surprising claims re-read in the source (§1.1). The owner
ruled Q2 to Q12 on 2026-12-20, each as proposed, and reopened Q1 (§8); C1 and S1 are built. No build, test or benchmark
was run for this note: sizes are line counts, edges are `import` lines, and bytecode sizes
quoted are the ones the code's comments and design 54 §13 record.*

---

## 1. Summary

**What is sound.** The module graph is acyclic and its two hardest boundaries hold exactly:
the engine imports nothing from `regex.internal`, and the three format modules import nothing
of the engine but the seam package and four named types, enforced on their class files by
`TestFormatSeam`. The two layers of D35 are real: `graph` imports nothing from `compile` or
`exec`, `exec` imports nothing from `compile`, every compile-time scaffold is discarded when
`compile` returns, and no third layer was found anywhere. `config` and `regex` have empty
runtime classpaths, checked by their builds. The hot paths are shaped deliberately and say
why.

**What is not.** Five things, in order of weight:

1. **A step-budget failure escapes a run** (C1). A pattern using backreferences or lookaround
   that exhausts the regex library's step budget throws `MatchLimitException` through
   `Shapeshifter.run`; the engine catches it nowhere, and the run's messages are lost with it.
   This is a correctness defect, found while checking an analyst's inference, and is separate
   from everything else here. *Fixed 2026-12-20 (§6 S1; design 54 §8 B4).*
2. **The engine's packages are not layered as their own `package-info` files say.** The root
   package holds both the facade (top) and the contracts everything imports (`OutputSink`,
   `Message`, `Instrument`: bottom), so it is in a cycle with `value`, `graph`, `compile` and
   `exec`. `Codecs` sits in `match` and puts `value` in a cycle with `match` and `format`.
   Four classes moving packages remove every engine cycle (C2, C3).
3. **Two classes hold the run.** `Level` (2,455 lines) is eight dispatch strategies interleaved
   with the five services they share; `Body` (2,046) is the instruction interpreter plus all of
   `apply-templates`. Both have clean seams along their call graphs (C23, C24).
4. **The performance constraints are folklore.** A dozen measured method-size limits exist only
   as comments. One method (`Level.bindCaptures`, now `Winner.bindCaptures`) is protected by being *large*; a tidy that
   shrinks it costs `regex_lines` 20% with every test green (C30).
5. **Facts with more than one source.** The regex library chooses its engine by reading which
   fields are null in four places, and derives a pattern's leading anchor three ways that can
   disagree (C9, C10). This is the single-source rule broken inside the library that the rule
   was written about.

The rest is local: duplicated cold code, a flat pipeline package of five subsystems, stale
documentation, some dead vocabulary, and a handful of wire-format questions that are the
owner's.

**The shape of the target.** No new layer, no new module. The engine gains two small packages
(`report` for what a run says, `pattern` for the pattern-tree mapping) and loses its cycles;
its packages then form a strict order. `exec` stays one package, with `Level` and `Body` each
split into a core and the collaborators their call graphs already show, all constructed by
`Run`. `compile` stays one flat package with its large classes split by job. `regex.internal`
gains sub-packages by role. The pipeline module gains packages for its five subsystems. The
plan (§6) puts the defect first, then a test that pins method sizes, then cold moves, and
reaches the hot splits last, each gated by `javap`, `PrintInlining` and, on the owner's word, a
benchmark.

### 1.1 What was re-read for this note

| Claim | Checked how | Result |
|---|---|---|
| Engine main code never references `MatchLimitException` (regex analysis, inferred consequence) | grep of every module's main code; read `ByteMatcher.runFancy`/`runLinear`/`runPinnedTree`, `NodeTree.Machine.search`, `Run.run`, and every `catch` in `exec`, `ShapeshifterReader`, `PreviewRun`, `FilterRun`, `ShapeshifterResourceImpl` | **Confirmed, and it is a defect.** See C1. |
| "Nothing escapes a run as an exception" (execution analysis, §7) | `Run.run` catches `IOException`, `AbortRun`, `UncheckedIOException`, `StructureException`, `StreamRefused`, `EventsRefused` and nothing else | **False** as stated; C1 is the reachable case. Not repeated in §3. |
| `value` ⇄ `match` through `Codecs` (two analyses) | imports of `match/*.java`; every use of `Codecs` | Confirmed. `Codecs` imports only `config.Codec`; its users are `value.Transforms` (two calls) and `compile.BodyCompiler` (one). Nothing in `match` uses it. |
| The root package is in a cycle with `value`, `graph`, `compile`, `exec` (two analyses) | imports of root types from every engine package, and the root's own imports | Confirmed. `TypedValue` and `Verbatim` import `engine.OutputSink`; `CompiledProject` imports `engine.Message`; the root imports `compile`, `exec`, `graph`. `OutputSink` itself imports only `text.Encoding`, `Message` only `config.Severity`, `Instrument` only `value.TypedValue`, so each can move down cleanly. |
| Instrumentation is not a compile option (compilation analysis) | grep for `Instrument` in `compile` and `graph` (no hits); `Shapeshifter.run` signatures; `Level`'s constructor; D35's text | Confirmed. See Q1. |
| `RunMode` "would sit better beside `Shapeshifter`" (two analyses) | grep for `RunMode` | **Not as simple as proposed:** `function.Purity` uses it, so moving it to the root would add an upward edge from `function`. Left alone (§7). |
| The classes S4 moves have no hidden same-package ties | imports and same-package references of `PatternCompiler`, `PatternInfo`, `PatternPrint`, `PatternExplode`, `BinaryCasts`, `TraceRecorder` | Confirmed. `PatternCompiler` uses no other `compile` class; `BinaryCasts` no other `exec` class; `TraceRecorder` uses `OutputSink`, so `report` sits above `output`. |
| `Level` 2,455 and `Body` 2,046 lines | `wc -l` | Confirmed. |

---

## 2. The components today

### 2.1 Modules

| Module | Main lines | What it is | Depends on (main) |
|---|---:|---|---|
| `regex` | 11.7k | A byte regex library with several engines | nothing (checked by `verifyZeroDependencies`) |
| `config` | 6.0k | The model (`Project`) and its JSON mapping; Java 17, shared with the GWT client | nothing (checked; GWT compile checked) |
| `engine` | 30k | Compiler, graph, run, values, sinks, the format and function contracts, the DS3 importer | `regex`, `config`, Jackson (`ProjectReader` only) |
| `format-json` | 1.1k | The JSON reader | `engine` (seam only, by test), Jackson core |
| `format-xml` | 2.4k | The XML reader | `engine` (seam only), Woodstox |
| `format-parquet` | 1.8k | The Parquet reader | `engine` (seam only), parquet-java and its codecs |
| `pipeline` | 10.6k | Stroom integration: elements, document, pool, editor REST and preview, 57 functions | `engine`, `config`, 17 Stroom projects |
| `xmlbench` | tests only | Benchmarks against Saxon, Woodstox, Jackson | `engine`, formats |

Outside the directory, and outside this analysis (Q9): the wire DTOs
(`stroom.shapeshifter.shared`, 13 files, 2.1k lines, in `stroom-core-shared`) and the editor
(`stroom.shapeshifter.client`, about 31.7k lines, in `stroom-core-client`), which depend on
`config` only. `stroom-app` and `stroom-headless` install the pipeline and format Guice
modules.

```
                 stroom-app / stroom-headless            stroom-core-client (editor)
                  |        |          |                        |
                  v        v          |                        |
              pipeline   format-json  |                        |
                  |      format-xml   |                        |
                  |      format-parquet                        |
                  |        |  (seam only, TestFormatSeam)      |
                  v        v                                   |
                    engine  <.... tests only ....  formats     |
                   /      \                                    |
                  v        v                                   v
               regex      config  <----------------------------+
```

The graph is acyclic at main scope. One deliberate test-scope loop: the engine's tests use
`format-json` and `format-xml`. Parquet, pipeline and xmlbench read the engine's test fixtures
by file path.

### 2.2 Components inside each module

| Module | Package | Files / lines | Components (largest first) |
|---|---|---:|---|
| regex | `regex` | 12 / 1.9k | `BytePattern` (compiled pattern, tier choice, published facts), `ByteMatcher` (match state, engine dispatch, scan-plan search loop), vocabulary (`Encoding`, `Flag`, `Engine`, anchors, exceptions) |
| | `regex.comb` | 4 / 0.4k | `Matcher` (combinator tree), `Matchers`, `MatcherLibrary` |
| | `regex.internal` | 28 / 9.3k | Front end (`Parser` 1,007, `Hir`, `Normalise`, `Lowering`, `Explode`, `Analysis`); characters (`CodePointSet`, `ByteForm`, `Utf8`, `CharClass`, `UnicodeClasses`, `CaseFolding`, `Words`, `Backrefs`); forms and compilers (`Plan`/`PlanCompiler`, `Nfa`/`NfaCompiler`/`Closures`, `Reverse`, `NodeTree` 1,288); executors (`PlanRunner`, `NodeTree.Machine`, `PikeVm`, `FancyBacktracker`, `Backtracker`, `ReverseScanner`) |
| config | `config` | 22 / 2.8k | `Project`, `Template`, `OutputNode` (875; 59 records), `MatchExpression`, `PatternNode`, `RefExpression`, `Condition`, `Route`, enums |
| | `config.json` | 16 / 3.2k | `ProjectJson` and one mapper per family (`OutputJson` 693, split by family at S15), `JsonFields`, the module's own JSON tree and parser (`JsonText`, `JsonValue`…) |
| engine | root | 10 / 1.7k | `Shapeshifter` (facade); contracts `OutputSink`, `Instrument`, `Message`; `TraceRecorder`; editor helpers `PatternInfo`, `PatternPrint`, `PatternExplode`; `ProjectReader` |
| | `compile` | 20 / 7.3k | `Compiler` (the pipeline), emitters (`BodyCompiler` 1,289, `MatchCompiler`, `PatternCompiler`, `RefCompiler`, `ConditionCompiler`, `CaptureCompiler`), pre-analyses (`Reads`, `BytesParams`, `EncodingInheritance`), checks (`ReferenceCheck` 1,400, `TemplateUses`, `StructureCheck`), planning (`RootPlanner`, `Projections`, `FieldReads`, `ReaderNotes`), `Interner`, `Functions` |
| | `graph` | 19 / 2.3k | `CompiledProject`, `CompiledTemplate`, sealed `CompiledMatch`, `CompiledOp`, `CompiledRef`, `CompiledCondition`; `Replacer`, `RecordLevel`, `RootPlan`; editor notes |
| | `exec` | 18 / 7.9k | `Run`, `Level` (2,455), `Body` (2,046), `CompiledRefs`, `VarRegistry`, `Frames`, `InputWindow`, `StreamComparison`, `ConditionEvaluator`, `FunctionRuntime`, `BinaryCasts`, small types |
| | `match` | 5 / 0.8k | `MatchResult`, `Splitter`, `Codecs`, `PatternKey` |
| | `value` | 9 / 3.2k | `TypedValue` (1,621, every variant nested), `Transforms`, `Dates`, `StreamSource`, `Comparisons`, `Numbers`, `ByteSource` |
| | `output` | 7 / 1.5k | `XmlByteSink`, `SaxEventSink`, `CharacterSink`, `ByteSink`, helpers |
| | `format` | 15 / 2.4k | The reader seam: contract (`RecordFormat`, `RecordReader`, `Records`), what a reader is told (`Pick`, `Projection`), shared machinery (`Routes`, `RecordFields`, `TextInput`, `WholeStream`), `Verbatim`, `FormatRegistry`. Holds no reader. |
| | `function` | 12 / 0.5k | The function contract (`FunctionDefinition`, `FunctionContext`, `Signature`, `Kind`, `Purity`, `RunMode`, `Services`). Holds no function. |
| | `text` | 5 / 1.2k | `Encoding`, `EncodingSniffer`, `Transcode`, `RegexEncodings` |
| | `ds3` | 5 / 1.4k | `Ds3Parser`, `Ds3Config`, `Ds3Migration`, `LegacyRefs` |
| formats | `format.json` / `.xml` / `.parquet` | 5 / 8 / 11 | Each: `XFormat`, `XReader`, `XRecords`, a Guice module; XML adds `Utf8Reader`, `RecordingReader`, `XmlRoutes`; Parquet adds its input, values and codecs |
| pipeline | `pipeline` | 38 / 6.4k | One flat package of five subsystems: wiring; compiled-configuration pool; elements and the run (`ShapeshifterReader` 780, `FilterRun`, `LineIndex` 851); editor REST and preview |
| | `pipeline.function` | 70 / 4.2k | 57 functions, 7 bases, 5 helpers |

### 2.3 Package dependencies inside the engine, as imported

An arrow reads "imports". Edges drawn with `==>` point upward and close a cycle.

```
                              root  (Shapeshifter | OutputSink, Message, Instrument, TraceRecorder,
                               |                   PatternInfo/Print/Explode, ProjectReader)
            +---------+--------+---------+
            v         v                  v
         compile --> graph <----------- exec ----> output (XmlByteSink, one site in Body)
            |  \       |                 | \
            |   \      |                 |  +--> match --> format (Verbatim)
            |    +-----+--> function     |         |
            v          v                 v         v
          match      format ----------> value <----+
       (PatternKey,     |                 |
        Codecs)         +--> function     +==> match (Transforms -> Codecs)
                                          |
   value, format, output, graph, compile, exec ==> root (OutputSink, Message, Instrument)

   every package --> text (leaf);  ds3 --> config only;  graph, compile, exec, text --> regex
```

### 2.4 Every cycle found

| # | Cycle | Through | Kind |
|---|---|---|---|
| K1 | `value` ⇄ root | `TypedValue.writeTo(OutputSink)`; root (`Instrument`, `TraceRecorder`, `Shapeshifter`) imports `value` | package, engine |
| K2 | `graph` ⇄ root, `compile` ⇄ root, `exec` ⇄ root | `Message` (and `OutputSink`, `Instrument` for `exec`) below; `Shapeshifter` above | package, engine |
| K3 | `value` ⇄ `match` | `Transforms` → `Codecs`; `MatchResult`, `Splitter` → `TypedValue` | package, engine |
| K4 | `value` → `match` → `format` → `value` | the same `Codecs` edge, plus `MatchResult` → `Verbatim` | package, engine |
| K5 | `regex` ⇄ `regex.comb` ⇄ `regex.internal` | vocabulary types (`Flag`, `Encoding`, exceptions, the `Matcher` tree) living in the facade package; never `BytePattern` or `ByteMatcher` | package, regex; benign |
| K6 | `pipeline` ⇄ `pipeline.function` | `RunLocations`, `PipelineState`, `ElementServices.PipelineReferences` sit with the elements; four function files import them | package, pipeline |
| K7 | engine tests → `format-json`, `format-xml` → engine main | deliberate, commented in the build file | module, test scope only |
| K8 | `Level` ⇄ `Body` | four doors each way (`dispatch`, `stream`, `offer`, `document`; `body`, `watchedBody`, `bindArguments`, `structure`) | class; inherent recursion |

`output` → root and `format` → root are not cycles (the root imports neither back in a way
that matters) but are the same inversion: an implementation below its interface's package.

---

## 3. For readers: how Shapeshifter works

**Two things, as in a regex library.** You write pattern text; the library compiles it to a
matcher; the matcher runs. Shapeshifter is that one level up. The *model* is a `Project`
(module `config`): plain immutable records mirroring the JSON an author edits. The *graph* is
a `CompiledProject` (package `engine.graph`): the same configuration with every decision that
does not depend on input already taken. There is nothing between them and never will be (D35).
Graph nodes own their matchers, so a graph runs one input at a time and is reused for the
next.

**The model.** A `Project` is source settings, a flat list of `Template`s and a library of
named patterns. The shape is XSLT's. A template has a *mode* (which dispatch it is a candidate
for), a *match* (`MatchExpression`: a regex, a composed `PatternNode` tree, a delimiter, a
binary part sequence, `path`/`value` over a reader's records, `all` content, or `source`, the
document), optional *conditions* beside it,
*captures* naming what the match found, and a *body*: a flat list of instructions
(`Instruction`) such as `element`, `value-of`, `apply-templates`, `for-each`, `read` and the
transform library. Anything that refers to data is a `RefExpression`. `config.json` reads and writes all
of it by hand, strictly, against its own small JSON tree, so that the browser and the server
share one mapping; `engine.ProjectReader` adapts Jackson to that tree.

**Compile.** `Compiler.compile` is the only way from model to graph, and it is where a bad
configuration is refused, before any input is read. Four movements:

1. *Understand the whole model.* `Reads` (which apply reads which reader's events),
   `BytesParams` (which names hold raw bytes), `EncodingInheritance` (which encodings a
   template can be handed), `Functions` (the registry names resolve in). A few refusals need
   only the model and run here, before any template compiles: routes a reader cannot walk
   (`DispatchChecks.refuseRoutes`), a pattern shadowing another (`PatternCompiler`), a name that is both a
   format's and a function's.
2. *Compile each template.* `MatchCompiler` makes a `CompiledMatch`; `PatternCompiler` (in
   `engine.pattern`) lowers
   a pattern tree to the regex library. `BodyCompiler` turns each instruction into a
   `CompiledOp`, with `RefCompiler` and `ConditionCompiler` for the expressions inside. The
   `Interner` hands out variable slots, and its `TemplateScope` records what the template reads
   of its own match. `CaptureCompiler` compiles the captures and `FieldReads` notes what the body reads of its
   match's groups. `TemplateCompiler` is the step repeated for each template.
3. *Check across templates.* `TemplateUses` collects what each body calls and applies to, and
   `DispatchChecks` resolves the names and lints and refuses dispatch;
   `ReferenceCheck` walks every body once for undeclared reads, type misuse and scoping;
   `StructureCheck` enforces element and attribute order.
4. *Link and plan.* Applies and calls were compiled before their targets existed;
   `Linker.link` fills them in, and within it `RecordLevels` builds a `RecordLevel` for each
   apply into a mode of records, with `Projections` resolving what each record template reads.
   `RootPlanner` splits the document template at its apply into prologue, loop and tail, and
   through `InputStreams` refuses `any` or `classify` over a streamed input, which is never
   held whole. Last, `ReaderNotes` says what each read costs where the author may not
   expect it.

The order of those steps is observable (it decides which error a doubly faulty configuration
reports) and is pinned by tests. Note that, but for the few refusals in movement 1 and each template's own faults, the
checks run after emission, so the emitters cannot assume validated input.

**The graph.** `CompiledTemplate` holds a `CompiledMatch`, a `CompiledOp[]` body, captures,
limits and slot arrays. Names are array slots (`VarName`); references say what they are
(`CompiledRef.LocalGroup`, `RemoteVar`…); an `Apply` holds the array of templates it
dispatches to; a `CompiledMatch.Regex` holds its own `ByteMatcher`. Each node still carries
its authored counterpart so messages can name things as the author wrote them.

**The regex library.** Regex text goes through `Parser`, a combinator tree through `Lowering`;
both produce `Hir`, where the pattern's `Encoding` has already been applied (literals are
bytes). `Analysis` asks two questions. Is the pattern *fancy* (backreference, lookaround,
atomic or possessive, `\G`)? Is it *one-pass* (the next byte always decides the next step)? A one-pass pattern
becomes a `Plan`, a straight-line byte program run by `PlanRunner`: the fast path most
data-format patterns land on. Anything else becomes both an `Nfa` and a `NodeTree`. The tree
engine runs first because it measured fastest; when its recursion runs too deep it bails out, and for an ordinary pattern also when it runs
out of steps,
and `PikeVm` (ordinary patterns, linear time on any input) or `FancyBacktracker` (fancy ones,
with a step budget) finishes from the `Nfa`. `Backtracker` exists only to be pinned by
differential tests. Every engine must give the same answers; they share zero-width assertions
(`Assertions.holds`), backreference comparison (`Backrefs`) and encoding facts
(`ByteForm`), and `compileForcing` lets tests run one pattern through each. The engine is
picked when the pattern compiles (`BytePattern.compile`); `ByteMatcher` owns the group slots,
runs what the pattern carries, falls back as above, and reports `hitEnd()`: whether more input could change the
answer. The engine asks a pattern for facts (`leadingAnchor()`, `groupNames()`) and never
reads pattern text.

**A run.** `Run` builds the run's state (the `MessageLog`, the bound functions, the
`VarRegistry`, the root `Level` and the `Body`, the level told its body once both exist, S10),
writes the document template's prologue, hands the input to the root level, writes
the tail, and turns each abort or refusal it knows of into the run's last message.

**Levels.** A *level* is the templates of one mode set against one region of content. `Level`
asks each template whether it matches, and what happens next is the mode's *dispatch*:
**strict** takes the first that matches at the cursor; **lexer** the longest; **lax** the one
whose match starts earliest, searching forward; **any** searches and cuts each match out;
**classify** runs every template that matches and consumes nothing. A mode of **records** is
offered records by a format reader instead of matching bytes. Whatever the strategy, a winner
is treated the same way: counters set, a frame opened for the instrument, captures bound, the
body run.

**Matching.** A switch on the template's `CompiledMatch`: a regex or pattern runs the node's
own `ByteMatcher`; a delimiter goes to `Splitter`; a part sequence runs its parts in order
(`BinaryCasts` reads the numbers); `all` and `value` take the content whole. The result is a
`MatchResult`: groups, how far the cursor moves, where the match began.

**The window.** The root level usually reads through an `InputWindow`, a buffer of
`buffer-size` sliding over the input. The buffer decides nothing (design 54): if any attempt
in a pass read as far as the window's end, the pass is provisional, the window refills and the
pass is asked again; only a record larger than the whole buffer is an error. That is why the
windowed loops exist as separate copies of the held-content loops.

**Bodies.** `Body` interprets a `CompiledOp[]`. Ten instructions are hot and live in one small
loop; the rest are behind `bodyRare`, the `for-each` and `for-each-group` walks among them
in `Walks`. References are resolved by `CompiledRefs`, conditions by
`ConditionEvaluator`; declared variables live in `VarRegistry` (slots with an undo log), the
engine's own counters in `Frames`. `apply-templates` is the recursion: it selects some
content, works out what kind of thing it is (held bytes, a stream, a reader's events, a built
value) and enters a child level through `Level.dispatch`, `stream` or `offer`.

**Values.** Whatever a match captures is a `TypedValue`. Usually `Bytes`, in the encoding it
was read in and never decoded unless something asks for text; three classes for cost reasons
(`Utf8Bytes`, `EncodedBytes`, `ByteSlice`). The root window moves, so its groups are copied
once; everything matched below runs over a value that does not move, so its groups are slices
(`ByteSource` decides). Numbers, booleans and instants are values too. Three further kinds are
not scalars but can sit in a variable: a `Stream` (a window onto a `StreamSource`), `Events`
(a reader's records, unread), and the mutable `List`, `Map`, `Set`.

**Output.** A body writes through `OutputSink`: structure calls and `write(bytes)`. The
instruction does not know whether its bytes are element content, an attribute value or raw
text; the sink does, and escapes accordingly. A value writes itself (`TypedValue.writeTo`),
which is how a slice reaches a UTF-8 sink uncopied. Four sinks: `XmlByteSink` (the default),
`SaxEventSink` (into Stroom's pipeline), `CharacterSink` (text as SAX characters), `ByteSink`.

**Readers.** Structured input is not matched byte by byte. A body `read`s some bytes with a
format it names; the result is `Events`, which an `apply-templates` dispatches to templates
whose match is `path`. `format.api`, the seam, which the engine's module holds, is the
contract: a `RecordFormat` makes a `RecordReader` per dispatch at compile time, told by `Pick`s
which routes and fields the templates read (`Picks` unpacks them once); the reader opens
`Records` over a stream at run time and fills the level's groups a record at a time. `Routes` is
the shared automaton for walking several routes in one pass, and `TextInput.records` the shared
opening of a text format's stream. The JSON, XML and Parquet readers are separate modules that
may touch only this package, `TypedValue`, `StreamSource`, `Encoding` and `Route`. The engine contains no reader, and no
function: `engine.function` is the contract for functions a host registers.

**In Stroom.** Guice installs `ShapeshifterModule`, one module per format and the element
module. A `ShapeshifterDoc` (in `stroom-core-shared`, package
`stroom.shapeshifter.shared`) holds the project JSON; the pool reads it and holds a
`ShapeshifterParserFactory`, which holds the `CompiledProjects` (compiled lazily per input
encoding) and makes readers. `ShapeshifterParser` (the element) borrows from the pool and gets
a `ShapeshifterReader`, which settles the encoding and, through `PipelineRun`, the one way the
pipeline launches a run, calls `Shapeshifter.run` with the input as a `StreamSource`, a sink and an `Instrument`. That
instrument, `InputLocations`, tracks the innermost running match, and `LineIndex` turns its
byte offset into a line and column, so every event and message carries a position in the
input. `ShapeshifterFilter` is the same run fed differently: SAX events are written as bytes
(`EventImage`), piped to a worker thread (`BoundedPipe`, `FilterRun`) and the output events
queued back. The 57 functions in `pipeline.function` reach Stroom only through
`context.service(X.class)`, which answers null outside a pipeline; that is how one function
runs in production, in preview and in a unit test. The editor's preview (`PreviewRun`) is an
ordinary run with a `TraceRecorder` as its instrument.

**Where things live.** Each module, and its packages from the bottom up. The engine's packages
are tiers: a package may use only those in a lower tier, which `TestEngineLayers` holds from the
compiled classes, and a format module may use only the seam and the named few, which the
`formatSeam` task holds.

| Module | Package | What is there |
|---|---|---|
| `config` | `config`, `config.json` | The model, `Project` and what it holds, and its strict JSON mapping, shared with the browser |
| `regex` | `regex` | The public face: `BytePattern`, `ByteMatcher`, `Engine`, the anchors, `Ambiguity`, the exceptions |
| | `regex.comb` | Matchers composed in code: `Matcher`, `Matchers`, `MatcherLibrary` |
| | `regex.internal.syntax` | Pattern text and trees to `Hir`: `Parser`, `Lowering`, `Analysis`, `Normalise`, `Explode` |
| | `regex.internal.chars` | What every engine shares: `CharClass`, `CodePointSet`, `CaseFolding`, `Words`, `Assertions`, `Backrefs`, `ByteForm`, `Utf8` |
| | `regex.internal.plan`, `.tree`, `.nfa` | The engines: one-pass `Plan`; `NodeTree`; `Nfa` with `PikeVm`, `FancyBacktracker`, `Backtracker` and the reverse scanner |
| | `regex.internal` | What the engines share: `Search` (the answer for no match, the strengths of a leading anchor) and `StepBudget` (the backtrackers' budget) |
| `engine` | tier 0: `engine.text`, `engine.ds3` | Encodings and transcoding; reading DS3 configurations and migrating them |
| | tier 1: `engine.output` | `OutputSink` and its four sinks |
| | tier 2: `engine.value` | `TypedValue` and its holders, `StreamSource`, `ByteSource`, codecs, dates, numbers, comparisons |
| | tier 3: `engine.function`, `format.api`, `engine.pattern` | The functions' contract; the formats' seam; pattern trees lowered to the regex library, printed and keyed |
| | tier 4: `engine.match`, `engine.report` | `Splitter`, `BinaryCasts`, `MatchResult`; `Message`, `Instrument`, `TraceRecorder` |
| | tier 5: `engine.graph` | The compiled graph: `CompiledProject` and its nodes |
| | tier 6: `engine.compile`, `engine.exec` | The compiler; the run (`Run`, `Level`, `Body`, `InputWindow`, `VarRegistry`) |
| | tier 7: `engine` | `Shapeshifter`, the front door, and `ProjectReader` |
| `format-json`, `-xml`, `-parquet` | `format.json`, `format.xml`, `format.parquet` | One reader each, behind its `RecordFormat` and Guice module |
| `pipeline` | `pipeline.doc` | The document as Stroom stores it, and the functions and formats every compile is made against |
| | `pipeline.function` | The 57 Stroom functions |
| | `pipeline.locate` | Where an event came from: `InputLocations`, `LineIndex`, the locators |
| | `pipeline.run` | A run under Stroom: `PipelineRun`, `ShapeshifterReader`, `FilterRun`, `CompiledProjects` and the pool |
| | `pipeline.preview` | The editor's side: the resource, its service, `PreviewRun` and the samples |
| | `pipeline` | The two pipeline elements, `ShapeshifterParser` and `ShapeshifterFilter`, and the Guice modules |
| `xmlbench` | (tests only) | Parity and benchmarks against XSLT and DS3 |
| `stroom-core-shared` | `stroom.shapeshifter.shared` | `ShapeshifterDoc` and the editor's wire DTOs |
| `stroom-core-client` | `stroom.shapeshifter.client` | The editor (GWT) |

**Two habits explain what looks odd.** Code is shaped for the JIT: hot methods are kept under
its inlining size, cold arms are moved behind a call, one method is kept deliberately *over*
the size, and two loops are written twice because sharing them measured slower. The comments
that say so are specification. And nothing is silent: skipped bytes, unmatched content, a
match that took nothing, a template short of its minimum are each reported once, with a place
in the input where one can be known.

---

## 4. Findings

Severity: **structural** shapes how an area must be understood or changed; **local** is one or
a few classes; **cosmetic** misleads or irritates but constrains nothing. C1 is a defect and
stands apart.

### 4.1 Correctness

| Id | Finding | Evidence | Severity |
|---|---|---|---|
| **C1** | **DEFECT. A regex step-budget failure escapes a run as an unhandled exception.** | `NodeTree.Ctx.budget()` and `FancyBacktracker` threw `MatchLimitException` after 1,000,000 steps a search (now per start, and per search scaled to the region: Q2). For an ambiguous pattern `ByteMatcher.runLinear` catches it and `PikeVm` answers. For a *fancy* pattern (backreference, lookaround, atomic, possessive) `runFancy` catches only `Bailout`, so the exception leaves `match`/`search`. No engine main class names it; `Run.run` catches six specific types and not this one; `ShapeshifterReader` and `PreviewRun` have no catch for it. Consequences, by reading: the run's messages gathered so far are discarded; in the parser element it reaches Stroom's own handling as a bare `RuntimeException`; in the filter the worker's catch-all carries it across; in preview `ShapeshifterResourceImpl` rethrows it once the run has started, so the editor gets an error and no trace. The exception's javadoc promises "a caller may catch it and treat the record as unmatched"; no caller does. No engine or pipeline test exercises it. Worse, the budget is set once per *search*, across every start position (`NodeTree.Machine.search` line 208), and class scans charge a step per byte, so an unanchored search of an unpathological fancy pattern over a large enough region can exhaust it (inferred; §9). | **structural, correctness**. Fixed 2026-12-20 on the owner's word (design 54 B4): the level ends the run with a FATAL naming its mode, `Run` with one for a pattern outside any level. The per-search budget is left open (§9). *Superseded by §8 Q2 (2026-12-20): a million steps a start position, and a million plus 256 a byte for the search, built as `StepBudget` (design 54 §15).* |

### 4.2 Dependency cycles and wrong edges

| Id | Finding | Evidence | Severity |
|---|---|---|---|
| C2 | The engine's root package is both top and bottom. (*closed by S4, §6.3*) | K1, K2. `value/package-info` says `value` "depends on nothing above the model"; `output/package-info` describes depending "on the root package's sink contract"; the root's own says `Severity` lives there (it is in `config`). | structural |
| C3 | `Codecs` is in `match` and is a value-level utility. (*closed by S4, §6.3*) | K3, K4. `match/package-info` says the package "depends on nothing above `value`". | structural |
| C4 | `match` is not a component. (*closed by S4: `Codecs` and `PatternKey` moved out, `BinaryCasts` in, §6.3*) | `Codecs` and `PatternKey` have nothing to do with matching at run time and `exec` uses neither; the code that makes a match from a `CompiledMatch`, and `BinaryCasts`, live in `exec`. | local |
| C5 | `pipeline` ⇄ `pipeline.function`. (*Closed by S7, §6.7*) | K6. | structural, small |
| C6 | The format seam is wider than it says, and its name misleads. (*`function` and root edges closed by S4; the name is Q5, §6.3; renamed `format.api` with S8, §6.8*) | `RecordFormat.SIGNATURE` exposes `function.Signature`; `FormatRegistry.refuseNamesOf(FunctionRegistry)`; `Verbatim.writeTo(OutputSink)` reaches the root. `engine.format` and `format.json` read as siblings and are API and implementation. The rule lives in `TestFormatSeam`'s allow-list, since each format declares `api project(engine)`. | structural |
| C7 | Regex internals lean on each other by accident. (*closed by S6 and S9, §6.6*) | `NodeTree`, `PikeVm` and both backtrackers return `PlanRunner.NO_MATCH`; `NodeTree` borrows `Nfa.ANCHOR_*`; `Reverse` asks `NfaCompiler.byteSafe`. Public `BytePattern.analyse`/`ambiguities()` return `internal.Analysis.Violation`. K5. | local |
| C8 | Single edges pointing the wrong way. (*`LocationFunction` and `XmlByteSink` closed by S4, §6.3; `ProjectNotes` untrue and `FilterRun` standing, §6.7; the rest stands*) | `Body.variable` names `output.XmlByteSink` (line 1307). `LocationFunction` imports `Instrument` for `UNLOCATABLE`, which `FunctionContext.inputOffset()` documents as its own contract. `ProjectNotes` walks four `graph` node types. `FilterRun` holds a `ShapeshifterReader` (an `XMLReader`) only for its run logic. `Level` ↔ `Body` static helpers (`modeName`, `locate`, `hasContent`). `ConditionEvaluator`, `VarRegistry`, `Frames` are public for one test in another package (*closed by S10, §6.13*). `ValueRecords` implements a `format` interface from `exec`. | local |

### 4.3 Facts with more than one source

| Id | Finding | Evidence | Severity |
|---|---|---|---|
| C9 | The regex engine choice is encoded as which fields are null, read in four places. (*open: S6's `Route` is deferred with the hot steps, §6.6*) | `BytePattern.compile` (209-268) decides; `ByteMatcher`'s constructor re-derives it through four interlocking booleans; `ByteMatcher.run` dispatches on null machines; `BytePattern.engine()` reads the nulls again and reports the engine that *guarantees* an answer, not the one that runs (an ambiguous pattern says `SIMULATE` while the tree answers). | structural |
| C10 | A pattern's leading anchor and first-byte table are derived independently per artefact. | `Nfa.computeStartAnchor` (closures), `Analysis.startAnchor` (HIR, for the tree), `Plan.leadingAnchor` (peeks `op[0]`); `BytePattern.leadingAnchor()` picks by null-pattern and its javadoc concedes the answers differ (`a?\Ab`). First bytes likewise, with the table-building loop written twice. | structural |
| C11 | Three hand-kept compile paths in `BytePattern`. (*closed by S6, §6.6*) | `compile`, `compileForcing`, `compileNfa` each assemble the same facts into a 15-argument constructor (five call sites); the pinned paths hard-code UTF-8, so a pinned engine cannot be differentially tested under RAW or a table encoding. | structural |
| C12 | The hit-end fact has three homes in the engine. | The regex's in its matcher; the splitter's in `Level.splitCutShort` (a `boolean[1]`); a sequence's in `Level.partsHitEnd` (since S11(d) both `Matching`'s, beside `ranOut`). `ranOut` reunites them and is right only if read straight after `match`. Sound, but spread over fields 300 lines from their writers. | local |
| C13 | Compile-time facts computed or spelt twice. (*closed by S5 but for the twice-classified references, §6.5*) | `readsBytes(Accessor.Kind)` in `RefCompiler` and `ReferenceCheck`; `modeName` in `Projections`, `TemplateUses` and `exec.Body`; `BytesParams.of` and `recordModes` each computed twice per compile; references classified once while emitting and again by `ReferenceCheck`. | local |
| C14 | `exec` reads behaviour from carried model objects. | `Template.ignoreErrors()`, `matchLimits().minMatch()` in `Level`; `ApplyDirective.mode()`, `ignoreErrors()`, `maxDepth()` in `Body`; `project().source().bufferSize()`, `strictValues()`, `maxSequenceEntries()` in `Run` and `Body`. `CompiledTemplate` hoisted the others for this reason (design 29 §3.1). | local |
| C15 | Run constants travel as parameters. (*Closed by S10, §6.13*) | `encoding` is passed to `dispatch`, `stream`, `offer` and stored in a mutable field each time, though one value for a run. `placed` is a property of a window carried beside it through four methods and eleven ternaries. | local |
| C15a | *Added by design 58 (K6), and fixed by it 2026-12-20:* `PatternPrint` read a regex leaf's text for a top-level alternation, and was wrong for `\Q(\E\|b`. | The regex library now publishes it from its own parse (`Matchers.isAlternation`); `PatternPrint` asks. | fixed |

### 4.4 Duplicated loops and code

Deliberate, measured duplication is **not** a finding and is listed in §7.

| Id | Finding | Evidence | Severity |
|---|---|---|---|
| C16 | The regex start-walk contract is copied five times. | `NodeTree.Machine.search`, `Backtracker.search`, `FancyBacktracker.search`, `PikeVm.search`, `ByteMatcher.searchPlan`: the `lastStart` expression and its seven-line comment are textually identical in four; the gates have opposite polarity in two. `startLimit`/`limitStarts`/`hitEnd` repeated per engine; `STEP_BUDGET` and its message twice; lookbehind walk, thread list, undo stack, `capturesWithin` and the byte-safe predicate (four spellings) each twice or more. Design 54's rules had to be applied to all five loops. | structural for comprehension, local for risk |
| C17 | Unremarked duplication inside `Level`. | The level bracket three times; the candidate pre-filter in five near-identical 13-line blocks; the attempt post-filter six times; window scaffolding twice; `runBody` ≡ `runRecord` for 24 lines; "this value lies within that content" in `bindCaptures`, `placeIn`, `Body.childBase`. | local |
| C18 | Duplication inside `Body`. | "What does this apply select" twice; opening a stream and mapping failures to `StreamRefused` twice; held bytes opened as a stream twice; set `put` twice; the live-element count kept by hand at ten sites. `Body.Refusing` ≈ `StreamComparison.Whole`. | local |
| C19 | About twenty hand-written recursive body walks in `compile`. (*closed by S5 for the stateless walks, §6.5*) | `instanceof OutputNode.Holder` recursion in `Reads` (7), `RootPlanner` (3), `BytesParams`, `BodyCompiler`, `ReaderNotes`, `MatchCompiler` (2 each), `TemplateUses`, `StructureCheck`. | local |
| C20 | The two structured sinks duplicate their namespace bookkeeping. | `checkNotRebinding` and `declare` textually identical in `XmlByteSink` and `SaxEventSink`; `inScope`, `append`, `current` equal but for comments. | local |
| C21 | The readers duplicate their shared half. (*Closed by S8, §6.8, but for `closed()`*) | `JsonReader` and `XmlReader`: the same constructors, pick-unpacking loop, `open` body and `MAX_DEPTH`; `JsonRecords` and `XmlRecords`: the same `endTag`/`closed`. `XmlRecords` takes 13 positional arguments, five of them arrays indexed by pick. | local |
| C22 | The pipeline launches a run three ways and lists its functions three times. (*Closed by S7, §6.7*) | `ShapeshifterReader.runInto` ≡ `PreviewRun.streamed` (copy, run, "not run: warnings then why"); the binary-format refusal written twice; parser and filter share about 75 near-identical lines; each function appears as an import, a `bindFunction` and a `new X()`, grouped by delivery phase ("Group B (phase 3)"). | local |

### 4.5 Large classes and flat packages

| Id | Finding | Evidence | Severity |
|---|---|---|---|
| C23 | `Level` (2,455) is eight strategies and five shared services, interleaved. | Strategies: strict/lexer held, strict/lexer windowed, lax (422 lines), any, classify, records (~410). Services every strategy calls: candidate gating, taking a win, reporting, the instrument's frame tree, matching per match kind, binding captures. Strategies never call each other. `processMatch` is at line 305 and the `runBody` it calls at 1711. | structural |
| C24 | `Body` (2,046) is an interpreter plus all of `apply-templates`. | Interpreter and value production ~480 lines; collection mutation ~255; walking ~375; `apply` in all its forms with `Refusing` ~565, the only part that calls `Level`. | structural |
| C25 | `compile`'s large classes each mix jobs. (*closed by S5 but for `ReferenceCheck` (Q12), §6.5*) | `BodyCompiler` (1,289): emitter, linker, record-level planner (`recordLevel` alone is 167 lines with nine parallel lists), model analysis. `Interner` (322): 60 lines of name table and the rest mutable per-template scope, under a javadoc that says "a builder and nothing else". `Compiler` (594): about 330 lines are passes, not pipeline. `TemplateUses`: a record with seven unrelated statics. `ReferenceCheck` (1,400): one deliberate walk feeding five judges over 35 fields. | structural, compile-internal |
| C26 | `regex.internal` is 28 classes in six roles, flat; `NodeTree` (1,288) is four units. (*closed by S9, §6.6*) | `NodeTree` holds shared types, the machine, a compiler and 16 node classes; it is the only engine whose compiler and executor share a file. `package-info` names "four machines" (there are six executors). | structural |
| C27 | `TypedValue` (1,621) promises a uniform contract that half its variants refuse. | The header says "no switch over the hierarchy remains"; `Stream`, `Events` and the collections throw or answer null from the conversions, inconsistently (a stream asked for text throws, asked for a number answers null), and main code holds about 150 `instanceof`/`case` tests on the variants. Really two families: readable scalars, and holders that can occupy a slot. | structural |
| C28 | The pipeline's root package is five subsystems, flat, and three classes mix jobs. (*The pipeline's half closed by S7, §6.7; `XmlRecords` is S8's*) | 38 classes. `ShapeshifterReader` (780): `XMLReader` adapter, choosing the reading, launching a run, SAX locating, reporting, a re-encoding stream. `LineIndex` (851): index, counting strategies, three stream taps. `XmlRecords` (1,106, `format-xml`): protocol, walk, passing, record and value building, places. `ShapeshifterResourceImpl` holds the editor's logic, against resource → service layering. | structural |
| C29 | `OutputJson` is two very long functions kept complete by a run-time guard. | A 254-line `readOutput` switch and a 230-line `writeOutput` chain; an instruction omitted from the writer compiles and fails only when written. | local |

### 4.6 Performance constraints that nothing enforces

| Id | Finding | Evidence | Severity |
|---|---|---|---|
| C30 | The measured method-size constraints exist only as comments. | `regexMatch` must inline into `match` and `match` into the loop (*§6.2: `match` does not inline into the loop, at 342; `regexMatch` into `match` is the constraint*) (a 177 → 261 byte growth cost `win_sec` 6–10%; design 54 B2 repeated it); `bindCaptures` is "kept whole, and so above the JIT's hot-method size, on purpose" (inlined it costs `regex_lines` 20%); `partsMatch`, `Body.body`, `Body.apply` kept under it; `NodeTree.Machine.cannotStartAt` split for 330 bytecodes against 325. No test reads a method's size. | structural |

### 4.7 Dead and near-dead code

| Id | Finding | Evidence | Severity |
|---|---|---|---|
| C31 | Dead vocabulary, by grep across every module. (*S3 deleted all but the pipeline's six dependencies, §6.4*) | Regex: the `multiline` parameter threaded through four compilers and stored on `Plan` and `Nfa`, never read; `Analysis.isOnePass`; `CharClass.isByteScanSafe()`; `BytePattern.tier()` (tests only); `trailingAnchor()`/`maxLength()` whose javadoc describes an engine use that does not exist; `ByteSpan` and `group(...)` unused by the engine. Engine: `Replacer.pattern()` (one test). Formats: two test-only constructors on each of `JsonReader`, `XmlReader`. Build: xmlbench declares `regex` and imports nothing from it; six pipeline dependencies have no main import and no stated reason. | local |

### 4.8 The model and the wire format

| Id | Finding | Evidence | Severity |
|---|---|---|---|
| C32 | The wire and the model disagree about where `conditions` live. | On the wire, a second key inside `match`; in the model, `Template.conditions`, a sibling. Breaks the format's own "a sum type is a single-key object" rule and costs three helpers and a re-spelling of bare-string matches. Design 51 §6.3 chose it deliberately. | local, owner's |
| C33 | Key spellings are mixed, and `JsonFields` says they are inherited. | Kebab, snake and PascalCase side by side (`apply-templates` with `on_no_match` and `with-param`); "the spellings come from the format's first implementation". In tension with the no-residue standard and the no-backwards-compatibility ruling. | local, owner's |
| C34 | `Call` is two instructions. | A function call or a reader call; `options` and `encoding` apply only to the second, and which it is can be known only from the registries. The author docs present a reader call as its own concept. | local, owner's |
| C35 | Names that say the wrong thing. | `OutputNode` is an instruction (fewer than half write output) and not a tree node; `EngineVars` names functions; three `ignoreErrors` flags gate three different things; `Template.RegexFlags` is never used by `Template`; two types named `Encoding` (engine, regex); `TypedValue.Integer`/`Double`/`List`/`Map`/`Set` shadow the JDK (43 qualified references in the file). In the pipeline: `ShapeshifterParser`/`ShapeshifterReader`/`ShapeshifterParserFactory`, four kinds of "services". `WHERE_LOADED` survived the rename to `conditions`. | cosmetic |
| C36 | XML's record shape lives on the generic value model, unstated. | `TypedValue.Map.element`/`order` exist for the XML reader and every map carries them; `ElementMembers` and `Verbatim` are the seam's half of the same thing. Deliberate ("one value model for every reader"), nowhere said. | local |

### 4.9 Documentation, conventions and smaller design points

| Id | Finding | Evidence | Severity |
|---|---|---|---|
| C37 | Six `package-info` files state a layering the imports do not have. (*closed by S3, §6.4*) | `value`, `match`, `graph` (lists `match`, omits `format`, `text`, `Message`), root, `exec`, `regex.internal`. | cosmetic, misleading |
| C38 | Stale javadoc and history-first comments. (*closed by S3, §6.4*) | Regex: `BytePattern` and `Encoding` say only UTF-8 exists; `Hir` likewise; an orphaned comment on `ByteMatcher.matched`; `Engine`'s javadoc narrates D26–D32 per constant. Graph: `CompiledTemplate` cites `#of`, which does not exist; `CompiledOp` says references are not compiled. Config: `Project` describes versions 3 and 4 (the compiler tests `>= 5`); `id().toString()` on a `String`. Exec: `Run.dispatchInput` says classify and any roots "work chunk at a time" (refused since W11); several class docs narrate what the code used to be. Pipeline: three comments written in the future tense about phases long done. | cosmetic |
| C39 | Convention drift. (*closed by S3, §6.4*) | `regex/Encoding.java` has no copyright header; the `package-info` files use block javadoc where the standard is `///`; about 19 pipeline and format tests and three `exec` tests are `*Test` not `Test*`; `BodyCompiler`, `NodeTree` and `Replacer` break the fields/methods/nested-types order. | cosmetic |
| C40 | D35's sentence on instrumentation does not describe the code. | D35: "Decoration is a compile *option* that produces different nodes in the same graph". The code: no `compile` or `graph` file mentions `Instrument`; one is passed to each `Shapeshifter.run` and consulted at run time (`Level`'s `traced`, `Body.watchedBody`). There is no wrapper layer, so the ruling's prohibition holds; its description does not. | observation; Q1 *Superseded by design 57 §5.1 Q4 (2026-12-20): an instrument is a run parameter and the compiled graph is the same watched or not; D35's sentence to be reworded to that (ruled; done 2026-12-20, 00-decisions D35, as design 58 §3 found), its two-layer rule unchanged.* |
| C41 | Smaller design points. (*The by-class locator's calls closed by S7, §6.7; the rest stands*) | `MessageLog extends ArrayList` and overrides only `add`/`addAll`. The run's record count lives in `FunctionRuntime`. Editor notes (`WholeNode`, `KeptRecord`, `ReaderNote`, warnings) are four of `CompiledProject`'s 13 constructor arguments. `Apply.link` and `CallTemplate.link` are public mutators. Five `compile` overloads repeated on `Compiler` and `Shapeshifter`. `Services` is a by-class locator (27 `context.service(X.class)` calls, each with its own null handling). Ten function classes only pass constants to a base. `ByteMatcher.groupString` always decodes UTF-8 (latent; its one caller is always UTF-8). | local to cosmetic |

---

## 5. The target composition

No new module and no new layer. Changes from §2 are marked **+** (arrives), **−** (leaves),
**new**.

### 5.1 The engine

| Package | After | Depends on (engine packages) |
|---|---|---|
| `text` | unchanged | none |
| `output` | **+** `OutputSink` | `text` |
| `value` | **+** `Codecs` | `text`, `output` |
| `function` | **+** `UNLOCATABLE` on `FunctionContext` | `value` |
| `format.api` (the seam, named by Q5; §6.8) | **+** `Picks`, the shared open step (`TextInput.records`), `MAX_DEPTH` and the end tag (`Verbatim.endTag`; the rest of the passing tail stays, §6.8); **−** the `function` edge (`SIGNATURE`, `refuseNamesOf`) | `value`, `text`, `output` |
| `report` **new** | `Message`, `Instrument`, `TraceRecorder` | `value`, `output` (`TraceRecorder` uses `OutputSink`), `function` (*S4: `Instrument.UNLOCATABLE` is `FunctionContext`'s; a tier above it, §6.3*) |
| `match` | `MatchResult`, `Splitter`, **+** `BinaryCasts`; **−** `Codecs`, `PatternKey` | `value`, `text`, `format` |
| `pattern` **new** | `PatternKey`, `PatternCompiler`, `PatternPrint`, `PatternExplode`, `PatternInfo` | `text` |
| `graph` | unchanged vocabulary; **+** hoisted behavioural fields; editor notes as one record | `value`, `format`, `text`, `function`, `report` |
| `compile` | `Compiler` (the nine steps), **new** `TemplateCompiler`, `BodyCompiler` (emitter only), **new** `Linker`, `RecordLevels`, `Interner` (name table), **new** `TemplateScope`, `TemplateUses`, **new** `DispatchChecks`; the rest unchanged | `pattern`, `graph`, and below |
| `exec` | `Run` (composition root); `Level` (doors, strict and lexer loops, any, classify, gating), **new** `LaxLevel`, `RecordOffer`, `Winner`, `Matching`, `LevelReport`, `FrameTrace`; `Body` (interpreter), **new** `Apply`, `Walks`, `Collections`; the rest unchanged, three made package-private | `graph`, `match`, and below |
| `ds3` | unchanged | none |
| root | `Shapeshifter`, `ProjectReader` | everything; nothing imports it |

```
   root (Shapeshifter, ProjectReader)
     |
     +--> compile --> pattern
     |       |
     +--> exec --> match
     |       |       |
     |       v       |
     +----> graph    |
              |      |
              v      v
   report  function  format
       \      |      /
        v     v     v
            value
              |
              v
            output
              |
              v
             text                 (regex and config below all; ds3 on config alone)
```

Every arrow points down; there is no cycle. `exec` keeps one upward-looking edge by name
(`Body.variable` → `XmlByteSink`), which is downward in this order and so no longer wrong.

### 5.2 The regex module

| Package | After |
|---|---|
| `regex` | unchanged facade; `BytePattern` gains one `Route` field and one compile path; **+** `Ambiguity` (today `internal.Analysis.Violation`) |
| `regex.comb` | unchanged |
| `regex.internal.syntax` **new** | `Parser`, `Hir`, `Normalise`, `Analysis`, `Lowering`, `Explode` |
| `regex.internal.chars` **new** | `CodePointSet`, `CharClass`, `UnicodeClasses`, `CaseFolding`, `ByteForm`, `Utf8`, `Words`, `Backrefs`, the assertion evaluator under its own name |
| `regex.internal.plan` **new** | `Plan`, `PlanCompiler`, `PlanRunner` |
| `regex.internal.nfa` **new** | `Nfa`, `NfaCompiler`, `Closures`, `PikeVm`, `Backtracker`, `FancyBacktracker`, `Reverse`, `ReverseScanner` |
| `regex.internal.tree` **new** | `NodeTree` (`Compiled`, `Machine`, `Ctx`, `Bailout`), `TreeCompiler`, the nodes in one file |

`plan`, `nfa`, `tree` → `syntax` → `chars`, with no edge between the three engine packages
once `NO_MATCH` and the anchor constants have a neutral home. K5 stays (§7).

### 5.3 The pipeline module

| Package | After |
|---|---|
| `pipeline` | elements and wiring: `ShapeshifterParser`, `ShapeshifterFilter`, `TextTargets`, the Guice modules, **new** `ConfiguredDocument` |
| `pipeline.doc` **new** | store, serialiser, `StroomFunctionLibrary`, `StroomFormats` |
| `pipeline.run` **new** | **new** `PipelineRun` (the launcher), `ShapeshifterReader` (the `XMLReader` adapter and reporting), `FilterRun`, `BoundedPipe`, `EventImage`, `InputCopy`, `CopyPlace`, `StoreSource`, the parser factory and pool, `CompiledProjects`, `ShapeshifterServices`, `ShapeshifterConfig` (as built, §6.7) |
| `pipeline.locate` **new** | `InputLocations`, `LineIndex` and the counting and taps split from it, `AskedLocator` (the reader's), and the filter's `LiveLocator` (design 56 L2) |
| `pipeline.preview` **new** | `ShapeshifterResourceImpl` (thin), **new** `ShapeshifterEditorService`, `PreviewRun`, samples, `ShownText`, `TraceChars`, `ProjectNotes` |
| `pipeline.function` | the 57 functions, one list (`StroomFunctions.all()`); **+** what a function may ask for: `RunLocations` (an interface), `PipelineState`, `PipelineReferences`, `ElementServices`, the function modules |

`pipeline` → `preview` → `run` → `locate`; everything → `function` and `doc`; `function` and
`doc` → nothing in the module. K6 is gone.

### 5.4 Unchanged

`config` and `config.json` as packages (but see Q6–Q8 for names and the wire); the three
format modules, less their duplicated half and with `XmlRecords` split in three.

---

## 6. The plan

*Amended by §8 (2026-12-20): S1 is done; Q2 to Q12 are ruled as proposed, so the steps below stand as ruled there and none but S1 is built. S15's key spelling (Q7) is still to be put to the owner.*

Every step is **proposed**. Order: the defect; the safety net; cold code; then hot code, most
sensitive last. "Functional gate" means the full test suites of every module the step touches
(including xmlbench and regex, which have broken unseen before), checkstyle, and
`TestFormatSeam`. For hot steps the proof has three stages, cheapest first, and a later stage
is spent only if the earlier one passes: (1) `javap -c` shows the named methods' sizes
unchanged (automatic once S2 exists); (2) `PrintInlining` shows the same tree for
`dispatchLevel`, `streamLevel` and `Body.body`; (3) the interleaved benchmark suite, **only on
the owner's word**. A step that fails a stage is dropped or narrowed as its row says; later
steps do not depend on it unless stated.

| Step | Findings | The moves | Risk | Proven by |
|---|---|---|---|---|
| **S1** Contain the step budget. **Done 2026-12-20** (design 54 B4, §14.10), naming the mode rather than the template: a catch at each match would grow the matching methods, so the level catches; tested through the run, not yet through the parser element or preview | C1 | Catch `MatchLimitException` in `Run.run` beside the other six, as the run's last FATAL message naming the template (the minimum; Q2 asks whether a record should instead be treated as unmatched, and whether the budget should be per attempt). Regression tests first: a catastrophic backreference pattern through `Shapeshifter.run`, through the parser element, and through preview. | Cold: one catch outside every loop. Behaviour visible to authors. | The new tests fail before and pass after; functional gate. |
| **S2** Pin the measured sizes. **Done 2026-12-21** (§6.2): measured, probed, and two comments found untrue | C30 | One test reading the compiled classes with the JDK's `java.lang.classfile` (no new dependency) asserting each constraint the comments record: `Level.bindCaptures` above the hot-method size; `Level.regexMatch`, `match`, `partsMatch`, `Body.body`, `Body.apply`, `NodeTree.Machine.cannotStartAt` below theirs, each with a named margin. | None at run time. The numbers must come from one real `javap`. A JDK update may move javac's output and fail the test: that is the test working. | The test itself. Q3. |
| **S3** Make the documents true; delete dead vocabulary. **Done 2026-12-21** (§6.4) | C31, C37, C38, C39, part of C35 | Rewrite the six `package-info` files (after S4, to state the new order) and the stale javadoc; add the missing header; delete the `multiline` chain, `isOnePass`, `isByteScanSafe()`, `tier()`, `Replacer.pattern()`, the test-only reader constructors; rename `WHERE_LOADED`; state `ByteMatcher`'s deliberate duplication once at its head; rename `*Test` classes to `Test*`. Performance rationale in comments is kept word for word. | Cold. `tier()` and `Replacer.pattern()` have test callers to rewrite. Q4 for the regex public surface. | Functional gate. |
| **S4** Break the cycles by moving types. **Done 2026-12-21** (§6.3) | C2, C3, C4, C6, part of C8 | `OutputSink` → `output`. `Codecs` → `value`. `Message`, `Instrument`, `TraceRecorder` → `report`. `PatternKey`, `PatternCompiler`, `PatternPrint`, `PatternExplode`, `PatternInfo` → `pattern`. `BinaryCasts` → `match`. `UNLOCATABLE` declared on `FunctionContext`, `Instrument`'s aliasing it. `RecordFormat.SIGNATURE` to the compiler that uses it and `refuseNamesOf` to the caller holding both registries. Then a layering test in the style of `TestFormatSeam` that reads the engine's class files and fails on any upward reference, so the order in §5.1 is enforced, not described. | No method body changes, so no inlining change is expected (inferred; confirm with S2 and one `PrintInlining` diff). Public API: about 20 import lines in the pipeline, more in tests and xmlbench. `BinaryCasts`, `PatternCompiler` and its `Compiled` record become public. | Functional gate; the new layering test; stage (1). |
| **S5** `compile`'s classes by job. **Done 2026-12-21** (§6.5) | C25, C13, C19 | In order: `BodyCompiler` → emitter + `Linker` + `RecordLevels` (a small per-pick builder replaces the nine parallel lists). `Interner` → name table + `TemplateScope`. `Compiler` → the nine steps + `TemplateCompiler`. `TemplateUses` → the record + `DispatchChecks`. Share `readsBytes` and `modeName`; pass the one `BytesParams` and `recordModes` into `ReferenceCheck`. One body walker beside `OutputNode.Holder` for the stateless walks. `ReferenceCheck`'s judges last, or not at all. | Compile time only. The order of refusals is observable: move code, never reorder calls. `groupReads` outlives a template and must stay with what does. | Functional gate (`TestReaderCalls`, `TestProjections`, `TestTemplateUses`, the error-order tests). |
| **S6** Regex: name the route, one compile path. **Done 2026-12-21 but for the `Route`** (§6.6), which waits with the hot steps | C9, C11, C7 | A `Route` enum computed once in `BytePattern`; `ByteMatcher`'s constructor, `engine()`, `explain()`, `groupCount()` read it. **`ByteMatcher.run` is not touched**: its null tests stay byte-identical. Fold the three compile paths into one builder; `compileForcing` gains an `Encoding`. `Violation` → public `Ambiguity`. One home for `NO_MATCH`, the anchor constants and the byte-safe predicate. | Cold code only if `run` is untouched. One field on the compiled pattern is not a layer. | Differential and corpus suites, now also under RAW and table encodings; stage (1) on `ByteMatcher`. |
| **S7** The pipeline's packages and its one launcher. **Done 2026-12-21** (§6.7) | C5, C22, C28, part of C8, C41 | Packages as §5.3. Extract `PipelineRun` from `ShapeshifterReader`; `FilterRun` and `PreviewRun` use it. `ConfiguredDocument` shared by the two elements (the `@PipelineProperty` setters stay on each, delegating). `ShapeshifterEditorService` behind the resource. `StroomFunctions.all()` as the one list, grouped by what a function needs. Typed service accessors in `Holders`. `ProjectNotes` asks `CompiledProject`. Split `LineIndex` into index, counting and taps. Tidy the build files (each dependency a reason or removed; this needs a build to settle). | Visibility: 26 package-private classes; tests move with their class. Message order in `runInto` is pinned by four tests. `LineIndex.step` runs per input byte: keep `Count`, `step` and the strategies together; visible on the DS3 head-to-head, not the engine rows. | Functional gate; the head-to-head row on the owner's word. |
| **S8** The readers' shared half. **Cold half done 2026-12-21** (§6.8); `XmlValues` and the passing counters wait with the hot steps | C21, part of C28 | `Picks` in the seam (final primitive arrays, built once from `List<Pick>`), the shared open step, the passing tail, one `MAX_DEPTH`. Split `XmlRecords`: `XmlValues`, `XmlPlaces`, namespace bookkeeping into `RecordingReader`. | These readers are measured. `Picks` is read per record, not per token. `XmlValues.value` is the recursive hot builder: if its row moves, keep `value` where it is and take the two cold extractions. | Functional gate; `JsonParseBenchmark`, `XmlParseBenchmark`, `ParquetReadBenchmark` on the owner's word. |
| **S9** Regex internals by role. **Done 2026-12-21** (§6.6) but for the `PrintInlining` diff, which waits for the owner's word | C26, C7 | Sub-packages as §5.2. `NodeTree` into three files: `TreeCompiler` (cold), the runtime entry, the nodes together. `Words.assertionHolds`/`examinesEnd` and `Backrefs` become public. | Package and nested-to-top-level moves change no method's bytecode (inferred). This module has recorded cases of trivial edits moving benchmarks, so confirm rather than assume. Almost no test moves (all but one go through the facade). | Regex suites; stage (1); one `PrintInlining` diff on the tree and Pike rows. |
| **S10** `Run` composes; run constants stop travelling. **Done 2026-12-22** (§6.13), all three stages passed | C15, part of C8 | `Run` constructs `VarRegistry` and every collaborator and closes the `Body`/`Level` cycle explicitly (today `Body` constructs `Level` with `this` escaping). `Level` takes `encoding` at construction; the parameter leaves `dispatch`, `stream`, `offer`. `InputWindow` owns `placed`: `window.place()` replaces eleven ternaries and a parameter on four methods; "the end decided: grow or too large" becomes one method. `ConditionEvaluator`, `VarRegistry`, `Frames` package-private; the one outside test moves in. | Touches `streamLevel`'s body and the per-dispatch signature. Expected neutral or better. | All three stages. |
| **S11** Split `Level`. **(a) done 2026-12-22** (§6.14), all three stages passed. **(b) done 2026-12-22** (§6.15), all three stages passed, `win_sec_strict`'s −4.4% at ten forks bisected to noise at twenty. **(c) built and measured 2026-12-22** (§6.16): stages (1) and (2) passed; stage (3) neutral but for `ausearch`, about 2% slower over 35 forks a side, with no mechanism found. **(d) done 2026-12-22** (§6.17), all three stages passed, `regex_lines`'s −2.2% at fifteen forks gone at twenty; the `ausearch` recheck it carried found S11(c)'s cost again, about 4% against S11(b), and S11(d) about half of it | C23, C12, C17 | Four sub-steps, each alone: (a) `LevelReport` and `FrameTrace` (cold or instrument-only); (b) `RecordOffer` and `LaxLevel` (`LaxPass` absorbs the level-invariant arguments); (c) `Winner` (`bindCaptures` moved whole and unedited, `processMatch` still one method, the record twins beside the byte ones); (d) `Matching` with the hit-end flags and `ranOut` beside them. Add to `dispatchLevel` the pointer to its twin that `stream` carries. Not done: folding any measured twin (§7). | (a) low. (b) low to moderate (`avro_users`, lax rows). (c) moderate: on every match of every row. (d) the most sensitive move in the engine (25% of `ausearch_dispatch` is in `match`/`regexMatch`): bodies unchanged to the byte; be ready to leave it in `Level`. (a)–(c) stand without (d). No test moves; `TestRun` builds a `Level` and a `Body` as `Run` does, and follows each constructor. | (a): functional gate, stages (1)–(2). (b)–(d): all three stages, each its own benchmark slot. |
| **S12** Split `Body`. **(a) `Walks` built 2026-12-22** (§6.18), functional gate passed | C24, C18 | `Walks` first (behind `bodyRare`), then `Apply` (with `Refusing` in its own file, shared with `StreamComparison.Whole` if a close reading agrees), then `Collections` (the ten hand-kept `grew` sites become one class's invariant). | `apply` inlines into `body` (*§6.2: no longer, at 335; S12 is to take it back under 325*), and `body` gains a field load at the arm; `put` is a hot arm. Fallback if stage (1) shows `body` over its size (*it is, at 432, and need not inline*): keep `apply` and `childBase` in `Body` and move only what is already out of line. | `Walks`: functional gate. `Apply`, `Collections`: all three stages. |
| **S13** Hoist the last behavioural reads onto graph nodes | C14 | `CompiledTemplate` gains `ignoreErrors`, `minMatch`; `Apply` gains `mode`, `ignoreErrors`, `maxDepth`; `CompiledProject` gains the run settings. Carried model objects are then read for names and messages only, as D35 words it. | Edits `Level` and `Body`. A two-hop read becomes a field read, but `CompiledTemplate` is read in the match loop. | All three stages. |
| **S14** Regex: one source for the start facts | C10, C16 | Derive leading anchor and first bytes once and hand them to `Plan`, `Nfa`, `NodeTree.Compiled` (from `Analysis`, or from the closures if the corpus shows that answer strictly stronger: one source, whichever). The step budget and its message in one place. `lastStart` in one static helper; one shared gate for the two backtrackers; the four copied comments replaced by one written search contract each loop cites. The hot bodies of `NodeTree.Machine.search`, `PikeVm.search`, `ByteMatcher.searchPlan` are left alone. No common `SearchEngine` interface (devirtualisation cost recorded at 5.5x on one row). | The two derivations differ today, so some patterns' gates change strength: a visible change to `leadingAnchor()` (pinned by `TestLeadingAnchor`) and a performance change on those patterns. `lastStart` shrinks each `search`, the safe direction, but changes its shape. | Regex suites; probe harness on the tree and Pike rows; benchmark on the owner's word. |
| **S15** The model's names and the wire. **First commit, the wire and the model, done 2026-12-21** (§6.10); **second, the internal tidies, built 2026-12-21** (§6.11) | C29, C32–C36, C27 | Only as ruled (Q6–Q8): `OutputNode` → `Instruction`; `OutputJson` split by family; `conditions` beside `match`; one key spelling; a reader-call instruction; `EngineVars` → `EngineFunction`; `RegexFlags` top-level. `TypedValue`: state the two families in its header and make the holders' refusals uniform. Document XML's record shape on `Map`. Shared namespace helpers for the two sinks (leave the two `Element` classes apart). | No hot path (the model is not executed), but the widest churn: `config` is shared with about 81 editor files; every `project.json` fixture, xmlbench configuration and docs example (`TestDocs`) migrates by script. Sink helpers run per element: confirm on the element-heavy row. | Functional gate including GWT compile and `TestDocs`; a scripted migration with the fixtures' inputs and outputs unchanged. |

### 6.1 Where the analyses conflicted, and what is recommended

| Question | The positions | Recommended |
|---|---|---|
| Where `OutputSink` goes | A new contracts package with `Message` and `Instrument`; or `engine.output` | `output`: its implementations are there and `output` needs only `text`. `Message`, `Instrument`, `TraceRecorder` need `value` (and `TraceRecorder` needs `OutputSink`) and so cannot sit below either; they go to `report`. Two homes, each a true leaf of what uses it. |
| Where `PatternKey` goes | `compile` (or `graph`); or stay in `match` with a `pattern` package depending on it | Into `pattern`, with the four classes that use it. `match` then holds only what a match is. |
| Is the seam a module | Extract `format-api` holding the seam, `value`, `text`, `OutputSink`; or keep the test-enforced boundary | Keep the test. The module would move the engine's core types below the engine for a guarantee the build already has. After S4 the seam no longer reaches `function` or the root, which was the leak. The rename is Q5. |
| `RunMode` to the root | Two analyses suggested it | No: `function.Purity` uses it (§1.1). |
| Split `TypedValue.java` | Move `Stream`, `Events` and the collections to their own files, which forces renaming `List`/`Map`/`Set`; or leave whole | Leave whole (§7); fix the header and the refusals (S15). The compile analysis left `CompiledOp` whole for the same reason, and the two should be treated alike. |
| `Matching` in `match` or `exec` | Moving it makes `match` the whole matching component but needs `VarRegistry` and `Frames` moved below both | `exec`. Hot cross-package API made public for no run-time gain. |
| `Kind.EVENTS`/`BYTES` in `function` | A leak of formats into functions; or defensible shared vocabulary of the `call` instruction | Leave `Kind`; move only `SIGNATURE` and `refuseNamesOf` (S4). |

### 6.2 S2, built (2026-12-21)

The sizes were read with the JDK's classfile API from the compiled classes, and a single-fork
`PrintInlining` run of `regex_lines`, `ausearch_dispatch` and `win_sec` (`EngineBenchmark.run`,
`-f 1 -wi 3 -i 2`, the owner's word, no timings read) showed what C2 does with them. C30's
reading was partly wrong, and so were two of the code's own comments:

| Method | Bytecodes | What the probe showed | Pinned |
|---|---|---|---|
| `Level.regexMatch` (since S11(d) `Matching`'s) | 177 | inlined into `match` (hot) | at most 177 |
| `Level.match` (since S11(d) `Matching`'s) | 342 | compiled on its own, "hot method too big": it does not inline into the dispatch loop, as C30 assumed it must. It crossed 325 in design 51's steps 3f to 4e (289, then 338), and whether it inlined before is unprobed. What design 54 B2 measured is `regexMatch` inlining into it (its perfasm of design 54's base, at 338, shows `match` compiled on its own), and that holds | at most 342 |
| `Level.partsMatch` (since S11(d) `Matching`'s) | 303 | not hot on these rows | at most 325 |
| `Level.bindCaptures` (since S11(c) `Winner`'s) | 568 | not inlined, as meant | more than 325 |
| `Body.body` | 432 | "hot method too big"; its comment said the loop was kept under the size, untrue since at least 2026-12-06 (393) and since design 52 at 432; what the design needs is its arms inlining into it | at most 432 |
| `Body.apply` | 335 | not inlined; its comment said it stays small enough to, true at 289 (design 50, 2026-12-06), crossed in design 51 steps 3f to 4e (313, then 328) | at most 335 |
| `NodeTree.Machine.search`, `cannotStartAt` | 322, 81 | `cannotStartAt` inlined (hot) into `search`; whether `search` inlines into `ByteMatcher.runLinear` these rows did not show, and is unprobed (design 06 §1 measured it) | at most 325 |

The size at each commit was measured in a worktree: `match` 289 until design 51 step 4e's
window (338), 342 from design 54 phases 1 to 4; `body` 393 until design 52 (432). Ruled
2026-12-21: pin today's sizes, correct the comments, and leave taking `apply` back under 325 to
S12, with its own benchmark. The tests are `TestMethodSizes`, one in the engine's `exec` package
and one in the regex module's `internal`, each reading its own module's classes, so the
engine's test reaches into no regex internals; S2's row asked for one test. A failure is a
question, not a bug: the probe comes before any raised number. Not owed here, and for the owner:
whether `match`, like `apply`, is to be taken back under 325 (S11(d) moves it whole). A
single fork shows what C2 did in that fork, no more; `win_sec` is bimodal across forks.

### 6.3 S4, built (2026-12-21)

Ruled 2026-12-21: structure before performance. The component work (S4, S3, S5, S9, S7, S8,
then §3 kept as the component guide) is done first, cold; S15 follows the engine's structure,
Q9 follows S15, and the hot steps S10 to S14 come last, each probe and benchmark on the owner's
word.

The moves are as S4's row: `OutputSink` to `output`; `Codecs` to `value`; `Message`,
`Instrument` and `TraceRecorder` to the new `report`; `PatternKey`, `PatternCompiler`,
`PatternPrint`, `PatternExplode` and `PatternInfo` to the new `pattern`; `BinaryCasts` to
`match`, public with `PatternCompiler` and its `Compiled`. Their tests went with them
(`TestTraceRecorder` to `report`; `TestPatternInfo`, `TestPatternPrint`, `TestPatternExplode`
to `pattern`). `UNLOCATABLE` is declared on `FunctionContext`, which documented it as its own
contract, and `Instrument`'s is that constant; `LocationFunction` reads the function's.
`SIGNATURE` is `BodyCompiler`'s, its one reader.

One deviation: `refuseNamesOf` stays on `FormatRegistry`, taking a `Predicate<String>` (is this
name a function's) where it took the `FunctionRegistry`. The row moved it to "the caller
holding both registries", but there are two, `Compiler` and the pipeline's `StroomFormats`, and
the rule and its message would then be written twice. The predicate drops the `function` edge,
which was the point, and keeps the rule in one place.

The order of §5.1 is held by `TestEngineLayers`, in the engine's root test package. It reads
the engine's class files and fails on any reference to a package beside or above the class's
own, and on any package not given a tier, so a new package is placed by a decision written
there. Its tiers, from the bottom: `text` and `ds3`; `output`; `value`; `function`, `format`
and `pattern`; `report` and `match`; `graph`; `compile` and `exec`; the root. `report` sits
above `function` for the unlocatable offset: `Instrument`'s alias keeps `FunctionContext` in its
constant pool, so the edge is real and the tier holds it (§5.1's `report` row is corrected). The
test holds the order, not §5.1's list of edges: a new downward edge passes. A probe reference from `value` to `exec` failed it. The
constant-pool walk `TestFormatSeam` had is now `ClassReferences`, shared by both.

No method body changed: `TestMethodSizes` passes unchanged. S4's row also asked for one
`PrintInlining` diff; it is not run, its own probe left to the owner's word with the hot steps.
The package documents that named a moved type are corrected, and `report` and `pattern` have
their own; S3 rewrites them all. `Body.variable`'s `XmlByteSink` is now a downward reference,
as §5.1 says, and the root imports nothing of `pattern`.

### 6.4 S3, built (2026-12-21)

**Dead vocabulary deleted.** In the regex module, the `multiline` parameter through
`BytePattern`, `NfaCompiler`, `PlanCompiler`, `Reverse`, and the fields and accessor on `Plan`
and `Nfa` (the parser turns the flag into its anchors, which is all it ever did);
`Analysis.isOnePass`; `CharClass.isByteScanSafe()` and its field; `BytePattern.tier()`, its
test callers now asserting `engine()` (Q4). `trailingAnchor()` and `maxLength()` are
package-private, `TrailingAnchor` with them, and their documents say what reads them, the
matcher's tail window (the regex module's own performance plan is annotated); the one test
outside the package that read them, the end-anchored
benchmark's fixture check, moved into `TrailingAnchorTest` (now `TestTrailingAnchor`). In the
engine, `Replacer.pattern()`: its one reader, `CompilerWalksTest` (now `TestCompilerWalks`), now checks what the compiled
replace does. The formats' one-route reader constructors are gone from `JsonReader`, `XmlReader`
and, found the same way, `ParquetReader`: their tests make one through a `readerOf` helper over
the constructor the formats use. xmlbench no longer declares `regex`. Not done: the pipeline's
six dependencies with no main import, which S3's row did not name and §9 says need a build to
settle.

**Names.** `WHERE_LOADED` is `CONDITIONS_LOADED`. Every test class is `Test*`: 124 renamed
across five modules (C39 counted about 22), with every reference to them in code, design
records, the README, the corpus generator scripts, the workbench stories' comments and the
probe scripts.

**Documents.** Every `package-info` in the Shapeshifter modules is `///` (ruled 2026-12-21:
`///` everywhere), and those C37 named, with the rest of the engine's, now say what each
package holds, uses and is used by, as measured after S4. Two claims were found wrong beyond
C37's: `value` said it used the regex library, and `graph` that it used `match`; and the regex
module's three packages use one another more widely than K5 said (the composition layer uses
`BytePattern`, and `BytePattern` the composition layer's matcher tree), which `internal`'s
document now states. `ByteMatcher.pattern()` has no caller left once `Replacer.pattern()` went;
it mirrors `java.util.regex.Matcher.pattern()` and is kept, for the owner. C38's items are corrected: the UTF-8-only
claims in `BytePattern`, `Encoding` and `Hir`; `ByteMatcher`'s orphaned comment, and its
deliberate duplication stated once at its head (§7); `Engine` described as it is, the tree
first for ambiguous patterns too, which the old text had as a budget fallback; `CompiledTemplate`'s
`#of`; `CompiledOp`'s uncompiled condition references, which are compiled; `Project`'s versions 3
and 4 (the version decides only the substring base); `id().toString()`; `Run`'s chunks; the
pipeline's function package, its build file's "nothing depends on it yet". C38's "three
pipeline comments in the future tense" were not found beyond those two; the exec class
documents that mention the past do so to explain the present, and are kept. Five broken javadoc
references doclint found are fixed (`CompiledIndex`, `CompiledCapture`, `Verbatim`,
`StructureCheck`, `CompiledTemplate`). `regex/Encoding.java` has its header.

**Order.** `BodyCompiler`'s `Arity`, `Replacer`'s `Piece`, and `NodeTree`'s `compile` and
constructor are where the convention puts them; no method body moved, and `TestMethodSizes`
passes.


### 6.5 S5, built (2026-12-21)

Code moved, never reordered: each call that can refuse runs where it ran, so which error a
doubly faulty configuration reports is unchanged, and the functional gate (`TestReaderCalls`,
`TestProjections`, `TestTemplateUses` (now `TestDispatchChecks`), the error-order tests) passes with every other test.

**`BodyCompiler` (1,293 → 781 lines) emits and nothing else.** `Linker` (new) holds the ops that
name a template, registered as they are built, and what each template's body reads of its
groups; it links applies to candidates and readings, binds calls, and finds which templates keep
their children's order. `RecordLevels` (new) plans each level of records: the nine parallel lists
of `recordLevel` are one `PickPlan` per pick, and the kept-record reasons are its. The
`copying` analysis stays with the emitter that reads it; `recordModes` moved to the pipeline
(C13, below). So the class "emits", beside that one analysis.

**`Interner` (322 → 85) is the name table.** `TemplateScope` (new) is the rest: labels, group
reads, whole and image reads, copies, field reads and the instruction compiling. The compilers
reach it as `names.scope()`, which shows at each call which half it uses. Its lifetime is
unchanged (one for the compile, reset per template as before); making it per template would
change when `groupReads` and `instruction` reset, and is not done.

**`Compiler` (595 → 329) is the pipeline.** `TemplateCompiler` (new) is the step it repeats: the
loop body, the conditions, the inherited-encoding refusal, the capture refusals, the declared
encoding, and the hoisting of a template's fields. **`TemplateUses` (487 → 62) is the record and
its walk**; its eight checks are `DispatchChecks` (new), unchanged and called in the same order:
seven by the pipeline (`refuseRoutes` before any template compiles), and `lintAnyConditions` by
`ReferenceCheck`. `TestTemplateUses`, which tests the reserved-mode check, is `TestDispatchChecks`.
Earlier designs' pointers to `TemplateUses.refuse*` and `lintDispatch` (50, 51, 53, 58) are left
as the record of what was built then.

**C13.** `readsBytes` is `RefPart.Accessor.Kind.readsBytes()` on the model. A mode's name in a
message is `Template.modeName(mode, opening)`, which `exec`'s `Body` and `Level` and `compile`'s
`Projections`, `DispatchChecks` and `ReferenceCheck` all spell through; `Body` keeps a one-line
`modeName(mode)` delegate so that no hot method's bytecode changes (`TestMethodSizes` passes).
`BytesParams.of` and `recordModes` are computed once, in the pipeline, and handed to the body
compiler, `DispatchChecks` and `ReferenceCheck`. References are still classified twice, once
emitting and once checking: that is `ReferenceCheck`'s walk, left with its judges (Q12).

**C19.** `OutputNode.walk` and `OutputNode.anyMatch`, beside `Holder` on the model, visit each
instruction before what it holds. Thirteen walks use them: `Reads` (six), `BytesParams.loops`,
`InputStreams` (two), `TemplateUses`, `MatchCompiler`, `Linker.reached` and `BodyCompiler`'s
`copiesOrCalls`. The walks that carry something from holder to holder (an item, a repetition, a
position, an enclosing element) stay hand-written: `Reads.only`, `RootPlanner`'s three,
`ReaderNotes`' two, `StructureCheck` and `ReferenceCheck`; so does `BytesParams.calls`, whose
result is whether any of its puts was new. The model's three new methods have tests
(`TestOutputNode`, `TestTemplate`, `TestRefExpression`).

**Not done.** `ReferenceCheck`'s judges, as Q12 ruled.
---

### 6.6 S9, with S6's cold half, built (2026-12-21)

**S6's cold half.** `BytePattern` has one compile path: the forced engines (`compileForcing`,
which now takes an `Encoding`) and the normal one go through the same private `compile`, which
is handed the forced engine or none, and `compileNfa` is gone. `Analysis.Violation` is the public
`regex.Ambiguity`, and `Analysis.onePassViolations` is `Analysis.ambiguities`. `NO_MATCH` and the
three `ANCHOR_*` constants left `PlanRunner` and `Nfa` for `internal.Search`; they are
compile-time constants, which javac copies in, so the move changed no bytecode. The byte-safe
predicate already had one home, `NfaCompiler.byteSafe`, which only `nfa` uses. `TestDifferential`
gains `everyEngineAgreesUnderRawAndATableEncoding`: the backtracker, the simulation, the fancy
backtracker, the tree and, for a one-pass pattern, the scan plan, forced under RAW and a Latin-1
table, each held to the simulation under the same encoding on inputs with bytes from 0x80 up,
and to the UTF-8 simulation on ASCII ones; and `aHighByteIsACharacterUnderEveryEngineOnlyInASingleByteEncoding`,
which fails for an engine lowered for UTF-8 whatever its encoding says. `compileForcing` refuses
a null engine, as it refuses a null encoding; `TestEncodingSeam` holds both, and the refusals
under an encoding.

**Not done: the `Route`.** It changes what `ByteMatcher`'s constructor reads and what `engine()`
reports, the constructor being on every matcher's path, so it waits with the hot steps (S10 to
S14), on the owner's word. C9 stays open: `engine()` still reports the engine that guarantees an
answer, and the differential test above asserts the results, not `engine()`, for that reason.

**S9.** The machinery is in five packages by role, as §5.2: `syntax`, `chars`, `plan`, `nfa` and
`tree`. Three deviations from §5.2's table:

- **`internal` keeps what every engine says alike**: `Search` (the constants above) and the
  `StepBudget` the tree and the unbounded backtracker share. It uses none of the five.
- **The assertion kinds are `chars.AssertionKind`**, no longer `Hir.Kind`: the evaluator, in
  `chars`, reads them, and `chars` may not use `syntax`. The evaluator is `chars.Assertions`
  (`holds`, `examinesEnd`), out of `Words`, which keeps the word characters and `atBoundary`.
- **`TestMethodSizes` moved to `tree`**, beside the class it reads; `TestUtf8Conformance` to
  `chars`. No other test moved.

`NodeTree` (1,299 lines) is three files: `NodeTree` (285: `Compiled`, `Machine`, `Ctx`, `Bailout`
and the `Node` base), `TreeCompiler` (226, cold) and `Nodes` (861, the fifteen nodes and
`LOOP_DEPTH_LIMIT`). The javadoc links that crossed engines (`PikeVm#hitEnd`,
`PlanRunner#NO_MATCH`, `StepBudget`'s to the two engines) were reworded, so no package names
another even in a comment. What became public to cross a package: `Backrefs` (with `compare` and
`TRUNCATED`), `StepBudget` and its three methods, `UnicodeClasses` (`byName`, `isPosixName`),
`CharClass`'s constructor, `Hir.CharClass.of` and `Assertions`' two methods; and, from private to
package-private by the split, `Nodes.Loop.body`, `Nodes.Ques.body` and `Nodes.Accept`'s
constructor, which `TreeCompiler` sets and calls. The machinery is not API either way (K5).

**Held by a test.** `TestInternalLayers` reads the module's class files and fails on any
reference from a package to one beside or above it: `chars` and `internal` at the bottom, then
`syntax`, then the three engines; and on any class of the machinery that names `BytePattern` or
`ByteMatcher`, which hold every engine and would be a way round the tiers. It reads the constant
pool itself, as the engine's `ClassReferences` does, because the engine's test classes are out of
this module's reach; a class built in the test holds that a string literal spelling a class is
not a reference and a field's type is. What each package uses of the public package is said in
its `package-info`, and not tested.

**Bytecode compared, not assumed.** HEAD's module and this one were each compiled and every
method's instructions compared, with the renames above and package names normalised: 816 methods
are identical, and four more differ only in `javap`'s column padding; the hot ones among them (`Machine.search`, `cannotStartAt`, `PikeVm`'s and the
backtrackers' loops, every node's `match`). The rest differ only as intended: `BytePattern`'s
compile paths, and switch tables whose synthetic names carry the new package. `TestMethodSizes`
passes unchanged. The `PrintInlining` diff on the tree and Pike rows that the S9 row asks for is
not run: it waits for the owner's word, as every probe does. The probe scripts kept in
`/home/dev1/bin` are pinned to earlier commits and to the checkout's old path, so that diff needs
a script of its own naming `internal.tree.NodeTree$Machine` and `internal.nfa.PikeVm`.

**Review.** An independent review found no behaviour or bytecode change; it confirmed the fold
path by path, the constants inlined, the hot methods identical and the layering as built. It
found, and these were fixed: fourteen imports the split left unused (Checkstyle has no rule for
them); the encoding test, whose inputs were ASCII alone and so could not tell a single-byte
lowering from UTF-8's, and which left the scan plan out; the string-literal case of the layering
test, which passed on a class with no string at all; the facade, which no test kept the
machinery from; `compileForcing(null, ...)`, which had become the normal compile rather than a
refusal; untrue counts and an untrue member in this section; "violations" left in `analyse`,
`Analysis` and `PlanCompiler`; `Ambiguity` missing from the public package's shared vocabulary;
`compile`'s doc still saying only UTF-8 is lowered; a history note in `Search`'s doc; and
`Assertions`' alignment and missing parameter docs.

### 6.7 S7, built (2026-12-21)

**The packages.** The module's 38 root classes are in six packages, as §5.3 but for where three
classes sit, and every reference between them points down: `function` and `doc` at the bottom,
then `locate`, `run`, `preview`, and the elements and wiring on top. The deviations, each to
keep the order acyclic:

- **The parser factory, its pool and `CompiledProjects` are in `run`, not `doc`.** The factory
  makes a `ShapeshifterReader`, and the reader holds the `CompiledProjects`; in `doc` they made
  `doc` ⇄ `run`. `doc` keeps the store, the serialiser, `StroomFunctionLibrary` and
  `StroomFormats`, and uses nothing else of the module.
- **`ShapeshifterServices` and `ShapeshifterConfig` are in `run`, not `pipeline`.** The preview
  makes its runs' services as the elements do, and `pipeline` installs the preview's resource,
  so in `pipeline` they made `pipeline` ⇄ `preview`. The configuration's one setting is the
  run's spill limit, which the services read. `AppConfig`, the generated `ConfigProvidersModule`
  (regenerating it writes the same lines) and `TestConfigMapper` import it from there.
- **`StroomFunctionLibrary` stays in `doc`**, and the function modules name it only as code in
  their docs: `function` uses nothing of the module.

`TestPipelineLayers` holds the order, as `TestEngineLayers` holds the engine's: it reads the
module's class files, gives each package a tier, and fails on a reference beside or above, or a
package with no tier. It reads the constant pool itself, as `TestInternalLayers` does, the
engine's `ClassReferences` being out of this module's reach. Doc links that would have been the
only upward edges (`StroomFormats` and `UploadedSamples` to `ShapeshifterModule`,
`ElementServices` to `ShapeshifterServices`) were reworded. Each new package has a
`package-info`. A reference that is only a compile-time constant, which javac copies in, leaves
nothing in the constant pool and is not seen; none crosses upward today.

What became public to cross a package: the classes the elements, the preview and the run use of
the packages below them (`PipelineRun` with `Outcome`, `NotRun` and `copied`, its `into` and
`refusedBinary` staying in `run`; `FilterRun` with its constructor, `input`, `finish`, `abandon`
and `PIPE_CAPACITY`, which moved to it from `ShapeshifterFilter`, whose pipe it sizes;
`CopyPlace` with `ALONE` and `in`; `EventImage`'s constructors; `InputLocations` with `Lines`,
`Position`, `bound`, `currentPosition` and `positionOf`; `LineIndex` with `of`, `reading` and
`SPACING`; `AskedLocator` with `attach` and `detach`; `LiveLocator` with `at`; `ElementServices`'
constructor and `put`; and the store's, pool's and resource's implementations for the modules
that bind them); and, for tests in another package, `ShapeshifterReader.choose` with `Chosen`,
and `LineIndex.heldBytes`.
Tests moved with their class; `TestStreamingMemory` went to `locate` and its surrogate-pair case
to `TestShapeshifterReader`, with the line index's memory test, which drives the reader's run;
`TestRunLocations` folded into `TestLineIndex`; `TestShapeshifterFormats` went to `preview`.

**One launcher.** `run.PipelineRun` is the one place a run over a copy of the input is made:
copy, then run or say why not (the compile's warnings, the copy's messages, then the reason),
then close and the copy's closing messages, in that order (`copied`); and the reader's run over
a line index into a SAX or character sink (`into`). `ShapeshifterReader.runInto` and
`parseLive` and `PreviewRun.streamed` use it; the binary-format refusal is written once
(`refusedBinary`), for the reader and the filter. The four tests that pin the order of
`runInto`'s messages pass unchanged, and `TestPipelineRun` holds `copied`'s two paths and the
refusal. One order did change: the reader writes the empty document before it reports a binary
refusal, as the filter always did. A handler that will not take the document still fails the
parse with its `SAXException`, as at HEAD. The reader's `OutputErrorHandler` and `EXCERPT_LENGTH`,
never used, are deleted.
`FilterRun` still runs through `reader.runInto`, which `TestFilterRun` overrides to make a run
fail, so C8's `FilterRun` edge stands.

**One document.** `ConfiguredDocument` holds what the parser and the filter shared, about 75
lines each: the document and its references, the name pattern, the injected code, the pool item
and borrowing it, the check of the text targets, and the services for a run. The
`@PipelineProperty` setters stay on each element, delegating. The parser is 176 lines, from 254;
the filter 314, from 382. **One fix came with it**: the parser gave its pool item back without
forgetting it, so a stream whose document had gone since the last gave the last stream's item
back a second time; the filter forgot it, and `giveBack` now does for both.
`TestConfiguredDocument` holds that, the replay of a compile's errors, and stepping's edit kept
out of the pool.

**The editor service.** `ShapeshifterResourceImpl` keeps fetch, update and create, and passes
the editor's calls to `ShapeshifterEditorService` (validate, pattern info, explode, preview,
forget a sample, the library, encodings, formats, functions and print). It is 141 lines, from
304. `TestShapeshifterResourceEndpoints` is `TestShapeshifterEditorService`, and
`TestShapeshifterResourceImpl` holds the resource's own part: the uuid check on update, and every
editor call passed on unchanged.

**The functions, listed once.** `function.StroomFunctions` lists the 57 functions by what each
needs: nothing (23), the pipeline (30), reference data or the network (4), and `all()`.
`ShapeshifterFunctionModule` binds `all()`; the tests that named the three groups read the same
lists. **`Holders` has a typed accessor for every service** a function asks for (`metaHolder`,
`feedProperties`, `referenceData`, `httpClients`, `runLocations` and the rest), and the 26
`context.service(X.class)` calls in the function classes are gone.

**`RunLocations` is an interface**, in `function`, which `LineIndex` implements: the run hands
its line index to the functions as itself, and the wrapper class is gone.

**`LineIndex` in three.** `LineIndex` (606 lines, from 938) keeps the index; `LineCounts` holds
`Count`, `step` and the counting strategies together, as the S7 row asks, `step` running per
input byte; `LineTaps` the stream taps. Compiled before and after, `step` and the strategies'
methods differ only in their owner's name, and the taps only in reaching the index through a
field rather than an outer `this`.

**Not true: `ProjectNotes` walks four `graph` node types** (C8). It already reads
`CompiledProject`'s `readerNotes()`, `wholeNodes()` and `keptRecords()`, and is unchanged.

**The build file.** Each dependency says why it is there. `swagger.annotations` and `ws.rs.api`
are removed: the module names neither, and compiles without both. `explorer-api` (the store is a
`DocumentStore`, an explorer action handler), `restygwt` (the shared resource interface is a
`DirectRestService`) and Saxon (`ProcessException` is an `UncheckedXPathException`) each fail
the compile without them, and now say so.

**Left alone.** `ShapeshifterFunctionModule` makes each of the 57 functions once, at injection,
to bind its class from the one list; that is cold, and a second list of classes is what C22 was.

**Review.** An independent review found no behaviour change in the launcher, the editor service,
the line index or the functions, and found, all fixed: the reader's binary refusal turning a
handler's `SAXException` into a reported FATAL; the pool-item fix above, undisclosed; the
layering test's string-literal case, which could not fail; no test of the resource, the document
or the launcher; an untrue public list and an untrue module named in this section, and §5.3's
table not saying where the deviations put things; an unused import; names left from the three
groups and the resource; a header year; and docs missing on members made public.

**Verified.** The functional gate: the pipeline, engine, regex, xmlbench, config and format
modules' tests, `formatSeam`, and Checkstyle on the pipeline. The modules outside that import
the moved classes (`stroom-app`'s tests and `stroom-config`) were not compiled: the
shared Gradle cache has Lucene 10.5.1 and 10.6.0 but not the 10.5.2 `stroom-index-lucene` asks
for, so no build that reaches them resolves offline. Their changes are import lines alone, each
naming a public class at its new address. The DS3 head-to-head row waits for the owner's word.

### 6.8 S8's cold half, with Q5, built (2026-12-21)

Ruled 2026-12-21: the cold half alone, with the seam renamed by Q5 to `stroom.shapeshifter.format.api`.

**The seam's name.** The seam is `stroom.shapeshifter.format.api`, still in the engine's module,
beside the format modules' `format.json`, `format.xml` and `format.parquet`. Its classes and
tests moved whole; every import, the `formatSeam` task's filter and the author guide
(`docs/writing-a-reader.md`) name it. `TestEngineLayers` holds it as the tier `format` was,
though it lies outside the engine's packages: it walks the seam's classes with the engine's, and
`theSeamIsATierThoughItLiesOutsideTheEnginesPackages` holds that the seam may not use the run and
`value` may not use the seam. `TestFormatSeam` is unchanged but for the name.

**What the readers share**, now in the seam:

- **`Picks`**, the picks unpacked once, by pick: the routes, the fields (`RecordFields.of`),
  and whether a record is given its image, copied, or keeps its children's order, with
  `anyImage` and `anyCopy`. `JsonReader` and `XmlReader` make one, and `JsonRecords` and
  `XmlRecords` take its arrays into their own final fields, so that what is read per record is
  read as before, with no indirection added. `XmlRecords` takes 10 arguments, from 13. XML's own
  part, the routes as XML reads them and the pick each walks, stays in `XmlReader`.
- **`TextInput.records`**, the opening JSON and XML shared word for word: a stream over memory
  whose text is UTF-8 read where it lies, any other read forward as `TextInput`, a stream past
  its start answered unreadable.
- **`RecordReader.MAX_DEPTH`**, the one bound, which Jackson's factory and Woodstox's take.
- **`Verbatim.endTag()`**, the end tag both readings passed.

**`XmlRecords` in three, cold half.** The namespace bookkeeping (the bindings declared by level,
and those in scope for a record kept) is `RecordingReader`'s, which is the only thing that uses
it: `declared(level)` and `begin(entered)`. What XML that cannot be read is said as and where it
is placed is `XmlPlaces` (the wording, Woodstox's place taken off, a fault's byte, and whether
it ran out between documents). `XmlRecords` is 1,033 lines, from 1,106.

**Not done, and why.** The row's own constraint: `XmlValues.value` is the recursive hot builder,
and without the benchmark its move is not made; `value`, `gather`, `repeated` and `holdsText`
stay in `XmlRecords`. The passing tail is shared only as far as `Verbatim.endTag()`: `closed()`
reads and writes `skipped` and `entered`, which the token loop moves on every element, and
sharing it would put those counters behind a field of another object, a per-token cost the
benchmark would have to clear. Parquet's reader does not use `Picks`: it reads projections,
names and whether a record is group 0, none of which `Picks` holds, and it has no open step to
share.

**Reviewed.** An independent review found no behaviour change and no hot-path cost; it found
this record's count and method list short (corrected below), a doc comment orphaned by the move,
a misleading comment, the `picks` name clash, an end-tag test asserting less than it said, and
the test gaps closed below. All were fixed.

**Bytecode compared, not assumed.** HEAD's JSON and XML readers were compiled against today's
engine and every method's instructions compared, the constant pool's numbering aside.
`JsonRecords` differs only in its constructor and its static initialiser. In `XmlRecords`,
`seek`, `element`, `value`, `pass` and `closed` are identical. What differs: `within`,
`record` and `whole` only in the recording calls (`recording.declared(entered)`,
`recording.begin(entered)`, run only where a reading records); `open` in testing the new
`copying` field rather than looping over `copies`, once a reading; `next`, `makeImage`,
`notUtf8`, `ranOut`, `unreadable` and `cutShort` only in calling `XmlPlaces` for their words;
and the constructor. `RecordingReader`'s event methods are identical. The object's fields
changed too, which bytecode does not show: `XmlRecords` gains `boolean copying` and loses the
`String[][] declared` it kept for the recording, and the `int[]` of the pick each walked route
is, `picks`, is named `walked`, as `XmlReader` names it. Cold in effect, and for the deferred
benchmark to confirm.

**Tests.** `TestPicks`; `TestTextInput` gains the opening's three ways and a stream past its
start; `TestVerbatim` the end tag, written after a start; `TestXmlPlaces` the wording, the
placing and running out between documents; `TestRecordingReader` the bindings a record is kept
with, the innermost of a prefix winning and the record's own declaration its own.
`TestEngineLayers` now walks every class of the engine's module, so that a class beside the
seam or below it, which no tier names, is caught; `TestFormatSeam` refuses a format module
whose package would be the seam's. The readers' own
tests name `RecordReader.MAX_DEPTH`. `JsonParseBenchmark`, `XmlParseBenchmark` and
`ParquetReadBenchmark` wait for the owner's word.

### 6.9 §3 kept as the component guide (2026-12-21)

The last of the cold component work. §3 was checked name by name against the code after S1 to
S8: every class it names exists, but `Words.assertionHolds`, which S9 made `Assertions.holds`.
The compile movements name the classes S5 left unnamed (`InputStreams`, `Functions`,
`CaptureCompiler`, `FieldReads`, `Projections`, `ReaderNotes`), and a table, **Where things
live**, gives each module's packages from the bottom up, the engine's by the tiers
`TestEngineLayers` holds. §3 is to be kept true as later steps move things; S15 renames model
classes it names (`OutputNode`), and changes it with them.

Reviewed independently: every name was found where §3 puts it, and the tier table matches
`TestEngineLayers`; nine descriptions were short or wrong and are corrected (`InputStreams` is a
late refusal, not an analysis; one record level per apply; the engine picked at compile, not by
`ByteMatcher`; the step-budget fallback; possessive and `\G` as fancy; what `Run` and `Body`
each build; the refusals before emission; the factory and `PipelineRun` in the Stroom flow;
`source` and `all` matches), and the table gains `xmlbench`, the shared DTOs and the editor.

### 6.10 S15's first commit: the wire and the model, built (2026-12-21)

Ruled 2026-12-21 (Q7, Q8): kebab keys everywhere, a `read` instruction beside `call`, and S15
in two commits, of which this is the first. The fixtures, the editor and the docs move once.

**The wire.**

- **`conditions` beside `match`** (Q6). A template's `conditions` are a key of the template, as
  the model always had them; a match is a name or a single-key object with no exception, and
  one written with `conditions` inside it is refused as any two-key match is.
  `MatchJson.readConditions`/`writeConditions` read and write them, `ProjectJson` puts them
  after the match. A match written by name stays a name.
- **Kebab keys** (Q7): the 27 snake keys (`on-no-match`, `buffer-size`, `var-id`,
  `case-insensitive`, `match-limits` and the rest) in every reader, writer, fixture, xmlbench
  configuration, story, doc example, message and comment. Instruction and function names
  stand, `EngineFunction`'s camel-case names among them. The historical designs are not
  migrated.
- **`read`** (Q8): `{"read": {"format", "select", "options", "encoding", "name"}}` reads bytes
  with a format and binds its events; `call` is `{"function", "select", "name"}` and calls
  functions alone, so an `options` or `encoding` on a call is an unknown field, refused by the
  wire. A name is still a format's or a function's, never both (`FormatRegistry` refuses the
  clash, now worded "a format is read and a function called"), and each instruction says
  which the other one is: a call of a format is refused as "a format is read, with read, not
  called", a read of a function as "a function is called, with call, not read", a read of no
  format as "no format this build has", and an unknown function is `Unknown function`, the
  formats no longer named in it. The compiler's messages for a read say "reads with json", "in
  utf-16le"; an arity refusal says "but is given N". `Reads` no longer needs the format
  registry to tell a reader's call from a function's: a read is one.

**The model.** `OutputNode` is `Instruction` and `EngineVars` is `EngineFunction` (new files,
the old deleted, every use renamed, `outputNodes` with them); `RegexFlags` is a top-level record
in `config`, no longer nested in `Template`. `Instruction.Read` is a `Transform`, so a body and
a let hold it as they hold a call, and a let refuses it as it refused a reader's call.

**The editor.** `read` is a kind of its own in the add menu and on the cards: the form's
fields are Format, Name and What it reads, and the format's own form (its options) shows under
it, as it showed under a call naming a format. `call` asks for a function and names only
functions in its help. A read in an encoding is edited as its wire form, as a call in one was.
`Modes`, `ReadForms`, `Templates.readExperiment`, the cost notes and every `tryRead` path take
a `Read`; `Modes` no longer needs the formats to know a reader. A let still offers no read.
The workbench stories drive the `read` card. Two stories whose premise was a function named in
a format's place were remade: a format this Stroom does not have offers nothing to try
(`AnUnknownFormatHasNothingToTry`), and another format named takes the first one's options off
(`AnotherFormatNamedTakesTheOptionsOff`).

**Migrated by script, then checked by hand.** 154 format calls became reads and 22
`conditions` moved out of their match, in 87 files, by a script that walks the JSON string-aware
in `.json`, Markdown, Python and Java (plain and escaped); the format names it knew included the
tests' own (`kv`, `lines`, `seeking`, `told`, a `FORMAT` placeholder and others). Java tests
that build their JSON from pieces (helpers taking a match, a `conditions` suffix or a reader's
`function`) were rewritten by hand, as were two stories: one whose replacement the script had
moved across a string boundary, and one whose fixture was made by replacing `"function": "json"`,
which no longer occurred, so that it silently served the plain project (found by the review).
`TestReaderCalls` gained a `read` builder beside `call`. `xslt-scenarios.py` takes `conditions` as a template's. The demos zip (`shapeshifter-
demos.zip`, Q13 of design 57 not yet built) had kept its snake keys through Q7: its 72
projects are migrated (5,238 keys) and the zip rebuilt in its entries' order. Only
configurations moved: no fixture's input or expected output changed. The story fixture's
digest (`TestStoryFixtureCopy`) moved with the key spelling and is updated; the copy the
stories hold was migrated with it.

**Tests.** `TestMatchJson`: conditions read and written beside the match through
`ProjectJson`, refused inside it, a template with no match. `TestReaderCalls`: a read of no
format or of a function, a call of a format or of no function, each refused saying which; a
call's `options` and `encoding` refused by the wire. `TestInstructions`: a let refuses a read,
and the let's kinds are the transforms but `read`. `TestInstructionEditController`,
`ModesTest`, `TestReadForms`, `TestTemplates` and `TestInstructionCards` on `Read`. Expected
messages throughout follow the new wording.

**Reviewed.** An independent review found the story fixture above, the wire's messages for a
read's options still saying "call" (now "A read's options ...", "read option"), nom's own
combinator names kebab-cased in the regex module's historical design (reverted), two
`on_no_match` left in `Instruction`'s javadoc, `ReaderNotes` still threaded the `Reads` it had
used only to tell a reader's call (the parameter dropped), and comments, javadoc and names that
still spoke of calling a format (reworded; `Reads.calls` is `readsIn`). All were fixed. It
found no behaviour defect in the engine, the wire or the editor, and the migrated JSON clean.

**Gate.** Every shapeshifter module's tests (config, engine, pipeline, the three formats,
xmlbench, regex), `formatSeam`, Checkstyle on each, `stroom-core-client`'s tests and Checkstyle,
the workbench's compile and Checkstyle, the GWT compile, and the Shapeshifter workbench stories
in the browser (352, with the runner's self-test). `TestDocs` runs every doc example, migrated.
`stroom-app`'s tests cannot compile offline here; the three it holds that name Shapeshifter
call only functions and were read by eye.

### 6.11 S15's second commit: the internal tidies, built (2026-12-21)

Ruled 2026-12-21 (Q8): the holders' refused conversions all throw (C27); the sinks' namespace
helpers are confirmed on the element-heavy row with the evening measurements. No wire, fixture
or output changes.

- **C29, `OutputJson` split by family.** `InstructionJson` reads the tag and hands the body to
  the family that has the kind; each family reads and writes its own kinds together and answers
  null for another's: `FlowJson` (branches, loops, dispatch, `variable`, with their branches,
  cases, sorts, parameters and the apply directive), `ContentJson` (what writes to the output),
  `InvokeJson` (`call`, `read` and a read's options), `TextJson` (the string and date
  transforms), `NumberJson` (the numeric ones), `MutationJson` (the collection changes and their
  target). Bodies moved unchanged, with each kind's fields checked first as before. The longest
  function is now `TextJson.read`, 111 lines, where the two were 254 and 230. The completeness C29
  asked for is held where it was, by the engine's `TestEveryVariant`, which round-trips one of
  every permitted variant: the client compiles the module at source level 17, which has no
  switch over a sealed type to hold it at compile time. The unknown kind says
  `Unknown instruction: x`. `ProjectJson.readOutput`/`writeOutput` are
  `readInstruction`/`writeInstruction`, the editor's six callers with them.
- **C27, `TypedValue`'s two families.** The header states them: scalars answer every
  conversion, null where they have no such reading; holders (a stream, a reader's events, a
  collection) refuse every conversion by throwing. A stream and a collection answered null for a
  number, an integer and a truth, and now throw `HolderRefused`, worded alike through one
  `noForm` ("A list has no number form; read an entry"); events keep `EventsRefused`. The
  compile refuses a *declared* holder read as a scalar, but one reached through data, a
  collection's entry, a loop's item or a reader's member, is seen only as it runs, so `Run` says
  `HolderRefused` as FATAL ("Reading a value: ...") and ends, as it does `EventsRefused`, and a
  function handed one ends the run the same way. Before this a holder read as text escaped the
  run as a bare `IllegalStateException`, and one read as a number passed on as absent; both are
  now the run's last word. `Comparisons.cast` keeps its own refusal, which says what a cast is.
  The header's "no switch over the hierarchy remains" is gone: what is done *with* a variant
  tests for it where it is done.
- **C36, XML's shape on `Map`.** `TypedValue.Map` says why an element is a map (one value
  model for every reader), how its members are named (`ElementMembers`), what `markElement`
  and `cameNext` keep and who reads them, and that what a map cannot hold is `Verbatim`'s.
- **C20, the sinks' namespace helpers.** `output.Bindings` holds what `XmlByteSink` and
  `SaxEventSink` duplicated, over the flat pairs both elements hold: `append`, `declaredIn`,
  `always`, `fixedHere` (XTDE0430's test) and the `rebinding` refusal, and the one `XML_NS`.
  Each sink keeps its own walk up its open elements and its `current`, which differ only by
  their element's type; the two `Element` classes stay apart, one made per element and one
  reused. The element-heavy row confirms it tonight.

**Tests.** `TestInstructionJson` (was `TestOutputJson`) adds the unknown kind, a family
answering nothing for another's kind or instruction, and a two-key instruction refused;
`TestBindings` holds the helpers; `TestCollectionValues` and `TestStream` hold every holder
refusing every conversion, the three collection kinds each.

**Reviewed.** An independent review compared all 51 kinds, read and write, against the
deleted `OutputJson` and found them identical, and `Bindings` identical to both sinks' code. It
found the defect C27 had first carried: the header said the compile refuses every holder read
as a scalar, and on that premise the refusal was a bare `IllegalStateException`, which escaped
`Shapeshifter.run` with no message where a nested list reached `add`, `round`, `sum` or a loop's
item (as text already did before this step). Fixed as above, with
`TestRun.aCollectionReachedThroughDataAndReadAsAScalarEndsTheRunWithAFatal`, which fails
without `Run`'s catch. Also fixed: the writer's fallback message back to "Unknown variant", a
stale "output node" in `TestEveryVariant`, the ledger's pinning tests and Q8 row, this
design's inventory row, and a doubled blank line. Left: design 58's audit record still names
`OutputJson` and `OutputNode`, as an audit of its date; the config module's own tests do not
round-trip every kind, which the engine's `TestEveryVariant` does.

**Gate.** Every shapeshifter module's tests and Checkstyle, `formatSeam`, `stroom-core-client`'s
tests and Checkstyle, the workbench's compile and Checkstyle, and the Shapeshifter workbench
stories in the browser (352, with the runner's self-test), which build the GWT bundle.

### 6.12 The deferred measurements, run (night of 2026-12-21)

Asked for by the owner ("run benchmarks all night"). Every step built so far is cold by design
and was gated by stage (1) alone; this is stages (2) and (3) for them, together, and the
element-heavy row S15's second commit waited on. Not run: S6's `Route` probe, because the
`Route` is not built. The results, the scripts and the two readers are in
`benchmarks/2026-12-22-design55-night/`.

**Method.** A detached worktree per commit outside the checkout, removed afterwards; JMH run
directly on cpus 4 to 15, each run waiting for a load under 0.7; the box otherwise idle (load
0.2 at the start). Each comparison interleaved, its order alternated round by round (rotated,
for three points), three rounds unless said. A reading is a sign held across rounds, not a
pooled mean: the fork spreads (each side's slowest fork mean against its fastest) were 1.02 to
1.24 on most rows, wider than most deltas below. Where one reading looked like a cost, it was run
again at more forks before being written down; two of three did not survive that.

**Stage (2), inlining.** `PrintInlining` (`-f 1 -wi 3 -i 2`) on `regex_lines`,
`ausearch_dispatch` and `win_sec` before S2 (`b6952b20b3`) and at T3 (`0b4c39d230`), compared
callee by callee with package names stripped and the known renames mapped (`inlining-diffs.txt`).
A control, the same commit twice, differs on 20 and 31 callees on the first two rows: a single
fork's verdicts depend on when each call site happened to warm. Across design 55 they differ on
10 and 30, within that. What is not noise is size, and no pinned method's size moved:
`dispatchLevel` 670, `streamLevel` 774, `laxMatch` 685, `match` 342, `searchingMatch` 308,
`processMatch` 196, `regexMatch` 177, `Body.body` 432, `Body.apply` 335, the same at both ends. The sizes that did move are cold: `Run.run` 311 to 342 (once a
run), `modeName` from `Body` to `Template`, the compiler's classes S5 split. Across S9
(`72e6e08d34` to `808d47e4c7`), the tree's rows differ on one or two callees of 51 to 67 and
Pike's on compile-time code only, with one finding: `Words` is no longer loaded when C2 compiles
`Assertions.holds`, since the evaluator left it, so a word-boundary site in these rows (which
have none) compiles as an uncommon trap; a pattern with `\b` loads the class and recompiles
once.

**Stage (3), timings.** B against A, positive is B faster; per-round deltas in brackets.

| Comparison | Rows | Reading |
|---|---|---|
| The engine's run rows, before S2 against T3 (5 forks, 3 rounds) | all 15 | Every row within ±2%. Held in sign across rounds: `win_sec` +1.1% (+1.7, +0.5, +1.2); `avro_users` −1.5% (−0.7, −1.3, −2.4); `ausearch_dispatch` −0.8% (−0.6, −1.4, −0.6). `element_storm`, the element-heavy row Q8's sinks waited on, +0.7% (−1.4, +1.0, +2.7): neutral. |
| The engine's compile rows, the same | all 15 | Within ±3%. Held in sign: `json_native` +3.0%, `avro_users` +2.8%, `element_storm` −2.1%, `log_sessions` −2.5%. Compile is once a stream. |
| S7: the DS3 head-to-head, `808d47e4c7` against `400f3d9db6` (2 forks, 3 rounds) | 24 | Shapeshifter's rows −1.3% to +0.0% with mixed rounds but `021_trimmed_values` −2.9% (−3.4, −3.5, −1.6). DS3's own rows, which S7 does not reach, moved −3.8% to +3.2%: the envelope. Neutral. |
| S8: JSON, `400f3d9db6` against `1916949364`, a million records | 5 | At 2 forks, `shapeshifterBytes` (the regex path, which S8 touched only by renaming imports) read −8.0% in all three rounds. Rerun at 5 forks with T3 as a third point: +1.4% (−0.5, +4.1, +0.6), and T3 +0.3% against S7. The row is bimodal (fork means about 1,190 or 1,300 ms) and the first run's few forks fell unevenly. Neutral; Jackson's control moved −11.5% to +8.5% a round. |
| S8: XML, the same | 5, then 3 | `shapeshifterNativeBytes`, the native XML reader S8 split, −2.3% (−0.9, −3.8, −2.2) at 2 forks and −2.0% (−3.7, −0.4) at 5: five rounds of five slower, fork spreads 1.04 to 1.13, Woodstox's control +0.2% at 5 forks. `shapeshifterBytes` −2.1% at 2 forks, +0.7% at 5: noise. `shapeshifterNativeString` +2.7%, mixed. Settled the next morning at 10 forks, on the owner's word: `shapeshifterNativeBytes` **+1.3%** (+1.7, +1.0), Woodstox −0.7%. The first fork of every run, either side, read about 2,650 ms against about 2,200 for the rest; at two to five forks a run, where that fork fell decided the sign. Neutral. |
| S8: Parquet, the same | 2 | `held` −0.8%, `onDisk` +3.5% (one round +12.2%, spread 1.29). Neutral; Parquet does not use `Picks`. |
| S9: the tree and Pike, `72e6e08d34` against `808d47e4c7` (5 forks, 3 rounds) | 16 | The tree within −1.2% to +2.3%, mixed. Pike's `FILENAME_HIT` −3.2% in all three rounds with spreads of 1.01 to 1.04: rerun at 10 forks, −0.3%. `KV_MISS` −2.4%, at 10 forks +0.3%. `BOUNDED_MISS` +2.3%, at 10 forks +3.4% (+4.1, +2.8): faster. Neutral or better. |

**What this settles.** S2 to S5, S7, S9, S6's cold half and S15 cost nothing these rows can see,
and Q8's namespace helpers are confirmed on `element_storm`. Design 55's cold steps together
read neutral on the engine's run rows, and §6.2's sizes hold. S8's one reading that looked like
a cost, the native XML reader's row slower in five rounds of five, was settled at 10 forks as
noise (+1.3% to S8), as its code said it should be: per element, S8 left `seek`, `element`,
`value`, `pass` and `closed` byte-identical, and the recording calls it changed run only where a
reading copies, which this row's project (`xml-parse-native.project.json`) does not. Three
3-round readings of a cost were made this night and none survived more forks; the lesson is
recorded with the box's notes. S8's hot half (`XmlValues.value`, the passing counters) is still
unbuilt, and wants its own benchmark when it is.

### 6.13 S10, built (2026-12-22)

**What moved.** `Run` builds the run: the `VarRegistry`, then the `Level` (given the encoding),
then the `Body` (given the registry and the level), then tells the level its body
(`Level.runsBodiesWith`, which refuses a second). `Body` no longer builds the level with `this`
escaping, and `Body.level()` is gone. `Level.encoding` is final: `dispatch`, `stream` and
`offer` and their inner `dispatchLevel`, `streamLevel` and `offerLevel` no longer take it, nor
store it on each entry. Every caller passed the run's own (two in `Run`, eight in `Body`, all
`Run.encoding` or `Body`'s copy of it, which nothing reassigns). `InputWindow` holds `placed`,
given by its opener (`open` and `watched` the root's, `true`; `handed` the caller's, the same
`placed(op.locatable(), stream) == 0` the level was handed); `place()` is the live region's
input offset or `UNLOCATABLE`, and replaces eleven ternaries in `streamLevel`, `laxStream` and
the too-large message; `placed` leaves `stream`, `streamLevel`, `laxStream` and the message's
method. Two of the eleven were `offsetOf(start)`, which at those sites, before anything in the
pass consumes or refills, is `consumed()`: `offsetOf` is gone. The end deciding a pass
(`refilled`) is one method for the strict and lax loops: refilled to be judged again, the pass
standing at the input's end, or FATAL. In the strict loop the refill now comes before
`nothing.drop()`, which touches only the pass's own notes. `ConditionEvaluator`, `VarRegistry`
and `Frames` are package-private, members too; `TestCompareSpine`'s one absence test is
`exec.TestConditionEvaluator`.

**Stage (1).** Every method's bytecode compared, HEAD against the change (the script is
`/home/dev1/bin/method-sizes.sh`): nothing grew on the run path. `streamLevel` 773 to 673,
`laxStream` 295 to 251, `dispatchLevel` 669 to 663, `offerLevel` 894 to 888, `dispatch`,
`stream` and `offer` two to four bytes smaller, `Body.apply` 334 to 330 (pinned at 335),
`applyStream` 355 to 343, `applyRecords` 1,080 to 1,064, `applyHanded` 197 to 193.
`InputWindow.place()` is 17 bytes, under `MaxInlineSize`. The constructors of `Run` (138 to
183) and `InputWindow` grew, once a run. `TestMethodSizes` passes unchanged.

**Stage (2), on the owner's word.** `PrintInlining` (`-f 1 -wi 3 -i 2`) on `regex_lines`,
`ausearch_dispatch` and `win_sec`, HEAD against the change, with HEAD run twice as the control
(`/home/dev1/bin/s10-probe.sh`, read with `inl-diff.py`). The hot methods' verdicts are
unchanged: `streamLevel` and `dispatchLevel` compiled on their own as before, `Body.body` and
`Level.match` not among the differences at all. `place()` inlines at every call. One verdict is
new: `InputWindow.canGrow` is no longer inlined (low call-site frequency), since it is now read in
`refilled`, which runs only when the window's end decides a pass. The rest is sizes, the changed
methods', and differences within the control's (15, 32 and 100 callees on the three rows).

**Stage (3), on the owner's word.** Run with S11(a)'s (§6.14), 2026-12-22, every workload's run
row, S10's parent 25e2f96b68, S10 and S11(a) rotated over three rounds, five forks each
(`design/benchmarks/2026-12-22-s10-s11a-run/`). S10 against its parent: every row within ±1.6%
but `ausearch`, −3.4%, its rounds −3.1%, −6.0% and −1.2% and its spread the run's widest (1.37):
noise. Neutral.

**Tests.** `TestInputWindow` (the root's window placed with its mark counted, a watched one, a
stream handed on unplaced however much is consumed, a stream root's input handed on whole
placed from its start, the place across a refill); `TestRun.aLevelRunsItsBodiesWithTheOneBodyItIsTold`.
The two wordings of the too-large FATAL, the root's and a stream handed on's, were already
pinned (`TestBufferSize`, `TestStreamDispatch`) and pass unchanged.

**Reviewed.** An independent review found no behaviour change and no hot-path cost, having
checked each replaced ternary at its place in the loop, the refill's new order, each window's
`placed` against its caller's old argument, and that every old caller passed the run's
encoding. It found a test's doc comment spliced onto the new test, this design's account of a
run and C8 still describing the old construction, the ternaries miscounted (eleven, not nine),
the refusal's message printing the body's identity, the moved test's qualified names, and a
signature's indentation left by the removed `public`. All were fixed.

**Gate.** Every Shapeshifter module's tests and Checkstyle (config, engine, regex, pipeline, the
three formats, xmlbench) and `formatSeam`.

### 6.14 S11(a), built (2026-12-22)

**What moved.** Out of `Level`, into two classes in `exec`, one each a run, built by `Run` and
handed to the level. `LevelReport` says what a level says (D34): `skipped`, and at a level's end
`levelEnded`, `streamEnded` and `recordsEnded` (`report`, `reportStream` and `reportRecords`
renamed), with `reportMinimums`, `unmatched`, `preview`, `PREVIEW` and `hasContent`, which
`Body` also calls. `FrameTrace` keeps the frame tree the instrument sees (design 18 §7): the
per-depth arrays and frame numbering, `enterLevel`, `openFrame`, `contentOffset`, `attempted`,
the current frame (`currentFrame`, `runIn`), and the match told to the instrument. That was two
identical blocks, in `runBody` and `runRecord` (part of C17), and is now one,
`FrameTrace.matched`, each caller passing its own length and content offset as before.
`anyLevel`'s write into the locatable array is `FrameTrace.unlocated`. `MessageLog` asks the
trace for the open frame. Method bodies moved byte for byte; `Level.placeIn` became
package-private for the trace. `Level` is 2,192 lines, from 2,485. `Level` and the trace each
derive `attempts` from one instrument, which `Run` hands both: an attempt's timing starts in the
level and stops in the trace, and the level's field says so.

**Stage (1).** Every moved method is its old size. Each call through a new field costs three
bytes: `dispatchLevel` 663 to 675, `streamLevel` 673 to 685, `offerLevel` 888 to 897,
`laxMatch`, `laxSearch`, `laxLevel`, `takeLax` and `processMatch` three each, `anyLevel` and
`classify` six or seven. `runBody` 361 to 317 and `runRecord` 396 to 352. `runBody` is now
under `FreqInlineSize` (325), so C2 may inline it into `processMatch` and on into the strict
and stream loops: the one change of compiled shape this step can make, for better or worse, and
what stage (2) is to look for, with `FrameTrace.matched`, `attempted`, `openFrame`,
`contentOffset` and `enterLevel` inlined as hot and the instrument's calls in them still
monomorphic. `TestMethodSizes` passes unchanged.

**Stage (2), on the owner's word.** `PrintInlining` as for S10 (`/home/dev1/bin/s11a-probe.sh`,
HEAD bfb86b334c against the change, HEAD twice as the control; 13, 43 and 80 callees differ in
the control on `regex_lines`, `ausearch_dispatch` and `win_sec`). `runBody`'s verdict flipped on
all three rows, as stage (1) foresaw: from "hot method too big" to inlined into `processMatch`.
`processMatch`, so grown, is in turn no longer always inlined into `dispatchLevel` ("already
compiled into a big method" at some sites, inlined at others). One call per match remains
either way, now into `processMatch` with the body's launch inside it, where it was into
`runBody` from an inlined `processMatch`. `dispatchLevel` and `streamLevel` compile on their own
as before; `Body.body` and `Level.match` are not among the differences. `FrameTrace.matched`,
`attempted`, `openFrame`, `contentOffset`, `enterLevel`, `runIn` and `currentFrame` inline as hot
on every row; `LevelReport`'s methods inline where they ran or fail as too big where they ran
cold, as in `Level` before.

**Stage (3), on the owner's word.** With S10's (§6.13), 2026-12-22. Against S10, at three
rounds of five forks: `avro_users` −7.8% (rounds −12.1%, −8.1%, −3.3%), `json_in_log_line`
−4.4%, `xml_native` −3.5%, `ausearch` +4.2%, the other eleven rows within ±2.6%. Those four
rows again at ten forks, alternated: `avro_users` +3.1%, `json_in_log_line` +0.2%, `xml_native`
+2.4%, `ausearch` +2.2%. The three-round reading was the forks' modes (S10's `avro_users` had a
fork at 273 against a median near 387, spread 1.49), not the change, as S8's and S9's were
(§6.12). `PrintInlining` on `avro_users`, which the record path dominates and stage (2) had not
sampled, with a control (28 callees differ): `runRecord`'s verdict is unchanged; the
differences are stage (2)'s, `runBody` into `processMatch` and `processMatch` not always into
`dispatchLevel`, and the moved methods' names. Neutral: the change of compiled shape costs
nothing measurable, and `runBody` is left under 325.

**Tests.** `TestFrameTrace` (7: numbering and the document first, a frame's place at the root,
deeper and unlocated, the arrays grown with a shallow place kept, an attempt in its parent frame
and off the array, an instrument that asks for no attempts, a match told with and without its
content and groups). `TestLevelReport` (13: a skip from the cursor, its place and preview, both
gates; a minimum before the unmatched; a template not allowed; the unmatched from where it
begins, blank or gated; a stream read on to its end and its blank rest; records untaken said
once; a preview cut at 200; the ASCII blanks).

**Reviewed.** An independent review found no behaviour change, having compared every moved
method with its original, `matched` with both blocks it replaces, and the order of the frame
swap against `messages.about`. It found the split instrument state undocumented, the tests thin
(groups counted only, `streamEnded` and `recordsEnded` untested, no attempts-off case, every
preview from 0), stale comments in `Level` and `MessageLog`, this design's "no test constructs
`Level`", missing constructor docs and `@param`s, and parameters left at their old indentation.
All were fixed.

**Gate.** Every Shapeshifter module's tests and Checkstyle (config, engine, regex, pipeline, the
three formats, xmlbench) and `formatSeam`; the engine's again after the review's fixes (1,986
tests).

### 6.15 S11(b), built (2026-12-22)

**What moved.** Out of `Level`, into three classes in `exec`. `LaxLevel` is the lax strategy
(design 54 Q2): `laxLevel`, `laxStream`, `laxMatch`, `laxSearch` and `takeLax` as `dispatch`,
`stream`, `pass`, `search` and `take`, with `foundNothing`, `roundDecided`, `searchingMatch`,
`searches`, `matcherOf`, `FIRST_SPAN`, `NOT_SEARCHED` and `LaxPass`. `LaxPass` now carries what
no pass changes: the templates, which may be tried, the counts, the parent's match frame, the
output, the depth and the gate, made once a level as before, so `pass` takes nine arguments
where `laxMatch` took fifteen, and reads the six into locals as it starts. `RecordOffer` is the
records' strategy: `offerLevel` as `offer`, with `untaken`, `throughMode`, `fill`, `unreadable`,
`indexOf` and `inInput`. `Level.offer` keeps its frame bracket and hands the rest over;
`processRecord` and `runRecord` stay, for `Winner` (S11(c)) beside the byte twins. `TookNothing`,
which the strict loops and the lax pass share, is its own file. The `Level` services the two
strategies call (`match`, `ranOut`, `holds`, `candidates`, `atParentMatch`, `processMatch`,
`processEater`, `processRecord`, `enter`, `exit`, `refilled`, `effective`, `image`) are
package-private; `Level` is final, so the calls stay statically bound. `Run` builds both
strategies and tells the level with `runsWith(body, lax, records)`, which replaces
`runsBodiesWith`. `Level` is 1,475 lines, from 2,192.

**Stage (1).** The moved methods are their old sizes but for the field loads that replace
arguments and private calls: `pass` 687 to 696, `search` 281 to 303 and `searchingMatch` 308 to
310 (both pinned under 325 in `TestMethodSizes` now), `take` 97 to 130, `RecordOffer.offer` 897
to 908, `roundDecided` 97 to 103; the level-entry methods smaller (`dispatch` 192 to 167,
`stream` 257 to 236); `dispatchLevel` and `streamLevel` three bytes each. Sizes here are the last
instruction's offset, as `/home/dev1/bin/method-sizes.sh` prints them; the script had never
printed each class's last method, and now does (S10's and S11(a)'s comparisons are unaffected:
`Level`'s last method, `locate`, did not change).

**Stage (2), on the owner's word.** `PrintInlining` on the lax rows (`win_sec`, `win_sec_xml`,
`win_sec_strict`, `apache_httpd`) and `avro_users`, HEAD fffa0e6832 against the change, HEAD twice
as the control (31 to 135 callees differ in it), `design/benchmarks/2026-12-22-s11b/`. Every moved
method has its original's verdict: `search` and `searchingMatch` inline into `pass` where
`laxSearch` and `searchingMatch` inlined into `laxMatch`, `pass` compiles on its own as
`laxMatch` did, `take` is refused as `takeLax` was, and `RecordOffer.offer` is `offerLevel`
callee for callee. The rest is within the control's differences.

**Stage (3), on the owner's word.** Those five rows at ten forks, two alternated rounds of five:
`avro_users` +1.3%, `apache_httpd` −0.9%, `win_sec` −1.1%, `win_sec_xml` −2.5% (rounds −3.5%,
−1.5%), `win_sec_strict` **−4.4%** (rounds −5.5%, −3.4%; every fork of the change at or below
the slowest of HEAD's, 44.9 to 46.7 against 46.7 to 49.6 ops/s). `win_sec_strict` has two strict
modes and one lax. Stage (2) did not explain it, so it was bisected, on the owner's word: HEAD,
the change, and a variant that moves the lax methods unchanged, `LaxPass` absorbing nothing
(their bodies as in `Level` but for `level.` on its services), rotated over four rounds of five
forks on the two rows. `win_sec_strict`: the change +1.3% (every round faster, +0.7% to +1.8%),
the variant +2.1%. `win_sec_xml`: the change −2.3%, all of it one fork at 66 ops/s against about
100 (its round −7.9%, the other three −0.1% to −1.1%), the variant +0.7%. The −4.4% was HEAD's
forks that afternoon (48.0 ops/s against 46.5 here), not the change, though at ten forks no fork
of the one reached the other's range. Neutral; the absorption is kept. Moving alone grew
`laxMatch` (687 to 698) and `takeLax` (97 to 103) as much as the absorption grew them.

**Tests.** `TestTookNothing` (4: nothing noted says nothing, each template warned of where it was
first noted, once a run, a pass asked again forgets); `TestMethodSizes.theLaxSearchStaysUnderTheHotMethodSize`.
The strategies' behaviour is pinned by the suites that pinned it in `Level`: lax by `TestLevel`,
`TestStreamRoot`, `TestBufferSize`, `TestConditions`, `TestInstrument`, `TestTrailingHoleRead`,
`TestEngineBehaviour` and the fixtures; records by `TestRecordLevel`.

**Reviewed.** An independent review found no behaviour change, having compared every moved method
with its original, each argument `LaxPass` now carries against every former call, the order of
the level's set-up in `stream`, and every `level` in `RecordOffer.offer`, where the `RecordLevel`
parameter shadows the `Level` field. It found `search` and `searchingMatch` close to 325 and
unpinned, continuation parameters misaligned after the renames and the dropped `private`s,
incomplete docs on the newly package-private methods and the constructor, a doc link naming the
wrong counterpart, `Level`'s class doc silent on the two strategies, and design 54 naming the old
methods. All were fixed.

**Gate.** Every Shapeshifter module's tests and Checkstyle (config, engine, regex, pipeline, the
three formats, xmlbench) and `formatSeam`; the engine's again after the review's fixes (1,989
tests).

### 6.16 S11(c), built and measured (2026-12-22)

**What moved.** Out of `Level`, into `Winner`, what a winning match does whatever strategy chose
it: `processMatch` (still one method), `processEater`, `enter`, `exit`, `content`, `runBody`, the
record twins `processRecord` and `runRecord` beside the byte ones, `image` and `NO_IMAGE`, and
`bindCaptures`, moved whole and unedited, with its helpers `bytes`, `window`, `placeIn` and
`cast`. The bodies are their originals but for `locate` called as `Level.locate`. `Run` builds
the `Winner` after the `Body`, whose final field it is, and hands it to the level (`runsWith`
now takes it), `LaxLevel` and `RecordOffer`. `Level` keeps its doors, `document` among them,
which binds the document's captures through the winner; it lost the `instrument`, `traced` and
`functions` it no longer read, and its constructor the functions. Where a loop's local
`int winner` names the winning index, the field is `this.winner`. `dispatchLevel` now says, as
`stream` did, that its winner loop is written out again in `streamLevel`, and why. `Level` is
1,138 lines, from 1,475.

**Stage (1).** Every moved method is its old size to the byte (`processMatch` 198, `runBody`
317, `runRecord` 352, `bindCaptures` 567, as the last instruction's offset). Each call from the
level's loops costs three bytes, a load of the `winner` field: `dispatchLevel` 678 to 684,
`streamLevel` 688 to 694, `classify` 327 to 333, `anyLevel` 523 to 529. `LaxLevel.take` and
`RecordOffer.offer` are their sizes, a load of `winner` where they loaded `level`.
`TestMethodSizes` now holds `Winner.bindCaptures` above 325.

**Stage (2).** `PrintInlining` on `regex_lines`, `ausearch_dispatch`, `win_sec` and
`avro_users`, HEAD (S11(b), 7fb7533ff6) against S11(c), HEAD twice as the control. Every moved
method meets its callers as it did, renamed and otherwise unchanged in all four rows:
`processMatch` "already compiled into a big method" where it was (inlined as well on
`ausearch_dispatch` and `win_sec`, as before), `runBody` inlined, `bindCaptures`, `window` and
`processEater` too big, `enter`, `exit`, `content` and `bytes` inlined, `cast` as it was row by
row. The loops differ only by their six bytes, every verdict kept; `match` and `regexMatch` do
not appear in any diff. The record twins (`processRecord`, `runRecord`, `image`) are compiled
in none of the four rows, before or after, so the records row's question has no answer here; it
is the same code, moved. The rest of each diff is the control's churn, of the size the control
shows (13 to 70 lines). The diffs are in `benchmarks/2026-12-22-s11c/inlining-diffs.txt`.

**Stage (3).** Every run row, three rounds of five forks, the order alternated (ops/s, S11(c)
against S11(b)): `apache_httpd` −0.8%, `ausearch` −2.2%, `ausearch_dispatch` +0.6%,
`avro_users` +1.0%, `csv_header` +1.5%, `element_storm` −0.4%, `json_in_log_line` +0.1%,
`json_native` +1.7%, `log_sessions` −0.3%, `progressive_text` −0.5%, `regex_lines` +1.1%,
`win_sec` +0.5%, `win_sec_strict` −1.1%, `win_sec_xml` −0.5%, `xml_native` +1.8%. Only
`ausearch` agreed with itself in all three rounds (−0.8%, −1.7%, −4.0%), so it was run again at
twenty forks a side in alternated tens: −3.1% (−1.0%, −5.1%), S11(c)'s spread 1.51 against
1.22. Over all 35 forks a side the medians are 370.3 and 362.5 ops/s, −2.1%; a fork of S11(c)
beats a fork of S11(b) one time in three (the rank statistic 0.66, about p = 0.02). S11(c) also
has the two slowest forks of all (248 and 285); without them the shift is the same. Nothing in
stage (2) explains it: `ausearch_dispatch`, which shares its matcher, is +0.6%, and the only
change to a hot path is a field load per winner. It is recorded as unexplained, about 2%, on
one row. The owner ruled (2026-12-22) to commit, and to rerun `ausearch` against 7fb7533ff6 in
S11(d)'s benchmark, which shows whether it lasts. It did: §6.17 found it again, −3.8% at twenty
forks a side in a fresh session, S11(d) recovering about half. The runs are in `benchmarks/2026-12-22-s11c/`.

**Tests.** `TestWinner` (3: a slice within the content placed, anything else placed nowhere, a
record's content its image, empty where it has none or is a value handed on). The rest of what a
winner does is pinned by every suite that runs a match.

**Reviewed.** An independent review found no behaviour change, having compared the moved code
with its original, every `winner` and `this.winner` against the loops' local indexes, the
instrument each class is handed, and the construction order in `Run`. It found the class docs of
`Level`, `LaxLevel` and `RecordOffer` and two constructor docs still giving the winner to the
level, `CompiledCapture`'s doc saying the level binds, this design's summary and §6.2 table
naming `Level.bindCaptures`, and `image`'s value-handed-on arm untested. All were fixed.

**Gate.** Every Shapeshifter module's tests and Checkstyle (config, engine, regex, pipeline, the
three formats, xmlbench) and `formatSeam`; the engine's again after the review's fixes (1,992
tests).

### 6.17 S11(d), built and measured (2026-12-22)

**What moved.** Out of `Level`, into `Matching`, what a template matches and whether the end of
its content decided it: `match`, `ranOut`, `regexMatch`, `patternMatch`, `partsMatch`,
`patternPart`, `literal`, `take`, `seek`, `length` and `effective`, with the fields they own, the
encoding in force and the two hit-end flags (`partsHitEnd`, `splitCutShort`), which now sit beside
`ranOut`, their reader (C12). The bodies and their docs are their originals to the byte. `Run`
builds the one `Matching` a run has and hands it to `Level`, which lost its encoding, and to
`LaxLevel`, which asks it for `match`, `ranOut` and `effective` where it asked the level. The
flags are written and read through that one object, as they were through the one level. `Level`
is 818 lines, from 1,138, and keeps its doors, its loops, conditions (`holds`, `candidates`),
`refilled`, `document` and `locate`.

**Stage (1).** Every moved method is its old size to the byte (as the last instruction's offset:
`match` 341, `regexMatch` 176, `partsMatch` 302, `ranOut` 190, `patternMatch` 126). Each call
from the level's loops costs three bytes, a load of the `matching` field: `dispatchLevel` 684 to
687, `classify` 333 to 336, `anyLevel` 529 to 532, `streamLevel` 694 to 700 (`match` and
`ranOut`). `LaxLevel.take`, `search` and `searchingMatch` are their sizes, a load of `matching`
where they loaded `level`. `TestMethodSizes` holds `Matching.regexMatch`, `match` and `partsMatch`
where it held `Level`'s.

**Stage (2).** `PrintInlining` on `regex_lines`, `ausearch_dispatch`, `win_sec` and
`avro_users`, HEAD (S11(c), 7fb6677ca9) against S11(d), HEAD twice as the control. Every moved
method meets its callers as it did, renamed and otherwise unchanged in all four rows: `match`
"hot method too big", compiled on its own; `regexMatch` inlined into it where it was (and
"already compiled into a big method" on `win_sec`, as before); `partsMatch` and `patternMatch`
too big; `ranOut` and `effective` inlined; on `avro_users` the part verbs as they were (`take`
and `length` inlined where hot, `literal`, `patternPart` and `seek` not). The loops differ only by
their bytes, every verdict kept. The rest of each diff is the control's churn, of its size (21 to
89 lines). The diffs are in `benchmarks/2026-12-22-s11d/inlining-diffs.txt`.

**Stage (3).** Every run row, three rounds of five forks, the order alternated (ops/s, S11(d)
against S11(c)): `apache_httpd` +0.6%, `ausearch` −0.0%, `ausearch_dispatch` +0.5%,
`avro_users` +1.4%, `csv_header` +0.1%, `element_storm` +0.1%, `json_in_log_line` −0.2%,
`json_native` +0.5%, `log_sessions` +0.2%, `progressive_text` −1.0%, `regex_lines` −2.2%,
`win_sec` −0.6%, `win_sec_strict` +1.8%, `win_sec_xml` −0.1%, `xml_native` +0.1%. Only
`regex_lines` agreed with itself in all three rounds (−2.8%, −2.8%, −1.1%), so it was run again
at twenty forks a side in alternated tens: +1.5% (+1.0%, +1.9%). Over all 35 forks a side the
medians are 852.7 and 849.9 ops/s, −0.3%, the rank statistic 0.53: noise. S11(d) is neutral.

**`ausearch` again (§6.16).** As the owner ruled, `ausearch` at twenty forks a side, S11(b),
S11(c) and S11(d) alternated in tens (the order reversed in the second): medians 378.1, 363.9
and 371.6 ops/s. S11(c) against S11(b) is −3.8% (rank statistic 0.68), which reproduces in a
fresh session what §6.16 found; S11(d) against S11(c) is +2.1% (0.41), and against S11(b)
−1.7% (0.59). The fifteen-fork rounds above put S11(c) and S11(d) level on this row (368.0,
367.9), so the 2% between them is within what this row moves; the shift from S11(b) is not, at
two sessions running. Stage (2) has no mechanism for it: S11(c)'s moved methods kept their
verdicts, and `ausearch_dispatch`, on the same matcher, did not move. It is recorded as an open
cost of S11(c), about 2% to 4% on one row, for the owner. The owner ruled (2026-12-22) to keep
it open and go on to S12, whose benchmark carries `ausearch` against S11(b) again. The runs are
in `benchmarks/2026-12-22-s11d/`.

**Tests.** None new: nothing is newly reachable, and the S11 row moves no test. `TestRun` builds
its `Level` over a `Matching` as `Run` does. The review suggested a `TestMatching` pinning the
`ranOut` contract directly (a truncated part, a cut-short delimiter token, the flag reset by the
next sequence); it would be new coverage of old behaviour, left for the owner.

**Reviewed.** An independent review found no behaviour change, having diffed the moved lines with
their originals, checked that one `Matching` reaches every caller in main and test sources, and
the construction order in `Run`. It found `exec`'s package doc still giving the binding of
captures to `Level` (stale since S11(c)) and naming none of S11's classes, the pinned-sizes table
and C12 here naming `Level`'s methods and flags, current-code references in designs 25, 38, 41
and 50 (`Level.effective`, `partsMatch`, `length`, `seek`), a double blank line carried over,
and a link in `Matching`'s class doc. All were fixed; dated measurement records that name
`Level.match` (designs 31 to 54, §6 here, `benchmarks/points.md`) were left as history.

**Gate.** Every Shapeshifter module's tests and Checkstyle (config, engine, regex, pipeline, the
three formats, xmlbench) and `formatSeam`; the engine's again after the review's fixes (1,992
tests). The engine's `javadoc` task fails in Gradle's configuration (a string cast to a list) on
HEAD as here, and is not part of the gate.

### 6.18 S12(a), `Walks`, built (2026-12-22)

**What moved.** Out of `Body`, into `Walks`, the `for-each` and `for-each-group` walks: `forEach`
and `forEachGroup`, the interpreter's two rare arms that call them, with what only they use —
`file` and `Filed`, `items` and `Item`, `sorted`, `compareKeys`, `declareBindings`, `bindItem`,
`forEachItem`, `itemReader`, `openItems`, and the run's `itemReaders`. The code is its original
but for its three calls back into the interpreter, now `body.body`, and `refusing`, now
`Body.refusing`, package-private until S12(b) moves it with the apply code that is its other
caller. `Run` builds the `Walks` over the `Body` and tells the body once (`Body.walksWith`,
which refuses a second), as it tells the level its body: built first in `Body`'s constructor
with `this` escaping, which S10 had removed from `Body` and §7 rules out, the review moved it to
`Run`. `Body` is 1,707 lines, from 2,071, under Checkstyle's 2,000 for the first time.

**Sizes.** The design asks only the functional gate of this part, the walks being cold; javap
anyway, as the last instruction's offset: `body` unchanged at 431, `bodyRare` 1,573 to 1,579 (a load of `walks` at its two
arms), each walk three bytes larger where it calls back into the interpreter, the rest their
sizes.

**Tests.** `TestRun.aBodyWalksWithTheOneWalksItIsTold` (the second telling refused). The walks are
pinned end to end by the suites that walk: `TestSequenceIteration`, `TestCollectionSurface`,
`TestStructure`, `TestEveryVariant`, `TestWalkedEvents`, `TestHandedEvents`,
`TestFormatsReadFromTheEnd`, `TestParquetFormatWalked`, the `adjacent_groups` fixture and
xmlbench's `s04c_for_each_single`.

**Reviewed.** An independent review found no behaviour change, having diffed the moved lines with
their originals, and checked one `Walks` a run and `itemReaders` kept per run. It found the
`Walks` built inside `Body` against §7 and S10 (moved to `Run`), design 30's K25 note placing
`itemReaders` in `Body`, this design's §3 not naming `Walks`, two lines here over the wrap and a
double blank line in `Body`. All were fixed.

**Gate.** Every Shapeshifter module's tests and Checkstyle (config, engine, regex, pipeline, the
three formats, xmlbench) and `formatSeam`; the engine's again after the review's fixes.

## 7. Left alone

| What | Why |
|---|---|
| The two layers, and `graph`/`compile`/`exec` direction | Verified clean. Nothing here adds a layer: every new `exec` class is a per-run collaborator built by `Run`, as `Level` and `Body` are today. |
| The strict/lexer winner loop written twice (`dispatchLevel` ≡ `streamLevel`) | Folding cost 4–5% on `regex_lines` and `ausearch` (design 27 phase 3). |
| `processMatch` ≡ `processRecord`; `regexMatch`/`patternMatch` ≡ `searchingMatch` | Deliberate and measured (design 54 B2). |
| The copy of "value within content" inside `bindCaptures` | Removing it shrinks a method protected by its size. Only after S2, if at all. |
| Candidate pre- and post-filters in the strict loops | Inside the measured loop bodies for a gain of tens of lines. |
| The hot/rare pairs (`body`/`bodyRare`, `write`/`writeRare`, `resolveValue`/`resolveRare`, `evaluate`/`evaluateRare`) and the long argument lists on the per-match path | A consistent, measured idiom; no context object to allocate. |
| `ByteMatcher.match`/`run`/`searchPlan`/`attempt`/`endgameSearch` and their duplication | Every oddity has a measurement (a 24% CSV regression is cited). |
| `Plan` and `Nfa` as flat arrays with integer opcodes; the class-run specialisations per engine | Measured faster than sealed records; each is its engine's core. |
| `Parser` (1,007) as one class | One cursor, one flag state; long because the dialect is. |
| `Backtracker` in main code | D32: kept as a differential witness. |
| K5, the regex vocabulary cycle | Removing it churns every engine import for no behavioural gain. |
| `CompiledOp`, `CompiledMatch`, `CompiledRef`, `CompiledCondition`, `OutputNode`, `TypedValue` each as one file | Each is a vocabulary a reader wants on one page; nesting does namespace work (`Text`, `Number`, `Not` collide otherwise), and `exec` and the editor switch over them. |
| The public `link` methods on `Apply` and `CallTemplate` | A builder to hide them would be the factory layer D35 rules out. |
| `compile` and `exec` each as one flat package | Package-private access between collaborators is worth more than sub-packages; only `Compiler` and `Run` face outward. |
| Check-after-emit order in the compiler | Changing it changes which error is reported. |
| `text`, `function`, `ds3`, `ProjectReader` where they are; `RunMode` in `function` | Clean leaves, or held in the engine by Jackson and JDK XML that `config` (shared with GWT) cannot have. |
| `Utf8Bytes`/`EncodedBytes`/`ByteSlice`, `isBytes`, `writeTo`, `ByteSource`'s two implementations, `exec.Output` | Each carries a measured rationale (16 against 24 bytes, klass-word compare, bimorphic inlining, an 11-byte `write`). |
| `Map.element`/`order` on every map | A subclass would break the final-class tests the hot path relies on. Document it (S15). |
| The fifteen same-shaped transform records | D47: a record per instruction; the editor switches on them. |
| `config`'s flat package, its own JSON tree and parser, `Route` owning its parse and print | The price and the practice of sharing with GWT; `Route` is the single-source rule applied. |
| The seam as a test-enforced boundary; one module per format | §6.1; the Parquet build file's twelve non-transitive dependencies show why. |
| `CompiledProjects` as a per-encoding map | Outside the engine, keyed on data, holding whole graphs; argued in place. Not a D35 cache. |
| One class per function; `ShapeshifterParser`/`ShapeshifterReader` names; `Services` as a by-class locator | They mirror Stroom's XSLT functions and DS3's naming, which is how the two are kept in step; the locator is what keeps the engine ignorant of Stroom. |
| The two `Encoding` types | 52 references across four modules for a cosmetic gain. |
| `BoundedPipe`, `EventImage`, `FilterRun`, `InputCopy`, `StoreSource`, `Utf8Reader`, the Parquet value and codec classes, `Frames`, `VarRegistry`, `InputWindow`, `ConditionEvaluator` | Each one idea, sized to it, with a same-named test. |

---

## 8. Questions for the owner

*Amended by design 57 §5.1 Q4 (2026-12-20): Q1 is closed. An instrument is a run parameter and the compiled graph is the same watched or not; D35 to be reworded to what was built (ruled; done 2026-12-20, 00-decisions D35, as design 58 §3 found). The cost Q1 raised is answered by design 56 (L2, L3, L1 and L5 built, L4 dropped).*

Ruled 2026-12-20: Q2 to Q12 as proposed, recorded in each row; Q1 reopened. Q13 stands as the standing rule has it: no benchmark starts unasked.

| # | Question | Proposed |
|---|---|---|
| Q1 | **Instrumentation.** D35 and this analysis's brief say instrumentation is a compile option producing different nodes. The code passes an `Instrument` to each run and tests it at run time (C40). Is the ruling to be carried out, or reworded? | *Proposed:* reword D35 to what was built. **Reopened 2026-12-20, not ruled.** The proposal rested on design 54 B1's rows showing no cost, but every engine row runs unwatched (`Instrument.NONE`), and Stroom's parser never does: `ShapeshifterReader` watches every run with `InputLocations`, which opens and closes an entry per match, while the reader counts the input's lines and locates each event. The owner's requirement (2026-12-20): source locations are mostly of use in design and edit (the editor, stepping); in production execution their one use is error reporting. Timings and every other measurement are for design and edit only. So production should pay for a location only when an error asks for one. Today it pays per match (`InputLocations`' entry) and per event (`LiveLocatingHandler` resolves the innermost match's line and column, once per match, and sets it on the locator before each event), whether or not anything reads it. A locator resolved lazily, when `getLineNumber()` is called, would keep production's cost to remembering an offset, provided no element downstream reads the locator on every event. Checked in Stroom's pipeline, 2026-12-20: none reads it per event, but one reads it per record in production. `SplitFilter`, whose `storeLocations` defaults to true, asks the locator at each record's end (`LocationHolder.storeLocation`) and at each element above the split depth (`markStartLocation`), and the XSLT functions `stroom:source()` and the line and column functions read what it stored, so a translation can say where in the source its record came from. A lazy locator serves that at one resolution per record; it must still be resolved before the run moves past the record's offset, which the line index's forgetting already respects. As built, production already reads no clock and traces nothing (`InputLocations` keeps `startTiming`'s default and `traces()` is false), so what is in question is the location instrument's cost on the hot path. `LocatedRunBenchmark` (pipeline tests) measures each row unwatched, watched by `InputLocations` alone, and through the reader's own run. Run 2026-12-20 (`design/benchmarks/2026-12-20-0923-6933e5c276-located.json`, 5 forks), throughput against unwatched: regex_lines instrument −4.5%, reader −29.6%; ausearch_dispatch −10.7%, −22.2%; apache_httpd +1.2%, −12.9%; win_sec −5.6%, −4.8% (bimodal, one fast fork in each); win_sec_xml −1.7%, −7.4%; log_sessions −2.8%, −10.0%; element_storm +0.2%, −16.4%. Production pays 5% to 30% for locations, most of it outside the instrument: in the reader's line counting and per-event locating, which the rows do not yet separate. Rewording D35 is therefore not proposed. *Proposed:* locate lazily, as the owner's requirement allows (production resolves a place only when an error or a record's stored location asks), a design of its own, measured against these rows. Drafted as design 56, 2026-12-20, its probe not yet run. *Superseded by design 57 §5.1 Q4 (2026-12-20): closed, D35 to be reworded to what was built (ruled; done 2026-12-20, 00-decisions D35, as design 58 §3 found). Design 56 is ruled and built (56 §8 to §10: L2, L3, L1 and L5; L4 dropped) and `LiveLocatingHandler` is deleted (56 §8).* |
| Q2 | **What a step-budget failure means (C1).** The run's last FATAL message, or the record unmatched and the run continuing, as the exception's javadoc suggests? And is one budget per search, across every start, the intended unit? | FATAL as the last message (S1): it costs nothing on the hot path, and a silent "unmatched" would hide a pattern that needs rewriting. Separately, make the budget per attempt or scale it with the region, after a test shows whether an ordinary lookahead over a full buffer can exhaust it (§9). **Ruled 2026-12-20, as proposed.** The test comes first, with design 54's remaining phases; the budget's unit is decided by what it shows. The test showed ordinary patterns running out (design 54 §15); **ruled 2026-12-20: a million steps a start position, and a million plus 256 a byte for the search**, built as `StepBudget`. |
| Q3 | **Pin method sizes with a test before any hot split (S2)?** | Yes, before S10. It turns twelve comments into failures and makes stage (1) of every later step automatic. The cost is a test that can fail on a JDK update. **Ruled 2026-12-20, as proposed.** |
| Q4 | **The regex library's unused public surface.** `ByteSpan`/`group(...)`, `trailingAnchor()`/`maxLength()`, `tier()`. Standalone library, or delete dead vocabulary? | Keep `ByteSpan`/`group` (coherent, documented); delete `tier()`; make `trailingAnchor`/`maxLength` package-private unless the engine is to act on them as their javadoc says. **Ruled 2026-12-20, as proposed.** |
| Q5 | **The seam's name.** `stroom.shapeshifter.engine.format` reads as "the engine's formats" beside `stroom.shapeshifter.format.json`. Rename (to `format.api` or similar), and is a module wanted after all? | Rename only if S8 is being done anyway; no module (§6.1). **Ruled 2026-12-20, as proposed.** |
| Q6 | **Wire: `conditions` inside `match`, or beside it as the model has it (C32)?** This proposes against design 51 §6.3 and says so. | Beside. It removes the one exception to the single-key rule. If authors should read conditions as qualifying the match, keep the wire and accept the asymmetry. **Ruled 2026-12-20, as proposed.** |
| Q7 | **Wire: one spelling rule for keys (C33)?** | Yes, once, before release, by scripted migration with a full gate. Which spelling is the owner's. **Ruled 2026-12-20, as proposed.** The spelling rule is proposed to the owner before the change is built. **Spelling ruled 2026-12-21: kebab everywhere** (`on-no-match`, `buffer-size`, `case-insensitive`); the option keys migrate, the instruction and function names stand. |
| Q8 | **Model: a distinct reader-call instruction (C34); `OutputNode` → `Instruction` (C35).** Both reach the editor's 81 files. | Both, in one change with Q6 and Q7, so fixtures and editor move once. **Ruled 2026-12-20, as proposed.** **Ruled 2026-12-21:** the reader call is `{"read": {"format": ..., "select", "options", "encoding", "name"}}` and `call` keeps function calls alone; S15 lands as two commits, the wire and the model first (fixtures and editor once), then the internal tidies; the holders' refused conversions all throw (C27); the sinks' namespace helpers are confirmed on the element-heavy row, run with the evening measurements. |
| Q9 | **Scope.** The editor (`stroom.shapeshifter.client`, about 31.7k lines in `stroom-core-client`) and the wire DTOs (`stroom.shapeshifter.shared`, 2.1k lines) are larger than the engine and were not analysed. Is a second analysis wanted? | Yes, as its own note, after Q6–Q8 are ruled, since those decide what the editor edits. **Ruled 2026-12-20, as proposed.** **Answered 2026-12-21 by design 59** (the editor), its own questions put to the owner there. |
| Q10 | **New package names** `report` and `pattern`, and the new class names (`Winner`, `Matching`, `RecordOffer`, `LaxLevel`, `LevelReport`, `FrameTrace`, `Apply`, `Walks`, `Collections`, `Linker`, `RecordLevels`, `TemplateScope`, `DispatchChecks`, `PipelineRun`). | As listed. `RecordOffer`, not `RecordLevel`: `graph.RecordLevel` exists. **Ruled 2026-12-20, as proposed.** |
| Q11 | **How far to go on `Level`.** S11(d), moving `Matching`, carries the highest risk for the least additional clarity once (a)–(c) are done. Attempt it? | Attempt it last and alone; keep it only if all three stages pass. **Ruled 2026-12-20, as proposed.** |
| Q12 | **`ReferenceCheck`'s judges (S5, last item).** Highest risk in `compile` for the least structural gain. | Not now. Revisit if the class grows. **Ruled 2026-12-20, as proposed.** |
| Q13 | **Benchmark slots.** S7, S8, S10–S14 each want one. | None is scheduled by this note; each step says it is ready and waits. |

---

## 9. Unverified

Claims the analyses inferred, or that this note inferred while checking, and that nothing here
proves.

| Claim | Why it is unverified |
|---|---|
| ~~An unpathological fancy pattern can exhaust the step budget on a large region.~~ | Run and confirmed (design 54 §15); the budget is now per start and per search scaled to the region (Q2). |
| What Stroom does with the escaped exception in the parser element. | `ShapeshifterReader` has no catch; Stroom's `AbstractParser` and error handling were not traced. |
| A method moved between classes or packages with its body unchanged keeps its place in the inlining tree. | Reasoning about HotSpot, shared by three analyses, measured by none. Design 54 B1 shows cost can move with an identical tree (register pressure, code placement). This is why every hot step has three stages. |
| Every bytecode size and percentage quoted. | From code comments and design 54 §13; nothing was disassembled or benchmarked. |
| C14's reads are not per-candidate hot. | Judged from the call sites seen. |
| `CompiledMatch.Regex.groupNames()` and its siblings allocating per call are cold. | Inferred from javadoc. |
| A `RecordReader` held by a `RecordLevel` keeps no state between runs. | Not traced. |
| `CompiledProjects` is used by one execution at a time. | Relies on Stroom's pool lending a factory to one borrower; `AbstractDocPool` was not traced. |
| The six pipeline dependencies without a main import are needed to resolve supertypes and annotations. | Needs a build to settle. |
| `ds3` and `ProjectReader` cannot move to `config` because of GWT. | Inferred from `ProjectReader`'s javadoc. |
| `ShapeshifterConfig` sits in the pipeline module by Stroom's convention. | Inferred. |
| `function.Kind` and `config.Cast` are two type languages for one thing. | The mapping between them was not traced. |
| `Body.Refusing` ≡ `StreamComparison.Whole`, and `StreamComparison.Utf8Of` ≡ `Transcode`'s stream. | Not compared line by line. |
| `XmlByteSink.write` in element content makes five allocations and three copies per write. | Read, not measured; noted for whoever next profiles output. |
| The arrays of primitives indexed by pick in the readers are deliberate for the hot loop. | Inferred; S8 keeps them as arrays for that reason. |
| Tests were not analysed in depth, and the claim that no test constructs `Level` or `Body` was not re-checked for this note. | Taken from the execution analysis. |
