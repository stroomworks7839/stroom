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
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template;
import stroom.widget.component.client.Contexts;
import stroom.widget.component.client.Controller;

import com.google.inject.Inject;
import com.google.web.bindery.event.shared.EventBus;

/// The form of a path match (design 51 step 4b1): the route to the nodes it takes. The route
/// commits as it is left; one that cannot be read is refused in place, saying why, rather than
/// written. Its fields are the labels its body reads, which the compile finds.
public class PathMatchController
        extends Controller
        implements MatchEditorController.MatchForm {

    private static final String DESCRIPTION = "Its matches are the nodes at its route in a reader's events an "
                                              + "apply-templates dispatches into its mode, or in a value handed to "
                                              + "it, a list's elements each at the root. Its fields are the labels "
                                              + "its body reads. Every template in a mode reads one kind, so a path "
                                              + "template's mode holds path templates alone, at one route, and is "
                                              + "never a mode the document hands its input to as it is.";

    // From Contexts.READ_ONLY: true until the document says otherwise, so a
    // controller with no owner fails closed rather than editable.
    private boolean readOnly = true;

    private final PathMatch view;
    private ProjectHost host;
    private String templateId;

    /// Made by GIN.
    ///
    /// @param eventBus The application's event bus.
    /// @param view     The form.
    @Inject
    public PathMatchController(final EventBus eventBus, final PathMatch view) {
        super(eventBus);
        this.view = view;
        initWidget(view);
        watch(Contexts.READ_ONLY, readOnly -> {
            this.readOnly = readOnly;
            view.setReadOnly(readOnly);
        });
        view.setDescription(DESCRIPTION);
        view.setOnChange(this::onChange);
    }

    /// @param host The project being edited.
    public void setHost(final ProjectHost host) {
        this.host = host;
    }

    /// Shows a template's path match: its route. Does nothing for a template that has gone or
    /// whose match is not a path.
    ///
    /// @param id The template's id.
    @Override
    public void setTemplate(final String id) {
        this.templateId = id;
        final Template template = host.template(id);
        if (template == null || !(template.match() instanceof final MatchExpression.Path path)) {
            return;
        }
        view.setReadOnly(readOnly);
        view.setRoute(routeText(path.route()));
        view.setError(null);
    }

    /// The route as the form's box shows it.
    ///
    /// @param route The route.
    /// @return Its text, or empty for what is dispatched itself.
    static String routeText(final Route route) {
        return route.isRoot()
                ? ""
                : route.text();
    }

    /// The route typed, read: blank is what is dispatched itself.
    ///
    /// @param text The route as typed.
    /// @return The route.
    /// @throws ConfigException Where the text is no route, saying why.
    static Route route(final String text) {
        final String trimmed = text == null
                ? ""
                : text.trim();
        return trimmed.isEmpty()
                ? Route.ROOT
                : Route.parse(trimmed);
    }

    private void onChange() {
        final Template template = host.template(templateId);
        if (template == null || readOnly || !(template.match() instanceof MatchExpression.Path)) {
            return;
        }
        final Route route;
        try {
            route = route(view.getRoute());
        } catch (final ConfigException e) {
            view.setError(e.getMessage());
            return;
        }
        view.setError(null);
        final MatchExpression match = new MatchExpression.Path(route);
        if (!match.equals(template.match())) {
            host.replace(host.withTemplate(Templates.withMatch(template, match)));
        }
    }
}
