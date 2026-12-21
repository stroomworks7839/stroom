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

import java.util.List;

/// An instruction on the wire, `{"kind": {...}}`: the tag read here, the body handed to the family
/// the kind belongs to. Each family reads and writes its own kinds together, because the round
/// trip is the property that matters, and answers null for a kind or an instruction it does not
/// have:
///
/// - [FlowJson]: what decides what runs, and where: branches, loops, dispatch, variables.
/// - [ContentJson]: what writes to the output: text, values, copies, elements, attributes.
/// - [InvokeJson]: a function called, and a format read.
/// - [TextJson]: the string and date transforms.
/// - [NumberJson]: the numeric transforms.
/// - [MutationJson]: the changes to a collection a name holds.
///
/// That every instruction has a reader and a writer is held by the engine's `TestEveryVariant`,
/// which round-trips one of every permitted variant: the GWT client compiles this module at
/// source level 17, which has no switch over a sealed type to say it here.
final class InstructionJson {

    private InstructionJson() {
    }

    /// Reads an instruction.
    ///
    /// @param node the instruction's JSON, a single-key object
    /// @return the instruction
    /// @throws ConfigException where the node is not an instruction, or its kind is unknown
    static Instruction read(final JsonValue node) {
        final JsonFields.Tagged tagged = JsonFields.tag(node, "instruction");
        final String kind = tagged.name();
        final JsonValue body = tagged.body();
        Instruction read = FlowJson.read(kind, body);
        if (read == null) {
            read = ContentJson.read(kind, body);
        }
        if (read == null) {
            read = InvokeJson.read(kind, body);
        }
        if (read == null) {
            read = TextJson.read(kind, body);
        }
        if (read == null) {
            read = NumberJson.read(kind, body);
        }
        if (read == null) {
            read = MutationJson.read(kind, body);
        }
        if (read == null) {
            throw new ConfigException("Unknown instruction: " + kind);
        }
        return read;
    }

    /// Writes an instruction.
    ///
    /// @param instruction the instruction
    /// @return its JSON, a single-key object
    static JsonValue write(final Instruction instruction) {
        JsonValue written = FlowJson.write(instruction);
        if (written == null) {
            written = ContentJson.write(instruction);
        }
        if (written == null) {
            written = InvokeJson.write(instruction);
        }
        if (written == null) {
            written = TextJson.write(instruction);
        }
        if (written == null) {
            written = NumberJson.write(instruction);
        }
        if (written == null) {
            written = MutationJson.write(instruction);
        }
        if (written == null) {
            throw new IllegalStateException("Unknown variant: " + instruction);
        }
        return written;
    }

    /// Reads a list of instructions, a body.
    ///
    /// @param body  the object the list is a field of
    /// @param field the field's name
    /// @return the instructions, empty where the field is absent
    static List<Instruction> body(final JsonValue body, final String field) {
        return JsonFields.list(body.get(field), field, InstructionJson::read);
    }

    /// Writes a list of instructions, a body.
    ///
    /// @param body the instructions
    /// @return their JSON array
    static JsonArray body(final List<Instruction> body) {
        return JsonFields.array(body, InstructionJson::write);
    }

    /// Reads a `select` list.
    ///
    /// @param body the instruction's body
    /// @return the references, empty where there is no `select`
    static List<RefExpression> select(final JsonValue body) {
        return JsonFields.list(body.get("select"), "select", ReferenceJson::readRef);
    }

    /// The `select` list of a one-input transform, having checked its fields: every such
    /// transform has `select` and `name` and nothing else.
    ///
    /// @param body  the transform's body
    /// @param owner the transform's kind, for a refusal
    /// @return the references
    static List<RefExpression> selectOnly(final JsonValue body, final String owner) {
        JsonFields.checkFields(body, owner, "select", "name");
        return select(body);
    }

    /// The body of a one-input transform: its `select` and, where it binds one, its `name`.
    ///
    /// @param select the references
    /// @param name   the name bound, or null
    /// @return the body
    static JsonObject selectAndName(final List<RefExpression> select, final String name) {
        final JsonObject body = new JsonObject();
        body.put("select", JsonFields.array(select, ReferenceJson::writeRef));
        JsonFields.putIfPresent(body, "name", name);
        return body;
    }

    /// The body of a one-input transform with one string parameter beside its `select`.
    ///
    /// @param select    the references
    /// @param field     the parameter's field
    /// @param parameter the parameter
    /// @param name      the name bound, or null
    /// @return the body
    static JsonObject selectAndMarker(final List<RefExpression> select,
                                      final String field,
                                      final String parameter,
                                      final String name) {
        final JsonObject body = selectAndName(select, name);
        body.put(field, parameter);
        return body;
    }
}
