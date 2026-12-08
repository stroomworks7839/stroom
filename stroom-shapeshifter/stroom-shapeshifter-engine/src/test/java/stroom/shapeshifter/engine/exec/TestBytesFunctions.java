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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.Kind;
import stroom.shapeshifter.engine.function.Purity;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.function.Signature;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A function's signature with bytes in it (design 51 step 2b): a `BYTES` position is handed
/// bytes as they are, held or over a source, and a scalar as its UTF-8 bytes; a `BYTES` result
/// is bound to a name declared bytes; an `EVENTS` result is a reader's, which no configuration
/// can call yet.
class TestBytesFunctions {

    // A line's payload, held bytes, and `raw`, bytes a function returns
    private static final String PROJECT = """
            {"name": "functions", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "lines"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
               "declarations": [{"name": "payload", "type": "bytes"}, {"name": "raw", "type": "bytes"},
                                {"name": "loose", "type": "scalar"},
                                {"name": "words", "type": "list"}, {"name": "other", "type": "bytes"}],
               "match": {"regex": {"pattern": "<p>(.*)</p>\\\\n"}},
               "captures": [{"name": "payload", "select": {"group": 1}}],
               "body": BODY},
              {"id": "00000000-0000-0000-0000-000000000003", "name": "show", "match": "named",
               "param": [{"name": "p"}],
               "body": SHOW}
             ]}
            """;

    private static final FunctionRegistry FUNCTIONS = FunctionRegistry.of(
            // What a bytes position was handed, and how many bytes
            FunctionDefinition.of("kind-of", Signature.of(Kind.STRING, Kind.BYTES), Purity.PURE,
                    context -> args -> TypedValue.of(kindOf(args.value(0)))),
            // Bytes over a source no memory holds, the letters a to e
            FunctionDefinition.of("letters", Signature.of(Kind.BYTES), Purity.PURE,
                    context -> args -> TypedValue.Stream.of("abcde".getBytes(StandardCharsets.UTF_8), 0, 5)),
            // A number, which a bytes result makes the UTF-8 bytes of its text
            FunctionDefinition.of("made", Signature.of(Kind.BYTES, Kind.INTEGER), Purity.PURE,
                    context -> args -> new TypedValue.Integer(args.integer(0))),
            // Bytes over a source no memory holds, its argument's text
            FunctionDefinition.of("streamed", Signature.of(Kind.BYTES, Kind.STRING), Purity.PURE,
                    context -> args -> {
                        final byte[] text = args.string(0).getBytes(StandardCharsets.UTF_8);
                        return TypedValue.Stream.of(text, 0, text.length);
                    }),
            FunctionDefinition.of("upper", Signature.of(Kind.STRING, Kind.STRING), Purity.PURE,
                    context -> args -> TypedValue.of(args.string(0).toUpperCase(Locale.ROOT))),
            FunctionDefinition.of("read", Signature.of(Kind.EVENTS, Kind.BYTES), Purity.PURE,
                    context -> args -> null),
            FunctionDefinition.of("anything", Signature.of(Kind.STRING, Kind.ANY), Purity.PURE,
                    context -> args -> TypedValue.of("any")),
            FunctionDefinition.of("counted", Signature.of(Kind.INTEGER, Kind.SEQUENCE), Purity.PURE,
                    context -> args -> new TypedValue.Integer(args.sequence(0).size())),
            // A function that breaks its own signature, returning a list for bytes
            FunctionDefinition.of("listed", Signature.of(Kind.BYTES), Purity.PURE,
                    context -> args -> new TypedValue.List()));

    private static final String PAYLOAD = "{\"parts\": [{\"capture\": {\"var_id\": \"payload\"}}]}";

    private static final String RAW = "{\"parts\": [{\"capture\": {\"var_id\": \"raw\"}}]}";

    @Test
    void aBytesPositionIsHandedBytesAsTheyAre() {
        final String body = "[{\"call\": {\"function\": \"kind-of\", \"select\": [" + PAYLOAD + "]}},"
                            + " {\"text\": \";\"},"
                            + " {\"call\": {\"function\": \"letters\", \"select\": [], \"name\": \"raw\"}},"
                            + " {\"call\": {\"function\": \"kind-of\", \"select\": [" + RAW + "]}}]";

        final Outcome outcome = run(body, "<p>café</p>\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("held 5;stream 5");
    }

    @Test
    void aScalarHandedToABytesPositionIsItsUtf8Bytes() {
        final String body = "[{\"call\": {\"function\": \"kind-of\","
                            + " \"select\": [{\"parts\": [{\"text\": \"€1\"}]}]}}]";

        assertThat(run(body, "<p></p>\n").output()).isEqualTo("held 4");
    }

    @Test
    void aBytesResultIsBoundAsBytes() {
        // The number the function returns is the UTF-8 bytes of its text, measured as bytes are
        final String body = "[{\"call\": {\"function\": \"made\", \"select\": [{\"parts\": [{\"text\": \"12345\"}]}],"
                            + " \"name\": \"raw\"}}, {\"value-of\": {\"parts\": [{\"size\": {\"of\": \"raw\"}}]}},"
                            + " {\"call\": {\"function\": \"kind-of\", \"select\": [" + RAW + "]}}]";

        final Outcome outcome = run(body, "<p></p>\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("5held 5");
    }

    @Test
    void aBytesResultIsBytesWhereItMeetsAStream() {
        // A number a function returns as bytes compares with a stream as the bytes of its text; left a
        // number, it would not compare at all
        final String body = "[{\"call\": {\"function\": \"made\", \"select\": [{\"parts\": [{\"text\": \"12345\"}]}],"
                            + " \"name\": \"raw\"}},"
                            + " {\"call\": {\"function\": \"streamed\","
                            + " \"select\": [{\"parts\": [{\"text\": \"12345\"}]}],"
                            + " \"name\": \"other\"}},"
                            + " {\"if\": {\"test\": {\"eq\": {\"left\": {\"ref\": " + RAW + "}, \"right\": {\"ref\":"
                            + " {\"parts\": [{\"capture\": {\"var_id\": \"other\"}}]}}}},"
                            + " \"then\": [{\"text\": \"same\"}]}}]";

        final Outcome outcome = run(body, "<p></p>\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("same");
    }

    @Test
    void aListHandedToABytesPositionHasNoBytes() {
        final String body = "[{\"tokenize\": {\"select\": [{\"parts\": [{\"text\": \"a b\"}]}], \"delimiter\": \" \","
                            + " \"name\": \"words\"}},"
                            + " {\"call\": {\"function\": \"kind-of\", \"select\": [{\"parts\": [{\"capture\":"
                            + " {\"var_id\": \"words\"}}]}]}}]";

        final Outcome outcome = run(body, "<p></p>\n");

        assertThat(outcome.messages()).isEmpty();
        assertThat(outcome.output()).isEqualTo("null");
    }

    @Test
    void bytesGoOnlyToABytesPosition() {
        final String body = "[{\"call\": {\"function\": \"upper\", \"select\": [" + PAYLOAD + "]}}]";

        assertThatThrownBy(() -> compile(body)).isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' hands bytes to 'upper' as argument 1, which takes string: bytes go only"
                            + " where a function takes bytes; read them with bytes and a limit to hand it text"
                            + " (design 51 M5).");
    }

    @Test
    void aBytesResultIsNeverWrittenAsText() {
        final String body = "[{\"call\": {\"function\": \"letters\", \"select\": []}}]";

        assertThatThrownBy(() -> compile(body)).isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' writes what 'letters' returns, which is bytes, not text: bind it to a"
                            + " name declared bytes (design 51 M5).");
    }

    @Test
    void aBytesResultIsBoundOnlyToANameDeclaredBytes() {
        final String body = "[{\"call\": {\"function\": \"letters\", \"select\": [], \"name\": \"loose\"}}]";

        assertThatThrownBy(() -> compile(body)).isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' binds the bytes 'letters' returns to 'loose', which is declared as a"
                            + " scalar; that takes bytes.");
    }

    @Test
    void aTextResultIsNotBoundToANameDeclaredBytes() {
        final String body = "[{\"call\": {\"function\": \"upper\", \"select\": [{\"parts\": [{\"text\": \"a\"}]}],"
                            + " \"name\": \"raw\"}}]";

        assertThatThrownBy(() -> compile(body)).isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' binds one value to 'raw', which is declared as bytes; that takes"
                            + " scalar.");
    }

    @Test
    void bytesGoToNoPositionThatSaysItTakesAnything() {
        final String body = "[{\"call\": {\"function\": \"anything\", \"select\": [" + PAYLOAD + "]}}]";

        assertThatThrownBy(() -> compile(body)).isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' hands bytes to 'anything' as argument 1, which takes any: bytes go only"
                            + " where a function takes bytes; read them with bytes and a limit to hand it text"
                            + " (design 51 M5).");
    }

    @Test
    void aSequenceIsToldItTakesAList() {
        final String body = "[{\"call\": {\"function\": \"counted\", \"select\": [" + PAYLOAD + "]}}]";

        assertThatThrownBy(() -> compile(body)).isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' hands bytes to 'counted' as argument 1, which takes sequence: bytes go"
                            + " only where a function takes bytes; a sequence takes a name declared a list or a set"
                            + " (design 51 M5).");
    }

    @Test
    void aBytesResultIsNotBoundToAParameter() {
        // The review of 2b: a parameter is declared in place, and a text read of it threw out of the run
        final String show = "[{\"call\": {\"function\": \"letters\", \"select\": [], \"name\": \"p\"}},"
                            + " {\"value-of\": {\"parts\": [{\"capture\": {\"var_id\": \"p\"}}]}}]";

        assertThatThrownBy(() -> compile("[]", show)).isInstanceOf(ConfigException.class)
                .hasMessage("Template 'show' binds the bytes 'letters' returns to 'p', a parameter or a loop's name:"
                            + " bytes are bound only to a name declared bytes (design 51 M5).");
    }

    @Test
    void aBytesResultIsNotBoundToALoopsName() {
        final String body = "[{\"tokenize\": {\"select\": [{\"parts\": [{\"text\": \"a b\"}]}], \"delimiter\": \" \","
                            + " \"name\": \"words\"}},"
                            + " {\"for-each\": {\"select\": \"words\", \"as\": \"w\", \"body\": ["
                            + "{\"call\": {\"function\": \"letters\", \"select\": [], \"name\": \"w\"}}]}}]";

        assertThatThrownBy(() -> compile(body)).isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' binds the bytes 'letters' returns to 'w', a parameter or a loop's name:"
                            + " bytes are bound only to a name declared bytes (design 51 M5).");
    }

    @Test
    void aFunctionReturningAListForBytesEndsTheRun() {
        final String body = "[{\"call\": {\"function\": \"listed\", \"select\": [], \"name\": \"raw\"}}]";

        assertThat(run(body, "<p></p>\n").messages()).extracting(Message::text).containsExactly(
                "Function 'listed' returns bytes, and returned a list. The run stops here.");
    }

    @Test
    void aReadersEventsCannotYetBeCalled() {
        final String body = "[{\"call\": {\"function\": \"read\", \"select\": [" + PAYLOAD + "]}}]";

        assertThatThrownBy(() -> compile(body)).isInstanceOf(ConfigException.class)
                .hasMessage("Template 'line' calls 'read', which returns a reader's events, which a configuration"
                            + " cannot yet hold or dispatch (design 51 phase 3).");
    }

    @Test
    void noSignatureTakesEvents() {
        assertThatThrownBy(() -> Signature.of(Kind.STRING, Kind.EVENTS))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A signature returns a reader's events and takes none (design 51 M16)");
    }

    private static String kindOf(final TypedValue value) {
        if (value instanceof final TypedValue.Stream stream) {
            return "stream " + stream.length();
        }
        if (value instanceof final TypedValue.Bytes held) {
            return "held " + held.readLength();
        }
        return String.valueOf(value);
    }

    private static CompiledProject compile(final String body) {
        return compile(body, "[]");
    }

    private static CompiledProject compile(final String body, final String show) {
        return Shapeshifter.compile(ProjectReader.read(PROJECT.replace("BODY", body).replace("SHOW", show)),
                FUNCTIONS, FormatRegistry.builder().build());
    }

    private static Outcome run(final String body, final String input) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Run.stream(compile(body),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), new XmlByteSink(output),
                Instrument.NONE, RunMode.NORMAL, Services.NONE);
        return new Outcome(output.toString(StandardCharsets.UTF_8), messages);
    }

    private record Outcome(String output, List<Message> messages) {

    }
}
