/*
 * Copyright 2026 Crown Copyright
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package stroom.shapeshifter.client.component;

import stroom.dispatch.client.RestFactory;
import stroom.shapeshifter.client.model.Mark;
import stroom.shapeshifter.client.model.PatternNodes;
import stroom.shapeshifter.client.model.Patterns;
import stroom.shapeshifter.client.model.ProjectHost;
import stroom.shapeshifter.client.model.ProjectText;
import stroom.shapeshifter.client.model.SampleTrial;
import stroom.shapeshifter.client.model.Templates;
import stroom.shapeshifter.client.model.TraceModel;
import stroom.shapeshifter.config.Instruction.ApplyDirective;
import stroom.shapeshifter.config.Instruction.Read;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.PatternNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.shared.ShapeshifterMessage;
import stroom.shapeshifter.shared.ShapeshifterPreviewRequest;
import stroom.shapeshifter.shared.ShapeshifterResource;
import stroom.shapeshifter.shared.ShapeshifterTrace;
import stroom.shapeshifter.shared.ShapeshifterTrace.Attempt;
import stroom.shapeshifter.shared.ShapeshifterTrace.Frame;
import stroom.shapeshifter.shared.ShapeshifterTrace.Group;
import stroom.util.client.DelayedUpdate;
import stroom.util.shared.ResourceKey;
import stroom.widget.component.client.Controller;

import com.google.gwt.core.client.GWT;
import com.google.inject.Inject;
import com.google.web.bindery.event.shared.EventBus;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/// The workbench's sample (design 44 §2, design 18 §5.6): text to try the match against, seeded
/// from the cursor's frame and freely edited, with every match and every group of it painted
/// beneath as the engine found them. The sample is the author's experiment, not the document's
/// run: it goes to `preview` as a project of one template — the subject's match, its
/// encoding and consumption, nothing else — and the trace that comes back is read for that
/// template's frames, their groups and the places it was tried. A group picked in the pattern
/// map, or a labelled node in the tree, isolates its spans.
public class SampleController extends Controller {

    private final Sample view;

    private static final ShapeshifterResource RESOURCE = GWT.create(ShapeshifterResource.class);

    private final RestFactory restFactory;
    private final DelayedUpdate rerun;

    private ProjectHost host;
    private String subjectKey;
    private Template experiment;
    private String colour;
    private String seed;
    // The charset the seed was shown in, and so the one the box's text is sent back in: a binary
    // record's text is its bytes a byte to a character (design 46 §6.5). Null is the project's
    // declared encoding, as a pasted sample is written in (design 59 Q5).
    private String seedEncoding;
    // The charset of what seedText last chose
    private String chosenEncoding;
    private String requested;
    private boolean running;
    private boolean runAgain;
    private ShapeshifterTrace trace;
    private int isolatedGroup = RegexController.NO_GROUP;
    private String isolatedLabel;
    private int pointedGroup = RegexController.NO_GROUP;
    private IntConsumer onGroupPoint = group -> {
    };
    // The label of a tree's node the pointer is on, shown alone while it is (design 44 §4a)
    private String pointedLabel;
    // Where a tree that matched nowhere got furthest: the prefix trial's answer to the trace held
    private ShapeshifterTrace progress;
    // The trace the marks shown were drawn from: the sample's, or the progress's
    private ShapeshifterTrace drawn;
    private Consumer<String> onStopped = path -> {
    };
    // The groups' colours: the variables' they are bound to, as the workbench last said
    private GroupHues hues = GroupHues.NONE;
    private IntConsumer onPinGroup = group -> {
    };
    private Consumer<String> onPinLabel = label -> {
    };
    // The project a reader is tried with, when a reader is the subject, else null
    // (design 50 step 4d); whether its sample is a file chosen, a binary format's (step 4d2);
    // and the file last uploaded for one, which serves every binary read until another is chosen
    private Project readTrial;
    private boolean readFromFile;
    private ResourceKey readFile;

    @Inject
    public SampleController(final EventBus eventBus, final Sample view, final RestFactory restFactory) {
        super(eventBus);
        this.view = view;
        initWidget(view);
        view.setOnSample(this::onSample);
        view.setOnGroupPoint(group -> {
            pointGroup(group);
            onGroupPoint.accept(group);
        });
        view.setOnGroupPin((frame, group) -> pin(frame, group));
        this.restFactory = restFactory;
        this.rerun = new DelayedUpdate(400, this::run);
        onDispose(rerun::reset);
    }

    public void setHost(final ProjectHost host) {
        this.host = host;
    }

    /// Takes the groups' colours from the workbench, which hands the pattern the same, for the
    /// next time the sample is painted.
    ///
    /// @param hues The groups' colours.
    void setHues(final GroupHues hues) {
        this.hues = hues;
    }

    /// Takes the groups' colours and paints them now: a run or a step moved a variable's colour.
    ///
    /// @param hues The groups' colours.
    void recolour(final GroupHues hues) {
        this.hues = hues;
        paint();
    }

    /// @param onPinGroup Asked to keep a regex's group shown, as a click on its row does: a click
    ///                   on one of its marks.
    public void setOnPinGroup(final IntConsumer onPinGroup) {
        this.onPinGroup = onPinGroup;
    }

    /// @param onPinLabel Asked to select the tree's node a label is reported under, as a click on
    ///                   the node does: a click on what it matched. Null for the whole match.
    public void setOnPinLabel(final Consumer<String> onPinLabel) {
        this.onPinLabel = onPinLabel;
    }

    // A click on a mark selects what it is of, as a click on its row or its node does (ruled
    // 2026-11-20): a regex's group by number, a tree's node by the label it is reported under,
    // and the whole match a tree's root. A group whose label is not known selects nothing.
    private void pin(final long frame, final int group) {
        final MatchExpression match = experiment == null
                ? null
                : experiment.match();
        if (match instanceof MatchExpression.Regex) {
            onPinGroup.accept(group);
        } else if (match instanceof MatchExpression.Pattern) {
            if (group == 0) {
                onPinLabel.accept(null);
            } else {
                final String label = labelOf(frame, group);
                if (label != null) {
                    onPinLabel.accept(label);
                }
            }
        }
    }

    // The label a group of a frame is reported under, from the trace the marks were drawn from:
    // the sample's, or the trial of how far a tree got, which numbers its frames afresh
    private String labelOf(final long frame, final int group) {
        if (drawn == null) {
            return null;
        }
        for (final Group candidate : drawn.getGroups()) {
            if (candidate.getFrameId() == frame && candidate.getIndex() == group) {
                return candidate.getName();
            }
        }
        return null;
    }

    /// Shown for a template, and again after every edit of it: the match may have changed.
    public void setTemplate(final String id) {
        subject(id, host.template(id), host.colour(id), id);
    }

    /// A part of the library as the subject (design 44 §3): tried as a template whose match is a
    /// ref to it, with the library beside, so its labels are the groups.
    public void setPattern(final String name) {
        final String key = Patterns.rowId(name);
        if (!key.equals(subjectKey)) {
            experiment = Templates.withMatch(Templates.create(name, null, false),
                    new MatchExpression.Pattern(new PatternNode.Ref(name)));
        }
        subject(key, experiment, Templates.colour(0), null);
    }

    /// A read as the subject (design 50 step 4d): tried as [Templates#readExperiment], on
    /// what the author pastes, the payload the call would be handed (Q-E5), not the document's
    /// input. A sample seeded from the run, and not changed, is the document's, and is cleared; one
    /// the author typed is kept. A binary format's sample is a file chosen instead
    /// ([#setReadFile], step 4d2), shown as the run read it.
    ///
    /// @param reader The read, as its card holds it.
    /// @param dispatch The dispatch of its events, or null where nothing dispatches them yet.
    /// @param binary Whether the reader's format is binary, so its sample is a file chosen.
    public void setRead(final Read reader, final ApplyDirective dispatch, final boolean binary) {
        if (host.getProject() == null) {
            // Nothing to try a read in
            view.showNothing("");
            return;
        }
        final Project trial = Templates.readExperiment(host.getProject(), reader, dispatch);
        newSubject("read\u0000" + ProjectText.print(trial));
        if (view.getSample().equals(seed)) {
            seed = "";
            seedEncoding = null;
            view.setSample("");
        }
        experiment = null;
        colour = Templates.colour(0);
        readTrial = trial;
        readFromFile = binary;
        view.setFromFile(binary);
        run();
    }

    /// The file uploaded for a binary read's sample (design 50 step 4d2), tried at once. The file
    /// it replaces is let go of on the server, rather than held there for the store's hour.
    ///
    /// @param key The uploaded file's key, which the server reads as the uploader's, or null for
    ///            none: one being chosen, or whose upload failed.
    public void setReadFile(final ResourceKey key) {
        if (readFile != null && !readFile.equals(key)) {
            forget(readFile);
        }
        readFile = key;
        if (readTrial != null && readFromFile) {
            run();
        }
    }

    // An upload replaced, let go of: nothing waits on it, and its failing is no matter, as the
    // store lets go of it within the hour anyway
    private void forget(final ResourceKey key) {
        restFactory
                .create(RESOURCE)
                .call(res -> res.forgetSample(key))
                .onFailure(error -> {
                })
                .owner(this)
                .exec();
    }

    // A subject other than the one shown: what was isolated and found of the last goes with it,
    // and so does its trace, which is no answer for this one: until this one's comes, a repaint
    // would draw the last subject's matches under this one's colour and labels (design 59 E6)
    private boolean newSubject(final String key) {
        final boolean changed = !Objects.equals(key, subjectKey);
        if (changed) {
            subjectKey = key;
            trace = null;
            drawn = null;
            requested = null;
            isolatedGroup = RegexController.NO_GROUP;
            isolatedLabel = null;
            pointedLabel = null;
            progress = null;
            onStopped.accept(null);
        }
        return changed;
    }

    private void subject(final String key, final Template template, final String colour, final String templateId) {
        readTrial = null;
        readFromFile = false;
        view.setFromFile(false);
        final boolean changed = newSubject(key);
        final String current = view.getSample();
        // A new subject is seeded from the run, and so is an empty box - the first run after the
        // workbench opened has data the opening did not. What the author typed is the
        // experiment: it is left alone, and follows them to the next subject.
        if (changed || current.isEmpty()) {
            if (current.isEmpty() || current.equals(seed)) {
                final String next = seedText(templateId);
                if (!next.equals(current)) {
                    seed = next;
                    seedEncoding = chosenEncoding;
                    view.setSample(next);
                }
            }
        }
        experiment = template;
        this.colour = colour;
        run();
    }

    /// What the subject is tried against: the content of a frame that dispatched it — the
    /// parent's, not what the subject itself matched, which is the answer rather than the
    /// question. The cursor's frame when the subject was tried there, else where it first
    /// matched, else where it was first tried at all (a template that never matches is exactly
    /// the one worth experimenting with); failing all of it, the cursor's content, then the
    /// document's sample.
    private String seedText(final String templateId) {
        final TraceModel trace = host.trace();
        if (trace != null && templateId != null) {
            for (final Attempt attempt : trace.attempts(host.cursor())) {
                if (attempt.getTemplateId().equals(templateId)) {
                    return contentOr(trace, host.cursor(), null);
                }
            }
            final List<Frame> matches = trace.matches(templateId);
            if (!matches.isEmpty()) {
                return contentOr(trace, matches.get(0).getParentId(), () -> fallback(trace));
            }
            final long tried = trace.firstTriedIn(templateId);
            if (tried >= 0) {
                return contentOr(trace, tried, () -> fallback(trace));
            }
        }
        return fallback(trace);
    }

    /// A frame's content, or what the supplier says when it has none.
    private String contentOr(final TraceModel trace, final long frameId, final Supplier<String> otherwise) {
        final String content = trace.has(frameId)
                ? trace.content(frameId)
                : null;
        if (content != null && !content.isEmpty()) {
            chosenEncoding = trace.encodingOf(frameId);
            return content;
        }
        return otherwise == null
                ? fallback(trace)
                : otherwise.get();
    }

    /// The cursor's content - the whole input at the document - then a pasted sample.
    private String fallback(final TraceModel trace) {
        if (trace != null && trace.has(host.cursor())) {
            final String content = trace.content(host.cursor());
            if (content != null && !content.isEmpty()) {
                chosenEncoding = trace.encodingOf(host.cursor());
                return content;
            }
        }
        chosenEncoding = null;
        return host.getSample() == null
                ? ""
                : host.getSample();
    }

    public void onSample() {
        rerun.update();
    }

    /// Keep a regex's group shown alone, by number, or [RegexController#NO_GROUP] for none: a
    /// click on it in the pattern or its row.
    public void isolate(final int group) {
        isolatedGroup = group;
        isolatedLabel = null;
        paint();
    }

    /// Show a regex's group alone while the pointer is on it in the pattern or its row, or with
    /// [RegexController#NO_GROUP], the group a click keeps, if any, else every group.
    ///
    /// @param group The group.
    public void pointGroup(final int group) {
        pointedGroup = group;
        light();
    }

    /// @param onGroupPoint Told the group the pointer is on in the sample, `0` for a match
    ///                     outside any capturing group, and [RegexController#NO_GROUP] when it
    ///                     leaves.
    public void setOnGroupPoint(final IntConsumer onGroupPoint) {
        this.onGroupPoint = onGroupPoint;
    }

    private void light() {
        view.lightGroup(pointedGroup != RegexController.NO_GROUP
                ? pointedGroup
                : isolatedGroup);
    }

    /// Isolate a group by its label (null for none): the tree's selection.
    public void isolate(final String label) {
        isolatedLabel = label;
        isolatedGroup = RegexController.NO_GROUP;
        paint();
    }

    private void run() {
        final Template template = experiment;
        final String sample = view.getSample();
        final String project = trialProject(template, sample);
        if (project == null) {
            return;
        }
        final ResourceKey file = readFromFile
                ? readFile
                : null;
        final String key = project + '\u0000' + sample + '\u0000' + seedEncoding + '\u0000' + (file != null
                ? file.getKey()
                : "");
        if (running) {
            // One request in flight; the edit that arrived meanwhile runs when this one lands.
            runAgain = true;
            return;
        }
        if (key.equals(requested)) {
            // Already tried: the trace held is this text's and this match's.
            paint();
            return;
        }
        requested = key;
        running = true;
        final ShapeshifterPreviewRequest request = file != null
                ? new ShapeshifterPreviewRequest(project, file)
                : new ShapeshifterPreviewRequest(project, sample, null, seedEncoding);
        restFactory
                .create(RESOURCE)
                .method(res -> res.preview(request))
                .onSuccess(result -> {
                    running = false;
                    if (runAgain) {
                        // Something moved meanwhile - the text, or the subject: this answer is not
                        // kept, so no repaint before the follow-up's draws it under the wrong
                        // template (design 59 E6), and the follow-up paints. Nor is it the answer
                        // held for its key, so the follow-up asks again even where nothing in the
                        // key moved (its review, H1)
                        runAgain = false;
                        requested = null;
                        run();
                        return;
                    }
                    trace = result;
                    progress = null;
                    if (matchedNowhere(result)) {
                        askProgress(template, sample);
                        return;
                    }
                    paint();
                })
                .onFailure(error -> {
                    running = false;
                    requested = null;
                    trace = null;
                    if (runAgain) {
                        runAgain = false;
                        run();
                    } else {
                        onStopped.accept(null);
                        view.showNothing("The sample could not be tried: " + error.getMessage());
                    }
                })
                .owner(this)
                .exec();
    }

    // The project the sample is tried with, or null where there is nothing to try, which has been
    // said: a read's experiment (design 50 step 4d), or the subject's match alone, a tree's with
    // every node labelled, so each node's stretch comes back as a group
    private String trialProject(final Template template, final String sample) {
        final String why;
        if (readTrial != null) {
            // A read is tried only on what is pasted, or the file chosen, for it: with none, the
            // sample asks for one
            why = (readFromFile
                    ? readFile == null
                    : sample.isEmpty())
                    ? ""
                    : null;
        } else if (template == null) {
            why = "";
        } else if (!SampleTrial.tries(template.match())) {
            why = SampleTrial.nothingToTry(template.match());
        } else {
            why = null;
        }
        if (why != null) {
            trace = null;
            requested = null;
            onStopped.accept(null);
            view.showNothing(why);
            return null;
        }
        return ProjectText.print(readTrial != null
                ? readTrial
                : Templates.treeExperiment(host.getProject(), template));
    }

    /// The sample as the trace read it: matches, their groups, and where the template was tried.
    private void paint() {
        if (trace == null) {
            return;
        }
        // A sample that could not be read, as a file no longer held, is no fault of the read, and
        // says so whether or not the project compiled (design 59 E8)
        if (!trace.isSampleRead() || !trace.isCompiled()) {
            final StringBuilder why = new StringBuilder();
            for (final ShapeshifterMessage message : trace.getMessages()) {
                why.append(why.length() == 0
                        ? ""
                        : "; ").append(message.getText());
            }
            onStopped.accept(null);
            view.showNothing((!trace.isSampleRead()
                    ? ""
                    : readTrial != null
                            ? "The read cannot be tried: "
                            : "The match does not compile: ") + why);
            return;
        }
        final String text = trace.getInput();
        final List<Mark> marks = new ArrayList<>();
        final List<Sample.Row> rows = new ArrayList<>();
        int tried = 0;
        for (final Attempt attempt : trace.getAttempts()) {
            if (attempt.getParentFrameId() == TraceModel.ROOT) {
                tried++;
                if (!attempt.isMatched() && attempt.getContentOffset() >= 0) {
                    // Quiet: a place the template was tried and did not match is no failure on a
                    // trial, and red is kept for one (ruled 2026-11-20)
                    marks.add(new Mark(Mark.Kind.TRIED, -1, -1, null, attempt.getContentOffset(),
                            attempt.getContentOffset(), null, "Tried here; no match"));
                }
            }
        }
        // Every match is counted; one is marked where it has a place (SampleTrial.place). A record
        // a reader found is placed where it lies, and what it holds is not shown (design 42 §9c,
        // F-Q2): its fields have no place, nor has any group of a match that is no slice.
        final int matches = SampleTrial.matches(trace.getFrames());
        for (final Frame frame : trace.getFrames()) {
            if (frame.getParentId() != TraceModel.ROOT) {
                continue;
            }
            final SampleTrial.Place place = SampleTrial.place(frame);
            if (place == null) {
                continue;
            }
            final int from = place.from();
            // Ruled, as $0: the whole match is a group here, with its colour in the groups list
            // (ruled 2026-11-20), where the Design tab draws a match only when it is pointed at
            marks.add(new Mark(Mark.Kind.MATCH, frame.getId(), -1, frame.getTemplateId(), from,
                    from + place.length(), colour, (readTrial != null
                    ? "Record "
                    : "Match ") + frame.getMatchIndex(), true));
            final List<Sample.Cell> cells = new ArrayList<>();
            // A read's trial lists each record with its fields, which have no place in the sample
            if (place.slice() || readTrial != null) {
                addGroups(marks, cells, text, frame, groupsOf(frame.getId()), place.slice());
            }
            rows.add(new Sample.Row(frame.getMatchIndex(), from, place.length(), cells));
        }
        final String got = matches == 0
                ? addProgress(marks, text)
                : null;
        drawn = got != null
                ? progress
                : trace;
        if (matches > 0) {
            onStopped.accept(null);
        }
        marks.sort(Mark.OUTER_FIRST);
        // Where a tree stopped says more than where it was tried, and the bar has room for one. A
        // run that ended in an error, as a reader's that cannot read the sample does, says why
        // over the sample, where the place it was tried and failed is marked: the trial's
        // messages reach nowhere else
        view.showMatches(text, marks, rows, readTrial != null
                        ? SampleTrial.records(matches)
                        : SampleTrial.summary(matches, tried, got),
                SampleTrial.failure(trace.getMessages()));
        light();
    }


    // A tree, with a sequence at its root, that compiled and matched nowhere: it can be asked how
    // far it got
    private boolean matchedNowhere(final ShapeshifterTrace result) {
        if (!result.isCompiled() || experiment == null
            || !(experiment.match() instanceof MatchExpression.Pattern pattern)
            || Templates.sequenceItems(pattern.node()) == null) {
            return false;
        }
        for (final Frame frame : result.getFrames()) {
            if (frame.getParentId() == TraceModel.ROOT) {
                return false;
            }
        }
        return true;
    }

    // The sequence tried again one item shorter at a time (Templates.prefixExperiment), so the
    // sample can say how far it got: still one request in flight, so the answer is the trace's
    private void askProgress(final Template template, final String sample) {
        final String project = ProjectText.print(Templates.prefixExperiment(host.getProject(), template));
        running = true;
        restFactory
                .create(RESOURCE)
                .method(res -> res.preview(new ShapeshifterPreviewRequest(project, sample, null, seedEncoding)))
                .onSuccess(result -> {
                    running = false;
                    progress = result.isCompiled()
                            ? result
                            : null;
                    settle();
                })
                .onFailure(error -> {
                    running = false;
                    progress = null;
                    settle();
                })
                .owner(this)
                .exec();
    }

    // The trace and its progress are in: paint them, or run again for what moved meanwhile
    private void settle() {
        if (runAgain) {
            runAgain = false;
            run();
        } else {
            paint();
        }
    }

    /// Show a tree's node alone while the pointer is on it, or with null, the node selected, if
    /// any (design 44 §4a).
    ///
    /// @param label The label the node's stretch is reported under ([PatternNodes#reportedLabel]).
    public void pointLabel(final String label) {
        if (!Objects.equals(label, pointedLabel)) {
            pointedLabel = label;
            paint();
        }
    }

    /// @param onStopped Told the path of the node a tree that matched nowhere stopped at, after
    ///                  every trial; null when it matched, or there is nothing to say.
    public void setOnStopped(final Consumer<String> onStopped) {
        this.onStopped = onStopped;
    }

    // The label shown alone: the node pointed at, else the node or label selected
    private String shownLabel() {
        return pointedLabel != null
                ? pointedLabel
                : isolatedLabel;
    }

    // A frame's groups as marks and, for the detail, cells: a trial label's only while its node
    // is shown alone, and never in the detail, which lists what the author named. A frame that is
    // no slice of the sample, a record a read found, has nowhere to place its groups, whatever
    // offset the trace gives them within the record, so they are listed and not marked
    private void addGroups(final List<Mark> marks, final List<Sample.Cell> cells, final String text,
                           final Frame frame, final List<Group> groups, final boolean slice) {
        final int from = frame.getContentOffset();
        final String shown = shownLabel();
        for (final Group group : groups) {
            if (group.getIndex() <= 0) {
                continue;
            }
            final boolean trial = PatternNodes.isTrialLabel(group.getName());
            final boolean placed = slice && group.getContentOffset() != ShapeshifterTrace.NOT_A_SLICE;
            final int start = from + group.getContentOffset();
            if (!trial && cells != null) {
                final String value = placed
                        ? text.substring(Math.min(start, text.length()),
                        Math.min(start + group.getContentLength(), text.length()))
                        : null;
                cells.add(new Sample.Cell(group.getIndex(), group.getName(), value,
                        hues.hue(group.getIndex(), group.getName()), isolated(group)));
            }
            // A regex's group is shown alone by lighting it (Sample#lightGroup), and every
            // capture is drawn; a tree's node by drawing only its spans
            final boolean drawn = shown == null
                    ? !trial
                    : shown.equals(group.getName());
            if (placed && drawn) {
                // Ruled, because in this pane every capture is the current level's: there is
                // one pattern and no hierarchy to be below (design 18 §5.11.2). A node the author
                // did not name has no colour of its own: it is named by pointing at it.
                marks.add(new Mark(trial
                        ? Mark.Kind.NODE
                        : Mark.Kind.CAPTURE, frame.getId(), group.getIndex(), null, start,
                        start + group.getContentLength(), trial
                        ? null
                        : hues.hue(group.getIndex(), group.getName()),
                        groupTitle(group), true));
            }
        }
    }

    // What a group is called on its mark: the author's name for it, the node a trial label was
    // given to, or its number
    private String groupTitle(final Group group) {
        if (PatternNodes.isTrialLabel(group.getName())
            && experiment != null && experiment.match() instanceof MatchExpression.Pattern pattern) {
            final PatternNode node = PatternNodes.get(pattern.node(), PatternNodes.pathOfTrialLabel(group.getName()));
            return node == null
                    ? "a node"
                    : Templates.describe(node);
        }
        return group.getName() == null
                ? "$" + group.getIndex()
                : group.getName();
    }

    // How far a tree that matched nowhere got, at the first place any of its leading runs matched:
    // that run's stretch and its nodes' marked, and a stop where the next node failed. Null when
    // there is nothing to say; else the line for the sample's bar.
    private String addProgress(final List<Mark> marks, final String text) {
        final List<PatternNode> items = experiment != null && experiment.match() instanceof MatchExpression.Pattern p
                ? Templates.sequenceItems(p.node())
                : null;
        if (progress == null || items == null) {
            onStopped.accept(null);
            return null;
        }
        // The run that held the most of the sequence, anywhere; of two as long, the earlier
        Frame furthest = null;
        int count = 0;
        for (final Frame frame : progress.getFrames()) {
            if (frame.getParentId() != TraceModel.ROOT || frame.getContentOffset() == ShapeshifterTrace.NOT_A_SLICE) {
                continue;
            }
            final int held = prefixCount(frame.getTemplateId());
            if (held > count || (held == count && furthest != null
                                 && frame.getContentOffset() < furthest.getContentOffset())) {
                furthest = frame;
                count = held;
            }
        }
        if (count <= 0 || count >= items.size()) {
            onStopped.accept(null);
            return null;
        }
        final int from = furthest.getContentOffset();
        final int to = from + furthest.getContentLength();
        final String next = Templates.describe(items.get(count));
        marks.add(new Mark(Mark.Kind.MATCH, furthest.getId(), -1, null, from, to, colour,
                "Its first " + count + " of " + items.size() + " nodes matched here", true));
        marks.add(new Mark(Mark.Kind.GAP, -1, -1, null, Math.min(to, text.length()), Math.min(to, text.length()),
                null, "Stopped here: " + next + " did not match"));
        final List<Group> groups = new ArrayList<>();
        for (final Group group : progress.getGroups()) {
            if (group.getFrameId() == furthest.getId()) {
                groups.add(group);
            }
        }
        addGroups(marks, null, text, furthest, groups, true);
        onStopped.accept(PatternNodes.path(new int[]{count}));
        return "stopped at " + next + ", node " + (count + 1) + " of " + items.size();
    }

    // How many of the sequence's items a run of the prefix trial held, from its template's id
    // (Templates.prefixId); 0 for an id that is not one of the runs
    private int prefixCount(final String templateId) {
        final String stem = Templates.prefixId(experiment, 0);
        final String prefix = stem.substring(0, stem.length() - 1);
        if (templateId == null || !templateId.startsWith(prefix)) {
            return 0;
        }
        try {
            return Integer.parseInt(templateId.substring(prefix.length()));
        } catch (final NumberFormatException e) {
            return 0;
        }
    }

    private List<Group> groupsOf(final long frameId) {
        final List<Group> out = new ArrayList<>();
        for (final Group group : trace.getGroups()) {
            if (group.getFrameId() == frameId) {
                out.add(group);
            }
        }
        return out;
    }

    private boolean isolated(final Group group) {
        return isolatedGroup != RegexController.NO_GROUP
                ? group.getIndex() == isolatedGroup
                : isolatedLabel != null && isolatedLabel.equals(group.getName());
    }

}
