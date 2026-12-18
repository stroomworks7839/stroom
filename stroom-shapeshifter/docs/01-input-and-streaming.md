# Input and streaming

Stroom parses inputs of terabytes. Shapeshifter reads them the way Stroom's data splitter does:
through a window of fixed size that slides along the input, so memory stays bounded whatever the
input's size, and it writes its output as it makes it. This chapter covers how a project reads its
input, what bounds it, how it decides what the input's encoding is, and when it reads its input
more than once.

## How a run reads its input

A project has one template whose match is `source`, the **document template**. Its body runs
once per input. Where its body has an `apply-templates` over its group 0 (the input), that
`apply-templates` is the loop over the input: what comes before it is written once, at the start;
the input is then handed, piece by piece, to the templates in the mode it names; and what comes
after it is written once, at the end.

<!-- example: lines-into-pairs -->
```json project
{"name": "pairs", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"text": "<pairs>"},
            {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}},
            {"text": "</pairs>"}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "pair", "mode": "line",
   "match": {"regex": {"pattern": "(\\w+)=(\\w*)\\n"}},
   "body": [{"text": "<pair key=\""}, {"value-of": {"parts": [{"capture": {"group": 1}}]}},
            {"text": "\">"}, {"value-of": {"parts": [{"capture": {"group": 2}}]}}, {"text": "</pair>"}]}]}
```
```text input
user=alice
host=web01
```
```xml output
<pairs><pair key="user">alice</pair><pair key="host">web01</pair></pairs>
```

## The window

The input is read through a window of `buffer_size` bytes, set on the project's `source`
(default 20,000). A match is made within the window; what it consumed slides out, and the window
refills behind what is left. Memory is the window, however long the input.

**A single match must fit in the window.** That is the only limit the window sets. A record is
never failed because it straddles the place where one read of the input happened to end: the
window refills and the match is tried again.

Here the window is 16 bytes and the input is 33; each record fits, and all are read.

<!-- example: a-small-window -->
```json project
{"name": "pairs", "version": 5,
 "source": {"buffer_size": 16},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"text": "<pairs>"},
            {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}},
            {"text": "</pairs>"}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "pair", "mode": "line",
   "match": {"regex": {"pattern": "(\\w+)=(\\w*)\\n"}},
   "body": [{"text": "<pair key=\""}, {"value-of": {"parts": [{"capture": {"group": 1}}]}},
            {"text": "\">"}, {"value-of": {"parts": [{"capture": {"group": 2}}]}}, {"text": "</pair>"}]}]}
```
```text input
user=alice
host=web01
abcdefghijklm=n
```
```xml output
<pairs><pair key="user">alice</pair><pair key="host">web01</pair><pair key="abcdefghijklm">n</pair></pairs>
```

The last record is exactly 16 bytes, the whole window, and is read, because it is the last: the
run looks one byte further, finds the input has ended, and knows the record is whole.

**Make `buffer_size` at least twice the largest record.** A match that fills the
whole window with more input after it is refused, as Stroom's data splitter refuses it, even where
the record happens to be complete: the run cannot tell a match that ended at the window's edge from
one the edge cut short.

<!-- example: a-record-that-fills-the-window-then-more -->
```json project
{"name": "pairs", "version": 5,
 "source": {"buffer_size": 16},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"text": "<pairs>"},
            {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}},
            {"text": "</pairs>"}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "pair", "mode": "line",
   "match": {"regex": {"pattern": "(\\w+)=(\\w*)\\n"}},
   "body": [{"text": "<pair key=\""}, {"value-of": {"parts": [{"capture": {"group": 1}}]}},
            {"text": "\">"}, {"value-of": {"parts": [{"capture": {"group": 2}}]}}, {"text": "</pair>"}]}]}
```
```text input
abcdefghijklm=n
b=2
```
```text messages
FATAL 1:1 Template 'pair' consumed the entire buffer (16 bytes) with input still unread: the record is larger than source buffer_size (currently 16). Increase buffer_size.
```
```xml output
<pairs>
```

The window refills, as DS3's does, whenever less than half of it is left to read, so every record
up to half `buffer_size` is matched against the whole of itself, wherever it falls in the input:
the buffer decides how much is held in memory, not what matches. A record longer than half the
window may not be. A pattern with an optional or repeated part at its end stops where the window
ends if the next bytes are not yet in it, and the match is taken as it stands. Here a record is a
line and any tab-indented lines after it; the second record is 15 bytes and the window 16, so its
continuation is still outside the window when it is matched, and is left unmatched. Nothing can
warn of this: set `buffer_size` to at least twice the largest record.

<!-- example: a-match-the-window-cuts-short -->
```json project
{"name": "continued", "version": 5,
 "source": {"buffer_size": 16},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "rec"}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "rec",
   "match": {"regex": {"pattern": "(\\w+)=([^\\n]*)\\n(?:\\t[^\\n]*\\n)*"}},
   "body": [{"text": "["}, {"value-of": {"parts": [{"capture": {"group": 0}}]}}, {"text": "]"}]}]}
```
```text input
x=1
a=1
	continued
b=2
```
```text messages
ERROR 3:1 Expressions failed to match all of the content. Unmatched: [	continued\nb=2\n]
```
```text output
[x=1
][a=1
]
```

The same project with a 32-byte window, twice the largest record, matches each record whole:

<!-- example: a-window-twice-the-largest-record -->
```json project
{"name": "continued", "version": 5,
 "source": {"buffer_size": 32},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "rec"}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "record", "mode": "rec",
   "match": {"regex": {"pattern": "(\\w+)=([^\\n]*)\\n(?:\\t[^\\n]*\\n)*"}},
   "body": [{"text": "["}, {"value-of": {"parts": [{"capture": {"group": 0}}]}}, {"text": "]"}]}]}
```
```text input
x=1
a=1
	continued
b=2
```
```text output
[x=1
][a=1
	continued
][b=2
]
```

A record longer than the window cannot be matched. What the run says depends on why the match
fails. Where the pattern cannot match the part it can see, the content is reported as content no
template matched (the next section), and the rest of the input is not read:

<!-- example: a-record-larger-than-the-window -->
```json project
{"name": "pairs", "version": 5,
 "source": {"buffer_size": 16},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"text": "<pairs>"},
            {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}},
            {"text": "</pairs>"}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "pair", "mode": "line",
   "match": {"regex": {"pattern": "(\\w+)=(\\w*)\\n"}},
   "body": [{"text": "<pair key=\""}, {"value-of": {"parts": [{"capture": {"group": 1}}]}},
            {"text": "\">"}, {"value-of": {"parts": [{"capture": {"group": 2}}]}}, {"text": "</pair>"}]}]}
```
```text input
a=1
thiskeyismuchlongerthansixteen=x
b=2
```
```text messages
ERROR 2:1 Expressions failed to match all of the content. Unmatched: [thiskeyismuchlon]. It fills the buffer (16 bytes) with input still unread: a record larger than source buffer_size cannot match. Increase buffer_size.
```
```xml output
<pairs><pair key="a">1</pair></pairs>
```

Where the pattern could match more than the window holds, a match that fills the whole window
with input still unread is refused with a FATAL naming the template and the buffer size, and the
run stops:

<!-- example: a-match-that-fills-the-window -->
```json project
{"name": "lines", "version": 5,
 "source": {"buffer_size": 16},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"element": {"name": "lines", "body": [
            {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "line",
   "match": {"regex": {"pattern": "[^\\n]*\\n?"}},
   "body": [{"element": {"name": "line", "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}}]}]}
```
```text input
short
this line is longer than sixteen bytes
ok
```
```text messages
FATAL 2:1 Template 'line' consumed the entire buffer (16 bytes) with input still unread: the record is larger than source buffer_size (currently 16). Increase buffer_size.
```
```xml output
<lines><line>short
</line></lines>
```

The output stops where the run did. What it had opened is closed and the document ended, so the
next element in the pipeline is handed a whole document; the FATAL says it is not all of it.

## Content no template matches

When no template in the mode matches the content at the front of the window, what happens
depends on the project's `dispatch` and `ignore_errors`, both on its `source`.

**By default, dispatch is strict**: the content is reported as an ERROR, and the rest of the input
is not read. This is what Stroom's data splitter does.

<!-- example: strict-dispatch-stops -->
```json project
{"name": "pairs", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"text": "<pairs>"},
            {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}},
            {"text": "</pairs>"}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "pair", "mode": "line",
   "match": {"regex": {"pattern": "(\\w+)=(\\w*)\\n"}},
   "body": [{"text": "<pair key=\""}, {"value-of": {"parts": [{"capture": {"group": 1}}]}},
            {"text": "\">"}, {"value-of": {"parts": [{"capture": {"group": 2}}]}}, {"text": "</pair>"}]}]}
```
```text input
a=1
???
b=2
```
```text messages
ERROR 2:1 Expressions failed to match all of the content. Unmatched: [???\nb=2\n]
```
```xml output
<pairs><pair key="a">1</pair></pairs>
```

**Lax dispatch**, `"dispatch": "lax"`, skips what no template matches up to where one does, reports
what it skipped, and reads on.

<!-- example: lax-dispatch-skips -->
```json project
{"name": "pairs", "version": 5,
 "source": {"dispatch": "lax"},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"text": "<pairs>"},
            {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}},
            {"text": "</pairs>"}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "pair", "mode": "line",
   "match": {"regex": {"pattern": "(\\w+)=(\\w*)\\n"}},
   "body": [{"text": "<pair key=\""}, {"value-of": {"parts": [{"capture": {"group": 1}}]}},
            {"text": "\">"}, {"value-of": {"parts": [{"capture": {"group": 2}}]}}, {"text": "</pair>"}]}]}
```
```text input
a=1
???
b=2
```
```text messages
ERROR 2:1 Expression 'pair' failed to match from the start of the content. Skipped: [???\n]
```
```xml output
<pairs><pair key="a">1</pair><pair key="b">2</pair></pairs>
```

**`ignore_errors`** silences the report and changes nothing else: under strict dispatch, the rest
of the input is still not read, now without a word.

<!-- example: ignore-errors-is-silent -->
```json project
{"name": "pairs", "version": 5,
 "source": {"ignore_errors": true},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"text": "<pairs>"},
            {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}},
            {"text": "</pairs>"}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "pair", "mode": "line",
   "match": {"regex": {"pattern": "(\\w+)=(\\w*)\\n"}},
   "body": [{"text": "<pair key=\""}, {"value-of": {"parts": [{"capture": {"group": 1}}]}},
            {"text": "\">"}, {"value-of": {"parts": [{"capture": {"group": 2}}]}}, {"text": "</pair>"}]}]}
```
```text input
a=1
???
b=2
```
```xml output
<pairs><pair key="a">1</pair></pairs>
```

This is so for a record larger than the window too: it is silently the end of what is read. A
window too small for its records loses everything after the first that does not fit, and nothing
says so, so size the window before turning errors off.

<!-- example: ignore-errors-past-a-full-window -->
```json project
{"name": "pairs", "version": 5,
 "source": {"buffer_size": 16, "ignore_errors": true},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"text": "<pairs>"},
            {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}},
            {"text": "</pairs>"}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "pair", "mode": "line",
   "match": {"regex": {"pattern": "(\\w+)=(\\w*)\\n"}},
   "body": [{"text": "<pair key=\""}, {"value-of": {"parts": [{"capture": {"group": 1}}]}},
            {"text": "\">"}, {"value-of": {"parts": [{"capture": {"group": 2}}]}}, {"text": "</pair>"}]}]}
```
```text input
a=1
thiskeyismuchlonger=2
b=3
```
```xml output
<pairs><pair key="a">1</pair></pairs>
```

To read past content nothing else matches and say so in the output, give the mode a last template
that matches any line, as a catch-all.

## Reading the input as a whole

A document template can also take its input as a whole rather than loop over it: by capturing its
group 0 into a variable, or by calling a reader on it (`json`, `xml`, `parquet`; see the chapter on
native readers). Such a document is a **stream root**: its body runs once, and the input is handed
to it as a stream that is never held in memory.

**A stream root that reads its input once, in order,** is read as any input is, through the
window. **One that does more** (reads it twice, or calls a format that seeks within its input, as
Parquet does) needs an input it can go back to. Stroom gives it one: a part of Stroom's store is
read where it lies; any other input, a stream from an upstream element say, Stroom first copies to a
temporary file, says so with an INFO, and deletes the file after. The copy is bounded by Stroom's
`stroom.shapeshifter.spillLimit` (10 GiB by default); past it the project is not run, and an ERROR
says why.

Here the document reads the same JSON twice.

<!-- example: reading-the-input-twice -->
```json project
{"name": "twice", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"text": "<r>"},
            {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "first"}},
            {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "first"}}]}, "mode": "rec"}},
            {"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}], "name": "again"}},
            {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "again"}}]}, "mode": "rec"}},
            {"text": "</r>"}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "rec", "mode": "rec", "match": "path",
   "body": [{"text": "<n>"}, {"value-of": {"parts": [{"capture": {"label": "n"}}]}}, {"text": "</n>"}]}]}
```
```text input
{"n": 1}
{"n": 2}
```
```text messages run=stream
INFO Template 'source' does more with its input than read it once, and its input is read once in order: Stroom copied 18 bytes of it to a temporary file
```
```xml output
<r><n>1</n><n>2</n><n>1</n><n>2</n></r>
```

## Encodings

A project's `source` declares the input's `encoding`. The default, `auto`, asks Stroom to work it
out, in this order, reading as little of the input as will answer:

1. **A byte-order mark** at the front settles it, and outranks any declaration.
2. **A declared encoding** settles it without reading further.
3. **A project that reads its input as a binary format** reads the bytes as stored; nothing is
   decided.
4. **The feed's encoding**, as Stroom declares it, settles it where it is not UTF-8. (Stroom
   declares UTF-8 for every feed that declares nothing, so UTF-8 is no answer here.)
5. **The first 8 KiB are examined.** Input that is valid UTF-8 is UTF-8; anything that cannot be
   text is read as bytes; and where nothing decides, UTF-8 is assumed.

A declared encoding is any Stroom knows: `utf-8`, the ISO-8859 family, `windows-1252` and so on.

<!-- example: a-declared-encoding -->
```json project
{"name": "latin", "version": 5,
 "source": {"encoding": "iso-8859-1"},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "pair", "mode": "line",
   "match": {"regex": {"pattern": "(\\w+)=([^\\n]*)\\n"}},
   "body": [{"text": "<pair key=\""}, {"value-of": {"parts": [{"capture": {"group": 1}}]}},
            {"text": "\">"}, {"value-of": {"parts": [{"capture": {"group": 2}}]}}, {"text": "</pair>"}]}]}
```
```text input encoding=ISO-8859-1
name=café
```
```xml output
<pair key="name">café</pair>
```

Where nothing settles it and the input is not UTF-8, Stroom cannot tell one single-byte encoding
from another, so it reads the input as UTF-8 all the same, and says so once, naming the first byte
that is not UTF-8. The same input with `auto`:

<!-- example: latin-1-read-as-auto -->
```json project
{"name": "latin", "version": 5,
 "source": {"encoding": "auto"},
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "pair", "mode": "line",
   "match": {"regex": {"pattern": "(\\w+)=([^\\n]*)\\n"}},
   "body": [{"text": "<pair key=\""}, {"value-of": {"parts": [{"capture": {"group": 1}}]}},
            {"text": "\">"}, {"value-of": {"parts": [{"capture": {"group": 2}}]}}, {"text": "</pair>"}]}]}
```
```text input encoding=ISO-8859-1
name=café
```
```xml output
<pair key="name">caf�</pair>
```
```text messages
WARNING The input is not UTF-8 (byte 0xE9 at offset 8 is not) and nothing says what it is, so it is read as UTF-8: what is not UTF-8 in it does not read as the characters it was written as. Declare the input's encoding in source.encoding.
```

The "é" is not UTF-8, so it is written as the replacement character, U+FFFD. Declaring
`iso-8859-1`, as above, reads it as written.

**Encodings of more than one byte a character other than UTF-8**, UTF-16 and the Asian legacy
encodings among them, are decoded to UTF-8 as they are read, before any template sees them. Their
positions are then positions in that UTF-8. Here a UTF-16 input announces itself with a mark:

<!-- example: a-utf-16-input-with-a-mark -->
```json project
{"name": "wide", "version": 5,
 "templates": [
  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "line"}}]},
  {"id": "00000000-0000-0000-0000-000000000002", "name": "pair", "mode": "line",
   "match": {"regex": {"pattern": "(\\w+)=([^\\n]*)\\n"}},
   "body": [{"text": "<pair key=\""}, {"value-of": {"parts": [{"capture": {"group": 1}}]}},
            {"text": "\">"}, {"value-of": {"parts": [{"capture": {"group": 2}}]}}, {"text": "</pair>"}]}]}
```
```text input hex
FFFE 6100 3D00 3100 0A00
```
```xml output
<pair key="a">1</pair>
```

**What a pattern matches is characters of the encoding.** A dot, a class or a literal matches only
well-formed characters; bytes that are no character of the encoding match none of them. To match
bytes as bytes, declare `raw`.

## Where output goes

Output leaves as it is made: each element, attribute and piece of text a body writes is handed on
to the next element in the pipeline at once. Nothing is held for the end of the input, and nothing
the project writes is parsed again. A project that writes elements hands on XML events; one that
writes only text hands on characters.

## What a run holds

The window bounds what a run holds of its input. What a project keeps itself (lists, maps and sets
it declares) is bounded by `max_sequence_entries` on its `source`, 100,000 by default: the most
entries all of the run's collections may hold between them. Past it, the run stops.

Two things Stroom keeps besides:

- **To say where each event and message came from**, Stroom keeps a little of the input's lines:
  the window and up to 256 KiB more for an input read in order; for a stored part, a checkpoint
  every 256 KiB of the whole part, about 100 KB for every gigabyte.
- **A project that applies templates to a group of a match**, rather than to the whole of it, has
  its groups kept as parts of the window they were found in, so that Stroom can say where in the
  input the templates applied to them matched. A value such a project keeps in a collection then
  keeps its window with it: memory can reach `max_sequence_entries` times `buffer_size`. A project
  that keeps few values, or applies templates only to whole matches, is not affected.
