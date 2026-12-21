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

package stroom.shapeshifter.pipeline;

import stroom.docref.DocRef;
import stroom.pipeline.cache.PoolItem;
import stroom.pipeline.cache.StoredParserFactory;
import stroom.pipeline.errorhandler.ErrorReceiverProxy;
import stroom.pipeline.errorhandler.ProcessException;
import stroom.pipeline.errorhandler.StoredErrorReceiver;
import stroom.shapeshifter.pipeline.doc.ShapeshifterStore;
import stroom.shapeshifter.pipeline.run.ShapeshifterParserFactoryPool;
import stroom.shapeshifter.shared.ShapeshifterDoc;
import stroom.util.shared.ElementId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The document an element runs: borrowed from the pool per stream and given back once, or
/// stepping's edit compiled outside it.
class TestConfiguredDocument {

    private static final ElementId ELEMENT = new ElementId("shapeshifter");

    private final ShapeshifterParserFactoryPool pool = Mockito.mock(ShapeshifterParserFactoryPool.class);
    private final ShapeshifterStore store = Mockito.mock(ShapeshifterStore.class);
    private final StoredErrorReceiver compileErrors = Mockito.mock(StoredErrorReceiver.class);
    private final PoolItem<StoredParserFactory> item = new PoolItem<>(null,
            new StoredParserFactory(null, compileErrors));
    private final ShapeshifterDoc doc = ShapeshifterDoc.builder().uuid("u-1").name("doc").data("{}").build();
    private final DocRef ref = ShapeshifterDoc.getDocRef("u-1");
    private ConfiguredDocument document;

    @BeforeEach
    void setUp() {
        Mockito.when(store.readDocument(ref)).thenReturn(doc);
        Mockito.when(pool.borrowObject(Mockito.any(), Mockito.anyBoolean())).thenReturn(item);
        // A configuration that did not compile, which every borrow here is refused for
        Mockito.when(compileErrors.getTotalErrors()).thenReturn(1L);
        document = new ConfiguredDocument(pool, store, null, null, null, null, null);
        document.setShapeshifter(ref);
    }

    /// A configuration that did not compile says why, as the compile recorded it, and is refused.
    @Test
    void aDocumentThatDidNotCompileReplaysItsErrorsAndIsRefused() {
        assertThatThrownBy(() -> document.borrow(ELEMENT, new ErrorReceiverProxy(), null))
                .isInstanceOf(ProcessException.class)
                .hasMessageContaining("Unable to create parser");

        Mockito.verify(compileErrors).replay(Mockito.any());
    }

    /// What was borrowed is given back once, however often the element ends.
    @Test
    void givingBackTwiceReturnsTheItemOnce() {
        borrowRefused();

        document.giveBack();
        document.giveBack();

        Mockito.verify(pool, Mockito.times(1)).returnObject(item, true);
    }

    /// A stream whose document has gone borrows nothing, and gives back nothing of the stream
    /// before it.
    @Test
    void aStreamWhoseDocumentIsGoneGivesBackNothingOfThePreviousStreams() {
        borrowRefused();
        document.giveBack();
        Mockito.when(store.readDocument(ref)).thenReturn(null);

        assertThatThrownBy(() -> document.borrow(ELEMENT, new ErrorReceiverProxy(), null))
                .isInstanceOf(ProcessException.class)
                .hasMessageContaining("appears to have been deleted");
        document.giveBack();

        Mockito.verify(pool, Mockito.times(1)).returnObject(item, true);
    }

    /// Stepping's edit is what is compiled, and it is kept out of the pool both ways.
    @Test
    void injectedCodeIsCompiledInTheDocumentsPlaceOutsideThePool() {
        document.setInjectedCode("{\"edited\": true}");

        borrowRefused();
        document.giveBack();

        final ArgumentCaptor<ShapeshifterDoc> borrowed = ArgumentCaptor.forClass(ShapeshifterDoc.class);
        Mockito.verify(pool).borrowObject(borrowed.capture(), Mockito.eq(false));
        assertThat(borrowed.getValue().getData()).isEqualTo("{\"edited\": true}");
        assertThat(borrowed.getValue().getUuid()).isEqualTo("u-1");
        Mockito.verify(pool).returnObject(item, false);
    }

    // Borrow, which the configuration's compile errors refuse after the item is taken
    private void borrowRefused() {
        assertThatThrownBy(() -> document.borrow(ELEMENT, new ErrorReceiverProxy(), null))
                .isInstanceOf(ProcessException.class);
    }
}
