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
import stroom.shapeshifter.config.OutputNode.ReadFormat;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.shared.ShapeshifterFormats;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/// A read on a dispatch as the `apply-templates` card's form holds it (design 50 step 4b): the
/// format picked, the route typed and a value per option, made into the read the card saves.
///
/// The form asks for the options the format lists; an option the read was written with that the
/// format does not list is kept after them, as written, and so is a route written on a read whose
/// format takes none, for the validate to say why, since input that cannot be kept is refused and
/// never changed. A read of a format this Stroom does not have has no form, and is kept as it was.
public final class ReadForms {

    /// What a true-or-false option may be picked as; left out, it is the format's default.
    public static final List<String> TRUTHS = List.of("true", "false");

    private ReadForms() {
        // Static utility
    }

    /// The read the form holds.
    ///
    /// @param format  the format picked, or null for no read
    /// @param route   the route typed: blank, or anything where the format takes no route, for
    ///                the records the format starts with
    /// @param values  the form's value for each option it asks for, by name: empty is the option
    ///                left out, as is a whole number that is only spaces; text is kept as typed,
    ///                spaces and all
    /// @param written the read the card was opened with, or null: its options the format does
    ///                not list are kept, and its route where the format takes none
    /// @return the read, or null for none
    /// @throws ConfigException where the route cannot be read, or a whole-number option holds
    ///                         anything else
    public static ReadFormat read(final ShapeshifterFormats.Format format,
                                  final String route,
                                  final Map<String, String> values,
                                  final ReadFormat written) {
        if (format == null) {
            return null;
        }
        final Map<String, String> options = new LinkedHashMap<>();
        for (final ShapeshifterFormats.Option option : format.getOptions()) {
            final String value = option(option, values.get(option.getName()));
            if (value != null) {
                options.put(option.getName(), value);
            }
        }
        final boolean same = written != null && written.format().equals(format.getName());
        if (same) {
            for (final Map.Entry<String, String> option : written.options().entrySet()) {
                if (!listed(format, option.getKey())) {
                    options.put(option.getKey(), option.getValue());
                }
            }
        }
        return new ReadFormat(format.getName(), route(format, route, same
                ? written
                : null), options);
    }

    /// The route as the form's box shows it.
    ///
    /// @param read the read, or null for none
    /// @return the route's text, or empty for the records the format starts with
    public static String routeText(final ReadFormat read) {
        return read == null || read.route().isRoot()
                ? ""
                : read.route().text();
    }

    // The route typed, where the format takes one; where it takes none, the one the read was
    // written with, which the form does not show
    private static Route route(final ShapeshifterFormats.Format format, final String text,
                               final ReadFormat written) {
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

    private static boolean listed(final ShapeshifterFormats.Format format, final String name) {
        for (final ShapeshifterFormats.Option option : format.getOptions()) {
            if (option.getName().equals(name)) {
                return true;
            }
        }
        return false;
    }
}
