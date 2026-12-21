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

package stroom.shapeshifter.config.json;

import stroom.shapeshifter.config.Codec;
import stroom.shapeshifter.config.Instruction;

/// The text family of the wire format: the transforms that work a string, and the two that
/// parse and format a date. Each takes a `select` and binds an optional `name`.
final class TextJson {

    private TextJson() {
    }

    /// Reads an instruction of this family.
    ///
    /// @param kind the instruction's kind, its tag
    /// @param body the instruction's body
    /// @return the instruction, or null where the kind is not of this family
    static Instruction read(final String kind, final JsonValue body) {
        return switch (kind) {
            case "translate" -> {
                JsonFields.checkFields(body, "translate", "select", "from", "to", "name");
                yield new Instruction.Translate(
                        InstructionJson.select(body),
                        JsonFields.list(body.get("from"), "from", JsonValue::asString),
                        JsonFields.list(body.get("to"), "to", JsonValue::asString),
                        name(body));
            }
            case "string-join" -> {
                JsonFields.checkFields(body, "string-join", "select", "separator", "name");
                yield new Instruction.StringJoin(
                        InstructionJson.select(body),
                        JsonFields.optionalText(body, "separator"),
                        name(body));
            }
            case "replace" -> {
                JsonFields.checkFields(body, "replace", "select", "pattern", "replacement", "is-regex", "name");
                yield new Instruction.Replace(
                        InstructionJson.select(body),
                        JsonFields.text(body, "pattern", "replace"),
                        JsonFields.text(body, "replacement", "replace"),
                        JsonFields.flag(body, "is-regex"),
                        name(body));
            }
            case "decode" -> {
                JsonFields.checkFields(body, "decode", "select", "codec", "name");
                yield new Instruction.Decode(InstructionJson.select(body),
                        JsonFields.lowercase(Codec.class, JsonFields.text(body, "codec", "decode"), "codec"),
                        name(body));
            }
            case "lower-case" -> new Instruction.LowerCase(InstructionJson.selectOnly(body, "lower-case"), name(body));
            case "upper-case" -> new Instruction.UpperCase(InstructionJson.selectOnly(body, "upper-case"), name(body));
            case "normalize-space" -> new Instruction.NormalizeSpace(
                    InstructionJson.selectOnly(body, "normalize-space"), name(body));
            case "trim" -> new Instruction.Trim(InstructionJson.selectOnly(body, "trim"), name(body));
            case "string-length" -> new Instruction.StringLength(
                    InstructionJson.selectOnly(body, "string-length"), name(body));
            case "substring" -> {
                JsonFields.checkFields(body, "substring", "select", "start", "length", "name");
                final JsonValue start = JsonFields.optional(body, "start");
                final JsonValue length = JsonFields.optional(body, "length");
                yield new Instruction.Substring(
                        InstructionJson.select(body),
                        start == null ? null : JsonFields.integer(start, "substring start"),
                        length == null ? null : JsonFields.integer(length, "substring length"),
                        name(body));
            }
            case "tokenize" -> {
                JsonFields.checkFields(body, "tokenize", "select", "delimiter", "name");
                yield new Instruction.Tokenize(
                        InstructionJson.select(body),
                        JsonFields.text(body, "delimiter", "tokenize"),
                        name(body));
            }
            case "substring-before" -> {
                JsonFields.checkFields(body, "substring-before", "select", "marker", "name");
                yield new Instruction.SubstringBefore(
                        InstructionJson.select(body),
                        JsonFields.text(body, "marker", "substring-before"),
                        name(body));
            }
            case "substring-after" -> {
                JsonFields.checkFields(body, "substring-after", "select", "marker", "name");
                yield new Instruction.SubstringAfter(
                        InstructionJson.select(body),
                        JsonFields.text(body, "marker", "substring-after"),
                        name(body));
            }
            case "starts-with" -> {
                JsonFields.checkFields(body, "starts-with", "select", "prefix", "name");
                yield new Instruction.StartsWith(
                        InstructionJson.select(body),
                        JsonFields.text(body, "prefix", "starts-with"),
                        name(body));
            }
            case "ends-with" -> {
                JsonFields.checkFields(body, "ends-with", "select", "suffix", "name");
                yield new Instruction.EndsWith(
                        InstructionJson.select(body),
                        JsonFields.text(body, "suffix", "ends-with"),
                        name(body));
            }
            case "contains" -> {
                JsonFields.checkFields(body, "contains", "select", "substring", "name");
                yield new Instruction.Contains(
                        InstructionJson.select(body),
                        JsonFields.text(body, "substring", "contains"),
                        name(body));
            }
            case "parse-date" -> {
                JsonFields.checkFields(body, "parse-date", "select", "pattern", "timezone", "reference", "name");
                yield new Instruction.ParseDate(
                        InstructionJson.select(body),
                        JsonFields.text(body, "pattern", "parse-date"),
                        JsonFields.optionalText(body, "timezone"),
                        ReferenceJson.optionalRef(body, "reference"),
                        name(body));
            }
            case "format-date" -> {
                JsonFields.checkFields(body, "format-date", "select", "pattern", "timezone", "name");
                yield new Instruction.FormatDate(
                        InstructionJson.select(body),
                        JsonFields.text(body, "pattern", "format-date"),
                        JsonFields.optionalText(body, "timezone"),
                        name(body));
            }
            default -> null;
        };
    }

    /// Writes an instruction of this family.
    ///
    /// @param instruction the instruction
    /// @return its JSON, or null where it is not of this family
    static JsonValue write(final Instruction instruction) {
        if (instruction instanceof final Instruction.Translate value) {
            final JsonObject body = new JsonObject();
            body.put("select", JsonFields.array(value.select(), ReferenceJson::writeRef));
            final JsonArray from = body.putArray("from");
            value.from().forEach(from::add);
            final JsonArray to = body.putArray("to");
            value.to().forEach(to::add);
            JsonFields.putIfPresent(body, "name", value.name());
            return JsonFields.wrap("translate", body);
        } else if (instruction instanceof final Instruction.StringJoin value) {
            final JsonObject body = new JsonObject();
            body.put("select", JsonFields.array(value.select(), ReferenceJson::writeRef));
            JsonFields.putIfPresent(body, "separator", value.separator());
            JsonFields.putIfPresent(body, "name", value.name());
            return JsonFields.wrap("string-join", body);
        } else if (instruction instanceof final Instruction.Replace value) {
            final JsonObject body = new JsonObject();
            body.put("select", JsonFields.array(value.select(), ReferenceJson::writeRef));
            body.put("pattern", value.pattern());
            body.put("replacement", value.replacement());
            body.put("is-regex", value.isRegex());
            JsonFields.putIfPresent(body, "name", value.name());
            return JsonFields.wrap("replace", body);
        } else if (instruction instanceof final Instruction.Decode value) {
            final JsonObject body = InstructionJson.selectAndName(value.select(), value.name());
            body.put("codec", JsonFields.label(value.codec()));
            return JsonFields.wrap("decode", body);
        } else if (instruction instanceof final Instruction.LowerCase value) {
            return JsonFields.wrap("lower-case", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.UpperCase value) {
            return JsonFields.wrap("upper-case", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.NormalizeSpace value) {
            return JsonFields.wrap("normalize-space", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.Trim value) {
            return JsonFields.wrap("trim", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.StringLength value) {
            return JsonFields.wrap("string-length", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.Substring value) {
            final JsonObject body = new JsonObject();
            body.put("select", JsonFields.array(value.select(), ReferenceJson::writeRef));
            if (value.start() != null) {
                body.put("start", value.start());
            }
            if (value.length() != null) {
                body.put("length", value.length());
            }
            JsonFields.putIfPresent(body, "name", value.name());
            return JsonFields.wrap("substring", body);
        } else if (instruction instanceof final Instruction.Tokenize value) {
            final JsonObject body = new JsonObject();
            body.put("select", JsonFields.array(value.select(), ReferenceJson::writeRef));
            body.put("delimiter", value.delimiter());
            JsonFields.putIfPresent(body, "name", value.name());
            return JsonFields.wrap("tokenize", body);
        } else if (instruction instanceof final Instruction.SubstringBefore value) {
            return JsonFields.wrap("substring-before", InstructionJson.selectAndMarker(value.select(), "marker",
                    value.marker(), value.name()));
        } else if (instruction instanceof final Instruction.SubstringAfter value) {
            return JsonFields.wrap("substring-after", InstructionJson.selectAndMarker(value.select(), "marker",
                    value.marker(), value.name()));
        } else if (instruction instanceof final Instruction.StartsWith value) {
            return JsonFields.wrap("starts-with", InstructionJson.selectAndMarker(value.select(), "prefix",
                    value.prefix(), value.name()));
        } else if (instruction instanceof final Instruction.EndsWith value) {
            return JsonFields.wrap("ends-with", InstructionJson.selectAndMarker(value.select(), "suffix",
                    value.suffix(), value.name()));
        } else if (instruction instanceof final Instruction.Contains value) {
            return JsonFields.wrap("contains", InstructionJson.selectAndMarker(value.select(), "substring",
                    value.substring(), value.name()));
        } else if (instruction instanceof final Instruction.ParseDate value) {
            final JsonObject body = InstructionJson.selectAndMarker(value.select(), "pattern",
                    value.pattern(), value.name());
            JsonFields.putIfPresent(body, "timezone", value.timezone());
            if (value.reference() != null) {
                body.put("reference", ReferenceJson.writeRef(value.reference()));
            }
            return JsonFields.wrap("parse-date", body);
        } else if (instruction instanceof final Instruction.FormatDate value) {
            final JsonObject body = InstructionJson.selectAndMarker(value.select(), "pattern",
                    value.pattern(), value.name());
            JsonFields.putIfPresent(body, "timezone", value.timezone());
            return JsonFields.wrap("format-date", body);
        } else {
            return null;
        }
    }

    private static String name(final JsonValue body) {
        return JsonFields.optionalText(body, "name");
    }
}
