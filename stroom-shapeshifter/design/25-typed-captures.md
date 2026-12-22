# Typed captures: a value knows its encoding, and nothing is transcoded until someone asks

Status (design 57, 2026-12-20): built (phases 1 to 3 built, audited and measured 2026-09-07, phase
4 the record); ruled 2026-09-04 (D43), §9 added and ruled 2026-09-07 (D50). Current for what a
captured value is and when it is transcoded. Amended since: the value's representation, by E43
(marked in §2 and §5) and design 51 §2 M5 (one `bytes` type for authors); `OutputSink.of` (§4),
removed by design 27 §6 ruling 8 (marked); §9.1's capture sources, by design 38 phase 4 and design
42 §8 ruling 6; the effective encoding of §2, by design 50 §17 C and §15 Q-P9. Ruled 2026-12-20 (design 57 Q9), not yet built: an unmappable character on output
(§4) keeps `?` and gains one WARNING per run. Read "progressive step" and `Steps.match` as the
parts of the match's sequence (design 38 §3b; D52) and "guard" as `conditions` (design 51 §2 M3).

**Amended E3 (the normalisation at capture) and design 17 §3.1's string
row, and took the capture half of E39. Engine only. Design 24's character sink declares UTF-8
through the interface's default (§4, phase 2); nothing in `CharacterSink` changed.**

Before phase 1 (built 2026-09-07) a captured slice of the input was converted to UTF-8 the
moment it was bound to a variable (`Level.normalise`, E3), and a slice of the *current* match
was converted on the way out by the template's encoding (`Refs.bytes`), while a stored value
was assumed to be UTF-8 already. That gave the engine one internal text form, which every
function, condition and comparison relied on. It also meant the engine could not write a byte
it read: under `raw`, the byte 0x93 left as the two bytes C2 93, and a binary payload captured
for pass-through was inflated on capture and re-encoded on write, twice, for nothing.
`TestEncodedInput.matchesWithARegexUnderRaw` pinned exactly that, and still passes: the two
bytes now leave the UTF-8 sink the same way, transcoded at the write.

The reason to change it is not capability and not efficiency; it is consistency with the type
model the engine already has. Design 17 §3.1 made the casting table the single source of
every conversion, and every other kind obeys it: an `Integer` is not rendered to decimal when it
is captured, an `Instant` is not formatted until someone asks for a string. `Bytes` alone is
converted eagerly, outside the table, at capture — a hidden cast applied to everything whether
or not anyone asks, which is why "the internal form is UTF-8" has had to be a rule every
consumer knows implicitly rather than a fact the value carries. The user's ruling: captures
are typed values like every other variable and parameter, cast when asked, by what they are.
Bytes that represent something other than text — a decoded payload, a binary field — stay
what they are until a cast says otherwise. The byte identity and the untouched pass-through
are what falls out of that, not the goal.

---

## 1. The rule

**A `Bytes` value carries the encoding its bytes are in.** Nothing is transcoded when a value
is captured, stored, bound or passed. A consumer that needs *text* asks the value for its
UTF-8 form, which is computed on first use and remembered. A *write* transcodes from the
value's encoding to the encoding the sink declares it accepts. For a UTF-8 feed and a UTF-8
sink, which is every fixture in the corpus, both steps are the identity and cost a reference
comparison, as `isUtf8Compatible` costs today.

That is the whole design. What follows is where the tag comes from, who reads it, and what
"the sink declares" means.

## 2. Where the tag comes from

*Amended by design 50 §17 C (2026-12-06) and §15 Q-P9 (ruled 2026-12-05): a template that declares no encoding reads what the templates handing it text read, the run's only at the root; a stream root's input is never transcoded, so the transcode row holds for byte templates only.*

| value | tag |
|---|---|
| a group of the current match — regex, delimiter, `All`, a progressive step | the template's *effective* encoding (`Matching.effective`: its E3 override, else the run's) |
| the output of a decode step — base64, hex, gzip, deflate — inside a progressive match | the same: the steps that follow already read those bytes under the template's encoding, so that is what they are |
| a literal — `text`, a `RefPart.Text`, a default value, a function argument | UTF-8 (they are Java strings) |
| a composite of parts (`Refs.resolve` for a condition, `CompiledRefs` for a body or a capture since phase 3), a key-value capture, a `Select` capture | UTF-8: parts are joined in their UTF-8 forms, as design 17 §3.1 says a multi-part expression is a string by construction |
| a function result | UTF-8, or a non-`Bytes` kind |
| under a transcode-family source (UTF-16, design 19 phase 6) | UTF-8: the stream was decoded whole before matching, so every slice already is |

**The one place the principle bends, named.** The transcode family — UTF-16, Shift_JIS,
ISO-2022-JP — is converted to UTF-8 *before* matching, so a capture under it is a slice of the
transcoded stream, not of the input. That is the byte matcher's limitation, not the value
model's: it lowers character classes for UTF-8 and the single-byte encodings and cannot match
those multi-byte encodings in their own bytes, so design 19 phase 6 decodes the stream whole
and accepts that spans are offsets into the decoded bytes (regex design 01 §4.0). The UTF-8
tag on such a
capture is truthful — those are the bytes it has — and it does not pretend to be the input.
Nothing in the byte-identity story depends on it: `raw`, UTF-8, ASCII and every single-byte
encoding reach the matcher as the bytes they were. Binary declared as UTF-16 is an authoring
contradiction, not a gap. The exit, should anyone need it, is the matcher learning UTF-16
natively (regex-module work) or original byte spans kept beside the transcoded ones, which
design 19 gave up as not worth it for encodings that never preserved offsets. The same is true
one layer up: on Stroom's `Reader` path the bytes were decoded before the engine was involved
and `ReaderBytes` makes UTF-8 from characters; the raw `InputStream` path (design 23 phase 1)
shows the engine the true bytes and is the one the parser element prefers.

`MatchResult` gets the encoding at construction — the three places that build one
(`regexMatch`, the delimiter match, `Steps.match`) all have `effective(template)` in reach —
and tags its groups (*as built: the builders tag each group; `MatchResult` itself is
untouched*). `normalise` is deleted; `bindCaptures` stores what the match gives it.

**`ASCII`, `AUTO` and `UTF_8` are one class for transcoding.** Today an ASCII-declared feed
passes bytes above 0x7F through unchanged, the documented garbage-in-garbage-out fast path.
Kept: a value tagged with any of the three *is* its UTF-8 form, and nothing decodes it by the
ASCII table on the way to text. The tag still records what was declared. *Spent by E43
(2026-09-08): the three collapse into one variant that carries no tag at all, so a value made
from an ASCII- or auto-declared feed reports `utf-8`. What is lost is which of the three the
author wrote, and nothing in the engine reads it — the tag's work is done by the UTF-8 form
and by the write. An `Instrument` sees the class, not the declaration.*

## 3. Who reads it

**Text.** `asString()`, `toString()`, `asNumber()`, `asInteger()`, `asBoolean()` all go
through the UTF-8 form: `new String(utf8(), UTF_8)`, where `utf8()` is the memoised
transcode. Every function in `Transforms`, every cast in `Comparisons`, the `matches`
condition's subject, `distinct`'s key, the `preview` in a strict-values message — none of
them change, because each already asks the value for a string. The casting table's first
row reads "decode by the value's encoding" and means the same thing it did.

**Equality and ordering.** `Bytes.equals`/`hashCode` compare the UTF-8 forms; two values with
the same tag and the same bytes short-circuit. `Comparisons.compare` is unchanged but for its
`Bytes` fast path, which now compares the UTF-8 forms.

**Writes.** One seam, `Output.write(sink, value)`: `sink.write(value.bytes(sink.encoding()))`.
`Refs.resolve`, `CompiledRefs.write` and `emit` all go through it. *As built (phase 2): the seam
is `TypedValue.bytes(Encoding)`, called with `sink.encoding()` at the six writes — three in
`CompiledRefs.write`, the literal, the tokenize join and `emit` in `Body`; `Refs` builds values
for conditions and captures and never writes. After the record (2026-09-07), the seam object
this paragraph first drew: `exec.Output` pairs the sink with what it accepts once per sink,
where it enters a body — the run's own and a variable's buffer; a level's dispatch and a nested
apply pass the pairing down — and `out.write(value)` is the six writes; the record loop no
longer asks the sink.* The "only a local group converts; a stored value passes through" split —
E3's implementation, and correct, since every route into a store normalised — is deleted because
the value knows and the template need not: the rule moves from the caller's provenance to the
value's tag. Literal `text` ops hold a UTF-8-tagged value and take the same seam; for a UTF-8
sink that is today's byte copy.

**Instrumentation.** `Instrument.onCapture` receives the `TypedValue`, not a `byte[]` "already
normalised": `Instrument.NONE` then pays nothing, and a real instrument decodes as it likes.

**Stores.** Untouched. A store holds values; values hold their tags. `bindDense`, `Fold`,
`DistinctValues`, sequences (design 16) — none of them look inside a `Bytes`.

## 4. What the sink declares

`OutputSink.encoding()`, default `UTF_8`. `XmlByteSink`, `SaxEventSink` and design 24's
`CharacterSink` all declare UTF-8: their names, escaping and characters are UTF-8 by
construction, and an XML document in another encoding is not this design's.
`OutputSink.of(stream)` stays UTF-8. New: `OutputSink.of(stream, encoding)` — for UTF-8 the
`XmlByteSink` as now; for anything else a plain byte sink that writes what it is given and
refuses structure with `StructureException`, since an element name has no bytes in `raw`.
*(Overtaken: design 27 ruling 8 deleted `OutputSink.of` two days after this was written, so
that the root package has no dependency on `output`; see the as-built note.)*

*Ruled 2026-12-20 (design 57 Q9), not yet built: an unmappable character on output still becomes `?`, with one WARNING per run at the first place.*

**Transcoding into a sink** is `Encoding.encode(decoded)` where the tags differ, with the
UTF-8-compatible class collapsed to identity. Into `raw` or Latin-1, a character above 0xFF
becomes `?`, which is `Encoding.encode`'s existing rule and the authored case: only a literal
can put one there, since a `raw` capture never has one. On the transcoded path a UTF-8
sequence split across two writes cannot occur, because a value is written whole; the
structured sinks keep their carry, since a UTF-8-tagged capture is a byte-regex slice that
can end mid-sequence (design 24 §3).

**The byte identity** is then: a `raw` template's capture, written to a `raw` sink, is the
bytes it matched. Same for Latin-1 into Latin-1, Windows-1252 into Windows-1252. The
reversible byte-to-code-point mapping that made `raw` "lossless" is still what a text
function sees; it is simply not applied when nobody needs text.

*As built (phase 2, 2026-09-07):* the seam is `TypedValue.bytes(Encoding)` — the UTF-8 form
for a UTF-8-compatible target, the value's own array when the tags are equal, else through
text with `Encoding.encode` — and every write into a sink calls it with `sink.encoding()`:
the three in `CompiledRefs.write`, the literal, the tokenize join and `emit` in `Body`. A
literal is a UTF-8-tagged value now (`CompiledOp.Text`, `CompiledRef.Bytes`), not bytes
encoded once, since the sink decides its bytes. A non-`Bytes` kind into a non-UTF-8 sink
renders through text in the target's encoding rather than as ASCII, which a UTF-16 sink
could not take. `OutputSink.write(String)` encodes in the sink's encoding. The plain byte
sink is `output.ByteSink`. There is no factory: the phase built the two of §4 and its audit
found them reinstating the package cycle design 27 ruling 8 had removed, with the
one-argument form uncalled, so both went — a caller names the sink, `new XmlByteSink(out)` for
UTF-8 and `new ByteSink(out, encoding)` for anything else. A `ByteSink` declared ASCII, AUTO or
UTF-8 receives the UTF-8 form: the class is one encoding for writing, as §2 says for reading,
so a literal above 0x7F into a sink declared ASCII is its UTF-8 bytes, not `?`. A literal into
a non-UTF-8 sink is transcoded through text on every write, as `CompiledRef`'s javadoc now
says; a memo per target would be a cache on the value and is not this phase's.

## 5. The value itself

`TypedValue.Bytes` is a final class rather than a record (phase 1): `value`, `encoding`, and
a `utf8` filled at construction under a UTF-8-compatible tag, else on first use (the run is
single-threaded; no volatile). *Superseded by E43 (2026-09-08): `Bytes` is a sealed interface
over `Utf8Bytes`, which holds the array alone because its UTF-8 form is itself and its encoding
is its class, and `EncodedBytes`, which keeps the three fields and the lazy memo. The
conversions moved onto the variants, shared as defaults where the answer is the same.*
`TypedValue.of(byte[])` is
gone — a caller must say what its bytes are — and `of(String)` tags UTF-8. `asBytes()` returns
the bytes as tagged; the places that used it to write use `bytes(sink.encoding())`, and
the places that used it as "UTF-8 bytes" use `utf8()`. *As built:* the callers of `asBytes()`
that remain are `Level`'s two hand-offs of the content to the body and `Steps.bytes`, a step
output fed to a codec — both rightly raw.

## 6. What does not change, and is pinned

- **The corpus.** Every fixture declares `utf-8` or `auto`; every sink is UTF-8. Identity end to
  end; 68/68 must stay 68/68 with no golden touched.
- **`TestEncodedInput`, the nineteen that predate this design.** Latin-1 and Windows-1252 read
  and written as UTF-8;
  the per-template override; UTF-16 transcoded whole; the two refusals (a transcode-family
  override, any override under a transcoded source); `matchesWithARegexUnderRaw` — still the
  UTF-8 of U+0093 and U+00E9 between the literal brackets, into the UTF-8 sink it uses. These
  pin that "transcode at use" produces what "transcode at capture" did.
- **New pins.** *Phase 1, built:* a `raw` capture is stored as the two bytes it matched,
  tagged `raw`, not their UTF-8 image; a value captured under one template's encoding and
  written by another with a different one is right (the case the deleted split answered by
  provenance, now answered by the tag); the UTF-8 form is computed once per value and is the
  value's own array under a UTF-8-compatible tag (an identity pin — `Encoding` is an enum, so
  a counting encoding cannot be written); bytes are equal when their text is. *Phase 2,
  built:* a `raw` capture into a `raw` sink is the input's bytes (0x93 0xE9 out as 0x93 0xE9, the
  literal brackets around them); Latin-1 into Latin-1 likewise; a literal above 0xFF into
  `raw` is `?`; structure into a non-UTF-8 sink is refused.

## 7. Phasing

*Rewritten 2026-09-07. As first written this section argued for landing before design 24, so
that 24's exact-fixture pins would be taken once against the final write path. The deferral
went the other way and design 24 is built; its `CharacterSink` declares UTF-8 and decodes
UTF-8 bytes to characters, which is what it did after phase 2 too, so nothing was redone.
Each phase is audited before the next, and each is gated on the corpus and `TestEncodedInput`.*

**Phase 1 — the tag.** §2, §3, §5: `Bytes` with its encoding and memo, `MatchResult` tagging,
`normalise` and the provenance split deleted, `Instrument.onCapture(TypedValue)`, the
casting-table row and E3's entry amended. *Test:* corpus and `TestEncodedInput` unchanged; the
provenance pins.

*Built 2026-09-07. As designed, with five things to note. `TypedValue.of(byte[])` is replaced
by `of(byte[], Encoding)` and `utf8(byte[])` — the second for bytes that are UTF-8 by
construction: a literal, a composite, a variable's buffer, a function's argument. `utf8()` on
the interface is the UTF-8 form of any kind, the memo for `Bytes` and the ASCII rendering for
the rest; every write and every join goes through it. The encoding left the two resolvers,
the conditions and the body interpreter as a parameter — fifty-two pass-throughs in `Body`,
the run's two prologue and tail calls, the level's two hand-offs to the body and its guard —
because nothing below the match builders needs to know it any more; `Body` keeps the run's
encoding for the nested dispatch. `Refs.bytes` went rather than moved (E39's note). The
delimiter splitter, the regex match and the whole-content match take the template's
effective encoding at the call and tag every group; the step matcher already had it.
The "counting encoding" pin of §6 is an identity pin instead, `Encoding` being an enum:
`utf8()` returns the same array twice, and the value array itself under a UTF-8-compatible
tag. Gate: engine 570 (566 and the four new pins), pipeline 154, app 5, xmlbench compiles,
checkstyle clean; every corpus golden and all nineteen encoding pins unchanged.*

*Audited 2026-09-07, one reviewer over the code and one over the documents. Code: no
defect; every construction site's tag checked against §2's table, every consumer through
the tag, the two old paths and the new one shown byte-identical for every configuration.
Fixed: a `@param` in `Level` and `Refs`' class javadoc still describing the split; a second
blank line after four licence blocks; an ASCII case added to the identity pin; the memo's
comment now says why the two instances shared across runs are safe. And one change the
audit did not ask for: the memo is filled at construction when the tag is UTF-8-compatible,
so `utf8()` on the common path is a field read with no branch — a targeted probe of four run
rows had read two to three per cent down, the error bars overlapping, and the
branch was the one cost the phase had added to every write. Documents: §3's write seam and
§5's factories marked as phase 2 where they are; the `asBytes()` checklist rewritten as
built; §6's pins sorted into built and phase 2; the intro moved to the past tense; design
17 §12 rewritten, having said the conversion boundary was where it was; E3's amendment
moved below its resolution in the ledger's form; E39's two notes merged.*

*Measured 2026-09-07, four run rows against the commit before the phase (`d383bd31b0`), the
files under `design/benchmarks`, `…-run-rows-f<forks>.json`. Three forks at the phase commit
read `apache_httpd` −1.1%, `csv_header` −2.2%, `progressive` −3.5%, `win_sec_xml` −2.6%, the
error bars overlapping on every row. Five forks after the memo change read `apache_httpd` and
`win_sec_xml` flat, `progressive` −2.1% and `csv_header` −4.5% with every new fork below every
base fork — real. The cause was on the delimiter path: three values per field where the old
record had cost the same three allocations but eight bytes less each. `Splitter` now makes
one value where two groups are the same bytes (`810d3a8b24`), one object per field fewer than
before the phase; five forks read `csv_header` +0.2%. `progressive`'s reading was its known
spread (design 27 phase 1): two of five forks collapsed to 299–317 against 350, and eight
forks a side, run back to back, read +0.1%. No regression stands.*

**Phase 2 — the sink declares.** §4: `encoding()`, `of(stream, encoding)`, the plain byte
sink, the write seam. *Test:* the identity pins; the refusal; `Encoding`'s class comment
corrected — it says `raw` "survives a round trip", which was true of the mapping and false
of the bytes, and is now true of both.

*Built 2026-09-07, as §4's as-built note records. Pinned: `raw` into a `raw` sink and Latin-1
into a Latin-1 sink are the bytes matched, the literal brackets around them; a literal above
0xFF into `raw` is `?`; an element into a non-UTF-8 sink is the run's FATAL, naming the
refusal; and `bytes(target)` at the value — the memo for the UTF-8 class, the array itself
for its own encoding, `?` for what the target cannot express, a number rendered in the
target's encoding. `Encoding`'s class comment and `isUtf8Compatible`'s javadoc say what is
true now. Gate: engine 575 (570 and the five new pins), pipeline 154, app 5, xmlbench
compiles, checkstyle clean; no golden moved.*

*Audited 2026-09-07, one reviewer over the code and one over the documents. Code: no defect
in the seam — every write into a sink through it, the kind-by-target table right, literals
tagged at both construction sites; the finding was the factories, which put the root package
back in a cycle with `output` that design 27 ruling 8 had removed, the one-argument form
uncalled — both deleted, the pins naming `ByteSink`. Fixed: `CompiledRef` and `CompiledRefs`
still calling a literal pre-encoded bytes; a double blank line; `Encoding`'s two-boundaries
sentence; Windows-1252 into Windows-1252 pinned, the tags-equal path through a JDK charset.
Accepted notes: the structure-refusal pin proves only that a `ByteSink` keeps the interface's
refusal, the message and the FATAL being older; `Encoding.encode` turns a character above
U+FFFF into two `?`s, a rule older than this phase that literals now reach. Documents: §3's
seam and §5 brought to as-built; §4's factory sentence marked overtaken and the carry sentence
scoped; the status block, design 24's two sentences and the engine README's sink list brought
to the present; the phase 1 measurement's phrasing corrected against the files (error bars
overlapping, not "inside the interval"; back to back, not interleaved; 299–317); the
benchmarks README told what a `run-rows` file is; D42 pointed here. Gate: engine 576 (575 and
the Windows-1252 pin), pipeline 154, checkstyle clean.*

*Measured 2026-09-07, four run rows at five forks against the phase 1 commit (`35515569b0`),
files under `design/benchmarks`. At the phase commit: `apache_httpd` +0.2%, `progressive` +0.1%,
`win_sec_xml` −0.6%, `csv_header` −3.2% (forks 190–200 against 198–205). With the seam testing
UTF-8 itself first (`80dd6ca2ea`), two rows again: `apache_httpd` −0.8% with one collapsed fork,
`csv_header` −2.9% (forks 190–206 against 199–211), the fork ranges overlapping both times and
the error bars the second. The cost is the query every write now makes — `sink.encoding()`
through the interface, then `bytes()` — on the row that writes five times per field, three of
them literals, and little else; the other rows do not see it. Accepted as the declared sink's
price, about three per cent on that one row within its spread; the exits, if it compounds, are
to ask the sink once per body call rather than per write, or a `utf8()` flag on the sink. Phase
3's gate measured the capture rows, not this one, so `csv_header` stands on these two files; the
full-suite gate re-reads every row.*

**Phase 3 — the compiled capture and its cast.** §9: `CompiledCapture` built once per binding
by the compiler, the `select` and key-value sources through the compiled reference, the `as`
field read, written and applied at bind. `Refs` loses its capture callers; E39 narrows to
conditions. *Test:* corpus unchanged (every fixture's captures are uncast, and a `select`
capture through the compiled reference must give what the authored walk gave); §9's pins.
*Benchmark:* the compile rows and the run rows of the workloads whose configurations carry a
`select` or key-value capture, three forks, against the phase 2 commit; a regression beyond
its interval blocks the phase (design 27 ruling 4's gate).

*Built 2026-09-07. `CaptureBinding` gains `as`, read and written as `"as"` beside `select`
with the cast vocabulary's readers, refused by name for a label the vocabulary lacks;
`CompiledCapture` in `compile` holds the name, the source and the cast, built once per binding
by `Compiler` and carried on `CompiledTemplate`; a step's output is its group index plus one,
so the run has two sources to read and one to name. `Level.bindCaptures` walks the compiled
list: a `select` or key-value source resolves through `CompiledRefs`, `Refs` losing its last
capture caller; the cast is `Comparisons.cast` at bind, `string` then filling the memo; a cast
that fails removes the slot as an unmatched capture does, for a key-value binding too. The
authored bindings stay the compile-time checks' (`ReferenceCheck`, `Compiler.refuseCaptures`)
and the level's first-match clearing's. Pinned in `TestCaptureCast`: an `integer` capture
compares natively with no cast on the operand where the uncast bytes are cross-kind and
false, `double` and `number` likewise; a cast that fails is absent — `exists` false, a
`value-of` empty, the record's own slot rather than the one before; `boolean` is the lexical
reading; `date` orders on the timeline where a string would not; `string` under Windows-1252
reads as text; a `select` composite and a key-value binding through the compiled reference
bind what the walk bound, the cast on the key-value's value; an unknown cast label refused.
The eager fill of `string`'s memo is a call the code makes and is not observable without
reflection; the code is its pin. Gate: engine 583 (576 and the seven new pins), pipeline 154,
app 5, xmlbench compiles, checkstyle clean; every corpus golden unchanged — no fixture casts
a capture, and the corpus's 338 `select` and two key-value captures bind through the compiled
reference now.*

*Audited 2026-09-07, one reviewer over the code and one over the documents. The finding both
made: design 17 §8's comparison lint did not know a capture can declare a kind, so it warned
of an uncast reference on exactly the comparison the phase pins and said nothing of a text
literal against a declared kind; it reads the binding now and warns each way round, and the
pin covers both. Fixed: a duplicated `@param` block on `CaptureBinding`; javadoc in `Refs`,
`CompiledRefs`, `Cast` and `Instrument` that still had captures on the authored walk or `DATE`
refused; the level's unreachable arm named; `CompiledCapture.compile` package-private; the
composite pin given the stored variable's previous value. Accepted notes: a composite
`select` allocates one more value per bind than the walk did, wrapped and unwrapped through
`CompiledRefs`; a matched-but-empty group is a tombstone uncast and absent under a cast, so a
bare read of the latest slot after a failed cast is the record before's (§9.1 says so now).
Documents: §9.1's absence under E19 and the instrument; §9.2's `resolve`, not `resolveValue`,
and `Refs`' remaining callers; §9.3 as pinned; the phase 2 measurement's phrasing; design 17's
cast consumers and lint; design 27's seam and E39 line; E39 narrowed; D49 landed; D50's third
answer. Gate: engine 584 (583 and the lint pin), pipeline 154, checkstyle clean.*

*Measured 2026-09-07, the compile rows and the run rows of the five workloads whose
configurations carry a `select` or key-value capture — `apache_httpd`, `ausearch`, `win_sec`,
`win_sec_strict`, `win_sec_xml` — three forks against the phase 2 commit (`8c315ac777`), files
under `design/benchmarks`. Compile rows: `win_sec` −2.2% with the fork ranges disjoint,
`ausearch` −3.0%, `apache_httpd` −1.2% and `win_sec_strict` −1.2% with the ranges overlapping,
`win_sec_xml` +1.7%. That is the compile doing what it did not before: a compiled reference per
`select` capture, seventy-eight of them in `win_sec`, built once so the run need not walk the
authored expression per match — E39's trade, taken here for captures. Run rows: `apache_httpd`
−0.5%, `win_sec_strict` +0.1%, `win_sec_xml` +1.9%, `win_sec` +4.6% on a collapsed base fork,
`ausearch` −2.7% at three forks and −0.8% at five, the ranges overlapping both times. The
compile rows pay one to three per cent on the capture-heavy configurations, inside the gate the
design set for them. *Read against the full suite (below), these run-row figures were measured
too narrowly to support the "no regression" they were written to say.*

**Phase 4 — the record.** E3 amended; E39's entry narrowed to conditions with the capture half
recorded here; design 17 §3.1's boolean bullet and §12; design 24 §2's sink sentence; E36
pointed at §9's slot for the binary readings; D43 cross-referenced from D13 and E3; this
design's as-built record.

*The seam object, after the record (2026-09-07).* Phase 2's measurement had left `csv_header`
about three per cent down, the query of the sink's encoding on every write. Asked whether that
could be resolved at compile time: no, the sink is not the configuration's (§8), but it is known
when a run starts and does not change, so it is resolved there, which is where design 26 binds
functions and the graph holds its matchers. `exec.Output` is §3's seam as first drawn: the sink
and its encoding paired by `Output.of(sink)` at the two places a sink enters a body — `Run` for
the root, whose one pairing serves the prologue, the tails, the root dispatch and every nested
level, and `Body.variable` for the buffer, once per evaluation — and threaded in place of the
bare sink through `Body`, `Level` and `CompiledRefs`, `Level.dispatch` passing it down;
`out.write(value)` is `sink.write(value.bytes(encoding))` with the encoding a field. Structure
still goes to the sink, which owns its rule. Not a flag on the sink: that would be a second way
to state what `encoding()` states. Gate unchanged: engine 584, pipeline 154, app 5, checkstyle
clean. Audited: no defect; the pairings are two, not the three first written, and `Run` keeps
one field for its sink. Measured, files under `design/benchmarks`: a first five-fork run against
the record commit was discarded, its base side having run while a gate held the other cores and
two of its forks collapsed; the clean run reads `apache_httpd` −0.2%, `csv_header` +0.6%,
`progressive` −1.4% (its spread), `win_sec_xml` −0.1% — the seam is neutral against the code
that queried the sink per write. Against the phase 1 commit, the comparison phase 2's paragraph
made, eight forks a side read `csv_header` −1.6% with the error bars overlapping (forks 196–210
against 190–203), half of the earlier reading and inside the row's own spread. So the seam is
the right shape and costs nothing; what it recovers is within the noise it was meant to recover.
*No regression stands on any row was this paragraph's conclusion and the full suite below
withdraws it: the seam is neutral, but the design it sits in is not.*

*Done 2026-09-07, each item as listed, most of them as the phase audits went: E3's amendment
with phase 1, E39 narrowed and design 17's bullets with the phase 3 audit, design 24's §2 bullet
rewritten to the present, E36 pointed at §9's slot, D13 pointed at D43, the status block saying
built. What this design leaves is in §8, E36 and now E43; what each phase measured is in its
paragraph above, and what the whole design costs is below — the phase figures are the narrower
instrument and the full suite is the gate.*

*Gated on the full suite, 2026-09-08.* The evening run the phases never had: `EngineBenchmark`
at its own fidelity — five forks, three warmup and five measurement iterations — over all eight
workloads and both the run and the compile rows, at three points, the files under
`design/benchmarks` as `…-full.json`. **Design 25 costs one to four per cent on the run rows.**
End to end, yesterday's built state (`a9ca4f2853`) against the merge (`a46bc6e4ca`): `ausearch`
−3.1%, `progressive` −2.2%, `apache_httpd` −2.1%, `csv_header` −2.1%, `win_sec_strict` −1.5%,
`regex_lines` −1.3%, `win_sec` and `win_sec_xml` −0.6%, five of the eight outside their
intervals; the compile rows are flat to better over the same span, D48's removal having taken
a per-template walk out of the compiler.

Split at the middle point the two halves disagreed implausibly — the removal and the rename
appearing to speed run rows they cannot execute — so the sequence was suspected of drift and
an interleaved control run: the two endpoints alternating round by round, four rows, five
forks, three rounds (`…-interleaved-r<n>.json`). Twelve of twelve readings negative, which
drift does not produce: `csv_header` −3.8% (−2.7, −3.7, −4.8), `progressive` −2.4%,
`apache_httpd` −1.4%, `win_sec_xml` −0.9%. The cost is real, and the split reading was drift
on top of it.

Where it comes from: allocation per operation rose 6.1% on `apache_httpd` and 2.2% on
`csv_header` (`…-alloc.json`), which is the tagged value — three fields where the record had
one, allocated per group per match, the engine's hottest allocation (design 10's row). §5 said
the value would hold more and phase 1's own deferral argument said the same; this is that,
measured. The eager fill of the memo, the one change made outside the design, was tested
against a lazy variant interleaved over three rounds and is not the cause: the signs wander and
the spread exceeds the effect. The seam is not the cause either, being neutral against the code
it replaced.

**What it does not change.** The design was ruled on consistency with the type model (D43),
not on speed, over an explicit timing objection that the user overruled with the argument the
record keeps. Correctness is unmoved: the corpus, the encoding pins and every golden are as
they were. The cost is now E43's, with the exits named there; recovering it is not this
design's to do, and unpicking a ruled design over one to four per cent would be the wrong
answer to a measurement.

**The method, recorded because it failed.** Each phase was probed against its adjacent commit
on four or five rows at three to five forks, and each probe read overlapping intervals as
neutrality. Adjacent-commit probes on a subset are for steering, not for gating: they cannot
see a cost spread thinly across every row, and a sequence of them accumulates a conclusion
none of them measured. Where a reading has to be trusted, interleave the two sides and take
the sign, as the control above did.

## 8. What this does not decide

- **A binary vocabulary.** Length-prefixed framing (take N bytes where N was just captured),
  integer fields with endianness, slicing a captured value by offset, and a Stroom element in
  the writer role that holds destinations and writes bytes. Those are what a JPEG needs and
  DS3 cannot do; this design makes the *carrier* right for them and stops. Filed as E36. §9's
  `as` slot is where the binary readings go when E36 adds them — an integer of a declared
  width and endianness beside the decimal parse — and E36's framing step needs the captured
  integer §9 provides.
- **Re-tagging.** A cast that reads a capture's bytes under a named encoding other than the
  template's — the bytes stay, the tag changes. The natural sibling of `as` and small; it
  belongs with E36's vocabulary, since nothing in the corpus needs it and the template's
  `encoding` override covers the text case.
- **A cast on a variable.** A `variable` is a value its body wrote, `Bytes` tagged UTF-8 (D46);
  the same `as` slot would fit it. Not asked for; the transforms already bind typed values by
  name, which is what a variable holding a number is for.
- **Capture elimination.** §9's cast is paid per match whether the capture is read or not,
  as the group copy is today (design 10's row, E10). Elimination would skip both for an unread
  capture and is E10's, not this design's.
- **An `output.encoding` field in the project.** The sink decides; a runner or command line
  may read a project field to choose the sink later. Not modelled here.
- **XML sinks in other encodings.** `XmlByteSink` is UTF-8; a declaration in the prolog and a
  transcoding serialiser would be a separate change nobody has asked for.
- **A separate "binary" kind beside `raw`.** `raw` already means bytes with no text meaning;
  a second kind would exist only to be told apart from it.

## 9. The capture declares what it is

*Added 2026-09-07 on the user's direction: a capture is a variable like any other, so it
should be able to say what kind it holds — and say it once, at bind, rather than have every
consumer convert. Ruled 2026-09-07 (D50), every question as recommended.*

### 9.1 The field

A capture binding gains `as`, the cast vocabulary the engine already has on a condition's
operand, a `sort`, `min` and `max`: `string` | `number` | `integer` | `double` | `boolean` |
`date` (the kinds and the two typed casts named as XSLT 2.0 names them, D49). Absent means no
cast: the value is `Bytes` as phase 1 leaves it, carrying its tag (§2) — not, as it was under
E3 before phase 1, converted to UTF-8 at bind.

```json
{"capture": {"name": "size", "select": {"group": 2}, "as": "number"}}
```

**Semantics: design 17 §3.1's table, applied at bind.** The captured bytes are decoded by their
tag and read as the kind named; the store holds the result — an `Integer` or `Double` for
`number`, whichever the text is, an `Integer` for `integer` and a `Double` for `double` (absent
if the text is not that), a `Bool` for `boolean`, an `Instant` for `date` (the ISO-8601 reading;
a format is `parse-date`'s business, as it is everywhere else). Every consumer then sees the
kind and never converts: a `greater-than` against a number literal compares natively under
design 17 §8's strict rule with no `as` on the operand, `sort` orders on the timeline, `sum`
adds without a parse per record.

**`as: string` is the memo filled eagerly.** The value stays `Bytes`, tagged UTF-8, with its
UTF-8 form computed at bind rather than on first use. For a UTF-8 feed that is the identity
and costs nothing; for a Windows-1252 or `raw` feed it is E3's conversion, now chosen by the
author for the captures that will be read as text rather than applied to all of them. This is
the optimisation the user named: the author decides where the conversion happens, and a
capture nobody reads as text is never converted.

**A cast that fails is absent** — the same answer the table gives an operand: the store slot is
removed as an unmatched capture's is, `exists` is false, a reference to it resolves to
nothing, and a comparison against it is false. Not a run-time error: a field that is
sometimes not a number is ordinary input, and the author who wants to know has `exists` and
`emit-error`. The instrument is told of the value bound, as for any capture; an absence, as
for an unmatched group, is not reported. Absent means the record's own slot: a reference that
names no match index still reads the latest slot that holds a value (E19), so a bare `exists`
on the record after a failed cast can be true of the record before — the pin reads the
current slot by index for that reason.

*Amended by design 38 phase 4 (2026-09-16) and design 42 §8 ruling 6 (amended 2026-11-26): `step` and `field` are no longer capture sources; a record's field is read as a label, and is not refused.*

**Which sources.** `group` and `step` cast the slice. `select` casts the composite, which is
UTF-8 by construction (§2), so its cast is the table's `Bytes` row on UTF-8 bytes. Key-value
casts the value, not the key: the key is a store name and is text by definition. `field` stays
refused at compile time.

### 9.2 The compiled capture

Before phase 3, `Level.bindCaptures` switched on the authored `CaptureSource` per match: a
`group` or `step` read a group directly; a `select` or key-value capture resolved its
`RefExpression` through `Refs`, walking the authored parts on every match, while a body's
references were compiled once by design 10's change 3. E39 named that as the capture half of its
row. The cast needs a place to live that is decided once, and that place is the same object E39
wanted.

**`CompiledCapture(name, source, cast)`**, built by the compiler once per binding, in the
`compile` package beside `CompiledOp`: the source is a group index, a step's group index, a
`CompiledRef` for `select`, or a pair of them for key-value; the cast is the `Cast` or null.
`CompiledTemplate` carries the list. Binding a capture is (*as built*): take the value (a group
by index; a reference through `CompiledRefs.resolve`, the UTF-8 bytes the walk gave, so a
select's kind and tag are what they were), apply the cast, or none; store or remove. `normalise`
went in phase 1; after this phase `Refs` has no capture caller, and its remaining callers are
`Conditions`' and the lookup `CompiledRefs` shares — E39's other half, which this design does
not take because conditions are not captures and their compile is still the measurement E39
owns.

**What does not move.** The `Store`, `VarRegistry`, the per-template capture-name
registration, the dense binding for sequences (design 16), and the instrument's contract
beyond the value's type (§3). The lint that checks capture names against reads
(`ReferenceCheck`) reads the authored binding as before; the compiled capture is the run's.

### 9.3 Pinned

*As pinned (`TestCaptureCast`, 2026-09-07):*

- An `integer` capture compared with `gt` against a numeric literal, no `as` on the operand, is
  true where the bytes read `"10"` and the literal is `9` — and false uncast, since the
  comparison is cross-kind (design 17 §8); `double` and `number` likewise. That lint knows a
  declared kind: no warning for that comparison, and one for a text literal against a declared
  kind. - An `integer` capture whose bytes are not a number is absent: `exists` false and a
  `value-of` empty, at the record's own slot, which the pin reads by index (the E19 note in
  §9.1). - A `string` capture under a Windows-1252 template reads as its text. That its UTF-8
  form was filled at bind is not observable without reflection; `Level.cast` is that pin, by
  reading. - A `date` capture orders on the timeline: `"2026-01-02T00:00:00+01:00"` is less than
  `"2026-01-01T23:30:00Z"` where a string comparison would not say so — pinned with `lt`, the
  same spine `sort` uses (design 17 §8). - A `boolean` capture takes the lexical reading: `"1"`
  is true, `"yes"` is absent, `"false"` is false. - A `select` capture and a key-value capture
  through the compiled reference bind what the authored walk bound: the corpus, and a pin with a
  composite of a group, a literal and the stored variable's previous value, the cast on the
  key-value's value. - The round trip: `as` reads and writes through `ReferenceJson`,
  `TestEveryVariant`'s one of everything carries it, and an unknown cast label is refused by
  name as `Cast`'s other readers refuse it.

### 9.4 Questions for the ruling — all four ruled 2026-09-07, each as recommended (D50)

1. **A failed cast at bind:** absent, as the table says (*recommended*), or a `FATAL` message
   naming the capture and the bytes. Absent keeps the table the single source and treats a
   non-numeric field as input, not error; `emit-error` under `exists` is the author's way to
   make it one.
2. **`as: string`** fills the memo at bind (*recommended*) or is a no-op that documents
   intent. Filling is the optimisation asked for and is free on UTF-8.
3. **E39's capture half** comes here (*recommended*) or E39 stays whole and phase 3 casts
   inside the interpreted walk. The compiled capture is where the cast lives; doing it twice
   is the only alternative.
4. **Order:** phases 1–4 now, E36 after (*recommended*); or phase 3 waits for E36 so the
   binary readings arrive with the slot. E36 has no design yet and needs phase 3's `Integer` to
   frame a take; the slot should exist before the readings do.
