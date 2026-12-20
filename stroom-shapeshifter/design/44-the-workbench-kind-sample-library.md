# Design 44 — The workbench: one kind, a sample, and a library of parts

Status (design 57, 2026-12-20): built; a dated build log, each section the editor as built that
day and current where no later section or design replaced it. `XPresenter` names read as the
component and controller of that name since the rebuild of 2026-11-10 (`stroom-gwt/UI-GUIDE.md`).
Replaced within this design: §5c's placing by §5e, §5d by §5f, §5j's conditions 2 and 3 by §5q,
§5s and §5t, §5s's inferred kind by §5t. Replaced by later designs: §1's match kinds (design 51
§6.1), the guard (design 51 M3: `conditions`), §5l's chunked root (design 53 W11), when the role
picker and Patterns show (design 48 §7 C2, C7, C9), the template and mode dialogs (design 47 §3 B).
Ruled and not built: a second source template refused (§5m; design 57 Q13), sample edits undone
(§5s; design 57 Q8). Withdrawn: `onSkip` (§5g; design 57 Q13).

*Proposed 2026-09-21, from the owner's first sitting with the workbench in a browser: "the
pattern workbench has no sample input and there is nowhere to click to ok/cancel pattern
changes"; the tab bar not following a click after a conversion; "I think the type should be a
drop down selection as tabs make it seem more like these are different areas to configure
rather than the choice of match type"; and, on composition, "how would we compose with
combinators, e.g. combine regexes into a composite pattern?" §1 built the same day; §2 and §3
built 2026-09-21.*

Design 18 §5.6 is the design of the workbench; design 43 §4 placed it in Stroom as
presenters and built it through phases A2 and B. This design takes three things the first
real use found — one wrong shape, one unbuilt half, one missing piece of the model — and
settles each. It does not reopen design 18's rulings on live commit or on the workbench being
in place rather than modal; §1 restates why those hold.

## 1. The match kind is one choice, not four places — built 2026-09-21

**What was wrong.** The match editor was `LinkTabPanelView` with four tabs: Regex, Pattern
tree, Parts and Other, the last a kind picker over a JSON wire-form editor. Read as a Stroom
user reads tabs — separate areas of a thing, each with its own settings — that is four
things to configure, and the actual choice, *what kind of match is this*, was hidden in the
fourth. There was also a fault the shape invited: a kind conversion is asynchronous (`explode`
and `print` go to the engine), and `setTemplate` had a rule "if Other is open, stay on Other"
that ran on the reply while the outgoing tab was still the selected one, so Regex → tree →
parts → Other → Regex left the body on Other until a second click found the match already a
regex and simply showed it.

*Superseded by design 51 §6.1, M11, M17 and M19 (built 2026-12-12, §11.5 step 5a): the picker
offers the byte kinds (regex, pattern tree, parts, delimiter), `path`, `value`, `source` and `all`;
a named template has no match and is shown apart.*

**The shape now.** `MatchEditorPresenter` has a view of its own: a **Match kind** picker —
regex · pattern tree · parts · delimiter · source · all · named (`MatchKind`, which is also
what the chip's word comes from) — over a body that is the kind's form. Regex, tree and
parts keep the forms they had (`RegexPresenter`, no longer `RegexTabPresenter`, since there is
no tab); delimiter is its four fields (`DelimiterPresenter`, the Other
tab with the picker and the editor taken out of it); source, all and named have nothing to
set, so the body is a sentence saying what the kind means. **Choosing a kind means "make it this kind"** (2026-09-22, on the owner's report that source
could not be switched back to regex). Switching away from a regex to source already discarded
the regex; refusing the way back because a source "cannot be re-expressed as a regex" made the
picker a one-way door. So a kind with no pattern to carry — source, all, named, delimiter —
arrives blank in either direction, and the one refusal left is a match that *does* hold a
pattern the new kind cannot carry: a sequence of several parts, whose takes, seeks and reads
are not a single pattern. `Templates.blank(kind)`, `singlePattern` and `holdsPattern` are the
arithmetic, pinned in `TestMatchKind` — the presenter itself no JVM test can reach.

**And what a kind held is kept for the session** (2026-09-22, the owner's follow-up): moving
through a kind to reach another — a regex to a source and back — should not cost what was
typed. The match editor keeps the last match of each kind for its subject, refreshed on every
reading of it, and a kind with nothing to carry into it arrives at that draft rather than
blank. Kept only while the workbench is open on that subject: closing it, or retargeting to
another template, clears the drafts, because a kept regex is this template's and not the next
one's. Only the current kind is ever in the document — the rest are drafts, which is why they
do not survive the session that made them.

**The body always shows the model.**
Choosing a kind converts the match where the engine can say what it means — regex ⇄ tree
through `explode` and `print`, either into a one-part sequence — and the plain kinds replace
outright (a delimiter arrives as one field per line, `"\n"`, to be edited); a conversion the
engine cannot make warns and the picker springs back to the kind the match is. No sticky
rule: the reply to a conversion shows the kind the model now has, whatever was showing when
the request went. The tree editor's node kinds lead with `regex` and a new node is a regex,
since a tree is mostly built of them (§3).

**The wire-form editor is gone.** The Source tab is the wire form of the whole document; a
second JSON editor of one match, in the workbench, was the Other tab's way of reaching kinds
that had no form, and every kind has one now.

**Why there is still no OK/Cancel** (design 18 §5.6, revised 2026-08-26, restated because the
question came back): the workbench is not modal — clicking another template retargets it in
place — so a draft that Cancel could discard would be a trap the moment the author browsed
away. Every field commits live, as everywhere else in the editor; regret is answered by
global undo (design 18 Q10, ruled *yes, in B*, built 2026-11-24 as design 49), not by a per-surface Cancel.

## 2. The sample and the live matches — built 2026-09-21

The half of design 18 §5.6 the workbench never got: regex101's left column. Design 43 §4.1
listed it — "workbench: sample and live matches — renderer, needs a `match` endpoint (B)" —
and phase B built the trace and the navigator instead, so until today the only match feedback
was indirect, through the content pane after a rerun of the whole project.

**No `match` endpoint: the trace already knows.** The draft of this section planned an
endpoint that compiled a match and ran it over a sample, returning spans. Built instead: the
run reports what it already has. `Instrument.onGroups` follows a frame's `onMatch` with every
group of the match — bound to a capture or not — by number, name where the match names it (a
regex's named group, a tree's label, a part's label; `CompiledMatch.groupNames()` says which),
and its place in the frame's content, placed exactly as a capture is (a group the content does
not hold, a lookahead's say, is `NOT_A_SLICE`). `TraceRecorder` keeps them, `TraceChars`
converts them to characters, `ShapeshifterTrace.groups` carries them and `TraceModel.groups`
reads them. One match loop, one conversion, one wire, and the navigator can show unbound
groups too whenever a pane wants them. Only a watched run pays.

**The sample is an experiment on the document's own run path.** `SamplePresenter` sends
`preview` a project of one template — the subject's match, encoding and consumption under the
document's source settings, at the root, with no guard, limits, declarations, captures or body
(`Templates.experiment`) — so every match is found and nothing else runs; the trace that comes
back is read for that template's frames, their groups and the places it was tried. Regex, tree,
parts and delimiter kinds; source, all and named have no pattern to try and the pane says so.
The text is seeded from the cursor's frame, else the document's sample, when the workbench
opens or retargets to another template; what the author has typed stays theirs across a
retarget. Every keystroke reruns on a 400 ms debounce, one request in flight, the same text
and match never sent twice.

**What it shows.** The sample painted with `Marks`, as the content pane paints: each match an
outlined span in the template's colour, each group inside it a span in its capture hue
(`RegexPresenter.hue`, by group number, so the pattern map and the sample agree), a gap mark
where the template was tried and did not match; a summary line — *3 matches · tried at 5
places*; and a table, one row a match with its offset and length and every group's name and
value, a dash for a group that took no part. **Isolation**: a group clicked in the regex map,
or a labelled node selected in the tree, leaves only that group's spans painted.

**Layout.** The workbench's centre is a west/centre split: the sample at 420 px on the left,
the match editor on the right; guard and limits beneath both as before. *Superseded 2026-11-20:
§5p.*

**Not built: per-node spans for unlabelled tree nodes** (Q4). A labelled node is a group and
gets a span for free; an unlabelled one would need the compiler to label it synthetically.
Wanted only if labels prove not enough.

## 3. A library of parts, in the project

Composition is already the model: design 38 §2 — a match is a tree, a regex is one kind of
leaf, `sequence(ref("IP_ADDRESS"), tag(" "), ref("NAME"))`. What is missing is *define once*:
`ref` resolves against the standard library alone, and design 38 §4's audit recorded the
project's own library as not built because no fixture or real file had needed one. The
owner's question is that need.

### 3a. The model, the engine and the wire — built 2026-09-21

**Model** (config module): `Project.patterns`, an ordered map of name to `PatternNode`, on
the wire as `"patterns": {"HOSTNAME": {…}}`, written only when there is one; `readPatterns`
and `writePatterns` exchanged on their own like a pattern node is. A blank name is refused
at read. `Project` gained `withSource`, `withTemplates` and `withPatterns`, and every place
the client rebuilt a project by hand uses them, so nothing can drop the library on the way.

**Engine.** `MatchCompiler` carries the project's parts to `PatternCompiler`, which compiles
a tree against the standard library alone when the tree names none of them, and otherwise
against a library of the standard entries plus **the parts the tree reaches** — directly or
through one another — lowered by the same compiler instance, so a labelled node inside a part
carries its cast into the naming template's plan, and a label in a part the tree never names
cannot collide with one of its own. **A project name may not be a standard-library name**:
`refuseShadowing` runs once per project, used or not, so a `ref` never means two things and
the standard entries stay what the documentation says. The config module cannot check this —
it does not know the library — so it is the compiler's refusal, not the reader's (Q3 amended).
An unknown name and a cycle are the regex library's own refusals, wrapped as the template's
`ConfigException` as before. `PatternPrint` takes the parts too and prints a project `ref` as
its definition, the project's before the standard library's, refusing a cycle by name.

**Wire.** `ShapeshifterPatternRequest.patterns` — the library in its wire form, null for
none — so `print` can render a tree that names a part; both client callers send it. The
`library` endpoint is unchanged: the client holds the project, so it holds the parts.

**Pinned.** `ProjectLibraryTest`: a `ref` matches as the part inlined would, parts reach one
another with the standard library beneath, shadowing, an unknown name and a cycle are refused
with their names, the library round-trips in order and is absent when empty, and the printer
resolves and refuses. `library_parts` in the fixture corpus: the text-steps line composed of
four parts, byte-identical output to `progressive_text_steps`. The print endpoint pinned with
and without the library.

### 3b. The client — built 2026-09-21

- **Patterns in the nav panel**, a section beneath the templates' modes (design 18 §5.9's
  library pane, editable): a row per part — name, *used by n* or *unused* — with a row id of
  its own (`Patterns.rowId`, never a template's uuid). The toolbar's link icon adds a part (a
  name, then an empty regex leaf to edit); with a part selected, the edit and delete icons
  rename and remove it — a rename follows every `ref`, in templates and in other parts, and a
  removal is refused while anything names it. `NamePresenter` (the mode-name prompt,
  generalised) asks for the name, refusing one the project or the standard library has.
- **Selecting a part opens the workbench on it.** The workbench is subject-agnostic now: a
  template's match, or a part. For a part the kind row is hidden (a part is a tree), guard and
  limits are hidden (they are a template's), and the sample tries the part as a one-template
  experiment whose match is `{"pattern": {"ref": NAME}}` with the library beside it — so the
  part's labels are the groups the sample paints. Closing the workbench on a part leaves it:
  the document row is selected, so the next edit does not reopen it.
- **The tree form edits a `Subject`** — a template's match or a part — read live from the
  host and written as one rewrite of the project, so an edit that also touches the library is a
  single replacement. Two toolbar actions (design 44 §3): **extract** (link icon) names the
  selected node, makes it a part less its label — the label is the tree's use of it and stays —
  and leaves a `ref` in its place; **inline** (unlink icon) puts the part a `ref` names back,
  keeping the tree's label. A part's own root cannot be extracted.
- **The `ref` picker** in the node editor lists the project's parts before the standard
  library's.
- `Patterns` is the model of it, JVM-tested: uses, define, remove, rename, extract, inline, and
  a node walker that treats a label's body as a node of its own.

## 4. The tree as Stroom draws a tree — built 2026-09-22

*From the owner, on the first sitting with the workbench: "could we make the pattern tree look
more like a stroom expression tree? Could we also lose the JSON source pane as we don't need
it? Is parts the same as pattern tree or is the UI just confusing the mechanism for building
combinators?"*

**The tree is boxes and connectors.** It was a nested `<ul>` of text rows, which read as a
file listing rather than as a composition. It is now built from the widgets Stroom's own
expression editor and pipeline structure editor are built from — `TreePanel`, `Box`,
`TreeRenderer2`, `BracketConnectorRenderer`, `CenteredParentTreeLayout` — with the expression
editor's own box classes, so a composition here reads the way a condition reads there: a
container is a short box carrying the combinator's word, a leaf a wider one carrying what it
matches, and the shape is read across the boxes rather than down an indent. `PatternItem` is
what the view lays out — path, parent path, label, container, labelled — identified by its
path, since two nodes of a tree can be the same value and still be different nodes. Selection
and double-click are the presenter's as before, by path; the toolbar is unchanged. Not yet
taken from the expression editor: dragging, and editing inline in the box rather than in a
dialog.

**The wire-form panes are gone**, from the tree form and the parts form both. Every node kind
and every part kind is reachable from the rows, so unlike the guard — whose rows genuinely
cannot express an `or`, a `not` or a comparison of two references, and which keeps its wire
form for that — they were a second way to say what the rows already say. The Source tab is the
document's wire form and the place to paste one.

**Parts is not the pattern tree, and the name said otherwise.** A tree is *composition*:
sequence, choice, optional, repeat, peek, not, over leaves and `ref`s, lowered to one plan on
the regex engine with backtracking inside — this is the combinator builder, and §3's library
is what makes its parts reusable. A `parts` match is *framing* (§3b, design 39): patterns
interleaved with `take`, `seek` and `read`, run in order with **nothing backtracking across
parts**, and lengths taken from a label matched earlier or from a variable — which is what a
length-prefixed or binary format needs and no regex can say. `[pattern A, pattern B]` is
therefore not `sequence(A, B)`; the one-part case is the overlap, which is why the kinds
convert there. The word "parts" read as "pieces of a pattern", which is exactly what a tree's
`sequence` is, so the picker now says **framed sequence**, and every kind carries a line
saying what it is beneath the picker (`MatchKind.note()`).

## 4a. Reading and building a tree — ruled and built 2026-11-20

Asked whether the tree was easy to create and edit, the answer was: easy to make from a regex,
costly to build from nothing, and workable but hard to debug. A node cost six or seven actions,
each through a modal dialog; a tree that matched nowhere said only *No matches*; only a labelled
node marked the sample, so what an unlabelled one took could not be seen; and the toolbar was ten
icons in a row. Four changes, each with its story in `ShapeshifterTreeStories`.

**Every node marks what it matched** (`ANodeMarksWhatItMatched`). The workbench's trial of a tree
labels every node below the root that has none (`PatternNodes.labelEvery`), with a name made of its
path no author would choose (`ssnode2x0`), so the engine reports each node's stretch as a group —
no engine change: a label is already a group. The labels are the trial's alone, never written into
the project, and not in the match detail, which lists what the author named. At rest only the
author's labels are drawn, as before; choosing a node, or pointing at one, draws its stretch in
every match, alone. What sits in a peek or a not is left unlabelled: a lookaround consumes
nothing, so its groups would say nothing. A library part's workbench marks its own labels only;
a part's nodes are inside the ref the trial makes of it.

**A sequence that matched nowhere says where it stopped**
(`ASequenceThatMatchedNowhereSaysWhereItStopped`). When a tree whose root is a sequence of two or
more matches nowhere, the sample asks once more: a project of its leading runs, its first n − 1
items, then n − 2, down to one, longest first (`Templates.prefixExperiment`). Dispatch tries them
in order, so at the first place any matched, the one that did is how far the sequence got. The
sample draws that run's stretch and a stop where it ends, the bar says
*No matches · stopped at tag ":", node 2 of 4*, and the tree marks that node in the error colour
with a wavy rule. Only the root's sequence is read this way; a sequence inside a choice is not.
One more request, made only when nothing matched.

**A node's one text is edited where it is drawn** (`ANodesTextIsEditedInPlace`). A double click on
a node that is one text — a tag, a take-until's terminator, a regex, a take-while's class — puts
a field in its label's place; Enter or leaving takes it, Escape puts it back and goes no further.
Control characters are spelt `\n` as they are in the delimiter's fields. Every other kind, and
the Edit button for any, opens the dialog. Choosing a node no longer redraws the tree: a box
redrawn between the two clicks of a double click never heard the double click, which is why a
double click had only ever worked on a node already chosen.

**The add line** (`TheAddLineAddsTheNodesARegexIs`). Under the tree, *Add after*: a regex
fragment, exploded by the engine into the nodes it is and added after the chosen node — at the
end of a chosen sequence, beside a node in one, and where there is no sequence to be in, the node
and the added become one (`PatternNodes.addAfter`). A fragment of several nodes lands as several,
the last chosen and the field emptied, so the next fragment follows it. This is design 47 F's
*later*, ruled wanted: a tree built a piece at a time costs a line and Enter a piece.

**The toolbar in four groups** (`TheTreeToolbarIsGrouped`): add, change, arrange, the library,
with separators between, and each button a short label for where the user's toolbar preference
shows text (*Add a child*, *Wrap*, *Unwrap*, *Extract to the library*).

*Found on the way:* Shapeshifter's error colour, `--bootstrap-error`, was renamed
`--status__color--danger` in Stroom's component migration (wave 32), and Shapeshifter's sheets were
never moved: every error line of the editor — a match's, the workbench's, the settings' — had
been drawn in the text colour. They are red again, in Stroom's red for text, `--text-color--red`:
the status colour is for fills and icons, and as 12px text on the dark theme it fails contrast,
which the story's accessibility check caught the moment the line turned red.

*Recorded, not changed (code review, 2026-11-20):* the trial's labels stop the compiler fusing an
exclusive multi-character `take_until` with the `tag` of its terminator (`PatternCompiler.lowerSequence`
looks for a bare tag after it), so a trial of such a tree compiles to a lookahead, the backtracking
tier, where the run uses the NFA. The matches are the same; only the trial's speed differs, on a
large sample. Leaving that tag unlabelled would keep the fusion and lose the tag's mark.

## 5. The data has a door of its own — built 2026-09-22

*From the owner: "It's a bit confusing — the project run, the paste a sample to run over
button, the Run, Cancel button. Perhaps the sample input page needs to be separate. Was there
a plan to add an input data chooser?" There was: design 43's `SampleSourcePresenter`, the one
piece of phase B that had waited on a decision — which Stroom picker to reuse. Ruled: the
**stepping** stream list, because phase C mounts this navigator inside stepping and the two
should name a record the same way.*

**One door.** `SampleSourcePresenter` is a page over `SteppingMetaListPresenter` — the same
list stepping picks a stream from, with its filter — plus part and record, and beneath it a box
to paste into for when there is no stream to point at. A stream selected wins; otherwise the
pasted text is the sample. It is reached from the panel (§5a).

**The content pane is a content pane again.** It held the paste box, took the pane over, and
carried a Run and a Cancel of its own — the second Run the owner was looking at. Its empty
state now points at the chooser and nothing else; `ContentPaneUiHandlers` loses `onUseSample`
and `onCancel`.

**A record is read on every run, never held.** `ShapeshifterPreviewRequest` carries either the
text or a `SourceLocation`; where it names a record, the server reads it through `DataService`
— the same fetch the data viewer and stepping use, under the caller's own permissions — and
runs over that. So design 18 Q2 holds all the way down: the document keeps the project and
nothing else, a feed that has moved on is seen to have moved on, and an exported configuration
carries no data. A record that cannot be read is a message, not an error page: the project may
still be sound.

**What the editor holds** is `SampleSource` — a location and a label, or text and a label —
which is what `ProjectHost.getSampleSource()` hands out. `setSample(String)` is gone; nothing
in the editor can supply data without saying where it came from.

## 5a. A page of the project, not a dialog over it — built 2026-09-22

*The owner, on seeing the chooser as a dialog behind a button: "Rather than adding that button
next to Run could we instead add source data selection above TEMPLATES in the left pane, and
selecting it shows the Sample data page filling the screen right of the template selection
pane?"*

Right, and it makes the sample what it is — part of the project's shape, not an errand. The
panel's first row is **Sample data**, above the document and the templates, saying what the
sample is (`syslog 1234 · record 7`, `pasted · 42 lines`, or *none*); selecting it shows the
sample page in the whole of the area right of the panel, as selecting a pattern part shows the
workbench. The panel is titled **Project** now, since it holds the sample, the document, the
templates by mode and the library's parts.

**Which door, said at the top.** A picker — *a stream* or *pasted text* — heads the page and
the half beneath it follows (the owner, on the first cut having both at once and a rule about
which wins): the two are alternatives, so the page says so rather than leaving it to be
inferred.

**The stream half is Stroom's own.** `SourcePresenter` with the stepping stream list inside it,
which is the arrangement the stepping tab shows: pick a stream above, read the record below,
with the filter button on the list and the part, record and character navigation the viewer
already has. **The record the viewer is showing is the sample** — choosing a stream, or
stepping its parts and records, is the choice — which is why the first cut's part and record
boxes are gone: they were a second way to say what the viewer says, and a worse one, because it
showed nothing. `SourcePresenter` gained one hook for this, `setOnLocationChange`, told the
record it settled on; paging within a record is reading, not choosing, so only the address
counts.

**The paste half** is the Ace editor the rest of the tab uses, filling its half with no
heading, padding or border of its own — text is text, and the editor is how this tab shows
text everywhere else. It commits on a change, as the other Ace panes here do.

Nothing on the page says what is chosen: the panel's row does, which is where the eye is when
choosing and the only place it needs saying.

There is no OK and no Cancel, and the one **Run** left is in the document's own toolbar beside
Save, where a Stroom document tab keeps the things it does. Not through `HasToolbar`, which
publishes a *tab's* buttons and so takes them away when another tab is selected:
`ShapeshifterPresenter` overrides `createToolbar()` instead, so Run is there whichever tab is
showing — Design and Source edit one project, and running it is the document's verb, not a
tab's. (The base constructor calls `createToolbar()`, so the field it assigns must have no
initialiser of its own.) The design tab says whether a run is possible and the button follows.
The crumb keeps what is its own: the ancestry, the stepper, and what the run is doing.

## 5b. The history is the browser's — built 2026-09-22

*From the owner: "the history buttons are a bit confusing as they are just more arrows the
user has to understand. Could we just use the browser history when we are on this page?"*

Design 18 §5.3 had said so already — the navigation states are "the state a GWT implementation
hands to the platform's own place history rather than inventing a second one" — and phase B
invented the second one. The two `◀ ▶` anchors at the crumb's head are gone; the crumb keeps
one arrow pair, the stepper's, which is what §5.3 wanted of it.

**How two things share one history.** Stroom's content tabs already own it, as a counter over
a list they keep themselves (`ContentTabPanePresenter`), and GWTP's place manager is bound to
`InactivePlaceManager`, so nothing else competes. The navigator pushes `ss<n>`: the tab pane's
`Integer.parseInt` of that throws and its existing catch ignores the press, and this handler
ignores the tab pane's numeric ones. On a press the navigator moves by as many states as the
token moved, and only while its tab is attached and visible — a back press while another tab
is showing belongs to the tabs, not to a cursor nobody can see. `Alt+←/→` call
`History.back()`/`forward()`, so the keys and the browser's own buttons are one history.

**Nothing survives a reload, and nothing should.** The states name frames of a run, and the
data a run is over is never the document's (Q2), so a restored cursor would point at what is
no longer there. The token is a counter, not a bookmark — the same contract Stroom's tabs have.

## 5c. Stepping the matches, from where the run leaves you — built 2026-09-22

*Amended by §5e (2026-09-22): the step buttons are at the right edge of the crumb row, not its
head; and by §5f: "Skip data" is a role picker on the strip, not a tick in a dialog.*

*From the owner: "after running with a line splitter there is no control to step line matches",
and then "I don't see any ability to navigate matches across the data".*

Design 18 §5.3 made the whole-input stepper "the single always-visible stepping control", and
phase B built it so that it appeared only once the cursor was already inside a match — which is
never where a run leaves you. Two corrections, and the control is now there whenever a run has
anything to show:

- **At the document** the stepper steps the matches of the template the panel has selected,
  reading `–/12` with the forward arrow as the way in to the first.
- **With nothing selected** it steps the document's own children — the matches as they were
  found, whatever template each is of — under the word *matches*. Every run has those, so
  after any run there is something to step.

**Selecting a template is navigating to it.** Design 18 §5.3 says as much — "select a template
in the nav panel and the crumb rewrites around a different frame" — and phase B moved only the
strip, leaving the crumb on the document, the input and variables on nothing, and the stepper
with no match to be at. The cursor now moves to the template's first match, so the whole top
half follows the panel; a template that matched nothing leaves the cursor where it is, and its
row and the strip say it matched none. Descending into a frame still selects its template's row
without throwing the cursor back to that template's first match.

**And the stepper never disappears while a run has matches.** A selected template with no
matches used to hide it; it falls back to the document's children, as it does when nothing is
selected.

**And the template has to be one whose matches exist.** The navigator showed a run with eleven
attempts, eleven matched, and no frames at all — because the New Template dialog defaulted
`consume` to true, making every template made in the editor an **eater**: D36's "its matches
exist to advance the cursor, not to count", which opens no frame, binds no capture and writes
no output. So there was nothing to navigate, nothing to step, and nothing in the panes; the
count on the row said 11 and promised all three. Three corrections: a new template is an
ordinary one, the workbench sample's experiment is never an eater whatever its subject is, and
an eater's row reads *11 eaten* rather than *11*. The dialog's tick is labelled **Skip data** now and says what it
does — its old help, "whether a match consumes its bytes, so the next template starts after
it", describes what every match does anyway, which is how it came to be ticked. *Eater* is
D36's word and the right one in a decision record; the author is not trying to eat anything,
they are trying to skip a header, so the editor says skip, the row reads *11 skipped*, and the
wire keeps `consume` (renaming it would rewrite every fixture and the DS3 migration's output
for a word the author never sees).

**And the tick has to be on screen to be ticked.** The dialogs' forms were flow panels inside a
scroll panel with `dock-container-vertical` on them — a flex column, whose children shrink by
default — so past a certain number of fields the later ones were squashed to nothing instead of
the panel scrolling: the skip tick, the params, the encoding. Stroom's own forms are
`max form-padding form` and nothing else, which is what these are now; the four that scroll
drop `max` as well, so the form is as tall as its fields and the panel scrolls to them.

**And the run has to be on screen for any of it to be seen.** Choosing the sample is a page
that fills everything right of the panel, so a run started from there left the author looking
at the picker — no crumb, no content, no stepper, which is what made the control look missing
twice over. Run, and `Ctrl+Enter`, now leave the sample page for the navigator; choosing a
sample does not, so several streams can be tried without the page being pulled away. Run also
selects the Design tab, since it can be pressed from Source.

Inside a match it is as before: `matches of kv-pair 6/12`. And it now **reads as a stepper**
(the owner, having missed it twice): Stroom's own step buttons — first, previous, next, last,
the stepping tab's icons and enablement — at the **head** of the crumb row where the eye
starts, carrying the label and the count with them. Not in the document's toolbar beside Run,
which was the other candidate: phase C mounts this navigator inside stepping, where Stroom's
toolbar already steps *records*, and two identical button groups meaning different things is
the confusion §5.3 set out to avoid; the toolbar is also the document's, and stepping a trace
means nothing on the Source or Documentation tabs. The label is what tells the two apart, so
the buttons stay with it. The keyboard is unchanged (`Alt+Shift+←/→` whole input, `Ctrl+Alt+←/→` among siblings, `Alt+↑`/`Alt+↓` up and
down), and a segment's own ◀ ▶ still appear on hover for the within-parent scope.

## 5d. Skipping is a tick in the open — built 2026-09-22

*Superseded by §5f (2026-09-22): the tick is a role picker, a record or advance only, and the
dialog's copy of the bit is gone; what the body and the captures do under it stands.*

The `Line` template matched 1001 times and framed nothing, because a new template was created
as an eater. The default is fixed (§5c) and the field relabelled from "eater" to **skip data**,
but the owner then asked twice where the tick *was*, having looked at the workbench and at the
template strip. It was in the Edit template dialog, fourth field — which is the wrong place for
it.

Everything else in that dialog is identity: name, colour, mode, params, encoding. Skipping is
not identity. It is one bit that decides whether the template frames anything at all, and it is
the answer to the one failure that looks like a broken editor — a template that reports matches
while the navigator stays empty. A switch whose whole job is to explain an empty screen cannot
live two clicks behind that screen.

So the strip carries a **skip data** tick, on a line of its own **between the match and the
body** — which is where it acts, and reads in the order the engine works in: the match is found,
then skipping decides what becomes of it, then the body. It is shown for a template and not for
the document, disabled when the project is read-only, and it writes the project itself rather
than routing through the dialog — the only identity field the strip writes, because it is the
only one that is a single bit with a visible consequence. The tick is set on every refresh
without firing, so a refresh cannot write the project back. The dialog keeps its copy; the two
are the same bit and either will do.

**The body still runs, and the tick must not say otherwise.** The obvious reading of "skip
data" — no further processing, so grey out the body — is wrong against D36 §3, which is
explicit: a consume-marked match does not advance the match count, but *its body still runs*.
The canonical eater in that ruling is precisely a body: one `emit_error` reading "unrecognised
line: …", the authored replacement for DS3's engine-generated skip warnings. Disabling the body
instructions would disable the single most idiomatic thing a skipping template does. What
skipping actually costs is the **frame, the count and the captures** — and captures are not
merely ignored but *refused at compile time* (`Compiler.refuseCaptures`: an eater's matches have
no index to bind at, and a binding would trip the first-match restart of a list, D36 §8b).

So the line carries a note that says which of the two it is, and turns into an error when the
tick and the captures contradict each other:

```
skip  ☐ skip data   off: each match opens a frame — it counts, binds its captures and runs its body
skip  ☑ skip data   the cursor advances past each match and nothing is framed, counted or
                    captured — the body still runs, which is where an emit-error goes
skip  ☑ skip data   this template binds 3 captures, and a skipped match has no index to bind
                    at: the project will not compile until they go or the tick does
```

That last one is the compiler's refusal said at the moment the author causes it, rather than at
the next run.

Three things were ruled out on the way, and are worth recording so they are not re-tried. The
dialog's form was not at fault: Stroom's own dialogs are a `max form-padding form` flow panel,
`.form` is a flex column with `overflow: auto`, and the shapeshifter dialogs now match it — the
earlier `dock-container-vertical` was wrong and is fixed, but it was never what hid this field.
`CustomCheckBox` renders a fixed 20px box whether or not it carries a label, so a label-less
tick is not an invisible one. And the strip's own tooltip still said "Edit name, mode and
consume…" — stale vocabulary from before the relabel, now naming what the dialog actually
holds.

## 5e. All stepping at the right edge — built 2026-09-22

§5c put the step buttons at the **head** of the crumb row, on the reasoning that the eye starts
there. That was wrong twice over. It pushed the breadcrumb — the thing whose whole job is to
read left to right as the cursor's ancestry, from the document down — off the left edge it
wants; and it put this stepper somewhere no other stepping control in Stroom lives, when the
argument for adopting Stroom's step buttons at all was that stepping should look the same
wherever it appears. Stroom's pagers and steppers sit at the **right** of their bar.

The crumb row is now: breadcrumb at the left, run state after it, then everything pushed right —
what the stepper steps and the cursor's place in it, then the four step buttons hard against the
right edge, with the divider moved to their left. The buttons, titles, icons, enablement and
keyboard are all unchanged; only the order across the row is.

## 5f. The role is a choice, not a tick — built 2026-09-22

*Amended by design 48 §7 C2 and C7 (built 2026-11-23): the role picker shows once another template
shares the mode, or the template is already advance only; its help says match, not frame.*

Three names were tried for D36's `consume` marker and all three misled, because each described
an action on the data — *eater*, *skip data*, *advance only as a switch* — when the marker
describes **what a match is for**. Both roles find the match, advance the cursor by it and run
the body over the matched content. The marker decides one thing: whether that match becomes a
record.

| | a record | advance only |
|---|---|---|
| cursor advances | ✔ | ✔ |
| body runs, over the matched content | ✔ | ✔ — usually one `emit_error` |
| output written | ✔ | ✔ |
| counts (`__match_count`, the match number) | ✔ | ✗ |
| captures bind | ✔ | refused when the project compiles |
| opens a frame the navigator can step | ✔ | ✗ |

So it is a **picker**, for the reason §1 made the match kind one: the author is choosing which
of two things this is, not turning a feature on. The strip's line before the body reads

```
match is  [ a record  ▾ ]  each match counts, binds its captures and opens a frame to step
match is  [ advance only ▾ ]  the cursor moves past each match and nothing is counted, captured
                              or framed — the body still runs over the content, which is where
                              an emit-error goes
```

`consume` stays the wire key — fixtures and DS3 migration are fixed — and "eater" stays engine
vocabulary in D36, where it is precise. The editor says neither.

The identity dialog's copy of the bit is **gone**. Name, colour, mode, params and encoding are
identity; what a match is for is not, and two spellings of one bit in two places is how three
rounds of "I can't see the checkbox" happened. An edit carries the role through untouched.

## 5g. What the UI owes the runtime — ruled 2026-09-22

*Withdrawn (design 57 Q13, 2026-12-20): `onSkip` is withdrawn for now and is not built; the rest of
the section stands.*

Asked whether the editor should run advance-only templates differently from a real run.
**No.** The trace is a record of what happened, and a trace that quietly reframed skipped spans
as records would put an asterisk on every count in the strip.

The asymmetry that prompted the question is not semantic but a **hole in the reporting**, and it
is the whole of the original bug: `stopTiming` counts an advance-only template's wins — which is
why the strip said *1001 attempts · 1001 matched* — while `processEater` never calls
`instrument.onMatch`, so no frame is recorded. The editor was told the count and denied the
evidence.

The fix belongs in the trace, not the run: an `onSkip` event carrying the span, painted and
stepped in the navigator as a **skipped span, visibly not a record**. Runtime semantics
untouched; a one-byte eater over a large file is held by the cap the recorder already applies to
attempts — kept up to a cap, counted beyond it. Not yet built.

One deliberate divergence stands, and is the exception that shows the rule: the workbench sample
forces `consume=false` (`Templates.experiment`), so a candidate can be seen while it is being
authored. It is one template, explicitly an experiment, and labelled as one.

## 5h. The strip's left column — built 2026-09-22

*Amended by design 51 M3 and §11.5 step 5b (2026-12-12; the guard removed in §11.4 step 4e,
2026-12-14): the guard row is the conditions row; and by design 48 §7 C1 and §9: empty, it is one
line with the declarations and captures, `+ condition or limit · + declaration · + capture`.*

Four rows, four keys, one column. `.key-label` was `min-width: 44px`, which fits MATCH and
BODY but not MATCH IS, so that row's control started further right than the others; and
`.template-strip__content` added 4px to the body's own 12px, so BODY sat 4px right of everything above
it. The key column is now a fixed 64px that does not flex, and the content pane adds nothing —
every control starts at the same x and the body's cards line up beneath them.

The match chip was a chip: 5px radius, hand-picked 4px/10px padding, and a pattern clipped at
`max-width: 480px` with guard and limits crowding it from the right. It is a **text input** now
— Stroom's own `--control__border-color`, `.25rem` radius and `--input__padding--*`, so it has
the dimensions of every other input rather than dimensions of our own — and it **fills the
row**, the pattern taking the slack, because a pattern is the longest thing on the strip and was
the thing being clipped.

Guard and limits move to a row of their own, below the role rather than between it and the
match, so that the match and what it is for stay adjacent:

```
match     [ regex   .*[\n]?                                    ✎ workbench ]
match is  [ a record  ▾ ]  each match counts, binds its captures and opens a frame to step
guard     no guard · no limits
body      + instruction
```

## 5i. Three from a sitting with it — built 2026-09-23

**The guard row was short.** The match and role rows are as tall as the control in them; the
guard row holds only text, so it sat shorter and broke the rhythm of a column that §5h had just
straightened. `.template-strip__line` now carries a `min-height` of one control —
`calc(1.2em + 2 * var(--input__padding--vertical) + 2px)`, from the same tokens the controls use
rather than a measured number — so all four rows are one height whatever is in them.

**A newline delimiter read as a space.** The chip said `split on " "` for a `\n` delimiter,
because `Templates.describe` quoted the delimiter raw and the browser collapsed the line break
to a space. It is the wrong answer to the only question the chip exists to answer. It now escapes
through `ControlEscapes`, the same helper the delimiter form round-trips through, so the chip
reads `split on "\n"` and the editor has one spelling of a control character rather than two.

**`apply-templates` demanded a select it should have defaulted.** The editor refused to write one
without a select. It was right that something was missing but wrong about whose job it was: an
omitted select means *this match's whole content*, which is the thing being dispatched when the
author does not say otherwise, and which `BodyCompiler.isWholeParentContent` already recognises
as its fast path. The model now says so — `ApplyDirective`'s compact constructor defaults a null
select to `RefExpression.group(0)` — so the compiler, the reader, the migration and the editor
all get the same answer, and the compiler is never handed the null it would have dereferenced.
Defaulted in the owning record rather than in any of the readers, for the reason the pattern
facts are: one place publishes what an omission means. The field stays, help text and all, and
now says that blank is the whole content.

**And the dialog stuck.** Dismissing that alert left the OK button spinning, because the
hide-request handler called neither `hide()` nor `reset()` when nothing was written — the
request was simply abandoned, and the dialog's buttons stay busy until one or the other answers
it. Not specific to `apply-templates`: the same shape appears **fourteen times** across the body,
captures, declarations, parts, pattern-tree and template-panel editors, so every validation
failure in the editor left its dialog dead. `NamePresenter` had it right all along, passing
`e::reset` as its alert's callback. All fourteen now reset.

## 5j. The document remembers where the data was — ruled and built 2026-09-23

*Amended by §5q (2026-09-24: condition 3 reversed, pasted text is kept and exported), §5s (editing
pasted text dirties the document, against condition 2) and §5t (which sample is in use is kept, as
`sampleKind`); conditions 1 and 4 stand.*

Design 18 **Q2** (ruled 2026-08-28) says data is never the document's, and lists what that
buys: no size cap, no staleness against a moved feed, and no *"exported config quietly carrying
production data with it"*. It also names the price — *"the editor never being usable entirely on
its own"* — and that price is what an author pays every time they reopen a project and have to
find their stream again.

**Q2 is amended, not overturned.** It stays true of **data**. It becomes false of **a reference
to data**: `ShapeshifterDoc` now carries a `SourceLocation` beside the colours, which are the
precedent — editor metadata that is not the project. The difference between the two is real and
is what the conditions below are for: a colour means the same thing everywhere, and a stream id
does not.

Four conditions, each answering an objection rather than decorating one:

1. **Stripped on export.** `StoreImpl.exportDocument` takes a `Function<D, D>` applied before
   serialising — the seam `omitAuditFields` already uses — so `ShapeshifterStoreImpl` overrides
   the export to null the field. Elsewhere the same id is a different stream, or none, and an
   export that silently pointed at unrelated data would be worse than one that pointed at
   nothing. The git repository exports through the same `ImportExportSerializer`, so this covers
   version control too, and a project's history stops moving every time someone looks at a
   different stream.
2. **Written on an ordinary save, never on choosing.** `getSampleLocation()` is *read* when the
   document is written and never pushed, so picking a stream does not mark the document dirty,
   bump its version, or fire an entity event at anyone else holding it open. What is remembered
   is where the author was when they last saved for a reason of their own — which is how
   `colours` has always behaved.
3. **The reference, not the bytes.** A pasted sample stays out: stripping it from export would
   still leave real data in the database, in backups and inside a configuration artefact, which
   is a data-classification question rather than an editor one. `getSampleLocation()` returns
   null for a pasted sample, so pasting is remembered for the session and no longer.
4. **Three failure modes on load, not one.** Gone is the easy one. *Not permitted* matters
   because a stored id is readable by anyone who can read the document, whether or not they can
   read that stream. *Moved* — the id resolving to a different stream after a restore or
   re-import — cannot be detected at all, and is the reason condition 1 is not optional. A
   restored sample is marked as remembered; the first run that fails on it clears it, says the
   stream may have been deleted or may not be theirs to read, and leaves the author at the empty
   state rather than on a sample that will never work. A sample chosen by hand drops the mark, so
   an ordinary failed run still reports as an ordinary failed run.

What remains, and is a judgement rather than a defect: the document is shared and "the sample I
was working with" is personal, so two authors get last-write-wins. Condition 2 makes that no
worse than any other field they both edit.

**Condition 4 was built in the wrong place first, and the review caught it.** The recovery sat in
the run's `onFailure`, where no transport error ever arrives: `preview` catches a failed record
read and returns a *successful* answer carrying `compiled=false` and a FATAL message, because the
project may be perfectly sound. So the one case the condition exists for — reopening a project
whose remembered stream is gone — took `onSuccess`, kept the dead sample for ever, and told the
author "the project did not compile" about a project that compiles.

The fix is the rule the pattern facts already follow: **the side that knows publishes the fact**.
`ShapeshifterTrace` carries `sampleRead` as its own field rather than folding a second meaning
into `compiled`, so the editor asks instead of reading it out of a message. The crumb now
distinguishes the two, and the recovery lives where the answer lands.

## 5k. The mode a dispatch goes into is a choice — built 2026-09-23

`apply-templates` asked for its mode as free text, with the project's modes offered as the
field's *tooltip* — `setModes` set `field1.setTitle("Modes: …")` and nothing else. A mode is one
of a known set, the template's own mode field has been a picker since §1's reasoning, and a typo
here dispatches into a mode nothing declares. It is a `SelectionBox` now, with `root` as the
non-select entry exactly as the template dialog spells it, and the mode no longer travels through
the generic text fields at all.

## 5l. Where the global variables already are — answered 2026-09-23

Asked how to add a global variable, and whether the document should take instructions. Both
already exist, and the editor simply never says so.

Design 35 §4 is explicit: **there is one scope rule, not two scope kinds.** An author never marks
anything global; a declaration's scope is where it is written, and a declaration written outside
every other template lasts the run because nothing encloses it. That outermost place is the
**document template** — the one whose match kind is `source`, which `ReferenceCheck` identifies
as exactly that (`template.match() instanceof MatchExpression.Source`) and which the DS3
migration creates for every imported configuration.

Instructions on the document exist too, and are the same thing: `Run` splits the document
template's body around its `apply-templates` — the prologue runs once at the start of the stream,
the tail once at the end, and the loop over the input sits between them. A declaration there, set
in the prologue and read in a tail, is the run-long accumulator the question was really about.

So the answer today is: add a template, set its **match kind to `source`**, and put the
declarations and the body on it. Nothing needs building.

**What does need building is the signpost.** Nothing in the editor connects "source" to "this is
the document, and this is where a run-long name lives". The panel's `document` row shows source
*settings* only — buffer size, encoding, dispatch — so the run looks like it has no body at all,
which is what prompted the question. Two cheap changes would close it, unbuilt and recorded here
rather than done on a guess: `MatchKind.SOURCE`'s note should say what the kind is *for*, not
only that it matches once; and the panel's document row should point at the source template when
the project has one, and offer to create it when it does not.

*Superseded by design 53 W11 (`53-checking-the-branch` §10.3 and §10.8 S3-14, 2026-12-18; design 54
§2): `any` and `classify` are refused as the input's dispatch, and the chunked root and its
accumulation guard are deleted, so a root template's declarations last the run, unqualified. This
paragraph and the next describe the deleted mechanism.*

**A correction to the first draft of this section.** It said a declaration on a root-mode
template has chunk lifetime, and left that unqualified. That is wrong, and the owner was right to
challenge it. `Run.dispatchInput` reads
`chunked = rootDispatch == CLASSIFY || rootDispatch == ANY`, and sets `body.chunkedRoot` only
when the run is *also* not whole-buffer. The default root dispatch is `STRICT` for a v4+ project
and `LAX` for a migrated one; both stream through the `InputWindow` without re-entering the
root-mode templates, so **a root template's declarations last the whole run in the ordinary
case**, which is what was agreed. Design 35 §4 does qualify its "sharp edge" with *"under a
`classify` or `any` root"* — the qualification was dropped in the reading, not in the design.

Nor is the narrow case silent. Under a chunked root an append is **refused**:
`Body.guardAccumulation` raises a FATAL naming the cause — *"the input is read in pieces whose
counters restart, so the accumulation would summarise only the last piece"* — and aborts the run.
The one residue is the case that guard's own javadoc names as uncovered: a **list declared on a
root template** under a `classify` or `any` root, where a grouping over it answers for the chunk
and nothing warns. That is worth a compiler warning some day; it is not the trap this section
first described, and it is not something the editor needs to shout about.

## 5m. The panel has three sections — built 2026-09-23

*Amended by "Four sections" below (2026-11-20) and by design 48 §7 C9 (built 2026-11-23): there is
no Patterns section until the library has a part.*

The panel listed a `data` group, a `document` group holding a row named after the project, then
the templates by mode, under a pane title reading PROJECT. Two problems. The row called
*document* held the project's **settings** — buffer size, encoding, dispatch — and none of the
document's own content, so an author looking for run-scoped names or a root element found a form
about reading bytes. And the pane title named the panel for the one thing in it that was not a
section.

The owner's shape, built:

```
SETTINGS    foo                   → the project: name, buffer, encoding, dispatch
DATA        stream 820            → the sample data page
TEMPLATES
  root
    document                      → the document template, fixed at the head
    Header Line
    Line
  mode: Value
    Value
```

A section says what it holds — the project's name, the chosen sample — so neither needs a row of
its own beneath it; the sample's own row is gone. A section is also the only kind of row without
a swatch, and the chip was what pushed SETTINGS and DATA right of TEMPLATES, so it is hidden for
them and the three align.

Making two of the three out of a row and one out of a label cost a little: the row's own children
out-voted the heading, so SETTINGS and DATA came out in the rows' monospace while TEMPLATES was
sans, and the value beside DATA inherited the heading's uppercase at a size larger than the
heading itself — `stream 820` shouted as `STREAM 820`. The section styles the children it borrows:
the name takes the heading's typeface, and the value drops back to normal case and weight. A
heading is a heading whichever widget draws it.

**The document template sits inside the `root` group, first and fixed.** It is the outermost
execution and everything in that group is dispatched from its body, so it heads them rather than
floating above the groups; and it does not move among its siblings, so the panel's up and down
are dead on it.

`SETTINGS` and `DATA` are destinations; `TEMPLATES` heads the list and is a label. They are
therefore **rows that render as headings**, not headings that happen to be clickable — so
selection, hover and the keyboard work on them exactly as on everything else in the list, and
nothing needed a second interaction model. The pane title is gone: the sections name themselves.

**Every project the editor holds has a document template**, not only a new one.
`ShapeshifterPresenter` ensures it where the editor takes a project on — reading a document — so
an older project gains it on open and the author never meets a row offering to create what should
already be there. Not in `ProjectText.parse`, which was the first attempt and was wrong twice
over: a parser that added a template stops round-tripping, so `parse(print(p))` no longer equalled
`p`; and it put a document template back into the workbench's deliberately **one-template** sample
experiment (§2), changing what the sample runs. The presenter tests caught both. A parser parses.

Because it is always there the document template is **fixed**: remove is disabled on it, as up and
down already were, and the strip's create link is gone — there is no state left for it to offer.

**A new project starts with it too**, and the row is always there whether or
not a project has one, because the run always has a document. `ProjectText.empty` — the one path
a blank document takes in the UI — seeds a template whose match is the source and whose body is a
single `apply-templates`. That adds no behaviour: `RootPlanner` reads a null directive as the null
mode and the project's own dispatch, which is exactly what an empty directive says, so a project
with this template and one without run identically. What it adds is the **place** — the author can
see where the input loop sits, wrap a root element around it, and has somewhere to declare a
run-scoped name. One factory, `Templates.document()`, because both routes to it — a new project
and the panel's `+` — must produce the same thing. Where the project has one, the row *is* that template — the strip
shows its declarations and its body, which is where run-scoped names and the root elements live
(§5l). Its row carries the same furniture as every other: a heat bar, and text at full
strength. The engine records no timing for it — it is *run*, not matched, so nothing
dispatches it and nothing times it — which left the row dimmed and bar-less, reading as a
template that had failed to match. That is the opposite of what this one is, so the row says
`1`, the one execution a stream gets, and looks like the rows around it.

**The document template no longer appears among the root templates.** `RootPlanner` filters it out
of `roots` explicitly, so listing it there contradicted the engine; a DS3-migrated project used to
show it twice over, once as `document` and once as an ordinary root row.

*Ruled 2026-12-20 (design 57 Q13), not yet built: a second source template is refused at compile,
naming both.*

Still open, and named rather than guessed at: `RootPlanner` takes `findFirst()`, so a **second**
source template is silently ignored. That should be a compile refusal, and is not one yet.

*Amended by design 48 §7 C9 (built 2026-11-23): the Patterns heading is not shown until the library
has a part.*

**Four sections, two of which fold — ruled and built 2026-11-20.** The three headings were drawn
three ways: SETTINGS and DATA large and light, TEMPLATES small and bold, and the parts of the
library under a lowercase `patterns` that read as a mode of the templates. The panel now has four
peer headings of one height, each a band of its own, in sentence case and in the panel's one
font, the template and part names included:

```
  Settings
  Data                pasted · 3 lines
⌄ Templates           2 templates
    mode: default
      document
      line
⌄ Patterns            4 patterns
      TIMESTAMP
```

Settings and Data are destinations, as before. **Templates and Patterns fold**: pressing the
heading hides what it holds or brings it back, and the heading says how many either way. The
arrow is the explorer's, `ARROW_RIGHT` and `ARROW_DOWN` at the explorer's size, ruled the
reference so that every fold in Stroom looks the same; the Design tab's collapsible panes
(Input, Variables, Output, Messages) changed from text triangles to it as well. Both are a
`DisclosureButton`, which says which way it is with `aria-expanded`.

A fold is the panel's own state, not the project's, and survives the panel being refreshed by an
edit or a run. **Folding the section the selection is in keeps the selection**, and the strip
beside the panel with it; the heading is marked down its edge as holding it until it is
unfolded. Stories: `TemplatesAndPatternsFold`, `AFoldedSectionStaysFoldedOverARun`.

The same ruling took the capitals out of the whole editor: every small-capitals title and label
(the panes' titles, the strip's keys, the workbench's headings, the limits' labels) is sentence
case now. Words that are the language's own — a card's kind, a branch's `when` and
`otherwise`, a part's kind, a pattern tree's `sequence` — stay lowercase, as they are written in
a project.

**Six text styles, Stroom's where it has one — ruled and built 2026-11-20.** An inventory found the
tab's text in ten sizes (10 to 13px in half-pixel steps, and two in ems), four weights, five greys
(its own `--ss-muted` and four opacities), italic for four different things, and names in
monospace in some places and sans in others: `pair` was sans in the panel, bold monospace over
the strip and semibold in the breadcrumb. Each difference asked the author to learn what it meant,
and most meant nothing. The tab now draws all its text in six styles:

| Style | Spec | For |
|---|---|---|
| Heading | `--font-size-13`, 600, `--text-color` | a panel section, the template's name over the strip, a title |
| Label | Stroom's form label: `--font-size-13`, 600, `--form-group__label-color` | every key, pane title, workbench heading, limit, card kind and branch key |
| Body | `--font-size-13`, 400 | rows, cards, values, and every name |
| Meta | `--font-size-12`, 400, `--text-color--muted` | notes, counts, descriptions, hints, types, run state |
| Code | `--monospace-font-family`, `--font-size-13` | pattern and data text as typed |
| Error | `--font-size-12`, `--text-color--red` | a match's or a pattern's error |

- **Labels are Stroom's.** The tab's dialogs were already `FormGroup`s, so a dialog opened from the
  strip said "Name" one way and the strip behind it said "Match" another. Both are the form label
  now.
- **A name is body text**, sans and regular, wherever it is. Monospace means text the author
  typed as pattern or data, and only that. The template's name over the strip is a heading, as
  a title; the breadcrumb's crumbs are regular, the current one marked by its fill.
- **Italic means "nothing here"** (`placeholder.css`) and nothing else: the run's state, the
  workbench's lint and a mode's "nothing dispatches into this" are Meta, plain.
- **Greys are Stroom's** `--text-color--muted`; `--ss-muted` is gone, and no text is greyed by
  opacity. A template with no matches still dims its whole row: a row's state, not a text style.
- **Sizes are Stroom's variables**, so the tab follows the user's font size (Small, Medium,
  Large) as every other screen does. Stroom gives every `div` and `span` `--font-size-13`
  (`base.css`), which is about 15px at the default Medium; the tab's fixed 12px and 12.5px had
  been sitting beside it. The key column and the limits' labels are sized in ems so they grow
  with their words.
- The **pattern tree's boxes** are the one exception: the layout sizes them in pixels from the
  length of their words (`PatternItemRenderer`), so the words keep pixel sizes. A capture's
  node lost its bold; its words already say `→ name`.

The scale is written down where every sheet of the tab can find it, at the head of
`shapeshifter-design.css`.

## 5n. What the panel sections say, and one that forgot itself — built 2026-09-23

**A declaration on the document threw the author back to SETTINGS.** `refresh` keeps the selection
by id across a rebuild, and a row records that it survived — but the document template is added
outside the loop that does the recording, because it is pinned ahead of the rest of the root
group. So editing it rebuilt the panel, found nothing claiming the selection, and fell back to the
project. Fixed where the row is made.

**SETTINGS no longer repeats the project's name.** The section *is* the project; DATA carries the
chosen sample because there is a choice to report, and SETTINGS has no equivalent.

One thing checked and left alone. Nesting is already restricted to the eight `Holder` kinds —
`If`, `Choose`, `Switch`, `Variable`, `Element`, `Attribute`, `ForEach`, `ForEachGroup` — and the
body pane offers a nested list only for those (`node instanceof Holder`). A variable among them
looked wrong and is not: a variable's body *is* how it gets its value, as the fixtures show —
`{"variable": {"name": "record_body", "body": [{"apply-templates": …}]}}` — and design 35 §4 makes
that body an execution with its own scope, which is how `xsl:variable` nests in XSLT. A variable
with no instructions inside it binds nothing.

## 5o. Dragging a card — built 2026-09-23

Instructions already reordered — `BodyCard` has had move actions and `Bodies.move` all along —
but only a step at a time, and the prototype dragged. Now a card carries a **grip**, which appears
with its other actions on hover; the card itself stays clickable to edit, and only the grip starts
a drag. A card being dragged over shows a line on the half the pointer is in, so the drop lands
before or after it, and a card refuses itself and its own descendants — a holder cannot be put
inside what it contains, and the indicator says so by not appearing.

`Bodies.moveTo` does the move, and it is one of those operations that is two lines and three
traps. **Lifting the card renumbers the list it came from**, and the destination is addressed by
number, so both the list to drop into and the place in it must be read in the numbering that will
exist once the card is out — not the one on screen. The first cut adjusted the index but not the
path, which dropped a card into a list that had shifted out from under it: into the wrong holder,
or off the end of the body and into a null list. Two tests, written before the code was believed,
caught it immediately. Containment is judged on the paths before any list is touched, because two
sibling cards can be equal and searching for the moved one afterwards finds the wrong one.

The GWT draft compile caught the last of it: `int[].clone()` is not emulated, `Arrays.copyOf` is.

## 5p. The workbench takes the quadrant — built 2026-09-23

*Amended by design 51 M3 and §11.5 step 5b (2026-12-12): "Guard and limits" below is the conditions
and limits pane (`ConditionsAndLimits`); the guard itself went in §11.4 step 4e (2026-12-14).*

Opening the workbench hid the crumb, input and variables and put the workbench in the strip's
cell, leaving the output pane beside it. That pane answers *"what did the selected frame write in
the last run?"*, which is the wrong question three times over while a pattern is being edited: it
is about the last run, not the sample the workbench is re-running as the author types; it is about
the cursor, which the workbench does not move, so it is frozen wherever the cursor was left; and
for a library part there is no frame behind it at all. Three hundred and twenty pixels of stale
context beside a pane that carries the live version.

The workbench now takes the whole area right of the panel, by the mechanism the sample page
already used — `centre.setWidget(...)` rather than hiding rows and swapping a cell. Two things
that replace the navigator now do it the same way, and the strip's cell only ever holds the
strip. `topRow` was addressed by nothing afterwards and is gone rather than left wired.

**Written on the left, the data on the right — ruled and built 2026-11-20.** The workbench was the
sample on the left, the match editor on the right, and guard and limits across the bottom at a
fixed 210px. Three things were wrong with it. The guard and limits took that room from the match
editor whether or not the template had any, and most have none; the tree-shaped kinds, which need
the height most, had least. The sample was shown twice, once to edit and once marked, stacked on
the left, while the pattern that marked it was across the screen. And the Design tab it replaces
reads the other way round: the template's own in the middle, the data down the right.

The workbench now reads as the Design tab does:

```
Pattern workbench — pair                                            ✕
┌ What is written ───────────────────┬ The data ──────────────────────┐
│ Match kind [regex          ▾]      │ ⌄ Sample    1 match · tried …  │
│ Pattern                            │   host=web01 (marked)          │
│ ([a-z]+)=([^\n]*)\n                │   level=warn                   │
│ explode › ☐ dot-all ☐ case  Adv    │                                │
│                                    │ ⌄ Match detail                 │
│ › Guard and limits  no guard · no… │   1  0 +11  $1 host  $2 web01  │
└────────────────────────────────────┴────────────────────────────────┘
```

- **The left is the template's own**, what is saved: the match editor, and under it the guard
  and limits, a pane that folds away under its title bar. The bar says what they hold
  (`no guard · max 1`), so a folded pane still answers whether there is anything in it.
  **Folded when there is nothing in them, open when there is**, each time the workbench shows a
  template; a fold the user chooses is kept while the workbench is open, and forgotten when it
  closes. A fold never happens under an edit: deleting the last clause leaves them open.
- **The right is the data**, nothing of which is saved: the sample where the Design tab has its
  input, then each match's place and groups. Each is a pane that folds as the Design tab's do,
  and the sample takes what the detail leaves, as the input does there.
- **The sample is the input's twin.** At rest it fills its pane, its matches marked, and
  pointing at one lights it; its bar says how many matched. Clicked, or Enter on it, it becomes
  the field it is edited in, filling the pane; leaving the field, or Escape, marks it again —
  the strip's match box, which reads at rest and opens to be changed (design 47 B). The marks
  are not shown while typing: a field cannot carry them, and laying a transparent field over
  marked text was rejected as fragile (the two must agree on font, wrapping and scrolling) and
  because it would take the pointer from the marks. It replaced a separate field and a marked
  copy of it, one above the other.

The Design tab's data column and its messages, and the workbench's two columns, share their
length the same way, through one class, `FoldingPanes`, rather than four copies of the
arithmetic. A part of the library has no guard or limits, and its workbench has no such pane.
Stories: `TheWorkbenchFoldsAnEmptyGuard`, which also opens the sample to edit and puts it back
with Escape; the split walkthrough's step 7 now opens the folded limits before setting one.

**A group is one colour everywhere, `$0` included — ruled and built 2026-11-20.** The groups list
had a swatch for each capturing group, and the pattern was drawn once under the Pattern field in
runs coloured by the innermost group. The whole match had no colour and no row, and the sample's
matches drew nothing at rest, so the swatches were mirrored nowhere.

```
Groups
 ([a-z]+)=([^\n]*)\n         every group's rule, $0 the whole: a character
 ‾‾‾‾‾‾‾‾ ‾‾‾‾‾‾‾‾‾‾          shows the innermost group it is in
■ $0  whole match
■ $1  → [declaration]
■ $2  → [declaration]
```

- **`$0` is a group**: the first row, its swatch the template's own colour (the panel's), and it
  says "whole match" where the others have their declaration. In the sample a match is ruled
  in that colour at rest — the workbench only; the Design tab's matches still draw nothing until
  pointed at (Q17). *Both are one rule, found the same day (below): a rule marks the level you
  are looking at.*
- **The pattern is shown once, under the Groups heading**, not under the Pattern field and not on
  every row (both were considered). Each group is a span, nested as the groups are, so a
  character shows the rule of the innermost group it is in, and the sample does the same.
- **Pointing at a group shows it alone**, everywhere: at its row, at it in the pattern or at it
  in the sample, it lights its row and leaves only its rule, in the pattern and in every match
  of the sample. Because the spans nest, the others' rules taken away reveal its whole extent.
  **A click keeps it so**, at its row or in the pattern, and since the rule for marks below, on
  it in the sample; the sample lights rather than redraws for a regex's group,
  so the pointer is never under text that is being replaced.
- **The pattern and the sample keep their font through their marks.** Stroom sets every span's
  font afresh (`base.css`), which drew a group's or a mark's text in the regular font in the
  middle of monospace. Said of the workbench alone; the Design tab's panes have the same split.
  *Made general the same day: a mark never changes the font (below).*

**The kind and its form are one pane — ruled and built 2026-11-20.** The match kind sat in a bar
ruled off from the form under it, and each kind's form scrolled on its own beneath the bar. The
kind is the first thing the form asks, not a frame around it: the two are one pane now, scrolled
as one, with no rule between them, and the tree's and the framed sequence's toolbars lost their
rule too. `explode into the tree ›` moved after the regex's own settings, as it leaves the regex
rather than setting it, and became a link button, which the keyboard reaches; it had been a
label only a pointer could press. No story pressed it — the library walkthrough reaches the tree
by choosing the kind — so `Lp04ExplodeIntoTheTree` sits beside stage 4: the walkthrough to the
regex line, then the link, and the same tree.

Stories: `PointingAtAGroupShowsItAlone`. The stories' stubbed pattern inspection had the groups
one character short (`end` is just past the `)`, `PatternInfo.Group`), and the sample's trial was
answered with the whole document's run; both are now what the server would say.

**One rule for marks, in both places — ruled and built 2026-11-20.** A review of the editor's
cognitive load found the Design tab and the workbench marking text by rules that had drifted
apart: `$0` ruled in one and not the other, groups coloured by number in one and captures by
variable in the other, one red bar for two meanings, colours on a tree's nodes that named nothing,
and a click on a mark that descended in one place and opened a text field in the other. Five
meanings now hold wherever text is marked:

| Channel | Means | Design tab | Workbench |
|---|---|---|---|
| Text colour | which variable or group | a capture, by variable (`CaptureHues`) | a group bound to a variable takes that variable's colour (`GroupHues`); an unbound group, a hue numbered past every variable's; a tree's node, none (it keeps the text's colour) |
| Rule | of the level you are looking at | the cursor's own captures | every match of the template (`$0`) and its groups |
| Pointing | shows that thing alone, wherever it is | lights the variable in every visible frame | lights the group in every match |
| Click | selects it | descends into a match | keeps a group shown (`$n`), selects a tree's node; double-click or Enter edits the sample |
| Red bar | something failed | no template matched here | the tree stopped here; a place merely tried is a grey tick |

And **a mark never changes the font**: `mark.css` says so for every kind, in every pane, which
retires the workbench-only fix above.

- **`$0` at rest is the rule's case, not an exception to Q17.** It was put to the owner as a choice
  between the workbench following Q17 and both surfaces underlining "the subject's matches". The
  second was chosen, and then found to need no change in the Design tab: selecting a template
  there moves the cursor into its first match (§5.3 of design 18), so the pane shows *one* match's
  content, whose captures are already ruled, and the matches in it are its children, a level
  down. The workbench shows the one template's many matches, all of its level. One rule, two
  answers.
- **A group's colour is its variable's.** `Colours.hue` had noted that the workbench numbered
  groups within the pattern while the panes allocated over everything in scope, so one capture
  could be two colours; that was left open by design 18 §5.11.2, which reasoned about two places
  a colour appears. `GroupHues` closes it: a group bound to a variable in scope at the cursor
  takes that variable's colour, and any other group takes one numbered past the panes'
  allocation, so it is never mistaken for one of theirs. The workbench takes one allocation each
  time it shows its subject and hands it to the pattern and the sample alike, so the two agree
  even when a run of the document lands between their drawing; and when a run or a step moves the
  allocation (`ProjectHost.captureHues`, kept per run and cursor, which the input pane shares),
  it colours both again, the groups' rows in place so a name being typed keeps the keyboard. A
  colour moves as the cursor walks, the price `CaptureHues` already pays. A group is looked up
  by its number and its name alike, in the pattern as in the sample, so a named group bound by
  its label is one colour in both.
- **Pointing at a capture lights its variable**, in the Design tab as the workbench lights a
  group: each capture's mark carries `data-var`, the template and the variable's name, and the
  request (`Hot.capture`) carries it from the mark or the variables pane's row, so every block
  lights every mark with the same one. The variable is not part of the request's equality, so the
  variables pane still lights the one row.
- **A click selects.** In the sample a click on a mark keeps its group shown, as a click on its row
  does, and a second click lets it go; for a tree, it selects the node its label is reported
  under in the frame clicked (`PatternNodes.pathOfLabel`), the selected node's mark lets it go,
  and a group whose label is unknown selects nothing. Editing the sample moved to a double click
  or Enter, and a click on an empty sample still opens it. A double click selects and then opens,
  as one on a file does, and the sample counts it itself, by time and place: the first click can
  select a tree's node and draw other marks, and the browser does not count a second click on an
  element that was not there for the first.
- **Two marks for two meanings.** `Mark.Kind.TRIED` is a place the workbench's template was tried
  and did not match, a tick in the muted text colour; `GAP` keeps red for a failure, which in the
  workbench is only where a tree stopped. A tree's node marks are `NODE`: its rule in the focus
  colour, its text the text's.

Stories: `InputPanePointingLightsAVariable`, `AGroupTakesItsVariablesColour`, and additions to
`PointingAtAGroupShowsItAlone`, `TheWorkbenchFoldsAnEmptyGuard`, `ANodeMarksWhatItMatched` and
`ASequenceThatMatchedNowhereSaysWhereItStopped`.


## 5q. The reference is stripped; the bytes travel — ruled and built 2026-09-24

§5j condition 3 kept pasted sample text out of the document altogether, on the grounds that data
in a configuration artefact is a classification question. The owner's expectation was that
remembering the sample meant remembering *whichever* kind was chosen, and that the text is the
one worth keeping across an export. That is the better reading and it inverts the condition:

| | kept in the document | carried on export |
|---|---|---|
| a stream reference | ✔ | ✗ |
| pasted text | ✔ | ✔ |

The principle is one line: **strip what is meaningless elsewhere, carry what means the same
everywhere.** A stream id resolves to a different stream in another installation, or to none, so
an export must not carry it — §5j's first condition stands. Pasted bytes are literal and resolve
to themselves, so carrying them is what lets an exported configuration demonstrate itself. §5j
stripped both and excluded the text, which had the principle right and the case wrong.

`ShapeshifterDoc.sampleText` holds it, `ShapeshifterStoreImpl` strips only `sample`, and the
editor restores whichever the document has — a reference can fail to resolve and is forgotten
with a word when it does (§5j condition 4), while pasted text cannot fail and is simply there.

The cost is accepted rather than overlooked: a configuration exported from a live system carries
whatever its author pasted into it. So the Data page says which kind they are on, beside the
picker that chooses it — *"saved with the project, and carried when it is exported"* against
*"the project remembers which stream; the data stays where it is, and the reference is dropped
when the project is exported"*. A consequence an author meets at export time is one the editor
should have told them at paste time.

This is also what makes a **content pack** of demonstration projects possible: with the text in
the document, an imported project runs without the importer having to find data for it.

## 5r. A content pack of the fixtures — built 2026-09-24

The engine has seventy-odd fixtures covering every shape a project takes, and none of them were
reachable from the editor: to see one an author had to know it existed, find its JSON and paste
it into the Source tab. §5q is what makes the fix possible — with the sample in the document, an
imported project runs without the importer finding data for it.

`./gradlew :stroom-shapeshifter:stroom-shapeshifter-pipeline:contentPack` writes a Stroom import
zip of **72 documents** in three folders: `projects` (33), `native` (18) and `ds3` (21, migrated
through `Ds3Migration`). Sixty-five carry their own sample.

A task rather than a checked-in zip, because a pack beside the fixtures goes stale and a pack
built from them cannot. The layout is what `ImportExportSerializerImplV2` writes, since import
reads what export writes: per document a `.node` of properties, a `.meta` of the document's own
JSON, and the `.json` extension asset that is the project — and a folder is a `.node` beside the
directory it names. Identifiers are derived from the fixture's name rather than drawn fresh, so a
second import updates the projects instead of duplicating them.

Three things it refuses to pretend about, each found by building it rather than by planning it:

- **Binary inputs carry no sample.** Seven fixtures are Avro, Parquet, protobuf or
  length-prefixed bytes; the field is text, and a "sample" that is not the fixture's bytes is
  worse than none. They say so in their description. The first cut sniffed for binary and let
  three of the seven through — a length-prefixed record with small fields holds no NUL and
  decodes as UTF-8 while being nothing of the kind — so the extension is trusted over the
  content.
- **A configuration that does not read is not packed.** Every project is parsed before it is
  written, which caught `parquet_cities`: its match kind was retired by design 38 and the ledger
  has it SKIPPED for that reason. Shipping it would have shipped a document that fails the moment
  it is selected.
- **The fixture that must be rejected is rejected.** `008_invalid_xml_FAIL` fails to migrate,
  which is the fixture passing.

Everything in the pack is written by hand, so `ContentPackBuilderTest` reads it back the way an
import reads it — the properties as properties, the meta as a `ShapeshifterDoc`, the project as a
`Project` — and checks that building it twice names everything the same.

**The first pack would not import**, and the reason is worth keeping. A folder's directory is
named for its **file prefix** — `Shapeshifter_demos.Folder.<uuid>` — not for the folder:
`foldersToNodeToDiskPath` resolves each folder with `createFilePrefix`, and reading,
`nodeFilePathToDirectoryName` maps a directory back to its folder by stripping `.node` from a
sibling node file's name. A directory named for the folder is the **version 1** convention, which
is what the one checked-in content pack in the repository looks like and what I copied. The
import refuses it: *"Node file for folder 'Shapeshifter demos' was not found"*.

**And a document without a `version` imports as an explorer entry with nothing behind it.**
`StoreImpl.createDocument` stamps one; the import writes what the meta holds rather than making
one up; so a meta without it stored a document with a null version and the entry opened onto
*"Document not found"*. The pack derives one from the identifier, so a rebuild is still the same
pack, and the test asserts every meta has one. Both of this section's import failures were the
same mistake — assuming a field the editor never shows is a field that does not matter.

Nor would the obvious workaround — dropping the folder node files and letting Stroom make the
folders — have worked: every directory the reader meets must resolve through that map, so a
directory without a node file fails the same way. The test now asserts the invariant directly,
which is the check that was missing: every directory segment in the zip has a sibling
`<segment>.node`.

## 5s. The pasted sample is the author's, and is kept — built 2026-09-24

*Amended by §5t (2026-09-24): which sample is in use is not inferred from the reference; both are
kept and `sampleKind` says which. Ruled 2026-12-20 (design 57 Q8), not yet built: edits to the
sample text enter undo history (design 49).*

Two refinements to §5q, from using it.

**Editing the sample text makes the document dirty.** §5j condition 2 said the sample is written
on an ordinary save and never as a side effect of choosing one, which is right for a *stream
reference* — that says which data to look at, not what the project is. It is wrong for pasted
text, which since §5q is saved and exported and is therefore document content. Writing it now
fires the same `ValueChangeEvent` any other edit does; choosing a stream still fires nothing.

**Switching to a stream no longer destroys the text.** The two kinds were one field, so the paste
lived only while it was the kind in force, and a look at a stream threw it away. A look at a
stream is usually temporary. The pasted text is now kept beside the sample in force —
`ProjectHost.getKeptSampleText()` — saved whichever kind is active, offered back in the Data
page's pasted half even while the stream half is showing, and restored on load.

## 5t. Which sample is in use is its own fact — built 2026-09-24

§5s inferred the kind: the document stored a reference only while a stream was in force, so a
reference meant the stream was active and its absence meant the text was. Cheap, and wrong in the
same way the first version was — it kept the text at the cost of the reference. Returning to the
paste threw the stream away, and the author had to find it again.

So both are kept and `ShapeshifterDoc.sampleKind` says which is in use. Three facts rather than
two doing the work of three:

| | kept | dirties the document | exported |
|---|---|---|---|
| `sampleText` | ✔ | ✔ | ✔ |
| `sample` (the reference) | ✔ | ✗ | ✗ |
| `sampleKind` | ✔ | ✗ | ✗ |

The text is the only one that makes the document dirty, because it is the only one the author
*writes*; the other two record where they were looking. The kind is stripped on export with the
reference it names — a configuration arriving with a claim to be using a stream it no longer has
would be claiming what it cannot honour — so an imported project lands on its sample text, which
is exactly what a content pack needs. On load the kind decides; where it is absent, whichever the
document has will do, the text first because it always works.

Returning to the stream kind restores the kept stream rather than making the author find it
again; the viewer catches up as they browse.

## 5u. The form has its own spelling for a group — built 2026-09-24

Editing an `apply-templates` showed the wire form — the raw JSON of the instruction — where it
should have shown fields. Not a fallback misfiring: the fallback was doing what it was told.

`InstructionEditPresenter.spellable` asked `ProjectJson.refOrName(ref) != null`, which is *"has
the wire a short spelling for this?"*, and used the answer for *"can the form show this?"* Those
are different questions. The wire's short spelling covers a bare name and a counter function, and
nothing else — a numbered capture group has none, and cannot have one, because `group()` is
already one of design 35 §6's eight counters. So every reference to a numbered group went to raw
JSON, which is what a migrated `apply-templates` always selects: `{"capture": {"group": 1}}`.

The editor spells it **`$1`**, as the variables pane has always spelt a name `$k` — a dollar
introduces a value. `Instructions.spell` and `Instructions.read` are the pair, the form's own and
not the wire's, and every one of the nineteen places that asked the wire now asks the form. The
wire is untouched: a project still reads and writes `{"capture": {"group": 1}}`, and `$1` never
leaves the editor.

**It also found a lossy short form.** `RefExpression.bareName()` returned the variable's name
without regard to the group, while `nameRef` reads a bare name back as *group 0* of it — so
writing group 1 of `v` as `"v"` silently lost the 1. No fixture writes such a reference, which is
why a round-trip test had never caught it. `bareName()` now requires the group to be 0 and no
label, so a reference it cannot spell faithfully it does not spell at all.

## 5v. How much the wire form actually shows — counted 2026-09-24

Before building a structured editor for what is left, counted rather than guessed.
`WireFormCensusTest` walks every fixture project through the reader and asks
`InstructionEditPresenter.spellable` of every instruction at every depth:

```
1586 instructions across 51 fixture projects
   968  open as a form
   618  open as the wire form — of which 596 are value-of
```

And what those `value-of`s select, which is the number that decides what to build:

| | |
|---|---|
| **265** | **literal text** |
| **324** | **parts concatenated** (2 to 35 of them; 207 are exactly 3) |
| 4 | an accessor or fold |
| 3 | a match-indexed reference |

So it is not a long tail. **Two constructs are 589 of the 596**, and one of them is nearly free:
a `value-of` of literal text has an obvious spelling, and the editor already uses it for a key or
a position — *a number or quoted text is the literal, else a reference*. The other is the row-list
editor of §5u's note, and 207 of its cases are three parts, which is what a template of
`"text" $1 "text"` looks like.

Modelling both would take the wire form from 618 instructions to around 29 — from **39% of every
instruction in the fixtures** to under 2%, at which point it is genuinely the escape hatch it was
meant to be rather than the ordinary way a `value-of` is edited.

The census is a ratchet, as the fixture ledger is: the count may fall and not rise, so modelling
a construct is a change someone makes on purpose and regressing one fails the build.

It also found that `Instructions.spell` — and `ProjectJson.refOrName` beneath it — dereferenced a
null reference, so asking the question of a node with an optional one threw rather than answering.

## 5w. Parts, juxtaposed — built 2026-09-24

§5v's census said what to build: 589 of the 596 unspellable `value-of`s were literal text or
several parts concatenated. Both are the same construct — a `RefExpression` *is* a list of parts —
so both are one piece of work.

The form spells a sequence by writing its parts one after another:

```
"on " $1 " at " when
```

Four parts: a literal, this match's group 1, a literal, and the name `when`. A lone part spells as
itself, so the simple cases read exactly as they did — `$1`, `when`, `index()` — and a literal
alone is `"plain"`, which is the convention the editor already used for a key or a position.

Built as a spelling rather than a row of widgets, which is the other way to say the same thing.
The census is the argument: 207 of the concatenations are exactly three parts, of the shape
`"text" $1 "text"`, and three rows of kind-picker-plus-value to say that is worse than one line
that says it. The guard's `ClauseListPanel` is the precedent for rows, and rows earn their place
there because a clause has three fields of its own; a part has one.

Three rules it keeps:

- **Unclosed quoting is not a name.** `"half` reads as the wire would read it rather than
  silently becoming a variable called `"half`, so an author mid-keystroke is not told something
  false about what they have typed.
- **One part it cannot spell makes the whole unspellable.** A reference shown with a piece
  missing would be a lie, so the wire form takes it.
- **The wire is untouched.** A project still reads and writes `{"parts": [...]}`; this spelling
  never leaves the editor.

**Two holes the audit found**, both of the same kind — a spelling the form offers that it cannot
read back, which on OK would silently rewrite the author's configuration:

- The key and position reader tested the first and last character for a quote, so `"a" "b"` was
  one literal of `a" "b`, and nothing was ever unescaped. Quoting is the spelling's to read, and
  that method now defers to it; only a bare number stays its own case.
- A **name with a space** spelt bare and read back as two names. A name is now spelt only where
  it survives the round trip — no whitespace, no quote, no backslash, and not ending in `()`,
  which would read as a counter. One that cannot be spelt faithfully is not spelt at all.

The invariant behind both is now tested over the fixtures rather than over invented cases: every
reference the form would show as a field, in every fixture project, must read back as itself —
five hundred and some of them.

The census, which is the measure of whether it worked:

```
              before   after
open as a form   968    1529
the wire form    618      57      (of 1586 instructions)
```

From 39% of every instruction in the fixtures to 3.6%. The census names what the 57 are, by the
part the form cannot spell:

| count | why |
|---|---|
| **31** | an accessor or fold — `get`, `size`, `sum`, `keys` |
| **11** | a labelled group |
| 8 | a reference the configuration leaves absent |
| 5 | a match-indexed reference — which entry of a multi-valued name |
| 2 | a `for-each` with a sort |

Each is a real construct with operands of its own, unlike a part, so each is its own piece of
work — an accessor is a function, a collection and sometimes a key; a labelled group is a name
the pattern gave; a match index is a choice among entries. Except the third, which is not a
missing feature but a fault: `spell` answers "no spelling" for an absent reference exactly as it
does for one it cannot show, so an instruction with a null select goes to the wire form where a
blank field would have done.

### What the wire form is actually for

It was defended here as the honest escape hatch, on the grounds that the alternative is a
configuration the editor cannot open. The owner's objection is the right one: **a wire form stops
this being a structured visual editor.** An author who meets one has to know the wire format, and
at that point the editor has handed the problem back.

The defence was also weaker than it looked. The language is finite and known — a fixed set of
instruction kinds, four kinds of reference part, a published list of accessors — so "the editor
cannot cover everything" is false. It is a question of work, not of possibility, and the wire
form is a **backlog marker** rather than a piece of architecture. Five constructs stand between
here and nothing, and the census counts them.

What survives as a reason to keep the mechanism at all: a configuration written by a **later
version** of the language, or one hand-edited into a shape this version does not know. Showing it
as text beats refusing to open the document. That is a safety net for the unknown, not a place an
author should ever land with a configuration this version can produce — and the ratchet is what
tells us which of the two it currently is.

## 5x. An absent reference is a blank field — built 2026-09-24

Eight of the 57 were not a missing feature but a fault. `Instructions.spell` answers "no
spelling" for an absent reference exactly as it does for one it cannot show, and `spellable`
read both the same way, so an instruction with a null reference went to the wire form where a
blank field would have done.

They were not odd configurations either. `Put.key` is documented *"null for a set or a scalar"*
and `ForEachGroup.groupBy` *"null to group by the entry's own value"* — the ordinary case for
both. The form was refusing to show what the model calls normal. All three layers had it wrong:
the decision treated absent as unshowable, the fill would have thrown on it, and the save
demanded a value the model does not. Now blank means absent, and both fields say so.

## 5y. A dollar is a group of this match — built 2026-09-24

Eleven more were a **labelled group** — a group the pattern named. §5u spelt a numbered group
`$1`; a labelled one is the same idea with the name the pattern gave it, so it spells `$host`.
The dollar now means one thing: *a group of this match*, its number in digits or its label in
letters.

It costs one previously-possible spelling: a variable whose own name begins with a dollar used to
spell bare and now cannot, because it would read as a group. The variables pane has always shown
a name as `$k` with the dollar added for display, so a name that carries one is a curiosity; the
wire form takes it, and the test says so.

```
              §5w    §5x    §5y
the wire form  57     54     43     (of 1586 instructions)
```

The 43 that remain: **36 an accessor or fold**, 5 a match-indexed reference, 2 a `for-each` with
a sort.

## 5z. An accessor is a call — built 2026-09-24, after an audit that changed the answer

The paragraph above used to say all 36 accessors stood alone, and conclude that they wanted a
sub-form of controls. **Both halves were wrong**, and an audit before building found it. The
classification had been reporting the first *absent* reference as the reason, which hid what the
real one was; and the round-trip test only walked an instruction's select, so a reference in a
put's key was never checked at all. Widening the walk to every reference an instruction holds,
and skipping absent ones, gave a different picture:

| count | accessor |
|---|---|
| **28** | `get` with a key — 24 of them **within a sequence** |
| 6 | `size` |
| 1 | `sum` |
| 1 | `max` with a cast |

Two thirds live inside concatenations, where a sub-form cannot reach; and 35 of the 36 use only a
kind, a collection and sometimes a key — no defaults, no nesting, one cast between them. That is
a **call**, spelt as the counters already are:

```
size(xs)        get(m, "k")        "n=" size(xs)
```

The arguments are spellings in their own right, so a collection may be a name, a group, a literal
or another call, and nesting comes for nothing. A default or a cast has nowhere to go in a call of
two arguments, so the one `max` with a cast keeps the wire form — as does a spelling the language
refuses, like `size(xs, 2)`, which is left to be read as the wire would read it rather than
quietly made into something else.

The tokeniser had to learn that a call is one token however its arguments are spaced, and that
inside a literal nothing is punctuation — a bracket does not nest and a space does not divide.
The first cut got the second half wrong and split `get(m, "k")` into three.

```
              §5w    §5x    §5y    §5z
the wire form  57     54     43      8      (of 1586 instructions)
```

**Eight left**, from 618: five a match-indexed reference, two a `for-each` with a sort, one that
cast. 0.5% of the instructions in every fixture, which is the wire form being what it was always
meant to be.

### The grammar audited

A new grammar deserved its own audit, so the reader was fed what an author leaves in the box
half-way through typing rather than what the fixtures hold. It found a crash: `$99999999999999`
passed the test for a group — a dollar and digits — and then overflowed the int it was read into,
throwing out of the dialog. More digits than a group number can hold is now not a group, so the
text falls back to being read as a name, which the form declines to spell and the wire keeps.

Nothing else threw, and nothing was quietly made into something it was not: an unclosed call, an
unclosed literal, an empty argument and the parens the wrong way round all fall back to the wire's
own reading, which is the rule the fallback was built for. Both findings are now tests, one for
the half-written text and one asserting that what the form spells it reads back unchanged.

## 5aa. A match index is a subscript — built 2026-09-24

Five of the eight the wire form still held were a capture that says *which match* to read, not
just which group — `bytes` as it stood at index `i`, `heading` as it stood at `matchCount()`:

```json
"capture": { "var_id": "heading", "group": 0,
             "match_index": { "function": "matchCount" } }
```

`MatchIndex` has five rules, and the model's own comment already spells two of them, so the
notation was not invented here: `[3]` the third, `[+1]` and `[-1]` relative to this match,
`[last]` the last populated entry, `[i]` an index a variable holds, `[matchCount()]` one a
function answers. The subscript goes after whatever carries it — a name, a group, a label, or a
counter — so `bytes[i]`, `$1[+1]` and `index()[2]` are all one token, and what is inside it is
read by the rules the grammar already has: digits are a number, a word is a name, a word with
parens is a function.

`last` is a keyword inside a subscript and also one of the engine's functions, which the parens
tell apart: `[last]` is the last populated entry, `[last()]` is the function. The cost is that a
variable *named* `last` has no subscript it can be spelt in, so the wire form keeps that one —
the same rule as a name with a space, and no fixture writes it.

Three edges were closed rather than left to be found later. An index the engine ignores, and a
negative absolute, are not spelt at all: dropping either would be a lossy round trip of the kind
§5u went looking for. And a name wearing the grammar's own punctuation is no longer spellable —
`a,b` inside a call would read back as two arguments, `a[1]` as a subscript — which was a latent
fault in §5z's call syntax, not in this.

```
              §5w    §5x    §5y    §5z   §5aa
the wire form  57     54     43      8      3      (of 1586 instructions)
```

**Three left**: two a `for-each` with a sort, one a `max` with a cast. Still open, and neither is
a reference: a sort is a repeating sub-form of three controls, and a cast has nowhere to go in a
call of two arguments.

A review of the whole grammar afterwards found two more of the same kind. A blank argument was
being read as a call rather than as half-written text, so `get(, "k")` saved an accessor over a
variable with no name — and inconsistently, since `get(m,)` already fell back and `get(m, )` did
not. And a token was being asked what it was up to three times, once per branch; because a call's
arguments are read by the method that reads the call, that multiplied at every level of nesting,
so twenty deep was billions of re-readings on the UI thread. One reading per token, kept.

The census walk had a hole in the same place: it did not carry a `call-template`'s parameters,
which the form does spell, so nothing held them to the round trip and any such card that fell to
the wire form was reported as an unmodelled kind rather than as the parameter it was.

## 5ab. A default and a cast come after the call — built 2026-09-24

`get` takes a default when there is no such entry and `min` and `max` take an ordering cast, and
a call of two arguments has nowhere to put either. They bind from outside instead:

```
get(m, "k") or "-"        max(xs) as number
```

A modifier is not a part of its own — it binds to the call before it and takes the word after it
— so `"n=" max(xs) as number` is two parts, not four. `as` is for `min` and `max` and `or` is for
`get`; anywhere else, or with a cast that is not one, the words stay ordinary parts and the model
refuses them, which is the fallback doing its job rather than the form saving something the
author did not write.

The two words are keywords, so a variable named `as` or `or` has no spelling and the wire form
keeps it — the third such reservation, after `last` in a subscript, and for the same reason: a
name that cannot be told from the grammar around it is not spelt at all. A default is one word
for the same reason, since a default of several parts would be read back as a default and then a
sequence.

This is worth more than the one instruction it clears. **No fixture uses a `get` default**, so the
census never counted it, but the form could not spell one either — an author inventing one today
dropped to the wire form. The census counts what the fixtures hold; this closes a gap in what an
author can say.

```
              §5w    §5x    §5y    §5z   §5aa   §5ab
the wire form  57     54     43      8      3      2      (of 1586 instructions)
```

**Two left**, both the same thing: a `for-each` with a sort. That is not a reference at all but a
repeating sub-form of three controls — an expression, an order and a cast — so it is the one
remaining piece that is UI rather than grammar.

The review of it found the §5u fault itself, not a cousin of it. A default may be any one word
the form spells, and a counter is one — but the word the modifier carries was read by a narrower
rule than the one that spells it, so `get(m, "k") or matchCount()` was spelt and then not read
back: the default vanished and two junk parts took its place, on a card that `spellable` said
could be opened as a form. The narrow rule now reads a counter too, and the test no longer asks
about a literal default: it asks about every shape a default can be.

The reservation was also too wide. It sat in the test every *name-shaped* thing passes, so it
reached the label `$as` and the index rule in `foo[as]`, neither of which a modifier can be
confused with — and both stopped meaning what they had meant. Only the bare word collides, so
only the bare word is reserved.

## 5ac. A sort is rows, not a spelling — built 2026-09-24

The last two were the same thing, and the only one of the four that was never a reference:
`ForEach.sort` is a *list* of `Sort(by, order, as)`, so no spelling could have reached it. It
wanted what a guard already has — rows.

`SortListPanel` and `SortKeyRow` are built on the clause editor's shape, which is the point: a
repeating list of rows with a `+` beneath it is an idiom the editor already had, and a second one
would have been a second idiom. A row is **by · order · as · ✕**, the first row reading `by` and
the rest `then`, since a key after the first only decides what the one before it left level. The
cast offers *as text* for uncast, which is the model's own default and the one total ordering.

One thing the form was doing quietly had to stop: `write` built its `for-each` with `List.of()`
for the sort. That was harmless while a sorted `for-each` never opened as a form — it could not
be reached — but it would have silently dropped the ordering the moment it could. The rows are
written back now.

```
              §5w    §5x    §5y    §5z   §5aa   §5ab   §5ac
the wire form  57     54     43      8      3      2      0      (of 1586 instructions)
```

**Zero.** Every instruction in all 51 fixture projects opens as a form, and the census ratchet
now sits at zero rather than at a ceiling: a rise is a construct that has slipped, not a budget
being spent. The wire form stays for what no fixture writes — it is the fallback the whole
exercise depended on, and §5z, §5aa and §5ab each leaned on it to refuse a spelling rather than
invent one — but it is no longer where the ordinary work happens. That was **618 instructions,
39% of every fixture,** when §5v counted it.

## 5ad. What the document cannot hold, the form does not offer — 2026-09-24

The review of §5ac went after the other side of the round trip — text an author types rather than
configuration a fixture holds — and found three places the form offered something that could not
survive being saved, plus one that could not survive a kind change.

**A labelled capture wearing a subscript.** `RefPart.Capture` permits a label beside a match
index, but the wire does not: `ReferenceJson` writes only the label and refuses to read anything
beside it — *"a capture reference by label names nothing else"*. §5aa put subscripts on every base
that could carry one, and the help text advertised both, so `$when[i]` was spelt, read, and then
silently written to the document as `$when`. The model permits it; the document is what decides,
so the form no longer offers or reads it.

**A label made of digits.** `$12` is group 12, so a label of `12` had a spelling that meant
something else on the way back. It has none now.

**A modifier that did not bind.** `max(xs) as numbr` was read as a call and two undeclared
variable reads, saved, and thereafter stuck in the wire form under a note about paths and
accessors. But `as` and `or` are reserved words — never the names they would otherwise be read
as — so an unbound one is the one fault this grammar can actually name. The dialog now says
*"'as' comes after min or max and takes a cast: string, number, integer, double, boolean, date"*
and stays open, which is what the error path was already there for.

**The sort survived its kind.** `showKind` hides every conditional control when the kind changes;
the sort rows were hidden only by `clear()`, which runs on opening a card, not on changing its
kind. A `for-each` switched to an `element` kept its Sort group on screen and editable, writing
nothing. Hidden with the rest now.

None of these is the grammar being wrong. Three are the form offering more than the document can
keep, which is the same fault in three places, and worth naming as a rule: **the wire format, not
the model, is what the form may offer** — the model is the wider of the two.

## 6. Order

§1, §2, §3a and §3b built 2026-09-21; §4, §5 and its parts the day after, from the first sitting with them. Each phase gated as design 43's were — core-client compile and checkstyle, the
presenter tests, the engine and pipeline suites where touched, the GWT draft compile — and
left in the working tree for review.

## 7. Questions for ruling

| # | Question | Recommendation |
|---|---|---|
| Q1 | Tabs or a kind picker for the match editor? | **Ruled and built 2026-09-21: the picker** (§1). |
| Q2 | Does the workbench's sample rerun the project? | **No, ruled and built 2026-09-21** (§2): it is the author's experiment, seeded from the cursor's frame; the document's sample and the trace are the run. |
| Q3 | May a project pattern shadow a standard-library name? | **No, built 2026-09-21** (§3a): refused by the compiler, once per project — the config module does not know the library, so the reader cannot. |
| Q4 | Per-node spans in the sample (2b)? | **Only if 2a is not enough**: labelled nodes are groups and get spans for free; the rest cost a second compile. |
| Q5 | A `match` endpoint, or the trace? | **The trace, built 2026-09-21** (§2): the run reports its groups; the sample is a one-template `preview`. |
| Q6 | The tree's look: restyle the list, or rebuild on Stroom's tree widgets? | **Rebuild, 2026-09-22** (§4): a restyled list still reads as a foreign idiom. |
| Q7 | Keep a wire form beside the rows? | **No, 2026-09-22** (§4): only where the rows cannot say it, which is the guard alone. *Amended by design 51 M3 and §11.5 step 5b: the guard is the template's `conditions`, whose test keeps a wire form for what the rows cannot say.* |
| Q8 | Which picker for the stream door? | **Stepping's** (§5, the owner, 2026-09-22): `SteppingMetaListPresenter`, so the editor and the stepping mount name a record the same way. |
| Q9 | The navigator's back and forward: its own arrows, or the browser's? | **The browser's** (§5b, the owner, 2026-09-22), which is what design 18 §5.3 had asked for. |
| Q10 | The chooser: a dialog from the crumb, or a page of the project? | **A page** (§5a, the owner, 2026-09-22), reached from the panel above the templates. |

## 8. What the walkthroughs found — 2026-11-12, since ruled

Design 46 wrote the samples up as step-by-step walkthroughs and then drove rung 1 against the
running editor. Four questions came out, and they belong here rather than there: none is about a
missing form — every form the six samples need is built — and all four are about **what the panel
and the strip tell the author**. Each is marked with its ruling.

| # | Question | What was found |
|---|---|---|
| Q11 | The document row is labelled with the fixed word `document`, whatever the template is called. Every sample calls that template something else (`source`), so renaming it is a normal act — and it changes nothing the author can see, the new name appearing only in the strip's head. Should the row show the name, the word, or both? | Design 46 §5.9, met twice while driving rung 1: once asserting the rename, once selecting the row afterwards. **Ruled 2026-11-23: both, `document · source`; built.** The word says which row it is and the name, muted, what it is called; a template called `document` is not named twice, and the kind word `source` beside it went. |
| Q12 | Two templates with the same match in the same mode are indistinguishable in the panel. `text_019_single_line_split` has exactly this: `header_record` and `data_record` both match `delimiter \|`, and the only things making the first the header are that it is listed first and that its `max` is 1. Getting either wrong mis-parses the file with no error anywhere. Should the row carry the limit, or the panel say why two identical matches are not the same template? | Design 46 §6.4, from stepping rung 5. **Ruled 2026-11-19: the row carries the limit; built** (design 47 §7.9). |
| Q13 | The panel's order means three different things, chosen by a picker in another pane: priority under `strict`, tie-break under `lexer`, nothing at all under `classify`. The move buttons' tooltips say *"earlier in dispatch order"*, but nothing says which rule is in force. Should the mode's heading carry it? | Design 46 §6.1 and §6.2, from stepping rungs 2 and 3. **Ruled 2026-11-23: no; the strategy only**, as design 46 §10 W4 had it. Order notes were ruled in and built the same day, and taken out on W4 being set against them (design 48 §7, "Against W4"). |
| Q14 | `heading[matchCount()]` is typed into a plain text field. It is the only way in the editor to say *the nth of these goes with the nth of those*, `match_index` having no form field anywhere, and it is the least discoverable thing in any of the six samples. Does it need an affordance, or is the reference language the right home for it? | Design 46 §6.4, from stepping rung 5. **Ruled 2026-11-19: suggest it in the Select; built 2026-11-20** (design 47 §7.19 item 4). A Select naming a declared list offers `[matchCount()]` and `[index()]` under itself. |

A fifth was found and is **not** a question: the role picker says *advance only* where the
configuration says `consume`. `MatchRole`'s own javadoc records that "skip" and "eater" were
tried and rejected as misleading, and an author never sees the word `consume`. The vocabularies
differ on purpose (§5d).
