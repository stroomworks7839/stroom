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
import stroom.shapeshifter.config.Instruction.ApplyDirective;
import stroom.shapeshifter.config.Instruction.Param;
import stroom.shapeshifter.config.Instruction.SwitchCase;
import stroom.shapeshifter.config.Instruction.WhenBranch;
import stroom.shapeshifter.config.OnNoMatch;

/// The flow family of the wire format: what decides what runs, and where. Branches (`if`,
/// `choose`, `switch`), loops (`for-each`, `for-each-group`), dispatch (`apply-templates`,
/// `call-template`) and `variable`, with the parts only they have: branches, cases, sorts,
/// parameters and the apply directive.
final class FlowJson {

    private FlowJson() {
    }

    /// Reads an instruction of this family.
    ///
    /// @param kind the instruction's kind, its tag
    /// @param body the instruction's body
    /// @return the instruction, or null where the kind is not of this family
    static Instruction read(final String kind, final JsonValue body) {
        return switch (kind) {
            case "if" -> {
                JsonFields.checkFields(body, "if", "test", "then");
                yield new Instruction.If(
                        ConditionJson.readCondition(JsonFields.required(body, "test", "if")),
                        InstructionJson.body(body, "then"));
            }
            case "choose" -> {
                JsonFields.checkFields(body, "choose", "when", "otherwise");
                yield new Instruction.Choose(
                        JsonFields.list(body.get("when"), "when", FlowJson::readWhen),
                        InstructionJson.body(body, "otherwise"));
            }
            case "switch" -> {
                JsonFields.checkFields(body, "switch", "select", "cases", "default");
                yield new Instruction.Switch(
                        ReferenceJson.readRef(JsonFields.required(body, "select", "switch")),
                        JsonFields.list(body.get("cases"), "cases", FlowJson::readCase),
                        InstructionJson.body(body, "default"));
            }
            case "apply-templates" -> new Instruction.ApplyTemplates(readApply(body));
            case "call-template" -> {
                JsonFields.checkFields(body, "call-template", "name", "with-param");
                yield new Instruction.CallTemplate(
                        JsonFields.text(body, "name", "call-template"),
                        JsonFields.list(body.get("with-param"), "with-param", FlowJson::readParam));
            }
            case "variable" -> {
                JsonFields.checkFields(body, "variable", "name", "body");
                yield new Instruction.Variable(
                        JsonFields.text(body, "name", "variable"), InstructionJson.body(body, "body"));
            }
            case "for-each-group" -> {
                JsonFields.checkFields(body, "for-each-group", "select", "group-by", "body");
                yield new Instruction.ForEachGroup(
                        ReferenceJson.readRefOrName(JsonFields.required(body, "select", "for-each-group")),
                        ReferenceJson.optionalRef(body, "group-by"),
                        InstructionJson.body(body, "body"));
            }
            case "for-each" -> {
                JsonFields.checkFields(body, "for-each", "select", "as", "as-key", "sort", "body");
                yield new Instruction.ForEach(
                        ReferenceJson.readRefOrName(JsonFields.required(body, "select", "for-each")),
                        JsonFields.optionalText(body, "as"),
                        JsonFields.optionalText(body, "as-key"),
                        JsonFields.list(body.get("sort"), "sort", FlowJson::readSort),
                        InstructionJson.body(body, "body"));
            }
            default -> null;
        };
    }

    /// Writes an instruction of this family.
    ///
    /// @param instruction the instruction
    /// @return its JSON, or null where it is not of this family
    static JsonValue write(final Instruction instruction) {
        if (instruction instanceof final Instruction.If value) {
            final JsonObject body = new JsonObject();
            body.put("test", ConditionJson.writeCondition(value.test()));
            body.put("then", InstructionJson.body(value.then()));
            return JsonFields.wrap("if", body);
        } else if (instruction instanceof final Instruction.Choose value) {
            final JsonObject body = new JsonObject();
            body.put("when", JsonFields.array(value.when(), FlowJson::writeWhen));
            if (!value.otherwise().isEmpty()) {
                body.put("otherwise", InstructionJson.body(value.otherwise()));
            }
            return JsonFields.wrap("choose", body);
        } else if (instruction instanceof final Instruction.Switch value) {
            final JsonObject body = new JsonObject();
            body.put("select", ReferenceJson.writeRef(value.select()));
            body.put("cases", JsonFields.array(value.cases(), FlowJson::writeCase));
            if (!value.defaultBody().isEmpty()) {
                body.put("default", InstructionJson.body(value.defaultBody()));
            }
            return JsonFields.wrap("switch", body);
        } else if (instruction instanceof final Instruction.ApplyTemplates value) {
            return JsonFields.wrap("apply-templates", writeApply(value.directive()));
        } else if (instruction instanceof final Instruction.CallTemplate value) {
            final JsonObject body = new JsonObject();
            body.put("name", value.name());
            if (!value.withParam().isEmpty()) {
                body.put("with-param", JsonFields.array(value.withParam(), FlowJson::writeParam));
            }
            return JsonFields.wrap("call-template", body);
        } else if (instruction instanceof final Instruction.Variable value) {
            final JsonObject body = new JsonObject();
            body.put("name", value.name());
            body.put("body", InstructionJson.body(value.body()));
            return JsonFields.wrap("variable", body);
        } else if (instruction instanceof final Instruction.ForEachGroup value) {
            final JsonObject body = new JsonObject();
            body.put("select", ReferenceJson.writeRefOrName(value.select()));
            if (value.groupBy() != null) {
                body.put("group-by", ReferenceJson.writeRef(value.groupBy()));
            }
            body.put("body", InstructionJson.body(value.body()));
            return JsonFields.wrap("for-each-group", body);
        } else if (instruction instanceof final Instruction.ForEach value) {
            final JsonObject body = new JsonObject();
            body.put("select", ReferenceJson.writeRefOrName(value.select()));
            JsonFields.putIfPresent(body, "as", value.as());
            JsonFields.putIfPresent(body, "as-key", value.asKey());
            if (!value.sort().isEmpty()) {
                body.put("sort", JsonFields.array(value.sort(), FlowJson::writeSort));
            }
            body.put("body", InstructionJson.body(value.body()));
            return JsonFields.wrap("for-each", body);
        } else {
            return null;
        }
    }

    private static WhenBranch readWhen(final JsonValue node) {
        JsonFields.checkFields(node, "when", "test", "body");
        return new WhenBranch(
                ConditionJson.readCondition(JsonFields.required(node, "test", "when")),
                InstructionJson.body(node, "body"));
    }

    private static JsonObject writeWhen(final WhenBranch branch) {
        final JsonObject node = new JsonObject();
        node.put("test", ConditionJson.writeCondition(branch.test()));
        node.put("body", InstructionJson.body(branch.body()));
        return node;
    }

    private static SwitchCase readCase(final JsonValue node) {
        JsonFields.checkFields(node, "case", "value", "body");
        return new SwitchCase(JsonFields.text(node, "value", "case"), InstructionJson.body(node, "body"));
    }

    private static JsonObject writeCase(final SwitchCase switchCase) {
        final JsonObject node = new JsonObject();
        node.put("value", switchCase.value());
        node.put("body", InstructionJson.body(switchCase.body()));
        return node;
    }

    private static Instruction.Sort readSort(final JsonValue node) {
        JsonFields.checkFields(node, "sort", "by", "order", "as");
        final String spelling = JsonFields.optionalText(node, "order");
        final Instruction.Order order = spelling == null
                ? Instruction.Order.ASCENDING
                : JsonFields.lowercase(Instruction.Order.class, spelling, "sort order");
        return new Instruction.Sort(ReferenceJson.readRef(JsonFields.required(node, "by", "sort")), order,
                JsonFields.readCast(node));
    }

    private static JsonObject writeSort(final Instruction.Sort sort) {
        final JsonObject node = new JsonObject();
        node.put("by", ReferenceJson.writeRef(sort.by()));
        if (sort.order() != Instruction.Order.ASCENDING) {
            node.put("order", JsonFields.label(sort.order()));
        }
        JsonFields.writeCast(node, sort.as());
        return node;
    }

    // A parameter is a two-element array: the wire format spells a tuple as a [name, value] pair
    private static Param readParam(final JsonValue node) {
        if (!node.isArray() || node.size() != 2) {
            throw new ConfigException("A parameter must be a [name, value] pair");
        }
        final JsonArray pair = (JsonArray) node;
        return new Param(JsonFields.text(pair.get(0), "parameter name"),
                ReferenceJson.readRef(pair.get(1)));
    }

    private static JsonArray writeParam(final Param param) {
        final JsonArray node = new JsonArray();
        node.add(param.name());
        node.add(ReferenceJson.writeRef(param.value()));
        return node;
    }

    private static ApplyDirective readApply(final JsonValue node) {
        JsonFields.checkFields(node, "apply-templates", "select", "mode", "with-param", "max-depth",
                "ignore-errors", "dispatch", "on-no-match");
        final JsonValue onNoMatch = JsonFields.optional(node, "on-no-match");
        return new ApplyDirective(
                ReferenceJson.readRef(JsonFields.required(node, "select", "apply-templates")),
                JsonFields.optionalText(node, "mode"),
                JsonFields.list(node.get("with-param"), "with-param", FlowJson::readParam),
                JsonFields.integer(node, "max-depth", "apply-templates",
                        ApplyDirective.DEFAULT_MAX_DEPTH),
                JsonFields.flag(node, "ignore-errors"),
                JsonFields.readDispatch(node),
                onNoMatch == null ? null : JsonFields.lowercase(OnNoMatch.class, onNoMatch.asString(), "on-no-match"));
    }

    private static JsonObject writeApply(final ApplyDirective directive) {
        final JsonObject node = new JsonObject();
        node.put("select", ReferenceJson.writeRef(directive.select()));
        JsonFields.putIfPresent(node, "mode", directive.mode());
        if (!directive.withParam().isEmpty()) {
            node.put("with-param", JsonFields.array(directive.withParam(), FlowJson::writeParam));
        }
        node.put("max-depth", directive.maxDepth());
        if (directive.ignoreErrors()) {
            node.put("ignore-errors", true);
        }
        JsonFields.writeDispatch(node, directive.dispatch());
        if (directive.copiesThrough()) {
            node.put("on-no-match", "copy");
        }
        return node;
    }
}
