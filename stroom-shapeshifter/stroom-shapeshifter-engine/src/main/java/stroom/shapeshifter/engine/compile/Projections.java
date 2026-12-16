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

package stroom.shapeshifter.engine.compile;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.WholeNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/// What each record template reads of its record, resolved once every template has compiled
/// (design 51 M15, §6.7): the paths its body, captures and conditions read, and of a node it dispatches
/// into a mode of records, what that mode's templates read of it in turn.
///
/// A dispatch is followed unless the mode it goes into can dispatch back into the mode it comes
/// from, as a tree's templates do, or reads its records whole: there the node is built whole. So
/// following ends, and what a reader is told is finite. The nodes built whole, and why, are said
/// as [WholeNode]s.
final class Projections {

    private final Map<Template, FieldReads> reads;
    private final Map<String, List<CompiledTemplate>> byMode = new HashMap<>();

    /// The modes each mode's record templates dispatch a node into, which following must not
    /// lead back from.
    private final Map<String, Set<String>> dispatches = new HashMap<>();

    /// What each mode's templates read of a record handed it, by mode, once resolved.
    private final Map<String, Projection> modes = new HashMap<>();

    private final CompiledTemplate[] templates;

    /// The projections of a compiled project.
    ///
    /// @param templates every compiled template, in authored order
    /// @param reads     what each template read of its groups, by the template
    Projections(final CompiledTemplate[] templates, final Map<Template, FieldReads> reads) {
        this.templates = templates;
        this.reads = reads;
        for (final CompiledTemplate template : templates) {
            final String mode = template.template().mode();
            byMode.computeIfAbsent(mode, ignored -> new ArrayList<>()).add(template);
            final FieldReads read = reads.get(template.template());
            if (template.match() instanceof final CompiledMatch.Path record && read != null) {
                final Set<String> into = dispatches.computeIfAbsent(mode, ignored -> new LinkedHashSet<>());
                for (int group = 1; group < record.groupNames().length; group++) {
                    dispatchedFrom(read.group(group), into);
                }
            }
        }
    }

    /// What a record template reads of its record: each field it names, in group order from 1,
    /// and of each the paths read.
    ///
    /// @param template the template, whose match is a record
    /// @return its fields' projection
    Projection fields(final CompiledTemplate template) {
        final CompiledMatch.Path record = (CompiledMatch.Path) template.match();
        final FieldReads read = reads.get(template.template());
        final String[] groupNames = record.groupNames();
        final List<String> fields = new ArrayList<>(groupNames.length - 1);
        final Map<String, Projection> built = new LinkedHashMap<>();
        for (int group = 1; group < groupNames.length; group++) {
            fields.add(groupNames[group]);
            if (read == null || read.callsTemplates() || read.readsRecord()) {
                built.put(groupNames[group], Projection.WHOLE);
            } else {
                final FieldReads.Node node = read.group(group);
                if (node != null) {
                    built.put(groupNames[group], node(node, template.template().mode()));
                }
            }
        }
        return Projection.record(fields, built);
    }

    /// The nodes every record template builds whole, and why, template by template in authored
    /// order and field by field in group order.
    ///
    /// @return the nodes
    List<WholeNode> wholeNodes() {
        final List<WholeNode> nodes = new ArrayList<>();
        for (final CompiledTemplate template : templates) {
            final FieldReads read = reads.get(template.template());
            if (!(template.match() instanceof final CompiledMatch.Path record) || read == null) {
                continue;
            }
            final String name = template.template().name();
            final String id = template.template().id();
            if (read.readsImage()) {
                nodes.add(new WholeNode(name, "", WholeNode.Reason.IMAGE, "it reads its record's text, image()", id));
            }
            if (read.readsRecord()) {
                nodes.add(new WholeNode(name, "", WholeNode.Reason.RECORD, "it reads its record, group 0", id));
            }
            if (read.callsTemplates()) {
                nodes.add(new WholeNode(name, "", WholeNode.Reason.CALL,
                        "it calls a template, which reads each of its fields as it will", id));
            }
            if (read.readsRecord()) {
                continue;
            }
            for (int group = 1; group < record.groupNames().length; group++) {
                final FieldReads.Node node = read.group(group);
                if (node != null) {
                    whole(nodes, template, record.groupNames()[group], node);
                }
            }
        }
        return nodes;
    }

    // What is read of a node of a template in a mode: whole, or its members' and what each mode it
    // is dispatched into reads of it
    private Projection node(final FieldReads.Node node, final String from) {
        if (node.whole() != null) {
            return Projection.WHOLE;
        }
        final Map<String, Projection> members = new LinkedHashMap<>();
        for (final Map.Entry<String, FieldReads.Node> member : node.members().entrySet()) {
            members.put(member.getKey(), node(member.getValue(), from));
        }
        Projection projection = Projection.members(members);
        for (final String mode : node.modes()) {
            projection = projection.union(followed(mode, from));
        }
        return projection;
    }

    // What a mode reads of a value a template in another mode dispatches into it: whole where it can
    // dispatch back into that mode, so that following ends
    private Projection followed(final String mode, final String from) {
        return reaches(mode, from) ? Projection.WHOLE : mode(mode);
    }

    // What a mode's templates read of a value handed it: whole where one reads its record, group 0,
    // or matches bytes, and otherwise every field any of them reads, each as the union of theirs, along the route
    // its path walks to its records (design 51 step 4b2). The document's template and named
    // templates are in the default mode but are never handed a record, so they read nothing of one
    private Projection mode(final String mode) {
        if (modes.containsKey(mode)) {
            return modes.get(mode);
        }
        Projection projection = Projection.members(Map.of());
        for (final CompiledTemplate template : byMode.getOrDefault(mode, List.of())) {
            if (template.match() instanceof CompiledMatch.Source || template.match() instanceof CompiledMatch.Named) {
                continue;
            }
            if (!(template.match() instanceof final CompiledMatch.Path record) || record.record()) {
                projection = Projection.WHOLE;
                break;
            }
            final Projection fields = fields(template);
            final Map<String, Projection> read = new LinkedHashMap<>();
            for (final String field : fields.names()) {
                final Projection member = fields.member(field);
                if (member != null) {
                    read.put(field, member);
                }
            }
            projection = projection.union(along(record.route(), Projection.members(read)));
        }
        modes.put(mode, projection);
        return projection;
    }

    // What is read of a value that a route walks to records of which `read` is read: each member the
    // route names, and each element it goes into, as a projection met at a list builds each element
    private static Projection along(final Route route, final Projection read) {
        Projection projection = read;
        for (int step = route.steps().size() - 1; step >= 0; step--) {
            if (route.steps().get(step) instanceof final Route.Step.Member member) {
                projection = Projection.members(Map.of(member.name(), projection));
            }
        }
        return projection;
    }

    // Whether a mode, or one it dispatches into at any remove, is the one given
    private boolean reaches(final String mode, final String target) {
        if (Objects.equals(mode, target)) {
            return true;
        }
        final Set<String> seen = new HashSet<>();
        seen.add(mode);
        final List<String> queue = new ArrayList<>();
        queue.add(mode);
        for (int i = 0; i < queue.size(); i++) {
            for (final String into : dispatches.getOrDefault(queue.get(i), Set.of())) {
                if (Objects.equals(into, target)) {
                    return true;
                }
                if (seen.add(into)) {
                    queue.add(into);
                }
            }
        }
        return false;
    }

    // The modes a node, or a member of it not read whole, is dispatched into
    private static void dispatchedFrom(final FieldReads.Node node, final Set<String> into) {
        if (node == null || node.whole() != null) {
            return;
        }
        into.addAll(node.modes());
        for (final FieldReads.Node member : node.members().values()) {
            dispatchedFrom(member, into);
        }
    }

    // Say the nodes at and below a path of a template that are built whole, and why
    private void whole(final List<WholeNode> nodes,
                       final CompiledTemplate template,
                       final String path,
                       final FieldReads.Node node) {
        final String name = template.template().name();
        final String id = template.template().id();
        if (node.whole() != null) {
            nodes.add(new WholeNode(name, path, node.whole(), why(node), id));
            return;
        }
        // A node dispatched where it cannot be followed is built whole, and nothing below it is said
        final String from = template.template().mode();
        for (final String mode : node.modes()) {
            if (reaches(mode, from)) {
                nodes.add(new WholeNode(name, path, WholeNode.Reason.DISPATCH, "its apply-templates dispatches it into "
                        + modeName(mode) + ", which dispatches back into " + modeName(from)
                        + ", where it is read", id));
                return;
            }
            if (mode(mode).isWhole()) {
                nodes.add(new WholeNode(name, path, WholeNode.Reason.DISPATCH, "its apply-templates dispatches it into "
                        + modeName(mode) + ", whose templates read their records whole or match bytes", id));
                return;
            }
        }
        for (final Map.Entry<String, FieldReads.Node> member : node.members().entrySet()) {
            whole(nodes, template, path + "/" + member.getKey(), member.getValue());
        }
    }

    // Why a node read whole is, in words
    private static String why(final FieldReads.Node node) {
        final String by = node.instruction() == null ? "it is read" : "its " + node.instruction() + " reads it";
        return by + (node.whole() == WholeNode.Reason.POSITION
                ? " by a key that is a list's position as well as a member's name"
                : " as a value");
    }

    // A mode as a message names it
    private static String modeName(final String mode) {
        return mode == null ? "the default mode" : "mode '" + mode + "'";
    }
}
