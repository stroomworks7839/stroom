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

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.OnNoMatch;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// What a `conditions`' `let` may hold (design 51 §6.4, step 5b): the transforms, each binding a name,
/// and no call to an impure function or to a format. And what a card says of a copy and of a
/// dispatch copying through (design 52 G1e).
class TestInstructions {

    private static final ShapeshifterFunctions FUNCTIONS = new ShapeshifterFunctions(List.of(
            new ShapeshifterFunctions.Function("add-meta", true),
            new ShapeshifterFunctions.Function("hash", false)));

    private static final ShapeshifterFormats FORMATS = new ShapeshifterFormats(List.of(
            new ShapeshifterFormats.Format("json", true, false, List.of())));

    /// A copy's card says what it copies, the record or a label, as it stood; it is offered among the
    /// output instructions, with a form of its own.
    @Test
    void aCopySaysWhatItCopiesAsItStood() {
        final OutputNode.Copy record = new OutputNode.Copy(RefExpression.group(0));
        final OutputNode.Copy label = new OutputNode.Copy(new RefExpression(List.of(
                RefExpression.RefPart.Capture.label("@id"))));

        assertThat(Instructions.describe(record)).isEqualTo("the record, as it stood");
        assertThat(Instructions.describe(label)).isEqualTo("@id, as it stood");
        assertThat(Instructions.category("copy")).isEqualTo(Instructions.Category.OUTPUT);
        assertThat(Instructions.FORM_KINDS).contains("copy");
        assertThat(Instructions.LET_KINDS).doesNotContain("copy");
    }

    /// A copy the compile will refuse is shown as what it selects, which its wire form keeps; one
    /// that selects nothing at all is shown too, rather than failing the card list.
    @Test
    void aCopyTheCompileRefusesSaysWhatItSelects() {
        assertThat(Instructions.describe(new OutputNode.Copy(RefExpression.group(1)))).isEqualTo("$1");
        assertThat(Instructions.describe(new OutputNode.Copy(new RefExpression(List.of()))))
                .isNotEqualTo("the record, as it stood");
    }

    /// A copy's field is read as the editor reads a reference anywhere: blank or `$0` the record,
    /// `$name` a label, `$$` a dollar a name begins with, and anything else a label as named. A group
    /// or reference other than these is refused, never copied as a label of its spelling.
    @Test
    void aCopysFieldIsReadAsAReferenceIsAndWrittenBackAsItWasRead() {
        for (final String record : List.of("", "  ", "$0")) {
            assertThat(Instructions.copyOf(record).copiedLabel()).as(record).isNull();
            assertThat(Instructions.copyOf(record).selectsTheRecordOrALabel()).isTrue();
        }
        assertThat(Instructions.copyOf("$id").copiedLabel()).isEqualTo("id");
        assertThat(Instructions.copyOf("@id").copiedLabel()).isEqualTo("@id");
        assertThat(Instructions.copyOf("#text").copiedLabel()).isEqualTo("#text");
        assertThat(Instructions.copyOf("$$schema").copiedLabel()).isEqualTo("$schema");
        for (final String refused : List.of("$1", "$", "${name}")) {
            assertThatThrownBy(() -> Instructions.copyOf(refused)).as(refused)
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("A copy takes the record, left blank, or a label of it");
        }
        // Each label's field, read again, is the same copy
        for (final String label : List.of("id", "@id", "#text", "$schema")) {
            final OutputNode.Copy copy = new OutputNode.Copy(new RefExpression(List.of(
                    RefExpression.RefPart.Capture.label(label))));
            assertThat(Instructions.copyOf(Instructions.copyField(copy))).as(label).isEqualTo(copy);
        }
        assertThat(Instructions.copyField(new OutputNode.Copy(RefExpression.group(0)))).isEmpty();
    }

    /// A dispatch's card says it copies through what no template takes, and says nothing where it
    /// skips it, as is the default.
    @Test
    void aDispatchSaysItCopiesThrough() {
        for (final OnNoMatch onNoMatch : OnNoMatch.values()) {
            final OutputNode.ApplyTemplates apply = new OutputNode.ApplyTemplates(new OutputNode.ApplyDirective(
                    RefExpression.group(0), "m", List.of(), OutputNode.ApplyDirective.DEFAULT_MAX_DEPTH, false, null,
                    onNoMatch));
            assertThat(Instructions.describe(apply)).isEqualTo(onNoMatch == OnNoMatch.COPY
                    ? "select $0 in mode m, copying through"
                    : "select $0 in mode m");
        }
    }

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
