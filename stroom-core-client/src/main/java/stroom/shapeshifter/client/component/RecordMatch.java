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

import stroom.widget.component.client.Component;
import stroom.widget.text.client.Label;

import com.google.gwt.core.client.GWT;
import com.google.gwt.uibinder.client.UiBinder;
import com.google.gwt.uibinder.client.UiField;
import com.google.gwt.user.client.ui.Widget;

import java.util.List;
import java.util.function.IntConsumer;

/// A record match (design 42 §9c, design 50 §15): its fields, a list added to, renamed and removed
/// from, each with the group it is. Where its records come from, and the route to them, is the read
/// on the apply-templates that dispatches to its mode, not the template's.
public class RecordMatch extends Component {

    private static final Binder BINDER = GWT.create(Binder.class);

    @UiField
    DefinitionList fields;
    @UiField
    Label fieldsNote;
    @UiField
    Label description;

    /// Made by UiBinder or GIN.
    public RecordMatch() {
        initWidget(BINDER.createAndBindUi(this));
        // A component starts editable and is told only of a change, and the list starts locked
        fields.setEnabled(true);
    }

    /// Locks the fields list, or frees it.
    ///
    /// @param readOnly Whether the document may not be changed.
    @Override
    protected void onReadOnlyChange(final boolean readOnly) {
        fields.setEnabled(!readOnly);
    }

    /// @param rows The fields, in group order.
    public void setFields(final List<DefinitionList.Row> rows) {
        fields.setRows(rows);
    }

    /// @param note What the fields listed, or none listed, mean.
    public void setFieldsNote(final String note) {
        fieldsNote.setText(note);
    }

    /// @param text What a record match is, and what holds of its mode.
    public void setDescription(final String text) {
        description.setText(text);
    }

    /// @param onAdd Told when a field is to be added.
    public void setOnAddField(final Runnable onAdd) {
        fields.setOnAdd(onAdd);
    }

    /// @param onRename Told the position of a field to be renamed.
    public void setOnRenameField(final IntConsumer onRename) {
        fields.setOnEdit(onRename);
    }

    /// @param onRemove Told the position of a field to be removed.
    public void setOnRemoveField(final IntConsumer onRemove) {
        fields.setOnRemove(onRemove);
    }

    interface Binder extends UiBinder<Widget, RecordMatch> {

    }
}
