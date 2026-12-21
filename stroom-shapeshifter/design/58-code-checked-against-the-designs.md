# Design 58 — The code checked against the designs

Status: check done 2026-12-20 (design 57 pass 2); §5.1 ruled 2026-12-20, every question as
proposed (§5.2). Steps 1 to 5 are built (§5.3, §5.5 to §5.8, 2026-12-20 and 21).

## 1. Why, and how

Design 57 made the designs say which of their text is current: a status line on each, a mark at
each replaced section, and the current model by topic at the head of `53-rulings-ledger`. This
design checks the code against that current text, so that each disagreement is either a bug or a
design to correct, and says which.

Method, a read-only run (20 Fable agents; nothing built or run, so every "holds" means the code and
a named test exist, not that the test was seen to pass):

1. **Check.** Ten agents, one per group of the index's topics (dispatch; matching and captures;
   conditions and values; variables; readers; encoding and locations; the buffer, messages and
   limits; SAX out and in; the compiled graph and instrumentation; the editor and walkthroughs),
   each took design 57's claims on its topics, skipped those now marked superseded, added what its
   index rows lacked, and found each claim's code (file and line) and the test that pins it.
2. **Verify.** Each disagreement went to an agent told to refute it: 27 of 29 stand (2 were
   sections already marked not yet true).

The raw result, every claim with its code, test and verdict, is `58-code-checked.json`.

## 2. What it found

| Verdict | Claims |
|---|---|
| holds, with a test | 329 |
| holds, nothing pins it | 32 |
| partly | 29 |
| pending (ruled, not built, and marked so) | 23 |
| not checkable (process, measurement) | 13 |
| differs, or missing | **0** |

**The code is what the current designs say.** No claim was found where the code does something a
current design forbids, or where something a current design requires is absent and unmarked. Of
the 27 disagreements that stand, 14 are the design's text behind the code, 7 are the code's, 5 are
both, and one is the author docs. All are low or medium; none changes what a configuration
produces except K1 (a column off by one) and K5 (two numbers' equality at the edges).

## 3. The answers design 57's rulings left to the code

- **57/Q5, may a mode hold more than one kind** (K14, K20). A mode that holds a path template holds
  only paths (and templates with no match, called by name, and the document's): a byte or value
  template beside a path is refused at compile, "a mode reads one kind" (`TemplateUses`
  `refuseMixedModes`, pinned). A mode with no path may mix byte and value templates: the value
  template is offered the value only while nothing of it has been eaten or excised. Both 51 §6.1
  and §11.4 4b1 state half of this; the correction is to the text.
- **57/Q6, substring.** `Ds3Migration` emits no `substring` (DS3 has none): what the ruling's
  "rewrite a version-3 configuration's calls" can act on is the hand-written projects of version
  3 or 4 (20 and 2 fixture projects, one editor story).
- **57/Q10, the limits.** Every limit the code enforces, with its default, its severity and its
  test, is in `58-code-checked.json` (group `buffer-messages`, first answer): `buffer_size`
  (20,000, minimum 4, FATAL); the step budget (FATAL); `max_depth` (64, ERROR, silent under
  `ignore_errors`); `max_sequence_entries` (100,000 **per run**, FATAL: design 35 §9 stands, 16's
  "per sequence" is the stale text); reader depth (500, FATAL or ERROR); the whole-stream limit
  (256 MiB, FATAL or ERROR); the kept-record limit (the same number in characters); Stroom's
  spill limit (10 GiB, ERROR, not run); the `bytes` limit (authored, FATAL); the filter's pipe
  (64 KiB, 1,024 events, back-pressure); the editor's bounds (1 MiB output, 100,000 frames, 10,000
  messages, 20,000 attempts, INFO). Severity is not uniform, which the table must show. Untested:
  the 20,000 default, the 256 MiB figure, the 20,000-attempt cap (and nothing tells the user of
  it), the client's two caps, `Ds3Parser`'s silent 100,000,000 clamp (in no design).
- **Tunnel parameters** (57 §6.1). Yes by mechanism: a name is one slot, a declaring template sets
  it and restores it on exit, so every execution beneath reads it. Limits: it is a declared
  variable, not a parameter; one declaration per name per configuration; recursion through the
  declaring template replaces it. Design 14's "tunnel parameters: gap" is too strong.
- **57/Q7, Q8, Q9, Q11, Q12, Q13** confirmed not built, as marked; the tests that pin today's
  behaviour and will need inverting are named (`TestContextFunctions#logAtFatalIsReportedAndTheRunGoesOn`
  for Q7; the drift guard is one test of one rung, and rungs 2 to 7 hold deliberately altered
  copies, so Q12 needs a stated normalisation per rung).
- **Instrumentation** (57/Q4). No compile path takes an `Instrument`; nothing sits between `Project`
  and `CompiledProject`. 55 §8's note calling D35's rewording "not yet done" is stale.

## 4. The disagreements

`Wrong` is the verifier's judgement of which side is at fault.

| Id | Group | Sev. | Wrong | Claim (where) | What the code does | Proposed |
|---|---|---|---|---|---|---|
| K1 | encoding-locations | medium | code | from, to and record number are reported to functions (line-from, line-to, col-from, col-to, record-no) from the same line index that locates events. (26 §6 phase 3 (its 'byte columns' divergence superseded by 51 M22)) | By reading, not run: locate(offset) counts the character starts before the offset and adds one. That is right where the offset is a character's first byte, which every match start is. 'to' is the match's last byte; where the match ends in a multi-byte UTF-8 character (and over a UTF-16 source transcoded to UTF-8) that byte is a continuation byte, the character's own lead byte is already counted, and col-to comes out one too high: for 'café' at columns 4 to 7, col-to gives 8. The Decoded index does not have this (it counts a character when its last byte arrives), and single-byte inputs cannot. The code is the more likely wrong side: M22 says a column counts characters, and the last character of the match is column 7; either LocationFunction should place the start of the last character or the UTF-8 index should treat an offset inside a character as that character's column. | Correct the code. Preferred: make the UTF-8 index answer for an offset inside a character with that character's column, so every caller of locate is right, not only col-to; that needs the byte at the offset (or stepping back over continuation bytes) in LineIndex's Utf8 path, at locate time only, so the counting hot path is untouched. Alternative, smaller: in LocationFunction (shared with SourceFunction) place the start of the match's last character rather than its last byte. Either way add a regression test that fails first: a real LineIndex (not a mocked RunLocations) over a UTF-8 input with a match ending in a multi-byte character, asserting col-to and source()'s colTo equal the last character's column, plus a TestLineIndex case locating an offset on a continuation byte. Optionally tighten design 26 phase 3's wording from 'to its last' byte to 'the last character of the match' so the two read the same under M22. |
| K2 | editor | medium | code | Accessibility: text colours clear AA and are checked; focus mirrors hover on lists; hit targets at least 24px; stale state is announced; prefers-reduced-motion honoured (18 §5.9, Q11) | AA on text is checked (axe-core over every story, plus ColoursTest for the generated lightness), though not for every offered palette swatch; aria-current on the crumb holds. Stale state is shown but not announced (no live region), and the marks' and crumb's 150ms fades are not turned off by prefers-reduced-motion. Hit targets and focus-mirrors-hover are unverified. | Code: (a) make breadcrumb__state a polite live region (aria-live=polite or role=status) and set the text only when it changes, so it speaks once; assert it in a story as NetworkVisStories does for its count. (b) Put the mark and breadcrumb transitions under prefers-reduced-motion, by a shared custom property cleared in layout.css's media rule or a media block in mark.css and breadcrumb.css. (c) Optional: a story showing every ColourPalette swatch as text, so axe covers the offered colours. Design: in 18 §5.9 note that the check is the stories' axe pass, not the mockup suite. |
| K3 | matching | low | code | An exploded tree survives the wire format (the tree is canonical; a regex is exploded on import with labels arriving through named groups, unnamed groups labelled by number) (38 §3a, 38/§2-b). (38 §3a 'Fidelity'; ledger 38/§2-b) | Found by reading, not by a run (builds were forbidden): worth one failing test first. The wire form has no spelling for a label directly on a labelled node. Code more likely wrong: the design's 'explode always succeeds and the tree is what is stored' is the intent; the writer (or the explode, by wrapping the inner in a one-item sequence) should keep both labels. | Correct the code. First a failing test in TestPatternExplode (round trip of (?<x>(\d+)) and ((a)) through ProjectReader.write/read, expecting an equal tree). Then fix in PatternJson.writeNode: where a Labelled's body is itself a Labelled, write the body inside a one-item "sequence" so both labels have an object of their own (the reader already reads that form). Fixing it in the writer rather than in the explode keeps the explode's node-for-node mapping and its identical-plan pin. |
| K4 | matching | low | code | JSON mapping is split by family (ProjectJson, MatchJson, ReferenceJson, ConditionJson, OutputJson over JsonFields), reader and writer of a family together; a wrong-typed scalar is refused by name. (27 §2.4, phase 7, §5.6) | PatternJson is a sixth family file the design's list lacks (it came with design 38, after 27). The literal length is the one scalar found that bypasses JsonFields; code more likely wrong, a one-line change to JsonFields' whole-number read. A negative literal is still refused, at compile (engine compile/MatchCompiler.java:306-308). | Correct the code: in PatternJson.readLength replace node.asInt() with JsonFields.integer(node, what) so a fractional literal is refused by name, and add a range check in JsonFields.whole so a number outside int is refused instead of narrowed. Tests in TestPatternJson for {"take": 2.5} and an oversized literal, failing first. Also note in design 27 §2.4's list that PatternJson joined the families with design 38. |
| K5 | conditions-values | low | code | Equality is canonical per type everywhere (set membership, map keys, conditions, ValueMap lookup): numbers numerically, text by decoded string so encoding is irrelevant, different types never equal (35 §5 'Which equality?'; §9 row Equality) | Canonical equality holds everywhere except a mixed Integer/Double pair. Beyond 2^53 a condition (Comparisons.java:110) reads as equal a pair that TypedValue#equals reads as unequal; for Integer 0 against Double -0.0 it is the reverse. NaN is consistent: equal to itself in both. | Code: in /mnt/shared/stroomworks/stroom-shapeshifter/stroom-shapeshifter/stroom-shapeshifter-engine/src/main/java/stroom/shapeshifter/engine/value/Comparisons.java, compare a mixed Integer/Double pair exactly instead of rounding the long through a double: if the double is whole and in long range, Long.compare; otherwise order by the double against the long without rounding. That makes compare()==0 agree with TypedValue#equals. Decide signed zero once (suggest -0.0 equals 0.0 equals Integer 0, in both equals/hashCode and compare) so equals is transitive. Add a mixed-pair test beside TestCompareSpine#longRangeIntegersCompareExactly (Integer 2^53+1 against Double 2^53 is ne in a condition) and a signed-zero case in TestCanonicalEquality. Design: no change to the 35 §5 rule; optionally one sentence that mixed-pair comparison is exact, with NaN equal to itself and signed zeros equal. |
| K6 | graph | low | code | Only the regex library determines what a pattern means; it publishes leadingAnchor(); nothing engine-side reads pattern text. (10 §10) | Matching side holds (only leadingAnchor() is read). PatternPrint.java:249-268 sniffs a regex leaf's text for a top-level '/' to decide grouping (:113-115); it under-reports for \Q(\E/b (a quoted '(' is counted as a group opener), so the leaf is printed ungrouped in a sequence and the printed regex means something else. Not listed in 55 §4.3 and not pending. | Correct the code. Two options for the owner: (1) the regex library publishes the fact from its own parse (for example a method beside the Explode entry point answering 'is this pattern's top level an alternation' for given text and flags) and PatternPrint asks it, deleting hasTopLevelAlternation; or (2) PatternPrint asks nothing and always wraps a regex leaf in (?:...) in a SEQUENCE context, which is meaning-preserving and needs no fact, at the cost of noisier printed text and updated expectations in TestPatternExplode/TestPatternPrint. (1) keeps the minimal text and follows the one-source rule as worded. Either way add a regression test printing a sequence containing the leaf \Q(\E/b (and \(/b as a control) and asserting the printed text compiles to the same matches. Then amend ledger row 10/§10's note from 'holds' to record the printer was brought under the rule, and add the finding to 55 §4.3. |
| K7 | editor | low | code | Selecting a template moves the cursor to its first match; a click in a pane descends one level into the match under the pointer (Ctrl/Cmd-click deepest) and moves the template selection (44 §5c; 18 §5.12.4, Q16) | Selecting a template moves the cursor to its first match; a click in a pane descends one level into the match under the pointer and moves the template selection. The Ctrl/Cmd-click jump to the deepest match is ruled (18 Q16, §5.12.4) and not built. | Owner to rule. Either build it: on a Ctrl/Cmd-click in ContentPane (and the output pane's match spans), descend to the deepest frame under the pointer's offset rather than the cursor's child, with a story. Or retire it: mark 18 §5.12.4 and Q16 'Ctrl-click deep jump not built, dropped' and correct ledger rows 18/Q16 and 18/§5.12.4. With reach capped at two generations (§5.12.2) the deep jump lands on a frame the pane was not drawing, so retiring it is defensible. |
| K8 | conditions-values | medium | both | A typed literal against an uncast reference is a compile WARNING; since D50 the lint reads a capture's declared kind, stays silent for it, and warns the other way for a text literal against a declared kind (17 §8 'The failure mode, and its lint') | The lint is built as the design words it, and the four tests pin capture-group cases. But declaredKind() (ReferenceCheck.java:922-929) knows only this template's own captures with an `as` (ownCasts). Any other uncast reference is assumed to be text, so by reading the code, eq(matchCount(), 1) or eq(position(), 1) (a Counter part, which resolves to an Integer and compares true at run time) and a typed literal against a variable bound by arithmetic or string-length would draw 'captures are text, so this is false on every record', which is untrue for them. Not run (read-only pass); no fixture has an uncast reference against a typed literal (scanned every test-resource JSON: 0), so nothing exercises it either way. The design's sentence ('a typed literal compared against an uncast reference') has the same blind spot; the lint should know the kinds of counters and of names bound by typed instructions, which is exactly the knowledge 57/Q11's pending lint also needs, so both are best built together. | Code: in /mnt/shared/stroomworks/stroom-shapeshifter/stroom-shapeshifter/stroom-shapeshifter-engine/src/main/java/stroom/shapeshifter/engine/compile/ReferenceCheck.java, make the lint warn only where the reference is known to be text (a single-part capture of this match with no declared kind). It should stay silent for a Counter part, for a declared name whose type is not text, and for a name bound by a typed instruction. The cleanest route is one 'static kind of a reference' helper that both this lint and the pending 57 Q11 lint read, so build the two together. Add tests beside TestCompareSpine#typedLiteralAgainstAnUncastRefDrawsTheLint: eq(position(), 1) and eq(matchCount(), 1) draw no warning and evaluate true. Design: amend 17 §8 'The failure mode, and its lint' to say the lint fires for a reference statically known to be text, not for any uncast reference, and cross-reference 57 Q11. |
| K9 | encoding-locations | medium | both | (Added) A match literal or delimiter is encoded as the input is; a pattern holding a character the template's encoding cannot hold is refused at compile. (19 Phase 0 (one encode path); 50 §17 (refusal for an inherited encoding)) | A match literal or delimiter is encoded as the input is (holds, pinned). A delimiter or literal part holding a character the template's encoding cannot hold is not refused: it compiles to the byte '?' and matches a literal question mark; only the regex arm refuses. No design states the refusal for a delimiter or literal explicitly (50 §17 says 'pattern'), so this is a gap in both: the code against the stated principle, and the design for not ruling the case. | Owner to rule, with a recommendation to refuse. Code: in MatchCompiler's encode path (delimiter, escape, container start and end, and a bare literal part), refuse at compile a text the match encoding cannot hold, with a ConfigException naming the template, the character and the encoding, and reusing the inherited-encoding suffix of 50 §17 so an inherited encoding says where it came from. Encoding.encode itself must stay lenient, since the output side relies on the '?' substitution (57 Q9), so this needs a strict variant or a pre-check, not a change to encode. Add TestEncodedInput cases for a euro delimiter and a euro literal part under iso-8859-1 and a character above U+00FF under raw. Design: add one sentence to design 50 §17 (and a pointer from 19 Phase 0) saying a delimiter or literal the template's encoding cannot hold is refused as a regex is, because substituting '?' would match a real question mark in the input. |
| K10 | variables | low | both | Variables pane lists this match, child stores, outer scope, params; a capture is renamed only in the workbench's groups panel; when nothing is in scope the pane says so once. (18 §5.5, §5.6, §5.7) | Variables pane: one section per frame on the cursor's path, 'This match' then 'Outer scope · <frame>' for each ancestor, each listing that frame's captures (no stores, design 35). When no frame on the path binds a name the pane says 'No name is in scope at the selected match.' once, pinned by ShapeshifterEditorStories 'VariablesPaneWithNothingInScope'. Parameters and declarations in scope are not shown, because the trace does not carry them: owner to rule whether that is pending or dropped. | Design, 'child stores' (certain): mark the stores sentence in 18 §5.2, the 'child stores' item in §5.5 and the 'child stores' row in the §8 wireframe as superseded by design 35 (no stores; a child's bindings do not outlive it), and add this to the status line's 'Not current' list. Also correct the quoted line in §5.7 to '...selected match.' and name the story VariablesPaneWithNothingInScope in ledger row 18/§5.7-a.  Params (owner to rule): parameters are real in the engine (35/Param, 52 F1) and §5.2 is marked current, so the pane's promise of 'every name in scope' is unmet for parameters, and equally for let declarations. Either (a) keep the promise: add an Instrument event for a declaration or parameter bound on a frame's entry, carry it in ShapeshifterTrace, and show the rows under 'This match' with a story; mark 18 §5.2/§5.5 params 'Ruled, not yet built'. Or (b) rule the pane to be captures only, as design 43 line 503 records it built: amend 18 §5.2/§5.5/§8 and reword the pane's javadoc and its 'Every name in scope' placeholder (VariablesPaneController.java:34-36, 86) to say captures. I would propose (a), since the pane exists to answer 'what can an instruction here read?'. |
| K11 | sax | low | both | Sinks have comment and processingInstruction; a kept record (Verbatim) is bounded by a character limit, past which the record is unreadable. (52 §10.4, §10.7, §10.10) | FilterRun drops a processing instruction by a recorded decision (design 52 §10.8, 'No processing instruction crosses a filter ... The change is not made'). The decision's reason, that a filter's record has none to copy, does not cover a record the XML reader read from a value inside a filter's configuration; a copy of that record would lose its processing instruction silently. Unproved by any test either way. | Owner to rule between two small changes. (a) Code: give FilterRun.Event a PROCESSING_INSTRUCTION kind and have Enqueuer.processingInstruction enqueue it, with a test that runs a filter whose configuration calls the XML reader on a value holding a processing instruction and copies it; this makes §10.4 true for both elements and retires §10.8's bullet. (b) Design: keep the drop, and amend design 52 §10.8's bullet to say it also holds for a record read from a value, where the instruction is lost by decision, and add a cross-reference from §10.4. I would propose (a): it is a few lines, and a silent loss is what design 52 elsewhere refuses ('never silence'). Separately, add TestCharacterSink and ByteSink cases for comment and processingInstruction being refused. |
| K12 | editor | low | both | The Match line opens in place with a kind box for regex and delimiter; every other kind goes through the workbench (47 §3 B, §7.11) | The Match line opens in place with a kind box for regex, delimiter and path (a path is its kind alone); every other kind, and a path's route, goes through the workbench. | Design: add to 47 §7.11 '*Amended by design 42 F5 and design 51 §11.5 step 4b1: the line also offers path, which is its kind alone; its route is the workbench's.*' Code (small): change the tooltip and comment in TemplateStrip.ui.xml from 'a record' to 'a path', the word design 51 and MatchKind use. |
| K13 | matching | medium | n/a | Author docs describe matching: the match sequence and its verbs, the step budget's FATAL, and that only a regex and a pattern tree search. (docs/03-matches-and-conditions.md (observation against 38 §2-§4, 44 §3a, 25 §9; no design section rules what the docs hold beyond 57/Q10's limits table)) | The engine code is right and so is the design; the author docs are incomplete. The 'likelyWrong: code' of the finding should be read as 'the docs', not the Java. | Owner to rule whether it belongs in the docs now: if so, add to docs/03-matches-and-conditions.md a section 'A pattern tree' with the node vocabulary, label and its binary 'as' with the full list of cast names (from BinaryCast), ref and the project 'patterns' library with the standard library's names, each with an example run by TestDocs. Record it as owed beside the Q10 limits table in design 57 §5.1. |
| K14 | dispatch | medium | design | 57/Q5: may a mode hold templates of more than one kind (51 §6.1 'the item decides' against 51 §11.4 4b1 / 50 'a mode reads one kind') (51 §6.1; 51 §11.4 step 4b1; 50 §12 4c; 57 §5 Q5) | Neither text is what the code does. A mode holding a path template refuses every template that is not a path, the document's or a named one: regex, delimiter, pattern, parts, all and value ('a mode reads one kind'). A mode with no path may mix value and byte templates freely: the value template is offered the value only while nothing of it has been eaten or excised. Named and source templates share any mode. 51 §11.4's 'Decided here' bullets (lines 1123-1133) state exactly this; §6.1's sentence and the 4b1 one-line summary each state half. | Correct the design, no code change. Close 57/Q5 as: 'A mode that holds a path template holds only paths, beside named templates and the document's; a mode with no path may mix byte and value templates, a value template being offered the value only while nothing of it has been eaten or excised; a value template is refused in the mode a looping document dispatches its input into.' Replace the sentence at 51 §6.1 line 222 with that, and drop 'Which text stands is ruled to what the code does, found in pass 2' from the note at line 220, pointing it at §11.4's 'Decided here' bullets instead. Add a note at 50 §18 step 4c that the kind is no longer 'its first template's'. Update ledger row 57/Q5 from 'waits for pass 2' to the rule, proved by the six tests named. Owner to confirm the rule as stated, since Q5 was ruled to whatever the code does. |
| K15 | dispatch | low | design | Anchor lints are warnings in every mode; the error tier is reserved for provable mistakes (11 §8, Ruling 7) | The tier holds: the one lint is a WARNING and no anchor lint is an error. The lint set is narrower than §8's first bullet: only a LINE-anchored CompiledMatch.Regex in a strict or lexer mode is warned of; a pattern opening '.*' is not, and a pattern tree whose leading regex node is line-anchored is not looked at (TemplateUses.java:164-165 tests CompiledMatch.Regex only). The ruling's amendment names only the line-anchor lint as shipped, so the '.*' sentence in §8 reads as intent never built. | Correct the design: in 11 §8's first bullet, strike 'opens `.*` or' or mark it 'not built: only the line-anchor lint shipped, for a regex template in a strict or lexer mode', and say the lint does not look inside a pattern tree. Owner to rule whether a pattern tree whose leading node is a line-anchored regex should draw the same warning; if so that is a small code change in TemplateUses.lintDispatch with a test beside TestStrictDispatch#lineAnchoredPatternsInStrictLevelsDrawAWarning, otherwise the design states the limit. |
| K16 | matching | low | design | Binary casts live on the label's 'as' (int/uint 8-64 le/be, float32/64, varint, zigzag, boolean, position) and read the bytes as read, not their UTF-8 form. (38 §3 'The binary casts' and coverage table; §7 phase 3 item 3) | Two small differences from the design's words. (1) 38 §3 says 'int8/16/32/64, signed or not': there is no unsigned 64-bit cast, and TypedValue.Integer is a long so one could not be held; the design should say so. (2) The design's fixtures spell the flag 'boolean' (38 lines 165, 171); the built label is 'bool8' (BinaryCast.label()). Author docs (docs/03-matches-and-conditions.md:144) name no cast but varint, so no author can find the list. Design more likely wrong on both; the docs gap is real. | Correct the design: in 38 §3 (coverage table row ReadNumeric and 'The binary casts') add an amendment note that there is no unsigned 64-bit cast because an integer value is a signed long, and that the byte boolean is spelt 'bool8'; list the built names. Separately, add the list of cast names to docs/03-matches-and-conditions.md beside the read verb (covered by item 6). |
| K17 | matching | low | design | A single-pattern match is the one-part case; a one-part sequence is the regex arm alone (38 §3b, §5). (38 §3b last paragraph; §5) | The author docs state the built rule plainly (docs/03-matches-and-conditions.md:186-188: 'Only a regex and a pattern tree search: a delimiter and a match sequence match at the cursor under every dispatch'). The design sentence is loose rather than the code wrong: a sequence is a framing of a record at the cursor. Correct 38 §5's wording (a one-part sequence is the pattern anchored at the cursor), or add a test that pins it. | Correct the design: amend 38 §3b's last paragraph and §5 to say a one-part sequence runs its pattern anchored at the cursor and never searches, unlike a single-pattern match, pointing to docs/03 'Dispatch'. Add one test that pins it (a one-part sequence under lax does not search past the cursor). |
| K18 | matching | low | design | The regex library gains only Peek/Not combinators, an encoding on the composition compile path, and Matchers.explode (D53: the budget closes at three); every fixture regex's explode compiles to its own plan. (38 §6; 00/D53) | The ledger already notes groupSpans as an unruled growth of the library's API (row 00/D53). hitEnd() and the bounded search are ruled additions of design 54 (W1 amended, Q1), so they do not count against D53. Design more likely to correct: record groupSpans under D53 or say the budget was design 38's alone. | Owner to rule, then correct the design: either add a note under 00/D53 (and 38 §6) that the budget counted matching vocabulary for design 38 and that groupSpans/GroupSpan is a reporting API for the editor outside it, or rule it a fourth addition by name. No code change proposed. |
| K19 | matching | low | design | A lookbehind pins only its body's end, not its window, to match the JDK; thirteen shapes pinned in TestKnownDivergence. (15 'Fixed in batch 5' (Decision 5); design 15 is closed, historical) | The behaviour holds and is pinned, with twelve assertAgrees shapes, not thirteen. Design 15 says thirteen were probed; the count in the claim is the audit's paraphrase. Nothing to fix in code; design 15 is historical only (57/Q13). | No code change needed. Since design 15 is a dated record, leave its text; at most add a one-line note there that twelve shapes are pinned. If the owner wants the thirteenth, it cannot be recovered from the design text (it does not list them), so drop it. |
| K20 | readers | low | design | A mode may hold templates of more than one kind, the item deciding which are tried (51 §6.1) versus: a value or byte template beside a path in a mode is refused, 'a mode reads one kind' (step 4b1). 57 Q5 rules to what the code does. (51 §6.1 and §11.4 step 4b1; 57 §5.1 Q5) | What the code does: a mode that holds any path template holds only path (and named) templates; a byte or a value template beside a path is refused at compile. Value and byte templates may share a mode, and the item decides between them. So step 4b1's amendment stands, and §6.1's 'more than one kind' sentence is true only of value beside bytes. Under Q5 the design text is what to correct. | Correct the design, not the code (57 Q5 rules to what the code does). In design 51 §6.1 replace the sentence at line 222 with: 'A mode that holds a path template holds only path templates (and templates with no match, called by name): a byte or value template beside a path is refused at compile, "a mode reads one kind" (§11.4 step 4b1). Value and byte templates may share a mode, the item deciding which are tried, except that a value template is refused in the mode the document dispatches its input into unless the document is a stream root.' Change the note at line 220 from 'which text stands is ruled...' to 'Amended by §11.4 step 4b1; confirmed against the code in pass 2 (design 57 Q5)'. Update ledger row 57/Q5 (53-rulings-ledger.md:951) from 'waits for pass 2' to holds, citing TestDispatchChecks#aValueTemplateBesideAPathIsRefusedAsBytesAre, #aModeMixingRecordsWithBytesIsRefusedWhicheverIsListedFirst and TestLevel#aValueIsTakenWholeOrNotAtAllOnceABytesTemplateHasEatenSomeOfIt, and strike the 'waits for pass 2' line at 57-the-designs-checked.md:277. Optionally fix the stale javadoc on TemplateUses.refuseMixedModes ('all byte templates or all records (design 42 §3)') to cite 51 step 4b1 and mention values. |
| K21 | buffer-messages | low | design | A record kept as it stood (to copy) is bounded: past the limit it is unreadable where it lies, in JSON and XML (52 (review note, lines 875-878); docs/02:397-398) | Design 52 (lines 875-878) and the code agree: a record kept to copy is bounded in characters held (WholeStream.LIMIT = 268,435,456, one more per event), unreadable where it lies in JSON and XML, held or read forward, and tested in both. Only docs/02-native-readers.md:397-398 states that bound as '256 MiB', a byte unit that is true of the image bound but not of the kept-record (or value-text) bound. | Correct the author doc, not the code and not design 52. In docs/02-native-readers.md 'What a reader holds' (lines 397-398), state the units: a record's image is bounded at 256 MiB of bytes; a value's text and a record kept to be copied are bounded at the same number (268,435,456) counted in characters, a kept record counting one more per event. Carry the same row, with its unit, into the limits table that design 57 I10 already proposes for docs/01-input-and-streaming.md. Design 52 lines 875-878 need no change. |
| K22 | sax | low | design | An element names its namespace URI and the engine chooses/reuses the prefix; an explicit `namespace` exists; elements balance within the dispatch subtree and prefix scope follows element scope. (20 §5, §10 S3/S4) | The engine never chooses a prefix: the author spells it in the name and the engine only decides whether the binding needs declaring. Design 21 phase 2b's as-built wording ('an element whose namespace is given and whose prefix is not already bound to it declares the binding itself') matches the code; design 20 §5/S3's 'engine-chosen prefixes' was never built and is not marked amended. The ledger row 20/S3 says 'holds' and should say amended by 21 phase 2b. Balance within the dispatch subtree and prefix scope following element scope hold, by construction. | Correct the design, not the code. Mark design 20 §5's 'Ruled (S3, S4)' paragraph and §10 S3 'Amended by design 21 Phase 2b (as built)': the author spells the prefix in the element's name; the engine declares that prefix to the given namespace unless a binding in scope already says so, and never invents one. Change ledger row 20/S3 from 'holds' to 'amended, 21 phase 2b' with the same wording, and drop S3 from the 'Current' list in design 20's status line or qualify it. |
| K23 | sax | low | design | XmlByteSink serialises as Saxon does: three-space indent, six attribute-value substitutions with `&#34;` for every quote, start tag wrapped when the XMLIndenter sum exceeds 80, XML 1.1 declaration written by the caller as document-level text. (21 Phase 2a; Appendix A) | Two details the design does not carry. (1) Appendix A says 'the serialiser must use the same six' and lists no tab; the code has substituted a tab in an attribute value as `&#x9;` since phase 2a (commit 875e165f62) and the unit test pins it. No design mentions `&#x9;` anywhere. (2) Appendix A says content escapes only & < >; the code also writes a carriage return in content as `&#xD;`, pinned by the same test. Both are Saxon's forms, which is the governing rule (D41), so the appendix and ledger row 21/AppA ('six substitutions ... content escapes only & < >', marked holds) are the stale side. | Correct the design. Add an amendment mark to design 21 Appendix A 'Entities': the serialiser writes Saxon's forms, which are the six plus a tab as `&#x9;` in an attribute value, and in content & < > plus a carriage return as `&#xD;`; pinned by TestXmlByteSink#attributesAreEscapedInSaxonsFormsAndContentInItsOwn. Reword ledger row 21/AppA to seven attribute substitutions and four in content, keeping 'holds' against D41. |
| K24 | sax | low | design | Sinks take the call and its subject separately and compose a refusal message only where they throw; the namespace scope is shared with the parent until an element declares one. (29 §8 phase 5) | The message half holds as stated. The scope half's behaviour holds (a child sees its parent's bindings, nothing is copied per element) but the mechanism 29 describes, a map held from the parent and copied on first declaration, was later replaced by flat per-element pair arrays and a walk up the parent chain. No design records that change (design 41 §2 cut 4 covers the attribute buffer and spare elements only) and 29 §8 phase 5 is not marked amended. | Correct the design. Mark the second bullet of design 29 §8 phase 5 'Amended by commit bd83c65dcc (2026-09-11)': there is no scope map and no root constant; each element holds its own declarations as flat pairs and a prefix resolves by walking the open elements, with the empty prefix and `xml` answered after the walk. Record the commit's measurement (element_storm 38,921,390 to 35,466,197 B/op) beside design 33's figure, which is where its before-number already stands. |
| K25 | graph | low | design | The compiled graph is shared between runs and immutable in use; per-run state on a compiled node (inline cache, run-state fields) is refused. (30 §4; 33 §5, §11) | The compiled graph is reused by successive runs and its ops and bodies are never written; no inline cache sits on a CompiledRef. Matchers on nodes are licensed (D35, 27 §2.1). The real gap is 30's sentence 'every run-time map is keyed by data': exec.Body holds three per-run identity maps keyed by graph nodes (Body.java:88, :101, :104), each ruled by a later design (17 §10/27 §2.1, 51 3c, 51 4f) and none marked back into design 30. | Correct the design, not the code. In design 30 at the 'goal, stated with the qualifier' table (line 968 on) add a dated amendment: three per-run identity-keyed lookups by graph node now exist in exec.Body (warnedNumeric per 17 §10 and 27 §2.1; handedReaders per 51 step 3c; itemReaders per 51 step 4f), none on the per-candidate path, and say why they are run-held (a reader for handed events depends on a call/dispatch pairing only the run sees; putting them on the node would be per-run state on the shared graph, which 30 §4 refuses). Fold L21's one canonical sentence into D35's Consequences at the same time. Optional code change for the owner to rule: itemReaders depends only on the call (format().items(options())), so it could be made at compile on CallReader, which would remove one map; warnedNumeric could become a boolean[] indexed by a compile-assigned site number. Neither is needed for correctness. No test pins either the maps or the 'keyed by data' sentence. |
| K26 | graph | low | design | exec is Run, Level, Body, InputWindow and FunctionRuntime, each with one purpose; Body constructs its Level. (27 §2.1, phase 8) | exec holds 17 classes: the five of 27 §2.1 plus CompiledRefs, VarRegistry, Frames, ConditionEvaluator, StreamComparison, MessageLog, Folds, ValueRecords, BinaryCasts, Output and two exceptions (AbortRun, StreamRefused). Body.java:142 constructs the Level. 27 §2.1 lacks the amendment mark its sibling sections have. | Correct the design: add one dated 'Amended by' line under 27 §2.1's heading saying the five remain the run's spine and that exec's full membership today is design 55 §2.2 (the registry and frames from design 30, ConditionEvaluator, StreamComparison, Folds, ValueRecords and Output from designs 35, 50 and 51), and that the Body row's 'key indexes' went with design 35 §5. No code change. |
| K27 | editor | low | design | The tree is canonical: the configuration stores it, a typed regex is exploded on import, a rendered regex is a view; explode always succeeds and compiles to the identical plan (38 §3a; 'What phase 1a built') | A match is stored as the kind the author chose: a typed regex stays a regex, and is exploded into the tree only on choosing the tree kind. Explode always succeeds and compiles to the identical plan; a tree's printed regex is a view. | Add to 38 §3a's 'The tree is canonical' paragraph: '*Amended by design 44 §1 (built 2026-09-21): a regex is a stored kind of match (MatchExpression.Regex) and stays one; it is exploded only when the author chooses the pattern-tree kind, and only the current kind is in the document.*' No code change. |

## 5. Proposed

**Design corrections (no question):** K14 and K20 (57/Q5's answer into 51 §6.1 and §11.4), K15,
K16, K17, K19 (left: design 15 is historical), K21 (docs/02's units), K22, K23, K24, K25, K26,
K27, the design halves of K10, K12, and the stale texts found in passing (16's "per sequence", the
superseded W12 wording in `InputWindow` and `Level` comments, 55 §8's D35 note, test names that keep
"Store"). A marking batch, as design 57's.

**Pins for what holds untested**, where the claim is a contract: `Ds3Migration`'s lax dispatch and
version; the 20,000 default; the attempt cap; `insert` of an absent value; the no-text-check of a
sequence's one-part case (K17).

**Questions for the owner**, §5.1.

### 5.1 Questions

| Q | Question | Proposed |
|---|---|---|
| Q1 | K1: `col-to` is one too high where a match ends in a multi-byte character | Fix in `LineIndex`: an offset inside a character is answered with that character's column, worked out at `locate` only, so the counting is untouched |
| Q2 | K8: the typed-literal lint warns where the reference is a counter (`eq(matchCount(), 1)`, true at run time) | Warn only where the reference is known to be text; build with 57/Q11's new lint, which needs the same knowledge of kinds |
| Q3 | K9: a delimiter or literal the template's encoding cannot hold compiles to `?` and matches a question mark | Refuse at compile, naming the template, the character and the encoding, as the regex arm does |
| Q4 | K5: a mixed integer and double compare rounds the integer through a double (wrong past 2^53 and for −0.0) | Compare exactly, as `TypedValue#equals` does |
| Q5 | K11: the filter drops a processing instruction from a record read from a value and copied | Forward it, as the parser element does, so both elements copy alike |
| Q6 | K7: Ctrl/Cmd-click to the deepest match is ruled (18 Q16) and not built | Retire it: a click descends one level and the keys reach the rest; fewer gestures to learn (design 48) |
| Q7 | K2: stale state is shown but not announced; the marks' fades ignore reduced motion | Build both: a polite live region on the crumb's state, the fades under `prefers-reduced-motion` |
| Q8 | K6: `PatternPrint` sniffs a regex's text for a top-level alternation, and misreads `\Q(\E` | The regex library publishes the fact from its own parse and the printer asks it (pattern facts have one source) |
| Q9 | K18: `groupSpans` grew the regex library's API past D53's budget of three | Rule it outside the budget: D53 counted matching vocabulary; a reporting API for the editor is not that |
| Q10 | K13: the author docs say nothing of the pattern tree, labels, binary casts or the library | Add a section to docs/03, each example run by `TestDocs` |
| Q11 | K15: a pattern tree whose leading node is a line-anchored regex draws no anchor warning | Lint it as a regex template is linted |
| Q12 | K3, K4: a nested label is lost on writing a tree; a fractional literal length is narrowed | Fix both, each with a failing test first |

### 5.2 Ruled, 2026-12-20

Every question as proposed: Q1 to Q12 above (K1, K3, K4 and K5 fixed, each with a failing test
first; the lint warns only on known text, built with 57/Q11; a delimiter or literal the encoding
cannot hold refused at compile; the filter forwards processing instructions; Ctrl/Cmd-click
retired; the live region and reduced motion built; the regex library publishes the alternation
fact; `groupSpans` outside D53's budget; docs/03 gains the pattern tree; the anchor lint covers a
tree's leading regex), and the corrections and pins of §5.

**The order:** design 58's corrections, pins and fixes first; then design 55; then design 57's
behaviour changes (57 §6 item 4).

1. Design corrections (the §5 list, and the answers of §3 into 51 §6.1, 14's tunnel row, 16's
   "per sequence", 55 §8's D35 note) and the pins: one step, reviewed.
   *The design corrections are applied, 2026-12-20, each as a mark citing this design: K14 and K20
   (51 §6.1 and §11.4 step 4b1, 50 §18 step 4c, 57 §5.1 and §6.1), K15 (11 §8), K16, K17, K18 and
   K27 (38 §3, §3a, §3b, §5, §6; 00-decisions D53), K10's "child stores" and quoted line (18 §5.2,
   §5.5, §5.7, §8; the parameters and declarations half marked open), K7 (18 §5.12.4 and Q16), K12
   (47 §7.11), K21 (docs/02-native-readers.md), K22 (20 §5 and §10 S3), K23 (21 Appendix A), K24
   (29 §8 phase 5; 33), K25 (30), K26 (27 §2.1), 14's tunnel row, 16's "per sequence" and 55's two
   D35 notes; and in `53-rulings-ledger` the rows 20/S3, 21/AppA, 57/Q5, 18/Q16, 18/§5.12.4,
   18/§5.7-a and 00/D53, the new rows 58/Q1 to 58/Q12, and the index at its head. The pins, and
   the stale comments and test names in the code, are not part of this.*
2. The engine fixes: K1, K5, K3, K4, K9, the K8 lint with 57/Q11, K15, K6.
3. The filter's processing instructions (K11).
4. The editor: K2, K7's retirement, K12's tooltip.
5. docs/03's pattern tree (K13).

### 5.3 Step 1, built (2026-12-20)

The design corrections are as the line under step 1 records. The rest of step 1:

- **Pins**, each new and passing: `TestProject#aSourceThatSaysNothingHasTwentyThousandBytes`;
  `TestTraceRecorder#noMoreAttemptsAreKeptThanTheCap` (20,000 kept, every one counted);
  `TestSequenceIteration#anAbsentValueInsertsNothing` (the list's size stays 0; letting an absent
  value through fails it); `TestStrictDispatch#underLaxAOnePartSequenceMatchesOnlyAtTheCursor`
  (K17: the same pattern searches as a tree and does not as a sequence's one part);
  `TestWholeStream#theLimitIsTwoHundredAndFiftySixMebibytes`;
  `TestDs3Import#aMigratedConfigurationIsVersionThreeAndDispatchesLax`.
- **Stale comments**: `InputWindow` and `Level` no longer say a record up to half the buffer is
  always matched whole (design 53 W12): the refill only bounds copying, and whether a record fits
  is the pass's rule (design 54 §12). `EngineVars` says design 16 brought `is-first`/`is-last`
  back; `Kind` and `Arguments` speak of a collection, not a store; `TestParquetRecords`' comment
  says why a row has no group 0; the fixtures README counts 46 projects and four Parquet ones.
- **Test names** that kept "Store": `newMatchSequenceClearsTheCapturesList`,
  `templateThatNeverMatchesLeavesItsVariableUntouched`,
  `sequenceArgumentReceivesEveryEntryOfTheNamedList`, and the ledger rows that cited the last.
- **Not pinned:** `Ds3Parser`'s silent clamp of a `bufferSize` above 100,000,000, which no design
  states; left for the owner.

### 5.4 Two more, ruled 2026-12-20

- **Q13, the Variables pane (K10).** The pane promises every name in scope at the selected match
  and shows captures only. Ruled: **show them**. A trace event for a declaration or parameter
  bound on a frame's entry, carried to the editor and listed under "This match", with a story.
  Built with step 4.
- **Q14, `Ds3Parser`'s clamp.** A DS3 `bufferSize` above 100,000,000 is clamped there in silence.
  Ruled: **clamp and warn**: a migration WARNING naming the size asked and the size given, pinned
  by a test, the limit recorded with the others (the ledger row 58/Q14 until 57/Q10's limits table
  is built). Built with step 2.

### 5.5 Step 2, built (2026-12-20)

Each fix came with a test that fails without it: run against the code before the fix, or against
the fix taken out again.

- **K1** `col-to` and `source`'s `colTo` ask `LineIndex.locateLast`: where the index counts UTF-8
  and the byte it holds at the offset continues a character, the column is that character's.
  Asked only where a match ends, so the counting is untouched; any other index, a byte let go of,
  and a stray continuation byte opening a line answer as `locate` does (`TestRunLocations`).
  A first version compared the byte's column with the next byte's, which was wrong for a decoded
  index, gave column 0 for a stray byte, and moved the index's cursor; the review caught it.
- **K5** `Comparisons.compare` orders an integer against a double exactly, as `TypedValue#equals`
  has them equal, never rounding the integer (`TestCompareSpine#anIntegerAndADoubleCompareExactly`:
  2^53 + 1, -0.0, the ends of a long, NaN). `Double.asInteger` now takes -2^63, which is
  `Long.MIN_VALUE` exactly, so compare, equals and hash agree there too. Signed zero is decided
  once: -0.0 and 0.0 are one number in equals and compare alike, so equality is transitive
  through the integer 0 (`TestCanonicalEquality#theTwoZerosAreOneNumber`).
- **K3** `PatternJson` writes a label on a labelled node on a one-item sequence holding it, and
  reads that one shape back as the labelled node, so an exploded `(?<x>(\d+))` survives being
  written and read (`TestPatternJson`, `TestPatternExplode`). The reader unwraps only a labelled
  one-item sequence whose item is labelled, the shape the writer makes. The cost: an author's own
  labelled one-item sequence of a labelled item, which the editor builds when a sequence holding
  one labelled node is labelled, reads back without its sequence, so after a reload there is no
  sequence to add a second item to. Matching, groups and the printed regex are the same.
- **K4** A literal length reads through `JsonFields`, which refuses a whole number an int cannot
  hold, by its text, rather than narrowing it.
- **K9** `MatchCompiler` refuses at compile a delimiter, escape, container start or end, or literal
  part the match encoding cannot hold, through `Encoding.firstUnencodable`; `Encoding.encode` stays
  lenient for output.
- **K8 with 57/Q11** `ReferenceCheck` knows a side's kind only where it can before any record: an
  `as`, a literal, a counting counter, a text-only reference, a capture of the template's own regex
  or delimiter match. The two lints of 17 §8 keep their words where they apply, and any other pair
  of kinds known to differ draws one general warning. A declared name, a parameter, an accessor and
  a pattern tree's label are not known and draw nothing. A capture's own `as` is its kind whatever
  the match, so the declared-kind lint still fires in a pattern-tree template
  (`TestCaptureCast#lintKnowsADeclaredKind`).
- **K15** `TemplateUses.lintDispatch` reads the leading anchor of a pattern tree's one compiled
  pattern as it does a regex's (`TestStrictDispatch#aPatternTreeOpeningOnALineAnchorDrawsTheWarning`).
- **K6** The regex library answers `Matchers.isAlternation` from its own parse; `PatternPrint` asks
  it and its text scan is deleted. A leaf that does not parse is grouped, which keeps its meaning
  (`TestPatternPrint#aRegexLeafInASequenceIsGroupedWhereItsTopLevelAlternates`).
- **Q14** The clamp moved from `Ds3Parser`, which reads the size as asked, to `Ds3Migration`, beside
  the raising of a size below the smallest. `importXml` and `convert` gain overloads taking a
  warnings consumer; the one-argument forms drop the warnings, and nothing outside the tests calls
  either yet (`TestDs3Import#lowersABufferAboveTheLargestToItAndSaysSo`).

**Found on the way.** A template's own `conditions` read `matchCount()` with the parent level's
count in scope (`Level.holds`, design 50 Q-P6), so where no enclosing level has counted a match it
is absent, and `eq(matchCount(), 1)` there is false. That is the design's rule, not a fault; K8's
text, which expected it true in any condition, was read, not run. Nothing is owed.

**Not checked by the gate:** `PatternJson` and `JsonFields` are also compiled by GWT for the
editor; the constructs used there are ones those files already used, but `gwtCompile` was not
run.

### 5.6 Step 3, built (2026-12-21)

- **K11** `FilterRun.Event` gains a processing-instruction kind, its target as the local name and
  its data as the characters, and the filter's enqueuer forwards one as it does any other event. A
  filter whose configuration reads `<b><r>x<?p d?>y</r></b>` from a value with the XML reader and
  copies `r` now hands on `x`, the instruction, then `y`; before, the instruction was dropped and
  the two texts arrived as one (`TestFilterRun#aCopiedRecordKeepsItsProcessingInstructionThroughAFilter`,
  failing first).
- The two sinks without structure are pinned refusing a comment and a processing instruction by
  name (`TestCharacterSink#structureIsRefused`, the new `TestByteSink`).

**Q15, ruled 2026-12-21 (found by the review).** The input side drops a processing instruction
from the filter's own upstream (`ShapeshifterFilter.processingInstruction`, `EventImage`), so the
image a filter matches holds none and no copy can keep one an XMLParser or XSLT upstream produced.
Design 52 §10.8 justified this by the pipeline writer writing none, which is not so. Ruled: keep
the drop, stated as a decision about the image, which is what configurations match; `EventImage`'s
javadoc and 52 §10.8 say so. No code changes.

### 5.7 Step 4, built (2026-12-21)

- **K2 (Q7)** The crumb's state (`Breadcrumb.setState`) is a polite, atomic `status`. It is never
  hidden, only emptied, since a region taken out of the page and put back as its words arrive is
  not reliably heard; and its text is written only when the words change, since the crumb is
  redrawn on every move of the cursor and a live region speaks whenever it is written
  (story `ANoteStaysWhenTheSampleCannotBeRead`). The marks' three fades and the crumb's take their
  length from `--fade__duration`, which `layout.css` sets to nothing under
  `prefers-reduced-motion`, beside `--hover__transition`. 18 §5.9 now says the AA check is the
  stories' axe pass. The optional story of every offered swatch (K2 (c)) is not built.
- **K7 (Q6)** Nothing in the code: the deep jump was never built, and no tooltip, help or story
  promised it.
- **K12** `TemplateStrip.ui.xml`'s kind box and its comment say "path", not "record".
- **Q13 (K10)** `Instrument.onDeclared` tells a watched run's trace what each template brought
  into scope as its match opened: each parameter as the apply set it or at its default, and each
  declaration as it starts, unset or not, in the frame the match opened; the document's in the
  root frame. A declared name one of the template's captures binds is reported as the capture,
  once, and the names a reader's events are bound to not at all. `TraceRecorder` keeps them by the
  frames it keeps, `ShapeshifterTrace.Declared` carries them (`withDeclared`), `TraceModel` holds
  them by frame, and the Variables pane lists them first in each frame's section, with no swatch
  (nothing in the input is theirs), "unset" for one that held nothing, and a tooltip saying which
  it is. An unwatched run is told nothing (`TestRun#aWatchedRunSaysWhatEachTemplateBroughtIntoScope`,
  `#anUnwatchedRunIsToldNothingOfWhatTemplatesDeclare`, `TestTraceRecorder`,
  `TestPreviewRun#theTraceCarriesWhatTheDocumentDeclares`,
  `TraceModelTest#theNamesATemplateDeclaresAreKeptByFrame`, story
  `VariablesPaneShowsParametersAndDeclarations`). A template that opens no frame (one called by
  name, an eater, a consuming record template) reports nothing: the pane shows frames. A value is
  as it stood when its frame opened, and the document's as the run began, so an outer frame's
  accumulator reads as it started, not as it now holds; the rows' tooltips say which moment.
- In passing: `CompiledTemplate`'s javadoc named a `captureNames` component that no longer exists;
  the line is gone.

**The review.** An independent read found one fault: a list, map or set has no text form, so a
watched run of a template declaring a map with entries threw in the recorder and the preview
failed whole. The recorder now shows a collection by what it holds
(`TestRun#aWatchedRunShowsADeclaredMapByWhatItHolds`, failing first). Also from it: the
document's rows say "as the run began"; the unwatched test now runs a dispatched template that
declares and takes parameters, so the guards where matches open are exercised; the gaps above are
named in `Instrument.onDeclared`; a parameter's or declaration's row takes no hover fill, since it
lights nothing; and `ShapeshifterTrace.Declared` has its javadoc. Not changed: `role="status"`
implies polite and atomic, and the extra attributes are kept as the other live regions here keep
them; and the stale state is said once for each edit-and-run, which is as often as it changes.

### 5.8 Step 5, built (2026-12-21)

- **K13 (Q10)** `docs/03-matches-and-conditions.md` gains "A pattern tree", between the delimiter
  and "All of it": the node vocabulary as `PatternJson` reads it, `label` and how a body reads
  one, `ref` with the standard library's ten names (`Matchers.standardLibrary`), the project's own
  `patterns` and the rule that none may take a standard name, and `as` with every `BinaryCast`
  name. Three examples, each run by `TestDocs`: labels in a key=value line
  (`a-pattern-tree-with-labels`), a project part beside a standard one
  (`a-part-of-the-projects-own`), and labels read as a big-endian integer, a position and a truth
  in a `raw` template (`labels-read-as-binary-values`). The match sequence's table links to it.
  The rest of K13's list, the match sequence and its verbs, the step budget's FATAL, and which
  matches search, was already in docs/03.

**The review.** Nothing in the section was wrong; several simplifications would have tripped an
author, and are now said: a one-character `take_until` that never comes takes the rest of the
content where a longer one fails (and so `csvField`'s last field); a label is used once in a tree,
its parts included; `peek`, `not` and an unfused multi-character `take_until` are look-arounds
under the step budget; `choice` is an alternation; `take_while`'s `max`, `quotedString`'s want of
an escape, `position` in bytes, a varint's ten bytes and sign, and the endianness of every cast
row. **Found, not changed:** `PatternJson` accepts `min`, `max`, `greedy` and `flags` on any node
and ignores them where they do not apply (`{"tag": "x", "min": 2}`); a code gap, left for the
owner.
