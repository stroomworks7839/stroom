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

package stroom.shapeshifter.engine.output;

import stroom.shapeshifter.engine.OutputSink;
import stroom.shapeshifter.engine.text.Encoding;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ByteSinkTest {

    /// A byte sink carries no structure: an element, a comment and a processing instruction, the
    /// last two written only by a copy (design 52 §10.4), are each refused by name.
    @Test
    void structureCommentsAndProcessingInstructionsAreRefused() {
        final ByteSink sink = new ByteSink(new ByteArrayOutputStream(), Encoding.UTF_8);

        assertThatThrownBy(() -> sink.startElement("a"))
                .isInstanceOf(OutputSink.StructureException.class)
                .hasMessageContaining("does not carry structure");
        assertThatThrownBy(() -> sink.comment("c"))
                .isInstanceOf(OutputSink.StructureException.class)
                .hasMessageContaining("does not carry structure: comment");
        assertThatThrownBy(() -> sink.processingInstruction("p", "d"))
                .isInstanceOf(OutputSink.StructureException.class)
                .hasMessageContaining("does not carry structure: processingInstruction");
    }
}
