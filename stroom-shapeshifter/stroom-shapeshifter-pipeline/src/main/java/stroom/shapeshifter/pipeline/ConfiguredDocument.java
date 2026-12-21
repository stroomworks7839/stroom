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
import stroom.docstore.api.DocFinder;
import stroom.pipeline.LocationFactoryProxy;
import stroom.pipeline.cache.PoolItem;
import stroom.pipeline.cache.StoredParserFactory;
import stroom.pipeline.errorhandler.ErrorReceiverIdDecorator;
import stroom.pipeline.errorhandler.ErrorReceiverProxy;
import stroom.pipeline.errorhandler.ProcessException;
import stroom.pipeline.errorhandler.StoredErrorReceiver;
import stroom.pipeline.filter.PipelineDocFinder;
import stroom.pipeline.filter.XMLFilter;
import stroom.pipeline.shared.data.PipelineReference;
import stroom.pipeline.state.FeedHolder;
import stroom.pipeline.state.PipelineHolder;
import stroom.pipeline.xml.converter.ParserFactory;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.pipeline.doc.ShapeshifterStore;
import stroom.shapeshifter.pipeline.function.PipelineState;
import stroom.shapeshifter.pipeline.run.ShapeshifterParserFactoryPool;
import stroom.shapeshifter.pipeline.run.ShapeshifterServices;
import stroom.shapeshifter.shared.ShapeshifterDoc;
import stroom.util.io.PathCreator;
import stroom.util.shared.ElementId;
import stroom.util.shared.Severity;

import jakarta.inject.Provider;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/// The Shapeshifter document a pipeline element runs, and what the element's properties say about
/// it, shared by the parser and the filter: which document, or the name pattern that finds one;
/// the reference pipelines its lookups read; stepping's edit of it; and its compiled factory,
/// borrowed from the pool per stream and given back when the stream ends. Each element keeps its
/// own `@PipelineProperty` setters, which delegate here, because the pipeline finds them on the
/// element.
///
/// The document is loaded fresh per stream, so a cached pipeline never holds a stale configuration,
/// and stepping's code injection bypasses the pool (design 21 phase 1b).
final class ConfiguredDocument {

    private final ShapeshifterParserFactoryPool pool;
    private final ShapeshifterStore store;
    private final ShapeshifterServices services;
    private final PathCreator pathCreator;
    private final Provider<FeedHolder> feedHolder;
    private final Provider<PipelineHolder> pipelineHolder;
    private final PipelineDocFinder<ShapeshifterDoc> pipelineDocFinder;
    private final List<PipelineReference> pipelineReferences = new ArrayList<>();
    private final PipelineState state = new PipelineState();

    private DocRef shapeshifterRef;
    private String namePattern;
    private boolean suppressDocumentNotFoundWarnings;
    private String injectedCode;
    private boolean usePool = true;
    private PoolItem<StoredParserFactory> poolItem;

    /// The document of one element.
    ///
    /// @param pool           the compiled factories, keyed on the document
    /// @param store          where documents are read from
    /// @param services       what the document's functions may reach
    /// @param pathCreator    the paths the element's functions may name
    /// @param feedHolder     the feed being processed, which a name pattern may name
    /// @param pipelineHolder the pipeline being run, which a name pattern may name
    /// @param docFinder      what finds a document by its name pattern
    ConfiguredDocument(final ShapeshifterParserFactoryPool pool,
                       final ShapeshifterStore store,
                       final ShapeshifterServices services,
                       final PathCreator pathCreator,
                       final Provider<FeedHolder> feedHolder,
                       final Provider<PipelineHolder> pipelineHolder,
                       final DocFinder docFinder) {
        this.pool = pool;
        this.store = store;
        this.services = services;
        this.pathCreator = pathCreator;
        this.feedHolder = feedHolder;
        this.pipelineHolder = pipelineHolder;
        this.pipelineDocFinder = new PipelineDocFinder<>(ShapeshifterDoc.TYPE, pathCreator, docFinder);
    }

    /// The document to run, as the element's property names it.
    ///
    /// @param shapeshifterRef the document, or null where a name pattern finds it
    void setShapeshifter(final DocRef shapeshifterRef) {
        this.shapeshifterRef = shapeshifterRef;
    }

    /// One more place the document's lookups may read reference data from.
    ///
    /// @param pipelineReference the place
    void addPipelineReference(final PipelineReference pipelineReference) {
        pipelineReferences.add(pipelineReference);
    }

    /// A name pattern that finds the document per feed and pipeline.
    ///
    /// @param namePattern the pattern, or null
    void setNamePattern(final String namePattern) {
        this.namePattern = namePattern;
    }

    /// Whether a name pattern that finds no document says nothing.
    ///
    /// @param suppressDocumentNotFoundWarnings true to say nothing
    void setSuppressDocumentNotFoundWarnings(final boolean suppressDocumentNotFoundWarnings) {
        this.suppressDocumentNotFoundWarnings = suppressDocumentNotFoundWarnings;
    }

    /// Stepping's edit of the document, which is run in its place and kept out of the pool.
    ///
    /// @param injectedCode the edited configuration
    void setInjectedCode(final String injectedCode) {
        this.injectedCode = injectedCode;
    }

    /// The document the properties name for a feed and pipeline.
    ///
    /// @param feedName      the feed's name, or null
    /// @param pipelineName  the pipeline's name, or null
    /// @param errorConsumer where a document not found is said
    /// @return the document, or null where none is found
    DocRef findDoc(final String feedName, final String pipelineName, final Consumer<String> errorConsumer) {
        return pipelineDocFinder.findDoc(
                shapeshifterRef, namePattern, feedName, pipelineName, errorConsumer, suppressDocumentNotFoundWarnings);
    }

    /// The document's compiled factory, borrowed from the pool, or stepping's edit compiled outside
    /// it. Give it back with [#giveBack()] when the stream ends.
    ///
    /// @param elementId the element, which its errors name
    /// @param errors    where a document not found, and a configuration that did not compile, is said
    /// @param target    what the element hands its output to, which a text configuration must suit
    /// @return the factory
    /// @throws ProcessException where no document is found, or it did not compile
    ParserFactory borrow(final ElementId elementId, final ErrorReceiverProxy errors, final XMLFilter target) {
        ShapeshifterDoc doc = loadDoc(elementId, errors);
        if (injectedCode != null) {
            // Stepping has edited the configuration; run the edit, and keep it out of the pool.
            doc = doc.copy().data(injectedCode).build();
            usePool = false;
        }
        poolItem = pool.borrowObject(doc, usePool);
        final StoredParserFactory stored = poolItem.getValue();
        final StoredErrorReceiver storedErrorReceiver = stored.getErrorReceiver();
        final ParserFactory factory = stored.getParserFactory();
        if (storedErrorReceiver.getTotalErrors() == 0 && factory != null) {
            TextTargets.check(elementId, factory, target);
            return factory;
        }
        storedErrorReceiver.replay(new ErrorReceiverIdDecorator(elementId, errors));
        throw ProcessException.create("Unable to create parser");
    }

    /// Give the borrowed factory back to the pool, where one was borrowed.
    void giveBack() {
        if (poolItem != null) {
            pool.returnObject(poolItem, usePool);
            poolItem = null;
        }
    }

    /// What the document's functions may reach in this element: its holders, the reference
    /// pipelines its properties name, and its state across documents (design 26).
    ///
    /// @param errors          the element's errors
    /// @param locationFactory the element's locations, or null where it has none of its own
    /// @return the services
    Services servicesFor(final ErrorReceiverProxy errors, final LocationFactoryProxy locationFactory) {
        return services.forElement(errors, locationFactory, pathCreator, pipelineReferences, state);
    }

    private ShapeshifterDoc loadDoc(final ElementId elementId, final ErrorReceiverProxy errors) {
        final DocRef docRef = findDoc(
                feedName(),
                pipelineName(),
                message -> errors.log(Severity.WARNING, null, elementId, message, null));
        if (docRef == null) {
            throw ProcessException.create(
                    "No Shapeshifter configuration is configured or can be found to match the provided name pattern");
        }
        final ShapeshifterDoc doc = store.readDocument(docRef);
        if (doc == null) {
            throw ProcessException.create(
                    "Shapeshifter configuration \"" + docRef.getName() + "\" appears to have been deleted");
        }
        return doc;
    }

    private String feedName() {
        final FeedHolder holder = feedHolder == null ? null : feedHolder.get();
        return holder == null ? null : holder.getFeedName();
    }

    private String pipelineName() {
        final PipelineHolder holder = pipelineHolder == null ? null : pipelineHolder.get();
        final DocRef pipeline = holder == null ? null : holder.getPipeline();
        return pipeline == null ? null : pipeline.getName();
    }
}
