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

package stroom.shapeshifter.engine.compile;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.engine.graph.Names;
import stroom.shapeshifter.engine.graph.VarName;
import stroom.shapeshifter.engine.graph.WholeNode;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/// Assigning a slot to every name a configuration uses (design 30 phases 5 and 7).
///
/// Names are interned as the graph is built rather than by a walk of their own: whatever
/// compiles a node that names something asks for the [VarName], and the
/// first ask assigns the slot. That is the same shape the match compiler interns patterns with,
/// and it means there is no second walk to keep in step with the first (E27).
///
/// **One namespace** (design 35 §4): a key is a declared map and a sequence a declared list,
/// so a name is a slot and nothing else, whatever it holds.
///
/// **It is a builder and nothing else.** What a run holds is [Names], which this
/// hands over once and is then discarded — so a name cannot be interned after compilation because
/// there is nothing left to intern into. That used to be a `frozen` flag on the table
/// itself, refusing a late intern with an exception; not being able to is better than being told
/// not to, and it is what pulling the builder out of the value buys.
final class Interner {

    private final Map<String, VarName> byName = new HashMap<>();

    /// What each declared name holds, recorded before any body compiles (design 35 §5).
    private final Map<String, Declaration.Type> types = new HashMap<>();

    /// The template being compiled's labels, by group (design 38 §4); empty outside a match with labels.
    private Map<String, Integer> labels = Map.of();

    /// Whether a label not yet in the table is the next group rather than a refusal.
    private boolean open;

    /// Which references are bytes (design 51 M5), and the template whose references are compiling.
    private BytesParams bytesParams;
    private String template;

    /// How often the current template reads its match's group 0: a record template that reads it is
    /// handed its records whole (design 52 F3); and a stream root that reads it once is handed its
    /// input read once in order (design 50 Q-S1). Whether a reader makes an image is [#imageRead]'s.
    private int wholeReads;
    private boolean imageRead;
    /// Whether the current template copies its record, or calls a template that does (design 52 §10.2).
    private boolean copied;

    /// How many references to a group or a field of a match have been compiled, in any template.
    private int groupReads;

    /// What the current template reads of its groups, path by path (design 51 M15).
    private FieldReads fieldReads = new FieldReads();

    /// The instruction whose references are compiling, as the configuration spells it, which a node
    /// read whole is said to be read by.
    private String instruction;

    /// Say which references are bytes, once, before any template compiles.
    ///
    /// @param bytesParams what the configuration's calls hand bytes
    void bytes(final BytesParams bytesParams) {
        this.bytesParams = bytesParams;
    }

    /// Say which template's references compile next, as a reference is bytes in a template.
    ///
    /// @param template the template's name
    void template(final String template) {
        this.template = template;
    }

    /// Whether a reference, read whole in the template compiling, is bytes (design 51 M5).
    ///
    /// @param ref the reference
    /// @return true where it is: never before [#bytes] and [#template] are said
    boolean isBytes(final RefExpression ref) {
        return bytesParams != null && template != null && bytesParams.isBytes(template, ref);
    }

    void labels(final Map<String, Integer> labels) {
        this.labels = labels == null ? Map.of() : labels;
        this.open = false;
        this.wholeReads = 0;
        this.imageRead = false;
        this.copied = false;
        this.fieldReads = new FieldReads();
    }

    /// Leave the current template's labels open (design 42 §2): a record template that lists no
    /// fields reads the ones its body and captures name, each label the next group as it is first
    /// named. The same walk that compiles them finds them.
    void openLabels() {
        this.labels = new LinkedHashMap<>();
        this.open = true;
        this.wholeReads = 0;
        this.imageRead = false;
        this.copied = false;
        this.fieldReads = new FieldReads();
    }

    /// A group of the current template's match, read by number and whole: noted where it is group
    /// 0, the record itself, and otherwise as a field read whole.
    ///
    /// @param group the group's number
    /// @return the same number
    int localGroup(final int group) {
        groupReads++;
        if (group == 0) {
            wholeReads++;
            fieldReads.record();
        } else {
            fieldReads.whole(group, List.of(), WholeNode.Reason.VALUE, instruction);
        }
        return group;
    }

    /// Say which instruction's references compile next.
    ///
    /// @param instruction the instruction, as the configuration spells it
    /// @return the instruction said before, to say again once this one is compiled
    String instruction(final String instruction) {
        final String before = this.instruction;
        this.instruction = instruction;
        return before;
    }

    /// A path read in the current template's match: a group and the constant keys of the `get`s
    /// that reach a member of it (design 51 M15), which the instruction compiling reads whole. A
    /// key that is a list's position as well as a member's name ends the path, the node before it
    /// read whole, since a reader does not know which it will meet.
    ///
    /// @param group the group's number, from 1
    /// @param keys  the keys, outermost `get`'s last
    void readPath(final int group, final List<String> keys) {
        groupReads++;
        final int position = position(keys);
        if (position < 0) {
            fieldReads.whole(group, keys, WholeNode.Reason.VALUE, instruction);
        } else {
            fieldReads.whole(group, keys.subList(0, position), WholeNode.Reason.POSITION, instruction);
        }
    }

    /// A path dispatched into a mode of records: what that mode's templates read of it is added to
    /// what is read of it once they have compiled (design 51 §6.7).
    ///
    /// @param group the group's number, from 1
    /// @param keys  the keys of the `get`s that reach it, none for the group itself
    /// @param mode  the mode
    void dispatchedPath(final int group, final List<String> keys, final String mode) {
        groupReads++;
        final int position = position(keys);
        if (position < 0) {
            fieldReads.dispatched(group, keys, mode);
        } else {
            fieldReads.whole(group, keys.subList(0, position), WholeNode.Reason.POSITION, instruction);
        }
    }

    /// What the current template reads of its groups, as compiled so far.
    ///
    /// @return the reads
    FieldReads fieldReads() {
        return fieldReads;
    }

    // The first key that is a list's position, or -1
    private static int position(final List<String> keys) {
        for (int i = 0; i < keys.size(); i++) {
            if (TypedValue.of(keys.get(i)).asInteger() != null) {
                return i;
            }
        }
        return -1;
    }

    /// Whether the current template's body or captures read its match's group 0, or call a
    /// template, whose body runs against this one's match and was compiled on its own.
    ///
    /// @return whether a reference or capture of group 0, or a call, has been compiled for it
    boolean wholeRead() {
        return wholeReads > 0;
    }

    /// Note a read of the current template's image, `image()`, which a reader of records makes
    /// only where it is read.
    void readImage() {
        imageRead = true;
        // A read of the match, as group 0 is, so that conditions reading it wait for one
        groupReads++;
        fieldReads.image();
    }

    /// Note that the current template copies its record, or calls a template that does: its reader
    /// keeps each record's events as it reads it (design 52 §10.2).
    void copied() {
        copied = true;
    }

    /// Whether the current template copies its record, or calls a template that does.
    ///
    /// @return whether a copy, or a call of a template that copies, has been compiled for it
    boolean copies() {
        return copied;
    }

    /// Note that the current template asks for children (design 52 G3): the reader of the records
    /// it reads, or is handed or called with, keeps the order each element's children came in.
    void ordered() {
        fieldReads.children();
    }

    /// Whether the current template reads its image, or calls a template, which may.
    ///
    /// @return whether a read of `image()`, or a call, has been compiled for it
    boolean imageRead() {
        return imageRead;
    }

    /// How many references and captures of the current template's group 0 have been compiled, a
    /// call counted as more than one.
    ///
    /// @return the count
    int wholeReads() {
        return wholeReads;
    }

    /// Note a call from the current template: the callee's body runs against this template's
    /// match (`Body.callTemplate`), and whether it reads group 0 is not known when this template's
    /// reader is made, so the call is taken to read it, and more than once.
    void called() {
        wholeReads += 2;
        imageRead = true;
        fieldReads.record();
        fieldReads.calls();
    }

    /// How many references to a group or a field of a match have been compiled, for `conditions` to
    /// say whether they read any (design 51 §6.3).
    ///
    /// @return the count, which only grows
    int groupReads() {
        return groupReads;
    }

    /// The labels the current template named.
    ///
    /// @return the labels in group order from 1
    List<String> labelsNamed() {
        return List.copyOf(labels.keySet());
    }

    /// The group a label names in the current template, read whole, or a refusal.
    int group(final String label) {
        final int group = groupOnPath(label);
        fieldReads.whole(group, List.of(), WholeNode.Reason.VALUE, instruction);
        return group;
    }

    /// The group a label names in the current template, or a refusal, at the start of a path read
    /// or dispatched, which says what of it is read.
    int groupOnPath(final String label) {
        groupReads++;
        if (open) {
            return labels.computeIfAbsent(label, named -> labels.size() + 1);
        }
        final Integer group = labels.get(label);
        if (group == null) {
            throw new ConfigException("No label '" + label + "' in this template's match; it has "
                                      + (labels.isEmpty() ? "no labels" : labels.keySet()));
        }
        return group;
    }

    /// Record a declaration: its name gets a slot, and its type travels with the table.
    VarName declare(final Declaration declaration) {
        types.put(declaration.name(), declaration.type());
        return intern(declaration.name());
    }

    /// What a name was declared to hold, or a scalar for one declared in place.
    Declaration.Type typeOf(final String name) {
        final Declaration.Type declared = types.get(name);
        return declared == null ? Declaration.Type.SCALAR : declared;
    }

    VarName intern(final String name) {
        if (name == null) {
            return null;
        }
        return byName.computeIfAbsent(name, key -> new VarName(key, byName.size()));
    }

    /// The table, finished. The interner is done with once this is taken.
    Names names() {
        return new Names(byName, types);
    }
}
