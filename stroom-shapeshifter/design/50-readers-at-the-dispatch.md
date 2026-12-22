# Design 50 — Readers at the dispatch: a stream value, and formats as plug-ins

Status (design 57, 2026-12-20): built (phases 0 to 5, 2026-12-04 to 2026-12-07), then partly replaced by design 51; phase 6 is suspended after 6a (design 51 §8), 6b to 6d not built. Not current: the `read` on `apply-templates`, `record` matches and the read card (§2, §4, §6, §15, §18, S1), replaced by design 51 §5.1, §6.1 and §11.5 step 5c (a reader is a `call`, its templates `path` matches); guards choosing between records (S5, Q-P6, Q-P7), by `conditions`, design 51 §6.3; `stream` as a declared type (§3.1, S2, S13), by the one `bytes` type, design 51 §4; the engine's spill (§3.4, S4, P3, Q-P5, Q-S1, step 3e), withdrawn by design 51 §3.1; a text run read in order (§19 step 5b), by design 51 §3.3; S14's carrying across refills, by design 54 §1. Current: `TypedValue.Stream` inside the engine, the `RecordFormat` plug-in seam and a module per format (§5a, S7, S9), forward reading (§16), the encoding review (§17), §13's scenarios, `StoreSource` and the editor's Run over a source (§19 steps 5a and 5c), and S10, S16, S18 and S19.

*Proposed 2026-12-04, from the owner's question after design 42's phase 3: "can we make these
native readers essentially plug-in functions that operate on a passed byte stream from a
variable that then emit items to match? If we can handle streams of data correctly and pass them
down then we could make the whole thing more flexible, pluggable, and allow native parsing of
embedded JSON, XML, Parquet etc within other data." And on the stream: "a new variable type
that has access to the underlying data source as a seekable input stream and holds position and
length markers." §9 holds the questions, **ruled 2026-12-04, each as proposed**: S1 to S8 as
drafted, and S9, how a plug-in is packaged, added the same day on the owner's question "will the
plugins have neat package structures to make each plugin isolated?".*

*It supersedes design 42's phase 5 (streaming a native format), which becomes this design's
phase 3, and changes how phases 1 to 3 of design 42 are spelt in a configuration, not what they
read: every fixture's input and golden stays as it is.*

---

## 1. Where design 42 leaves the readers

Three formats are read natively: JSON over Jackson, Parquet over parquet-java and XML over
Woodstox. What already holds, and should keep holding:

- **A reader is a plug-in already, to the engine.** It implements `RecordReader` and `Records`
  and nothing else the engine owns; the engine registers none, and is handed a `FormatRegistry`
  at compile time (ruling 3).
- **Embedded formats already work.** Any byte value, a capture, a field or a variable, can be
  handed by `apply-templates` to a mode of a format's templates, and the reader opens on those
  bytes as it opens on the input: `json_in_log_line` (a regex finds each line's JSON),
  `xml_in_json_string_native` (XML in a JSON string), `parquet_nested` (a row's list handed to
  `record` templates).
- **Below the record, everything is format-free.** A record is a map; what a record hands on is a
  map or a list, read by `record` templates, whatever format it came from (§2).

What is rigid:

1. **The format is a template's, not the data's.** A template says "I am a json match, with this
   route". A mode's templates are all one format, and each opens a reading of its own
   (`Level.records`, design 42 §3): two templates over one dispatch parse the bytes twice, and
   each reads every record, template by template. There is no choice between templates, and so no
   guard can say which of two shapes a record is.
2. **The formats are a closed set.** Each is an arm of the sealed `MatchExpression.Native`, with
   its JSON form, its editor kind, its form, its sample rule and a line in a registry constant
   (ruling 1's "fitted arms"). A fourth format touches the model, the client and the pipeline;
   Avro, protobuf or a format of a customer's own cannot be added from outside.
3. **Nothing streams.** A reader is handed a whole region of an array. At the root that is the
   whole input, held up to 256 MiB (`Run.STREAM_ROOT_LIMIT`), which design 42 §9e step 3e met
   at 1M records and 3c met in the editor's Run.

## 2. The proposal in one paragraph

*Superseded by design 51 §5.1 and §6.1 (2026-12-08): a reader is a `call` that returns events, `apply-templates` has no `read`, the templates are `path` matches chosen by `conditions`, not guards, and `stream` is the one `bytes` type (design 51 §4). Formats as plug-ins stand.*

**A reader is named where the data is handed on, not on the template.** `apply-templates` gains
a `read`: a format, its options, and a route. What it selects is read as that format, and each
record goes to the mode, whose templates are `record` matches, format-free, choosing between
records by their guards as byte templates choose between matches. **What is selected may be a
stream**: a new value, and a declared type, that is a window onto a data source by its position
and length, not bytes held, so a configuration can hand a reader a payload of any size, at the
root or embedded, without it ever being copied whole. **Formats are plug-ins**: a format is
registered by name from a module, Stroom's Guice or a test's builder, publishes the options it
takes and checks them, and says whether it reads forward or needs to seek; the engine and the
model name no format.

## 3. The stream

### 3.1 What it is

*Amended by design 51 §4 (M5; step 2a, 2026-12-08): authors see one declared type, `bytes`, held or not, and `stream` is no longer read. `TypedValue.Stream` stays inside the engine.*

A **stream** is a value of its own kind, `TypedValue.Stream`, and a declared type of its own,
`stream`, beside `scalar`, `list`, `map` and `set`:

- a **source**: what the bytes are read from, once, for the run;
- a **start** and a **length**: where in the source this stream's bytes lie, the length known or
  "to the end";
- the source's **access**: `SEEKABLE` (any position, any number of times) or `FORWARD` (once, in
  order).

It holds no bytes. Reading it asks the source; slicing it makes another stream over the same
source with narrower markers, which costs nothing and copies nothing.

### 3.2 Where streams come from

| Where | Source | Access |
|---|---|---|
| The input | the parser's `InputStream` | `SEEKABLE` where Stroom hands one (`SeekableInputStream`, `RASegmentInputStream` over a stream's segments, a file), `FORWARD` otherwise: a Reader element, a pipe |
| A capture over a stream | the same source, the match's markers | as the source |
| A byte value already held | the value's array | `SEEKABLE` |
| A slice of a stream | the same source, narrower markers | as the source |

So **the document is a stream**: the `source` template's group 0, which today is the input as
bytes, would be a stream over the input. And so is anything carved from it by markers. A byte
value already held is a stream too, over memory, so a reader takes one kind of thing whatever
it was handed.

### 3.3 What a configuration can do with one

*Amended by design 51 §5.1 (step 3e, 2026-12-09): a stream is handed to a reader by a `call`, not a `read` on `apply-templates`; the other moves stand, over the one `bytes` type (design 51 §4).*

- **Hand it to a reader**: `apply-templates` with a `read` over a stream. The reader pulls from
  it at its own pace.
- **Hand it to byte templates**: `apply-templates` into a byte mode. The byte loop reads it
  through the window, as it reads the input now (design 23): memory is the window, whatever the
  stream's length.
- **Slice it**, by position and length, into another stream.
- **Ask its length and position**, where they are known.
- **Read it as bytes, explicitly and bounded**: a stream is never turned into text by `value-of`,
  a comparison or a capture into a scalar without saying so. A stream of ten gigabytes that
  becomes a string by accident is the failure this exists to prevent (§9, S3).

### 3.4 What seeking costs, and what it buys

*Amended by design 51 §3.1 (M1; step 1c, 2026-12-08): the engine spills nothing; the caller provides a source that seeks, and a forward one is refused before reading where the project seeks. Markers (phase 6) are suspended after 6a (design 51 §8).*

A **seekable** source lets a stream be re-read: a capture over the input can be a marker, not a
copy, and handed on to a reader that reads it later; a Parquet file's footer, at its end, can be
read first. A **forward** source can be read once: a stream over it is valid only until the
reading passes its end, and a reader that needs to seek cannot be given one as it is. §9 asks
what happens then (S4); the proposal is to spill it to a temporary file, bounded, and say so.

The byte path keeps copying its groups out of the window (design 37 §5) until phase 6 measures
otherwise (S6, amended): markers into a seekable input are what make a huge embedded payload
cheap to hand on, but they change what a group is in every byte template, the hottest code the
engine has, and that is a reading of its own.

**Streams between stages, arrays within them.** The architecture this makes is not stream-oriented
all through, and is not meant to be. Data moves *between* stages as streams: the input to the
root, what a reader pulls, and a payload one stage hands to the next, sliced by position and
length and never held whole. *Within* a stage that matches bytes, it is an array: the regex library
matches complete views (D37), looking back and forward within a bounded buffer, so a byte mode
handed a stream reads it through a window, an array that fills, slides and refills, as the input
is read now (design 23). The values a body actually uses, a field, a member, a capture it writes,
are small and held. That is DS3's shape and Stroom's parsers': a stream fed through a buffer. The
step that would carry streams into the stage as well is markers (phase 6), where a capture over a
seekable input is a window onto the source rather than a copy out of the buffer.

## 4. The reader at the dispatch

*Superseded by design 51 §5 and §6 (2026-12-08; built in steps 3e, 4b1 and 4e, 2026-12-09 to 2026-12-14): a reader is a `call` binding events to a name, dispatched to `path` templates with `conditions`; `read`, `record` and the guard are gone.*

### 4.1 How it is spelt

*Superseded by design 51 §5.1 (the `call`), §6.1 (`path` for `record`) and §6.3 (`conditions` for the guard). The route's grammar stands, on the path template.*

```json
{"apply-templates": {
  "select": {"parts": [{"capture": {"label": "payload"}}]},
  "read": {"format": "xml", "route": "Event[*]", "options": {}},
  "mode": "events"}}
```

and the mode's templates are records:

```json
{"name": "logon", "mode": "events", "match": {"record": {"fields": ["System", "EventData"]}},
 "guard": {"eq": {"left": {"ref": "..."}, "right": {"value": "4624"}}}, "body": [ ... ]}
```

- `format` names a registered plug-in; the compile refuses a name none has registered, as it
  refuses an unregistered function.
- `route` keeps design 42's grammar (P1, PQ1, X3) and the format's own checks of it (a Parquet
  route starts with a column; an XML step past an attribute reaches nothing). It is an option
  every tree format takes, kept as a field of its own so the editor can render its crumbs.
- `options` are the format's: Parquet's none yet, a CSV reader's delimiter, Avro's reader schema.
  The plug-in checks them when the model compiles and says why it refuses one.

### 4.2 What the mode does with the records

*Amended by design 51 §6.3 (M3, M8): a template takes a record where its path picks it and its `conditions` pass; there is no guard. The strategy's meaning stands.*

**One reading per dispatch**, its records offered to the mode's templates. What a mode does with
a record is the question of §9's S5. The proposal is **the mode's dispatch strategy, as it is for
bytes** (D36, E20): in a strict mode the first template, in order, whose guard takes the record
takes it, and a record no template takes is said as unmatched content is; in a lax mode the same,
in silence. Today's behaviour, every template reading every record, is what a mode does where
each template's body is to see each record, and §9 asks whether that stays as an option.

### 4.3 What the reader is told

*Amended by design 51 §6.7 (M15): the reader is told the paths read, not fields; and by design 52 §7.4 (F3, 2026-12-16): group 0 is the record itself, its text `image()`.*

The compile knows every template in the mode, so it knows **every field any of them reads**: the
reader is told their union, as it is told one template's fields now (1b), and Parquet still
decodes only those columns. Group 0 is the format's image, as now: a slice of the input for a
byte-framed format (XML's, X5), a serialised form where there is none (JSON's compact form), absent
for Parquet.

### 4.4 The root

*Superseded by design 51 §5.1 and §3.1: the root is spelt as a `call` over the document's group 0, and a reader that must seek is given a source that seeks by the caller, never a spill (M1).*

The document's template dispatching its group 0 with a `read` is how a native root is spelt. With
the input a stream, nothing holds it whole: a forward reader streams it, and the 256 MiB limit
goes. A reader that must seek, Parquet, is given a seekable input where Stroom has one, and a
spilled one where it has not (S4).

### 4.5 What goes

*Amended by design 51 §7.1: the `record` match and the read on the `apply-templates` card went too.*

`MatchExpression.Native` and its three arms; the editor's json, parquet and xml kinds and their
place in the match picker, the line and the sample trial; the registry constant; design 42's
rule that a mode is all one format. A `record` template is the one template a reader feeds. The
reader's form moves to the `apply-templates` card. Shapeshifter is unreleased, so nothing is
kept for compatibility: the fixture configurations are rewritten, their inputs and goldens fixed
(the corpus's rule).

## 5. Formats as plug-ins

*Amended by design 51 §5.5 (M20): a format is named by a `call`, in one name space with functions; and by design 51 §5.2 and §11.3 step 3f: a reader is told the paths to stop at in place of a route, and a `Projection` in place of `fields`.*

A format is a `RecordFormat`:

| | |
|---|---|
| `name()` | what `read.format` says: `json`, `xml`, `parquet` |
| `access()` | `FORWARD` (reads in order, buffers what it must) or `SEEKABLE` (needs to seek: Parquet's footer) |
| `takesRoute()` | whether `read.route` means anything to it |
| `options()` | the options it takes, each a name, a type and help, which the editor renders as a form |
| `check(route, options)` | why the route or the options are no good, or nothing, at compile time and in the editor |
| `open(stream, route, options, fields, image)` | a reading, `Records` as now, pulling from the stream |

The engine holds the interface and a registry built from what it is given; it names no format.
Under Stroom, formats are a Guice multibinding, as functions are (`StroomFunctionLibrary`): a
module contributes one, and a jar on the classpath with its module is a new format, with no
change to the model, the client or the pipeline. The client is told the registered formats and
their options by the resource, so its picker and its form are the server's, not a list compiled
into it.

### 5a. How a plug-in is packaged

What exists after design 42: one package per format, `formats.json`, `formats.xml` and
`formats.parquet`, each with one public class and everything else package-private (ruling 3);
JSON and XML sharing the module `stroom-shapeshifter-formats`, Parquet a module of its own so that
Hadoop's jars reach nothing else; and the seam, `RecordReader`, `Records` and `FormatRegistry`, in
the engine's `match` package, so a format module depends on the whole engine.

Ruled (S9):

- **A module per format**, `stroom-shapeshifter-format-<name>`, with its library as its own
  dependency and nobody else's: Jackson's core for JSON, Woodstox for XML, parquet-java for
  Parquet. A format is added or taken out by adding or taking out a module; the shared formats
  module splits in two in phase 1.
- **A package per format**, `stroom.shapeshifter.format.<name>`, whose public classes are its
  `RecordFormat` and its Guice module and nothing else: the reader, its records and its helpers
  are package-private, as now.
- **A narrow seam, held by a test.** What a plug-in may use, `RecordFormat`, `Records`, the
  stream and the value classes a reader fills, is one engine package, and an architecture test
  fails the build where a format imports any other part of the engine. A seam module of its own
  would need `TypedValue` out of the engine's core, more surgery than the separation is worth
  while a test gives the same discipline.
- **No isolation at run time yet.** The plug-ins share one classloader, so their libraries can
  collide or leak: Woodstox registering itself as the JVM's default StAX implementation in design
  42 step 3b is that, and was accepted. A classloader per plug-in, or shaded libraries, is §10's,
  brought back by the first clash that cannot be accepted.

## 6. What this changes for authoring

*Superseded by design 51 §6.1 and §11.5 steps 5a, 5c and 5d: the picker offers byte patterns, `path`, `value`, `source` and `all`, a named template shown apart with no match; a reader is authored on the call card and its records chosen between by `conditions`; the declared type is `bytes`.*

- An author **reads a format where the data is**: "read this payload as XML, each `Event`" on the
  dispatch, then templates for the kinds of event, chosen by guard. That is how the data is
  described in conversation, and how XSLT is written.
- **One concept goes and one comes** (design 48's budget): the three reader kinds leave the match
  picker, which keeps regex, tree, parts, delimiter, source, all, named and record; the `read` on
  a dispatch arrives, and the stream as a declared type for those who keep one.
- The **sample trial** of a read is the dispatch's: what the read yields over a pasted sample, each
  record marked where it lies.

## 7. Phases

| Phase | What | Gate |
|---|---|---|
| 0 | **The stream.** `TypedValue.Stream`, the `stream` declared type, a source with its access, slicing, length and position, an explicit bounded read; the input as a stream at the root; a byte value as a stream over memory. Nothing reads one yet but the byte loop, which reads the input as it does now. | engine tests; the full suite against the base, the byte rows within their intervals |
| 1 | **The plug-in.** `RecordFormat`, its registry, the Guice multibinding; JSON, XML and Parquet as formats opening streams, each a module and package of its own and the seam held by a test (S9), Parquet spilling a forward source (S4). The native arms still compile, through the new formats. §14 holds its steps. | the corpus; each reader's tests against a stream *Amended by design 51 §3.1 (M1; step 1c): nothing is spilled.* |
| 2 | **The read on the dispatch.** The model's `read`, record modes choosing as S5 rules, the union of fields told to the reader; the native arms and the one-format rule gone; the fixtures rewritten. | the corpus byte for byte; `json_native`, `xml_native` and the parse rows against design 42's readings *Superseded in spelling by design 51 §5.1 and §6.1.* |
| 3 | **Streaming.** JSON and XML read forward from a stream in bounded memory; the 256 MiB limit gone; the parse rows at 1M records, which design 42 3e could not run. | a memory test over an input larger than the heap; the 1M rows |
| 4 | **The editor.** The read on the `apply-templates` card, its form the plug-in's options; the reader kinds out of the picker and the line; the trial of a read. **Built 2026-12-07** in §18's steps, 4a to 4e. | client tests; stories under the leak check *Amended by design 51 §11.5 step 5c: the read left the `apply-templates` card for the call card.* |
| 5 | **Stroom's sources.** The stream store's parts and child streams as seekable streams; the editor's Run over a large native stream, read as a stream and shown in part (design 42 3c's finding). | pipeline tests; a story |
| 6 | **Markers, and matches that outrun the window** (S6 amended, S14, S15). A byte template's captures over a seekable input are windows onto the source, not copies; a delimiter, a take-until or a seek whose end lies past the window is carried across refills by the engine, and the region it spans handed on as a stream; the regex library still sees complete views (D37). §12 holds its steps and their gates. | §12's gates: the cheap check first, then the regex rows, the full suite interleaved, a memory test *Amended by design 51 §8 (2026-12-08): suspended after 6a; 6b to 6d are not built.* |

Avro and protobuf, design 42's phase 4, come after as plug-ins, the first a module adds without
touching the model.

## 8. What would make this a mistake

- **If the byte rows pay for the stream.** A stream is a new kind in `TypedValue`'s sealed set,
  and every switch over values sees it. Design 37 §7 measured what an interface where a final
  class was costs every reference; a sealed variant the hot paths never meet should cost nothing,
  and phase 0's full suite is where that is shown or not.
- **If a forward source is common and a seeking reader is too.** Spilling a Parquet file to disk
  to read its footer doubles its I/O; if Stroom's parser is rarely handed a seekable stream, the
  pipeline should hand it one rather than the reader spill.
- **If authors want a format on the template after all.** A template that is "this JSON" reads
  well when there is one template; the dispatch reads better when there are several. The
  walkthroughs (design 46) are the test, rung by rung, in phase 4.

## 9. Rulings — 2026-12-04, each as proposed

| # | Question | Ruling |
|---|---|---|
| S1 | Where is a reader named? | **On the dispatch**, `apply-templates` with a `read`, the mode's templates `record` matches; the native arms go. The smaller change, a generic `{"read": ...}` match arm on the template, opens the set of formats but keeps one parse per template and no choice between them. *Superseded by design 51 §5.1 (M16, M20; step 3e): a reader is a `call`, `apply-templates` loses `read`, and `record` is a `path` (M17).* |
| S2 | Is the stream a declared type? | **Yes, `stream`**, beside scalar, list, map and set: a window onto a source by position and length, holding no bytes, sliced without copying. The input is one; a held byte value is one over memory. *Superseded by design 51 §4 (M5; step 2a): one `bytes` type; `stream` is no longer read.* |
| S3 | How does a stream become text or bytes? | **Only explicitly, and bounded**: `value-of`, a comparison or a scalar capture of a stream is refused at compile time; a `bytes` reference reads it, up to a limit that is an error past it. Never implicitly materialised. |
| S4 | A reader that must seek, over a source that cannot? | **Spill to a temporary file**, bounded by a configured size, with an INFO saying so; past the bound, an error. The alternatives are to refuse (a Parquet file behind a Reader element could not be read) or to hold it in memory (today's limit, again). *Superseded by design 51 §3.1 (M1; step 1c, 2026-12-08), which withdraws the spill: the caller provides a source that seeks, and the engine refuses a forward one where it must seek.* |
| S5 | What does a mode do with a record? | **Its dispatch strategy, as for bytes**: the first template whose guard takes it, in order; a strict mode says a record none took, a lax one does not. Today's "every template reads every record" stays as what a mode of one template does, and is otherwise gone. *Amended by design 51 §6.3 (M3, M8): `conditions` in the match replace the guard; the strategy's meaning stands.* |
| S6 | Are a byte template's captures over a seekable input markers, not copies? | **Not yet**: groups stay copies (design 37 §5) until a reading shows the byte rows lose nothing; a stream is sliced by explicit position and length meanwhile. Markers are what would let a regex hand a huge payload on without holding it, and are §10's. *Amended 2026-12-04 by the owner, "we ought to plan for regex and markers to handle streams with all of the usual performance and benchmark testing": markers are planned, as phase 6 (§12), gated as the byte path always is; until it lands, groups stay copies.* *Amended by design 51 §8: phase 6 is suspended after 6a.* |
| S7 | What does a format publish? | **Its name, its access, whether it takes a route, its options as name, type and help, and a check**; registered by Guice multibinding under Stroom; the client is told them by the resource and renders the form from them. |
| S8 | What becomes of design 42's open work? | **Its phase 5 is this design's phase 3; its phase 4, Avro and protobuf, comes after as plug-ins; the native arms are removed outright**, nothing kept for compatibility, the fixtures rewritten with their inputs and goldens fixed. |

**Added and ruled 2026-12-04, as proposed:**

| # | Question | Ruling |
|---|---|---|
| S9 | How is a plug-in packaged and kept apart? | **A module per format and a package per format** (§5a), the package's only public classes its `RecordFormat` and Guice module; the seam one engine package, **held by an architecture test** rather than a module of its own; **no classloader isolation yet**, §10's when a library clash cannot be accepted. |

## 11. Phase 0, in steps — proposed and ruled 2026-12-04

The stream, and nothing reading it but the byte loop. One commit a step.

**What the input is, in this phase.** The input is no value today: the document template's
`apply-templates` over group 0 is where the run puts the root loop over the input stream
(`Run.dispatchInput`, design 29 §3.5), and its prologue's group 0 is empty. Phase 0 makes that
loop read a stream source, memory or forward, where it reads an `InputStream` now; it gives a
configuration no new way to reach the input. The root becomes a stream a configuration can hand
on in phase 2, where `read` on the document's dispatch is how a native root is spelt (§4.4). A
forward input read by a prologue as well as the loop would be read twice, which phase 0 has no
reason to allow.

| Step | What | Where it bears | Gate |
|---|---|---|---|
| 0a | **The value.** `TypedValue.Stream` in the sealed set: a `StreamSource` (memory over an array; forward over an `InputStream`; each saying its access and, where it knows, its length), a start and a length. Slicing, its length, a forward reader from its start. Every switch over values says what a stream is to it: asked for text, bytes or a number it refuses, as a list or a map does, the compile having refused the use first (0b, S3). **Built 2026-12-04** (below) | `TypedValue`, the ten classes that switch over it | engine tests; javap of `Body`, `Level` and `CompiledRefs` against the base, no hot method across an inlining limit |
| 0b | **The declared type.** `stream` beside scalar, list, map and set: read and written, `TestEveryVariant`; a capture into one makes a stream over the bytes captured; `ReferenceCheck` refuses at compile time what S3 refuses, naming the use; the accessors of Q-S11. The editor's declaration form offers the type (Q-S13). **Built 2026-12-04** (below) | config (GWT compiles it), engine compile, client | config and engine `check`, client tests, the declarations stories |
| 0c | **A stream handed to bytes.** `apply-templates` over a stream into a byte mode runs the byte loop through a window over it (design 23's contract): memory is the window, however long the stream. The root loop reads its input as a stream source (above). A length adjusted for its own header, `{"label": "len", "minus": 2}` (S16). **Built 2026-12-04** (below) | `Body`'s apply, `Level.stream`, `Run.dispatchInput`; the match model's `Length`, `MatchCompiler`, `Level`'s lengths | engine tests; a memory test handing a stream larger than the heap to a byte mode; §13's E1, E3, E4, E5 and E7 (S17) |
| 0c+ | **The depth limit says so** (S19). An `apply-templates` that would go past its `max_depth` is an ERROR naming the template that holds it, the limit and the mode, once for each dispatch that reaches it with something to hand on, under the directive's `ignore_errors` gate, inherited, as a record nothing matched is: a chain that ends at the limit, nothing or only whitespace left, says nothing. **Built 2026-12-04** (§13.5) | `Body`'s three applies; `CompiledOp.Apply` carries its template's name | engine tests; the corpus, which no fixture's chain reaches |
| 0d | **The gate.** The full suite at the base and the head, interleaved where it reads a difference (design/benchmarks' rule); the byte rows within their 99.9% intervals. A row outside is the step that cost it, found before going on. **Run 2026-12-04** (design/benchmarks/points.md, "Design 50 phase 0"): every run row holds, interleaved; the compile rows of small configurations pay about 100 ns a compile, 5% on `csv_header`, bisected to 0b's reference checks, recorded rather than chased | design/benchmarks | the full suite |

**0a as built, 2026-12-04.** `StreamSource` is the engine's, in its value package, with its two
sources: `memory`, a region of an array, seekable and of known length, opened as often as asked;
and `forward`, an input read once in order, of unknown length, which passes over the bytes before
a place it is opened at and refuses a place it has read past, saying which. `TypedValue.Stream` is
a final class in the sealed set, a source, a start and a length or none: `over` a source, `of` an
array's region, `slice` without reading or copying, refused outside a stream of known length;
`open` a reader bounded to its window; and `read(limit)`, its bytes whole where they are no more
than the limit and null where they are, the caller to say why (S10). Two streams are equal as the
same window onto the same source, an array being the same only as itself. Asked for text or bytes
it refuses as a collection does, naming the bounded read; for a number or a truth it is nothing.

Every switch over values compiled unchanged: each has a default, and a stream takes it. What keeps
one from a default that would read it is 0b's refusals at compile time, and storing a variable
keeps an immutable value as it is. The one place a stream could reach unguarded is the trace,
which renders every capture's value for the editor: it shows a stream by what it is a window onto,
"stream of 10 bytes from byte 10 of memory of 20 bytes", typed `stream`, and never reads it.
`Level` and `CompiledRefs` are untouched, and a variant of a sealed type changes no switch that
does not name it, so no hot method moved; `Body` took one refusal in review, below.

A review found five things that would bite once 0b makes streams, and five smaller, fixed with it
and each pinned by a test that failed before: a slice's bound summed and so wrapped round for a
count near a long's range, and is now counted from what is left; the bounded reader passed `mark`
and `reset` through without restoring its count, and now has no mark; a second reader opened on an
input read in order read the first's bytes in silence, and now supersedes it, the first refusing
its next read; a memory source made by its record's constructor skipped the range check, which a
backwards region read as unknown length; a slice of known length whose source ends early read
short in silence, and is now an error saying where it ended; a negative limit is refused by name;
a read of no bytes at the window's end is no bytes, not the end; and a stream is refused as a map
key, a set member and a cast, where a collection is. A read past its limit of a forward stream of
unknown length uses the stream up, the bytes it took to know being the read's: S10 makes past the
limit an error, so nothing is given back, and a test says so. 20 tests.

The refusals put code where 0a had put none, so the cheap check ran on each (javap, against the
JIT's limits): `Body.put`, which now refuses a stream as a key after a collection, is 669 bytes and
`Comparisons.cast` 436, both past the 325 a hot method is inlined within, as they were before; and
`Collection.scalar`, which every map put and set add calls, grew past the 35 bytes that inline
anywhere until its refusal moved to a cold method of its own, leaving it at 22. 0d's suite is
where `log_sessions`, the row that puts on every record, says whether anything moved.

**0b as built, 2026-12-04.** `stream` is the fifth declared type, read and written as the others,
and `TestEveryVariant` round-trips it with the three accessors. The accessors are the existing
`Accessor`'s kinds, `SLICE` and `BYTES` beside `SIZE`, so every layer that walks an accessor walks
them: `{"slice": {"of": "payload", "from": 2, "length": 3}}`, its length left out for the rest of
the stream, the start in the accessor's key; and `{"bytes": {"of": "payload", "limit": 1048576}}`,
the limit required and a count of bytes (S10). `size` of a stream is its length, absent where its
source has not said.

**At run time.** A capture into a stream holds a stream: a stream or a slice it is handed as the
window it is, unread; bytes as a stream over them, held already and so read from memory; anything
else as its UTF-8 bytes. **A stream carries the encoding its bytes are text in**, a capture's being
the capture's, so `bytes` gives back the text they were: a windows-1252 feed, matched as it is,
reads back `café €1` as written, where tagging the bytes UTF-8 would have garbled them. A read past
its limit, a slice outside its stream, or a source ending short of a length it knew is a
`StreamRefused`, which the run reports FATAL and ends on, as a misplaced write does: what the
configuration asked for cannot be given, and writing on without it would leave a hole.

**At compile time** (S3), each refusal naming the template and the name: a stream, or a slice of
one, where text is wanted (`value-of`, a comparison, a scalar's capture, `exists`, as a
collection is refused there); as a value a list, a map, a call or an `apply-templates` holds (the
last lifted for dispatch in 0c); a collection's accessor of one (`get`, `for-each`); a `variable`
writing a body into one; a cast on a capture into one, which has nothing to convert. A stream goes
where a stream is wanted: into a capture into a stream, and as the stream `size`, `slice` and
`bytes` read. A capture's select is judged once every declaration is known, since its target may be
declared by a template compiled after it.

**The editor** offers `stream` in the declaration form's picker, which lists every type, its help
now saying what a stream is; a story declares one. 6 engine tests (`TestStreamReferences`), the
config's round trip, and the story.

**Review fixes, 2026-12-04.** A review found eight things; seven were real, and are fixed with
tests that failed before them.
- `slice` and `bytes` read nothing but a stream's name or a slice of one, refused when the
  configuration compiles where they would have read a match's group as nothing.
- An accessor's stream is the whole of its reference: `size` of a stream beside text is refused as
  a stream where text is wanted, where it had thrown at run time.
- A slice's length written as −1 is refused at run time; it was `StreamSource.UNKNOWN`, read as
  the rest of the stream.
- A slice whose start or length reads as no whole number ends the run naming it, where it had cut
  nothing and left a hole for `bytes` to write.
- A source failing under `bytes` is the stream's refusal, not the input's.
- The trace is handed a capture into a stream as the stream, not the text it never reads.
- The editor's text form spells a slice's length and bytes' limit, `slice(payload, 2, 3)` and
  `bytes(payload, 1048576)`, and reads them back; it had dropped both.

The eighth, an indexed stream read said to crash the run, was already refused at compile time,
since an index is a list's; a test now pins it.

**0c as built, 2026-12-04.** `apply-templates` hands a stream to a byte mode. `Body.apply` tests
for one after bytes, so the usual content pays nothing for it, and goes one of two ways:
- **A stream over bytes held**, every stream a configuration can make in phase 0, is dispatched
  where its bytes lie, as a value's are: its groups are slices of them, nothing is copied, and the
  level is the one bytes get.
- **Any other stream** is read through a window of the source's buffer size (`InputWindow.handed`,
  which reads no byte-order mark, the payload's front being its format's to say), by
  `Level.stream`, which now takes the level's depth and whether its offsets are the input's. Memory
  is the window however long the stream: a test hands a byte mode a gibibyte in records of 64 KiB
  through a window of 128 KiB, in a second, the source never asked for more than the window holds. `classify` and `any` read their content
  whole, so a stream not held is refused them by name; the source's failures are the stream's
  refusal, not the input's.

The compile lets a stream, a bare name or a slice, be an apply's select into a byte mode. Into a
mode of records or a format it is refused, naming the mode and phase 2. The root reads its input
through a forward `StreamSource`, which phase 2 hands to a configuration.

**S16** is a length's `minus`, on a label or a variable, none fewer than 0, written only where it
is not 0; `Matching.length` takes it away, and a length below none fails the match as a negative one
did. The editor's part form spells it `len - 2` and reads it back, a name holding a minus sign of
its own staying a name.

**§13's scenarios**, E1, E3, E4, E5 and E7 (`TestFormatsReadFromTheEnd`), run over the file
captured whole into a stream. Their inputs are built in the test, byte by byte as each format
spells them, where §13.2 said a generator would make them once and check them in: the builder is
the generator, and is as fixed as a file would be, with no binary in the tree to keep in step with
it. Two findings:
- **A chain of offsets that loops ends silently.** `apply-templates` stops at its depth limit, 64
  by default, without a word, though the model's own javadoc calls passing it "an error". E7a
  pins what happens, 30 turns of the loop, and §13.2's "`maxDepth`'s FATAL" is not what the
  engine does. Reaching it is now an ERROR, in a step of its own after 0c (§13.5, S19).
- **G2 is answered for scalars and streams.** A template a dispatch reaches reads and captures
  into names its caller declared, since a declaration's scope is its template's execution and the
  dispatch runs inside it: E1's trailer reads the caller's `file` and `at`, and E5's end record
  captures the directory's place into the caller's names. E2's map is phase 2's.

**0c's review fixes, 2026-12-04.** Seven, each a bug with a test that failed before it.
- The part form read a name ending in a minus and digits, `field-1`, as `field` less 1, and
  saved it so: only ` - N`, spaced as the form writes it, is taken away now.
- A stream that reached a mode of records or a format at run time, as a function's value bound to
  a scalar can, threw out of the run; it is the stream refusal now, naming the mode and phase 2.
- A source failing as it opens, or ending short of the length its stream knows, is the stream's
  refusal; the first had been said as the input failing, the second read as if it were all.
- A record larger than the window of a handed stream says it is the stream's, not the input's.
- The window's test reads a fixed gibibyte, and checks the source is never asked for more than a
  window holds, so its cost no longer follows the heap the build gives it; that, not the heap's
  size, is what shows memory is the window.
- `CompiledLength`'s javadoc is `///`, its components named.

**Rulings, 2026-12-04**: each as proposed.

| # | Question | Ruling |
|---|---|---|
| S10 | How is the bound on an explicit read spelt? | **On the read itself**: `{"bytes": {"of": "payload", "limit": 1048576}}`, the limit required, an error past it naming the stream's length. A project-wide default would make the bound something an author never sees until it bites. |
| S11 | What can a configuration ask of a stream in phase 0? | **Three accessors**: `size` its length in bytes where known (absent where the source has not said), as `size` is a collection's; `slice`, `{"slice": {"of": ..., "from": n, "length": m}}`, another stream; and `bytes`, the bounded read. Its position in the source stays the engine's until a reader needs it. |
| S12 | Is the input a stream a configuration can reach in phase 0? | **No**: the root loop reads a stream source inside the run, and a configuration reaches the input as a stream in phase 2, through `read` on the document's dispatch. A forward input read by a prologue would be read twice. *Amended by design 51 §5.1: the input is the document's group 0 handed to a reader's `call`, not a `read`.* |
| S13 | Does the editor offer `stream` in phase 0? | **Yes, in the declaration form's type picker**: a declared type the editor cannot show is a configuration it cannot open. The rest of the editor's part waits for phase 4. *Superseded by design 51 §11.5 step 5d: the picker offers `bytes`.* |

## 12. Phase 6, markers and matches that outrun the window — proposed and ruled 2026-12-04

*Amended by design 51 §8 (2026-12-08): suspended after 6a, whose note (§12.1) stands; 6b to 6d are not built. Since design 54 §1 and §9 Q5 (2026-12-18) a root match that reaches the end of a full buffer with input unread is FATAL whatever its shape: a record larger than the buffer is refused, not carried.*

The byte path meets streams in two ways phases 0 to 5 leave alone. **A capture is a copy**: a regex
that finds a payload copies it out of the window, so handing a large one on costs its size twice
and a window's worth of memory at least. **A match must fit the window**: a payload longer than the
buffer cannot be matched at all (design 23's contract, DS3's). Phase 6 is about both, and keeps
D37: the library matches complete views, and what crosses a refill is the engine's.

| Step | What | Gate |
|---|---|---|
| 6a | **The cheap check.** Before any code: what a group is in `Level` and `Body` (design 37 §5's `ByteSource`, copying or slicing), which methods a marker would widen, and `PrintInlining` on the regex rows and the byte rows at the base, so the benchmark is asked only what the compiler cannot answer. A design note of what a marker costs where, or a stop if the compiler refutes it (the standing rule). | a note in this section |
| 6b | **Markers.** A capture over a seekable input is a `TypedValue.Stream` onto the source, its start and length the match's, read from the source when a body reads it; over a forward input, or where the template's body reads the group as text at once, it stays a copy. `ByteSource` gains the marking source beside copying and slicing. | `PrintInlining` of the hot methods against the base; the full suite at the base and the head, five forks, interleaved by round with the order alternated; the regex rows unchanged; every byte row within its 99.9% interval *Amended by design 51 §8: suspended, not built.* |
| 6c | **Matches that outrun the window.** A delimiter, a take-until or a seek whose end lies past the buffer is carried across refills by the engine: what it spans is not held, only where it started and what of its end delimiter has been seen, and the span is handed on as a stream over the source, a marker where it is seekable and a forward slice where it is not. A regex whose match outruns the window still fails as DS3's does; S14 asks whether that stays. | a memory test, a payload larger than the heap between two delimiters, handed to a reader; the byte rows as 6b; a new row, a payload of a gigabyte found and handed on *Amended by design 51 §8: suspended, not built.* |
| 6d | **The reading.** What markers and spans save, measured: a row that hands a large payload to a reader, against itself at the base, where it copies; the whole suite once more in an evening, filed in `design/benchmarks`. | the full suite; the new rows *Amended by design 51 §8: suspended, not built.* |

**Rulings, 2026-12-04**: each as proposed.

| # | Question | Ruling |
|---|---|---|
| S14 | Does a regex ever match across a refill? | **No: D37 holds.** The library matches complete views; the engine carries delimiters, take-untils and seeks across refills (6c), whose ends are literals or bounded patterns it can search for piece by piece. A general regex whose match outruns the window fails as DS3's does. Reopening D37 for a resumable matcher (the Pike VM, held in escrow) is the alternative, and would put state back on the signatures that measured −8.6%. *Superseded in part by design 54 §1 and §9 Q5 (2026-12-18; design 57 Q10): the engine carries nothing across refills (6c is not built), and a root match that reaches the end of a full buffer with input unread is FATAL whatever its shape. That a regex never matches across a refill stands.* |
| S15 | Where does phase 6 sit? | **After phase 5**: markers pay off over a seekable input, and phase 5 is where Stroom's seekable sources arrive; phases 0 to 4 do not need them. *Amended by design 51 §8: 6b to 6d are suspended.* |

### 12.1 The cheap check (6a), 2026-12-07

**What a group is.** Every group a byte template makes is made by one call, `ByteSource.slice`,
at eight sites: in `Level`, `regexMatch`, `partsMatch`, `literal`, `take` and the `All` arm of
`match`; in `Splitter`, two in `splitOnByte` and one in `build`. The source is a `Copying` over bytes that move (the input window, a whole-buffer
chunk, the compacting buffer of an `ANY` level) and a `Slicing` over bytes that do not (a value
a nested match runs over; since 5c, a watched run's window too). `ByteSource` is sealed at those
two on purpose (design 37 §5).

**What the compiler does with it**, `PrintInlining` at `396a18ffed` on six rows, one fork each
after warm-up:

| Row | `regexMatch`'s group site | `partsMatch`'s | `take`'s |
|---|---|---|---|
| `regex_lines` | `Slicing` only, inlined | | |
| `win_sec` | `Copying` 2%, `Slicing` 98%: bimorphic, both inlined | | |
| `progressive_text` | `Copying` only (1.6M calls), inlined | | |
| `json_in_log_line` | `Copying` only, inlined | | |
| `avro_users` | | `Copying` 3 in 27,853, `Slicing` the rest: both inlined | `Slicing` only, inlined |

`regexMatch` (177 bytes) and `partsMatch` (282) are compiled as units of their own, `match` (289)
failing to take them in as "too large" or "already compiled into a big method", so each group
site's type profile is one per JVM: every template of every pipeline the JVM runs adds to it.
C2 records two receivers a site (`TypeProfileWidth=2`) and inlines both (`UseBimorphicInlining`).
A third class seen at a site makes it megamorphic: only a receiver of 90% or more of the calls
(`TypeProfileMajorReceiverPercent`) is still inlined, behind a guard, and the rest go through the
interface's itable.

**What that says about 6b as written.** "`ByteSource` gains the marking source beside copying and
slicing" is refuted before it is measured. A marking source would be a third receiver at the
sites above, and since the profile is the JVM's, a Stroom node running feeds read in order (copies)
beside stored parts that seek (markers), and nested matches (slices) under both, would pollute
every one of them for every pipeline, including those that never mark. Whether one receiver keeps
90% there depends on the node's mix of feeds, which no benchmark here can stand in for. And
`regexMatch` cannot take the choice inside itself: design 37's 3d grew it from 177 to 261 bytes
and read `win_sec` −6% to −10%.

**Where a marker would be made instead.** Which groups are handed on whole, captured as a
`stream` or dispatched to a reader, is known when the project compiles, so the marker can be made
at a site of its own, by a match variant that only such a template compiles to, from what the
level already holds: the window's source and its offset in it (`inputBase`, `InputWindow.offsetOf`).
`ByteSource` stays at two classes, and the methods holding the eight sites are not touched. The
benchmark then has one question, whether the extra arm in `match`'s switch costs the byte rows
anything, which 6b's gate already asks; `PrintInlining` of the group sites against the base should
show the same profiles.

**Where a marker would pay, as Stroom stands.** Only over a seekable input, and since 5b the parser
hands the engine a stored part as a source that seeks only where the document reads its input
itself as a binary format; a run through the window, every regex root over a text feed, is read in
order, so that its events are located by the input's lines (`ShapeshifterReader.storedPart`). A
regex capture over the window, the case §12 opens with, cannot be a marker in production today:
markers would reach byte modes reading a stream under a seekable binary root, and the editor's
preview, which runs every record over its source (5c). Making text roots over stored parts seek,
with their events located some other way, is what would bring the text case in, and is a step of
its own.

**So the note stops 6b as written** (the standing rule: a mechanism the compiler refutes is not
benchmarked). What it would go ahead as, if it goes ahead: markers made at their own site, by
templates that hand a group on whole, over a seekable input, `ByteSource` untouched; and with
the reach above stated, whether that is worth building before the text case is, is the owner's
question. 6c, spans that outrun the window, does not depend on it: a span carried across refills
is a stream over the source either way, a marker where the source seeks and a forward slice where
it does not.

## 13. Formats read from the end — proposed and ruled 2026-12-04

Many binary formats are not read front to back. A trailer at the end of the file says where the
index or the data dictionary is, and that says where the records are. Parquet's footer, a ZIP's
central directory and a JPEG's EXIF block, with its offsets into itself, all work this way. These
are the scenarios that show whether streams make such formats readable by configuration, not only
by a native reader.

### 13.1 How a configuration does it

No new primitive is needed. Each move is one this design already has:

| The move | How it is spelt |
|---|---|
| **Find the end** | `size` of the stream (S11) |
| **Work out a position**, such as the last 8 bytes | `subtract` (design 17 §5) into a variable: `size` minus 8 |
| **Jump there** | `slice` from that position, for a length: another stream, nothing read |
| **Read the long there** | `apply-templates` over the slice into a byte mode (0c), whose sequence `read`s an `int64le` (design 39) and captures it |
| **Jump back** to where it points | `slice` again from the captured offset, and dispatch that |
| **Follow a chain of offsets** | the same, recursively, `apply-templates` within the dispatched template; the directive's `maxDepth` ends a chain that loops |

**A slice is the jump, and a match never moves backwards.** Inside a match, `seek` stays
forward-only, from the cursor or the match's start (`Matching.seek`). Moving backwards means making
another slice and dispatching it, so every part of a match still reads one complete view (D37).
Offsets that are relative to a header, as EXIF's are to the TIFF header, become offsets from 0
once the header is sliced out, so an absolute `seek` inside the slice lands where the format
means.

*Amended by design 51 §3.1 (M1): over a forward input nothing is spilled; the caller provides a source that seeks, or the run is refused before it reads.*

**It needs a source that can be read out of order.** A memory source can, so the scenarios run
over a captured payload as soon as 0c lands. The run's input is reachable as a stream from phase 2
(S12). Over a forward input, S4 spills to a temporary file and says so. Stroom's stream store is
seekable from phase 5, and that is where reading only the end of a large file starts to pay.

### 13.2 The scenarios

The inputs are built byte by byte in the test, as each format spells them (0c as built), and are
as fixed as the corpus's.

| # | Scenario | What the file holds | What the configuration does | Proves |
|---|---|---|---|---|
| E1 | **A trailer long** | records, then a dictionary, then an 8-byte `int64le` holding the dictionary's offset | `size`, then minus 8, then slice and `read` the long, then slice the dictionary and dispatch it | the core move: end of file, back 8, read, jump |
| E2 | **A data dictionary at the end** | fixed-width records at the start, whose field names and widths are only in the trailing dictionary | reads the dictionary first into a declared map, then dispatches the records, each field named and sized from the map | a result read at the end steering the decoding of the start (§13.3, G2) |
| E3 | **JPEG EXIF, little-endian** | SOI, an APP0, an APP1 holding `Exif\0\0` and a TIFF header `II`, IFD0 with Make, Model and an EXIF IFD pointer (tag 0x8769), and that IFD's DateTimeOriginal | walks the segments by their `uint16be` lengths to APP1, slices the TIFF header out, reads IFD0's offset, then reads its 12-byte entries; a value longer than 4 bytes is fetched by its offset; follows 0x8769 to the EXIF IFD | offsets relative to a header, chained IFDs, values out of line |
| E4 | **JPEG EXIF, big-endian** | E3's content with `MM` | the same, the byte order chosen by a guard on the header's first two bytes, one mode per order | one configuration for both byte orders |
| E5 | **A ZIP's central directory** | three stored entries, then the central directory, then the end-of-central-directory record with a 20-byte comment | slices the last 65,557 bytes at most, finds the `PK\5\6` signature in them, the last one winning, then reads the directory's offset and size, then each entry and the local header it points to | searching backwards: the end record's place depends on the comment's length |
| E6 | **Parquet's footer, by configuration** | a fixture from design 42's corpus | reads `PAR1` and the footer's length at size − 8, then slices the footer | the configuration's arithmetic agrees with the native reader's, on a real file |
| E7 | **Hostile offsets** | E3 with its next-IFD offset pointing at itself; E3 with a value's offset past the end; E5 with a directory larger than the file | runs E3 and E5's configurations | the loop ends at the depth limit, not in a stack overflow (silently, as built: §13.5); a slice past the end ends the run with the stream refusal naming it (0b); nothing is read past a stream's end *Amended by §13.5 (S19, built 2026-12-04): reaching the depth limit is an ERROR, not silent.* |
| E8 | **Only the end is read** | E1's layout, 1 GiB, generated by a test `StreamSource` that holds nothing and counts the bytes asked of it | runs E1's configuration over it as the input | bytes read are the header, the trailer and the dictionary, under 64 KiB; heap stays flat |
| E9 | **The end of a forward input** | E1 over a forward source | runs E1's configuration | S4: spilled, with its INFO; past the spill bound, the error naming it *Superseded by design 51 §3.1 (M1): nothing is spilled; a forward source is refused where the project seeks.* |

### 13.3 What the scenarios find missing

Writing E1 to E5 against the vocabulary found three gaps. Each is proposed with the change it
would need, and none is built until it is ruled.

- **G1, lengths that count their own header.** A JPEG segment's `uint16be` length includes its
  own two bytes, as do many tag-length-value formats. A `take`'s length is a literal, a label or
  a variable, with no arithmetic, so "the label minus 2" cannot be said inside a match.
  *Proposed:* a length gains an optional adjustment, `{"label": "len", "minus": 2}`, judged at
  compile time to be a literal.
- **G2, a result coming back from a dispatch.** E2 reads the dictionary in one dispatch and
  decodes the records in the next. The dictionary has to reach the second: a `variable` whose body
  dispatches, its templates capturing into the declared map, is the mechanism the vocabulary
  suggests (a collection promoted out of the variable's scope, `Body` 1149). Whether a capture in
  a dispatched template reaches the caller's declaration is to be proved by E2 first. If it does
  not, the change is a ruling of its own. *Proved 2026-12-05 (2b), with nothing changed:* E2's
  dictionary template captures into the document's declared list and maps, and the rows read
  after it are cut by them, over a capture and over the input as a stream.
- **G3, the arithmetic is wordy.** "size minus 8" is a `subtract` into a variable before the
  slice that reads it. It works. *Proposed:* nothing now; a negative `from` counting from the end
  would be the sugar, and is left out, because S10's spirit is that a read says plainly what it
  reads.

Searching backwards, E5, needs nothing new: the tail is sliced, every signature in it is matched,
and a scalar capture keeps the last.

### 13.4 Where each lands

| Phase | Scenarios | Gate |
|---|---|---|
| 0c | G1's adjustment (S16); then E1, E3, E4, E5 and E7, over a stream captured from a small document holding the binary as its payload, a memory source | engine tests, the fixtures' goldens |
| 2 | E1 to E7 over the input as a stream (`read` on the document's dispatch), E2 once G2 is answered; E6 against the native Parquet reader | the corpus, the fixtures |
| 3 | E9's spill, over the input as a forward stream (Q-P5) | engine tests |
| 5 | E8 over a seekable test source, then over Stroom's stream store | the bytes-read count, a heap bound; an `EngineBenchmark` row, `trailer_seek`, at 1 MiB, 100 MiB and 1 GiB, whose time is flat across the three, filed in `design/benchmarks` |

**Rulings, 2026-12-04**: each as proposed.

| # | Question | Ruling |
|---|---|---|
| S16 | How does a configuration say a length that counts its own header (G1)? | **An adjustment on the length**, `{"label": "len", "minus": 2}`, a literal judged at compile time; a length adjusted below zero fails the match, as a negative one does now. It lands in 0c, so E3 and E4 walk a JPEG's segments as the format spells them. General arithmetic in a length was declined, because it would turn the match vocabulary into an expression language. |
| S17 | When are the scenarios written? | **Each with its phase** (§13.4): E1, E3, E4, E5 and E7 in 0c's tests, E2, E6 and E9 in phase 2, E8 and `trailer_seek` in phase 5, each part of that phase's gate. *Amended 2026-12-05 (Q-P5): E9 moves to phase 3, where the root is first a forward stream and the spill is wired.* |
| S18 | Does `slice` take a negative `from`, counting from the end (G3)? | **No**: `size`, `subtract`, then `slice`. A read says plainly where it reads (S10's spirit), and a negative offset out of bad data is refused rather than silently reading the end. |

### 13.5 A chain that reaches the depth limit — proposed and ruled 2026-12-04

`apply-templates` returns without a word at its `max_depth`, 64 by default (`Body.apply`), though
`ApplyDirective`'s javadoc says passing it "is an error". For a format read by its offsets, a chain
that loops is hostile or corrupt input, and a run that stops following it silently writes output
that looks whole. *Proposed:* reaching the limit is an ERROR naming the template and the depth,
once per dispatch that reaches it, under the directive's `ignore_errors` gate as an unmatched
record's is; the corpus is run first to show whether any fixture reaches it.

**Ruling S19, 2026-12-04**: as proposed, as **a step of its own after 0c**, so 0c stays as it was
reviewed. E7a's assertion becomes the ERROR when it lands.

**Built 2026-12-04.** The message is *Template 'peel' reached apply-templates' max_depth of 6
dispatching to mode 'chain': what it would have dispatched is not read*. The template is the one
whose body holds the apply, which `CompiledOp.Apply` now carries from the compile, since a body does
not know which template runs it. The corpus passed unchanged: no fixture's chain reaches its limit.
E7a now expects four: at the limit stand two IFDs, the looping IFD0 and the EXIF IFD its pointer
entry leads to, and each says so for both its dispatches, entries and next. "Once for each dispatch
that reaches it" is that literally, so a tree that reaches the limit along many branches says so
for each; a run's messages are bounded already by what it can reach. Its review moved the test
after the select: tested first, it called a chain that ended exactly at the limit, with nothing
left to hand on, one that had left something unread.

## 14. Phase 1, in steps — proposed and ruled 2026-12-04

The plug-in, and the native arms compiling through it. One commit a step. Nothing a configuration
says changes: the `json`, `xml` and `parquet` arms stay in the model until phase 2, each compiling
to the registered format of its name, so the corpus holds byte for byte throughout.

**What a reader is handed, in this phase.** `RecordReader.open` takes a `TypedValue.Stream`, so the
contract is phase 3's from the start. What a reader does with it is not yet: the level still holds
the region it reads (a capture, a value, or the root's input up to `Run.STREAM_ROOT_LIMIT`), and
hands a stream over memory onto it. A reader that reads whole asks the seam for the stream's bytes
held (P1), which for a stream over memory is the array it is over, not a copy, so the readers'
rows pay nothing for the new contract. Parquet, which seeks, holds the stream whole too until 1d,
where a stream that cannot seek is spilled to a file for it and it reads that file as it seeks.
Records' offsets, `start` and `end`, are from the stream's start.

| Step | What | Where it bears | Gate |
|---|---|---|---|
| 1a | **The seam.** An engine package, `engine.format`, holding `RecordFormat` (a name, its access, whether it takes a route, its options, a check, and a reader for a template), `FormatOption` (a name, a type, help), `RecordReader` (one template's reader, made once at compile, opening a stream), `Records`, and `FormatRegistry` keyed by name, built from formats rather than factories. A format checks the options it is given at compile time, and none takes one yet; the route checks stay on the model's arms, where the editor shows them as the route is typed, until phase 2 takes the arms away and they move into their formats. `MatchCompiler` finds a native arm's format by its name. JSON, XML and Parquet become `RecordFormat`s opening streams, where they are today. **Built 2026-12-04**: a reader that reads whole opens through `WholeStream`, which hands a stream over memory on as the region of the array it is over and reads any other up to 256 MiB, a stream past the limit, or read past or short, being one record that cannot be read (`Records.unreadable`), and a source that fails to read the input's failure, thrown on to end the run (amended 2026-12-05, after phase 1's review: under `ignore_errors` an unreadable record is skipped, and a failing disk is not bad content); records are placed from the stream's start, and the level adds the region's. Registering two formats of one name is refused where it replaced. | engine `match` and `compile`, `Level.records`; the three formats' entry classes and readers | engine and formats `check`; the corpus; each reader's tests against a stream over memory, a slice of one included |
| 1b | **A module and a package per format** (S9). `stroom-shapeshifter-format-json`, `-format-xml` and `-format-parquet`, packages `stroom.shapeshifter.format.<name>`, each public in its `RecordFormat` and its Guice module (1c) alone; the shared formats module goes. **The seam held by a test** (P2). **Built 2026-12-04**: one test, the engine's `TestFormatSeam`, holds every module the build includes named `stroom-shapeshifter-format-*`, rather than a copy in each, so a format added later is held without a test of its own. It reads their compiled classes with the JDK's `java.lang.classfile`: every class a class uses, in code, a signature or a type argument, is in its constant pool, and a comment or text never is; what a class file does not keep is a compile-time constant the compiler copied in. Each module is pinned to its package, `stroom.shapeshifter.format.<name>` from its name, and every class must lie in it or below; a type is shown where it and every type it is nested in are public, read from the InnerClasses attribute; a format or a Guice module is found through the module's own supertypes; text a string literal holds is no reference. It runs as the engine's `formatSeam` task, handed each format's compiled classes from its source set when it runs, which each format module's `check` depends on, and allows a Guice module beside the `RecordFormat` (1c). Seen failing, through the formats' own `check`, on `engine.exec.Run` used in `JsonReader` and on a public class nested in `XmlFormat`. | settings.gradle, the three modules, their dependants (pipeline, engine tests, xmlbench) | each module's `check`; the seam test seen failing on an import planted outside the seam |
| 1c | **The multibinding** (S7). Each format's module contributes it to a `Multibinder<RecordFormat>`; the pipeline's `FormatRegistry` is built from the set, injected where `ShapeshifterFormats.REGISTRY` is read now (`CompiledProjects`, the resource's validate and Run); the constant goes. Stroom's three module lists install the three formats. **Built 2026-12-04**: each format's module, `JsonFormatModule`, `XmlFormatModule`, `ParquetFormatModule`, adds its format to the set, which `ShapeshifterModule` declares so that a Stroom installing none has none; `StroomFormats`, the counterpart of `StroomFunctionLibrary`, builds the registry once, and the parser factory pool and the resource are handed it. The pipeline's main code names no format and no longer depends on one: `stroom-app` and `stroom-headless` do, and install them. A module installed twice is one format. | pipeline; `CoreModule`, `CliModule`, `MockServiceModule` | pipeline tests; a test that a format bound by a module of its own reaches a compile |
| 1d | **Spilling** (S4, P3). Where a format that seeks is handed a forward stream, the engine copies it to a temporary file, up to a bound, with an INFO saying how much and why, and hands the format a stream over the file; past the bound, an ERROR naming it, and the reading does not start. Nothing hands one yet, the root holding its input whole until phase 3, so it is tested directly and wired where phase 3 opens a stream on the input. **Built 2026-12-05**: `StreamSource.file`, a file read from any place, each reader a channel of its own that stops at the source's length; `Spill`, in `engine.exec` rather than the seam, since the engine spills and no format may, made for a run with a directory and a bound and closed by it: a stream that seeks and knows its length is handed on as it is, and any other is copied up to one byte past the bound, an INFO saying how much, the stream over the file keeping the encoding. Past the bound is an ERROR and the copy is deleted at once, and a stream known to be past it is refused with nothing copied; one that ends short of a length it knows is an ERROR too; a directory that cannot take the file is an ERROR too; a read that fails is the input's failure, thrown on, and its part copy deleted when the spill closes. Parquet reads a stream that seeks and is not over memory by seeking in it (`ParquetStream`), footer first and only the columns asked, so a spilled file is never held; its source failing to read is thrown on, as the spill's is, and only content that will not parse is an unreadable record. The run's services, Stroom's temporary directory and the bound's config property are phase 3's, where they are first read: built now, they would be configuration nothing reads. | engine `format`, a file source beside memory and forward; the run's services for the directory and the bound; Stroom's temporary directory and a config property | engine tests: spilled and read, the bound met and passed, the file gone after the reading, a run ended by an error included *Superseded by design 51 §3.1 (M1; step 1c, 2026-12-08): `Spill` is gone from the engine.* |
| 1e | **The gate.** The parse rows that read a format (`json_native`, `xml_native`, the Parquet rows) and `json_in_log_line`, interleaved against the base; each within its interval. **Run 2026-12-05** (design/benchmarks/points.md, "Design 50 phase 1"): `json_native`, `xml_native` and `json_in_log_line`, a row added for the gate, interleaved three rounds against `57ecdd80ee`; every row holds, no sign kept and every interval overlapping. No Parquet row exists, its one fixture being 1 KB; phase 3 adds one over a generated file, where the spill and the seeking reader are first run. | design/benchmarks | those rows |

**Ruled 2026-12-04, each as proposed:**

| # | Question | Ruling |
|---|---|---|
| P1 | Does a reader read its stream whole in phase 1? | **Yes, JSON and XML until phase 3**: they ask the seam for the stream's bytes held, the array itself for a stream over memory, so the parse rows pay nothing; streaming is phase 3's, with its memory test and the 1M rows. |
| P2 | What may a format import? | **The seam package and a named few**: `engine.format`, and `TypedValue`, `StreamSource`, `Encoding` and the model's `Route`, nothing moved; the test scans each format's sources for imports, no new dependency. |
| P3 | When is the spill built? | **In phase 1, wired in phase 3**: 1d builds it as S4 rules, tested directly, and phase 3 wires it where the root becomes a stream. *Superseded by design 51 §3.1 (M1; step 1c): the spill is withdrawn.* |

## 15. Phase 2, in steps — proposed and ruled 2026-12-05

*Superseded in spelling by design 51 §11.3 step 3e (2026-12-09) and §11.4 steps 4b1 and 4e: `read`, `record` and the guard are gone; a reader is a `call`, its templates `path` matches with `conditions`. That the native arms went stands.*

The read on the dispatch, and the native arms gone. One commit a step. The corpus holds byte for
byte throughout: until 2c the fixtures still spell their formats on templates, and from 2c they
spell them on the dispatch, their inputs and goldens unchanged.

**What a mode reached by a read is.** Its templates are `record` matches, and the named or document
templates a mode may share; a byte template there is refused, naming the mode and the read that
reaches it. One reading per dispatch (§4.2): the format's reader is opened once on what is selected,
and each record is offered to the mode's templates by the mode's dispatch strategy (S5), the first
in order whose guard, evaluated for that record (Q-P6), takes it. A strict mode says a record none
took, as it says unmatched bytes; a lax one does not; `classify` runs every template that takes it
(Q-P7). The reader is told the union of the fields the mode's templates read (§4.3), in
the order they are first read, template by template, and each template's labels are its own
indexes into that union, so a template's groups are what they were; the image is made where any of
them reads group 0. A `record` mode reached by a dispatch with no read is the value loop it is now,
by the same strategy, so a record template means one thing whatever handed it the record.

**What the root is, in this phase.** The input becomes a stream a configuration reaches (S12): the
document template's `apply-templates` over group 0 with a `read`, and a capture of group 0 into a
stream. It is held whole, a stream over memory up to the 256 MiB a native root holds now
(`Run.STREAM_ROOT_LIMIT`), so it seeks, and every reader and slice over it reads in place. Phase 3
makes it a forward stream with the limit gone, and that is where a format that seeks is first handed
one that cannot: so the spill is wired there, as P3 ruled, and E9, the spill over a forward input,
moves to phase 3 with it.

| Step | What | Where it bears | Gate |
|---|---|---|---|
| 2a | **The read.** `ApplyDirective.read`: a format's name, a route, its options; read and written, `TestEveryVariant`. The compile finds the format in the registry, refusing an unregistered name as it refuses an unregistered function, has it check the route and options, refuses a mode a read reaches that holds a byte template, and works out the union of fields. The run opens one reading per dispatch over a stream of what is selected, a stream as it is and anything else over its bytes, and offers each record to the mode by its strategy. A `record` mode reached by values takes the same strategy. The native arms stay, compiling as in phase 1. | config (GWT compiles it); `BodyCompiler`, `MatchCompiler`, `Body`'s apply, `Level`'s record loop | config and engine `check`; engine tests of the strategy, strict and lax, the union, the refusals, a read of each format over a capture and over a stream; the corpus |
| 2b | **The root as a stream** (S12). A read on the document's dispatch reads the input, held whole up to the native limit; a capture of group 0 into a stream holds it so. §13's E1, E3, E4, E5 and E7 over the input as a stream, as well as over a capture; E2, its dictionary read into a declared map steering the records' decoding (G2); E6, Parquet's footer by configuration against the native reader on a corpus file. **Built 2026-12-05**, as Q-P8 and Q-P9 rule: `RootPlanner.streamRoot` decides it, a document that captures group 0 or holds an apply-templates that reads, however deep in its body, and the plan carries the document rather than a split around a loop; `Run.streamRoot` holds the input, past `STREAM_ROOT_LIMIT` a FATAL, and `Level.document` binds the document's captures and runs its body above the root level, so what it dispatches is the root level at depth 0, as a byte root's is. E7a over the input meets the depth limit a turn later, the chain starting a level higher. A capture of group 0 into anything but a stream is refused, and E37 stands for a byte root; in a stream root the body reads the input's group 0, its own captures and nothing else of the match. E6 runs on all three Parquet fixtures, the footer the configuration finds decoded by parquet-java to the rows and row groups the native reader opens. From its review: a stream root's gate is the source's `ignore_errors`, each apply-templates adding its own; group 0 is the input as a stream, refused to a mode of records or a format's arm with no read; a template it calls reads nothing else of its match either; and a stream root over a source decoded to UTF-8 first is refused, its bytes as stored being what its byte modes, compiled for UTF-8, would be handed. Behind a reader element, a stream root is handed text, as a byte root is; one that reads a binary format there is phase 3's, where the root meets Stroom's input, since a format read on a dispatch does not yet say whether it is binary. *Brought forward to 2c, whose Parquet fixtures need it.* | `Run`, `Body`'s root | engine tests, the scenarios; the corpus |
| 2c | **The fixtures rewritten** (S8). The ten configurations that spell a format on a template spell it on the dispatch, their templates `record` matches, their inputs and goldens unchanged; the pipeline's and the workbench's twins with them (`TestShapeshifterFormats`, `ShapeshifterJsonNativeStories`). Where a fixture's templates each read every record, the rewrite is the one that keeps its golden, and says so. **Built 2026-12-05**: each of the ten had one format template in its mode, unguarded and unlimited, so each rewrite is the mechanical one, a template's route and format moved to the apply-templates into its mode and its fields kept; nine are stream roots now, and `xml_in_json_string_native`'s record template reads its payload as XML on its own dispatch. Every golden holds. Two things the stream root lacked came with it: a read or a byte mode handed the stream root's input, or a slice of it, is placed in the input, so the editor's trace still says where each record lies (2a had left that to 2b, and 2b missed it); and a format says whether it is binary (`RecordFormat.binary()`, Parquet's true), so a stream root that reads Parquet is handed the input as stored, never transcoded nor refused over a source that would be, as its arm was. The pipeline's `PEOPLE`, `CITIES` and `EVENTS` read on the dispatch. *Not the workbench's twin*: `ShapeshifterJsonNativeStories` walks the editor through authoring the json arm, which the editor cannot author as a read until phase 4, so it, `TestShapeshifterFormats.AS_THE_EDITOR_WRITES_IT` that pins it, and `TRIAL`, the client's trial of an arm, move in 2d with the client's reader kinds (Q-P4). From its review, ruled 2026-12-05: a text format read from a source that is not UTF-8 decodes it, as the arm's root was transcoded (design 42 X6) — the stream root's stream says the source's encoding, `WholeStream.openText`, which JSON's and XML's readers open by and Parquet's does not, decodes a stream in any encoding that is not UTF-8 before they read it, and Q-P9 holds, the input as stored; a record so read is not placed, since the places it is counted at are in what was decoded. A capture group or label read on the dispatch is decoded the same way, from the encoding its template matched in, as a stream captured from it already was. Over a source that is decoded first, a stream root is refused unless every apply-templates in it reads a format and it captures nothing, binary or not, so a byte mode beside a Parquet read is refused as one alone is. The preview places no frame past the part of a binary record it shows. *Left to phase 3*: a binary read below a stream root's own dispatch — a byte template reading Parquet from what it is handed — is not seen as binary, so the preview does not read the record whole and a reader element is not refused; where the root meets Stroom's input, the reader element is phase 3's anyway. | the corpus, the pipeline tests, the stories' projects | the corpus byte for byte; pipeline `check`; the stories |
| 2d | **The arms go** (S8, §4.5). `MatchExpression.Native` and its three arms, their JSON, `CompiledMatch.Native`, `Level.records`' loop of a reading per template, the rule that a mode is all one format; each arm's route check moves into its format's `check`, where the editor will ask for it in phase 4. The client as Q-P4 rules. **Built 2026-12-05**: the arms, their JSON (`json`, `parquet` and `xml` are no longer match expressions, and say so as any unknown one does), `CompiledMatch.Native`, `CompiledOp.ApplyNative`, `Level`'s reading per template and the run's records path are gone; a mode reads one kind, records or bytes, whichever template is listed first, and a record match refuses an empty field name or one named twice. The routes the arms refused are their formats' to refuse: XML's past an attribute or `#text`, and with a prefix, and Parquet's that starts with a list; and a record template's fields are its format's to check through the read that reaches it (`RecordFormat.checkFields`), so an XML field with a prefix is refused at compile, naming the template that reads. `Run.NATIVE_WHOLE_LIMIT` is `STREAM_ROOT_LIMIT`, and a source transcodes only where its regex templates need it. The client: the reader kinds, `Routes` and the route on the match line are gone; the reader's form is `RecordMatch`, fields only; the `apply-templates` card shows a read as a line of its own, `Read`, its format, route and options, read-only, and its summary says `read as …`; a card saved keeps its read. The json rung (`ShapeshifterJsonNativeStories`) opens on a document whose dispatch already reads JSON, the one step the editor cannot yet make, shows the read at step 4, and walks the record template's authoring to the same keystone; a record has nothing in a sample to try, so its trial stage went. | config, engine compile and `Level`; the formats' `check`; the client | config, engine, formats and pipeline `check`; client tests; the stories under the leak check |
| 2e | **The gate.** `json_native`, `xml_native` and `json_in_log_line`, interleaved against phase 1's head (`8a88265bf8`), each within its interval: one reading a dispatch where there was one a template should cost the one-template rows nothing. **Run 2026-12-05** (design/benchmarks/points.md, "Design 50 phase 2"): the gate does not hold, and the cost is accepted, ruled 2026-12-05. `xml_native` holds; over six rounds `json_in_log_line` reads 2.1% lower in every round and `json_native` 1.0% lower in five of six, every interval but two overlapping. Two allocations the read path made on every apply went with it — the mode's name for messages, now made only when one is said, and `Stream.in` making a second stream in the encoding it already had — halving the extra bytes a line cost, without moving the timing; `-XX:+PrintInlining` shows no cliff, and a probe that worked out a level's live templates once gained nothing. The rest, some 20 ns an apply, is spread over the read path's per-apply steps: the price of one path that offers records to a mode in place of a reading per template, against which phase 3 is measured. *For phase 3*, from its review: a reader with no offsets (`Records.NOWHERE`) that answers unreadable and never moves on reads for ever under a gate, as `Records.UNREADABLE`'s contract says; every format moves on, Parquet's ending after one, and the readers phase 3 brings are to be held to it. | design/benchmarks | those rows |

**Ruled 2026-12-05, each as proposed:**

| # | Question | Ruling |
|---|---|---|
| Q-P4 | The client builds its reader kinds on the arms (`MatchKind`, `MatchLine`, `ReaderMatchController`, `Routes`, `SampleTrial`, the strip): what does it do when they go in 2d, two phases before the read's form (phase 4)? | **Its reader kinds go with the arms**, and the `apply-templates` card shows a read as a line of its own, format and route, read-only, so a configuration opens and saves as it was (S13's rule: a configuration the editor cannot show is one it cannot open). Authoring a read is phase 4's form. The native stories show the line. |
| Q-P5 | Where are the spill's wiring and E9? | **Phase 3, with the forward root** (above): in phase 2 the root is held whole and seeks, so nothing yet hands a seeking format a forward stream. S17 is amended, E9 moving to phase 3. *Superseded by design 51 §3.1 (M1): the engine has no spill.* |
| Q-P6 | A guard is evaluated once at level entry, against an empty match (design 09, fixture 018's `onlyMatch`), so it never sees a record's fields: how does a mode choose between records? | **Per record, in a mode of records**: each template's guard is evaluated for each record against its fields, the parent's captures and variables in scope as now. A byte mode's guards stay at level entry. No fixture has a guarded or many-template record mode, so no golden moves. *Superseded by design 51 §6.3 (M3, M8; guards removed in step 4e, 2026-12-14): `conditions`, decided for each match or record after the pattern; there is no guard, at level entry or per record.* |
| Q-P7 | What do the other strategies mean over records? | **`classify` runs every template whose guard takes the record**, today's every-template reading kept as a choice an author makes; **`any` and `lexer` are refused** on a dispatch into a mode of records, naming the mode: excising and the longest match are about bytes at a cursor. *Amended by design 51 §6.3 (M3): `classify` runs every template whose path and `conditions` take the record. The refusal of `any` and `lexer` is not restated in design 51 and is ruled here only.* |
| Q-P8 | What does the document's body do in a stream root, its input a stream (2b)? | **It runs once, whole, over the input**: a document template that captures group 0, or whose apply-templates reads, holds the input as a stream that seeks, up to the native limit, as its group 0; its captures bind first, and each apply-templates is a dispatch like any other's, with no split around a loop. E37 is lifted for a stream root alone, its body reading group 0 and nothing else of the match. *Ruled 2026-12-05.* |
| Q-P9 | Are a stream root's bytes decoded first? | **No: as stored.** A stream root's input is never transcoded and its byte-order mark is not skipped, as a binary native root's is now: what the bytes mean is the format's, or the configuration's, to say, and sizes, slices and offsets are the file's. *Ruled 2026-12-05.* |

## 16. Phase 3, in steps — proposed and ruled 2026-12-05

*Amended by design 51 §3.1 (M1; steps 1b and 1c, 2026-12-08): wherever this section spills, the caller now provides a source that seeks and the engine spills nothing. Forward reading stands.*

Streaming. One commit a step. The corpus holds byte for byte throughout, and a stream over memory
is read where it lies as now, so the format rows pay nothing for a reader that can also read
forward: only a stream that is not over memory is read forward.

**What the root becomes.** A stream root that reads its input once and does nothing else with it
— every apply-templates over group 0 reads, there is one, and the document captures nothing — is
handed the input as the forward stream it is, read once, held nowhere. Any other stream root needs
its input to seek: a capture of group 0 slices it, and a second read reads it again. That input is
spilled (S4), copied once to a file up to the spill's bound, and the stream over the file seeks as
the stream over memory did. Either way `Run.STREAM_ROOT_LIMIT` and the held input go, and the run's
memory no longer grows with its input: what bounds a stream root is the disk the spill may use.
A format that seeks handed a forward stream is spilled the same way (1d), so Parquet at a forward
root is read as it is read at a spilled one; E9 is that.

**What a reader is handed.** A forward stream, whose offsets can pass 2 GiB: `Records.start` and
`end` become `long`, as the instrument's places already are. JSON reads forward through Jackson's
byte parser, its image its compact form as now. XML reads forward through Woodstox over a UTF-8
decoder of the format's own that refuses a byte that is no UTF-8 where it lies (X6, D38) and counts
the bytes each character took, so a place is in bytes for what Woodstox still holds buffered, not
for the region; its group 0, the record's own bytes (X5), is copied from the stream as the record is
read, and only where a template reads it, and placed in the input where it lay. A text stream in an
encoding that is not UTF-8 is decoded as it is read, not first, its records unplaced as now.

| Step | What | Where it bears | Gate |
|---|---|---|---|
| 3a | **Offsets past 2 GiB.** `Records.start` and `end` are `long`, and the level's arithmetic on them with it; a stream over memory still says where its bytes lie in the array it is over. | engine `format`, `Level`; each format's records | engine and formats `check`; a test reader whose records lie past 2 GiB, placed there |
| 3b | **JSON forward.** A stream not over memory is read by Jackson's byte parser on its `InputStream`; over memory, as now. Unreadable once and then the end, as P3 rules; a source that fails to read is the input's failure, as 1a ruled. | `format-json` | formats `check`; JSON read forward from a source that hands a byte at a time, its records and places the ones read in place; a 3 GiB generated stream read in a small heap |
| 3c | **XML forward.** Woodstox over the format's counting UTF-8 decoder; `CharOffsets` goes; group 0 copied as read where it is asked for (Q-S2). | `format-xml` | formats `check`; XML read forward against in place, the same records, images and places; a byte that is no UTF-8 refused where it lies |
| 3d | **Text decoded as it is read.** A stream in another encoding is decoded as it is read, for a forward stream as for one over memory. *As built:* by `TextInput`, the engine's; `WholeStream.openText` goes, and `WholeStream` is left to what reads whole, Parquet, and JSON and XML over memory in UTF-8. | engine `format` | the encoding tests of 2c, forward |
| 3e | **The root forward, and the spill wired** (Q-S1, Q-S3). `Run.streamRoot` hands a root that reads once the forward input, and spills any other's; the limit, `held` and its FATAL go. The run's services name a directory and the bound; Stroom gives its temporary directory and a config property for the bound; the editor's sample of a binary record keeps a bound of its own until phase 5 (Q-S4). E9: Parquet at a forward root, spilled and read. *As built:* the place is a `SpillPlace` among the services, the run having none; the facade's entry points without services give the JDK's temporary directory, and a run that must copy with no place ends with a FATAL. | engine `Run`, `Spill`, `Services`; pipeline `ShapeshifterServices`, `StreamSamples`; Stroom's config | engine and pipeline tests: a root that reads once never spills; one that captures, or reads twice, spills and reads the file; the bound met and passed; E9 *Amended by design 51 §3.1 (M1; steps 1b and 1c): the spill is gone from the engine; Stroom copies a forward input where the project seeks.* |
| 3f | **A binary read anywhere is seen** (2c's *left to phase 3*). A project reads binary where any read in it, at any depth, names a binary format, so the preview reads such a record whole and a reader element before the parser is refused for it (Q-S5). *As built:* every template is looked at, and nothing in the pipeline changes but what it is told. | engine `RootPlanner`; pipeline `ShapeshifterReader` | pipeline tests: a byte template reading Parquet below the root, behind a reader element, refused |
| 3g | **The gate.** A memory test: `json_native` and `xml_native`'s configurations over generated inputs of 1 GiB, piped to a run in a forked JVM with a 128 MiB heap, each finishing with its records counted. The parse benchmarks' 1M rows, which design 42 3e could not run. A Parquet row over a generated file, spilled. `json_native`, `xml_native` and `json_in_log_line` interleaved against phase 2's head, each within its interval. *As built:* the gate holds; `json_native` reads 3.7% to 6.4% faster, its root no longer copied whole, and the Parquet row's spill, to the page cache of a disk, costs it nothing outside the interval. | design/benchmarks; a memory test in the xmlbench module; the Parquet row in the format's module | those rows; the memory test |

**Built, 3a (2026-12-05).** `Records.start`, `end` and `NOWHERE` are `long`. The level places a
record from its offset alone, and asks for an index into the array only where the record lies in
one; a reader stuck past 2 GiB is named stuck there. XML keeps an index of its own, `NO_INDEX`,
until 3c reads it forward. The xmlbench module's two native configurations still used the match
arms 2d took out, and their parity tests had failed since 2d: they read on the dispatch now, as 2c
spelt the engine's fixtures. Nothing in the build ties a benchmark's configuration to the step
that changes its syntax: xmlbench's `check` is to be run with the engine's and the formats' at each
step from here. JSON's offsets are Jackson's `long` throughout, with no `int` between them and the
level, so 3b has no cast to find; and a record whose offset is below 0, a reader's fault, is placed
in no array.

**Built, 3b (2026-12-05).** JSON reads a stream that is not over memory forward: Jackson's byte
parser on the stream itself, held nowhere, every place a byte from the stream's start as over an
array. A stream over memory is read where it lies, as before, and one in an encoding decoded first
is held and decoded until 3d. Jackson calls a failure of its source its own, and calls a prefix it
cannot decode one too, so the stream it is handed throws unchecked (`UncheckedInput`, the engine's,
for XML's 3c too): a source that fails passes through the reading as the input's failure (1a),
and the prefix stays an unreadable record. A stream read past its start is unreadable, as a stream
held whole is. Every case of `TestJsonRecords` is now read twice, in place and forward from a
source that hands over a byte at a time, and must read the same; three GiB of a string passed over
are read forward in half a second, the record after them placed past 3 GiB.

A review found four more things, fixed with it. A stream that knows its length and whose source
ends short of it, refused when held whole, ended quietly read forward: `UncheckedInput` counts what
it hands over, and the reading is unreadable where the stream ended, with the held reading's
words, whether the cut falls between records or in one. Jackson's limits on a string, a name and a
number were lifted because the held input bounded them; read forward nothing did, so they are
`WholeStream.LIMIT`, 256 MiB, and a record's compact form is bounded by it too, a record past
either unreadable rather than the heap gone. A string passed over is not held and not bounded,
which the 3 GiB test reads under the real limit. The source is opened as the reading is, not at its
first record, so a stream read past its start is refused there, as `WholeStream` refuses it, and
nothing else Jackson throws is taken for it. Opening it then does not keep another reader of the
same source from superseding this one while it reads: that is 3e's to rule out, by handing a
forward input only to a root that reads it once (Q-S1). Nothing in a run
reaches the forward reading yet: the root still holds its input until 3e, so the heap the reading
needs is shown by 3g's memory test, not by a test in a JVM whose heap is the build's.

**Built, 3c (2026-12-05).** XML reads a stream that is not over memory forward, as JSON does
from 3b, through a reader of its own, `Utf8Reader`, which Woodstox reads characters from. It
decodes with the JDK's strict decoder (X6, D38), as the reading held whole did, and ends the
characters at the first byte that is no UTF-8, so the scan for that byte before Woodstox read any
goes; it passes over a byte order mark. It notes the bytes it decoded, eight at a time where none
is wide or a line feed, before they leave its buffer or as a place is asked for: where each run of
characters of one width starts, which places a character among the bytes, and where each line
starts, which places a byte on its line. It lets go of both at each element the reading passes,
its own loop over what is not on the route in place of Woodstox's `skipElement`; so `CharOffsets`
goes, and a reading holds the notes of what lies between two elements, not the region. Within one
text or record, however long, no more than 65,536 runs and as many line starts are noted, the
older half let go past that: a place is only asked for near what Woodstox is reading, and one
further back than the notes is said to be, not guessed. A record whose own bytes are more than the
limit is unreadable where it lies, and a stream whose source ends short is that, whatever it cut
short. A region held is read through the same decoder, its records' images slices of it as
before; read forward, a record's image is a copy of its own bytes (Q-S2), kept as they are read
from the last element passed, only where the template reads group 0, now asked of the XML
format as of JSON's, and a record whose bytes are more than 256 MiB is unreadable. Woodstox's
text limit is `WholeStream.LIMIT`: it counts a text passed over against it a buffer at a time,
so it bounds a text read, and 300 MiB, 2.1 GB and 4.4 GB of text passed over were read under it.
A source that fails, a stream that ends short and one read past its start are as JSON's are.
Every case of `TestXmlRecords` is read held and forward a byte at a time, and must read the same,
an image a slice held and a copy forward; `TestUtf8Reader` holds the decoder to the JDK's strict
one over 2000 samples of every width with bytes that are no UTF-8 among them, read into buffers
of one to seven characters, a surrogate pair split between two reads.

Its first decoder was its own, a byte at a time, and cost `xml_native` 7.1% (467 to 434 ops/s,
three interleaved rounds, every round down); the stack profiler put 5% of the run in its loop,
where the JDK's decoder had not shown at all and `CharOffsets` took 3%. Letting go at each
element cost nothing measurable, and a loop the compiler could widen a block at a time gained 1%.
With the JDK decoding and the noting eight bytes at a time, three interleaved rounds read 462.9
ops/s at 3b's head and 457.0 with 3c, −1.3%, within the rounds' spread.

**Built, 3d (2026-12-05).** Text in an encoding other than UTF-8 is decoded as it is read, by
`TextInput`, the engine's: the JDK's strict decoder for the stream's encoding, a chunk at a time,
its characters handed on as UTF-8, held nowhere, over memory as forward. `WholeStream.openText`
goes, and with it the copy of the whole stream and of its decoding, and the 256 MiB a stream
decoded first was held to: 300 MiB of windows-1252 are read forward by both formats. A stream
over memory whose text is UTF-8 is still read where it lies; every other stream JSON and XML read
is read forward through `TextInput`, which hands UTF-8 on as it is. Bytes that are not text in the
encoding end the text there, the records before them read, and the reading is unreadable with the
words the held decoding gave, `the content is not windows-1252 text: Input length = 1`, where it
refused the whole stream before; a source that ends short of its length is that, whatever
character it cut. The records are counted in what was decoded and placed nowhere in the input, as
they were. `TestTextInput` holds the decoding to the JDK's over seven encodings, Shift_JIS,
GB18030 and ISO-2022-JP among them, in text longer than its buffers handed over a few bytes at a
time; each format reads windows-1252 and UTF-16 over memory and forward as it reads the same text
in UTF-8. The format rows read UTF-8 over memory, which this does not touch, so no row was run.

A review found that a parser reads ahead to where the text ends, so a fault of the parser's own
before it was reported as the end's. The end is now what a fault is only where it lies in what the
end cut short: for JSON, where Jackson had read all the text (`TextInput.problemAt`); for XML, as
a byte that is no UTF-8 already was, in the markup or text the end cut, once the characters have
ended, which matters where Woodstox's first buffer, some 110 characters, ends inside a tag.

**Built, 3e (2026-12-05).** A stream root's input is never held. The compile counts the document's
references to its group 0, a call as more than one, and the root plan says `readsOnce` where the
document captures nothing, has no guard, and its one reference is its one apply-templates, which
reads and runs at most once, in no for-each. That document is handed the input read once in order;
any other is handed it copied to a file by the run's `Spill`, which an INFO says (`Template
'source' captures its input, or reads it more than once, and its input is read once in order: N
bytes were copied to a temporary file for it`). `STREAM_ROOT_LIMIT`, `held`, its FATAL and the
test hook that set the limit go. A whole-buffer run's input is its caller's, and is read where it
lies as before. Where to copy is a `SpillPlace`, a directory and a bound, which the run finds among
its services and has none of its own: the facade's entry points that take no services give the
JDK's temporary directory and 10 GiB (`Shapeshifter.ownServices()`), as a `ShapeshifterReader`
made outside a pipeline does; Stroom gives its temporary directory and
`stroom.shapeshifter.spillLimit`, 10 GiB by default, a new `ShapeshifterConfig` branch of the
application's configuration. A run that must copy and was given no place ends with a FATAL naming
it. A format that seeks, Parquet's, handed a stream read once in order is handed its spill (E9), which
an INFO says, so a streamed Parquet input now says it was copied; one past the bound is not read,
an ERROR saying so. A stream read from the root's input, whatever its
source, is placed in the input where it starts, unless it is text decoded as it is read. The
editor's sample of a binary record keeps 256 MiB of its own (`StreamSamples.WHOLE_LIMIT`). E9 reads
`parquet_cities` at a forward root, spilled, to its golden, through `Run` given a place and through
the facade; a bound one byte short, and no place, read nothing. The plan's tests hold a second
read, a capture, a guard, a call, another reference and a read in a for-each each to be no read
once. Of eleven mutations two survive, both equivalent: the plan's own check that the document
captures nothing, which the count of references already makes, so it went; and a call counted
as two references rather than one, which only a document with no apply-templates could tell, and
that is no stream root.

A review found that a for-each-group runs its body once per group as a for-each does, and now
counts so; that a stream that cannot be read from its start, read once and already read past,
escaped a read on a dispatch as an exception, and now ends the run as it does a byte mode's
(`Reading a stream: …`), a path no plan now reaches; and that an empty input spilled for Parquet
was read and called unreadable, where one held was seen to be empty, and is again.

**Built, 3f (2026-12-05).** A project reads binary where any template in it, at any depth of its
body, reads the input's bytes as a format that is binary, reachable from the root or not:
`RootPlanner` looks at every template, and the plan says so for a byte root as for a stream root.
So the editor's Run asks for the record whole, and a reader element before the parser is refused
naming it, for a byte template that reads Parquet from what the document hands it, as for the
document reading it itself; given the bytes, that template reads the rows.

A review found the rule wider than Q-S5 meant, and ruled it narrower: a read counts only where it
reads the input's bytes as stored, a group or label of a template's match, or a variable the
template captured one into, in a template that matches bytes. A record template's groups are a
reading's values, and a transform's result is what it made, so base64 Parquet decoded from a JSON
field does not make a text feed binary. With it came three things the wider reach exposed: a byte
template reading the input as binary over a source decoded to UTF-8 first is refused at compile,
naming the encoding, as a stream root that hands its input to a byte mode already was (one that
only reads is handed the bytes as stored, and is not); a project that reads binary and declares
no encoding is read as its bytes, nothing sniffed from them; and a filter, which is handed XML
events and never the feed's bytes, refuses a project that reads binary as the parser behind a
reader element does, with an empty document.

**Built, 3g (2026-12-05).** The gate holds (`benchmarks/points.md`, "Design 50 phase 3"). A
gigabyte of `json_native`'s input and of `xml_native`'s, piped to a run in a JVM of 128 MiB, is
read to its last record, every one counted and nothing said: a run holds nothing that grows with
its input. The parse benchmarks' 1M rows, refused at 3e of design 42, run; the XML native rows
take twice the template configuration's time there as at 100k, the value model's cost, not
scale's. A Parquet file of 1M rows, handed as a pipeline hands it and spilled to a disk's temporary
directory, reads within the interval of the same file held in memory, in each of three rounds. Against phase 2's head, `xml_native` and `json_in_log_line` hold in
all three rounds and `json_native` gains 3.7% to 6.4%, its input read forward rather than copied whole
first. The memory test is in the xmlbench module's tests, so its check runs it; the Parquet row is
in the Parquet module, beside the writer its tests already use, which a benchmark elsewhere would
need Hadoop's classes for.

**Ruled 2026-12-05, each as proposed:**

| # | Question | Ruling |
|---|---|---|
| Q-S1 | A stream root whose input must seek, one that captures group 0 or reads it twice: spilled, or held in memory up to today's limit? | **Spilled**: the limit goes, as §7 says; memory never grows with the input, and the disk's bound is configured, as S4's is. *Superseded by design 51 §3.1 (M1): Stroom provides a source that seeks; the engine refuses a forward one where the project seeks.* |
| Q-S2 | XML's group 0 read forward: the record's own bytes, copied as read, or Woodstox's serialisation of it? | **Its own bytes, copied** where a template reads group 0, and placed where they lay: X5 holds, and no golden moves. *Amended by design 52 §7.4 (F3): those bytes are `image()`; group 0 is the record.* |
| Q-S3 | The spill's bound and directory in Stroom? | **Stroom's temporary directory, and a bound of 10 GiB** by a config property, `stroom.shapeshifter.spillLimit` beside the parser's others; an engine run outside Stroom is given its own, the engine having no default. *Amended by design 51 §11.1 step 1b: `spillLimit` stays, under its name, as the limit of Stroom's own copy.* |
| Q-S4 | The editor's sample of a binary record, read whole up to `STREAM_ROOT_LIMIT` (2e of design 42): what bounds it once the limit goes? | **A bound of its own in the pipeline**, the same 256 MiB, until phase 5 reads Stroom's sources as streams. |
| Q-S5 | A binary read below the root's own dispatch: detected where? | **Anywhere in the project**: a project reads binary where any read in it names a binary format. Conservative where a binary read is unreachable from the root, which a project has no reason to hold. |

## 17. The encoding review — 2026-12-06

A review of where encodings are decided, after phase 3, found four faults. A run reads one
encoding, settled before it starts (design 32); a template may declare its own (E3), for the rows
of a mixed stream; and every value carries the encoding its bytes are text in.

*Added by design 58 (2026-12-20, K9, Q3): a delimiter, an escape, a container's start or end, or a
literal part holding a character the template's encoding cannot hold is refused at compile as a
regex holding one is, naming the template, the text, the character and the encoding, and saying
where an inherited encoding came from. Encoded, it would be a question mark, and match a real one
in the input. Output keeps the question mark (`Encoding.encode`).*

| # | The fault | The fix |
|---|---|---|
| A | A reader element's characters, encoded to UTF-8 as they are read, were read by the configuration's `source.encoding`, which describes the feed's bytes as stored; so was the filter's UTF-8 image | Text handed as UTF-8 is read as UTF-8, whatever the configuration declares (`0a73d31411`) |
| B | Under `auto`, the encoding Stroom declares for the feed was ignored and the stream sniffed | A feed encoding other than UTF-8 is read by; UTF-8 is no answer, since Stroom declares it for every feed that declares nothing (`0a73d31411`) |
| C | A template a declaring template dispatches to read the run's encoding, not its hander's: a UTF-8 row's "é" was two characters of ISO-8859-1 one level down | Inherited, below |
| D | Text the engine makes, a composite's, a literal's or a number's, is UTF-8, and reached a byte mode as UTF-8 in a run that is not | Converted at the dispatch, below |

**Built, C and D.** A template that declares no encoding reads what the templates handing it text
read: those that apply its mode, without a read, and those that call it, and the run for the root
mode where no template matches the input. Raw is not passed on, being bytes and no text: a field
of a raw row is read in the run's encoding, as it always was. A template the input matches, and a
record template, inherit nothing.

**Which encoding a template is handed on a given line is the data's to say; which it can be handed
is the configuration's.** A shared mode below a UTF-8 row and an ISO-8859-1 row is handed either,
depending on which row the line was. So what is settled at compile, over the dispatch graph
(`EncodingInheritance`), is every encoding a template can be handed, and a template that can be
handed more than one is compiled once for each: its match per encoding, its body, captures and
guard shared, since they read values by the encodings the values carry. An apply into a mode with
such a template holds its candidates for each reading, and chooses by the encoding the content it
hands is in. Nothing is converted on the way, and nothing is lost. A built first version read the
run's encoding there instead, converted the other and warned of it; under an ISO-8859-1 run that
lost a UTF-8 row's euro, in the one case E3 exists for.

Text in an encoding none of the candidates is compiled for is converted to the encoding they read:
D's composites, literals and numbers, which the engine makes as UTF-8, and a field handed to a mode
declaring another encoding. Raw is handed as it is, so a decoder's bytes reach a binary mode
untouched. Converted bytes are not the input's, and the level opened over them is not placed in
it. A stream is not converted: it is handed to the candidates compiled for its encoding where
there are some, and to the mode's others as it is where there are not.

What a template hands on is not always what it reads. The template that matches the input hands
its mode the input as the run reads it, whatever it declares, since the root plan hands the
root's templates the input itself; a record template hands on its fields, which are the reader's
UTF-8. ASCII is a reading of its own, not UTF-8's: a template handed both is compiled for each.

A template compiled for an encoding it inherits may hold a pattern that encoding cannot express,
a euro under ISO-8859-1. It is refused, as a template declaring the encoding is, and the refusal
names the encoding and the templates that hand it on, and says to declare the template's
encoding, since its author never wrote that one down (ruled 2026-12-06).

All of it is out of line: where no template in the project reads text other than UTF-8 or raw,
and none is compiled for more than one encoding, an apply has nothing to do and the dispatch pays
one test of a field.

The gate (`benchmarks/points.md`, "Design 50 encoding review, step C"): every engine row against
the head, three rounds, holds: no fixture declares a template encoding, so every apply has nothing
to do. `win_sec` is bimodal across forks, and an earlier build lost its fast mode in every fork
until the compile-time pass stopped hashing encodings (`EnumSet`), bisected to that; this build's
forks are fast as often as the head's.

## 18. Phase 4, in steps — proposed and ruled 2026-12-06

*Amended by design 51 §11.5 step 5c (built with step 3e, 2026-12-09): the `apply-templates` card has no read; a reader is authored on the call card, which offers functions and formats in one picker. `GET /formats` (4a), the format's options form (4b) and the trial of a reader, over a sample or an uploaded file (4d, 4d2), stand, on the call card; the route is typed on the path template (design 51 §11.4 step 4b1).*

The editor. Half of §7's row is already built: the reader kinds left the picker, the match line
and the strip with the arms in 2d (Q-P4), and the `apply-templates` card shows a read as a line
of its own, `Read`, read-only, its summary saying `read as …`, a card saved keeping it. What is
left is to **author** a read and to **try** one. One commit a step, each step's screens with their
stories (default, read-only, dialog OK and Cancel) under the leak check, as `stroom-gwt/UI-GUIDE.md`
says.

**What the client is told.** `RecordFormat` already holds what a form needs: `name()`,
`takesRoute()`, `binary()`, `options()` (each a name, a type, `TEXT`, `INTEGER` or `BOOLEAN`, and
help) and `check(route, options)`. The engine is not compiled into GWT, so a shared value says it
across, `ShapeshifterFormats`, each `Format` its name, whether it takes a route, whether it is
binary and its `Option`s, and the resource's `GET /formats`
lists the registry Stroom was given (`StroomFormats`), as `GET /encodings` lists the encodings: the
picker and the form are the server's, not a list compiled into the client (§5). No format has an
option yet, so the options form is built and tested against a test format's.

**What a read is checked by.** Where it is checked now, the compile: `POST /validate` compiles the
project, and the format's `check` of the route and options, and its `checkFields` of the record
templates the read reaches, are among what it refuses, named for the template. The card asks
nothing more of the server while it is open; a route or option the format refuses is said when
the document is validated, as a pattern that cannot compile is.

*Amended by design 58 (2026-12-20, K14): step 4c's "a mode reads one kind, records or bytes, its first template's" is not the rule. The kind is no template's by position: a mode that holds a path template holds only paths, beside named templates and the document's, whichever is listed first (`TemplateUses.refuseMixedModes`); a mode with no path may mix byte and value templates (design 51 §6.1 and §11.4 step 4b1).*

| Step | What | Where it bears | Gate |
|---|---|---|---|
| 4a | **The formats told** (Q-E1). `ShapeshifterFormats` shared, its `Format`s, `Option`s and `OptionType`; `GET /formats` from Stroom's registry, in the order of their names. | stroom-core-shared; pipeline `ShapeshifterResourceImpl` | pipeline `check`: the three formats listed, a test format's options with them |
| 4b | **The read's form** (Q-E2, Q-E3). The editor fetches the formats once a document, as it fetches the encodings. The card's `Read` line becomes a form: a format picker, *none* first; a route box shown where the format takes one, empty for its root; an option per `FormatOption`, a `TextBox`, a `TextBox` checked as a number, or a `TickBox`, with its help. *None* takes the read off; a format chosen writes `ReadFormat(format, route, options)`, the options in the order the format lists them, an option left blank left out. A read whose format the server does not list is kept and shown as now, read-only, with the picker saying it is unknown, so a configuration written for a plug-in this Stroom lacks opens and saves as it was. The summary is unchanged. | client fetch; `InstructionEdit`, its controller, `Instructions`; stylesheet | client tests: the formats fetched once and offered, the directive built from each field, the round trip of every fixture's read; stories: a read chosen, routed, optioned, taken off, unknown kept, read-only, OK and Cancel |
| 4c | **The mode it reads into** (Q-E4). A mode reads one kind, records or bytes, its first template's (2d). Where the card's read and its mode's kind disagree — a read into a mode of byte templates, no read into a mode of record templates — the card says so under the Mode, as design 47 says what nothing dispatches into, and saves; a mode with no templates yet says nothing. The mode pane's new template in a mode a read reaches starts as a record match. | client `Modes`, the card, the mode pane | client tests for the rule; stories: each disagreement said, a new template in a read mode a record |
| 4d | **The trial of a read** (§6, Q-E5). The card's *Try* opens the sample workbench on an experiment project: a stream root whose dispatch is the card's read into one mode of one record template taking every record. The author pastes what the read reads, a payload, not the document's input, and sees each record listed with the fields the mode's templates name, marked in the sample where it lies (`SampleTrial.place`, which places a record by its input offset since 2c); a format that refuses the route, options or sample says why where the matches would be. A binary format's sample is a file chosen, not pasted, up to the editor's sample bound (3e). | client `SampleController`, `Templates`, `SampleTrial`; nothing server-side but `/preview` | client tests for the experiment project; stories: JSON and XML records marked, a refusal said, Parquet from a file |
| 4e | **The json rung authored** (design 46). `ShapeshifterJsonNativeStories` no longer opens on a dispatch that already reads: it chooses JSON on the card, tries it over the sample, and walks on to the same keystone; `TestShapeshifterFormats.AS_THE_EDITOR_WRITES_IT` pins what it writes again. Design 43's `NativeMatchPresenter` line and §7's phase 4 row are brought up to date. | the stories; pipeline test; design 43 | the stories under the leak check, the keystone; pipeline `check` |

**Built, 4a (2026-12-06).** `ShapeshifterFormats` is shared, each `Format` its name, whether it
takes a route, whether it is binary and its `Option`s, each a name, an `OptionType` and help; the
resource's `GET /formats` lists Stroom's registry by name, an option's type mapped from its `FormatOption`'s by a switch with no default, so a kind the
engine adds fails to compile until the form is told how to ask for it; a list left out of the
JSON is read as none.
The editor's fetch moves to 4b, where the form is that reads it, rather than land with nothing
reading it. Stroom's three formats take a route, Parquet alone binary, none an option, so a
format of the test's own, every kind of option and no route, holds the options' telling.

**Built, 4b (2026-12-06).** The design controller asks for the formats when a card first needs
them, once a document, and hands them to each card that asks after (`ProjectHost.formats`); until
they arrive, or if the request fails, a read is kept as it is written, and the next card asks
again. The card's `Read` is a picker, *none* first, then the formats by name; a `Route` box is
shown where the picked format takes one; each option is a field of its kind, made in the card's
row as the format is picked, a whole number's checked as typed. What the form holds is made into
the read by `ReadForms`, the client's: a blank route is the format's root, a blank option or a
clear tick box left out, a whole number that is not one refused at OK as the card's max depth is,
and an option the read was written with that the format does not list kept after the rest, as
written, for the validate to say why. A read of a format the server does not list is offered as
`json (not in this Stroom)` with a note, its route and options hidden, and saved as written. The
form is filled once, from the card as opened, so a kind changed and changed back finds it as it was
left. `SelectionBox.clear()` takes the item for no value with the rest, so the picker adds it
again after clearing. The stories' fixtures answer `/formats` with Stroom's three and a
`delimited` format of every kind of option and no route; the json rung checks its read on the
picker until 4e has it author the read. Every fixture's read is the read its form makes again,
untouched. Every Shapeshifter story passes under the leak check.

From its review, ruled 2026-12-06. A card fills its form before the formats arrive, so the form
remembers each format's option values and makes the fields from them when the formats come, or
when a format is picked again; before, a written read's options came up empty and were dropped
on save, even by a card opened and left. A true-or-false option is a picker, *default* first, then
`true` and `false`, each written as picked, and a value written that is neither offered as it is
and kept: the tick box §18 named could not say `false` against a default of true. Text is kept as
typed, so a separator of a space or a tab is one; only a whole number is trimmed, and one past a
long's range is refused. A route written on a read whose format takes none is kept as written,
for the validate to say why, as an unlisted option is. A failed fetch of the formats is said, and
until the formats are known no format is said to be unknown.

**Built, 4c (2026-12-06).** The card says beneath its Mode where its read and the mode's
templates disagree (`Modes.readNote`), as the card opens and as the mode or the format is picked,
and OK saves as before. The rule is the compile's (`TemplateUses.refuseReads`), not the first
template's that 2d's row names: a read into a mode names the first template there that matches
bytes, and the document's and named templates, which read nothing, share any mode unremarked. No
read into a mode of record templates names the first of them, and is said and not called wrong:
a list or a map selected is handed as records with no read (`ValueRecords`), so a record's own
list of items, dispatched on as the stories' `person` does, is said with what it rests on. A mode
with no templates, or only the document's or named ones, says nothing. A template added from the
pane of a mode a read reaches (`Modes.readInto`, at any depth of a body) is a record match with
no fields listed; elsewhere it is the regex it was. The json rung's step 5 finds its `record` template born a
record, so its step 6 no longer chooses the kind on the match line but sees it there, nothing
asked; 4e walks the rung again from the read.

From its review, ruled 2026-12-06. A template made a record has no pattern to type, so Enter on
its name goes on into its empty body with a card open, as taking a match does, rather than
opening a line whose kind box has nothing to take; the json rung's step 5 is that. A template
added to a mode that already holds a record template is a record too, read or not
(`Modes.ofRecords`, the compile's count of a mode of records): one that matched bytes there is
refused. A dispatch with no read into record templates is said as what it rests on, *"Mode
'items' holds record template 'item': with no read, what is selected is handed to it as records,
so it should be a list or a map"*, not as a fault, since a list or a map is a right thing to
hand it; and the notes quote the mode, as the compile does, so a mode called `new mode` reads
as one.

**Ruled for 4d, 2026-12-06.** The trial is the pattern workbench's, with a read as a third kind of
subject beside a template's match and a part of the library, rather than a dialog of its own: the
same sample pane, its marks and its detail. A binary format's trial, a file chosen rather than
pasted, is a step of its own, **4d2**, after 4d: the editor has no path for a file's bytes yet.

**Built, 4d (2026-12-06).** The card's *try this read on a sample*, shown under the read's fields
while a format this Stroom has is picked, makes the read as OK would, refusing what OK refuses,
and opens the workbench on it (`ProjectHost.tryRead`); the card stays open behind it, in the
workspace the workbench takes the place of, and is there as it was left when the workbench
closes. On the left (`ReadSubject`), read-only: the format and where its records are, the
options set, and a line for each record template in the mode, its fields or that it lists none.
On the right the sample, which the author pastes: one seeded from the document's run, and not
changed, is cleared, since it is the document's input and not what the read reads (Q-E5). It is
tried as `Templates.readExperiment`: a stream root whose dispatch reads group 0 into one record
template, strict, taking every record, its fields each field the mode's record templates list,
once. Each record is a top-level frame, marked where it lies (`SampleTrial.place`), titled
`Record n`, and listed with its fields, which have no values to show (F-Q2); the bar counts
records. A read the compile refuses, its route or options, says *The read cannot be tried*
and why; a sample it cannot read says why over the sample, as a match's trial does. A binary
format was not tried yet: the workbench said its sample is a file (4d2 tries it). The resource's tests run the
experiment's shape through the engine: the records placed and their fields named, a sample that
is not JSON said, and an XML route with a prefix refused at compile.

From its review, ruled 2026-12-06. A record that is no slice of the sample lists its fields and
marks none of them, whatever offset within the record the trace gives a field: placed from the
record frame's offset, which is none, a field was marked a byte before the sample began, and
could throw. A read made the subject drops the trace the last subject left, so that a repaint
before its own answer, as a document run's recolouring makes, draws nothing rather than the
last template's matches as records. `Templates.readExperiment` requires a project, and the sample
shows nothing where the host has none. Its tests are `TestTemplates`', and `Modes.recordFields`
and `recordTemplates` have their own.

**Built, 4d2 (2026-12-07).** A binary format's read is tried on a file chosen beside it: the
workbench's read subject shows a *Sample file* chooser (Stroom's `FileChooser`) where the format
is binary, and the file is uploaded as it is chosen, to the upload servlet every Stroom upload
uses, which keeps it in the user's resource store. The trial then sends the file's key in place
of text, `ShapeshifterPreviewRequest.sampleFile`, and the server reads it as the uploader's
(`UploadedSamples`): whole, up to the editor's sample bound of 256 MiB (Q-S4),
as a record a binary format reads from the stream store is, and shown no further than the
viewer fetches. The store keeps an upload an hour from when it was last read, and only for its
uploader; a key it no longer holds says *the file chosen is no longer held: choose it again*
over the sample. The sample is the file's bytes a byte to a character, as a binary record's is
shown, marked with the records as a pasted sample is, and not opened to be typed in; what was
typed for a text subject is kept for when the subject is text again. The file chosen serves
every binary read tried until another is chosen. An upload that fails is said, and nothing is
tried. The resource's tests run `parquet_nested`'s input through a Parquet read's trial, each
order a record at the top with its fields named.

From its review, ruled 2026-12-07. The resource store is bound optionally (`ShapeshifterModule`),
and the uploads are read by a class of their own, `UploadedSamples`: headless binds no store, and
the resource, which headless binds, would otherwise stop its injector being made; there a file is
never held. (`TestHeadless` fails before and after this step on reference data's bindings,
which `CliModule` leaves out; that is not this step's.) The file held is let go of as soon as
another is chosen, so a choice cancelled or an upload failed tries nothing rather than the last
file under the new one's name, and the sample asks for an upload. The replaced upload is let go
of on the server too (`POST /forgetSample`), rather than held for the store's hour. The chooser's
input lets go of its file once it is sent, keeping the name shown, so the same file can be
chosen again once the server no longer holds it. A sample that could not be read is said as the
sample's fault, not as *The read cannot be tried*; an empty file run over is said to be empty,
not missing; the server's messages call a file a file, not a record; and the sample's tooltip
offers no editing while it is a file.

**Built, 4e (2026-12-07).** The json rung authors its read. It starts from a blank document, as
every rung does, rather than from one whose dispatch already reads: the author adds the
`records` mode and dispatches into it from the mode's pane (step 4), chooses JSON on the
dispatch's card (5), tries it on the workbench over the records pasted for it, which lists the
three where they lie, with no fields yet as the mode has no record template (6), and closes the
workbench to find the card as it was left, and keeps the read (7). The record template is born a
record (4c), and the walk goes on as before to the same keystone, fifteen stories now. The
project it builds is `TestShapeshifterFormats.AS_THE_EDITOR_WRITES_IT` again, which pins its
output against the server. `Walkthrough` answers a read's trial as a trial, by the trial's own
stream root, rather than as the document's run.

Ruled 2026-12-06, each as proposed, with the alternative it was weighed against:

| | Question | Proposal |
|---|---|---|
| Q-E1 | How does the client learn the formats and their options? | **A resource method, `GET /formats`**, from the registry Stroom was given, as the encodings are fetched; not a list in the client, which a plug-in's module could not add to (§5). |
| Q-E2 | Is the route typed, or picked as crumbs from a sample's tree? | **Typed, in a box**, checked by the format at validate. Crumbs need a sample read as a tree, which is 4d's trial; picking a route from the trial's records is §10's, brought back by authors who cannot write one. |
| Q-E3 | Is a route or option the format refuses said on the card, as typed, or at validate? | **At validate**, named for the template, as a pattern is: the card asks nothing of the server while open. The alternative, a `POST /checkRead` per keystroke, is a resource method for one message the validate already gives. |
| Q-E4 | A read into a mode of byte templates, or none into a mode of records: refused, or said? | **Said, and saved**: the card notes it under the Mode, the compile still refuses what cannot run. Refusing on the card would stop an author who sets the read before rewriting the mode's templates, the order the json rung takes. |
| Q-E5 | Does the trial run over a pasted payload, or over the document's sample through the whole project? | **A pasted payload**, the read's own input, as §6 says: the read alone is what is tried, records marked where they lie in it. Through the whole project, what reaches the read depends on every template above it, and a sample that matches none of them tries nothing. |

## 19. Phase 5, in steps — proposed and ruled 2026-12-07

Stroom's sources as streams, and the editor's Run over a large one. Three things stand between
the engine and a stored part it could read from any place:

- **The store can seek, but does not say so.** A part's data is a block-gzip file, which seeks
  by its block index both ways (`BlockGZIPInputFile.seek`: one block decompressed, whatever the
  distance), or an uncompressed file, which seeks by position. `RASegmentInputStream`, the
  segment stream a part is read through, seeks its data to include segments, but has no `seek`
  of its own, and its `skip` reads through. Its data stream is one per provider, so two readers
  of one part would move each other.
- **The processor hides it.** `AbstractProcessorTaskExecutor` hands the pipeline a
  `PreviewInputStream` over the part's segment stream, a forward stream whatever is under it,
  so the parser's input is forward even where the store could seek. A task that processes some
  of a part's segments includes them on the segment stream it wraps.
- **The engine takes an `InputStream`.** `Run` makes the input `StreamSource.forward` always;
  a reader that seeks over it is spilled (3e).

And the editor: a stream's record is read into memory, whole up to 256 MiB where the project
reads a binary format (Q-S4), else as much as the viewer fetches, 80,000 bytes, so a JSON or XML
document held in one large record is cut short and ends in "Unexpected EOF" (design 42 3c's
finding, which still holds).

| Step | What | Where it bears | Gate |
|---|---|---|---|
| 5a | **A stored part as a source** (Q-T1). The segment stream seeks within its included segments, as its data can; the store opens a fresh one per reader. `StoreSource`, the pipeline's `StreamSource` over a part, seekable, its length the included segments'. | stroom-data's segment stream and its provider; pipeline `StoreSource` | data-store tests: a seek into each included segment, forward and back, over block-gzip and uncompressed data; two readers of one part; pipeline tests of the source |
| 5b | **The engine and the parser take it** (Q-T2). `Shapeshifter.run` takes a `StreamSource` for the input beside an `InputStream`; the parser hands the engine the part's source where the part reaches it as stored, and anything else forward, as now. | engine `Run`, `Shapeshifter`; pipeline `ShapeshifterParser`; the processor's `PreviewInputStream` | engine tests; a pipeline test that a seeking reader over a stored part does not spill, and over a reader element does |
| 5c | **The editor's Run over a stream** (Q-T3, Q-T4). The preview of a stored record runs over its source, no byte array: a text record as well as a binary one, the 256 MiB bound gone. The trace is kept for what is shown; the output to a bound; and what was left out is said. | pipeline `ShapeshifterResourceImpl`, `StreamSamples`, `UploadedSamples`, `TraceRecorder` | pipeline tests: a JSON record larger than the viewer's fetch run whole, its trace and output bounded; a story |
| 5d | **Only the end is read** (S17's E8, `trailer_seek`). E8 over a seekable test source that counts what is asked of it, then over a part in a real file store; the `EngineBenchmark` row `trailer_seek` at 1 MiB, 100 MiB and 1 GiB. | engine and pipeline tests; `EngineBenchmark` | bytes read under 64 KiB and the heap flat, over both; the row's time flat across its three sizes, filed in `design/benchmarks` |

Ruled 2026-12-07, each as proposed, with the alternative it was weighed against:

| | Question | Proposal |
|---|---|---|
| Q-T1 | How is a stored part read from a place in it? | **A `seek` on the segment stream**, within its included segments, which its data already supports, and a fresh data stream per reader. Skipping through a new segment stream needs no change to the store, but reads the whole of what it skips: E8 would fail by design. A source of the pipeline's own over the data and its index would repeat the segment stream's arithmetic. |
| Q-T2 | How does the parser reach the stored part? | **Through what the processor wraps**: `PreviewInputStream` says what it wraps, and the parser takes the part's segment stream from it when nothing stands between the source and the parser, its segments already the task's. Reopening the part through `MetaHolder` needs no change to the processor, but `MetaHolder` does not hold which segments a task processes. |
| Q-T3 | How much of a large stream does the editor's Run run? | **All of it**, as production does (D35), keeping the trace for the part shown and the output to a bound, and saying what was left out. Stopping once the run passes the part shown is quicker on a large stream, but its counts and messages are the head's, and a Parquet file's records have no place to stop at. |
| Q-T4 | Does a sample file uploaded for a read (4d2) keep the 256 MiB bound? | **No**: a file is a seekable source as it is (`StreamSource.file`), run as a stored record is. |

**Built, 5a, 2026-12-07.** Stroom's `SegmentInputStream` says whether it can seek (`canSeek`),
how many bytes its included segments hold (`includedSize`, which `size` is not where segments
are left out), and seeks a place in those bytes as if they were one stream from 0 (`seek`),
forward or back; a segment stream that cannot keeps the defaults, which refuse.
`RASegmentInputStream` seeks, over block-gzip and uncompressed data alike, its window, the
segments it includes or those it excludes all honoured: the seek leaves the data and the range
iterator where a read in order would have left them at the place, so reading on is the reading
already there. `WrappedSegmentInputStream` and the store's `SingleSegmentInputStreamImpl` pass the
seek to what they wrap, the latter only where it wraps a segment stream that seeks and has not
been excluded whole. `StoreSource`, the pipeline's, is a seekable `StreamSource` over a segment
stream that seeks, its length the included segments'.

One deviation from Q-T1, which Q-T2 forces: **readers share the one segment stream
rather than each opening a fresh one.** Under Q-T2 the parser holds the segment stream the
processor wraps, not the provider that opened it, so there is nothing to open another from.
Each reader of a `StoreSource` keeps a place of its own, and the source seeks the stream to it
when the reader reading is not the one that read last: a reader alone seeks once, and readers
taking turns seek a turn each, which over block-gzip is one block decompressed a seek.

A review of 5a found two faults in the seek and three smaller things, fixed with it:
- **A seek refused moved the stream all the same**: the place was set, and the range iterator
  advanced, before the place was found to lie past the end, so a read after the refusal failed or
  ended short. The place is now found before anything changes.
- **The end of block-gzip data that fills its last block was no place to seek**: the data was
  sought to its own length, which names a block the data does not have. The end is now reached
  without seeking the data, there being nothing there to read.
- A `StoreSource` reader skips by moving its place, reading nothing, where a skip had read and
  decompressed all it passed over; segments cannot be included or excluded once a stream has been
  sought, which a seek back to the start had allowed, so a source's length cannot go stale; and
  the source's class says that nothing else may read its segment stream while it is read, which
  5b is to keep.

**Built, 5b, 2026-12-07.** `Shapeshifter.run` takes the input as a `StreamSource` beside an
`InputStream`, which it makes one read once in order. A stream root that must seek in its input,
handed a source that seeks, reads it where it lies: `Run` asked for the spill before it asked
whether the input seeks, so a run given such a source and no place to copy to would have ended
with a FATAL; it now asks the input first, as a read on a dispatch already did. An input to be
transcoded is read once in order whatever its source, and the reader a run opens on its source
is closed with the loop that reads it, which a file's holds its channel open for.

Stroom's `PreviewInputStream` says what it previews. `ShapeshifterReader` hands the engine the
part as a `StoreSource` where its byte stream is the processor's preview straight over a segment
stream that seeks, and where the document reads the input itself as a binary format: nothing stands between the part
and the parser (a reader element hands it characters, and a filter its image), the segments the
task processes are included already, and while the run reads, the processor reads neither the
preview nor the part, so the source's stream is its own, as 5a's class asks.

*Superseded by design 51 §3.3 (M6; steps 1d and 1e, 2026-12-08): a text root is handed the stored part as any other is, and a line and column are worked out from an offset; since design 56 (2026-12-20), only when asked.*

One narrowing of Q-T2's ruling, as the step's own: **a text run is read in order, whatever its
input.** The parser locates a run's events by the lines of its input, which it counts as the
engine reads the input through it; a run that seeks does not read through it, and its events
would all be on line 1. A binary format's bytes have no lines to count, and it is a binary read
that seeks the whole of its input, so it is a document that reads its input as a binary format
that is handed the part. A text document that must seek in its input, one that captures it, is
still copied to a file.

A review of 5b found one fault and five smaller things, fixed with it:
- **A text root with a binary read below it lost its lines.** The part was handed over where the
  project read a binary format anywhere (Q-S5's `readsBytes`, conservative by design), so a
  regex root with a Parquet read in a mode below it read the part through the window without the
  line index, and every event was on line 1. The root planner now publishes whether the stream
  root's own document reads a binary format (`RootPlan.streamReadsBinary`,
  `CompiledProject.documentReadsBytes`), and only then is the part handed over.
- A part whose length the store cannot say is read in order, as before 5b, where the parser threw.
- An input to be transcoded is opened and closed within the run, so a failure to close it is the
  run's last message, where it threw past the messages already said.
- The new entry points' javadoc is complete and says the run closes the readers it opens on a
  source, whatever backs the source staying its caller's; the parser's tests are
  `TestShapeshifterReader`; and the stream root's readers are checked closed.

**Built, 5c, 2026-12-07.** The editor's Run of a stored record or a file chosen runs over the
record as a source, whole however long it is: no byte array, and no 256 MiB bound. A record the
store can seek in is read where it lies (`StoreSource`), and one it cannot is read once in order,
its head read first to be shown and read again by the run; a file chosen is a file source
(Q-T4). `StreamSamples.withRecord` opens the record under the viewer's permissions and holds it open
for as long as the run takes, the run itself not lent them; `SampleSource` is the record with as much of its head as the viewer would
fetch; `PreviewRun` runs it, spilling where an element's run would, to
`stroom.shapeshifter.spillLimit` (`ShapeshifterServices.forPreview`). Text typed or pasted is
still run whole.

What is shown is bounded and says what it leaves out, each as an INFO: the input shown, as
before; the output, kept to 1 MiB and cut where a character ends; the trace, whose frames are
those whose input starts in what is shown or that lie nowhere in it, to 100,000
(`TraceRecorder.upTo`), a frame left out taking what lies within it with it, and the attempts
the same way; and the messages,
to 10,000, one said in a frame left out being the document's. A failure once the run has begun
is the run's, and no longer put down to the sample as one it could not read.

Two consequences, each the step's own:
- **A stored record now runs as production runs it, through the window**, where a text record
  ran over a whole buffer. A JSON or text record longer than the viewer's fetch is read to its
  end, where it was cut there and ended in "Unexpected EOF" (design 42 3c's finding); and the
  WARNING that a sample was cut short has gone with the cut.
- **A watched run's window keeps what it has held.** The window copies its groups because it
  moves (design 37 §5), and a copy has no place: through a window, a root template's groups, and
  anything handed on from one of them, would have gone unplaced in the trace. A watched run's
  window slices its groups instead, and a refill that moves the live region moves it to a new
  array rather than over the old, so what an earlier window lent is as it was. An unwatched run copies as before;
  its window's array and group source are no longer final fields, which the JIT never trusted as
  constants. 5d's benchmark is where that is confirmed.

**Built, 5d, 2026-12-07.** E8's configuration is one file among the engine's fixtures,
`scenarios/trailer_seek/project.json`, which every E8 test and the benchmark read. It reads the
trailer at the end, the dictionary before it, and then goes back for a header, the file's first
record, which takes a seek. Over a file of E1's layout that holds nothing (`TrailerFile`, a test
source that makes each byte as it is asked for, counts it, and refuses a place outside itself as a
stored part does), 35 bytes are read at 1 MiB, 100 MiB and 1 GiB, the trailer, the dictionary
and the header, and the run allocates the same 17 KiB at each size (`TestOnlyTheEndIsRead`). The
same bytes held whole, and read once in order and so copied to a file, give the same output.

Over Stroom's store, a part of the same layout is written as the file store writes the one part of
a stream, block-gzipped with its boundary index and no segment index, and opened as
`SegmentInputStreamProvider` opens it. At 1 GiB, 35 bytes are asked of the part; 41 KB of its
1.6 MB of compressed data are read, the blocks that hold what was asked, where a seek that inflated
its way to the end would read all of it; and the run allocates the same 87 KiB as at 1 MiB
(`TestOnlyTheEndIsReadFromTheStore`). The helper that writes and opens the part and counts the
compressed bytes, `StoredParts`, sits in the pipeline's tests in the store's package, whose
block-gzip files are the package's own; the pipeline's tests depend on the file store for it.

`trailer_seek` is a benchmark of its own, `TrailerSeekBenchmark`, where the step named a row of
`EngineBenchmark`: every workload there is measured compiling too, and the three sizes compile one
configuration. The engine's `jmh` task runs both. Its time is flat across the three sizes:
968,000, 995,000 and 993,000 runs a second at 1 MiB, 100 MiB and 1 GiB, within 2.5% of one
another, and 16,632 bytes allocated a run at every size
(`benchmarks/2026-12-07-2251-275f92c72d-trailer-seek-f5.json`). A run before it, at a load of 0.9,
had the 1 GiB row 9% lower with its forks spread from 839,000 to 994,000
(`benchmarks/2026-12-07-2234-275f92c72d-trailer-seek-f5.json`), filed as the noise it was; and
the rows as first measured in `EngineBenchmark`, the same configuration, were 993,000, 1,011,000
and 1,004,000 (`benchmarks/2026-12-07-2155-275f92c72d-run-rows-f5.json`).

The cost 5c's window might have added was measured beside them, five streamed rows of
`EngineBenchmark` at the commit before 5c and at 5c, five forks each: `regex_lines`, `win_sec`,
`apache_httpd`, `json_native` and `avro_users` moved by −0.8% to +3.4%, each within its error;
four allocated the same to the byte, and `avro_users` 1% less
(`benchmarks/2026-12-07-2131-bdf575fef4-run-rows-f5.json` against
`benchmarks/2026-12-07-2135-275f92c72d-run-rows-f5.json`). The window's fields that are no longer
final cost nothing measurable.

E8 as first written read the trailer and then the dictionary before it, which a run reads in one
pass forward: it never sought, and a mutant that spilled a seekable input passed it. The header
read last is what makes it the scenario it is meant to be. The seek is guarded twice, in `Run` and
in `Spill`, each covering for the other; a mutant of both together is what E8 catches.

## 10. Possible future work

| What | What it would save | What would bring it back |
|---|---|---|
| **Formats that write**, a plug-in's other half | the structure path's own serialisers | a configuration that writes JSON or Parquet, not XML events |
| **A stream from elsewhere**: another part of the stream, a context stream, a dictionary | the pipeline's own lookups | design 26's context functions wanting bytes, not text |
| **A classloader per plug-in**, or its libraries shaded (S9) | one plug-in's library changing another's, or Stroom's, behaviour, as Woodstox's StAX registration did | a clash between two plug-ins' libraries, or with Stroom's, that cannot be accepted |
| **A seam module of its own**, the plug-in contract and the value classes out of the engine (S9) | a format depending on the whole engine | a plug-in built outside this repository, against a published API |
