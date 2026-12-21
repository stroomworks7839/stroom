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

package stroom.shapeshifter.pipeline.function;

import stroom.shapeshifter.engine.function.FunctionDefinition;

import java.util.ArrayList;
import java.util.List;

/// Stroom's XSLT functions as Shapeshifter functions, under Stroom's names (design 26 §5): the one
/// list of them, grouped by what a function needs. Fifty-seven of Stroom's fifty-eight;
/// `split-document` has no counterpart (design 26 ruling 6). The Guice module binds each of
/// [#all()]'s classes, and a registry built without Guice, a test's or a command line's, takes
/// the instances.
public final class StroomFunctions {

    private StroomFunctions() {
    }

    /// The functions that need nothing of the pipeline: the pure ones, and the clock.
    ///
    /// @return them, as instances
    public static List<FunctionDefinition> needingNothing() {
        return List.of(
                new CidrToNumericIpRangeFunction(),
                new CosineSimilarityFunction(),
                new CurrentTimeFunction(),
                new CurrentUnixTimeFunction(),
                new DecodeUrlFunction(),
                new EncodeUrlFunction(),
                new FormatDateFunction(),
                new FormatDateTimeFunction(),
                new FromUnixTimeFunction(),
                new HashFunction(),
                new HexToDecFunction(),
                new HexToOctFunction(),
                new HexToStringFunction(),
                new HostAddressFunction(),
                new HostNameFunction(),
                new IpInCidrFunction(),
                new JsonToXmlFunction(),
                new NumericIpFunction(),
                new ParseDateTimeFunction(),
                new ParseUriFunction(),
                new PointIsInsideXyPolygonFunction(),
                new RandomFunction(),
                new ToUnixTimeFunction());
    }

    /// The functions that need the pipeline's context: the feed, the stream and its meta, the
    /// record and line, the element's state.
    ///
    /// @return them, as instances
    public static List<FunctionDefinition> needingThePipeline() {
        return List.of(
                new AddMetaFunction(),
                new ClassificationFunction(),
                new ColFromFunction(),
                new ColToFunction(),
                new CurrentUserFunction(),
                new DictionaryFunction(),
                new FeedAttributeFunction(),
                new FeedNameFunction(),
                new GetFunction(),
                new LineFromFunction(),
                new LineToFunction(),
                new LinkFunction(),
                new LogFunction(),
                new ManifestForIdFunction(),
                new ManifestNoArgsFunction(),
                new MetaAttributeFunction(),
                new MetaFunction(),
                new MetaKeysFunction(),
                new MetaStreamForIdFunction(),
                new MetaStreamNoArgsFunction(),
                new ParentForIdFunction(),
                new ParentIdFunction(),
                new PartNoFunction(),
                new PipelineNameFunction(),
                new PutFunction(),
                new RecordNoFunction(),
                new SearchIdFunction(),
                new SourceFunction(),
                new SourceIdFunction(),
                new StreamIdNamedFunction());
    }

    /// The functions that need reference data or the network.
    ///
    /// @return them, as instances
    public static List<FunctionDefinition> needingReferenceDataOrTheNetwork() {
        return List.of(
                new BitmapLookupFunction(),
                new FetchJsonFunction(),
                new HttpCallFunction(),
                new LookupFunction());
    }

    /// Every function, as instances.
    ///
    /// @return them, in the order of the three groups
    public static List<FunctionDefinition> all() {
        final List<FunctionDefinition> all = new ArrayList<>(needingNothing());
        all.addAll(needingThePipeline());
        all.addAll(needingReferenceDataOrTheNetwork());
        return List.copyOf(all);
    }
}
