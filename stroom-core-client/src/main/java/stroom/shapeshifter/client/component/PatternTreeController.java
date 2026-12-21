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

import stroom.alert.client.event.AlertEvent;
import stroom.alert.client.event.ConfirmEvent;
import stroom.dispatch.client.RestFactory;
import stroom.shapeshifter.client.model.PatternItem;
import stroom.shapeshifter.client.model.PatternNodes;
import stroom.shapeshifter.client.model.Patterns;
import stroom.shapeshifter.client.model.ProjectHost;
import stroom.shapeshifter.client.model.ProjectText;
import stroom.shapeshifter.client.model.Templates;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.PatternNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.shared.ShapeshifterLibrary;
import stroom.shapeshifter.shared.ShapeshifterPatternRequest;
import stroom.shapeshifter.shared.ShapeshifterResource;
import stroom.svg.shared.SvgImage;
import stroom.widget.button.client.Toolbar;
import stroom.widget.button.client.ToolbarButton;
import stroom.widget.component.client.Contexts;
import stroom.widget.component.client.Controller;
import stroom.widget.util.client.MouseUtil;

import com.google.gwt.core.client.GWT;
import com.google.gwt.safehtml.shared.SafeHtml;
import com.google.gwt.safehtml.shared.SafeHtmlBuilder;
import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.web.bindery.event.shared.EventBus;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/// The pattern tree form (design 18 §10, design 43 §4): a nested node editor over the design 38
/// vocabulary. The tree is rendered as nested rows — click selects, double-click edits — and
/// a toolbar over it acts on the selection: add a child, add after, wrap, edit, remove, unwrap,
/// up and down, and (design 44 §3) extract to the project's library and inline from it. Every
/// action is a rewrite through [PatternNodes] and lands on the host as a replacement of
/// the [Subject]: a template's match, or a part of the library. Beside the tree: the
/// regex the tree means, printed live by the engine (`print`), and what a `ref`
/// can name — the project's parts, then the standard library — read-only. Every node kind the
/// vocabulary has is reachable from the rows, so there is no wire form here: the Source tab is
/// the document's, and the tree is edited as a tree.
public class PatternTreeController
        extends Controller
        implements MatchEditorController.MatchForm {

    // From Contexts.READ_ONLY: true until the document says otherwise, so a
    // controller with no owner fails closed rather than editable.
    private boolean readOnly = true;

    private final PatternTree view;

    private static final ShapeshifterResource RESOURCE = GWT.create(ShapeshifterResource.class);

    private final RestFactory restFactory;
    private final Provider<PatternNodeEditController> nodeEditorProvider;
    private final ToolbarButton addChildButton;
    private final ToolbarButton addAfterButton;
    private final ToolbarButton wrapButton;
    private final ToolbarButton editButton;
    private final ToolbarButton removeButton;
    private final ToolbarButton unwrapButton;
    private final ToolbarButton upButton;
    private final ToolbarButton downButton;
    private final ToolbarButton extractButton;
    private final ToolbarButton inlineButton;
    private final Provider<NameEditorController> namePromptProvider;

    private ProjectHost host;
    private Subject subject;
    private PatternNode root;
    private int[] selected = new int[0];
    private Consumer<String> onLabelSelect;
    private Consumer<String> onLabelPoint = label -> {
    };
    // The node a trial that matched nowhere stopped at, or null
    private String stopped;
    // Whether a node's text is open in place
    private boolean editing;
    private ShapeshifterLibrary library;
    private boolean libraryRequested;
    private String printed;

    @Inject
    public PatternTreeController(final EventBus eventBus,
                                final PatternTree view,
                                final RestFactory restFactory,
                                final Provider<PatternNodeEditController> nodeEditorProvider,
                                final Provider<NameEditorController> namePromptProvider) {
        super(eventBus);
        this.view = view;
        initWidget(view);
        watch(Contexts.READ_ONLY, readOnly -> this.readOnly = readOnly);
        view.setOnSelect(this::onSelect);
        view.setOnOpen(this::onOpen);
        this.restFactory = restFactory;
        this.nodeEditorProvider = nodeEditorProvider;
        this.namePromptProvider = namePromptProvider;
        // Four groups, add, change, arrange and the library, each named shortly for where the
        // user's toolbar preference shows text (ruled 2026-11-20)
        final Toolbar toolbar = view.getToolbar();
        addChildButton = toolbar.button(SvgImage.ADD, "Add a child to the selected node", "Add a child", () -> {
        });
        addAfterButton = toolbar.button(SvgImage.ADD_BELOW, "Add after the selected node", "Add after", () -> {
        });
        wrapButton = toolbar.button(SvgImage.OPERATOR, "Wrap the selected node in a container", "Wrap", () -> {
        });
        toolbar.separator();
        editButton = toolbar.button(SvgImage.EDIT, "Edit the selected node, all of it", "Edit", () -> {
        });
        removeButton = toolbar.button(SvgImage.DELETE, "Remove the selected node and what it holds", "Remove",
                () -> {
                });
        unwrapButton = toolbar.button(SvgImage.COLLAPSE_UP,
                "Unwrap: the selected container replaced by what it holds", "Unwrap", () -> {
                });
        toolbar.separator();
        upButton = toolbar.button(SvgImage.UP, "Move up among its siblings", "Move up", () -> {
        });
        downButton = toolbar.button(SvgImage.DOWN, "Move down among its siblings", "Move down", () -> {
        });
        toolbar.separator();
        extractButton = toolbar.button(SvgImage.LINK,
                "Extract to the library: the node becomes a named part, and a ref to it stays here",
                "Extract to the library", () -> {
                });
        inlineButton = toolbar.button(SvgImage.UNLINK, "Inline: the part the ref names, in its place", "Inline",
                () -> {
                });
        view.setOnPoint(path -> onLabelPoint.accept(path == null
                ? null
                : reportedLabel(PatternNodes.path(path))));
        view.setOnAdd(this::onAdd);
        enableButtons();
        own(addChildButton.addClickHandler(e -> {
            if (MouseUtil.isPrimary(e)) {
                onAddChild();
            }
        }));
        own(addAfterButton.addClickHandler(e -> {
            if (MouseUtil.isPrimary(e)) {
                onAddAfter();
            }
        }));
        own(wrapButton.addClickHandler(e -> {
            if (MouseUtil.isPrimary(e)) {
                onWrap();
            }
        }));
        own(extractButton.addClickHandler(e -> {
            if (MouseUtil.isPrimary(e)) {
                onExtract();
            }
        }));
        own(inlineButton.addClickHandler(e -> {
            if (MouseUtil.isPrimary(e)) {
                onInline();
            }
        }));
        own(editButton.addClickHandler(e -> {
            if (MouseUtil.isPrimary(e)) {
                onEdit();
            }
        }));
        own(removeButton.addClickHandler(e -> {
            if (MouseUtil.isPrimary(e)) {
                onRemove();
            }
        }));
        own(unwrapButton.addClickHandler(e -> {
            if (MouseUtil.isPrimary(e)) {
                onUnwrap();
            }
        }));
        own(upButton.addClickHandler(e -> {
            if (MouseUtil.isPrimary(e)) {
                onMove(-1);
            }
        }));
        own(downButton.addClickHandler(e -> {
            if (MouseUtil.isPrimary(e)) {
                onMove(1);
            }
        }));

    }


    public void setHost(final ProjectHost host) {
        this.host = host;
    }

    /// Told the label of the node selected, or null: the sample isolates it (design 44 §2).
    public void setOnLabelSelect(final Consumer<String> onLabelSelect) {
        this.onLabelSelect = onLabelSelect;
    }

    @Override
    public void setTemplate(final String id) {
        setSubject(new Subject() {
            @Override
            public String key() {
                return id;
            }

            @Override
            public String name() {
                final Template template = host.template(id);
                return template == null
                        ? ""
                        : template.name();
            }

            @Override
            public PatternNode node() {
                final Template template = host.template(id);
                return template != null && template.match() instanceof MatchExpression.Pattern pattern
                        ? pattern.node()
                        : null;
            }

            @Override
            public Project with(final Project project, final PatternNode node) {
                final Template template = Templates.byId(project, id);
                return template == null
                        ? project
                        : Templates.replace(project, Templates.withMatch(template, new MatchExpression.Pattern(node)));
            }

            @Override
            public SafeHtml heading() {
                return headingOf("Pattern tree", "composition: a sequence, a choice or a repeat over parts, "
                                               + "and refs to the library");
            }
        });
    }

    /// Edit a part of the project's library (design 44 §3).
    public void setPattern(final String name) {
        setSubject(new Subject() {
            @Override
            public String key() {
                return Patterns.rowId(name);
            }

            @Override
            public String name() {
                return name;
            }

            @Override
            public PatternNode node() {
                return host.getProject() == null
                        ? null
                        : host.getProject().patterns().get(name);
            }

            @Override
            public Project with(final Project project, final PatternNode node) {
                return Patterns.define(project, name, node);
            }

            @Override
            public SafeHtml heading() {
                return headingOf("Pattern part " + name, "defined once here; any template's tree names it with "
                                                       + "ref, and so may another part");
            }

            @Override
            public boolean triesEveryNode() {
                return false;
            }
        });
    }

    /// The section heading over the tree, as the other forms of the workbench head theirs.
    private static SafeHtml headingOf(final String title, final String note) {
        return new SafeHtmlBuilder()
                .appendEscaped(title)
                .appendHtmlConstant(" <span class=\"workbench-form__heading-note\">(")
                .appendEscaped(note)
                .appendHtmlConstant(")</span>")
                .toSafeHtml();
    }

    private void setSubject(final Subject next) {
        if (subject == null || !next.key().equals(subject.key())) {
            selected = new int[0];
            // The mark was the last subject's; this one's trial says its own
            stopped = null;
            view.setStopped(null);
        }
        this.subject = next;
        final PatternNode node = next.node();
        if (node == null) {
            return;
        }
        root = node;
        if (PatternNodes.get(root, selected) == null) {
            selected = new int[0];
        }
        view.setHeading(next.heading());
        view.setError(null);
        showLibrary();
        render();
        printRegex();
        if (!libraryRequested) {
            loadLibrary();
        }
    }

    // ---- selection and the toolbar ----

    public void onSelect(final String path) {
        selected = PatternNodes.path(path);
        final PatternNode node = PatternNodes.get(root, selected);
        if (node == null) {
            selected = new int[0];
        }
        // The boxes are left where they are: a double click's second click must land on the box
        // its first did
        view.select(PatternNodes.path(selected));
        enableButtons();
        if (onLabelSelect != null) {
            // Any node, labelled or not, marks what it matched (design 44 §4a)
            onLabelSelect.accept(reportedLabel(selected));
        }
    }

    /// Selects the node a label is reported under, as a click on the node does: a click on what
    /// it matched in the sample (ruled 2026-11-20). The node already selected is let go, the root
    /// selected in its place, as a click on a regex's group kept shown lets that go.
    ///
    /// @param label The label, or null for the root, whose stretch is the whole match.
    public void selectLabel(final String label) {
        if (root == null) {
            return;
        }
        final int[] path = label == null
                ? new int[0]
                : PatternNodes.pathOfLabel(root, label);
        if (path != null) {
            onSelect(PatternNodes.path(Arrays.equals(path, selected)
                    ? new int[0]
                    : path));
        }
    }

    /// Opened, a double click: a node with one text is edited in place (ruled 2026-11-20), and
    /// any other in the dialog.
    public void onOpen(final String path) {
        onSelect(path);
        final PatternNode node = PatternNodes.get(root, selected);
        final String text = node == null
                ? null
                : PatternNodes.inlineText(node);
        if (text == null || readOnly) {
            onEdit();
            return;
        }
        final int[] at = selected;
        editing = view.edit(PatternNodes.path(at), text, taken -> {
            editing = false;
            if (taken.isEmpty()) {
                // As the dialog refuses it: a node of one text is nothing without it
                view.setError("A " + Templates.describe(PatternNodes.bare(node)).split(" ")[0]
                              + " needs its text; it is left as it was");
                render();
            } else if (taken.equals(text)) {
                render();
            } else {
                view.setError(null);
                apply(PatternNodes.replace(root, at, PatternNodes.withInlineText(node, taken)), at);
            }
        }, () -> {
            editing = false;
            render();
        });
    }

    // What the node at a path is reported under in the sample's trial: a template's tree is
    // tried with every node labelled, a library part's only with its own labels
    private String reportedLabel(final int[] path) {
        return root == null || subject == null
                ? null
                : PatternNodes.reportedLabel(root, path, subject.triesEveryNode());
    }

    /// Told the label of the node the pointer is on, or null when it leaves: the sample marks what
    /// that node matched while it is there (design 44 §4a).
    ///
    /// @param onLabelPoint The handler.
    public void setOnLabelPoint(final Consumer<String> onLabelPoint) {
        this.onLabelPoint = onLabelPoint;
    }

    /// Marks the node matching stopped at, where the tree matched nowhere (design 44 §4a).
    ///
    /// @param path The node's path, or null for none.
    public void markStopped(final String path) {
        if (!Objects.equals(path, stopped)) {
            stopped = path;
            view.setStopped(path);
            // Drawn now, unless a node's text is open in place: drawing would take the field
            // from under the keyboard, so the mark waits for the redraw its taking makes
            if (root != null && !editing) {
                render();
            }
        }
    }

    // The add line: what was typed, a regex, exploded into the nodes it is and added after the
    // selected node; the last of them is selected, so the next fragment follows it
    private void onAdd(final String text) {
        final PatternNode node = root == null
                ? null
                : PatternNodes.get(root, selected);
        if (node == null || readOnly) {
            return;
        }
        final int[] at = selected;
        final PatternNode before = root;
        final Subject on = subject;
        restFactory
                .create(RESOURCE)
                .method(res -> res.explode(new ShapeshifterPatternRequest(text, false, false)))
                .onSuccess(result -> {
                    // Only onto the tree it was typed against: one edited, or another shown,
                    // meanwhile is not where it was meant to go
                    if (root != before || subject != on || readOnly) {
                        view.setError("Not added: the tree changed while it was read; press Enter again");
                        return;
                    }
                    final PatternNode added;
                    try {
                        added = ProjectText.parsePatternNode(result.getText());
                    } catch (final RuntimeException e) {
                        view.setError("Not added: " + e.getMessage());
                        return;
                    }
                    final PatternNodes.Placed placed = PatternNodes.addAfter(root, at, added);
                    view.setError(null);
                    apply(placed.root(), placed.last());
                    view.clearAdd();
                })
                .onFailure(error -> view.setError("Not added: " + error.getMessage()))
                .owner(this)
                .exec();
    }

    private void enableButtons() {
        final boolean editable = host != null && !readOnly && root != null;
        final PatternNode node = root == null
                ? null
                : PatternNodes.get(root, selected);
        final boolean container = node != null && PatternNodes.isContainer(node);
        final boolean hasParent = selected.length > 0;
        view.setAddEnabled(editable && node != null);
        addChildButton.setEnabled(editable && container);
        addAfterButton.setEnabled(editable && node != null);
        wrapButton.setEnabled(editable && node != null);
        editButton.setEnabled(editable && node != null);
        removeButton.setEnabled(editable && node != null);
        unwrapButton.setEnabled(editable && container && PatternNodes.children(node).size() == 1);
        extractButton.setEnabled(editable && node != null);
        inlineButton.setEnabled(editable && node != null && host.getProject() != null
                                && PatternNodes.bare(node) instanceof PatternNode.Ref ref
                                && host.getProject().patterns().containsKey(ref.name()));
        upButton.setEnabled(editable && hasParent && selected[selected.length - 1] > 0);
        downButton.setEnabled(editable && hasParent
                              && selected[selected.length - 1]
                                 < PatternNodes.children(PatternNodes.get(root, PatternNodes.parent(selected))).size()
                                   - 1);
    }

    private void onAddChild() {
        final PatternNode parent = PatternNodes.get(root, selected);
        if (parent == null || !PatternNodes.isContainer(parent) || readOnly) {
            return;
        }
        final int[] parentPath = selected;
        final int index = PatternNodes.children(parent).size();
        newNode("New Node", null, node -> {
            apply(PatternNodes.insert(root, parentPath, index, node), PatternNodes.child(parentPath, index));
        });
    }

    private void onAddAfter() {
        final PatternNode node = PatternNodes.get(root, selected);
        if (node == null || readOnly) {
            return;
        }
        if (selected.length == 0) {
            // Beside the root: the root becomes a sequence of itself and the new node.
            newNode("New Node", null, added -> apply(
                    new PatternNode.Sequence(List.of(root, added)), new int[]{1}));
            return;
        }
        final int[] parentPath = PatternNodes.parent(selected);
        final int index = selected[selected.length - 1] + 1;
        newNode("New Node", null, added -> apply(
                PatternNodes.insert(root, parentPath, index, added), PatternNodes.child(parentPath, index)));
    }

    private void onWrap() {
        final PatternNode node = PatternNodes.get(root, selected);
        if (node == null || readOnly) {
            return;
        }
        final int[] path = selected;
        newNode("Wrap Node", node, wrapper -> {
            if (!PatternNodes.isContainer(wrapper)) {
                AlertEvent.fireWarn(this, "A " + Templates.describe(wrapper) + " holds nothing; choose a container",
                        null);
                return;
            }
            apply(PatternNodes.replace(root, path, wrapper), path);
        });
    }

    private void onEdit() {
        final PatternNode node = PatternNodes.get(root, selected);
        if (node == null || readOnly) {
            return;
        }
        final int[] path = selected;
        final PatternNodeEditController editor = nodeEditorProvider.get();
        editor.setLibrary(host.getProject(), library);
        editor.read(node, null);
        editor.show(this, "Edit Node", e -> {
            if (e.isOk()) {
                final PatternNode edited = editor.write();
                if (edited != null) {
                    apply(PatternNodes.replace(root, path, edited), path);
                    e.hide();
                } else {
                    // Nothing was written, so the dialog stays open — and its OK button has to come back
                    // out of its busy state, or the alert leaves it spinning for good.
                    e.reset();
                }
            } else {
                e.hide();
            }
        });
    }

    private void onRemove() {
        final PatternNode node = PatternNodes.get(root, selected);
        if (node == null || readOnly) {
            return;
        }
        final int[] path = selected;
        final int held = PatternNodes.children(node).size();
        if (held == 0) {
            remove(path);
            return;
        }
        final String message = "Remove " + Templates.describe(node) + " and the " + held + (held == 1
                ? " node"
                : " nodes") + " it holds?";
        ConfirmEvent.fire(this, message, ok -> {
            if (ok) {
                remove(path);
            }
        });
    }

    private void remove(final int[] path) {
        final PatternNode next = PatternNodes.remove(root, path);
        if (next == null) {
            // The root itself: a tree needs a node, so the root becomes the placeholder.
            apply(PatternNodes.PLACEHOLDER, new int[0]);
        } else {
            apply(next, path.length == 0
                    ? path
                    : PatternNodes.parent(path));
        }
    }

    private void onUnwrap() {
        final PatternNode node = PatternNodes.get(root, selected);
        if (node == null || readOnly) {
            return;
        }
        try {
            apply(PatternNodes.unwrap(root, selected), selected);
        } catch (final IllegalArgumentException e) {
            AlertEvent.fireWarn(this, e.getMessage(), null);
        }
    }

    private void onMove(final int by) {
        if (selected.length == 0 || readOnly) {
            return;
        }
        final PatternNode next = PatternNodes.move(root, selected, by);
        if (next != root) {
            final int[] path = Arrays.copyOf(selected, selected.length);
            path[path.length - 1] += by;
            apply(next, path);
        }
    }

    /// Open the node dialog for a new node; a body pre-fills what a container will wrap.
    private void newNode(final String caption, final PatternNode body,
                         final java.util.function.Consumer<PatternNode> then) {
        final PatternNodeEditController editor = nodeEditorProvider.get();
        editor.setLibrary(host.getProject(), library);
        editor.read(null, body);
        editor.show(this, caption, e -> {
            if (e.isOk()) {
                final PatternNode node = editor.write();
                if (node != null) {
                    then.accept(node);
                    e.hide();
                } else {
                    // Nothing was written, so the dialog stays open — and its OK button has to come back
                    // out of its busy state, or the alert leaves it spinning for good.
                    e.reset();
                }
            } else {
                e.hide();
            }
        });
    }

    /// Hand a rewritten tree to the host and select a path in it.
    private void apply(final PatternNode next, final int[] select) {
        apply(host.getProject(), next, select);
    }

    /// Hand a rewritten tree to the host, on a project rewritten with it, and select a path.
    private void apply(final Project base, final PatternNode next, final int[] select) {
        if (subject == null || base == null) {
            return;
        }
        selected = select;
        host.replace(subject.with(base, next));
    }

    /// The selected node becomes a part of the library, named here, and a ref to it stays in its place.
    private void onExtract() {
        final PatternNode node = PatternNodes.get(root, selected);
        final Project project = host.getProject();
        if (node == null || project == null || readOnly) {
            return;
        }
        if (subject.key().equals(Patterns.rowId(subject.name())) && selected.length == 0) {
            AlertEvent.fireWarn(this, "This is the part itself; extract a node within it", null);
            return;
        }
        final int[] path = selected;
        final List<String> taken = new ArrayList<>(project.patterns().keySet());
        if (library != null) {
            for (final ShapeshifterLibrary.Entry entry : library.getEntries()) {
                taken.add(entry.getName());
            }
        }
        namePromptProvider.get().prompt(this,
                "Extract to Library", "pattern part", Patterns.HELP, "", taken, name -> apply(
                Patterns.define(project, name, Patterns.part(node)), Patterns.extract(root, path, name), path));
    }

    /// The part a ref names, in the ref's place.
    private void onInline() {
        final Project project = host.getProject();
        if (project == null || readOnly) {
            return;
        }
        final PatternNode next = Patterns.inline(root, selected, project.patterns());
        if (next != root) {
            apply(next, selected);
        }
    }

    // ---- rendering ----

    private void render() {
        final List<PatternItem> items = new ArrayList<>();
        collect(items, root, new int[0], null);
        view.setTree(items, PatternNodes.path(selected));
        enableButtons();
    }

    /// The tree flattened parents-first, which is the order the layout needs to build itself.
    private void collect(final List<PatternItem> items,
                         final PatternNode node,
                         final int[] path,
                         final String parentPath) {
        final String here = PatternNodes.path(path);
        final List<PatternNode> children = PatternNodes.children(node);
        items.add(new PatternItem(here, parentPath, Templates.describe(node), !children.isEmpty()));
        for (int i = 0; i < children.size(); i++) {
            collect(items, children.get(i), PatternNodes.child(path, i), here);
        }
    }

    private void printRegex() {
        final String text = ProjectText.printPatternNode(root);
        final String library = ProjectText.printPatterns(host.getProject());
        // The request is the tree and the library its refs name: a part changed by undo or the
        // Source tab changes the regex as surely as the tree does (design 59 E18)
        final String asked = text + '\u0000' + library;
        if (asked.equals(printed)) {
            return;
        }
        printed = asked;
        restFactory
                .create(RESOURCE)
                .method(res -> res.print(new ShapeshifterPatternRequest(text, false, false, library)))
                .onSuccess(result -> {
                    if (asked.equals(printed)) {
                        view.setRegex(result.getText());
                    }
                })
                .onFailure(error -> {
                    if (asked.equals(printed)) {
                        view.setRegex("— " + error.getMessage());
                    }
                })
                .owner(this)
                .exec();
    }

    /// What a ref may name: the project's own parts first (design 44 §3), then the standard entries.
    private void showLibrary() {
        final SafeHtmlBuilder sb = new SafeHtmlBuilder();
        sb.appendHtmlConstant("<table class=\"pattern-tree__library\">");
        final Project project = host.getProject();
        if (project != null) {
            for (final Map.Entry<String, PatternNode> part : project.patterns().entrySet()) {
                sb.appendHtmlConstant("<tr><td class=\"pattern-tree__library-name\">")
                        .appendEscaped(part.getKey())
                        .appendHtmlConstant("</td><td class=\"pattern-tree__pattern-text\">")
                        .appendEscaped(Templates.describe(part.getValue()))
                        .appendHtmlConstant("</td><td class=\"pattern-tree__library-whose\">project</td></tr>");
            }
        }
        if (library != null) {
            for (final ShapeshifterLibrary.Entry entry : library.getEntries()) {
                sb.appendHtmlConstant("<tr><td class=\"pattern-tree__library-name\">")
                        .appendEscaped(entry.getName())
                        .appendHtmlConstant("</td><td class=\"pattern-tree__pattern-text\">")
                        .appendEscaped(entry.getRegex())
                        .appendHtmlConstant("</td><td class=\"pattern-tree__library-whose\"></td></tr>");
            }
        }
        sb.appendHtmlConstant("</table>");
        view.setLibrary(sb.toSafeHtml());
    }

    private void loadLibrary() {
        libraryRequested = true;
        restFactory
                .create(RESOURCE)
                .method(ShapeshifterResource::library)
                .onSuccess(result -> {
                    library = result;
                    showLibrary();
                })
                .onFailure(error -> {
                    libraryRequested = false;
                    view.setError("The standard library could not be fetched: " + error.getMessage());
                })
                .owner(this)
                .exec();
    }

    /// What the tree edits (design 44 §3): a template's match, or a part of the project's
    /// library. Read live from the host, so every refresh sees the model; written as a rewrite
    /// of a project, so an edit that also touches the library is one replacement.
    public interface Subject {

        /// Distinct across subjects: a template's id, or a part's row id.
        String key();

        String name();

        /// The tree, or null when the subject no longer holds one.
        PatternNode node();

        /// The project with this subject's tree replaced.
        Project with(Project project, PatternNode node);

        /// What to say over the tree.
        SafeHtml heading();

        /// Whether the sample's trial labels every node of this tree (design 44 §4a): a
        /// template's tree it does; a library part is tried through a ref to it, and reports
        /// only the labels its author gave.
        default boolean triesEveryNode() {
            return true;
        }
    }

}
