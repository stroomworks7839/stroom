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

import stroom.shapeshifter.config.Instruction;
import stroom.shapeshifter.config.Severity;

/// The content family of the wire format: what writes to the output. `text`, `value-of`, `copy`,
/// `element`, `attribute`, `namespace`, and `emit-error`, which writes to the run's errors.
final class ContentJson {

    private ContentJson() {
    }

    /// Reads an instruction of this family.
    ///
    /// @param kind the instruction's kind, its tag
    /// @param body the instruction's body
    /// @return the instruction, or null where the kind is not of this family
    static Instruction read(final String kind, final JsonValue body) {
        return switch (kind) {
            case "text" -> new Instruction.Text(JsonFields.text(body, "text"));
            case "value-of" -> new Instruction.ValueOf(ReferenceJson.readRef(body));
            case "copy" -> {
                JsonFields.checkFields(body, "copy", "select");
                yield new Instruction.Copy(ReferenceJson.readRef(JsonFields.required(body, "select", "copy")));
            }
            case "element" -> {
                JsonFields.checkFields(body, "element", "name", "namespace", "omit-if-empty", "body");
                yield new Instruction.Element(
                        JsonFields.text(body, "name", "element"),
                        JsonFields.optionalText(body, "namespace"),
                        JsonFields.flag(body, "omit-if-empty"),
                        InstructionJson.body(body, "body"));
            }
            case "attribute" -> {
                JsonFields.checkFields(body, "attribute", "name", "omit-if-empty", "body");
                yield new Instruction.Attribute(
                        JsonFields.text(body, "name", "attribute"),
                        JsonFields.flag(body, "omit-if-empty"),
                        InstructionJson.body(body, "body"));
            }
            case "namespace" -> {
                JsonFields.checkFields(body, "namespace", "prefix", "uri");
                yield new Instruction.Namespace(JsonFields.optionalText(body, "prefix"),
                        JsonFields.text(body, "uri", "namespace"));
            }
            case "emit-error" -> {
                JsonFields.checkFields(body, "emit-error", "severity", "message");
                final Severity level = JsonFields.lowercase(
                        Severity.class, JsonFields.text(body, "severity", "emit-error"), "emit-error severity");
                yield new Instruction.EmitError(level,
                        ReferenceJson.readRef(JsonFields.required(body, "message", "emit-error")));
            }
            default -> null;
        };
    }

    /// Writes an instruction of this family.
    ///
    /// @param instruction the instruction
    /// @return its JSON, or null where it is not of this family
    static JsonValue write(final Instruction instruction) {
        if (instruction instanceof final Instruction.Text value) {
            return JsonFields.wrap("text", new JsonString(value.value()));
        } else if (instruction instanceof final Instruction.ValueOf value) {
            return JsonFields.wrap("value-of", ReferenceJson.writeRef(value.select()));
        } else if (instruction instanceof final Instruction.Copy value) {
            final JsonObject body = new JsonObject();
            body.put("select", ReferenceJson.writeRef(value.select()));
            return JsonFields.wrap("copy", body);
        } else if (instruction instanceof final Instruction.Element value) {
            final JsonObject body = new JsonObject();
            body.put("name", value.name());
            JsonFields.putIfPresent(body, "namespace", value.namespace());
            if (value.omitIfEmpty()) {
                body.put("omit-if-empty", true);
            }
            body.put("body", InstructionJson.body(value.body()));
            return JsonFields.wrap("element", body);
        } else if (instruction instanceof final Instruction.Attribute value) {
            final JsonObject body = new JsonObject();
            body.put("name", value.name());
            if (value.omitIfEmpty()) {
                body.put("omit-if-empty", true);
            }
            body.put("body", InstructionJson.body(value.body()));
            return JsonFields.wrap("attribute", body);
        } else if (instruction instanceof final Instruction.Namespace value) {
            final JsonObject body = new JsonObject();
            JsonFields.putIfPresent(body, "prefix", value.prefix());
            body.put("uri", value.uri());
            return JsonFields.wrap("namespace", body);
        } else if (instruction instanceof final Instruction.EmitError value) {
            final JsonObject body = new JsonObject();
            body.put("severity", JsonFields.label(value.severity()));
            body.put("message", ReferenceJson.writeRef(value.message()));
            return JsonFields.wrap("emit-error", body);
        } else {
            return null;
        }
    }
}
