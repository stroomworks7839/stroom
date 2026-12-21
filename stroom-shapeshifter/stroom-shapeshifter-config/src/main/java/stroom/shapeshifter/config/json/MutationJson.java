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
import stroom.shapeshifter.config.RefExpression;

/// The mutation family of the wire format: the changes to a collection a name holds. `append`,
/// `insert`, `put`, `remove` and `clear`, each naming its collection with `name`, the sugar for a
/// declared name, or `target`, a reference reaching a nested one.
final class MutationJson {

    private MutationJson() {
    }

    /// Reads an instruction of this family.
    ///
    /// @param kind the instruction's kind, its tag
    /// @param body the instruction's body
    /// @return the instruction, or null where the kind is not of this family
    static Instruction read(final String kind, final JsonValue body) {
        return switch (kind) {
            case "append" -> {
                JsonFields.checkFields(body, "append", "name", "target", "select");
                yield new Instruction.Append(target(body, "append"),
                        ReferenceJson.readRef(JsonFields.required(body, "select", "append")));
            }
            case "insert" -> {
                JsonFields.checkFields(body, "insert", "name", "target", "position", "select");
                yield new Instruction.Insert(target(body, "insert"),
                        ReferenceJson.readRefOrText(JsonFields.required(body, "position", "insert")),
                        ReferenceJson.readRef(JsonFields.required(body, "select", "insert")));
            }
            case "put" -> {
                JsonFields.checkFields(body, "put", "name", "target", "key", "select");
                final JsonValue key = JsonFields.optional(body, "key");
                yield new Instruction.Put(target(body, "put"),
                        key == null ? null : ReferenceJson.readRefOrText(key),
                        ReferenceJson.readRef(JsonFields.required(body, "select", "put")));
            }
            case "remove" -> {
                JsonFields.checkFields(body, "remove", "name", "target", "key");
                yield new Instruction.Remove(target(body, "remove"),
                        ReferenceJson.readRefOrText(JsonFields.required(body, "key", "remove")));
            }
            case "clear" -> {
                JsonFields.checkFields(body, "clear", "name", "target");
                yield new Instruction.Clear(target(body, "clear"));
            }
            default -> null;
        };
    }

    /// Writes an instruction of this family.
    ///
    /// @param instruction the instruction
    /// @return its JSON, or null where it is not of this family
    static JsonValue write(final Instruction instruction) {
        if (instruction instanceof final Instruction.Append value) {
            final JsonObject body = target(value.target());
            body.put("select", ReferenceJson.writeRef(value.select()));
            return JsonFields.wrap("append", body);
        } else if (instruction instanceof final Instruction.Insert value) {
            final JsonObject body = target(value.target());
            body.put("position", ReferenceJson.writeRefOrText(value.position()));
            body.put("select", ReferenceJson.writeRef(value.select()));
            return JsonFields.wrap("insert", body);
        } else if (instruction instanceof final Instruction.Put value) {
            final JsonObject body = target(value.target());
            if (value.key() != null) {
                body.put("key", ReferenceJson.writeRefOrText(value.key()));
            }
            body.put("select", ReferenceJson.writeRef(value.select()));
            return JsonFields.wrap("put", body);
        } else if (instruction instanceof final Instruction.Remove value) {
            final JsonObject body = target(value.target());
            body.put("key", ReferenceJson.writeRefOrText(value.key()));
            return JsonFields.wrap("remove", body);
        } else if (instruction instanceof final Instruction.Clear value) {
            return JsonFields.wrap("clear", target(value.target()));
        } else {
            return null;
        }
    }

    // A mutation's target: "name" or "target", one or the other
    private static RefExpression target(final JsonValue body, final String what) {
        final String name = JsonFields.optionalText(body, "name");
        final JsonValue target = JsonFields.optional(body, "target");
        if ((name == null) == (target == null)) {
            throw new ConfigException("A " + what + " names its collection with name or target, one of them");
        }
        return name != null ? ReferenceJson.nameRef(name) : ReferenceJson.readRef(target);
    }

    private static JsonObject target(final RefExpression target) {
        final JsonObject body = new JsonObject();
        final String name = target.bareName();
        if (name != null) {
            body.put("name", name);
        } else {
            body.put("target", ReferenceJson.writeRef(target));
        }
        return body;
    }
}
