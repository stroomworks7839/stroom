# Matches and conditions

A template is chosen by its **match**: what it takes of the content at hand, and the groups it
captures there. This chapter covers the kinds of match, how the templates of a mode are tried
(the mode's **dispatch**), how many times a template may match, and the **conditions** a template
may set beside its match to decide whether it takes what it matched.

## Modes

The templates a mode holds are tried against what an `apply-templates` hands it, in list order.
A template with no `mode` is in the mode called `default`, which is the name no mode may have.
An `apply-templates` names the mode it hands its content to, and may say how that mode's
templates are tried, with `dispatch`; else the source's `dispatch` holds, and else `strict`.

A template with no `match` is not tried at all: it is a **named template**, run by a
`call-template` that names it.

## Matching bytes

### A regex

`{"regex": {"pattern": ...}}` matches its pattern at the front of the content; its groups are
`{"capture": {"group": N}}`, group 0 the whole match. `flags` may say `case_insensitive` and
`dot_all`.

<!-- example: a-regex-with-flags -->
```json project
{"name": "levels", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "levels", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "level", "mode": "line",
   "match": {"regex": {"pattern": "(error|warn) (.*)\\n", "flags": {"case_insensitive": true}}},
   "body": [{"element": {"name": "level", "body": [
     {"attribute": {"name": "is", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}},
     {"value-of": {"parts": [{"capture": {"group": 2}}]}}]}}]}]}
```
```text input
ERROR disk full
warn slow reply
```
```xml output
<levels><level is="ERROR">disk full</level><level is="warn">slow reply</level></levels>
```

A match takes the content it matched, and the next match starts after it. `advance` takes less:
`"advance": N` ends what is taken at the end of group `N`, leaving the rest of the match to be
matched again. Here each word is taken without the separator after it, which a template of its
own then takes.

<!-- example: advance-leaves-the-rest -->
```json project
{"name": "words", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "words", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "w"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "word", "mode": "w",
   "match": {"regex": {"pattern": "(\\w+)[,\\n]", "advance": 1}},
   "body": [{"element": {"name": "w", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "separator", "mode": "w",
   "match": {"regex": {"pattern": "([,\\n])"}},
   "body": [{"element": {"name": "sep"}}]}]}
```
```text input
a,b
```
```xml output
<words><w>a</w><sep/><w>b</w><sep/></words>
```

A pattern that refers back to a group (`\1`), looks around (`(?=...)`, `(?<=...)`), is atomic
or possessive, or uses `\G`, is matched by backtracking, and has a budget of steps: a million at
each place a match is tried, and for the whole search a million, and 256 more for each byte
searched. An ordinary pattern stays well inside it. One whose backtracking grows exponentially, a
repeat inside a repeat with a reference after it, say, runs out of steps, and the run stops with a
FATAL, `ignore_errors` or not; it names the mode whose pattern it was, if the pattern was a
template's match. The budget is a condition's `matches` pattern's too. Every other pattern is
matched in time linear in its input, and cannot run out.

<!-- example: a-pattern-out-of-steps -->
```json project
{"name": "runaway", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "out", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
   "match": {"regex": {"pattern": "(a+)+b\\1\\n"}},
   "body": [{"element": {"name": "line"}}]}]}
```
```text input
aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
```
```text messages
FATAL A pattern in mode 'line' ran out of steps, and the run stopped: the search took more than 1000000 steps at one position, or more in all than 1000000 and 256 more for each byte searched, which only a pathological combination of pattern and input does; the pattern backtracks catastrophically and needs restructuring
```

The run stops at the record whose search ran out, and here, as it is the first, nothing is
written.

### A delimiter

`{"delimiter": {"delimiter": ","}}` takes everything up to the delimiter and the delimiter, its
group 1 what lay before it; the last field, with no delimiter after it, is taken to the end of the
content. `container_start` and `container_end` quote a field in which the delimiter is text, and
`escape` makes the character after it text.

<!-- example: a-delimiter-with-quotes -->
```json project
{"name": "fields", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "rows", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "row"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
   "body": [{"element": {"name": "row", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "field"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "field", "mode": "field",
   "match": {"delimiter": {"delimiter": ",", "container_start": "\"", "container_end": "\""}},
   "body": [{"element": {"name": "f", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]}]}
```
```text input
1,"Smith, Ann",x
```
```xml output
<rows><row><f>1</f><f>Smith, Ann</f><f>x</f></row></rows>
```

### A pattern tree

`{"pattern": node}` matches a pattern built of named parts rather than written as one regex. It
matches at the front of the content, as a regex does, and searches where the dispatch searches.
A node is an object with one of these keys:

| Node | What it matches |
|---|---|
| `{"tag": "text"}` | the text, exactly |
| `{"take_while": "[class]"}` | a run of characters in the class, which may be any a regex writes (`\d` too), at least `min` of them (1 if not said) and at most `max` (no limit if not said) |
| `{"take_until": "text"}` | everything up to the text, leaving the text; a one-character text that never comes takes the rest of the content, newlines and all, and a longer one fails |
| `{"take_through": "text"}` | everything up to the text, and the text |
| `{"take": N}` | N characters of anything, N bytes in a `raw` template |
| `{"any": true}` | one character of anything, one byte in a `raw` template |
| `{"regex": "pattern"}` | the regex, with `flags` as a regex match's |
| `{"ref": "name"}` | the part of that name, from the project's library or the standard one |
| `{"sequence": [...]}` | each node in turn |
| `{"choice": [...]}` | the first of the nodes that matches, as a regex's alternation does: a later one where the rest of the tree fails after the first |
| `{"optional": node}` | the node, or nothing |
| `{"repeat": node}` | the node, `min` (0 if not said) to `max` times, as many as it can unless `"greedy": false` |
| `{"peek": node}` | nothing, where the node would match here |
| `{"not": node}` | nothing, where the node would not match here |

Any node may carry a `label`, which makes what it matched a group the body reads as
`{"capture": {"label": "name"}}`. Group 0 is the whole match, as a regex's is. A label is used once
in a tree, the parts its `ref`s name included. A tree has no `advance`.

`peek`, `not`, and a `take_until` of more than one character that is not followed straight away by
a `tag` of the same text, are matched as a regex's look-arounds are, by backtracking, under the
budget of steps above.

<!-- example: a-pattern-tree-with-labels -->
```json project
{"name": "pairs", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "pairs", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "pair", "mode": "line",
   "match": {"pattern": {"sequence": [{"ref": "identifier", "label": "key"}, {"tag": "="},
                                      {"take_until": "\n", "label": "value"}, {"tag": "\n"}]}},
   "body": [{"element": {"name": "pair", "body": [
     {"attribute": {"name": "key", "body": [{"value-of": {"parts": [{"capture": {"label": "key"}}]}}]}},
     {"value-of": {"parts": [{"capture": {"label": "value"}}]}}]}}]}]}
```
```text input
user=alice
host=web01
```
```xml output
<pairs><pair key="user">alice</pair><pair key="host">web01</pair></pairs>
```

A `ref` names a part. The standard library has these:

| Name | What it matches |
|---|---|
| `digits` | one or more of `0` to `9` |
| `word` | one or more letters, `A` to `Z` either case |
| `identifier` | a letter or `_`, then letters, digits or `_` |
| `whitespace` | one or more spaces or tabs |
| `quotedString` | text in double quotes, the quotes included; there is no escape for a quote within |
| `octet` | one to three digits |
| `ipv4` | four octets with a `.` between each |
| `isoDate` | `yyyy-mm-dd` |
| `isoDateTime` | an `isoDate`, `T`, and `hh:mm:ss` |
| `csvField` | a `quotedString`, or everything up to a `,` or the end of the content, which may be nothing |

A project defines its own parts in `patterns`, an object of name to node beside `templates`, and
any template's tree, or another part, may name them. A part of the project's may not have a
standard part's name.

<!-- example: a-part-of-the-projects-own -->
```json project
{"name": "alerts", "version": 5,
 "patterns": {"level": {"choice": [{"tag": "ERROR"}, {"tag": "WARN"}]}},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "alerts", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "alert", "mode": "line",
   "match": {"pattern": {"sequence": [{"ref": "level", "label": "level"}, {"tag": " "},
                                      {"ref": "ipv4", "label": "from"}, {"tag": "\n"}]}},
   "body": [{"element": {"name": "alert", "body": [
     {"attribute": {"name": "level", "body": [{"value-of": {"parts": [{"capture": {"label": "level"}}]}}]}},
     {"value-of": {"parts": [{"capture": {"label": "from"}}]}}]}}]}]}
```
```text input
WARN 10.0.0.1
ERROR 192.168.1.20
```
```xml output
<alerts><alert level="WARN">10.0.0.1</alert><alert level="ERROR">192.168.1.20</alert></alerts>
```

A labelled node may say with `as` what its bytes mean, and the body reads the label as that value
rather than as the bytes:

| `as` | The value |
|---|---|
| `uint8`, `int8` | a one-byte integer, unsigned or signed |
| `uint16le`, `uint16be`, `int16le`, `int16be` | a two-byte integer, little-endian or big-endian |
| `uint32le`, `uint32be`, `int32le`, `int32be` | a four-byte integer, unsigned or signed, little-endian or big-endian |
| `int64le`, `int64be` | an eight-byte signed integer, little-endian or big-endian |
| `float32le`, `float32be`, `float64le`, `float64be` | a four-byte or an eight-byte floating-point number |
| `varint` | an unsigned varint, seven bits to a byte, as protobuf writes one, of at most ten bytes; one of 2^63 or more reads as negative |
| `zigzag` | a signed varint, zigzag-encoded, as Avro and protobuf's `sint` write one |
| `bool8` | one byte, false if it is zero and true if not |
| `position` | not the bytes but where they start, counted in bytes from the start of the match: on an empty `sequence`, the place it stands |

A node that takes the wrong number of bytes for its cast is absent, not a wrong number. Binary
input is matched in a `raw` template, where a character is a byte.

<!-- example: labels-read-as-binary-values -->
```json project
{"name": "readings", "version": 5,
 "source": {"encoding": "raw"},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "readings", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "rec"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "reading", "mode": "rec",
   "match": {"pattern": {"sequence": [{"take": 2, "label": "value", "as": "uint16be"},
                                      {"sequence": [], "label": "at", "as": "position"},
                                      {"take": 1, "label": "ok", "as": "bool8"}]}},
   "body": [{"element": {"name": "reading", "body": [
     {"attribute": {"name": "ok", "body": [{"value-of": {"parts": [{"capture": {"label": "ok"}}]}}]}},
     {"attribute": {"name": "at", "body": [{"value-of": {"parts": [{"capture": {"label": "at"}}]}}]}},
     {"value-of": {"parts": [{"capture": {"label": "value"}}]}}]}}]}]}
```
```text input hex
010201 000500
```
```xml output
<readings><reading ok="true" at="2">258</reading><reading ok="false" at="2">5</reading></readings>
```

### All of it

`"match": "all"` takes all the content it is handed, as group 0. It is for a mode that should
take what it is handed whole, whatever it is.

### A match sequence

Binary records are framed by their own lengths. `{"parts": [...]}` matches a sequence of parts:
`pattern` (a regex or a [pattern tree](#a-pattern-tree)), and three framing verbs:

| Part | What it does |
|---|---|
| `{"read": {"as": ..., "label": ...}}` | reads a binary value at the cursor, of the width its cast says (a `varint` as long as it is), and binds it to the label |
| `{"take": {"length": ..., "label": ...}}` | takes so many bytes, bound to the label; the length is a number, `{"label": ...}` (a value read before it), or a variable, and may take away a literal, `"minus": 2` |
| `{"seek": {"length": ...}}` | moves the cursor so many bytes on, or to a place from the start of the sequence with `"absolute": true` |

Here each record is a varint length and that many bytes of name.

<!-- example: a-length-prefixed-record -->
```json project
{"name": "names", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "names", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "rec"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "rec",
   "match": {"parts": [{"read": {"as": "varint", "label": "len"}},
                       {"take": {"length": {"label": "len"}, "label": "name"}}]},
   "body": [{"element": {"name": "name", "body": [
     {"value-of": {"parts": [{"capture": {"label": "name"}}]}}]}}]}]}
```
```text input hex
05416c696365 03426f62
```
```xml output
<names><name>Alice</name><name>Bob</name></names>
```

A sequence has no choice, repeat or conditional part: a record whose shape depends on what it
holds is matched by a template for each shape, and conditions to choose between them.

## Dispatch

How a mode's templates are tried is its dispatch, said on the `apply-templates` or, for every one
that does not say, on the source.

| Dispatch | How the templates are tried |
|---|---|
| `strict` | at the cursor, in list order: the first to match takes the content; content none matches is an error, and nothing after it is read ([Input and streaming](01-input-and-streaming.md#content-no-template-matches)) |
| `lax` | each searches on from the cursor, and the match that starts first takes it, a tie to the first in list order; what it skipped is reported, a consuming template's skip too, and the reading goes on after the match |
| `lexer` | every template is tried at the cursor, and the longest match takes it; a tie goes to the first in list order |
| `classify` | every template is tried against the whole content, once, and every one that matches runs, as its first match, so that its limits apply; nothing is taken from the content |
| `any` | each searches the content, the first in list order to match anywhere takes its match out of it, and the pieces either side close up before the next try, until none matches |

After each match, the templates are tried again from the first, against what is left. Only a
regex and a pattern tree search: a delimiter and a match sequence match at the cursor under every
dispatch.

### Skipping, under strict

Under strict dispatch, content a project means to pass over is matched by a template that says so,
`"consume": true`: its match is taken, it does not count as a match, and it may run a body. A
consuming template declares no captures and has no `match_limits`, since it counts nothing.

<!-- example: a-consuming-template -->
```json project
{"name": "pairs", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "pairs", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "pair", "mode": "line",
   "match": {"regex": {"pattern": "(\\w+)=(\\w*)\\n"}},
   "body": [{"element": {"name": "pair", "body": [
     {"attribute": {"name": "n", "body": [{"value-of": {"parts": [{"function": {"name": "matchCount"}}]}}]}},
     {"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "comment", "mode": "line", "consume": true,
   "match": {"regex": {"pattern": "#[^\\n]*\\n"}}}]}
```
```text input
a=1
# a comment
b=2
```
```xml output
<pairs><pair n="1">a</pair><pair n="2">b</pair></pairs>
```

A match that takes nothing where it was asked, under a dispatch that takes content, could not move
it: it is no match there, and the next template is tried, as DS3 tries it. A warning names the
template, once for the content. A match that takes nothing further on, as a search can find, does
move it, and runs its body as any match does, its content empty or not.

<!-- example: a-match-that-takes-nothing -->
```json project
{"name": "empty", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "out", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "m"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "digits", "mode": "m",
   "match": {"regex": {"pattern": "(\\d*)"}},
   "body": [{"element": {"name": "d", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]}]}
```
```text input
12x
```
```text messages
WARNING 1:3 Template 'digits' matched but took nothing, which is no match: the next template is tried there.
ERROR 1:3 Expressions failed to match all of the content. Unmatched: [x\n]
```
```xml output
<out><d>12</d></out>
```

### The longest match: lexer

<!-- example: lexer-takes-the-longest -->
```json project
{"name": "tokens", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "tokens", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "t",
                          "dispatch": "lexer"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "less", "mode": "t",
   "match": {"regex": {"pattern": "<"}},
   "body": [{"element": {"name": "lt"}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "less-or-equal", "mode": "t",
   "match": {"regex": {"pattern": "<="}},
   "body": [{"element": {"name": "le"}}]},
  {"id": "00000000-0000-0000-0000-000000000004", "name": "space", "mode": "t", "consume": true,
   "match": {"regex": {"pattern": "\\s+"}}}]}
```
```text input
< <=
```
```xml output
<tokens><lt/><le/></tokens>
```

Under strict dispatch the first template, `<`, would take the `<` of `<=`, and the `=` after it
would match nothing.

### The earliest match: lax

Under lax the match that starts first in the content wins, whichever template it is; list order
only breaks a tie between two that start at the same place. The same templates and content as the
next example, under `any`, give the letters the other way round.

<!-- example: lax-takes-the-earliest -->
```json project
{"name": "letters", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "out", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000004", "name": "line", "mode": "line",
   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "m",
                                 "dispatch": "lax"}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "b", "mode": "m",
   "match": {"regex": {"pattern": "b"}}, "body": [{"element": {"name": "b"}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "a", "mode": "m",
   "match": {"regex": {"pattern": "a"}}, "body": [{"element": {"name": "a"}}]}]}
```
```text input
ab
```
```xml output
<out><a/><b/></out>
```

### List order before data order: any

Under `any` the first template in list order to match anywhere in the content takes its match,
however far into the content it lies; the content either side of it closes up, and the templates
are tried again from the first.

<!-- example: any-takes-in-list-order -->
```json project
{"name": "letters", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "out", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000004", "name": "line", "mode": "line",
   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "m",
                                 "dispatch": "any"}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "b", "mode": "m",
   "match": {"regex": {"pattern": "b"}}, "body": [{"element": {"name": "b"}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "a", "mode": "m",
   "match": {"regex": {"pattern": "a"}}, "body": [{"element": {"name": "a"}}]}]}
```
```text input
ab
```
```xml output
<out><b/><a/></out>
```

### Any and classify are not for the input itself

Both work over their content whole, and the input has no whole to give them: it is read a
buffer at a time, and the buffer only bounds how much is held in memory. So the input is
dispatched strict, lax or lexer into its records, and `any` or `classify` is said on the
apply-templates that dispatches a record's content, as both examples here do. A project that
dispatches the input with either is refused, whether it says so on the document's
apply-templates or inherits it from the source's `dispatch`.

<!-- example: any-is-not-the-inputs-dispatch -->
```json project
{"name": "letters", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "m",
                                 "dispatch": "any"}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "a", "mode": "m",
   "match": {"regex": {"pattern": "a"}}, "body": [{"element": {"name": "a"}}]}]}
```
```text input
ab
```
```text refused
The input is dispatched with any, which works over its content whole, but the input is read a buffer at a time and has no whole to give it. Dispatch the input strict, lax or lexer into its records, and say any on the apply-templates that dispatches a record's content.
```

A document that takes its input as a whole, a stream root (see the chapter on input and
streaming), is handed it the same way, a buffer at a time, so the same holds however it hands the
input on: captured into a variable, sliced, or passed to a template it calls, as a parameter or
not. Holding it is different: `{"bytes": {"of": "file", "limit": N}}`, where `file` is the
variable the input was captured into, reads the input into memory, so memory is then the whole
input, and what is held whole can be dispatched with `any` or `classify`. Nothing is ever read
short: an input longer than `limit` bytes ends the run with a FATAL. The records a reader gives a
stream root are not the input, and may be dispatched with `any` or `classify` as they are.

<!-- example: a-stream-root-dispatches-its-input-with-any -->
```json project
{"name": "letters", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "declarations": [{"name": "file", "type": "bytes"}],
   "captures": [{"name": "file", "select": {"group": 0}}],
   "body": [{"element": {"name": "letters", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "file"}}]}, "mode": "m",
                          "dispatch": "any"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "letter", "mode": "m",
   "match": {"regex": {"pattern": "([a-z])\\n?"}},
   "body": [{"value-of": {"parts": [{"capture": {"group": 1}}, {"text": ";"}]}}]}]}
```
```text input
abc
```
```text refused
Template 'source' dispatches the input with any, which works over its content whole, but the input is read a buffer at a time and has no whole to give it. Dispatch it strict, lax or lexer into its records and say any where a record's content is dispatched, or hold it with bytes and a limit.
```

Held with `bytes` and a limit, the same document is run. A document that captures its input
into a variable and uses it does more with the input than read it once, so an input that is a
stream is first copied, as the chapter on input and streaming says.

<!-- example: a-stream-root-holds-its-input-for-any -->
```json project
{"name": "letters", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "declarations": [{"name": "file", "type": "bytes"}],
   "captures": [{"name": "file", "select": {"group": 0}}],
   "body": [{"element": {"name": "letters", "body": [
     {"apply-templates": {"select": {"parts": [{"bytes": {"of": "file", "limit": 1000}}]}, "mode": "m",
                          "dispatch": "any"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "letter", "mode": "m",
   "match": {"regex": {"pattern": "([a-z])\\n?"}},
   "body": [{"value-of": {"parts": [{"capture": {"group": 1}}, {"text": ";"}]}}]}]}
```
```text input
abc
```
```text messages run=stream
INFO Template 'source' does more with its input than read it once, and its input is read once in order: Stroom copied 4 bytes of it to a temporary file
```
```xml output
<letters>a;b;c;</letters>
```

### Every template that matches: classify

Classify asks each template once of all the content, and runs each that matches, in list order.
It suits sorting a record into categories that are not exclusive.

<!-- example: classify-runs-every-match -->
```json project
{"name": "alerts", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "alerts", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
   "body": [{"element": {"name": "alert", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "tag",
                          "dispatch": "classify"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "disk", "mode": "tag",
   "match": {"regex": {"pattern": "disk"}},
   "body": [{"element": {"name": "disk"}}]},
  {"id": "00000000-0000-0000-0000-000000000004", "name": "urgent", "mode": "tag",
   "match": {"regex": {"pattern": "urgent"}},
   "body": [{"element": {"name": "urgent"}}]}]}
```
```text input
urgent: disk full
disk at 80%
```
```xml output
<alerts><alert><disk/><urgent/></alert><alert><disk/></alert></alerts>
```

## How many times a template matches

`match_limits` on a template counts its matches in the content it is handed:

| Limit | What it says |
|---|---|
| `min_match` | the fewest the content must hold; fewer is an error once the content is read |
| `max_match` | the most it takes; after that it is not tried, and the other templates are; `-1` is no limit |
| `only_match` | the matches it runs its body for, by number from 1, as a list; it takes the others and writes nothing for them |
| `"of": "parent"` | with `only_match`, the number is that of the match that handed the content, not the template's own |

<!-- example: only-the-first-two -->
```json project
{"name": "head", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "lines", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
   "match": {"regex": {"pattern": "([^\\n]*)\\n"}}, "match_limits": {"only_match": [1, 2]},
   "body": [{"element": {"name": "line", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]}]}
```
```text input
one
two
three
```
```xml output
<lines><line>one</line><line>two</line></lines>
```

A mode that must hold a header says so with `min_match`; content with too few is an error, once
the content has been read.

<!-- example: too-few-matches -->
```json project
{"name": "head", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "out", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "m"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "header", "mode": "m",
   "match": {"regex": {"pattern": "#([^\\n]*)\\n"}}, "match_limits": {"min_match": 1, "max_match": 1},
   "body": [{"element": {"name": "header", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "line", "mode": "m",
   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
   "body": [{"element": {"name": "line", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]}]}
```
```text input
one
two
```
```text messages
ERROR 1:1 Expression 'header' did not match the required number of times (match count: 0)
```
```xml output
<out><line>one</line><line>two</line></out>
```

A line's fields are often read differently on the first line, a header, than on the others.
`"of": "parent"` says which line's fields a template is for:

<!-- example: the-parents-count -->
```json project
{"name": "table", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "table", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "field"}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "heading", "mode": "field",
   "match": {"delimiter": {"delimiter": ","}}, "match_limits": {"only_match": [1], "of": "parent"},
   "body": [{"element": {"name": "th", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000004", "name": "cell", "mode": "field",
   "match": {"delimiter": {"delimiter": ","}},
   "body": [{"element": {"name": "td", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]}]}
```
```text input
name,age
Ann,41
```
```xml output
<table><th>name</th><th>age</th><td>Ann</td><td>41</td></table>
```

Of its parent's count, `only_match` decides only whether the template is tried: on the first line
`heading` is, and takes each field; on every other it is not, and `cell` takes them.

## Conditions

A template may test what it matched before taking it, with `conditions` beside its match. Where
the test fails, the template has not matched, and the next is tried.

<!-- example: conditions-choose-a-template -->
```json project
{"name": "sizes", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "files", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "big", "mode": "line",
   "match": {"regex": {"pattern": "(\\S+) (\\d+)\\n"},
             "conditions": {"test": {"gt": {"left": {"ref": {"parts": [{"capture": {"group": 2}}]}, "as": "number"},
                                            "right": {"value": 1000}}}}},
   "body": [{"element": {"name": "big", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "small", "mode": "line",
   "match": {"regex": {"pattern": "(\\S+) (\\d+)\\n"}},
   "body": [{"element": {"name": "small", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]}]}
```
```text input
a.log 20
b.log 4096
```
```xml output
<files><small>a.log</small><big>b.log</big></files>
```

### The test

| Test | Holds where |
|---|---|
| `{"eq": {"left": ..., "right": ...}}`, and `ne`, `lt`, `le`, `gt`, `ge` | the two sides compare so; each side is `{"ref": ...}` or `{"value": ...}`, and may say `"as"` what to compare it as: `string`, `number`, `integer`, `double`, `boolean` or `date` |
| `{"exists": {"select": ...}}` | the reference has a value |
| `{"matches": {"select": ..., "pattern": ...}}` | the regex is found in the value, anywhere: `^` and `$` anchor it to the value's start and end |
| `{"contains": {"select": ..., "substring": ...}}`, `{"starts-with": {"select": ..., "prefix": ...}}` | the value contains the text, or starts with it |
| `{"and": [...]}`, `{"or": [...]}`, `{"not": ...}` | as they say |

Values of different kinds do not compare, and every comparison of them is false, `ne` too: a
group's text is not the number `1000`, nor other than it, until it is compared `"as": "number"`.

### What conditions read

Conditions read the match's groups, a record's fields, variables, and the count of the parent's
match (`{"function": {"name": "matchCount"}}`). They do not read the template's own captures,
declarations or parameters, which are bound only once the conditions have taken the match: they
read the group or field those would be bound from.

`let` binds names for the test from **pure** functions of what it reads; the names are the
conditions' own, and the body cannot read them. Conditions write nothing and change nothing.

<!-- example: a-let-for-the-test -->
```json project
{"name": "hosts", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "hosts", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "web", "mode": "line",
   "match": {"regex": {"pattern": "(\\S+)\\n"},
             "conditions": {"let": [{"substring": {"select": [{"parts": [{"capture": {"group": 1}}]}],
                                                   "start": 1, "length": 3, "name": "kind"}}],
                            "test": {"eq": {"left": {"ref": {"parts": [{"capture": {"var_id": "kind"}}]}},
                                            "right": {"value": "web"}}}}},
   "body": [{"element": {"name": "web", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "other", "mode": "line",
   "match": {"regex": {"pattern": "(\\S+)\\n"}},
   "body": [{"element": {"name": "other", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]}]}
```
```text input
web01
db01
```
```xml output
<hosts><web>web01</web><other>db01</other></hosts>
```

The document's template and a named template have no match to test, and take no conditions.

<!-- example: conditions-on-the-document -->
```json project
{"name": "doc", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source",
   "match": {"source": {}, "conditions": {"test": {"exists": {"select": {"parts": [{"capture": {"group": 0}}]}}}}},
   "body": [{"text": "x"}]}]}
```
```text input
a
```
```text refused
Template 'source' has conditions, but it is the document's template, matched once, and has no match for conditions to test
```

### Conditions under each dispatch

Under strict and lexer dispatch, conditions decide the template's match at the cursor. Under lax,
they decide its first match: where they fail, the template has not matched, and it does not search
on for a later one. Under classify, a template whose conditions fail runs nothing.

Under `any`, templates take their matches in list order, not data order, so conditions may read a
variable a template earlier in the list has set for content later in the data. The compile warns
of each such pair, naming both.

<!-- example: any-warns-of-a-siblings-write -->
```json project
{"name": "seen", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "out", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
   "declarations": [{"name": "last", "type": "scalar"}],
   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "m",
                                 "dispatch": "any"}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "repeat", "mode": "m",
   "match": {"regex": {"pattern": "(\\w+);"},
             "conditions": {"test": {"eq": {"left": {"ref": {"parts": [{"capture": {"group": 1}}]}},
                                            "right": {"ref": {"parts": [{"capture": {"var_id": "last"}}]}}}}}},
   "body": [{"element": {"name": "again", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000004", "name": "word", "mode": "m",
   "match": {"regex": {"pattern": "(\\w+);"}},
   "body": [{"variable": {"name": "last", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}},
            {"element": {"name": "w", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]}]}
```
```text input
a;a;b;
```
```text messages
WARNING The conditions of template 'repeat' read 'last', which template 'word' writes, in mode 'm', dispatched with any: any tries its templates in list order, each over what the ones before it left, so the conditions read the last value written anywhere in the content, not the one before its match in the data.
```
```xml output
<out><w>a</w><again>a</again><w>b</w></out>
```

`repeat` is tried first and refuses the first `a;`, since nothing is yet `last`; `word` takes it
and sets `last`, and then `repeat` takes the second. Here the content runs in data order by luck:
were `word` able to match later content first, `last` would be a word from further on.

## Matching values and records

A template offered a structured value, a reader's records or a map or list the project built, has
`"match": "path"`, with a route where its records lie inside what it is handed: see
[Native readers](02-native-readers.md#picking-records-with-a-route). A template offered a plain
value, a string, number, boolean or date, has `"match": "value"`, or `{"value": {"type": ...}}` for
one kind of value only. Conditions over either read the record's fields, or the value as group 0.

<!-- example: value-templates-by-kind -->
```json project
{"name": "values", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "values", "body": [
     {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}},
     {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]}, "mode": "doc"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "doc", "mode": "doc", "match": "path",
   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"label": "v"}}]}, "mode": "v"}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "number", "mode": "v",
   "match": {"value": {"type": "number"}},
   "body": [{"element": {"name": "n", "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000004", "name": "anything", "mode": "v", "match": "value",
   "body": [{"element": {"name": "s", "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}}]}]}
```
```text input
{"v": 41}
{"v": "forty-one"}
```
```xml output
<values><n>41</n><s>forty-one</s></values>
```

A value template takes the value whole, or not at all.
