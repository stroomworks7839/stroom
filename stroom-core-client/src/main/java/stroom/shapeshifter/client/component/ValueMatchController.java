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
import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Template;
import stroom.widget.component.client.Contexts;
import stroom.widget.component.client.Controller;

import com.google.inject.Inject;
import com.google.web.bindery.event.shared.EventBus;

import java.util.Locale;

/// The form of a value match (design 51 M19): any plain value dispatched, or one of a type. A
/// type chosen is written at once; any is the match with no type.
public class ValueMatchController
        extends Controller
        implements MatchEditorController.MatchForm {

    private static final String DESCRIPTION = "A plain value dispatched, a string, number, boolean or date, is "
                                              + "the match, as group 0; a list or a map is not. Of one type, it "
                                              + "takes only a value of that kind (number takes an integer or a "
                                              + "double): a string that would read as one is not taken.";

    // From Contexts.READ_ONLY: true until the document says otherwise, so a
    // controller with no owner fails closed rather than editable.
    private boolean readOnly = true;

    private final ValueMatch view;
    private ProjectHost host;
    private String templateId;

    /// Made by GIN.
    ///
    /// @param eventBus The application's event bus.
    /// @param view     The form.
    @Inject
    public ValueMatchController(final EventBus eventBus, final ValueMatch view) {
        super(eventBus);
        this.view = view;
        initWidget(view);
        watch(Contexts.READ_ONLY, readOnly -> {
            this.readOnly = readOnly;
            view.setReadOnly(readOnly);
        });
        view.setDescription(DESCRIPTION);
        view.setOnType(this::onType);
    }

    /// @param host The project being edited.
    public void setHost(final ProjectHost host) {
        this.host = host;
    }

    /// Shows a template's value match: its type, or any. Does nothing for a template that has gone
    /// or whose match is not a value.
    ///
    /// @param id The template's id.
    @Override
    public void setTemplate(final String id) {
        this.templateId = id;
        final Template template = host.template(id);
        if (template == null || !(template.match() instanceof final MatchExpression.Value value)) {
            return;
        }
        view.setReadOnly(readOnly);
        view.setType(value.type());
    }

    /// A type as the form's list shows it, as the configuration spells it.
    ///
    /// @param type The type.
    /// @return Its name, in lower case.
    static String typeText(final Cast type) {
        return type.name().toLowerCase(Locale.ROOT);
    }

    private void onType(final Cast type) {
        final Template template = host.template(templateId);
        if (template == null || readOnly || !(template.match() instanceof MatchExpression.Value)) {
            return;
        }
        final MatchExpression match = new MatchExpression.Value(type);
        if (!match.equals(template.match())) {
            host.replace(host.withTemplate(Templates.withMatch(template, match)));
        }
    }
}
