# Design 51 — The model, simplified: seekable input, one bytes type, readers as functions, matches by what is offered

Status (design 57, 2026-12-20): built (phases 1 to 5, steps 1a to 5e, 2026-12-08 to 2026-12-15); the current model, as amended by designs 52 to 56. Amended since: group 0 is the record and `image()` its text (design 52 §7.4, against §6.7 and M15); a template's own parameters are refused in its `conditions` (design 52 §7.3, against §6.3, §6.4 and M9); an `encoding` on a reader's call over text is refused (design 52 §9, against M24); `copy`, `find` and `children` are added (design 52 §10 to §12); there is no chunked root (design 53 §10.3 W11, against §11.4 step 4c); the buffer decides nothing (design 54); locations are placed on demand (design 56). `spillLimit` stays as Stroom's copy limit (§11.1 step 1b, against §3.1 and §7.1). Ruled, not built: `conditions` beside `match` on the wire, one key spelling and a distinct reader-call instruction (design 55 §8 Q6 to Q8, against §5.1 and §6.3). Open: §11.6's evening benchmark, and design 50's phase 6, suspended (§8).

*Proposed 2026-12-08, from the owner's review after design 50's phase 5: "during the process of
adding these parsers we have potentially ended up changing shapeshifter in ways I never fully
intended or realised would be necessary. Before we go any further I would like to clarify a few
things and change course if necessary." Twelve questions were ruled the same day, each as
proposed: M1 to M8 in §2, M9 to M12 in §10. Later the same day M7 and M9 were amended, when
conditions in the match gained functions, and M13 to M15 added; on review, M16 to M19 settled
what the first draft left unsaid or had decided without a ruling, and M20 and M21 how readers
and functions are registered and which `conditions` may call. M22 to M25 settle what the design
changes about encodings (§9).*

*It suspends design 50's phase 6 after 6a (§8), replaces design 50 §4's spelling of a reader,
withdraws design 50's spill (S4), and redraws design 42 §2a's line against XPath (§6.4).
Shapeshifter is unreleased, so nothing is kept for compatibility: the fixture configurations
are rewritten, their inputs and goldens fixed, and DS3 migration retargeted (the corpus's rule).*

---

## 1. What grew, and why it is worth stopping

Design 42 added native readers to a byte engine. Design 50 turned them into plug-ins on the
dispatch and added a stream value. Each step was argued on its own, and each was reasonable.
What they add up to is not the model the owner had in mind:

| Where | What an author meets today |
|---|---|
| A template | a mode, an encoding, `consume`, a guard, parameters, declarations, one of eight match kinds (`regex`, `delimiter`, `pattern`, `parts`, `record`, `source`, `all`, `named`), match limits, captures, `ignore_errors`, the body |
| An `apply-templates` | a select, a mode, parameters, a depth limit, `ignore_errors`, a dispatch strategy, and a `read` of its own: a format, a route and options |
| A value | in-memory bytes and a stream: two types for one idea |
| The input | seekable or forward, and a spill to a temporary file when a forward input must seek, with a limit in Stroom's configuration |
| A condition | a guard before the match, `if` and `choose` in the body, and a match limit, which is a condition on a count |

The owner's model is shorter. A reader is a function like any other: it is given bytes and
returns a stream of events that is pulled, and templates pick from that stream what they match. A template's
match depends on what it is offered: byte patterns for bytes, path patterns for structured
items, value tests for plain values. The caller, Stroom, provides input that seeks.

This design is that model, and a list of what goes to make room for it.

## 2. Rulings, 2026-12-08

Each as proposed.

| # | Question | Ruling |
|---|---|---|
| M1 | Who makes the input seekable? | **The caller, and only where the project needs it.** The compiled project says whether it seeks anywhere. Where it does, Stroom provides a seekable source, copying to a local file where it holds none. The engine refuses a forward source where it must seek, naming the template. `Spill` and `spillLimit` leave the engine (§3). *Amended by §11.1 step 1b (2026-12-08): `spillLimit` stays in Stroom, under its name, as the limit of Stroom's own copy.* |
| M2 | What do templates match when a reader yields items? | **Records at a path.** The reader is pulled as events inside the engine. A template's path pattern picks which nodes are built, and each picked node is built as a map or list that its body reads freely, of only what the templates read (M15). Live matching of the open-event stack, as XSLT 3 streaming does, is not taken (§6.2). |
| M3 | Do guards survive? | **No.** A test on the item's values is `conditions` in the match (§6.3). Counts stay match limits, with a setting that counts the parent's matches as DS3's `onlyMatch` does (§6.5). A test on a variable is in `conditions` that read it. |
| M4 | What is a reader's stream used twice? | **Read again from the source.** With seekable input guaranteed, a second use opens the reader from the start. Nothing is held. The editor can say that the input is read twice (§5.3). |
| M5 | Does the language have one bytes type? | **Yes, for authors.** One `bytes` type, held or not. The engine keeps arrays inside, so that a regex is handed one with no copy (D37 stands), on the hottest path, gated as it always is (§4). |
| M6 | How are line and column known? | **From offsets.** Offsets are the truth, as they are now. A line and column are worked out from an offset when a message or an event asks, from a newline index over the input. Text runs seek like any other (§3.3). |
| M7 | How is a path pattern written? | **Design 42's route grammar, positional as it is, with `conditions` beside it.** *Amended later the same day, when predicates gained functions (M9): the first ruling put predicates in the route's text, `Event[System/EventID = 4624]`, which with functions would make the route the only place with an expression language. The route stays names and `[*]`; the condition is `conditions` of `let` and `test` in the vocabulary bodies already have (design 17 §4), §6.3.* |
| M8 | Do byte templates take `conditions`? | **Yes, the same.** One form for every kind of match: over a record's fields, a byte match's named groups, or a plain value itself. A match whose `conditions` fail is a match that fails, so the next template is tried (§6.3). |

## 3. The input

### 3.1 Who seeks

*Amended by §11.1 step 1b (2026-12-08): `spillLimit` does not go from Stroom; it stays, under its name, as the limit of Stroom's own copy.*

The engine reads its input through a `StreamSource`, which is `SEEKABLE` or `FORWARD`. Today a
forward source that must be sought in is copied by the engine to a temporary file, bounded by
`spillLimit` (design 50 S4). Under M1 the engine stops doing that:

- **The compiled project publishes `seeks()`.** It is true where any part of the project reads
  the input other than once, in order: a reader whose format's `access()` is `SEEKABLE`
  (Parquet), a slice taken behind the cursor, the input's size where the source has not said
  it, a reader's stream read twice (M4). The compiler knows each of these; it states them, and nothing outside it guesses.
- **Stroom asks before it runs.** Where `seeks()` is true and the input is not a stored part
  that seeks, Stroom's adapter copies it to a local file and hands that over. A stored part on
  the file store seeks already (5a, 5b). One on S3 is downloaded to a local file first, or read by
  its compressed frames where the store can do that; which is Stroom's choice, not the engine's.
  What does not seek: characters after a reader
  element (`InvalidCharFilterReader`, find and replace, an encoding conversion), the output of an
  earlier stage, a stream that is not the stored part.
- **The engine refuses what it cannot do.** A run handed a forward source where `seeks()` is true
  fails at the start, before reading, with a message that names the template that seeks.

What goes from the engine: `Spill`, its two seek guards, its messages and the run's spill
branch. What goes from Stroom: `spillLimit`. What moves to Stroom's adapter: the copy, with a
limit of Stroom's own, said in Stroom's terms.

### 3.2 What stays forward

A project that does not seek is handed its input as it comes, read once. Most text feeds are
this, and pay nothing for M1.

### 3.3 Lines and columns

*Amended by design 56 §8 and §9 (L2, L3, 2026-12-20): a run's events are placed only when asked, and lines are counted a span at a time; what a line and a column mean is unchanged.*

The engine already places everything by byte offset (`long`, since design 50 step 3a). Line and
column exist only for Stroom's locations and the editor's marks, and are counted as the bytes
pass, which is why a text run is read in order today (`ShapeshifterReader.storedPart`).

Under M6 the line is worked out from the offset. A newline index over the input, built as the
input is first read and extended as it is read further, answers any offset with a line and a
column in the input's encoding. Over a seekable source it can be built ahead or on demand. The
reason text runs are not handed a stored part goes, and with it the rule that only a binary root
seeks.

## 4. One bytes type

Authors see one type, `bytes`: a run of bytes from somewhere, with a `size` where it is known,
a `slice`, a bounded read, a decode as text, and a reader it can be handed to. Whether it is
held in memory is not the author's business.

Inside, the engine keeps what it has, because what it has is measured:

- A group made by a byte match is an array or a slice of one. `ByteSource` stays at two classes
  (6a's finding: a third receiver at its eight sites makes them megamorphic across a node).
- A region of a source, a payload, the input itself, is a stream over the source.
- The regex library is handed an array (D37). A `bytes` held in memory is its array; one over a
  source is read through a window, as the input is now.

What changes is the type system and what the editor offers: `stream` and the byte types
collapse into one declared type, and every function that takes one takes either.

## 5. Readers as functions

### 5.1 How it is spelt

*Ruled 2026-12-20 (design 55 §8 Q7 and Q8), not yet built: a reader's call becomes a distinct instruction and keys take one spelling rule, the spelling still to be put to the owner; the form below is what is read until then.*

A reader is called as any registered function is, with design 26's `call`, which binds its
result to a name. In the document's template the input is its group 0, as it is now:

```json
{"call": {"function": "parquet", "select": [{"parts": [{"capture": {"group": 0}}]}],
          "options": {}, "name": "rows"}}
{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "rows"}}]}, "mode": "rows"}}
```

and, for an embedded format, over a capture:

```json
{"call": {"function": "json", "select": [{"parts": [{"capture": {"label": "payload"}}]}],
          "name": "event"}}
{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "event"}}]}, "mode": "event"}}
```

`apply-templates` loses `read`. A format's options, a dictionary, a reader schema, are the
call's `options`, a map the format checks when the project compiles, as it checks them now;
`options` on a call to anything but a reader is refused. A name no plug-in has registered is
refused when the project compiles, as now. How a reader is registered is §5.5.

### 5.2 What the reader returns

A **pulled event stream** (M16): an unread document, its bytes, its format and its options.
Nothing is read until it is dispatched or iterated.

- **Dispatched**, its events are pulled and the paths of the mode's templates pick the records
  from them (§6.2). A path is relative to what was dispatched: here the document, for a built
  map or list the value itself.
- **Iterated** with `for-each`, which has no templates to pick, it yields the format's natural
  items, each built whole: a Parquet file's rows, a JSON document's top-level values, an XML
  document's root element.

Inside, a reader is `Records` as now (`next`, `start`, `end`, `problem`), told the paths to stop
at in place of a route, so the readers themselves change little.

### 5.3 Read again, not held

Under M4 a stream used twice is read twice: the second use opens the reader again over its
bytes, which seek (M1, and `seeks()` is true for such a project). Nothing is held behind the
author's back (design 23's contract). The editor says so on the variable.

### 5.4 Which fields a reader decodes

Parquet decodes only the columns its templates read, because the compiler tells it (design 42,
1b). With a reader's stream in a variable, the compiler follows the variable to where it is dispatched
and takes the union of the paths and fields of that mode's templates. Where the stream also
goes somewhere the compiler cannot see through (handed to a function, stored in a map), the
reader decodes everything, and the compiler says why.

*Amended at 3c, 2026-12-08.* Since each dispatch reads again (M4), a dispatch always knows its
mode's fields, wherever the events came from: nothing a dispatch reads is decoded whole. Events
handed on where the compiler does not follow them, as a parameter or into a map or a list, are
read by a reader made as the dispatch runs, told that mode's fields as one made at compile is; the
compiler warns where they are handed on, since the reader's format refusals are then found as the
run goes. A function is refused events still (2b). "Decodes everything" returns only where events
are iterated (4f) or built into nodes (3f).

### 5.5 How a reader is registered

Shapeshifter has three kinds of function today. **Built-in instructions** (design 17):
`substring`, `add`, `format-date` and the rest, a fixed vocabulary the compiler knows, no
registry. **Registered functions** (design 26): a `FunctionDefinition`, a name, a `Signature`,
a `Purity` and a binding to a run, bound by its module into a Guice set that becomes the
`FunctionRegistry`, and called with `call`. **Formats** (design 50 S9): a `RecordFormat`, bound
by its module into another Guice set that becomes the `FormatRegistry`, and reached today by the
`read` on a dispatch.

Readers stay plug-ins, installed as they are now, and become functions to the author (M20):

- **One name space.** `call` names a registered function or a format; the compiler looks the name
  up in both registries, and Stroom refuses at start-up a format and a function of one name.
  The editor offers both in one picker.
- **Two contracts.** A format keeps `RecordFormat`, because a reader has facts an ordinary
  function has not, and the compiler needs them: whether it must seek (`access()`, which
  `seeks()` reads, M1), its options checked when the project compiles, the paths it is to
  project (M15), and whether it makes an image. `FunctionDefinition` stays as small as it is.
- **Two new kinds.** `Kind` gains `BYTES`, the one bytes type (M5), and `EVENTS`, the stream a
  reader returns, so that a reader's signature can be stated and checked like any other.
- **A reader is `PURE`**: it reads its bytes and nothing else.

## 6. Templates

### 6.1 A match depends on what it is offered

| Offered | Matched by | Kinds |
|---|---|---|
| bytes | byte patterns | regex, delimiter, pattern tree, parts: as now |
| a structured item: a reader's stream, a record, a built map or list | a path pattern | `path`, a route, with `conditions` (§6.3) |
| a plain value: a number, a string, a date | a value match | `value`, any plain value or one of a type, with `conditions` over `.` (M19) |

*Amended by §11.4 step 4b1 (2026-12-10): a value or byte template beside a path in a mode is refused, "a mode reads one kind". The rule in full is §11.4's "Decided here" bullets under "Built, 4b1", confirmed against the code (`TemplateUses.refuseMixedModes`) in pass 2 (design 57 Q5, closed by design 58 §3, K14 and K20, 2026-12-20), and the sentence below now states it.*

A mode that holds a path template holds only paths, beside templates with no match, called by
name, and the document's: a byte or value template beside a path is refused at compile, "a mode
reads one kind". A mode with no path may mix byte and value templates, a value template being
offered the value only while nothing of it has been eaten or excised. A value template is refused
in the mode a document that loops over its input dispatches that input into (the default mode
where no document template dispatches it); a stream root is exempt: its dispatches are dispatches like any other's. Every kind
takes `conditions`. `record` goes: it is a `path` of one step. `named` goes as a kind: a named
template is a template with no match, called by name (M11). `source`, the document's template,
matched once with its body split around the loop over the input, and `all`, which takes the
whole of what it is offered faster than any pattern, stay as they are (M17).

### 6.2 Records at a path

Under M2 a reader yields events inside the engine, and the path patterns of the templates it is
dispatched to decide which nodes are built. Each node a template picks is built as the engine's
maps and lists, of what the templates read of it (§6.7), and the body reads it freely: `get`,
`for-each`, a nested dispatch. A node no template picks is passed over without being built. One
record at a time is held, and a file of any size streams, as design 42 phase 3 and design 50
phase 3 read today.

The record is complete before a template sees it: the reader has passed its end event, so a
`conditions` that read a descendant read the built value, not the stream, and nothing is read ahead
or rewound. A template that refuses the record leaves it for the next template, the same value;
the reader goes on from after it either way. Deciding at a node's start, without building it,
is what an event stack would need, and is why M2 refused one.

### 6.3 The `conditions`

*Ruled 2026-12-20 (design 55 §8 Q6), not yet built: on the wire `conditions` moves beside `match`; inside `match`, as below, is what is read until then.*

*Amended by design 52 §7.3 (2026-12-16): a template's own parameters are refused in its `conditions`.*

*Amended (design 57 L6, 2026-12-20): the example's `{"capture": {"field": "Name"}}` was not current when written; since design 42 §8 ruling 6's amendment of 2026-11-26 a field is read as a label, `{"capture": {"label": "Name"}}`.*

*Named `where` until 2026-12-12, when the owner ruled it `conditions`, in the configuration, the
model, the engine and the editor alike: the notes in §11 written before then say `where`.*

`Conditions` are a test inside the match, beside the pattern. A template whose pattern matches
and whose `conditions` fail has not matched, and the next template is tried, as if the bytes or the
item had not fitted. A match that fails its `conditions` is no match: it counts toward no match
limit and moves no match number.

Under lax dispatch, which searches the region, a template's pattern finds its first occurrence;
if the `conditions` fail there, that template has failed this attempt, as if its pattern had found
nothing, and the other templates are tried (M18). It does not search on for a later occurrence
that would pass: that would put a loop in the hottest code, and an author who wants the first
`ERROR` line writes `ERROR` into the pattern.

It is written in the vocabulary a body already has (M7, amended), because design 17 §4 ruled
"instructions, not expressions" and that ruling stands: a function is an instruction that binds
a name, and a condition compares references. `Conditions` have two parts: `let`, the function
instructions it needs, each binding a name; and `test`, one condition, as an `if` takes.

```json
"match": {"path": "Event",
  "conditions": {
    "let":  [{"substring": {"select": [{"parts": [{"capture": {"field": "Name"}}]}],
                            "start": 0, "length": 3, "name": "prefix"}}],
    "test": {"eq": {"left": {"ref": "prefix"}, "right": {"value": "abc"}}}}}
```

- **Over a record**, `conditions` read its fields.
- **Over a byte match**, they read the match's groups: a line regex whose `level` group must be
  `ERROR`. `Conditions` cost nothing where none is written: the compiled match has none, and
  the dispatch loop takes no branch for one (§7.2).
- **Over a plain value**, it reads the value itself.

`Conditions` may read a variable or a parameter in scope. That is how the guard's one other use
is spelt (M3), and how a record is tested against one before it: the parent declares the
variable, the earlier sibling's template writes it (design 35: a descendant shares its
ancestor's variable), and the later one's `conditions` read it as it stands when that record is
reached (§6.6). Under `any` dispatch, which tries templates in list order over a working copy,
"before it" is not before it in the data; the compiler warns where `conditions` under `any`
reads a variable a sibling template writes (M13).

Every field and group `conditions` read is a reference the compiler sees, so the reader is told
of it as it is told of a body's (§5.4), and Parquet still decodes only the columns read.

`Conditions` that read no group and no field of the item, only variables and parameters, cannot
change their answer by matching, so the engine may evaluate them before the match and skip the
attempt where they fail. That is an optimisation the compiler licenses from what the `conditions`
read, and is invisible to the author.

In substance this is today's guard condition moved into the match, given pure functions, and
run after the match so that it sees the captures and fields. Before a byte match, the guard ran
first and could not see captures; over records, it saw fields but was not part of the match.

### 6.4 The line, redrawn

*Amended by design 52 §7.3 (2026-12-16): a template's own parameters are refused in its `conditions`. Design 52 §11 (X2, built 2026-12-17) adds `find`, a pure accessor that picks a child by a member's value.*

Design 42 §2a held that selection is by position alone and every decision about a value is made
in a guard or the body, because "once a match can ask a question about a value, the pattern
language grows predicates, axes and functions until it is a query language and the body is an
afterthought." M3, M8 and M9 cross that line. This draws a new one (M9, amended):

> **`Conditions` are an `if` test that runs before the template takes the item, and can neither
> write nor change anything.**

So: `let` takes pure functions only, and the compiler refuses output, `append`, `put`,
`remove`, `clear`, `apply-templates`, `call-template` and `emit-error` there. A registered
function is admitted by the purity it declares (design 26 §4): `PURE` and `CONTEXT`, which reads
the run's context, the feed or the clock, with no effect, are allowed; `IMPURE` is refused
(M21). `Conditions` read
its own item, its match's groups, and variables and parameters in scope; nothing else. No axes,
no `//`, no `conditions` over another record. What design 42 said about the rest stands: anything
across records is a list or a map the author keeps.

A descendant within the picked record is the item's own, built before the `conditions` run, and is
read with `get` as a body reads it: `a` whose `b.c` is `x` is written as `conditions` over
`get(get(., "b"), "c")`. What `conditions` cannot ask is whether *any* element of a list
satisfies a test, since nothing in the reference vocabulary iterates, and a `for-each` setting
a flag writes; `contains` answers it for a list of plain values only. That question is the
body's, or a pure `any` and `every` condition, ruled on its own should it prove common.

The route stays design 42's: positional, a chain of names and `[*]`, parsed once by its owner,
which publishes every fact about it (the standing rule), and rendered by the editor as crumbs.
It does not grow conditions in text. Should the JSON prove too heavy to author, design 17 left
one door open, an expression front end that compiles down to these instructions; it would be
added for bodies and `conditions` at once, never for `conditions` alone.

### 6.5 Counts

Match limits stay, as an attribute of the template: the fewest, the most, and which of its
matches produce output. Under M3 they gain a setting that counts the **parent's** matches, which
is what DS3's `onlyMatch` counts; the migration writes that in place of the guard over
`matchIndex()` it writes now, spelt `"of": "parent"` beside `min`, `max` and `only` (M10).

### 6.6 Context lives in variables

The engine builds no document and keeps no state behind the author's back (design 23's
contract). Records at a path (M2) were chosen over an event stack for that reason, and what
design 42 §2a said of context stands unchanged: *capture above, dispatch below, decide in the
body.* Whatever a template needs beyond its own record, the author keeps, in the open:

| What is needed | How it is reached |
|---|---|
| A parent or an ancestor | A capture or a variable set above is in scope for everything dispatched below it. Nothing is kept for it. |
| An earlier sibling | Put in a variable, a list or a map as it passes, which costs only what is kept. |
| A later sibling, or any record by key | Two dispatches: the first fills a list or a map, the second reads it. The second reads the source again (M4), so the first pass is not held. |
| A descendant | In the record the template picked: read with `get`, `for-each` or a nested dispatch. |

Two things are held, both bounded, and neither is a document: the reader's stack of open nodes,
as deep as the nesting, which is how a path pattern knows where it is; and the one record a
template picked, built of what is read of it (§6.7) so that its body reads it freely. A
template that reads a very large node whole, the root of a gigabyte document, builds all of it;
the remedy is to pick lower and keep what is needed in variables. The editor says where a node
is built whole (M15).

### 6.7 What a record holds

*Amended by design 52 §7.4 (F3, 2026-12-16): group 0 is the record itself, however it was built, and reading it builds the record whole; its text, "its image" below, is `image()`.*

**One pick a mode** (M14). A reader builds a node where a template's path picks it. Where two
templates of one mode pick at different depths, one at `a` and another at `a/b`, the reader
would have to build `a` and offer `a/b` from inside it as well, which is the overlapping,
stateful reading M2 refused. So the outermost pick is the record, and what lies inside it is
reached by dispatching the built value to a mode of its own. The compiler refuses a mode where
one template's path lies inside another's, naming both.

**The paths read, and nothing else** (M15). Today a reader is told the fields its templates
name, skips every other member as it streams past (Jackson's `skipChildren`, StAX's
`skipElement`, Parquet's column projection), and builds a named field all the way down. Under
M15 it is told the **paths** read, as the compiler sees them in all `conditions` and bodies: a
`get(get(., "b"), "c")` is the path `b/c`, and the reader builds `b/c` alone and skips the rest
of `b`. What a record holds is then exactly what its templates reference.

A node is built whole only where something reads it whole, and the compiler says which:

- its image, group 0, where a template reads it (X5, as now);
- a dispatch of the node, or of one of its members, to another mode: the paths that mode's
  templates read are added to the projection, where the compiler can follow the dispatch;
- a node handed to a function, stored in a variable, or dispatched where the compiler cannot
  follow it.

The editor shows where a node is built whole and why, as §5.4 does for a reader that decodes
every column. The projection is a fact the compiler publishes; the readers act on it and nothing
else infers it (the standing rule).

## 7. What goes, and what it costs

### 7.1 What goes

*Amended by §11.1 step 1b (2026-12-08): Stroom's `spillLimit` does not go; it is the limit of Stroom's own copy.*

- **The engine:** `Spill`, the run's spill branch and its seek guards; the guard, its evaluation
  before the match (`Level.guarded`) and its instrumentation; `MatchExpression.Record`, for
  `path`, and `Named` as a kind of match; `ApplyDirective.read` and `ReadFormat`; the stream type
  as a type of its own.
- **Stroom:** `spillLimit`; the rule that only a binary root is handed a stored part.
- **The editor:** the guard's card; the read on the `apply-templates` card; `stream` in the type
  picker as a type apart from bytes.
- **The corpus:** every configuration that writes a guard, a `read` or a `record` match is
  rewritten. Inputs and goldens stay.

### 7.2 What it costs

- **The hot path.** `Conditions` on a byte match add a branch where they are written and none
  where they are not. The byte rows are gated as always: the full suite at the base and the head,
  five forks, interleaved, `PrintInlining` of the dispatch loop against the base.
- **Lines from offsets.** A newline index replaces counting. The text rows are gated the same
  way.
- **The editor.** The match picker, the read card and the guard card change together. Design 46's
  rungs and design 47's counts are re-taken on the new model.

## 8. Design 50's phase 6

*Amended by design 54 §1 and §9 Q5 (2026-12-18): a root match that reaches the end of a full buffer with input unread is FATAL whatever its shape, and design 50 S14's carrying across refills (6c) is marked superseded by it (design 57 Q10). 6b to 6d remain suspended and unbuilt.*

6a's note (design 50 §12.1) stands: a third `ByteSource` class is refuted by the compiler, and
markers, if they come, are made at a site of their own. 6b to 6d are **suspended** until this
design is built. Two of 6a's findings change under this design: under M6 a text root over a
stored part seeks, so a regex capture over a stored part can be a marker after all; and under M1
every seeking run is handed a source that seeks, so a marker never meets a forward source. Phase
6 is asked again when this design's phases are done.

## 9. Encodings

*Amended by design 52 §9 (2026-12-16): an `encoding` on a reader's call is refused where the compile can see the argument is text (M24). Lines are counted and placed on demand since design 56 §8 and §9; what a line and a column mean (M22) is unchanged.*

Design 50's encoding review (§17 there) left a model this design keeps whole: every value carries
the encoding its bytes are text in, or is raw; a reader reads the encoding its bytes carry, decoded
to UTF-8 as it reads (`TextInput`), and does not obey an encoding the document declares (X6); a
reader's fields are UTF-8; and a template that declares no encoding reads what the templates
handing it text read, compiled once for each it can be handed (`EncodingInheritance`). `Conditions`
are compiled per encoding as the guard was, reading values by the encodings they carry. Four of
this design's changes cross that model, and each has a rule.

**The copy Stroom makes is UTF-8** (M25). After a reader element, Stroom holds characters, not
the feed's bytes, and design 50 settled (fault A) that such text is handed as UTF-8 and read as
UTF-8, whatever `source.encoding` says. The seekable copy of it (§3.1) is written as UTF-8 and
handed over marked so, carrying that fix through the copy. Its locations are of the filtered text,
as they are now.

**A line is found in the run's encoding, and a column counts characters** (M22). Today's
`LineIndex` counts every `0x0A` byte a newline and a column in bytes: right for ASCII and the
single-byte encodings, wrong in UTF-16 and UTF-32, where a newline is two or four bytes, a line
start lands within one, and an `0x0A` byte is part of other characters too; and a column in UTF-8
counts a multibyte character more than once. Under M6 a newline is found as a character of the
run's encoding, resolved (a byte order mark read under `auto`), and a column counts characters
from the line's start, decoded from there over a seekable source. Under E3, a row declaring
another encoding is placed by the run's lines, as now.

**The index is sparse** (M23). The index today forgets the lines behind the reading, so that its
memory is bounded (design 23 §1). Placing any offset on demand needs the lines behind it, which a
terabyte of short lines cannot hold. So the index keeps a checkpoint, an offset and the line count
there, every so many MiB as the input is first read, and places an offset by counting newlines
forward from the checkpoint before it: memory in proportion to the input's size over the
interval, and a placement's cost bounded by the interval.

**A reader's call may say the encoding** (M24), as the owner's first sketch had it,
`parseParquet(stream, [optional encoding])`. With one bytes type (M5), the tag is all that tells
raw bytes from text, and a tag can be wrong or absent where bytes were cut from somewhere. What a
text format reads by is, in order: the `encoding` on the call, where there is one; the encoding the
bytes carry; and for raw bytes, the format's own reckoning (a byte order mark, then UTF-8). A
binary format, Parquet or Avro, reads its bytes as they are and refuses an `encoding` on its call;
its strings are UTF-8 by its own specification. A byte mode keeps the template's declaration (E3).
No other way to retag bytes is added.

What is to be checked rather than ruled: `conditions` comparing a reader's UTF-8 field with a group
read in ISO-8859-1, or with a literal, compares characters, not bytes. Step 4a carries the test,
and fixes the comparison if it fails.

## 10. Rulings, 2026-12-08, continued

Each as proposed.

| # | Question | Ruling |
|---|---|---|
| M9 | Where is the new line (§6.4)? | **`Conditions` are an `if` test that runs before the template takes the item, and can neither write nor change anything.** *Amended later the same day, on the owner's "I can envisage situations where a user would want to test the value of something after a substring etc so I think adding function support is the right call": first ruled as comparisons alone, no functions. Pure functions are allowed in `let`; `conditions` read its item, its groups, and variables and parameters in scope; no axes, no `conditions` over another record.* *Amended by design 52 §7.3 (2026-12-16): a template's own parameters are refused in its `conditions`.* |
| M10 | How is a count of the parent's matches spelt? | **`match_limits.of: "parent"`**, beside `min`, `max` and `only`, which count the template's own matches where it is absent. |
| M11 | Does `named` stay a kind of match? | **No**: a named template is a template with no match, called by name. The editor shows it apart, as it does now. |
| M12 | In what order is it built? | **Input first, then the type, then readers, then templates**: (1) `seeks()`, the engine's refusal, Stroom's copy, lines from offsets, `Spill` removed; (2) one `bytes` type; (3) readers as functions, `read` removed; (4) path patterns, `conditions`, the parent count, guards removed; (5) the editor and the rungs. Each phase is gated, reviewed and committed apart. |
| M13 | Under `any` dispatch, may `conditions` read a variable a sibling template writes? | **Yes, with a warning** naming the `conditions` and the template that writes the variable: `any` tries templates in list order over a working copy, so "the record before" is not the one before in the data. Strict and lax dispatch, and readers, go in data order and are not warned. |
| M14 | Where templates of one mode pick at different depths, which is the record? | **The outermost pick.** What lies inside it is reached by dispatching the built value to a mode of its own; the compiler refuses a mode where one template's path lies inside another's (§6.7). |
| M15 | How much of a picked record is built? | **The paths its templates read, and nothing else.** The reader is told paths, not fields, and skips the rest as it streams. A node is built whole only where something reads it whole (its image, a dispatch the compiler cannot follow, a function, a variable), and the editor says where and why (§6.7). *Amended by design 52 §7.4 (F3): group 0 is the record however it was built; its text is `image()`.* |
| M16 | What does a reader function return? | **A pulled event stream**, as in the owner's first sketch: dispatched, the mode's template paths pick records from it; iterated with `for-each`, it yields the format's natural items, built whole. A path is relative to what was dispatched (§5.2). |
| M17 | Do `source` and `all` stay kinds of match? | **Yes.** The first draft dropped them unruled. `source` is the document's template, matched once with its body split around the input's loop; `all` takes the whole of what it is offered, faster than a pattern could. `record` (now a `path`) and `named` (M11) go (§6.1). |
| M18 | Under lax dispatch, what follows `conditions` that fail at a pattern's first occurrence? | **That template has failed this attempt**, as if its pattern had found nothing; the others are tried. It does not search on. A match that fails its `conditions` counts toward no limit and moves no match number (§6.3). |
| M19 | How is a template offered a plain value spelt? | **`"match": "value"`**, any plain value, or `{"value": {"type": "integer"}}` for one type, with `conditions` over `.` (§6.1). |
| M20 | How is a reader registered, now that it is a function? | **One name space, two contracts.** Formats stay plug-ins in their own `FormatRegistry`, with `RecordFormat`'s richer contract; `call` resolves a name across both registries, and a clash is refused at start-up. `Kind` gains `BYTES` and `EVENTS` (§5.5). |
| M21 | Which registered functions may `conditions` call? | **`PURE` and `CONTEXT`**, by the purity each declares (design 26 §4); `IMPURE` is refused when the project compiles (§6.4). |
| M22 | What are a line and a column? | **A line is found in the run's encoding, resolved; a column counts characters.** Today's index counts `0x0A` bytes and byte columns, wrong for UTF-16 and UTF-32 and for multibyte UTF-8 columns (§9). |
| M23 | How is the line index bounded over a seekable input? | **Sparse checkpoints**: an offset and a line count every so many MiB, an offset placed by counting forward from the checkpoint before it (§9). |
| M24 | How does an author say what encoding a reader's bytes are in? | **An `encoding` on the reader's call.** A text format reads by the call's encoding, else the bytes' own, else, for raw bytes, its own reckoning; a binary format refuses one. No general retagging instruction (§9). *Amended by design 52 §9 (2026-12-16): refused where the compile can see the argument is text.* |
| M25 | In what encoding is Stroom's copy of a reader element's output? | **UTF-8, handed over marked as UTF-8**, carrying design 50's fault-A fix through the copy (§9). |

## 11. Phases, in steps — proposed 2026-12-08

M12 sets the order: the input, the type, the readers, the templates, then the editor. Each phase
leaves the engine whole and the corpus green, so the work can stop after any of them. Each step
is built, gated, mutation-checked, reviewed and committed on its own, as design 50's were.

**The standing gates**, which every step meets unless it says otherwise:

- the engine, config, pipeline, format, regex and xmlbench modules' tests (the xmlbench and regex
  modules read configurations too, and a syntax change has broken them unseen before);
- Checkstyle on every module touched;
- every fixture's golden unchanged, byte for byte: the corpus's inputs and outputs are fixed,
  its configurations rewritten where a step changes the syntax;
- mutation checks of what the step adds, each kept and restored by copy and checked with `cmp`;
- a step that touches the dispatch loop, `Level`, `Body`, `Splitter` or `InputWindow` is also
  gated as the byte path always is: `PrintInlining` of the hot methods against the base, and the
  full suite at the base and the head, five forks, interleaved by round with the order
  alternated, every byte row within its 99.9% interval, at a quiet load.

### 11.1 Phase 1, the input (M1, M6)

| Step | What | Gate |
|---|---|---|
| 1a | **`seeks()`.** The compiled project says whether it reads its input other than once, in order, and which template makes it so: a reader whose format is `SEEKABLE`, a slice behind the cursor, the input's size where the source has not said it, a reader's stream read twice. Computed where the root is planned (`RootPlanner`), published on the compiled project, nothing else infers it. Nothing yet acts on it. | a test per cause and one for none; a mutant that drops each cause caught |
| 1b | **Stroom provides.** Where `seeks()` is true and the input is not a stored part that seeks, `ShapeshifterReader` copies the input to a local temporary file, with a limit of its own in Stroom's configuration, hands the engine that, and deletes it after the run, however the run ends. Characters from a reader element are written as UTF-8 and handed over marked so (M25). The S3 store's part is downloaded the same way until it seeks by itself. | pipeline tests over a reader element's output and a forward stream with a seeking project; a reader element's output under a project declaring ISO-8859-1 read as UTF-8; the file gone after a failed run; `expected.yaml` regenerated |
| 1c | **The engine refuses.** A run handed a forward source where `seeks()` is true fails before it reads, naming the template. `Spill`, the run's spill branch in `Run` and `Body`, its two seek guards, its messages and `spillLimit` go. | the refusal tested per cause; design 50's E8 tests re-pointed at a seekable source, their byte counts unchanged; `trailer_seek` rows unchanged |
| 1d | **Lines from offsets.** `InputLocations.LineIndex` becomes a sparse index (M23), checkpoints of an offset and a line count built as the input is first read, an offset placed by counting forward from the one before it; newlines found as characters of the run's resolved encoding, columns counted in characters (M22); `RunLocations` and `FilterRun` ask it for what they counted. | every located event and message in the corpus and the pipeline tests unchanged, save where a column moves from bytes to characters, each such change listed; UTF-16 and UTF-32 inputs located right, which today they are not; a multibyte UTF-8 column; an offset placed behind the reading and ahead of it; memory flat over a large input of short lines, read in order and over Stroom's copy of one (1b); the text rows gated as the byte path |
| 1e | **Text roots seek.** `ShapeshifterReader.storedPart` hands the engine a stored part for every run, not only a binary root's, and stepping and the editor's marks are located from offsets. | stepping's and the editor's location tests unchanged; the full suite once at the base and the head |

**Built, 1a, 2026-12-08.** `CompiledProject.seeks()` publishes a `RootPlan.Seek`, the template
and, where it is the cause, the format, settled by `RootPlanner` beside the plan's other facts.
Today's engine has two causes, not the four the step lists, because only a stream root's input is
ever read forward: a root over the window reads its input once through it, and every stream made
below a root is a region of the root's input or of bytes held. So a slice taken behind the
cursor, the input's size, a second read, and also a capture, a call, a guard or a read in a loop,
are all one cause, *the document does more with its input than read it once* (`readsOnce`,
design 50 Q-S1); the other is *its one read is of a format that seeks*. A reader's stream read
twice (M4) joins the first when phase 3 builds it. `TestRootPlanner` names each cause and none,
and runs every project it compiles over an input read in order with no place to copy it to: the
run ends for want of one exactly where `seeks()` says it seeks, so the compile's fact and the
run's behaviour cannot drift apart, and where it does not seek, runs cleanly and writes what it
reads. The run's message when it copies is now the `Seek`'s own, worded for every cause: "Template
'source' does more with its input than read it once", where it said the template "captures its
input, or reads it more than once", which a guard or a call does not. Seven mutants (each cause
dropped, a read inside an element missed, the fact never published, a document that reads once
said to seek, a document read once never run, the run wording its own reason) are caught.

**Built, 1b, 2026-12-08.** The pipeline's `InputCopy` is handed every run's input and the compiled
project. Where `seeks()` is empty, or the input already seeks and says its length, it hands the
input on untouched; otherwise it copies it to Stroom's temporary directory, up to
`stroom.shapeshifter.spillLimit`, and the run is handed the file, which is deleted when the run
ends, however it ends. `ShapeshifterReader`'s one run method uses it, so the element and the
filter both do, and so does the editor's preview of a record read in order. Any part that does not
seek is copied the same way, whichever store it comes from. The copy is said as an INFO in Stroom's
own words ("…: Stroom copied N bytes of it to a temporary file"), so that it is never taken for
the engine's spill, which is no longer reached and goes in 1c. An input that cannot be copied
(past the limit, known to be so before a byte is read, no temporary directory, a write that fails)
is an ERROR naming the template that seeks, and so is an input that said its length and ended short
of it, as the engine's copy refused it. An input that fails to open or to be read as it is copied
is a FATAL in the run's own words, "Reading the input failed: …", and what was copied is deleted
at once. A run not made says the project's compile warnings first, as the run would have; the
parser then hands on an empty document, and the preview shows the input compiled but not run,
saying where it shows only the record's head. Characters from a reader
element are already encoded as UTF-8 for the parser and the project compiled for UTF-8 to read
them (design 50's fault A), so a project declaring ISO-8859-1 copies and reads "café" unchanged;
M25 needed no new code, only the test. The format cause's reason is reworded "reads its input as
parquet, a format that seeks", so that the copy's message reads as one sentence.

*Deviation from §3.1:* `spillLimit` does not go. It stays, under the same name, as the limit of
Stroom's own copy that §3.1 asks for, its description reworded; `expected.yaml` holds only its
value, which is unchanged, so it was not regenerated. 1c removes the engine's `spillLimit` use,
not the setting. Nine mutants (never copying, copying an input that seeks, never deleting, the
bound unchecked after the copy and before it, no place not refused, a refusal handing on no
document, the parser and the preview each running over the input rather than the copy) are caught,
and six more from the review (each refusal dropping the warnings, a short input run as whole, an
input's failure escaping, the head left unsaid, a failed copy kept until close).

The copy reads the input through `InputLocations.LineIndex`, as the engine's spill did, so the
index holds every line start of a large copied input before the run begins. 1d's sparse index
mends this; its gate now says so.

**Built, 1c, 2026-12-08.** A streamed run of a project that seeks is refused before it reads a
byte where its source does not seek or does not say its length: a FATAL, "Template 'source' …, and
its input is read once in order: it must be handed a source that seeks, and is not run", after the
compile's warnings, as every run says them first. A run held whole is never refused, its input
being in memory. `Spill`, `SpillPlace`, `TestSpill`, the run's spill branch, `Body`'s spill and
its seek guard, and the engine's own services (`Shapeshifter.ownServices()`, whose only service
was a place to spill to) are gone; the engine's entry points that take no services give a run
`Services.NONE`. A format that seeks is handed the stream where it lies: every stream below a
stream root is a region of its input or of bytes held, and the input was checked as the run began.
The place to copy to moved to the pipeline, as `CopyPlace` beside `InputCopy`, and a parser or
preview outside Stroom copies to the JDK's temporary directory (`CopyPlace.ALONE`) as before.

`TestRootPlanner`'s agreement test now runs every project twice: over an input read in order it
is refused exactly where `seeks()` says it seeks, and otherwise runs cleanly with nothing to copy
what it missed; over a source that seeks, every project runs cleanly. Design 50's E tests
(`TestFormatsReadFromTheEnd`, `TestOnlyTheEndIsRead`, `TestParquetRead`, `TestStreamRoot`) are
re-pointed at a source that seeks, through a new `EngineHarness.runProjectSought`; their outputs
and the trailer's allocation bounds are unchanged, and the INFO that counted the bytes copied is
gone with the copy. Each now also shows the refusal over a stream. Eight mutants (never refusing,
a source that seeks and says no length let through, a source that seeks refused, a run held whole
refused, a refused run run anyway, the place to copy to never found, Stroom giving none, a parser
outside Stroom given none) are caught, the last by a test added for it.

From the review: `ParquetReadBenchmark`'s `streamed` row, which measured the engine's copy, would
have failed at setup; it is now `onDisk`, the file read where it lies on disk against `held` in
memory, Stroom's copy not measured there. `TestStreamRoot` hands a project that reads its input
once a stream read once, and memory only to one that seeks, so both of `Body`'s paths stay
covered. `TestSpill`'s edge cases moved to `TestInputCopy` (the bound met and passed by one byte,
a bound of nothing and of the longest there is, a source that seeks without a length, a directory
not there, a file that will not be deleted warned of once), and `TestCopyPlace` is new. The probe
that shows a refused input unread counts every way of reading it. Four mutants more (a negative
bound, the bound summed where it wraps, a read-once root unplaced, the input drained before the
refusal) are caught; the wrapped bound only once the test's time limit ran on its own thread, as
a loop asking for no bytes is never interrupted.

*Not run:* the `trailer_seek` rows. The benchmark's source is a `TrailerFile`, which seeks, so
the spill was never reached; per run, the change takes away a `Spill` allocated and closed and adds
one `seeks()` lookup, and nothing it reads or how it reads it moves. The rows are for a quiet
evening run if wanted.

**Built, 1d, 2026-12-08.** `InputLocations.LineIndex` is gone; `LineIndex` (pipeline) places an
offset from sparse checkpoints, a line and column at the first character past every 256 KiB,
counting forward from the one before it, or from the last offset placed where that is nearer. It
counts in the engine's offset space: the bytes as stored, or, where the window transcodes (UTF-16,
the CJK family), the UTF-8 it reads in their place, decoded as `Transcode` decodes. A newline is a character of that
space, and a column counts characters: a UTF-8 byte that continues a character starts none, and in a single-byte
encoding every byte is one. Over an input read once in order the run reads through the index,
which holds the bytes from the checkpoint at or before what an open match can reach and lets go of
the rest, checkpoints with them; a source that seeks and says its length (a stored part, Stroom's
copy) the index reads for itself, from a checkpoint, ahead of the run or behind it, holding at
most the last chunk it read. Stroom's copy is therefore no longer counted as it is made: the copy reads the input as it
came, and the index reads the copy. Each open match keeps its position once placed, so
the events of its body, and an enclosing match asked again after an inner one moved the cursor on,
are not counted again. `ShapeshifterReader`, `FilterRun` and `RunLocations` share the one index.

*Columns moved:* none. Every located event and message in the pipeline tests is unchanged, the
DS3 corpus's included. *UTF-32:*
Shapeshifter offers no UTF-32 encoding, so the gate's UTF-32 half has nothing to locate; UTF-16LE
and BE are located right (`TestLineIndex`, and end to end through the parser in
`TestShapeshifterReader`, with UTF-8 and windows-1252 beside them), where before no line of a
UTF-16 input ended and its columns were bytes of the stored text. A multibyte UTF-8 column, an
offset ahead of the reading and behind it, past the end and let go of, and memory over two million
short lines read once (under two spacings of bytes, under four checkpoints) and over a file read
by the index (a chunk of bytes, a checkpoint per spacing) are tested; so is a project that seeks located
over Stroom's copy, the copy deleted after. Six mutants (columns in bytes, a transcoded input
counted as stored, nothing let go of, one checkpoint only, a source that seeks read through the
index, an open match placed one byte on) are caught; a seventh found a guard no input reaches,
which is deleted.

*The text rows:* not run, and not needed. The step touches only the pipeline; the engine suite's
text rows run `Shapeshifter.run` with no line index, so nothing they measure moved. The live
path's cost is a byte loop per read, where there was one before.

From the review: the index decided it was transcoding on `transcodeFrom()` alone, where the engine
also asks that the project is no stream root (`Run.transcodes()`): a stream root over UTF-16 or the
CJK family is read by its format as stored. So a project that seeks over UTF-16, which compiles
where its source template only reads, was handed Stroom's copy wrapped to be read once and refused,
and a stream root read once was counted in the wrong space. The index now asks as the engine asks:
a stream root over such an encoding is counted in its stored bytes, its characters decoded a byte
at a time (slow, and only there), a count starting again with a fresh decoder between characters
or, in ISO-2022-JP, whose shift state is known only at a line's start, only there. A project that
seeks is always a stream root, so a source it seeks in is never wrapped; one over UTF-16 now runs
over the copy. JSON in another encoding than UTF-8 gives no byte offsets (`JsonRecords`), so its
records have no position either way; the decoded counting is tested on the index. A byte order
mark opening the input is no column. Over a source that seeks, the index reads only as far as an
offset asks, holds the last 64 KiB it read and the count at the start of it, so a stored part is
read once when placed in order and opened again only for an offset further behind. The stream the
run reads through the index skips nothing for a count of nothing and cannot be reset; the hold-back
of half a pair of surrogates, which no decoder needs, and `InputLocations.currentInputOffset()`,
which nothing but a test called, are gone. Ten mutants (a stream root counted as transcoded, the
mark a column, a shifting encoding started again mid-shift, what is held not counted from, its
start not carried on, the source read past the offset asked, a negative skip, a reset passed on, a
pair of surrogates two characters, and the earlier off-by-one placing) are caught; four of them
only once a test was made to reach the path, and the cursor kept after a read ahead, which spared
no work the held start did not, is deleted.

**Built, 1e, 2026-12-08.** The parser hands the engine a stored part for every run where the
processor hands one over, not only where the document reads its input as a binary format:
`CompiledProject.documentReadsBytes()` and `RootPlan.streamReadsBinary`, which asked that, are
gone. A text root reads the part through its window in order, as it reads any input, sought once
to its start (the encoding is sniffed from the head first, so the head is read twice) and every
other byte read once. The line index
stays out of the way of that: a source that seeks is handed to the run still one that seeks, each
reader the run opens on it watched, and what a reader reads from where the counting has got is
counted as it passes, as an input read once is. Only where an offset is asked ahead of the run's
reading does the index read the part itself, and a reader of its own left behind by the run is
opened again rather than read on. What is held follows the open matches over a stored part as over
an input read once, the checkpoints being kept since what is behind can be read again; and what is
held always starts at a checkpoint, so the count carried at its start (1d's review) is gone, and
with it a second pass over every byte let go of. The editor's preview already ran every sample over
its source and placed its marks from offsets (`ShownText`, `TraceChars`), so it is unchanged.

*Gate:* every located event and message in the pipeline tests unchanged, save the two that said a
text run of a stored part never seeks it, which now say it seeks once, to its start, and, for the
one, that every byte of the part is read once; Stroom's own runs of the parser, filter and lookup
over stored data (`stroom-app`'s `stroom.shapeshifter` tests) pass. *Not run:* the suite at the base
and the head. The engine's benchmarks run `Shapeshifter.run` with no parser and no line index, and
nothing in the engine's run moved (a record component no run read is gone), so they cannot see the
step; no benchmark runs the parser over a stored part. One would be the place to measure what the
watched reader costs per read against the counting stream it replaces for text, the same loop.
Eight mutants (no stored part for a text run, every read counted, what was counted counted again,
a stale reader of the index's read on, nothing let go of over a source that seeks, the run not
watched, what is held starting at no checkpoint, a skip not followed) are caught, the last once
the test's lines were of different lengths.

From the review: over a stored part, what was held had come to depend on matches closing alone,
where the index's own reads had been held a chunk back; one match open over a part of gigabytes,
or none ever closing, would have held it all. Over a source that seeks nothing further behind the
reading than 1 MiB (`HELD_BEHIND`), from a checkpoint, is held, whatever a match can reach, since
it can be read again: far more than a window's usual buffer, so a run placing its matches a little
behind its reading never reads again. The index's own reader is closed where a read of it fails,
so the next opens one at the counting rather than reading on from a place unknown. A watched
reader's one-byte read allocates nothing, and takes the index's lock only where the byte may not
have been counted yet. Comments in `Run`, `RootPlan`, the reader and the index that still said a
document reading once is handed its input read once, or that the index holds a chunk, are
brought up to date. Four mutants more (no bound, a failed reader read on, the byte at
the counting or a read from it left uncounted) are caught, the third once a test read a byte at a
time.

### 11.2 Phase 2, one bytes type (M5)

| Step | What | Gate |
|---|---|---|
| 2a | **One declared type.** `stream` and the byte types are one `bytes` to the type system: a declaration, a parameter, a comparison and every accessor (`size`, `slice`, `bytes`, a decode) take either. `TypedValue.Stream` stays the engine's form for a region of a source, and arrays stay what a match makes. | the config and engine tests; the one fixture that declares a stream rewritten; `PrintInlining` of `ByteSource`'s eight sites unchanged (no byte-path code moves, so that is the gate, not the suite) |
| 2b | **`Kind.BYTES` and `Kind.EVENTS`.** A registered function's signature can take bytes and return a reader's stream. No function uses `EVENTS` yet. | the Stroom function tests; a signature check refusing bytes where a string is declared |

**Built, 2a, 2026-12-08.** `Declaration.Type.STREAM` is `BYTES`, spelt `"bytes"`; `stream` is no
longer read, and the two configurations that declared one (`trailer_seek`'s and the tests') are
rewritten. A `bytes` variable holds whichever form it was given: a capture keeps a group as the
array, or the range of one, that the match made, where it was made a stream over memory before,
and a stream or a slice as the window it is. `size`, `slice` and `bytes` answer held bytes as they
answer a stream, counting the bytes as read, in their own encoding, so a group of a windows-1252
line is the size it was read, not its UTF-8 form's, and a slice of one is a range of the same array,
copying nothing. The compiler's refusals say bytes, not a stream, as do the run's: `Reading bytes:
…`, one wording for a slice or a limit refused whichever form refused it.

Two uses are new, each as the owner chose on 2026-12-08:

- **A comparison.** Bytes are compared with `eq` and `ne`, as the whole of an operand; ordering
  them, or casting them in the comparison, is refused when the project compiles, naming the
  template, since either would read them whole as text, which `bytes` and a limit does. Held bytes
  compare as any held value does, on their UTF-8 form. A stream is compared only where the strict
  comparison finds no pair, behind a call (`StreamComparison`), so the comparison's hot path is one
  call longer on a branch that answered false before: where both lengths are known and differ,
  nothing is read; otherwise both sides are read a chunk (8 KiB) at a time to the first that differs,
  a stream in an encoding other than UTF-8 decoded as it is read, a pair of surrogates split between
  chunks kept whole, and a source that ends short of the length it said refused as a read of it is.
- **A parameter.** A `call-template`'s `with-param` may hand bytes, which reach the parameter as
  they are, held or a stream, where anything else still arrives as text. A parameter has no
  declared type, so what it holds is what its callers hand it: `BytesParams` follows bytes from a
  name declared so, a slice or a stream root's input through every call that passes them on, and
  the called template reads such a parameter as bytes are read, a use that wants text refused
  naming the template that hands it them. `apply-templates` parses a `with-param` and has never
  passed one: that is as it was, and is left to the dispatch's own steps.

*Gate:* the standing gates; the editor's client compiles, its type picker offering `bytes` from the
enum. New tests: held bytes counted as read; a stream compared equal and not, over UTF-8 and
windows-1252, a slice against a slice; held bytes compared; a parameter handed a stream, a slice,
held bytes in windows-1252 and bytes passed on through a second call, and one handed text still
text; the ordering, the cast, bytes beside text and a parameter's text use refused; the comparison
unit-tested for what it reads (nothing where lengths differ, one chunk to a difference at the
start, one byte past a held value of unknown length's end), a split surrogate pair and a short
source; the parameters followed through three calls written callee first. *Inlining*, by the
cheap check (`javap` at the base and the head): no class on `ByteSource`'s path changed, and the
methods that call it are the size they were but for `Level.bindCaptures`, 571 bytes after the
review's trace change where it was 552, over `FreqInlineSize` both before and after; the capture's
`bytes` is 30 bytes where `streamed` was 78; `Conditions.compare` is 204 bytes where it was 192,
under `FreqInlineSize` (325) as before; `Conditions.evaluate` is unchanged at 248, and
`CompiledRefs.accessor`, 776 where it was 744, was over the limit before. So no verdict can have
moved, and `PrintInlining` was not run. Twenty-two mutants (the parameters followed one pass only;
a slice, a stream root's input or a parameter's shadowing not seen; bytes ordered, cast, read as
text through a parameter, or refused one; bytes handed on as text; a group recopied as UTF-8; held
bytes measured in UTF-8, sliced one short, read one past the limit or sliced past their end
unrefused; a stream not compared, its length not checked first, a short source not refused, a
split pair not kept, a decoded stream's length taken as its UTF-8 one or never decoded; `ne` read
as `eq`; a stream compared with what is no bytes) are caught: the limit's once a test read held
bytes at their limit and one past it, the split pair's once a reader that splits one was the
test's, since the JDK's decoders never end a read within a pair.

From the review: held bytes had been answered by `size`, `slice` and `bytes` wherever they were
met, and a scalar's text is held bytes too, so a text parameter's size, 0 before, had become its
length, and a loop's `as` could be sliced. The compiler now marks each of the three whose subject
it knows is bytes (`CompiledRef.Accessor.bytes`, from `BytesParams` through the `Interner`, which
is told the template compiling), and only those answer held bytes; text answers as it did before
step 2a. Bytes handed to a name the called template declares no parameter of are refused, naming
both templates, where they had reached it as a stream that a text read there would have thrown on.
A loop's `as` or `as_key` shadows a declaration of its name in `BytesParams`, as it does in the
reference check, which had refused a text comparison in such a loop as ordering bytes. A stream
whose length is known is refused where its source ends short of it whatever its encoding, under the
decoder too, where a decoded stream's UTF-8 length is never known and the end had gone unseen. A
capture into bytes is traced as a window onto them, never decoded whole, held or not, and the trace
calls either `bytes`. Eight mutants more (any text answered as bytes, held bytes never answered,
bytes to an undeclared parameter, a loop's `as` not shadowing, a short source unseen or one short by
a byte unseen, bytes traced decoded or as a stream) are caught, the short-by-a-byte once a test's
source was short by one.

**Built, 2b, 2026-12-08.** `Kind` has `BYTES` and `EVENTS`. A `BYTES` position is handed bytes as
they are, held or a stream, and a scalar as its UTF-8 bytes; a list has no bytes reading, and the
position is null, as any value is that has no reading of its position's kind. A `BYTES` result is
made bytes whatever the function returned it as, a number as the UTF-8 bytes of its text, and is
bound to a name declared bytes, which only such a call binds; the reference check follows it from
there as it does a capture's. Each is refused where the project compiles otherwise: bytes handed
to any other position, `ANY` included, naming the function, the argument and the kind it takes; a
`BYTES` result written as text, or bound to a scalar; a text result bound to a name declared bytes.
`EVENTS` is a result only, which `Signature` refuses as an argument, and a call to a function
returning it is refused until readers are functions (phase 3), since nothing could hold or
dispatch what it returns. The engine's own stand-in for a function returning a stream, which
returned `ANY` into a scalar the compile saw as text, now returns `BYTES` into a name declared
bytes, so what reached a mode of records with no read is refused where the project compiles; the
run's refusal stays, reached by a function that says it returns `ANY`, and is tested so. No Stroom
function's signature changes, and none takes or returns bytes yet. Eleven mutants are caught, the
result left unconverted once the test's function returned a number: text is UTF-8 bytes already,
so for a function returning text that mutant changes nothing.

From the review: a call's bytes could be bound to a parameter or a loop's `as`, which are declared
in place and so went unjudged, and a text read of the name threw out of the run; binding bytes to
either is now refused, naming the name. A function returning a list, map or set for bytes breaks
its own signature, and ends the run naming it, where it was bound as absent. Bytes refused at a
sequence position are told a sequence takes a name declared a list or a set, not to read them as
text, which a sequence position cannot take either. Whether a call returns bytes is settled as it
compiles (`CompiledOp.CallFunction.bytes`), and a bytes position tests the final byte classes
(`TypedValue.isBytes`, now public) before the interface. `Body.callFunction` is 309 bytes where it
was 286, under `FreqInlineSize`, and off the hot arms. Six mutants more are caught.

### 11.3 Phase 3, readers as functions (M4, M15, M16, M20)

| Step | What | Gate |
|---|---|---|
| 3a | **One name space.** `call` resolves a name in the `FunctionRegistry` and then the `FormatRegistry`; a format declares a signature (`BYTES` to `EVENTS`) and is `PURE`; `call` takes `options`, checked by the format at compile, refused on anything else, and an `encoding` on a reader's call (M24), which a binary format refuses; Stroom refuses at start-up a format and a function of one name. | compile tests: a reader called, an unknown name, a clash, options refused on a function, a format's own refusal of an option; Parquet refusing an encoding |
| 3b | **The events value.** A reader's call binds an unread document to a name: its bytes, in the call's encoding where it gives one. Dispatched, its events are pulled through `RecordLevel` as a read's are, by the reader made for the dispatch's mode; the route is on the call until 4b moves it onto the templates. Every site that asked a dispatch's read asks one index, which follows a dispatch's select to the call that bound it, so 3e only deletes the read. Iteration is 4f's. | a fixture per format dispatched; the readers' own tests unchanged; an encoding's precedence tested per format: the call's, the bytes', a raw input's byte order mark (moved from 3a, which reads nothing) |
| 3c | **Projection through the variable.** A reader's events go anywhere a value goes: dispatched in their template by the reader made at compile for that mode, or handed on whole, as a parameter or a value put, appended or inserted, and dispatched there by a reader made as the run goes, told that mode's fields (§5.4, amended). The compiler warns where they are handed on. | Parquet's columns read counted: only the fields read through a variable; a note where the stream escapes |
| 3d | **Read again** (M4). A second use reopens the reader over its bytes; `seeks()` counts it (1a). | a stream dispatched twice reads twice and holds nothing between; the editor's note's text tested in 5d |
| 3e | **`read` goes.** `ApplyDirective.read`, `ReadFormat` and the dispatch's read path go; the corpus's sixteen configurations that read are rewritten to a `call` and a dispatch. DS3 migration writes no reads and is untouched. | every golden unchanged; the reader rows (`json_in_log_line`, `avro_users`, the Parquet and XML rows) each within its interval at the base and the head |
| 3f | **Paths, not fields** (M15). The compiler tells a reader the paths read, `b/c` from `get(get(., "b"), "c")`, and Jackson's, StAX's and Parquet's readers build those alone, skipping the rest; a node is built whole only for its image, an unfollowed dispatch, a function or a variable, and the compiler says which. Last in the phase because field projection, which the readers have, is enough until it lands. | an allocation test: a record with a large unread member allocates flat as the member grows; the reader rows unchanged or better; the whole-node notes tested |

**Built, 3a, 2026-12-08.** A call names a registered function or a format, looked up in that
order, and no name may be both: a compile refuses registries that share one, naming every shared
name, and Stroom refuses them as it starts, since `StroomFormats` is built then and now checks its
formats' names against `StroomFunctionLibrary`'s. A format's signature is
`RecordFormat.SIGNATURE`, bytes to its events, a constant rather than a method every format would
answer alike; that a reader is pure, reading its bytes and nothing else, `RecordFormat`'s
documentation says, since nothing yet asks a reader's purity. A call carries `options`, a map
kept in the order written, and an `encoding`, both written only where given. On a call to a
format they are checked as they will be when it runs: one argument; the options by the format's
own `check`, as a read's are; the encoding refused on a binary format, refused unknown, and
refused as `auto`, which names none (leaving it out reads the bytes in their own). On a call to a
function either is refused. Having passed, a call to a format is refused, naming step 3b, since
nothing can yet hold or dispatch its events; this was ruled as the step's scope, so the gate's
tests of which encoding a reader reads by move to 3b, which reads. A charset this runtime lacks is
refused as a template's is, untested as that is, since this runtime lacks none. The unknown-name
message says "function or format". The editor shows a call with options or an encoding as its
wire form, with a note saying why, so that its form, which has no field for either, cannot drop
them; the picker offering both is phase 5's. Stroom's own functions are installed beside the
formats where the tests build Stroom's formats, so every such test also shows no installed format
is named as a Stroom function. Fifteen mutants are caught.

From the review: a compile given registries that share a name refuses the project as its other
refusals are, a `ConfigException`, which the editor's validate shows; Stroom's start-up keeps the
`IllegalArgumentException`, and its test now binds `StroomFormats` eagerly, as Stroom does, and
expects making the injector to fail. The hint that nothing is registered is given only where no
function and no format is. A function given both options and an encoding is told of both at once.
`spellable` says no to a call with options or an encoding, so the census and the editor agree.
The installed Parquet format is tested refusing an encoding on its call, which the gate named.
Four mutants more are caught.

**Built, 3b, 2026-12-08.** A call to a format binds a `TypedValue.Events` to its name: the bytes it
was given, retagged where the call gives an encoding, a stream as the same window in it and held
bytes as a window onto their array, copying nothing. A call carries a `route`, which a format checks
as it does a read's, and a function's call refuses it with its options and encoding. A reader's
call must bind a name; the name is the template's own, declared in place, which no declaration may
also name, and two readers' events may not share one. It is read only as the whole select of an
apply-templates, which dispatches the events with the reader `RecordLevel` makes for that mode, as
a read on the dispatch does, its format now carried by `RecordLevel` for the run's messages. A
compile index, `Reads`, answers for every apply-templates what it reads, from its read or by
following its select to the call that bound it, and every site that asked a dispatch's read asks
it instead: the root planner (stream root, reading once, seeking, a binary read of the input), the
modes' checks, encoding inheritance, the bytes a call hands, the reference check and the body
compiler. So 3e deletes `read`, `ReadFormat` and the index's one branch for them. Reading the name
anywhere else is refused, naming this step, since 3c follows it there; a `for-each` over it is
refused naming phase 4, to which the owner moved iteration (4f). The route on the call was ruled
for this step and moves to the templates in 4b. The pipeline's format tests rewrite each read
configuration to a call and a dispatch and compare the run with the read's, for JSON, XML and
Parquet at the root and below it; the encoding tests run through a pipeline's parser, for JSON and
XML: a call's encoding over UTF-16 the configuration declares UTF-8, the bytes' own declared
encoding, and `auto` over a byte order mark, with Parquet's call unasked its encoding. The engine
tests the same for held bytes: a captured group, a variable's bytes, and a call's encoding over a
windows-1252 line, and a collection handed to a reader's call is said at its dispatch as a read's
is. The editor shows a call with a route as its wire form, as it does one with options or an
encoding. Twenty-three mutants are caught; one, a reader's dispatch counted as handing its mode
text, changes nothing a run or a message shows, since record templates never inherit an encoding,
and is caught by testing what `EncodingInheritance.settle` returns.

From the review: a reader's dispatch is placed in the input by the bytes its call read, as a read's
was by its select, and held bytes retagged stay a range of their array, so their records are
placed too. A reader's name is read in the template that binds it alone, since the run's slot for
a name is every template's; another template reading it is refused unless it binds the name in
place itself, and the binding template may not bind it in place again. `Reads` merges the readers
of templates that share a name, as a lookup by the name finds either. A dispatch of a reader's
events refuses a read of its own. A call's route is written only where it is not the root, which
reads back as none. A reader whose events no apply-templates in its template dispatches is warned
of. The editor counts a mode a reader's events reach as one of records, by the formats it has been
told of, both when a template is added to it and in the dispatch card's note; until the formats
are known a call is not taken for a reader's. `Reads` has tests of its own.

**Built, 3c, 2026-12-08.** Two rulings: a reader's events go anywhere a value goes, and the note
is a warning where they are handed on (§5.4, amended). `TypedValue.Events` carries what reads
them, the call's `CallReader` op, which now holds its format, route and options. A dispatch with
no reader of its own handed events makes one from them, told the mode's fields and whether a
template of it reads a record's image, which `RecordLevel` now says. The reference check lets a
reader's name be read whole as a parameter's value or a value put, appended or inserted; a key,
a default or a length is read, not handed on, so the name there is refused as anywhere else. A
call-template hands events on as it hands bytes, as they are. Read as text or bytes at run time,
as a collection holding them hides from the compile, or handed to templates that match bytes,
events end the run with a FATAL message naming them. The root planner takes a document that calls
a format for a stream root, a call of a binary format of the input for a binary read wherever its
events go, and a document that hands events on as not reading its input once. The gate: Parquet's
events handed to a template called and put into a map, dispatched there into a mode that reads
`id`, read round a broken page in the `name` column, and decode it where the mode reads `name`.

From the review: a call-template hands events on as they are whatever holds them, a parameter or
a map's entry, which only the run knows, so they go through any number of templates. A reader made
as the run goes is checked by its format's `checkFields`, as one the compile makes is, and is made
once a run for each dispatch and call; a refusal, or a format failing to make it, ends the run
with a FATAL message. Events handed into a dispatch with a read of its own (until 3e deletes it)
are refused, since the read would take them for its own format's. An apply-templates' `with-param`
is never bound at run time, which is older than this step, so a reader's name there is refused
rather than dropped. The root planner finds a document's reader calls in its own body, not by its
name, which a template of another mode may share, and passes over a call with no argument, which
its template refuses. Events handed to templates that match bytes when empty were not refused: a
call of empty bytes binds nothing, and a name read empty is absent, so no dispatch is handed them.

**Built, 3d, 2026-12-09.** Nothing in the engine changed: 3b and 3c had built it. Events hold the
bytes a call read, not what was read of them, and each dispatch opens its reader over them, so a
second dispatch reads them again from their source. A document that dispatches a reader's events
twice, or hands them on, seeks, under the cause 1a ruled it joins, *does more with its input than
read it once*. The gate is `TestRun`'s: a reader's events dispatched twice, where they were bound
and handed to a template called twice, over a source that seeks, write every record twice and open
the source twice, closing each reader, so nothing the first read is held for the second; over an
input read once in order, each is refused before a byte is read. The editor's note waits for 5d.

From the review, which read 3a to 3c with 3d: a reader's name was a slot of the run's, never unset,
so a dispatch could read events an earlier record's call bound, or a caller's; the names a
template's readers bind are now declared on its every entry and every call, as its declarations
are, and unset there. A capture, a variable or a function's result may no longer bind a reader's
name again. `Reads` keys a template's readers by the template, not its name, which another may
share: 3b's merge is gone, and two templates of one name each bind their own. Only a call of the
input makes a document a stream root, not a call of a lookup's bytes, which 3c had let change how
the document's loop ran. Events read as a number or a truth are refused as text is, and a function
reading them as anything ends the run rather than saying an error and going on. The editor asks for
the formats before it adds a template, so that a mode only a reader's call reaches makes a record
template whether or not a card has asked for them yet.

**Built, 3e, 2026-12-09, with 5c.** `ApplyDirective.read`, `ReadFormat`, the JSON's `read` and the
index's branch for it are gone; a dispatch written with a `read` is refused as an unknown field. A
call of a name no function or installed format has is refused as an unknown function or format,
so a Stroom without a format names it as it names a missing function. Twenty-eight files of the
corpus and its tests were rewritten by a converter to a call binding `events`, or `<mode>_events`
where a file holds more than one, and a dispatch of it; where a mode was already called `events`
the call binds `read`, and a document that reads twice binds `again` the second time, since one
template may not bind a name twice. Every golden is unchanged. The tests that pinned a read on a
dispatch beside a reader's call went with it.

5c came forward because the editor wrote the field 3e deletes. The call card's Function field takes
a function or a format, one name space (M20), so the one picker is that field: where it names a
format the server has, the format's form follows, a route where it takes one and a field per
option, and the card's trial of the reader, which lists the fields of the mode the template
dispatches the call's name into. A call of a format the server does not have keeps its route and
options as written. An encoding is still the wire form's, so a call giving one opens as it.
`ShapeshifterJsonNativeStories` points the document's dispatch at `events`, adds the reader's call,
tries it and keeps it: sixteen stages, not fifteen. A story of declarations still picked the
`stream` type 2a renamed `bytes`, and now picks that.

The reader rows, five forks each at the base `0f76fc8e0e` and the head, from snapshots, ops/s with
their 99.9% intervals: `json_in_log_line` 314.8 [299.1, 330.5] and 321.3 [317.5, 325.1];
`avro_users` 378.3 [355.1, 401.4] and 387.8 [369.9, 405.8]; `json_native` 1572.0 [1545.6, 1598.5]
and 1578.7 [1546.8, 1610.6]; `xml_native` 466.4 [457.1, 475.7] and 462.2 [454.6, 469.8]. Parquet,
ms/op: `held` 200.5 [195.6, 205.3] and 199.7 [195.9, 203.5]; `onDisk` 197.6 [195.2, 199.9] and
200.5 [194.6, 206.3]. Each interval holds the other's score or overlaps it. `progressive`, a row of
bytes run beside them as a control, read 426.6 [416.5, 436.7] and 409.4 [395.8, 423.0], 4% down
with its intervals overlapping and one slow fork at each end; no code on its path changed but the
removal of `Body`'s refusal of a reader handed to a mode without a call.

From the review: a reader whose events no dispatch in the saved template selects, as one whose name
was changed on its card, was tried as if dispatched into the templates with no mode, and listed
their fields; the trial is now handed the dispatch, or none, and says the events are not dispatched
yet and lists no fields. A call of a format not known here, or opened when the formats could not be
fetched, keeps its route and options with no form to show them, so the card says what it keeps.
The refusal of byte templates in a mode a reader's events reach says "the events of its xml
reader", not "a xml reader's events".

**Built, 3f, 2026-12-09.** A reader is told a `Projection`, not a list of fields: the fields the
mode's record templates name, in group order, and of each what is read, the whole of it, the
members read and of each what is read, or nothing. The compiler finds paths where a body, a
capture or a guard reads a field through `get`s of constant keys, `b/c` from
`get(get($b, "c"))`; any other read of a field reads it whole. A field named and read by nothing is
no longer built at all, where it was built whole. A key that is a whole number ends its path and
the node before it is built whole, since `get` takes it as a list's position as well as a member's
name and a reader cannot know which it will meet. A field, or a member a path reaches, dispatched
into a mode of record templates is given what that mode's templates read of it, a list's elements
each alike; the dispatch is not followed, and the node is built whole, where the mode can dispatch
back into the dispatching template's mode, as a tree's templates do, where a template of the mode
reads its record's image, or where the mode holds templates of bytes. So following always ends.

JSON builds an object's members read and each element of an array alike, and still writes the
whole record to its image. XML keeps an element the kind of value it is, a map where it has
attributes or children though none is read, and its text where it has neither, and builds the
attributes, children and `#text` read. Parquet asks for a struct's members read, along the route
and in each field, so the rest are never decoded; a list or a map is asked for whole, as the forms
older writers use make asking for part of one a risk this step did not take.

`CompiledProject.wholeNodes()` says which nodes are built whole and why, for the editor's note in
5d: a template reading its record's image; an instruction reading a node as a value, named; a
template called; a dispatch not followed; a key that is a position.

The gate. Every golden is unchanged. In an allocation test a record with a member read by its path
and another of strings passed over, the second grown a hundredfold, allocates under 16 KiB more
read by JSON, and over a megabyte more built whole. XML is not flat in the letter: Woodstox
allocates about a third of a byte for each element it passes over, whatever is built, which a
reading that builds nothing of the record shows alike (325 KB over a million elements), and the
same `skipElement` passed over a field no template named before this step. Its test measures the
projected reading against one that builds nothing, within 16 KiB, and the whole build at 24 MB.

The reader rows, five forks each, the base `d363f62174` from 3e's snapshot of its head, whose run
paths are the base's, and the head, run one after the other, ops/s with their 99.9% intervals:
`json_in_log_line` 313.2 [304.4, 322.0] and 323.4 [319.3, 327.5]; `avro_users` 369.8 [343.8,
395.8] and 363.9 [334.5, 393.3]; `json_native` 1553.9 [1516.5, 1591.2] and 1590.5 [1561.4,
1619.7]; `xml_native` 470.8 [465.6, 476.1] and 469.7 [462.5, 476.9]; `progressive`, the control,
413.7 [402.0, 425.5] and 418.2 [407.8, 428.7]. Parquet, ms/op: `held` 202.1 [197.6, 206.5] and
200.3 [195.5, 205.2]; `onDisk` 204.1 [197.7, 210.6] and 198.2 [195.0, 201.4]. Each interval
overlaps the other's: the corpus's templates read their fields as values, so the readers build what
they built.

From the review: the document's template and named templates are in the default mode, and were
taken for templates that read their records whole, so a node dispatched into the default mode was
never followed and was said to be built whole for a reason that was not so; they are never handed
a record, and now read nothing of one. A node said to be built whole for a dispatch not followed no
longer has its members said as well. `Projection.read()`, which no reader used and which gave its
members in no order, is gone.

### 11.4 Phase 4, templates (M2, M3, M7 to M11, M13, M14, M17 to M19, M21)

The guard is removed in 4e, after every configuration that writes one has a `where` to move to,
so that no step leaves the corpus without a spelling for what it does. Iterating a reader's events,
4f, was 3b's until it was ruled to wait for built records; it touches no guard.

| Step | What | Gate |
|---|---|---|
| 4a | **The `where`, on every kind of match.** `let` and `test` in the model and its JSON; compiled once, evaluated after the pattern matches: in `Level` for bytes, in `RecordLevel` for records. A `where` that fails is no match: it moves no count and no match number, and under lax dispatch the template gives up the attempt (M18). The compiler refuses a writing instruction or an `IMPURE` function in `let` (M9, M21), and evaluates a `where` that reads no group or field before the pattern. Guards still work beside it. | the semantics tested per dispatch strategy; purity refusals; a `where` comparing a UTF-8 field with an ISO-8859-1 group and with a literal compares characters (§9); the pre-match licence tested by a counter of regex attempts; the hot-path gate in full, since this is a branch in the dispatch loop |
| 4b | **`path` and `value`.** `path` takes a route and a `where` and replaces `record`; `value` takes any plain value or one type (M19). The compiler refuses a mode where one template's path lies inside another's, naming both (M14). `named` stops being a match kind: a template with no match, called by name (M11). `source` and `all` stay (M17). | compile tests for each; the corpus's eighteen `record` configurations rewritten to `path`, goldens unchanged; the reader rows within their intervals |
| 4c | **The parent's count** (M10). `match_limits` gains `"of": "parent"`; DS3 migration writes it in place of the guard over `matchIndex()` it writes now. | `015_regex_only_match` and `018_split_only_match` migrated anew, goldens unchanged; design 45's head-to-head unchanged |
| 4d | **The warning under `any`** (M13). Where a `where` under `any` dispatch reads a variable a sibling template writes, the compiler warns, naming both. | a test that warns, and one under strict that does not |
| 4e | **Guards go.** `Template.guard`, its JSON, `Level.guarded`, `Instrument.onGuard` and its trace, and their uses in the compiler, `RootPlanner` and `ReferenceCheck` go; the corpus's guards are rewritten as `conditions`. | every golden unchanged; the full suite at the base and the head in an evening, filed in `design/benchmarks` |
| 4f | **Events iterated** (M16, moved from 3b). `for-each` over a reader's events yields the format's natural items, built whole, which each format names; 3b refuses it, naming this step. It needs records built in the configuration (§6.7), so it follows 4b. | a fixture per format iterated; the refusal's test turned to a run |

**Built, 4a, 2026-12-09.** A `where` is a template's, beside its match: `Template.where`, a `Where`
of `let` and `test`, written inside the match's object as `"where"`, a match that is a bare name
written as a key with an empty body beside it. The editor's edits of a template carry it through
untouched until 5b gives it a card. It is compiled once, after the guard, into a `CompiledWhere`
on the compiled template, and decided in `Level`: in each byte loop, strict, lax, lexer, `any`,
`classify` and the stream root's, a match it refuses is no match, so it moves no count, no match
number and no limit, and under lax dispatch the template has failed the attempt (M18); and for
each record offered, beside the guard. A `where` that reads no group and no field is decided
before the pattern is tried, from a count of group reads the interner keeps.

Decided here, where the design is silent:

- **A `let`'s names are the `where`'s own.** They are declared in place for it, as a loop's `as` is,
  and unset again once it is decided, so a body reads none of them. A name bound for the body
  would be the `where` changing something, which §6.4's line forbids.
- **A `let` takes functions that bind a name, and nothing else.** A transform with no name writes,
  and is refused; so are every other instruction, a call to a format, whose events only an
  apply-templates dispatches, and a call to an `IMPURE` function.
- **A `where` reads the parent's count**, as a guard does on the way into a level, not the count
  of the template's own matches before it, whatever a winner has counted since the level began.
- **The document's template and a named template are refused a `where`**: one is matched once and
  the other is called, and neither has a match for it to test. The editor's change of a match to
  either drops the template's `where`, which it has no card to clear until 5b.
- **A `where` cannot read its template's own captures or declarations.** They are bound only once
  it has taken the match, so it would read the last match's; it reads the group or the field.
- **Deciding a `where` changes nothing**, the match frame included: it is put back as the last
  winner left it, so an eater after a refused match reads that count, not the parent's.
- **At a stream root, a match a `where` refuses at the window's edge is judged again** against a
  refilled window, as a winner there is, so the output does not depend on the buffer's size.

Tested: each strategy's semantics, the root and nested levels, records under strict, lax and
classify; the `let`'s scope; a guard beside a `where`; the refusals; the licence, by counting a
template's attempts, none on a line whose flag is off; and a JSON field decoded from UTF-8 against
an ISO-8859-1 capture and a literal, compared as characters. Thirteen mutants, one per loop and per
rule, each caught, and one more for each of the four rulings the review added. Every golden is
unchanged.

Measured: a project with no `where` pays one null test per candidate. `PrintInlining` first showed
the accessor `CompiledTemplate::where` failing to inline ("unloaded signature classes") because
nothing had loaded `CompiledWhere`; the JIT inlines an accessor only once its return type is
loaded. `Level` now names the class in a static field, and the accessor inlines in every
compilation. Against 96ca66270b, every `EngineBenchmark` workload, run and compile, five forks,
three interleaved rounds: every row is within ±2% and of mixed sign but two. `json_native` run
reads 2.0% slower in all three rounds (−1.0, −2.2, −2.9), inside the spread of its forks
(1420 to 1648 ops/s); its inlining is otherwise identical, `offer` grown from 701 to 744 bytes,
`guarded` inlined as before. `win_sec_strict` run reads 3.0% faster in all three, with no
mechanism, which puts the code-layout noise of a one-line change at about that size.

*Amended by design 58 (2026-12-20, K14 and K20; closes design 57 Q5): which kinds a mode may hold is the rule of the "Decided here" bullets below, as the code has it. A mode that holds a path template holds only paths, beside named templates and the document's; a mode with no path may mix byte and value templates, a value template being offered the value only while nothing of it has been eaten or excised; a value template is refused in the mode a looping document dispatches its input into. §6.1 now says the same.*

**Built, 4b1, 2026-12-10.** 4b was split in two. 4b1 is the model, the compiler and the editor;
4b2 teaches the JSON, XML and Parquet readers to walk several routes at once, and until it is built
a mode's paths are at one route. `MatchExpression.Path` takes a route, the bare name `"path"` the
root; `Record` and `Named` are gone, and a template with no match is called by name (M11), a
`where` without one refused by the model. `MatchExpression.Value` takes any plain value or one
`Cast` (M19). The route moves from the reader's call to its templates: `OutputNode.Call` has no
route, and `RecordLevel` reads the route its mode's paths pick. The corpus's ten native fixtures
and three xmlbench projects are rewritten; every golden is unchanged.

Decided here, where the design is silent:

- **A path lists no fields.** Its fields are the labels its body reads, as §5.4 has a reader
  decode only what is read; a template that calls another makes each field it names whole, and
  the record's image.
- **A path at the root handed a list takes its elements**, each a record, as a reader's events
  at the root are; any other value is one record.
- **A value template in the mode the document dispatches its input into is refused**: the input
  is bytes, and a value template is handed a value. Beside a path in a mode, it is refused as a
  byte template is: a mode reads one kind.
- **A mode's route is checked where its reader is made**, in `TemplateUses.refuseRoutes`: a path
  inside another of its mode is refused for good, naming both (M14), an element by its position
  counted as inside every element and every element inside one, either way round; paths at routes
  that do not nest are refused naming 4b2.
- **A value template takes the value whole, or not at all.** Beside byte templates in a mode, it is
  offered the value only while nothing of it is eaten or cut out: once a byte template has taken a
  prefix, what is left is no longer the value. A dispatched group of the input is a value as any
  other, a string.
- **A stream root's dispatch of a value into value templates is allowed**: its apply-templates are
  dispatches like any other's, and the refusal of a value template in the root's mode is for a
  document that loops over its input.
- **The reader's trial runs the mode itself.** `Templates.readExperiment` dispatches the reader's
  events strict into the mode its dispatch names, with every template of the project but the
  document's, so what is listed is what the mode's own paths take. Where nothing dispatches the
  events yet, or the mode has no path template yet, the reader is tried apart, in a mode of its
  own where one path at the root takes every record: a mode an author is rewriting may still hold
  byte templates, beside which a path would be refused.
- **The editor's path form is its route**, typed in the workbench and refused where it is no
  route; the call card loses its route box, and a template made a path, new in a mode of records,
  on the match line or in the workbench, is a path at the route the mode's paths already pick.

Tested: the model's and the JSON's paths, values and the matchless template; the compile's
refusals, nested and apart, either listed first, and a value beside a path; a value matched by
kind and by any kind, run over the JSON reader, what each kind takes, and a value not taken again
once a byte template has eaten some of it, strict and under `any`; a stream root dispatching a
value; the projections a path reads; the editor's path form, kinds and trial, and its stories. Ten
mutants, one per rule, each caught by a failed assertion, the route a new path takes by its story;
and each of the review's fixes undone, its test failing.

Not reached yet: a map or a list dispatched anywhere but into paths ends the run with
`IllegalStateException` ("A map has no byte form"), as `Body.apply` makes non-byte content UTF-8,
so a value template's refusal of a collection is tested on `CompiledMatch.Value` alone. It was so
before this step, for byte modes.

Measured: the reader rows, `json_native`, `xml_native` and `json_in_log_line`, run and compile,
against f0d8280b9f, five forks, three interleaved rounds. Every run row is within ±3.5% and of
mixed sign (`json_native` +1.8, −0.5, −3.1; `xml_native` +2.5, −1.6, −2.0; `json_in_log_line`
+3.5, −0.8, +0.1). `json_native`'s compile reads slower in all three rounds (−2.8, −1.0, −1.7), about
0.1 µs of 3.5 µs, paid once a project. The compile now checks the routes in a pass of its own and
gathers a path's fields from the labels its body reads; which of them costs it is not probed. The
other compile rows are of mixed sign.

After the review put a value test in the strict and `any` loops, every workload's run against
f0d8280b9f, the same way: the mean of the fifteen rows is −1.0%. `win_sec_strict` reads slower in
every fork of every round (−2.5, −3.1, −2.0; forks within 3.5%), which is the strict loop's shape;
whether the per-record test or the value carried through `dispatch` costs it is not probed.
`regex_lines` (−3.6) and `avro_users` (−6.0) owe their means to single slow forks (767 against
about 915; 318 against about 385), the bimodal kind; the rest are within ±3.6 and of mixed sign.

**Built, 4b2, 2026-12-10.** A mode's paths may pick several routes, and one reading walks them all
at once. A format is handed a `Pick` for each route, its fields and whether a path at it reads group
0, and `Records.next` answers each record with the index of the pick it is at; `Level.offer`
offers it to the paths at that route alone. Each route's fields are its own, numbered from 1, so a
header's fields never widen an item's. `Routes`, in the format seam, is the one automaton over the
routes, and the JSON, XML and Parquet readers and the engine's own values all walk it: a member
leads by its name and an element by its place, a place one route names and every other route's
every element both.

Decided here, where the design is silent:

- **What clashes is what the walk says.** `Routes.clash` is the walk's own account of two routes
  that reach one value together, or one inside what the other reaches; the compile refuses a mode
  whose routes clash, as M14 refused one inside another, and so does a reader made of them. Two
  routes at one place, `items[0]` and `items[*]`, are refused as reaching a record together.
- **Records come in the order the input holds them**, whichever route reaches each. A map's members
  are walked in the map's order, a Parquet row's columns in the file's, an XML element's attributes,
  in the order its start tag holds them, before what lies inside it.
- **A record no path at its route takes is counted among them all**: a strict level says it by its
  place in the reading, as before.
- **XML reads routes as it reads one** ([`XmlRoutes`]): a name without an index is each element of
  that name, an element a list of one, the root element too. Routes apart as written but not as
  XML reads them, `e.v` and `e[*].v`, are refused, naming both; so is a route to an element's
  `#text` beside one into its children, whose text is known only at its end. An attribute beside a
  route into its element lies in the start tag. A route that reaches nothing as XML reads it is
  walked by none, beside the others.
- **A value handed to a mode of paths is built along their routes.** Since 4b1 moved the route
  onto the paths, the projection of a value dispatched into them read their fields as the value's
  own members, so a path at any route but the root was handed nothing; it now reads them along
  the route, as a reader does.
- **The editor names every route** on the reader's line, and a new path joins the mode's first.

Tested: the automaton, state by state, its clashes and its walk; each reader over several routes,
held and read forward, each record's pick, fields and image; XML's attributes, text and children
read at once, and its refusals; a strict level's count across routes; values handed, at one route
and at two. Twenty-three mutants, one per rule, each caught by a failed assertion.

Measured: against 4b1, three rounds of five forks, the reader rows' runs are level
(`json_native` -0.2%, `xml_native` +2.5%, `json_in_log_line` -0.1%, pooled medians; each round
within ±1.3% but `xml_native`'s third, +4.5%), and so are two of their compiles; `json_native`'s
compile is 8.5% slower, about 0.3 µs a project. The first measure had it 11% slower and allocating
4.6 KB more: the automaton was built three times a compile through the general subset build. A
mode of one route can clash with nothing, and is now built as the chain it is, which halved the
allocation; what is left is spread over the per-route structures, no frame above 2.5% of the
compile, the automaton built once by the level and once by the reader. Handing the reader the
level's automaton across the format seam would take the larger part, at the cost of the seam
carrying it.

Not reached yet: the collection dispatched anywhere but into paths still ends the run, as 4b1
left it. No editor control picks a second route: the reader's line names each, and a second is
written in the match's text.

**Built, 4c, 2026-12-12.** `match_limits` gains `"of": "parent"` (`MatchLimits.ofParent`), and the
DS3 migration writes `onlyMatch` as an `only` of the parent's count, in place of the guard over
`matchIndex()` it wrote before. The two native twins of `015_regex_only_match` and
`018_split_only_match` are migrated anew the same way, their goldens unchanged. Built after 5a, by
an oversight: 5a touched nothing here.

*Amended by design 53 §10.3 W11 (2026-12-18): there is no chunked root; `any` and `classify` are refused as the input's dispatch, and counts are scoped by the parent's match, never by a buffer.*

Decided here, where the design is silent:

- **Of the parent's count, `only` decides whether the template is a candidate**, not whether a
  match it takes says anything. Where the parent's count is not among them the template is not
  tried and the next is, as the guard the migration wrote did and as DS3 does; of its own count,
  its other matches are still taken in silence, as before.
- **`of` governs `only` alone.** `min` and `max` count the template's own matches either way, so
  a DS3 node with `minMatch` or `maxMatch` beside `onlyMatch` migrates to one template.
- **The parent's count is its place, as DS3 counts it** (`DS3Parser.process`): the 1-based
  place of the match whose body dispatched the level among *every* match its own level made,
  whichever sibling made it, not the parent template's own count. Every group or apply of one
  match is at the same place, and the top level at the first, DS3's root, where every attempt
  is at 1. `Frames` keeps it as a stack, each level putting it back on its way out, apart from
  the match frame `matchCount()` reads, which stays as it is. An eater's match is not counted,
  as it moves no counter (D36); a chunked root's place restarts with each chunk, as its own
  counts do.
- **It is decided on the way into a level**, with the guards (`Level.guards`), and holds for
  every record of a record level: nothing per attempt. A template not at its parent's place
  holds no reading open, and the trace says nothing of its guard, which was not asked.
- **What has no parent's match is refused one**: `of` without an `only`, and a named template, by
  the model; the document's template, by the compiler. The editor's change of a match to either
  drops the count and keeps the template's own limits, which 5b's card will show.
- **An `onlyMatch` place below the first is dropped** by the migration, as DS3 reads any number
  and no match is ever there, and a node with none left is left out, as DS3 never tries it.

Found by the review, and there before 4c: the guard over `matchIndex()` the migration wrote read
the winner's own count, overwritten by a first group's level and absent at the top, so a header
before rows, a second group and a top-level `onlyMatch` all ran where DS3 does not, or did not
where it does. `TestDs3OnlyMatch` runs each against the output read off `DS3Parser`.

Tested: twenty mutants, one per rule above (the decision at entry, the decision per record, the
byte that says a level has guards, the own count's `only` set aside, the three refusals, the JSON
read and write, `of` read as anything, the migration, the editor's drop; the place counted, put
back on the way out, at 1 at the top; the reading held open, the guard traced, the places below
the first dropped and the node left out), each caught.

Measured against `3a853db4a8`, every workload's run, three rounds each way, before the review's
fixes: all fifteen within ±2% of the base (throughput; largest `json_native` +1.9%,
`ausearch_dispatch` −1.5%), inside the rounds' own spread. The fixes add a count per match and a
save and restore per level entry; their measurement was still running when this was committed.

**Built, 4d, 2026-12-12.** Under `any`, the compiler warns where a template's `where` reads a
variable a sibling writes, naming the where's template, the variables and the sibling
(`TemplateUses.lintAnyWheres`, from what `ReferenceCheck` saw each where read and each template
write).

Decided here, where the design is silent:

- **A mode is under `any`** where any apply-templates dispatches into it with `any`, said or
  inherited from the source, or it is the default mode the input goes to at the source's
  dispatch, with no document template that applies templates where the root plan looks for one.
  A stream root sends nothing there: its dispatches are its body's, counted as any template's.
- **The document template is no one's sibling**: it runs once, before any level, so a variable
  set there before dispatching is set before every match. Nor is it a template dispatched into.
- **What a sibling writes** is every name it binds (a capture, a variable, a transform's target,
  a put) or changes (an append, an insert, a put at a key, a remove, a clear), the change
  counted against the declared name it starts from, through any accessors; and what the
  templates it calls or dispatches into write, transitively: they run within its body.
- **The reader's own matches nested in a sibling's body are the sibling's writes**: where the
  sibling dispatches back into its mode, the reader's writes there happen in the sibling's turn
  in list order, as any sibling's do, so they are warned of, naming the sibling.
- **A template writing what its own where reads is not warned of**: its own earlier matches are
  before this one in the data under `any` as elsewhere. Nor are names a template declares in
  place, a parameter, a loop's `as` or a where's `let`, being its own.
- **One warning for each where and sibling**, its variables listed, as the design says "naming
  both".
- **`classify` is not warned**, though its templates also run in list order: each runs on the
  one content, so reading what an earlier one set for it is what `classify` is for. M13 names
  `any` alone.

The review found four: the document template counted as a sibling, and as a template dispatched
into; a change through an accessor not counted as a write; the default mode put under `any` for
a stream root; and a sibling's writes worked out again for every where. All four fixed, the last
by working out each sibling's once.

Tested: sixteen mutants (the mode under `any`, the template itself left out, calls followed, the
where's reads, the binds and the changes written, the names in place left out, the sibling's
mode; after the review, the document left out as sibling and as dispatched into, the stream
root, the accessor's root and its write, the template itself and the sibling's mode again, the
default mode's condition), each caught.

Not measured: the warning is the compiler's, once per configuration, and returns at once where no
where reads a variable; nothing a run does changes.

**Built, 4e, 2026-12-14, after 5b and the rename.** The guard is gone: `Template.guard` and its
JSON, which now refuses `"guard"` as an unknown field; `CompiledTemplate.guard`; its compile in
`Compiler`, with the interner's setting aside of what it read of group 0; its patterns in
`MatchCompiler` and its references in `ReferenceCheck`; `Level.guarded`, and the evaluation in
`Level.guards`, which is `Level.candidates` now and decides only the parent's place a template's
limits name (M10); `Instrument.onGuard`, `TraceRecorder.Guard`, `ShapeshifterTrace.Guard`, the
trace's `guards` and `TraceModel`'s verdicts. No configuration in the corpus or the fixtures wrote a
guard, so none was rewritten, and no golden moved.

Decided here:

- **The root planner's "no guard" goes without a replacement.** A document template's input is
  read once only where nothing else reads it; a guard was one reason it might not run. Conditions
  cannot take its place: the compiler refuses conditions on the document's template, which is
  matched once and has nothing for them to test.
- **Design 27 ruling 11 goes with the guard.** It had a `classify` guard decided once on the way
  in, so it could not see a capture an earlier sibling bound in the same pass. Conditions are
  decided in list order, after the earlier siblings' bodies, and see what those set for the one
  content, which is what 4d decided `classify` is for. The guard's test, carried over first,
  still passed, but only because the capture's variable was declared on the sibling and gone
  out of scope; the review found it. It now declares the variable on the source and pins that
  the later template sees it, and is held back without it.
- **`GuardClause` is `Clause`, and `GuardClauseRow` is `ClauseRow`**, the rows of a condition
  wherever one is edited: the conditions' test, an `if`, a `when`. A test the rows cannot say
  reads *a test the rows cannot say*, and no test reads *no test*: an `if`'s card read *guarded
  (see workbench)* before, which was the guard's line and wrong for an `if`.

The tests that wrote a guard write conditions: the comparison spine, read through a parameter,
which conditions may read where a template's own captures are not yet bound; the reader's union of
fields and the paths read, through a path's conditions; a `matches` under an encoding override; a
level declining. Those that tested only the guard went: its verdicts in the trace, and a guard
beside conditions. Six mutants (the parent's place ignored on the way in, for a record, and in
the candidates; `"guard"` read again; the two lines a condition's rows describe), each caught.

Measured: against `5289f5f03b`, every workload's run, three rounds each way, interleaved and the
order alternated (`bench-4e.sh`), the medians of fifteen forks a side: all fifteen workloads
flat, from 0.987 (`xml_native`) to 1.036 (`ausearch`), every one with rounds either side of 1.
None of these workloads had a guard, so removing it only took a check off each candidate, and
that check costs nothing measurable.

**Built, 4f, 2026-12-15.** A `for-each` walks a reader's events. Its items are the format's own
values, each built whole and bound to `as` in turn: a JSON document's top-level values, an XML
document's root elements, a Parquet file's rows. A format names its item (`RecordFormat.item()`:
`value`, `element`, `row`) and makes the reader of its items (`items(options)`). By default that
reader is one pick at the root, `Pick.items`, whose records are built whole as group 1, with no
fields and no image. Each of the three readers takes such a pick with one branch: JSON and XML
build the value whole, and Parquet asks for every column. The walk runs in `Body`, wherever the
events came from. The reader is made the first time a call's events are walked and kept for the
run, so events handed on are walked as they are where they were bound.

Decided here:

- **The walk streams.** Items are read and built one at a time, as a dispatch reads its records,
  so a file of any size is walked in what one item holds. `for-each` over a list takes its
  entries first, which is what makes `sort` and `last()` work; a walk of events cannot do either.
  The compiler refuses a `sort` where it follows the events to the walk, and the run refuses one
  where they were handed on. `last()` is absent in the walk (`Frames.noLast`), not the enclosing
  walk's value. `position()` and `index()` count the items from 1. An absent item, a JSON
  `null`, is skipped and not counted, as a list's absent entry is.
- **An unreadable item is a record that could not be read**, said the same way: an error under
  `ignore_errors`, otherwise the run's end. A reader that answers for the same place twice is
  stopped, and the walk says once that it cannot make progress, as a level does.
- **An item is built whole**, since nothing tells the walk what its body reads. This is §5.4's
  "decodes everything", returned where it said it would be. So a broken Parquet column is read,
  where a dispatch whose templates do not read that column reads round it; a test says so.
- **The root planner counts a walk as a read.** A document that walks its input's events and
  does nothing else with it reads the input once, in order, and a walk of a format that seeks
  seeks. Reading what an item holds reads none of the input, since the item is a value the walk
  built (`Reads.items`, `Reads.ofAnItem`). That covers a dispatch of the item or of anything
  reached from it through accessors, an entry of a list taken from it and walked, and a reader's
  call on its bytes, whether dispatched or walked. A seeking format's call on an item seeks
  nothing. A list entry bound to the same name inside the walk is that entry, not the item.
- **The warnings follow.** A reader whose events are only walked is no longer said to be never
  read. Events handed on are said to get a reader where they are "dispatched or walked". Read as
  a value, they say they are "dispatched with apply-templates or walked with for-each". So do the
  refusals of a call with no name, of a call in a `let`, and of reading the events other than
  whole.

The 3b refusal's test is now a compile, beside a refused `sort` and a refused `clear`. Each format
reads its items in its own tests: JSON's top-level values, a scalar and a null among them, in
place and a byte at a time; XML's root element with an attribute, a repeated child and a nested
one; Parquet's row with a struct whose every member is read. The engine runs walks of JSON and
XML (`TestWalkedEvents`), and Parquet's module walks a file's rows (`TestParquetFormatWalked`).

Three walked twins join the corpus, each over its native original's input and against its golden:
`json_to_xml_walked`, which reads each item's fields with `get`; `xml_to_json_walked`, which
dispatches each root element as a value to the native's own record templates; and
`parquet_cities_walked`, run with the other Parquet fixtures in the pipeline. The XML twin found
the root planner taking that dispatch for a second read of the input, which is why items are
exempted.

The review found two more gaps in that exemption, now closed: a list walk over what an item
holds, and a reader's call on an item's bytes, were each still counted as reading the input. It
also found that the walk ran its body for an absent item where a list walk does not, that a
stalled reader was reported twice and then said nothing, and three messages still naming
apply-templates alone.

Twenty-four mutants, each caught:

- `last()` left as the enclosing walk's;
- either sort refusal dropped;
- a walk not counted as a read, or as a seeking format's;
- the never-read warning blind to walks;
- the index not set;
- an unreadable item not ending the run;
- `Pick` taking fields;
- each format's item not built, or Parquet asked for no columns, or filled with an empty map;
- XML giving an item an image;
- an item's dispatch counted as a read in either place, its shadowing, or one through `get`;
- a walk of what an item holds, or a reader's call on an item's bytes, counted as reading the
  input, or a seeking one as seeking it;
- an absent item walked;
- a stalled walk going on.

Not measured. The hot paths each gain one test: a type check on what `for-each` selects, a
boolean per JSON and XML record, and a check per Parquet row. `bench-4e.sh` can measure them
against `3759332655` when the machine is free.

### 11.5 Phase 5, the editor (M3, M5, M11, M15, M20)

The editor's screens change together, and each that changes keeps its workbench stories,
default, read-only, and a dialog's OK and Cancel, run with the leak check at a load under 8.

| Step | What | Gate |
|---|---|---|
| 5a | **The match picker.** Byte patterns, `path`, `value`, `source` and `all`; a named template shown apart, with no match. | stories for each kind; the picker's tests |
| 5b | **The `where` card.** It takes the guard's place (`GuardClause`, `GuardAndLimits`): the `test` in the condition editor the body's `if` uses, the `let` in the instruction editor offering pure functions only; match limits with `of`. | stories; a writing instruction not offered in `let`; an `IMPURE` function not offered |
| 5c | **A reader is a call.** The call card offers functions and formats in one picker, and a format's options as the form it has now (`ReadForms`); the `apply-templates` card loses its read. Built with 3e, which could not leave the editor writing a field the configuration no longer has. | stories; `ShapeshifterJsonNativeStories` rewritten to the call |
| 5d | **One bytes type and the notes.** The type picker offers `bytes`; the editor says where an input is read twice (M4), where a reader decodes everything (§5.4) and where a node is built whole (M15), and why. | stories for each note |
| 5e | **The rungs again.** Design 46's rungs run on the new model, and design 47's counts and design 48's concepts are taken again. | the rungs' stories green; the counts recorded in design 46, 47 and 48 |

**Built, 5a, 2026-12-12.** Most of the picker came with 4a and 4b1: every kind offered, a path
edited by its route, a value chosen, a named template a template with no match. What was left is
two things.

- **A value of one type is chosen in its form** (M19). The value kind has a form now, as a path
  has, its Type any plain value or one of the six, as the configuration spells them; the chip
  says which. Of one type, a value is taken where it is of that kind, not where it would read as
  it (`CompiledMatch.Value.takes`), and the form says so.
- **Named is set apart** (M11). The picker offers the byte patterns, then path and value, then
  source and all, and named last, under a rule, called *no match, called by name*; the chip still
  spells it `named`. The rule is the kind list's own rendering of its last item
  (`match-editor.css`), not a divider the shared list has: a selection list has none, and one
  item set apart did not ask for it. The stories' item selector takes a rendered item's content
  beside a plain one's text.

Tested: the picker's order and the one kind set apart; each type as the configuration writes and
reads it and as the chip says it; stories for a type chosen and put back to any, a type read-only,
and named set apart and chosen; every Shapeshifter story green with the leak check. Five mutants,
one per rule, each caught, the form's wiring and its write by their stories.

**Built, 5b, 2026-12-12, before 4e.** Built ahead of 4e, by ruling (2026-12-12): the
configuration model is the editor's too, and 4e's removal of `Template.guard` would have taken the
guard card with it, leaving the editor with neither card. So 5b turned the guard card into the
`where` card first, and 4e removes the guard with nothing left showing it.

The workbench's *Guard and limits* is *Where and limits* (`WhereAndLimitsController`), and the
strip's Guard line is its Where line, `+ where or limit` the way in.

- **The test is the body's `if` rows** (`ClauseListPanel`, `GuardClause`): variable, operator,
  value, joined by all or any, a test they cannot say edited as its wire form. The names offered
  are the declarations, the parameters, what the let binds, and the functions. No rows is no
  where; a test is not taken away from a let, which would have nothing to serve, and the card
  says so rather than drop the let.
- **The let is the body's card list** (`BodyController`, put in a let's mode): shown once there
  is a test; offering the transforms alone (`Instructions.LET_KINDS`, from `translate` to `call`,
  which is every `Transform` and nothing else); a new card a call, not `auto`, since a line typed
  could be any card. A card the let may not hold is refused as the compiler refuses it
  (`Instructions.refusedInLet`): no transform, no name, an impure function, a format. The run
  says nothing of a let's cards.
- **The functions come from the server** (`GET /shapeshifter/v1/functions`), each said impure or
  not, as the formats do; only a let's card asks. A let's call names the pure ones in its help,
  and one the editor has not been told of is the compiler's to judge.
- **The limits gain *of the parent's matches***, a tick box: ticked with no only matches, it is
  refused, not dropped, and the tick stays.

The guard is no longer shown anywhere, though the model holds it until 4e: no configuration in
the corpus writes one. The trace's guard verdicts, which only the strip read, go with the guard's
trace in 4e, and so does the word in `GuardClause`, which the body's `if` rows also use.

Tested: the let's kinds are the transforms, compared with `Transform`'s permitted kinds; what a
let may not hold, each refused saying why; the where's line, its let's names and a test the rows
cannot say; a let changed keeping its test; the server's functions by name, each said impure or
not. Stories: the where shown on the strip and in the workbench, read-only, a writing kind not
offered, an impure function not offered and refused, a let's card taken with OK and dropped with
Cancel; every Shapeshifter story green with the leak check. Ten mutants (the let's kinds begun at
the wrong one, a nameless transform, an impure function and a format let in, the let's names left
off the line, a where ignored as unconditional, a let made where there is no where, a test the
rows cannot say described as if they could, the server's impurity and the pure names widened),
each caught.

Review, applied: a let's card open with something typed is open work to undo and redo, as the
body's is (the redo warns, the undo takes it first); the test's last row is not removed while a
let's card is open, nor are the rows left showing none when it is refused; a name the server lists
as a function is the function's, though a format has it too, as the compiler reads it; the test's
and the limits' refusals are kept apart, so a refused tick and its reason stay through other edits
until put right. Left to 4e, by ruling: a template still carrying a guard shows as unconditional
until 4e takes the guard away. Found on the way: `ProjectJson` wrote the only matches with
`forEach(only::add)`, an `Integer` handed to `add(long)` through a method reference, which GWT
compiles to a cast to `Long`; so committing any only match in the editor threw
`ClassCastException`, from before 5b, as no story had set one. A loop now; the tick's story sets
one.

**Built, the rename, 2026-12-12, after 5b.** By ruling (2026-12-12), `where` is `conditions`
everywhere, as its own step so that 5b stood as it was reviewed: the configuration's key
(`"match": {..., "conditions": {"let": [...], "test": ...}}`), the model's record
(`Conditions`), the engine's (`CompiledConditions`, and the names that carried the word), the
editor's card (`ConditionsAndLimits`: *Conditions and limits*, the strip's *Conditions* line,
`+ condition or limit`, `no conditions`), its stories, and this design's sections before §11
(§6.3 says so). The notes above it keep the word they were written in. The engine's evaluator,
which was already `Conditions`, is `ConditionEvaluator`, so the one name means one thing. The
word is plural, and the messages are too: "The conditions of template 'kv' read ...". No
configuration in the corpus or the fixtures wrote a `where`, so no golden moved; every test
asserting a message or a name was renamed with it.

**Built, 5d, 2026-12-15.** The type picker already offered `bytes`: 2a made `Declaration.Type` one
`BYTES`, and the declaration's picker lists every type. What was left was the notes, and the
compile had two of their three facts already. `wholeNodes()` (3f) says which nodes are built whole
and why; nothing said which reader calls are read again or decoded whole, so the compile now does.

- **The compile says what a reader's call costs** (`CompiledProject.readerNotes()`,
  `ReaderNotes`). It reads the body after the call, where the name it binds is seen. Events are
  *read twice*, or *read N times*, where they are dispatched or walked more than once. They are
  *read in a loop* where one of those reads sits in a loop the call is outside of; a call inside
  the loop is a new call each time round, read once. They are *handed on* where they go to a
  template called or into a value, to be read wherever they end up. Each of these says why: "each
  dispatch or walk of it reads its bytes again, and nothing read is held between" (M4). Events a
  for-each walks are *decoded whole*: "a for-each walks it, and each value is built whole, so its
  reader decodes every field" (§5.4, 4f), naming the format's item.
- **The editor is told with every validation and every run.** `ShapeshifterValidation` and
  `ShapeshifterTrace` carry the same notes (`ProjectNotes`): the reader calls', then the nodes
  built whole. A run carries them because the editor runs rather than validates once a sample is
  chosen, and its compile is the same one. A project that does not compile has none. The strip
  is drawn again when a validation's notes change, and a run draws it anyway.
- **A reader's note is on its call's card**, where the name is bound, as §5.3 asks: a few words
  beside the run's note, in italics, and the cost with why, a line each, when pointed at
  (`CostNotes.onCalls`). A call nested in a holder has its note too.
- **The nodes built whole are a line on the template**, *Built whole*, under its captures: a line
  for each reason, its nodes and then why. The record itself, read as its image, is *the record*
  (`CostNotes.builtWhole`). A field read as a value is said to be built whole even where it is a
  scalar. The compile cannot tell a scalar from an object, and the line is quiet, one row for
  every field that reason covers.

Tested: `TestReaderNotes`, seven cases (read once, twice, three times with a walk, in a loop, a call
inside the loop, handed on, a choose's branches), each note and its message. The server's validation and a run of one
project give the same notes, and one with nothing read again still names its fields read as values.
`TestCostNotes` covers a call's notes joined and kept to their template, and the reasons' lines.
Stories (`ShapeshifterNotesStories`): the call's note and why, and the record's line, read-only
too; the same from a run with a sample; a card taken with OK and a dispatch removed, after which
the note says only *decoded whole*; a card cancelled, its note as it was; a run unable to read its
sample, the notes as they were. Every Shapeshifter story, 344, green with the leak check.

From the review:

- **Branches.** Of a choose's or a switch's branches only one runs. A dispatch in each was counted
  as two reads, and is now the most any one branch makes.
- **Template ids.** Templates in different modes may share a name, so the notes carry the template's
  id, and the editor finds them by it.
- **Stale notes.** A run that could not read its sample says nothing of the project, so the notes
  the editor had stand. Once there is a sample, the runs say the notes, and a validation sent before
  it was chosen is not taken. That race has no story, since a story cannot order the two replies.
- **Findings that cannot happen.** Two were found not to apply: events whose name is bound again
  later in the body, and a call to a function binding a reader's name. `ReferenceCheck` refuses
  both when the project compiles, as a reader's name is bound once in its template, and only a
  project that compiles has notes.
- **Docs.** The trace's constructors document their parameters.

Eighteen mutants, each caught:

- a choose's branches added together;
- notes found by template name, not id, on a call or on the template;
- a run that could not read its sample clearing the notes (a story);
- a loop's read not counted;
- events handed on not said;
- two reads taken for one;
- a walk not said to decode whole;
- the call taken to be inside the loop;
- reads before the call counted;
- the nodes built whole left out of the notes, a run's notes dropped, or a validation's;
- a call's two notes not joined;
- another template's notes taken;
- the record not named;
- the editor ignoring a run's notes, or not drawing a validation's (stories, each failing on the
  note itself, not a timeout).

**Built, 5e, 2026-12-15.** The seven rungs' walkthroughs run on the new model: 103 stories, green
with the leak check. Nothing in them needed changing for it; what design 51 changed in the walks was
renames, the guard's link become the condition's, and a fixture field dropped.

- **Design 47's counts** were taken again off each rung's step log, by a rule now written down
  (design 47 §7.22): 58, 56, 49, 38, 117 and 43 for rungs 1 to 6, 361 where §7.20 had 366, and
  55 for rung 7, counted for the first time. The model moved none of them. The rule reproduces
  §7.20 for every rung once the changes to its walk are taken off, but rung 4, whose 39 was worked
  out by subtraction rather than counted.
- **Design 48's concepts** were taken again from rung 1's screenshots (design 48 §9). The blank
  project shows 21 entries where it showed 26, the first template 39 where it showed 45, and the
  built project 45 where it showed 49. What each stage uses is unchanged.
- **Design 46** points at both.

**Found, and fixed.** Until the document's dispatch was pointed at a mode of its own, the
document's strip said it was dispatched from itself. The strip now asks `Modes.reachedNote`: the
document's template is entered, not dispatched, and says so; a template called by name says that;
and the document is a site of the templates with no mode exactly where the engine dispatches the
input to them by itself (design 48 §9).

From the review:

- **The root rule.** The first fix named the document as a site of the templates with no mode only
  where there was no document template. The engine also dispatches to them where the document's
  template has no `apply-templates` at its top level or inside its elements, so those templates
  were told nothing applied into their mode. The rule is now the engine's.
- **Named templates** were given the sites of their mode, and are now `called by name`. This was
  older than the change.
- **The document's note** said `dispatched from the document`, which the model's own words deny;
  it says `entered as the document`.
- **Tidying.** The new lookup of the document template is the class's existing one.

Eight mutants, each caught:

- the document's template given the sites of its mode;
- a named template given them, or not said to be called by name;
- the document named as a site only where there is no document template, or always;
- a dispatch inside the document's element not found, or one inside an `if` taken for the root's;
- the document's note lost, run against rung 1's stage 6, which fails on the note itself.

Every Shapeshifter story, 344, green with the leak check; the client's 320 tests and Checkstyle
clean.

### 11.6 After

The whole suite once more in an evening, filed in `design/benchmarks`, against the base this
design started from. Then design 50's phase 6 is asked again (§8), and Avro and protobuf come in
as plug-ins on the new contract: each a `RecordFormat` and nothing else.
