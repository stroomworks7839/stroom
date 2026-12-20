# Design 42 — Native records: a parser yields records, each record is a match, its fields are its groups

Status (design 57, 2026-12-20): built (phases 0 to 3), then its model replaced; phase 4 (Avro, protobuf) is plan only, to come as plug-ins (design 50 S8). Not current: the format arms, the `record` kind and `select` with `fields` on a template (§2, §2b, §3, rulings 1, 1b, 9), replaced by design 50 §4.5 and then design 51 §5.1 and §6.1 (a reader is a `call`, its templates `path` matches); guards (§2a, ruling 8), by `conditions`, design 51 §6.3 and §6.4; the one formats module (§4, ruling 3), by design 50 §5a; whole-buffer reading, `Run.STREAM_ROOT_LIMIT` and phase 5 (§3, §9b, ruling 5), by design 50 §16; the json form (§9c), by design 51 §11.5 step 5c; group 0 (ruling 2, X5), amended by design 52 §7.4. Current: the route grammar and the format rulings P1 to P5, PQ1 to PQ4, X1 to X4, X6 and X7, the plain maps and lists a reader fills, "capture above, dispatch below" (design 51 §6.6) and §10's table, less its deeper projection, built as design 51 §6.7 (M15). §§9 to 9e are the build record.

*Proposed 2026-09-17, from design 40's readings and the owner's question: "what options do
we have to bolt a JSON parser to the front of our system? ds-rs originally had bolt-ons for
native Avro, Parquet and protobuf." Ruled the same day, eleven questions in §8 (D57), two of
them changing the design; nothing built.*

*Redesigned 2026-11-24: a reader hands over the engine's own lists and maps, filled, and the
engine's value classes do not change. The reason was cost: slices needed `TypedValue.List` and
`Map` to become interfaces, which every configuration would have paid for at every reference
(design 37 §7 measured the test), and no reader yet existed to say what they saved. Slices, the
interfaces and the deeper projection are §10's, each with what would bring it back. §§2–9 read as
redesigned; §8 keeps the rulings as they were made and says which are amended.*

## 1. Why, and why now

Design 40 measured the engine parsing four formats against the libraries that own them.
The readings split cleanly in two:

- Where the format is *bytes with framing* — Avro's container, protobuf's wire format — the
  engine's configuration is already a schema-specialised parser: reads at fixed widths,
  strings as slices, one dispatch per record. It runs at 1.5–2× the libraries' generic
  readers (design 41 §6). A native library would buy authoring conveniences, not speed.
- Where the format is *text with grammar* — JSON — the engine pays a template dispatch per
  field against a hand-written state machine, and no configuration shape closes that: 6×
  behind Jackson after every shape lesson design 41 §3a found.
- And where the format is *a file that is not a stream at all* — Parquet, with its Thrift
  footer, column chunks and compressed pages — templates cannot read it. D33 deferred it
  for exactly this reason; `parquet_cities` has sat SKIPPED since.
- And XML, where the reading is not about speed at all. Every XML configuration the engine
  has — `xml_to_json`, `win_sec_xml`, `win_app_xml`, design 40's tokeniser — is a regex over
  XML text: no entity beyond what a `decode` names, no CDATA, no comments or processing
  instructions, no namespace resolution, no well-formedness. That is DS3's heritage, which
  never parsed XML either, so migration fidelity is untouched; but an arbitrary XML feed is
  not honestly read, and design 40 §2 had to bound its comparison to "this shape" for
  exactly that reason.

So the question is not "should the engine have parsers" — design 36 says it should not be a
parser collection, and design 38 retired the last one — but "when a library *is* the right
reader, where does its output enter the engine, so that everything downstream is unchanged?"

ds-rs answered this once: `avro`, `parquet` and `protobuf` match kinds, each record a match,
each field reachable by name through a `field` capture source. Design 27 ruling 10 refused
them by name and design 38 phase 4 deleted them — because they were stubs that had never
been built, not because the shape was wrong. This design is that shape, built properly, as
one seam rather than three kinds.

## 2. The model

*Superseded by design 50 §4.5 (step 2d, 2026-12-05), then design 51 §5.1 and §6.1 (2026-12-08): no format is named on a template; a reader is a `call` whose events are dispatched to `path` templates, which list no fields. A field is read as a label (ruling 6 as amended), so `{"field": …}` in the examples is not read. What a record's values are stands.*

*Amended by design 52 §7.4 (F3, 2026-12-16): group 0 is the record itself, however it was built; its text, the image described below, is `image()`.*

**Every native format is a tree, and a native template selects nodes in it.** JSON is one
value with objects and arrays inside; XML is elements; Avro is records within records;
protobuf is messages within messages; Parquet is rows with nested groups. A "record" is not
a property of the format but of the *selection*: the nodes a template chooses to treat as
its matches. So a native template says which format reads the input and which nodes are its
records, and each such node is one match.

```
{"id": …, "name": "user", "mode": "records",
 "match": {"json": {"select": "users[*]", "fields": ["name", "age", "score", "active"]}},
 "captures": [{"name": "age", "select": {"field": "age"}}],
 "body": [ … as any template … ]}
```

- **Fitted arms in the model, one arm in the graph.** The formats are a sealed family,
  `MatchExpression.Native`, with one variant per format and each variant's own fields:
  `Json(select, fields)`, `Xml(element, depth, fields)`, `Avro(schema, select, fields)`,
  `Protobuf(descriptor, message, select)`, `Parquet(columns, select)` — and beside the
  family, format-free, `Record(route, fields)` for every level beneath a reader. This is the two-layer
  rule deciding, not taste: the model is the *what* and is strict — sealed, every variant
  enumerated by `EveryVariantTest`, every JSON key checked by the reader, every field typed
  for the UI to render (a path editor is not an element picker is not a descriptor chooser)
  — and a generic `native` with pass-through settings would be the one place in the
  vocabulary where none of that held. The graph is the *how*, and there every format is the
  same thing, a source of records with numbered groups: `CompiledMatch.Native(reader,
  groupCount)`, one kind. The registry (§4) maps a model variant to a reader, not a string
  to one; a variant with no reader registered is refused at compile time, by name, as an
  unknown function is. Adding a format touches the model, its JSON and the variant test,
  which is the codebase's discipline for every addition and the right cost.
- `select` names the nodes that are this template's records, in the format's own idiom — a
  path for JSON (`users[*]`; each top-level value itself is the default, P2), an element name or
  depth for XML, a field path for Avro and protobuf (`items[*]`), the row for Parquet — and
  its type is the variant's, so an XML depth is an integer and a JSON path a string. **At
  the root it is relative to the document; in a nested dispatch it is relative to the record
  dispatched from** (below).
- **A record's fields are its scalar children**, by name — an object's members, an
  element's attributes and its text, a message's fields — and they are the match's groups,
  numbered from the schema where the reader has one (Avro, protobuf, Parquet) and otherwise
  derived from what the template's body and captures read, an explicit `fields` list being
  an assertion of shape and order rather than a necessity (ruling 1b); reachable by name
  through `{"label": "age"}` in a capture and in a body. **A record's fields are its labels**
  (ruling 6, amended 2026-11-26): a labelled group already is a group reached by name and
  compiled to its number, and the editor already offers labels, so a `field` word would have been
  a second spelling of one thing. Absent fields
  are absent groups. Values are **typed as the reader read them** — an integer, a double, a
  boolean, UTF-8 bytes — the same kinds a `read` cast produces, so a body treats a native
  field and a cast label identically.
- **A record's fields are plain values, filled by the reader.** A scalar member is the value the
  reader read. A structured member — an object, a nested record, an array, a repeated field — is
  an engine `Map` or `List` (design 35), filled all the way down when the record is read. They are
  the classes every configuration has today and nothing is added to them, so a body cannot tell a
  map a reader made from one it built itself, and the test of a value's kind costs what it did.
- **Only the fields a template uses are read.** They are the groups: the labels its body and
  captures name, in the order they first name them, or its explicit `fields` list, known when it
  is compiled, one level
  deep. The reader is handed that set of names and **skips every other member** without building
  it — Jackson skips a subtree, protobuf a field by its tag, Parquet reads only the columns named
  — so what a record costs is the members the template names. A structured member that is named
  is read whole.
- **What that gives up** is the large member of which little is wanted: it is decoded whole,
  where a slice would have decoded what was touched. It is bounded by the record, and the root
  `select` sets how large that is: `orders[*]` holds one order's values at a time, and selecting
  the root object holds the document's.
- **A reader's values are the match's, and are not changed.** Storing one copies it, as storing
  any collection does (design 35 §11), so what a configuration declares and changes is its own.
  The one way to reach a reader's own map would be a mutation whose target is a group of the
  match, or reached from one through `get`, and the compiler refuses that for every match: a
  mutation starts from a declared name. The
  copy is paid only by capturing; a body that reads or dispatches a field without capturing it
  makes none.
- **What a value may be** is what an engine collection may hold. JSON's `null` is absence held,
  as a failed capture's entry is; a key twice in an object keeps the last; a reader bounds how
  deep it will go, and says so as it says any record it cannot read.
- **Below the record, every level is format-free.** A record's complex children are values
  — an object or nested record a map, an array or repeated field a list — which a body walks
  with `for-each` and `get`, or dispatches: a body's `apply-templates` over a complex field
  dispatches a mode's templates over the list's elements (or the one map), and those
  templates match **values, not a format**. So the native arms — `json`, `xml`, `avro`,
  `protobuf`, `parquet` — appear only where a reader opens bytes: the root, or a byte
  region a body dispatches into. Everything beneath uses one format-free kind, **`record`**:
  a template over a map value, `{"record": {"fields": ["sku", "qty"]}}`, with an optional
  route to descend within it. It is the same template whether the map came from JSON,
  protobuf, Avro, or a list the configuration built itself in an earlier pass (§2a) — which
  is what makes the two-pass document pattern a pattern and not a feature.
- **Group 0 is the record's canonical image where the format has one.** For a byte-framed
  stream (JSON lines, delimited protobuf) it is the record's slice, as now. For a tree
  format it is the node's canonical serialisation — Jackson's compact form for JSON; for
  XML the serialisation design 22 already chose for events-in (`XmlByteSink`'s, Saxon's
  rules) — so a body can still match *inside* a record with patterns, and a configuration
  written against the image works whatever the upstream's formatting was. For a container
  or a columnar file with no bytes that are "this record" (Avro's blocks, Parquet) it is
  absent, and a configuration that writes it gets absence, not an error.

- **Embedded formats, in either direction and at any depth.** A format arm appears wherever
  bytes are opened, and a field's bytes are bytes. JSON inside XML: an `xml` template
  selects the element, its text is a bytes field, and `apply-templates` over that field into
  a mode whose templates are `json` opens Jackson on those bytes — each object there a match
  as if it were the document. XML inside JSON: a `json` template's string field holds XML,
  and `apply-templates` over it into an `xml` mode opens Woodstox on the string. JSON inside
  a log line: the byte path finds the region with a regex and dispatches it to a `json`
  mode. The compile-time rule already decides it: a mode's templates are all byte, all
  `record`, or all native of one format, and that says what the dispatched value must be —
  bytes for byte and native modes, a collection for `record` modes — so JSON in XML in JSON
  is three modes deep with no new vocabulary. A reader hands out string fields and the canonical image as UTF-8, so an embedded
  reader always opens UTF-8 and no template-level encoding is declared there.

**What does not change.** Everything after the match: captures, declarations, scope,
dispatch, bodies, sinks, functions, instrumentation. A native template's body is any body,
and the byte path and the native path nest in either order.

**What stays out.** A native match kind is *not* a way to run a library's transform,
schema evolution logic or query engine; it yields nodes and their fields, and the
configuration does the rest. It does not replace the byte path for formats templates
already parse well — Avro and protobuf configurations keep working exactly as they do, and
the native readers for those formats are for what templates cannot express, not for speed.

## 2a. Hierarchy, and the line against XPath

*Amended by design 51 §6.4 (M3, M8, M9, 2026-12-08; guards removed in step 4e, 2026-12-14): there is no guard; a test on a value is `conditions` in the match, an `if` test that can neither write nor change anything. The route stays positional, and "capture above, dispatch below, decide in the body" stands (design 51 §6.6). The examples' format arms, `record` kind and `field` captures are replaced as §2 is marked.*

**Nesting is the same three ops used three times.** An order with its items:

```
{"name": "order", "mode": "orders",
 "match": {"json": {"select": "orders[*]", "fields": ["id", "status"]}},
 "body": [{"element": {"name": "order", "body": [
            {"attribute": {"name": "id", "body": [{"value-of": {"parts": [{"capture": {"field": "id"}}]}}]}},
            {"apply-templates": {"select": {"parts": [{"capture": {"field": "items"}}]}, "mode": "items"}}]}}]}

{"name": "item", "mode": "items",
 "match": {"record": {"fields": ["sku", "qty"]}},
 "body": [{"element": {"name": "item", "body": [ … ]}}]}
```

The root template selects its records; its body writes what it writes and applies a mode
over a complex field; the `record` templates of that mode match the values dispatched to
them — with a route to descend within one where needed — and so on down. A structured child not worth a level — an address —
is a map, walked with `get` as design 35 already allows. No op is new; the byte path's
nested `apply-templates` over a region is the same op over a node set.

**The line.** XSLT's shape comes from one decision: selection by *predicate* —
`order[@status='open']/item[position()>1]`. Once a match can ask a question about a value,
the pattern language grows predicates, axes and functions until it is a query language and
the body is an afterthought. This engine's discipline is the opposite, and it is the rule
here, stated so it can be held to:

> **Selection is by position in the tree — a name or an index — and nothing else. Every
> decision about a value is made where decisions are made today: a `guard` on the template,
> `if` and `choose` in the body.**

Concretely:

- `select` is a **route, never a query**: a chain of member names and `[*]` (`orders[*]`,
  `payload.events[*]`), an element name or depth for XML, a field path for a schema. No
  predicates, no `//`, no axes, no functions, no wildcards on names. It is what a byte
  configuration's nested `apply-templates` already is — a walk to the region — spelled for
  trees; and it is a short grammar the UI renders as a breadcrumb, not a text box.
- **Choosing among a mode's templates is by the node's name** — the element's, the member's,
  the field's — tried in order, first wins: strict dispatch as it stands, with a name where
  the byte path has a match at the cursor. Heterogeneous children (an XML element with
  several kinds of child) are handled as a byte level with several templates is.
- **A body's references name this record's scalar children only.** Anything deeper is a
  map value reached with `get`, or the next level's template. There is no `a/b/c` in a
  `value-of`, and no way to write one.
- **A guard is a condition on captured values**, as now: "only orders whose status is open"
  is a capture of `status` and a guard, not a predicate in the match. The one place this
  costs is a filter that XPath would express in the path and the engine expresses as a
  template that captures and a guard that refuses — which is one template, not a language.

**Why nothing is lost within a record, and what is given up beyond it.** A predicate is a
question about a value and a choice on the answer; here the question is a capture (or a
`get` into a map or list child) and the choice is a guard or an `if` — two lines for one,
nothing missing. Even a question about a descendant — "orders with an item over ten" — is a
`for-each` over the child list setting a flag, since the record's subtree is the engine's own
values (§2). And scope flows downward for free: a parent template
captures, a child template dispatched from its body reads the capture, so "filter by the
parent's value" is a guard on the child, and "the parent's id on every item" is a reference.
That is the mechanism: *capture above, dispatch below, decide in the body.*

**Across the document, the same holds — by choosing what to keep.** `following-sibling`,
`preceding-sibling`, `key()` over everything, position among all matches: none is a
primitive here, and all are reachable with what designs 16, 17 and 35 already provide. A
first dispatch over the records appends each one — or the three fields the question needs,
or its canonical image — to a declared list, or puts it in a map by id; a second dispatch
over the same records processes each with `get` at index ± 1 for its neighbours, the map for
any record by key, captured scope for its ancestors, the subtree for its descendants. Two
modes and a list are XSLT's axes. The limiting factor is the one XSLT has: memory for what
is held. The difference is not capability but that the holding is **explicit and
proportional** — the author keeps what the question needs rather than the document, sees
the cost in the configuration, and the streaming default stands for everything that does
not need it. Design 23's contract is that the *engine* builds no document behind the
author's back, not that the author cannot build what they need in front of it.

What this gives up, then, is deliberate and small: the fluency of a path that both finds
and filters, and the implicitness of a DOM that is always there. What it keeps is the model:
a template matches a thing, captures what it needs, decides in its body, and dispatches the
next thing — the same sentence for a log line, a JSON object and an XML element, with the
memory it uses a choice the configuration shows.

## 2b. Worked: what each template sees, and what a variable is

*Superseded in spelling by design 51 §5.1 and §6.1, as §2 is: the reader is a `call`, each template a `path`, and a field is read as `{"label": …}` (ruling 6 as amended). What each value is stands.*

No node type reaches a body. What the reader gives a template as its match is its groups, and
they are the engine's existing typed values. One
document:

```json
{"orders": [
  {"id": 1, "status": "open",
   "customer": {"name": "Ann", "tier": "gold"},
   "items": [{"sku": "x", "qty": 2}, {"sku": "y", "qty": 5}]}
]}
```

**Template 1**, `{"json": {"select": "orders[*]", "fields": ["id", "status", "customer",
"items"]}}`: the reader walks to `orders` and each element is one match. Its groups:

| field | in the JSON | the group's value |
|---|---|---|
| `id` | number | `Integer(1)` — the kind a `zigzag` read gives |
| `status` | string | `Bytes("open")` — the kind a regex group gives |
| `customer` | object | a `Map` — design 35's, holding `name` and `tier` |
| `items` | array | a `List` — design 35's, of a `Map` for each element |

Captures bind them as they bind anything: `{"name": "orderId", "select": {"field": "id"}}`
puts `Integer(1)` in a declared scalar; `{"name": "customer", "select": {"field":
"customer"}}` puts the map in a declared map, and the body reads `get(customer, "name")`
with the accessor that exists. The body writes `<order id="1" customer="Ann">` and then
`apply-templates` over field `items`, mode `item`.

**The dispatch.** Today `apply-templates` selects a value and dispatches a mode's templates
over its *bytes*; over a list or map value it dispatches them over the elements, each a map
a `record` template matches. Which happens is decided at compile time by the mode: a mode's
templates are all byte templates, or all `record` templates, and a mixed mode is refused.
The reader was involved once, at template 1's boundary; template 2 never sees it.

**Template 2**, mode `item`, `{"record": {"fields": ["sku", "qty"]}}` — no format: it
matches a map value, whichever reader or configuration made it. Each element of `items` is
a match with groups `Bytes("x")` and `Integer(2)`; the body reads `orderId` from the
parent's scope — design 35's resolution, the parent captured, the child reads — and writes
`<item order="1" sku="x" qty="2"/>`. A `record` template may carry a route to descend
within its map (`payload.events[*]`), and for XML's heterogeneous children a mode holds one
`record` template per child element name, chosen by name as §2a says.

So the chain is: *the reader reads the members the template names, and only those, into plain
values; the body decides and dispatches the next values.* A
variable is an integer, bytes, a double, a boolean, a map or a list — the kinds that exist
— and that is the guarantee behind §6's first test: by the time a body runs there is nothing
left that is not a value it already knows.

## 3. Compilation and execution

*Amended by design 50 §4.2 and §4.5 (step 2d, 2026-12-05): `CompiledMatch.Native` and the reading per template are gone, one reading per dispatch; by design 51 §11.4 step 4b1 (2026-12-10): the `record` kind is a `path`; and by design 50 §16 (phase 3, 2026-12-05): readers read forward from a stream, so native templates no longer run whole-buffer and phase 5 is not owed. The Errors paragraph stands.*

`CompiledMatch.Native(RecordReader reader, int groupCount)` beside the regex, the pattern
tree, the sequence and the delimiter; and `CompiledMatch.Record(route, int groupCount)`
for the format-free kind. `MatchCompiler` resolves a native variant against the registry the
compile was given (§4), hands the reader the variant, and takes back the field table: name
→ group, which goes into the interner as labels do, so label captures and references compile to
group numbers with no run-time lookup. A template that lists no fields leaves its label table
open while its body and captures compile, each label it names becoming the next group, and its
reader is made once they have: the walk that compiles them is the walk that finds them. A
`record` template's table is the `fields` it names or the compiler derives.

At run time a native template is a **source of records**, not a pattern to try at a cursor.
A native level opens each template's reader on the region and asks it for records:

```
RecordReader.open(data, from, to) → Records             once per template per dispatch region
Records.next(groups) → RECORD, END or UNREADABLE        once per record
Records.start(), end() → where the record lies, or NOWHERE
Records.problem() → why the last record could not be read
Records.close()                                         once, however the reading ends
```

The reader fills the `groups[]` array it is given (one array for a template's reading, reused
from record to record — the reader clears what it does not fill), which is already an array of
values: the fields named, plain values all the way down; group 0 the record's image or absent
(ruling 2), and an image that has to be serialised made only where the template uses group 0,
since the members it skipped would have to be read for it. Where the record lies in the region is
asked of the reader rather than returned, because only a watched run needs it; a format with no
bytes that are the record says `NOWHERE`, and the record is located by its count alone.

**A level of readers has no cursor**, so it has no choice to make between its templates (as built
in 0a, 2026-11-26): each template's reader reads the whole region in turn, in authored order, and
every record it reads is that template's match — counted, limited by `max_match`, filtered by
`only_match`, and judged against `min_match` at the level's end, as a byte template's are. Two
templates over one JSON document with different `select`s are two readings of it. Nothing can be
left unmatched, so the unmatched-content report has nothing to say; what a level of readers can
leave behind is a record it could not read, which is said record by record (below).

A `record` template's match is the check that the dispatched value is a map (or
that its route resolves to one) and the same fill from the map's members.

**The byte path is not entered differently.** A mode is all byte, all `record` or all native of
one format, and the compiler knows which, so the choice is made once: an `apply-templates` into a
`record` mode compiles to an instruction of its own, and a native or `record` level runs a loop of
its own. The byte loop, the byte dispatch and the references gain no test. Where a sealed switch
must still name the new kinds, its arm is a cold one, as `Body`'s are.

**Native templates run whole-buffer first** (`runWhole`), as the binary configurations do
today, to establish the contract and the mechanism; streaming a framed format through the
window is phase 5 and is owed (ruling 5), since large inputs cannot be held whole.

**Errors.** A reader that cannot read — a malformed document, a schema mismatch — answers
`UNREADABLE` and says why. Under `ignore_errors`, the level's or the template's, the record is
skipped with an error and the next asked for; without it the error is fatal and the run ends, since
a reader that cannot read has lost the input's shape, which is not content to step past (as built
in 0a; D36's per-record rule). A reader that answers `UNREADABLE` twice at the same place has
stopped moving, and the level stops reading it with an error, as a byte match that does not advance
stops its level. A reader is handed the region's bytes as they are: a byte-order mark is not looked
for in front of a native root, since what looks like one may be a length or a tag, and is the
format's to read. What a record's body dispatches is placed in the input from the record, and only
when its image is the input's own bytes where the reader says the record lies; a serialised image,
or none, leaves everything beneath it unplaced rather than placed wrongly. A reader never
throws through the level.

## 4. Where the readers live

*Amended by design 50 §5a (S9, step 1b, 2026-12-04): a module and a package per format, the shared formats module gone; formats are registered by Guice multibinding (design 50 S7) and reached by `call` (design 51 §5.5, M20).*

The engine module defines the seam and holds no reader: `RecordReader`, `Records`, and a
`FormatRegistry` — a compile-time input exactly as `FunctionRegistry` is (design 26): built
once by whoever owns the run, immutable, `model variant → reader factory`. `Shapeshifter.compile`
takes it beside the function registry; the engine's own default is empty, so a `json` match
compiles nowhere the pipeline has not registered Jackson.

The readers live in a module of their own, `stroom-shapeshifter-formats`, which the
pipeline registers and does not host, **one sub-package per format with a hidden
implementation** (ruled 2026-09-17): `formats.json`, `formats.xml`, `formats.avro`,
`formats.protobuf`, `formats.parquet`. Each package exposes one public class — the format's
registration, `JsonFormat.register(FormatRegistry)` or a provider the registry discovers —
and everything else is package-private: the reader over its library (Jackson's streaming
parser, Woodstox, Avro's `DataFileReader` with a `GenericDatumReader`, `DynamicMessage` over
a descriptor, Parquet's reader), its filling of maps and lists, its schema handling.
The engine's seam interfaces are the only thing a package implements and the only thing
outside it can name, so the boundary is the compiler's to enforce, not a reviewer's. The
libraries are the module's, never the engine's: the engine's zero-dependency promise for
the regex module and its one-dependency reality (Jackson for the configuration format) stay
as they are. Parquet's Hadoop weight is the one thing that may argue for a module of its
own when phase 2 arrives; §8 leaves that to then.

## 5. What each format gets, honestly

| format | what templates do today | what a native reader adds | speed expectation |
|---|---|---|---|
| JSON | one dispatch per field, 111 MiB/s | one dispatch per *record*; every escape, number form and unicode case Jackson handles | design 40's census: Jackson's parse (~170 ms per 1M records) plus the body (~450 ms) ≈ 2× today; still 3–4× behind bare Jackson, because the body emits structure |
| Parquet | nothing — SKIPPED since D33 | the format at all: rows from column chunks, projected columns, the footer's schema | no comparison; correctness is the reading |
| Avro | 1.7× the generic reader | schema resolution (a reader schema against the writer's), unions, nested records, logical types | *slower* than the template parse, by the library's own generic-reader cost; a feature, not a speed-up |
| protobuf | 2.1× `DynamicMessage` | field names and types from the descriptor, nested and repeated messages, maps, oneofs — the parts of the wire format a template can express only by hand | slower than the template parse on flat messages; a generated-class reader would change that, and is a registration, not a design |
| XML | level with Xerces, half of Woodstox — on one shape | **correctness**: entities, CDATA, comments, PIs, namespaces, well-formedness, whatever the upstream's formatting; elements selected by name or depth as records over Woodstox, attributes and text as fields, children the next level, group 0 the canonical image (design 22) | slower than the tokeniser on the flat corpus — the parse plus a serialisation per element — and the right reader for any feed that is *XML* rather than a known shape |

The first phase is JSON — the one format where a library is both faster and more correct
than templates can be — and Parquet the second, because nothing else reads it. XML is third
and is a correctness phase, not a speed one: new fixtures beside the regex-over-XML ones
(ruling 7), a native twin of an existing job against the same golden as the proof that a
body written against the canonical image is the body written against the text. Avro and protobuf readers follow when a configuration needs what they add.

## 6. What would make this a mistake

- **A second engine.** If a native template's records cannot be handled by the *same*
  captures, scope, bodies and sinks — if readers need their own body vocabulary, or nesting
  needs anything but `apply-templates` — the seam is wrong. The test is a native twin of
  `json_to_xml` — the same golden, the match a `json` arm, the body unchanged.
- **The reader owning the cursor for everything.** If a native template can only be the
  root, and nothing byte-shaped can follow it in the same configuration, the design has made
  the input the library's rather than the engine's. A native template must be dispatchable
  from a body over a byte region — a JSON document inside a log line — with the reader
  opened on that region.
- **Speed sold that is not there.** The Avro and protobuf rows are the control: a native
  reader for a format templates already parse must read slower or level, and the design must
  say so rather than let "native" imply "fast".
- **Today's configurations paying for it.** A row of the existing suite that moves for a seam it
  does not use is the design failing, and the step that moved it is undone rather than excused.
- **Libraries in the engine.** One `import org.apache.avro` in the engine module is the
  boundary crossed.

## 7. Phases

0. **The seam**: `RecordReader`, `Records`,
   `FormatRegistry`, `CompiledMatch.Native` and `CompiledMatch.Record`, the
   `MatchExpression.Native` family with its first variant and the format-free `Record` kind
   in the model and JSON, the fields a template uses found by the compiler, `apply-templates` over a
   collection value, the fields as labels, `MatchCompiler` resolving a
   format or refusing it by name, `Level` running a native template whole-buffer. An engine-side test reader (records from a fixed list) so the
   engine's own tests cover the seam with no library. `EveryVariantTest` extended.
1. **JSON** over Jackson, the first sub-package of the formats module: `select` paths,
   objects as records or maps, arrays as the next level or lists, the fields not named skipped,
   the compact image as group 0. Fixtures for embedding both ways, since the feeds carry it constantly: JSON
   inside a log line's byte region, and XML inside a JSON string field opened as text —
   the second reading the XML through the byte path until phase 3 gives it a reader.
   Parity against the design 40 configuration on the JSON
   corpus (`JsonParseParityTest` gains a native row), then the JSON parse row with a native
   configuration beside the template one. A native twin of `json_to_xml` against the same
   golden as the fixture proof, the regex one kept (ruling 7's spirit: both mechanisms
   tested, the corpus grown).
2. **Parquet** — the library chosen for dependency weight (parquet-java carries Hadoop;
   the alternatives are a ruling); `parquet_cities` un-skipped, its golden the reading.
3. **XML** over Woodstox: elements by name or depth, attributes and text as fields, children
   the next level, the canonical image as group 0. New fixtures beside the existing ones
   (ruling 7): native twins of `xml_to_json` and `win_sec_xml` against the same goldens, so
   both mechanisms are tested against one output, plus a fixture with CDATA, comments and a
   namespace prefix that no regex configuration reads right — the phase's reason.
4. **Avro** with a reader schema; **protobuf** from a descriptor. Each with a fixture whose
   configuration needs what the reader adds, so the phase has a reason.
5. **Streaming** — *superseded 2026-12-04 by design 50 (S8), whose phase 3 it is: readers named
   at the dispatch and read from a stream, the native arms removed.* As first written: streaming a framed native format through the window — owed, not on demand (ruling
   5): large inputs cannot be held whole. The contract is design 23's for text applied to a
   record: the window holds a record's bytes until its templates are done with it. With plain values that is group 0's
   image alone: what a reader filled holds nothing of the window, and what a configuration keeps
   is a copy, which is where the two-pass pattern's memory becomes the author's, as §2a says.

## 8. Rulings — 2026-09-17

Put to the owner and ruled the same day (D57). Two changed the design rather than confirming
it, and are marked.

| # | Question | Ruling |
|---|---|---|
| 1 | The model surface | **Fitted arms**: one sealed variant per format with its own typed fields and checked JSON keys, one `CompiledMatch.Native` in the graph. *Superseded by design 50 S1 and S8 (the arms removed, step 2d), then design 51 M16 and M20: a reader is a `call`.* |
| 1b | How a record's groups are named | **Both**: a reader with a schema numbers groups from it; a schemaless one takes the configuration's list; with lazy slices `fields` is derived from what the body reads and an explicit list is an assertion of shape and order. *Amended by design 51 §11.4 step 4b1: a path lists no fields; its fields are the labels its body reads.* |
| 2 | Group 0 for containers and columnar files | **Absent is allowed**; byte-framed formats keep the record's slice. *Amended by design 52 §7.4 (F3): group 0 is the record however it was built; its text is `image()`.* |
| 3 | Where readers live | **A `stroom-shapeshifter-formats` module**, one sub-package per format, one public registration class each, the rest hidden. Parquet's own module if Hadoop's weight says so, at phase 2. *Amended by design 50 §5a (S9): a module and a package per format.* |
| 4 | First formats | **JSON, then Parquet**; XML third as the correctness phase; Avro and protobuf readers when a configuration needs what they add. |
| 5 | Whole-buffer or streaming | **Whole-buffer first, to establish the contract and mechanism — and streaming as a committed phase, not on demand**: large inputs cannot be held whole. *Changed the design*: §7's phase 5 is owed, and the slice contract must say a record's bytes stay resident for the record's life, which is design 23's window contract for text applied to a record. *Amended by design 50 S8 (2026-12-04): phase 5 became design 50's phase 3, built there (design 50 §16).* |
| 6 | The `field` source | **Returns**, compiled to a group number as a label is. **Amended 2026-11-26: a record's fields are its labels**, `{"label": "age"}`; no second spelling. |
| 7 | XML as a native format | **Yes — and with new fixtures beside the existing ones**, not a move: both mechanisms stay tested and the corpus grows. *Changed the design*: §7's phase 3 adds fixtures rather than moving `xml_to_json` and `win_sec_xml`. |
| 8 | Selection by position only | **A route, never a query**; every decision about a value in a guard or a body; the `select` grammar fixed here and grown only by a ruling. *Amended by design 51 §6.4 (M3, M8, M9): `conditions` in the match replace the guard; the route stays positional.* |
| 9 | One format-free `record` kind beneath the reader | **Yes**; format arms only where a reader opens bytes. *Superseded by design 51 §6.1 (M17): `record` goes, a `path` of one step; the format arms went with design 50 S8.* |
| 10 | Records as structured slices | **Yes**: a map or list over the record's bytes, decoding on access, memoised, read-only, the collections made interfaces; the per-format implementations hidden in their packages. **Amended 2026-11-24: plain engine lists and maps, filled by the reader; the collections stay final classes. Slices are §10's.** |
| 11 | The projection | **Kept as the eager option**, derived by the compiler, for readers that want demand up front and where most of a record is read. **Amended 2026-11-24: it is how every reader reads, one level deep — the fields a template uses. Deeper is §10's.** *Amended by design 51 §6.7 (M15): a reader is told the paths read, and builds nothing else.* |

## 9. Phase 0, in steps — proposed 2026-11-24, redone the same day for plain values

Sized against the code as it is. The step that made the collections interfaces is gone, and with it
the only one that changed a class today's configurations use; the step that derived a projection is
gone too, what is left of it being 0c's. All four steps were built on 2026-11-26.

| Step | What | Where it bears | Gate |
|---|---|---|---|
| 0a | `RecordReader`, `Records` and `CompiledMatch.Native`, run whole-buffer at the root by a loop of their own in `Level`, over a test reader of fixed records. **Built 2026-11-26** (below) | engine only; nothing in the model can name it yet | engine tests; no golden moves |
| 0b | The model: `MatchExpression.Native` with its `json` arm and JSON both ways; the fields as labels; `FormatRegistry`, and the compiler resolving a format or refusing it by name; a mode all byte or all one format; a format read only at the root until 0c; a mutation refused when it starts from the match; the test that a captured field is the configuration's copy. **Built 2026-11-26** (below) | the config module, which GWT compiles as well; `EveryVariantTest` | both modules' `check`, the GWT compile |
| 0c | `CompiledMatch.Record` and its model arm; `apply-templates` over a collection value, and over a byte region into a native mode, each as an instruction of its own, the root-only refusal lifted. **Built 2026-11-26** (below) | `Compiler`, `Body`, `Level` | engine tests; no golden moves |
| 0d | The editor reads a native or `record` match, shows what it is and leaves it alone. **Built 2026-11-26** (below) | `MatchKind`, `MatchLine`, `Templates` and the match editor, where a sealed switch has to say something | client tests, a story |

**Model first (ruled 2026-11-26).** The plan had the dispatch instructions before the model. But an
instruction is chosen when the compiler links an apply-templates to its mode, and until the model
can name a reader no compile produces one, so the instructions could only have been tested by
editing a compiled graph and linking it again by hand. The model came first instead: every test
since 0b runs through a real compile, with the test reader registered for `json`, and what can be
authored but not yet run — a format dispatched from a body — is refused by name until 0c.

**0a as built, 2026-11-26.** Three things moved from the plan, each to the step that first has a
use for it. `CompiledMatch.Record`, and a native mode dispatched from a body over a byte region,
went to the step with the dispatch instructions (0c, once the model came first); in 0a a level of
readers is reached only at the root. `FormatRegistry` went to the model step (0b): it maps a model
variant to a reader, and there is no variant before it. The test that a captured field is a copy
went with it, since no configuration can name a reader's field before the model can. The run reads its
input whole when its root level is native, whichever way it was asked to run. The byte loop's
methods are unchanged in size; `Level.match` gained one cold arm, 273 to 288 bytes against the
325-byte hot-method limit. `PrintInlining` on `regex_lines`, `csv_header` and `avro_users`, base
`7cd8898c27` against the step, makes the same decisions on the byte loop: one `csv_header` run of
the step put `processMatch` out of line as "already compiled into a big method", and three
alternated repeats on each side then read alike, so that was compile timing, not the step. No
benchmark, by S3; the full point is the phase's.

**0b as built, 2026-11-26.** The model gained `MatchExpression.Native`, a sealed family whose one
variant is `Json(select, fields)`, written `{"json": {"select": …, "fields": […]}}` or, saying
nothing, the bare `"json"`. Fields are labels. `FormatRegistry` maps a variant's class to a
factory that makes a template's reader from its match and its fields, and `Shapeshifter.compile`
takes one beside the function registry; the engine registers none, so a `json` template compiles
nowhere a reader has not been registered, and is refused by name. Three compile rules came with it:
a mode is all byte templates or all one format; a format is read only at the root, by the
document's apply-templates, until 0c; and a mutation whose target is a group of the match, or is
reached from one through an accessor, is refused for every match, byte or native, since nothing
the configuration did not declare is its to change. The captured-copy test is
`TestLevel.aReadersStructuredFieldIsCopiedWhenItIsCaptured`, read through a declared list and a
nested `get`, and it fails if a list stores what it is given uncopied. The editor shows a `json`
match as `named` until 0d.

**0c as built, 2026-11-26.** The model gained `MatchExpression.Record(fields)`, written
`{"record": {"fields": […]}}` or the bare `"record"`; its fields are its labels as a native
template's are, and its graph form carries each field's key, made once. The optional route of §2
is not built: nothing needs one yet, and a body can `get` its way into a map and dispatch what it
finds. What a mode's templates read — bytes, records or a format — is known from the model before
any body compiles, so an apply-templates compiles straight to its instruction: `Apply` for bytes,
`ApplyNative` for a format, `ApplyRecords` for records, the two new ones wrapping the `Apply` so that
linking is as it was. Both run from `Body`'s cold arms. A format is handed the selected bytes and
opened on them as the input is at the root; a collection handed to one is an error, having no bytes.
A record level is the native loop over `ValueRecords`: each template reads every value it is handed
in turn, a list's elements or the one value, its groups a map's members by key and group 0 the map
itself, which is no frame's content; a value that is not a map is a record that cannot be read,
under the same rule as a reader's. The document's input is bytes, so a root mode of records is
refused. `Level.match` gained a second cold arm, 288 to 303 bytes against 325; `Body.body`, `apply`
and the byte loop's methods are unchanged in size; and `PrintInlining` on the three rows makes the
same decisions as the base. A review the same day settled five more points. A named template may share a mode
with records or readers, and the document's template sits in the default mode, so a level of either
passes over a template of another kind as a byte level does. With no document template, or none
that applies templates, the input still goes to the default mode, and the refusal of records there
holds. Group 0 handed on from a record, or from a reader whose image is a value, is read itself,
since such a frame has no content to pass through: a record hands itself on as its map. A list or
map handed to a format is an error under the gate and fatal without it, as a record a reader cannot
read is; an empty one read from a group is absent, as an empty group of bytes is, and hands
nothing. And a list's elements are taken when its reading opens, so a body that changes the list
changes the list, not the reading.

**0d as built, 2026-11-26.** `MatchKind` gained `json` and `record`, so the navigator and the
workbench name such a template for what it is rather than calling it named. Neither kind is
`editable()` (S1): the workbench shows the kind locked, and under it what the match is and that it
is written in the Source tab, and the kind picker offers neither for another template. The strip's
chip says what a json match selects and which fields, `select $.people[*] · fields name, items`, and
a record's fields, or `fields as read` when none are listed. Conversion refuses both kinds, to and
from, at the one place a match is replaced, so no caller can lose what the Source tab said. The sample page says such a match has no pattern to try. The
stories are `ShapeshifterNative`'s three, under the leak check; `TestMatchKind` pins the kinds.

**What guards the existing rows.** 0a and 0b each add arms to a switch on the matching or dispatch
path, so each is checked with `PrintInlining` and the bytecode size of the methods it touched
against their inlining limits. No value class changes, so there is no type test for that check to
miss. A full point is taken when the phase is done, and against its baseline a row outside its
interval is a step to undo.

**The phase's point, taken 2026-11-27.** The full suite at `7cd8898c27` and at `e08c63439f`,
the box idle (`benchmarks/points.md`, files `2026-11-27-0757-7cd8898c27-full.json` and
`2026-11-27-0815-e08c63439f-full.json`): every run row inside its 99.9% interval, from −1.1% to
+1.9% bar `avro_users`, whose +6.8% is the base run's ±47. Three compile rows sit just outside
the base's interval, −1.6% to −2.1% with the intervals overlapping: the compiler's new pass over
the modes, paid once per configuration. No step is undone.

| # | Question | Ruling or recommendation |
|---|---|---|
| S1 | What does the editor do with a native match before its form exists (43's 42.x)? | **Show it and not edit it**, the Source tab being where it is written. A form designed before a reader exists would be designed against nothing. Ruled 2026-11-24; superseded by §9c (F-Q5). |
| S2 | One commit a step, or the phase as one? | **One a step**, each gated, so a benchmark that moves has one change to blame. Ruled 2026-11-24. |
| S3 | Is a step benchmarked if `PrintInlining` shows no change? | **No**: D57's cheap check, and a full point once, when the phase is done. Ruled 2026-11-24. |

## 9b. Phase 1, in steps — proposed 2026-11-27

JSON over Jackson (§7 item 1), sized against the code as phase 0 left it. Jackson is already the
project's (3.2.4, `tools.jackson`), so the phase adds a module, not a dependency, and the reader
uses the streaming core alone, not databind. One commit a step (S2); the steps that touch the
engine's main code get the cheap check (S3), and the phase a full point at its end against
`e08c63439f`.

| Step | What | Where it bears | Gate |
|---|---|---|---|
| 1a | **The route.** `select`'s grammar (ruling 8, and P1 below; ruled 2026-11-27 with P2–P5) parsed and checked when the model is read, in the config module so the editor can later render it as a breadcrumb from the parser's own facts; a malformed route refused there, with where. The tests and the 0d story that spelled `$.users[*]` and `$.people[*]` spell the grammar. **Built 2026-11-27** (below) | config (which GWT compiles too), engine tests | config and engine `check`, the GWT compile |
| 1b | **Demand for group 0.** The compiler finds whether a native template reads group 0 — a capture or reference of it, an `apply-templates` that hands it on — and the reader factory is told, so an image that has to be serialised is made only where it is read (§3). The test reader honours it. **Built 2026-11-27** (below) | `MatchCompiler`, `FormatRegistry.ReaderFactory` | engine tests; javap and `PrintInlining` against the base |
| 1c | **The formats module and the JSON reader.** `stroom-shapeshifter-formats`, its one public class `formats.json.JsonFormat`, everything else package-private (ruling 3). The reader: top-level values in turn (P2), the route walked within each, the named members filled and every other one skipped unbuilt, the kinds of §2b (P4 for numbers), `null` absent, a repeated key the last, the depth bounded, group 0 Jackson's compact form when demanded, where the record lies as byte offsets, and a document it cannot read `UNREADABLE` with Jackson's reason and place (P3). **Built 2026-11-27** (below) | the new module only | its tests, against the `Records` contract case by case |
| 1d | **Registered where compiles happen.** A `FormatRegistry` with JSON in it — built as a constant, not bound in Guice (below) — handed to `CompiledProjects`, the parser factory, and the resource's `validate` and `preview`, so a json template runs in a pipeline, in stepping and in the editor's Run. The engine's tests take the module as a test dependency (P5), so the fixture corpus and `EngineBenchmark` can hold native rows. **Built 2026-11-28** (below) | `stroom-shapeshifter-pipeline`, two `build.gradle`s | pipeline tests, a json project through the parser and through `preview` |
| 1e | **The fixtures.** `json_to_xml_native` against `json_to_xml`'s golden, the regex one kept (ruling 7's spirit); JSON in a log line, found by a regex and dispatched to a `json` mode; XML in a JSON string field, dispatched into a byte mode, read by the byte path until phase 3. Each new golden checked by hand. **Built 2026-11-28** (below) | engine test resources, the fixture ledger | the corpus |
| 1f | **Parity and the speed reading.** `JsonParseParityTest` gains a native row on design 40's corpus, `JsonParseBenchmark` a native row beside the template one, `EngineBenchmark` a `json_native` workload. The phase's point is taken. **Built 2026-11-28** (below); the point taken (below) | xmlbench, the engine's benchmark | parity; the full suite |

**1a as built, 2026-11-27.** `Route` is a record of the config module, compiled into the client
with the rest of the model: its steps are `Member(name)`, `Each` and `Index(n)`, `parse` reads the
text and refuses what is no route with the character it went wrong at and why, and `text()` writes
it back canonically, a name plainly wherever `parse` would read it back as that name and quoted
otherwise. The model holds the parsed route, `Json(Route select, fields)`, so nothing downstream
reads route text: the steps are the parser's facts, for the reader to walk and the editor to render.
No `select` is `Route.ROOT`, and the chip reads it as "each top-level value" (P2). Two refusals
are worth their words: a leading `$` says to write the route from its first name, and a bracket
holding anything but `*`, an index or a quoted name says a route selects by position, never by a
test of a value — which is where a JSONPath filter lands. A name that is `*`, a first name that
starts with `$`, or a name with a space at either end is written quoted; a plain name with one is
refused as the slip it likely is (`people [*]`), where it would have loaded and found nothing. GWT's compiler needed the permitted steps named on the sealed
interface, which `javac` infers.

**1b as built, 2026-11-27.** The two places a group is read by number, `RefCompiler`'s local
group (body, function arguments, an apply's select) and `CaptureCompiler`'s, tell the interner,
which notes group 0 for the template compiling and forgets it when the next one starts; `finish`
hands what it noted to `ReaderFactory.reader(match, fields, image)`. Two cases are not what they
look like. A `call-template` is taken to read group 0, since the callee's body runs against the
caller's match and is compiled on its own, often after the caller: the precise answer would need
the reader made after linking, and a call costing an image is the conservative side. A guard's
reading of group 0 is not counted, since a guard is decided before any record is read and sees an
empty match. The contract is worded for what it saves: an image that has to be made, a
serialisation, is made only where it is read, and one that costs nothing, the record's own bytes,
is given either way — it is the image that places the record and what its body hands on. A watched run of a template that reads no group 0
shows its records by where they lie, not by their content. Compiler only: nothing on the run
path changed, so there was nothing for the cheap check to read.

**1c as built, 2026-11-27.** `stroom-shapeshifter-formats` holds `formats.json`, whose one public
class `JsonFormat.register(FormatRegistry.Builder)` registers a factory for `Json`; `JsonReader`
(the route, the fields' groups, the image flag, and the one shared Jackson factory, immutable) and
`JsonRecords` (a parser and a place on the route, one per `open`) are package-private. The module
depends on the engine and on `jackson-core` alone. The route is walked by a pull loop over Jackson's
tokens, the containers along it entered and everything off it skipped by `skipChildren`, unbuilt;
a value that is not the container its step needs is passed over, so a route finds what is there.
Group 0, when demanded, is written token by token as the record is read, so it costs no second
pass, and every number is written as its text came: Jackson's own copy re-renders `1E2` as
`1E+2`, which would not print an identifier as it was sent. Where a record lies is its first
token's byte offset and its end, past a container's close or a scalar's text. Four things are
decisions the step made, not the plan:

- **A member named twice on the route is gone into at each.** A field named twice keeps the
  last, as §2 says, but keeping the last on the route would mean holding the first until the
  object closes; reading each is what the document holds, and streaming.
- **A record that is not an object has no fields** and is its image alone: `[*]` over an array
  of numbers gives one record each, every group absent, group 0 the number.
- **A fraction too small for a `double`** (`2.5e-400`, read as 0) is its text, as one too large
  is: P4's "where a double cannot hold it" read as both ends of the range.
- **The depth bound is Jackson's, named**: `JsonReader.MAX_DEPTH`, 500, set on the factory, so
  filling a record, which recurses, is bounded by it. Past it the document is `UNREADABLE` with
  Jackson's reason.
- **Jackson's other limits are lifted**, on a number's length (1,000 by default), a name's
  (50,000) and a string's: the input bounds them already, and past one Jackson refused the
  document, where P4 reads a number no long holds as its text. Nothing slow follows, since a big
  integer is kept as its text and a long decimal is read by the JDK's linear parser. Found by
  the phase's review, and fixed with 1f.

A problem reads `the JSON cannot be read at byte N of its content (line L, byte C of the line):
<Jackson's reason>`, both bytes counted from 0, the content's from the region's start and the
line's from the line's, and lines from 1 (Jackson's column counts bytes in UTF-8, so it is called
one, but from 1, so one is taken off: review found the two counts naming one byte two ways), with Jackson's redacted account of where an unclosed container began taken out.
Three cases are the reader's to answer, found by review: a region whose first bytes Jackson takes
for UTF-16 or UTF-32 is refused, since an embedded reader opens UTF-8 (§2) and the parser Jackson
picks for those has no byte offsets; a prefix Jackson cannot decide an encoding for, which it
throws on while making the parser, is an answer, the parser being made in the first `next`; and a
string the record's values would hold with an unpaired surrogate is refused rather than turned to
`?` in the value while the image keeps the escape (Jackson refuses one in a name itself). Each is
`UNREADABLE` and then `END`, as P3 has it. Group 0 is never the record's own bytes, so under §3's rule nothing a
json record's body hands on is placed in the input.

**1d as built, 2026-11-28.** The pipeline's formats are `ShapeshifterFormats.REGISTRY`, JSON
registered once, which `CompiledProjects` (so every parser factory, a pipeline's and stepping's)
and the resource's `validate` and `preview` compile against. It is a constant rather than the
Guice binding the plan said: the functions are a multibinding because many modules contribute
them, and the formats come from the formats module alone, so there is nothing to collect; a
registry is immutable and makes a reader per compile, so one serves every compile at once.
Binding it is the step for when a second source of formats exists. A parser factory made
anywhere, the tests' included, reads JSON. The engine's tests take the formats module as a test
dependency, ready for 1e's fixtures. `TestShapeshifterFormats` runs one json project through a
pipeline's parser, `validate` and `preview`; with the registry emptied, all three fail.

*Superseded by design 50 §16 step 3e (2026-12-05): `Run.STREAM_ROOT_LIMIT`, the held input and its FATAL are gone; a root is read forward, or from a source that seeks, which the caller provides (design 51 M1).*

Registering JSON made reachable what §3's whole-buffer rule leaves open in production: a json root
reads its stream whole, and nothing bounded that. A streamed run whose root reads records now holds
its input whole up to `Run.STREAM_ROOT_LIMIT`, 256 MiB (ruled 2026-11-28), read as it arrives so a
larger input costs the limit and no more, and past it the run ends with a fatal error that names
phase 5 and the way round it: a byte template at the root that finds each record and dispatches it
to the native mode, which streams. A whole-buffer run (`runWhole`, the editor's Run) is its
caller's input and is not bounded. `TestRun` holds the limit at its edge, one byte either side.
The cost is a branch per chunk in `dispatchInput`, once per run for a native root, and nothing on
the level's path.

**1e as built, 2026-11-28.** Three fixtures in `projects/`, in the ledger as `PASS`, and the
fixture harness compiles every project with the formats module's readers registered.
`json_to_xml_native` does `json_to_xml`'s job with a `{"json": {"fields": [...]}}` match, over a
copy of the same input against a copy of the same golden; the regex one is kept, and
`TestNativeFixtures` holds the copies identical, so the twin is §6's first test passed: the same
golden from a `json` arm. It is the same output, not the same project: the original hands each
record to a regex mode that writes its fields in the order they come, where the twin's one body
writes five named fields in a fixed order, which this input's lines happen to share; and its
source is version 5 and strict, where the original's is version 3, `lax`, ignoring errors and
`auto`-encoded. `json_in_log_line`
finds each line's JSON with a regex and dispatches it to a `json` mode whose one template takes
its fields from the labels it reads: escapes decoded (`\u00e9`, `\"`), a nested object it does
not read skipped, a key twice the last, and one line cut short, which is an error at its byte
in the JSON (and, in a watched run, the JSON's start in the input; see below) and an empty
event, the next line read as ever, since each region is a reading of its own (P3's
embedding form). `xml_in_json_string` dispatches a `payload` string field into a byte mode whose
regex templates read its elements, the JSON escapes decoded before the byte path sees them, and
an identifier past a `long` printed as it came (P4). The goldens were checked by hand; the
golden runner compares output, so `TestNativeFixtures` pins each fixture's messages too.

Review found the cut-short line's error placed in the line's JSON alone (`line 1`, where the JSON
is on line 4), so `Level` says where the content starts in the input when it knows and the
content is not the input from its start: `; the content starts at input byte N`. It knows in a
watched run, as the editor's preview is, and for content handed on as a whole match; an
unwatched run's root copies its groups (design 37 §5), so a group handed on has no place in the
input to give, and its message is the content's place alone. Carrying a copied group's offset
would change the matching path, and was not done for a message.

**1f as built, 2026-11-28.** `json-parse-native.project.json` reads design 40's JSON lines with a
`json` match naming the seven fields and writes the template configuration's `record` and
`field` events from them, `host` under an `exists`, the one field only every third line has.
`JsonParseParityTest` holds it to Jackson's records from bytes and from a string, as it holds the
template one, and it was the same on its first run: names, order, decoded strings and numbers as
their text. `JsonParseBenchmark` gains `shapeshifterNativeBytes` and `shapeshifterNativeString`
beside the template rows, and the xmlbench module the formats module as a test dependency.
`EngineBenchmark` gains `json_native`, the 1e twin over its input repeated to the target, a
standing row, and `json_to_xml`, the regex original over the same input, by name, so the two are
one comparison; a json row compiles with the JSON reader registered, every other as before, so
the existing `compile` rows measure the same call.

The cheap check, against `e08c63439f`, before the point: no method the byte rows run crosses an
inlining limit. `Body.apply` is 196 bytes there and 203 here, with `childBase` (139 bytes, new
with the placement of handed-on content just before 1a) called from it on every dispatch of a
group, which is the one new cost per record the byte rows carry; `Run.dispatchInput` is 368 and
372, its new `next` per chunk; `Level.read`, the native reading, 324 and 326, run by no row at
the base. So nothing refutes a cost before the run, and the run is what can see `childBase`'s.

**The phase's point, taken 2026-11-28.** The full suite at `e08c63439f` and at `b6ef4b9de0`
(`benchmarks/points.md`, files `2026-11-28-1455-e08c63439f-full.json` and
`2026-11-28-1513-b6ef4b9de0-full.json`): every run row inside its 99.9% interval, from −2.0% to
+1.4%, so `childBase` costs nothing the suite can see. Three compile rows read 2–6% below the
base's interval with the new side's own several times wider and overlapping it, noise rather
than a cost. `json_native` reads 1522 ± 45 ops/s, about 380 MiB/s of JSON lines, and beside
its regex twin on one build 1464 ± 107 against 822 ± 26: the native reader does `json_to_xml`'s
job 1.8 times as fast. No step is undone, and phase 1 is done.

**What is not in it.** A form for the json match (S1 holds until this phase's reader exists to
design it against; it is the next thing the editor gets). Streaming (phase 5). A `record`
template's route (§2b) — nothing in the phase needs it, and it is the same grammar as 1a's when
something does.

| # | Question | Ruling — 2026-11-27, each as recommended |
|---|---|---|
| P1 | `select`'s exact spelling: design 42's examples said both `$.users[*]` and `orders[*]`. | **No `$`**: member names joined by `.`, `[*]` for every element, `[n]` for one, `["a.b"]` for a name the plain form cannot spell. A `$` reads as JSONPath and invites the query ruling 8 refuses. The default, no `select`, is the top-level value itself. |
| P2 | What the root is when the input holds several top-level values, as JSON Lines does. | **Each top-level value in turn is the root**, and `select` applies within each, so JSON Lines needs no `select` and a single document is the case of one. |
| P3 | What follows a document Jackson cannot read. | **`UNREADABLE` once, with Jackson's reason and place, then `END`**: Jackson cannot find its feet again, and guessing at a resynchronisation is the format's shape lost. A feed that wants each line read on its own is the embedding form — a regex per line, dispatched to the `json` mode — where every line is a reading of its own. |
| P4 | A number the kinds cannot hold exactly. | **An integer outside a `long` is its text, as bytes**; a fraction or exponent a `Double`, or its text where a `double` cannot hold it. Never silently rounded: 64-bit unsigned identifiers are common in security feeds and must print as they came. |
| P5 | Where the native fixtures and benchmark rows live. | **In the existing corpus and `EngineBenchmark`**, the engine's tests depending on the formats module (a test dependency, no cycle), rather than a second runner in the formats module. |

## 9c. The json match's form, in steps — proposed and ruled 2026-11-28

*Superseded by design 50 §15 Q-P4 (step 2d, 2026-12-05): the editor's reader kinds went with the arms; then by design 51 §11.5 steps 5a and 5c: the picker offers `path`, and a reader is authored on the call card.*

S1 held the form back until a reader existed to design it against; phase 1 built one, and this
is the form (design 43's `NativeMatchPresenter`, 42.x). It was sized against the editor as 0d left
it: `MatchKind.JSON` and `RECORD` were not `editable()`, so the kind picker showed them locked and
offered them nowhere else; the match editor's body for them was a sentence saying they are written
in the Source tab; conversion refused them, to and from; and the sample page said a json match has
no pattern to try. The client compiles the config module, so `Route.parse` and `Route.text` are
already the client's (1a), and the form reads its facts from the parser rather than from the text.

S1's reason for refusing conversion was that the editor could not hold what the Source tab wrote.
A form that holds the whole match, route and fields, takes that reason away, so the kinds become
ordinary ones: chosen in the picker, arriving blank (each top-level value, fields as read) as the
plain kinds do, and kept as a draft for the session as every kind is. Between F1 and F2 that reason
holds only for a match with nothing written in it, so F1 keeps a narrower refusal, which F2 removes
(F-Q5).

| Step | What | Where it bears | Gate |
|---|---|---|---|
| F1 | **The kinds become editable.** `editable()` goes, with the locks and refusals it fed: the picker offers json and record, a choice replaces the match outright with the kind's blank (`Templates.blank`), what it held kept as a draft. A json or record match holding a route or fields is still not converted (F-Q5). The sentences stay until F2 replaces them. **Built 2026-11-28** (below) | `MatchKind`, `MatchEditor`, `MatchEditorController`, `Templates` | client JVM tests; the `ShapeshifterNative` stories rewritten to what is now true |
| F2 | **The form.** F1's refusal of a match holding a route or fields goes. One form for both kinds (`ReaderMatch`): the route as a text box read when it is left or Enter is pressed, parsed by `Route.parse` and refused in place with its character and reason, written back as `Route.text()` gives it, and beneath it the route's steps as a breadcrumb, `each top-level value` for the root; then the fields, a list added to, renamed and removed from, its empty state saying the fields are the labels the body reads. A record's form is the same with the route hidden. Reordering the fields waits for an author to need it. **Built 2026-11-28** (below) | one component and its controller, the strip's `DefinitionList` for the fields | stories: each form shown, read-only, a route typed, refused in place, kept through another edit and taken when the workbench closes, a `$` refused with its own word, fields added, renamed and removed, under the leak check |
| F3 | **The sample tries a json match.** A json template is tried as the others are, through `preview` with the trial project, and the sample marks each record where it lies. A record match still has nothing to try: no text is a record, which only a value handed to the template is. **Built 2026-11-28** (below) | `SampleController`, `Templates.experiment` | stories with the preview stubbed: records marked, a document Jackson cannot read showing its message |
| F4 | **The walkthrough.** `json_to_xml_native` built from a blank project in the editor, a stage and a screenshot per step as design 46's rungs are, its project checked against the fixture's by containment. It is the evidence that the form makes the kind authorable, and the place a missing affordance shows. **Built 2026-11-28** (below) | a story file of its own, design 46's pattern | the stories; the screenshots read in order |
| F5 | **The match line offers the readers' kinds**, F4's one finding. The strip's line gains json, spelt as its route in a box of its own and refused in place with the parser's reason, and record, which is its kind alone and taken as it is chosen. The fields either lists stay the workbench's, and are kept when only the route changes. **Built 2026-11-29** (below) | `MatchLine`, `TemplateStrip`, `TemplateStripController` | client JVM tests; stories: json chosen on the line and asked about, opened as its route with its fields kept, a route refused with why, record chosen; rung 7's step 5 on the line |

**F1 as built, 2026-11-28.** `MatchKind.editable()` is gone, and with it the locked picker and
the filtered list of kinds: the picker lists every kind for every template. A json match arrives as
`Templates.blank` makes it, each top-level value with its fields as read, and a record with its
fields as read; what either held is kept as the session's draft, as any kind's is. One refusal
stays until F2, found by review: a json match holding a route or fields, or a record holding
fields, is not converted, since the draft that keeps them ends when the workbench closes or moves
to another template and no form here could write them back. The author is told to change the kind
in the Source tab, or to clear them there first, and the picker springs back. The sentences under the two kinds say in general terms
what a route and a list of fields do, and what happens when there are none, rather than describing
defaults a given template may not use. They say that both are written in the Source tab, which is true until F2,
and that every template in a mode reads one kind, which the compiler holds to
(`TemplateUses`): a json template chosen into a mode of regex templates makes the configuration
fail to compile. The record's sentence also says that its mode is never the one the document
dispatches into, which reads bytes. The stories are `ShapeshifterNative`'s six:
- each kind shown;
- a reader's kind chosen for a regex template arriving blank;
- a regex kept through json;
- a json match with a route refused, and still as it was;
- both kinds' pickers disabled in a read-only document, which, with conversion open, is what keeps
  the match.

The strip's chip is read once the workbench is closed, since the workbench takes the strip's place
while it is open, and closing it ends the session's drafts, so each round trip is made within one
opening.

**F2 as built, 2026-11-28.** One form serves both kinds, `ReaderMatch` and its controller: a
record's is the json one with the route hidden, so there is one component, not the two the table
planned. The route is a box in a form group checked by `Routes.refusal`, which is the config
module's parser's own reason, so text that is no route is refused in place, named under the box,
and Save refuses while it stands; nothing is written. A route is read when the box is left or
Enter is pressed in it, not as it is typed: read on each change, every prefix of a route being
typed was written as something else, `people` on the way to `people[*]`, which the first run of
the stories found. A route the parser reads is shown back as `Route.text()` spells it, and an
empty box is each top-level value. Beneath the box the steps are a breadcrumb from the parser's
steps (`Routes.crumbs`): `each top-level value › people › every element`. The fields are the
template strip's own `DefinitionList`, each row a name and the group it is (`$1`), added and
renamed through the name prompt that refuses a blank or a name the match lists, and removed by
the row's ✕. They are not reordered: a field's group number matters only to a body that reads it
by number, which none in the corpus does, so moving one is a remove and an add, and a reorder
waits for an author to need it. The sentence under an empty list says that the fields are the
labels the body reads and, where they can be listed, that a trial shows none until they are
(F-Q3). Review found four things the first build got wrong, each now a story that failed before its
fix:
- **Refused text survived nothing.** Any edit elsewhere in the match redrew the box, putting the
  committed route back but leaving the refusal under it. Now refused text stays, reason and all,
  until the author leaves the template or closes the workbench, and setting the box's text says
  again whether it is a route.
- **A route typed was lost on close.** Closing the workbench with Escape took no blur, so it now
  flushes the route first, and an undo counts refused text as typing it must not take away.
- **The read-only note asked for what can't be done.** It no longer tells the author to list
  fields where none can be listed.
- **A box of spaces was refused** as a name with a space at its end; it is now the root.

A member whose name reads as a step, `every element` or `element 2`, is quoted in its crumb,
and a field added or renamed is applied to the fields as they are when OK is pressed.

F1's refusal of a match holding a route or fields is gone, as F-Q5 said. The stories are
`ShapeshifterNative`'s nineteen, under the leak check:
- each kind shown with its form;
- a reader's kind chosen, and kept through another;
- a route typed, one shown as the parser spells it, and an empty one;
- one refused in place, kept through another edit, and gone when the workbench is opened again;
- one taken when the workbench closes;
- a `$` refused with its own word;
- a field added, renamed and removed, and a listed name refused;
- a record's field added;
- both forms disabled in a read-only document, the note asking nothing there.

`TestRoutes` pins the reading, the refusal, the spelling and the crumbs.

**F3 as built, 2026-11-28.** The sample page tries a json match as it tries a pattern: the
match alone at the root, through `preview`, each record it finds marked. The work was the client's.
A record's frame is no slice of the sample, since its content is the reader's image of it, so the
trace gives it no content offset (`NOT_A_SLICE`, as the trace's contract says). The trace does give
where it lies in the input, which at the root is the sample, already counted in characters by
`TraceChars`. So a top-level frame that is no slice is marked by its input span, and its fields,
groups with no place, are not shown (F-Q2). A sample the reader cannot read marks the records
before the fault and the fault's place as tried, and says why over the sample, with any warning
the run gave, such as that the sample was cut short, which is then why the reader failed: a
trial's messages reach nowhere else, the workbench's messages pane being the document's Run's.
The rules are `SampleTrial`'s, a plain class with its own tests:
- every top-level frame is counted;
- one is marked where it has a place;
- a match that is no slice shows no groups.

Review found four things the first build got wrong:
- **The error ran past the pane.** It was in the sample's bar, where it ran past the pane's edge.
- **The error was out of sight.** It moved under the sample, which on a long sample put it beyond
  what was in view, so it is now over the sample.
- **Unplaced matches went uncounted.** They were skipped before they were counted, which under an
  `any` level, where a match after the first has no place, made the bar count one of several.
- **A cut-short sample's warning was not shown.** A record match still has nothing to try, and its
sentence now says so: it is handed values, never text. `TestShapeshifterFormats` pins the server's
side, a json match tried alone placing each record where it lies and a broken sample's fatal
message, and the stubs of the three new `ShapeshifterNative` stories are those traces as the
server answered them.

**F4 as built, 2026-11-28.** `ShapeshifterJsonNativeStories`, design 46's seventh rung (§6.6):
twelve stories from a blank project to the fixture's output, a screenshot each. The kind is chosen
in the workbench, the five fields listed through the name prompt, the records seen marked on the
sample before any output is written, and the run writes the fixture's output. The keystone is the
fixture as the editor writes it, since a typed line is stored as its cards; a pipeline test pins
that the two write the same output. What the rung found is in design 46 §6.6a; the one cost it
adds is that a json template is reached through the workbench, since the strip's match line
offers regex and delimiter only. With F4, §9c is done.

**F5 as built, 2026-11-29.** F4's finding, closed: `MatchLine.KINDS` holds json and record, the
line's json field is the route (`Match route`, placeholder `each top-level value`, read by
`Routes` as the workbench's form reads it), and what the line cannot take says why under it as a
delimiter with nothing to split on does (`MatchLine.refusal()`). A json match keeps the fields it
listed; one made from another kind lists none, and a record made from a json match with fields
listed is asked about, since they go. Record is taken as Enter takes the other kinds, so the
keyboard goes on into an empty body or back to the match, and a question about it is answered
from the keyboard; refused there, the line closes on the match as it was, having nothing to put
right. Rung 7's step 5 is now the line's, and the
workbench is opened at step 6 for the fields alone.

**Rulings.**

| # | Question | Ruling — 2026-11-28, F-Q1, F-Q2 and F-Q4 as recommended; F-Q5 from review |
|---|---|---|
| F-Q1 | How is the route entered? | **As text**, `people[*].orders[*]`, with the breadcrumb beneath it rendered from `Route`'s steps. A route is a few characters an author who knows JSON already reads, and the parser's refusals (a `$`, a filter in a bracket) teach the grammar where the author is typing. A step builder, a row per step with a kind and a name, is four controls for what is one line. |
| F-Q2 | What does a trial show of a record's fields? | **Where each record lies, and the fields' values only once the trace carries them.** A trace's group is a span of the input (`ShapeshifterTrace.Group`), and a record's fields are values with no span, so showing them is a new member on the wire and in the recorder. F3 marks the records, which answers the author's first question, whether the route found them; the values are a step of their own if the walkthrough (F4) shows the author needs them there rather than in Run's output. |
| F-Q3 | Does a trial of a match with no fields listed show any? | **No, and the form says so**: its fields are the labels its body reads, and a trial runs the match without its body. Listing the fields is the way to see them, and the empty list's sentence says that. Follows from F-Q2: a trial shows where records lie, not what they hold. |
| F-Q4 | Does the walkthrough (F4) belong to this work, or to design 46's rungs? | **To this work**: it is the test of this form, and the first native rung; design 46 gains it as a seventh. |
| F-Q5 | Does S1 still hold once F1 is built? | **It is superseded by §9c**: a json or record match is chosen and converted in the match editor. Between F1 and F2 alone, a match holding a route or fields is not converted, which is S1's reason kept for the one case it still covers; F2 removes that last refusal. |

## 9d. Phase 2, in steps — proposed and ruled 2026-11-29

Parquet over parquet-java (§7 item 2). **The library is ruled (2026-11-29): parquet-java**,
since the weight that left it open is mostly paid already: Stroom ships `hadoop-common` and
`hadoop-hdfs` 3.5.0 in `stroom-hadoop`, non-transitive, and `stroom-pipeline` depends on it. The
reader goes in a module of its own beside it (ruling 3's provision), so the JSON module and the
engine stay free of Hadoop. parquet 1.18.1's jars are in the box's Gradle cache but not their
POMs, so the first build that adds it needs the network once. One commit a step; no speed point,
since nothing reads Parquet today to be compared with (§5): the phase's reading is correctness.

| Step | What | Where it bears | Gate |
|---|---|---|---|
| 2a | **The spike.** `parquet-hadoop` read through an `InputFile` over the buffer the engine holds, no Hadoop `FileSystem`, on `stroom-hadoop`'s non-transitive classpath; what it then lacks found and named, each class added deliberately rather than by turning transitivity on. `parquet_cities`' three rows read in a test. Kept only if it reads them: otherwise the finding comes back here, since it reopens the library. **Built 2026-11-29** (below) | a new `stroom-shapeshifter-formats-parquet` module, the version catalogue | the test reading the three rows; the dependency report diffed |
| 2b | **The model.** `MatchExpression.Native.Parquet(Route select, List<String> fields)`, read and written, checked by `EveryVariantTest`; no `select` is each row (PQ1). The compiler's demand (1b) gives the reader the columns the template uses. **Built 2026-11-29** (below) | config (GWT compiles it), engine | config and engine `check`, the GWT compile |
| 2c | **The reader.** Row groups in turn, each row a record, only the columns demanded read (ruling 11's projection, which is what Parquet is for); nested groups maps, repeated fields lists, the route walked within each row as JSON's is; the kinds of §2b with PQ2's spelling of what they cannot hold; no group 0 and no place in the input (ruling 2: no bytes are "this record"); a file it cannot read `UNREADABLE` once and `END` (PQ3). **Built 2026-11-29** (below) | the new module only | its tests, against the `Records` contract case by case, as 1c's were |
| 2d | **Registered where compiles happen**, beside JSON in the pipeline's `FormatRegistry`, so a parquet template runs in a pipeline, in stepping and in the editor's Run. **Built 2026-11-29** (below) | `stroom-shapeshifter-pipeline` | a parquet project through the parser and through `preview` |
| 2e | **The fixtures.** `parquet_cities` rewritten to today's model, its input and golden as they are (fixed: they are the fixture), and un-skipped; two new ones, a nested file (a struct and a list column, the list dispatched to a `record` mode) and one of the logical types PQ2 spells, each input made by a generator test kept beside it and each golden checked by hand. Where they run is PQ4. **Built 2026-11-29** (below) | test resources, the ledger, the README | the corpus |
| 2f | **The editor.** The parquet kind in the match editor and on the match line, with `ReaderMatch`'s form, whose shape (a route and fields) it shares. The sample page says a parquet match has nothing in a pasted sample to try, as a record match does: a sample is text (PQ5). **Built 2026-11-29** (below) | `MatchKind`, `Templates`, `MatchLine`, `SampleController` | client tests; stories, under the leak check |

**2a as built, 2026-11-29.** parquet-java reads `parquet_cities`, written by parquet-rs 54.3.1,
from the engine's buffer: `ParquetBuffer` is a region of it as parquet-java's `InputFile`, each
stream a place of its own in the region, and `open()` reads the footer. The library stands.
What the reading needed beyond `stroom-hadoop`, each named in the module's build with why,
every one non-transitive:

- **Parquet's plain configuration, not Hadoop's.** The default read options build a Hadoop
  `Configuration`, which loads its defaults as XML through Woodstox; `PlainParquetConfiguration`
  (parquet 1.14 on) needs none of it.
- **`hadoop-mapreduce-client-core`**, 1.8 MB, for one class's loading: the read options' builder,
  the only way to them since their constructor is package-private, asks `ParquetInputFormat` for
  its filter, and that extends MapReduce's `FileInputFormat`. Nothing of MapReduce runs.
- **`jts-core`**, 1.2 MB, at parquet-column's version: `PrimitiveStringifier`, initialised by
  reading a schema, holds the geometry types' stringifier, which names JTS.
- **`parquet-jackson`**, parquet-java's shaded Jackson, a runtime dependency it declares:
  `ParquetMetadata` holds a mapper of it from its loading.

Hadoop's version is the catalogue's, `stroom-hadoop`'s and MapReduce's alike, and JTS's is there
too. A region outside the buffer is refused when the file is made, as the caller's fault, not
read as a file that cannot be read.

The weight new to Stroom is about 11.7 MB, Parquet's own jars 9 MB of it; Hadoop's common and
HDFS jars, 16 MB, ship already. **No codec is on the classpath**: the cities are uncompressed,
and a test pins that, so what the codecs cost (parquet-hadoop declares snappy-java,
aircompressor, zstd-jni and commons-pool) is 2c's to decide with the files that need them. Bytes
that are no Parquet file are refused with parquet-java's own words, before any row. The first
build fetched the POMs once, as foreseen; the box builds offline again since.

**2b as built, 2026-11-29.** `Native.Parquet(Route select, List<String> fields)` sits beside
`Json`, written `"parquet"` bare or `{"parquet": {"select": ..., "fields": [...]}}`, and read
through the route parser and field checks json's goes through, now one pair of helpers in
`MatchJson` for both, so a field refusal names the format it is in. A row is always a struct, so
a parquet route starts with a column's name: one starting at an element (`[*]`, `[0]`) is
refused when the model is read, where json's, whose top-level value may be an array, is not.
The empty route's refusal no longer speaks of a top-level value, which parquet has none of. The
fields are members of the value selected: with no route, the row's columns; with one, members
of what it reaches, the column 2c decodes being the route's first step.

The engine needed nothing: it handles a native match by its format, so a parquet template's
reader is asked of the registry with the fields the template reads, listed or named; a test pins
that, and that a compile with no parquet reader refuses the template by name. The editor, found
by review, would have taken a parquet match for a named one, said it was never dispatched to,
and brought it back as the named kind's draft; it now has the kind `PARQUET`, shown on the chip
as its route and fields and in the match editor with a note that it is edited in the Source tab,
and not offered by the picker (`MatchKind.OFFERED`) until 2f gives it its form.

**2c as built, 2026-11-29.** `ParquetFormat.register` is the package's one public class, as
`JsonFormat`'s is; `ParquetReader`, `ParquetRecords`, `Rows`, `ParquetValues` and `ParquetCodecs`
are package-private. A reading opens the region as `ParquetBuffer`'s file at its first `next`, asks
parquet-java for the columns the template reads and no others, builds each row as an engine map
through converters of its own (`Rows`), walks the route within it as JSON's reader does, and
answers each value reached as a record, its fields that value's members. 55 tests, against files
parquet-java writes in memory.

**Codecs, ruled 2026-11-29: Snappy, gzip, zstd and LZ4_RAW**, what pyarrow, Spark and DuckDB
write. Each is its library called directly through a `CompressionCodecFactory` of the package's,
snappy-java, the JDK, zstd-jni and aircompressor, not through Hadoop's codecs, which load Hadoop's
configuration from XML and need more of Hadoop than Stroom carries. New to Stroom: aircompressor,
0.25 MB; snappy-java and zstd-jni ship already, through kafka-clients, which 2d found: the
catalogue's snappy-java, 1.1.10.8, is a patch past kafka-clients' 1.1.10.5, and resolves for both. A page in any
other codec (Brotli, LZO, the older LZ4 framing) is refused by name, and one that decompresses to
other than the size its header gives is refused too. The tests' files are compressed by the same
libraries' compressors, for the same reason; parquet-java writes everything else of them.

**Projection.** With no route a record is a row and its fields columns, so the columns read are
the fields the file has; with one, the fields are members of what it reaches, all within its first
step's column, which is read whole. Where a template reads no column the file has, the rows are
counted from the footer and not decoded, each a record with every field absent; a route whose
column the file has not got reaches nothing. A test breaks one column's page header and reads
round it, which is the projection seen.

Decisions the step made, not the plan:

- **A timestamp not adjusted to UTC has no `Z`.** PQ2 says "in UTC", which is what an adjusted
  one is; a local one names no zone, and writing `Z` would invent one. A `TIME` is spelt as a
  timestamp is, ISO-8601 at its unit's precision, and a half-precision float is a double.
- **Null is absent where it is a field, and held where it is an element.** A null column or
  struct member is not in its map; a list's null element and a map's null value are held as null,
  as JSON's are. A null the route reaches is no record. A field repeated without a list's
  annotation is a list, empty where it has no values; a list in any of the older forms the
  format's rules read (a repeated primitive, a repeated group of several fields, one named
  `array` or `<name>_tuple`) is read as one.
- **A map whose keys are not primitive** makes the file unreadable when it is opened: a map's
  keys are scalars.
- **The problem reads** `the content cannot be read as Parquet: <parquet-java's reason>`, its
  cause's words added where they say more; parquet-java names the file by what `ParquetBuffer`
  says it is, `the content`. A codec's native library that will not load, a `LinkageError`, is
  answered so too, never thrown through the level.
- **A float is the double its shortest text reads as**, `0.1`, not the `0.10000000149011612`
  widening gives: the float exactly, spelt as its writer spells it. A half-precision float is
  the fewest figures that read back as the same half.
- **Text that is not UTF-8 is its bytes, raw** (ruled 2026-11-29 at review), as a binary that
  says nothing of text is: kept, and never taken for text (D38).
- **A value its annotation cannot spell is what the file holds without it**: a time outside a
  day the integer, a decimal of no bytes or an INT96 not twelve the bytes. PQ3's unreadability
  is the file's and its pages', so one bad value does not lose the rows after it.
- **No page is decompressed into more than it can hold.** Snappy's and zstd's own statement of
  their size is checked against the page header before anything is made, a zstd frame that
  states none is read as it grows, and an LZ4_RAW page claiming more than 255 bytes for each of
  its own is refused: a few bytes of header cannot ask for gigabytes, and snappy-java's native
  code is never handed an array smaller than its stream says.

**2d as built, 2026-11-29.** `ShapeshifterFormats.REGISTRY` registers Parquet beside JSON, so
`CompiledProjects`, and with it every parser factory, a pipeline's and stepping's, and the
resource's `validate` and `preview` compile parquet templates. The pipeline module depends on the
Parquet module; Hadoop's jars were on its classpath already, through `stroom-pipeline`, and the
app's runtime classpath resolves the new jars with no conflict. `TestShapeshifterFormats` runs a
cities project through a pipeline's parser, `validate`, and `preview` of a stream's record, which
reaches it as its bytes (PQ5), each row a frame placed nowhere (offset -1, length 0); a stream
sample cut short says it is, and that the content cannot be read as Parquet, its footer being in
the part not sent. With Parquet left out of the registry, all four fail.

**Review, 2026-11-29: a binary format's bytes are kept as stored.** A format now says whether it is
binary (`MatchExpression.Native.binary()`: Parquet is, JSON is not), and a compiled project whose
root reads one says so (`CompiledProject.readsBytes()`). Three things follow from it:

- **Run reads such a record whole.** The editor's sample of a stream was its first
  `maxCharactersPerFetch` bytes, 80,000 by default (`SourceConfig`). Parquet is read from its
  footer, at the end, so any larger file was unreadable in Run. The preview now compiles before it
  reads, and a binary root's record is read whole, up to `Run.STREAM_ROOT_LIMIT`, the limit a
  pipeline holds a native root to. A text record is still read no further than the viewer shows.
  Only the run sees it whole: the trace's input text is cut at the viewer's fetch limit, with
  an INFO that says how much was run over, since a row lies nowhere in it (2e's review).
- **A reader element upstream is named.** A pipeline whose reader element decodes the stream
  before the parser hands it characters, which are encoded again as UTF-8 and are no longer the
  file. The parser now refuses them with a FATAL that says a reader element decoded them and
  should be taken out, where before the run said only that the content is no Parquet file.
- **No encoding warning, and no transcoding.** A feed's declared encoding is not compared with
  the configuration's for a binary root, whose bytes no encoding reads; nor does the engine
  transcode them when the configuration declares an encoding it would (UTF-16, say), which
  would make the file other bytes (2e's review).

`TestShapeshifterFormats` pins each, and `TestStreamSamples` pins a record wanted whole being read
past what the viewer fetches. The parser's two tests fail with the parser as it was.

**Found, not fixed: a record of a segmented Parquet stream cannot be previewed.** The sample of a
segmented stream's record is the stream's header, the record and its footer, joined as the viewer
shows them, and that is never a Parquet file. Parquet streams are not expected to be segmented, so
this is recorded rather than fixed. If one is, its preview is the named segment's bytes alone.

**2e as built, 2026-11-29.** Three fixtures in `projects/`, run by the pipeline module (PQ4).
The ledger has a status for them, `ELSEWHERE`: in scope and required to pass, but never run by
the engine's suite. The pipeline module's `TestParquetFixtures` reads the ledger for every
fixture so marked and runs each one, reading its input whole as a native root does. Each must
match its golden byte for byte and say nothing. A fixture marked `ELSEWHERE` is therefore run,
not forgotten, and the test also pins which ones are marked.

- **`parquet_cities`**: rewritten to today's model, version 5. It has a `source` root that
  dispatches to a `parquet` template, which takes `id`, `city` and `population`. Its input and
  golden are unchanged.
- **`parquet_nested`**: a struct column (`customer`) and a list of structs (`items`), each
  dispatched to a `record` mode and written as elements and attributes.
  - Its rows include one whose customer has no email, one with an empty list, one with no list,
    and a name that isn't ASCII.
  - An absent field is written as an empty attribute, `email=""`, as any absent label is. A
    project that wants it left out tests whether it exists.
  - Snappy-compressed.
- **`parquet_logical_types`**: each annotation PQ2 spells, in a row of ordinary values and a row
  of edges, zstd-compressed.
  - The annotations: a date; timestamps in milliseconds (UTC), microseconds (local) and
    nanoseconds (UTC); a UTC time; decimals in an INT32 and in sixteen bytes; a UUID; an unsigned
    INT64; a signed INT8; a float, a half and a double; a boolean; an INT96; and an enum.
  - The edges, all in the second row: an unsigned count past a `long`'s range, an instant a
    millisecond before 1970, a negative decimal of one unit in its last place, a nil UUID,
    midnight, and a negative zero.
  - Doubles are spelt as the engine spells any double: `1` for 1.0, `0` for -0.0, `2.5E-7`.

The two new inputs are written by the Parquet module's `TestParquetFixtureInputs`, using
parquet-java's writer and each codec's library. A committed input is never rewritten by a build:
the test checks that it reads as its generator writes it, row for row, which holds whichever
version of parquet-java wrote it. `-PregenerateFixtures` writes the inputs again. The fixtures
are inputs of both modules' test tasks, so a changed golden, input or ledger line runs the tests
that own it again, where a path passed as a string alone left them up to date.

Review also found a TIME too large to count in nanoseconds wrapping into a day, where the reader's
rule is that a time its annotation cannot spell is the integer the file holds; the
multiplication is exact now, and its overflow is that integer.

Writing the generator caught an error of mine, not the reader's: a half is stored
little-endian, which the reader already reads. Each golden was checked by hand against what
the generator wrote. The 54 configurations `ProjectReaderTest` round-trips are now 57, since the
three Parquet projects are read now.

**2f as built, 2026-11-29.** Parquet is a kind like json in the editor. The match editor's
picker offers it between json and record, and the match line offers it after json. Both edit
it as they edit json: the line holds its route, and the reader's form holds its route and
fields.

- **The routes a kind takes are the model's to say.** `Routes.match` builds a reader's match
  with the model's own constructor, and `Routes.refusal` returns that constructor's reason. A
  parquet route that starts with a list is therefore refused in the form and on the line with
  the model's words ("A parquet route starts with a column's name…"), and no client code
  re-checks it. `MatchExpression.Native` gained `select()`, which both formats already had, so
  the form and the line treat the two alike.
- **Where a route starts is the kind's.** A parquet route's crumbs begin "each row", and so do
  the placeholders in both boxes, where json's begin "each top-level value".
- **The sample page says why it cannot try a parquet match:** "A parquet match reads a Parquet
  file, and a sample is text: there is nothing in a sample to try it on. Run it over a stream's
  record instead." This is PQ5, as a record match's note is. The note moved to
  `SampleTrial.nothingToTry`, in the model, where the client's tests can reach it.

Five stories replace 2b's "shown but not offered":
- the form, with a refused route and then a route taken;
- the picker, where the kind arrives blank;
- the line, where it is chosen and asked about;
- the line, where a route starting with a list is refused and Escape leaves the match;
- the sample page's note.

The review found three things, all fixed:
- **A refused route is read again when the kind changes.** Switching a template from parquet to
  json kept a route parquet had refused, with parquet's reason, even when json takes it; closing
  the workbench then wrote it. The form now takes the new kind before checking the box, and keeps
  the text only if the new kind refuses it too, with that kind's own reason. A story, which failed
  before the fix, switches `[*]` from parquet to json.
- **The fields' note gives no reason to list them for a trial** on a parquet or record match,
  which is never tried on a sample.
- **The chip's start is `Routes.start`'s**, so the chip, the crumbs and the placeholders say the
  same.

**Rulings, 2026-11-29**: each as proposed.

| # | Question | Ruling |
|---|---|---|
| PQ1 | Does a parquet match take a route? | **Yes, the same grammar as JSON's**: no `select` is each row, and `orders[*]` is each element of a row's `orders` list, so a nested column is reached the way a nested array is, and the editor's form serves both. Without one, a row's list is reached only by dispatching it to a `record` mode, which stays possible either way. |
| PQ2 | How are the values a `long`, a `double` and a string cannot hold exactly spelt? | **As text, never rounded, P4's rule carried over**: a `DECIMAL` its exact decimal text; a `DATE` ISO-8601 (`2026-11-29`); a `TIMESTAMP` ISO-8601 in UTC at the precision its unit has, and `INT96` read as one; a `UUID` its canonical text; a `BINARY` with no string annotation its bytes. An `INT64` that is unsigned and above a `long`'s range is its text, as JSON's is. |
| PQ3 | What follows a file it cannot read? | **`UNREADABLE` once with parquet-java's reason, then `END`**, as P3 has for JSON. A bad footer is found before any row; a bad page ends the reading where it is, the rows before it read. Parquet has no resynchronisation either. |
| PQ4 | Where do the Parquet fixtures run? | **In the pipeline module's tests**, beside `TestShapeshifterFormats`, which already has Hadoop on its classpath through `stroom-pipeline`. P5 put JSON's in the engine's corpus through a test dependency; doing that here would put Hadoop on the engine's test classpath, which ruling 3's own module exists to keep it off. `parquet_cities` stays in the corpus directory and the engine's ledger marks it as run elsewhere. |
| PQ5 | How much of the editor does this phase owe? | **The kind and its form (2f), and no trial**: a sample is text pasted or read from a stream as text, and Parquet is a file with its footer at the end, so a trial would need a sample read as bytes from a stream, which is a sample page change of its own. Run on a stream's whole file shows the output. |

## 9e. Phase 3, in steps — proposed and ruled 2026-11-29

XML (§7 item 3), the correctness phase: what a regex configuration reads wrong and a parser reads
right. One commit a step. Unlike Parquet, XML is text, so a sample can be tried and the editor
owes a trial; and unlike Parquet, Stroom reads a great deal of it today, so the phase has a
speed reading as phase 1 did.

**The library is ruled (X1): Woodstox**, as §7 named it. It is not on Stroom's runtime classpath
today: the catalogue has 7.1.0 for the xmlbench module's tests alone, so shipping it adds
`woodstox-core` (1.6 MB) and `stax2-api` (0.2 MB). The JDK's own StAX parser costs nothing, but
it reads one document and stops, and two of the corpus' inputs are many: `xml_to_json`'s is a
document a line, as a JSON input is a value a line (P2). Woodstox reads a run of documents or
fragments as one input (`P_INPUT_PARSING_MODE`), and its `stax2` location gives the byte
offsets a record's place and group 0 need.

Whichever parser, it is configured as Stroom's hardened SAX factory is: no DTD, no external
entities, no entity expansion past the predefined five, so a document that declares one is
`UNREADABLE` with the parser's reason (P3's rule), never fetched or expanded.

| Step | What | Where it bears | Gate |
|---|---|---|---|
| 3a | **The model.** `MatchExpression.Native.Xml(Route select, List<String> fields)`, written `"xml"` bare or `{"xml": {"select": ..., "fields": [...]}}`, through `MatchJson`'s helpers as json's and parquet's are; the route grammar as X3 rules it; `binary()` as X6 rules it. `EveryVariantTest`, and the editor's sealed switches told of it as 2b told them of parquet (shown, not offered). **Built 2026-11-29** (below) | config (GWT compiles it), engine, `MatchKind` | config and engine `check`, the GWT compile, client tests |
| 3b | **The reader.** `formats.xml.XmlFormat`, the sub-package's one public class (ruling 3). The documents in turn (X4); the route walked within each; an element a map as X2 rules; only the fields named built, every other subtree skipped unbuilt as 1c skips JSON's; group 0 as X5 rules, made only when demanded (1b); where the record lies as byte offsets; a document it cannot read `UNREADABLE` with the parser's reason and place, then `END`. **Built 2026-11-29** (below) | the formats module, the catalogue if X1 is Woodstox | its tests, against the `Records` contract case by case, as 1c's and 2c's were |
| 3c | **Registered where compiles happen**, beside JSON and Parquet in `ShapeshifterFormats.REGISTRY`; the engine's tests already take the formats module (P5), so XML's fixtures run in the corpus, not elsewhere. **Built 2026-11-29** (below) | `stroom-shapeshifter-pipeline` | an xml project through the parser and through `preview` |
| 3d | **The fixtures** (ruling 7: beside, not instead). Native twins of `xml_to_json` and `win_sec_xml` against the same goldens; `xml_in_json_string`'s twin, its string dispatched to an `xml` mode where 1e left it to the byte path; and the phase's reason, a fixture with CDATA, a comment, an entity reference and a namespace prefix inside the values, whose golden a regex configuration does not produce. Each new golden checked by hand. **Built 2026-11-29** (below) | test resources, the ledger, the README | the corpus |
| 3e | **Parity and the speed reading.** `EngineBenchmark` gains an `xml_native` workload beside `win_sec_xml`'s regex one, on the same input; design 13's XML rows read beside it. The point is taken whichever way it falls: a native reader slower than the regex configuration on the feed Stroom reads most is a finding for §6. **Built 2026-12-04** (below) | the engine's benchmark, xmlbench | the full suite, read against the base |
| 3f | **The editor.** The xml kind offered in the match editor and on the match line, in `ReaderMatch`'s form (2f's shape: a route and fields); and, unlike parquet, **tried on a sample**, as json is, the sample being text. **Built 2026-12-04** (below) | `MatchKind`, `Routes`, `MatchLine`, `SampleTrial`, `SampleController` | client tests; stories, under the leak check |

**Rulings, 2026-11-29**: each as proposed.

| # | Question | Ruling |
|---|---|---|
| X1 | Which parser? | **Woodstox**, as §7 named it, shipped from the formats module: the run of documents (X4) and the byte offsets are what the reader needs, and 1.8 MB is the price. The JDK's StAX would need the documents found by hand first, which is a parser of its own. |
| X2 | How does an element become a value? | **A map**: each attribute a member `@name`, its text; each child element a member by its name, a list when the name repeats among its siblings and the one value when it does not; an element with no children and no attributes its text, an empty one `""`; the text of an element that has children as well a member `#text`, its runs joined. This is the shape every XML-to-JSON mapping arrives at, and its known cost is that one `<item>` and two are differently shaped: X3's step meets that. |
| X3 | What does a route mean in XML? | **JSON's grammar, read over X2's value**, starting at each document's root element: `Event[*]` is each `Event` child of the root. **One rule more**: `[*]` over a value that is not a list is that one value, so `Event[*]` reaches one `Event` or many alike, which is the case X2's shape makes common. A step may name an attribute (`@Name`). Nothing like XPath's predicates or descendants (ruling 8): a decision about a value is a guard's. |
| X4 | What is an input? | **The documents in turn, as JSON's top-level values are (P2)**: a root element, then another, each with or without its own declaration, whitespace between them nothing. `xml_to_json`'s input is one a line. |
| X5 | What is group 0? | **The record's bytes as they stand in the input** (ruling 2: XML is byte-framed, so it keeps its slice), not a serialisation. The cost is that a slice of an element inside a default namespace does not declare it; a body that hands group 0 to another reader gets the text the feed held, which is what Stroom's own XML steps would see. *Amended by design 52 §7.4 (F3): group 0 is the record; the bytes as they stand are `image()`.* |
| X6 | Bytes or text? | **Text, as JSON is**: the feed's encoding decodes it, as every text format's is, and the declaration's `encoding` is not obeyed; a declaration that names another encoding than the one the text was decoded by is not an error. The alternative, obeying the declaration, would make XML the one text format whose encoding a feed cannot set. |
| X7 | What is a name? | **The local name; a prefix and the namespace are not part of it.** `win_sec_xml`'s events are in Microsoft's default namespace and no configuration in the corpus distinguishes two namespaces. A field `ns:name` is refused when the model is read, so that a later ruling can give it a meaning. |

**3a as built, 2026-11-29.** `Native.Xml(Route select, List<String> fields)` sits beside `Json`
and `Parquet`, written `"xml"` bare or `{"xml": {"select": ..., "fields": [...]}}` through
`MatchJson`'s shared helpers. The route grammar needed nothing: `@Name` and `#text` are plain
names already, so an attribute is reached as `System.Provider.@Name`, and a route may start at
`[*]`, since X3 makes `[*]` over one element that element. **A prefix is refused (X7)** in a
field and in any step of the route, with the local name to write instead. `binary()` is false
(X6). The messages that name a kind now say "an xml match", through `Native.article`, which
"a json", "a parquet" and "a record" go through too.

The engine needed nothing, as for parquet: a compile with no xml reader refuses the template by
name, which a test pins. The editor has the kind `XML`, its chip the route and fields (an empty
route "each root element", from `Routes.ROOTS`, so the chip and crumbs agree), a note in the match
editor that it is edited in the Source tab for now, and not offered by the picker or the line
until 3f. The sample page says an xml match has nothing to try until then. A story shows it.

A review of the branch after 3a found three things in this design's steps, fixed together:
- **The editor's Run decoded a Parquet record whole to show its first megabyte (2e).** The record
  is read whole, up to `Run.STREAM_ROOT_LIMIT`, and the input's text and its character index,
  four bytes to each byte, were made of all of it before the part shown was cut. They are now made
  of the part shown alone; no row's frame lies in the input, so none points past it. A test pins
  that the text is decoded from the bytes shown and never from the record whole.
- **A Parquet configuration refused a decoded stream with no document after it (2d).** The FATAL
  that names the reader element is now followed by an empty document, as a run that fails is, so
  that what follows the parser is not left waiting for one.
- **An xml match could be lost from the kind picker (3a).** The picker does not offer xml until
  3f, so another kind chosen there could never be chosen back; it is disabled while the match is
  a kind it does not offer.

**3b as built, 2026-11-29.** `XmlFormat.register` is the package's one public class; `XmlReader`,
`XmlRecords` and `CharOffsets` are package-private. A reading decodes the region as UTF-8 through
a decoder that refuses what is not (X6, D38), passing over a byte order mark, and hands Woodstox
the characters, so the declaration's encoding is never obeyed; Woodstox places what it reads in
characters, which `CharOffsets` counts forward into bytes. Woodstox is configured as Stroom's SAX
factory is hardened: no document type is read, and one is refused where it is found, before
anything it declares is expanded or fetched; an undeclared entity is Woodstox's own refusal. The
documents of a region are read in turn (X4); a region with no element, or nothing after its last
document but comments and whitespace, has no records, where a document cut short is unreadable.
Depth is bounded at JSON's 500. 26 tests, against the `Records` contract case by case.

Group 0 is always the record's own bytes, a slice of the array the reader was opened on (X5), so
it costs nothing and the demand of 1b is not asked; what a body hands on from it is placed in the
input. A record the route reaches at an attribute or `#text` is that text, placed at its element.

Decisions the step made, not the plan:

- **A name step over a repeated element goes into each of them.** X3 reads JSON's walk over X2's
  value, under which `e.v` with two `e` children reaches the list, which has no member `v`, and
  so nothing. The reading is a stream, and which of an element's children repeat is known only at
  its end, so a step goes into each child of its name, an index after it picks one by its place
  among them, and `[*]` after it is each, as X3 has it. Where a name is not repeated, which is
  where X3 and this differ in nothing, the two are one.
- **`[0]` over one element is that element, as `[*]` is**, and any other index nothing: one value
  is a list of one to every step over a list, not to `[*]` alone.
- **A byte that is no UTF-8 is found before Woodstox reads**, and Woodstox given the bytes before
  it: the JDK's decoder refuses a whole chunk of about 8 KB at once, so read through it, the
  records before the fault in its chunk were lost (458 of 500 came out) and the fault placed past
  where it lies (3b's review). The check decodes into a buffer it reuses, holding nothing.
- **Where an input ends is the end of the documents only between them**: in a prolog or epilog,
  with nothing after the last markup but whitespace. Cut short in a start tag, a declaration, a
  comment or an instruction, before its root element was whole, a document was taken for the end
  of them and vanished (3b's review); it is unreadable, placed at the content's end, where
  Woodstox placed it at the last character it read.
- **Layout is XML's whitespace**, a space, tab, carriage return or line feed: Java's counts other
  Unicode spaces, which in XML are text (3b's review). The line and character a problem names are
  counted from the byte it is placed at, since Woodstox counts a column from 0 where its input ran
  out and from 1 elsewhere.
- **`#text` is X2's member**, so an element with neither children nor attributes, which is its
  text, has none: `EventID.#text` reaches nothing, and `EventID` is the text.
- **Woodstox is now the JVM's default StAX implementation in Stroom, accepted**, its jar
  registering itself for `XMLInputFactory`, `XMLOutputFactory` and `XMLEventFactory`. The reader
  makes its factory directly and asks for no default, and no Stroom code asks for one, but two
  libraries Stroom ships do, and so parse with Woodstox where they parsed with the JDK's own: the
  AWS SDK, reading S3's and STS's XML responses, and POI, through its `XMLHelper`, in the Excel
  export. Woodstox is a mature StAX parser, the one Jackson's XML module and CXF ship with; S3
  and the Excel export are worth a look in a full Stroom run. Keeping the JDK's as the default
  would name its internal classes, which a Java release may move.

**3c as built, 2026-11-29.** `ShapeshifterFormats.REGISTRY` holds XML beside JSON and Parquet, so
an xml template compiles and runs in a pipeline's parser, in stepping, and in the editor's
validate and Run; the engine's fixture harness registers it beside JSON, so 3d's fixtures run in
the corpus. Two tests take an xml project through the parser and through the editor: each record
is a frame placed where it lies in the input, its group 0 being its own bytes (X5), and a
default namespace and an entity in a value read as 3b reads them. The editor still offers no xml
trial on a sample: that is 3f's.

A review of 3c found two things in the reader and one in the engine, fixed with it:
- **A byte that is no UTF-8 inside CDATA or an entity was reported as what Woodstox made of the
  cut**: CDATA ran out lazily, through a path that did not ask for the byte, and an entity lost its
  semicolon. Every fault is now the byte's where it lies in the markup or entity the byte left
  open, and a fault of the document's own before that markup is still its own. An attribute two
  namespaces share a local name is the last wherever it is read, as the value's map has it.
- **A single-byte feed under a native text format was not decoded (X6).** The engine decodes
  UTF-16 and the CJK encodings to UTF-8 before a run, and reads the single-byte ones as they are,
  which a regex is compiled for; JSON's and XML's readers read UTF-8, so a windows-1252 feed was
  refused at its first accented letter, JSON's since 1d. A configuration with a native text
  template now has its single-byte source decoded to UTF-8 first, as UTF-16's is, its patterns
  compiled for UTF-8, and with design 19's accepted trade: a run's offsets count the UTF-8 bytes.

Found, not fixed: **the editor's Run of a large text stream cuts a native document short.** A
stream's sample is its first 80,000 bytes, as the preview reads text, so one root element holding
a feed's events is cut mid-element and the run's last word is a FATAL "Unexpected EOF", JSON's as
XML's, where the sample page already says the sample is cut. Reading such a stream whole, as a
Parquet record is, would read and trace up to 256 MiB in the editor; how a large native stream is
previewed is a decision of its own.

**3d as built, 2026-11-29.** Four fixtures, each configuration written by a script from its
original or by hand, and each golden checked by hand where it is new:

- **`xml_to_json_native`**, over `xml_to_json`'s input and against its golden, byte for byte. The
  record template lists the fields a record may have, as `json_to_xml_native` does, and writes
  each that is present in the list's order, a comma from a variable before all but the first
  written; the original takes any name in document order, which a native template, reading its
  fields by name, does not; a nested element is a map, which a `record` mode walks with `for-each`
  and its key, recursing into what is a map itself. Whether a value is a map is `exists(keys(v))`:
  the language has no test of a value's kind, and `keys` of what is no map is nothing.
- **`win_sec_xml_native`**, over `win_sec_xml`'s input and against its golden, byte for byte:
  62 templates are 7. Its 55 regex extractors are the event template's captures from `System`
  (`get` through `Provider` to `@Name`, and so on) and a `record` mode whose one template puts
  each `Data`'s `@Name` and `#text` into a map the event declares, from which each scalar the
  original's 32 KB body reads is set where the event has it. The body is the original's, its first
  instruction excepted.
- **`xml_in_json_string_native`**, over `xml_in_json_string`'s input, its JSON string sent to an
  `xml` mode where 1e left it to the byte path. *Not against the original's golden*: the second
  payload's `a & b.txt` holds a bare `&`, which is no XML. The byte path read it; the reader
  refuses it at the byte after the `&`, under `ignore_errors`, which the original runs without, and
  the next record is read, so its
  golden is the original's with that record's fields gone. The fixture was written as XML that
  is not, which is what phase 3 is for.
- **`xml_markup_in_values`**, the phase's reason: CDATA, a comment and character and predefined
  entities inside the values, a namespace prefix beside a default namespace of another URI, so
  that a name is its local name across both (X7), a single-quoted attribute, and an entry commented out, which a regex over the text would find and a reader
  passes over.

`TestNativeFixtures` holds the twins' inputs and goldens to their originals', and pins what each
says: nothing, but for `xml_in_json_string_native`'s one error, its place and Woodstox's words.
A review found the comma `xml_to_json_native` first wrote before every field but `name`, the
namespace the prefix and the default shared, and template ids two fixtures shared with others;
each new fixture's ids are now its own.

**3e as built, 2026-12-04.** `EngineBenchmark` gains `xml_native`, a standing row: 3d's
`win_sec_xml_native` over `win_sec_xml`'s input repeated to the target, compiled with the XML
reader registered, beside `win_sec_xml`, its regex twin. `XmlParseBenchmark` gains
`shapeshifterNativeBytes` and `shapeshifterNativeString` over design 13's corpus, through
`xml-parse-native.project.json`: each `record` a record, its `data` children a list a body walks
with `for-each` and `get`, writing the template configuration's events. `XmlParseParityTest` holds
the two new rows to Xerces's events, as it holds the other six, and they were the same on their
first run.

**No base point.** Phase 3 changed nothing the engine runs: `Level`, `Body` and `Run` are as phase
2 left them at `2a4f74a5b7`, and the one engine change, 3c's in `Compiler.compile`, is a loop over
the templates once per compile. A full suite at the base and the head could show the run rows
nothing but noise, so the cheap check stood in for it, and the quiet box went to the rows that
are new. Both readings are on one build, `dfaf9980e0` with this step's benchmark changes, the box
four minutes after a reboot, its load under 0.7, JMH on cpus 4–15
(`benchmarks/2026-12-04-1055-dfaf9980e0-3e-engine.json`, `…-1059-…-3e-xmlparse.json`).

**On the feed: the native reader does `win_sec_xml`'s job 4.2 times as fast.** `xml_native` reads
467 ± 10 ops/s, about 117 MiB/s of Windows security events, against `win_sec_xml`'s 111 ± 3: one
reading of each event in place of 55 regexes over its lines. `json_native`, run beside them as the
box's check, reads 1554 ± 21 against 1f's 1522 ± 45.

**On design 13's corpus: half the template configuration's speed.** At 100k records the native
rows take 232 ± 6 ms from bytes and 232 ± 4 from a string, against the template configuration's
121 ± 23 and 116 ± 8, Xerces's 124 ± 15 and Woodstox's own 59 ± 7; the incumbents read as they
did on 2026-09-17 (`2026-09-17-0809-5aba21c683-xmlparse.json`), within their intervals at every
size. Split by a probe, best of twelve at 100k: the reader's walk alone, each record its slice,
65 ms, a tenth over Woodstox's; building each record's `data`, a list of a map per element, 58
more; the body, a `for-each` and two `get`s per element and 600,000 element writes, 100 more. The
corpus is the case the template configuration was built for, small records of attributes it
captures as slices; the cost the native rows pay is §2's value model, a map made for each element
and read again by a generic body, not the reader. That is §10's "A record's maps reused" and the
interned member name the reader does not yet keep (`@` and a name made for every attribute read),
and it is §6's to weigh: the feed is where the native reader wins, and the corpus where it does
not.

**At 1M records the native rows measured nothing.** The corpus is 293 MB there, over the 256 MiB a
native root holds whole until phase 5 streams, and each run was refused with its FATAL, which the
rows' 108 ± 205 and 216 ± 262 ms timed. Those two rows are taken out of the filed results, which
hold 22 of the run's 24, so that nothing that reads them takes a refusal for a parse. The native
rows of both parse benchmarks now fail where the run says anything, and at 1M the XML ones fail
every run until phase 5; JSON's 1M corpus is 151 MB and its 1f readings stand.

A review found three more things, fixed with it. `EngineBenchmark`'s native rows, `xml_native`'s
behind the 4.2 among them, are run once at setup, outside the measured code, and refused there if
the run says anything: `win_sec_xml_native` runs under `ignore_errors`, so a record a reader could
not read would be dropped in silence and the row read faster. From 3b, a route ending `#text` built
its element's whole value to read one member of it, every map beneath it with it; it now reads the
element's own text and skips its children unbuilt, as a record's `#text` field does. From 3a, the
model took an xml route that goes on past an attribute or `#text`, which are text and hold no
members, and the reader then matched nothing in silence; such a route is refused when the model is
read, where `[*]` and `[0]`, which over one value are that value, may still follow.

**3f as built, 2026-12-04.** Xml is a kind like json and parquet in the editor: the match
editor's picker offers it between parquet and record, the match line after parquet, and both
edit it as they edit the others, the line its route and the reader's form its route and fields,
its crumbs and placeholders starting "each root element". The routes it takes are the model's to
say, as 2f made them: a prefixed name and a step past an attribute or `#text` are refused in the
form and on the line with the model's words. The form's description says what an xml route
reaches, and the line's question says "an xml".

**And it is tried on a sample**, where parquet is not: which kinds a sample tries is now
`SampleTrial.tries`, one fact the sample page and the reader form's note both read, a pattern's
kinds, a delimiter and the readers of text, so a sample tries json and xml and not parquet, a
record or a kind with no pattern. An xml trial marks each record where it lies, its group 0
being its own bytes (X5), and a sample that is no XML past a point says why under it, the records
before the fault marked and the place it stopped tried. The stories' answers to the trial are the
server's own, made by the resource's `preview` over the stories' samples.

Five stories replace 3a's "shown but not offered": the form, with a prefixed route and one past an
attribute refused and then a route taken; the picker, where xml arrives blank and its fields' note
gives the trial's reason; the line, where it is chosen and asked about; and a trial over a sample,
and over one that is no XML.

A review found a field's name the prompt took and the model refused: `ev:Name`, added to an xml
match, threw past the prompt, which never closed. The prompt now asks the model first,
`Routes.fieldRefusal`, and refuses such a name with the model's words, as it refuses one already
taken; a sixth story, which failed before, adds one. The field help says what an xml field is,
and the form's help and description that `#text` is the text beside an element's children or
attributes, where an element of text alone is reached by its name. The picker's guard for a kind
it does not offer, which only xml ever was, is gone, every kind being offered. **Phase 3 is
done.**

## 10. Possible future work

None of it is planned, and nothing in phases 0–5 waits for it. Each has a reading that would bring
it back, taken from a reader that exists.

| What | What it would save | What it would cost | What would bring it back |
|---|---|---|---|
| **Structured slices**: a map or list over the record's bytes, a member decoded when it is asked for and kept | time and memory on a named member that is large and little used | an implementation for each format and kind, read-only rules, and the next row | phase 1's or 2's profile showing decode of members nothing read |
| **The collections opened** to other implementations, as interfaces or as abstract classes | nothing itself: slices need it | a type test at every reference, on every configuration. Against an interface it is the slower one (design 37 §7); against an abstract class it should be near a final class's, and is not measured | slices, and only with the type tests and the suite's rows read for both shapes first |
| **The deeper projection**: the demand followed through `get` with a literal key and into the `record` modes beneath a field | reading the parts of a named member that are not wanted | a walk over the whole mode graph, and a tree of names for every reader to honour | a record whose named members are wide and whose templates use little of them — Parquet's nested columns are the likely first *Superseded by design 51 §6.7 (M15; §11.3 step 3f, 2026-12-09): a reader is told the paths read, followed through `get` and a dispatch the compiler can follow.* |
| **Taking a reader's collection rather than copying it** when a capture stores it whole (`VarRegistry.adopt` is the move) | one deep copy for each captured structure | the proof that nothing else reads the group afterwards | the copy showing in a profile |
| **A record's maps reused** for the next record | allocation | knowing that nothing kept them, which storing by copy already makes nearly true | allocation showing in a profile |

*Superseded by design 50 S8 and §16 (2026-12-05): streaming was built as design 50's phase 3.*

Streaming is not here. It stays phase 5, owed by ruling 5.
