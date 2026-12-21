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

import stroom.shapeshifter.config.CaptureBinding;
import stroom.shapeshifter.config.Condition;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.Instruction;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.PatternNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Project.SourceConfig;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.config.Template.MatchLimits;
import stroom.shapeshifter.config.Template.ParamDecl;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/// The wire format's reader and writer: the project, its source and its templates, with the
/// families a template is made of read and written by their own classes — [MatchJson],
/// [ReferenceJson], [ConditionJson], [InstructionJson] — over the primitives in
/// [JsonFields], where the format's rules are stated.
public final class ProjectJson {

    private ProjectJson() {
    }

    /// Read a whole configuration.
    public static Project readProject(final JsonValue node) {
        if (node == null || node.isNull()) {
            throw new ConfigException("Expected an object for 'project'");
        }
        JsonFields.checkFields(node, "project", "name", "version", "source", "templates", "patterns");
        return new Project(
                JsonFields.text(node, "name", "project"),
                JsonFields.integer(node, "version", "project"),
                node.has("source") ? readSource(node.get("source")) : SourceConfig.defaults(),
                JsonFields.list(node.get("templates"), "templates", ProjectJson::readTemplate),
                readPatterns(JsonFields.optional(node, "patterns")));
    }

    /// Write a whole configuration.
    public static JsonObject writeProject(final Project project) {
        final JsonObject node = new JsonObject();
        node.put("name", project.name());
        node.put("version", project.version());
        node.put("source", writeSource(project.source()));
        node.put("templates", JsonFields.array(project.templates(), ProjectJson::writeTemplate));
        if (!project.patterns().isEmpty()) {
            node.put("patterns", writePatterns(project.patterns()));
        }
        return node;
    }

    /// The project's pattern library (design 44 §3): an object of name to pattern node, in the
    /// order written. Absent or null is an empty library; a blank name is refused.
    public static Map<String, PatternNode> readPatterns(final JsonValue node) {
        final Map<String, PatternNode> patterns = new LinkedHashMap<>();
        if (node == null || node.isNull()) {
            return patterns;
        }
        if (!node.isObject()) {
            throw new ConfigException("Expected an object of name to pattern for 'patterns'");
        }
        for (final Map.Entry<String, JsonValue> entry : ((JsonObject) node).entries()) {
            if (entry.getKey().isBlank()) {
                throw new ConfigException("A pattern in 'patterns' has a blank name");
            }
            patterns.put(entry.getKey(), readPatternNode(entry.getValue()));
        }
        return patterns;
    }

    public static JsonObject writePatterns(final Map<String, PatternNode> patterns) {
        final JsonObject node = new JsonObject();
        for (final Map.Entry<String, PatternNode> entry : patterns.entrySet()) {
            node.put(entry.getKey(), writePatternNode(entry.getValue()));
        }
        return node;
    }

    // The parts of a template the editor exchanges on their own (design 43 §5): a pattern tree
    // as a template's {@code pattern} match holds it, a match expression, a capture binding.
    // Each is the same reading the whole project gets, so the editor and the reader agree.

    public static PatternNode readPatternNode(final JsonValue node) {
        return PatternJson.readNode(node);
    }

    public static JsonObject writePatternNode(final PatternNode node) {
        return PatternJson.writeNode(node);
    }

    public static MatchExpression readMatch(final JsonValue node) {
        return MatchJson.readMatch(node);
    }

    public static JsonValue writeMatch(final MatchExpression match) {
        return MatchJson.writeMatch(match);
    }

    public static CaptureBinding readCapture(final JsonValue node) {
        return ReferenceJson.readCapture(node);
    }

    public static JsonObject writeCapture(final CaptureBinding capture) {
        return ReferenceJson.writeCapture(capture);
    }

    /// Reads one instruction, as the editor's wire view holds it.
    ///
    /// @param node the instruction's JSON, a single-key object
    /// @return the instruction
    /// @throws ConfigException where it is not an instruction this format has
    public static Instruction readInstruction(final JsonValue node) {
        return InstructionJson.read(node);
    }

    /// Writes one instruction, as the editor's wire view shows it.
    ///
    /// @param instruction the instruction
    /// @return its JSON, a single-key object
    public static JsonValue writeInstruction(final Instruction instruction) {
        return InstructionJson.write(instruction);
    }

    public static Condition readCondition(final JsonValue node) {
        return ConditionJson.readCondition(node);
    }

    public static JsonValue writeCondition(final Condition condition) {
        return ConditionJson.writeCondition(condition);
    }

    /// A reference as the editor spells it in a field: a declared name, or a function such as
    /// `index()` - the sugar every collection site accepts - read by the one reader.
    public static RefExpression readRefOrName(final String text) {
        return ReferenceJson.readRefOrName(new JsonString(text));
    }

    /// A reference in the wire form a collection site holds it: a name, a function, or parts.
    public static JsonValue writeRefOrNameWire(final RefExpression ref) {
        return ReferenceJson.writeRefOrName(ref);
    }

    /// The field spelling of a reference, or null when it has none - a path, an accessor - and
    /// only its wire form will do.
    public static String refOrName(final RefExpression ref) {
        final JsonValue wire = ReferenceJson.writeRefOrName(ref);
        return wire.isString()
                ? wire.asString()
                : null;
    }

    private static SourceConfig readSource(final JsonValue node) {
        JsonFields.checkFields(node, "source", "buffer-size", "ignore-errors", "encoding", "dispatch",
                "strict-values", "max-sequence-entries");
        final String encoding = JsonFields.optionalText(node, "encoding");
        return new SourceConfig(
                JsonFields.integer(node, "buffer-size", "source", SourceConfig.DEFAULT_BUFFER_SIZE),
                JsonFields.flag(node, "ignore-errors"),
                encoding == null ? SourceConfig.AUTO : encoding,
                JsonFields.readDispatch(node),
                JsonFields.flag(node, "strict-values"),
                JsonFields.integer(node, "max-sequence-entries", "source",
                        SourceConfig.DEFAULT_MAX_SEQUENCE_ENTRIES));
    }

    private static JsonObject writeSource(final SourceConfig source) {
        final JsonObject node = new JsonObject();
        node.put("buffer-size", source.bufferSize());
        node.put("ignore-errors", source.ignoreErrors());
        JsonFields.writeDispatch(node, source.dispatch());
        node.put("encoding", source.encoding());
        if (source.strictValues()) {
            node.put("strict-values", true);
        }
        if (source.maxSequenceEntries() != SourceConfig.DEFAULT_MAX_SEQUENCE_ENTRIES) {
            node.put("max-sequence-entries", source.maxSequenceEntries());
        }
        return node;
    }

    private static Template readTemplate(final JsonValue node) {
        JsonFields.checkFields(node, "template", "id", "name", "mode", "param", "declarations",
                "match", "conditions", "match-limits", "captures", "body", "encoding", "ignore-errors", "consume");
        return new Template(
                JsonFields.uuid(node, "id", "template"),
                JsonFields.text(node, "name", "template"),
                JsonFields.optionalText(node, "mode"),
                JsonFields.flag(node, "consume"),
                JsonFields.list(node.get("param"), "param", ProjectJson::readParamDecl),
                JsonFields.list(node.get("declarations"), "declarations", ProjectJson::readDeclaration),
                MatchJson.readOptionalMatch(node.get("match")),
                MatchJson.readConditions(node.get("conditions")),
                node.has("match-limits") ? readMatchLimits(node.get("match-limits")) : MatchLimits.unlimited(),
                JsonFields.list(node.get("captures"), "captures", ReferenceJson::readCapture),
                JsonFields.list(node.get("body"), "body", InstructionJson::read),
                JsonFields.optionalText(node, "encoding"),
                JsonFields.flag(node, "ignore-errors"));
    }

    private static JsonObject writeTemplate(final Template template) {
        final JsonObject node = new JsonObject();
        node.put("id", template.id());
        node.put("name", template.name());
        JsonFields.putIfPresent(node, "mode", template.mode());
        if (template.consume()) {
            node.put("consume", true);
        }
        if (!template.param().isEmpty()) {
            node.put("param", JsonFields.array(template.param(), ProjectJson::writeParamDecl));
        }
        if (!template.declarations().isEmpty()) {
            node.put("declarations", JsonFields.array(template.declarations(), ProjectJson::writeDeclaration));
        }
        if (template.match() != null) {
            node.put("match", MatchJson.writeMatch(template.match()));
        }
        if (template.conditions() != null) {
            node.put("conditions", MatchJson.writeConditions(template.conditions()));
        }
        node.put("match-limits", writeMatchLimits(template.matchLimits()));
        if (!template.captures().isEmpty()) {
            node.put("captures", JsonFields.array(template.captures(), ReferenceJson::writeCapture));
        }
        if (!template.body().isEmpty()) {
            node.put("body", JsonFields.array(template.body(), InstructionJson::write));
        }
        JsonFields.putIfPresent(node, "encoding", template.encoding());
        if (template.ignoreErrors()) {
            node.put("ignore-errors", true);
        }
        return node;
    }

    private static Declaration readDeclaration(final JsonValue node) {
        JsonFields.checkFields(node, "declaration", "name", "type", "entries");
        return new Declaration(JsonFields.text(node, "name", "declaration"),
                JsonFields.lowercase(Declaration.Type.class, JsonFields.text(node, "type", "declaration"), "type"),
                JsonFields.list(node.get("entries"), "entries", ProjectJson::readEntry));
    }

    private static Declaration.Entry readEntry(final JsonValue node) {
        JsonFields.checkFields(node, "entry", "from", "to");
        return new Declaration.Entry(JsonFields.text(node, "from", "entry"), JsonFields.text(node, "to", "entry"));
    }

    private static JsonObject writeEntry(final Declaration.Entry entry) {
        final JsonObject node = new JsonObject();
        node.put("from", entry.from());
        node.put("to", entry.to());
        return node;
    }

    private static JsonObject writeDeclaration(final Declaration declaration) {
        final JsonObject node = new JsonObject();
        node.put("name", declaration.name());
        node.put("type", JsonFields.label(declaration.type()));
        if (!declaration.entries().isEmpty()) {
            node.put("entries", JsonFields.array(declaration.entries(), ProjectJson::writeEntry));
        }
        return node;
    }

    private static ParamDecl readParamDecl(final JsonValue node) {
        JsonFields.checkFields(node, "param", "name", "default");
        return new ParamDecl(JsonFields.text(node, "name", "param"), JsonFields.optionalText(node, "default"));
    }

    private static JsonObject writeParamDecl(final ParamDecl param) {
        final JsonObject node = new JsonObject();
        node.put("name", param.name());
        JsonFields.putIfPresent(node, "default", param.defaultValue());
        return node;
    }

    private static MatchLimits readMatchLimits(final JsonValue node) {
        JsonFields.checkFields(node, "match-limits", "min-match", "max-match", "only-match", "of");
        final JsonValue onlyMatch = JsonFields.optional(node, "only-match");
        final String of = JsonFields.optionalText(node, "of");
        final boolean ofParent = of != null;
        if (ofParent && !"parent".equals(of)) {
            throw new ConfigException("A match-limits' of is \"parent\", or absent for the template's own count");
        }
        final Set<Integer> only = onlyMatch == null
                ? null
                : new LinkedHashSet<>(JsonFields.list(onlyMatch, "only-match",
                        index -> JsonFields.integer(index, "only-match")));
        return new MatchLimits(
                JsonFields.integer(node, "min-match", "match-limits", 0),
                JsonFields.integer(node, "max-match", "match-limits", MatchLimits.UNLIMITED),
                only,
                ofParent);
    }

    private static JsonObject writeMatchLimits(final MatchLimits limits) {
        final JsonObject node = new JsonObject();
        node.put("min-match", limits.minMatch());
        node.put("max-match", limits.maxMatch());
        if (limits.onlyMatch() != null) {
            final JsonArray only = node.putArray("only-match");
            // A loop rather than only::add: GWT casts an Integer handed to add(long) through a
            // method reference as a Long, and throws ClassCastException in the editor
            for (final Integer index : limits.onlyMatch()) {
                only.add(index.longValue());
            }
        }
        if (limits.ofParent()) {
            node.put("of", "parent");
        }
        return node;
    }
}
