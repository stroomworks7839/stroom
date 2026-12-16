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

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.format.FormatRegistry;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// What each dispatch reads, and as what (design 51 M16): an apply-templates reads a format where
/// it selects the name a call to a format, a reader, bound its events to, and then reads the
/// format's records from the bytes the call was given, with the call's options, at the route the
/// templates of the mode it dispatches to pick (design 51 step 4b).
/// Everything the compiler decides about a dispatch's reading asks here. Settled once, from the
/// configuration and the formats, for every pass of the compile.
///
/// A reader's name is the template's own, declared in place by the call, as a loop's name is: read
/// whole by the dispatch that selects it, or handed on (step 3c). Each template has its own readers,
/// which another template sharing its name does not see.
final class Reads {

    private final FormatRegistry formats;
    /// Each template's reader calls, by the name their events are bound to, by the template itself,
    /// since templates may share a name.
    private final Map<Template, Map<String, OutputNode.Call>> readers = new IdentityHashMap<>();

    private Reads(final FormatRegistry formats) {
        this.formats = formats;
    }

    /// The reads of a configuration.
    ///
    /// @param templates the configuration's templates
    /// @param formats   the formats a call may name
    /// @return its reads
    /// @throws ConfigException where a template binds two readers' events to one name
    static Reads of(final List<Template> templates, final FormatRegistry formats) {
        final Reads reads = new Reads(formats);
        for (final Template template : templates) {
            final Map<String, OutputNode.Call> named = new HashMap<>();
            reads.collect(template, template.body(), named);
            reads.readers.put(template, named);
        }
        return reads;
    }

    /// What a dispatch reads.
    ///
    /// @param template  the template the dispatch is in
    /// @param directive the dispatch
    /// @return the read, or null where it reads nothing: a byte mode's dispatch, or a mode of values'
    Read of(final Template template, final OutputNode.ApplyDirective directive) {
        return named(template, directive.select() == null ? null : directive.select().bareName());
    }

    /// What a `for-each` reads, where it walks a reader's events as the format's items (step 4f).
    ///
    /// @param template the template the `for-each` is in
    /// @param each     the `for-each`
    /// @return the read, or null where it walks a collection
    Read of(final Template template, final OutputNode.ForEach each) {
        return named(template, each.select().bareName());
    }

    // The read of a reader's events selected by name alone, or null
    private Read named(final Template template, final String name) {
        final OutputNode.Call call = name == null ? null : reader(template, name);
        return call == null
                ? null
                : new Read(call.function(), call.options(), call.encoding(),
                        call.select().isEmpty() ? null : call.select().getFirst(), name);
    }

    /// Whether a call is to a format, a reader.
    ///
    /// @param call the call
    /// @return true where it names a format rather than a function
    boolean isReader(final OutputNode.Call call) {
        return formats.format(call.function()) != null;
    }

    /// The reader call that binds a name in a template.
    ///
    /// @param template the template
    /// @param name     the name
    /// @return the call, or null where no reader's events are bound to the name there
    OutputNode.Call reader(final Template template, final String name) {
        return readers.getOrDefault(template, Map.of()).get(name);
    }

    /// Whether an apply-templates in a body, however deep, dispatches a reader's events by the name
    /// they are bound to.
    ///
    /// @param body the body
    /// @param name the name
    /// @return true where one selects the name alone
    static boolean dispatched(final List<OutputNode> body, final String name) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.ApplyTemplates apply && apply.directive().select() != null
                && name.equals(apply.directive().select().bareName())) {
                return true;
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    if (dispatched(inner, name)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /// Whether a `for-each` in a body, however deep, walks a reader's events by the name they are
    /// bound to, reading the format's items (design 51 M16, step 4f).
    ///
    /// @param body the body
    /// @param name the name
    /// @return true where one selects the name alone
    static boolean iterated(final List<OutputNode> body, final String name) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.ForEach each && name.equals(each.select().bareName())) {
                return true;
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    if (iterated(inner, name)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /// Every call to a format in a template's own body, however deep, whether its events are
    /// dispatched where the compile follows them or handed on: its own, where another template
    /// shares its name.
    ///
    /// @param template the template
    /// @return its reader calls, in body order
    List<OutputNode.Call> calls(final Template template) {
        final List<OutputNode.Call> calls = new ArrayList<>();
        calls(template.body(), calls);
        return calls;
    }

    // The reader calls in a body, however deep, added to `calls`
    private void calls(final List<OutputNode> body, final List<OutputNode.Call> calls) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.Call call && isReader(call)) {
                calls.add(call);
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    calls(inner, calls);
                }
            }
        }
    }

    /// Whether a body, however deep, hands a name on whole (design 51 step 3c): as a parameter of
    /// a template called, or a value put, appended or inserted. A reader's events handed on are
    /// read where they are dispatched next, which the compile does not follow. Handed to an
    /// apply-templates as a parameter, they would reach templates the compile does not follow
    /// either, and the reference check refuses them there.
    ///
    /// @param body the body
    /// @param name the name
    /// @return true where one does
    static boolean handedOn(final List<OutputNode> body, final String name) {
        for (final OutputNode node : body) {
            if (handsOn(node, name)) {
                return true;
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    if (handedOn(inner, name)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /// Whether a node itself, not what it holds, hands a name on whole: as a parameter of a template
    /// called, or a value put, appended or inserted (design 51 step 3c).
    ///
    /// @param node the node
    /// @param name the name
    /// @return true where it does
    static boolean handsOn(final OutputNode node, final String name) {
        return switch (node) {
            case final OutputNode.CallTemplate call -> anyParam(call.withParam(), name);
            case final OutputNode.Put put -> isName(put.select(), name);
            case final OutputNode.Append append -> isName(append.select(), name);
            case final OutputNode.Insert insert -> isName(insert.select(), name);
            default -> false;
        };
    }

    // Whether a parameter's value is the name alone
    private static boolean anyParam(final List<OutputNode.Param> params, final String name) {
        for (final OutputNode.Param param : params) {
            if (isName(param.value(), name)) {
                return true;
            }
        }
        return false;
    }

    // Whether a reference is the name alone
    private static boolean isName(final RefExpression ref, final String name) {
        return ref != null && name.equals(ref.bareName());
    }

    /// The template that binds a reader's events to a name, whichever it is.
    ///
    /// @param name the name
    /// @return the first template, in the order given, that binds a reader's events to the name, or
    ///         null where none does
    String boundBy(final String name) {
        for (final Map.Entry<Template, Map<String, OutputNode.Call>> template : readers.entrySet()) {
            if (template.getValue().containsKey(name)) {
                return template.getKey().name();
            }
        }
        return null;
    }

    /// Whether any dispatch in a body, however deep, reads.
    ///
    /// @param template the template the body is in
    /// @param body     the body
    /// @return true where one does
    boolean any(final Template template, final List<OutputNode> body) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.ApplyTemplates apply
                && of(template, apply.directive()) != null) {
                return true;
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    if (any(template, inner)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /// Whether every dispatch in a body, however deep, reads.
    ///
    /// @param template the template the body is in
    /// @param body     the body
    /// @return true where none hands what it selects to a byte mode or a mode of values
    boolean only(final Template template, final List<OutputNode> body) {
        return only(template, body, Set.of());
    }

    // Whether every dispatch in a body reads, or dispatches an item of a walk around it, which is a
    // value the walk built and none of the input's bytes
    private boolean only(final Template template, final List<OutputNode> body, final Set<String> items) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.ApplyTemplates apply
                && of(template, apply.directive()) == null && !ofAnItem(apply.directive().select(), items)) {
                return false;
            }
            if (node instanceof final OutputNode.Holder holder) {
                final Set<String> within = items(template, node, items);
                for (final List<OutputNode> inner : holder.bodies()) {
                    if (!only(template, inner, within)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /// The names the items of the walks of a reader's events around a node's bodies are bound to
    /// (step 4f), and what is taken from them: those around the node, and its own where it is such
    /// a walk or a walk of what an item holds; less a name a walk of anything else binds again,
    /// which is that walk's entry within it.
    ///
    /// @param template the template the node is in
    /// @param node     the node
    /// @param items    the names around it
    /// @return the names within its bodies
    Set<String> items(final Template template, final OutputNode node, final Set<String> items) {
        if (!(node instanceof final OutputNode.ForEach each)) {
            return items;
        }
        // A walk of events binds their items; a walk of an item, or of what is reached from one,
        // binds what the item holds, a value too; any other walk's entry is not an item
        final boolean walked = of(template, each) != null;
        final boolean ofItem = !walked && ofAnItem(each.select(), items);
        final Set<String> within = new HashSet<>(items);
        if (each.asKey() != null) {
            if (ofItem) {
                within.add(each.asKey());
            } else {
                within.remove(each.asKey());
            }
        }
        if (each.as() != null) {
            if (walked || ofItem) {
                within.add(each.as());
            } else {
                within.remove(each.as());
            }
        }
        return within;
    }

    /// Whether a reference is a walk's item, or reached from one through accessors: a value the walk
    /// built, none of the input's bytes (step 4f).
    ///
    /// @param select the reference, or null
    /// @param items  the names items are bound to around it
    /// @return true where it starts from one
    static boolean ofAnItem(final RefExpression select, final Set<String> items) {
        final String root = root(select);
        return root != null && items.contains(root);
    }

    // The name a reference of one part starts from, through accessors, or null
    private static String root(final RefExpression ref) {
        if (ref == null || ref.parts().size() != 1) {
            return null;
        }
        return switch (ref.parts().getFirst()) {
            case final RefExpression.RefPart.Capture capture -> capture.varId();
            case final RefExpression.RefPart.Accessor accessor -> root(accessor.of());
            case final RefExpression.RefPart.Text ignored -> null;
            case final RefExpression.RefPart.Counter ignored -> null;
        };
    }

    // The reader calls in a body, however deep, by the name each binds
    private void collect(final Template template,
                         final List<OutputNode> body,
                         final Map<String, OutputNode.Call> named) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.Call call && call.name() != null && isReader(call)) {
                if (named.putIfAbsent(call.name(), call) != null) {
                    throw new ConfigException("Template '" + template.name() + "' binds two readers' events to '"
                                              + call.name() + "': each reader's events have a name of their own");
                }
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    collect(template, inner, named);
                }
            }
        }
    }

    /// A dispatch's reading of a reader's events: a format's records, read from the bytes its call
    /// was given.
    ///
    /// @param format   the format's name
    /// @param options  the format's options by name
    /// @param encoding the encoding the call says the bytes are in, or null for their own
    /// @param bytes    what is read: the reader call's argument, or null where it has none
    /// @param events   the name the reader's events are bound to
    record Read(String format,
                Map<String, String> options,
                String encoding,
                RefExpression bytes,
                String events) {

    }
}
