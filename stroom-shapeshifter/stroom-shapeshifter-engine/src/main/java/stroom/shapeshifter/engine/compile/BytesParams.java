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

import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.Template;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// Which references are bytes, and which parameters are handed them (design 51 M5).
///
/// Bytes are a name declared `bytes`, a slice, a stream root's group 0, or a parameter a call
/// hands any of these. A parameter has no declared type, so what it holds is what its callers
/// pass: one a `call-template` hands bytes holds bytes in the template it belongs to, and is read
/// there as bytes are. Followed through calls that pass it on, until nothing more is found.
/// A loop's `as` names a scalar, and shadows a declaration of its name, in the template it is
/// written in, as the reference check has it. Settled once, from the configuration alone, for
/// the compiler and the reference check alike.
final class BytesParams {

    private final Map<String, Declaration> declarations = new HashMap<>();
    private final Map<String, Template> templates = new HashMap<>();
    /// Each parameter handed bytes, by its template and name, and the first template that hands it them.
    private final Map<Param, String> handedBy = new HashMap<>();
    /// The names each template's loops bind, by template.
    private final Map<String, Set<String>> loopNames = new HashMap<>();
    /// What each dispatch reads, which says whether the document is a stream root.
    private final Reads reads;

    private BytesParams(final Reads reads) {
        this.reads = reads;
    }

    /// The parameters a configuration hands bytes.
    ///
    /// @param project the configuration
    /// @param reads   what each dispatch reads
    /// @return what it hands bytes, followed through every call
    static BytesParams of(final Project project, final Reads reads) {
        final BytesParams params = new BytesParams(reads);
        for (final Template template : project.templates()) {
            params.templates.putIfAbsent(template.name(), template);
            loops(template.body(), params.loopNames.computeIfAbsent(template.name(), name -> new HashSet<>()));
            for (final Declaration declaration : template.declarations()) {
                params.declarations.putIfAbsent(declaration.name(), declaration);
            }
        }
        // Each pass finds the parameters the last pass's hand on; a parameter is added once, so
        // this ends by the time every parameter is found
        boolean found = true;
        while (found) {
            found = false;
            for (final Template template : project.templates()) {
                found |= params.calls(template, template.body());
            }
        }
        return params;
    }

    /// Whether a reference, read whole in a template, is bytes.
    ///
    /// @param template the template it is read in
    /// @param ref      the reference
    /// @return true where it is bytes: a name declared so, a slice, a stream root's group 0, or a
    ///         parameter handed bytes
    boolean isBytes(final Template template, final RefExpression ref) {
        if (ref == null || ref.parts().size() != 1) {
            return false;
        }
        if (ref.parts().getFirst() instanceof final RefExpression.RefPart.Accessor accessor) {
            return accessor.kind() == RefExpression.RefPart.Accessor.Kind.SLICE;
        }
        if (ref.parts().getFirst() instanceof final RefExpression.RefPart.Capture capture
            && capture.varId() == null && capture.label() == null && capture.group() == 0
            && capture.matchIndex() == null) {
            return template.match() instanceof MatchExpression.Source && RootPlanner.streamRoot(template, reads);
        }
        final String name = ref.bareName();
        if (name == null) {
            return false;
        }
        // A parameter shadows a declaration of its name, and so does a loop's as, which is a scalar
        if (declaresParam(template, name)) {
            return holdsBytes(template.name(), name);
        }
        if (loopNames.getOrDefault(template.name(), Set.of()).contains(name)) {
            return false;
        }
        final Declaration declaration = declarations.get(name);
        return declaration != null && declaration.type() == Declaration.Type.BYTES;
    }

    /// Whether a reference, read whole in a template, is bytes.
    ///
    /// @param template the template's name
    /// @param ref      the reference
    /// @return true where it is bytes, as [#isBytes(Template, RefExpression)] says
    boolean isBytes(final String template, final RefExpression ref) {
        final Template named = templates.get(template);
        return named != null && isBytes(named, ref);
    }

    /// Whether a template's parameter is handed bytes.
    ///
    /// @param template the template's name
    /// @param param    the parameter's name
    /// @return true where some call hands it bytes
    boolean holdsBytes(final String template, final String param) {
        return handedBy.containsKey(new Param(template, param));
    }

    /// The template that hands a parameter bytes.
    ///
    /// @param template the template's name
    /// @param param    the parameter's name
    /// @return the first template found to hand it bytes, or null where none does
    String handedBy(final String template, final String param) {
        return handedBy.get(new Param(template, param));
    }

    /// Whether a template declares a parameter.
    ///
    /// @param template the template's name
    /// @param param    the parameter's name
    /// @return true where the template is there and declares it
    boolean declares(final String template, final String param) {
        final Template named = templates.get(template);
        return named != null && declaresParam(named, param);
    }

    // The names a body's loops bind, however deep
    private static void loops(final List<OutputNode> body, final Set<String> names) {
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.ForEach loop) {
                if (loop.as() != null) {
                    names.add(loop.as());
                }
                if (loop.asKey() != null) {
                    names.add(loop.asKey());
                }
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    loops(inner, names);
                }
            }
        }
    }

    // The parameters a body's calls hand bytes that were not known to be; true where any was found
    private boolean calls(final Template template, final List<OutputNode> body) {
        boolean found = false;
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.CallTemplate call) {
                final Template target = templates.get(call.name());
                for (final OutputNode.Param param : call.withParam()) {
                    if (target != null && declaresParam(target, param.name()) && isBytes(template, param.value())) {
                        found |= handedBy.putIfAbsent(new Param(target.name(), param.name()), template.name()) == null;
                    }
                }
            }
            if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> inner : holder.bodies()) {
                    found |= calls(template, inner);
                }
            }
        }
        return found;
    }

    private static boolean declaresParam(final Template template, final String name) {
        for (final Template.ParamDecl declared : template.param()) {
            if (declared.name().equals(name)) {
                return true;
            }
        }
        return false;
    }

    /// A template's parameter, by name.
    private record Param(String template, String name) {

    }
}
