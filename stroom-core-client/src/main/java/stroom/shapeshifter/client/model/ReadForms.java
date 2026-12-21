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
import stroom.shapeshifter.config.Instruction.ApplyDirective;
import stroom.shapeshifter.config.Instruction.Read;
import stroom.shapeshifter.config.MatchExpression;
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

/// A read as the `read` card's form holds it (design 51 step 3e, which brought 5c's form
/// forward): the format the read names and a value per option, made into the read the card saves.
/// The route to its records is not the read's: it is the path of the templates its events are
/// dispatched to (design 51 step 4b1).
///
/// The form asks for the options the format lists; an option the read was written with that the
/// format does not list is kept after them, as written, for the validate to say why, since input
/// that cannot be kept is refused and never changed. A read of a format this Stroom does not have,
/// or does not yet know it has, has no form, and keeps its options as they were.
public final class ReadForms {

    /// What a true-or-false option may be picked as; left out, it is the format's default.
    public static final List<String> TRUTHS = List.of("true", "false");

    private ReadForms() {
        // Static utility
    }

    /// The read the form holds, with the options its format's form holds.
    ///
    /// @param formed  the read as the rest of the form makes it: its format, arguments, encoding
    ///                and name, with no options
    /// @param format  the format the read names, or null where it names none this Stroom is known
    ///                to have
    /// @param values  the form's value for each option it asks for, by name: empty is the option
    ///                left out, as is a whole number that is only spaces; text is kept as typed,
    ///                spaces and all
    /// @param written the read the card was opened with, or null: where it names the same
    ///                format, its options the format does not list are kept, and with no format
    ///                known, all its options
    /// @return the read
    /// @throws ConfigException where a whole-number option holds anything else
    public static Read read(final Read formed,
                            final ShapeshifterFormats.Format format,
                            final Map<String, String> values,
                            final Read written) {
        final boolean same = written != null && written.format().equals(formed.format());
        if (format == null) {
            return same
                    ? withOptions(formed, written.options())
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
        return withOptions(formed, options);
    }

    /// The names of the formats the server says it has, which a read may name (design 51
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
            "Paste what the reader reads, as its read would be handed it: each record it finds is marked where"
            + " it lies, and listed with the fields above. The reader is written on its read's card; the card"
            + " is still open behind the workbench.";

    /// What a binary reader's trial is, beside it in the workbench (design 50 step 4d2).
    public static final String FILE_TRIAL =
            "Choose a file of what the reader reads: it is uploaded, and each record the reader finds in it is"
            + " listed with the fields above, and marked where it lies where the format says. Up to 256 MiB of"
            + " it is read. The reader is written on its read's card; the card is still open behind the"
            + " workbench.";

    /// A read as a line: its format, and where its records are, which is the routes the
    /// paths of the mode its events are dispatched into pick (design 51 steps 4b1 and 4b2).
    ///
    /// @param read The read.
    /// @param project The project, or null for none.
    /// @param dispatch The dispatch of its events, or null for none.
    /// @return The line, e.g. `json, its records at people[*]` or `json, its records at head and
    ///         items[*]`.
    public static String readLine(final Read read, final Project project, final ApplyDirective dispatch) {
        final List<Route> routes = dispatch == null ? List.of() : routes(project, dispatch.mode());
        if (routes.isEmpty()) {
            return read.format() + ", its records where it starts";
        }
        final List<String> texts = new ArrayList<>();
        for (final Route route : routes) {
            texts.add(route.text());
        }
        return read.format() + ", its records at " + String.join(" and ", texts);
    }

    /// The routes the paths of a mode pick, each once, in the order they are first picked, the root
    /// left out: a mode's paths may be at several, which a reader walks at once (design 51 step
    /// 4b2).
    ///
    /// @param project The project, or null for none.
    /// @param mode The mode, or null for the templates with no mode.
    /// @return The routes, none where no path in the mode names one.
    public static List<Route> routes(final Project project, final String mode) {
        final List<Route> routes = new ArrayList<>();
        for (final Template template : Modes.pathTemplates(project, mode)) {
            final Route route = ((MatchExpression.Path) template.match()).route();
            if (!route.isRoot() && !routes.contains(route)) {
                routes.add(route);
            }
        }
        return routes;
    }

    /// The route a new path of a mode is at: the first its paths pick, so that it joins them.
    ///
    /// @param project The project, or null for none.
    /// @param mode The mode, or null for the templates with no mode.
    /// @return The route, or null where no path in the mode names one.
    public static Route route(final Project project, final String mode) {
        final List<Route> routes = routes(project, mode);
        return routes.isEmpty() ? null : routes.get(0);
    }

    /// The path a template of a mode becomes: at the first route the mode's paths pick, or at the
    /// root where none names one.
    ///
    /// @param project The project, or null for none.
    /// @param mode The mode, or null for the templates with no mode.
    /// @return The path.
    public static MatchExpression.Path newPath(final Project project, final String mode) {
        final Route route = route(project, mode);
        return new MatchExpression.Path(route == null ? Route.ROOT : route);
    }

    /// A read's options as a line.
    ///
    /// @param read The read.
    /// @return The line, e.g. `options header=true, skip=2`, or that none is set.
    public static String optionsLine(final Read read) {
        if (read.options().isEmpty()) {
            return "no options set";
        }
        final List<String> set = new ArrayList<>();
        for (final Map.Entry<String, String> option : read.options().entrySet()) {
            set.add(option.getKey() + "=" + option.getValue());
        }
        return "options " + String.join(", ", set);
    }

    /// What the read card says of a read's options where it has no form to show them: a format
    /// the card names that this Stroom is not known to have, which the read was written naming
    /// with options. They are kept as written ([#read]), so they are said.
    ///
    /// @param written The read as the card was opened on it, or null for a card that was another
    ///                kind.
    /// @param function The format the card names now, or null for none.
    /// @param format The format of that name this Stroom has, or null for none or not yet known.
    /// @return The note, or null where there is nothing kept unseen.
    public static String keptNote(final Read written, final String function, final ShapeshifterFormats.Format format) {
        if (format != null || written == null || !written.format().equals(function)) {
            return null;
        }
        final String kept = Instructions.readLine(written);
        return kept == null
                ? null
                : "No form for '" + function + "' here, as this Stroom is not known to have that format: its"
                  + " options are kept as written: " + kept;
    }

    /// What the workbench says a reader's trial is of: its format and the mode its events are
    /// dispatched into, or that nothing dispatches them yet, so that the default mode is not named
    /// for a dispatch that is not there.
    ///
    /// @param reader The read.
    /// @param dispatch The dispatch of its events, or null for none.
    /// @return The subject's line.
    public static String subject(final Read reader, final ApplyDirective dispatch) {
        return dispatch == null
                ? reader.format() + ", its events not dispatched yet"
                : reader.format() + " into mode " + Modes.label(dispatch.mode());
    }

    /// What the trial lists of the fields of a reader's records where nothing dispatches its
    /// events, so no mode's templates say what they are.
    ///
    /// @param reader The read.
    /// @return The line.
    public static String undispatched(final Read reader) {
        return reader.name() == null
                ? "The read binds its events to no name yet: each record is listed with no fields."
                : "Nothing dispatches '" + reader.name() + "' yet: each record is listed with no fields.";
    }

    /// The templates that take the records a mode is handed, as the trial runs them: a line for
    /// each path template in the mode, naming where it is, its fields the labels it reads, which
    /// the trial lists as the compile names them.
    ///
    /// @param project The project.
    /// @param mode The mode, or null for the templates with no mode.
    /// @return The lines; one, where the mode has no path template, saying so.
    public static List<String> templateLines(final Project project, final String mode) {
        final List<String> lines = new ArrayList<>();
        for (final Template template : Modes.pathTemplates(project, mode)) {
            lines.add(template.name() + ", " + Templates.describe(template.match()) + ": its fields the labels it"
                      + " reads");
        }
        if (lines.isEmpty()) {
            lines.add("Mode '" + Modes.label(mode) + "' has no path template yet: no template takes a record.");
        }
        return lines;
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

    // The read formed, with its options
    private static Read withOptions(final Read formed, final Map<String, String> options) {
        return new Read(formed.format(), formed.select(), options, formed.encoding(), formed.name());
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
