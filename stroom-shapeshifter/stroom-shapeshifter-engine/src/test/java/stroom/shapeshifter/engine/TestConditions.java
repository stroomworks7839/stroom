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

package stroom.shapeshifter.engine;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.Kind;
import stroom.shapeshifter.engine.function.Purity;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.function.Signature;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.api.FormatRegistry;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A template's `conditions` (design 51 §6.3): a condition beside the match, which a match must hold to
/// be one, under every dispatch strategy and over bytes and records alike.
class TestConditions {

    /// The template id of `kv`, whose attempts the licence test counts.
    private static final String KV = "00000000-0000-0000-0000-000000000010";

    // The document dispatching the input strict, as the input must be, into the default mode
    private static final String STRICT_DOCUMENT = """
            "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "dispatch": "strict"}}]""";

    /// Conditions taking only keys of `keep`.
    private static final String KEEP = "{\"test\": {\"eq\": {\"left\": {\"ref\": " + group(1) + "},"
                                       + " \"right\": {\"value\": \"keep\"}}}}";

    /// A function that writes somewhere else, refused in a let.
    private static final FunctionRegistry IMPURE = FunctionRegistry.of(
            FunctionDefinition.of("fetch", Signature.of(Kind.STRING, Kind.STRING), Purity.IMPURE,
                    context -> args -> TypedValue.of("fetched")),
            FunctionDefinition.of("clock", Signature.of(Kind.STRING), Purity.CONTEXT,
                    context -> args -> TypedValue.of("tick")));

    // Each line dispatched into mode `m` by the strategy given: `kv` takes a `key=value;` its conditions
    // holds for, writing its value and count, and `other` takes any token
    private static String tokens(final String dispatch, final String conditions) {
        return project("""
                {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
                 "match": {"regex": {"pattern": "([^\\\\n]*)\\\\n"}},
                 "body": [{"apply-templates": {"select": GROUP1, "mode": "m", "dispatch": "DISPATCH"}},
                          {"text": "\\n"}]},
                {"id": "KV", "name": "kv", "mode": "m",
                 "match": {"regex": {"pattern": "(\\\\w+)=(\\\\w+);"}}, "conditions": CONDITIONS,
                 "body": [{"text": "K"}, {"value-of": GROUP2}, {"text": "#"},
                          {"value-of": {"parts": [{"function": {"name": "matchCount"}}]}}, {"text": ";"}]},
                {"id": "00000000-0000-0000-0000-000000000011", "name": "other", "mode": "m",
                 "match": {"regex": {"pattern": "([^;]*);"}},
                 "body": [{"text": "O"}, {"value-of": GROUP1}, {"text": ";"}]}
                """.replace("DISPATCH", dispatch).replace("CONDITIONS", conditions));
    }

    // The document dispatching its lines into mode `lines`, with the templates given
    private static String project(final String templates) {
        return """
                {"name": "conditions", "version": 5,
                 "source": {"buffer-size": 4096, "ignore-errors": true, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                 "mode": "lines"}}]},
                  TEMPLATES
                 ]}
                """.replace("TEMPLATES", templates.replace("KV", KV).replace("GROUP1", group(1))
                .replace("GROUP2", group(2)));
    }

    private static String group(final int group) {
        return "{\"parts\": [{\"capture\": {\"group\": " + group + "}}]}";
    }

    private static String label(final String label) {
        return "{\"parts\": [{\"capture\": {\"label\": \"" + label + "\"}}]}";
    }

    private static String variable(final String name) {
        return "{\"parts\": [{\"capture\": {\"var-id\": \"" + name + "\"}}]}";
    }

    private static CompiledProject compile(final String config) {
        return Shapeshifter.compile(ProjectReader.read(config), FunctionRegistry.EMPTY,
                FormatRegistry.builder().register(new JsonFormat()).build());
    }

    private static String run(final String config, final String input) {
        return run(compile(config), input.getBytes(StandardCharsets.UTF_8), Instrument.NONE);
    }

    // What a run writes, none of its messages fatal
    private static String run(final CompiledProject compiled, final byte[] input, final Instrument instrument) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<Message> messages = Shapeshifter.run(compiled, new ByteArrayInputStream(input),
                new XmlByteSink(output), instrument, RunMode.NORMAL, Services.NONE);
        assertThat(messages).noneMatch(message -> message.severity() == Severity.FATAL);
        return output.toString(StandardCharsets.UTF_8);
    }

    // The compiled template of a name
    private static CompiledTemplate template(final CompiledProject compiled, final String name) {
        for (final CompiledTemplate template : compiled.templates()) {
            if (template.template().name().equals(name)) {
                return template;
            }
        }
        throw new AssertionError(name);
    }

    @ParameterizedTest
    @CsvSource({"strict", "lexer"})
    void aMatchItsConditionsRefuseIsNoMatchAndMovesNoCount(final String dispatch) {
        // The second token matches kv's pattern and fails its conditions: other takes it, and kv's next
        // match is its second
        assertThat(run(tokens(dispatch, KEEP), "keep=1;drop=2;keep=3;\n")).isEqualTo("K1#1;Odrop=2;K3#2;\n");
    }

    @Test
    void underLaxDispatchConditionsFailingAtThePatternsFirstOccurrenceFailTheAttempt() {
        // kv finds drop=2 first and gives up, though keep=3 lies further on, and other takes the
        // token before it
        assertThat(run(tokens("lax", KEEP), "drop=2;keep=3;\n")).isEqualTo("Odrop=2;K3#1;\n");
        // other cannot take what kv gave up, and kv does not search past it (M18)
        assertThat(run(tokens("lax", KEEP).replace("([^;]*);", "(z[^;]*);"), "drop=2;keep=3;\n"))
                .isEqualTo("\n");
    }

    @Test
    void underAnyDispatchAMatchItsConditionsRefuseLeavesTheContentForTheOthers() {
        assertThat(run(tokens("any", KEEP), "drop=2;keep=3;\n")).isEqualTo("Odrop=2;K3#1;\n");
    }

    @Test
    void underClassifyConditionsThatFailRunNoBody() {
        assertThat(run(tokens("classify", KEEP), "keep=1;\n")).isEqualTo("K1#1;Okeep=1;\n");
        assertThat(run(tokens("classify", KEEP), "drop=1;\n")).isEqualTo("Odrop=1;\n");
    }

    @Test
    void conditionsAtTheRootDecideEachRecordOfTheStream() {
        final String config = project("""
                {"id": "KV", "name": "kv", "mode": "lines",
                 "match": {"regex": {"pattern": "(\\\\w+)=(\\\\w+)\\\\n"}}, "conditions": CONDITIONS,
                 "body": [{"text": "K"}, {"value-of": GROUP2}, {"text": ";"}]},
                {"id": "00000000-0000-0000-0000-000000000011", "name": "other", "mode": "lines",
                 "match": {"regex": {"pattern": "([^\\\\n]*)\\\\n"}},
                 "body": [{"text": "O"}, {"value-of": GROUP1}, {"text": ";"}]}
                """.replace("CONDITIONS", KEEP));
        assertThat(run(config, "keep=1\ndrop=2\nkeep=3\n")).isEqualTo("K1;Odrop=2;K3;");
    }

    @Test
    void aLetBindsNamesItsTestReadsWhichAreItsOwn() {
        final String conditions = """
                {"let": [{"substring": {"select": [GROUP1], "start": 1, "length": 2, "name": "prefix"}}],
                 "test": {"eq": {"left": {"ref": PREFIX}, "right": {"value": "ke"}}}}
                """.replace("GROUP1", group(1)).replace("PREFIX", variable("prefix"));
        assertThat(run(tokens("strict", conditions), "keep=1;drop=2;kept=3;\n")).isEqualTo("K1#1;Odrop=2;K3#2;\n");
        // The body cannot read the name the let bound, which is unset by then: it is the conditions' alone
        final String reads = tokens("strict", conditions).replace("{\"text\": \"K\"}",
                "{\"text\": \"K\"}, {\"value-of\": " + variable("prefix") + "}");
        assertThatThrownBy(() -> compile(reads)).isInstanceOf(ConfigException.class)
                .hasMessage("Template 'kv' reads 'prefix' in its body, which only its conditions' let binds: the"
                            + " let's names are the conditions' own, unset once they are decided, so the body would"
                            + " read nothing. Bind it in the body before reading it there");
        // Bound in the body first, it is the body's own
        final String binds = tokens("strict", conditions).replace("{\"text\": \"K\"}",
                "{\"text\": \"K\"}, {\"substring\": {\"select\": [" + group(2) + "], \"start\": 1, \"length\": 1,"
                + " \"name\": \"prefix\"}}, {\"value-of\": " + variable("prefix") + "}");
        assertThat(run(binds, "keep=1;drop=2;kept=3;\n")).isEqualTo("K11#1;Odrop=2;K33#2;\n");
        // A name another template declares is that variable, which the let hid only while it lasted
        final String outer = reads.replace("\"name\": \"line\", \"mode\": \"lines\",",
                "\"name\": \"line\", \"mode\": \"lines\", \"declarations\": [{\"name\": \"prefix\","
                + " \"type\": \"scalar\"}],").replace("\"body\": [{\"apply-templates\": {\"select\": " + group(1) + ",",
                "\"body\": [{\"variable\": {\"name\": \"prefix\", \"body\": [{\"text\": \"L\"}]}},"
                + " {\"apply-templates\": {\"select\": " + group(1) + ",");
        assertThat(outer).contains("\"declarations\"", "\"text\": \"L\"");
        assertThat(run(outer, "keep=1;drop=2;kept=3;\n")).isEqualTo("KL1#1;Odrop=2;KL3#2;\n");
    }

    @Test
    void conditionsReadTheParentsCount() {
        // Not the count of the template's own matches before it, which reaches 2 on the first line
        final String parentIsFirst = "{\"test\": {\"eq\": {\"left\": {\"ref\": {\"parts\": [{\"function\":"
                                     + " {\"name\": \"matchCount\"}}]}}, \"right\": {\"value\": 1}}}}";
        assertThat(run(tokens("strict", parentIsFirst), "keep=1;keep=2;keep=3;\nkeep=5;\n"))
                .isEqualTo("K1#1;K2#2;K3#3;\nOkeep=5;\n");
    }

    /// The parent's count is the parent's still after its body has dispatched elsewhere: a level put
    /// its parent's match frame back as it left, so a later dispatch's conditions do not read the
    /// last count of an earlier one.
    @Test
    void conditionsReadTheParentsCountAfterItsBodyHasDispatchedElsewhere() {
        final String config = project("""
                {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
                 "match": {"regex": {"pattern": "([^\\n]*)\\n"}},
                 "body": [{"apply-templates": {"select": GROUP1, "mode": "field"}},
                          {"apply-templates": {"select": GROUP1, "mode": "flag"}},
                          {"value-of": {"parts": [{"function": {"name": "matchCount"}}]}}]},
                {"id": "00000000-0000-0000-0000-000000000003", "name": "field", "mode": "field",
                 "match": {"delimiter": {"delimiter": ","}}, "body": [{"text": "f"}]},
                {"id": "00000000-0000-0000-0000-000000000004", "name": "flag", "mode": "flag",
                 "match": {"all": {}}, "conditions": {"test": {"eq": {"left": {"ref": {"parts": [{"function":
                   {"name": "matchCount"}}]}}, "right": {"value": 1}}}},
                 "body": [{"text": "F"}]}
                """);
        assertThat(run(config, "a,b,c\n")).isEqualTo("fffF1");
    }

    @Test
    void conditionsThatReadNoGroupAreDecidedBeforeThePatternIsTried() {
        // Each line's flag, captured before its tokens are dispatched, is all kv's conditions read
        final String config = project("""
                {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
                 "declarations": [{"name": "flag", "type": "scalar"}],
                 "match": {"regex": {"pattern": "(\\\\w+) ([^\\\\n]*)\\\\n"}},
                 "captures": [{"name": "flag", "select": {"group": 1}}],
                 "body": [{"apply-templates": {"select": GROUP2, "mode": "m"}}, {"text": "\\n"}]},
                {"id": "KV", "name": "kv", "mode": "m",
                 "match": {"regex": {"pattern": "(\\\\w+)=(\\\\w+);"}},
                 "conditions": {"test": {"eq": {"left": {"ref": FLAG}, "right": {"value": "on"}}}},
                 "body": [{"text": "K"}, {"value-of": GROUP2}, {"text": ";"}]},
                {"id": "00000000-0000-0000-0000-000000000011", "name": "other", "mode": "m",
                 "match": {"regex": {"pattern": "([^;]*);"}},
                 "body": [{"text": "O"}, {"value-of": GROUP1}, {"text": ";"}]}
                """.replace("FLAG", variable("flag")));
        final CompiledProject compiled = compile(config);
        final List<String> attempts = new ArrayList<>();
        final Instrument counting = new Instrument() {
            @Override
            public void stopTiming(final long parentFrameId,
                                   final String templateId,
                                   final long token,
                                   final boolean matched,
                                   final long inputOffset,
                                   final int contentOffset) {
                attempts.add(templateId);
            }
        };

        final String output = run(compiled, "off a=1;b=2;\non c=3;\n".getBytes(StandardCharsets.UTF_8), counting);

        assertThat(template(compiled, "kv").conditions().early()).isTrue();
        assertThat(output).isEqualTo("Oa=1;Ob=2;\nK3;\n");
        // kv's pattern is tried once, on the line whose flag is on: never on the other's two tokens
        assertThat(attempts).filteredOn(KV::equals).hasSize(1);
    }

    @Test
    void conditionsThatReadAGroupAreDecidedAfterThePattern() {
        assertThat(template(compile(tokens("strict", KEEP)), "kv").conditions().early()).isFalse();
    }

    /// `image()` reads the match, as group 0 does, so conditions reading it are decided after the
    /// pattern: decided before it, they would read no match and refuse every one (design 52 F3).
    @Test
    void conditionsThatReadTheImageAreDecidedAfterThePattern() {
        final String config = tokens("strict", "{\"test\": {\"eq\": {\"left\": {\"ref\": {\"parts\": "
                                               + "[{\"function\": {\"name\": \"image\"}}]}}, "
                                               + "\"right\": {\"value\": \"keep=1;\"}}}}");

        assertThat(template(compile(config), "kv").conditions().early()).isFalse();
        assertThat(run(config, "keep=1;drop=2;\n")).isEqualTo("K1#1;Odrop=2;\n");
    }

    @Test
    void conditionsOverARecordReadItsFieldsAndAreToldToItsReader() {
        final String config = project("""
                {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
                 "match": {"regex": {"pattern": "([^\\\\n]*)\\\\n"}},
                 "body": [{"read": {"format": "json", "select": [GROUP1], "name": "events"}},
                          {"apply-templates": {"select": EVENTS, "dispatch": "DISPATCH", "mode": "events"}},
                          {"text": "\\n"}]},
                {"id": "00000000-0000-0000-0000-000000000012", "name": "a", "mode": "events",
                 "match": {"path": {}},
                 "conditions": {"test": {"eq": {"left": {"ref": KIND}, "right": {"value": "a"}}}},
                 "body": [{"text": "A"}, {"value-of": V}, {"text": "#"},
                          {"value-of": {"parts": [{"function": {"name": "matchCount"}}]}}, {"text": ";"}]},
                {"id": "00000000-0000-0000-0000-000000000013", "name": "b", "mode": "events",
                 "match": "path",
                 "body": [{"text": "B"}, {"value-of": V}, {"text": ";"}]}
                """.replace("EVENTS", variable("events")).replace("KIND", label("kind")).replace("V", label("v")));
        final String input = "{\"kind\": \"a\", \"v\": 1} {\"kind\": \"b\", \"v\": 2} {\"kind\": \"a\", \"v\": 3}\n";

        assertThat(run(config.replace("DISPATCH", "strict"), input)).isEqualTo("A1#1;B2;A3#2;\n");
        assertThat(run(config.replace("DISPATCH", "lax"), input)).isEqualTo("A1#1;B2;A3#2;\n");
        assertThat(run(config.replace("DISPATCH", "classify"), input)).isEqualTo("A1#1;B1;B2;A3#2;B3;\n");
    }

    @Test
    void conditionsCompareCharactersWhateverEncodingsTheirSidesAreIn() {
        // The line is ISO-8859-1, so its name is é as one byte; the JSON field read from it is text
        // the reader decoded
        final String config = project("""
                {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
                 "declarations": [{"name": "name", "type": "scalar"}],
                 "match": {"regex": {"pattern": "(\\\\S+) ([^\\\\n]*)\\\\n"}},
                 "captures": [{"name": "name", "select": {"group": 1}}],
                 "body": [{"read": {"format": "json", "select": [GROUP2], "encoding": "utf-8", "name": "events"}},
                          {"apply-templates": {"select": EVENTS, "mode": "events"}}, {"text": "\\n"}]},
                {"id": "00000000-0000-0000-0000-000000000012", "name": "same", "mode": "events",
                 "match": {"path": {}}, "conditions": {"test": {"and": [
                               {"eq": {"left": {"ref": N}, "right": {"ref": NAME}}},
                               {"eq": {"left": {"ref": N}, "right": {"value": "café"}}}]}},
                 "body": [{"text": "same"}]},
                {"id": "00000000-0000-0000-0000-000000000013", "name": "differs", "mode": "events",
                 "match": "path", "body": [{"text": "differs"}]}
                """.replace("EVENTS", variable("events")).replace("NAME", variable("name")).replace("N", label("n")))
                .replace("\"utf-8\"}", "\"iso-8859-1\"}");
        final byte[] same = concat("café ".getBytes(StandardCharsets.ISO_8859_1),
                "{\"n\": \"café\"}\n".getBytes(StandardCharsets.UTF_8));
        final byte[] differs = concat("cafe ".getBytes(StandardCharsets.ISO_8859_1),
                "{\"n\": \"café\"}\n".getBytes(StandardCharsets.UTF_8));

        assertThat(run(compile(config), same, Instrument.NONE)).isEqualTo("same\n");
        assertThat(run(compile(config), differs, Instrument.NONE)).isEqualTo("differs\n");
    }

    @Test
    void conditionsRefusingAMatchCutShortAtTheWindowsEdgeJudgeItAgainstMore() {
        // A window of 16: once the digits are taken, `word` reaches the edge with "abcde" and its
        // conditions refuse it. Judged against more it matches the whole word, which the conditions take;
        // decided there, `letter` would win with "a" and the output would be the window's size
        final String config = project("""
                {"id": "00000000-0000-0000-0000-000000000012", "name": "digits", "mode": "lines",
                 "match": {"regex": {"pattern": "(\\\\d+);"}}, "body": [{"text": "D;"}]},
                {"id": "00000000-0000-0000-0000-000000000013", "name": "word", "mode": "lines",
                 "match": {"regex": {"pattern": "([a-z]+)"}},
                 "conditions": {"test": {"eq": {"left": {"ref": GROUP1}, "right": {"value": "abcdefgh"}}}},
                 "body": [{"text": "W"}, {"value-of": GROUP1}, {"text": ";"}]},
                {"id": "00000000-0000-0000-0000-000000000014", "name": "letter", "mode": "lines",
                 "match": {"regex": {"pattern": "([a-z])"}},
                 "body": [{"text": "L"}, {"value-of": GROUP1}, {"text": ";"}]},
                {"id": "00000000-0000-0000-0000-000000000015", "name": "semicolon", "mode": "lines",
                 "match": {"regex": {"pattern": ";"}}, "body": []}
                """).replace("\"buffer-size\": 4096", "\"buffer-size\": 16");
        assertThat(run(config, "0123456789;abcdefgh;")).isEqualTo("D;Wabcdefgh;");
    }

    @Test
    void anEaterAfterRefusingConditionsReadsTheCountTheLastWinnerLeft() {
        // On the second line kv takes keep=1, counting 1, and refuses drop=2: deciding that changes
        // nothing, so the eater reads kv's 1, not the line's 2
        final String config = tokens("strict", KEEP).replace("""
                 "body": [{"text": "O"}, {"value-of": GROUP1}, {"text": ";"}]}""".replace("GROUP1", group(1)), """
                 "consume": true,
                 "body": [{"text": "E#"}, {"value-of": {"parts": [{"function": {"name": "matchCount"}}]}},
                          {"text": ";"}]}""");
        assertThat(run(config, "x;\nkeep=1;drop=2;\n")).isEqualTo("E#1;\nK1#1;E#1;\n");
    }

    @Test
    void conditionsReadingTheirOwnCaptureOrDeclarationAreRefused() {
        // Both are bound once the conditions have taken the match: read there, they are the last match's
        final String reads = "{\"test\": {\"eq\": {\"left\": {\"ref\": " + variable("NAME") + "},"
                             + " \"right\": {\"value\": \"keep\"}}}}";
        final String captured = tokens("strict", reads.replace("NAME", "key")).replace(
                "\"name\": \"kv\", \"mode\": \"m\",",
                "\"name\": \"kv\", \"mode\": \"m\", \"declarations\": [{\"name\": \"key\", \"type\": \"scalar\"}],"
                + " \"captures\": [{\"name\": \"key\", \"select\": {\"group\": 1}}],");
        assertThatThrownBy(() -> compile(captured))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'kv' reads 'key' in its conditions, but its captures and declarations are bound"
                            + " only once the conditions have taken the match, so it would read the last match's: read"
                            + " the group or the field itself");
        final String declared = tokens("strict", reads.replace("NAME", "seen")).replace(
                "\"name\": \"kv\", \"mode\": \"m\",",
                "\"name\": \"kv\", \"mode\": \"m\", \"declarations\": [{\"name\": \"seen\", \"type\": \"scalar\"}],");
        assertThatThrownBy(() -> compile(declared))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'kv' reads 'seen' in its conditions,");
    }

    /// A template's parameters are bound on its entry, once the conditions have taken the match: read
    /// there they would be the caller's, so they are refused, as an XSLT match pattern cannot read a
    /// template's parameter (design 52 F1)
    @Test
    void conditionsReadingTheirTemplatesParameterAreRefused() {
        final String reads = "{\"test\": {\"eq\": {\"left\": {\"ref\": " + variable("depth") + "},"
                             + " \"right\": {\"value\": \"0\"}}}}";
        final String config = tokens("strict", reads).replace(
                "\"name\": \"kv\", \"mode\": \"m\",",
                "\"name\": \"kv\", \"mode\": \"m\", \"param\": [{\"name\": \"depth\", \"default\": \"0\"}],");
        assertThatThrownBy(() -> compile(config))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'kv' reads its parameter 'depth' in its conditions, but its parameters are"
                            + " bound only once the conditions have taken the match, so it would read the caller's:"
                            + " test the parameter in the body, as an XSLT match pattern cannot read a template's"
                            + " parameter either");
    }

    @Test
    void aLetThatWritesIsRefused() {
        assertThatThrownBy(() -> compile(tokens("strict", "{\"let\": [{\"text\": \"x\"}], \"test\": "
                                                          + KEEP.substring(9))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'kv' lets text in its conditions, which is no function: conditions can neither"
                            + " write nor change anything, and their let binds names with pure functions");
        assertThatThrownBy(() -> compile(tokens("strict", "{\"let\": [{\"upper-case\": {\"select\": ["
                                                          + group(1) + "]}}], \"test\": " + KEEP.substring(9))))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'kv' lets upper-case in its conditions, which binds no name, and so"
                                        + " writes:");
    }

    @Test
    void aLetCallingAnImpureFunctionOrAReaderIsRefused() {
        final String let = "{\"let\": [{\"call\": {\"function\": \"FN\", \"select\": [" + group(1) + "],"
                           + " \"name\": \"x\"}}], \"test\": " + KEEP.substring(9);
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(tokens("strict", let.replace("FN",
                "fetch"))), IMPURE))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'kv' lets call in its conditions, calling 'fetch', which is impure:");
        final String read = let.replace("{\"call\": {\"function\": \"FN\"", "{\"read\": {\"format\": \"json\"");
        assertThatThrownBy(() -> compile(tokens("strict", read)))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'kv' lets read in its conditions, a reader, whose events only an"
                                        + " apply-templates dispatches or a for-each walks:");
        // A function that reads the run's context and changes nothing is allowed
        assertThat(Shapeshifter.compile(ProjectReader.read(tokens("strict",
                "{\"let\": [{\"call\": {\"function\": \"clock\", \"select\": [], \"name\": \"x\"}}], \"test\": "
                + KEEP.substring(9))), IMPURE).templates()).isNotEmpty();
    }

    // Each line's tokens dispatched into mode `m` by the strategy given: `kv`'s conditions compare its
    // key with `last`, which the line declares and `kv` itself writes, and `other` writes it too,
    // itself or through the named template it calls, or dispatches its token back into `m`, where
    // `kv` writes it; or `kv`'s conditions compare its key with the last of `seen`, and `other` appends
    // to it; or `kv`'s conditions read how many keys `by_key` holds, and `other` appends to a list in it;
    // or `kv`'s conditions read both `last` and `seen`, and `other` writes both; or `other` writes a
    // `last` of its own, its loop's or its parameter
    private static List<Message> written(final String dispatch, final String how) {
        final String write = "{\"variable\": {\"name\": \"last\", \"body\": [{\"value-of\": GROUP1}]}}";
        final String writes = switch (how) {
            case "itself" -> write;
            case "called" -> "{\"call-template\": {\"name\": \"remember\", \"with-param\": []}}";
            case "nested" -> "{\"apply-templates\": {\"select\": GROUP1, \"mode\": \"m\", \"dispatch\": \"DISPATCH\"}}";
            case "through" -> "{\"append\": {\"target\": {\"parts\": [{\"get\": {\"of\": \"by_key\","
                              + " \"key\": GROUP1}}]}, \"select\": GROUP1}}";
            case "both" -> write + ", {\"append\": {\"name\": \"seen\", \"select\": GROUP1}}";
            case "loop" -> "{\"for-each\": {\"select\": \"seen\", \"as\": \"last\", \"body\": [" + write + "]}}";
            default -> "{\"append\": {\"name\": \"seen\", \"select\": GROUP1}}";
        };
        final String read = switch (how) {
            case "appended" -> "SEEN";
            case "through" -> "{\"parts\": [{\"size\": {\"of\": \"by_key\"}}]}";
            default -> "LAST";
        };
        final String compare = "{\"eq\": {\"left\": {\"ref\": GROUP1}, \"right\": {\"ref\": READ}}}";
        final String conditions = "{\"test\": " + ("both".equals(how)
                ? "{\"and\": [" + compare.replace("READ", "LAST") + ", " + compare.replace("READ", "SEEN") + "]}"
                : compare.replace("READ", read)) + "}";
        return compile(project("""
                {"id": "00000000-0000-0000-0000-000000000002", "name": "line", "mode": "lines",
                 "declarations": [{"name": "last", "type": "scalar"}, {"name": "seen", "type": "list"},
                                  {"name": "by_key", "type": "map"}],
                 "match": {"regex": {"pattern": "([^\\\\n]*)\\\\n"}},
                 "body": [{"apply-templates": {"select": GROUP1, "mode": "m", "dispatch": "DISPATCH"}}]},
                {"id": "KV", "name": "kv", "mode": "m",
                 "match": {"regex": {"pattern": "(\\\\w+)=(\\\\w+);"}}, "conditions": CONDITIONS,
                 "body": [WRITE, {"value-of": GROUP2}]},
                {"id": "00000000-0000-0000-0000-000000000011", "name": "other", "mode": "m",PARAM
                 "match": {"regex": {"pattern": "([^;]*);"}},
                 "body": [WRITES]},
                {"id": "00000000-0000-0000-0000-000000000012", "name": "remember", "body": [WRITE]}
                """.replace("CONDITIONS", conditions)
                .replace("PARAM", "param".equals(how) ? " \"param\": [{\"name\": \"last\", \"default\": \"\"}]," : "")
                .replace("WRITES", "param".equals(how) ? write : writes)
                .replace("WRITE", write)
                .replace("DISPATCH", dispatch)
                .replace("LAST", variable("last"))
                .replace("SEEN", "{\"parts\": [{\"last\": {\"of\": \"seen\"}}]}"))).warnings();
    }

    /// Design 51 M13: under `any`, conditions reading a variable a sibling writes are warned of, naming
    /// both, whether the sibling writes it itself, through a template it calls, by changing it or
    /// something reached through it, or through the reader's own matches nested in its body, which
    /// write in the sibling's turn; what the template writes itself at its own level is not.
    @ParameterizedTest
    @CsvSource({"itself, last", "called, last", "appended, seen", "through, by_key", "nested, last"})
    void underAnyConditionsReadingWhatASiblingWritesAreWarnedOfNamingBoth(final String how, final String name) {
        assertThat(written("any", how)).singleElement().satisfies(message -> {
            assertThat(message.severity()).isEqualTo(Severity.WARNING);
            assertThat(message.text()).startsWith("The conditions of template 'kv' read '" + name + "', which template"
                                                  + " 'other' writes, in mode 'm', dispatched with any:");
        });
    }

    /// One warning for each sibling, naming every variable it writes that the conditions read.
    @Test
    void underAnyASiblingWritingSeveralNamesIsOneWarningNamingThemAll() {
        assertThat(written("any", "both")).singleElement().satisfies(message -> assertThat(message.text())
                .startsWith("The conditions of template 'kv' read 'last', 'seen', which template 'other' writes,"));
    }

    /// A name the sibling declares in place, its loop's `as` or its parameter, is its own, and what it
    /// writes there is no variable the conditions read (design 51 §11.4 4d-5).
    @ParameterizedTest
    @CsvSource({"loop", "param"})
    void underAnyWhatASiblingWritesToItsOwnNamesIsNotWarnedOf(final String how) {
        assertThat(written("any", how)).isEmpty();
    }

    /// Classify runs every template on the one content, in list order by design, and is not warned.
    @Test
    void underClassifyConditionsReadingWhatASiblingWritesAreNotWarnedOf() {
        for (final String how : List.of("itself", "called", "appended", "through", "nested")) {
            assertThat(written("classify", how)).as(how).isEmpty();
        }
    }

    /// The conditions' let binds names of its own, so two siblings under `any` that each bind one of the
    /// same name, and read it, share nothing to be warned of.
    @Test
    void underAnyTheNamesConditionsBindThemselvesAreNoSiblingsToWarnOf() {
        final String conditions = """
                {"let": [{"substring": {"select": [GROUP1], "start": 1, "length": 2, "name": "prefix"}}],
                 "test": {"eq": {"left": {"ref": PREFIX}, "right": {"value": "VALUE"}}}}
                """.replace("GROUP1", group(1)).replace("PREFIX", variable("prefix"));
        final String config = tokens("any", conditions.replace("VALUE", "ke"))
                .replace("\"pattern\": \"([^;]*);\"}}", "\"pattern\": \"([^;]*);\"}}, \"conditions\": "
                                                       + conditions.replace("VALUE", "dr"));

        assertThat(compile(config).warnings()).isEmpty();
        assertThat(run(config, "keep=1;drop=2;kept=3;\n")).isEqualTo("K1#1;Odrop=2;K3#2;\n");
    }

    /// Strict, lax and lexer levels go in data order, and what the sibling wrote is the record before's.
    @ParameterizedTest
    @CsvSource({"strict", "lax", "lexer"})
    void inDataOrderConditionsReadingWhatASiblingWritesAreNotWarnedOf(final String dispatch) {
        for (final String how : List.of("itself", "called", "appended", "through", "nested")) {
            assertThat(written(dispatch, how)).as(how).isEmpty();
        }
    }

    // The document as given, at the source's `any`, over the default mode, where
    // `kv`'s conditions compare its key with `last` and `other` takes any token
    private static List<Message> fromTheDocument(final String document, final String other) {
        return compile("""
                {"name": "conditions", "version": 5,
                 "source": {"dispatch": "any", "buffer-size": 4096, "ignore-errors": true, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "declarations": [{"name": "last", "type": "scalar"}, {"name": "file", "type": "bytes"}],
                   DOCUMENT},
                  {"id": "KV", "name": "kv",
                   "match": {"regex": {"pattern": "(\\\\w+)=(\\\\w+);"}},
                   "conditions": {"test": {"eq": {"left": {"ref": GROUP1}, "right": {"ref": LAST}}}},
                   "body": [{"value-of": GROUP2}]},
                  {"id": "00000000-0000-0000-0000-000000000011", "name": "other",
                   "match": {"regex": {"pattern": "([^;]*);"}},
                   "body": [OTHER]}
                 ]}
                """.replace("DOCUMENT", document)
                .replace("OTHER", other)
                .replace("KV", KV)
                .replace("GROUP1", group(1))
                .replace("GROUP2", group(2))
                .replace("LAST", variable("last"))).warnings();
    }

    /// The document template runs once, before any level, so it is no template's sibling: setting a
    /// variable there before dispatching, and a sibling's dispatching back into the document's mode
    /// with any, are not warned of.
    @Test
    void underAnyTheDocumentTemplateIsNoSiblingToWarnOf() {
        final String document = """
                "body": [{"variable": {"name": "last", "body": [{"text": "none"}]}},
                         {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                              "dispatch": "strict"}}]""";

        assertThat(fromTheDocument(document, "{\"apply-templates\": {\"select\": " + group(1) + "}}"))
                .isEmpty();
    }

    /// Any need not be said where it is meant: a dispatch that says nothing inherits the source's.
    /// The input itself is dispatched strict, as it must be; `other` writes `last` and dispatches its
    /// token back into the default mode, saying nothing, so with any.
    @Test
    void underAnyInheritedFromTheSourceConditionsAreWarnedOf() {
        final String writesAndDispatches = "{\"variable\": {\"name\": \"last\", \"body\": [{\"value-of\": "
                                           + group(1) + "}]}}, {\"apply-templates\": {\"select\": " + group(1) + "}}";
        assertThat(fromTheDocument(STRICT_DOCUMENT, writesAndDispatches)).singleElement()
                .satisfies(message -> assertThat(message.text())
                        .startsWith("The conditions of template 'kv' read 'last', which template 'other' writes"));
    }

    /// A stream root sends nothing to the default mode at the source's dispatch: what reaches it is
    /// its own dispatches', here strict, though they sit where the plan does not look for them.
    @Test
    void aStreamRootsStrictDispatchLeavesTheDefaultModeUnwarned() {
        final String document = """
                "captures": [{"name": "file", "select": {"group": 0}}],
                "body": [{"if": {"test": {"ne": {"left": {"ref": {"parts": [{"size": {"of": "file"}}]}},
                                                 "right": {"value": "0"}}},
                                 "then": [{"apply-templates": {"select": FILE, "dispatch": "strict"}}]}}]"""
                .replace("FILE", variable("file"));
        final String write = "{\"variable\": {\"name\": \"last\", \"body\": [{\"value-of\": " + group(1) + "}]}}";

        assertThat(fromTheDocument(document, write)).isEmpty();
        // Dispatched with any, held in memory, the same templates are warned of
        final String held = document.replace("strict", "any")
                .replace(variable("file"), "{\"parts\": [{\"bytes\": {\"of\": \"file\", \"limit\": 1000}}]}");
        assertThat(fromTheDocument(held, write)).singleElement()
                .satisfies(message -> assertThat(message.text())
                        .startsWith("The conditions of template 'kv' read 'last', which template 'other' writes"));
        // Any is refused the input not held, however deep its apply-templates sits (design 54 R2-5)
        assertThatThrownBy(() -> fromTheDocument(document.replace("strict", "any"), write))
                .isInstanceOf(ConfigException.class)
                .hasMessageStartingWith("Template 'source' dispatches the input with any, which works over its "
                                        + "content whole");
    }

    @Test
    void theDocumentsTemplateAndANamedTemplateAreRefusedConditions() {
        final String document = tokens("strict", KEEP).replace("\"match\": \"source\"",
                "\"match\": \"source\", \"conditions\": " + KEEP);
        assertThatThrownBy(() -> compile(document))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' has conditions, but it is the document's template, matched once, and has"
                            + " no match for conditions to test");
        // A template with no match is called by name
        final String named = tokens("strict", KEEP).replace("\"match\": {\"regex\": {\"pattern\": \"([^;]*);\"}}",
                "\"conditions\": " + KEEP);
        assertThatThrownBy(() -> compile(named))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'other' has conditions, but no match for them to test: it is called by name");
    }

    private static byte[] concat(final byte[] a, final byte[] b) {
        final byte[] both = new byte[a.length + b.length];
        System.arraycopy(a, 0, both, 0, a.length);
        System.arraycopy(b, 0, both, a.length, b.length);
        return both;
    }
}
