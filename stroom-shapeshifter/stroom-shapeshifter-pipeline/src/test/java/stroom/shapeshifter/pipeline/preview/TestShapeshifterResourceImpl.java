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

package stroom.shapeshifter.pipeline.preview;

import stroom.docref.DocRef;
import stroom.docstore.api.DocumentResourceHelper;
import stroom.shapeshifter.pipeline.doc.ShapeshifterStore;
import stroom.shapeshifter.shared.ShapeshifterDoc;
import stroom.shapeshifter.shared.ShapeshifterPatternRequest;
import stroom.shapeshifter.shared.ShapeshifterPreviewRequest;
import stroom.shapeshifter.shared.ShapeshifterText;
import stroom.shapeshifter.shared.ShapeshifterTrace;
import stroom.shapeshifter.shared.ShapeshifterValidation;
import stroom.util.shared.EntityServiceException;
import stroom.util.shared.ResourceKey;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The resource reads, writes and makes the document through the store, and passes the editor's
/// questions to the editor service unchanged.
class TestShapeshifterResourceImpl {

    private final ShapeshifterStore store = Mockito.mock(ShapeshifterStore.class);
    private final DocumentResourceHelper helper = Mockito.mock(DocumentResourceHelper.class);
    private final ShapeshifterEditorService editor = Mockito.mock(ShapeshifterEditorService.class);
    private final ShapeshifterResourceImpl resource = new ShapeshifterResourceImpl(() -> store, () -> helper,
            () -> editor);

    /// A document is written only under its own uuid.
    @Test
    void anUpdateUnderAnotherUuidIsRefusedAndWritesNothing() {
        final ShapeshifterDoc other = ShapeshifterDoc.builder().uuid("u-2").name("doc").build();

        assertThatThrownBy(() -> resource.update("u-1", other))
                .isInstanceOf(EntityServiceException.class)
                .hasMessageContaining("must match");
        Mockito.verifyNoInteractions(helper);
    }

    @Test
    void anUpdateUnderItsOwnUuidIsWrittenThroughTheStore() {
        final ShapeshifterDoc doc = ShapeshifterDoc.builder().uuid("u-1").name("doc").build();
        Mockito.when(helper.update(store, doc)).thenReturn(doc);

        assertThat(resource.update("u-1", doc)).isSameAs(doc);
    }

    @Test
    void aDocumentIsFetchedAndMadeThroughTheStore() {
        final ShapeshifterDoc doc = ShapeshifterDoc.builder().uuid("u-1").name("doc").build();
        final DocRef made = ShapeshifterDoc.getDocRef("u-1");
        Mockito.when(helper.read(store, ShapeshifterDoc.getDocRef("u-1"))).thenReturn(doc);
        Mockito.when(store.createDocument("doc")).thenReturn(made);
        Mockito.when(store.readDocument(made)).thenReturn(doc);

        assertThat(resource.fetch("u-1")).isSameAs(doc);
        assertThat(resource.create("doc")).isSameAs(doc);
    }

    /// The editor's questions go to the editor service as asked, and its answers come back as
    /// given.
    @Test
    void theEditorsQuestionsArePassedToTheEditorService() {
        final ShapeshifterValidation validation = Mockito.mock(ShapeshifterValidation.class);
        final ShapeshifterTrace trace = Mockito.mock(ShapeshifterTrace.class);
        final ShapeshifterText text = new ShapeshifterText("printed");
        final ShapeshifterPatternRequest pattern = new ShapeshifterPatternRequest("a+", false, false);
        final ShapeshifterPreviewRequest preview = new ShapeshifterPreviewRequest("{}", "input");
        final ResourceKey sample = new ResourceKey("k-1", "sample.txt");
        Mockito.when(editor.validate("{}")).thenReturn(validation);
        Mockito.when(editor.preview(preview)).thenReturn(trace);
        Mockito.when(editor.print(pattern)).thenReturn(text);
        Mockito.when(editor.encodings()).thenReturn(List.of("utf-8"));

        assertThat(resource.validate("{}")).isSameAs(validation);
        assertThat(resource.preview(preview)).isSameAs(trace);
        assertThat(resource.print(pattern)).isSameAs(text);
        assertThat(resource.encodings()).containsExactly("utf-8");
        resource.forgetSample(sample);

        Mockito.verify(editor).forgetSample(sample);
        Mockito.verifyNoInteractions(store, helper);
    }
}
