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

import stroom.shapeshifter.config.CaptureBinding;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.RefExpression.RefPart;
import stroom.shapeshifter.config.Template;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/// Where a stream root's input goes as a stream, read through a window and never held, and the
/// refusal of `any` and `classify` over it.
///
/// Both dispatches read their content whole, which a stream read through a window has not got: a
/// run over the input held whole gave one answer and a run streamed refused it. The input reaches
/// a value as the document's group 0 (in the document and the templates it calls, whose match is
/// the document's), a name captured from it, a slice of it, or a parameter a call hands one,
/// however many hand it on. A value `bytes` holds is in memory and goes free;
/// a reader's events are records, held one at a time, and never the input's bytes.
final class InputStreams {

    private final Project project;
    private final Map<String, Template> byName = new HashMap<>();
    /// The document and the templates it calls, however deep: their group 0 is the input.
    private final Set<String> overTheInput = new HashSet<>();
    /// Declared names a capture binds the input to; a declaration is the project's, read anywhere.
    private final Set<String> names = new HashSet<>();
    /// Each template's parameters some call hands the input.
    private final Map<String, Set<String>> params = new HashMap<>();

    private InputStreams(final Project project, final Template document) {
        this.project = project;
        for (final Template template : project.templates()) {
            if (template.name() != null) {
                byName.put(template.name(), template);
            }
        }
        calledFrom(document);
    }

    /// Refuse `any` and `classify` wherever a stream root's input is dispatched by them.
    ///
    /// @param project  the configuration
    /// @param document its document template, a stream root
    /// @throws ConfigException where one is
    static void refuseWholeContent(final Project project, final Template document) {
        final InputStreams streams = new InputStreams(project, document);
        streams.follow();
        for (final Template template : project.templates()) {
            streams.refuse(template, template.body());
        }
    }

    // The templates a template calls, however deep, which run over its match
    private void calledFrom(final Template template) {
        if (!overTheInput.add(template.name())) {
            return;
        }
        for (final OutputNode.CallTemplate call : callsIn(template.body())) {
            final Template called = byName.get(call.name());
            if (called != null) {
                calledFrom(called);
            }
        }
    }

    // Every name and parameter the input reaches, until a pass finds no more
    private void follow() {
        boolean grew = true;
        while (grew) {
            grew = false;
            for (final Template template : project.templates()) {
                for (final CaptureBinding capture : template.captures()) {
                    final boolean input = switch (capture.select()) {
                        case final CaptureBinding.CaptureSource.Group group -> isGroupZero(template, group.group());
                        case final CaptureBinding.CaptureSource.Select select -> isInput(template, select.select());
                        default -> false;
                    };
                    if (input) {
                        grew |= names.add(capture.name());
                    }
                }
                grew |= handOn(template, template.body());
            }
        }
    }

    // The parameters a body's calls hand the input; whether it found a new one. An apply-templates
    // hands bytes to no parameter, which the compile refuses
    private boolean handOn(final Template template, final List<OutputNode> body) {
        boolean grew = false;
        for (final OutputNode.CallTemplate call : callsIn(body)) {
            for (final OutputNode.Param param : call.withParam()) {
                if (isInput(template, param.value())) {
                    grew |= params.computeIfAbsent(call.name(), name -> new HashSet<>()).add(param.name());
                }
            }
        }
        return grew;
    }

    // Each apply-templates of a body that dispatches the input whole, refused
    private void refuse(final Template template, final List<OutputNode> body) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.ApplyTemplates apply
                && isInput(template, apply.directive().select())) {
                final Dispatch dispatch = Dispatch.effective(apply.directive().dispatch(), project);
                if (dispatch == Dispatch.ANY || dispatch == Dispatch.CLASSIFY) {
                    final String name = dispatch.name().toLowerCase(Locale.ROOT);
                    throw new ConfigException("Template '" + template.name() + "' dispatches the input"
                            + (apply.directive().dispatch() == null ? " with " + name + ", the source's dispatch,"
                                                                     : " with " + name + ",")
                            + " which works over its content whole, but the input is read a buffer at a time and"
                            + " has no whole to give it. Dispatch it strict, lax or lexer into its records and"
                            + " say " + name + " where a record's content is dispatched, or hold it with bytes"
                            + " and a limit.");
                }
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    refuse(template, inner);
                }
            }
        }
    }

    // Whether an expression, read whole in a template, is the input as a stream
    private boolean isInput(final Template template, final RefExpression ref) {
        if (ref == null || ref.parts().size() != 1) {
            return false;
        }
        if (ref.parts().getFirst() instanceof final RefPart.Accessor accessor) {
            // A slice of a stream is a stream; bytes holds what it reads
            return accessor.kind() == RefPart.Accessor.Kind.SLICE && isInput(template, accessor.of());
        }
        if (ref.parts().getFirst() instanceof final RefPart.Capture capture && capture.matchIndex() == null) {
            if (capture.varId() != null) {
                return isInputName(template, capture.varId());
            }
            return capture.label() == null && isGroupZero(template, capture.group());
        }
        return false;
    }

    // Whether a group of a template's match is the input: group 0 where the match is the document's
    private boolean isGroupZero(final Template template, final int group) {
        return group == 0 && overTheInput.contains(template.name());
    }

    // A parameter shadows a declaration of its name
    private boolean isInputName(final Template template, final String name) {
        for (final Template.ParamDecl declared : template.param()) {
            if (declared.name().equals(name)) {
                return params.getOrDefault(template.name(), Set.of()).contains(name);
            }
        }
        return names.contains(name);
    }

    // The call-templates in a body, any element or branch within it
    private static List<OutputNode.CallTemplate> callsIn(final List<OutputNode> body) {
        final List<OutputNode.CallTemplate> calls = new ArrayList<>();
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.CallTemplate call) {
                calls.add(call);
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    calls.addAll(callsIn(inner));
                }
            }
        }
        return calls;
    }
}
