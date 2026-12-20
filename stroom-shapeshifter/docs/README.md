# Shapeshifter: the author's reference

Shapeshifter is a Stroom parser. It reads an input of any shape (lines of text, JSON, XML,
Parquet, binary records) and writes Stroom's XML, or text, directly, in one step, using a
*project*: a configuration of templates that match the input and say what to write for it.

This reference describes what a project can do, chapter by chapter. Every example in it is run
by a test (`TestDocs`) exactly as Stroom's parser element runs it, so what an example shows is what
Shapeshifter does.

| Chapter | What it covers |
|---|---|
| [Input and streaming](01-input-and-streaming.md) | How a project reads its input: the window, what happens to content nothing matches, reading the input more than once, encodings, and how output leaves |
| [Native readers](02-native-readers.md) | Reading JSON, XML and Parquet with a reader: calling one, picking records by route, a record's values, walking a reader's items, and what a reader holds |
| [Matches and conditions](03-matches-and-conditions.md) | How templates are chosen: the kinds of match, how a mode's templates are tried, how many times a template matches, and the conditions it tests |
| [Writing a reader](writing-a-reader.md) | *For developers:* the contract a format meets to be called as a reader, with a worked example |

More chapters follow: what a template's body can do, and output and the editor.

## Reading an example

Each example is a project, an input and what Stroom produces from them: the output, and any
messages, one a line, each its severity, the line and column in the input it is about where it
has one, and its text. A project is shown as the JSON the editor's
Source tab holds. Every template needs an `id`, a UUID; the examples number theirs from one.

Each example is run twice, over an input read once in order, as a stream from an upstream element
is, and over a stored part, as Stroom's store gives one. Where the two differ, a block marked
`run=stream` or `run=part` is that run's alone. A project Stroom refuses to compile shows the
refusal, `text refused`, in place of output.
