# stroom-shapeshifter-pipeline

The adapter [D10](../design/00-decisions.md) named on 2026-08-17 and
[design 21](../design/21-sax-bridge-plan.md) phase 0 created on 2026-09-03: the one module that
knows both `stroom-pipeline`'s parser contract and the Shapeshifter engine. The engine stays
Stroom-free; this is where a configuration becomes a pipeline element.

`ShapeshifterParserFactory` holds a project's `CompiledProjects`, compiled once for each reading
it is asked for (design 32), and hands out `ShapeshifterParser`s, each an `XMLReader`
(`ShapeshifterReader`) over the engine. The reader settles the input's encoding first, from a
byte-order mark, the declaration, the feed or a window of the input, and then runs the project
straight into a sink: events for a project that writes structure, characters for one that writes
text (designs 22 and 24). Nothing is buffered and nothing is parsed again. A project that seeks in
its input is handed a part of Stroom's store where it lies, or a copy Stroom makes in a temporary
file and deletes after (`InputCopy`, bounded by `stroom.shapeshifter.spillLimit`; design 51 M1).
The engine's messages are reported after the events, each at the line and column in the input it
is about: the content it could not match, or the match whose body said it (design 53 W3); `TestDocs` runs the
author's reference (`../docs`) through this element.

Phase 1b made it a Stroom service module: `ShapeshifterDoc` (in `stroom-core-shared`, so the
explorer and the client can see it) with its store, serialiser and REST resource;
`ShapeshifterParserFactoryPool`, compiled configurations keyed on the document; and the
`ShapeshifterParser` element, `DSParser`'s shape exactly. `ShapeshifterModule` binds the
services and `ShapeshifterPipelineElementModule` the element; `CoreModule`, `CliModule` and the
test `MockServiceModule` install both. `TestShapeshifterParser` in `stroom-app` runs a migrated
configuration through a real pipeline and round-trips the document through import/export.
Every event the reader forwards carries the input position of the innermost running match at
the moment it was made, from a sparse index of the input's lines (`LineIndex`, design 51 M23), so
the `Locator` the pipeline's filters see points at the record that produced the event.
`ShapeshifterFilter` (design 22) is the same configuration in the middle of a pipeline: the
events it receives are written as the byte image an indenting `XMLWriter` would produce — the
contract a configuration is written against — into a bounded pipe the engine reads on a worker
thread, and the output is delivered as the engine emits it, the pipeline's thread draining the
worker's queue between the events it pushes, so both ends stream. `preserveWhitespace` on the
filter matches the input as it came — every character, no indentation — for a document whose
whitespace is its own. The editor's preview runs here too (`PreviewRun`, design 43).
