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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.Condition;
import stroom.shapeshifter.config.Conditions;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.Instruction;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.match.MatchResult;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/// The condition evaluator over a reference that resolves to nothing: absent never compares
/// (design 17 §8). Moved from the comparison spine's tests when the evaluator became the run's
/// own (design 55 S10).
class TestConditionEvaluator {

    private static Condition readTest(final String conditionJson) {
        final Project project = ProjectReader.read("""
                {"name": "t", "version": 4,
                 "templates": [{"id": "00000000-0000-0000-0000-000000000001", "name": "t",
                   "match": {"regex": {"pattern": "x"}}, "conditions": {"test": %s}, "body": []}]}
                """.formatted(conditionJson));
        return project.templates().getFirst().conditions().test();
    }

    // -----------------------------------------------------------------------------------
    // Absence. The old evaluator read an absent side as the empty string; the strict rule says
    // absent never compares, and since the legacy aliases went there is only the strict rule.
    // -----------------------------------------------------------------------------------

    /// Evaluate a condition as a template's conditions' test, with no match and no variables so that
    /// every reference is absent.
    ///
    /// It compiles a whole configuration to get there, rather than calling a compiler pass,
    /// because the passes are the compiler's business and only `Compiler` is its face
    /// (2026-09-10, when the compiled vocabulary moved to `graph` and the passes stopped
    /// being reachable from outside).
    ///
    /// The document template declares and writes the name these conditions read, because the
    /// compiler rightly refuses a configuration that reads a name nothing writes, and conditions may read an
    /// ancestor's variable but not their own template's captures, declarations or parameters.
    /// Neither binds it here: no run has written it and the registry is empty, so it still resolves
    /// to nothing, which is the absence every case here is about.
    private static boolean evaluate(final Condition condition) {
        final Template conditional = new Template(UUID.randomUUID().toString(), "conditional", "doc", false,
                List.of(), List.of(), new MatchExpression.Regex(".*", null, 0),
                new Conditions(List.of(), condition), new Template.MatchLimits(0, -1, null), List.of(),
                List.of(), null, false);
        final Template document = new Template(UUID.randomUUID().toString(), "document", null, false,
                List.of(), List.of(new Declaration("missing", Declaration.Type.SCALAR)),
                new MatchExpression.Source(), null, new Template.MatchLimits(0, -1, null), List.of(),
                List.of(new Instruction.Variable("missing", List.of())), null, false);
        final Project project = new Project("t", 5, Project.SourceConfig.defaults(),
                List.of(conditional, document), null);
        final CompiledProject compiled = Shapeshifter.compile(project);
        return ConditionEvaluator.evaluate(
                compiled.templates()[0].conditions().test(),
                MatchResult.empty(), 1,
                new VarRegistry(compiled.names()));
    }

    private static final String MISSING_REF =
            "{\"parts\": [{\"capture\": {\"var-id\": \"missing\", \"group\": 0}}]}";

    @Test
    void theNewSpellingsKeepTheStrictRuleOnAbsence() {
        final Condition condition = readTest(
                "{\"ne\": {\"left\": {\"ref\": " + MISSING_REF + "}, \"right\": {\"value\": \"x\"}}}");
        assertThat(evaluate(condition)).isFalse();
    }
}
