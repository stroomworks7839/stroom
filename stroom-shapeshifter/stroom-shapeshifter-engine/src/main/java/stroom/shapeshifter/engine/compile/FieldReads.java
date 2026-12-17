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

import stroom.shapeshifter.engine.graph.WholeNode;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// What one template reads of its match's groups, path by path (design 51 M15), as its body,
/// captures and conditions compile: of each group, the node read whole and why, or the members read of
/// it, or the modes it is dispatched into, which are followed once every template has compiled.
///
/// Only a record template's are asked for: its groups are a record's fields, and a reader builds
/// of each what is read. A path is a field and then the members named by the constant keys of the
/// `get`s that reach it, as `b/c` is `get(get($b, "c"))`'s.
final class FieldReads {

    /// What is read of each group, by number from 1.
    private final Map<Integer, Node> groups = new HashMap<>();

    /// The template reads its match's group 0, its record itself (design 52 F3).
    private boolean record;

    /// The template reads its record's image, `image()`.
    private boolean image;

    /// The template calls a template, which reads its record as it will.
    private boolean calls;

    /// The template asks for children, which come in the order they came where kept (design 52 G3).
    private boolean children;

    /// A node read whole: built all the way down, for the reason given. A node already whole, or
    /// below one, is not read again, so the first reason is the one said.
    ///
    /// @param group       the group, a field, from 1
    /// @param keys        the members from the field to the node, none for the field itself
    /// @param reason      why it is read whole
    /// @param instruction the instruction that reads it, as the configuration spells it
    void whole(final int group, final List<String> keys, final WholeNode.Reason reason, final String instruction) {
        final Node node = node(group, keys);
        if (node != null && node.whole == null) {
            node.whole = reason;
            node.instruction = instruction;
        }
    }

    /// A node dispatched into a mode: what that mode's record templates read of it, followed once
    /// they have compiled.
    ///
    /// @param group the group, a field, from 1
    /// @param keys  the members from the field to the node, none for the field itself
    /// @param mode  the mode it is dispatched into
    void dispatched(final int group, final List<String> keys, final String mode) {
        final Node node = node(group, keys);
        if (node != null && node.whole == null) {
            node.modes.add(mode);
        }
    }

    /// Note that the template reads its record, its group 0.
    void record() {
        record = true;
    }

    /// Note that the template reads its record's image, `image()`.
    void image() {
        image = true;
    }

    /// Note that the template calls a template.
    void calls() {
        calls = true;
    }

    /// Note that the template asks for children (design 52 G3).
    void children() {
        children = true;
    }

    /// Whether the template asks for children itself, not counting what it calls or dispatches to.
    ///
    /// @return true where it does
    boolean asksChildren() {
        return children;
    }

    /// Whether the template reads its record, so that every field is read whole.
    ///
    /// @return true where it does
    boolean readsRecord() {
        return record;
    }

    /// Whether the template reads its record's image.
    ///
    /// @return true where it does
    boolean readsImage() {
        return image;
    }

    /// Whether the template calls a template, so that every field is read whole.
    ///
    /// @return true where it does
    boolean callsTemplates() {
        return calls;
    }

    /// What is read of a group.
    ///
    /// @param group the group, from 1
    /// @return the node, or null where nothing is read of it
    Node group(final int group) {
        return groups.get(group);
    }

    // The node at a path, made where it is first read; null where a node along it is read whole,
    // so that nothing below it is read
    private Node node(final int group, final List<String> keys) {
        Node node = groups.computeIfAbsent(group, ignored -> new Node());
        for (final String key : keys) {
            if (node.whole != null) {
                return null;
            }
            node = node.members.computeIfAbsent(key, ignored -> new Node());
        }
        return node;
    }

    /// What is read of a node: whole, for a reason; or some of its members, and what each of the
    /// modes it is dispatched into reads of it.
    static final class Node {

        private WholeNode.Reason whole;
        private String instruction;
        private final Map<String, Node> members = new LinkedHashMap<>();
        private final Set<String> modes = new LinkedHashSet<>();

        /// Why the node is read whole, or null where it is not.
        ///
        /// @return the reason
        WholeNode.Reason whole() {
            return whole;
        }

        /// The instruction that reads the node whole, as the configuration spells it.
        ///
        /// @return the instruction, or null where it is not read whole
        String instruction() {
            return instruction;
        }

        /// The members read, by name.
        ///
        /// @return the members
        Map<String, Node> members() {
            return members;
        }

        /// The modes the node is dispatched into.
        ///
        /// @return the modes, in the order first dispatched
        Set<String> modes() {
            return modes;
        }
    }
}
