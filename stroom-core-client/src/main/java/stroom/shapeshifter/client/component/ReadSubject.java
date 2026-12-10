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
import stroom.widget.form.client.component.FileChooser;
import stroom.widget.text.client.Label;

import com.google.gwt.core.client.GWT;
import com.google.gwt.uibinder.client.UiBinder;
import com.google.gwt.uibinder.client.UiField;
import com.google.gwt.user.client.ui.FlowPanel;
import com.google.gwt.user.client.ui.Widget;

import java.util.List;

/// A reader's call as the workbench's subject (design 50 step 4d): what it reads, where its records
/// are and its options, and the templates that take the records it hands the mode, a line for each
/// path template there. The call is written on its card, so nothing here is edited; the sample
/// beside it is what it is tried on, or for a binary format a file chosen here (design 50 step 4d2).
public class ReadSubject extends Component {

    private static final Binder BINDER = GWT.create(Binder.class);

    @UiField
    Label read;
    @UiField
    Label options;
    @UiField
    FlowPanel templates;
    @UiField
    FlowPanel file;
    @UiField
    FileChooser fileChooser;
    @UiField
    Label description;

    /// Made by UiBinder or GIN.
    public ReadSubject() {
        initWidget(BINDER.createAndBindUi(this));
    }

    /// Shows what is read.
    ///
    /// @param readText The format and where its records are, as a line.
    /// @param optionsText The options set, as a line.
    public void setRead(final String readText, final String optionsText) {
        read.setText(readText);
        options.setText(optionsText);
    }

    /// Shows the templates that take the records, a line for each path template in the mode.
    ///
    /// @param lines The lines, or one saying there is no path template.
    public void setTemplates(final List<String> lines) {
        templates.clear();
        for (final String line : lines) {
            final Label label = new Label(line);
            label.setStyleName("edit-form__description");
            templates.add(label);
        }
    }

    /// Shows the file chooser, for a binary format's sample, or hides it (design 50 step 4d2).
    ///
    /// @param visible Whether the read's sample is a file chosen.
    public void setFileVisible(final boolean visible) {
        file.setVisible(visible);
    }

    /// @return The chooser of a binary read's sample file, which its controller uploads.
    public FileChooser getFileChooser() {
        return fileChooser;
    }

    /// Shows what the trial is, and anything that holds of it.
    ///
    /// @param text What is said.
    public void setDescription(final String text) {
        description.setText(text);
    }

    interface Binder extends UiBinder<Widget, ReadSubject> {

    }
}
