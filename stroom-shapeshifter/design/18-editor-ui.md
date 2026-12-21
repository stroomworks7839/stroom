# The editor: navigating templated execution through its trace

Status (design 57, 2026-12-20): partly built; ruled 2026-08-28 (§9) and built through phases A and
B, as designs 43, 44, 47, 48 and 49 record; phase C (§6) is not built. Current: the frame and
variable model of §5.1 to §5.4, read with §5.11 to §5.13 (ruled 2026-11-16 and 2026-11-17), which
restate the panes' marks. Not current: §5.6's step builder, library, dialogs and guard (design 44
§1, §3, §4, §5p; design 47 §3 B, D, E; design 51 M3); §5.5's quadrant and twelve-hue ring (design
47 §3 E; §5.13.7); §4's callback signatures (§7's answered notes); §10's library and native-records
rows (design 44 §3a; design 51 §5, §6.1); the "child stores" of §5.2, §5.5 and §8's wireframe
(design 35: no stores; design 58 K10); the Ctrl/Cmd-click jump to the deepest match of §5.4,
§5.11.3, §5.12.4 and Q16 (retired, design 58 Q6). The variables pane shows parameters and
declarations too, as they stood when their match opened (design 58 Q13, built 2026-12-21). §5.10 keeps the first framing, the privileged source
pane, as a record of why it failed.

Written 2026-08-25 from three surveys: the the prototype Leptos editor as it actually shipped,
the the prototype redesign document that described what it should have been, and Stroom's GWT
stepping UI as it exists today. Wireframes are in §8; an interactive HTML mockup of the
central idea is at [mockups/18-trace-editor.html](mockups/18-trace-editor.html). A
second, more complex prototype —
[mockups/18b-event-xml-trace-editor.html](mockups/18b-event-xml-trace-editor.html) —
runs the same UI against real data: 11 lines from the `apache_httpd` shapeshifter test
fixture (`stroom-shapeshifter-engine/src/test/resources/fixtures/projects/apache_httpd/`),
dispatched through ten templates into six distinct `EventDetail` shapes (View,
Authenticate, Update, Delete, Export, Import), with output copied verbatim from the
fixture's own golden `event-logging:3` XML — the shape Stroom pipelines normally
produce via XSLT, reproduced byte-for-byte in every record the prototype includes.
Where the first prototype shows the model, the second is the fidelity check: real
regex captures, a real six-way ordered-choice route dispatch (with real tried-and-failed
templates for the trace navigator's G3 story), and a real security narrative (a
brute-force login lockout) sitting right in the sample data.

**The prototype's config is the fixture's config with the repetition factored out, not a
different program.** The real `apache_httpd/project.json` is one enormous `log_line`
template carrying a fifteen-branch `choose`, with the closing block of `<Data Name=…/>`
rows written out again in every branch — 120 of them in one file. The prototype expresses
the same output as six route templates under a `route` mode plus one shared `event_data`
template applied from each, which is the shapeshifter feature being designed doing the
job the `choose` was doing by hand. Every instruction in it is one the fixture really
performs: a `value-of` per row over a literal with a variable spliced in, an `escape-xml`
step standing for the config's `translate` (which escapes `& " < >` through a temporary,
because escaping untrusted log fields is a correctness property), and a `choose` for the
last row — the fixture emits `Referer` **or** `UserAgent`, never both, with the security
routes adding the agent back. That last rule was read off all 28 golden events rather
than assumed; the obvious guess (`if $useragent != "-"`) is wrong on 13 of them.

## 1. Why this UI is hard, said precisely

A shapeshifter configuration is a flat list of templates dispatched by mode
(`config/Template.java`). Unlike DS3's nested split/group/data tree, the configuration has
almost no static structure to draw: which template runs where is decided by the data. Three
consequences fall out of that, and they are the whole problem:

1. **Without data the editor is dead.** A template list with patterns in it says nothing
   about whether those patterns fire, in what order, over which bytes, or what the captures
   hold. Every useful question a config author asks is a question about a *run*.

2. **"Ancestors and descendants" are properties of matches, not templates.** Template
   `kv-pair` has no parent in the config — it has a *mode*, and anything that
   apply-templates into that mode can invoke it. Its parent exists only per match: match 3
   of `kv-pair` was dispatched from match 7 of `record`. The navigation the editor must
   offer — up to the invoking match, down into dispatched matches — is navigation over a
   tree that only exists after execution.

3. **"Sideways" is navigation through data, not config.** For a given template the author
   steps through its matches — match 3 of 42 — watching captures and output change while
   the template stays still. That is the loop in which patterns actually get written.

So the design centre is not a config editor with a preview bolted on. It is a **trace
navigator with editing attached**: run the compiled project over sample data with a
recording `Instrument`, then let every pane render one shared position in the recorded
trace.

## 2. Prior art: what the prototype built, and what it only wrote down

*Amended by design 50 §19 step 5c (built 2026-12-07): what a run returns to the editor is bounded
for a large input, the output to 1 MiB, the trace to 100,000 frames and the messages to 10,000,
each omission said.*

The the prototype `node-editor` crate went through two generations. The canvas/node-graph editor
was retired (real configs hit 173 nodes, 89 wide — the canvas drowned). Its successor, the
template editor that actually shipped, is the right skeleton: template list grouped by
mode on the left, structured detail forms in the middle, sample data and output on the
right, a ◀ n/N ▶ stepper over matches. Its execution model is the one we should keep:
**one server round trip runs the whole project and returns a complete trace** (per
template: matched ranges, capture values, output ranges); stepping is then pure
client-side navigation, instant in both directions.

Worth keeping from the shipped editor:

- Capture colour system: per-capture hues, swatch in the capture row, tinted span plus
  coloured underline in the data view, hover a capture row → everything else dims and the
  matching span lights up.
- Per-template colour attribution over the output, with match counts.
- Body editing as a breadcrumb card list (one nesting level visible, drill buttons with
  child counts) rather than a tree widget.
- Pattern facts fetched from the engine on each edit (its `/api/regex_info`, our
  `PatternInfo.inspect`) — captures auto-synced from groups, names seeded from
  `(?P<name>...)`. The editor never parses pattern text itself; the owning parser
  publishes pattern facts. That rule holds here too.
- Per-template profiling with attempt counts — surfaced as sidebar badges.

What the prototype specified but never built (its data-centric redesign notes, the "killer
feature" sections) is precisely the part this document is for: clickable highlights in the
data that navigate to the owning template, ancestor/descendant navigation, keyboard
navigation, output colourised by producing template. And that document was written
against the *old nested-node model*, where ancestry was static. Our flat-template model
makes its navigation design unusable as-is — the tree it navigates no longer exists in
the config. §5 is that design re-derived for a world where the tree is the trace. The
The prototype input/output pane layout itself is *not* carried forward — §5's frame model
replaces it, for reasons recorded in §5.10.

Known the prototype defects not to repeat: highlight placement by searching for the capture's
*value* in the text (wrong span when values repeat — we have real offsets; use them);
invalid patterns failing silently; the full output never actually colourised despite the
ranges being available. (the prototype also lost its sample data on import/export, which looked
like a fourth defect until Q2 was ruled: here the data is never the document's to keep —
it arrives from the pipeline that feeds the parser, so there is nothing to lose.)

## 3. Prior art: what Stroom already gives us

*Amended by `stroom-gwt/UI-GUIDE.md` (the rebuild of 2026-11-10): Stroom's UI is components and
controllers, with no presenters; `ElementPresenter` no longer exists, stepping's element being
`SteppingElementController` and its siblings.*

Stroom's stepping UI (`stroom-core-client/.../pipeline/stepping/client/`) is mature and
we should take its chassis rather than compete with it:

- **Stepping is a tab swap inside the pipeline editor**; a pipeline tree selects an
  element; `ElementPresenter` builds Code/Input/Output/Log panes from the element's
  declared roles (`ROLE_HAS_CODE`, `ROLE_MUTATOR`). Any element that implements
  `SupportsCodeInjection` gets edit-and-re-step-without-saving for free — the dirty
  editor text rides the step request in a `Map<elementId, code>`.
- Step controls (first/back/forward/last/refresh), step location `meta:part:record`,
  async stepping sessions with polling and progress, per-element severity colouring of
  the pipeline tree, Ace gutter annotations plus an overview bar for indicators.
- A new document type is boilerplate with a well-worn groove (the Pathways type is the
  freshest template): `Doc` + `Resource` in `stroom-core-shared`, an entry in
  `DocumentTypeRegistry`, store/serialiser/module server-side, plugin/presenter/gin
  client-side, `App.gwt.xml` + ginjector wiring. A steppable pipeline element is a
  `@ConfigurableElement` with the right roles; nothing else is needed to appear in the
  stepping tree with panes, indicators and filters.

What Stroom does *not* have is anything like the trace navigator: its stepping shows one
record's input and one element's output as flat text with a single highlight range. The
rich per-frame attribution view is new in kind, not just in degree.

## 4. The engine seam, and the three things it doesn't say yet

*Amended by §7's notes "Answered 2026-09-18": the signatures in the table are those before phase
B; `onMatch` now carries frame and parent ids, `onCapture` and `onOutput` name their frame, and
attempts carry their place (G1 to G3 answered). "D35's decoration rule" reads as design 57 Q4
(ruled 2026-12-20): an instrument is a run parameter, and the compiled graph is the same watched
or not.*

`engine/report/Instrument.java` is the trace source, already tested by a Recorder implementation
("keeps everything it is told, which is what an editor would do"):

| Callback | Gives the editor |
|---|---|
| `onMatch(templateId, name, inputOffset, inputLength, matchIndex, depth)` | which template matched which byte span, its per-template match number (1-based), dispatch depth |
| `onCapture(templateId, name, value, matchIndex)` | every variable binding, in execution order, per match |
| `onMatchContent(templateId, content)` | the matched bytes when they came from a variable (offset reported as `UNLOCATABLE`) |
| `startTiming()` / `stopTiming(templateId, token, matched)` | every *attempt*, including failures — the profiler and the "tried 4,012 times, matched 0" signal |
| `onOutput(templateId, matchIndex, outputOffset, outputLength, unit)` | output attribution — which template wrote which output span, and in which currency: `BYTES` for the byte sink, `EVENTS` (ordinals) for the event sink (design 20 S5, design 21 phase 4). Spans nest; a child whose first emission forced an enclosing element's deferred start tag has that tag at the start of its span. The preview payload carries `unit` beside each span, and the output pane maps `EVENTS` onto the serialised preview it also has. |

`PatternInfo.inspect(pattern)` gives editor-time pattern facts (validity, error text,
groups with names) through the engine's own compile path. `BytePattern.explain()` and
`ambiguities()` are ready-made lint output. There is no pause/resume debugger and the
design needs none: run whole, record, navigate.

Two observations matter for §5. First, `onCapture` events arrive in execution order, so a
recorder can answer "what did `$key` hold *at the moment this match happened*" by replay —
the frame view's variable values need no new engine machinery. Second, `onMatchContent`
already concedes the central point of the frame model: matched content is a *value*, and
often has no position in any privileged source.

Three gaps between what the Instrument says and what the navigator needs. All are trace
*reporting* — none adds a layer, none touches production runs (D35's decoration rule:
editor instrumentation is a run option, not a third artifact):

**G1 — Parentage.** `onMatch` reports depth but not which match dispatched this one. A
recorder *can* reconstruct parentage — events arrive in execution order, so a match's
parent is the most recent open match at `depth - 1` — but that leans on event ordering
being a contract rather than a coincidence. Either we pin that ordering in the Instrument
javadoc, or `onMatch` grows a parent identity. Reconstruction server-side keeps the
interface small; the wire format to the client should carry explicit parent ids either
way, so the client never re-derives it.

**G2 — Frame content as the norm, not the exception.** In the frame model every frame
needs its content value delivered — `onMatchContent` generalised from "only when
unlocatable" to the standard channel. Where the content is byte-for-byte a slice of the
parent frame's content (a plain capture group, undecoded), the wire format should say so
with offsets into the parent instead of shipping the bytes again — both as a payload
optimisation and because "this is a slice of that" is itself information the renderer
uses (it lets highlights in an ancestor's content view locate this frame's descendants).
Genuinely transformed content (decoded, joined, formatted) ships as bytes, honestly
unlocatable in the parent.

**G3 — Non-matches as positions.** Strict/lax dispatch skipping, eater templates and
`emit_error` produce Messages, and matched spans leave gaps in a frame's content. The
navigator should render unmatched gaps as first-class clickable things ("nothing matched
these 14 bytes of this frame's content — these 3 candidate templates were tried here and
failed"), which needs failed attempts reported with their *position*, not just their
count. `stopTiming` today carries no offset. A small addition (or a per-attempt callback
carrying offset when instrumented) makes the single most common authoring question —
"why didn't my template fire *here*?" — answerable by pointing at the place.

## 5. The design: frames and variables

### 5.1 Two trees, one of them real

The **match tree** is the primary structure: the trace's matches, parent-linked (G1),
ordered by position within each parent's content. The **mode graph** — which templates'
bodies apply into which modes, derivable statically from the config — is the fallback
skeleton: it is what the template panel uses for grouping, and what the editor shows when
there is no data or a template matched nothing. The mode graph answers "what could
dispatch this template"; the match tree answers "what did". Both are views; neither is a
new artifact — the model stays `Project`, the executable stays `CompiledProject`.

### 5.2 A match is a frame

*Amended by design 58 (2026-12-20, K10): the stores of this section ("the store is the sequence type"; a child level's captures accumulating in stores the parent sees as sequences; "what its children stored") are superseded by design 35: there are no stores, and a child's bindings do not outlive it.*

*Ruled 2026-12-20 (design 58 Q13), built 2026-12-21: the pane shows the parameters and declarations each frame's template brought into scope as it opened, as they stood then (unset where they were), before that frame's captures, the document's under the document. A name one of the template's captures binds is shown once, as the capture.*

The editor's world is **variables, not an input**. A template never sees "the input" — it
is handed a value by the dispatching apply-templates and matches against that. At the
root the value happens to be the whole buffer; below, it is whatever capture or computed
variable was applied. There is no single input to show; there are only named, typed
values being matched, bound, manipulated and concatenated (typed per doc 17 — strings,
numbers, nanosecond instants; sequences per doc 16 — the store is the sequence type).

So the unit the UI navigates is the **frame**: one match instance, exactly as a debugger
presents a stack frame. The document itself is the root frame (template: the document
template; content: the whole buffer). Every frame has:

- **Input side** — what this template could see:
  - the **content variable**: the distinguished value this frame matched against;
  - **params**: the template's declared `ParamDecl`s with the values passed at this
    dispatch;
  - **in-scope variables**: every visible binding *with the value it held at this frame's
    moment in the trace* (replayed from the `onCapture` stream). This is where the
    engine's real scope semantics become visible instead of surprising: captures live in
    a global scope with clear-on-first-store per level (E19), and a child level's
    captures accumulate in stores the parent sees as sequences after its apply — so at a
    `record` frame, `$key` reads `sequence[4]`, while inside child frame 3 the same name
    reads entry 3's value.
- **Output side** — **wrote → output**: the fragment of the emitted output this frame and
  its descendants produced (from `onOutput` spans), attributed to the body instruction
  that wrote it (§5.4). At the root frame this is the whole document — the author's final
  answer keeps a home. This pane holds nothing else.

  **Captures are the input side, and they belong with the rest of it** — the frame's own
  bindings head the variables pane, above what its children stored, what it inherited and
  its params (§5.5). They took two moves to get there and the route is worth recording,
  because each move was right about something:

  - They began as an "output vars" section, which read as though the frame had *produced*
    them the way it produced output. But a capture is what the pattern pulled out of the
    input — the raw material the body then spends.
  - So they moved to the template panel, under the match (2026-08-27, the owner: "the template
    is producing the captures in the matcher"). True — of the **declaration**. What the
    line actually showed was the **value**, which is the frame's, not the template's; and
    it left a row in the bottom-left lighting a span in the top-left, the same diagonal
    the output pane had just been moved to avoid.
  - So they now sit in the variables pane (2026-08-28, the owner: "a single area for the user to
    look at to discover all variables in scope"), with the declaration's home settled
    separately: names are edited in the pattern workbench, with the groups they name.

  One product of a frame does still live elsewhere, for a reason that survives all of
  this: **dispatches**, the child templates that matched within this frame's content,
  render inside the template strip's body, anchored to the `apply-templates` instruction
  that caused them (§5.6). They are a fact about a *site in the template*, not an entry in
  the frame's scope. That anchored list is the "switch into" set: selecting an entry
  descends to that child frame.

All navigation state remains one value — the **cursor**, now read as "the selected
frame" — and every pane renders relative to it. Data→template, template→data,
output→frame, frame→output: all the directions survive from the earlier draft; only the
panes reorganise around the frame.

### 5.3 The dispatch breadcrumb — the crux widget

*Amended by design 44 §5b (2026-09-22): the history is the browser's own, and the two buttons at
the crumb's head are gone; `Alt+←/→` stand. The whole-input stepper's buttons are as design 44 §5c
and §5e have them, at the right edge of the row.*

**Back and forward sit at its head** (2026-08-28, the owner: "when navigating I feel myself
wanting to navigate back and forward with some form of history support"). The crumb
answers *where am I*, which is ancestry; it cannot answer *where was I*. Select a template
in the nav panel and the crumb rewrites around a different frame with nothing pointing
back at the one you were reading; descend three levels chasing a value and the way back is
a series of guesses. So navigation states are recorded and walkable — **(frame, selected
template)**, the two things that make this editor show something else, so that a nav-panel
click is undoable — with **Alt+←/→**, the convention every browser has already taught. A
new move truncates the forward branch, as a browser's does. In Stroom this is the state a
GWT implementation hands to the platform's own place history rather than inventing a
second one. (A card with focus handles its own Alt+arrows for moving instructions and
stops them there, so the two never compete.)

The cursor's ancestry chain renders as a breadcrumb where **every segment is also a
stepper**:

```
source  ›  record ◀ 2/3 ▶  ›  kv-pair ◀ 2/4 ▶  ›  quoted ◀ 1/1 ▶
```

Each segment: template name and `i/n`, where n counts *same-template siblings under that
parent frame*. This one widget is the whole navigation model:

- **Sideways** — move to the previous/next match of that template under the same parent.
  Stepping a non-leaf segment re-roots everything below it (the descendant indices reset
  to first-child), like an odometer.
- **Up** — click an ancestor segment: that frame becomes the cursor. `source` is the root
  frame, always present.
- **Down** — a trailing `› …` affordance descends into the cursor's child frames; the
  body's dispatch rows are the richer version of the same move.

Two stepper scopes exist: *within this parent* and *across the whole input* (jump to the
next match of this template anywhere, skipping parents with none). Per the owner's concern
(2026-08-26) that a pair of arrows on every segment competes with the one stepper that
matters, the within-parent controls are **demoted, not deleted**: the `i/n` counts stay
always visible (information without load), a segment's ◀ ▶ arrows appear only on hover,
and the strip's whole-input stepper (§5.6) is the single always-visible stepping
control. Keyboard keeps both scopes: `Alt+←/→` within parent, `Alt+Shift+←/→` whole
input, `Alt+↑` parent, `Alt+↓` first child. If hover-reveal still reads as clutter in
practice, full deletion is the fallback — the counts and keyboard carry the capability.
(Stroom's stepper uses toolbar buttons; the keyboard bindings are additive.)

*Built 2026-09-18, with one binding settled: this section had given `Alt+←/→` to both
history (above) and within-parent stepping (here). History keeps it — it is the browser's
convention, which was the reason for choosing it — and within-parent stepping is
`Ctrl+Alt+←/→`; `Alt+Shift+←/→`, `Alt+↑`, `Alt+↓` as stated, `Ctrl+Enter` runs. The keys
are read at the tab's root from wherever in it focus is; the content and output blocks take
focus when clicked so that they have somewhere to come from.*

**A crumb's states, from the widgets that already have them** (ruled 2026-11-17). The
breadcrumb was built before §5.12 and showed it: a crumb drew a 1px blue ring on hover — the
pointer's question answered in the keyboard's vocabulary — the same ring again for the hot
state, no mark at all for the crumb the cursor is actually on, and, for keyboard focus, a
`--focus-shadow` ring that is a different focus look from every tab on the same screen. Four
states, two of them sharing one channel and one of them with none.

All four now come from widgets that had already settled them:

- **Focus** is `tab-bar.css`'s ring, verbatim and from its tokens — a 1px line in
  `--tab__focus-color` with a 4px band of `--tab__focus-band-color`, and its forced-colours
  fallback. One focus look per screen was the point of reusing it rather than writing a third.
- **Selection and hover** follow the stepping screen's path bar (`pipeline-path-bar.css`),
  whose own note says its segments take their states from ARIA attributes "not modifiers":
  `aria-current="true"` for the crumb the cursor is on, which also replaces the
  `breadcrumb__name--current` class so that the style and a screen reader read one attribute.
  The current crumb takes the selected-row fill and its paired text colour, a hovered one the
  hovered fill, and a crumb that is both takes the selected-hovered fill — three fills, so
  that pointing at an ancestor can never read as the selection moving. `aria-current` is the
  breadcrumb's attribute where `aria-selected` is a tablist's, which is why the state
  vocabulary comes from the path bar and only the ring comes from the tab bar.
- **Hot** (`Marks.HOT_CLASS`, set when the pointer is on this frame's text elsewhere) is the
  same state as hover reached from another surface, so it draws the same fill — §5.12.3's one
  highlight mechanism, applied to a widget that is not a text pane.

The visible symptom that started this was none of the above: the box holding the crumbs hides
its overflow, and had no vertical padding, so its padding edge was *exactly* the tallest
crumb's border box and every ring a crumb drew was cut off flat along the top. The room is
made as padding and taken straight back off the layout as a negative margin — `overflow`
cannot be hidden on one axis and visible on the other — which is what the stepper's own
toolbar four rules below was already doing, for the same reason, in a comment that named the
crumb as the thing doing the cutting. **A box that hides its overflow owes its children the
room they draw outside themselves**, and the general form of that is worth stating once:
`.breadcrumb__segments` is the third place in this file to need it.

**And the border under a crumb goes** (ruled 2026-11-17, in the same pass). Every crumb carried
`border-bottom: 2px` in its template's colour — which is the device the tabs one row up use for
selection, and which no other widget on the screen uses for identity: a curved tab has no border
at all and marks selection with a 3px line on the *bar's* edge, a link tab marks it with weight,
and the path bar's border carries severity. A line under a thing therefore meant two opposite
things on one screen, and the crumb drew its one under every crumb, always. That it survived the
first pass is worth recording: it was not questioned, and it was then used as the argument for
why the current crumb could not take the tab bar's selected line.

The colour moves to a **swatch before the name**, which is how the body cards, the variables rows
and the body panel's header already say exactly this — `swatch.css` opens with "A template's
colour, shown small beside its name". It sits in the segment rather than inside the name's own
box, so it keeps its contrast against the bar whether or not the crumb is the cursor's own:
measured on the dark theme, `source`'s `#4e79a7` is 3.70:1 against the bar, where the border it
replaces had fallen to 1.34:1 against the selected fill. The document has no template and so has
no swatch, which is the correct reading of a crumb that is not a match.

### 5.4 The content renderer — highlights live inside a variable

> **§5.11 restates this section's marks** (restated 2026-11-13, ruled 2026-11-16). Read it
> first: it separates the tint and the underline by what each is for, and in doing so
> repeals the depth channel that §5.4 and Q18 both tried to draw.

The old "data pane" survives as something better-founded: **the expanded value renderer
for any variable whose value is text/bytes** — most prominently the frame's content
variable. It renders the value with this frame's child matches highlighted inside it in
per-template colours, descendants nested (direct children prominent, deeper levels
visible but quieter), capture spans dotted-underlined in capture hues, and unmatched
gaps as first-class clickable things (G3). Click a highlighted span → descend to that
frame; click a gap → the gap inspector names the candidates that were tried there and
failed.

**Colour + underline is the permanent extent marker; filled background is
hover-revealed, not always on** (revised 2026-08-27, after real multi-record data
exposed the problem: several levels of nested matches, each with its own translucent
fill, stack into an overlapping wash that makes the underlying text hard to read — the
richer the dispatch, the worse it got). A match keeps a thin colour-coded underline (or,
for a root-level match, a coloured inset band) all the time, so the shape of the parse —
which template matched where — is still visible at a glance without ever occupying the
interior of the text with colour. The filled tint that used to be permanent now appears
only on hover, and disappears the moment the pointer leaves — which is exactly the thing
a background can do that colour+underline alone cannot: mark "this is the one I am
looking at right now" without every match, at every depth, competing for the same visual
weight all the time. Hover states carry a short CSS transition rather than snapping, since
nested matches share edges and the pointer crossing between them was re-triggering
`:hover` on several ancestors at once — flicker, not a data problem, and a fade reads as
smooth where an instant swap read as jitter.

The same colour+underline-always, fill-on-hover-only rule applies to the pattern
workbench's group/step highlighting in both the pattern map and the sample, with a
permanent fill once a group or step is **pinned** by a click — click-to-pin replaces the
old default-everything-tinted state, so looking at one group's structure no longer means
fighting the other nine for attention.

**The content pane: one permanent mark, one transient** (2026-08-28, the owner's scheme,
replacing four permanent channels that were answering two questions between them). What
was there — a solid underline per match, a dotted underline per capture, a tint per
capture, an inset band for root-level matches, and a translucent fill on hover — had grown
by accretion, each addition defensible alone. Four levels of template nest in the second
prototype, and at the document frame all four underlined at equal weight: §5.4's own
ruling that direct children should be prominent and deeper levels quieter had never been
implemented, and the one depth that *was* special-cased (root level) was the quiet one, so
the prominence ran backwards.

The scheme now:

| channel | says | when |
|---|---|---|
| **text tint**, plus a faint dotted rule in the same colour | which variable these bytes became | always, at every depth |
| **an outline**, in the colour of the thing | what you are pointing at, or what something else is pointing at | on demand |

The dotted rule is not a second channel; it is the tint repeated where the tint cannot be
seen, since a capture made of whitespace has no glyphs to colour. Matches carry no
permanent mark at all: clicking text already descends into the deepest match under it, so
drawing every extent all the time was four lines competing to say what one hover says
exactly. **A match's extent is revealed by pointing at it — or by pointing at the template
that made it**, which is the same question asked from the other end: hovering a dispatch
row inside an apply card, or a template row in the navigation panel, outlines the bytes it
consumed *and* the output it wrote. That third link is what makes the removal a
simplification rather than a loss; the information did not go away, it stopped being drawn
all the time.

*Amended by design 58 Q6 (ruled 2026-12-20, K7): the Ctrl/Cmd-click jump to the deepest match is retired, never built; a click descends one level and the keys reach the rest.*

**A point and a click are about the match at *this* level** (2026-08-28, the owner). The box you
see is the **immediate child template's**, in that template's own colour, however deep the
pointer happens to be inside it; clicking steps into that child, one level at a time. The
old behaviour — mark and descend into the deepest match under the pointer — let you skip
three levels in one click and land somewhere whose relationship to where you were had to
be reconstructed from the crumb. Digging is the point: the editor is *for* understanding
how a document is taken apart, and taking it apart a level at a time is the understanding.
**Ctrl-click (or ⌘-click) still jumps to the deepest match**, for anyone who already knows
where they are going, and nothing is reachable only that way.

That makes the content pane's link to the templates bidirectional and specific: pointing
at a match lights **the template row that made it, the dispatch row that reached it, and
the output that very match wrote** — the last keyed by frame, not by template, so hovering
the third record in the input outlines that record's `<Event>` block and no other.

**Any of the four lights the other three** (completed 2026-08-28, after the owner found the one
edge that was missing: the output lit the template that produced it, and stopped there,
never reaching back to the bytes that template consumed). A dispatched region of output
knows the child frame that wrote it, and that frame's match is on screen, so the loop
closes whichever surface you enter it from — input match, template row, dispatch row,
output region. The one case with no counterpart is output this frame wrote *itself*: a
`text` card consumed nothing, and a `value-of` names an expression rather than a capture,
so there is nothing honest to point at in the input. (Wiring `value-of` back to the
capture it reads would need the expression parsed, which is an engine fact, not a UI
guess — worth doing when expressions are real.)

Nothing in either byte pane fills any more. A translucent fill under text was the last
thing in these panes competing with the text for legibility, and with extents revealed on
demand it had nothing left to do. (The pattern workbench keeps its fills: a short sample,
a deliberate click-to-pin selection, and no nesting — a different surface with a different
problem.) Only the innermost thing under the pointer is marked, while every capture around
it still lights its row in the variables pane: the bytes belong to all of them, and one
mark says which one you are pointing at.

**The output pane's rule is different again, and simpler than either of the above**
(superseded 2026-08-27 — the per-template colour + underline + own/dim scheme two
paragraphs above lasted about one round before a sharper question replaced it: *the body
is what's producing this output, so why colour it by template at all rather than by
which body card wrote it?*). Every span in "wrote → output" is now coloured by the
**thing that produced it** — a `text`/`value-of` card's own tagged span takes its card's
colour, exactly the way a capture already gets a swatch; a span a **dispatch** produced
takes the colour of the child template that wrote it (revised 2026-08-28, below). This
one rule does the work three earlier mechanisms were doing separately: colour now shows
which instruction wrote what (strictly more information than "which template" ever
gave), which makes the old own/descendant split redundant (dropped, along with its bold
weight and its opacity dimming) — a span's colour already tells you whether it's this
frame's own card or a dispatched child's, so a second channel saying the same thing was
noise. Every body card gets a small swatch chip, visible without hovering, the same
"here is my colour" affordance a capture row already has; hovering the card, or the
output span itself, outlines the match (never fills — a fill sitting behind text you're
reading fights the thing it's meant to point at, the lesson the earlier own-highlight
design had already learned the hard way).

**One region per card, and one key behind both the colour and the highlight** (refined
2026-08-27 after the owner exercised the rule at every level of the second prototype and found
three ways it broke). The rule above is right; the first implementation of it computed
*colour* by walking body cards and *hover* by walking frames, and the two drifted apart
wherever the tree was deeper or flatter than the case they were written against:

- A frame whose body is a single `apply` and nothing else — `access_record`, and the
  document frame itself — showed its output as dozens of separately-hoverable pieces, all
  identically coloured because they all had the same one owner. Visible seams promising a
  distinction that wasn't there. Adjacent output now **coalesces into one region per
  owning card**, so the output pane is a straight mirror of the body strip: N cards, N
  regions, same colours, same order. An `apply` card keeps one region *per dispatch*,
  because each of those genuinely is a different child frame to click into — so the
  document frame reads as header · record · record · … · footer, which is what it is.
- An `apply` card highlighted only what its children wrote **directly**, so the document
  frame's apply — whose `access_record` children write nothing themselves, they only
  dispatch further — lit nothing at all. Hover and colour now derive from the same
  `data-owner` key, computed once at render; they cannot disagree, and depth stops
  mattering.
- A card with no span of its own fell back to highlighting the frame's **entire** output,
  so a card that had written nothing appeared to claim everything around it. Gone: a card
  that wrote nothing in this frame — a conditional that didn't fire — now highlights
  nothing at all, which is the honest answer rather than a consolation region.

Muting keeps one job after this: a card that never ran *anywhere in the run*, which is
every card of a template with no matches — what you are looking at the moment you add
one. Deliberately a whole-run fact and not a per-frame one, so a card's swatch holds one
stable colour as you step between frames; a swatch that changed colour underneath you
while stepping would be reporting the frame, not the card.

**A dispatch is coloured by the template it dispatched into** (2026-08-28, the owner: the
dispatch rows carry a swatch each, "but only the outer apply-templates is coloured and
highlighted in the output window"). The rows were promising a link the output never made
good on. The fix is the rule the conditionals had already established one level down: **a
container writes nothing, so it holds no colour of its own** — an `if` delegates to the
instruction inside the branch that ran, and an `apply` delegates to the child template it
dispatched into, which already wears an identity colour in the nav list, the crumb and the
row itself. So the apply card drops its single hue and wears those same swatches, one per
template that matched at this frame; hovering the card head still lights the whole
dispatch, hovering one row lights only what that template wrote, and both come off the
same run identity (owning card, child frame) the colour came from.

Two palettes now share the output pane, and they say different things: **capture hues**
mean "an instruction of this frame wrote it", **template colours** mean "a child frame
did, and here is which one". That is the own/descendant distinction dropped on 2026-08-27
for saying nothing that colour wasn't already saying — back, with identity in it. Its best
moment is a multi-candidate site: at `combined_log`'s route `apply` the card's swatch and
its output region say which of the six routes ran for the record you are on, before you
read a word of it.

**An instruction inside a branch owns its output the same way** (2026-08-28, when the
conditionals gained real bodies — §5.6). What owns a span is a *path* rather than an
index: `7` is the eighth instruction of the body, `7.w1.0` the first instruction of that
`choose`'s second `when` branch. A conditional therefore never writes anything itself;
the instruction inside the branch that ran does, and takes the colour. The conditional
is coloured as the container it is — it holds the colour of what its branches wrote, and
hovering it lights every span inside it, which the path prefix gives for free. Two
consequences worth stating: a conditional whose branches *never* fire anywhere in the run
is muted, distinguishing "did not fire in this record" (highlights nothing) from "cannot
fire in this data" (muted swatch); and the trace has to say which branch ran, since the
output alone only says what was written.

Because the renderer is scoped to a frame's content, offsets are always frame-relative
and always honest — the earlier draft's "content lens" problem (§5.10) does not exist.
At the root frame the content variable *is* the whole buffer, so the whole-input survey
("where in the file did `record` match, and what fell between?") is simply the root
frame's content view. The same renderer serves any in-scope variable the author expands —
seeing the matched sections of `$header` is not a special feature, just rendering a
variable that happens to have child matches.

Implementation: not Ace. Nested multi-colour spans with per-span click targets and hover
linking is plain DOM but not plain Ace markers; this is a bespoke widget rendering
escaped text with span underlays (the the prototype input pane's approach, minus its
find-by-value bug — we have real offsets). Ace stays where it is good: the JSON source
tab. Large content windows around the current position (Stroom's `SourcePresenter`
already does context-windowed fetching around a highlight; same idea, client-side).

### 5.5 The variable panes

*Amended by design 47 §3 E (ruled as built 2026-11-23, design 47 §5 item 1): the quadrant is
replaced, the template at full height on the left and input, variables and output one under another
on the right; the note of 2026-11-18 below is the arrangement that stands, and the rest of the
section stands.*

*Amended by design 58 (2026-12-20, K10): the "child stores" item of the pane's list below is superseded by design 35 (no stores; a child's bindings do not outlive it). As built, the pane has one section per frame on the cursor's path, "This match" and then "Outer scope · <frame>" for each ancestor, each listing that frame's captures.*

*Ruled 2026-12-20 (design 58 Q13), built 2026-12-21: the pane shows the parameters and declarations each frame's template brought into scope as it opened, as they stood then (unset where they were), before that frame's captures, the document's under the document. A name one of the template's captures binds is shown once, as the capture.*

**Four quadrants** (revised 2026-08-28), all centred on the frame:

```
        INPUT             │      VARIABLES
  ────────────────────────┼────────────────────────
       TEMPLATE           │       OUTPUT
```

*2026-11-18: a different arrangement is being tried* — the template at full height on the
left, and input, variables and output one under another on the right (design 47 E). It keeps
what the rows below were arranged for: input and variables are still neighbours, and the
output is still beside the template. Whether it stands is open in design 47 §5.

**Each pane carries its name** (2026-08-28), in the quiet uppercase the variables pane
already used. Titles had been removed from the two byte panes a few days earlier and that
was right at the time — one pane labelled and its opposite number bare was the fault, not
the labels — but with the panes unbordered and sharing one background, a label is the only
thing naming them, and until now three of the four were named only in an `aria-label`,
which is a name for a screen reader and for nobody else. TEMPLATE's title doubles as the
template's identity line (§5.6).

**Read them top-left, top-right, bottom-left, bottom-right** (the owner, 2026-08-28): the input,
the variables drawn out of it, the template that consumes them, the output it wrote. Each
*row* is a hover-linked pair, and that is the whole highlighting topology:

| row | left | right | the link |
|---|---|---|---|
| top — input and context | the bytes | the names bound out of them | hovering a variable lights its span; hovering a span lights its variable |
| bottom — definition and result | the instructions | the bytes they wrote | hovering an instruction lights its output region; hovering a region lights the instruction, and for a dispatch its child-template row too |

**Highlighting is a set of requests, not a pile of toggles** (2026-08-28, found from
the owner: "the parent apply-templates row does not highlight the output"). It did — and then
stopped, because several surfaces can point at overlapping things at once and each one was
switching the class on and off for itself. Hovering an apply card lights everything it
dispatched; moving the pointer onto a dispatch row *inside* that card and off again then
switched off that template's share, since the row's release knew nothing about the card
still asking for it. The card looked broken while the thing that broke it was a child of
the card. Each source now registers a named request for a set of selectors and one applier
recomputes the union, so a release only darkens what nothing else wants lit. It is the
same shape of fix as the owner key (§5.4): one place computes the answer, rather than
several places each keeping their own and drifting.

Both rows link **in both directions** — which the design had been claiming since the body
cards were first coloured and only half doing: the card→output and variable→span
directions were wired, and neither return path was (fixed 2026-08-28). A claim of this
kind is cheap to write and easy not to notice missing, since each pane looks alive from
the side that works; the mockups now assert all four directions rather than describing
them.

**Hover in the byte panes is delegated to the pane, and a line gap holds** (2026-08-28,
the owner: "multi-line text flickers on hover because you often move the mouse across lines and
there are gaps between lines"). An inline span that wraps is several line fragments, and
the leading between them belongs to no element: pointing at a three-line run and moving
down it fires leave and enter at every crossing, so the highlight blinks once per line —
worst on exactly the long runs worth following. A transition softens that and cannot fix
it, because the state really is being lost. So neither pane asks its spans to report
enter and leave; each asks one question of the pointer's position — *which spans is it
inside now?* — and reads the gap's answer of "none" as **hold what you had** rather than
"clear". The highlight changes only when the pointer reaches other spans, and clears when
it leaves the pane. No timers, no thresholds, and nesting survives because the whole
ancestor chain lights, which is what `:hover` was doing for free. Consequently nothing in
these two panes styles on `:hover` at all: `.hot` is the only state, set from the pointer
or from the pane opposite, which is the same unification the outline weights got. (The
block surfaces — cards, rows, crumb segments — keep `:hover`, since a block box has no
gaps to fall through.)

**And the highlight looks the same from either end.** Pointing at a span yourself and
having something else point at it are the same state, so they are one CSS rule rather
than two that drifted — the outline had been appearing only when the variables pane
pointed at a capture, and the output pane wore a thinner outline for its own hover than
for the body card's (2026-08-28). Everything that lights up now **fades**, over the same
150ms: an instant highlight flickers as the pointer crosses nested spans, which was
already known for the content renderer's fills and had never been applied to the outlines
or to the surfaces on the receiving end — cards, dispatch rows, variable rows, crumb
segments. The implementation detail that makes it cheap: an outline never affects layout,
so each of these carries a permanently declared *transparent* outline or background and
only changes its colour. Nothing moves, and there is something for the transition to
animate.

Two things fall out of stating it that way. Nothing highlights diagonally any more — the
last diagonal was the capture row, which is why it moved (§5.2). And the two palettes have
one meaning each: the rotating **`--cap-N` hues are scoped to a row** — "which capture"
above, "which instruction" below, never read across the divide — while a **template
colour is global identity** and means the same template wherever it appears, which is why
a dispatched output region can safely wear one (§5.4). The rule is the fix, not a third
palette.

*Superseded by §5.13.7 (ruled 2026-11-17): hues are generated at a 43° step by one function, not
taken from a ring of twelve.*

**The ring is twelve hues, not four** (2026-08-28). Four was enough for the first
prototype's two-capture templates and failed on the first real config: `combined_log`
declares ten, and rows five onward were asking for a var that does not exist, which paints
white — a swatch that says nothing, next to nine that do. The twelve are material 300s
from the GWT UI's own `material_design_colors.css` (200s where a 300 would collide with a
template or category colour), ordered so neighbours in the ring are far apart in hue, and
one function issues every one of them — capture rows and their spans, body cards, the
workbench's groups and steps — so the ring's size is one number in one place and nothing
can index past its end. Wrapping is honest when a config finally needs it: a repeat twelve
apart reads as "another capture", not "the same one".

The data still sits on top and the definition below it (§5.6) for the the prototype redesign's
own founding reason: the data is the primary object; the author watches the frame's
values constantly and edits the definition occasionally. What changed is the *column*
each thing sits in, and the rule now is adjacency to whatever it is a statement about:

- **Output moved from top-right to bottom-right, beside the body that writes it.** Once
  output is coloured and highlighted per body card (§5.4), the body and its output are
  one thought, and they were sitting in opposite corners — hovering a card meant tracking
  a highlight diagonally across the window. Now the highlight appears a few centimetres
  from the card that caused it. (the owner, 2026-08-27: "it is formed from the instructions and
  highlights when instructions are highlighted".)
- **The variables take the vacated top-right**, beside the content they are drawn from.
  They had been stacked under the content renderer, squeezing the one view here that
  genuinely wants vertical room, in exchange for no relationship at all. The pane reads
  innermost-out, like a debugger's Variables pane: **this match** (the content value, then
  the frame's own captures) → **child stores** (what its children bound, seen as sequences
  after their apply) → **outer scope** (bound by an ancestor, readable here) → **params**.
  One list, one answer to "what can an instruction here read?" — and demonstrably the
  right list, because it is the same union `scopeNames()` has always fed the `value-of`
  picker. Before this the pane showed two thirds of it while the picker beside it knew all
  of it.
- **Both byte panes lost their headings and their insets.** "Output vars → wrote →
  output" was two levels of label distinguishing the output from the other things in that
  pane, and since captures left (§5.2) there are no other things. The content pane reached
  the same state from the other direction when the content row moved into the variables
  pane, and on 2026-08-28 it was built the same way — no title, no inset box, no border
  but the splitters that bound it. Each holds exactly one value, so the pane *is* the box,
  and the two read as one kind of thing on opposite corners: the value coming in,
  top-left; the value going out, bottom-right. All four workspace panes share the page
  background — giving the two byte panes a different one made the workspace a
  checkerboard, alternating shades saying something the splitters already say, and
  competing with the one thing here that *is* coloured by meaning: the text. Only the
  navigation panel differs, as it does everywhere in Stroom.

The two vertical splitters share a single ratio, so the quadrant divide is one straight
line and either handle moves all of it.

Rows are debugger-style: colour swatch (capture hue), name, **type badge** (`string`,
`number`, `instant`, `bytes[n]`, `seq[n]`), value preview; expandable where the value
warrants it (content and text values into the content renderer, sequences into their
entries).

A capture row carries hue, name, binding source (`← $1`), type and live value in one
line, so nothing about the variable is split across places — except its **name**, which is
edited in the pattern workbench, on the group it names (2026-08-28). That is the one place
where a name and its group cannot disagree, and it keeps the variables pane a statement
about *this frame* rather than a second editor for the template.

The cost is real and worth naming: a template with **no matches** now shows its declared
captures nowhere but the workbench, since the variables pane is frame-scoped and there is
no frame. That is one click from the match chip, on the surface that names them — and the
alternative, keeping declaration rows in the template panel as well, is the two-locations
problem that started this.

Hovering a row in **this match** lights its span in the content pane beside it and dims
the rest — the the prototype hover-link, now frame-scoped and one pane away. An **outer scope**
row has usually nothing to light, since an ancestor's span generally falls outside this
frame's content (`combined_log`'s `$time` is nowhere inside a route frame's URL slice), so
it lights the **breadcrumb crumb of the frame that bound it** instead, and clicking steps
there — where the span is visible. A row that cannot show you where a value came from can
at least say where it lives.

### 5.6 The template strip and the pattern workbench

*Amended, as marked at the paragraphs below: the workbench's layout, tabs, step builder and library
by design 44 §1, §3, §4 and §5p; the guard by design 51 M3; the dialogs and the cards' keyboard
moves by design 47 §3 B, D and E.*

**The strip's header is its pane title** (2026-08-28, the owner). The row that used to sit above
it — swatch, name, mode, dispatched-from, and the whole-input stepper at its right — was
mostly restating what the breadcrumb and the highlighted nav row already say. Mostly: a
template with **no matches** appears nowhere in the crumb, which shows the *cursor's*
ancestry, so this line is the only thing that names it, says where it could be dispatched
from, and how many positions it was tried at. That survives, folded into the title:
`TEMPLATE — ● kv-pair · mode fields · dispatched from record (body pos 3)`, with the
swatch and name still opening the edit dialog. One row saved, and the strip now opens on
`match`, where the eye goes anyway.

**The whole-input stepper moved to the breadcrumb row** (§5.3). It answers "which match am
I on", which is the crumb's question, not the definition's — every other thing in the strip
answers "what is this template". It sits at the far end of that row, past the ancestry, and
is **labelled with the template it steps through**: `matches of kv-pair ◀ 6/12 ▶`. The
label is load-bearing rather than decorative, because the crumb's own per-segment arrows
step *within a parent* while these step *across the whole input* — Q5's two scopes, now
adjacent, and two identical-looking arrow pairs would have made the ambiguity worse rather
than better.

The frame answers "what happened"; the template strip holds "what it is". It sits full
width **beneath** the variable panes and **owns 50% of the vertical split by default**,
with the boundary a draggable `ThinSplitLayoutPanel`-style splitter (Stroom's own idiom
and its `--splitter__*` theme variables; double-click resets). Built as GWT actually
builds it: the visible seam is a **single pixel**, and the drag target is an invisible
**5px band absolutely positioned with a negative margin** so it centres over the line
and overlaps the neighbouring panels — hairline visuals, hittable target. Panel
boundaries throughout are thin splitters or single lines, never dead gaps — the
template-list edge and the input/output vars divide drag the same way. The strip's title bar carries the
frame identity: template name, mode, where it is dispatched from (the mode-graph
strip), and the whole-input stepper (`match 6 of 12 · whole input ◀ ▶`). Two parts:

- **Match summary** — the match expression as a read-only summary chip (type + pattern
  text, flags), followed by guard and limits summaries; the chip and the summaries all
  click through to the **pattern workbench** — not a dialog, and (revised 2026-08-26)
  **not full-screen either**: it occupies the same grid cells as the crumb/vars/strip
  region, but the template-and-pattern nav panel and its toolbar stay in place beside
  it. First-class treatment (the room for regex101-grade detail) and leaving the nav
  reachable turned out not to be in tension — the workbench only ever needed the space
  to the right of the nav column, not the nav column itself. This makes the workbench's
  own opening an instance of the navigation this document keeps coming back to:
  clicking a different template's match chip, or a different library pattern's row,
  retargets the open workbench in place — you are never forced to close it just to look
  at something else.

  There is also **no Apply/Cancel** (revised 2026-08-26, prompted by the same
  question): every field commits when you leave it — pattern text and group names on
  blur, step edits on blur or on the action that made them, guard and limits exactly as
  they already did — the same live-editing convention as the rest of this editor, not
  a special case for pattern authoring. This only became the right call *because* the
  workbench stopped being modal: once browsing to another template while the workbench
  is still open is possible, an "unsaved draft" that Cancel could discard is actively
  dangerous — the honest fix is for there to be nothing to discard. Retargeting the
  workbench to a new subject flushes the outgoing one first, and closing (the title
  bar's ✕, or Escape) is a final flush, not a decision between two outcomes — matching
  the owner's observation that pattern editing is, in this respect, no different from editing
  a template inline. The one thing this defers rather than answers is regret: there is
  no per-field Cancel here the way body-card edits have (§5.6's body editor), so a
  genuine mistake needs a **global undo** to be recoverable — which this design did
  not have (the prototype did; see Q10) until design 49, built 2026-11-24.

  *Superseded by design 44 §5p (ruled and built 2026-11-20): what is written is on the left, the
  match kind and its form with the conditions and limits folding under them, and the data on the
  right, the sample and each match's detail.*
  Its layout is regex101's, adapted: the editable **sample** on the left (seeded from
  the current frame's content, freely editable to experiment) with the live match
  display beneath it; the **matcher** on the right; **match details and explanation**
  below, full width. The sample belongs to the workbench, not to any one tab: the text
  to be consumed is present whichever consumption mechanism is active, and regex,
  delimiter and step sequences each show their matches against the same text, so
  switching mechanism never loses the experiment.

  The regex matcher renders the pattern twice: the editable text, and beneath it a
  **pattern map** — the same pattern with each capture group's span coloured in its
  capture hue. **Clicking a group in the map isolates that group's spans inside the
  sample's matches**, regex101's inner/outer colouring: matches render as outlined
  outer spans with nested group spans inside, and a selected group stays saturated
  while the others fade. The details band shows a per-match table (offsets, group
  values in their hues) and a part-by-part **explanation** of the pattern — group
  entries there click through to the sample the same way. Explanations and pattern
  facts come from the engine (`PatternInfo`, `explain()`/`ambiguities()`) — the owning
  parser publishes them; the UI never derives them itself. Validation is live, the
  error shown as you type. The **Groups panel is the capture-declaration editor**: one
  editable row per group (`$1 → name`), appearing and disappearing as the pattern is
  typed, seeded from `(?<name>…)` syntax where present. Since 2026-08-28 this is the
  **only** place a capture is renamed: the variables pane shows the name beside the value
  it took at this frame, and the group panel edits it beside the group it comes out of —
  one editor, on the surface where a name and its group cannot disagree. The step builder
  gets
  the symmetric treatment: its details rows show each step's kind, consumption count
  and semantics, and **clicking a step isolates its consumed spans** in the sample.

  *Superseded by design 51 M3, §6.3 and §11.4 steps 4a and 4e (built 2026-12-14): there is no
  guard and no `mode → guard → match → limits` order. A template's tests are `conditions` in its
  match, decided after the pattern (before it only where they read no group or field), a failed
  test being no match; `onGuard` and the live verdict are gone. The limits stand.*
  **Guard and limits edit here too**, beneath the mechanism tabs — and like the sample
  they belong to the workbench, not to any tab, because they are mechanism-independent:
  the engine's dispatch order is mode → guard → match → limits whatever the match kind.
  The guard is a condition builder (clause rows: variable · operator · value, joined),
  and because the workbench always has a current frame it shows a **live verdict** —
  "✓ guard passes at the current frame", evaluated against that frame's in-scope vars —
  so guard authoring gets the same data-present feedback loop as pattern authoring.
  Limits are three fields (min / max / only) with their semantics stated inline: fewer
  matches than *min* is reported, matching stops after *max*, *only* processes just the
  Nth match.

  *Superseded by design 38 (the pattern tree and the match sequence, as §10 records) and design 44
  §1 and §4 (2026-09-21 and 22): the kind is one picker, not tabs, and there is no `MatchStep` step
  builder, a tree being built as design 44 §4 and §4a have it; the kinds are those of design 51
  §6.1.*
  The workbench is per-match-type, as tabs: the regex editor, the delimiter editor, and
  the progressive/combinator **step builder** — the answer to "how do I build a
  combinator?". The builder is an ordered list of steps from the engine's `MatchStep`
  vocabulary (tag, take-until, take-while, take-bytes, read-numeric, …) where **a whole
  regex pattern is just a step kind**, as is a **library reference chosen from a
  picker** — the library stores both plain patterns and whole combinators, and reusing
  either is the same act. Containers (repeat, choice, peek) hold sub-steps; any step can
  capture, and those captures become the template's declarations exactly as regex
  groups do. So composing byte consumers — a take-while, a literal tag, a choice
  between a library pattern and a take-until — is assembling rows in one place, not
  learning a second language, and the shared sample alongside shows each step's
  consumed span as you build. The step builder needs this much space and never had a
  plausible inline home — which is half of why the workbench is its own in-place panel
  and not a popup.
- **Body** — the child structure: the output-node list as a breadcrumb card list
  (the prototype's shape — text, value-of, apply-templates, call, if/choose, transforms),
  full width. The cards are the body *editor*, not just its display: each card carries
  hover actions (reorder, delete), editing swaps the card's summary for its per-kind
  inline editor, and a contextual **"+ instruction"** popup — grouped by category
  (output, invoke, control, transform), the prototype's Add-Child popup reborn — inserts a new
  card and opens it for editing. Container nodes (`if`/`choose`) hold **card lists of
  their own**, rendered nested one level in, each branch with its own add line — since
  2026-11-18 a New row, a row like the others that opens into a new card (design 47 §3 E) —
  (revised
  2026-08-28; the prototype drilled down into containers breadcrumb-style instead, which we
  looked at and did not take — a conditional here is usually two or three instructions,
  and nesting shows the shape of the whole body at once, where drilling down hides the
  branch you are not in and costs a navigation step to see it. The choice is a rendering
  one: the model underneath is a card list either way, so it can be revisited without
  touching anything else.) Any body edit marks the trace stale until the next run.

  **The card itself is the target: click to edit, or to follow** (2026-08-27, the owner: "the
  instructions should be editable when you click them or followed if they are sub
  templates"). Reaching for a hover-revealed pen to open the thing you are already
  pointing at is a step that earns nothing. The one split is by kind, and it falls out of
  what the instruction *is*: an `apply-templates` card is a dispatch site, so clicking it
  **follows** — descending into the frame it dispatched, the same move as clicking its
  matched-child row — and only opens for editing when there is nothing to follow at this
  frame. Everything else opens its editor. (The pen survives for discoverability; the
  reorder and delete buttons stop the click from reaching the card.)

  **Each kind gets an editor shaped like the instruction it edits.** One free-text box
  per card was only ever honest for `text`, and not even there — it made you type JSON
  escapes to emit a newline, and for `choose` it offered a prose sentence where the
  instruction is a *list*. What each kind actually needs:

  | kind | editor |
  |---|---|
  | `text` | the text itself, decoded, over as many lines as it really has |
  | `value-of` | an expression, the in-scope names offered from a picker rather than remembered, and the value it produced *at this frame* shown underneath |
  | `if` | its condition — the consequent is the card list nested under it |
  | `choose` | its branches as a list — add, edit, prune, with an optional `otherwise`; each branch's instructions are the card list nested under it |
  | `apply-templates` | the mode, and the `select` expression that narrows what is dispatched |

  This makes `if` and `choose` hold their parts as **real fields** rather than a display
  string, with the card's one-line summary composed from them — which is the point, since
  a summary that is the source of truth cannot be edited as structure.

  **Editing commits live, and Escape reverts** (2026-08-28, the owner's ruling, replacing the
  ✓/✕ pair each editor used to carry). Everything else in this editor already committed
  live — the workbench, the guard and limits, the pattern — so the card editors were the
  exception, and their two glyphs were small enough to be a WCAG target-size failure into
  the bargain. What Cancel was really protecting is `choose`'s branch *list*: half-finished
  structure must not reach the model the way a half-finished string harmlessly could. So
  the card is **snapshotted when its editor opens** and Escape puts the snapshot back —
  one revert covering every kind, including the structural ones, instead of a draft for
  the kind that happened to need it. A half-added branch is as revertible as a half-typed
  condition. The footer says so in words rather than glyphs: *applies as you type · Esc
  reverts · Enter closes*.

  *2026-11-18: the editor as built does not do this.* A card opens in place again (design
  47 D) — the dialogs the editors had come to be shown in are gone — but what it holds is a
  **draft**, taken with Enter or OK and dropped with Escape, because several kinds cannot
  exist half-filled in the real model and live commit would apply at some keystrokes and not
  at others. **Ruled 2026-11-23: the draft stands**, and replaces this ruling (design 47 §5):
  Enter or OK takes it, Escape or Cancel drops it. Its OK and Cancel are Stroom's dialog
  buttons, under the fields, and not the ✓/✕ pair (design 48 §7).

  *Amended by design 47 §3 E (2026-11-18): Alt and an arrow is not a row's to take; a card is
  moved by the body's toolbar, up and down, or by its grip (design 44 §5o).*
  **Instructions move.** Each card carries a **grip** at its head — the only part of it
  that starts a drag, so dragging never fights click-to-edit or click-to-follow — and can
  be dropped onto another card (landing before it) or onto a list's "+ instruction" line
  (landing at the end, which is also how an empty branch receives its first instruction).
  Dropping into a conditional's branch is deliberately allowed: *"this should only happen
  when the status is 403"* is a move, not a retype, and paths (§5.4) already express it.
  Drag is never the only way — a pointer gesture with no keyboard equivalent locks out
  anyone who cannot make it — so the same moves are on the ↑/↓ buttons and on Alt+arrows
  while a card has focus: **Alt+↑/↓** reorders within the list, **Alt+→** moves into the
  branch of the conditional above, **Alt+←** moves out of a branch to just after the
  conditional holding it. All four run the same primitive, and each announces where the
  instruction landed.

  **The branch bodies are card lists, not strings** (2026-08-28, closing the one part of
  the editor that was still illustrative). A conditional's consequent used to be a
  free-text field holding a sentence — `"<Permitted>false</Permitted> + a Description"` —
  which is a description of instructions rather than instructions, and it hid the output
  it produced: the whole conditional was one opaque span, so hovering said "somewhere in
  here" and the swatch was a single colour for what were really two or three separate
  writes. Now each branch owns a list of ordinary cards, added from its own
  **"+ instruction"** line, edited, reordered and deleted exactly as top-level ones are —
  the same functions, addressed by path (§5.4) rather than by index. What the conditional
  card itself edits is only what it decides: `if`'s condition, `choose`'s branch
  conditions and whether there is an `otherwise`. Pruning a branch takes its instructions
  with it rather than orphaning them.

  Filling those bodies in against the fixture is what made the case for them: what had
  been one prose card in `generic_view` is a `<Permitted>` and a `<Description>` written
  separately, and `combined_log`'s `<User>` conditional is three instructions with the
  `$user` value-of in the middle — so the trace attributes each to the instruction that
  wrote it, and the `$user` span highlights on its own rather than as part of a block.
  This is also where the trace lands on the definition: every `apply-templates`
  card expands with the **matching child templates at that site for the current
  frame** — colour chip, name, match count (→ descend), or `✗ tried` / `— not tried`
  under the ordered choice; a tried-and-failed row renders in warning colour because
  that row *is* the authoring signal. **A matched row hovers like every other list in the
  editor**: it lights exactly the output its template wrote at this site, in the colour
  its chip is showing (2026-08-28) — while the card head lights the whole dispatch, the
  same two levels a conditional's head and its branch cards give. The "set of matching
  child templates to switch into" is thereby anchored to the instruction that dispatched
  them — which is also
  exactly where an author deciding "what should run here?" is looking. With no trace,
  or a zero-match template selected, the same cards show the static candidate list from
  the mode graph — the strip degrades to a plain config editor instead of going blank.

Editing and navigating are one posture here: change the pattern in the workbench,
re-run, and the same strip's annotations move.

**Considered and not taken: child templates as a sub-pane of the left panel.** A
"children of the current template" list beside the template list would show the same
information in a stable place, but it loses the one thing the apply-card anchoring
buys: a body can hold *several* apply sites in different modes (a header/fields split
is routine), and a single side list cannot say which site each child matched at. It
would also duplicate the breadcrumb's descend affordance and make the left panel
two-purpose. If practice shows the strip's annotations are too far from the data,
revisit — the information is the same trace either way.

The **template panel** (left) stays: headed by **`source` (the document) as its topmost
item** — selecting it is selecting the root frame, so the panel lists everything the
breadcrumb can reach — then the config's own structure, grouped by mode, in
dispatch order (order within a mode is dispatch priority — D34's ordered choice — so
list order *is* semantics and supports drag-reorder). Each row: colour chip, name, match
count over the whole input, attempt count when it tells a story, and a **heat bar**
(§5.8) — always present, since every run profiles.

*Amended by design 47 §3 B (2026-11-18, ruled as built 2026-11-23): nothing is made or changed in
a dialog. Add makes a template at once, named in its own title, where its settings are edited; a
mode is a row of the list with a pane of its own; the Edit Template and Modes dialogs are gone,
and the toolbar is Add, Remove, Up and Down.*

The panel is managed through a **toolbar in its header** — add / edit / remove, the
Stroom ButtonPanel-over-list idiom (decided 2026-08-26, replacing an earlier draft's
inline hover affordances and per-group "+ template" rows) — acting on the panel's
**selection**: template rows select as before, and clicking a **mode group's header
selects the mode**. The rules:

- **Add** is always enabled and opens a dialog with a Template/Mode choice. A template
  is created with its **name, swatch colour and mode** set up front (defaulting into
  the selected mode, at the end of its ordered choice, since position is priority);
  the mode field offers the existing modes plus a **"Modes…"** button into the mode
  editor. A mode is created by name.
- **Edit** enables when a template or mode is selected: for a template, the **same
  name / colour / mode fields as Add**, reused rather than duplicated (decided
  2026-08-26 — mode has exactly one home whether you're creating or editing); for a
  mode, the mode editor. The strip title's name and chip click through to the Edit
  dialog too, but the strip itself no longer offers a mode picker — it shows the
  template's mode as plain text, since editing it lives in one place. Name and colour
  changes are presentation and never mark the run stale; a **changed mode is a real
  dispatch edit** (it moves the template between ordered choices) and does.
- **Remove** enables for a selected template, or a selected mode that is *empty*; it
  always confirms first, and for a template the dialog states the consequence — its
  frames and their descendants leave the trace display, and the run goes stale.
- The **mode editor** dialog is the one place modes are added, renamed and removed:
  renaming updates the mode's templates and every `apply-templates` site referencing
  it; removal is empty-modes-only, with a warning when apply sites still reference the
  mode (those sites become choices with no candidates). The root group is structural,
  not a named mode, and is protected throughout.

Colour is editor presentation, not engine config: auto-assigned stably from the
palette, user-overridable, with overrides stored as editor metadata in the
`ShapeshifterDoc` — which holds the project model and this metadata and nothing else
(Q2) — never in the engine `Project` or the compiled graph. Zero-match templates render
dimmed, not hidden — finding them is half the point. The panel header for the selected
template shows the mode-graph strip
("dispatched from: `record` (body pos 2)") — the static complement to breadcrumb
ancestry, and the answer when there are no matches to navigate.

*Superseded by design 44 §3a and §3b (2026-09-21): the library is `Project.patterns`, named
pattern trees that a `ref` names; there is no `CombinatorPattern`, no `Named` match on a library
entry and no steps tab. Selecting a part still opens the workbench on it. This paragraph and the
next are the earlier library.*

Below the templates, the **pattern library** lists the config's named
`CombinatorPattern`s — plain patterns and whole step sequences alike (the prototype's
PatternLibrary carried forward; DocRef-based libraries in Stroom per D11) — these are
what `Named` match expressions and the workbench's library-reference steps choose
from. **Selecting a library row opens the pattern workbench directly** (decided
2026-08-26): a bare pattern has no frame, no body, no dispatch — nothing else in the
editor has anything to show for it — so, unlike a template row, there is no
intermediate "selected but not yet editing" state to land in. This is also the
answer to a question the earlier draft left implicit: **the workbench always follows
a navigation** — for a template that navigation is selecting its row (or a frame of
it) and then choosing to look at its match via the strip's chip; for a library entry
the navigation and the "look at its match" step collapse into one click, because
there was never a second thing to look at first.

The workbench itself is subject-agnostic — it edits *a match expression*, and a
template's match and a library entry's definition are the same kind of thing wearing
different context. A plain pattern is edited on the regex tab, a stored combinator on
the steps tab, and **the inactive tab is disabled** rather than offered and ignored
(a library entry's kind is fixed at creation, unlike a template, which can freely
switch mechanism). Guard and limits are hidden entirely for a library subject — they
are dispatch controls on a template's match stage, and a bare pattern has no
dispatch. Applying a combinator edit **recompiles its `impl`** from the edited step
sequence, so `named(this-entry)` resolution elsewhere in the config can never drift
from what the steps actually do; applying any library edit marks the whole run stale,
since any template referencing it via a named step or match may now behave
differently — a wider blast radius than a single template's own edit, and the UI
treats it that way rather than pretending the edit was local.

### 5.7 Empty states are the front door

Because nothing works without data, the empty states are designed, not accidental:

- **No data yet**: the root frame's content variable is empty, every count reads `—`, and
  what the screen offers is the way to get data — pick a stream, or step a record through
  the pipeline. **Data is never the document's** (Q2, ruled 2026-08-28; amended 2026-09-23 by
  design 44 §5j and §5q — the *reference* to a stream is the document's and is stripped on
  export; sample text the author pasted is the document's and travels with it, because literal
  bytes mean the same everywhere while a stream id does not. What is still never the document's
  is the data a run reads from a stream): it arrives from
  the stepping pipeline or from ordinary processing, so the doc persists the project model
  and nothing else. That deletes a whole class of problem the earlier draft carried — a
  size cap, a "grab from stream" action, samples going stale against a feed that moved on,
  and an exported config quietly carrying production data with it — at the cost of the
  editor never being usable entirely on its own, which is the honest shape of a tool whose
  subject is data-driven execution.
- **Data, not yet run**: it runs on its own. Auto-run on edit, debounced (Q6, ruled
  2026-08-28: always, with no size threshold flipping to manual — one rule the user can
  hold in their head, and the frames-are-cheap assumption is testable later against real
  configs rather than guessed at now). `Ctrl+Enter` still forces a run, matching
  stepping's refresh.
- **Ran, template matched nothing**: selecting it shows the mode-graph strip ("nothing
  applies into mode `values`" vs "tried 212 times — nearest failed attempts here, here,
  here"), which is G3 earning its keep.
- **Ran, nothing in scope at the cursor**: the variables pane says so **once, for the pane,
  rather than once a frame** (ruled 2026-11-17). Each section already carries its own line —
  "this pattern bound nothing", "the document binds nothing" — and that line is right when a
  section beside it has rows, because it is then a fact about one scope among several. When no
  frame on the path bound anything the lines stack, and two levels of nothing in a column read
  as a pane that has failed rather than as a frame that genuinely binds nothing. So where every
  section is empty the pane drops the sections and says "No name is in scope at the selected
  match." in the line it already keeps for having nothing to show — the same line it shows
  before a run. The sections come back whole the moment any frame on the path binds one, so
  this fires only in the case that misreads. The general form is §5.12.1's, applied to prose
  instead of to a channel: one thing to say, said once.

### 5.8 Messages, and profiling that is always on

Messages (`Severity` INFO→FATAL, collected not thrown) get the Stroom treatment: a log
pane, and — where a message carries a position — marks inside the owning frame's content
renderer and a severity tint on the owning template's row, mirroring how stepping colours
its pipeline tree.

**Profiling has no mode: every editor run profiles** (proposed 2026-08-26). The the prototype UI
had a separate Profile button because its profiling was a second run against a separate
timing endpoint. Our seam has no such shape: the preview already runs with a recording
`Instrument`, and `startTiming()`/`stopTiming()` ride the same run at one clock-read
pair per attempt — one run yields trace *and* timing, so a profiling mode would be a
distinction with no cost behind it. Production is untouched (`Instrument.NONE` returns
zero and the clock is never read), keeping this inside D35's decoration rule: the
editor simply always opts in. Run is the only action; timing is always in the trace and
always on screen.

Display, in three altitudes:

- **Template panel heat bars** — every row carries a thin bar whose **length is that
  template's share of total run time** and whose **colour is its per-attempt cost**
  (green/amber/red). Two metrics, one glyph — and their composition is the diagnostic:
  a zero-match template with a long red bar reads "matched nothing, consumed half the
  run", which is the Instrument javadoc's own reason for timing failed attempts ("a
  template that never matches but is tried at every position is exactly the thing worth
  finding").
- **The opened template's strip** — a profile line with the full numbers: attempts,
  matched (hit rate), µs per attempt, total time, share of run. At the `source` frame
  the same line shows the whole run's totals.
- **Per-frame cost** — attempt timing is per match, so a frame can show what *this*
  match cost; tooltip-level detail, not a pane.

One honest caveat, stated in the UI as in this document: single-run timing under
instrumentation is a **diagnostic, not a benchmark** — JIT warmup and recorder overhead
make absolute numbers jittery, so the display leads with shares, ratios and heat, and
keeps absolutes as detail. Performance claims stay with the JMH gates; the editor
profiler exists to answer "which template, and why", not "how fast".

### 5.9 Accessibility, and the two things it changed

Reviewed 2026-08-28, at the owner's prompt. The design is dense, hover-driven and carries
meaning in colour, so this is not a coat of paint at the end — two findings changed the
design itself, and the rest is scaffolding the mockups now carry so the GWT build inherits
it rather than retrofits it.

**Colour used as text must clear AA, and that is now checked.** Measuring rather than
asserting turned up a regression I had introduced myself: colouring dispatched output by
the child template (§5.4) promoted template identity colours from 10px swatches and 1px
underlines to 13px body text, and four of the nine failed 4.5:1 against the page
background — `delete_draft` at 3.87, `auth_login` 4.06, `update_profile` 4.08,
`generic_view` 4.47 — along with `--cap-8` at 4.45 and three of the ten swatches the
add-template dialog *offers*, which a user could apply to any template. All are lifted to
clear 4.5 with headroom, keeping their hue so identity is unchanged, and the mockup suite
now fails if any colour the editor puts on text drops below AA. The palette being
user-editable is exactly why the rule belongs in a check rather than in a memory.

*Amended by design 58 (K2, 2026-12-21): as built, the check is the workbench stories' axe pass,
which runs over every story, with `ColoursTest` for the lightness the editor generates; the
mockup suite is not what checks it. The swatches offered but not applied are not covered.*

**Focus mirrors hover, and that is the whole keyboard story.** Every link here is anchored
on a *list* — body cards, dispatch rows, variable rows — and lights something in the pane
opposite. So focusing one fires precisely what hovering it fires: tab to a body card and
its output region lights; arrow to a capture row and its span lights; focus an outer-scope
variable and the crumb segment that bound it lights, with Enter to step there. The
alternative — making three hundred output regions tabbable — would have been a worse
experience than the one it was trying to provide. A keyboard user never focuses a text
span, because the lists are the interface and the panes are their reflection.

The rest, briefly:

- **Hover-only affordances answer to focus too**: card actions and the crumb's step arrows
  reveal on `:focus-within`, not just `:hover`. An affordance only a mouse can reach is not
  an affordance for everyone.
- **Hit targets** are at least 24px (WCAG 2.5.8). The ✓/✕ pair that prompted this were
  about 14×16, and are gone: a card has a dialog's OK and Cancel.
- **The two unheaded panes are named.** Dropping the Content and Output titles was a real
  cost, and `aria-label` is how it is paid: the pane still has a name, it is just not
  drawn.
- **State changes are spoken.** A trace going stale is a button turning amber, which is
  silent; a polite live region says it once, deduplicated so a keystroke-by-keystroke edit
  does not chatter.
  *Built 2026-12-21 (design 58 Q7): the crumb's state is a polite, atomic status, never hidden,
  only emptied, and written only when its words change.*
- **Motion is optional.** The 150ms fades exist to stop flicker, and to anyone who has
  asked for reduced motion they are motion — `prefers-reduced-motion` turns them off. The
  flicker they were softening is separately fixed by delegated hover (§5.5), so nothing is
  lost by removing them.
  *Built 2026-12-21 (design 58 Q7): the marks' and the crumb's fades take their length from
  `--fade__duration`, which `layout.css` sets to nothing under `prefers-reduced-motion`.*
- **Structure**: the crumb is a `navigation` landmark with `aria-current` on the frame you
  are in; cards, dispatch rows and variable rows carry labels that say what they are and
  what value they hold, not just what they look like.

Still open, and worth naming rather than leaving implied: a screen-reader user gets the
*lists* but not the shape of the content pane — a nested match is a labelled span, not a
structure they can walk. If that matters in practice, the answer is probably a textual
outline of the frame tree rather than making the renderer itself navigable.

### 5.10 Superseded: the privileged source pane

The first draft of this section had a global "Data" pane over the raw input and a global
"Output" pane, with a "content lens" that swapped the data pane's text whenever the
cursor descended into variable-derived content. That framing failed on its own evidence:
the lens existed *because* there is no single input — only values — and `UNLOCATABLE` in
the Instrument was the engine saying so all along. The frame/variable model (agreed
2026-08-25) deletes the problem instead of patching it: content is a variable, every
frame has one, and the byte-level survey view survives as the renderer for such a
variable (§5.4) rather than as a privileged pane. Kept here because the failure mode —
reintroducing a global source pane "for convenience" — will recur and should be
recognised when it does.

### 5.11 The content pane's channels, separated by what they are for

*Restated 2026-11-13, ruled 2026-11-16 in seven parts (§5.11.6). The owner's restatement,
after a run of changes that each answered the change before it rather than the question
underneath.*

The pane's marks have been cut and re-cut: four permanent channels reduced to one (Q15,
built as Q17), then depth added back onto the tint as weight (Q18), then depth moved off
weight onto the rule's texture when weight turned out to cost contrast, then the rule
restricted to one per character with three tiers when two textures on one baseline turned
out not to read as two. Every step was a correct answer. The sequence still produced a
pane whose two marks were both trying to say *where in the hierarchy this came from*, and
competing to say it.

The restatement below fixes that by asking what each channel is *for* first. Depth stops
being a thing either channel draws, which is what makes the question go away rather than
move.

**Colour says "this is a capture". The underline says "this one is yours."** Those are
different questions, they belong to different channels, and neither of them is "how deep".

*Generalised 2026-11-17: those turned out not to be the content pane's questions. The
principles are now stated once, pane-independently, as §5.12, and applied to the output pane
as §5.13. What stays here is the content pane's own record and the reasoning specific to
captures — including the subsections below that §5.12 has since amended.*

#### 5.11.1 Text colour — which bytes became a variable

The tint identifies **captures**, so that an IP address, a user name or a timestamp is
visibly a distinct, matched piece of text rather than a run of characters. That is its
whole job.

- **No level-based indication of any kind.** Not weight, not texture, not hue. A capture
  from below the current level is tinted exactly as one at the current level is. This
  repeals Q18 and everything built on it.
- **Depth is limited, not graded.** Tint the captures of the current level's matches, and
  of one level of matches below those — **two generations of matches, and no more**. The
  frames may nest deeper; what is capped is how many generations contribute a tint.
- The cap exists because the alternative is nonsense: an IP address bound as a capture,
  with each octet bound by a template beneath it, would be coloured as an address and then
  immediately recoloured as four numbers. The second colouring tells the reader nothing
  the first did not, and costs the first its meaning.
- **The two generations are counted from the cursor, and re-base as you walk** (ruled
  2026-11-16). At whatever frame the cursor sits on you get that frame's captures and its
  child matches', so there are always two levels of look-ahead wherever you stand. The
  accepted consequence is that a given byte can change colour as you descend; the
  alternative — counting from the document root — leaves you with no tint at all once you
  are past level two, which is precisely where the detail being inspected lives.
- **A generation is a frame that binds something the pane can draw** (settled while
  building, 2026-11-16, corrected the same day after review). A capture whose bytes are not
  a slice of its frame's content — one read from a variable, or **a key-value pair**, which
  the engine reports with no offset (`Instrument.NOT_A_SLICE`) — is a row in the variables
  pane and nothing in the text. A frame of nothing but those draws no ranges, so counting it
  as a generation would spend one on an invisible level *and* prune the frames below it from
  the tint. Key-value pairs are ordinary, not exotic, so this was a live defect rather than a
  theoretical one.
- **A generation is a frame that binds**, not a frame (settled while building, 2026-11-16,
  and the one decision here the ruling did not cover). The document frame and a `source`
  template that takes the whole input and dispatches bind nothing at all, and were they
  counted, the lines beneath them would be the second generation and the keys and values
  inside those lines the third — so the pane would show one lot of ranges where the ruling
  asks for two. The cap is on how many lots of ranges are coloured at once, and a frame
  that shows the reader nothing should not spend one. This is the same observation that
  made the superseded `ruled()` count by containment rather than by depth; it is the part
  of that work worth keeping.
- **Below the cap a capture draws nothing at all** — no tint, no rule (ruled 2026-11-16).
  Where such a capture is made only of whitespace it therefore carries no mark of any
  kind. That is the cap doing its job, not an oversight: an exception for whitespace would
  put marks back at unbounded depth, for a reason the reader cannot see (that the bytes
  happen to be spaces). It is invisible until you descend to it, which is what descending
  is for.

#### 5.11.2 Underline — which captures are yours, at this level

The underline marks the captures of the **current level only**. Nothing below it is
underlined, however deep the tint reaches.

- **"The current level's matches" means the current frame's own captures** — exactly the
  rows the variables pane lists (ruled 2026-11-16). Not the child matches in their
  templates' hues: that is the match underline Q17 deleted, and its colours would come
  from the templates strip rather than from the pane the underline is meant to agree with.
  The price, accepted, is that the underline says nothing about which child template will
  claim a run; that is what hovering and clicking are for.
- Its colour is **the variables pane's colour for that variable**, so a run of text and a
  row in the pane are the same colour because they are the same thing. **One colour per
  capture, and the pane owns it** (ruled 2026-11-16): the tint and the rule are the same
  hue, drawn from the pane's row, because the pane is the only place a capture's colour
  appears twice. A capture wearing one colour in the text and another in the list is the
  confusion this whole restatement exists to end.
- **The hue is allocated in order down the visible list** (ruled 2026-11-16): captures are
  numbered cumulatively over everything in scope at the cursor, innermost frame first, as
  the pane already orders them, and that running index feeds `hue()`. **A colour belongs to
  a variable, not to an occurrence of one** — a departure from the literal reading of the
  ruling, settled under review on 2026-11-16. One colour per capture *bound* means a sample
  of four hundred lines binds `$line` four hundred times and gets four hundred colours: a
  rainbow down the pane, identifying nothing, which is the opposite of what the tint is for.
  Every binding of the same variable by the same template therefore takes the same hue and
  the numbering counts distinct variables. That also keeps the generator honest — not because
  a hue would otherwise *repeat*, which needs 360 of them whatever the step, but because the
  hues crowd long before they repeat (§5.13.7, measured 2026-11-17: at twenty-four items the
  closest pair is 11° apart, and under the 47° step this paragraph used to describe, 1°).
  Counting variables rather than bindings is what keeps an ordinary sample well inside that,
  where counting four hundred bindings would not. This finally fixes
  Q18's original complaint: `hue()` was fed the capture's index *within its own frame*, so
  index 0 was the same pink at every depth, and with the tint now reaching two generations
  and the pane listing every frame on the path, two such captures sit on screen together.
  Here too a variable's colour moves as you walk, consistent with the tint's own cap.
- **On hover the underline thickens, and the variable's row in the variables pane
  highlights.** The existing `highlight` vocabulary already carries the second half.
  *Amended 2026-11-17 (§5.12.3): it no longer thickens — it brightens. Every other rule in
  the pane fades out while the pointer is on one, and a capture below the cursor's level,
  which has no rule at rest, gains one while it is pointed at. Pointing says nothing but the
  rule now; the outline this was built with is repealed, and the width step went with it.*

The two channels are therefore allowed to disagree over one run of text, and that
disagreement is the information: tinted but not underlined means *a capture, but not one
of yours* — which is exactly what a reader at a frame wants to know, and what three tiers
of rule were failing to say.

#### 5.11.3 Navigation — one level per click

*Amended by design 58 Q6 (ruled 2026-12-20, K7): the Ctrl/Cmd-click jump to the deepest match is retired, never built; a click descends one level and the keys reach the rest.*

Unchanged from §5.4 and restated for completeness: a click descends **one level at a
time** into the match under the pointer, and Ctrl/⌘-click still jumps to the deepest.

Added: the click also **moves the template selection** to the template associated with
that match, so the strip is showing the template that did the work the reader has just
stepped into, rather than staying where it was.

Already satisfied, checked 2026-11-16: `ProjectHost.setCursor` selects the cursor frame's
template (`ShapeshifterDesignController`), which §5.1 asked for and every route to the
cursor goes through. So this subsection needed no work — the only part of §5.11 still
unbuilt is the gutter in §5.11.4.

*Generalised as §5.12.4 on 2026-11-17, with the reason the pane's click is not redundant
now that selecting a template navigates: a template selection can only reach its first
match, and pointing at text is the only route to the one under the pointer.*

#### 5.11.4 Errors — a gutter, and a mode

Errors appear **in the gutter beside the text, as data stepping shows them**, rather than
on the text. This is Q19's ruling, with its implementation named.

New, and the part that matters most: **pointing at an error marker highlights the text
ranges that have errors, and temporarily hides the other highlighting.** That makes the
error view a *mode* rather than a fourth channel competing with the three above — the one
time the pane stops answering "what was captured here" and answers "what went wrong here"
instead, with the screen to itself while it does.

**The gutter is a strip down the left, beside the text** (ruled 2026-11-16). Stepping has
two marker strips and the ruling named neither: the left gutter beside the line numbers,
which is where a stepper user looks for an error flag, and the right-hand overview bar,
which is a scroll map. The content pane gets the left strip, because that is what "as data
stepping shows them" trains the eye to expect. It cannot *be* Ace's gutter — that is Ace's
own DOM (§5.11.8) — so it is Stroom's own strip built with `OverviewBar`'s technique. The
cost, accepted: an error scrolled off-screen is not shown, which is the overview bar's one
real advantage, and it can be added later without disturbing this.

**The markers are placed from measured geometry, as `OverviewBar` does** (ruled
2026-11-16). `.content-box` is `white-space: pre-wrap` with `word-break: break-all` and
has no element per line, so one logical line can occupy several visual rows and a marker
has nothing to align to. The rejected alternative was to render each line as an element:
marks cross newlines freely today — a capture may span one — so every straddling mark
would have to be split, which is a change to the heart of `Marks.render` made for the
gutter's convenience. Measuring instead leaves the mark rendering untouched, at the cost
of re-measuring on resize and on re-render.

#### 5.11.5 What this supersedes

- **Q18** in full: depth on the tint, in any form.
- The three rule tiers, the `mark--deep` / `mark--unruled` vocabulary, and the
  cutting-back of an outer capture's rule to its uncovered runs — all of it was answering
  "how deep", which neither channel now draws.
- §5.4's "descendants nested (direct children prominent, deeper levels visible but
  quieter)", which is the same idea in its original form and has now failed twice.

Kept: Q15/Q17 (a match draws no permanent mark of its own) and the four-way lighting
between pane, template row, dispatch row and output. **The hover outline was kept here and
is now repealed** (§5.12.3, 2026-11-17): it was drawn through the neighbouring line in the
output pane, it broke into one closed box per line wherever a mark wrapped, and it was being
drawn by two mechanisms at once — of which CSS `:hover`, the one the delegated handler had
been written to replace, also outlined every ancestor of what the pointer was on.

**Built 2026-11-16**, in the vocabulary the ruling implies rather than the one it replaced:
`CaptureHues` allocates a colour per capture over everything in scope and both panes read
it; `Mark.isRuled()` is the one bit the rule needs, where `Mark.getNesting()` was a level;
`mark--ruled` is the one class, where `mark--deep` and `mark--unruled` were tiers; and
`ContentPaneController.place(...)` walks the cap, where `ruled(...)` worked nesting out from
the ranges and cut marks into segments. `Colours.hue(int)` moved off `RegexController` so
that the allocation is reachable from a plain JUnit test — a controller's static initialiser
calls `GWT.create`, which such a test cannot. Covered by `CaptureHuesTest` and by the
`InputPaneTintAlone` and `InputPaneRuleAlone` stories, which show the pane with no editor
around it at a cursor that binds nothing and at one that does. Reviewed the same day, which
corrected the generation count and the colour's key and raised the three questions §5.11.7
settles.

Not built, and named in §5.11.4: the error gutter. Its ruling settles how markers are
placed, not that they exist yet.

#### 5.11.6 Rulings, 2026-11-16

The seven questions §5.11 left open, settled in one pass. Each is written into the
subsection it governs; collected here so the shape of the decision is readable in one
place.

1. **The underline marks the current frame's own captures**, not its child matches
   (§5.11.2).
2. **One colour per capture, sourced from the variables pane**, used for the tint and the
   rule alike (§5.11.2).
3. **Hues are allocated in order down the visible list**, numbered cumulatively over
   everything in scope at the cursor, innermost frame first — which is what finally fixes
   the per-frame index collision Q18 complained about (§5.11.2).
4. **The two tint generations are counted from the cursor** and re-base as you walk, so a
   byte may change colour as you descend (§5.11.1).
5. **Below the cap a capture draws nothing**, whitespace-only ones included (§5.11.1).
6. **Error markers are placed from measured geometry**, as `OverviewBar` does, rather than
   by giving the pane an element per line (§5.11.4, §5.11.8).
7. **The superseded implementation is not reverted separately**; the three rule tiers, the
   `mark--deep` / `mark--unruled` vocabulary and `ruled()`'s segmentation come out as part
   of building §5.11, so there is one pass through the files rather than two. The
   `PaneOnlyHost` story harness, the nested trace fixture and the contrast measurements all
   survive the change of direction.

#### 5.11.7 Settled after the build, 2026-11-16

Four things the ruling did not reach, found by reviewing the built code and the screenshots
of it, and ruled the same day.

1. **A whitespace-only capture inside the cap but not at the cursor's level carries no mark
   at rest, and that is accepted.** `color` paints nothing on a run of spaces and the rule is
   now the current level's alone, so such a capture is unmarked until it is pointed at —
   whereupon it still shows its title, and under §5.12.3 it gains a rule in its hue — which
   is the one mark that works on a run of spaces, and why the rule's contrast was measured at
   75% to begin with. (As first built it outlined instead, `.mark--capture:hover` being
   already wired; the outline is repealed.) Unannounced rather than unreachable,
   which is what makes it acceptable. The reasoning against a whitespace exception below the
   cap (§5.11.6 item 5) half-applies here: a mark at this depth would be bounded, so it would
   not put marks back at unbounded depth, but it would still appear for a reason the reader
   cannot see from the screen. The rejected alternatives were a mark for a blank unruled
   capture, and a wash on every unruled capture — the latter being a fourth permanent channel
   of the kind Q15/Q17 spent two rounds removing.
2. **The pattern workbench and the panes colour a capture differently, and they are allowed
   to.** §5.11.2 reasoned that the variables pane should own the colour because it is "the one
   with a second place to appear"; that was wrong — a capture appears in a third place, where
   the chip, the group row and the pattern map all colour by the group's number within its
   pattern. So `$key` can be one colour beside its pattern and another in the content pane.
   They are accepted as two vocabularies rather than reconciled, because the workbench is
   editing a pattern with **no run behind it**: there, a group's number *is* its identity, and
   the colours relate a span in the pattern to a row beneath it — a closed world. The panes
   are reading a trace, where a variable's identity is the fact and the number is an artefact
   of the walk. The only thing that would genuinely reconcile all three is deriving the hue
   from `templateId + name` with no trace and no order, which is the name-hashing already
   ruled against (§5.11.6 item 3).
   *Superseded by design 44 §5p, "One rule for marks, in both places" (ruled 2026-11-20): a group
   bound to a variable takes that variable's colour (`GroupHues`).*
3. **An outer capture's tint showing only where its children leave gaps is accepted** (ruled
   2026-11-16, from the screenshots). Where `$line` encloses `$key` and `$value`, the line's
   colour survives only on the `=` and the space between pairs, so the outermost capture
   reads at a glance as "the punctuation is marked". It stays, because those characters
   genuinely are in that capture and in no other, and one colour per character with the
   innermost winning is what makes nesting legible at all. The connection is made in the
   variables pane, which shows `$line` in the same colour, and by pointing at the run, which
   reveals its full extent. The alternatives were to suppress an outer tint its children
   cover — which would put a capture in reach that draws nothing, the blind spot accepted
   only below the cap — and to give containment a channel of its own, which is what §5.11
   exists to avoid.
4. **A mark carries no severity flag at all.** The content pane went on emitting
   `severity-flag--{warning,error,fatal}` on its match marks for two rounds after the rules
   behind them were deleted with the border they shared (2026-11-12), so a run carrying an
   error was pixel-identical to a clean one while the markup said otherwise. The emission is
   gone, and with it `Mark`'s `flag` field, since nothing else wrote one: markup that styles
   nothing reads as a channel that exists. `Mark.flagOf(int)` stays, because a template's row
   still carries a flag and still paints by it. The gutter will key markers by line rather
   than by mark, so if a per-mark severity is ever wanted again it comes back deliberately.

#### 5.11.8 The stepper's gutter: what ports, and what does not

Checked 2026-11-13. Stepping has *two* marker strips and they are not the same kind of
thing.

- The **left gutter**, beside the line numbers, is **purely Ace**. The only route to it is
  `editor.getSession().setAnnotations(...)` (`AceEditor.setAnnotations`), the DOM nodes are
  made by Ace's own gutter layer, and even the hover tooltip is Ace's (`GutterTooltip` in
  `ace.js`). Stroom contributes a class name and an icon and nothing else, deliberately, so
  that `ace.js` needs no patching. None of it is available to a pane Stroom renders itself.
  `CodeEditorController.setIndicators` also force-enables line numbers, because Ace's
  gutter only exists when the gutter is on.
- The **right-hand overview bar** *is* Stroom's own: `OverviewBar` emits one
  absolutely-positioned `div` per marked line with its own hover popup and click-to-go.
  That pattern ports, and §5.11.4's ruling takes it. It is currently coupled to
  `AceEditorPane` for line count, goto and scrollbar geometry, so reuse means either an
  interface over those three or copying the marker layout.

Reusable as-is, with no Ace dependency at all: `Indicators`, `IndicatorLines`, `Indicator`,
`StoredError`, `Severity`, `ErrorType`, and the severity colour tokens
(`--code-editor__background-color--{info,warning,error,fatal}`) with the
`code-editor__marker--{info,warning,error,fatal}` classes. The content-pane gutter speaks
that vocabulary rather than inventing a second one, which is also what Q19 asked for.

(Noted while reading: `Indicator.addAll` builds a fresh `messages` set and never puts it
back into `errorMap`, so copying an `Indicator` whose severity key is absent drops the
entries. Nothing on the stepping path calls it — `IndicatorLines` builds through `add` —
so this is a latent bug, not a live one, but anything leaning on these classes should know.)

### 5.12 What a pane's marks mean, in general

*Ruled 2026-11-17. §5.11 settled the content pane by asking what each channel was **for**
before asking what it should look like. The same questions were then put to the output
pane and came back with the same answers — which is the sign that they were never the
content pane's questions. They are collected here as law for any pane that marks text, so
that the next pane applies them rather than re-deriving them. The re-derivation is exactly
how §5.11 accumulated four superseded attempts.*

A pane that marks text has **two permanent channels and one transient one**: the text's own
colour, a rule under it, and whatever the pointer is doing. Six principles govern them.

#### 5.12.1 One channel, one question — and depth is not one of the questions

Each permanent channel answers exactly one question, and the two questions are fixed.

- **Colour says what kind of thing this is.** In the content pane, "these bytes became a
  variable"; in the output pane, "a card wrote these bytes". It is an identity channel.
- **The rule says whose it is.** "This one belongs to the level you are standing on." One
  bit, not a scale.

**Nothing draws depth.** Not weight, not texture, not hue, not opacity. §5.11 reached this
after three attempts to draw it — opacity in three steps, texture in two, then three tiers
of rule — each a correct answer to the attempt before it, and none able to say "how deep"
without taking an identity channel's meaning with it. Dropping the question makes it go
away rather than move.

The two channels are allowed to disagree over one run of text, and **the disagreement is
the information**: marked but not ruled means *one of these, but not one of yours*.

#### 5.12.2 Reach is capped, not graded

A pane marks **two generations from the cursor** — the cursor's own, and one level below —
and nothing beyond. The cap re-bases as the cursor walks, so there are always two levels of
look-ahead wherever the reader stands.

A **generation is a frame that produces something the pane can draw**, not a frame. A frame
that draws nothing shows the reader nothing and must not spend one of the two, because
spending it also prunes the frames below it. What counts as drawable is the pane's own
business: for the content pane, a capture whose bytes are a slice of the frame's content
(`Instrument.NOT_A_SLICE` excludes the rest); for the output pane, an instruction that wrote
characters rather than events.

The accepted consequence, in both panes: a byte can change colour as the reader descends.
The alternative — counting from the document root — leaves the reader with no marks at all
past level two, which is precisely where the detail being inspected lives.

#### 5.12.3 One highlight mechanism, and it is the rule

*Ruled 2026-11-17, repealing the hover outline §5.11.5 had kept.*

**Pointing is said with underlines only: no outline, no border, no box**, in any pane.

Three reasons, in increasing order of how hard they are to argue with.

1. **The outline is drawn through the neighbouring line.** It was `2px` at
   `outline-offset: 1px`, so 3px beyond the inline box on every side. `.content-box` is 13px
   text at `line-height: 2.1` — about 6px of half-leading, which it just clears — but the
   output pane is 13px at `1.7`, about 3.5px, so the box lands on the lines above and below.
2. **It contradicts itself when a mark wraps.** All three mark kinds set
   `box-decoration-break: clone`, so a mark crossing a line break draws a *closed box per
   line*. An outline's whole statement is "this is one run", and clone makes it say "two".
3. **There were two mechanisms, and the outline was the broken one.** CSS `:hover` and the
   programmatic `highlight` class both drew it, and `:hover` matches an element *and all its
   ancestors* — so pointing at a capture also outlined the match containing it and any
   capture enclosing it, three boxes for one question, where `Marks.hotOf` deliberately names
   the innermost element only. `ContentPane`'s own comment says why the delegated handler
   exists at all: *"a wrapped span loses `:hover` in the leading between its lines"*. The
   sheet was carrying the mechanism that had already been replaced, beside its replacement.

So `highlight` is the single mechanism, and it keeps working from every end — text,
variables row, template row, dispatch row, output — as it already did.

**Pointing fades every rule but the hot one.** The thing under the pointer has its rule at
full strength, and every other rule on screen fades out and fades back in when the pointer
leaves. That is the whole hover vocabulary: one rule, and quiet.

**One width, and one animated property** (ruled 2026-11-17). Every mark carries the same 2px
rule at rest, transparent unless it is the current level's, which is drawn at 75% of its hue
— the value measured so that a capture made only of whitespace, where the rule is the entire
mark, clears WCAG 1.4.11's 3:1 on its own. Being pointed at brings that colour to full
strength and takes every other rule's away. **Nothing changes a width**, so the pane animates
exactly one property anywhere: a rule's colour.

The rule used to sit at 1px and thicken to 2px when pointed at. That step was the outline's
companion — it had to be loud, because the outline was carrying the hover beside it. With the
outline gone the fade is the hover, and a width step on top of it is a second channel saying
what the first has already said. The accepted cost: where the cursor's frame binds a single
capture there is nothing to fade, so pointing at it is 75% to 100% on one rule and no more.
That is a smaller change than a thickening would be, and it is the only case in which it is
the whole signal.

**Hover draws a rule on whatever is hot, whatever its level** (ruled 2026-11-17). Only the
current level's things are ruled at rest, so a deeper one has nothing to thicken. "The rule
means this one is yours" has to hold **at rest**; while the pointer is on something, the hot
rule is the only rule on screen and plainly means "this one". The rejected alternative was a
hover that draws nothing on the thing under the pointer, which reads as not having
registered. A dashed or lighter rule for deeper things was rejected outright: that is
texture as a channel, which §5.11 established cannot be read when two rules share a
baseline.

Two implementation notes that are really design constraints:

- CSS cannot fade the rules that *are not* hot from the hot span — there is no selector for
  it. So the block carries a class while anything is hot and the fade is `:not(.highlight)`
  beneath it. `Marks.light` already walks every span once per hover, so this costs nothing
  new.
- **A redrawn pane has to be told again what is pointed at** (found by review, 2026-11-17).
  Redrawing replaces the Html, so the marks carrying `highlight` are gone and `Marks.rest` has
  cleared the block; the pointer has not moved, the browser fires no `mouseover` for a pointer
  standing still, and `hover(Hot)` would discard it as a repeat if it did. The thing under the
  pointer therefore goes dark and stays dark until the pointer finds a different mark. A click
  that descends is the common way in — it refreshes every pane with the pointer still on the
  mark it was clicking. This is the one thing the `:hover` rules did for free, and `:hover`
  being gone makes it something to do on purpose: `refreshTrace` lights the panes again.
- **The block's class goes on only when something actually lit.** The variables pane lists
  the captures of the cursor's *ancestors*, which are on the path but outside the cap and so
  have no mark in the text. Hovering such a row under a naive rule fades every rule and
  leaves none — a state that reads as the pane breaking. `light()` reports whether it lit
  anything and the class follows that.

#### 5.12.4 Navigation: one level per click, and the pane picks the instance

*Amended by design 58 Q6 (ruled 2026-12-20, K7): the Ctrl/Cmd-click jump to the deepest match is retired; it was never built. A click descends one level and the keys reach the rest. The same holds where §5.4 and §5.11.3 say Ctrl-click "still jumps to the deepest".*

A click descends one level into the thing under the pointer; Ctrl/⌘-click jumps to the
deepest. The click also moves the template selection, so the strip shows the template that
did the work the reader has just stepped into.

The panes are not a redundant route to the template pane, which is the obvious objection now
that selecting a template navigates — `onSelect` moves the cursor to the template's **first**
match. Selecting a template can only ever reach match #1. **Pointing at text reaches the
match under the pointer**, #237 of 400, and nothing else does. Both routes stay.

#### 5.12.5 A colour is owned by wherever it appears twice, and that place is numbered first

A mark's colour is never invented by the pane that draws it. It comes from whichever surface
shows the same thing in a second place, because a thing wearing one colour in the text and
another in a list beside it is the confusion this whole restatement exists to end:

- a capture's colour comes from **its row in the variables pane** (§5.11.2);
- an instruction's colour comes from **its body card in the template pane** (§5.13.4).

Where several generations are on screen at once, **the surface whose colours are visible is
numbered first** and the deeper generations are allocated after it. That is what keeps a
pane's colours from depending on how much of the tree happens to be marked below it — and in
the output pane it is what lets the cursor's own cards keep the hue the cards beside them are
painted in.

#### 5.12.6 A colour belongs to a thing, not to an occurrence of it

Every binding of the same variable by the same template is one colour; every execution of the
same card of the same template is one colour. The literal alternative — a colour per
occurrence — makes a four-hundred-line sample four hundred colours, a rainbow that identifies
nothing, which is the opposite of what an identity channel is for. It also keeps the count
down to where the generator can still tell things apart: hues crowd long before they repeat
(§5.13.7), so the question is never how many fit but how many are on screen at once.

The key is the thing's identity, not its position in a walk: `templateId + "/" + name` for a
capture, `templateId + "#" + index` for an instruction.

### 5.13 The output pane's channels

*Ruled 2026-11-17, and **§5.13.1, §5.13.2 and §5.13.4 built the same day**. `Reach` holds the
walk both panes share, parameterised by what each can draw; `InstructionHues` allocates the
colours, pinning the cursor's own cards to `BodyController.cardHue` and continuing the count
below; `OutputPaneController.place` marks them, ruling the cursor's own. Covered by
`InstructionHuesTest` and by assertions in the `RunShowsOutput` and `InputPaneDescended`
stories, whose fixture gained the output and instruction spans it had never carried — before
this the output pane was unmarked in every story. §5.13.5's artefact is recorded rather than
fixed.*

***§5.13.3's click built 2026-11-17**, with the amendment recorded there. `ProjectHost` gained
`revealCard(int)`, which the design controller passes to the strip and the strip to the body;
`OutputPane` now reports **what was clicked** rather than where to descend to, because two
different things sit under a mark there and the pane does not know the cursor. Covered by
`OutputPaneDeepCardClicked` and `OutputPaneOwnCardClicked`. All of §5.13 is now built except
§5.13.5, which is an engine ask.*

*Corrected by review the same day: §5.13.4's second half — a deeper card lighting the row of
the template that wrote it — was ruled, written down, reported as built and not built. It was
not merely missing but inconsistent, because `BodyController.annotationFrame` falls back to a
template's first match, so pointing at the first match's card lit a card and pointing at the
second's lit nothing. `TemplatePanelController.setHot` now resolves an instruction's template
through its frame, and `OutputPaneDeepCardPointedAt` holds it.*

**An instruction is to the output pane what a capture is to the content pane.** §5.12 applies
unchanged under that one substitution, and what follows is only what the substitution does not
settle.

The data is already there. `Instrument.onInstruction`'s Javadoc says "only a watched run pays
for it", which reads as though only the frame under inspection reports its instructions — but
`Run` sets `watched = instrument != Instrument.NONE` and `Level` sends *every* frame of an
instrumented run through `Body.watchedBody`. So `trace.instructions(frameId)` is already
populated for the whole tree and the deeper generation is sitting in the trace unread. No
engine work is needed to draw it.

It is also arithmetically simpler than the content pane. Output offsets are absolute positions
in the sink rather than offsets within the parent, so the recursive base accumulation
`ContentPaneController.place` needs has no counterpart here: the walk collects, and the spans
are already in the pane's own coordinates.

#### 5.13.1 Text colour — which card wrote these bytes

The tint identifies the **top-level instruction of a body** — a card — that wrote a run of
output, in that card's own hue, so that a region of output is visibly the work of a particular
card rather than a run of characters.

Reach is §5.12.2's: the cursor's own cards, and the cards of the matches one generation below.
`GENERATIONS` is the same constant for the same reason, and the two panes share it so that the
reader learns the rule once.

**A generation is a frame that wrote characters.** An instruction counted in events has no
character span to tint — the pane already says so in a note when it meets one — and an
instruction of zero length wrote nothing. Neither spends a generation. This is the exact
counterpart of the content pane's `NOT_A_SLICE` test and it has the same failure mode if got
wrong: a generation spent on an invisible level, and the frames below it pruned for ranges
that were never drawn.

Two consequences worth stating, because they look like faults and are not.

- **An `apply-templates` card's colour will often be overwritten completely.** Its output span
  covers everything its matches wrote, so the generation below subdivides all of it and the
  parent card's hue survives nowhere. The channels being independent is what saves this: the
  cursor's own cards are the ruled ones, so **the parent card's extent is still readable as
  its underline** even where its colour is gone. Cards that write bytes themselves — a
  literal, a `value-of`, a `copy-of` — are never subdivided and keep their colour outright.
- **The tint never meets the dim.** A child's output lies inside its parent's span, so
  everything the pane tints is inside the cursor's own undimmed extent, and `.mark--dim`'s
  opacity and the tint do not interact at all. A child *match*'s mark does not compete either:
  a match has drawn nothing at rest since Q17, in this pane as in the content pane.

#### 5.13.2 Underline — which cards are yours

The rule marks the **cursor frame's own instructions** — the cards the template pane is
showing beside the pane — and nothing below, exactly as §5.11.2 does for captures.

An instruction keeps its text colour *as well as* gaining the rule, and the two say different
things here just as they do over a capture: the colour says *which card*, the rule says *one of
yours*. Hovering is §5.12.3's, unchanged.

#### 5.13.3 Navigation: a match descends, a card selects

Two different things sit under an output mark, and a click on them cannot mean the same thing.

- A **match** span is output written by a child frame. A click descends to that frame, as in
  the content pane. Already built.
- An **instruction** span of the cursor's *own* body has no frame beneath it to descend to, so
  a click **brings that card into view in the body panel**. Scrolling is the whole of it: the
  pointer already lights the card, and on a body short enough to be wholly on screen the click
  therefore does nothing — which is the right amount, since the card is already in front of
  the reader. What it reaches is a card hover cannot speak for, off the bottom of a long body.
- An **instruction span of a frame below the cursor** descends, like a match: it is the frame
  that ran the card that the reader is asking to stand in, and once there the card is one of
  their own. **One level**, as everywhere (§5.12.4) — a clicked card can be more than one
  frame down, because a cursor whose own body writes nothing spends no generation, so from the
  document the cards in reach belong to its grandchildren.

*Amended 2026-11-17, on building it.* This first ruled that a click on an `apply-templates`
card's output should also **descend into the first match it dispatched**. Both halves of that
were wrong. It is self-defeating: descending changes the body panel to the child's template,
so the card just revealed is gone. And it is unreachable: once the pane marks two generations,
such a card's span is covered entirely by the spans of the cards its matches ran — in the
strict_kv fixture the source's card 1 is 10..72 and the two pairs' cards fill 10..41 and
41..72 — so it has no pixels of its own left to click. The descent was also already built,
on the card's own note ("Descend to the first match", from the `CardNote.descendTo` this
ruling proposed to reuse), which is where it belongs: beside the card, not over the output.

#### 5.13.4 The hue anchor, and what it costs

An instruction's colour is `Colours.hue(index)` — the card's position in the body, which is
exactly what the body cards in the template pane are painted with (`BodyController.cardHue`).
That agreement is the whole point of the colour, and it makes this pane's allocation differ
from the content pane's in the one way that matters: **an instruction's colour has a visible
external anchor where a capture's has none.**

So instruction hues cannot simply be reallocated cumulatively, the way capture hues were. Nor
can they stay `hue(index)` once two generations are on screen, because then instruction 0 of
the cursor and instruction 0 of a child are the same colour — the precise defect that made
`CaptureHues` necessary in the first place.

The ruling is §5.12.5's, applied: **the cursor's own cards are numbered first and keep
`hue(index)`; the generation below continues the count.** A cursor template with three cards
takes `hue(0..2)` and the children's cards take `hue(3)`, `hue(4)` and so on, keyed by
`templateId + "#" + index` so that four hundred matches of one template are one colour per
card.

The cost, accepted: **a deeper card's colour does not match the cards the reader would see on
descending into it.** It cannot — those are painted by position in their own body, and their
positions collide with the cursor's. This is the same price §5.11.1 already accepted for the
capture tint ("a variable's colour still moves as the cursor walks"), paid for the same thing:
no two colours on screen meaning different cards.

The rejected alternatives were to reallocate every instruction hue, which breaks the agreement
with the cards beside the pane and so spends the colour's only job; and to tint the cursor's
own cards alone, which leaves attribution that is already in the trace unread.

A smaller related gap, settled the same way. `TemplatePanelController.setHot` returns null for
an instruction, so hovering one lights no template row. For the cursor's own that is right —
the body card lights instead, and `BodyController.setHot` already guards on the frame, so a
deeper frame's instruction cannot light the wrong card. But for a deeper instruction the body
panel is showing the *cursor's* template, and then nothing on screen says whose card the
reader is pointing at. **A deeper instruction lights the row of the template that wrote it.**
The controller can read that template from `trace.frame(frameId)`, so `Hot` need not carry it.

#### 5.13.5 The deferred start tag, and what it mis-attributes

*Parked, not ruled (design 57 Q13, 2026-12-20): the engine ask of §7 item 11.*

*Accepted as an artefact, 2026-11-17, with an engine ask recorded (§7 item 11).*

`Instrument.onOutput`'s Javadoc records a consequence of the deferred start tag (design 21
phase 2a): an enclosing element opened by a parent is written when the first child emits, so
**the first child's span begins with the parent's start tag**. Instruction spans are measured
the same way, from `sink().position()` either side of the instruction, so they carry the same
skew.

On an XML sink the first child's tint therefore starts one tag early and colours `<event>` —
bytes the parent's element card actually wrote — in the child's colour. Today this is
invisible, because only the cursor's own instructions are tinted and the parent's span covers
those bytes correctly. Tinting a generation down makes it visible text.

It cannot be trimmed from the client: the child *frame*'s own output span begins at the same
wrong place for the same reason, and the trace does not record where the parent's tag ended.
It is accepted — one tag at the head of a child's first card, and the frame spans already
carry the identical skew — and §7 item 11 asks the engine for the position that would let a
later build trim it. The rejected alternative was to tint the deeper generation only where
output is plain bytes, which would make the pane mean one thing for XML and another for text:
the kind of conditional rule §5.11 spent four attempts removing.

#### 5.13.6 What the two panes share, and what they do not

The walk is the same walk. `CaptureHues.reached` counts generations and prunes children; the
output pane needs that identical traversal with two predicates swapped — what counts as a
generation, and which children can be descended into. It is lifted into one helper
parameterised by those two rather than copied, because the generation-counting error the
review caught in `CaptureHues` is exactly the kind that gets fixed in one copy and left in
the other.

What is **not** shared is the allocation. The content pane's keys off variable identity and
numbers the path first; the output pane's keys off card identity and numbers the cursor's own
cards first. Same principles (§5.12.5, §5.12.6), different anchor — so two allocators reading
one walk.

#### 5.13.7 The hue step, measured rather than asserted

*Found while looking at the built pane and ruled the same day, 2026-11-17.*

The design twice said that `Colours.hue` keeps colours distinct because its 47° step is
coprime with 360, so 360 distinct things are needed before one repeats. That is true of exact
repeats and it is the wrong question. **Hues crowd long before they repeat**, and the step
wraps: with the strict_kv fixture the source's three cards and a pair's five put eight on
screen at once, at 313°, 0°, 47°, 94°, 141°, 188°, 235° and 282° — closest pair 31° apart, and
in the built pane those two are `<records>` and `</pair>`, which read as the same pink.

Measuring the closest pair at each count, over every step coprime with 360:

| items | 4 | 8 | 12 | 24 | 48 |
|---|---|---|---|---|---|
| 47° (was) | 47° | 31° | 16° | **1°** | **1°** |
| 137° (golden angle) | 51° | 35° | 16° | 3° | 3° |
| 43° (is) | 43° | 43° | 16° | 11° | 5° |

**The step is now 43°.** The ruling asked for the golden angle, which is the textbook answer
to exactly this problem; measured on a 360° wheel with an integer step it is beaten by moving
four degrees from where we already were. 43° gives up 4° at four items, which nobody can see,
and buys an order of magnitude at twenty-four, which anybody can. 47°'s real fault was never
the 31° at eight items — eight hues round a wheel cannot do much better than 45°, and no
sequential step will — it was the cliff at twenty-four, where two things on screen are 1°
apart and the design called them distinct.

This is not confined to the output pane: captures, regex groups and body cards read the same
generator, so all four surfaces move. The output pane only made it ordinary, because a body of
three cards dispatching into a body of five is an unremarkable configuration.

The rejected alternative was a second axis — varying lightness as well as hue — which is
genuinely more separable than any step can be, and reopens `--mark__lightness`, the per-theme
calibration that exists so a generated hue clears 4.5:1 as text.

#### 5.13.8 How many marks the output pane will draw

*Found by review and ruled 2026-11-17.*

The content pane stops rendering at `RENDER_CAP` (200 000 characters) because "the sample is
for looking at". The output pane has never had a cap, which was survivable while it drew one
mark per child match. Marking two generations of cards multiplies that: over a four-hundred-
match sample the document cursor goes from roughly one span to roughly two thousand, and
`Marks.light` walks every span in the block on each `mouseover`.

**The cap is on the marks, not on the text.** The whole output is always shown; past the cap
the deeper generation stops being marked, and the pane says so. This is where the two panes
are allowed to differ, and the difference has a reason: the content pane's cap withholds a
sample that is still on disk and still reachable from the crumb, where the output exists
nowhere else — truncating it would be the pane failing at the one thing it is for. The tint is
a reading aid and can be given up; the bytes cannot.

The cursor's own cards are always marked, however many there are. They are bounded by the size
of one body, they are the ones the rule is about, and a pane that stopped ruling the current
level would be answering a different question from the one it was asked.

#### 5.13.9 Rulings, 2026-11-17

The four questions this pass put, collected so the shape of the decision is readable in one
place. Each is written into the subsection it governs.

1. **The principles are stated once, pane-independently** (§5.12), with the content pane
   (§5.11) and the output pane (§5.13) as their two applications. The rejected alternative was
   to fold the output pane into §5.11, whose text is written throughout as the content pane's
   own history of four failed attempts — the general law would have stayed tangled in that
   narrative.
2. **Pointing is said with the rule alone, and hover draws a rule on whatever is hot**
   (§5.12.3). The outline is repealed in every pane; one mechanism, `highlight`, and the
   non-hot rules fade.
3. **The cursor's own cards are numbered first and keep `hue(index)`; the generation below
   continues the count** (§5.13.4), keyed by card identity.
4. **The deferred start tag's mis-attribution is accepted and recorded as an engine ask**
   (§5.13.5, §7 item 11), rather than conditioning the tint on the kind of sink.

## 6. Where it lives in Stroom

*Amended by design 43 (phases A1, A2 and B built 2026-09-17 and 18; no Settings tab, 43 §8 Q5) and
by the rebuild as components and controllers of 2026-11-10 (`stroom-gwt/UI-GUIDE.md`). Phase C is
not built: `SteppingPresenter` and its per-element presenters no longer exist, and the seam is to
be redrawn against `SteppingElementController` (design 43 §6; 43 §8 Q3 and Q4 are not ruled).*

Three phases, each independently shippable:

**Phase A — the plumbing, no new UI ideas.** New document type `ShapeshifterDoc`
(`TYPE = "Shapeshifter"`, extends `AbstractEmbeddableDoc`, implements `HasData` with the
Project JSON as the data payload), following the Pathways/TextConverter groove end to
end: registry entry + SVG, store/serialiser/resource/module, plugin/presenter with an Ace
JSON tab, Settings, Documentation, Permissions. New pipeline element `ShapeshifterParser`
in `stroom-shapeshifter-pipeline` (D10's module) with
`ROLE_PARSER/ROLE_HAS_CODE/ROLE_MUTATOR/VISABILITY_STEPPING`, implementing
`SupportsCodeInjection` — at which point **stepping already works**: code pane (JSON),
record input, XML output, indicators, edit-and-re-step. D10's open item — mapping engine
byte offsets and Messages onto `ErrorReceiver`/`Locator` line:col — lands here.

A **minimal forms editor ships in A** as well (Q4, ruled 2026-08-28, against the draft
recommendation of JSON-only): templates and modes — add, rename, delete, swatch, mode
membership — and a template's match expression, which is the workbench's regex tab
without the step builder. That is the part of the config a user edits constantly and the
part where hand-edited JSON is most likely to be silently wrong; the body cards, which
need the trace beside them to be worth using, wait for B. The Ace JSON tab stays as the
escape hatch for everything the forms do not cover yet.

**Phase B — the frame navigator as the document's main tab.** A "Design" tab on the
Shapeshifter document presenter: template panel, breadcrumb, frame header, the two
variable panes with the content renderer — the §5 design. Server side, one new endpoint
pair on the shapeshifter resource: `preview` (project JSON + sample → trace: frames with
parent ids, content values or parent-slice refs, captures in execution order, output
spans, messages, attempts) and `patternInfo` (backed by `PatternInfo.inspect`). The Ace
JSON tab remains as the "Source" view of the same doc; Design and Source edit the same
`Project` and stay in sync. Data is supplied to `preview` by the caller, not stored
(Q2).

**Phase C — the frame navigator inside stepping.** `SteppingPresenter` chooses
per-element presenters; a shapeshifter-aware element presenter can replace the generic
four-pane view with the frame navigator, fed by the stepping record as sample. Same
widget, second mount. This is where "navigate the active templates for a given step
through the data" meets Stroom's step-through-records: stepping moves between records,
the frame navigator moves within one.

Phase B before C is deliberate: the document editor drives its own run, free of
stepping-session mechanics, so the novel UI iterates without dragging the stepping
protocol along. It still needs data from somewhere (Q2), and in B that somewhere is a
stream picked in the UI and passed to `preview` — the same bytes stepping would give it,
without the stepping session.

The structured GWT editor is a real cost (the the prototype body editor's card list, the
per-match-type forms). Phase A's forms-plus-JSON is the hedge: the editing users do most
is native from the first release, everything else is steppable and honest in Ace — which
makes the Design tab's scope a quality decision rather than a blocking one.

## 7. Engine asks, collected

*Answered 2026-09-18 (phase B, engine side): the `Instrument` contract carries frame ids and
parent ids on `onMatch` (G1), every frame's content as a slice of its parent's — an offset —
or as bytes in `onMatchContent` when it is no slice (G2), and every attempt with the frame it
was made in and where in that frame's content and the input it was tried (G3); `onCapture` and
`onOutput` name their frame. The events still bracket in execution order, and the Javadoc now
says so. `TraceRecorder` keeps it all with per-template timing, capped only on the attempts
kept in full; `preview` runs a supplied sample whole and returns the trace with typed captures
(5). `patternInfo` and the lint (4, 6) had landed with A2. Pinned in `TestInstrument` and the
endpoint test.*

*Answered 2026-09-18, later the same day (7, the capture's place): `onCapture` reports where
the captured bytes lie in the frame's content when the group and the content are ranges of one
array — free at every depth below the root, where a group is a slice of the level's array —
and `NOT_A_SLICE` otherwise. The streaming root copies its groups (design 37 §5) and so cannot
place them; a **watched** whole-buffer run slices its root instead, since the chunk is read
once, and the uninstrumented path is byte-for-byte what it was. So the preview places every
capture and the stepping mount will place all but the root's until the window is revisited.*

1. **G1**: pin `Instrument` event-ordering as contract, or add parent identity to
   `onMatch`. Either way the preview wire format carries explicit parent ids.
2. **G2**: frame content delivered for every frame — `onMatchContent` generalised to the
   standard channel, with a "slice of parent at offset X" form where that is
   byte-for-byte true, and bytes only for genuinely transformed content.
3. **G3**: failed attempts with positions (extend `stopTiming` or a new instrumented-only
   callback), so unmatched gaps in a frame's content can name their failed candidates.
4. `preview` and `patternInfo` need server endpoints in the Stroom app (Phase B) — thin
   wrappers over `Shapeshifter.run` with a recorder and `PatternInfo.inspect`. The
   preview payload **always** carries per-template timing (attempts, matched, total
   nanos) — profiling is not a separate request (§5.8).
5. Value types on the wire: captures should carry their doc-17 type (string, number,
   instant…) so the variable panes can badge them without guessing.
6. Nice-to-have: `BytePattern.explain()`/`ambiguities()` surfaced as pattern-editor lint.
7. The capture tint (Q15, §5.3) needs each capture's extent in its frame's content, not
   only its value: `onCapture` with an offset and a length where the bytes are a slice.
8. The guard's verdict (§5.6): a guard is read once as a level begins, so its verdict is a
   fact per (frame, template), not per attempt — `onGuard(parentFrameId, templateId,
   allowed)` at level entry, watched runs only. *Answered 2026-09-18.*
   *Superseded by design 51 M3 and §11.4 step 4e (built 2026-12-14): the guard, `onGuard` and the
   trace's verdicts are removed; a template's `conditions` are part of its match.*
9. Output attributed to the instruction that wrote it (§5.5, the bottom row's link): the
   body interpreter's hot loop must not pay, so a watched frame runs its top-level
   instructions one at a time through the same loop and reports each one's output —
   `onInstruction(frameId, index, offset, length, unit)`; a holder's branches are the
   holder's. *Answered 2026-09-18.*
10. A message's place (§5.8): `Message` carries no position and the goldens pin its shape,
   so a watched run attributes each message to the frame whose body was running when it was
   said — `onMessage(frameId, message)`, from the run's message log as each is added, the
   root frame outside any match. Frame granularity, not offset: the marks are on the frame's
   match span and its template's row. *Answered 2026-09-18.*
11. Where a parent had written to before its first child emitted (§5.13.5): the deferred
   start tag (design 21 phase 2a) means an enclosing element opened by a parent is written
   when the first child emits, so the first child's `onOutput` and `onInstruction` spans
   begin with the parent's start tag. The output pane tints two generations of cards, so that
   skew becomes a visible mis-attribution — a child's colour over bytes the parent's element
   card wrote. One position per frame, taken before its body dispatches, would let the pane
   trim it; nothing else in the trace can, because the child frame's own span starts at the
   same wrong place. Accepted as an artefact meanwhile.
   *Parked, not ruled (design 57 Q13, 2026-12-20).*

## 8. Wireframes

*Amended by design 47 §3 E (the template at full height on the left), design 44 §5b (no history
arrows at the crumb's head) and design 44 §1 and §5p (the workbench: a kind picker, no tabs and
no step builder).*

*Amended by design 58 (2026-12-20, K10): the wireframe's "child stores" rows are superseded by design 35 (no stores); as built the pane's sections are "This match" and one "Outer scope" for each ancestor frame.*

*Ruled 2026-12-20 (design 58 Q13), built 2026-12-21: the pane shows the parameters and declarations each frame's template brought into scope (the wireframe's "params" row), as well as captures.*

Main editor (Phase B "Design" tab). The interactive version of this — cursor, breadcrumb
steppers, both variable panes, content-variable highlighting, capture hover-linking and
output attribution actually working — is
[mockups/18-trace-editor.html](mockups/18-trace-editor.html). The mockup is styled with
the GWT UI's dark theme, its colour values lifted directly from
`stroom-app/src/main/resources/ui/css/theme-dark.css` and
`material_design_colors.css` (variable names kept close to the originals), so it
previews how the editor sits inside the real application.

```
┌ apache-audit (Shapeshifter) ──────────────────────────────────────── [▶ Run] ┐
│ ┌ Templates ──────┐ ┌ ◀▶ source › record ◀2/3▶ › kv-pair ◀2/4▶  matches ◀2/12▶┐│
│ │ ● source   doc  │ ├ INPUT ──────────────────┬ VARIABLES ─────────────────┤ │
│ │ root            │ │   ¦key¦=╔"alice smith"╗ │ ▾ this match               │ │
│ │ ● record    3   │ │   ← child matches lit,  │   content    bytes[19]     │ │
│ │ mode: fields    │ │     gaps clickable      │   ▪$key   ←$1 "name"       │ │
│ │ ● kv-pair   12  │ │   ← hovering a variable │   ▪$value ←$2 "\"ali…"      │ │
│ │ mode: values    │ │     lights its span here│ ▾ child stores             │ │
│ │ ● iso-time  3   │ │                         │   $text  seq[4] ▸          │ │
│ │ ● quoted    1   │ │                         │ ▾ outer scope              │ │
│ │ ○ mac-addr 0·8t │ │                         │   $ip ← record "10.0.0.7"  │ │
│ │                 │ │                         │ ▾ params (none declared)   │ │
│ │                 │ ├ TEMPLATE ● kv-pair · mode fields · from record ─────┤ │
│ │                 │ │ match [regex (\w[\w ]*?)=…]│ OUTPUT                  │ │
│ │                 │ │ body  1 text "<data name=\""  ← click a card to edit │ │
│ │                 │ │       2 value-of $key         ← its region lights up │ │
│ │                 │ │       3 apply mode=values       here, alongside it   │ │
│ │                 │ │         ● quoted 1 → descend  ← click follows        │ │
│ │                 │ │         ○ iso-time ✗ tried                           │ │
│ │                 │ │       4 text "\"/>"                                  │ │
│ └─────────────────┘ └──────────────────────────────────────────────────────┘ │
│ ▸ Messages (0)   · every run profiles — heat bars in the list, detail in strip│
└──────────────────────────────────────────────────────────────────────────────┘
```

The pattern workbench (opened from the `✎ workbench` chip, or by selecting a pattern in
the library section of the nav panel) occupies the crumb/vars/strip region in place —
the nav panel stays visible and clickable beside it. It has: pattern editor with live
validation and group sync, lint from `explain()`/`ambiguities()`, a sample pane running
the candidate pattern against editable text, and tabs for the delimiter editor and the
progressive/combinator step builder. Every field commits on interaction — there is no
Apply/Cancel.

At the root (`source`) frame the same layout reads: content = the whole buffer with
`record` matches lit; the body's single `apply` card shows `record 3 → descend`, and
clicking it follows; the output quadrant beside it = the whole emitted document, one
region per record dispatch. Descending never changes the layout, only the frame.

Stepping mount (Phase C): the same centre replaces the generic Code/Input/Output panes
for the ShapeshifterParser element; Stroom's step toolbar moves between records, the
breadcrumb moves within the record.

## 9. Rulings

Put to the owner and ruled 2026-08-28. Three went against the draft recommendation (Q2, Q4,
Q6); those are the ones that changed the design, and each is worked through where it
lands rather than only recorded here.

| # | Question | Ruling |
|---|---|---|
| Q1 | Is GWT the target, per Stroom convention, for the whole of §5? | **GWT, Stroom conventions, no second UI stack.** The content renderer, breadcrumb and variable panes are bespoke DOM widgets either way, so GWT costs nothing this design needs. |
| Q2 | Where does sample data live? | **Nowhere — the document never holds data.** It is supplied by the stepping pipeline or by ordinary processing; only the project model (and editor metadata like colour overrides) is persisted. This replaces the draft's embedded, size-capped sample: no cap, no "grab from stream" field, no stale samples, no exported config carrying production data. Worked through in §5.6, §5.7, §6. *Amended by design 44 §5j and §5q (2026-09-23 and 24): a stream reference and pasted sample text are kept; see §5.7.* |
| Q3 | G1: ordering contract or explicit parent in `onMatch`? | **Explicit parent identity.** One parameter now beats a javadoc contract forever — parentage is the whole navigator, so it is not something to infer. |
| Q4 | Phase A's editing surface: raw JSON as the *only* editor until Phase B? | **No — a minimal forms editor ships in A**: templates and modes (add, rename, delete, swatch, mode membership) and a template's match expression. That is what users edit constantly and where hand-edited JSON is most likely to be silently wrong. Body cards still wait for B, where the trace sits beside them. |
| Q5 | Within-parent stepping: hover-revealed per-crumb arrows, or delete them? | **Ship hover-reveal**, delete if it still reads as clutter in use. |
| Q6 | Auto-run on edit (debounced) or manual? | **Always auto, debounced** — no size threshold flipping to manual. One rule the user can hold in their head; whether big samples need an escape hatch is testable against real configs later rather than guessed at now. |
| Q7 | Does Phase C replace the generic stepping panes, or add a fifth "Trace" pane? | **Replace** — the frame navigator subsumes Input/Output; keep Log. |
| Q8 | Content renderer depth: direct children only, or all descendants nested? | **All descendants**, direct children prominent, deeper levels quieter — the survey view at the root frame needs it. *Superseded by §5.11.5 (ruled 2026-11-16) and §5.12.2: two generations from the cursor, and no depth drawn.* |
| Q9 | Windowing/minimap for large content values — in scope for B? | **Defer**; window around the current position first. |
| Q10 | Global undo/redo — the only answer to "I made a mistake" now that the workbench, guard/limits and body cards commit live. In scope for B? | **Yes, in B.** A live-editing surface with no undo anywhere is a regression from the prototype's snapshot history, not a simplification. **Built 2026-11-24** (design 49). |

**Second round, ruled 2026-08-28** — from a pass over accessibility and the editing
mechanics:

| # | Question | Ruling |
|---|---|---|
| Q11 | Four template colours (and one capture hue, and three offered swatches) fail 4.5:1 now that they colour output text. Retune, or stop using them as text? | **Retune, and check it.** Hue kept, luminance lifted, and the suite fails if any colour used as text drops below AA — the palette is user-editable, so the rule belongs in a check. |
| Q12 | How should a card editor commit or cancel? | **Live commit everywhere, Escape reverts** (§5.6) — the ✓/✕ pair goes, and the snapshot covers structural edits as well as text. **Amended 2026-11-23: a card is a draft**, taken with Enter or OK and dropped with Escape or Cancel (design 47 D); the ✓/✕ pair stays gone. |
| Q13 | How far should dragging an instruction go? | **Within a list, and into or out of a branch** — the move you want when something should become conditional. Keyboard equivalents are mandatory, not optional (§5.6). *Amended by design 47 §3 E (2026-11-18): the keyboard's moves are the body toolbar's buttons, not Alt and an arrow.* |
| Q14 | What should Back/Forward restore? | **Frame + selected template** (§5.3), so a nav-panel click is undoable. |
| Q16 | Should a point and a click in the content pane mean the deepest match, or the one at this level? | **This level**, in the immediate child template's colour, so the structure is discovered by descending it (§5.4). Ctrl-click keeps the deep jump. *Amended by design 58 Q6 (ruled 2026-12-20, K7): the Ctrl/Cmd-click deep jump is retired; it was never built.* |
| Q15 | What should the content pane draw permanently — it had four channels answering two questions? | **The capture tint, and nothing else** (§5.4): a faint dotted rule in the same colour covers whitespace captures, match extents are revealed by pointing at them or at their template, and nothing fills. The owner's scheme; my own proposal had kept depth-graded match lines, which was still two channels for one question. *Amended by §5.11 (ruled 2026-11-16) and §5.12.3 (2026-11-17): a rule under the current level's captures, and no dotted rule.* |

**Third round, ruled 2026-11-11** — from a pass over the content pane's marks and the
body's card editor, against the engine's own vocabulary. One went against the draft
recommendation (Q20).

| # | Question | Ruling |
|---|---|---|
| Q17 | Q15 was ruled but never built: the content pane still gives every direct child match a translucent fill and a 2px solid underline, so the pane has four permanent channels where §5.4 says one. Build Q15 as written, keep one permanent match line, or harmonise the four? | **Build Q15 as written.** `.mark` loses its `background-color` and its `border-bottom`; a match's extent is revealed by pointing at it, or at the template, dispatch row or output that owns it. The capture tint and the dotted rule that carries it over whitespace are the only permanent marks left in the pane. |
| Q18 | A capture's hue is its index within its own frame (`hue(i + 1)`), and `captureMarks` recurses through every descendant — so the same colour means a different capture at every depth, and depth is on no channel at all. | **Depth reads as weight**: the cursor's own captures at full strength, each level below quieter. Hue goes on meaning "which capture of its match", so one channel never has to say two things. This puts Q8's "deeper levels quieter" on the tint, not on match lines — depth-graded *match* lines are what Q15 rejected, and they stay rejected. **Revised 2026-11-13 (the owner): weight was the wrong instrument — depth reads as the rule's texture instead**, solid under the cursor's own captures and dotted under anything beneath them. Opacity fades the glyphs along with the rule, and a capture's hue *is* its text colour, so the three steps undid the exact calibration `--mark__lightness` exists to make: measured over the eight generated hues, the weakest goes from 5.05:1 to 3.32:1 at the first step on the light theme — already under AA — and to 1.89:1 at the third, under even the 3:1 large-text floor. Fading only the rule was considered and rejected for the same reason one level down: where a capture is made of whitespace the rule is the whole mark, so a faded rule fails WCAG 1.4.11 on precisely the captures that have nothing else. Texture costs no contrast at all. The cost is that depth is now one bit rather than a gradient — "mine" or "beneath me" — which is the question a frame actually poses; how far beneath is answered by descending. Two measurements fell out of the same sweep: the capture rule went from 50% of the hue to 75%, because at 50% it is 2.05:1 against the light theme's surface and so cannot carry a whitespace capture on its own; and `.mark--dim`, which fades the output pane's text outside what the cursor wrote, went from `.45` to `.67`, the lowest value that still clears 4.5:1 on every surface either theme puts that text on. *Superseded in full by §5.11.5 (ruled 2026-11-16).* |
| Q19 | A warning or error on a match replaces the template's hue on the same bottom border with a hard-coded amber or red and switches the border style to double, so extent and severity overwrite each other on one edge. | **Severity moves to the margin** — a flag in the gutter beside the line, in the severity colours the messages pane and the template rows already use. Nothing drawn on the text carries a colour from outside the hue vocabulary. |
| Q20 | Thirty of the engine's forty-nine body kinds — every transform — are authored as wire-format JSON (`TRANSFORM_KINDS`, "edited as their wire form"). Fifteen need no field beyond inputs and a name, and three fields and one flag is the worst case in the set. Descriptor table, a form per kind, or a better JSON editor? | **A hand-written form per kind**, for the per-kind wording and layout a shared table cannot give. Against the draft recommendation of descriptors plus a conformance test. The drift that recommendation guarded against is real either way — a transform added to the engine and not to the editor is silent — so a test over `OutputNode`'s `permits` list is owed whichever way the forms are written. The wire form stays as the escape hatch for references with no field spelling (§5.6). |

One question the mockup answered by building rather than asking, and worth a ruling if you
disagree with it: §5.6's conditionals now render their branches as **nested card lists**
where the prototype drilled down into containers breadcrumb-style. The model is a card list under
either rendering, so it can be switched without touching the trace, the paths, or the
editors.

## 10. The model since the mockup — 2026-09-17

The mockups were last touched on 2026-09-09 (`ad18b87a5b`). Two hundred commits later the
engine's compiled graph has changed a great deal and the editor sees none of it; the
*model* — what the editor renders and stores — has changed in seven places, found by
diffing the config package rather than reading commit titles. Recorded here with what the
mockup showed, what the model says now, and what was done about it in
`18b-event-xml-trace-editor.html` the same day. (`18-trace-editor.html` is the earlier
mockup, kept for its history; the colour changes below were applied to both, the rework to
18b only.)

| what changed | the mockup had | the model now has | in the mockup |
|---|---|---|---|
| **The match vocabulary** (design 38, D52) | a third workbench tab, *progressive steps*: a step builder (tag, take-until/while, numeric reads, library refs, repeat/choice/peek) and a project library of "stored combinators" | the **pattern tree** — `tag`, `take_while`, `take_until`, `take`, a `regex` leaf, `ref` to the standard library, `sequence`/`choice`/`optional`/`repeat`/`peek`/`not`, `label` on any node, `as` (a binary cast) on a labelled one — and the **match sequence**, `parts` of pattern / `take` / `seek` / `read` (design 39). No project library; `ref` names the regex module's standard entries. A regex **explodes** into the tree (`PatternExplode`, identical plan); the printer (tree → regex) is the UI's to build | the tab is **pattern tree**: a nested node editor over that vocabulary, an *explode into the tree* button on the regex tab, the tree rendered back as a regex live (a mockup printer, so the sample evaluator runs it), labels as the groups. The library pane lists the standard library, read-only. The match chip says `tree`. **Built in the GWT editor 2026-09-18** (design 43 A2): the node editor, explode, the engine's own printer live, the library pane *Amended by design 44 §3a (2026-09-21): the project has a library, `Project.patterns`, whose parts a `ref` names beside the standard entries; the printer is the engine's (design 43 §8 Q2).* |
| **Declarations, scope, collections** (design 35) | "Groups (names editable — these are the capture declarations)": the pattern's groups *were* the declarations | a template has `declarations` — `scalar`, `list`, `map` (with entries), `set` — declared once; captures bind a pattern's **label** or group *into* a declared name; scope flows to child templates; plain assignment to a list is a compile error | the heading is **Labels** and says a capture binds a label to a declaration. A declarations editor on the template was the next piece of workbench work — **built 2026-09-18** in the GWT editor (design 43 A2) as `DeclarationsPresenter` and `CapturesPresenter`; the mockup is not updated |
| **Counters as functions** (design 35) | `depth` among the guard variables; `$var` everywhere | `matchCount()`, `index()`, `position()`, `last()`, `groupKey()`, `group()`, `groupSize()` — functions, not reserved names | not changed; see the standing divergence below |
| **Body vocabulary** (design 35 phase 4, designs 38 and 41) | `key`, `key-get`, `value-map`, `entry`, `sequence`, `count`/`sum`/`min`/`max`/`avg`/`distinct-values` | those folded into collection functions and the `get` accessor; `append`/`insert`/`put`/`remove`/`clear` added; `decode` added (byte codecs, and `xml_entities`/`json_string`) | not changed: the mockup's card kinds are `text`, `value-of`, `apply-templates`, the conditionals; the add-instruction picker is the next thing to align |
| **Capture sources** (designs 38, 42) | `group`, `select`, `key-value`, `step`, `field` | `step` and `field` gone, `label` added; `field` returns with design 42 | — *Amended by design 42 §8 ruling 6 (as amended 2026-11-26): `field` does not return; a record's field is read as a `label`.* |
| **Encoding settled first** (design 32) | a free-text encoding field | `auto` is sniffed once before compile, UTF-8 the default; a byte-order mark contradicting the declaration is a run message | the field's help text, when the source pane is built |
| **Native records** (design 42, ruled, unbuilt) | — | a third kind of match — a format arm (`json`, `xml`, `avro`, `protobuf`, `parquet`) with a `select` route and derived fields — and `record` beneath it; dispatch over collection values; a frame for a native record may have **no byte span** | not yet: the workbench needs a third editor, and the crumb and the output attribution need to cope with a frame without bytes *Superseded by design 50 and then design 51 §5, §6.1, M17 and §11.5 step 5c (built 2026-12-09): a reader is a `call` and its records are matched by `path` templates; there are no format arms and no `record` match.* |

**The standing divergence.** The mockup's card literals use an invented expression syntax
— `$status < 400`, `escape-xml($user)`, ternaries — that the model has never had: a body is
ops with `select` references and always was. It predates every change above. The sample
configurations should be re-expressed as the ops they would be, which is a rewrite of the
sample data rather than of the editor, and is owed.

**Also on 2026-09-17, on the owner's reading of the mockups:** instruction-kind names and
the cards' coloured left border lost their colours (the kind's colour and the 3px edge said
the same thing twice, in a palette that competed with the template swatches); the
breadcrumb's names and the template header's name are text, not swatches (a name painted in
its template's colour reads as a signal once you have navigated, with nothing beside it to
compare against). What still carries colour is what has a comparison beside it: the chips
that identify a template among its siblings, the output pane's attribution of a region to
the card or child that wrote it, and a capture's hue shared by its name, its chip and its
group in the pattern.
