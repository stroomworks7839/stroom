# Design 59 — The editor: how the Shapeshifter editor is put together, and how it should be

Status: proposed 2026-12-21; §7 ruled 2026-12-21, every question as recommended (ledger
59/Q1 to Q8); T1 built 2026-12-21 (§6.1), T2 (§6.2), T3 (§6.3). Answers design 55 Q9 (a second
analysis, of the editor and the wire DTOs, after Q6 to Q8 were ruled). Next: design 55's hot
steps S10 to S14 (Q4), then T4.

*Five read-only analyses (the editor's model layer; body and instruction editing; the document
shell, template navigation and run panes; patterns, regex and sample; the wire DTOs and the
server that answers them) were merged here, and the claims that would most change the plan were
re-read in the source (§1.1). No build, test or browser run was made for this note: sizes are
line counts, edges are `import` lines, and defects are read from the code, not reproduced. Paths
are under `stroom-core-client/src/main/java/stroom/shapeshifter/client/` unless given whole;
`shared/` is `stroom-core-shared/.../shapeshifter/shared/`, `preview/` is the pipeline's
`stroom/shapeshifter/pipeline/preview/`.*

---

## 1. Summary

**What is sound.** The project travels as JSON text everywhere (the document, `validate`,
`preview`, the pattern endpoints) and is read and written on both sides by the one mapping,
config's `ProjectJson`, so the editor never holds a second model of the wire. No client code
parses pattern or regex text: groups, spans, validity and explanations come from the server
(`RegexController`, `PatternTreeController`), as the one-source rule for pattern facts asks.
Marks on non-ASCII samples are right: offsets reach the client as UTF-16 characters
(`ShapeshifterTrace`, `TraceChars`). The resource delegates to `ShapeshifterEditorService` a line
at a time, with no logic of its own. The screens have their stories, read-only and the dialogs'
OK and Cancel among them. Every request that can be overtaken already has a guard in the
regex form, the tree's add line and the sample's run queue.

**What is not.** In order of weight:

1. **Eighteen correctness defects** (§4.1), most of them small and local. The ones that change
   what an author's project says: a `switch` case added in the form takes the default's body
   (E1); a map declaration saved untouched has its entries rewritten (E2); the Templates panel
   says nothing of a root dispatch strategy the document's card sets (E3). The ones that show
   the author something untrue: a late validation's messages over a newer edit's (E4); a failed
   run's results shown as current (E5); the sample drawing the last template's trace under the
   new one (E6); a regex called valid that the template's encoding refuses (E7); an unreadable
   sample hiding the compile's messages (E8).
2. **The instruction vocabulary is kept by hand in about eight places** (§4.2): the add menu's
   kind list, the category switch, four parallel dispatches in `InstructionEditController`, the
   transforms' arities and fields, and `Instructions.kind`, which serialises a whole instruction
   to read its tag. A new `Instruction` variant compiles and degrades silently to the raw wire
   form. Config already publishes the sealed families (`Instruction`'s permits, and since S15
   `InstructionJson`'s six families); the editor should take them from there.
3. **Four controllers each do the work of several** (§4.6): `InstructionEditController` (1,819
   lines, ten jobs), `ShapeshifterDesignController` (1,389, eleven), `BodyController` (979) and
   `TemplateStripController` (853), with `ProjectHost` a 30-member interface over every job.
   Request sequencing, the root of E4 to E6, is spread across them.
4. **The model layer is not quite below the components** (§4.3): five model files import
   component classes, eight of the nine imports unused, the ninth (`ProjectHost.captureHues`) a
   real cycle; and trace-colour model code (`Reach`, `InstructionHues`, `CaptureHues`) sits in
   `component` with no UI.
5. **The UI guide is broken in a few repeated ways** (§4.4): child controllers inject their own
   views, toolbar buttons are wired twice, some controls are clickable `Label`s no keyboard
   reaches, a `Window.prompt` asks for a case value, and bad numbers are changed rather than
   refused.

### 1.1 What was re-read for this note

Each of these was read in the source after the analyses reported, and holds:

- E1: `InstructionEditController.buildNode`'s `switch` arm hands `body(b++)` to each case line,
  and `Switch.bodies()` is the cases then the default (config `Instruction.java:225-235`), so a
  third case takes the default's body.
- E3: `Modes.dispatchOf(project, null)` returns `Dispatch.effective(null, project)`
  (`model/Modes.java:500-505`); the engine takes the root's strategy from the document's
  `apply-templates` (`RootPlanner.java:93-98`).
- E4: `ShapeshifterDesignController.validate`'s success handler sets `lastMessages` with no
  check of age (`:1365-1366`); its comment guards the notes only.
- E6: `SampleController.setRead` clears `trace`, `drawn` and `requested` on a new subject
  (`:226-233`); `subject()`, for a template or a part, does not (`:288-309`).
- E7: `ShapeshifterEditorService.patternInfo` calls the one-argument `PatternInfo.inspect`, which
  is UTF-8 (`PatternInfo.java:59-61`); the encoding-aware overload's own doc names this case.
- E8: `ShapeshifterEditorService.preview`'s unreadable-sample branch returns a new trace with
  `compiled=false` and only the sample's message, dropping `compiling` (`:183-188`).
- E10: `TemplateRow` (`:84`) and `TemplateStrip` (`:494`) set the raw colour into
  `--chip__colour`; seven other sites pass `Colours.safe`.
- §4.3: the component imports in `Templates`, `MatchKind`, `Patterns` and `Mark` are unused;
  every use in them is qualified (`MatchExpression.Regex`).

The rest is as the analyses read it, each claim with its line; those marked *inferred* in §4
were not read to the end by anyone.

---

## 2. The editor today

| Package | Files | Lines | What it is |
|---|---|---|---|
| `client` | 1 | 121 | `ShapeshifterPlugin`: load, save and create through the resource |
| `client.gin` | 1 | 30 | One `bindPlugin` |
| `client.model` | 30 | 7,678 | The editor's logic, no widgets: rewrites over the config model (`Bodies`, `PatternNodes`, `Patterns`, `Templates`, `Modes`), text forms of it (`Instructions`, `Clause`, `MatchLine`, `SortKey`, `ReadForms`, `ProjectText`), run readings (`TraceModel`, `Profile`, `SampleTrial`, `CostNotes`), view state and row data (`ProjectHost`, `ProjectHistory`, `Hot`, `Mark`, `TemplateRowData` …) |
| `client.component` | 84 (+37 templates and stylesheets) | 23,978 | Every component and controller, flat |
| `shared` | 13 | 2,167 | The resource and its DTOs; `ShapeshifterTrace` 748 |

**How it composes.** `ShapeshifterPlugin` wraps `ShapeshifterEditor` in a `DocumentEditorHost`.
`ShapeshifterEditor` holds the document's text, is its only parser, and prints a Design edit
back to the Source tab. `ShapeshifterDesignController` is the Design tab's root and the one
`ProjectHost`: it owns the project, colours, modes, the undo history, browser navigation, the
sample, the trace and the hover, and every edit goes through its `replace()` (record an undo
step, refresh, tell listeners, then `check()`: `validate` after 400 ms with no sample, a run
after 600 ms with one). Under it: the Templates panel and the crumb; `TemplateStripController`,
which owns `BodyController` (the cards, recursively through `CardList`, `BodyCard` and one
`InstructionEditController` per open card) and the declarations and captures lists; and
`PatternWorkbenchController`, which owns `MatchEditorController` (one form per match kind:
regex, tree, parts, delimiter, path, value), `ConditionsAndLimitsController` (with a second
`BodyController` for the let) and `SampleController`.

**The wire.** One resource, `ShapeshifterResource`, answered by
`preview/ShapeshifterResourceImpl`: the document's get, update and create through the store;
`validate`, `patternInfo`, `explode`, `print`, `preview`, `forgetSample`, and the four
catalogues (`library`, `encodings`, `formats`, `functions`) through `ShapeshifterEditorService`.
The DTOs are camelCase, as Stroom's REST surface is; design 55 Q7's kebab ruling is the
configuration's wire and does not reach them.

---

## 3. Facts used below

`E` numbers are defects (§4.1); `F` numbers are facts with more than one source (§4.2). *V* is
verified by reading the code, *I* inferred.

---

## 4. Findings

### 4.1 Correctness

| | Defect | Where | Scenario |
|---|---|---|---|
| E1 | A `switch` case added in the form takes the default's body (V) | `InstructionEditController.buildNode` (`:1456-1469`) | Cases a, b and default D; typing c gives c a copy of D, and D stays the default. The count of instructions held rises, so the drop warning never fires. No story covers switch. |
| E2 | A map declaration saved untouched has its entries rewritten (V) | `DeclarationEditController:79` | Each entry is trimmed and split on the first `=`: `", "`, keys holding `=`, control characters change on OK. Translate's `readReplacements` fixed exactly this; declarations never had the fix. |
| E3 | The root's dispatch strategy ignores the document's card (V) | `model/Modes.dispatchOf` (`:500-505`); `TemplatePanelController.dispatchNote` | Default strict, document's `apply-templates` says lexer: the run is lexer, the panel says nothing. `Modes.rootDispatch` is a hand copy of `RootPlanner.applyDirective` that `dispatchOf` does not use. |
| E4 | A late validation overwrites a newer edit's messages (V) | `ShapeshifterDesignController.validate` (`:1365-1366`) | Edit A then B; B's reply first leaves A's messages showing for B. A validation in flight when a sample is chosen replaces the run's messages with an older project's. |
| E5 | A failed run leaves the last trace shown as current (V) | `ShapeshifterDesignController` `onFailure` (`:1124-1131`); `BreadcrumbController.refresh` (`:82-89`) | `stale` is cleared and `trace` kept; the crumb says "last run failed" only with no trace. An edit made during the failed run is never run. A forgotten sample's early return (`:1092-1098`) leaves `runAgain` set, so the next sample runs twice. |
| E6 | The sample draws the last template's trace under the new one (V) | `SampleController.subject` (`:288-309`) | Switching template A to B: until B's run returns, any repaint (hovering a tree node, isolating, recolouring) draws A's frames in B's colour with B's labels. `setRead` clears for exactly this reason. |
| E7 | A regex is called valid that the template's encoding refuses (V) | `preview/ShapeshifterEditorService.patternInfo` (`:121`); `ShapeshifterPatternRequest` has no encoding | `\p{L}` in a RAW or table template: green in the editor, refused at validate. `explain` is computed without the encoding too. |
| E8 | An unreadable sample hides the compile's result (V) | `ShapeshifterEditorService.preview` (`:183-188`) | The compile's messages and notes are dropped and `compiled` is false; the DTO keeps `sampleRead` apart from `compiled` precisely so this would not happen. |
| E9 | A colour chosen explicitly that equals the palette's reverts to automatic (V) | `TemplateStripController.overrideOf` (`:644-655`) | It infers "override" by comparing with `Templates.colour(index)`, not by reading the colours held; reopening ticks Auto, and OK removes the override, so the template's colour then moves with its position. |
| E10 | Document colours reach CSS unsanitised (V) | `TemplateRow:84`, `TemplateStrip:494` | Colours are document data and arrive by import; seven other sites pass `Colours.safe`. A value such as `url(...)` is fetched by the chip's CSS (I). |
| E11 | A slow `explode` or `print` reply overwrites edits made meanwhile (V code, I timing) | `MatchEditorController.convert` (`:297-330`) | The callbacks apply `Templates.withMatch` to the snapshot taken when the request left. |
| E12 | Locking the document leaves rows editable, and their edits are dropped (V) | `Regex.onReadOnlyChange` (`:193-200`), `ClauseListPanel.onReadOnlyChange` (`:162-167`), `PartsController` (`:74`) | Rows take the flag only when built. A group name typed after a lock is refused by the controller, but the row has already moved (`GroupRow:142`), so it shows a binding the model lacks. The parts toolbar stays disabled after an unlock. |
| E13 | Bad numbers are changed rather than refused (V) | `Regex.getAdvance` (`:226-232`), `RegexController.commit` (`:290`), `SourceSettings` (`:170,178,245`) | Typing "x" over an advance of 5 writes 0; settings numbers raise, are caught, and Save is not refused. The guide's `setInvalidReason` is not used. |
| E14 | Offsets drift in a frame's own decoded content when it is not UTF-8 (V mechanism, I reach) | `preview/TraceChars:113-114,155` | Own content goes as `new String(own, UTF_8)` and is indexed as UTF-8; input and output already fall back to a byte a character. |
| E15 | A trace says less than it knows (V) | `TraceRecorder:46`; `PreviewRun:112-128`; `TraceChars:208-209,222-223` | Attempts past 20,000 are dropped with no message, and no client reads `attemptsSeen`; spans converted to characters are still labelled `BYTES`. |
| E16 | A `call` or `read` card hides what it calls or reads (V) | `model/Instructions.describe` (`:246-261`), `BodyCard:111-114` | `call max($1)` and `call min($1)` render alike, and so do `read json` and `read csv`. |
| E17 | The colour palette's selected and automatic states are never styled (V) | `ColourPalette:94,96` | `setStyleDependentName` makes `colour-palette__swatch-sel` and `__swatches-off`; the stylesheet has neither, and both break BEM. |
| E18 | The "As regex" line can go stale (V mechanism, I reach) | `PatternTreeController.printRegex` (`:722-730`) | It is skipped when the tree's text is unchanged, but the request also carries the library; a part changed by undo or the Source tab is not reprinted. |

*Inferred only:* `Clause.spell` uses `String.valueOf(double)`, which GWT spells `"1"` for `1.0`,
so a decimal literal may come back whole after a sibling row's edit (GWT mode only, where JVM
tests cannot see it); two fast sample uploads can finish out of order; a blur
commit on a group name rebuilds every row and may lose focus.

### 4.2 Facts with more than one source

| | Fact | Sources |
|---|---|---|
| F1 | The instruction kinds and their kinds of form | config's permits and `InstructionJson` families; `Instructions.FORM_KINDS` and `category()` (defaulting to TRANSFORM); `InstructionEditController`'s `spellable` (instanceof), `showKind` (string switch), `fill` (instanceof), `buildNode` (string switch); the 15 simple transforms twice there and again in `SimpleTransforms`. The editor's categories disagree with config's families (`call` is a transform here, invoke there; `apply-templates` invoke here, flow there). Only transforms are guarded, by `TestInstructions`. |
| F2 | An instruction's kind word | `Instructions.kind` serialises the whole instruction to read its tag, on every card render |
| F3 | A transform's arity, select and name | `SimpleTransforms.arity` restates `BodyCompiler:340-361`; `selectsOf`/`nameOf` (about 70 lines) restate `Transform.select()` and `Binding.name()` |
| F4 | The root's dispatch | `RootPlanner.applyDirective` and `Modes.rootDispatch` (E3) |
| F5 | Severity | an enum in config, a string on the wire, re-spelt in `TraceModel.rank`, `Mark.flagOf`, `SampleTrial.failure` |
| F6 | An output's unit | the engine's enum name as a string; `"EVENTS"` written in `BodyController`, `InstructionHues` and `OutputPaneController` |
| F7 | The format version | `ProjectText.CURRENT_VERSION = 5`; literal 5s in `BodyCompiler:320` and `ReferenceCheck:1240` |
| F8 | A template's palette colour by position | `ShapeshifterDesignController.colour`, `TemplateStripController.overrideOf`, `TemplateEditController.autoColour` (E9) |
| F9 | Whether a template is the document's | spelt out twelve times across the panel, strip, `Templates`, `Modes`, `Profile`, `MatchKind`, `BodyController` |
| F10 | The panel's row ids | defined in `TemplatePanelController`, `Patterns.rowId`, `SampleSource.rowId`; decoded again in `ShapeshifterDesignController` |
| F11 | An enum's wire spelling | `name().toLowerCase(Locale.ROOT)` eight or more times, beside config's `JsonFields.lowercase` |
| F12 | A pattern node's kind and children | five `instanceof` chains or tables: `PatternNodes.isContainer`/`withChildren`, `Templates.children`/`describe`, `PatternNodeEditController.Kind`, `PatternNodes.inlineText`; and a kind word taken from `describe(…).split(" ")[0]` |
| F13 | A read's options as a line | `Instructions.readLine` (sorted, spaces) and `ReadForms.optionsLine` (as written, commas) |
| F14 | A note's kind | string constants in `ShapeshifterNote`; `ProjectNotes` maps `ReaderNote.Reason` by a two-way ternary, so a new reason is silently `DECODED_WHOLE` |
| F15 | Accessor arities, condition operators, casts, integer binary casts, a records mode | `Instructions:1007-1023` against `RefExpression:130-152`; `Clause.Op` against `ConditionJson`; `castName` against `JsonFields`; `PartLabels.INTEGERS` beside `BinaryCast`; `Modes.readsEvents`/`ofRecords` restating the compile's rule |
| F16 | "The project compiled" | `valid` in `ShapeshifterValidation`, `compiled` in `ShapeshifterTrace` |

### 4.3 Dependency direction

- `client.model` imports `client.component` in five files. Eight imports are unused
  (`Templates`, `MatchKind`: `Delimiter`, `Parts`, `Regex`; `Patterns`: `Parts`; `Mark`: `Marks`)
  and Checkstyle here has no `UnusedImports` to say so. The ninth is real:
  `ProjectHost.captureHues()` defaults to `component.CaptureHues.inScope`, a model↔component
  cycle.
- Model code that is not UI lives in `component`: `Reach`, `InstructionHues`, `CaptureHues`
  (trace colours), and `BodyController`'s run annotation (`notes`, `annotationFrame`,
  `cardHue`), on which `InstructionHues` and `TemplatePanelController` depend.
- Components import controllers' constants: `RegexController.NO_GROUP` (from `Regex`,
  `GroupRow`, `Sample`), `PatternNodeEditController.Kind`, `SampleSourcePickerController.Kind`.

### 4.4 The UI guide

- **Child controllers inject their own views,** which the guide allows only for top-level
  screens and dialogs: `SourceSettingsController`, `TemplateEditController`, `SampleController`,
  `RegexController`, `DelimiterController`, `PatternTreeController`,
  `SampleSourcePickerController`.
- **Toolbar buttons made with no-op callbacks and then wired by `addClickHandler`:**
  `TemplatePanelController` (`:126-163`), `PatternTreeController` (`:125-207`),
  `PatternWorkbenchController` (`:134-140`), `Body`'s constructor; `Toolbar.button(…, Runnable)`
  already wires the callback, as `ShapeshifterEditor:86` uses it.
- **Controls that are not controls:** clickable `Label`s for ✎, ✕, "+ when", "+ case"
  (`BodyCard`), "+ sort key" (`SortListPanel`) and the sort row's remove, which no keyboard
  reaches; `DefinitionList` and `CardList` use `LinkButton` for the same jobs.
- **A raw browser dialog:** `Window.prompt` for a case value (`Body:509`), in a component.
- **Not `Component`s, or no template:** `TemplateRow`, `BodyCard`, `CardList`, `SortKeyRow`,
  `DefinitionList`, `NameEdit` extend `Composite`; `ClauseListPanel`, `CardList`, `SortListPanel`
  are built in Java.
- **Markup, styles and ARIA in Java:** the heat bar's width (`TemplateRow:119`); `style="--hue:…"`
  in generated markup (`Regex:419`, `Sample:248`, `Marks:287`); `left`/`top` in
  `PatternItemRenderer`; `SafeHtml` tables in `PatternTreeController` and `PartsController`;
  ARIA set in `Breadcrumb` and `Sample`; placeholders through `setPropertyString`.
- **Logic in components:** `InstructionEdit` keeps per-format option memory and adds a JSNI
  listener; `ShapeshifterDesign` holds the fold policy; `SourceSettings` maps strategies to
  strings; `ValueMatch` calls its controller's static.
- **Stories missing:** switch and case editing, sort keys, a for-each with a sort, editing a
  Settings field (bad numbers included), a failed or out-of-order run, and read-only for the
  workbench's regex, tree and delimiter forms.

### 4.5 Duplicated code

- Condition rows edited three times: `InstructionEditController`, `ConditionEditController`,
  `ConditionsAndLimitsController`.
- `DeclarationsController` and `CapturesController`, about 180 lines each, the same class; the
  dialog-OK sequence copied eight times across them, `PartsController` and `BodyController`.
- `formats()` and `functions()` line for line; `encodings` fetched by two controllers on every
  construction, uncached.
- The mark code: span nesting twice (`RegexController.patternMap`, `Marks.render`), lighting a
  group's spans three times, the `data-cap` attribute parsed three times, the
  mouse-out-to-a-child handler four times.
- `Bodies.path/parent/child` and `PatternNodes.path/parent/child`; `Modes.mapApply` and
  `Bodies.withBodies`, the former ending in `return node` where a new holder should fail (its
  comment says it would be a compile error; it is a silent skip); `Modes`' read-only walks
  hand-rolling `Instruction.walk`.
- Fourteen hand-written thirteen-argument `new Template(...)` calls, two of them in `Modes`
  bypassing `Templates.withBody`.
- The `explode` call twice; the node dialog's OK and Cancel twice; the stream-filter dialog in
  `SampleSourcePickerController`, `SteppingScreenController` and `MetaBrowserController` (the
  last two outside Shapeshifter).

### 4.6 Large classes

| Class | Lines | Jobs |
|---|---|---|
| `InstructionEditController` | 1,819 | Kind vocabulary; whether a node can be a form (pure, about 200 lines); field layout and help per kind; fill; build; field-text parsing (pure); reader and function help and `tryRead`; offers; condition and sort rows; the draft API |
| `ShapeshifterDesignController` | 1,389 | Wiring children; browser history; keys; reading the document; the sample; colours; edits, undo, redo; renames and modes; server lookups; run, validate, trace, cursor; hover and selection routing. Two meanings collide in its names: `record()` (navigation) and `record(State, String)` (undo) |
| `Instructions` | 1,216 | Kind vocabulary; card summaries; the reference grammar (about 850 lines); typed line to cards |
| `BodyController` | 979 | The draft lifecycle; card operations; run annotation |
| `Templates` | 887 | Withers; declared names; descriptions; project operations; trial projects; match blanks; the length grammar |
| `TemplateStripController` | 853 | Three views (settings, mode, template) and an inline match-line editor |
| `Modes` | 825 | Queries, author-facing text, rewrites, a generic body mapper |
| `PatternTreeController` | 816 | Toolbar, two anonymous subjects, nine edits, the library and its table, print, add line, in-place edit |
| `SampleController` | 798 | Seeding; request sequencing; trace to marks and rows (about 230 lines, pure, untested); subjects; isolation |
| `ProjectHost` | 30 members | Every job above, as one interface |

### 4.7 Dead and near-dead code

- Methods with no caller: `ShapeshifterEditor.getType`, `getPermissionsTab`,
  `getDocumentationTab`; `TemplateStripController.focusAddTemplate`, `editMatch`,
  `getTemplateId`; `PatternNodeEditController.Kind.isList/isSingle/isContainer`.
- Written, never read: `InstructionEditController.conditionJson`, `ConditionEditController`'s
  `json`.
- Unreachable: `skeleton()`'s transform branch; `setSampleSource(null)`'s clearing branch.
- Empty but read: `Instructions.TRANSFORM_KINDS`; the `string-join` entries in `WORD_OF` and
  `WORD_HELP`.
- DTO fields no client reads: `ShapeshifterValidation.canonical`, `Format.takesRoute`,
  `Frame.depth`, `Attempt.nanos`, `Attempt.inputOffset`, `ShapeshifterTrace.attemptsSeen` (E15),
  `ShapeshifterNote.template`; `ShapeshifterTrace`'s fourteen-argument constructor, used once.

### 4.8 Naming and conventions

- "Presenter" where there are controllers: `bodyPresenter`, `editPresenterProvider`,
  `ProjectHost`, `SortKey`, `PatternTree`, `PatternTreePanel`, `SampleSourcePickerController`.
- A read called a call: `CostNotes.onCalls`, `InstructionEdit:72,413`, `Templates:502`,
  `ShapeshifterDesignController:939`, `ShapeshifterNote`'s doc.
- `where` for `conditions`: `Templates:266`, the story `TheWorkbenchFoldsAnEmptyWhere`.
- Words out of date: `MatchKind.TREE` spelt "tree" where the model says `pattern`;
  `SimpleTransforms` and `InstructionEditController` saying "eight" of seven or fifteen; "Run on
  the crumb" shown to the author, where Run is on the toolbar; `TemplateRowData` carrying
  sections, parts, the sample and add links.
- Fifteen test classes named `*Test` rather than `Test*` (`BodiesTest`, `ModesTest`, `MarksTest`
  …); nested enums declared at the top of `CaptureEditController`, `PartEditController`,
  `PatternNodeEditController`; `<p>` and `{@code}` inside `///` in `Clause` and
  `ClauseListPanel`.

### 4.9 The wire

- Two JSON tokenisers: the server reads a project through Jackson and adapts the tree
  (`ProjectReader`), the client and the server's own `print` through `JsonText`; the mapping is
  one, the syntax errors are worded two ways.
- A pasted sample is always encoded as UTF-8 (`ShownText.ofSample` with no encoding from
  `ShapeshifterDesignController:1085`), whatever the project declares (§7 Q5).
- `preview` with a stored record reads stream data under the caller's permissions with no audit
  event; the resource's doc says the editor's endpoints touch no document (§7 Q6).
- `ShapeshifterPatternRequest` carries a regex to two endpoints and a tree with the library to a
  third.
- `ShapeshifterTrace` holds seventeen fields and eight nested classes; matched attempts
  duplicate frames, each frame repeats its template's name, offsets are `long` that the client
  narrows. At its caps it is plausibly tens of megabytes (I); nothing has measured it.

---

## 5. The target composition

The editor keeps its two packages and its one rule: `model` holds logic and no widgets,
`component` holds components and controllers. What changes is that the model is wholly below
the components, the facts in §4.2 come from config, and the four large controllers become the
jobs they already are.

**Config publishes** (each small, and each removes a hand copy):
- a kind word per instruction without serialising (F2), and the family of each kind, from
  `InstructionJson`'s six families (F1);
- the root's dispatch, `Instruction.rootDispatch(body)`, used by `RootPlanner`,
  `DispatchChecks` and `Modes` (E3, F4);
- the format version as a constant (F7), integer-ness on `BinaryCast` (F15);
- `Holder.withBodies(List<List<Instruction>>)` on each holder record, replacing
  `Bodies.withBodies` and `Modes.mapApply`'s holder half (§7 Q1).

**The model** (`client.model`), importing nothing from `component`, held by an import test as
`TestFormatSeam` holds the seam:
- `InstructionForms`: one form per family (`kind`, `canShow`, `layout`, `fill`, `build`) over a
  plain `Fields` interface; `FORM_KINDS` and the categories derived from it; a test walking the
  sealed tree fails on any instruction with no form. `InstructionEditController` shrinks to
  about 600 lines.
- `Instructions` split: `RefSpelling` (the reference grammar; §7 Q2 asks whether it belongs in
  config), `CardLines`, `InstructionKinds`, `InstructionSummaries` (E16 fixed there).
- `Templates` split: `TemplateCopies` (one copy helper knows the thirteen arguments),
  `Trials`, `MatchDescriptions`, `DeclaredNames`; `Modes`' rewrites to `ModeRewrites`.
- New homes for what the components hold: `TraceHues` (`Reach`, `InstructionHues`,
  `CaptureHues`, one output-unit constant), `CardNotes` (the run annotation), `SampleMarks`
  (trace to marks and rows, JVM-tested), `RowIds` and `Templates.isDocument` (F9, F10),
  `TemplateColours` (F8), `PatternNodeKind` (F12), `NodePaths` (`Bodies` and `PatternNodes`),
  `FormFieldText` (field parsing, enum spelling through `JsonFields.lowercase`).

**The components** (`client.component`):
- Out of `ShapeshifterDesignController`: `RunSession` (run, validate, one request sequence,
  trace, cursor, stale, messages, notes; E4, E5), `ProjectEdits` (project, colours, modes,
  undo), `DesignNavigation` (history, keys), `SampleChoice`, `ShapeshifterCatalogue` (formats,
  functions, encodings, each fetched once per editor). `ProjectHost` becomes role interfaces
  (`ProjectEditing`, `RunView`, `Catalogue`, `Samples`).
- `ConditionRowsController` on `ClauseListPanel`, used by the `if` card, the when dialog and the
  conditions; one `TemplateListController<T>` for declarations and captures, with a
  `DialogEdits.onOk` helper.
- `MatchLineEdit` out of `TemplateStrip`; `PatternLibraryController` and a `TreeSubject` out of
  `PatternTreeController`; `SampleRun` out of `SampleController`; one mark toolkit (`Marks`
  drawing the regex map too, one lighting loop, one attribute codec, one pointer-leave helper).
- Sub-packages only if ruled (§7 Q3): `shell`, `navigator`, `body`, `match`, `workbench`,
  `sample`, `condition`, `run`, `mark`.

**The wire:** severity, note kind and output unit typed (F5, F6, F14); the compile's result one
shape in `validate` and `preview` (F16, E8); the dead fields of §4.7 dropped; the pattern request
split into a regex request with an encoding (E7) and a print request; the trace left as it is
until measured.

---

## 6. The plan

Ordered so that each step is useful alone and the defects come first. Each step is a commit,
with an independent review before it is offered, and the GWT compile and the Shapeshifter
stories in its gate.

| Step | What | Fixes | Churn |
|---|---|---|---|
| T1 | The model's and the body's defects, each with a regression test: E1, E2, E3 (with `rootDispatch` in config), E9, E10, E16, E17; the GWT decimal spelling checked in GWT mode | E1–E3, E9, E10, E16, E17 | small |
| T2 | The run's defects: request sequencing for validate and run, a failed run marked, the sample cleared on a new subject, the match conversion guarded, read-only reaching the rows, bad numbers refused in the field | E4–E6, E11–E13, E18 | small to medium; `RunSession` may be cut here, as the place the sequence lives |
| T3 | The wire's defects: the pattern request's encoding, the compile kept beside an unreadable sample, own content's offsets, an attempts-truncated message, the unit label; a pasted sample in the project's encoding (Q5); a stored record's preview audited (Q6) | E7, E8, E14, E15 | small, both sides |
| T4 | Config publishes (§5); the model imports nothing from `component`, held by a test; the unused imports gone | F1–F4, F7, F15, §4.3 | small to medium |
| T5 | `InstructionForms`, and the `Instructions`, `Templates`, `Modes` splits | F1, F12, F13, §4.6 | medium |
| T6 | The controller splits: `RunSession` (if not cut at T2), `ProjectEdits`, `DesignNavigation`, `SampleChoice`, `ShapeshifterCatalogue`; `ConditionRowsController`, `TemplateListController`; `MatchLineEdit`, `PatternLibraryController`, `SampleRun`; the mark toolkit; `ProjectHost`'s roles | §4.5, §4.6 | medium to high |
| T7 | The guide: views attached by parents, toolbar callbacks, `LinkButton`s for the label controls, a case-value dialog in place of `Window.prompt`, templates for the Java-built components, no inline styles or ARIA in Java, the missing stories | §4.4 | medium |
| T8 | The wire tidied: typed vocabulary, one compile result, the dead fields and constructors, the pattern request split | F5, F6, F14, F16, §4.7, §4.9 | medium |
| T9 | Dead code and names (§4.7, §4.8) | | small |
| T10 | Sub-packages, if ruled | | high |

### 6.1 T1, as built (2026-12-21)

| | Fix | Proved by |
|---|---|---|
| E1 | `InstructionEditController.cases`: a case keeps the body of the case with its value; a line whose old value has gone was renamed and keeps the body at its place; any other line is a new, empty case | `TestInstructionEditController#aCaseAddedToASwitchStartsEmptyAndTheDefaultStaysTheDefault`, `#aCaseKeepsItsBodyByItsValueAndARenamedOneByItsPlace` |
| E2 | `model.PairLines`: one exact `from = to` spelling for translate's replacements and a map declaration's entries, a `=` in a `from` spelt `\=` | `TestPairLines` (three tests); `WireFormCensusTest` unchanged |
| E3 | `Instruction.rootDispatch` in config, used by `RootPlanner`, `DispatchChecks` and `Modes` (the two copies gone); `Modes.dispatchOf(project, null)` counts the project's strategy only where the run enters the group itself, beside the group's sites | `ModesTest#theDefaultGroupDispatchedByTheDocumentHasTheStrategyItsCardSays`, `#theDefaultGroupEnteredByTheRunAndDispatchedByASiteThatDisagreesHasNoOneStrategy` |
| E9 | `ProjectHost.colourOverride`, the choice held, in place of `TemplateStripController.overrideOf`'s inference | story `ShapeshifterTemplate/AColourChosenStaysChosenWhenItIsThePalettes` |
| E10 | `Colours.safe` at `TemplateRow` and `TemplateStrip` | story `ShapeshifterTemplate/AColourThatIsNotAColourIsNotDrawn` |
| E16 | `Instructions.describe` names a call's function and a read's format | `TestInstructions#aCallOrReadCardNamesWhatItCallsOrReads` |
| E17 | `ColourPalette` marks with BEM modifiers (`__swatch--selected`, `__swatches--auto`) that `colour-palette.css` styles | the E9 story |
| decimal | `Clause.fractional`: GWT prints `1.0` as `1` and `1e21` as `1e+21`, which read back as a whole number and as text | `TestClause#aFractionalNumberReadsBackFractionalAsEitherPlatformPrintsIt`, fed both platforms' spellings |

**Review (read-only, independent), applied:** a key holding `=` was still rewritten (M1: the
`\=` spelling); two doc comments split from their methods (M2); case bodies followed position,
so removing or moving a case line moved bodies (M3, older than T1: now by value); the default
group's strategy ignored a site nested in the document's `if` (L1); stale names of
`RootPlanner.applyDirective` (L2); a three-way ternary in `describe` (L7, now `subject`).
**Left, as recorded:** `-0.0` prints `0.0` in GWT and loses its sign, and `NaN` and `Infinity`
pass through, none of which the form can produce (L4); a translate whose `to` list is shorter
than its `from` is padded with `""` on an untouched save, the same meaning (L6). **Open, for
T7:** the E1 and decimal tests prove the helpers, not their wiring (`buildNode` → `cases`,
`spell` → `fractional`); a switch story, already among §4.4's missing stories, closes it (L5).

Gate: config, engine and client tests; Checkstyle on the three modules and the workbench; all
354 Shapeshifter stories with the GWT compile, run again after the review's fixes.

### 6.2 T2, as built (2026-12-21)

| | Fix | Proved by |
|---|---|---|
| E4 | `ShapeshifterDesignController` counts the checks asked for; a validation answered after a later check, or once there is a sample, is dropped | story `ShapeshifterRun/ALateValidationSaysNothing` |
| E5 | `runFailed`: a failed run leaves the trace stale and says so in the crumb and the pane; an edit made during it is run; a forgotten sample clears the run queued and the failure; a run answered after its sample was let go of is dropped. `ProjectHost` gains `isRunning` and `runFailed` | stories `ShapeshifterRun/ARunThatFailsSaysTheTraceShownIsAnEarlierOnes`, `AnEditDuringARunThatFailsIsRun` |
| E6 | `SampleController.newSubject` clears the last subject's trace for any subject; a reply that a follow-up replaces is not kept, and not held as its key's answer | story `ShapeshifterRun/ASlowTrialIsDrawn`, which does not reach H1 (below) |
| E11 | `MatchEditorController.replaceIfUnchanged`: an explode or print answer is taken only where the template still holds the match asked of; otherwise the picker shows the kind it holds | none (§8) |
| E12 | `ClauseRow` and `GroupRow` take `setEnabled`, which `ClauseListPanel` and `Regex` call on a lock; the parts toolbar follows the lock both ways | story `ShapeshifterTemplate/ALockReachesTheGroupRows` |
| E13 | `InputChecks.wholeNumberFrom` and `parseWholeNumber` (one reading for the check and the read); the settings' numbers refused under their fields, Save taking the author there, Advanced not folded over one; the regex advance refused, said under its row, the advance held standing | `TestInputChecks`; stories `ShapeshifterTemplate/ABufferSizeThatIsNotANumberIsRefused`, `AnAdvanceThatIsNotANumberIsRefused`, and the read-only stories |
| E18 | `PatternTreeController.printRegex` keys its request on the tree and the library | none (§8) |

**Review (read-only, independent), applied:** a reply dropped for a follow-up left its key held,
so a second try of the same subject drew nothing (H1); a disabled advance box, or `5.0`, reached
`Integer.valueOf` and threw, which two read-only stories caught in the first gate (H2: one whole
number reading in `InputChecks`); the advance said nothing (M1: a line under its row, as no form
group holds it); a folded Advanced hid an invalid field from Save (M2); a forgotten sample left
"the last run failed" (M3); E4's story only asserted an absence (L1: the fresh answer's message is
asserted too); invalid advance text could reach another template through a non-regex one (L2); a
reason outlived the text it was said of (L3); a dropped conversion left the picker on the kind
chosen (L4); a run answered after its sample was let go of was drawn (L5, older than T2). **Left:**
H1 has no regression test: its story was found to pass without the fix, as selecting the template
shown does not try the sample again, and it was renamed for what it does show. E11 and E18 have no
story: the first needs a reply slowed past an edit in the match editor, the
second a part changed by undo while the tree is shown; both are read from the code, and §8 says so.

Gate: the widget and client tests; Checkstyle on the client, widget and workbench modules; all 361
Shapeshifter stories with the GWT compile, then the run stories again after their timing fixes.
`AnEditDuringARunThatFailsIsRun` asserts that the edit's run was asked for, which the code before
T2 never asked.

### 6.3 T3, as built (2026-12-21)

| | Fix | Proved by |
|---|---|---|
| E7 | `ShapeshifterPatternRequest` carries the encoding the regex's template matches in (`Templates.matchEncoding`: its own, else the project's); `PatternInfo.inspectAs` looks under it, as UTF-8 where the label is none, `auto`, unknown or of the transcode family | `TestShapeshifterEditorService.patternInfoLooksUnderTheTemplatesEncoding`, `TestTemplates` |
| E8 | `PreviewRun.unreadable`: a sample that cannot be read keeps the compile's result, its messages after the sample's and its notes | `TestShapeshifterEditorService.aSampleThatCannotBeReadKeepsWhatTheCompileSaid`, `aFileNoLongerHeldIsSaid` |
| E14 | `TraceChars.shownOf`: content a frame reported of its own is shown as output is, UTF-8 where it is and a byte to a character where not, its text and every offset into it counted alike; slices of it follow it | `TestTraceChars.aFramesOwnContentThatIsNoTextIsCountedAsItIsShown` |
| E15 | Attempts past the cap are said; spans and instructions converted to characters are labelled `CHARS` (`ShapeshifterTrace.CHARS`), the stories' and client tests' fixtures with them. `attemptsSeen` stays until T8 drops it | `TestShapeshifterEditorService.attemptsPastTheCapAreSaid`, `previewRunsTheSampleAndReturnsTheTrace` |
| Q5 | Pasted text is written in the charset the project declares, a warning and UTF-8 where it cannot be; the Data section says `· as <encoding>` where that is not UTF-8 | `TestShapeshifterEditorService.aPastedSampleIsWrittenAsTheProjectDeclares` and its fallback; `TestSampleSource` |
| Q6 | `ShapeshifterResourceImpl.preview` is manually logged: a stored record's reading goes through `PipelineEventLog.stepStream` with stepping's event id, a sample that could not be read or a run that threw as its failure; text and files are not audited | `TestShapeshifterResourceImpl` |

**Review (read-only, independent), applied:** Q5 made a sample sent with no charset mean the
project's, while the client sent none for text taken from a frame's own content, so a trial ran
on other bytes than the run had (1: `TraceModel.encodingOf` now always names one); own content
shown a byte to a character had no charset to be sent back in (2: `Frame.contentEncoding`); the
editor dropped E8's notes behind a guard whose comment had become false (3); a trial over a file
no longer held, of a project that compiled, fell through to "0 records" (4: `paint` tests the
read first, and the story `ShapeshifterNative/AFileNoLongerHeldIsSaid` now sends the shape the
server does); the attempts message fired for attempts left out past the input shown, not only at
the cap, and came after the compile's (5); a UTF-16 source, pasted or stored, was marked at half
its offsets, as the engine counts in the UTF-8 it transcodes to (6, older than T3 for stored
records: a transcoded run is now indexed over that UTF-8, and named in the charset it came in);
a CJK source was shown a byte to a character (7, the same fix); the Data label read spaces in a
label unlike the engine (8); one story fixture still said `BYTES` (9); the audit's id is
`SourceLocation.getIdentifierString`, and text or a file is held not audited by a test; E7's test
named an encoding the engine does not know, and now tries a table encoding too. **Left:** an
encoding a template inherits through dispatch is not followed by E7 (as the code says); `explain`
and `explode` still look as UTF-8; a run that throws before it reads a record is audited as a
failed read; the audit names no Shapeshifter document, as the request carries none; an unknown
label in the Data line is said as written, which the compile refuses by name; a CJK source whose
project does not compile is still shown a byte to a character.

Gate: the pipeline and client tests and the engine's pattern tests; Checkstyle on the shared,
client, engine, pipeline and workbench modules; all 361 Shapeshifter stories with the GWT compile,
after the review's fixes. Run against the code before their fixes, and failing there: E14's and
Q5's tests, the UTF-16 test, and the stories
`ShapeshifterNotes/ANoteFollowsTheCompileWhenTheSampleCannotBeRead` and
`ShapeshifterNative/AFileNoLongerHeldIsSaid`. E7's, E8's, E15's and Q6's tests were not run
so; each asserts what the code before could not give (an encoding the request did not carry, the
compile's result it dropped, a message it never said, a label it never used, a call it never made).

---

## 7. Questions for the owner

| | Question | Recommendation |
|---|---|---|
| Q1 | Config records gain `Holder.withBodies` (each holder rebuilt with new bodies), which `Templates`' doc (`:49-50`, the records stay plain) argues against. | Yes: two hand copies of the per-holder rebuild exist, and one of them skips silently (§4.5); the method is the holder's own shape, not behaviour. |
| Q2 | The reference grammar (`Instructions`' about 850 lines that read and spell `$1`, `size(xs) as number`, `[last]`) moves to config as `RefSpelling`, so the server and the docs can share it. | Yes, at T5: it is the one text form of `RefExpression`, already Java 17-safe, and its only home is the client today. |
| Q3 | `client.component` (84 files, flat) gains sub-packages; the guide places controllers "in the area's `client.component` package". | Yes, last (T10), and only after T5 and T6 have made the groups obvious; widening package-private helpers is the cost. |
| Q4 | Plan order against design 55's hot steps (S10 to S14). | T1 to T3 (the defects) now, before the hot steps; T4 onwards after them. |
| Q5 | A pasted sample is encoded as UTF-8 whatever the project declares. | Encode it as the project declares, so a UTF-16 project is tried on UTF-16 bytes; say so in the sample's line. |
| Q6 | `preview` of a stored record reads stream data with no audit event. | Audit it as stepping audits reading a stream, since it is the same act. |
| Q7 | The trace's size (attempts duplicating frames, names per frame, `long` offsets). | Leave until a preview is measured slow; nothing has. |
| Q8 | The server reads project text through Jackson and the client through `JsonText`. | Leave: the mapping is one, and only the wording of a syntax error differs. |

**Ruled 2026-12-21:** Q1 to Q8, each as recommended. Q5 and Q6 join T3.

---

## 8. Unverified

- E10's consequence (what a crafted colour can make CSS fetch) and E14's reach (whether a real
  run decodes non-UTF-8 own content) were not tried; T3 fixed E14 against a recorder fed by hand.
- E11, E18 and the inferred items under §4.1 are read from the code, not timed or reproduced;
  T2 fixed E11 and E18 without a story for either, and its review's H1 without one (§6.2).
- The trace's size at its caps (§4.9) is an estimate.
- Keyboard activation through the twice-wired toolbar buttons (§4.4) was not checked.
