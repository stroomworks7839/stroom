/*
 * Copyright 2016-2026 Crown Copyright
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

package stroom.shapeshifter.config.json;

import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.Conditions;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template.RegexFlags;

import java.util.Map;

/// The match family of the wire format: match expressions and regex flags, read and written
/// together, because the round trip is the property that matters and it is kept most easily
/// where both halves can be seen at once. The pattern tree and the match sequence are
/// [PatternJson].
final class MatchJson {

    private MatchJson() {
    }

    static RegexFlags readFlags(final JsonValue node) {
        if (node == null || node.isNull()) {
            return RegexFlags.none();
        }
        JsonFields.checkFields(node, "flags", "case_insensitive", "dot_all");
        return new RegexFlags(
                JsonFields.flag(node, "case_insensitive"), JsonFields.flag(node, "dot_all"));
    }

    static JsonObject writeFlags(final RegexFlags flags) {
        final JsonObject node = new JsonObject();
        node.put("case_insensitive", flags.caseInsensitive());
        node.put("dot_all", flags.dotAll());
        return node;
    }

    static MatchExpression readMatch(final JsonValue node) {
        final JsonFields.Tagged tagged = JsonFields.tag(node, "match expression");
        final JsonValue body = tagged.body();
        return switch (tagged.name()) {
            case "regex" -> {
                JsonFields.checkFields(body, "regex", "pattern", "flags", "advance");
                yield new MatchExpression.Regex(
                        JsonFields.text(body, "pattern", "regex"), readFlags(body.get("flags")),
                        JsonFields.integer(body, "advance", "regex", 0));
            }
            case "delimiter" -> {
                JsonFields.checkFields(body, "delimiter", "delimiter", "escape", "container_start", "container_end");
                yield new MatchExpression.Delimiter(
                        JsonFields.text(body, "delimiter", "delimiter"),
                        JsonFields.optionalText(body, "escape"),
                        JsonFields.optionalText(body, "container_start"),
                        JsonFields.optionalText(body, "container_end"));
            }
            case "pattern" -> new MatchExpression.Pattern(PatternJson.readNode(body));
            case "parts" -> new MatchExpression.Parts(JsonFields.list(body, "parts", PatternJson::readPart));
            case "source" -> {
                JsonFields.checkFields(body, "source");
                yield new MatchExpression.Source();
            }
            case "all" -> {
                JsonFields.checkFields(body, "all");
                yield new MatchExpression.All();
            }
            case "path" -> {
                // A bare name, or an empty body beside conditions, is the root: the value dispatched
                if (body.isString()) {
                    yield new MatchExpression.Path(Route.parse(body.asString()));
                }
                JsonFields.checkFields(body, "path");
                yield new MatchExpression.Path(Route.ROOT);
            }
            case "value" -> {
                JsonFields.checkFields(body, "value", "type");
                final JsonValue type = body.get("type");
                yield new MatchExpression.Value(type == null || type.isNull()
                        ? null
                        : JsonFields.lowercase(Cast.class, type.asString(), "value type"));
            }
            default -> throw new ConfigException("Unknown match expression: " + tagged.name());
        };
    }

    /// A template's match as written, or null where it has none: a template with no match key is
    /// called by name, and so is one whose match is `conditions` alone, which the template refuses for
    /// having nothing to test (design 51 M11, §6.3).
    ///
    /// @param node the match as written, or null
    /// @return the match, or null
    static MatchExpression readOptionalMatch(final JsonValue node) {
        if (node == null) {
            return null;
        }
        if (node.isObject() && node.get("conditions") != null && node.size() == 1) {
            return null;
        }
        return readMatch(withoutConditions(node));
    }

    /// A match as written, its `conditions` taken out: the match is a name or a single-key object, and
    /// `conditions` is the one key written beside it (design 51 §6.3).
    ///
    /// @param node the match as written
    /// @return the match alone
    static JsonValue withoutConditions(final JsonValue node) {
        if (node == null || !node.isObject() || node.get("conditions") == null) {
            return node;
        }
        final JsonObject match = new JsonObject();
        for (final Map.Entry<String, JsonValue> entry : ((JsonObject) node).entries()) {
            if (!entry.getKey().equals("conditions")) {
                match.put(entry.getKey(), entry.getValue());
            }
        }
        return match;
    }

    /// The `conditions` written beside a match, or null where there is none.
    ///
    /// @param node the match as written
    /// @return the conditions, or null
    static Conditions readConditions(final JsonValue node) {
        final JsonValue conditions = node == null || !node.isObject() ? null : node.get("conditions");
        if (conditions == null || conditions.isNull()) {
            return null;
        }
        JsonFields.checkFields(conditions, "conditions", "let", "test");
        return new Conditions(JsonFields.list(conditions.get("let"), "let", OutputJson::readOutput),
                ConditionJson.readCondition(JsonFields.required(conditions, "test", "conditions")));
    }

    /// A match written, with its `conditions` beside it where it has one: a match written as a name is
    /// written as a key of its own then, with an empty body.
    ///
    /// @param match the match
    /// @param conditions its conditions, or null
    /// @return the match as written
    static JsonValue writeMatch(final MatchExpression match, final Conditions conditions) {
        final JsonValue written = writeMatch(match);
        if (conditions == null) {
            return written;
        }
        final JsonObject node = written.isObject()
                ? (JsonObject) written
                : JsonFields.wrap(written.asString(), new JsonObject());
        final JsonObject body = new JsonObject();
        if (!conditions.let().isEmpty()) {
            body.put("let", JsonFields.array(conditions.let(), OutputJson::writeOutput));
        }
        body.put("test", ConditionJson.writeCondition(conditions.test()));
        return node.put("conditions", body);
    }

    static JsonValue writeMatch(final MatchExpression match) {
        if (match instanceof MatchExpression.Regex regex) {
            final JsonObject body = new JsonObject();
            body.put("pattern", regex.pattern());
            body.put("flags", writeFlags(regex.flags()));
            body.put("advance", regex.advance());
            return JsonFields.wrap("regex", body);
        } else if (match instanceof MatchExpression.Delimiter delimiter) {
            final JsonObject body = new JsonObject();
            body.put("delimiter", delimiter.delimiter());
            JsonFields.putIfPresent(body, "escape", delimiter.escape());
            JsonFields.putIfPresent(body, "container_start", delimiter.containerStart());
            JsonFields.putIfPresent(body, "container_end", delimiter.containerEnd());
            return JsonFields.wrap("delimiter", body);
        } else if (match instanceof MatchExpression.Pattern pattern) {
            return JsonFields.wrap("pattern", PatternJson.writeNode(pattern.node()));
        } else if (match instanceof MatchExpression.Parts parts) {
            return JsonFields.wrap("parts", JsonFields.array(parts.parts(), PatternJson::writePart));
        } else if (match instanceof MatchExpression.Source) {
            return new JsonString("source");
        } else if (match instanceof MatchExpression.All) {
            return new JsonString("all");
        } else if (match instanceof final MatchExpression.Path path) {
            return path.route().isRoot()
                    ? new JsonString("path")
                    : JsonFields.wrap("path", new JsonString(path.route().text()));
        } else if (match instanceof final MatchExpression.Value value) {
            return value.type() == null
                    ? new JsonString("value")
                    : JsonFields.wrap("value", new JsonObject().put("type", JsonFields.label(value.type())));
        } else {
            throw new IllegalStateException("Unknown variant: " + match);
        }

    }
}
