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
import stroom.pipeline.errorhandler.ErrorReceiverProxy;
import stroom.pipeline.errorhandler.LoggingErrorReceiver;
import stroom.pipeline.factory.ModulePipelines;
import stroom.pipeline.filter.AbstractXMLFilter;
import stroom.util.shared.ElementId;
import stroom.util.shared.Severity;
import stroom.util.shared.StoredError;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.AttributesImpl;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// The filter element runs the engine once a document (design 22 §3): a document begun before the
/// last ended, or left open when the stream ends, is abandoned, its worker released, and said so.
class TestShapeshifterFilter {

    private static final String RECORDS = """
            {"name": "records", "version": 5,
             "source": {"buffer-size": 4096, "ignore-errors": true, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"element": {"name": "out", "omit-if-empty": false, "body": []}}]}]}
            """;

    @TempDir
    Path temp;

    /// A document begun while the last is open abandons the last with a warning, as one still open
    /// when the stream ends is; a document ended in its turn is not.
    @Test
    void aDocumentLeftOpenIsAbandonedSayingSo() throws SAXException {
        final LoggingErrorReceiver receiver = new LoggingErrorReceiver();
        final ModulePipelines pipelines = new ModulePipelines(new ErrorReceiverProxy(receiver), temp);
        final DocRef doc = pipelines.shapeshifterDoc("records", RECORDS);
        final ShapeshifterFilter filter = pipelines.getElementInstance(ShapeshifterFilter.class);
        filter.setElementId(new ElementId("shapeshifterFilter"));
        filter.setShapeshifter(doc);

        filter.startProcessing();
        filter.startDocument();
        filter.startElement("", "a", "a", new AttributesImpl());
        filter.startDocument();
        filter.startElement("", "b", "b", new AttributesImpl());
        filter.endElement("", "b", "b");
        filter.endDocument();
        filter.startDocument();
        filter.endProcessing();

        assertThat(receiver.getIndicators(new ElementId("shapeshifterFilter")).getErrorList().stream()
                .map(StoredError::toString).toList())
                .satisfiesExactly(
                        first -> assertThat(first).contains(
                                "Document abandoned: a new document began before the last ended"),
                        last -> assertThat(last).contains(
                                "Document abandoned: the stream ended before the document did"));
        assertThat(receiver.getTotal(Severity.WARNING)).isEqualTo(2);
    }

    /// The filter finds its configuration by a name pattern, as the parser does (design 22 I5): the
    /// stream's feed fills `${feed}`, and the configuration of that name is the one run.
    @Test
    void theConfigurationIsFoundByANamePatternOfTheFeed() throws SAXException {
        final LoggingErrorReceiver receiver = new LoggingErrorReceiver();
        final ModulePipelines pipelines = new ModulePipelines(new ErrorReceiverProxy(receiver), temp);
        pipelines.shapeshifterDoc("records-OTHER", RECORDS.replace("\"out\"", "\"other\""));
        pipelines.shapeshifterDoc("records-FEED", RECORDS);
        pipelines.feedHolder().setFeedName("FEED");
        final ShapeshifterFilter filter = pipelines.getElementInstance(ShapeshifterFilter.class);
        filter.setElementId(new ElementId("shapeshifterFilter"));
        filter.setNamePattern("records-${feed}");
        final List<String> started = new ArrayList<>();
        filter.setTarget(new AbstractXMLFilter() {
            @Override
            public void startElement(final String uri, final String localName, final String qName,
                                     final Attributes atts) {
                started.add(localName);
            }
        });

        filter.startProcessing();
        filter.startDocument();
        filter.startElement("", "a", "a", new AttributesImpl());
        filter.endElement("", "a", "a");
        filter.endDocument();
        filter.endProcessing();

        assertThat(receiver.getTotal(Severity.WARNING) + receiver.getTotal(Severity.ERROR)
                   + receiver.getTotal(Severity.FATAL_ERROR)).isZero();
        assertThat(started).containsExactly("out");
    }

}
