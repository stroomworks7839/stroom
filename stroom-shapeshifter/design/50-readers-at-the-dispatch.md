# Design 50 — Readers at the dispatch: a stream value, and formats as plug-ins

*Proposed 2026-12-04, from the owner's question after design 42's phase 3: "can we make these
native readers essentially plug-in functions that operate on a passed byte stream from a
variable that then emit items to match? If we can handle streams of data correctly and pass them
down then we could make the whole thing more flexible, pluggable, and allow native parsing of
embedded JSON, XML, Parquet etc within other data." And on the stream: "a new variable type
that has access to the underlying data source as a seekable input stream and holds position and
length markers." §9 holds the questions, **ruled 2026-12-04, each as proposed**: S1 to S8 as
drafted, and S9, how a plug-in is packaged, added the same day on the owner's question "will the
plugins have neat package structures to make each plugin isolated?". Nothing is built.*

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
   whole input, held up to 256 MiB (`Run.NATIVE_WHOLE_LIMIT`), which design 42 §9e step 3e met
   at 1M records and 3c met in the editor's Run.

## 2. The proposal in one paragraph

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

A **seekable** source lets a stream be re-read: a capture over the input can be a marker, not a
copy, and handed on to a reader that reads it later; a Parquet file's footer, at its end, can be
read first. A **forward** source can be read once: a stream over it is valid only until the
reading passes its end, and a reader that needs to seek cannot be given one as it is. §9 asks
what happens then (S4); the proposal is to spill it to a temporary file, bounded, and say so.

The byte path keeps copying its groups out of the window (design 37 §5) until a ruling says
otherwise (S6): markers into a seekable input are what make a huge embedded payload cheap to
hand on, but they change what a group is in every byte template, the hottest code the engine
has, and that is a reading of its own.

## 4. The reader at the dispatch

### 4.1 How it is spelt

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

**One reading per dispatch**, its records offered to the mode's templates. What a mode does with
a record is the question of §9's S5. The proposal is **the mode's dispatch strategy, as it is for
bytes** (D36, E20): in a strict mode the first template, in order, whose guard takes the record
takes it, and a record no template takes is said as unmatched content is; in a lax mode the same,
in silence. Today's behaviour, every template reading every record, is what a mode does where
each template's body is to see each record, and §9 asks whether that stays as an option.

### 4.3 What the reader is told

The compile knows every template in the mode, so it knows **every field any of them reads**: the
reader is told their union, as it is told one template's fields now (1b), and Parquet still
decodes only those columns. Group 0 is the format's image, as now: a slice of the input for a
byte-framed format (XML's, X5), a serialised form where there is none (JSON's compact form), absent
for Parquet.

### 4.4 The root

The document's template dispatching its group 0 with a `read` is how a native root is spelt. With
the input a stream, nothing holds it whole: a forward reader streams it, and the 256 MiB limit
goes. A reader that must seek, Parquet, is given a seekable input where Stroom has one, and a
spilled one where it has not (S4).

### 4.5 What goes

`MatchExpression.Native` and its three arms; the editor's json, parquet and xml kinds and their
place in the match picker, the line and the sample trial; the registry constant; design 42's
rule that a mode is all one format. A `record` template is the one template a reader feeds. The
reader's form moves to the `apply-templates` card. Shapeshifter is unreleased, so nothing is
kept for compatibility: the fixture configurations are rewritten, their inputs and goldens fixed
(the corpus's rule).

## 5. Formats as plug-ins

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
| 1 | **The plug-in.** `RecordFormat`, its registry, the Guice multibinding; JSON, XML and Parquet as formats opening streams, each a module and package of its own and the seam held by a test (S9), Parquet spilling a forward source (S4). The native arms still compile, through the new formats. | the corpus; each reader's tests against a stream |
| 2 | **The read on the dispatch.** The model's `read`, record modes choosing as S5 rules, the union of fields told to the reader; the native arms and the one-format rule gone; the fixtures rewritten. | the corpus byte for byte; `json_native`, `xml_native` and the parse rows against design 42's readings |
| 3 | **Streaming.** JSON and XML read forward from a stream in bounded memory; the 256 MiB limit gone; the parse rows at 1M records, which design 42 3e could not run. | a memory test over an input larger than the heap; the 1M rows |
| 4 | **The editor.** The read on the `apply-templates` card, its form the plug-in's options; the reader kinds out of the picker and the line; the trial of a read. | client tests; stories under the leak check |
| 5 | **Stroom's sources.** The stream store's parts and child streams as seekable streams; the editor's Run over a large native stream, read as a stream and shown in part (design 42 3c's finding). | pipeline tests; a story |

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
| S1 | Where is a reader named? | **On the dispatch**, `apply-templates` with a `read`, the mode's templates `record` matches; the native arms go. The smaller change, a generic `{"read": ...}` match arm on the template, opens the set of formats but keeps one parse per template and no choice between them. |
| S2 | Is the stream a declared type? | **Yes, `stream`**, beside scalar, list, map and set: a window onto a source by position and length, holding no bytes, sliced without copying. The input is one; a held byte value is one over memory. |
| S3 | How does a stream become text or bytes? | **Only explicitly, and bounded**: `value-of`, a comparison or a scalar capture of a stream is refused at compile time; a `bytes` reference reads it, up to a limit that is an error past it. Never implicitly materialised. |
| S4 | A reader that must seek, over a source that cannot? | **Spill to a temporary file**, bounded by a configured size, with an INFO saying so; past the bound, an error. The alternatives are to refuse (a Parquet file behind a Reader element could not be read) or to hold it in memory (today's limit, again). |
| S5 | What does a mode do with a record? | **Its dispatch strategy, as for bytes**: the first template whose guard takes it, in order; a strict mode says a record none took, a lax one does not. Today's "every template reads every record" stays as what a mode of one template does, and is otherwise gone. |
| S6 | Are a byte template's captures over a seekable input markers, not copies? | **Not yet**: groups stay copies (design 37 §5) until a reading shows the byte rows lose nothing; a stream is sliced by explicit position and length meanwhile. Markers are what would let a regex hand a huge payload on without holding it, and are §10's. |
| S7 | What does a format publish? | **Its name, its access, whether it takes a route, its options as name, type and help, and a check**; registered by Guice multibinding under Stroom; the client is told them by the resource and renders the form from them. |
| S8 | What becomes of design 42's open work? | **Its phase 5 is this design's phase 3; its phase 4, Avro and protobuf, comes after as plug-ins; the native arms are removed outright**, nothing kept for compatibility, the fixtures rewritten with their inputs and goldens fixed. |

**Added and ruled 2026-12-04, as proposed:**

| # | Question | Ruling |
|---|---|---|
| S9 | How is a plug-in packaged and kept apart? | **A module per format and a package per format** (§5a), the package's only public classes its `RecordFormat` and Guice module; the seam one engine package, **held by an architecture test** rather than a module of its own; **no classloader isolation yet**, §10's when a library clash cannot be accepted. |

## 10. Possible future work

| What | What it would save | What would bring it back |
|---|---|---|
| **Captures as markers** over a seekable input (S6) | a copy of every group; and handing a payload larger than the window to a reader | a configuration that finds a large payload with a regex and hands it on |
| **Formats that write**, a plug-in's other half | the structure path's own serialisers | a configuration that writes JSON or Parquet, not XML events |
| **A stream from elsewhere**: another part of the stream, a context stream, a dictionary | the pipeline's own lookups | design 26's context functions wanting bytes, not text |
| **A classloader per plug-in**, or its libraries shaded (S9) | one plug-in's library changing another's, or Stroom's, behaviour, as Woodstox's StAX registration did | a clash between two plug-ins' libraries, or with Stroom's, that cannot be accepted |
| **A seam module of its own**, the plug-in contract and the value classes out of the engine (S9) | a format depending on the whole engine | a plug-in built outside this repository, against a published API |
