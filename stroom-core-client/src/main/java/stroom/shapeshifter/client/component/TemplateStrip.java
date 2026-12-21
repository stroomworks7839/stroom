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

import stroom.shapeshifter.client.model.Instructions;
import stroom.shapeshifter.client.model.MatchKind;
import stroom.shapeshifter.client.model.MatchLine;
import stroom.shapeshifter.client.model.MatchRole;
import stroom.shapeshifter.config.Dispatch;
import stroom.widget.button.client.LinkButton;
import stroom.widget.component.client.Component;
import stroom.widget.form.client.TextBox;
import stroom.widget.layout.client.ScrollPane;
import stroom.widget.selection.client.SelectionBox;
import stroom.widget.text.client.Label;
import stroom.widget.util.client.ContentFocus;
import stroom.widget.util.client.CssProperties;

import com.google.gwt.core.client.GWT;
import com.google.gwt.core.client.Scheduler;
import com.google.gwt.dom.client.Document;
import com.google.gwt.dom.client.Element;
import com.google.gwt.event.dom.client.ClickEvent;
import com.google.gwt.event.dom.client.KeyCodes;
import com.google.gwt.event.dom.client.KeyDownEvent;
import com.google.gwt.event.logical.shared.ValueChangeEvent;
import com.google.gwt.uibinder.client.UiBinder;
import com.google.gwt.uibinder.client.UiField;
import com.google.gwt.user.client.ui.FlowPanel;
import com.google.gwt.user.client.ui.FocusPanel;
import com.google.gwt.user.client.ui.IsWidget;
import com.google.gwt.user.client.ui.SimplePanel;
import com.google.gwt.user.client.ui.Widget;

import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public class TemplateStrip extends Component {

    private Runnable onEditIdentity = () -> {
    };
    private Runnable onNameEnter = () -> {
    };
    private Runnable onNameCancel = () -> {
    };
    private Consumer<Dispatch> onModeDispatch = dispatch -> {
    };
    private Runnable onDispatchLink = () -> {
    };
    private Consumer<MatchRole> onRole = role -> {
    };
    private Runnable onOpenWorkbench = () -> {
    };
    private Runnable onOpenConditions = () -> {
    };
    // What decides which of the conditions, the declarations and the captures are shown
    private boolean matchShown = true;
    private boolean detailsShown = true;
    private boolean conditionsSet;
    private BiConsumer<MatchLine, Boolean> onMatch = (line, entered) -> {
    };
    private Consumer<String> onMatchTyped = pattern -> {
    };
    // What the match line would open on: null when the match has no one-line spelling, or
    // cannot be changed here.
    private MatchLine line;
    private boolean matchOpen;

    private static final Binder BINDER = GWT.create(Binder.class);


    @UiField
    Label title;
    @UiField
    ScrollPane scroll;
    @UiField
    Label chip;
    @UiField
    NameEdit name;
    @UiField
    SimplePanel settings;
    @UiField
    DefinitionList templates;
    @UiField
    FlowPanel dispatchLine;
    @UiField
    SelectionBox<Dispatch> dispatch;
    @UiField
    Label dispatchNote;
    @UiField
    LinkButton dispatchLink;
    @UiField
    Label mode;
    @UiField
    FlowPanel conditionsLine;
    @UiField
    FlowPanel builtWholeLine;
    @UiField
    FlowPanel builtWhole;
    @UiField
    FlowPanel keptLine;
    @UiField
    FlowPanel kept;
    @UiField
    FlowPanel roleLine;
    @UiField
    SelectionBox<MatchRole> role;
    @UiField
    Label roleNote;
    @UiField
    Label note;
    @UiField
    FlowPanel matchLine;
    @UiField
    FocusPanel matchChip;
    @UiField
    Label matchKind;
    @UiField
    FlowPanel matchEditor;
    @UiField
    SelectionBox<MatchKind> matchKindBox;
    @UiField
    TextBox matchField;
    @UiField
    FlowPanel delimiterFields;
    @UiField
    TextBox delimiterField;
    @UiField
    TextBox containerStartField;
    @UiField
    TextBox containerEndField;
    @UiField
    Label matchError;
    @UiField
    LinkButton workbench;
    @UiField
    Label matchSummary;
    @UiField
    Label conditionsLimits;
    @UiField
    FlowPanel addLine;
    @UiField
    LinkButton addConditions;
    @UiField
    LinkButton addDeclaration;
    @UiField
    LinkButton addCapture;
    @UiField
    SimplePanel content;
    @UiField
    DefinitionList declarations;
    @UiField
    DefinitionList captures;

    public TemplateStrip() {
        initWidget(BINDER.createAndBindUi(this));
        chip.addClickHandler(event -> onChip(event));
        name.setOnToggle(() -> editIdentity());
        name.setOnEnter(() -> onNameEnter.run());
        name.setOnCancel(() -> onNameCancel.run());
        templates.setRemovable(false);
        dispatch.setNonSelectString("project's");
        dispatch.setDisplayValueFunction(d -> d.name().toLowerCase(Locale.ROOT));
        dispatch.addItems(Dispatch.values());
        dispatch.addValueChangeHandler(event -> onModeDispatch.accept(event.getValue()));
        dispatchLink.setOnClick(() -> onDispatchLink.run());
        role.addValueChangeHandler(event -> onRole(event));
        matchChip.addClickHandler(event -> onMatchChip(event));
        matchChip.addKeyDownHandler(event -> {
            if (event.getNativeKeyCode() == KeyCodes.KEY_ENTER) {
                event.preventDefault();
                openMatch();
            }
        });
        workbench.setOnClick(() -> openWorkbench());
        // Enter in any of the line's fields takes it, and Escape anywhere in it puts it back.
        // The kind box's own Enter opens its list, so it is not one of the fields.
        for (final TextBox field : List.of(matchField, delimiterField, containerStartField, containerEndField)) {
            field.addKeyDownHandler(event -> {
                if (event.getNativeKeyCode() == KeyCodes.KEY_ENTER) {
                    event.preventDefault();
                    takeMatch(true);
                }
            });
        }
        matchEditor.addDomHandler(event -> {
            if (event.getNativeKeyCode() == KeyCodes.KEY_ESCAPE && matchOpen) {
                event.preventDefault();
                event.stopPropagation();
                closeMatch();
                matchChip.getElement().focus();
            }
        }, KeyDownEvent.getType());
        matchField.addKeyUpHandler(event -> {
            if (matchOpen) {
                onMatchTyped.accept(matchField.getText());
            }
        });
        matchKindBox.setDisplayValueFunction(MatchKind::label);
        matchKindBox.addItems(MatchLine.KINDS);
        matchKindBox.addValueChangeHandler(event -> onLineKind(event.getValue()));
        // Leaving the line takes what it holds, as doing anything else to a body takes the
        // card that is open in it. Moving between its own fields, or into the kind box's list,
        // is not leaving it.
        listenForLeaving(matchEditor.getElement());
        conditionsLimits.addClickHandler(event -> onConditionsLimits(event));
        addConditions.setOnClick(() -> onOpenConditions.run());
        addDeclaration.setOnClick(() -> declarations.add());
        addCapture.setOnClick(() -> captures.add());
        declarations.setOnShown(this::layoutSections);
        captures.setOnShown(this::layoutSections);
        role.setDisplayValueFunction(MatchRole::label);
        role.addItems(MatchRole.values());
    }


    private void onChip(final ClickEvent e) {
        editIdentity();
    }

    private void onRole(final ValueChangeEvent<MatchRole> e) {
        if (e.getValue() != null) {
            onRole.accept(e.getValue());
        }
    }

    private void onMatchChip(final ClickEvent e) {
        openMatch();
    }

    // The match, opened: one the line spells ([MatchLine#KINDS]) that can be changed is its
    // fields where it stands, and anything else is the workbench's.
    private void openMatch() {
        if (line == null) {
            openWorkbench();
        } else {
            editMatch();
        }
    }

    /// Opens the match where it stands, with the keyboard in it, if it is a kind the line spells
    /// and can be changed; otherwise does nothing.
    public void editMatch() {
        if (line == null || matchOpen) {
            return;
        }
        matchOpen = true;
        matchField.setText(line.pattern());
        delimiterField.setText(line.delimiter());
        containerStartField.setText(line.containerStart());
        containerEndField.setText(line.containerEnd());
        matchKindBox.setValue(line.kind(), false);
        matchChip.setVisible(false);
        matchKind.setVisible(false);
        matchEditor.setVisible(true);
        showLineKind(line.kind());
        if (line.kind() == MatchKind.REGEX) {
            onMatchTyped.accept(line.pattern());
        }
    }

    // Another kind chosen on the open line: its fields, with the keyboard in the first. A
    // delimiter's arrives selected, so typing replaces the newline it starts as. Put there once
    // the list has closed, since closing it gives the keyboard back to the box. A record is its
    // kind alone, so choosing it is taking it, as Enter takes the other kinds' fields, and the
    // keyboard goes where Enter would send it: the box it would go back to is hidden by then,
    // and a question about it takes the keyboard once shown.
    private void onLineKind(final MatchKind kind) {
        if (!matchOpen) {
            return;
        }
        if (kind == null) {
            // The box offers no "none": the line is still the kind it was
            matchKindBox.setValue(line.kind(), false);
            return;
        }
        showLineKind(kind);
        setMatchError(null);
        if (kind == MatchKind.PATH) {
            takeMatch(true);
            return;
        }
        Scheduler.get().scheduleDeferred(() -> {
            if (matchOpen) {
                focusLine(kind);
            }
        });
        if (kind == MatchKind.REGEX) {
            onMatchTyped.accept(matchField.getText());
        }
    }

    private void showLineKind(final MatchKind kind) {
        matchField.setVisible(kind == MatchKind.REGEX);
        delimiterFields.setVisible(kind == MatchKind.DELIMITER);
        focusLine(kind);
    }

    private void focusLine(final MatchKind kind) {
        if (kind == MatchKind.DELIMITER) {
            delimiterField.setFocus(true);
            delimiterField.selectAll();
        } else if (kind == MatchKind.PATH) {
            // No field: the keyboard stays on the kind
            matchKindBox.focus();
        } else {
            matchField.setFocus(true);
        }
    }

    /// @return What the open line holds: the kind chosen, and every field as it reads.
    public MatchLine getMatchLine() {
        final MatchKind opened = line == null
                ? MatchKind.REGEX
                : line.kind();
        return new MatchLine(opened, matchField.getText(), delimiterField.getText(),
                containerStartField.getText(), containerEndField.getText())
                .withKind(matchKindBox.getValue());
    }

    // Told by the browser when the keyboard leaves anything in the line, once the move is
    // complete: where it went is known by then.
    private void onFocusOut() {
        if (!matchOpen || matchKindBox.isOpen()
            || contains(matchEditor.getElement(), ContentFocus.activeElement())) {
            return;
        }
        takeMatch(false);
    }

    private static boolean contains(final Element container, final Element element) {
        return element != null && container.isOrHasChild(element);
    }

    private native void listenForLeaving(Element container) /*-{
        var self = this;
        container.addEventListener('focusout', function () {
            Promise.resolve().then(function () {
                self.@stroom.shapeshifter.client.component.TemplateStrip::onFocusOut()();
            });
        });
    }-*/;

    /// @return Whether the match is open as fields.
    public boolean isMatchOpen() {
        return matchOpen;
    }

    /// Puts the keyboard on the match as it reads at rest.
    public void focusMatch() {
        matchChip.getElement().focus();
    }

    /// Closes the match line, with no one told what it held: for its owner, which has taken what
    /// it held itself, or refused it. A line taken stays open until its owner says which, so a
    /// match refused is still there to be put right. Hiding it takes the keyboard from it, which
    /// would take it a second time, so it is closed before that.
    public void closeMatch() {
        matchOpen = false;
        matchEditor.setVisible(false);
        matchChip.setVisible(true);
        matchKind.setVisible(true);
        setMatchError(null);
    }

    /// Says what is wrong with the open line — a regex that does not compile, or a delimiter with
    /// nothing to split on — or that nothing is. The field of the kind
    /// shown is the one marked.
    ///
    /// @param error The reason, or null when nothing is wrong or nothing is open.
    public void setMatchError(final String error) {
        final boolean invalid = error != null && matchOpen;
        matchError.setText(invalid
                ? error
                : "");
        matchError.setVisible(invalid);
        final MatchKind kind = getMatchLine().kind();
        final TextBox marked = kind == MatchKind.DELIMITER
                ? delimiterField
                : matchField;
        for (final TextBox field : List.of(matchField, delimiterField)) {
            if (invalid && field == marked) {
                field.getElement().setAttribute("aria-invalid", "true");
            } else {
                field.getElement().removeAttribute("aria-invalid");
            }
        }
    }

    /// Puts the keyboard back in the open line, in the first field of the kind shown.
    public void focusOpenLine() {
        if (matchOpen) {
            focusLine(getMatchLine().kind());
        }
    }

    private void takeMatch(final boolean entered) {
        if (!matchOpen) {
            return;
        }
        onMatch.accept(getMatchLine(), entered);
    }

    private void onConditionsLimits(final ClickEvent e) {
        onOpenConditions.run();
    }

    // Which of the conditions, the declarations and the captures are shown, and which are a link on
    // the add line instead: a section is shown once it holds something (design 48 C1). Read
    // only, an empty one is not shown at all, as there is no way to add to it.
    private void layoutSections() {
        final boolean declarationsWere = declarations.isVisible();
        final boolean capturesWere = captures.isVisible();
        final boolean editable = declarations.isEnabled();
        final boolean conditionsShown = matchShown && conditionsSet;
        final boolean declarationsShown = detailsShown && !declarations.isEmpty();
        final boolean capturesShown = detailsShown && !captures.isEmpty();
        conditionsLine.setVisible(conditionsShown);
        builtWholeLine.setVisible(detailsShown && builtWhole.getWidgetCount() > 0);
        keptLine.setVisible(detailsShown && kept.getWidgetCount() > 0);
        declarations.setVisible(declarationsShown);
        captures.setVisible(capturesShown);
        addConditions.setVisible(editable && matchShown && !conditionsSet);
        addDeclaration.setVisible(editable && detailsShown && !declarationsShown);
        addCapture.setVisible(editable && detailsShown && !capturesShown);
        addLine.setVisible(addConditions.isVisible() || addDeclaration.isVisible() || addCapture.isVisible());
        keepFocus(declarations, addDeclaration, declarationsWere, declarationsShown);
        keepFocus(captures, addCapture, capturesWere, capturesShown);
    }

    // A section and its add link stand in for each other, so the keyboard goes from whichever
    // has just been hidden to the other: from `+ declaration` to the list's own add once the
    // first is made, and back when the last is removed. Deferred, because the dialog that made
    // the change hands the focus back to what opened it as it closes, after this runs, and that
    // is now hidden.
    private void keepFocus(final DefinitionList section,
                           final LinkButton add,
                           final boolean was,
                           final boolean shown) {
        if (was == shown || !isAttached()) {
            return;
        }
        final Element hidden = shown
                ? add.getElement()
                : section.getElement();
        Scheduler.get().scheduleDeferred(() -> {
            final Element active = ContentFocus.activeElement();
            if (active == null || contains(hidden, active)
                || active == getElement().getOwnerDocument().getBody()) {
                if (shown) {
                    section.focusAdd();
                } else if (add.isVisible()) {
                    add.getElement().focus();
                }
            }
        });
    }

    private void editIdentity() {
        onEditIdentity.run();
    }

    private void openWorkbench() {
        onOpenWorkbench.run();
    }

    /// @param titleText What is shown: `Template`, `Mode` or `Document`.
    /// @param colour Its colour, or null for none.
    /// @param nameText Its name.
    /// @param modeText What is said of its mode.
    /// @param noteText The note, which gives way when the strip is narrow.
    /// @param noteTitle The note's tooltip: what the note says, in full.
    public void setHeader(final String titleText, final String colour, final String nameText, final String modeText,
                          final String noteText, final String noteTitle) {
        title.setText(titleText);
        chip.setVisible(colour != null);
        if (colour != null) {
            // Document data, so it reaches CSS only as a colour (design 59 E10)
            CssProperties.set(chip.getElement(), "--chip__colour", Colours.safe(colour));
        }
        name.setName(nameText);
        mode.setText(modeText);
        note.setText(noteText);
        // The note is the part of the heading that gives way when the strip is narrow, so what
        // it says in full is on its tooltip
        note.setTitle(noteTitle);
    }

    // The match at rest, with the spaces it starts and ends with marked: at an edge there is
    // nothing beside a space to show that it is there. The marks are drawn behind the spaces, so
    // what is read, copied or searched for is the match itself.
    private void showSummary(final String summary) {
        int from = 0;
        while (from < summary.length() && summary.charAt(from) == ' ') {
            from++;
        }
        int to = summary.length();
        while (to > from && summary.charAt(to - 1) == ' ') {
            to--;
        }
        matchSummary.setText(summary.substring(from, to));
        if (from > 0) {
            matchSummary.getElement().insertFirst(spaces(summary.substring(0, from)));
        }
        if (to < summary.length()) {
            matchSummary.getElement().appendChild(spaces(summary.substring(to)));
        }
    }

    private static Element spaces(final String spaces) {
        final Element mark = Document.get().createSpanElement();
        mark.setClassName("template-strip__match-space");
        mark.setInnerText(spaces);
        return mark;
    }

    public void setRole(final boolean visible, final MatchRole value, final boolean enabled, final String note,
                        final boolean problem) {
        roleLine.setVisible(visible);
        // Never fires: the strip is set again after every edit, and a picker that answered its
        // own refresh would write the project back with each one.
        role.setValue(value, false);
        role.setEnabled(enabled);
        roleNote.setText(note);
        roleNote.setStyleName("template-strip__role-note " + (problem
                ? "workbench-form__error"
                : "edit-form__description"));
    }

    /// What the template matches, as the match line says it.
    ///
    /// @param kind The kind of match.
    /// @param summary The match, described.
    /// @param conditionsAndLimits The conditions and limits, described.
    /// @param conditioned Whether there are conditions or a limit: their line is shown only then.
    /// @param line What the line opens on, when the match is a kind the line spells and can be
    ///             changed here, in place; null when it is not, and the workbench is the way in.
    public void setMatch(final String kind, final String summary, final String conditionsAndLimits,
                         final boolean conditioned, final MatchLine line) {
        conditionsSet = conditioned;
        this.line = line;
        matchKind.setText(kind);
        showSummary(Instructions.oneLine(summary));
        matchSummary.setTitle(summary);
        matchChip.setTitle(line == null
                ? "Open the pattern workbench — editing, validation, groups, the plan"
                : "Click to change the match");
        conditionsLimits.setText(conditionsAndLimits);
        if (line == null && matchOpen) {
            // Read only now, or no longer a kind the line spells: there is nothing here to take
            closeMatch();
        }
        layoutSections();
    }

    /// @param editable Whether the name can be changed here.
    /// @param title What the edit button says it does.
    /// @param label What the name's field is for, for a screen reader.
    public void setNameEditable(final boolean editable, final String title, final String label) {
        name.setEditable(editable, title, label);
        chip.setStyleName("chip--editable", editable);
        chip.setTitle(editable
                ? title
                : "");
    }

    /// Shows the top of the template, its name first: what another template or mode being shown
    /// starts from, wherever the last was scrolled to.
    public void scrollToTop() {
        scroll.scrollToTop();
    }

    /// Opens the name as a field, with the keyboard in it.
    public void openName() {
        name.open();
    }

    /// Closes the name's field.
    public void closeName() {
        name.close();
    }

    /// @return Whether the name is open as a field.
    public boolean isNameOpen() {
        return name.isOpen();
    }

    /// @return What the name's field holds.
    public String getNameText() {
        return name.getText();
    }

    /// Puts the keyboard on the name's edit button.
    public void focusName() {
        name.focus();
    }

    /// @param widget The template's settings, shown under the title while it is being edited,
    ///               or null for none.
    public void setSettings(final IsWidget widget) {
        settings.setWidget(widget == null
                ? null
                : widget.asWidget());
        settings.setVisible(widget != null);
    }

    /// @return The list of a mode's templates.
    public DefinitionList getTemplates() {
        return templates;
    }

    /// @param visible Whether it is a mode that is shown, and so its templates that are listed.
    public void setTemplatesVisible(final boolean visible) {
        templates.setVisible(visible);
        dispatchLine.setVisible(visible);
    }

    /// How the mode that is shown is dispatched (design 47 C).
    ///
    /// @param value The strategy its dispatch sites share, or null for the project's.
    /// @param enabled Whether it can be set here: there are sites, they agree, and the project
    ///                can be changed.
    /// @param note What is true of its dispatch, said beside the picker.
    /// @param fullNote The same with every site named, for its tooltip.
    /// @param offer Whether to offer pointing the document's own dispatch at the mode.
    public void setModeDispatch(final Dispatch value, final boolean enabled, final String note,
                                final String fullNote, final boolean offer) {
        // Never fires: the strip is set again after every edit, and a picker that answered
        // its own refresh would write the project back with each one.
        dispatch.setValue(value, false);
        dispatch.setEnabled(enabled);
        dispatchNote.setText(note);
        // Every site, where the line names only the first
        dispatchNote.setTitle(fullNote);
        dispatchLink.setVisible(offer);
    }

    /// Puts the keyboard on the mode's dispatch picker.
    public void focusModeDispatch() {
        dispatch.focus();
    }

    /// @param onModeDispatch Told when the mode's strategy is chosen: the strategy, or null
    ///                       for the project's.
    public void setOnModeDispatch(final Consumer<Dispatch> onModeDispatch) {
        this.onModeDispatch = onModeDispatch;
    }

    /// @param onDispatchLink Told when dispatching from the document is asked for.
    public void setOnDispatchLink(final Runnable onDispatchLink) {
        this.onDispatchLink = onDispatchLink;
    }

    public void setMatchVisible(final boolean visible) {
        matchLine.setVisible(visible);
        matchShown = visible;
        layoutSections();
        if (!visible && matchOpen) {
            closeMatch();
        }
    }

    public void setContent(final IsWidget view) {
        content.setWidget(view == null
                ? null
                : view.asWidget());
        content.setVisible(view != null);
    }

    /// @return The section its declarations controller attaches to.
    public DefinitionList getDeclarations() {
        return declarations;
    }

    /// @return The section its captures controller attaches to.
    public DefinitionList getCaptures() {
        return captures;
    }

    /// What the template builds whole of its records, and why (design 51 step 5d), shown with its
    /// details where there is something to say.
    ///
    /// @param reasons A line for each reason: the nodes, then why.
    public void setBuiltWhole(final List<String> reasons) {
        reasons(builtWhole, reasons);
    }

    /// Why the template's records are kept as they stood (design 52 G1e), shown with its details
    /// where there is something to say.
    ///
    /// @param reasons A line for each reason.
    public void setKept(final List<String> reasons) {
        reasons(kept, reasons);
    }

    private void reasons(final FlowPanel into, final List<String> reasons) {
        into.clear();
        for (final String reason : reasons) {
            final Label line = new Label(reason);
            line.setStyleName("edit-form__description");
            into.add(line);
        }
        layoutSections();
    }

    /// @param visible Whether there is a template to list the declarations and captures of.
    public void setDetailsVisible(final boolean visible) {
        detailsShown = visible;
        layoutSections();
    }

    /// @param onOpenConditions Told when the conditions and limits are asked for: the workbench, open on
    ///                    them.
    public void setOnOpenConditions(final Runnable onOpenConditions) {
        this.onOpenConditions = onOpenConditions;
    }


    /// @param onEditIdentity Told when the name's edit button, the name or the chip is pressed.
    public void setOnEditIdentity(final Runnable onEditIdentity) {
        this.onEditIdentity = onEditIdentity;
    }

    /// @param onNameEnter Told when Enter is pressed in the name's field.
    public void setOnNameEnter(final Runnable onNameEnter) {
        this.onNameEnter = onNameEnter;
    }

    /// @param onNameCancel Told when Escape is pressed in the name's field.
    public void setOnNameCancel(final Runnable onNameCancel) {
        this.onNameCancel = onNameCancel;
    }

    /// @param onRole Told when role.
    public void setOnRole(final Consumer<MatchRole> onRole) {
        this.onRole = onRole;
    }

    /// @param onMatch Told when the match line is taken, with what it held and whether it was
    ///                taken with Enter rather than by the keyboard leaving it.
    public void setOnMatch(final BiConsumer<MatchLine, Boolean> onMatch) {
        this.onMatch = onMatch;
    }

    /// @param onMatchTyped Told what the match field holds when it is opened and as it is
    ///                     typed in, so the engine can be asked whether it compiles.
    public void setOnMatchTyped(final Consumer<String> onMatchTyped) {
        this.onMatchTyped = onMatchTyped;
    }

    /// @param onOpenWorkbench Told when openworkbench.
    public void setOnOpenWorkbench(final Runnable onOpenWorkbench) {
        this.onOpenWorkbench = onOpenWorkbench;
    }

    interface Binder extends UiBinder<Widget, TemplateStrip> {

    }
}
