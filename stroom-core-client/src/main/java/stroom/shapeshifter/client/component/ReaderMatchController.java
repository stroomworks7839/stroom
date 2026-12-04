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

import stroom.shapeshifter.client.model.MatchKind;
import stroom.shapeshifter.client.model.ProjectHost;
import stroom.shapeshifter.client.model.Routes;
import stroom.shapeshifter.client.model.SampleTrial;
import stroom.shapeshifter.client.model.Templates;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Template;
import stroom.widget.component.client.Contexts;
import stroom.widget.component.client.Controller;

import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.web.bindery.event.shared.EventBus;

import java.util.ArrayList;
import java.util.List;

/// The form of a reader's match (design 42 §9c, F2, steps 2f and 3f): a json, parquet or xml
/// match's route and fields, a record match's fields. Which routes a kind takes is the model's to
/// say: a parquet route that starts anywhere but a column is refused with its reason, as is an xml
/// route with a prefix or a step past an attribute. The route is read by the
/// config module's parser when the box is left or Enter is pressed in it: text that is no route
/// is refused in place with the parser's reason and nothing is written, and a route that is one
/// is written, the box then showing it as the parser spells it. A field is added or
/// renamed through the name prompt, which refuses a blank or a name the match already lists.
public class ReaderMatchController
        extends Controller
        implements MatchEditorController.MatchForm {

    private static final String FIELD_HELP = "A field is a member of each record, read as the label of "
                                             + "that name. Listing them fixes their group numbers, in order, "
                                             + "and the body may read no others.";

    // What else an xml match's field is: X2's members, by local name (X7)
    private static final String XML_FIELD_HELP = FIELD_HELP + " Of an xml element, a child is its local name, "
                                                 + "an attribute @ and its name, and the text beside its children "
                                                 + "or attributes #text; a name has no prefix.";

    // From Contexts.READ_ONLY: true until the document says otherwise, so a
    // controller with no owner fails closed rather than editable.
    private boolean readOnly = true;

    private final ReaderMatch view;
    private final Provider<NameEditorController> namePromptProvider;

    private ProjectHost host;
    private String templateId;
    // The kind the form shows, whose routes the box's check reads
    private MatchKind kind = MatchKind.JSON;

    /// Made by GIN.
    ///
    /// @param eventBus           The application's event bus.
    /// @param view               The form.
    /// @param namePromptProvider Makes the prompt a field is named in.
    @Inject
    public ReaderMatchController(final EventBus eventBus,
                                 final ReaderMatch view,
                                 final Provider<NameEditorController> namePromptProvider) {
        super(eventBus);
        this.view = view;
        this.namePromptProvider = namePromptProvider;
        initWidget(view);
        watch(Contexts.READ_ONLY, readOnly -> {
            this.readOnly = readOnly;
            applyReadOnly();
            // What the fields' note says depends on it
            if (host != null && templateId != null) {
                setTemplate(templateId);
            }
        });
        view.setRouteRefusal(text -> Routes.refusal(kind, text));
        view.setOnRoute(this::onRoute);
        view.setOnAddField(this::onAddField);
        view.setOnRenameField(this::onRenameField);
        view.setOnRemoveField(this::onRemoveField);
    }

    /// @param host The project being edited.
    public void setHost(final ProjectHost host) {
        this.host = host;
    }

    @Override
    public void setTemplate(final String id) {
        final boolean sameTemplate = id.equals(templateId);
        this.templateId = id;
        final Template template = host.template(id);
        if (template == null) {
            return;
        }
        applyReadOnly();
        final MatchExpression match = template.match();
        if (match instanceof final MatchExpression.Native reader) {
            // The kind first, since the box's text is checked against its routes: a route one kind
            // refused may be one the kind now chosen takes
            kind = MatchKind.of(match);
            // Text the author is still putting right is theirs until they leave this template or
            // close the workbench: an edit elsewhere in the match redraws the form, not the box.
            // Text the new kind takes is not kept, so nothing the author never saw accepted is
            // written when the workbench closes.
            final boolean keepTyped = sameTemplate && view.holdsRefusedRoute();
            view.showRoute(true);
            view.setRouteStart(Routes.start(kind));
            // Set again even when kept, so the reason shown is the kind's own
            view.setRoute(keepTyped
                    ? view.getRoute()
                    : Routes.written(reader.select()));
            view.setSteps(Routes.crumbs(kind, reader.select()));
            view.setDescription(description(kind));
        } else if (match instanceof MatchExpression.Record) {
            view.showRoute(false);
            view.setDescription("Its matches are the maps handed to it as values, a list's elements or the "
                                + "one map. Every template in a mode reads one kind, so a record template's "
                                + "mode holds record templates alone, and is never the mode the document "
                                + "dispatches into, which reads bytes.");
        } else {
            return;
        }
        final List<String> fields = fields(match);
        final List<DefinitionList.Row> rows = new ArrayList<>();
        for (int i = 0; i < fields.size(); i++) {
            rows.add(new DefinitionList.Row(fields.get(i), "$" + (i + 1)));
        }
        view.setFields(rows);
        view.setFieldsNote(fieldsNote(match, fields.isEmpty(), readOnly));
    }

    /// What a fields list says under it: what the fields are when none are listed, and, where they
    /// can be listed and the match can be tried on a sample, why an author might.
    ///
    /// @param match    The match: a parquet or record match is never tried on a sample.
    /// @param none     Whether none are listed.
    /// @param readOnly Whether the document may not be changed, so none can be.
    /// @return The note.
    static String fieldsNote(final MatchExpression match, final boolean none, final boolean readOnly) {
        if (!none) {
            return "Each field is the group its number says, and the body may read no others.";
        }
        return readOnly || !SampleTrial.tries(match)
                ? "None listed: the fields are the labels the body reads."
                : "None listed: the fields are the labels the body reads. List them to see them in a trial, "
                  + "which runs the match without its body.";
    }

    // What a reader's form says of its kind
    private static String description(final MatchKind kind) {
        switch (kind) {
            case PARQUET:
                return "Its matches are a Parquet file's rows, or what the route reaches within each, read only "
                       + "from a stream's record: a pasted sample is text, and holds none. Every template in a "
                       + "mode reads one kind, so a parquet template's mode holds parquet templates alone.";
            case XML:
                return "Its matches are each document's root element, or what the route reaches within it: a "
                       + "child element by its local name, each of a repeated name, an attribute as @name, and "
                       + "the text beside an element's children or attributes as #text, where an element of "
                       + "text alone is reached by its name. Every template in a mode reads one kind, so an xml "
                       + "template's mode holds xml templates alone.";
            default:
                return "Every template in a mode reads one kind, so a json template's mode holds json templates "
                       + "alone.";
        }
    }

    /// Takes a route typed and not yet read, as leaving the box would: the workbench is closing,
    /// or an undo is about to be made.
    public void flush() {
        if (templateId != null && !readOnly && host.template(templateId) != null) {
            onRoute(view.getRoute());
        }
    }

    /// @return Whether the route box holds text that is no route, which nothing has written, for
    ///         the template the form shows.
    public boolean isTyped() {
        return templateId != null && view.holdsRefusedRoute();
    }

    /// The form no longer shows its template, the workbench having closed or moved to another
    /// subject: what was left in the box goes with it, so it is neither written into a template
    /// that is not shown nor kept as typing nothing is open on.
    public void forget() {
        templateId = null;
        view.setRoute("");
    }

    private void onRoute(final String text) {
        final Template template = host.template(templateId);
        if (template == null || readOnly
            || !(template.match() instanceof final MatchExpression.Native reader)) {
            return;
        }
        final MatchExpression.Native next;
        try {
            next = Routes.match(MatchKind.of(reader), Routes.read(text), reader.fields());
        } catch (final ConfigException e) {
            // Refused in place by the box's own check; what the document holds is unchanged
            return;
        }
        if (next.equals(reader)) {
            // The same route spelt another way: shown as the parser spells it
            view.setRoute(Routes.written(next.select()));
            return;
        }
        replace(template, next);
    }

    private void onAddField() {
        final Template template = host.template(templateId);
        if (template == null || readOnly) {
            return;
        }
        final List<String> fields = fields(template.match());
        namePromptProvider.get().prompt(this, "New Field", "field", fieldHelp(), "", fields, this::fieldRefusal,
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
        namePromptProvider.get().prompt(this, "Rename Field", "field", fieldHelp(), old, fields,
                this::fieldRefusal, name -> {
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

    // What a field is, for the match the form shows
    private String fieldHelp() {
        final Template template = host.template(templateId);
        return template != null && template.match() instanceof MatchExpression.Native.Xml
                ? XML_FIELD_HELP
                : FIELD_HELP;
    }

    // Why a name is no field of the match the form shows, in its model's words; a record match
    // takes any name
    private String fieldRefusal(final String name) {
        final Template template = host.template(templateId);
        return template != null && template.match() instanceof final MatchExpression.Native reader
                ? Routes.fieldRefusal(MatchKind.of(reader), name)
                : null;
    }

    // The template's fields as they are now, to change: a prompt is answered later than it opened.
    // Null where the template has gone or the document cannot be changed.
    private List<String> currentFields() {
        final Template template = host.template(templateId);
        return template == null || readOnly
                ? null
                : new ArrayList<>(fields(template.match()));
    }

    // The fields written into the match as it is now: its route may have been changed while a
    // prompt was open.
    private void replaceFields(final List<String> next) {
        final Template template = host.template(templateId);
        if (template == null || readOnly) {
            return;
        }
        final MatchExpression match = template.match();
        if (match instanceof final MatchExpression.Native reader) {
            replace(template, Routes.match(MatchKind.of(reader), reader.select(), next));
        } else if (match instanceof MatchExpression.Record) {
            replace(template, new MatchExpression.Record(next));
        }
    }

    private void replace(final Template template, final MatchExpression match) {
        if (!match.equals(template.match())) {
            host.replace(host.withTemplate(Templates.withMatch(template, match)));
        }
    }

    private static List<String> fields(final MatchExpression match) {
        if (match instanceof final MatchExpression.Native reader) {
            return reader.fields();
        } else if (match instanceof final MatchExpression.Record record) {
            return record.fields();
        }
        return List.of();
    }

    // One place that says what read-only means here, called when the context changes and
    // when the pane is filled, so a lock change alone reaches the view.
    private void applyReadOnly() {
        view.setReadOnly(readOnly);
    }
}
