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
import stroom.widget.form.client.InvalidInputs;
import stroom.widget.form.client.TextBox;
import stroom.widget.text.client.Label;

import com.google.gwt.core.client.GWT;
import com.google.gwt.event.dom.client.KeyCodes;
import com.google.gwt.event.dom.client.KeyDownEvent;
import com.google.gwt.uibinder.client.UiBinder;
import com.google.gwt.uibinder.client.UiField;
import com.google.gwt.user.client.ui.FlowPanel;
import com.google.gwt.user.client.ui.Widget;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;

/// A reader's match (design 42 §9c): a json match's route and its fields, or a record match's
/// fields alone. The route is a box read when it is left or Enter is pressed, refused in place while its text is
/// no route; beneath it, its steps as a breadcrumb. The fields are a list added to, renamed and
/// removed from, each with the group it is.
public class ReaderMatch extends Component {

    private static final Binder BINDER = GWT.create(Binder.class);

    @UiField
    FlowPanel routeSection;
    @UiField
    TextBox route;
    @UiField
    Label steps;
    @UiField
    DefinitionList fields;
    @UiField
    Label fieldsNote;
    @UiField
    Label description;

    private Consumer<String> onRoute = text -> {
    };

    /// Made by UiBinder or GIN, its route box read when left or on Enter.
    public ReaderMatch() {
        initWidget(BINDER.createAndBindUi(this));
        // Read when the box is left or Enter is pressed, not as it is typed: every prefix of a
        // route being typed is read as something else, `people` on the way to `people[*]`
        route.addBlurHandler(event -> onRoute.accept(route.getText()));
        route.addKeyDownHandler(this::onRouteKey);
        // A component starts editable and is told only of a change, and the list starts locked
        fields.setEnabled(true);
    }

    private void onRouteKey(final KeyDownEvent event) {
        if (event.getNativeKeyCode() == KeyCodes.KEY_ENTER) {
            event.preventDefault();
            onRoute.accept(route.getText());
        }
    }

    /// Locks the route box and the fields list, or frees them.
    ///
    /// @param readOnly Whether the document may not be changed.
    @Override
    protected void onReadOnlyChange(final boolean readOnly) {
        route.setEnabled(!readOnly);
        fields.setEnabled(!readOnly);
    }

    /// @param start Where the kind's routes start, which an empty box means: each top-level value
    ///        of JSON, each row of Parquet.
    public void setRouteStart(final String start) {
        route.setPlaceholder(start);
    }

    /// @param shown Whether the match has a route: a json or parquet match does, a record match
    ///        does not.
    public void showRoute(final boolean shown) {
        routeSection.setVisible(shown);
    }

    /// Puts a route in the box, and says again whether it is one: setting the text fires no
    /// change, so a reason the box showed for text it no longer holds would otherwise stay.
    ///
    /// @param text The route as the box shows it, empty for where the kind's records start.
    public void setRoute(final String text) {
        route.setText(text);
        InvalidInputs.showReason(route);
    }

    /// @return The box's text as it stands, typed or not.
    public String getRoute() {
        return route.getText();
    }

    /// @return Whether the box holds text that is no route, which the author is still putting
    ///         right and which has not been written.
    public boolean holdsRefusedRoute() {
        return routeSection.isVisible() && route.getInvalidReason() != null;
    }

    /// @param refusal Given the box's text, why it is no route, or null where it is one.
    public void setRouteRefusal(final Function<String, String> refusal) {
        route.setInvalidReason(refusal);
    }

    /// @param crumbs The route's steps, from where it starts.
    public void setSteps(final List<String> crumbs) {
        steps.setText(String.join(" › ", crumbs));
    }

    /// @param rows The fields, in group order.
    public void setFields(final List<DefinitionList.Row> rows) {
        fields.setRows(rows);
    }

    /// @param note What the fields listed, or none listed, mean.
    public void setFieldsNote(final String note) {
        fieldsNote.setText(note);
    }

    /// @param text What the kind is, and what holds of its mode.
    public void setDescription(final String text) {
        description.setText(text);
    }

    /// @param onRoute Told the box's text when it is left or Enter is pressed in it.
    public void setOnRoute(final Consumer<String> onRoute) {
        this.onRoute = onRoute;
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

    interface Binder extends UiBinder<Widget, ReaderMatch> {

    }
}
