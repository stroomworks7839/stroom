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


package stroom.shapeshifter.client.model;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode.ApplyDirective;
import stroom.shapeshifter.config.OutputNode.Call;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.shared.ShapeshifterFormats;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// A reader's call as the `call` card's form holds it (design 51 step 3e, which brought 5c's form
/// forward): the format the call names, the route typed and a value per option, made into the
/// call the card saves.
///
/// The form asks for the options the format lists; an option the call was written with that the
/// format does not list is kept after them, as written, and so is a route written on a call whose
/// format takes none, for the validate to say why, since input that cannot be kept is refused and
/// never changed. A call of a format this Stroom does not have, or does not yet know it has, has no
/// form, and keeps its route and options as they were.
public final class ReadForms {

    /// What a true-or-false option may be picked as; left out, it is the format's default.
    public static final List<String> TRUTHS = List.of("true", "false");

    private ReadForms() {
        // Static utility
    }

    /// The call the form holds, with the route and options its format's form holds.
    ///
    /// @param formed  the call as the rest of the form makes it: its function, arguments, encoding
    ///                and name, with no route or options
    /// @param format  the format the call names, or null where it names none this Stroom is known
    ///                to have
    /// @param route   the route typed: blank, or anything where the format takes no route, for
    ///                the records the format starts with
    /// @param values  the form's value for each option it asks for, by name: empty is the option
    ///                left out, as is a whole number that is only spaces; text is kept as typed,
    ///                spaces and all
    /// @param written the call the card was opened with, or null: where it names the same
    ///                function, its options the format does not list are kept, and its route where
    ///                the format takes none, and with no format known, its route and options both
    /// @return the call
    /// @throws ConfigException where the route cannot be read, or a whole-number option holds
    ///                         anything else
    public static Call call(final Call formed,
                            final ShapeshifterFormats.Format format,
                            final String route,
                            final Map<String, String> values,
                            final Call written) {
        final boolean same = written != null && written.function().equals(formed.function());
        if (format == null) {
            return same
                    ? withReader(formed, written.route(), written.options())
                    : formed;
        }
        final Map<String, String> options = new LinkedHashMap<>();
        for (final ShapeshifterFormats.Option option : format.getOptions()) {
            final String value = option(option, values.get(option.getName()));
            if (value != null) {
                options.put(option.getName(), value);
            }
        }
        if (same) {
            for (final Map.Entry<String, String> option : written.options().entrySet()) {
                if (!listed(format, option.getKey())) {
                    options.put(option.getKey(), option.getValue());
                }
            }
        }
        final Route routed = route(format, route, same
                ? written
                : null);
        return withReader(formed, routed == null || routed.isRoot()
                ? null
                : routed, options);
    }

    /// The route as the form's box shows it.
    ///
    /// @param call the call, or null for none
    /// @return the route's text, or empty for the records the format starts with
    public static String routeText(final Call call) {
        return call == null || call.route() == null || call.route().isRoot()
                ? ""
                : call.route().text();
    }

    /// The names of the formats the server says it has, which a call may name as a reader (design 51
    /// M20).
    ///
    /// @param formats the formats, as the server tells them
    /// @return their names, none where it has told none
    public static Set<String> names(final ShapeshifterFormats formats) {
        final Set<String> names = new HashSet<>();
        if (formats != null && formats.getFormats() != null) {
            for (final ShapeshifterFormats.Format format : formats.getFormats()) {
                names.add(format.getName());
            }
        }
        return names;
    }

    /// What a reader's trial is, beside it in the workbench (design 50 step 4d).
    public static final String TRIAL =
            "Paste what the reader reads, as its call would be handed it: each record it finds is marked where"
            + " it lies, and listed with the fields above. The reader is written on its call's card; the card"
            + " is still open behind the workbench.";

    /// What a binary reader's trial is, beside it in the workbench (design 50 step 4d2).
    public static final String FILE_TRIAL =
            "Choose a file of what the reader reads: it is uploaded, and each record the reader finds in it is"
            + " listed with the fields above, and marked where it lies where the format says. Up to 256 MiB of"
            + " it is read. The reader is written on its call's card; the card is still open behind the"
            + " workbench.";

    /// A reader's call as a line: its format, and where its records are.
    ///
    /// @param call The call.
    /// @return The line, e.g. `json, its records at people[*]`.
    public static String readLine(final Call call) {
        return call.function() + (call.route() == null || call.route().isRoot()
                ? ", its records where it starts"
                : ", its records at " + call.route().text());
    }

    /// A reader's call's options as a line.
    ///
    /// @param call The call.
    /// @return The line, e.g. `options header=true, skip=2`, or that none is set.
    public static String optionsLine(final Call call) {
        if (call.options().isEmpty()) {
            return "no options set";
        }
        final List<String> set = new ArrayList<>();
        for (final Map.Entry<String, String> option : call.options().entrySet()) {
            set.add(option.getKey() + "=" + option.getValue());
        }
        return "options " + String.join(", ", set);
    }

    /// What the call card says of a call's route and options where it has no form to show them: a
    /// function the card names that is no format this Stroom is known to have, which the call was
    /// written naming with a route or options. They are kept as written ([#call]), so they are said.
    ///
    /// @param written The call as the card was opened on it, or null for a card that was another
    ///                kind.
    /// @param function The function the card names now, or null for none.
    /// @param format The format of that name this Stroom has, or null for none or not yet known.
    /// @return The note, or null where there is nothing kept unseen.
    public static String keptNote(final Call written, final String function, final ShapeshifterFormats.Format format) {
        if (format != null || written == null || !written.function().equals(function)) {
            return null;
        }
        final String kept = Instructions.readLine(written);
        return kept == null
                ? null
                : "No form for '" + function + "' here, as this Stroom is not known to have that format: its route"
                  + " and options are kept as written: " + kept;
    }

    /// What the workbench says a reader's trial is of: its format and the mode its events are
    /// dispatched into, or that nothing dispatches them yet, so that the default mode is not named
    /// for a dispatch that is not there.
    ///
    /// @param reader The reader's call.
    /// @param dispatch The dispatch of its events, or null for none.
    /// @return The subject's line.
    public static String subject(final Call reader, final ApplyDirective dispatch) {
        return dispatch == null
                ? reader.function() + ", its events not dispatched yet"
                : reader.function() + " into mode " + Modes.label(dispatch.mode());
    }

    /// What the trial lists of the fields of a reader's records where nothing dispatches its
    /// events, so no mode's record templates say what they are.
    ///
    /// @param reader The reader's call.
    /// @return The line.
    public static String undispatched(final Call reader) {
        return reader.name() == null
                ? "The call binds its events to no name yet: each record is listed with no fields."
                : "Nothing dispatches '" + reader.name() + "' yet: each record is listed with no fields.";
    }

    /// The fields of the records a mode is handed, as the trial lists them: a line for each record
    /// template in the mode, naming the fields it lists, or saying it lists none.
    ///
    /// @param project The project.
    /// @param mode The mode, or null for the templates with no mode.
    /// @return The lines; one, where the mode has no record template, saying so.
    public static List<String> fieldLines(final Project project, final String mode) {
        final List<String> lines = new ArrayList<>();
        for (final Template template : Modes.recordTemplates(project, mode)) {
            final List<String> fields = ((MatchExpression.Record) template.match()).fields();
            lines.add(template.name() + ": " + (fields.isEmpty()
                    ? "the labels its body reads, which the trial does not list"
                    : String.join(", ", fields)));
        }
        if (lines.isEmpty()) {
            lines.add("Mode '" + Modes.label(mode) + "' has no record template yet: each record is listed with no"
                      + " fields.");
        }
        return lines;
    }

    // The route typed, where the format takes one; where it takes none, the one the call was
    // written with, which the form does not show
    private static Route route(final ShapeshifterFormats.Format format, final String text,
                               final Call written) {
        if (!format.isTakesRoute()) {
            return written == null
                    ? Route.ROOT
                    : written.route();
        }
        if (text == null || text.trim().isEmpty()) {
            return Route.ROOT;
        }
        return Route.parse(text.trim());
    }

    // An option's value as it is written, or null to leave it out: a whole number trimmed and
    // refused where it is none, anything else as it is
    private static String option(final ShapeshifterFormats.Option option, final String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        if (option.getType() != ShapeshifterFormats.OptionType.INTEGER) {
            return value;
        }
        final String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (!wholeNumber(trimmed)) {
            throw new ConfigException(option.getName() + " is a whole number: " + value);
        }
        return trimmed;
    }

    /// Whether text is a whole number, as an option of that kind must be.
    ///
    /// @param text the text, trimmed
    /// @return true for an optional minus and one or more digits, as many as a long holds
    public static boolean wholeNumber(final String text) {
        final int start = text.startsWith("-")
                ? 1
                : 0;
        if (text.length() == start) {
            return false;
        }
        for (int i = start; i < text.length(); i++) {
            if (!Character.isDigit(text.charAt(i))) {
                return false;
            }
        }
        try {
            Long.parseLong(text);
            return true;
        } catch (final NumberFormatException e) {
            return false;
        }
    }

    // The call formed, with a reader's route and options
    private static Call withReader(final Call formed, final Route route, final Map<String, String> options) {
        return new Call(formed.function(), formed.select(), route, options, formed.encoding(), formed.name());
    }

    private static boolean listed(final ShapeshifterFormats.Format format, final String name) {
        for (final ShapeshifterFormats.Option option : format.getOptions()) {
            if (option.getName().equals(name)) {
                return true;
            }
        }
        return false;
    }
}
