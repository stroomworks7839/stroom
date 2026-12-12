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

import stroom.shapeshifter.config.Cast;
import stroom.widget.component.client.Component;
import stroom.widget.selection.client.SelectionBox;
import stroom.widget.text.client.Label;

import com.google.gwt.core.client.GWT;
import com.google.gwt.uibinder.client.UiBinder;
import com.google.gwt.uibinder.client.UiField;
import com.google.gwt.user.client.ui.Widget;

import java.util.Arrays;
import java.util.function.Consumer;

/// A value match (design 51 M19): the type of plain value it takes, or any.
public class ValueMatch extends Component {

    private static final Binder BINDER = GWT.create(Binder.class);

    @UiField
    SelectionBox<Cast> type;
    @UiField
    Label description;

    private Consumer<Cast> onType = chosen -> {
    };

    /// Made by UiBinder or GIN.
    public ValueMatch() {
        initWidget(BINDER.createAndBindUi(this));
        type.setDisplayValueFunction(ValueMatchController::typeText);
        type.addItems(Arrays.asList(Cast.values()));
        type.addValueChangeHandler(event -> onType.accept(event.getValue()));
    }

    /// Locks the type, or frees it.
    ///
    /// @param readOnly Whether the document may not be changed.
    @Override
    protected void onReadOnlyChange(final boolean readOnly) {
        type.setEnabled(!readOnly);
    }

    /// @param value The type the match takes, or null for any plain value.
    public void setType(final Cast value) {
        type.setValue(value, false);
    }

    /// @param text What a value match is.
    public void setDescription(final String text) {
        description.setText(text);
    }

    /// @param onType Told the type chosen, null for any plain value.
    public void setOnType(final Consumer<Cast> onType) {
        this.onType = onType;
    }

    interface Binder extends UiBinder<Widget, ValueMatch> {

    }
}
