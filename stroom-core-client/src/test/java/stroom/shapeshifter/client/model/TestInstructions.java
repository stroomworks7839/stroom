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


package stroom.shapeshifter.client.model;

import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.OutputNode.Call;
import stroom.shapeshifter.config.OutputNode.Text;
import stroom.shapeshifter.config.OutputNode.Trim;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.shared.ShapeshifterFormats;
import stroom.shapeshifter.shared.ShapeshifterFunctions;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/// What a `conditions`' `let` may hold (design 51 §6.4, step 5b): the transforms, each binding a name,
/// and no call to an impure function or to a format.
class TestInstructions {

    private static final ShapeshifterFunctions FUNCTIONS = new ShapeshifterFunctions(List.of(
            new ShapeshifterFunctions.Function("add-meta", true),
            new ShapeshifterFunctions.Function("hash", false)));

    private static final ShapeshifterFormats FORMATS = new ShapeshifterFormats(List.of(
            new ShapeshifterFormats.Format("json", true, false, List.of())));

    /// The kinds a let offers are the transforms, every one and nothing else: what binds a name
    /// without writing.
    @Test
    void theLetsKindsAreTheTransforms() {
        final List<String> transforms = new ArrayList<>();
        for (final Class<?> kind : OutputNode.Transform.class.getPermittedSubclasses()) {
            transforms.add(kebab(kind.getSimpleName()));
        }
        assertThat(Instructions.LET_KINDS).containsExactlyInAnyOrderElementsOf(transforms);
        // A writing instruction is not offered
        assertThat(Instructions.LET_KINDS).doesNotContain("text", "value-of", "variable", "append", "put",
                "apply-templates", "call-template", "emit-error", "if");
    }

    /// A let holds a transform binding a name, a call to a pure function among them.
    @Test
    void aTransformBindingANameIsLet() {
        assertThat(Instructions.refusedInLet(new Trim(List.of(RefExpression.group(1)), "t"), FUNCTIONS, FORMATS))
                .isNull();
        assertThat(Instructions.refusedInLet(new Call("hash", List.of(RefExpression.group(1)), "h"), FUNCTIONS,
                FORMATS)).isNull();
        // A function the editor has not been told of is the compiler's to judge
        assertThat(Instructions.refusedInLet(new Call("unknown", List.of(), "u"), FUNCTIONS, FORMATS)).isNull();
        // A name that is a function is the function's, as the compiler reads it, though a format
        // has it too
        assertThat(Instructions.refusedInLet(new Call("hash", List.of(), "h"), FUNCTIONS,
                new ShapeshifterFormats(List.of(new ShapeshifterFormats.Format("hash", true, false, List.of())))))
                .isNull();
    }

    /// What writes, what binds no name, an impure function and a format are each refused, saying why.
    @Test
    void whatALetMayNotHoldIsRefusedSayingWhy() {
        assertThat(Instructions.refusedInLet(new Text("x"), FUNCTIONS, FORMATS))
                .startsWith("The conditions' let may not hold text, which is no function:");
        assertThat(Instructions.refusedInLet(new Trim(List.of(RefExpression.group(1)), null), FUNCTIONS, FORMATS))
                .startsWith("The conditions' let may not hold trim, which binds no name, and so writes:");
        assertThat(Instructions.refusedInLet(new Call("add-meta", List.of(), "m"), FUNCTIONS, FORMATS))
                .startsWith("The conditions' let may not hold call, calling 'add-meta', which is impure:");
        assertThat(Instructions.refusedInLet(new Call("json", List.of(), "events"), FUNCTIONS, FORMATS))
                .startsWith("The conditions' let may not hold call, a reader, whose events only an apply-templates"
                            + " dispatches:");
    }

    // A kind's class name as the configuration spells it: lower case, a hyphen before each word
    // after the first
    private static String kebab(final String name) {
        return name.replaceAll("([a-z])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
    }
}
