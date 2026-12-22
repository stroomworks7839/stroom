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

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.CodeAttribute;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// The sizes the hot methods are kept to, read from their compiled classes (design 55 S2). Each
/// was measured once, and what it costs to cross is recorded where the method is: a comment
/// cannot fail, and this can. A failure here is not a bug but a question: run the row the
/// method is hot on with `PrintInlining` before raising the number, and say what it showed.
///
/// C2 inlines a hot call only into a method of at most [#FREQ_INLINE_SIZE] bytecodes, the JDK's
/// `FreqInlineSize`. Where a method's limit is its own measured size, it is the inlining of
/// what it calls that its size was found to govern, and any growth is to be looked at. A JDK
/// update may change javac's output and fail this; that is the test working.
class TestMethodSizes {

    // C2's FreqInlineSize on this platform: a hot method larger than this is not inlined
    private static final int FREQ_INLINE_SIZE = 325;

    /// `regexMatch` inlines into `match`, which a 3d form of 261 bytecodes lost, and the match
    /// with it: `win_sec` 6% to 10% down (design 54 B2).
    @Test
    void theRegexMatchStaysSmallEnoughToInlineIntoTheMatch() throws IOException {
        assertThat(size(Matching.class, "regexMatch")).isLessThanOrEqualTo(177);
    }

    /// `match` is compiled on its own, `regexMatch` inlined into it, and growing it stopped that
    /// once: recording a flag per arm split the two, and `ausearch_dispatch` did 3% to 4% more
    /// instructions an operation (design 54 B2). It is at today's size, measured 2026-12-21.
    @Test
    void theMatchGrowsNoFurther() throws IOException {
        assertThat(size(Matching.class, "match")).isLessThanOrEqualTo(342);
    }

    /// The match sequence's loop inlines into the match where it is hot (design 38 §8).
    @Test
    void thePartsLoopStaysUnderTheHotMethodSize() throws IOException {
        assertThat(size(Matching.class, "partsMatch")).isLessThanOrEqualTo(FREQ_INLINE_SIZE);
    }

    /// Binding the captures is kept out of the level's match loop on purpose: inlined, it
    /// crowded the regex match out of that compilation, `regex_lines` 20% down (2026-09-15).
    @Test
    void bindingTheCapturesStaysAboveTheHotMethodSize() throws IOException {
        assertThat(size(Winner.class, "bindCaptures")).isGreaterThan(FREQ_INLINE_SIZE);
    }

    /// The interpreter's loop is a caller, not a callee: what matters is that its hot arms inline
    /// into it, which the cold ones behind one call leave room for (design 37 7d). It is at
    /// today's size, measured 2026-12-21.
    @Test
    void theInterpretersLoopGrowsNoFurther() throws IOException {
        assertThat(size(Body.class, "body")).isLessThanOrEqualTo(432);
    }

    /// `apply` was under the hot-method size when its handed content went out of line (289
    /// bytecodes, design 50's encoding review), and crossed it in design 51 (328; 335 today): it
    /// no longer inlines into the loop. Taking it back under is design 55 S12's; until then it grows no
    /// further.
    @Test
    void theApplyGrowsNoFurther() throws IOException {
        assertThat(size(Body.class, "apply")).isLessThanOrEqualTo(335);
    }

    /// A lax pass's search, and the match it builds, inline into the pass where they are hot: they
    /// ended at bytecode 281 and 308 in `Level`, and at 303 and 310 once moved into [LaxLevel]
    /// (design 55 S11), close to the hot-method size.
    @Test
    void theLaxSearchStaysUnderTheHotMethodSize() throws IOException {
        assertThat(size(LaxLevel.class, "search")).isLessThanOrEqualTo(FREQ_INLINE_SIZE);
        assertThat(size(LaxLevel.class, "searchingMatch")).isLessThanOrEqualTo(FREQ_INLINE_SIZE);
    }

    // The bytecode length of the one method of that name the class declares
    private static int size(final Class<?> type, final String method) throws IOException {
        final byte[] bytes;
        try (final InputStream in = type.getResourceAsStream(type.getSimpleName() + ".class")) {
            assertThat(in).as(type.getName() + "'s class file").isNotNull();
            bytes = in.readAllBytes();
        }
        final ClassModel model = ClassFile.of().parse(bytes);
        final List<MethodModel> named = model.methods().stream()
                .filter(each -> each.methodName().equalsString(method))
                .toList();
        assertThat(named).as(type.getSimpleName() + " declares one " + method).hasSize(1);
        return named.get(0).findAttribute(Attributes.code())
                .map(CodeAttribute::codeLength)
                .orElseThrow();
    }
}
