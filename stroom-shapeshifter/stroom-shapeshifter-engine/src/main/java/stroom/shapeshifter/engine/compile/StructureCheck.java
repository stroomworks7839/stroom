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
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template;

import java.util.List;
import java.util.function.Predicate;

/// The compile-time half of design 20 §4B's ordering rule. Within an element's body, as
/// written, an attribute or namespace may not follow anything that produces content; within
/// an attribute's body nothing structural may appear at all. What the compiler cannot see —
/// content arriving through `apply-templates` from another template before an
/// attribute — the sink refuses at run time. An attribute or namespace at a template's top
/// level is therefore allowed here: it may be running inside a caller's element.
///
/// The same walk answers whether the template writes structure at all, which the graph
/// carries as `structured`; one walk, one notion of what is structural.
///
/// Whether a copy writes an attribute or content is the format's to say, since a name is an
/// attribute's by a format's own convention: XML's `@id` is an attribute, and JSON's is a member.
/// So the walk over the whole configuration leaves copies unjudged, and the compile walks again,
/// judging them, for each format a template's records are dispatched from ([#copies]). A
/// template dispatched from two formats is judged by each. A named template's copy is its
/// caller's record, of whatever format, and the sink judges it as it runs.
final class StructureCheck {

    private enum Enclosing { NONE, ELEMENT, ATTRIBUTE }

    private final String templateName;

    /// What the template matches, which says what a copy of its record writes.
    private final MatchExpression match;

    /// Whether a name copied is an attribute's, as the dispatching format says; null where no
    /// format is known, and copies are left unjudged.
    private final Predicate<String> attribute;

    /// Whether the walk met an element, attribute or namespace anywhere, containers included.
    private boolean structured;

    /// Whether the walk met text or a value written anywhere but into a variable.
    private boolean wrote;

    private StructureCheck(final Template template, final Predicate<String> attribute) {
        this.templateName = template.name();
        this.match = template.match();
        this.attribute = attribute;
    }

    /// Check one template's bodies.
    ///
    /// @return whether the template writes structure — an element, attribute or namespace
    ///         anywhere in its body, which decides whether a configuration can run straight into
    ///         an event sink (design 20 §7, design 22)
    static boolean check(final Template template) {
        final StructureCheck check = new StructureCheck(template, null);
        check.body(template.body(), Enclosing.NONE, null, false);
        return check.structured;
    }

    /// Judge a template's copies, as a format its records are dispatched from says what each
    /// writes: an attribute, which may not follow content in an element, or content, which an
    /// attribute may not follow.
    ///
    /// @param template  the template dispatched
    /// @param attribute whether a name copied, a label or the last name of the template's route,
    ///                  is an attribute's in the format
    /// @throws ConfigException where a copy is out of its place
    static void copies(final Template template, final Predicate<String> attribute) {
        new StructureCheck(template, attribute).body(template.body(), Enclosing.NONE, null, false);
    }

    /// Whether a configuration writes text, without compiling it: the same walk, over every
    /// template. A body the walk refuses has structure in it, since the refusals are all made
    /// inside an element or an attribute; saying what is wrong with it is compiling's.
    ///
    /// @param project The configuration.
    /// @return Whether some template writes text or a value, and none writes an element, an
    ///         attribute or a namespace. A configuration that writes nothing writes no text.
    static boolean writesText(final Project project) {
        boolean wrote = false;
        for (final Template template : project.templates()) {
            final StructureCheck check = new StructureCheck(template, null);
            try {
                check.body(template.body(), Enclosing.NONE, null, false);
            } catch (final ConfigException e) {
                return false;
            }
            if (check.structured) {
                return false;
            }
            wrote |= check.wrote;
        }
        return wrote;
    }

    /// Walk one body in written order. The three structural instructions are judged and open a
    /// body of their own; a variable's body is a document of its own; every other container
    /// passes through, its bodies walked in the enclosing element with the content seen so far.
    ///
    /// @param contentSeen whether content has been written in the enclosing element before
    ///                    this body
    /// @return whether content has been written in the enclosing element after it
    private boolean body(final List<OutputNode> nodes,
                         final Enclosing within,
                         final String name,
                         final boolean seen) {
        boolean contentSeen = seen;
        for (final OutputNode node : nodes) {
            switch (node) {
                case OutputNode.Element value -> {
                    structured = true;
                    refuseInAttribute(within, name, "element '" + value.name() + "'");
                    contentSeen = true;
                    body(value.body(), Enclosing.ELEMENT, value.name(), false);
                }
                case OutputNode.Attribute value -> {
                    structured = true;
                    refuseInAttribute(within, name, "attribute '" + value.name() + "'");
                    refuseAfterContent(within, name, contentSeen, "attribute '" + value.name() + "'");
                    body(value.body(), Enclosing.ATTRIBUTE, value.name(), false);
                }
                case OutputNode.Namespace value -> {
                    structured = true;
                    refuseInAttribute(within, name, "namespace '" + value.prefix() + "'");
                    refuseAfterContent(within, name, contentSeen, "namespace '" + value.prefix() + "'");
                }
                // A copy is structure: what it writes is an attribute, content, or not known here
                case OutputNode.Copy value -> {
                    structured = true;
                    refuseInAttribute(within, name, "copy");
                    final String label = BodyCompiler.copiedLabel(value);
                    final String copied = label == null ? copiedRecord() : label;
                    if (attribute == null || copied == null) {
                        // No format known, or a named template's record, its caller's: the sink
                        // judges it as it runs
                        continue;
                    }
                    if (attribute.test(copied)) {
                        refuseAfterContent(within, name, contentSeen, "copy of '" + copied + "'");
                    } else {
                        contentSeen = true;
                    }
                }
                // A variable's body writes to its own buffer: a document of its own.
                case OutputNode.Variable value -> {
                    final boolean wroteBefore = wrote;
                    body(value.body(), Enclosing.NONE, null, false);
                    wrote = wroteBefore;
                }
                case OutputNode.Holder holder -> {
                    // A container's bodies pass through in written order, with the content seen.
                    for (final List<OutputNode> nested : holder.bodies()) {
                        contentSeen = body(nested, within, name, contentSeen);
                    }
                }
                // A binding writes only when it binds nothing; the leaves that write are named.
                case OutputNode.Binding binding -> {
                    contentSeen |= !binding.binds();
                    wrote |= !binding.binds();
                }
                case OutputNode.Text ignored -> {
                    contentSeen = true;
                    wrote = true;
                }
                case OutputNode.ValueOf ignored -> {
                    contentSeen = true;
                    wrote = true;
                }
                case OutputNode.ApplyTemplates ignored -> contentSeen = true;
                case OutputNode.CallTemplate ignored -> contentSeen = true;
                case OutputNode.EmitError ignored -> {
                    // Reports; writes nothing.
                }
                case OutputNode.Append ignored -> {
                    // Accumulates; writes nothing.
                }
                case OutputNode.Insert ignored -> {
                    // Accumulates; writes nothing.
                }
                case OutputNode.Put ignored -> {
                    // Accumulates; writes nothing.
                }
                case OutputNode.Remove ignored -> {
                    // Accumulates; writes nothing.
                }
                case OutputNode.Clear ignored -> {
                    // Accumulates; writes nothing.
                }
            }
        }
        return contentSeen;
    }

    // What a copy of the template's record is, as its route's last name says, which the format
    // judges; null where the template matches no route of its own
    private String copiedRecord() {
        if (!(match instanceof final MatchExpression.Path path)) {
            return null;
        }
        String last = "";
        for (final Route.Step step : path.route().steps()) {
            if (step instanceof final Route.Step.Member member) {
                last = member.name();
            }
        }
        return last;
    }

    private void refuseInAttribute(final Enclosing within, final String name, final String what) {
        if (within == Enclosing.ATTRIBUTE) {
            throw new ConfigException("Template '" + templateName + "': " + what
                                      + " inside the value of attribute '" + name
                                      + "' — an attribute's body may write text and values only");
        }
    }

    private void refuseAfterContent(final Enclosing within,
                                    final String name,
                                    final boolean contentSeen,
                                    final String what) {
        if (within == Enclosing.ELEMENT && contentSeen) {
            throw new ConfigException("Template '" + templateName + "': " + what + " follows content in element '"
                                      + name + "' — attributes and namespaces must come before text, "
                                      + "values, child elements and apply-templates");
        }
    }
}
