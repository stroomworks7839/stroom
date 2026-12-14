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

import stroom.shapeshifter.client.model.GuardClause;
import stroom.shapeshifter.client.model.GuardClause.Join;
import stroom.widget.component.client.Component;
import stroom.widget.form.client.TextBox;
import stroom.widget.text.client.Label;
import stroom.widget.tickbox.client.TickBox;

import com.google.gwt.core.client.GWT;
import com.google.gwt.uibinder.client.UiBinder;
import com.google.gwt.uibinder.client.UiField;
import com.google.gwt.user.client.ui.FlowPanel;
import com.google.gwt.user.client.ui.IsWidget;
import com.google.gwt.user.client.ui.SimplePanel;
import com.google.gwt.user.client.ui.Widget;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/// A template's `conditions` and limits (design 51 §6.3, §6.5): the conditions' test as condition rows, its
/// let as a card list beneath them, shown once there is a test, and the limits, which may count
/// the parent's matches.
public class ConditionsAndLimits
        extends Component {

    private static final Binder BINDER = GWT.create(Binder.class);

    private BiConsumer<Integer, GuardClause> onClauseChange = (index, clause) -> {
    };
    private IntConsumer onClauseRemove = index -> {
    };
    private Runnable onClauseAdd = () -> {
    };
    private Consumer<String> onConditionsJson = json -> {
    };
    private LimitsChangeHandler limitsChangeHandler = (min, max, only, ofParent) -> {
    };

    @UiField
    ClauseListPanel clauses;
    @UiField
    Label error;
    @UiField
    FlowPanel letSection;
    @UiField
    SimplePanel let;
    @UiField
    TextBox min;
    @UiField
    TextBox max;
    @UiField
    TextBox only;
    @UiField
    TickBox ofParent;

    public ConditionsAndLimits() {
        initWidget(BINDER.createAndBindUi(this));
        min.addBlurHandler(event -> limitsChanged());
        max.addBlurHandler(event -> limitsChanged());
        only.addBlurHandler(event -> limitsChanged());
        ofParent.setOnChange(value -> limitsChanged());
        clauses.setOnChange((index, clause) -> onClauseChange.accept(index, clause));
        clauses.setOnRemove(index -> onClauseRemove.accept(index));
        clauses.setOnAdd(() -> onClauseAdd.run());
        clauses.setOnJson(json -> onConditionsJson.accept(json));
        clauses.setEmptyText("(no conditions — every match the pattern makes is taken)");
        setError(null);
    }

    private void limitsChanged() {
        limitsChangeHandler.onLimitsChange(min.getText(), max.getText(), only.getText(),
                Boolean.TRUE.equals(ofParent.getValue()));
    }

    @Override
    protected void onReadOnlyChange(final boolean readOnly) {
        clauses.setReadOnly(readOnly);
        min.setEnabled(!readOnly);
        max.setEnabled(!readOnly);
        only.setEnabled(!readOnly);
        ofParent.setEnabled(!readOnly);
    }

    /// @param names The names a clause may read.
    public void setNames(final List<String> names) {
        clauses.setNames(names);
    }

    /// @param list The test's rows.
    /// @param join How they are joined.
    public void setClauses(final List<GuardClause> list, final Join join) {
        clauses.setClauses(list, join);
    }

    public Join getJoin() {
        return clauses.getJoin();
    }

    /// @param onJoin Told when the join changes.
    public void setOnJoin(final Consumer<Join> onJoin) {
        clauses.setOnJoin(onJoin);
    }

    public List<GuardClause> getClauses() {
        return clauses.getClauses();
    }

    public boolean isWireForm() {
        return clauses.isWireForm();
    }

    /// @param json The test as its wire form, for a test the rows cannot say.
    public void setConditionsJson(final String json) {
        clauses.setJson(json);
    }

    /// @param view The let's card list.
    public void setLet(final IsWidget view) {
        let.setWidget(view.asWidget());
    }

    /// @param shown Whether the let is shown: only where there is a test for it to serve.
    public void setLetShown(final boolean shown) {
        letSection.setVisible(shown);
    }

    /// @param minText  The fewest, or blank.
    /// @param maxText  The most, or blank.
    /// @param onlyText The only matches, comma-separated, or blank.
    /// @param parent   Whether the only matches count the parent's.
    public void setLimits(final String minText, final String maxText, final String onlyText, final boolean parent) {
        min.setText(minText);
        max.setText(maxText);
        only.setText(onlyText);
        ofParent.setValue(parent);
    }

    /// @param text What is wrong, or null for nothing.
    public void setError(final String text) {
        error.setText(text == null
                ? ""
                : text);
        error.setVisible(text != null);
    }

    /// @param onClauseChange Told when a row of the test changes.
    public void setOnClauseChange(final BiConsumer<Integer, GuardClause> onClauseChange) {
        this.onClauseChange = onClauseChange;
    }

    /// @param onClauseRemove Told when a row of the test is removed.
    public void setOnClauseRemove(final IntConsumer onClauseRemove) {
        this.onClauseRemove = onClauseRemove;
    }

    /// @param onClauseAdd Told when a row is asked for.
    public void setOnClauseAdd(final Runnable onClauseAdd) {
        this.onClauseAdd = onClauseAdd;
    }

    /// @param onConditionsJson Told when the test's wire form is edited.
    public void setOnConditionsJson(final Consumer<String> onConditionsJson) {
        this.onConditionsJson = onConditionsJson;
    }

    /// @param limitsChangeHandler Told when a limit changes.
    public void setOnLimitsChange(final LimitsChangeHandler limitsChangeHandler) {
        this.limitsChangeHandler = limitsChangeHandler;
    }

    interface Binder extends UiBinder<Widget, ConditionsAndLimits> {

    }

    /// What [#setOnLimitsChange] is given.
    public interface LimitsChangeHandler {

        /// @param min      The fewest, as typed.
        /// @param max      The most, as typed.
        /// @param only     The only matches, as typed.
        /// @param ofParent Whether the only matches count the parent's.
        void onLimitsChange(String min, String max, String only, boolean ofParent);
    }
}
