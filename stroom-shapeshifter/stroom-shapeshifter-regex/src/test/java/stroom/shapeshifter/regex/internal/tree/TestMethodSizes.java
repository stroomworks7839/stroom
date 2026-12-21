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

package stroom.shapeshifter.regex.internal.tree;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.CodeAttribute;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// The sizes the tree's search is kept to, read from its compiled class (design 55 S2). A
/// failure is a question, not a bug: run the tree rows with `PrintInlining` before raising a
/// number, and say what it showed. A JDK update may change javac's output and fail this.
class TestMethodSizes {

    // C2's FreqInlineSize on this platform: a hot method larger than this is not inlined
    private static final int FREQ_INLINE_SIZE = 325;

    /// The tree's search inlines into `ByteMatcher.runLinear`; at 330 bytecodes it stopped, and
    /// every tree search was 6% to 11% slower (design 06 §1). Its start test was split out to
    /// keep both under the size, and inlines back.
    @Test
    void theTreesSearchAndItsStartTestStayUnderTheHotMethodSize() throws IOException {
        assertThat(size("search")).isLessThanOrEqualTo(FREQ_INLINE_SIZE);
        assertThat(size("cannotStartAt")).isLessThanOrEqualTo(FREQ_INLINE_SIZE);
    }

    // The bytecode length of the one method of that name the tree's machine declares
    private static int size(final String method) throws IOException {
        final byte[] bytes;
        try (final InputStream in = NodeTree.Machine.class.getResourceAsStream("NodeTree$Machine.class")) {
            assertThat(in).as("the machine's class file").isNotNull();
            bytes = in.readAllBytes();
        }
        final List<MethodModel> named = ClassFile.of().parse(bytes).methods().stream()
                .filter(each -> each.methodName().equalsString(method))
                .toList();
        assertThat(named).as("the machine declares one " + method).hasSize(1);
        return named.get(0).findAttribute(Attributes.code())
                .map(CodeAttribute::codeLength)
                .orElseThrow();
    }
}
