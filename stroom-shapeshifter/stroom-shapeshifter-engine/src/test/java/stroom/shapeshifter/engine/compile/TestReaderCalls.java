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
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.Kind;
import stroom.shapeshifter.engine.function.Purity;
import stroom.shapeshifter.engine.function.Signature;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.api.FormatOption;
import stroom.shapeshifter.format.api.FormatRegistry;
import stroom.shapeshifter.format.api.Pick;
import stroom.shapeshifter.format.api.RecordFormat;
import stroom.shapeshifter.format.api.RecordReader;
import stroom.shapeshifter.format.api.Records;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A format called as a function is (design 51 step 3a): one name space with the registered
/// functions, the call's options checked by the format and its encoding against what the format
/// reads, and then, until step 3b holds and dispatches what a reader returns, refused.
class TestReaderCalls {

    // The document's bytes, handed to what BODY calls
    private static final String PROJECT = """
            {"name": "readers", "version": 5,
             "source": {"buffer-size": 4096, "ignore-errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "declarations": DECLARATIONS, "body": BODY},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "rows", "match": "path",
               "body": ROW_BODY},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "LINE_NAME", "mode": "lines",
               "match": {"regex": {"pattern": "x"}}, "body": LINE_BODY},
              {"id": "00000000-0000-0000-0000-000000000004", "name": "named",
               "param": NAMED_PARAMS, "body": NAMED_BODY}
             ]}
            """;

    private static final String DOCUMENT = "{\"parts\": [{\"capture\": {\"group\": 0}}]}";

    // A dispatch of the events bound to `read` into the mode of records
    private static final String DISPATCH = "{\"apply-templates\": {\"select\": {\"parts\": [{\"capture\":"
                                           + " {\"var-id\": \"read\"}}]}, \"mode\": \"rows\"}}";

    // The events bound to `read`, by name alone
    private static final String READ = "{\"parts\": [{\"capture\": {\"var-id\": \"read\"}}]}";

    private static final String READ_WHOLE = "Template 'source' reads 'read', a reader's events, other than"
                                             + " whole: they are dispatched by an apply-templates that selects"
                                             + " them, walked by a for-each that selects them, or handed on by"
                                             + " name alone, as a parameter or a value put, appended or inserted";

    private static final String HANDED_ON = "Template 'source' reads with lines and hands its events, 'read', on:"
                                            + " where they are dispatched or walked, a reader is made for them as"
                                            + " the run goes, rather than when the project compiles.";

    private static final FunctionRegistry FUNCTIONS = FunctionRegistry.of(
            FunctionDefinition.of("upper", Signature.of(Kind.STRING, Kind.STRING), Purity.PURE,
                    context -> args -> TypedValue.of(args.string(0))));

    private static final FormatRegistry FORMATS = FormatRegistry.builder()
            .register(new TestFormat("lines", false))
            .register(new TestFormat("columns", true))
            .build();

    @Test
    void aFormatCalledAndItsEventsDispatchedCompile() {
        final String body = then(read("lines", DOCUMENT, "{\"separator\": \";\"}", "windows-1252"), DISPATCH);

        compile(body);
    }

    @Test
    void aReadersEventsAreReadOnlyWhole() {
        final String body = then(read("lines", DOCUMENT, null, null), DISPATCH,
                "{\"value-of\": {\"parts\": [{\"capture\": {\"var-id\": \"read\"}}]}}");

        assertThatThrownBy(() -> compile(body))
                .isInstanceOf(ConfigException.class)
                .hasMessage(READ_WHOLE);
    }

    @Test
    void aReadersEventsHandedOnCompileAndAreWarnedOf() {
        // As a parameter of a template called, and as a value put into a map, appended or inserted
        final String param = then(read("lines", DOCUMENT, null, null),
                "{\"call-template\": {\"name\": \"named\", \"with-param\": [[\"rows\", " + READ
                + "]]}}");
        final String put = then(read("lines", DOCUMENT, null, null),
                "{\"put\": {\"name\": \"held\", \"key\": \"k\", \"select\": " + READ + "}}");
        final String append = then(read("lines", DOCUMENT, null, null),
                "{\"append\": {\"name\": \"list\", \"select\": " + READ + "}}");

        final String inElement = then(read("lines", DOCUMENT, null, null), "{\"element\": {\"name\": \"rows\","
                + " \"body\": [" + param.substring(param.lastIndexOf("{\"call-template\""), param.length() - 1)
                + "]}}");

        final CompiledProject called = compileWith(param, Map.of("NAMED_PARAMS", "[{\"name\": \"rows\"}]"));
        assertThat(called.warnings()).extracting(Message::text).containsExactly(HANDED_ON);
        assertThat(compileWith(inElement, Map.of("NAMED_PARAMS", "[{\"name\": \"rows\"}]")).warnings())
                .as("handed on however deep").extracting(Message::text).containsExactly(HANDED_ON);
        assertThat(compile(put, "[{\"name\": \"held\", \"type\": \"map\"}]").warnings())
                .extracting(Message::text).containsExactly(HANDED_ON);
        assertThat(compile(append, "[{\"name\": \"list\", \"type\": \"list\"}]").warnings())
                .extracting(Message::text).containsExactly(HANDED_ON);
    }

    @Test
    void aReadersNameIsNotBoundAgainInItsTemplate() {
        // As a variable's, a capture's or a function's result, which would overwrite the events
        final String variable = then(read("lines", DOCUMENT, null, null), DISPATCH,
                "{\"variable\": {\"name\": \"read\", \"body\": [{\"text\": \"x\"}]}}");
        final String function = then(read("lines", DOCUMENT, null, null), DISPATCH,
                "{\"call\": {\"function\": \"upper\", \"select\": [{\"parts\": [{\"text\": \"x\"}]}], \"name\":"
                + " \"read\"}}");

        for (final String body : List.of(variable, function)) {
            assertThatThrownBy(() -> compile(body))
                    .isInstanceOf(ConfigException.class)
                    .hasMessage("Template 'source' binds 'read' again, the name it binds a reader's events to: a"
                                + " reader's events have a name of their own.");
        }
    }

    @Test
    void templatesSharingANameBindTheirOwnReaders() {
        // Each binds a reader's events to the one name, once: neither is the other's
        final String line = then(read("lines", DOCUMENT, null, null), DISPATCH);

        compileWith(line, Map.of("LINE_NAME", "source", "LINE_BODY", line));
    }

    @Test
    void aReadersEventsAreNotAnApplyTemplatesParameter() {
        // The templates it reaches are not followed by the compile, so what they read of them is unknown
        final String body = then(read("lines", DOCUMENT, null, null), DISPATCH.replace("\"mode\"",
                "\"with-param\": [[\"rows\", " + READ + "]], \"mode\""));

        assertThatThrownBy(() -> compile(body))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' hands 'read', a reader's events, to an apply-templates as its"
                            + " parameter 'rows', where the compile does not follow what the templates it reaches"
                            + " read of them: hand them to a call-template");
    }

    @Test
    void aReadersEventsHandedOnAreHandedWhole() {
        // A key is read, not handed on, though the value it reads from is
        final String put = then(read("lines", DOCUMENT, null, null),
                "{\"put\": {\"name\": \"held\", \"key\": \"k\", \"select\": {\"parts\": [{\"get\":"
                + " {\"of\": \"held\", \"key\": " + READ + "}}]}}}");

        // Nor is a reference that reads more than the name
        final String joined = then(read("lines", DOCUMENT, null, null),
                "{\"call-template\": {\"name\": \"named\", \"with-param\": [[\"rows\", {\"parts\": [{\"capture\":"
                + " {\"var-id\": \"read\"}}, {\"text\": \"!\"}]}]]}}");

        assertThatThrownBy(() -> compile(put, "[{\"name\": \"held\", \"type\": \"map\"}]"))
                .isInstanceOf(ConfigException.class)
                .hasMessage(READ_WHOLE);
        assertThatThrownBy(() -> compileWith(joined, Map.of("NAMED_PARAMS", "[{\"name\": \"rows\"}]")))
                .isInstanceOf(ConfigException.class)
                .hasMessage(READ_WHOLE);
    }

    /// A `for-each` walks a reader's events as the format's items (design 51 step 4f), and a walk
    /// alone reads them.
    @Test
    void aReadersEventsAreWalkedWithForEach() {
        final String body = then(read("lines", DOCUMENT, null, null),
                "{\"for-each\": {\"select\": \"read\", \"as\": \"row\", \"body\": []}}");

        assertThat(compile(body).warnings()).isEmpty();
    }

    /// A walk of a reader's events is not sorted: its items are read one at a time as they stream.
    @Test
    void aWalkOfAReadersEventsIsNotSorted() {
        final String body = then(read("lines", DOCUMENT, null, null),
                "{\"for-each\": {\"select\": \"read\", \"as\": \"row\", \"sort\": [{\"by\": {\"parts\":"
                + " [{\"capture\": {\"var-id\": \"row\"}}]}}], \"body\": []}}");

        assertThatThrownBy(() -> compile(body))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' sorts its walk of 'read', a reader's events, whose items are read one"
                            + " at a time as they stream: append them to a declared list and sort a walk of that"
                            + ".");
    }

    /// A reader's events are no collection to change.
    @Test
    void aReadersEventsAreNotCleared() {
        final String body = then(read("lines", DOCUMENT, null, null), DISPATCH,
                "{\"clear\": {\"target\": {\"parts\": [{\"capture\": {\"var-id\": \"read\"}}]}}}");

        assertThatThrownBy(() -> compile(body))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' clears 'read', a reader's events, which are dispatched with"
                            + " apply-templates or walked with for-each, and are no collection");
    }

    @Test
    void aReadersEventsAreBoundToANameNoDeclarationNames() {
        final String body = then(read("lines", DOCUMENT, null, null), DISPATCH);

        assertThatThrownBy(() -> compile(body, "[{\"name\": \"read\", \"type\": \"scalar\"}]"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' binds a reader's events to 'read', which is declared: a reader's"
                            + " events are bound to a name of the template's own, which no declaration names.");
    }

    @Test
    void twoReadersEventsAreNotBoundToOneName() {
        final String one = read("lines", DOCUMENT, null, null);
        final String body = then(one, one.substring(1, one.length() - 1));

        assertThatThrownBy(() -> compile(body))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' binds two readers' events to 'read': each reader's events have a name"
                            + " of their own");
    }

    @Test
    void aReadersEventsAreDispatchedOnlyIntoRecords() {
        final String bytesMode = DISPATCH.replace("\"rows\"", "\"lines\"");
        final String body = then(read("lines", DOCUMENT, null, null), bytesMode);

        assertThatThrownBy(() -> compile(body))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' matches bytes in mode 'lines', which template 'source' dispatches the"
                            + " events of its lines reader into: a reader hands a mode records, and only record"
                            + " templates match them");
    }

    @Test
    void aReadersEventsAreNotReadInAnotherTemplate() {
        // The run's slot for a name is every template's, so a template called would be handed them
        final String body = then(read("lines", DOCUMENT, null, null), DISPATCH,
                "{\"call-template\": {\"name\": \"named\", \"with-param\": []}}");

        assertThatThrownBy(() -> compileWith(body, Map.of("NAMED_BODY",
                "[{\"value-of\": {\"parts\": [{\"capture\": {\"var-id\": \"read\"}}]}}]")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'named' reads 'read', the name template 'source' binds a reader's events to:"
                            + " they are read in the template that binds them alone.");
    }

    @Test
    void aReadersEventsAreNotWalkedInAnotherTemplate() {
        final String body = then(read("lines", DOCUMENT, null, null), DISPATCH);

        assertThatThrownBy(() -> compileWith(body, Map.of("NAMED_BODY",
                "[{\"for-each\": {\"select\": \"read\", \"as\": \"row\", \"body\": []}}]")))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'named' reads 'read', the name template 'source' binds");
    }

    @Test
    void anotherTemplateMayBindTheNameAsItsOwn() {
        final String body = then(read("lines", DOCUMENT, null, null), DISPATCH);

        compileWith(body, Map.of("NAMED_PARAMS", "[{\"name\": \"read\"}]",
                "NAMED_BODY", "[{\"value-of\": {\"parts\": [{\"capture\": {\"var-id\": \"read\"}}]}}]"));
    }

    @Test
    void aReadersNameIsNotBoundInPlaceAgainInItsTemplate() {
        final String body = then(read("lines", DOCUMENT, null, null), DISPATCH,
                "{\"for-each\": {\"select\": \"items\", \"as\": \"read\", \"body\": []}}");

        assertThatThrownBy(() -> compile(body, "[{\"name\": \"items\", \"type\": \"list\"}]"))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' binds 'read' in place, the name it binds a reader's events to: a"
                            + " reader's events have a name of their own.");
    }

    @Test
    void aReadersEventsNeverDispatchedAreWarnedOf() {
        assertThat(compileWith("[]", Map.of("LINE_BODY", read("lines", DOCUMENT, null, null))).warnings())
                .extracting(Message::text)
                .containsExactly("Template 'line' reads with lines and binds its events to 'read', which no"
                                 + " apply-templates in it dispatches and no for-each in it walks: the reader is"
                                 + " never read.");
        assertThat(compileWith("[]", Map.of("LINE_BODY", then(read("lines", DOCUMENT, null, null), DISPATCH)))
                .warnings()).isEmpty();
    }

    @Test
    void aTemplateSharingAnothersNameKeepsItsReaders() {
        // The line template named as the record template before it, which binds no reader: a lookup
        // by the name finds the line's reader all the same
        compileWith("[]", Map.of("LINE_NAME", "row", "LINE_BODY", then(read("lines", DOCUMENT, null, null),
                DISPATCH)));
    }

    @Test
    void aReadersCallBindsItsEventsToAName() {
        assertThatThrownBy(() -> compile(read("lines", DOCUMENT, null, null).replace(", \"name\": \"read\"", "")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' reads with lines and writes what it returns: a reader's events are bound"
                            + " to a name, which an apply-templates dispatches or a for-each walks");
    }

    @Test
    void aReadOfNoFormatOrOfAFunctionIsRefusedSayingWhich() {
        assertThatThrownBy(() -> compile(read("nowhere", DOCUMENT, null, null)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' reads with nowhere, which is no format this build has");
        assertThatThrownBy(() -> compile(read("upper", DOCUMENT, null, null)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' reads with upper, which is a function: a function is called, with"
                            + " call, not read");
    }

    @Test
    void aCallOfAFormatOrOfNoFunctionIsRefusedSayingWhich() {
        assertThatThrownBy(() -> compile(call("lines", DOCUMENT)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' calls lines, which is a format: a format is read, with read, not"
                            + " called");
        assertThatThrownBy(() -> compile(call("nowhere", DOCUMENT)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown function: 'nowhere'");
    }

    @Test
    void aFormatAndAFunctionOfOneNameAreRefused() {
        final FunctionRegistry clashing = FunctionRegistry.of(
                FunctionDefinition.of("lines", Signature.of(Kind.STRING), Purity.PURE,
                        context -> args -> TypedValue.of("not a reader")));

        assertThatThrownBy(() -> Shapeshifter.compile(project("[]", "[]"), clashing,
                FORMATS))
                .isInstanceOf(ConfigException.class)
                .hasMessage("A format and a function are both named [lines]: a format is read and a function"
                            + " called, so each name is one or the other");
    }

    @Test
    void aFormatTakesOneArgument() {
        assertThatThrownBy(() -> compile(read("lines", "", null, null)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Format 'lines' takes exactly 1 argument, but is given 0");
    }

    @Test
    void optionsAndAnEncodingAreAReadsAndACallHasNeither() {
        // A call's fields are its function's, its arguments and its name: the wire refuses the rest
        final String called = call("upper", DOCUMENT);
        assertThatThrownBy(() -> compile(called.replace("\"name\"", "\"options\": {\"separator\": \";\"},"
                                                                      + " \"name\"")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown field 'options' in call");
        assertThatThrownBy(() -> compile(called.replace("\"name\"", "\"encoding\": \"utf-8\", \"name\"")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown field 'encoding' in call");
    }

    @Test
    void anUnknownFunctionWithFormatsRegisteredIsNotToldThereAreNone() {
        assertThatThrownBy(() -> Shapeshifter.compile(project(call("jsno", DOCUMENT), "[]"),
                FunctionRegistry.EMPTY, FORMATS))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown function: 'jsno' (no functions are registered)");
    }

    @Test
    void anOptionTheFormatTakesNoneOfIsRefused() {
        assertThatThrownBy(() -> compile(read("lines", DOCUMENT, "{\"width\": \"3\"}", null)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' reads with lines: The lines format takes no option 'width'");
    }

    @Test
    void aFormatRefusesAnOptionByItsOwnCheck() {
        assertThatThrownBy(() -> compile(read("lines", DOCUMENT, "{\"separator\": \";;\"}", null)))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' reads with lines: a separator is one character, not ';;'");
    }

    @Test
    void aBinaryFormatRefusesAnEncoding() {
        assertThatThrownBy(() -> compile(read("columns", DOCUMENT, null, "utf-8")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' reads with columns in an encoding, and columns is binary: it reads its"
                            + " bytes as they are, its text as its specification says");
    }

    /// An encoding says what bytes are in: over text, characters already, it is refused where the
    /// compile can see it is text, a literal or text joined to anything (design 51 M24).
    @Test
    void anEncodingOverTextIsRefused() {
        final String refused = "Template 'source' reads with lines in utf-16le over text, which is characters"
                               + " already: an encoding says what bytes are in, so give it over bytes, or leave"
                               + " it out";
        assertThatThrownBy(() -> compile(read("lines", "{\"parts\": [{\"text\": \"a;b\"}]}", null, "utf-16le")))
                .isInstanceOf(ConfigException.class)
                .hasMessage(refused);
        assertThatThrownBy(() -> compile(read("lines",
                "{\"parts\": [{\"capture\": {\"group\": 0}}, {\"text\": \";\"}]}", null, "utf-16le")))
                .isInstanceOf(ConfigException.class)
                .hasMessage(refused);
        // A record's field is text its reader decoded
        assertThatThrownBy(() -> compileWith(then(read("lines", DOCUMENT, null, null), DISPATCH), Map.of(
                "ROW_BODY", read("lines", "{\"parts\": [{\"capture\": {\"label\": \"text\"}}]}", null, "utf-16le"))))
                .isInstanceOf(ConfigException.class)
                .hasMessage(refused.replace("'source'", "'row'"));
    }

    @Test
    void anUnknownEncodingIsRefused() {
        assertThatThrownBy(() -> compile(read("lines", DOCUMENT, null, "klingon")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' reads with lines in an unknown encoding, klingon");
    }

    @Test
    void autoNamesNoEncoding() {
        assertThatThrownBy(() -> compile(read("lines", DOCUMENT, null, "auto")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' reads with lines in auto, which names no encoding: leave it out to read"
                            + " the bytes in their own");
    }

    // A read with `format` of `select`, with options and an encoding where given
    private static String read(final String format,
                               final String select,
                               final String options,
                               final String encoding) {
        return "[{\"read\": {\"format\": \"" + format + "\", \"select\": [" + select + "]"
               + (options == null ? "" : ", \"options\": " + options)
               + (encoding == null ? "" : ", \"encoding\": \"" + encoding + "\"")
               + ", \"name\": \"read\"}}]";
    }

    // A call to `function` of `select`, its result bound to the name a read in these tests binds
    private static String call(final String function, final String select) {
        return "[{\"call\": {\"function\": \"" + function + "\", \"select\": [" + select + "]"
               + ", \"name\": \"read\"}}]";
    }

    // A body with more nodes written after it
    private static String then(final String body, final String... nodes) {
        return body.substring(0, body.length() - 1) + ", " + String.join(", ", nodes) + "]";
    }

    private static CompiledProject compile(final String body) {
        return compile(body, "[]");
    }

    private static CompiledProject compile(final String body, final String declarations) {
        return compileWith(body, Map.of("DECLARATIONS", declarations));
    }

    // The project with the document's body given and any other of its placeholders filled as given,
    // the rest left empty: the record template's body, the line template's name and body, and the
    // named template's parameters and body
    private static CompiledProject compileWith(final String body, final Map<String, String> filled) {
        String project = PROJECT;
        for (final Map.Entry<String, String> fill : filled.entrySet()) {
            project = project.replace(fill.getKey(), fill.getValue());
        }
        return Shapeshifter.compile(filled(project, body), FUNCTIONS, FORMATS);
    }

    private static Project project(final String body, final String declarations) {
        return filled(PROJECT.replace("DECLARATIONS", declarations), body);
    }

    // A project's text with the document's body given and every placeholder left empty
    private static Project filled(final String project, final String body) {
        return ProjectReader.read(project.replace("ROW_BODY", "[]").replace("LINE_BODY", "[]")
                .replace("NAMED_BODY", "[]").replace("LINE_NAME", "line").replace("NAMED_PARAMS", "[]")
                .replace("DECLARATIONS", "[]")
                .replace("BODY", body));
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
        public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
            return stream -> Records.unreadable("a test's format reads nothing");
        }
    }
}
