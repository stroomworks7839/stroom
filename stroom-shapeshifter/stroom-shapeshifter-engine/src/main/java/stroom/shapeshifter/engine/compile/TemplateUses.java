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

import stroom.shapeshifter.config.Instruction;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Template;

import java.util.ArrayList;
import java.util.List;

/// What one template's body refers to — the templates it calls and the applies it makes —
/// collected in one walk per body. [DispatchChecks] reads the collection: every name must exist,
/// and D36's dispatch lint must know which modes are strict.
record TemplateUses(Template template, List<String> calls, List<Instruction.ApplyDirective> applies) {

    /// One walk per body for both kinds of reference; name resolution and the dispatch lint read it.
    static List<TemplateUses> of(final Project project) {
        return of(project.templates());
    }

    /// One walk per body, over the templates given.
    ///
    /// @param templates the templates whose bodies are walked
    /// @return each template's uses, in the order given
    static List<TemplateUses> of(final List<Template> templates) {
        final List<TemplateUses> uses = new ArrayList<>(templates.size());
        for (final Template template : templates) {
            final List<String> calls = new ArrayList<>();
            final List<Instruction.ApplyDirective> applies = new ArrayList<>();
            collectUses(template.body(), calls, applies);
            uses.add(new TemplateUses(template, List.copyOf(calls), List.copyOf(applies)));
        }
        return uses;
    }

    private static void collectUses(final List<Instruction> body,
                                    final List<String> calls,
                                    final List<Instruction.ApplyDirective> applies) {
        Instruction.walk(body, node -> {
            if (node instanceof final Instruction.CallTemplate value) {
                calls.add(value.name());
            } else if (node instanceof final Instruction.ApplyTemplates apply) {
                applies.add(apply.directive());
            }
        });
    }
}
