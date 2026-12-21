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

import stroom.pipeline.errorhandler.LoggingErrorReceiver;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.ds3.Ds3Migration;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.pipeline.run.EventImage;

import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/// A match whose content is empty, and one that takes nothing, against Stroom's own DS3 driven live:
/// every match runs its body, its content empty or not, and a match that takes nothing where it was
/// asked is no match there, the next expression tried.
class TestEmptyMatchesAgainstDs3 {

    private static final String HEADER = """
            <?xml version="1.1" encoding="UTF-8"?>
            <dataSplitter xmlns="data-splitter:3" version="3.0">
            """;

    @Timeout(30)
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '\'', value = {
            // An empty delimited field is a record
            "empty field|<split delimiter=\",\"><data name=\"f\" value=\"$1\"/></split>|a,,b,",
            "empty field, grouped|<split delimiter=\",\"><group value=\"$1\">"
            + "<regex pattern=\"(.*)\"><data name=\"f\" value=\"$1\"/></regex></group></split>|a,,b,",
            // A match that takes nothing, past where it was asked, runs its body
            "zero-length past the start|<regex pattern=\"(?=b)\"><data name=\"z\" value=\"hit\"/></regex>"
            + "<regex pattern=\"b\"><data name=\"b\" value=\"$\"/></regex>|cab",
            // A match past the start whose advance group ends at the start takes nothing
            "advance group taking nothing|<regex pattern=\"(?&lt;=^(q?)ab)(c)\" advance=\"1\">"
            + "<data name=\"c\" value=\"$2\"/></regex>|abcabc",
            // A match that takes nothing where it was asked is no match: the next expression is tried
            "zero-length at the start|<regex pattern=\"^x*\"><data name=\"x\" value=\"$\"/></regex>"
            + "<regex pattern=\"^y\"><data name=\"y\" value=\"$\"/></regex>|yyy",
    })
    void writesWhatDs3Writes(final String name, final String expressions, final String input) throws Exception {
        final String config = HEADER + expressions + "\n</dataSplitter>\n";

        final ByteArrayOutputStream ds3 = new ByteArrayOutputStream();
        final XMLReader reader = Ds3Oracle.parser(config);
        reader.setContentHandler(new EventImage(ds3));
        reader.setErrorHandler(Ds3Oracle.errorHandler("DS3Parser", new LoggingErrorReceiver()));
        reader.parse(new InputSource(new StringReader(input)));

        final ByteArrayOutputStream engine = new ByteArrayOutputStream();
        Shapeshifter.run(Shapeshifter.compile(Ds3Migration.importXml(config)),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), new XmlByteSink(engine));

        assertThat(engine.toString(StandardCharsets.UTF_8))
                .as(name)
                .isEqualTo(ds3.toString(StandardCharsets.UTF_8));
    }
}
