# Writing a reader

*For developers.* A reader (a **format**) lets a configuration read a structured input, Avro or
protobuf say, the way it reads JSON, XML and Parquet (see [Native readers](02-native-readers.md)).
This chapter is the contract a format meets: what it is given, what it must answer, and what it
may use. A format written from it needs no change to the engine, the model or the editor.

The worked example is `kv`, in the engine's tests:
`stroom-shapeshifter-engine/src/test/java/stroom/shapeshifter/engine/fixture/keyvalue/`. A line of
`key=value` pairs is a value, a map of its pairs. It is three small classes and the tests that a
reader must pass, and it uses nothing a format module may not.

## A format is a module

A format lives in a module of its own, `stroom-shapeshifter-format-<name>`, in the package
`stroom.shapeshifter.format.<name>`, with its library as its own dependency and nobody else's. It
may use, from the rest of Stroom:

- the seam, the package `stroom.shapeshifter.format.api`, which the engine's module holds;
- `TypedValue`, `StreamSource` and `Encoding`, the values it makes and the bytes it reads;
- `Route`, the routes it is given.

Its only public classes are its `RecordFormat` and, at most, a Guice module that registers it.
The engine's `formatSeam` task holds every format module to this, from its compiled classes, and
each format's `check` runs it.

Registering it is the only change outside the module, five lines:

| Where | What |
|---|---|
| `settings.gradle` | `include 'stroom-shapeshifter:stroom-shapeshifter-format-<name>'` |
| `stroom-app/build.gradle` | `implementation project(':stroom-shapeshifter:stroom-shapeshifter-format-<name>')` |
| `stroom-app`'s `CoreModule` and the test `MockServiceModule` | `install(new ...FormatModule())` |
| the pipeline module's test `InstalledFormats` | the module, so the pipeline's tests and the docs' examples can read with it |

The Guice module adds the format to the set every compile resolves names in:

```java
Multibinder.newSetBinder(binder(), RecordFormat.class).addBinding().toInstance(new KeyValueFormat());
```

## The three objects

| Object | Made | Holds |
|---|---|---|
| `RecordFormat` | once, by Guice | nothing: one serves every compile at once |
| `RecordReader` | once per dispatch, when its `apply-templates` compiles, or as the run goes for events handed on | what its templates read: routes and fields, fixed |
| `Records` | each time the reader is opened on a stream | one reading: its parser and its place |

A reader can be opened again before an earlier reading is done: a record's body may hand one of
its fields to a mode the same reader reads, JSON in a JSON string. So everything a reading changes
belongs to its `Records`, never to the reader.

## RecordFormat

| Method | Says |
|---|---|
| `name()` | the name a configuration's read gives as its `format`: `kv`, `json` |
| `access()` | `FORWARD` where it reads its bytes once in order, buffering what it must; `SEEKABLE` where it must seek, as Parquet reads its footer first. A project whose input a seeking format reads is handed a file or a stored part, never a pipe: in Stroom the input is copied first where it must be |
| `binary()` | true where no encoding describes its bytes: a read with it naming an `encoding` is refused, and a project that reads its input with it reads the input as stored |
| `takesRoute()` | whether a route means anything: where records are within each value read. `kv`'s values are flat, so it takes none, and a route given to it is refused |
| `options()` | the options it takes, each a `FormatOption`: a name, a type (`TEXT`, `INTEGER`, `BOOLEAN`) and help, which the editor renders as a form. None of the shipped formats takes one yet |
| `check(route, options)` | why a route or options are no good, in words for the author, or null. The default refuses a route where it takes none and an option it does not take; a format that checks more calls the default first |
| `checkRoutes(routes)` | why routes cannot be walked together, beyond what the engine already refuses (two routes that reach one value, or one inside another's) |
| `checkFields(fields)` | why field names are no good: XML refuses a prefixed name |
| `item()` | what a `for-each` over its events yields, in the singular, for messages: `line`, `row`, `value` |
| `reader(picks, options)` | the reader for one dispatch, given what the checks took |

A format that can write a record again as it stood, so that a template can copy it, says so with
`keepsRecords()`, `passing(...)` and `copiesAttribute(name)`; a format whose records have no form
as they stand (Parquet) leaves them at their defaults, and the engine refuses a copy of its
records.

## What a reader is given

A `Pick` is one route a mode's templates are at and what they read of the records there:

| Part | Is |
|---|---|
| `route()` | where the records are within each value read; `Route.ROOT` for the values themselves |
| `fields()` | the fields the templates name, in group order from 1, and how much of each they read |
| `record()` | whether a template reads the record whole as group 0 |
| `image()` | whether a template reads the record's text, `image()` |
| `item()` | whether this is a `for-each`'s walk: each record is an item, built whole as group 1 |
| `copy()`, `ordered()` | whether a template copies the record, or asks for an element's children in order |

A reader takes `RecordFields.of(pick)`, which numbers the fields and answers the questions a
reading asks of each record: which group a field fills, what is built of it, and whether the
record is an item or read whole.

Several picks are routes walked at once, in one pass. `Routes.of(routes)` is the automaton over
them: a reading asks it, at each value, whether a route ends there and which member or element a
route goes on into. Where nothing goes on, the value is passed over unbuilt.

## Opening a stream

`open(TypedValue.Stream stream)` is given the bytes to read, never held: the input, part of it, or
bytes held in memory. Read them through one of the seam's openers:

| Opener | For |
|---|---|
| `TextInput.records(stream, opener, forward)` | a text format's whole opening: a stream in memory whose text is UTF-8 read in place by the opener, any other read forward as `TextInput`, and a stream that cannot be opened answered as unreadable. JSON and XML open this way |
| `TextInput.open(stream)` | text read forward, as UTF-8, decoded as it is read where the stream says another encoding. Its `problem()` says why text ended early: bytes not in the encoding, or a source that ended short |
| `UncheckedInput.open(stream)` | bytes read forward, as they are |
| `WholeStream.open(stream, opener)` | the bytes held whole, up to `WholeStream.LIMIT` (256 MiB): in place where they are in memory already, else read into memory. For a format that cannot read forward |
| `stream.source().open(position)` | a seekable source, opened at any place as often as needed, for a `SEEKABLE` format |

A reader is made once per dispatch, from its `Pick`s; `new Picks(picks)` unpacks them into
routes and arrays by pick (the fields read, and whether a record is given its image, copied or kept
in order), which a reading takes into fields of its own. A format that nests stops at
`RecordReader.MAX_DEPTH`, so that building a record, which recurses, can go no deeper.

Opening is done in `open`, not later, so that a stream read once that has already passed its
start is refused at once (`IllegalStateException`), which the reader answers as
`Records.unreadable("...")`.

**Two kinds of failure.** Content that cannot be read is the record's problem: answer
`UNREADABLE`. A source that fails to read is the input's failure, and must end the run, not be
skipped as a bad record: the openers throw it unchecked, and a parser that catches what its input
throws must let it through.

## Records

`next(groups)` reads the next record into the level's array and answers:

| Answer | Means |
|---|---|
| `RECORD` (0), or a pick's index | a record, at that pick |
| `END` | no more |
| `UNREADABLE` | a record that cannot be read; `problem()` says why, in words for the author. The engine reports it, and under `ignore-errors` asks for the next: the reading must then go on past it or answer `END`, never the same record again. `kv` goes on to the next line; JSON and XML, which cannot find where the next record starts, answer `END` |
| `PASSED` | only from a `passing` reader: what it passed over, to be copied through |

The array is reused from one record to the next and is the widest pick's length: clear what you do
not fill. Then fill it as `RecordFields` says:

- an item: the whole value as group 1;
- else, where the record is read whole, the record as group 0;
- each field at its group. `RecordFields.fill(record, groups)` fills each from a map built whole.

`start()` and `end()` are where the record lies in the stream, so that messages can say where in
the input it was; `NOWHERE` where it has no bytes of its own (a row) or the offsets are not the
stream's (text that was decoded). `image()` is the record's text where a pick reads it, or null
where the format has none. `close()` lets go of everything the reading held, and is called however
the reading ended.

## Values

A reader makes the engine's values: `TypedValue.of(String)` for text, `new TypedValue.Integer(long)`,
`new TypedValue.Double(double)`, `new TypedValue.Bool(boolean)`, and `new TypedValue.Map()` and
`new TypedValue.List()` filled all the way down. An absent value is null. A value a long or a double
cannot hold exactly is its text, never rounded. A field the record has not got is absent.

## What a reader holds

At most a record: build only what `RecordFields` says is read, and pass over the rest unbuilt as it
streams past. Building every record whole and filling the fields from it, as `kv` does, is correct
and is the place to start; projection is the optimisation, and a reader adds it where records are
large. Bound anything a record can make large: a value's text, an image, a kept record. Past
`WholeStream.LIMIT` the record is unreadable, not the heap's problem.

## Testing a reader

Test the format as `TestKeyValueFormat` tests `kv`, through compiled projects: records dispatched
and read by label, the record whole as group 0, items walked, a record that cannot be read under
and without `ignore-errors`, text in another encoding, and a route or option refused. Then add the
format's section to [Native readers](02-native-readers.md), with examples, which `TestDocs` runs
through Stroom's parser element.
