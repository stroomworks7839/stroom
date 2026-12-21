# Native readers

Some inputs already have a structure that a parser can read: JSON, XML and Parquet. Matching
their bytes with patterns would be slow and fragile, so Shapeshifter reads them with a **reader**:
a `read` names a format, takes bytes and gives the records in them, which templates then match by
where they are in the structure, not by what their bytes look like.

This chapter covers how a read is written, how templates pick its records, what a record's values
are, how each of the three readers reads, and what a reader holds while it reads.

## Reading with a format

A `read` names its `format`, reads the bytes its `select` gives, and binds the events it reads to a
`name`. A function is called, with `call`; a format is read, with `read`, and a name is one or the
other, never both. The name the events are bound to is then **dispatched**, by an `apply-templates` into a mode of templates that match records,
or **walked**, by a `for-each` (see [walking a reader's events](#walking-a-readers-events)).

A template that matches a reader's records has `"match": "path"`. Its body reads the record's
fields by **label**: `{"capture": {"label": "name"}}` is the record's member called `name`.

<!-- example: json-lines -->
```json project
{"name": "people", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "people", "body": [
     {"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}},
     {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]}, "mode": "person"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "person", "mode": "person", "match": "path",
   "body": [{"element": {"name": "person", "body": [
     {"attribute": {"name": "name", "body": [{"value-of": {"parts": [{"capture": {"label": "name"}}]}}]}},
     {"value-of": {"parts": [{"capture": {"label": "age"}}]}}]}}]}]}
```
```text input
{"name": "Ann", "age": 41}
{"name": "Bob", "age": 7}
```
```xml output
<people><person name="Ann">41</person><person name="Bob">7</person></people>
```

With no route, a record is each top-level value in turn, so JSON Lines, or several JSON documents
one after another, need nothing more.

A read's name is the template's own: it must be dispatched or walked, whole, in the template that
reads. A read whose events are never dispatched or walked is a warning. The three formats are
`json`, `xml` and `parquet`. A read also takes `options`, which its format lists, and an `encoding`
(see [encodings](#encodings)).

### Reading part of a record

A read can be of any bytes, not only the input: here each line is a timestamp and a
JSON payload, and the payload is read as JSON.

<!-- example: json-in-a-log-line -->
```json project
{"name": "lines", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "events", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
   "match": {"regex": {"pattern": "(\\S+) ([^\\n]*)\\n"}},
   "body": [{"element": {"name": "event", "body": [
     {"attribute": {"name": "time", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}},
     {"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 2}}]}], "name": "payload"}},
     {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "payload"}}]}, "mode": "payload"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "payload", "mode": "payload", "match": "path",
   "body": [{"value-of": {"parts": [{"capture": {"label": "user"}}]}}]}]}
```
```text input
10:00:01 {"user": "ann", "action": "login"}
10:00:07 {"user": "bob", "action": "logout"}
```
```xml output
<events><event time="10:00:01">ann</event><event time="10:00:07">bob</event></events>
```

## Picking records with a route

A path template may say where in each value its records are, with a **route**:
`{"path": "people[*]"}` picks each element of the array that is the `people` member of each value.

| Route step | Picks |
|---|---|
| `name` | the member called `name` |
| `[*]` | each element of a list |
| `[2]` | the element at that place, counting from 0 |
| `["a.b"]` | a member whose name has a `.`, or any character a name cannot have; `\"` and `\\` escape |

Steps are joined by `.`: `orders[*].lines[*]`. A route selects by position only; it never tests a
value, and has no `$` at its start. A value that is not the kind of container a step needs is
passed over.

<!-- example: a-route-into-an-array -->
```json project
{"name": "people", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "people", "body": [
     {"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}},
     {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]}, "mode": "person"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "person", "mode": "person",
   "match": {"path": "team.people[*]"},
   "body": [{"element": {"name": "person", "body": [
     {"value-of": {"parts": [{"capture": {"label": "name"}}]}}]}}]}]}
```
```text input
{"team": {"name": "blue", "people": [{"name": "Ann"}, {"name": "Bob"}]}}
{"team": {"name": "red", "people": [{"name": "Cy"}]}}
```
```xml output
<people><person>Ann</person><person>Bob</person><person>Cy</person></people>
```

### Several routes in one mode

The templates of one mode may be at different routes. The reader walks them all at once, in one
pass, and hands over each record in the order it comes in the input, whichever route reached it.

<!-- example: two-routes-in-input-order -->
```json project
{"name": "mixed", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "out", "body": [
     {"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}},
     {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]}, "mode": "item"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "user", "mode": "item", "match": {"path": "users[*]"},
   "body": [{"element": {"name": "user", "body": [{"value-of": {"parts": [{"capture": {"label": "id"}}]}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "host", "mode": "item", "match": {"path": "hosts[*]"},
   "body": [{"element": {"name": "host", "body": [{"value-of": {"parts": [{"capture": {"label": "id"}}]}}]}}]}]}
```
```text input
{"hosts": [{"id": "h1"}], "users": [{"id": "u1"}, {"id": "u2"}]}
{"users": [{"id": "u3"}], "hosts": [{"id": "h2"}]}
```
```xml output
<out><host>h1</host><user>u1</user><user>u2</user><user>u3</user><host>h2</host></out>
```

**A record is at one route of its mode.** Two routes that reach the same value, or one route
inside what another reaches, are refused when the project compiles: what lies inside a record is
reached by dispatching the record, or a field of it, to a mode of its own. A project its compile
refuses is not run; the editor says why, and so does Stroom's parser element.

<!-- example: routes-that-clash -->
```json project
{"name": "clash", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}},
            {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]}, "mode": "item"}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "order", "mode": "item", "match": {"path": "orders[*]"},
   "body": []},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "line", "mode": "item",
   "match": {"path": "orders[*].lines[*]"}, "body": []}]}
```
```text input
{"orders": []}
```
```text refused
Template 'line' picks 'orders[*].lines[*]' in mode 'item', inside 'orders[*]', which template 'order' picks: a mode's record is its outermost pick, and what lies inside it is reached by dispatching the record to a mode of its own
```

## A record's values

A label reads a member of the record, by its name exactly as the input spells it; a member that is
not there is absent, and a template reads nothing for it. Group 0, `{"capture": {"group": 0}}`, is
the whole record. The record's text, as the reader read it, is `image()`.

A value is built the way the input holds it:

| JSON | Is read as |
|---|---|
| a string | its text |
| a number | an integer, where it is one a 64-bit integer holds; else a double, as near as a double holds it. An integer too large for a 64-bit integer, or a number too large or too small for a double, is its text as written |
| `true`, `false` | the boolean |
| `null` | absent |
| an object | a map of its members; a member named twice keeps the last |
| an array | a list |

<!-- example: json-values -->
```json project
{"name": "values", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "values", "body": [
     {"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}},
     {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]}, "mode": "value"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "value", "mode": "value", "match": "path",
   "body": [{"element": {"name": "v", "body": [
     {"attribute": {"name": "big", "body": [{"value-of": {"parts": [{"capture": {"label": "big"}}]}}]}},
     {"attribute": {"name": "note", "omit-if-empty": true,
                    "body": [{"value-of": {"parts": [{"capture": {"label": "note"}}]}}]}},
     {"value-of": {"parts": [{"function": {"name": "image"}}]}}]}}]}]}
```
```text input
{"big": 18446744073709551615, "note": null, "x": 1.50}
{"big": 1e400, "note": "kept"}
```
```xml output
<values><v big="18446744073709551615">{"big":18446744073709551615,"note":null,"x":1.50}</v><v big="1e400" note="kept">{"big":1e400,"note":"kept"}</v></values>
```

A JSON record's image is its compact form, made only where a template asks for it, with every
number as the input wrote it: where a number's exact digits matter, its image keeps them.

## XML

The `xml` reader reads each document in its input in turn; with no route, a record is each
document's root element. An element is read as a map:

| Member | Is |
|---|---|
| `@name` | the attribute `name` |
| `name` | the child element `name`: its text where it has only text, a map where it has attributes or children, a list where the name repeats |
| `#text` | the element's own text, where it has attributes or children beside it; layout whitespace between children is not text |

Names are local names: a prefix is never written in a route or a label, and one that is written is
refused. An XML route starts at the root element, which is a list of one, so `[*]` and `[0]` are
the root itself; a name with no index is each element of that name.

<!-- example: xml-records -->
```json project
{"name": "events", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "out", "body": [
     {"read": {"format": "xml", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "events"}},
     {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]}, "mode": "event"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "event", "mode": "event", "match": {"path": "event"},
   "body": [{"element": {"name": "e", "body": [
     {"attribute": {"name": "id", "body": [{"value-of": {"parts": [{"capture": {"label": "@id"}}]}}]}},
     {"value-of": {"parts": [{"capture": {"label": "user"}}]}}]}}]}]}
```
```text input
<log xmlns:a="urn:audit">
  <a:event id="1"><user>ann</user></a:event>
  <a:event id="2"><user>bob</user></a:event>
</log>
```
```xml output
<out><e id="1">ann</e><e id="2">bob</e></out>
```

An XML record's image is its own bytes, exactly as they stand in the input, where the input is
UTF-8; where it is in another encoding, its image is those bytes decoded, as UTF-8.

**An XML input is read as UTF-8**, or in the encoding the input or the read says (see
[encodings](#encodings)); the declaration's `encoding` is not obeyed, as Stroom's own parsers do not
obey it either. A byte-order mark at the start is passed over. A document type declaration is
refused, and external entities are never read.

## Parquet

The `parquet` reader reads a Parquet file. With no route, a record is a row, and its fields are its
columns; a route starts with a column's name, since a row is never a list. Only the columns a
template reads are decoded.

<!-- example: parquet-rows -->
```json project
{"name": "people", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "people", "body": [
     {"read": {"format": "parquet", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "rows"}},
     {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "rows"}}]}, "mode": "row"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row", "match": "path",
   "body": [{"element": {"name": "person", "body": [
     {"attribute": {"name": "id", "body": [{"value-of": {"parts": [{"capture": {"label": "id"}}]}}]}},
     {"value-of": {"parts": [{"capture": {"label": "name"}}]}}]}}]}]}
```
<details><summary>The input: a Parquet file of three rows, <code>id</code> and an optional <code>name</code></summary>

```text input hex
50415231150015301530158eb6dcbc051c15061500150815080000010000000000000002000000000000000300000000
00000015001526152615b7fa9d91021c1506150015061508000002000000030503000000416e6e020000004379191102
19180801000000000000001918080300000000000000150219160000191102191803416e6e1918024379150219160200
191c1608155e16000000191c1666155416000019160a001502193c480670656f706c6515040015042500180269640015
0c250218046e616d6525004c1c0000001606191c192c26001c150419250008191802696415001606165e165e26083c18
080300000000000000180801000000000000001600280803000000000000001808010000000000000000191c15001500
1502003c000016a002151416ba01153e0026001c150c19350006081918046e616d65150016061654165426663c360228
0243791803416e6e00191c150015001502003c160a000016b402151a16f80115280016b2011606260816b20114000019
1c18117772697465722e6d6f64656c2e6e616d6518076578616d706c6500184a706172717565742d6d72207665727369
6f6e20312e31382e3120286275696c642037633232636462613637393266613239633562646137346266316638363661
30386437353732613929192c1c00001c0000004c01000050415231
```
</details>

```xml output
<people><person id="1">Ann</person><person id="2"/><person id="3">Cy</person></people>
```

Over an input that cannot seek, Stroom says that it copied it first:

```text messages run=stream
INFO Template 'source' reads its input as parquet, a format that seeks, and its input is read once in order: Stroom copied 507 bytes of it to a temporary file
```

A Parquet file is bytes no encoding describes, so it takes no `encoding`, and a project that reads
its input as Parquet reads it as stored. Parquet reads a file's footer before its rows, so the
reader needs an input it can seek in: in Stroom, an input that cannot seek is first copied to a
temporary file (see [Input and streaming](01-input-and-streaming.md)). A value a 64-bit integer, a
double or text cannot hold exactly, a decimal or an unsigned 64-bit integer past the largest
signed one, is its exact text; dates and times are ISO 8601. A Parquet record has no image, and a
Parquet record cannot be copied, since a row has no form as it stands.

## Walking a reader's events

A `for-each` over a reader's events walks its **items**, one at a time, as they are read: a JSON
input's top-level values, an XML input's root elements, a Parquet file's rows. Each item is built
whole, every field of it, and the body reads it with `get`.

<!-- example: walking-json -->
```json project
{"name": "walked", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "users", "body": [
     {"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "items"}},
     {"for-each": {"select": "items", "as": "item", "body": [
       {"element": {"name": "user", "body": [
         {"attribute": {"name": "n", "body": [{"value-of": {"parts": [{"function": {"name": "position"}}]}}]}},
         {"value-of": {"parts": [{"get": {"of": "item", "key": "user"}}]}}]}}]}}]}}]}]}
```
```text input
{"user": "ann"}
{"user": "bob"}
```
```xml output
<users><user n="1">ann</user><user n="2">bob</user></users>
```

Since the items stream, how many there are is not known until the last has been read: `last()` is
absent in a walk of a reader's events, and a walk of them cannot be sorted. To sort them, append
them to a list and sort a walk of the list.

## Encodings

A text format, `json` or `xml`, reads its bytes in the encoding the read gives, `"encoding":
"utf-16le"` say; else in the bytes' own encoding, the input's where they are the input or part of
it; else as UTF-8. `auto` is refused on a read, since it names no encoding. An encoding says what
bytes are in, so it is refused where the project shows that what is read is characters already: a
literal, text joined from parts, or a field of a record, which its reader decoded. Text reached
any other way, a value held in a variable say, is UTF-8, and is read as the encoding the read gives.

## Reading more than once

A reader holds nothing between readings. Each dispatch or walk of its events reads its bytes
again, from the beginning, and the editor notes where a project does so. A document template that
reads its input more than once needs an input it can go back to: in Stroom the input is copied to a
temporary file first, where it is not already stored (see [Input and
streaming](01-input-and-streaming.md)).

## When a record cannot be read

A record a reader cannot read is reported, naming the template and saying why and where. Without
`ignore-errors` it is fatal, and the run ends; with it, it is an error, the records before it have
been read, and the reader reads no further in those bytes. Bytes handed to a reader separately,
each line's payload say, are each read on their own, so a fault in one line ends only that line's
reading.

<!-- example: an-unreadable-payload -->
```json project
{"name": "lines", "version": 5,
 "source": {"ignore-errors": true},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "events", "body": [
     {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
   "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
   "body": [{"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 1}}]}], "name": "payload"}},
            {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "payload"}}]}, "mode": "payload"}}]},
  {"id": "00000000-0000-0000-0000-000000000003", "name": "payload", "mode": "payload", "match": "path",
   "body": [{"element": {"name": "event", "body": [{"value-of": {"parts": [{"capture": {"label": "user"}}]}}]}}]}]}
```
```text input
{"user": "ann"}
{"user": bob}
{"user": "cy"}
```
```text messages
ERROR 2:1 Template 'payload' could not read a record: the JSON cannot be read at byte 9 of its content (line 1, byte 9 of the line): Unrecognized token 'bob': was expecting (JSON String, Number, Array, Object or token 'null', 'true' or 'false'); the content starts at input byte 16
```
```xml output
<events><event>ann</event><event>cy</event></events>
```

## What a reader holds

A reader reads forward and builds only what the templates read: the members their labels name and,
through `get` with names written in the project, the parts of those members they read. Everything
else is passed over as it is read, not built. A record is built whole only where a template reads
it whole: its group 0, its image, a walk's items, and events handed on to where the compile cannot
see what reads them.

What one JSON or XML record holds is bounded, and past a bound the record is unreadable. A record's
image is bounded at 256 MiB, counted in bytes. A value's text and a record kept to be copied are
bounded at the same number, 268,435,456, counted in characters, a kept record counting one more for
each event it holds. A Parquet file is read by seeking, one
row group at a time, and of it the column chunks of the columns read: what that holds is set by how
the file was written, its row groups' size, and is not bounded by Shapeshifter.
