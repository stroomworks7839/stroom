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

package stroom.shapeshifter.pipeline;

import stroom.docref.DocRef;
import stroom.docstore.api.DocFinder;
import stroom.pipeline.LocationFactoryProxy;
import stroom.pipeline.SupportsCodeInjection;
import stroom.pipeline.errorhandler.ErrorReceiverProxy;
import stroom.pipeline.errorhandler.LoggedException;
import stroom.pipeline.errorhandler.ProcessException;
import stroom.pipeline.factory.ConfigurableElement;
import stroom.pipeline.factory.PipelineProperty;
import stroom.pipeline.factory.PipelinePropertyDocRef;
import stroom.pipeline.parser.AbstractParser;
import stroom.pipeline.shared.data.PipelineElementType;
import stroom.pipeline.shared.data.PipelineElementType.Category;
import stroom.pipeline.shared.data.PipelineReference;
import stroom.pipeline.state.FeedHolder;
import stroom.pipeline.state.PipelineHolder;
import stroom.pipeline.xml.converter.ParserFactory;
import stroom.shapeshifter.pipeline.doc.ShapeshifterStore;
import stroom.shapeshifter.pipeline.run.ShapeshifterParserFactoryPool;
import stroom.shapeshifter.pipeline.run.ShapeshifterReader;
import stroom.shapeshifter.pipeline.run.ShapeshifterServices;
import stroom.shapeshifter.shared.ShapeshifterDoc;
import stroom.svg.shared.SvgImage;
import stroom.util.io.PathCreator;

import jakarta.inject.Inject;
import jakarta.inject.Provider;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;

import java.io.IOException;
import java.util.function.Consumer;

/// The pipeline element: a Shapeshifter configuration standing where a DS3 parser stands. Design 21
/// phase 1b, on the pattern of `DSParser`: the document, its properties and its compiled factory
/// are the [ConfiguredDocument] it shares with the filter.
@ConfigurableElement(
        type = PipelineElementType.TYPE_SHAPESHIFTER_PARSER,
        category = Category.PARSER,
        description = """
                A parser that runs a Shapeshifter configuration over the input. A configuration that \
                emits structure produces XML events; one that emits text produces characters, for a \
                TextWriter. The configuration is a Shapeshifter document.
                """,
        roles = {
                PipelineElementType.ROLE_PARSER,
                PipelineElementType.ROLE_HAS_TARGETS,
                PipelineElementType.VISABILITY_SIMPLE,
                PipelineElementType.VISABILITY_STEPPING,
                PipelineElementType.ROLE_MUTATOR,
                PipelineElementType.ROLE_HAS_CODE},
        icon = SvgImage.PIPELINE_TEXT)
public class ShapeshifterParser extends AbstractParser implements SupportsCodeInjection {

    private final LocationFactoryProxy locationFactory;
    private final ConfiguredDocument document;

    @Inject
    public ShapeshifterParser(final ErrorReceiverProxy errorReceiverProxy,
                              final LocationFactoryProxy locationFactory,
                              final ShapeshifterParserFactoryPool pool,
                              final ShapeshifterStore store,
                              final PathCreator pathCreator,
                              final Provider<FeedHolder> feedHolder,
                              final Provider<PipelineHolder> pipelineHolder,
                              final DocFinder docFinder,
                              final ShapeshifterServices services) {
        super(errorReceiverProxy, locationFactory);
        this.locationFactory = locationFactory;
        this.document = new ConfiguredDocument(pool, store, services, pathCreator, feedHolder, pipelineHolder,
                docFinder);
    }

    @Override
    protected XMLReader createReader() throws SAXException {
        final ParserFactory parserFactory = document.borrow(getElementId(), getErrorReceiverProxy(), getFilter());
        final XMLReader reader = parserFactory.getParser();
        if (reader instanceof final ShapeshifterReader shapeshifter) {
            // Design 26: what this document's functions may reach — the element's holders.
            shapeshifter.setServices(document.servicesFor(getErrorReceiverProxy(), locationFactory));
        }
        return reader;
    }

    /// The pipeline hands a parser the raw feed (`setInputStream`) unless a reader element
    /// sits in front of it, and `AbstractParser.getInputSource` would decode that feed into
    /// a `BufferedReader` before the reader saw it. A byte engine is given bytes: a byte
    /// stream passes through with its declared encoding, and only a character stream — already
    /// decoded upstream — is taken as such (design 23 §5.3).
    @Override
    protected InputSource getInputSource(final InputSource inputSource) throws IOException {
        final InputSource raw = rawBytes(inputSource);
        return raw != null ? raw : super.getInputSource(inputSource);
    }

    /// The source unchanged if it carries a byte stream, else null.
    static InputSource rawBytes(final InputSource inputSource) {
        if (inputSource == null || inputSource.getByteStream() == null) {
            return null;
        }
        final InputSource raw = new InputSource(inputSource.getByteStream());
        raw.setEncoding(inputSource.getEncoding());
        raw.setSystemId(inputSource.getSystemId());
        return raw;
    }

    @Override
    public void endProcessing() {
        try {
            super.endProcessing();
        } catch (final LoggedException e) {
            throw e;
        } catch (final RuntimeException e) {
            throw ProcessException.wrap(e);
        } finally {
            document.giveBack();
        }
    }

    @Override
    public void setInjectedCode(final String injectedCode) {
        document.setInjectedCode(injectedCode);
    }

    @PipelineProperty(
            description = "The Shapeshifter configuration that should be used to parse the input data.",
            displayPriority = 1)
    @PipelinePropertyDocRef(types = ShapeshifterDoc.TYPE, canEmbed = true)
    public void setShapeshifter(final DocRef shapeshifterRef) {
        document.setShapeshifter(shapeshifterRef);
    }

    @PipelineProperty(description = "A list of places to load reference data from if required.",
            displayPriority = 5)
    public void setPipelineReference(final PipelineReference pipelineReference) {
        document.addPipelineReference(pipelineReference);
    }

    @PipelineProperty(description = "A name pattern to load a Shapeshifter configuration dynamically.",
            displayPriority = 2)
    public void setNamePattern(final String namePattern) {
        document.setNamePattern(namePattern);
    }

    @PipelineProperty(
            description = "If the configuration cannot be found to match the name pattern suppress warnings.",
            defaultValue = "false",
            displayPriority = 3)
    public void setSuppressDocumentNotFoundWarnings(final boolean suppressDocumentNotFoundWarnings) {
        document.setSuppressDocumentNotFoundWarnings(suppressDocumentNotFoundWarnings);
    }

    @Override
    public DocRef findDoc(final String feedName, final String pipelineName, final Consumer<String> errorConsumer) {
        return document.findDoc(feedName, pipelineName, errorConsumer);
    }
}
