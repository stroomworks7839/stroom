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

/// The numeric family of the wire format: the transforms that make or work a number. Each takes
/// a `select` and binds an optional `name`; `format-number` takes a `picture` besides.
final class NumberJson {

    private NumberJson() {
    }

    /// Reads an instruction of this family.
    ///
    /// @param kind the instruction's kind, its tag
    /// @param body the instruction's body
    /// @return the instruction, or null where the kind is not of this family
    static Instruction read(final String kind, final JsonValue body) {
        return switch (kind) {
            case "number" -> new Instruction.Number(InstructionJson.selectOnly(body, "number"), name(body));
            case "add" -> new Instruction.Add(InstructionJson.selectOnly(body, "add"), name(body));
            case "subtract" -> new Instruction.Subtract(InstructionJson.selectOnly(body, "subtract"), name(body));
            case "multiply" -> new Instruction.Multiply(InstructionJson.selectOnly(body, "multiply"), name(body));
            case "divide" -> new Instruction.Divide(InstructionJson.selectOnly(body, "divide"), name(body));
            case "mod" -> new Instruction.Mod(InstructionJson.selectOnly(body, "mod"), name(body));
            case "round" -> new Instruction.Round(InstructionJson.selectOnly(body, "round"), name(body));
            case "floor" -> new Instruction.Floor(InstructionJson.selectOnly(body, "floor"), name(body));
            case "ceiling" -> new Instruction.Ceiling(InstructionJson.selectOnly(body, "ceiling"), name(body));
            case "abs" -> new Instruction.Abs(InstructionJson.selectOnly(body, "abs"), name(body));
            case "format-number" -> {
                JsonFields.checkFields(body, "format-number", "select", "picture", "name");
                yield new Instruction.FormatNumber(
                        InstructionJson.select(body),
                        JsonFields.text(body, "picture", "format-number"),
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
        if (instruction instanceof final Instruction.Number value) {
            return JsonFields.wrap("number", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.Add value) {
            return JsonFields.wrap("add", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.Subtract value) {
            return JsonFields.wrap("subtract", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.Multiply value) {
            return JsonFields.wrap("multiply", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.Divide value) {
            return JsonFields.wrap("divide", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.Mod value) {
            return JsonFields.wrap("mod", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.Round value) {
            return JsonFields.wrap("round", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.Floor value) {
            return JsonFields.wrap("floor", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.Ceiling value) {
            return JsonFields.wrap("ceiling", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.Abs value) {
            return JsonFields.wrap("abs", InstructionJson.selectAndName(value.select(), value.name()));
        } else if (instruction instanceof final Instruction.FormatNumber value) {
            return JsonFields.wrap("format-number", InstructionJson.selectAndMarker(value.select(), "picture",
                    value.picture(), value.name()));
        } else {
            return null;
        }
    }

    private static String name(final JsonValue body) {
        return JsonFields.optionalText(body, "name");
    }
}
