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

import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.engine.graph.CompiledRef;
import stroom.shapeshifter.engine.graph.Names;
import stroom.shapeshifter.engine.graph.VarName;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// What a reference asks of a stream, where no configuration can yet reach it: a stream over a
/// source the run did not hand it, as design 50's phase 5 will.
class TestCompiledRefs {

    private static final VarName PAYLOAD = new VarName("payload", 0);

    @Test
    void aStreamWhoseSourceFailsIsRefusedAsTheStreamsNotTheInputs() {
        // The review of 0b: the source's failure came out as the run's input failing
        final VarRegistry vars = new VarRegistry(new Names(Map.of(PAYLOAD.name(), PAYLOAD),
                Map.of(PAYLOAD.name(), Declaration.Type.BYTES)));
        vars.set(PAYLOAD, TypedValue.Stream.over(StreamSource.forward(new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("The source went away");
            }
        })));
        final CompiledRef bytes = new CompiledRef.Accessor(RefExpression.RefPart.Accessor.Kind.BYTES,
                new CompiledRef.RemoteVar(PAYLOAD, null), null, null, null, null, 10, true, null);

        assertThatThrownBy(() -> CompiledRefs.resolveValue(bytes, null, 1, vars))
                .isInstanceOf(StreamRefused.class)
                .hasMessage("The source went away");
    }
}
