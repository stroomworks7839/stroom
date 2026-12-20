# The fixture corpus

The engine's acceptance corpus. Its oracle is Stroom's own DS3
([D41](../../../../../design/00-decisions.md)); its ledger is a ratchet.

`status.txt` is the index and the ratchet. Every fixture the suite knows about has a line
there; nothing is discovered by walking directories, so a fixture cannot be vendored and then
silently ignored. `PENDING` does not mean "skip" — the suite asserts the fixture still fails,
so when a phase of the port makes one work the build breaks until the line is promoted.

## The three families

- **`legacy/`** — 19 vendored DS3 XML configurations plus three of ours (020–022 — design 21
  phase 0 and its audit, 2026-09-03), with their inputs, and golden output produced by
  **Java Stroom's own DS3**: since D41 (2026-09-03) every `.out.xml` here is a byte-for-byte
  copy of `stroom-pipeline/src/test/resources/TestDS3/`, and 020 to 022 were produced through
  the same harness. All twenty-one pass, byte for byte, since design 21 phase 3 (2026-09-04). One,
  `008_invalid_xml_FAIL`, has no golden output because its expectation is that the config is
  *rejected*; the Rust suite skips it, ours asserts the rejection.
- **`native/`** — 18 `project.json` configurations that reproduce the legacy configs in the
  modern format, reusing the legacy inputs and the same Stroom goldens. Fourteen are text
  configurations; four (003, 007, 009, 019) are structured — element, attribute, namespace —
  because a text configuration cannot trim as DS3 does or wrap as Saxon does, and those four
  are the migration's output, which this family's bodies always were.
- **`projects/`** — 46 end-to-end fixtures with their own inputs and expected output. Four
  read Parquet and are marked `ELSEWHERE`: the pipeline module's `TestParquetFixtures` runs
  them, since it has Parquet's reader and the engine's tests are kept free of Hadoop (design 42
  PQ4). It reads this ledger for them, so one marked to run elsewhere is not forgotten.

  Four more, `text_003…019`, are the text-output forms of the four structured natives, with
  the text path's own serialisation as their goldens: not Stroom's bytes, and not meant to be
  — they pin what a text configuration produces, so both output styles keep fixtures.

  Three beside those, `text_007_regex_dotall_exact`, `text_021_trimmed_values_exact` and
  `text_022_empty_input_exact`, prove the other direction: a text configuration *can* reach
  Stroom's golden byte for byte, given the instructions — `trim` and an `ne` test for
  the dropped attribute, `translate` for the entities, `string-length` + `add` +
  a `gt 80` test for Saxon's wrap (the sum counts the attribute names: `name` + value +
  25 for a `<data>`), and a `sequence` counted from the record template so the root can
  choose `/>` over `>` after the loop. Read them beside the structured natives for the cost
  D40 moved into the sink.

  Seven more sit beside them, each written to hold a feature the rest of the corpus cannot
  reach: `win_sec_strict`, `strict_kv`, `classify_alerts` and
  `lexer_tokens` for D36/E20's dispatch modes, `element_storm` for the sinks under load —
  a cheap match and twenty-one structural writes per record, where the corpus's other
  structured fixtures spend their time matching — `progressive_text_steps` for the pattern
  tree over text — tags, take-whiles, a take-until and a regex node, which the four binary
  `progressive_*` fixtures never reach — `library_parts` for the same line composed of parts
  the project defines once and names with `ref` (design 44 §3), the output byte-identical — and `log_sessions` for design/16 and /17 —
  iteration, grouping, keys, folds and value computation over delimited log lines. That last
  shape matters on its own: the catalogue in `stroom-shapeshifter-xmlbench` proves the same
  features against Saxon, but only over well-formed XML where no field is ever absent, and
  the first thing `log_sessions` did was find [E28](../../../../ISSUES.md) with an empty
  field.

  Three are design 42's native records (phase 1, 2026-11-28), read by the JSON reader the
  JSON format's module registers: `json_to_xml_native`, `json_to_xml`'s job with its match a `json`
  arm, over the same input and against the same golden, both copied and held identical by
  `TestNativeFixtures`; `json_in_log_line`, JSON found in each log line by a regex and dispatched
  to a `json` mode, one line of it malformed; and `xml_in_json_string`, XML held in a JSON string
  field and read by the byte path. Their goldens were checked by hand.

  Four are phase 3's, XML read by the XML format's module's reader (2026-11-29). Two are native twins,
  each over its original's input and against its golden, copies `TestNativeFixtures` holds
  identical: `xml_to_json_native`, each record's fields listed by name, the native way, where the
  original takes any name in document order, and each nested element walked as a map, and `win_sec_xml_native`, whose 55 regex extractors are reads of `System` and of each
  `Data` by its name, its 32 KB body the original's. `xml_in_json_string_native` sends the JSON
  string to an `xml` mode where 1e left it to the byte path, over the same input and under
  `ignore_errors`, where the original is not: the second
  payload's bare `&` is no XML, which the byte path read and the reader refuses, so that record
  is an error and its golden the original's without its fields. And `xml_markup_in_values` is
  the phase's reason: CDATA, a comment and entities in the values, a namespace prefix beside a
  default namespace of another URI, so that a name is its local name across both (X7), and an entry commented out, which a regex would find. Their goldens were
  checked by hand.

  The three Parquet ones are phase 2's (2026-11-29): `parquet_cities`, three rows of a file
  parquet-rs wrote, its input and golden as they have been since it was vendored;
  `parquet_nested`, a struct column and a list of structs, each dispatched to a `record` mode, a
  row with no list and one with an empty list among them, Snappy-compressed; and
  `parquet_logical_types`, each annotation design 42's PQ2 spells, a row of ordinary values and
  a row of edges, zstd-compressed. A fourth came with design 51 step 4f: `parquet_cities_walked`,
  `parquet_cities` with its events walked by `for-each`, each row an item read whole by `get`.
  The inputs of `parquet_nested` and `parquet_logical_types` are written by the Parquet module's
  `TestParquetFixtureInputs`, which checks that each reads as its generator writes it; their
  goldens were checked by hand.

  Three are design 51's walked twins (step 4f, 2026-12-15), each a native fixture's job with its
  reader's events walked by `for-each` rather than dispatched, over its original's input and
  against its golden, copies `TestNativeFixtures` holds identical: `json_to_xml_walked`, each
  top-level value an item whose fields are read by `get`; `xml_to_json_walked`, each root element
  an item, built whole and dispatched as a value to the native's own record templates; and
  `parquet_cities_walked`, each row an item read whole, run by the pipeline module's
  `TestParquetFixtures` beside its original.

## Beside the families: scenarios

**`scenarios/`** holds a configuration a test builds its own input for, and so has no input or
golden here and no line in `status.txt`. `scenarios/trailer_seek/project.json` is design 50's
E8: a trailer read at the end of a file, the dictionary it points at, and a header back at the
start. The engine's `TestOnlyTheEndIsRead` and `TrailerSeekBenchmark` run it over a test source
that holds nothing, and the pipeline's `TestOnlyTheEndIsReadFromTheStore` over a part in
Stroom's file store; it is one file so that both run the same scenario.

## Two things beyond output parity

**`*.messages`** — the message goldens. Comparing output alone leaves the warning and error
paths dark (two fixtures ship `.err` files in Stroom's format that nothing reads). Each legacy
fixture has a `.messages` file recording the severity and text of every message the engine
raises, in order. Test-side: it cannot change output parity, only add signal.

The `.err` files stay vendored beside them as external evidence, but they are *not* the
expectation. They are Stroom's format — `DS3Parser [2:1] ERROR:` with element paths and the
original XML — which the ported engine does not produce and is not being asked to. Where they
can be compared they now agree in count, severity and substance: `005`'s unmatched content is
character-for-character the same in both at ERROR, and `014` is exactly Stroom's three errors —
the alignment D34/E17 was for.

Recording those messages immediately turned up behaviour worth knowing about, none of it
visible to output comparison:

- **[E1]** `001_csv_with_header` warns that the whole body is unconsumed. Its first `<split maxMatch="1">`
  is a header template that is *supposed* to stop after one line, so any `maxMatch` template
  will trigger this. A false positive by construction.
- **[E2]** `011_ignore_group_errors` and `012_ignore_root_errors` — the two fixtures that exist
  to test that errors are ignored — both still emit a warning.
- **[E1]** `003_multiline_regex` raises 19 warnings on a fixture whose output is correct.

All three were artifacts of the ported dispatch model, and were resolved by D34/E17: the
goldens now record the DS3-shaped reporting — `001`, `011` and `012` are empty, and `003` holds
eleven true errors in place of nineteen false warnings. The bullets stand as what recording the
messages found, which is what justified recording them.

**Quarantine — now empty.** Four `projects` goldens were found wrong when the corpus was
first audited — generated from the engine's own output and never checked. All four have since
been diagnosed, fixed at the configuration, and re-frozen under review: `win_sec` and
`win_sec_xml` (E6, E16), `apache_httpd` (E7) and `xml_to_json` (E8). Every one was a
configuration defect. The evidence is in [ISSUES.md](../../../../ISSUES.md).

