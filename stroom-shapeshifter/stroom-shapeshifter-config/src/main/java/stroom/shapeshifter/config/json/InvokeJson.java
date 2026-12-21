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

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Instruction;

import java.util.LinkedHashMap;
import java.util.Map;

/// The invoking family of the wire format: what hands its input to something this Stroom has
/// registered. `call` calls a function; `read` reads with a format, with the format's options.
final class InvokeJson {

    private InvokeJson() {
    }

    /// Reads an instruction of this family.
    ///
    /// @param kind the instruction's kind, its tag
    /// @param body the instruction's body
    /// @return the instruction, or null where the kind is not of this family
    static Instruction read(final String kind, final JsonValue body) {
        return switch (kind) {
            case "call" -> {
                JsonFields.checkFields(body, "call", "function", "select", "name");
                yield new Instruction.Call(JsonFields.text(body, "function", "call"),
                        InstructionJson.select(body),
                        JsonFields.optionalText(body, "name"));
            }
            case "read" -> {
                JsonFields.checkFields(body, "read", "format", "select", "options", "encoding", "name");
                yield new Instruction.Read(JsonFields.text(body, "format", "read"),
                        InstructionJson.select(body),
                        readOptions(JsonFields.optional(body, "options")),
                        JsonFields.optionalText(body, "encoding"),
                        JsonFields.optionalText(body, "name"));
            }
            default -> null;
        };
    }

    /// Writes an instruction of this family.
    ///
    /// @param instruction the instruction
    /// @return its JSON, or null where it is not of this family
    static JsonValue write(final Instruction instruction) {
        if (instruction instanceof final Instruction.Call value) {
            final JsonObject body = new JsonObject();
            body.put("function", value.function());
            body.put("select", JsonFields.array(value.select(), ReferenceJson::writeRef));
            JsonFields.putIfPresent(body, "name", value.name());
            return JsonFields.wrap("call", body);
        } else if (instruction instanceof final Instruction.Read value) {
            final JsonObject body = new JsonObject();
            body.put("format", value.format());
            body.put("select", JsonFields.array(value.select(), ReferenceJson::writeRef));
            if (!value.options().isEmpty()) {
                body.put("options", writeOptions(value.options()));
            }
            JsonFields.putIfPresent(body, "encoding", value.encoding());
            JsonFields.putIfPresent(body, "name", value.name());
            return JsonFields.wrap("read", body);
        } else {
            return null;
        }
    }

    // A read's options, {"name": "value"}, by name in the order written
    private static Map<String, String> readOptions(final JsonValue node) {
        final Map<String, String> options = new LinkedHashMap<>();
        if (node != null) {
            if (!node.isObject()) {
                throw new ConfigException("A read's options are an object of names and values, not "
                                          + node.shape());
            }
            for (final Map.Entry<String, JsonValue> option : ((JsonObject) node).entries()) {
                options.put(option.getKey(),
                        JsonFields.text(option.getValue(), "read option '" + option.getKey() + "'"));
            }
        }
        return options;
    }

    private static JsonObject writeOptions(final Map<String, String> options) {
        final JsonObject node = new JsonObject();
        for (final Map.Entry<String, String> option : options.entrySet()) {
            node.put(option.getKey(), option.getValue());
        }
        return node;
    }
}
