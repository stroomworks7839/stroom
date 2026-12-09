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

import stroom.shapeshifter.client.model.ProjectHost;
import stroom.shapeshifter.client.model.Templates;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Template;
import stroom.widget.component.client.Contexts;
import stroom.widget.component.client.Controller;

import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.web.bindery.event.shared.EventBus;

import java.util.ArrayList;
import java.util.List;

/// The form of a record match (design 42 §9c, F2, design 50 §15): its fields. A field is added or
/// renamed through the name prompt, which refuses a blank or a name the match already lists. What a
/// name may be is the format's to say, which the read on the dispatch names: the compile refuses an
/// XML field with a prefix, naming the template that reads.
public class RecordMatchController
        extends Controller
        implements MatchEditorController.MatchForm {

    private static final String FIELD_HELP = "A field is a member of each record, read as the label of that name. "
                                             + "Listing them fixes their group numbers, in order, and the body may "
                                             + "read no others. Of a record read from XML, a child is its local "
                                             + "name, an attribute @ and its name, and the text beside its children "
                                             + "or attributes #text; a name has no prefix.";

    private static final String DESCRIPTION = "Its matches are the records of a reader's events an apply-templates "
                                              + "dispatches into its mode, or the maps handed to it as values, a "
                                              + "list's elements or the one map. Every template in a mode reads one "
                                              + "kind, so a record template's mode holds record templates alone, and "
                                              + "is never a mode the document hands its input to as it is.";

    // From Contexts.READ_ONLY: true until the document says otherwise, so a
    // controller with no owner fails closed rather than editable.
    private boolean readOnly = true;

    private final RecordMatch view;
    private final Provider<NameEditorController> namePromptProvider;
    private ProjectHost host;
    private String templateId;

    /// Made by GIN.
    ///
    /// @param eventBus           The application's event bus.
    /// @param view               The form.
    /// @param namePromptProvider Makes the prompt a field is named in.
    @Inject
    public RecordMatchController(final EventBus eventBus,
                                 final RecordMatch view,
                                 final Provider<NameEditorController> namePromptProvider) {
        super(eventBus);
        this.view = view;
        this.namePromptProvider = namePromptProvider;
        initWidget(view);
        watch(Contexts.READ_ONLY, readOnly -> {
            this.readOnly = readOnly;
            view.setReadOnly(readOnly);
        });
        view.setDescription(DESCRIPTION);
        view.setOnAddField(this::onAddField);
        view.setOnRenameField(this::onRenameField);
        view.setOnRemoveField(this::onRemoveField);
    }

    /// @param host The project being edited.
    public void setHost(final ProjectHost host) {
        this.host = host;
    }

    /// Shows a template's record match: its fields, each with the group it is, and what listing
    /// them means. Does nothing for a template that has gone or whose match is not a record.
    ///
    /// @param id The template's id.
    @Override
    public void setTemplate(final String id) {
        this.templateId = id;
        final Template template = host.template(id);
        if (template == null || !(template.match() instanceof MatchExpression.Record)) {
            return;
        }
        view.setReadOnly(readOnly);
        final List<String> fields = fields(template.match());
        final List<DefinitionList.Row> rows = new ArrayList<>();
        for (int i = 0; i < fields.size(); i++) {
            rows.add(new DefinitionList.Row(fields.get(i), "$" + (i + 1)));
        }
        view.setFields(rows);
        view.setFieldsNote(fieldsNote(fields.isEmpty()));
    }

    /// What a fields list says under it: what the fields are, listed or not.
    ///
    /// @param none Whether none are listed.
    /// @return The note.
    static String fieldsNote(final boolean none) {
        return none
                ? "None listed: the fields are the labels the body reads."
                : "Each field is the group its number says, and the body may read no others.";
    }

    private void onAddField() {
        final Template template = host.template(templateId);
        if (template == null || readOnly) {
            return;
        }
        final List<String> fields = fields(template.match());
        namePromptProvider.get().prompt(this, "New Field", "field", FIELD_HELP, "", fields,
                name -> {
                    final List<String> next = currentFields();
                    if (next != null && !next.contains(name)) {
                        next.add(name);
                        replaceFields(next);
                    }
                });
    }

    private void onRenameField(final int index) {
        final Template template = host.template(templateId);
        if (template == null || readOnly) {
            return;
        }
        final List<String> fields = fields(template.match());
        if (index < 0 || index >= fields.size()) {
            return;
        }
        final String old = fields.get(index);
        namePromptProvider.get().prompt(this, "Rename Field", "field", FIELD_HELP, old, fields,
                name -> {
                    // By name, in the fields as they are when OK is pressed
                    final List<String> next = currentFields();
                    if (next != null && next.contains(old) && !next.contains(name)) {
                        next.set(next.indexOf(old), name);
                        replaceFields(next);
                    }
                });
    }

    private void onRemoveField(final int index) {
        final Template template = host.template(templateId);
        if (template == null || readOnly) {
            return;
        }
        final List<String> next = new ArrayList<>(fields(template.match()));
        if (index < 0 || index >= next.size()) {
            return;
        }
        next.remove(index);
        replaceFields(next);
    }

    // The template's fields as they are now, to change: a prompt is answered later than it opened.
    // Null where the template has gone or the document cannot be changed.
    private List<String> currentFields() {
        final Template template = host.template(templateId);
        return template == null || readOnly
                ? null
                : new ArrayList<>(fields(template.match()));
    }

    private void replaceFields(final List<String> next) {
        final Template template = host.template(templateId);
        if (template == null || readOnly || !(template.match() instanceof MatchExpression.Record)) {
            return;
        }
        final MatchExpression match = new MatchExpression.Record(next);
        if (!match.equals(template.match())) {
            host.replace(host.withTemplate(Templates.withMatch(template, match)));
        }
    }

    private static List<String> fields(final MatchExpression match) {
        return match instanceof final MatchExpression.Record record
                ? record.fields()
                : List.of();
    }
}
