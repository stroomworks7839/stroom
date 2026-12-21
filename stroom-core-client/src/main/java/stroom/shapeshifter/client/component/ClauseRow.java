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

import stroom.shapeshifter.client.model.Clause;
import stroom.shapeshifter.client.model.Clause.Join;
import stroom.shapeshifter.client.model.Clause.Op;
import stroom.shapeshifter.config.Cast;
import stroom.widget.button.client.LinkButton;
import stroom.widget.form.client.TextBox;
import stroom.widget.selection.client.SelectionBox;
import stroom.widget.text.client.Label;

import com.google.gwt.core.client.GWT;
import com.google.gwt.event.dom.client.BlurEvent;
import com.google.gwt.event.dom.client.KeyCodes;
import com.google.gwt.event.dom.client.KeyDownEvent;
import com.google.gwt.event.logical.shared.ValueChangeEvent;
import com.google.gwt.uibinder.client.UiBinder;
import com.google.gwt.uibinder.client.UiField;
import com.google.gwt.user.client.ui.Composite;
import com.google.gwt.user.client.ui.Widget;

import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;

/// One clause of a condition: *and* · variable · *not* · operator · value · as · ✕. Commits when a field
/// is left.
public class ClauseRow extends Composite {

    private static final Binder BINDER = GWT.create(Binder.class);

    /// The negation box's one item; blank is an ordinary row.
    private static final String NOT = "not";

    @UiField
    Label joiner;
    @UiField
    SelectionBox<String> variable;
    @UiField
    SelectionBox<String> negated;
    @UiField
    SelectionBox<Op> op;
    @UiField
    TextBox value;
    @UiField
    SelectionBox<Cast> as;
    @UiField
    LinkButton remove;

    private final int index;
    private BiConsumer<Integer, Clause> onChange = (at, clause) -> {
    };
    private IntConsumer onRemove = at -> {
    };
    private Clause committed;

    public ClauseRow(final int index, final Clause clause, final Join join,
                          final List<String> names, final boolean enabled) {
        this.index = index;
        initWidget(BINDER.createAndBindUi(this));
        variable.addValueChangeHandler(event -> onVariable(event));
        negated.addValueChangeHandler(event -> onNegated(event));
        op.addValueChangeHandler(event -> onOp(event));
        value.addBlurHandler(event -> onValueBlur(event));
        value.addKeyDownHandler(event -> onValueKey(event));
        as.addValueChangeHandler(event -> onAs(event));
        remove.setOnClick(this::onRemoveClick);
        // The word between the rows is the join they were given, not a choice of its own: the
        // choice is made once, above them (design 46 §7.2 found that a condition is an and or an
        // or, never a mixture).
        joiner.setText(index == 0
                ? ""
                : (join == Join.ANY ? "or" : "and"));
        variable.setAllowTextEntry(true);
        variable.addItems(names);
        op.setDisplayValueFunction(Op::spelling);
        op.addItems(Op.values());
        as.setNonSelectString("as is");
        as.setDisplayValueFunction(c -> c.name().toLowerCase(Locale.ROOT));
        as.addItems(Cast.values());
        // Blank for the ordinary row, so the negation reads as an absence rather than a word the
        // author has to recognise as "off".
        negated.setNonSelectString(" ");
        negated.addItem(NOT);
        committed = clause;
        variable.setValue(clause.getVariable(), false);
        negated.setValue(clause.isNegated()
                ? NOT
                : null, false);
        op.setValue(clause.getOp(), false);
        value.setText(clause.getValue());
        as.setValue(clause.getAs(), false);
        showOp(clause.getOp());
        setEnabled(enabled);
    }

    /// Whether the row can be edited: a lock reaches a row already built (design 59 E12).
    ///
    /// @param enabled whether it can
    public void setEnabled(final boolean enabled) {
        variable.setEnabled(enabled);
        negated.setEnabled(enabled);
        op.setEnabled(enabled);
        value.setEnabled(enabled);
        as.setEnabled(enabled);
        remove.setVisible(enabled);
    }

    private void showOp(final Op current) {
        final boolean takesVariable = current != null && current.takesVariable();
        final boolean takesValue = current != null && current.takesValue();
        variable.setVisible(takesVariable);
        value.setVisible(takesValue);
        as.setVisible(current != null && current.isComparison());
    }

    private void onVariable(final ValueChangeEvent<String> e) {
        commit();
    }

    private void onNegated(final ValueChangeEvent<String> e) {
        commit();
    }

    private void onOp(final ValueChangeEvent<Op> e) {
        showOp(e.getValue());
        commit();
    }

    private void onValueBlur(final BlurEvent e) {
        commit();
    }

    private void onValueKey(final KeyDownEvent e) {
        if (e.getNativeKeyCode() == KeyCodes.KEY_ENTER) {
            e.preventDefault();
            commit();
        }
    }

    private void onAs(final ValueChangeEvent<Cast> e) {
        commit();
    }

    private void onRemoveClick() {
        onRemove.accept(index);
    }

    /// The row as it stands.
    public Clause getClause() {
        // With text entry allowed the text is the value: a pick writes it, and typing replaces it.
        return new Clause(variable.getText(), op.getValue(), value.getText(), as.getValue(),
                NOT.equals(negated.getValue()));
    }

    private void commit() {
        final Clause now = getClause();
        // Clause is a value and its equality is every field a row holds, the negation
        // included. A second comparison here is how the negation came to be left out of one of
        // them: the first version of this compared four fields of the five.
        if (now.equals(committed)) {
            return;
        }
        committed = now;
        onChange.accept(index, now);
    }

    /// Told when this row's clause changes, with the row's index and the clause it now holds.
    ///
    /// @param onChange The handler.
    public void setOnChange(final BiConsumer<Integer, Clause> onChange) {
        this.onChange = onChange;
    }

    /// Told when this row's remove is pressed, with the row's index.
    ///
    /// @param onRemove The handler.
    public void setOnRemove(final IntConsumer onRemove) {
        this.onRemove = onRemove;
    }

    interface Binder extends UiBinder<Widget, ClauseRow> {

    }
}
