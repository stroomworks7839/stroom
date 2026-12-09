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

package stroom.shapeshifter.engine.format;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/// What a reader builds of a node (design 51 M15): the whole of it, or the members its templates
/// read, each built as its own projection says, every other member skipped as the reader streams
/// past it. The compiler publishes it; a reader acts on it, and nothing else infers it.
///
/// A projection of members, met at a map, builds those members alone; met at a list, builds each
/// element as it says, so that a list keeps its length and each element its place; met at a
/// scalar, builds the scalar. So a node is the same kind of value however little of it is built,
/// and only what no template reads is missing.
///
/// A record's projection is its fields: every field the mode's record templates name, in group
/// order from 1, as [#names] gives them, and of each the part read, [#member], or nothing where
/// no template reads that field at all.
public final class Projection {

    /// A node built whole, all the way down: what a reader built of every field before design 51
    /// step 3f, and still builds where something reads the node whole.
    public static final Projection WHOLE = new Projection(true, List.of(), Map.of());

    private final boolean whole;
    private final List<String> names;
    private final Map<String, Projection> members;

    private Projection(final boolean whole, final List<String> names, final Map<String, Projection> members) {
        this.whole = whole;
        this.names = names;
        this.members = members;
    }

    /// A record whose every field is built whole: what a reader is told where its templates read
    /// each field they name as a value, and what a test of a reader's fields needs.
    ///
    /// @param fields the fields, in group order from 1
    /// @return the projection
    public static Projection whole(final List<String> fields) {
        final Map<String, Projection> members = new LinkedHashMap<>();
        for (final String field : fields) {
            members.put(field, WHOLE);
        }
        return new Projection(false, List.copyOf(fields), Map.copyOf(members));
    }

    /// A record's fields: each one named, in group order from 1, and of those read, what is read.
    ///
    /// @param fields the fields, in group order from 1
    /// @param read   what is read of each field read, by name; a field not here is not built
    /// @return the projection
    public static Projection record(final List<String> fields, final Map<String, Projection> read) {
        for (final String name : read.keySet()) {
            if (!fields.contains(name)) {
                throw new IllegalArgumentException("A record's projection reads '" + name + "', which is not one of "
                                                   + "its fields, " + fields);
            }
        }
        return new Projection(false, List.copyOf(fields), Map.copyOf(read));
    }

    /// A node of which the members named are built, each as its projection says.
    ///
    /// @param read what is read of each member read, by name
    /// @return the projection
    public static Projection members(final Map<String, Projection> read) {
        return new Projection(false, List.copyOf(read.keySet()), Map.copyOf(read));
    }

    /// Whether the node is built whole.
    ///
    /// @return true where it is
    public boolean isWhole() {
        return whole;
    }

    /// The members named, in order: a record's fields in group order from 1, whether read or not;
    /// any other node's members read. A node built whole names none.
    ///
    /// @return the names
    public List<String> names() {
        return names;
    }

    /// What is built of a member: this whole node's member whole, a member read as it is read, or
    /// nothing.
    ///
    /// @param name the member's name
    /// @return the member's projection, or null where it is not built
    public Projection member(final String name) {
        return whole ? WHOLE : members.get(name);
    }

    /// What either projection reads: built whole where either is, and otherwise the members of
    /// both, each the two's union where both read it. A record's fields are this one's names and
    /// then the other's not among them.
    ///
    /// @param other the other projection
    /// @return the union
    public Projection union(final Projection other) {
        if (whole || other.whole) {
            return WHOLE;
        }
        final List<String> joined = new ArrayList<>(names);
        for (final String name : other.names) {
            if (!joined.contains(name)) {
                joined.add(name);
            }
        }
        final Map<String, Projection> read = new LinkedHashMap<>(members);
        for (final Map.Entry<String, Projection> member : other.members.entrySet()) {
            read.merge(member.getKey(), member.getValue(), Projection::union);
        }
        return new Projection(false, List.copyOf(joined), Map.copyOf(read));
    }

    /// Every path built, a member's name and then its members', `/` between them, each ending
    /// where a node is built whole: `b/c` where `b`'s member `c` is read and nothing else of `b`.
    /// A node read but none of whose members is ends its path where it is, so that an empty node is
    /// told from one not built. In the order of the names, and for a node built whole, none.
    ///
    /// @return the paths
    public List<String> paths() {
        final List<String> paths = new ArrayList<>();
        for (final String name : names) {
            final Projection member = members.get(name);
            if (member == null) {
                continue;
            }
            if (member.whole || member.members.isEmpty()) {
                paths.add(name);
            } else {
                for (final String path : member.paths()) {
                    paths.add(name + "/" + path);
                }
            }
        }
        return paths;
    }

    /// Whether another projection builds the same: both whole, or naming the same members in the
    /// same order and reading the same of each.
    ///
    /// @param o the other
    /// @return true where they are equal
    @Override
    public boolean equals(final Object o) {
        if (this == o) {
            return true;
        }
        return o instanceof final Projection other
               && whole == other.whole
               && names.equals(other.names)
               && members.equals(other.members);
    }

    /// A hash agreeing with [#equals].
    ///
    /// @return the hash
    @Override
    public int hashCode() {
        return Objects.hash(whole, names, members);
    }

    /// The projection for a test's or a log's reading: `whole`, or its [#paths].
    ///
    /// @return the text
    @Override
    public String toString() {
        return whole ? "whole" : paths().toString();
    }
}
