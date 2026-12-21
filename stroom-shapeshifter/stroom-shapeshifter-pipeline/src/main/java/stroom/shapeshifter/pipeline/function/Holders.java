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

package stroom.shapeshifter.pipeline.function;

import stroom.data.store.api.AttributeMapFactory;
import stroom.data.store.api.DataService;
import stroom.data.store.api.Store;
import stroom.dictionary.api.WordListProvider;
import stroom.docref.DocRef;
import stroom.feed.api.FeedProperties;
import stroom.meta.shared.Meta;
import stroom.pipeline.refdata.ReferenceData;
import stroom.pipeline.shared.data.PipelineReference;
import stroom.pipeline.state.CurrentUserHolder;
import stroom.pipeline.state.FeedHolder;
import stroom.pipeline.state.MetaDataHolder;
import stroom.pipeline.state.MetaHolder;
import stroom.pipeline.state.PipelineHolder;
import stroom.pipeline.state.SearchIdHolder;
import stroom.security.api.UserIdentity;
import stroom.shapeshifter.engine.function.FunctionContext;
import stroom.util.jersey.HttpClientProviderCache;

import java.util.List;

/// What a function reaches of the pipeline through its context, each by its own type and absent
/// where a build has none: the holders, and the services. A value a function reads of a holder
/// alone is read here, so that a function says what it needs rather than how it is found.
final class Holders {

    private Holders() {
    }

    /// The stream being processed, or null outside a pipeline or before one is set.
    ///
    /// @param context the function's context
    /// @return the stream, or null
    static Meta meta(final FunctionContext context) {
        final MetaHolder holder = metaHolder(context);
        return holder == null ? null : holder.getMeta();
    }

    /// The name of the feed being processed, or null where there is none.
    ///
    /// @param context the function's context
    /// @return the name, or null
    static String feedName(final FunctionContext context) {
        final FeedHolder holder = feedHolder(context);
        return holder == null ? null : holder.getFeedName();
    }

    /// The name of the pipeline being run, or null where there is none.
    ///
    /// @param context the function's context
    /// @return the name, or null
    static String pipelineName(final FunctionContext context) {
        final PipelineHolder holder = context.service(PipelineHolder.class);
        final DocRef pipeline = holder == null ? null : holder.getPipeline();
        return pipeline == null ? null : pipeline.getName();
    }

    /// The user the pipeline runs as, or null where there is none.
    ///
    /// @param context the function's context
    /// @return the user, or null
    static UserIdentity currentUser(final FunctionContext context) {
        final CurrentUserHolder holder = context.service(CurrentUserHolder.class);
        return holder == null ? null : holder.getCurrentUser();
    }

    /// The search the pipeline runs for, or null where there is none.
    ///
    /// @param context the function's context
    /// @return the search's id, or null
    static String searchId(final FunctionContext context) {
        final SearchIdHolder holder = context.service(SearchIdHolder.class);
        return holder == null ? null : holder.getSearchId();
    }

    /// The reference pipelines the element's properties name, none where it names none.
    ///
    /// @param context the function's context
    /// @return the pipelines
    static List<PipelineReference> pipelineReferences(final FunctionContext context) {
        final ElementServices.PipelineReferences references =
                context.service(ElementServices.PipelineReferences.class);
        return references == null ? List.of() : references.references();
    }

    /// The stream being processed and its part, where there is a pipeline, or null where the run has none.
    ///
    /// @param context the function's context
    /// @return it, or null
    static MetaHolder metaHolder(final FunctionContext context) {
        return context.service(MetaHolder.class);
    }

    /// The stream's meta data, which a run may read and add to, or null where the run has none.
    ///
    /// @param context the function's context
    /// @return it, or null
    static MetaDataHolder metaData(final FunctionContext context) {
        return context.service(MetaDataHolder.class);
    }

    /// The feed being processed, or null where the run has none.
    ///
    /// @param context the function's context
    /// @return it, or null
    static FeedHolder feedHolder(final FunctionContext context) {
        return context.service(FeedHolder.class);
    }

    /// What Stroom holds of each feed, or null where the run has none.
    ///
    /// @param context the function's context
    /// @return it, or null
    static FeedProperties feedProperties(final FunctionContext context) {
        return context.service(FeedProperties.class);
    }

    /// The reference data the lookups read, or null where the run has none.
    ///
    /// @param context the function's context
    /// @return it, or null
    static ReferenceData referenceData(final FunctionContext context) {
        return context.service(ReferenceData.class);
    }

    /// The dictionaries, or null where the run has none.
    ///
    /// @param context the function's context
    /// @return it, or null
    static WordListProvider wordLists(final FunctionContext context) {
        return context.service(WordListProvider.class);
    }

    /// The HTTP clients the network functions call through, or null where the run has none.
    ///
    /// @param context the function's context
    /// @return it, or null
    static HttpClientProviderCache httpClients(final FunctionContext context) {
        return context.service(HttpClientProviderCache.class);
    }

    /// The data store's meta and parts, or null where the run has none.
    ///
    /// @param context the function's context
    /// @return it, or null
    static DataService dataService(final FunctionContext context) {
        return context.service(DataService.class);
    }

    /// The data store's streams, opened by id, or null where the run has none.
    ///
    /// @param context the function's context
    /// @return it, or null
    static Store store(final FunctionContext context) {
        return context.service(Store.class);
    }

    /// The meta attribute maps of streams by id, or null where the run has none.
    ///
    /// @param context the function's context
    /// @return it, or null
    static AttributeMapFactory attributeMaps(final FunctionContext context) {
        return context.service(AttributeMapFactory.class);
    }

    /// Where an offset of this run's input is, or null where the run has none.
    ///
    /// @param context the function's context
    /// @return it, or null
    static RunLocations runLocations(final FunctionContext context) {
        return context.service(RunLocations.class);
    }

    /// The element's state across the documents of a stream, or null where the run has none.
    ///
    /// @param context the function's context
    /// @return it, or null
    static PipelineState pipelineState(final FunctionContext context) {
        return context.service(PipelineState.class);
    }
}
