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
import stroom.widget.form.client.TextBox;
import stroom.widget.text.client.Label;

import com.google.gwt.core.client.GWT;
import com.google.gwt.uibinder.client.UiBinder;
import com.google.gwt.uibinder.client.UiField;
import com.google.gwt.user.client.ui.Widget;

/// A path match (design 51 step 4b1): the route to the nodes it takes, in what a reader's events
/// or a value dispatched hold, blank for what is dispatched itself. Its fields are the labels its
/// body reads, which it does not list.
public class PathMatch extends Component {

    private static final Binder BINDER = GWT.create(Binder.class);

    @UiField
    TextBox route;
    @UiField
    Label error;
    @UiField
    Label description;

    private Runnable onChange = () -> {
    };

    /// Made by UiBinder or GIN.
    public PathMatch() {
        initWidget(BINDER.createAndBindUi(this));
        route.addValueChangeHandler(event -> onChange.run());
        setError(null);
    }

    /// Locks the route, or frees it.
    ///
    /// @param readOnly Whether the document may not be changed.
    @Override
    protected void onReadOnlyChange(final boolean readOnly) {
        route.setEnabled(!readOnly);
    }

    /// @return The route as typed.
    public String getRoute() {
        return route.getText();
    }

    /// @param text The route as the box shows it, empty for what is dispatched itself.
    public void setRoute(final String text) {
        route.setText(text);
    }

    /// @param text Why the route typed is refused, or null where it is not.
    public void setError(final String text) {
        error.setText(text == null
                ? ""
                : text);
        error.setVisible(text != null);
    }

    /// @param text What a path match is, and what holds of its mode.
    public void setDescription(final String text) {
        description.setText(text);
    }

    /// @param onChange Told when the route is changed.
    public void setOnChange(final Runnable onChange) {
        this.onChange = onChange;
    }

    interface Binder extends UiBinder<Widget, PathMatch> {

    }
}
