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

package stroom.shapeshifter.pipeline.preview;

import stroom.docref.DocRef;
import stroom.docstore.api.DocumentResourceHelper;
import stroom.event.logging.rs.api.AutoLogged;
import stroom.event.logging.rs.api.AutoLogged.OperationType;
import stroom.pipeline.PipelineEventLog;
import stroom.pipeline.shared.SourceLocation;
import stroom.shapeshifter.pipeline.doc.ShapeshifterStore;
import stroom.shapeshifter.shared.ShapeshifterDoc;
import stroom.shapeshifter.shared.ShapeshifterFormats;
import stroom.shapeshifter.shared.ShapeshifterFunctions;
import stroom.shapeshifter.shared.ShapeshifterLibrary;
import stroom.shapeshifter.shared.ShapeshifterPatternInfo;
import stroom.shapeshifter.shared.ShapeshifterPatternRequest;
import stroom.shapeshifter.shared.ShapeshifterPreviewRequest;
import stroom.shapeshifter.shared.ShapeshifterResource;
import stroom.shapeshifter.shared.ShapeshifterText;
import stroom.shapeshifter.shared.ShapeshifterTrace;
import stroom.shapeshifter.shared.ShapeshifterValidation;
import stroom.util.shared.EntityServiceException;
import stroom.util.shared.ResourceKey;

import jakarta.inject.Inject;
import jakarta.inject.Provider;

import java.util.List;

/// The Shapeshifter document's REST resource: the document read, written and made through the
/// document store, and the editor's questions answered by the [ShapeshifterEditorService]. The
/// questions are unlogged, as none of them touches a document, with one exception: a preview over
/// a stored record reads stream data, and is audited as stepping is (design 59 Q6).
@AutoLogged
public class ShapeshifterResourceImpl implements ShapeshifterResource {

    private final Provider<ShapeshifterStore> storeProvider;
    private final Provider<DocumentResourceHelper> documentResourceHelperProvider;
    private final Provider<ShapeshifterEditorService> editorProvider;
    private final Provider<PipelineEventLog> eventLogProvider;

    @Inject
    ShapeshifterResourceImpl(final Provider<ShapeshifterStore> storeProvider,
                             final Provider<DocumentResourceHelper> documentResourceHelperProvider,
                             final Provider<ShapeshifterEditorService> editorProvider,
                             final Provider<PipelineEventLog> eventLogProvider) {
        this.storeProvider = storeProvider;
        this.documentResourceHelperProvider = documentResourceHelperProvider;
        this.editorProvider = editorProvider;
        this.eventLogProvider = eventLogProvider;
    }

    @Override
    public ShapeshifterDoc fetch(final String uuid) {
        return documentResourceHelperProvider.get().read(storeProvider.get(), ShapeshifterDoc.getDocRef(uuid));
    }

    @Override
    public ShapeshifterDoc update(final String uuid, final ShapeshifterDoc doc) {
        if (doc.getUuid() == null || !doc.getUuid().equals(uuid)) {
            throw new EntityServiceException("The document UUID must match the update UUID");
        }
        return documentResourceHelperProvider.get().update(storeProvider.get(), doc);
    }

    @Override
    public ShapeshifterDoc create(final String name) {
        final ShapeshifterStore store = storeProvider.get();
        final DocRef docRef = store.createDocument(name);
        return store.readDocument(docRef);
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public ShapeshifterValidation validate(final String projectText) {
        return editorProvider.get().validate(projectText);
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public ShapeshifterPatternInfo patternInfo(final ShapeshifterPatternRequest request) {
        return editorProvider.get().patternInfo(request);
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public ShapeshifterText explode(final ShapeshifterPatternRequest request) {
        return editorProvider.get().explode(request);
    }

    @AutoLogged(OperationType.MANUALLY_LOGGED)
    @Override
    public ShapeshifterTrace preview(final ShapeshifterPreviewRequest request) {
        // Text the caller sent, or a file they chose, is theirs already: only a stored record is
        // read on their behalf, and that is the act stepping audits, so it is audited alike
        final SourceLocation record = request.getSample() == null && request.getSampleFile() == null
                ? request.getSourceLocation()
                : null;
        final ShapeshifterTrace trace;
        try {
            trace = editorProvider.get().preview(request);
        } catch (final RuntimeException e) {
            audit(record, e);
            throw e;
        }
        audit(record, trace.isSampleRead()
                ? null
                : new IllegalStateException(trace.getMessages().isEmpty()
                        ? "The sample could not be read"
                        : trace.getMessages().get(0).getText()));
        return trace;
    }

    // A stored record's reading, as stepping says it: the stream by its event id, its child type,
    // and how it went
    private void audit(final SourceLocation record, final Throwable failure) {
        if (record != null) {
            eventLogProvider.get().stepStream(record.getIdentifierString(), null, record.getChildType(), null,
                    failure);
        }
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public void forgetSample(final ResourceKey sampleFile) {
        editorProvider.get().forgetSample(sampleFile);
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public ShapeshifterLibrary library() {
        return editorProvider.get().library();
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public List<String> encodings() {
        return editorProvider.get().encodings();
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public ShapeshifterFormats formats() {
        return editorProvider.get().formats();
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public ShapeshifterFunctions functions() {
        return editorProvider.get().functions();
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public ShapeshifterText print(final ShapeshifterPatternRequest request) {
        return editorProvider.get().print(request);
    }
}
