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

package stroom.shapeshifter.engine.ds3;

import stroom.shapeshifter.config.CaptureBinding;
import stroom.shapeshifter.config.CaptureBinding.CaptureSource;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.EngineFunction;
import stroom.shapeshifter.config.Instruction;
import stroom.shapeshifter.config.Instruction.ApplyDirective;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Project.SourceConfig;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.RefExpression.MatchIndex;
import stroom.shapeshifter.config.RefExpression.RefPart;
import stroom.shapeshifter.config.RegexFlags;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.config.Template.MatchLimits;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;

/// Turns a DS3 configuration into a template configuration.
///
/// The two models disagree about what a configuration *is*. DS3 nests: an expression
/// contains groups, a group contains expressions and data, and the nesting is the control flow.
/// The template model dispatches: templates are flat, and a body hands content to whichever
/// templates carry the right mode. So converting is mostly flattening — every nested expression
/// becomes a template of its own with a generated mode, and its parent gets an
/// `apply-templates` naming that mode.
///
/// The other half is that DS3 has a fixed output format. It always produces `records:2`
/// XML with `<data>` elements, so the conversion also has to say what the output *is*:
/// the envelope, the record, the data element and its attributes, as the structural instructions
/// of design 20. It says nothing about how they look — indentation, escaping and wrapping are
/// the sink's (D41, Saxon's bytes) — and the rule that a record only appears when it has content
/// is the element's `omit-if-empty`. The result runs on the same engine as everything else
/// rather than needing a DS3 mode.
///
/// No configuration has to be migrated — D4 kept DS3 running untouched — but its fixtures are
/// the only external oracle this port has, so the conversion has to be exact.
public final class Ds3Migration {

    /// However large a configuration asks for, its migrated source's buffer is no more than this.
    private static final int MAX_BUFFER_SIZE = 100_000_000;

    /// The declaration is document-level text; the sink writes everything from the root down.
    private static final String XML_DECLARATION = "<?xml version=\"1.1\" encoding=\"UTF-8\"?>\n";
    private static final String RECORDS_NAMESPACE = "records:2";
    private static final String XSI_NAMESPACE = "http://www.w3.org/2001/XMLSchema-instance";
    private static final String SCHEMA_LOCATION = "records:2 file://records-v2.0.xsd";
    private static final String RECORDS_VERSION = "2.0";

    /// The mode the envelope dispatches to, and therefore the one root expressions carry.
    private static final String ROOT_MODE = "root";

    private final List<Template> templates = new ArrayList<>();
    private int modeCounter;

    /// Which groups of each match-storing `<var>` the configuration actually reads, and
    /// which ids are match-storing at all — both collected before a single template is emitted.
    ///
    /// This is DS3's own mechanism. `StoreNode` allocates `Store[maxGroup + 1]` and
    /// fills only the entries in `getReferencedGroups()`, so a group nothing reads is never
    /// stored. Here the group is resolved at migration time instead of run time: each referenced
    /// `(var, group)` pair becomes its own capture, named `id$group`, and the read
    /// names that capture rather than carrying a group with it (E48).
    private final Map<String, SortedSet<Integer>> referencedGroups = new LinkedHashMap<>();
    private final Set<String> matchVars = new HashSet<>();

    /// The vars a body computes from other variables — emitted as a `variable` instruction
    /// holding one value, declared as scalars and read without a match index (design 35 §5).
    private final Set<String> computedVars = new HashSet<>();

    /// What the migration tells its caller about the configuration it gives, where that is not
    /// what the DS3 configuration asked for.
    private final Consumer<String> warnings;

    private Ds3Migration(final Consumer<String> warnings) {
        this.warnings = Objects.requireNonNull(warnings, "warnings");
    }

    /// Read a DS3 XML configuration and convert it, its warnings not wanted.
    public static Project importXml(final String xml) {
        return importXml(xml, warning -> {
        });
    }

    /// Read a DS3 XML configuration and convert it.
    ///
    /// @param warnings told, once each, where the configuration given is not what was asked for
    public static Project importXml(final String xml, final Consumer<String> warnings) {
        return convert(Ds3Parser.parse(xml), warnings);
    }

    /// Convert a parsed DS3 configuration, its warnings not wanted.
    public static Project convert(final Ds3Config root) {
        return convert(root, warning -> {
        });
    }

    /// Convert a parsed DS3 configuration.
    ///
    /// @param warnings told, once each, where the configuration given is not what was asked for
    public static Project convert(final Ds3Config root, final Consumer<String> warnings) {
        final Ds3Migration migration = new Ds3Migration(warnings);
        return migration.run(root);
    }

    // A buffer below the smallest is raised to it: the buffer bounds memory and decides nothing
    // else, and DS3 accepted any positive size, so the migration keeps what the config did. One
    // above the largest is lowered to it, as DS3 did, and said: the ask was legitimate, the
    // engine just will not hold that much
    private int bufferSize(final int asked) {
        if (asked > MAX_BUFFER_SIZE) {
            warnings.accept("<dataSplitter> bufferSize " + asked + " is more than the largest buffer, "
                            + MAX_BUFFER_SIZE + ": the migrated source's buffer is " + MAX_BUFFER_SIZE);
            return MAX_BUFFER_SIZE;
        }
        return Math.max(asked, SourceConfig.MIN_BUFFER_SIZE);
    }

    private Project run(final Ds3Config root) {
        // Lax, said out loud: DS3's search-and-skip is what this configuration was written
        // against, and a migrated configuration states its own dispatch rather than inheriting
        // one from its version number (design/11 §10).
        final SourceConfig source = root instanceof Ds3Config.Root document
                ? new SourceConfig(bufferSize(document.bufferSize()),
                        document.ignoreErrors(), SourceConfig.AUTO,
                        Dispatch.LAX, false, SourceConfig.DEFAULT_MAX_SEQUENCE_ENTRIES)
                : new SourceConfig(SourceConfig.DEFAULT_BUFFER_SIZE, false, SourceConfig.AUTO,
                        Dispatch.LAX, false, SourceConfig.DEFAULT_MAX_SEQUENCE_ENTRIES);

        collectVarReads(root);

        final List<Ds3Config> rootChildren = root.children();
        for (int i = 0; i < rootChildren.size(); i++) {
            final Ds3Config child = rootChildren.get(i);
            if (child.isExpression()) {
                expression(child, null, true, "dataSplitter/" + kind(child) + "[" + i + "]");
            } else if (root instanceof Ds3Config.Root) {
                // Anything else at the root would be dropped, and a dropped element is the
                // quietly-wrong import this package refuses to be.
                throw new ConfigException(
                        "<" + kind(child) + "> is not allowed directly under <dataSplitter>; "
                        + "only <split>, <regex> and <all> are");
            }
        }

        // Every root expression shares one mode, so the engine dispatches them in order against a
        // shared cursor — which is DS3's own semantics, where a header split consumes the first
        // line and leaves the rest to the split after it.
        final List<Template> withModes = templates.stream()
                .map(template -> template.mode() != null
                        ? template
                        : new Template(template.id(), template.name(), ROOT_MODE, template.consume(),
                        template.param(), template.declarations(), template.match(), template.conditions(),
                        template.matchLimits(), template.captures(), template.body(), template.encoding(),
                        template.ignoreErrors()))
                .toList();

        // Every name the migration binds is declared once, on the envelope, as a list. On the
        // envelope because DS3 clears its stores once per parse and never between records, so run
        // lifetime is the faithful one (design 35 §4); as a list because indexVarReads indexes every
        // read by the parent's match count, which is DS3's own match-indexed store (design 35 §5).
        final List<Template> all = new ArrayList<>();
        all.add(envelope(declarations(withModes)));
        all.addAll(withModes);
        return new Project("", 3, source, all, null);
    }

    /// Every name the emitted templates bind — captures and the named bindings in their bodies —
    /// once each: a capture's name is a list, indexed by the match that bound it; a computed
    /// var's is a scalar.
    private List<Declaration> declarations(final List<Template> templates) {
        final java.util.Set<String> names = new java.util.LinkedHashSet<>();
        for (final Template template : templates) {
            template.captures().forEach(capture -> names.add(capture.name()));
            collectBound(template.body(), names);
        }
        return names.stream()
                .map(name -> new Declaration(name,
                        computedVars.contains(name) ? Declaration.Type.SCALAR : Declaration.Type.LIST))
                .toList();
    }

    /// The bound names in a body, descending into every instruction that carries one.
    private static void collectBound(final List<Instruction> body, final java.util.Set<String> names) {
        for (final Instruction node : body) {
            if (node instanceof Instruction.Binding binding && binding.name() != null) {
                names.add(binding.name());
            }
            switch (node) {
                case Instruction.Element value -> collectBound(value.body(), names);
                case Instruction.Attribute value -> collectBound(value.body(), names);
                case Instruction.Variable value -> collectBound(value.body(), names);
                case Instruction.If value -> collectBound(value.then(), names);
                case Instruction.Choose value -> {
                    value.when().forEach(branch -> collectBound(branch.body(), names));
                    collectBound(value.otherwise(), names);
                }
                case Instruction.Switch value -> {
                    value.cases().forEach(switchCase -> collectBound(switchCase.body(), names));
                    collectBound(value.defaultBody(), names);
                }
                case Instruction.ForEach value -> collectBound(value.body(), names);
                case Instruction.ForEachGroup value -> collectBound(value.body(), names);
                default -> {
                }
            }
        }
    }

    /// The document template: the `records:2` wrapper, written once around everything.
    private static Template envelope(final List<Declaration> declarations) {
        return new Template(
                UUID.nameUUIDFromBytes("ds3:envelope".getBytes(StandardCharsets.UTF_8)).toString(),
                "envelope",
                null,
                false,
                List.of(),
                declarations,
                new MatchExpression.Source(), null,
                MatchLimits.unlimited(),
                List.of(),
                List.of(
                        new Instruction.Text(XML_DECLARATION),
                        // DS3's fixed root, as DS3Parser.startDocument declares it: the default
                        // prefix and xsi, then the schema location and version.
                        new Instruction.Element("records", null, false, List.of(
                                new Instruction.Namespace("", RECORDS_NAMESPACE),
                                new Instruction.Namespace("xsi", XSI_NAMESPACE),
                                literalAttribute("xsi:schemaLocation", SCHEMA_LOCATION),
                                literalAttribute("version", RECORDS_VERSION),
                                new Instruction.ApplyTemplates(new ApplyDirective(
                                        RefExpression.group(0), ROOT_MODE, List.of(),
                                        ApplyDirective.DEFAULT_MAX_DEPTH, false, null))))),
                null,
                false);
    }

    // -----------------------------------------------------------------------------------
    // Expressions become templates
    // -----------------------------------------------------------------------------------

    /// Convert one expression, and everything under it, into templates.
    ///
    /// @param mode        the mode this template answers to, or null for a root expression
    /// @param recordWrap  whether a match here is a record, and so needs the `<record>`
    ///                    wrapper. True at the root and false below it — records do not nest
    /// @param path        where this node sits in the DS3 tree, for deriving a stable identifier
    private void expression(final Ds3Config node,
                            final String mode,
                            final boolean recordWrap,
                            final String path) {
        if (neverMatches(node)) {
            // Nothing of it ever runs in DS3, and its siblings are offered what it would have taken
            return;
        }
        final List<CaptureBinding> captures = new ArrayList<>();
        final List<Instruction> body = new ArrayList<>();

        // A single unnamed group under an expression adds nothing but a level of nesting, so its
        // contents are treated as the expression's own — unless it carries ignoreErrors, which
        // only survives if the group does.
        List<Ds3Config> children = node.children();
        String childPath = path;
        if (children.size() == 1
            && children.getFirst() instanceof Ds3Config.Group group
            && group.value() == null
            && !group.ignoreErrors()) {
            children = group.children();
            childPath = path + "/group[0]";
        }

        // The expression owns the record wrapper when it has one, so its children never add a
        // second: a group inside a wrapped expression is part of the record, not another record.
        children(children, captures, body, false, childPath);

        if (recordWrap) {
            wrapAsRecord(body);
        }

        // No group adjustment on the way out. A var binds the groups its readers name, so a
        // split's $heading$1 asks for group 1 — the container-stripped field — by the ordinary
        // route, and $heading$ asks for group 0, which still carries the quotes. Forcing every
        // var to group 1 was right for the one form the corpus uses and silently wrong for
        // every other (E48).
        templates.add(new Template(
                identifier(node, path),
                name(node),
                mode,
                false,
                List.of(),
                List.of(),
                matchExpression(node), null,
                matchLimits(node),
                captures,
                body,
                null,
                false));
    }

    /// Wrap a body in a `<record>` that is written only if the body wrote something.
    ///
    /// Java's DS3 starts a record lazily, at its first `<data>`, so a line that matched but
    /// yielded no data leaves no trace. `omit-if-empty` is that laziness as a property of
    /// the element: the sink defers the start tag anyway, and drops it if nothing ever arrives.
    private static void wrapAsRecord(final List<Instruction> body) {
        final List<Instruction> inner = List.copyOf(body);
        body.clear();
        body.add(record(inner));
    }

    private static Instruction record(final List<Instruction> body) {
        return new Instruction.Element("record", null, true, body);
    }

    // -----------------------------------------------------------------------------------
    // Children become captures and output
    // -----------------------------------------------------------------------------------

    private void children(final List<Ds3Config> children,
                          final List<CaptureBinding> captures,
                          final List<Instruction> body,
                          final boolean recordWrap,
                          final String path) {
        // Sibling expressions share one mode and one dispatch, as they do at the root and in a
        // group: DS3 runs them in order against a single cursor over the parent's content, so a
        // split that consumes the first line leaves the rest to the expression after it. Giving
        // each sibling its own level would instead rescan the whole content once per sibling,
        // and every sibling but the first would then accuse the content its predecessor ate.
        final boolean hasExpression = children.stream().anyMatch(Ds3Config::isExpression);
        final String subMode = hasExpression ? nextMode() : null;
        boolean dispatched = false;

        for (int i = 0; i < children.size(); i++) {
            final Ds3Config child = children.get(i);
            final String childPath = path + "/" + kind(child) + "[" + i + "]";
            switch (child) {
                case Ds3Config.Var var -> variable(var, captures, body);
                case Ds3Config.Data data -> data(data, captures, body, childPath);
                case Ds3Config.Group group ->
                    group(group, captures, body, recordWrap, childPath);
                default -> {
                    if (child.isExpression()) {
                        expression(child, subMode, false, childPath);
                        if (!dispatched) {
                            // One dispatch, at the first sibling's position: the level it opens
                            // is where all of them live.
                            body.add(new Instruction.ApplyTemplates(new ApplyDirective(
                                    RefExpression.group(0), subMode, List.of(),
                                    ApplyDirective.DEFAULT_MAX_DEPTH, false, null)));
                            dispatched = true;
                        }
                    }
                }
            }
        }
    }

    /// Whether a reference can be answered from the match alone: literal text and local groups.
    private static boolean localOnly(final RefExpression reference) {
        return reference.parts().stream().allMatch(part ->
                part instanceof RefPart.Text
                || (part instanceof RefPart.Capture capture && capture.varId() == null));
    }

    /// A `<var>`: a capture when it names a group, an output instruction when it computes.
    ///
    /// The distinction is whether the value can be answered from the match alone. If it can,
    /// it is a capture, and captures are bound before the body runs — which is what lets a later
    /// template read it. If it needs another variable's value, it has to run in order, so it
    /// becomes an instruction.
    private void variable(final Ds3Config.Var var,
                          final List<CaptureBinding> captures,
                          final List<Instruction> body) {
        if (var.value() == null) {
            bindReadGroups(var.id(), captures);
            return;
        }
        final RefExpression reference = LegacyRefs.parse(var.value());
        if (localOnly(reference)) {
            captures.add(new CaptureBinding(var.id(), new CaptureSource.Select(reference), null));
        } else {
            body.add(new Instruction.Variable(var.id(),
                    List.of(new Instruction.ValueOf(indexed(reference)))));
        }
    }

    /// A `<group>`: a record boundary, a scope, or just a level of nesting.
    private void group(final Ds3Config.Group group,
                       final List<CaptureBinding> captures,
                       final List<Instruction> body,
                       final boolean recordWrap,
                       final String path) {
        final List<Ds3Config> members = group.children();
        final boolean hasExpression = members.stream().anyMatch(Ds3Config::isExpression);
        if (!hasExpression) {
            final List<Instruction> into = recordWrap ? new ArrayList<>() : body;
            children(members, captures, into, false, path);
            if (recordWrap) {
                body.add(record(into));
            }
            return;
        }

        final String subMode = nextMode();
        for (int i = 0; i < members.size(); i++) {
            final Ds3Config child = members.get(i);
            if (child.isExpression()) {
                expression(child, subMode, false, path + "/" + kind(child) + "[" + i + "]");
            }
        }

        final List<Instruction> into = recordWrap ? new ArrayList<>() : body;
        // The group's ignoreErrors gates the level its content is dispatched to — the container
        // owns the gate in DS3, and the directive is where the container's intent survives
        // flattening.
        into.add(new Instruction.ApplyTemplates(new ApplyDirective(
                group.value() == null ? RefExpression.group(0) : indexed(LegacyRefs.parse(group.value())),
                subMode, List.of(), ApplyDirective.DEFAULT_MAX_DEPTH, group.ignoreErrors(), null)));
        for (int i = 0; i < members.size(); i++) {
            final Ds3Config child = members.get(i);
            if (!child.isExpression()) {
                switch (child) {
                    case Ds3Config.Var var -> {
                        if (var.value() == null) {
                            bindReadGroups(var.id(), captures);
                        } else {
                            into.add(new Instruction.Variable(var.id(),
                                    List.of(new Instruction.ValueOf(
                                            indexed(LegacyRefs.parse(var.value()))))));
                        }
                    }
                    case Ds3Config.Data data -> data(data, captures, into,
                            path + "/" + kind(child) + "[" + i + "]");
                    case Ds3Config.Group nested -> group(nested, captures, into, false,
                            path + "/" + kind(child) + "[" + i + "]");
                    default -> {
                        // Nothing else can appear here.
                    }
                }
            }
        }
        if (recordWrap) {
            body.add(record(into));
        }
    }

    /// A `<data>`: one element of the output, exactly as `DS3Parser` writes it.
    ///
    /// The element is always written; each attribute is written only if its value, trimmed,
    /// is not empty (`normaliseBuffer`, E33); children nest inside it, and the sink
    /// self-closes it if they wrote nothing. Nothing here escapes anything — the sink does, by
    /// construction — which is what design 20 §1 was for.
    private void data(final Ds3Config.Data data,
                      final List<CaptureBinding> captures,
                      final List<Instruction> body,
                      final String path) {
        final List<Instruction> inner = new ArrayList<>();
        if (data.name() != null) {
            inner.add(dataAttribute("name", data.name()));
        }
        if (data.value() != null) {
            inner.add(dataAttribute("value", data.value()));
        }
        children(data.children(), captures, inner, false, path);
        body.add(new Instruction.Element("data", null, false, inner));
    }

    /// A `name` or `value` attribute: a literal or a reference, trimmed, dropped if empty.
    private Instruction dataAttribute(final String attribute, final String text) {
        final RefExpression value = isReference(text)
                ? indexed(LegacyRefs.parse(text))
                : RefExpression.text(text);
        return new Instruction.Attribute(attribute, true, List.of(new Instruction.Trim(List.of(value), null)));
    }

    /// A fixed attribute of the root, written as it is.
    private static Instruction literalAttribute(final String attribute, final String text) {
        return new Instruction.Attribute(attribute, false, List.of(new Instruction.Text(text)));
    }

    /// Apply [#indexVarReads] across a whole expression.
    private RefExpression indexed(final RefExpression expression) {
        return new RefExpression(expression.parts().stream().map(this::indexVarReads).toList());
    }

    /// Make a variable read pick the value belonging to the current match.
    ///
    /// `$heading$1` means "the heading for this column", and columns are counted by the
    /// parent's match number — so the read has to be indexed by it rather than taking whatever was
    /// stored last, which would give every column the final heading. The group is forced to 0
    /// because the `$1` in `$heading$1` chose which group to *store*, not which
    /// to read back.
    private RefPart indexVarReads(final RefPart part) {
        if (part instanceof RefPart.Capture capture && capture.varId() != null) {
            // A match-storing var binds one capture per group its readers name, so the group is
            // spent here, on the name. A valued <var> is a Shapeshifter extension holding a
            // single computed value — DS3's <var> takes an id and nothing else — so it keeps its
            // own name and there is no group to spend.
            final String name = matchVars.contains(capture.varId())
                    ? varGroupName(capture.varId(), capture.group())
                    : capture.varId();
            if (computedVars.contains(capture.varId())) {
                // One value, bound in order before it is read: no position to select.
                return new RefPart.Capture(name, 0, null);
            }
            return new RefPart.Capture(
                    name,
                    0,
                    capture.matchIndex() != null
                            ? capture.matchIndex()
                            : new MatchIndex(0, false, false, null, EngineFunction.MATCH_COUNT));
        }
        return part;
    }

    /// The name a `(var, group)` pair binds under.
    ///
    /// `$` cannot appear in a DS3 var id — [stroom.shapeshifter.engine.ds3.LegacyRefs]
    /// and DS3's own `RefParser` both read it as the end of the id — so a derived name can
    /// never collide with an authored one.
    private static String varGroupName(final String varId, final int group) {
        return varId + "$" + group;
    }

    /// Bind one capture per group this var is read at, and nothing at all if nothing reads it.
    ///
    /// DS3 does the same: `StoreNode` creates a store only for each referenced group. An
    /// unreferenced var could still be worth binding for the trace editor, but that is E10's
    /// unused-capture mode rather than this migration's business (design 30).
    private void bindReadGroups(final String varId, final List<CaptureBinding> captures) {
        for (final int group : referencedGroups.getOrDefault(varId, new TreeSet<>())) {
            captures.add(new CaptureBinding(
                    varGroupName(varId, group), new CaptureSource.Group(group), null));
        }
    }

    // -----------------------------------------------------------------------------------
    // The pre-pass
    // -----------------------------------------------------------------------------------

    /// Walk the whole configuration and record which groups of which vars are read, before any
    /// template is emitted. A var's binding cannot be decided from its declaration alone: the
    /// declaration says a match is stored, and only the readers say which parts of it are wanted.
    private void collectVarReads(final Ds3Config node) {
        switch (node) {
            case final Ds3Config.Var var -> {
                if (var.value() == null) {
                    matchVars.add(var.id());
                } else {
                    scanForVarReads(var.value());
                    if (!localOnly(LegacyRefs.parse(var.value()))) {
                        computedVars.add(var.id());
                    }
                }
            }
            case final Ds3Config.Group group -> scanForVarReads(group.value());
            case final Ds3Config.Data data -> {
                scanForVarReads(data.name());
                scanForVarReads(data.value());
            }
            default -> {
            }
        }
        for (final Ds3Config child : node.children()) {
            collectVarReads(child);
        }
    }

    private void scanForVarReads(final String text) {
        if (text == null || !isReference(text)) {
            return;
        }
        for (final RefPart part : LegacyRefs.parse(text).parts()) {
            if (part instanceof final RefPart.Capture capture && capture.varId() != null) {
                referencedGroups
                        .computeIfAbsent(capture.varId(), ignored -> new TreeSet<>())
                        .add(capture.group());
            }
        }
    }

    // -----------------------------------------------------------------------------------
    // Small pieces
    // -----------------------------------------------------------------------------------

    private static boolean isReference(final String text) {
        // The same three sigils LegacyRefs.parse() recognises — anything else is a literal.
        return text.startsWith("$") || text.startsWith("'") || text.startsWith("@");
    }

    private String nextMode() {
        return "auto_" + modeCounter++;
    }

    private static MatchExpression matchExpression(final Ds3Config node) {
        return switch (node) {
            case Ds3Config.Split split -> new MatchExpression.Delimiter(
                    split.delimiter(), split.escape(), split.containerStart(), split.containerEnd());
            case Ds3Config.Regex regex -> new MatchExpression.Regex(
                    regex.pattern(),
                    new RegexFlags(regex.caseInsensitive(), regex.dotAll()),
                    regex.advance());
            default -> new MatchExpression.All();
        };
    }

    /// A node's limits. DS3's `onlyMatch` counts the *parent's* matches, not the node's own: "only
    /// the second" is "only while my parent is on its second match", so it is written as an `only`
    /// of the parent's count (design 51 M10), where the template is no candidate at the parent's
    /// other matches. Its `minMatch` and `maxMatch` count its own.
    private static MatchLimits matchLimits(final Ds3Config node) {
        return switch (node) {
            case Ds3Config.Split split -> limits(split.minMatch(), split.maxMatch(), split.onlyMatch());
            case Ds3Config.Regex regex -> limits(regex.minMatch(), regex.maxMatch(), regex.onlyMatch());
            default -> MatchLimits.unlimited();
        };
    }

    private static MatchLimits limits(final int minMatch, final int maxMatch, final Set<Integer> onlyMatch) {
        final Set<Integer> places = places(onlyMatch);
        final boolean parent = places != null && !places.isEmpty();
        return new MatchLimits(minMatch, maxMatch, parent ? places : null, parent);
    }

    /// The parent's matches an `onlyMatch` can hold at: DS3 reads any number, and a place below
    /// the first is one no match is ever at.
    private static Set<Integer> places(final Set<Integer> onlyMatch) {
        if (onlyMatch == null) {
            return null;
        }
        final Set<Integer> places = new LinkedHashSet<>();
        for (final Integer only : onlyMatch) {
            if (only >= 1) {
                places.add(only);
            }
        }
        return places;
    }

    /// Whether a node's `onlyMatch` names only places below the first, so that DS3 never tries it:
    /// it is left out of the migration, which DS3 runs as if it were not there.
    private static boolean neverMatches(final Ds3Config node) {
        final Set<Integer> onlyMatch = switch (node) {
            case Ds3Config.Split split -> split.onlyMatch();
            case Ds3Config.Regex regex -> regex.onlyMatch();
            default -> null;
        };
        return onlyMatch != null && !onlyMatch.isEmpty() && places(onlyMatch).isEmpty();
    }

    private static String name(final Ds3Config node) {
        final String id = identifierText(node);
        return id == null ? "unnamed" : id;
    }

    /// An identifier for a template.
    ///
    /// DS3 ids are names, not identifiers, so they are hashed into one deterministically —
    /// the same configuration produces the same ids every time, which matters for anything that
    /// records what a template did. A node with no id gets one from its position in the tree
    /// (`dataSplitter/split[0]/regex[1]`), which is just as stable.
    private static String identifier(final Ds3Config node, final String path) {
        final String id = identifierText(node);
        if (id == null) {
            return UUID.nameUUIDFromBytes(("ds3:" + path).getBytes(StandardCharsets.UTF_8)).toString();
        }
        try {
            return UUID.fromString(id).toString();
        } catch (final IllegalArgumentException e) {
            return UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)).toString();
        }
    }

    /// The DS3 element name for a node, for tree paths and messages.
    private static String kind(final Ds3Config node) {
        return switch (node) {
            case Ds3Config.Root ignored -> "dataSplitter";
            case Ds3Config.Split ignored -> "split";
            case Ds3Config.Regex ignored -> "regex";
            case Ds3Config.All ignored -> "all";
            case Ds3Config.Group ignored -> "group";
            case Ds3Config.Data ignored -> "data";
            case Ds3Config.Var ignored -> "var";
        };
    }

    private static String identifierText(final Ds3Config node) {
        return switch (node) {
            case Ds3Config.Split split -> split.id();
            case Ds3Config.Regex regex -> regex.id();
            case Ds3Config.All all -> all.id();
            default -> null;
        };
    }
}
