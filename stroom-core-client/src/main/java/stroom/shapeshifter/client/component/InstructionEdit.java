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

import stroom.shapeshifter.client.model.Modes;
import stroom.shapeshifter.client.model.ReadForms;
import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.shared.ShapeshifterFormats;
import stroom.widget.button.client.Button;
import stroom.widget.button.client.LinkButton;
import stroom.widget.component.client.Component;
import stroom.widget.form.client.FormGroup;
import stroom.widget.form.client.TextArea;
import stroom.widget.form.client.TextBox;
import stroom.widget.selection.client.SelectionBox;
import stroom.widget.text.client.Label;
import stroom.widget.tickbox.client.TickBox;

import com.google.gwt.core.client.GWT;
import com.google.gwt.dom.client.Element;
import com.google.gwt.event.dom.client.KeyCodes;
import com.google.gwt.event.dom.client.KeyDownEvent;
import com.google.gwt.event.logical.shared.ValueChangeEvent;
import com.google.gwt.uibinder.client.UiBinder;
import com.google.gwt.uibinder.client.UiField;
import com.google.gwt.user.client.ui.FlowPanel;
import com.google.gwt.user.client.ui.Widget;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/// One instruction's fields, generic on purpose: five text fields, two flags, one multi-line, a
/// severity, a dispatch, a condition and the wire form, each labelled and shown by the
/// controller per kind. One view for every kind beats a view each.
///
/// It is shown **in the card list, in place of the card it edits** (design 47 D), not in a
/// dialog: the kind first, then the kind's fields beside it, wrapping as they need. What it
/// holds is a draft until it is taken — Enter in a field, Ctrl+Enter in an area, or OK — and
/// Escape or Cancel drops it.
public class InstructionEdit extends Component {

    private static final Binder BINDER = GWT.create(Binder.class);

    // The formats the read may be picked from, by name, in the server's order
    private final Map<String, ShapeshifterFormats.Format> formats = new LinkedHashMap<>();
    // The field of each option the picked format asks for, by name
    private final Map<String, Widget> optionFields = new LinkedHashMap<>();
    // What each format's option fields last held, by format, the read's own from when it was shown
    private final Map<String, Map<String, String>> valuesByFormat = new LinkedHashMap<>();
    // The format whose option fields are made, or null for none
    private String shownFormat;
    // Whether the server has said which formats it has: until then no format is said to be unknown
    private boolean formatsKnown;
    private boolean readShown;
    private Consumer<String> onKind;
    private Runnable onCommit = () -> {
    };
    private Runnable onCancel = () -> {
    };
    private Runnable onReadOrMode = () -> {
    };
    private Runnable onTry = () -> {
    };
    private Runnable onDeclare = () -> {
    };
    private Runnable onFieldTyped = () -> {
    };
    private Consumer<String> onSubscript = subscript -> {
    };

    @UiField
    FlowPanel form;
    @UiField
    LinkButton declare;
    @UiField
    FlowPanel subscripts;
    @UiField
    Button ok;
    @UiField
    Button cancel;
    @UiField
    SelectionBox<String> kind;
    @UiField
    Label note;
    @UiField
    FormGroup kindGroup;
    @UiField
    FormGroup field4Group;
    @UiField
    TextBox field4;
    @UiField
    FormGroup choiceGroup;
    @UiField
    SelectionBox<String> choice;
    @UiField
    FormGroup field0Group;
    @UiField
    TextBox field0;
    @UiField
    FormGroup field1Group;
    @UiField
    TextBox field1;
    @UiField
    FormGroup field2Group;
    @UiField
    TextBox field2;
    @UiField
    FormGroup field3Group;
    @UiField
    TextBox field3;
    @UiField
    FormGroup flag0Group;
    @UiField
    TickBox flag0;
    @UiField
    FormGroup flag1Group;
    @UiField
    TickBox flag1;
    @UiField
    FormGroup multiGroup;
    @UiField
    TextArea multi;
    @UiField
    FormGroup modeGroup;
    @UiField
    SelectionBox<String> mode;
    @UiField
    Label modeNote;
    @UiField
    FormGroup readGroup;
    @UiField
    SelectionBox<String> readFormat;
    @UiField
    Label readNote;
    @UiField
    FormGroup routeGroup;
    @UiField
    TextBox route;
    @UiField
    FlowPanel readOptions;
    @UiField
    LinkButton tryRead;
    @UiField
    FormGroup severityGroup;
    @UiField
    SelectionBox<Severity> severity;
    @UiField
    FormGroup dispatchGroup;
    @UiField
    SelectionBox<Dispatch> dispatch;
    @UiField
    FormGroup conditionGroup;
    @UiField
    ClauseListPanel condition;
    @UiField
    FormGroup sortGroup;
    @UiField
    SortListPanel sort;
    @UiField
    FormGroup wireGroup;
    @UiField
    TextArea wire;

    public InstructionEdit() {
        initWidget(BINDER.createAndBindUi(this));
        // A mode named `default` is not the templates with no mode, and must not read as them
        mode.setDisplayValueFunction(Modes::label);
        // The kind picker leads whatever else is ordered: a list asked to come first comes
        // after it, not above it.
        kindGroup.addStyleName("edit-form__group--first");
        kind.addValueChangeHandler(event -> onKindChange(event));
        severity.setDisplayValueFunction(s -> s.name().toLowerCase(Locale.ROOT));
        severity.addItems(Severity.values());
        dispatch.setNonSelectString("project's");
        dispatch.setDisplayValueFunction(d -> d.name().toLowerCase(Locale.ROOT));
        dispatch.addItems(Dispatch.values());
        readFormat.setNonSelectString(NO_READ);
        readFormat.setDisplayValueFunction(name -> formats.containsKey(name)
                ? name
                : name + " (not in this Stroom)");
        readFormat.addValueChangeHandler(event -> {
            remember();
            showFormat();
            onReadOrMode.run();
        });
        mode.addValueChangeHandler(event -> onReadOrMode.run());
        onEnter(route);
        condition.setEmptyText("(no clauses yet)");
        sort.setEmptyText("(walked in the order the entries are in)");
        declare.setOnClick(() -> onDeclare.run());
        tryRead.setOnClick(() -> onTry.run());
        ok.setOnClick(() -> onCommit.run());
        cancel.setOnClick(() -> onCancel.run());
        // Enter takes the draft from a one-line field. Only from those: Enter in a selection
        // box opens its list, and in an area it is a line break, where Ctrl+Enter takes it.
        for (int i = 0; i < FIELD_COUNT; i++) {
            field(i).addKeyDownHandler(event -> {
                if (event.getNativeKeyCode() == KeyCodes.KEY_ENTER) {
                    event.preventDefault();
                    onCommit.run();
                }
            });
            // Any change to what a field holds, typed or not: a paste with the pointer, a drop
            // and an autofill change the text with no key pressed
            listenForInput(field(i).getElement());
        }
        multi.addKeyDownHandler(event -> onAreaKey(event));
        wire.addKeyDownHandler(event -> onAreaKey(event));
        // Escape from anywhere in the card. A list a selection box has open is not in the
        // card, so the Escape that closes it never arrives here.
        form.addDomHandler(event -> {
            if (event.getNativeKeyCode() == KeyCodes.KEY_ESCAPE) {
                event.preventDefault();
                event.stopPropagation();
                onCancel.run();
            }
        }, KeyDownEvent.getType());
    }

    private static final int FIELD_COUNT = 5;
    // What the read's picker calls no read
    private static final String NO_READ = "none";
    // What a true-or-false option's picker calls leaving it out
    private static final String DEFAULT_OPTION = "default";

    private native void listenForInput(Element field) /*-{
        var self = this;
        field.addEventListener('input', function () {
            self.@stroom.shapeshifter.client.component.InstructionEdit::onFieldInput()();
        });
    }-*/;

    private void onFieldInput() {
        onFieldTyped.run();
    }

    private void onAreaKey(final KeyDownEvent event) {
        if (event.getNativeKeyCode() == KeyCodes.KEY_ENTER
            && (event.isControlKeyDown() || event.isMetaKeyDown())) {
            event.preventDefault();
            onCommit.run();
        }
    }

    /// Offers to declare the name a variable binds, or offers nothing.
    ///
    /// @param name The name to offer, or null for no offer.
    public void setDeclare(final String name) {
        declare.setVisible(name != null);
        if (name != null) {
            declare.setText("declare " + name + " here");
            declare.setTitle("Declare " + name + " on this template, as a scalar");
        }
    }

    /// Offers what may follow the Select to say which of a list's entries it reads, or nothing.
    ///
    /// @param offered The subscripts, in order; empty for none.
    public void setSubscripts(final List<String> offered) {
        subscripts.clear();
        for (final String subscript : offered) {
            final LinkButton add = new LinkButton(subscript);
            add.addStyleName("add-button instruction-edit__subscript");
            add.setTitle("Add " + subscript + " after the name, to say which of the list's entries is read");
            add.setOnClick(() -> onSubscript.accept(subscript));
            subscripts.add(add);
        }
        subscripts.setVisible(!offered.isEmpty());
    }

    /// Sets what is told when an offer made by [#setSubscripts] is taken.
    ///
    /// @param onSubscript Told the subscript taken.
    public void setOnSubscript(final Consumer<String> onSubscript) {
        this.onSubscript = onSubscript;
    }

    /// @param onDeclare Told when the offer to declare is taken.
    public void setOnDeclare(final Runnable onDeclare) {
        this.onDeclare = onDeclare;
    }

    /// @param onFieldTyped Told whenever what one of the one-line fields holds changes.
    public void setOnFieldTyped(final Runnable onFieldTyped) {
        this.onFieldTyped = onFieldTyped;
    }

    /// @param onCommit Told when the draft is to be taken: Enter in a field, or OK.
    public void setOnCommit(final Runnable onCommit) {
        this.onCommit = onCommit;
    }

    /// @param onCancel Told when the draft is to be dropped: Escape, or Cancel.
    public void setOnCancel(final Runnable onCancel) {
        this.onCancel = onCancel;
    }

    /// Puts the keyboard in the first field the kind has, which is what an author opening a
    /// card has come to change; in the kind box when the kind has no field of that sort.
    public void focusFirst() {
        for (int i = 0; i < FIELD_COUNT; i++) {
            if (fieldGroup(i).isVisible()) {
                field(i).setFocus(true);
                return;
            }
        }
        if (multiGroup.isVisible()) {
            multi.setFocus(true);
        } else if (wireGroup.isVisible()) {
            wire.setFocus(true);
        } else {
            kind.focus();
        }
    }

    /// Puts the keyboard in the kind box and opens its list: what clicking a card's kind asks
    /// for.
    public void chooseKind() {
        kind.focus();
        kind.open();
    }


    private void onKindChange(final ValueChangeEvent<String> e) {
        if (onKind != null) {
            onKind.accept(e.getValue());
        }
    }

    private FormGroup fieldGroup(final int index) {
        switch (index) {
            case 0:
                return field0Group;
            case 1:
                return field1Group;
            case 2:
                return field2Group;
            case 3:
                return field3Group;
            default:
                return field4Group;
        }
    }

    private TextBox field(final int index) {
        switch (index) {
            case 0:
                return field0;
            case 1:
                return field1;
            case 2:
                return field2;
            case 3:
                return field3;
            default:
                return field4;
        }
    }

    public String getKind() {
        return kind.getValue();
    }

    /// @param kinds The kinds the card can be, in the order they are offered.
    public void setKinds(final List<String> kinds) {
        kind.clear();
        kind.addItems(kinds);
    }

    public void setKind(final String value) {
        kind.setValue(value, false);
    }

    /// Told when the instruction's kind is chosen.
    ///
    /// @param onKind The handler.
    public void setOnKind(final Consumer<String> onKind) {
        this.onKind = onKind;
    }

    public void setModes(final List<String> modes) {
        final String current = mode.getValue();
        mode.clear();
        mode.setNonSelectString(Template.DEFAULT_MODE);
        mode.addItems(modes);
        mode.setValue(current, false);
    }

    public String getMode() {
        final String value = mode.getValue();
        return value == null
                ? ""
                : value;
    }

    public void setMode(final String value) {
        mode.setValue(value == null || value.isEmpty()
                ? null
                : value, false);
    }

    public void setModeVisible(final boolean visible) {
        modeGroup.setVisible(visible);
    }

    /// Told when the mode or the read's format is picked, either of which may change what is said
    /// beneath the mode.
    ///
    /// @param onReadOrMode The handler.
    public void setOnReadOrMode(final Runnable onReadOrMode) {
        this.onReadOrMode = onReadOrMode;
    }

    /// Told when the read is to be tried on a sample.
    ///
    /// @param onTry The handler.
    public void setOnTry(final Runnable onTry) {
        this.onTry = onTry;
    }

    /// Says beneath the mode where the read and the mode's templates disagree.
    ///
    /// @param note What is said, or null for nothing.
    public void setModeNote(final String note) {
        modeNote.setText(note == null
                ? ""
                : note);
        modeNote.setVisible(note != null);
    }

    /// Shows or hides the read's form: its format, and the route and options the format takes.
    ///
    /// @param visible Whether the card is a dispatch, which may read.
    public void setReadVisible(final boolean visible) {
        readShown = visible;
        showReadFields();
    }

    /// The formats the read may be picked from, as the server says it has them. The format picked
    /// stays picked, and what its fields hold is kept: a read shown before the formats arrived
    /// gets the fields its format asks for, filled from the read.
    ///
    /// @param offered The formats, in the order to offer them.
    public void setFormats(final List<ShapeshifterFormats.Format> offered) {
        remember();
        final String picked = readFormat.getValue();
        formats.clear();
        for (final ShapeshifterFormats.Format format : offered) {
            formats.put(format.getName(), format);
        }
        formatsKnown = true;
        // Clearing takes the item for no read with the rest
        readFormat.clear();
        readFormat.setNonSelectString(NO_READ);
        readFormat.addItems(formats.keySet());
        if (picked != null && !formats.containsKey(picked)) {
            readFormat.addItem(picked);
        }
        readFormat.setValue(picked);
        showFormat();
    }

    /// Shows a read in the form: its format picked, its route in the box and each option's value
    /// in its field. A format not offered is offered too, said to be none this Stroom has once the
    /// formats are known.
    ///
    /// @param format    The format, or null for no read.
    /// @param routeText The route as the box shows it, empty for the records the format starts with.
    /// @param values    The options' values by name.
    public void setRead(final String format, final String routeText, final Map<String, String> values) {
        valuesByFormat.clear();
        if (format != null) {
            valuesByFormat.put(format, new LinkedHashMap<>(values));
            if (!readFormat.getItems().contains(format)) {
                readFormat.addItem(format);
            }
        }
        readFormat.setValue(format);
        route.setText(routeText);
        showFormat();
    }

    /// The format the read's picker holds.
    ///
    /// @return The format's name, or null for no read.
    public String getReadFormat() {
        return readFormat.getValue();
    }

    /// The route the read's box holds, whether or not the format picked takes one.
    ///
    /// @return The route as typed.
    public String getRoute() {
        return route.getText();
    }

    /// What the read's option fields hold: for the format picked, each option by name, its field's
    /// text, or for a true-or-false option the value picked, empty for the format's default.
    ///
    /// @return The values, empty where the format has no fields shown.
    public Map<String, String> getReadOptions() {
        return optionValues();
    }

    // What the fields shown hold, kept for their format, so that a format picked again, or the
    // formats arriving, finds them as they were left
    private void remember() {
        if (shownFormat != null) {
            valuesByFormat.put(shownFormat, optionValues());
        }
    }

    // A field per option of the format picked, holding what it was last given, made whether or not
    // the read is shown, so that what it holds outlasts the card's kind changed and changed back
    private void showFormat() {
        final ShapeshifterFormats.Format format = pickedFormat();
        readOptions.clear();
        optionFields.clear();
        shownFormat = null;
        if (format != null) {
            addOptionFields(format, valuesByFormat.getOrDefault(format.getName(), Map.of()));
            shownFormat = format.getName();
        }
        showReadFields();
    }

    // The route where the format picked takes one, its options, or a note where this Stroom is
    // known to have no such format: each only while the read is shown
    private void showReadFields() {
        final ShapeshifterFormats.Format format = pickedFormat();
        readGroup.setVisible(readShown);
        readNote.setVisible(readShown && formatsKnown && readFormat.getValue() != null && format == null);
        routeGroup.setVisible(readShown && format != null && format.isTakesRoute());
        readOptions.setVisible(readShown);
        // A read of a format this Stroom has can be tried; one it does not have cannot be run
        tryRead.setVisible(readShown && format != null);
    }

    private ShapeshifterFormats.Format pickedFormat() {
        final String name = readFormat.getValue();
        return name == null
                ? null
                : formats.get(name);
    }

    private void addOptionFields(final ShapeshifterFormats.Format format, final Map<String, String> values) {
        for (final ShapeshifterFormats.Option option : format.getOptions()) {
            final String value = values.getOrDefault(option.getName(), "");
            final FormGroup group = new FormGroup();
            group.addStyleName("instruction-edit__group");
            group.setLabel(option.getName());
            group.setHelpText(option.getHelp());
            group.setIdentity("ssInstrOption-" + option.getName());
            final Widget field = optionField(option.getType(), value);
            group.add(field);
            readOptions.add(group);
            optionFields.put(option.getName(), field);
        }
    }

    // A picker for a true-or-false option, the format's default first; a box checked as a whole
    // number for a number; and a box for any text
    private Widget optionField(final ShapeshifterFormats.OptionType type, final String value) {
        if (type == ShapeshifterFormats.OptionType.BOOLEAN) {
            final SelectionBox<String> picker = new SelectionBox<>();
            picker.addStyleName("w-100");
            picker.setNonSelectString(DEFAULT_OPTION);
            picker.addItems(ReadForms.TRUTHS);
            // A value written that is neither is offered as it is, and kept unless another is picked
            if (!value.isEmpty() && !ReadForms.TRUTHS.contains(value)) {
                picker.addItem(value);
            }
            picker.setValue(value.isEmpty()
                    ? null
                    : value);
            return picker;
        }
        final TextBox box = new TextBox();
        box.addStyleName("w-100");
        box.setText(value);
        if (type == ShapeshifterFormats.OptionType.INTEGER) {
            box.setInvalidReason(text -> text.trim().isEmpty() || ReadForms.wholeNumber(text.trim())
                    ? null
                    : "Must be a whole number");
        }
        onEnter(box);
        return box;
    }

    private Map<String, String> optionValues() {
        final Map<String, String> values = new LinkedHashMap<>();
        for (final Map.Entry<String, Widget> entry : optionFields.entrySet()) {
            if (entry.getValue() instanceof final SelectionBox<?> picker) {
                values.put(entry.getKey(), picker.getValue() == null
                        ? ""
                        : String.valueOf(picker.getValue()));
            } else {
                values.put(entry.getKey(), ((TextBox) entry.getValue()).getText());
            }
        }
        return values;
    }

    // Enter in a one-line box takes the draft, as in the card's other fields
    private void onEnter(final TextBox box) {
        box.addKeyDownHandler(event -> {
            if (event.getNativeKeyCode() == KeyCodes.KEY_ENTER) {
                event.preventDefault();
                onCommit.run();
            }
        });
    }

    public void setForced(final boolean forced) {
        kind.setEnabled(!forced);
    }

    /// Whether the multi-line area comes before the text fields rather than after them. A form
    /// whose substance is a list — an add's inputs, a string-join's values, a call's arguments —
    /// otherwise asks what the result is called before saying what it operates on, because the
    /// one view renders its fields first. The form is a flex column, so this is an order and not
    /// a rearrangement.
    ///
    /// @param first Whether the list leads.
    public void setMultiFirst(final boolean first) {
        multiGroup.setStyleName("edit-form__group--leads", first);
    }

    /// The choice box's items and value, for a field that is a closed set of words.
    ///
    /// @param items   The words to offer.
    /// @param value   The one chosen, or null.
    /// @param label   What the field is called.
    /// @param visible Whether the kind has one.
    public void setChoice(final List<String> items, final String value, final String label,
                          final boolean visible) {
        choice.clear();
        choice.addItems(items);
        choice.setValue(value, false);
        choiceGroup.setLabel(label);
        choiceGroup.setVisible(visible);
    }

    /// @return The word chosen, or null.
    public String getChoice() {
        return choice.getValue();
    }

    /// @param visible Whether the kind has a choice.
    public void setChoiceVisible(final boolean visible) {
        choiceGroup.setVisible(visible);
    }

    public String getField(final int index) {
        return field(index).getText();
    }

    public void setField(final int index, final String value) {
        field(index).setText(value);
    }

    public void setField(final int index, final String label, final String value, final boolean visible) {
        fieldGroup(index).setLabel(label);
        field(index).setText(value);
        fieldGroup(index).setVisible(visible);
    }

    public void setFieldLabel(final int index, final String label, final String help) {
        fieldGroup(index).setLabel(label);
        fieldGroup(index).setHelpText(help);
    }

    public void setFieldVisible(final int index, final boolean visible) {
        fieldGroup(index).setVisible(visible);
    }

    /// @param index Which field.
    /// @param placeholder What the field says while it is empty, or an empty string for nothing.
    public void setFieldPlaceholder(final int index, final String placeholder) {
        field(index).setPlaceholder(placeholder);
    }

    public boolean getFlag(final int index) {
        return (index == 0
                ? flag0
                : flag1).getValue();
    }

    public void setFlag(final int index, final boolean value) {
        (index == 0
                ? flag0
                : flag1).setValue(value);
    }

    public void setFlag(final int index, final String label, final boolean value, final boolean visible) {
        (index == 0
                ? flag0Group
                : flag1Group).setLabel(label);
        setFlag(index, value);
        setFlagVisible(index, visible);
    }

    public void setFlagLabel(final int index, final String label) {
        (index == 0
                ? flag0Group
                : flag1Group).setLabel(label);
    }

    public void setFlagVisible(final int index, final boolean visible) {
        (index == 0
                ? flag0Group
                : flag1Group).setVisible(visible);
    }

    public String getMulti() {
        return multi.getText();
    }

    public void setMulti(final String value) {
        multi.setText(value);
    }

    public void setMulti(final String label, final String value, final boolean visible) {
        multiGroup.setLabel(label);
        multi.setText(value);
        multiGroup.setVisible(visible);
    }

    public void setMultiLabel(final String label) {
        multiGroup.setLabel(label);
    }

    public void setMultiVisible(final boolean visible) {
        multiGroup.setVisible(visible);
    }

    public Severity getSeverity() {
        return severity.getValue();
    }

    public void setSeverity(final Severity value) {
        severity.setValue(value, false);
    }

    public void setSeverity(final Severity value, final boolean visible) {
        setSeverity(value);
        severityGroup.setVisible(visible);
    }

    public void setSeverityVisible(final boolean visible) {
        severityGroup.setVisible(visible);
    }

    public Dispatch getDispatch() {
        return dispatch.getValue();
    }

    public void setDispatch(final Dispatch value) {
        dispatch.setValue(value, false);
    }

    public void setDispatch(final Dispatch value, final boolean visible) {
        setDispatch(value);
        dispatchGroup.setVisible(visible);
    }

    public void setDispatchVisible(final boolean visible) {
        dispatchGroup.setVisible(visible);
    }

    public ClauseListPanel getCondition() {
        return condition;
    }

    public SortListPanel getSort() {
        return sort;
    }

    public void setSortVisible(final boolean visible) {
        sortGroup.setVisible(visible);
    }

    public void setConditionVisible(final boolean visible) {
        conditionGroup.setVisible(visible);
    }

    public String getWire() {
        return wire.getText();
    }

    public void setWire(final String json) {
        wire.setText(json);
    }

    public boolean isWireVisible() {
        return wireGroup.isVisible();
    }

    public void setWireVisible(final boolean visible) {
        wireGroup.setVisible(visible);
    }

    public void setNote(final String text) {
        note.setText(text == null
                ? ""
                : text);
        note.setVisible(text != null);
    }

    interface Binder extends UiBinder<Widget, InstructionEdit> {

    }
}
