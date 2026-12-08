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

package stroom.shapeshifter.engine.compile;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatOption;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.Kind;
import stroom.shapeshifter.engine.function.Purity;
import stroom.shapeshifter.engine.function.Signature;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A format called as a function is (design 51 step 3a): one name space with the registered
/// functions, the call's options checked by the format and its encoding against what the format
/// reads, and then, until step 3b holds and dispatches what a reader returns, refused.
class TestReaderCalls {

    // The document's bytes, handed to what BODY calls
    private static final String PROJECT = """
            {"name": "readers", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": BODY}
             ]}
            """;

    private static final String DOCUMENT = "{\"parts\": [{\"capture\": {\"group\": 0}}]}";

    private static final FunctionRegistry FUNCTIONS = FunctionRegistry.of(
            FunctionDefinition.of("upper", Signature.of(Kind.STRING, Kind.STRING), Purity.PURE,
                    context -> args -> TypedValue.of(args.string(0))));

    private static final FormatRegistry FORMATS = FormatRegistry.builder()
            .register(new TestFormat("lines", false))
            .register(new TestFormat("columns", true))
            .build();

    @Test
    void aFormatCalledIsCheckedAndThenRefusedUntilStep3b() {
        assertThatThrownBy(() -> compile(call("lines", DOCUMENT, "{\"separator\": \";\"}", "windows-1252")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' calls the format 'lines', whose events a configuration can hold and"
                            + " dispatch from design 51 step 3b; until then, read it with a read on an"
                            + " apply-templates");
    }

    @Test
    void aNameNeitherAFunctionNorAFormatIsUnknown() {
        assertThatThrownBy(() -> compile(call("nowhere", DOCUMENT, null, null)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown function or format: 'nowhere'");
    }

    @Test
    void aFormatAndAFunctionOfOneNameAreRefused() {
        final FunctionRegistry clashing = FunctionRegistry.of(
                FunctionDefinition.of("lines", Signature.of(Kind.STRING), Purity.PURE,
                        context -> args -> TypedValue.of("not a reader")));

        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(PROJECT.replace("BODY", "[]")), clashing,
                FORMATS))
                .isInstanceOf(ConfigException.class)
                .hasMessage("A format and a function are both named [lines]: a call names either, so each name is"
                            + " one or the other");
    }

    @Test
    void aFormatTakesOneArgument() {
        assertThatThrownBy(() -> compile(call("lines", "", null, null)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Format 'lines' takes exactly 1 argument, but the call has 0");
    }

    @Test
    void optionsOnAFunctionAreRefused() {
        assertThatThrownBy(() -> compile(call("upper", DOCUMENT, "{\"separator\": \";\"}", null)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' gives function 'upper' options, which only a format's call takes"
                            + " (design 51 M24)");
    }

    @Test
    void optionsAndAnEncodingOnAFunctionAreRefusedTogether() {
        assertThatThrownBy(() -> compile(call("upper", DOCUMENT, "{\"separator\": \";\"}", "utf-8")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' gives function 'upper' options and an encoding, which only a"
                            + " format's call takes (design 51 M24)");
    }

    @Test
    void anUnknownNameWithFormatsRegisteredIsNotToldThereAreNone() {
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(PROJECT.replace("BODY",
                call("jsno", DOCUMENT, null, null))), FunctionRegistry.EMPTY, FORMATS))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown function or format: 'jsno'");
    }

    @Test
    void anEncodingOnAFunctionIsRefused() {
        assertThatThrownBy(() -> compile(call("upper", DOCUMENT, null, "utf-8")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' gives function 'upper' an encoding, which only a format's call takes"
                            + " (design 51 M24)");
    }

    @Test
    void anOptionTheFormatTakesNoneOfIsRefused() {
        assertThatThrownBy(() -> compile(call("lines", DOCUMENT, "{\"width\": \"3\"}", null)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' calls lines: The lines format takes no option 'width'");
    }

    @Test
    void aFormatRefusesAnOptionByItsOwnCheck() {
        assertThatThrownBy(() -> compile(call("lines", DOCUMENT, "{\"separator\": \";;\"}", null)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' calls lines: a separator is one character, not ';;'");
    }

    @Test
    void aBinaryFormatRefusesAnEncoding() {
        assertThatThrownBy(() -> compile(call("columns", DOCUMENT, null, "utf-8")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' calls columns with an encoding, and columns is binary: it reads its"
                            + " bytes as they are, its text as its specification says (design 51 M24)");
    }

    @Test
    void anUnknownEncodingIsRefused() {
        assertThatThrownBy(() -> compile(call("lines", DOCUMENT, null, "klingon")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' calls lines with an unknown encoding, klingon");
    }

    @Test
    void autoNamesNoEncoding() {
        assertThatThrownBy(() -> compile(call("lines", DOCUMENT, null, "auto")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' calls lines with auto, which names no encoding: leave it out to read"
                            + " the bytes in their own");
    }

    // A call to `function` of `select`, with options and an encoding where given
    private static String call(final String function,
                               final String select,
                               final String options,
                               final String encoding) {
        return "[{\"call\": {\"function\": \"" + function + "\", \"select\": [" + select + "]"
               + (options == null ? "" : ", \"options\": " + options)
               + (encoding == null ? "" : ", \"encoding\": \"" + encoding + "\"")
               + ", \"name\": \"read\"}}]";
    }

    private static void compile(final String body) {
        Shapeshifter.compile(ProjectReader.read(PROJECT.replace("BODY", body)), FUNCTIONS, FORMATS);
    }

    /// A format of a test's own, text or binary, taking one option, a one-character separator,
    /// which its own check holds to that.
    private record TestFormat(String name, boolean binary) implements RecordFormat {

        @Override
        public StreamSource.Access access() {
            return StreamSource.Access.FORWARD;
        }

        @Override
        public boolean takesRoute() {
            return false;
        }

        @Override
        public List<FormatOption> options() {
            return List.of(new FormatOption("separator", FormatOption.Type.TEXT, "what parts a line"));
        }

        @Override
        public String check(final Route route, final Map<String, String> options) {
            final String refused = RecordFormat.super.check(route, options);
            final String separator = options.get("separator");
            return refused == null && separator != null && separator.length() != 1
                    ? "a separator is one character, not '" + separator + "'"
                    : refused;
        }

        @Override
        public RecordReader reader(final Route route,
                                   final Map<String, String> options,
                                   final List<String> fields,
                                   final boolean image) {
            return stream -> Records.unreadable("a test's format reads nothing");
        }
    }
}
