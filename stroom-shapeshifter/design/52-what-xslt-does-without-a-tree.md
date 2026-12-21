# Design 52 — What XSLT does, without a tree: the idioms, how Shapeshifter spells each, and what it costs

Status (design 57, 2026-12-20): built and current; it amends design 51 (F3: group 0 is the record
however built, its text `image()`; §7.3: a template's own parameters are refused in its conditions;
§9: an encoding on a reader's call over text is refused). Built 2026-12-16 and 17: F1 to F4 (§7.3 to
§7.5), G1a to G1e (`copy` and `on_no_match`, §10.7 to §10.11), G2 (`find`, §11), G3a and G3b
(`children`, §12.5, §12.6). Not built: X3, a union of paths, ruled "not yet" (§8); X6, the cost
measurement, waits for the owner's word. §9's "X1 and X2 are not built" was so on 2026-12-16 and is
overtaken by §10 and §11. A bare X2 or X3 in §5, §7, §10 and §12 is design 42's ruling of that id
(42/X2, an element as a map; 42/X3, what a route means), not this design's §8. Design 14 remains the
matrix for input read as bytes (§2.4).

*Proposed 2026-12-16, from the owner's question after design 51 step 5e: adding native readers
brought matches and conditions with them, and with them the worry that Shapeshifter is becoming
XSLT. That is probably inevitable; if it is, Shapeshifter must reach what XSLT reaches by some
means, without axes for siblings, parents and ancestors, by keeping ancestors' values in
variables and capturing children's in their parent's template, and the cost of building no
document must be counted. Union matches, XSLT's `|`, are to be decided here. The bar, ruled the
same day: **Shapeshifter can replace the XSLT step everywhere**, for text and binary input as
well as native. X1, X2, X3, X5 and X6 were ruled the same day, each as proposed (§8); X4 waited
on S17's test, which shows the walk can be written (§7.5). Nothing was built when this was
written; see the status line above.*

*This note is the analysis. The check of the `native_parsers` branch against design 51's rulings
comes after it, so that it checks against whatever this note changes.*

---

## 1. The question

A Stroom pipeline today is a parser and then XSLT: data splitter, XML parser or JSON parser into
XML, and XSLT over that XML into `event-logging`, an index's fields or a statistic. Shapeshifter
was a parser. Once it reads JSON, XML and Parquet itself and writes the output directly, it is
the whole step, and every idiom the XSLT step uses must have a spelling in Shapeshifter, or the
author keeps the XSLT and Shapeshifter is only a faster parser.

Design 51 §6.6 answers the question in a table: context lives in variables; an ancestor is a
variable in scope, an earlier sibling a variable kept, a later one a second read, a descendant in
the picked record. That is an assertion. This note tests it against two things: the XSLT Stroom
authors actually write (§2), and the published theory of what XSLT can do without a tree (§3).

## 2. What Stroom's XSLT uses

Every stylesheet on this machine that Stroom content or Stroom's own tests ship, deduplicated by
content: **91**, 52 from `gchq/stroom-content` and 39 from `stroom-core`, `stroom-pipeline` and
`stroom-app` test resources. The harvest is a script over each stylesheet's elements and over the
XPath in its `match`, `select`, `test` and value templates.

### 2.1 Instructions

| Instruction | Uses | Files |
|---|---:|---:|
| `value-of` | 411 | 67 |
| `template` | 330 | 90 |
| `attribute` | 239 | 43 |
| `variable` | 167 | 33 |
| `apply-templates` | 164 | 87 |
| `if` | 55 | 32 |
| `choose`/`when` | 14/47 | 11 |
| **`copy-of`** | 32 | **26** |
| `call-template` / `with-param` / `param` | 19/21/18 | 14/4/5 |
| `for-each` | 16 | 13 |
| `element` | 15 | 6 |
| `copy` | 7 | 3 |
| `for-each-group` | 1 | 1 |
| `sort`, `key`, `iterate`, `fork`, `accumulator`, `result-document` | 0 | 0 |

### 2.2 XPath

| Feature | Uses | Files |
|---|---:|---:|
| A predicate, any | 422 | 67 |
| of which `[@name='X']`, `[@Name='X']` | 270 | — |
| of which `[@key='X']`, `[@j:key eq 'X']` (JSON as XML) | 70 | — |
| of which a place, `[3]` | 34 | 6 |
| A route of more than one step in a `match` | 58 | 27 |
| A predicate in a `match` | 53 | 20 |
| An absolute route, `/Events` | 21 | 21 |
| `stroom:lookup`, `stroom:bitmap-lookup` | 33 | 11 |
| Other `stroom:` functions (`format-date`, `feed-name`, `feed-attribute`, `numeric-ip`, …) | 117 | 45 |
| `//`, descendant | 16 | 7 |
| A union match, `a \| b` | 5 | 5 |
| `..` or `parent::` | 3 | 3 |
| `count()` | 3 | 2 |
| `ancestor::` | 2 | 1 |
| `position()` | 2 | 1 |
| `key()`, `current-group()` | 3, 2 | 1 |
| `preceding-sibling::`, `following-sibling::`, `preceding::`, `following::` | **0** | **0** |
| `last()`, `sum()`, `distinct-values()` | 0 | 0 |

### 2.3 What that says

- **No sibling axis anywhere.** The axes the owner chose not to add are the axes Stroom's
  authors do not use. The ancestor and parent axes appear in three files, two of them for a
  name or a depth.
- **The dominant idiom is a child picked by its name attribute**: `data[@name='X']/@value` and
  its JSON-as-XML twin `[@key='X']`, 340 of 422 predicates, in most files that transform at all.
  It exists because the data splitter and the JSON parser emit generic `data` and `string`
  elements. Where Shapeshifter reads the text or the JSON itself, the author has captures and
  members by name and the idiom disappears. Where the input *is* XML in that generic shape, the
  idiom stays (S4).
- **`copy-of` is in 26 files of 91.** It copies a node, usually the record itself or a child of
  it, into the output as it stands. Over bytes Shapeshifter does it by writing the matched bytes
  again (design 14, `computed_names`); over a native reader's record, and into Stroom's event
  sink, it has no way to (G1).
- **The identity transform with an override**, `match="node() | @*"` with `xsl:copy` and one
  template for the element to change, is in 2 files and is how Stroom decorates events with
  reference data. Over bytes it is a catch-all template writing its match again beside the one
  that rewrites; over a native reader it cannot be spelt (G1).
- **Lookups and Stroom's functions are everywhere**, and Shapeshifter already registers them
  (`LookupFunction`, `FormatDateFunction`, `NumericIpFunction`, `FeedNameFunction`, …).

The corpus is content-pack samples and test translations. It is small, and it shows what is
common, not what is hard. §3 supplies what is hard.

### 2.4 What design 14 already proved

Design 14 drew an XSLT coverage matrix in August 2026, and the `xmlbench` catalogue (design 13)
proves its rows: each case an input, a stylesheet and a Shapeshifter configuration, run live
against Saxon and judged byte for byte, with gaps kept as `WALLS` that fail the day a
configuration appears. Sixteen cases pass, among them `sort`, `keys_grouping`, `keys_lookup`,
`adjacent_groups`, `aggregate`, `modes` and `computed_names`; `dual_output`
(`result-document`) is the one wall.

Every one of those configurations reads the XML **as bytes**, with regex templates: they were
written before the native readers. So design 14 answers this note's question for the byte model,
and the question that is new is the one the owner raised: what the native readers' records at a
path (design 51 M2), and the context they leave in variables (§6.6), can and cannot do. This note
re-asks design 14's rows on that model and adds the corpus's.

## 3. What XSLT itself can do without a tree

XSLT 3.0 streaming is XSLT with no tree, specified and implemented (Saxon-EE). Its rules are the
nearest thing to a proof of what a forward-only reader can and cannot do, and every one of them
has a counterpart here:

| XSLT 3 streaming | What it allows | Shapeshifter |
|---|---|---|
| **Climbing**: `ancestor::`, `..` | the open elements' names and attributes, never their children | a capture or variable set above, in scope below; a parameter passed down |
| **Accumulators** | a value updated as each node passes, read later | a variable, list or map written as records pass (design 35: a descendant shares its ancestor's variable) |
| **`xsl:iterate`** | a loop over the stream carrying parameters from one item to the next | dispatch with a variable the templates update |
| **`copy-of()`, `snapshot()`** | one node taken whole, then read freely | the picked record, built of what is read of it (§6.7, M15) |
| **`xsl:fork`** | two passes over one input at once | two dispatches; the second reads the source again (M4) |
| **`group-adjacent`, `group-starting-with`** | grouping of consecutive items | over text, the byte pattern itself; over records, a variable holding the open group |
| **Not streamable**: `following-sibling::`, `preceding::`, `last()` of the stream, `sort` of the stream, `group-by` of the stream | — | hold it, or read twice |
| **`xsl:mode on-no-match="shallow-copy"`** | whatever no template matches is copied through, in document order | **nothing** (G1) |

The last row is the only one with no counterpart. Everything else XSLT 3 streams, Shapeshifter
reaches; everything it refuses to stream, Shapeshifter reaches at the same cost, holding or
reading twice, and says so (design 51 §5.3, M15).

## 4. The scenarios

Each is an idiom, where it is seen (the corpus, §2, or the theory, §3), its spelling here and what
having no tree costs. *Has* means a configuration can be written today; *verbose* that it can, at
a price in authoring; *gap* that it cannot. Every row is to be proved by a test (§7).

| # | Idiom | Seen | XSLT 3 streams it | Shapeshifter | Cost of no tree | Verdict |
|---|---|---|---|---|---|---|
| S1 | An ancestor's value on each record: a header's field stamped on every event | theory; the feed functions in 45 files | yes, climbing | a capture or variable in the ancestor's template, in scope below | none | has |
| S2 | The depth, `count(ancestor::*)` | 1 file | yes | a parameter incremented at each nested dispatch | none | has, since F1's fix (§7.3) |
| S3 | The parent's name, `../name()` | 1 file | yes | the dispatching template knows its route; pass it down | none | has, since F1's fix (§7.3) |
| S4 | A child by its name attribute, `data[@name='X']/@value` | **67 files, 340 uses** | only after `copy-of` | `get(find(data, "@name", "X"), "@value")`, one reference (G2, §11) | the picked record, which is small; only `data/@name` and `data/@value` built | has, since G2 (§11) |
| S5 | A child's value in the parent's start tag: read ahead | theory; `attribute` is in 43 files, though how many read ahead is not counted | only after `copy-of` | the parent picked whole, then `get` | the parent's size | has |
| S6 | A child by place, `data[3]` | 6 files | after `copy-of` | `get` by place on the list, 1-based | the parent's size | has |
| S7 | An earlier sibling: deltas, a running state, sessions | theory | yes, `iterate` | a variable written as each record passes | what is kept | has |
| S8 | A later sibling: is the next line a continuation? | theory; multi-line logs are common in Stroom | **no** | over text, the byte pattern (a record runs to the next line that starts one); over records, hold the previous one and emit it when the next is seen, or read twice | one record held, or a second read | has |
| S9 | A record by key from anywhere in the document, `key()` | theory | no | a first dispatch fills a map, a second reads it (M4) | the map; a second read | has |
| S10 | Reference data, `stroom:lookup` | 11 files | — | the `lookup` function | as XSLT | has |
| S11 | Grouping by a key, `for-each-group group-by` | 1 file | no | `for-each-group` over a list the author built | the list | has |
| S12 | Grouping adjacent or by a start | theory | yes | over text, the pattern; over records, a variable holding the open group, written by a named template | the open group | has, verbose (§7.5) |
| S13 | Sorting | 0 files | no | `for-each` with `sort` over a list | the list | has |
| S14 | A count or a total known before the items: `last()`, a trailer | 1 file | no | within a picked record, `size`, `last`; over the stream, read twice | a second read | has |
| S15 | **A node copied to the output as it stands**, `copy-of select="."` | **26 files** | yes | over bytes, the match written again (design 14, proven); over a record, its image at document level to the byte sink only; never inside an `element`, never to the event sink | over bytes none; to Stroom's event sink a second parse (design 20 S7) | **has since G1b** (§10.8): `copy`; a gap on the native path until then |
| S16 | **The identity transform with an override**: decoration | 2 files; Stroom's decoration pipelines | yes, `on-no-match="shallow-copy"` | over bytes, a catch-all template writing its match again; over a native reader, a node no template picks is passed over, not written | over bytes, regex over XML instead of a parser (design 42's reason for the XML reader) | **has since G1c** (§10.9): `on_no_match: "copy"`; a gap on the native path until then |
| S17 | A template for any element, by its name: `match="*"`, `name()`, `local-name()` | 3 files; `name()` 35 uses | yes | pick the root, `for-each` over `keys`; a route has no wildcard member | the root built whole; `children` in the order they came, kept only for a pick that asks (§12) | has (§7.5); in order where names interleave since G3 (§12) |
| S18 | A union match, `a \| b` | 5 files, 4 of them `@* \| node()` for the identity | yes | two templates calling one named template, which reads the record handed on with `get` | authoring | verbose (G4, §7.5) |
| S19 | A result built in a variable and walked again: `$json//…`, `json-to-xml` | 2 files | yes | a reader called as a function on a value (design 51 §5), or a map dispatched | the value | has (§7.5) |
| S20 | The string and date functions: `replace`, `tokenize`, `substring-*`, `translate`, `format-date`, `numeric-ip`, `hash` | most files | — | the body's instructions and registered functions; `hash` to verify | — | has (§7.5); `numeric-ip` and `hash` not cased |

## 5. The gaps

### G1 — Copying through

Two idioms and one cause on the native path: a node no template picks is passed over unbuilt
(design 51 §6.2), and a picked record can be written as it stands only as text. Over bytes both
work today, because the bytes *are* the copy: design 14 proved `copy-of` that way, and the
identity is a catch-all template writing its match again. What the byte model cannot offer is
what the XML reader was added for: entities, CDATA, comments, namespaces and well-formedness
handled by a parser, not by regex.

- **S15, a node copied whole.** The XML reader already has the node's image, group 0, the
  canonical form design 22 fixed, and written at document level to the byte sink it is markup.
  But the event sink, which is how Stroom takes Shapeshifter's output, refuses markup as text,
  and inside an `element` text is content and is escaped. What is missing is an instruction that
  writes a node as structure, the same to either sink and at any depth. For JSON and Parquet
  records the same instruction would write the value as the output format writes a map or list.
- **S16, everything copied but one element changed.** This is XSLT 3's
  `on-no-match="shallow-copy"`: a mode that writes every node no template matches, in document
  order, and descends into it. In a forward reader it is the cheapest thing there is, events in
  and events out; it costs nothing held. What it needs is a reader that hands the engine the
  events of the nodes it passes over, which design 51 §6.2 chose not to do for matching, and an
  output that takes them in order.

Decoration is a standard stage of Stroom's event pipelines, after translation, so without G1 the
bar of §1 is not met.

### G2 — A child picked by its name attribute

S4 is written today as a mode over the children that puts each into a map keyed by its name
attribute, then `get`. It works, it is what `win_sec_xml_native` does, and it costs a template, a
mode, a declaration and a dispatch per record for what XPath says in one step. Design 51 §6.4
left the door open: whether *any* element of a list satisfies a test was "the body's, or a pure
`any` and `every` condition, ruled on its own should it prove common". It is common: 340 uses.

The narrowest answer is a pure accessor beside `get`: the first element of a list whose member
has a value, `find(list, "@name", "X")`. It is a reference, not a predicate in the route, so the
line of design 51 §6.4 holds, and the compiler still sees which members are read (M15).

### G3 — Order between differently named siblings

*Built (§12): `children`, in the order they came where a pick asks for it.*

X2 makes an element a map: each child a member by its name, a list where the name repeats. `<a/>
<b/><a/>` becomes `{a: [..,..], b: ..}`, and that `b` came between the two `a`s is lost. Nothing
that extracts values cares. A name-agnostic walk (S17) and a copy (G1) do. If G1 writes the image
or the passed-over events, S17's walk is the only case left, and it is rare in the corpus.

### G4 — Union matches

Of five union matches, four are the identity's `@* | node()`, which G1 replaces. One is real:
`string | string[@key='stringValue']`, in one mode. The case for `|` is weaker than it looked, but
the cost of a native one is also small: the reader already walks every route a mode's templates
name at once (`Routes`, design 51 step 4b2), so a template with a list of paths is a template
whose routes are several. The questions it raises:

- Do the branches share one `conditions`, or does each have its own? XSLT's `a | b[@x]` gives
  each its own predicate. Under §6.3 `conditions` are beside the pattern, so one set over a list
  of paths is the natural reading, and a branch that needs its own is a second template.
- What is the record when the branches pick different shapes? It is whichever was picked; the
  body reads it by `get`, and a member the other shape lacks is absent, as any absent member is.
- Priority: XSLT splits `a | b` into two template rules of their own priorities. Shapeshifter
  tries templates in list order, so one template with two paths has one place in that order.

## 6. The cost of building no tree

Stroom's XSLT step is Saxon's `TransformerHandler`: the input is built into a tree, then
transformed. No standard pipeline puts a `SplitFilter` before it, so the tree is the whole
stream. What that buys is S8, S9, S11, S13 and S14 at no extra authoring; what it costs is
memory in proportion to the input, and a parse into the tree on top of the parse of the input.

Shapeshifter holds, by the same scenarios:

| Held | When | Bounded by |
|---|---|---|
| the reader's open nodes | always | the nesting depth |
| the picked record | every native template | the record's size, and only the paths read (M15) |
| a variable, list or map | S7, S9, S11, S12, S13 | what the author keeps; the editor says where (design 51 step 5d) |
| nothing, the source read again | S8, S9, S14 over the stream | a second read's time |

The claim to measure is that for the common scenarios Shapeshifter holds a record where XSLT
holds the stream, and for the rest holds what the author keeps, never more than the tree. The
measure is a pair per scenario, the Stroom pipeline (parser, then XSLT) against Shapeshifter
alone, on the same input and producing the same output: time, and peak heap, at sizes that
double. That is a benchmark, and runs only when the owner says.

## 7. Proving it

For each scenario a case in the `xmlbench` catalogue (§2.4), which already does what is needed:
an input, the stylesheet a Stroom author would write, the Shapeshifter configuration, run live
against the Saxon Stroom ships and judged byte for byte. The configurations read the input with
the **native** XML reader, at a path, not as bytes; that is the model under test. Where the
verdict is *gap*, the case is a wall, the stylesheet with no configuration, so that building G1
or G2 fails the wall until the case is promoted. JSON and text inputs, which Saxon reads only
through a parser, are compared against the Stroom pipeline's XSLT run over that parser's XML.
The scenarios' inputs are small; the catalogue's JMH rows (design 13) are what scales them for
§6.

The configurations are the evidence the owner asked for: each says, in Shapeshifter's own
vocabulary, how the idiom is spelt without an axis. A scenario whose configuration is awkward is
a finding for the editor as much as for the engine.

### 7.1 Built, 2026-12-16: fifteen cases

`TestXsltScenarios`, in `stroom-shapeshifter-xmlbench`, with its cases under
`xmlbench/scenarios/`, written by `tools/xslt-scenarios.py` (each case is edited there and
regenerated, never by hand). Each configuration reads its input with the XML reader at a path; the
input is held whole, so a configuration that reads twice may seek, as Stroom guarantees (design
51 M1). The contract is the SAX events, Saxon's against `SaxEventSink`'s, which is how Stroom
takes either. A third list joins the catalogue's cases and walls: **faults**, whose spelling is
right and whose run is not, each naming a defect, and each failing the day the defect is fixed so
that it is promoted.

| Case | Scenario | Result | How it is spelt |
|---|---|---|---|
| `s01_ancestor_value` | S1 | **passes** | one mode with two routes, `@host` and `record[*]`: the attribute comes before the children, so its template writes a variable the source declares, and every record reads it. Nothing of the root is built; this is climbing, streamed |
| `s04_child_by_name` | S4 | **passes** | `get(find(data, "@name", "X"), "@value")` since G2 (§11); a mode putting each `data`'s `@name` → `@value` in a map, then `get`, until then |
| `s05_read_ahead` | S5 | **passes** | the record is built before its body runs, so the last child is read for the start tag |
| `s06_child_by_place` | S6 | **passes** | `get(get(data, 2), "@value")`: `get` on a list is 1-based, as XPath is |
| `s07_earlier_sibling` | S7 | **passes** | a variable the source declares, written at the end of each record's body |
| `s08_later_sibling` | S8 | **passes** | one record held: each writes the one before it, now that the next is known, and the source writes the last after the dispatch |
| `s09_key_lookup` | S9 | **passes** | the users come after the records; a first dispatch over the reader's events fills a map, a second writes the records. The input is read twice, and refused where it cannot seek |
| `s11_group_by` | S11 | **passes** | users appended to a list, totals put in a map, `for-each-group` at the end; a missing total needs `get`'s `default` of 0, where XPath's `sum` of nothing is 0 |
| `s13_sort` | S13 | **passes** | two lists appended in step; one sorted, the other reached by `index()` |
| `s14_count_first` | S14 | **passes** | a first dispatch counts, a second writes; the count is known before the root's start tag |
| `s02_depth` | S2 | **passes** since F1's fix (§7.3); a fault until then | a parameter one more at each nested dispatch; the top level hands its record, group 0, to the one recursive template, since F3's fix (§7.4); until then it did its own level's work |
| `s03_parent_name` | S3 | **passes** since F1's fix; a fault until then | the parent's name passed down as a parameter, the top level handing its record on as S2's does |
| `s04b_single_child` | S4 | **passes** since F2's fix; a fault until then | S4's spelling over a record with one `data` child |
| `s15_copy_of` | S15 | **passes** since G1b (§10.8); a wall until then | `copy` of group 0 inside a new element |
| `s15b_copy_children` | S15 | **passes** since G1b | records in namespaces: `copy` of an attribute, of children by label inside new elements, and of the record with its comment, processing instruction and prefixed child |
| `s16_identity_override` | S16 | **passes** since G1c (§10.9); a wall until then | the events dispatched with `on_no_match: "copy"`; the `Device` replaced by a template that copies its `IPAddress` and finds its `FileNo` as S4 does |
| `s16b_decorate_namespaced` | S16 | **passes** since G1c | a log in a default and a prefixed namespace, a comment before it, mixed content, a comment and an instruction in its entries, all copied through; an `@id` replaced where its conditions hold and copied as it stood where they do not |

Not yet cased: S10 (`lookup` needs Stroom's reference data, and belongs with the pipeline's
tests). S12 and S17 to S20 are cased in §7.5.

### 7.2 What the cases found

Three defects, each silent: no error, no warning, and output that is wrong. They are what the
owner's unease about the branch was about, found by running what an author would write.

- **F1. `apply-templates`' `with-param` is never bound.** The configuration reads it and
  `ReferenceCheck` checks its references, but `BodyCompiler` compiles arguments for
  `call-template` alone, and a template's `param`, its default with it, is bound only when it is
  called by name. A template reached by dispatch reads every parameter as absent. This is not the
  native readers' doing: it holds for byte templates too. It is the one way to carry an
  ancestor's value down a recursive structure (S2, S3), since a variable a descendant shares is
  one variable, which a recursion overwrites.
- **F2. `[*]` over a dispatched value reaches no single element.** X3's rule, that `[*]` over a
  value that is not a list is that one value, is the XML reader's; `Routes.walk` over a built
  value goes into lists alone. So a template at `[*]`, handed an element's children, takes them
  all where there are two and nothing where there is one, because X2 makes one child the value
  and two a list. `win_sec_xml_native` escapes it by matching the root, `path` with no route,
  which takes a list's elements or the one value; `s04_child_by_name` passes only because each of
  its records has more than one `data`.
- **F3. A record the reader picked cannot be handed on.** Its group 0 is its image, the text, as
  §6.7 says; a record built from a dispatched value has the map as group 0. So a template cannot
  dispatch the record it was given to another mode, and a recursive walk must do the top level's
  work in a template of its own. Dispatching group 0 of a reader's record fails, `value 1 is a
  scalar, not a map`, which at least is said. This one is a question for a ruling rather than a
  bug: what group 0 is should not depend on who built the record. Ruled and built (§7.4).

Two frictions, not defects: declared names are unique across a project, so a recursive template
that needs a variable must be the only template declaring it; and adding to an absent map entry
is absent, so a running total needs `get`'s `default`.

### 7.3 Fixed, 2026-12-16: F1 and F2

**F1.** `CompiledOp.Apply` carries its arguments, compiled as a call's are (`BodyCompiler`'s one
`arguments`, which the call shares now). A template reached by dispatch declares its parameters
on entry beside its declarations, each its default or unset (`Compiler`, `CompiledTemplate.params`),
and `Level.enter` sets those the dispatching apply passes (`Body.bindArguments`). The apply resolves
its arguments in its own scope before its level dispatches, and they are in force while it does:
an apply that passes none, inside one that did, clears them for its own dispatch, so nothing
tunnels to a deeper level, which is XSLT's rule for a parameter that is not a tunnel parameter.
The common case, an apply passing nothing inside one that passed nothing, takes the arm it took
before and pays one more comparison. The document's own `apply-templates` dispatches from `Run`,
not from a body, so `RootPlan` carries its arguments and `Run` dispatches the root level with them
in force, resolved after the document's prologue, in its scope. An argument the template does not
declare is passed over, as XSLT passes it; one that reads nothing leaves the parameter unset, as a
call's does.

**F2.** `TypedValue.Map` carries a mark, `markElement`, which the XML reader sets on every element's
value it builds, a copy keeps and `clear` drops. X2's collapse of a lone child to the one value is
the parent's doing, so the rule lives with the parent: `Routes.walk` reaches a member of a marked map
that is no list, a map or its text alike, by `[*]` or `[0]` as a list of one, which is X3's rule. A
value handed on by itself has no parent, and its own mark says the same. An unmarked map, a JSON
object, is still no list, as the JSON reader holds.

A template's parameters are bound on its entry, once its `conditions` have taken the match, so a
condition reading one would read the caller's: the reference check refuses it, as it refuses the
template's own captures and declarations there, and as an XSLT match pattern cannot read a template's
parameter.

The three faults were promoted. `TestEngineBehaviour` gains a dispatch's parameters passed and
defaulted, and that they do not tunnel; `TestRoutes` a marked element reached as a list of one, an
unmarked map not, and the mark kept by a copy.

**Eight mutants, all caught:** the entry's binding removed (`noBind`); the root's arguments dropped
(`noRootArgs`); a no-argument apply inside one with arguments leaving them in force (`tunnels`,
which survived at first, because the test's inner parameter had another name, and was caught once it
shared the outer's); the records arm always taking the plain path (`recordsArm`); defaults dropped
(`noDefaults`); the XML reader not marking (`noMark`); a copy losing the mark (`noCopyMark`); the walk
not reaching a marked map (`noWalkOne`).

**From the review**, each confirmed and fixed as recommended: `clear` kept the mark, so a map an
author built in a cleared or reused slot was reached as a list of one; the mark sat on the child,
so a lone child of text alone, which X2 makes plain text, was still passed over, and the rule moved
to the parent; parameters read in `conditions` saw the caller's value, and are refused; and the
reference check's message, and `Reads.handedOn`'s note, still said an apply's parameter binds
nothing. `TestCompareSpine` had used a parameter as a name its conditions could read unbound, and
now uses the document's variable.

**Six mutants more, all caught:** `clear` keeping the mark (`clearKeeps`); no parent rule
(`noParentRule`); a value handed on alone ignoring its own mark (`noRootMark`); the child's mark
deciding rather than the parent's (`childNotParent`); parameters admitted in conditions
(`paramsInConditions`); the XML reader not marking, against the scenarios (`noMarkScenario`).

F3 is the next step: it changes what every reader hands a template as group 0, and the editor's
account of what a record is built of, and is a change of its own.

### 7.4 Built, 2026-12-16: F3

**Group 0 is the record, however it was built**: a record the reader picked as much as one a route
reached in a value handed on. Its text, which group 0 was, is `image()`, an engine function.

- **The seam.** `Pick` says `record`, whether a template at it reads group 0, beside `image`,
  whether one reads `image()`. `Records.image()` gives the image, which group 0 no longer carries;
  a level of records sets it on the match as each record fills the groups (`MatchResult.image`), and
  `image()` reads it there, so it is the template's own record's after a nested dispatch returns.
  A byte match's image is its group 0. A record handed on as a value has none.
- **The readers.** A pick that reads its record builds it whole as group 0, and its fields are its
  members (`RecordFields.fill`): XML's element as X2 builds a value, marked as an element's (F2),
  and text alone where it is that; JSON's value; Parquet's row or the struct the route reaches.
  The image is made, or sliced, as before, only where `image()` is read.
- **The compiler.** Reading group 0 in a record template builds every field whole, and a mode
  whose template reads its record is handed values built whole; the editor's note says so once,
  `RECORD`, "it reads its record, group 0", and `IMAGE` is now "it reads its record's text,
  image()". A dispatch of a record template's group 0 hands the record, not the content its body
  runs over, which is its image; `image()` handed on is placed in the input as group 0 was.

No fixture changed: none read a reader's record's group 0. The tests that read the image there now
read `image()`. S02 and S03 hand their record on as XSLT's `apply-templates` does, and pin it.

**Ten mutants, all caught:** XML not building the record, against its tests and against the
scenarios; JSON and Parquet not building it; `image()` read from the frames; the level not setting
the image; a record template's group 0 dispatched as its content; a record template's fields not
built whole; a mode whose template reads its record not handed values whole; `image()` not noted
as read.

**From the review**, each confirmed and fixed as recommended:

- conditions reading only `image()` were decided before the match, against none, so they refused
  every match: `image()` is now a read of the match, as group 0 is;
- a template called from a record template still dispatched group 0 as the content its body runs
  over, the record's text: whether group 0 hands the content or is read itself is now the run's to
  say, by whether a level of records filled the match (`MatchResult.isRecord`), not the compile's
  by the template's own match;
- `image()` in the document read absent, the input being a stream and no match's text: it is
  refused there, the input being group 0;
- a call builds the record whole, as its callee may read it, and the editor now says so beside the
  call; and the shared empty matches refuse an image, which would otherwise leak into every later
  empty match.

**Seven mutants more, all caught:** `image()` not a read of the match; a record's group 0 handed as
content, into records, into bytes, and in the `max_depth` report; `image()` allowed in the
document; a call not noting the record; a shared match taking an image.

### 7.5 Built, 2026-12-16: the rest of the cases

Seven more, written by `tools/xslt-scenarios.py` as the first fifteen are: six pass, S4c since
F4's fix, and one is a fault for the gap it names.

| Case | Scenario | Result | How it is spelt |
|---|---|---|---|
| `s12_group_adjacent` | S12 | **passes** | the open group in two variables the source declares, its level and its messages; a line of another level calls a named template that writes the group and is cleared, and the source calls it once more after the last |
| `s17_any_element` | S17 | **passes** | the record picked whole, group 0 since F3, and walked with `for-each`'s `as_key`: `name()` is the key. No route names a member, so X4's wildcard is not needed |
| `s17b_interleaved` | S17, G3 | **passes** since G3b (§12.6); a fault G3 until then | S17's walk over `<to/><cc/><to/>` with `children`, each a map of one walked by name: the `cc` written between the two `to`s. Until G3b the map held the `to`s together, and the `cc` was written after both; until F4's fix it was not written at all |
| `s17c_handed_on` | S17, G3 | **passes** since G3b (§12.6) | S17b's walk in a mode the message is handed into by `apply-templates select="$0"`: the reader keeps order for a template that reaches one that asks |
| `s17d_walked_items` | S17, G3 | **passes** since G3b (§12.6) | S17b's walk in a `for-each` over the XML reader's events, no template at its pick: items keep their order |
| `s18_union` | S18 | **passes** | a template for `login[*]` and one for `logout[*]`, each calling one named template with the kind; the callee has no labels of its own and reads the record handed on, `get(group 0, "@user")`. The reader delivers the two paths in document order, and the `read` between them is passed over |
| `s19_parse_and_walk` | S19 | **passes** | `call` the XML reader on the field's value, then dispatch its events to a mode whose templates capture `file` and `size`. The two are in either order in the payload |
| `s20_string_functions` | S20 | **passes** | `parse-date` and `format-date`, `tokenize` and `last`, `replace` with a regex, `substring-before` and `-after`, `upper-case`, `translate`, `substring` (1-based from version 5) |
| `s04c_for_each_single` | S4, F4 | **passes** since F4's fix; a fault until then | `for-each` over `each` of a record's `data`, where it has one |
| `s04d_repeated_name` | S4 | **passes** since G2 (§11) | `find` over a record naming `time` twice, against the stylesheet's `data[@name='time'][1]` |

`numeric-ip` and `hash` are Stroom's functions, not Saxon's, and are not cased here; they go with
S10 in the pipeline's tests.

**What the cases found.** One defect, silent as F1 to F3 were:

- **F4. `for-each` walks nothing over a lone value.** X2 makes one child the value and two a
  list, as F2 found for `[*]`; `Body.items` walks a list, a set or a map, and anything else is
  no entries. So `for-each` over a repeated child writes every one of them where there are two
  and nothing where there is one, with no message. XPath's `for-each select="data"` writes the
  one. The fix is F2's: a value that is not a collection is walked as one entry, an absent one as
  none. It also decides S17b's walk, whose inner `for-each` is over each member's value.

  The fix showed the defect was deeper. A lone element is a map, and a walk over a map takes its
  members, which is what S17 needs from a record: so `for-each` over a lone `data` walked its
  `@name` and `@value`. The value cannot say which walk is meant, so the configuration does.
  **Ruled 2026-12-16 and built: an accessor, `each`**, pure, beside `get`: a list is itself,
  nothing is nothing, and any other value, a map among them, is a list of one. It applies X3's
  `[*]` rule to a reference, as F2 applied it to a route. `for-each` over `each(data)` walks one
  `data` or many; `for-each` over a record walks its members. A declared list, map or scalar may
  be read with it; a set is refused, having no one value. A value a `for-each` walks bare that is
  no collection is walked once, as XPath walks one item. The engine's tests are
  `TestSequenceIteration`'s `each` cases; two mutants, a lone value walked no times and a map
  read as its members, are caught.

Three frictions, not defects, each a finding for the editor:

- `string-join` joins the references it is given, not a list's entries: XPath's
  `string-join(current-group()/msg, ' ')` is a `for-each` writing a separator where the entry is
  not the first (S12).
- A comparison of two kinds is false, `ne` included (design 17 §8), so `position()` against a
  text reference, `ne(position(), "1")`, is false on every entry; `is-first`, or a number
  literal, is what works. Both kinds are known at compile time here, and the compiler could say
  so rather than run a condition that is always false.
- A named template reaches its caller's record only as group 0: its labels are its own match's,
  and it has none, so `@user` is `get(group 0, "@user")` (S18).

X4 is answered: S17's walk is written with `for-each` and `as_key`, so a route needs no wildcard
member.

## 8. Rulings, 2026-12-16

X1, X2, X3, X5 and X6 as proposed. X4 waited on S17's test, which answered it: no (§7.5).

The cases' findings (§7.2), ruled the same day, each as proposed: F1 and F2 are fixed now, their
fault cases the regression tests; and F3, **group 0 is the record however it was built**, a
record the reader picked as much as one built from a dispatched value, its text read by an
accessor of its own. Then the scenarios not yet cased, then the review of the branch.

| # | Question | Ruling |
|---|---|---|
| X1 | Is copying through (G1) part of Shapeshifter? | **Yes.** A `copy` instruction that writes a node as it stands, and a mode setting that copies through what no template picks, in document order, as XSLT 3's `on-no-match="shallow-copy"`. Without them decoration over the XML reader stays XSLT, or goes back to regex over the bytes. |
| X2 | Is a child picked by a member's value (G2) an accessor? | **Yes**, `find`, pure, beside `get`; not a predicate in the route. |
| X3 | Does a template take a union of paths (G4)? | **Not yet.** One real use in 91 files; the identity's four go with X1. Revisit if the scenario tests or the DS3 migration show more. |
| X4 | Does a route get a wildcard member (S17)? | **No**, unless S17's test shows the `keys` walk cannot be written. |
| X5 | Are the scenarios proved against Saxon's output? | **Yes**, one engine test each (§7), gaps disabled and named. |
| X6 | Is the cost measured? | **Yes, later**, a pair per scenario (§6), when the owner asks for the run. |
| F4 | How does a walk say *one or many*, where a lone child is the value and two a list (§7.5)? | **An accessor, `each`**: a list is itself, any other value a list of one. Built. |

## 9. The branch checked against design 51, 2026-12-16

The check this note promised (its preface): every ruling of design 51, M1 to M25, read against the
code of `native_parsers`, phase by phase, and this note's own rulings with them. **Every one
conforms**, or deviates where §11 of design 51 licenses it (`spillLimit` kept as Stroom's copy
limit; no UTF-32; checkpoints every 256 KiB; conditions refused on the document and on a named
template; a template's own parameters refused in its conditions, §7.3). Nothing of what design 51
removed survives: no guards, no `where`, no `Spill`, no `read` instruction, no `named` or
`record` match. X1 and X2 are not built, as ruled, and nothing of either is half built.

What it found, each put right the same day, as ruled:

- two comments that said what was no longer so: `Template`'s `mode`, null being a partition of
  its own that a dispatch with no mode offers, not a candidate in every dispatch; and
  `Kind.EVENTS`, written before readers were functions;
- the call card's help named the formats a body's call may read with, and no function, though step
  5c offers both: it names both now, as far as the server has told them;
- `each` was read and spelt by the editor and suggested nowhere: the `for-each` card's help says
  it, where a child may be one or many;
- **an `encoding` on a reader's call over text.** M24 says the call's encoding is what the bytes
  are in; over text, characters already, the text's UTF-8 is read as that encoding and garbled,
  said nowhere. **Ruled the same day: refused where the compile can see it is text**, a literal,
  text joined to anything, or a record's field, which its reader decoded. The run does not refuse
  it, and cannot: the engine holds text as its UTF-8 bytes, and `decode` hands its bytes on the
  same way, so a base64 payload decoded and read in UTF-16 (M24's own case) and a word read in
  UTF-16 are one kind of value. `TestRun` pins the decoded case read as the call says;
  `TestReaderCalls` the three refusals, each with a mutant caught.

## 10. G1, designed: `copy`, and copying through what no template picks

*Proposed 2026-12-16, for X1, and ruled the same day (§10.6): C1 to C3 as proposed, and C4 not
as proposed: JSON is copied now, in the `json-to-xml` form, and C5 in Stroom's namespace, as its
`JSONParser` writes it. Built 2026-12-16 and 2026-12-17, G1a to G1e (§10.7 to §10.11).*

### 10.1 What is there to build on

- **The output** (`OutputSink`) writes text, and structure through `startElement`, `namespace`,
  `startAttribute` and their ends. It has no comment and no processing instruction. The byte
  sink writes text at document level as it is, so a record's image there is markup; the event
  sink refuses text outside an element, since markup as text has no event (design 20 S7).
- **A built record is lossy** (X2): children by local name, so the order between differently
  named ones is gone (G3); text runs joined into `#text`, so mixed content is gone; comments
  and processing instructions dropped; CDATA merged into text; namespaces and prefixes gone, and
  an attribute in another namespace overwrites one of the same local name. A copy written from
  the map would not be the node as it stands.
- **Passing over** is the XML reader's own loop: StAX events between and around the picked
  records, and every element on no route (`pass`, `skipElement`), are pulled and discarded.
  `Records` answers a pick, the end or an unreadable record, and has no way to say anything else.
- **A mode is only a name.** What a dispatch does is said on the `apply-templates` that makes it,
  `dispatch` and `ignore_errors` among it.
- **No JSON output exists.** The sinks write XML or text. Stroom's own JSON parser
  (`stroom.pipeline.xml.converter.json.JSONParser`) writes JSON as XML: `map`, `array`, `string`,
  `number`, `boolean` and `null`, each member's name in a `key` attribute, a number as the text it
  was written in, in the namespace `http://www.w3.org/2013/XSL/json`, XSLT 3.0's draft one. XPath
  3.1's `json-to-xml` writes the same elements in `http://www.w3.org/2005/xpath-functions`.

### 10.2 `copy`

```json
{"copy": {"select": {"parts": [{"capture": {"group": 0}}]}}}
{"copy": {"select": {"parts": [{"capture": {"label": "IPAddress"}}]}}}
```

`copy` writes a node of the template's record as it stands, as structure: the same to the byte
sink and the event sink, at document level or inside an `element`. `select` is the record, group
0, or a member of it by its label, which copies every child of that name in document order, as
`copy-of select="IPAddress"` does.

**What it writes from.** Not the built map, which has lost the order, the mixed content and the
namespaces (§10.1), and not the image parsed again, which is a second parse for every copy. A pick
whose template copies is read **as events**: the reader keeps the record's StAX events as it reads
it, a compact list of starts with their namespaces and attributes, text, CDATA, comments,
processing instructions and ends, and the copy replays them through the sink. It is held as the
image is, for the record's life, and only where a template copies (M15's rule: the compile marks
the pick, as it marks `record` and `image`, and the editor says why it is held).

**What it refuses**, at compile:

- a `select` that is not the template's record or a label of it: a value built or handed on has
  only the lossy map, and a copy of it would not be the node as it stood;
- a record a Parquet reader built, or a byte match: a Parquet row has no form as it stands, and
  over bytes the match written again already is the copy (design 14);
- a `copy` inside an `attribute`, whose value is text.

**A JSON record** (C4, ruled) is copied as Stroom's JSON parser writes JSON (§10.1): the record's
tokens kept as it is read, as an XML record's events are, and written as `map`, `array`,
`string`, `number`, `boolean` and `null`, a member's name in `key`, a number as written, in
`http://www.w3.org/2013/XSL/json` (C5), so that a Shapeshifter step drops into a pipeline whose
stylesheets were written for Stroom's `JSONParser`.
### 10.3 Copying through: `on_no_match`

```json
{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]}, "mode": "decorate",
                     "on_no_match": "copy"}}
```

On the dispatch, beside `dispatch` and `ignore_errors`, because that is where what a dispatch does
is said; a mode has no declaration to put it on. `skip`, today's, is the default.

With `copy`, the reader hands the engine **every event it would have passed over**, in document
order, interleaved with the records it picks, and the engine writes each to the output as it comes:
the start and end tags of the ancestors of a pick, the siblings no route reaches, the text between,
comments and processing instructions. A picked record is replaced by what its template writes, as
in XSLT 3's `shallow-copy`, where a template that matches replaces the node. Nothing is held: an
event is written as it is read, so the cost is the parse, which the dispatch paid anyway.

- **The seam.** `Records.next` gains one answer, *passed*, with the event it passed: a start (its
  name, namespace and attributes), text, a comment, a processing instruction or an end. The level
  writes it and asks again. A reader dispatched without `on_no_match` is not asked to say them,
  and passes over as it does now.
- **A pick that is an attribute** (`@host`) replaces that attribute: the start tag is written with
  the attributes no route picks, and the template's output follows while the tag is open, so an
  `attribute` it writes lands on the copied element. The event sink already defers a start until
  its attributes are known.
- **A record its template does not take** (its conditions fail, or its limits are reached) is
  copied as it stands, as XSLT copies a node no template matches. Its events are kept for that
  as a copy's are; where `on_no_match` is `copy` and a template has conditions or limits, the
  compile marks the pick to be read as events.
- **Over JSON**, what is passed over is written in the same form as a copy: the maps and arrays
  around a pick and the members no route reaches. A picked member is replaced by its template's
  output, which is written where the member's element would be; its `key` is the template's to
  write.
- **Refused** where the dispatch is into a byte mode or a Parquet reader's events, for the
  reasons §10.2 gives.

### 10.4 The output gains comments and processing instructions

`OutputSink.comment(text)` and `processingInstruction(target, data)`. The byte sink writes them
as markup; the event sink forwards them where its handler takes lexical events
(`org.xml.sax.ext.LexicalHandler`) for comments, and to `processingInstruction` for those, and
otherwise drops a comment as an XSLT copy into a SAX pipeline does. The text sinks refuse them as
they refuse structure. Nothing but `copy` and copying through writes them; no instruction is added
for authors to write one.

### 10.5 Steps

1. **G1a, the output and the events.** `comment` and `processingInstruction` on the sinks. The XML
   reader keeps a pick's events where the compile marks it; `Pick` gains `copy` beside `record`
   and `image`.
2. **G1b, `copy`.** The instruction in the config and its JSON, compiled with its refusals, run by
   replaying the events. S15 is promoted from a wall, and a case copies a child by label inside a
   new element (S16's `copy-of select="IPAddress"`).
3. **G1c, `on_no_match`.** `Records`' *passed*, the XML reader saying what it passes over, the level
   writing it, attributes and untaken records as §10.3 says. S16 is promoted, and a case with
   namespaces, a comment and mixed content proves the copy is the node as it stood, against Saxon.
4. **G1d, JSON.** The JSON reader's tokens kept for a copy and handed when passed over, written in
   the form §10.2 says, proved against Stroom's `JSONParser` and the same XSLT in the pipeline's
   tests.
5. **G1e, the editor.** The `copy` card; `on_no_match` on the apply-templates card; the cost note
   that a pick is read as events and why. Stories for each.

Each step gated, reviewed and committed apart, as design 51's were.

### 10.7 G1a, built 2026-12-16

- **The sinks.** `OutputSink` has `comment` and `processingInstruction`, refused by default as
  structure is. The byte sink lays them out as Saxon 9.9's indenter does, probed with an identity
  transform: a line of their own at document level; inside an element indented only after a child
  element, and after a start tag or text left where they are, the whitespace beside them written
  unless an indent replaces it. The event sink forwards a comment to a handler that takes lexical
  events, and drops it otherwise; a processing instruction goes to any handler. Before the root
  either starts the document; after it the document has ended, and they are dropped.
- **Stroom carries no comment.** Its filters are `ContentHandler`s only: nothing in
  `stroom-pipeline` implements `LexicalHandler`. So in a Stroom pipeline a copied comment is
  dropped at the event sink, as Saxon drops one into the same filters. Processing instructions do
  travel; the filter's queue of events (`FilterRun`) drops them today, and carries them from G1b,
  where a copy first writes one and a test can drive it.
- **A binding in scope is not declared again**, in either sink, as Saxon's serialiser does not, and
  the byte sink, as the event sink already did, takes an unbound empty prefix as no namespace. A
  copy declares every binding in scope where its record stood, as `copy-of` does; the output keeps
  only those it lacks. No fixture changed.
- **The kept events** are `Verbatim`, in the engine's format package: a record's events in three
  arrays, written again through any sink. `Pick` has `copy`, and `Records.verbatim()` gives the
  last record's.
- **The XML reader** keeps them through `RecordingReader`, a wrapper of the parser that keeps every
  event between a record's start and end, those its fields pass over too: Woodstox's own
  `skipElement` reads past a wrapper, so the wrapper skips through its own `next`. Only a reading
  with a pick that copies is wrapped. Woodstox gives an element's own declarations, not those in
  scope, so the reader keeps the declarations of the elements a route enters, a level each, and a
  record is copied with them. An attribute record is copied with its prefix's binding, a text
  record as text.
- **Proved** by the sinks' and the reader's tests, every reader case read in place and forward
  alike; thirteen mutants caught.
- **The review put right:**
  - *A prefix in use is not bound again.* A copied attribute brings its prefix's binding onto the
    element it is copied to. Where something on that element already names the prefix (an
    element given its namespace, an attribute already written, the element's own declaration of
    it) a different binding would move that name or declare the prefix twice. Both sinks refuse
    it by name, as Saxon refuses `xsl:namespace` there (XTDE0430). An element written as told
    still takes the namespace its prefix ends up bound to, which is how every DS3 fixture puts
    `<records>` in `records:2`. Saxon's `copy-of` would instead rename the attribute's prefix;
    whether G1b does so is left to G1b, where an attribute is first copied.
  - *`xml` is the specification's.* The byte sink answers it as the event sink did, so a copied
    `xml:lang` is written without declaring `xmlns:xml`.
  - *A record's kept events are its own:* a reading that answers `UNREADABLE` or `END` has none.
  - *The event sink starts no document it cannot end.* A comment or processing instruction before
    the root waits for the root to start the document; with no root there is no document.
  - *The image of events keeps every mapping it is handed.* Stroom's `XMLWriter` writes a mapping
    the scope already holds, so `EventImage` declares as given (`declareAsGiven`) and only the
    engine's output is reduced as Saxon reduces it. A redundant declaration is not content, so an
    omittable element with nothing else is omitted.
  - Seven further mutants caught.

### 10.8 G1b, built 2026-12-16

- **The instruction** is `{"copy": {"select": …}}`, `OutputNode.Copy`, compiled to `CompiledOp.Copy`
  holding the label, or none for the record. Its select is the template's record, group 0, or a
  label of it; anything else is refused when it compiles, as is a copy in a template that matches
  bytes or the source. It is structure (`StructureCheck`): refused inside an attribute, and a copy
  of attributes, `@name`, after content, as an attribute is.
- **A label** copies the record's children of that local name in document order, as a record's
  fields are named (X2); `@name` its attributes, onto the open element; `#text` its text. Each
  copied element is written with the record's bindings it does not declare itself, as `copy-of`
  copies the namespaces in scope.
- **The compile marks the pick** (`CompiledMatch.Path.copy`, then `Pick.copy`) where a template
  copies, or calls a template that does, at any depth. The callers are found before any body
  compiles, so that a template calling no copier keeps nothing; `image()` marks every call, since a
  callee's reads are not known, and a copy's cost is higher.
- **Where it is refused.** A format that keeps no record as it stood (`RecordFormat.keepsRecords`,
  false but for XML until G1d) is refused at compile where the dispatch shows its reader, and when
  the run makes the reader where its events are handed on (design 51 step 3c). A value built and
  dispatched cannot be told from events handed on when the project compiles, so a copy with
  nothing kept is the run's FATAL, by name, never silence.
- **The scenarios compare what a copy keeps.** `TestXsltScenarios` records each element's
  declarations, each attribute's namespace, comments and processing instructions besides. That
  found `s20_string_functions`' stylesheet writing `xmlns:xs` on its events, which Saxon does for a
  namespace a literal result element has in scope; the stylesheet now excludes it, as an author
  writing it for Stroom would.
- **Saxon 9.9 drops a binding in scope and unused from some copies.** After one copy has declared
  the default namespace, Saxon can leave it off a later copied element that does not use it,
  where `copy-of` copies every namespace in scope; probed, it depends on what was written before,
  and alone or first the binding is kept. Shapeshifter copies it, as the specification says. The
  documents are the same to anything that reads names; `s15b_copy_children` copies only elements
  whose bindings are used or already in scope, so that the comparison is of what Saxon is right
  about.
- **No processing instruction crosses a filter.** G1a found `FilterRun` drops one, and a change to
  carry it waited for a copy to drive it. None can: a filter's image is what Stroom's `XMLWriter`
  would have written, which writes no processing instruction, so a record a filter reads has
  none to copy. The change is not made.
  *Amended by design 58 (2026-12-20, K11, Q5): the reason did not cover a record the XML reader
  reads from a value inside a filter's configuration, which may hold one, and whose copy lost it
  in silence. `FilterRun` now forwards a processing instruction as it does any other event
  (`TestFilterRun#aCopiedRecordKeepsItsProcessingInstructionThroughAFilter`), so §10.4 holds in a
  filter as in the parser element. The premise is also not so: the pipeline's `XMLWriter`
  (`stroom.pipeline.writer`) passes a processing instruction on; only the utility one
  (`stroom.pipeline.xml.util`) drops it. The filter's input side, `ShapeshifterFilter` and
  `EventImage`, still drops one arriving from upstream, so the image holds none, by decision
  (design 58 Q15, ruled 2026-12-21): the image is what configurations match, and keeps that
  shape.*
- **Proved** by `TestXmlCopy` and `TestVerbatim`, the Parquet refusals, S15 and its new case
  against Saxon; seventeen mutants caught.
- **The review put right:**
  - *An `xml:` attribute copied by label* threw where it should have been copied: no binding of
    `xml` is kept, and the copy looked one up. It is now written with none, and an unprefixed
    attribute with none, whatever the default namespace where it stood.
  - *A copy of the record is what its route says.* At a route ending in an attribute it is an
    attribute, so an attribute may follow it and it may not follow content; at any other route it
    is content. A named template's record is its caller's, so its copy is judged by the sink as it
    runs, as an `element`'s misplaced attribute is.
  - The run's message for a copy with nothing kept says what the match is instead; the editor
    files `copy` with the output instructions (its card is G1e's).
  - Five further mutants caught.

### 10.9 G1c, built 2026-12-16

- **The directive** has `on_no_match`, `OnNoMatch.SKIP` or `COPY`, read and written as
  `"on_no_match": "copy"`; `skip`, the default, is never written.
- **The seam** is `Records.PASSED`, with what was passed in `verbatim()`, and
  `RecordFormat.passing`, a reader that says what it passes over; `null` by default, which refuses
  copying through for any format without one. The XML reader's passes, as §10.3 says:
  - the start tag of an element a route goes into, with its declarations and the attributes no
    route picks, before its attribute records;
  - its end tag, after what lies inside it;
  - an element on no route whole;
  - comments, processing instructions and text, as they come.

  Woodstox reports no layout outside the root element, so none is copied, as XSLT's tree holds
  none.
- **The level** writes what is passed, and copies a record no template takes as it stood. When
  copying through, a strict dispatch reports no record untaken, and the reading goes on to the end
  after every template has reached its `max_match`, since what follows is still to be copied.
- **The compile keeps a record's events only where a template may leave it**: where it has
  conditions or a limit, or counts its parent's matches. A pick every template takes keeps nothing.
  A mode of named templates alone tells its reader no pick (`RecordLevel.told`), so the whole
  document is passed as it is read.
- **A record `only_match` runs no body for is taken.** It is matched and counted, and the template
  writes nothing for it, as one whose body writes nothing would. An author who wants the later
  records copied writes `max_match`, which leaves them untaken.
- **A text record comes first.** Where a route reaches an element's `#text` and it has one, the
  record is its text joined, as X2 makes it, and what else the element holds is passed after it, in
  its order. Mixed content picked by its text is therefore not in the order it stood; XSLT's
  `text()` is a node a run, which X2 has no record for. A text record left untaken is copied as it
  stood, which is X2's record, the text joined, so the same order holds. Where the element has no
  `#text`, only the whitespace that lays out its children, everything it holds is passed in order.
- **Nothing passed over is held.** An element on no route, and one a route reaches only for its
  attributes, is passed as the parser reads it: its start tag, what lies inside it event by event,
  and its end. An element whose `#text` a route reaches is the one exception. It is held to its
  end, since its text is one record.
- **A reading that ends unreadable closes what it opened.** Before it says `END`, the reader passes
  the end of every element whose start it passed. Under `ignore_errors`, whatever the caller
  writes next therefore lands outside the copy.
- **Where it is refused:**
  - At compile, a dispatch into templates that match bytes; there, a catch-all template writing
    its match again is the copy.
  - At compile, a reader with no passing form where the dispatch shows it.
  - When the run makes the reader for events handed on.
  - At run time, as a FATAL, a value built and dispatched, which has nothing around its records
    to copy.

  Parquet is refused at both of the reader's points; JSON is G1d's.
- **The editor** keeps a dispatch that copies through. Every rewrite of a mode's sites carries
  `on_no_match`, and the apply card opens such a dispatch as its wire form until G1e gives the
  card a control for it. The card's form would otherwise drop the setting on OK.
- **The scenarios have no walls.** S16 is promoted, and `s16b_decorate_namespaced` copies
  namespaces, comments, an instruction and mixed content through, against Saxon. The walls list
  and its check are removed. In their place, every scenario directory written must be listed as a
  scenario or a fault, so none goes unrun.
- **Proved** by `TestXmlCopyThrough`, the JSON, Parquet and editor tests, and both S16 cases.
  Seventeen mutants were run. Fifteen were caught. The other two were code that changed nothing,
  and both are deleted: a guard against layout outside the root, and a branch that spared a passed
  event the groups the level never reads.
- **The review put right:**
  - *Elements passed over were held whole*, against §10.3. They are now passed as they are read.
  - *A reading ended unreadable left its copied start tags open.* They are now closed.
  - *A mode of named templates alone kept the whole document* as one untaken root record. It is
    now told no pick.
  - Events handed on to a format with no passing form said a template copied its record. The
    refusal now says what is refused.
  - Two rulings are recorded above: `only_match`, and the untaken text record.
  - Two further mutants caught.

### 10.10 G1d, built 2026-12-16

- **A JSON record is kept as Stroom's `JSONParser` writes it**, while it is read, where its pick
  copies.
  - An object is a `map`, an array an `array`. A string, number, boolean or null is a `string`,
    `number`, `boolean` or `null` element holding its text.
  - A number is written as it was written: `1.50`, `1E+2`, a big integer.
  - A member's element has its name as `key`. A record at a member keeps its own key, as `copy-of`
    keeps the attribute.
  - Every element is in `http://www.w3.org/2013/XSL/json`. The sinks declare it wherever it is not
    in scope, so the events carry no declaration of their own.
  - The record is kept in the same pass as its fields and its image.
- **A label of a JSON record** copies its members of that name. `Verbatim.keyed` names a child by
  its `key` attribute, not its element name. A member that is an array is copied as one `array`
  element.
- **Copying through** passes the start and end of each container a route goes into, and every value
  on no route, token by token, so nothing is held. A reading that ends unreadable closes what it
  opened, as the XML reader does. `JsonFormat` keeps records and has a passing reader. Parquet is
  still refused, at compile and when a reader is made for events handed on.
- **Proved against Stroom.** `TestJsonCopyParity`, in the pipeline module, runs Stroom's own
  `JSONParser` on one document covering every kind of value: empty containers, deep nesting,
  escapes, and numbers as written.
  - Copying that document through, with no record taken, writes the parser's events exactly.
  - A decoration written in Shapeshifter writes the same events as the same XSLT over the
    parser's events. It replaces each person with its name copied and a member added.
  - So does `copy-of` of each person.
- **Proved** besides by `TestJsonCopy`. Eight mutants were run. Six were caught. The other two
  showed that the declarations the events carried changed nothing, and they are deleted.
- **The review put right:**
  - *A record kept as it stood had no bound.* That predates JSON: XML's recording reader had the
    same gap. `Verbatim` now takes a limit, counted in characters held. Past it, the record is
    unreadable where it lies, held or read forward, as an image past its limit is. Both readers
    bound what they keep, and the XML reader also bounds the element it holds for a `#text` record.
  - *Copying through allocated objects for every token.* A container's end is now one shared event,
    and JSON's passed tokens reuse one scratch `Verbatim`. `Records.PASSED` says that its events
    are good only until `next` is asked again.
  - The parity document now has an empty string, an empty member name, and a name that must be
    escaped. Two docs gained their tags, and a parameter that always equalled another is gone.
- **Ruled, from the review:** copying through writes every value, so a string no UTF-8 holds, even
  one on no route, makes the reading unreadable at it, as a record holding it would (D38). With
  `skip` the same string is passed over unread. A member's name holding one is refused by Jackson
  itself, either way, so a key never reaches the output corrupted. Both are tested.
- **Ruled: whether a copy writes an attribute is the format's to say.** A name starting with `@`
  is an attribute's by XML's convention (X2), which the XML module owns (`XmlRoutes`). The structure
  check applied that rule itself, before any format was known, to a copy by label and to a copy of
  a record from its route's last name. Over JSON, a member such as JSON-LD's `@id` is content, so
  the compile refused `copy @id` after content, which it should not have, and let an attribute
  follow it, which the sink then refused as the run's FATAL.
  - `RecordFormat.copiesAttribute(name)` says it: false by default, and XML's `@` names for XML.
  - The walk over the whole configuration leaves copies unjudged. The compile walks each template
    again for each dispatch that hands it a reader's events (`StructureCheck.copies`), judging its
    copies by that dispatch's format. A template dispatched from XML and from JSON is judged by
    each, and refused if either refuses, since that run would fail.
  - A named template's copy, whose record is its caller's, of whatever format, is judged by the
    sink as it runs, as a copy of its record already was.
  - Tested over JSON by label and by route, and both ways round. Two mutants (the `@` rule put
    back as the default, and the per-dispatch walk dropped) were both caught.

### 10.11 G1e, built 2026-12-17

- **The `copy` card.** `copy` is a form kind, among the output instructions. Its one field is the
  label it copies, written as it is named: an element's name, `@name` for an attribute, `#text`,
  or a JSON member's name. Blank copies the record, group 0, and the field says so in its
  placeholder. The card's summary is `the record, as it stood` or `@id, as it stood`. The form
  says what a copy writes and that its reader keeps each record's events while it is matched. A
  copy selecting anything else, which the compile refuses, is edited as its wire form, so it is
  kept for the compile to say why.
- **`on_no_match` on the apply card.** The card ticks *Copy through what no template takes*, and
  its summary ends `, copying through` when it does. The wire form is no longer forced on such a
  dispatch (§10.9), and OK keeps whichever is ticked.
- **The cost note.** The compile says which record templates keep their records as they stood,
  and why (`KeptRecord`, on `CompiledProject.keptRecords`): one that copies its record or calls a
  template that does, and one a dispatch copying through may leave a record of, naming the
  dispatching template. Each reason is said once, however many dispatches reach the template. The
  editor is told them as notes of a kind of their own, `KEPT`, and the template's strip shows
  them as *Kept as it stood*, beside *Built whole*: holding a record's events is a different cost
  from building its nodes, and is never a call's.
- **Stories.** `ShapeshifterCopyStories`: a copy by label and of the record shown, a label taken
  with OK and then none, a new copy card, the dispatch's tick shown, ticked off and on again, and
  read only. The notes stories' record template now copies its record and shows why it is kept.
- **Tests.** The kept records are asserted where the XML copy and copy-through tests compile
  (`TestXmlCopy`, `TestXmlCopyThrough`): one that copies, one that may be left, and a pick none
  can leave keeping nothing. The client's `TestCostNotes`, `TestInstructions` and
  `TestInstructionEditController` cover the note, the summaries and which copies the form shows.
- **The review put right:**
  - *What a copy selects was judged twice, differently.* The editor's reading of it threw on a
    select with no parts and called a copy of `$1` a copy of the record. The rule is now
    `OutputNode.Copy`'s own (`selectsTheRecordOrALabel`, `copiedLabel`), which the compile and the
    editor both ask. A copy the compile will refuse is summed up as what it selects.
  - *The field took any text as a label,* so `$0` or `$1`, as a reference is written anywhere else
    in the editor, compiled as a label of that spelling and copied nothing. The field is now read
    as a reference is: blank or `$0` is the record, `$name` the label `name`, and `$$` a dollar a
    name begins with, as JSON Schema's `$schema` does. Any other group or reference is refused on
    OK, saying why.
  - *A template sharing a kept route was not told.* A reader keeps a route's records for every
    template at it, so one that keeps them for no reason of its own is told which template's
    reason it shares.
  - Tests for the notes sent to the editor (`TestProjectNotes`), and for a reason said once however
    many dispatches reach its template.

### 10.6 Questions

| # | Question | Proposed |
|---|---|---|
| C1 | What does `copy` write from? | **Ruled as proposed: the record's own events, kept as it is read**, where a template copies; not the lossy map, not the image parsed again. |
| C2 | Where is copying through spelt? | **Ruled as proposed: `on_no_match` on the `apply-templates`**, beside `dispatch`, default `skip`. |
| C3 | Are comments and processing instructions copied? | **Ruled as proposed: yes**, as XSLT copies them: the sinks gain both (§10.4). |
| C4 | JSON, Parquet and byte modes? | Proposed: refused for now. **Ruled: JSON is copied now, as `json-to-xml` writes it** (§10.2); Parquet and byte modes refused. |
| C5 | In which namespace is a JSON copy written? | **Ruled as proposed: Stroom's, `http://www.w3.org/2013/XSL/json`**, which its `JSONParser` writes and every Stroom stylesheet after it matches; not XPath 3.1's, which no Stroom pipeline has seen. |

## 11. G2, built 2026-12-17: `find`

Ruled X2: a child picked by a member's value is an accessor, `find`, pure, beside `get`.

- **What it is.** `find(of, key, value)` is the first entry of `of` that is a map whose member
  `key` equals `value`; nothing found is nothing. Its entries are read as `each` reads them, so a
  lone child is a list of one (X2 of design 42 makes one child a value, two a list), and an entry
  that is not a map is passed over. Equality is `contains`'s: text never equals a number. On the
  wire it is `{"find": {"of": …, "key": …, "value": …}}`, both `key` and `value` required; no
  other accessor takes a `value`. The editor spells it `find(data, "@name", "X")`, and S4 is
  `get(find(data, "@name", "X"), "@value")`.
- **Checked.** It reads a list or a map (a scalar has no members to find by); its key and value
  are read as any argument is.
- **M15 holds.** A `find` of a constant member is a step on a field path that names no member: what
  is read of what it finds is read of the entries it finds among, and the member it compares is
  read too. S4 builds `data/@name` and `data/@value` and nothing else of the record. A member that
  is not a constant ends the path, and what it finds among is built whole.
- **Scenarios.** S4, S4b (one child) and S16 (`Data[@Name='FileNo']/@Value`) now use `find`, the
  mode, declaration and dispatch of each gone; all 25 scenarios still match Saxon, 26 with `s04d_repeated_name`.
- **The first, not all.** `find` is `data[@name = 'X'][1]`. XSLT 2.0 writes every match of
  `data[@name = 'X']/@value` in an attribute, space-separated, so a record naming one field twice
  would differ, where Stroom's data splitter writes each name once. `s04d_repeated_name` pins the difference against the stylesheet that says `[1]`.
- **Review, 2026-12-17.** A lone child is tested as itself, with no list of one made for it, since
  S4's path runs per record; a `get` with a `value`, which is a find written as a get, is refused on
  the wire, not dropped, and a `contains` with a `key` likewise; the test that text is no number
  now compares text and a number of the same string form.
- **Not done.** A predicate in the route (design 51 §6.4's line holds), `any`/`every` conditions,
  and a find by more than one member, which no S4 use needs.

## 12. G3, designed: children in the order they came

**Ruled 2026-12-17: O1 to O5 as proposed** (§12.7). G3a and G3b are built (§12.5, §12.6).

### 12.1 What is lost, and where it matters

X2 makes an element a map: each child a member by its name, a list where the name repeats, in a
`LinkedHashMap` keyed by name. `<to>a</to><cc>b</cc><to>c</to>` becomes `{to: [a, c], cc: b}`:
the order of the two `to`s is kept, and so is the order in which names were first seen, but that
`cc` came between them is not. `s17b_interleaved` is the case, and was the one fault left in §7.

Since G1 it matters in one place only. A copy writes the record's own events, kept as they are
read (§10.2), so a copy or a copy-through has its order whatever the map holds. Extracting a value
by name (S4, S6) never cared. What is left is a walk over every child whatever its name,
XSLT's `for-each select="*"` with `name()` (S17: 3 files, `name()` 35 uses), where the children's
names interleave: an email's `to`, `cc`, `to`; an event whose `Data` and `Attribute` alternate.
Rare, but a walk that quietly reorders is the kind of wrong nobody sees until a diff.

### 12.2 The proposal: `children`, a pure accessor

`children(x)` is an element's children in the order they came: each a map of one member, its name
to its value. S17b becomes

```
for-each children($0) as c
  for-each c as v as_key k
    <field name="{k}" value="{v}"/>
```

which is today's walk with `children($0)` in place of `$0` and `c` in place of `each(v)`: the same
two loops, the outer now in document order. Nothing new is asked of `for-each`, which walks a map
of one member as it walks any map. Like `find`, it is pure and beside `get`; a route gets nothing.

- **Which children.** The elements, as XPath's `*` is: no `@` attribute and no `#text`, which are
  members of the map but not children. Mixed content's text is `#text`, one string, as now.
- **Of what.** An element's map read in order gives its children in order. Any other map, one not
  read in order or not read from XML (JSON's object, a map a body built), gives its members in its
  own order, an element's repeated name expanded, one map of one member each: so `children` is
  never wrong about what the children are, only, where order was not kept, grouped by name as
  today. A list or a scalar has no children: nothing, and the check refuses a scalar declaration
  as it does for `keys`.

### 12.3 What it costs, and who pays

An element map read in order keeps one more thing: its children's names, one per child, in the
order they came, beside the members. `children` reads them, counting each name's place in its list.
That is a reference per child and a small array per element, so it is paid only where asked:

- A pick keeps order when a template at its route calls `children` on what it reads (the compile
  sees it, as it sees `copy`, §10.11): `Pick` gains `ordered`, as it has `copy` and `image`, and the
  XML reader records order in every element of that pick's records. Every other pick is as now.
- Per pick, not per node, as M15's paths are per node. S17's walk reads the record whole, group 0,
  so per pick is what it needs; a node-by-node order is a later refinement if a measurement asks.
- A map copied from an element (a variable assigned it, a value handed on) keeps its order, as it
  keeps `isElement` now.

### 12.4 Steps

| Step | What | Proof |
|---|---|---|
| G3a | `children` in the model, JSON, the reference check and the editor; evaluated over a map's own order, an element's repeated name expanded | engine tests; `TestEveryVariant`; the editor's spelling |
| G3b | Order kept: `Pick.ordered` from the compile, the XML reader's element maps recording their children's names where it is set, copies keeping it | `s17b_interleaved` respelt with `children` and passing against Saxon; a pick not calling `children` records nothing (`TestXmlRecords`) |

### 12.5 G3a, built 2026-12-17

- **The accessor.** `children` is a kind of accessor, `{"children": {"of": …}}` on the wire and
  `children(x)` in the editor, whose `for-each` help names it. The reference check takes a map for
  it and refuses a scalar declaration.
- **What it gives.** Over an element's map (one `markElement` marked), its members but `@`
  attributes and `#text`, a repeated name expanded to a child each time, each a map of one. Over any
  other map, its members, a list among them one child. Over a list or a scalar, nothing. Until G3b,
  an element's children come grouped by name, as the map holds them: `TestCompiledRefs` pins that
  order, which stays an element's read without order; G3b adds one read with it.
- **The X2 spelling.** Which members are children is X2's naming, `@` for an attribute and `#text`
  for the text. It is said once, in `ElementMembers`, which the XML reader's routes, `Verbatim`'s
  copy and `children` all read; it was three private copies of `#text` and three of `@`.
- **Tests.** `TestCompiledRefs` (an element map's attributes and text not children, a repeated
  name a child each time, an element of text alone none, a map no element's its members, a list
  or text none); `TestElementMembers`; `TestProjections` (a JSON map's members); `TestDeclarationCheck`;
  `TestEveryVariant`; `TestReferenceJson` (a key or default refused); the editor's spelling, and a
  second argument refused, in `BodiesTest`. Six mutants, all caught.
- **Review, 2026-12-17.** The help and the docs said "in the order they came", which is G3b's; they
  now say grouped by name until then. `children` walks the map in place, with no list of its keys
  or copy of a repeated name's list. The naming went into `ElementMembers`, and the tests were put
  beside the classes they test.

### 12.6 G3b, built 2026-12-17

- **Asked for, then kept.** A template that compiles a `children` asks for order, noted in its
  field reads. Once every template has compiled, as M15's projections are, a template asks too where
  it calls a template that asks, or dispatches into a mode where one does, at any remove: a call runs
  against the caller's record, and a dispatch may hand it on (`s17c_handed_on`). The pick at a route
  is `ordered` where any template at it asks. `Pick` keeps its six-argument form, unordered, for the
  readers' own and the tests'.
- **Items.** A `for-each` over a reader's events (design 51 M16) has no template at its pick, and its
  reader is made at run time, not knowing what the walk's body asks. Its items keep their order
  always: an array of names per element, paid by XML item walks only, since only the XML reader's
  values lose it (`s17d_walked_items`). Taken as O4's reading where no template is at the pick; to
  be made exact, by the walk's body, if a measurement asks.
- **The reader.** The XML reader, for a record of an ordered pick, says each child's name to its
  element's map as the child is put, `Map.cameNext`, in every element of the record. An
  attribute and the text are put as before and are no child. Every other pick's maps keep no order:
  `TestXmlRecords` reads one input both ways, and the maps are equal but for it.
- **The map.** `TypedValue.Map` holds the names, one per child, beside its members; a copy keeps
  them, `clear` drops them, and equality ignores them. `children` reads them where they are, each
  name the next of its list, and as §12.5 says where they are not. A name a body has since removed,
  or a list it has shortened, has no child there, so a variable's copy the author changes is read
  without a fault.
- **The scenario.** `s17b_interleaved` is respelt with `children` and matches Saxon: the `cc`
  between the two `to`s. It is promoted from the faults, which are now none; every scenario of §7
  has a spelling that runs as Saxon does, 29 with `s17c` and `s17d`.
- **Tests.** `TestProjections` (a pick ordered where a template asks or calls, not otherwise);
  `TestXmlRecords` (order kept in every element of an ordered pick's record, none in another's);
  `TestCompiledRefs` (children in the order kept, a copy keeping it, a removed or shortened name
  passed over, `clear` dropping it). Nine mutants, all caught.
- **Review, 2026-12-17.** Order was lost where the template asking was reached by a dispatch of the
  record, or walked a reader's items; both are kept now, each with a scenario matching Saxon. A call
  counted as asking whatever it called; it now asks only where what it calls does. What a body adds
  to an element after the read, a member or an entry, was dropped; it now comes after the order,
  grouped by name. An absent entry of a list is no child, with order or without. Seven mutants,
  all caught.

### 12.7 Questions

| # | Question | Proposed |
|---|---|---|
| O1 | Is G3 fixed, or left a named limitation? | **Ruled as proposed: fixed**, by §12.2's accessor: the walk exists in the corpus, and a silent reordering is worse than a refusal. |
| O2 | What is a child, as `children` gives it? | **Ruled as proposed: a map of one member, name to value**, walked by the `for-each` over a map that exists. Rejected: a map `{name, value}`, one loop shorter but two member names nothing else uses; and a new kind of value, an ordered multimap `for-each` binds directly, which every comparison, writer and cast would have to learn. |
| O3 | Which children? | **Ruled as proposed: elements only**, as `*`: attributes and `#text` are members, not children. |
| O4 | Where is order paid for? | **Ruled as proposed: per pick, only where a template at it calls `children`.** Rejected: always, a list per element on every read; and per node, M15's precision, not needed by any case yet. |
| O5 | Does a `for-each` over an element's map change? | **Ruled as proposed: no.** A map walk stays a walk by name; `children` is the ordered one. Changing it would change every S17 configuration written so far and make a map's walk depend on where it was read. |
