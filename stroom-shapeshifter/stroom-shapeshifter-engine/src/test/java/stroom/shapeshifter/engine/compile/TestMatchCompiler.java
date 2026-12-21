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
import stroom.shapeshifter.engine.fixture.FakeFormat;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.api.FormatRegistry;
import stroom.shapeshifter.format.api.Pick;
import stroom.shapeshifter.format.api.Projection;
import stroom.shapeshifter.format.api.RecordFormat;
import stroom.shapeshifter.format.api.RecordReader;
import stroom.shapeshifter.format.api.Records;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A path compiled (design 42 §2, design 51 §6.1): the fields the template reads, which are the
/// labels it names, and the reader a dispatch into its mode is made with by the registered format,
/// told those fields and the route the path picks.
class TestMatchCompiler {

    /// What each reader was made with, in the order the templates compiled.
    private static final String JSON = "{\"format\": \"json\"}";

    private final List<Route> matches = new ArrayList<>();
    private final List<List<String>> fields = new ArrayList<>();
    private final List<Boolean> images = new ArrayList<>();
    private final List<Boolean> records = new ArrayList<>();

    private final FormatRegistry formats = FormatRegistry.builder()
            .register(new FakeFormat("json", new FakeFormat.Readers() {
                @Override
                public RecordReader reader(final Route route, final Projection named, final boolean image) {
                    throw new IllegalStateException("read by its pick");
                }

                @Override
                public RecordReader reader(final Pick pick) {
                    matches.add(pick.route());
                    fields.add(pick.fields().names());
                    images.add(pick.image());
                    records.add(pick.record());
                    return stream -> new NoRecords();
                }
            }))
            .build();

    /// The document calling a reader on its input and dispatching its events into one path template:
    /// the reader's format and options as a read's JSON named them, the template's match and the rest
    /// of its object as given.
    private static String project(final String reader, final String match, final String rest) {
        final String read = reader.replace("{\"format\": ",
                "{\"select\": [{\"parts\": [{\"capture\": {\"group\": 0}}]}], \"name\": \"events\", \"format\": ");
        return """
                {"name": "records", "version": 5,
                 "source": {"buffer-size": 2000, "ignore-errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"read": %s},
                            {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]},
                                                 "mode": "records"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "people", "mode": "records",
                   "match": %s%s}]}
                """.formatted(read, match, rest);
    }

    /// [#project(String, String, String)] reading JSON.
    private static String project(final String match, final String rest) {
        return project(JSON, match, rest);
    }

    private static String label(final String label) {
        return "{\"value-of\": {\"parts\": [{\"capture\": {\"label\": \"" + label + "\"}}]}}";
    }

    private CompiledProject compile(final String json) {
        return Shapeshifter.compile(ProjectReader.read(json), FunctionRegistry.EMPTY, formats);
    }

    @Test
    void theFieldsReadAreTheLabelsNamedInTheOrderTheyAreFirstNamed() {
        // The body compiles before the captures, so its labels come first; a label named again is
        // the group it already is.
        final CompiledProject compiled = compile(project(JSON, "{\"path\": \"users[*]\"}",
                ", \"body\": [" + label("b") + ", " + label("a") + ", " + label("b") + "],"
                + " \"declarations\": [{\"name\": \"c\", \"type\": \"scalar\"}],"
                + " \"captures\": [{\"name\": \"c\", \"select\": {\"label\": \"c\"}}]"));

        assertThat(fields).containsExactly(List.of("b", "a", "c"));
        assertThat(matches).containsExactly(Route.parse("users[*]"));
        assertThat(compiled.templates()[1].match()).isInstanceOfSatisfying(CompiledMatch.Path.class,
                match -> assertThat(match.groupNames()).containsExactly(null, "b", "a", "c"));
    }

    @Test
    void aTemplateReadingNoFieldsGetsAReaderForNone() {
        compile(project("\"path\"", ", \"body\": [{\"text\": \"x\"}]"));

        assertThat(fields).containsExactly(List.of());
    }

    @Test
    void theReaderIsToldWhetherTheTemplateReadsGroupZero() {
        // Group 0 is the record itself (design 52 F3), built whole only where something reads it, by
        // a reference, a capture or a hand-on of the record whole; and an image that has to be made
        // is made only where image() reads it (design 42 §3)
        compile(project("\"path\"", ", \"body\": [" + label("a") + "]"));
        compile(project("\"path\"", ", \"body\": [{\"value-of\": {\"parts\": [{\"capture\": {\"group\": 0}}]}}]"));
        compile(project("\"path\"", ", \"body\": [{\"apply-templates\": {\"select\": {\"parts\": "
                                     + "[{\"capture\": {\"group\": 0}}]}, \"mode\": \"words\"}}],"
                                     + " \"declarations\": []"));
        compile(project("\"path\"", ", \"declarations\": [{\"name\": \"c\", \"type\": \"scalar\"}],"
                                     + " \"captures\": [{\"name\": \"c\", \"select\": {\"group\": 0}}]"));
        compile(project("\"path\"",
                ", \"body\": [{\"value-of\": {\"parts\": [{\"function\": {\"name\": \"image\"}}]}}]"));

        assertThat(records).containsExactly(false, true, true, true, false);
        assertThat(images).containsExactly(false, false, false, false, true);
    }

    @Test
    void aCallIsTakenToReadGroupZeroAndSoAreConditions() {
        // A callee's body runs against the caller's match, and is compiled on its own; a record
        // template's conditions are decided for each record (design 50 Q-P6), so what they read of
        // group 0 they read of the record.
        compile("""
                {"name": "records", "version": 5,
                 "source": {"buffer-size": 2000, "ignore-errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                      "name": "events"}},
                            {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]},
                                                 "mode": "records"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "people", "mode": "records",
                   "match": "path", "body": [{"call-template": {"name": "emit"}}]},
                  {"id": "00000000-0000-0000-0000-000000000003", "name": "emit",
                   "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}]}
                """);
        compile(project("\"path\"", ", \"conditions\": {\"test\": {\"eq\": {"
                        + "\"left\": {\"ref\": {\"parts\": [{\"capture\": {\"group\": 0}}]}, "
                        + "\"as\": \"string\"}, \"right\": {\"value\": \"x\", \"as\": \"string\"}}}}"
                        + ", \"body\": [" + label("a") + "]"));

        // The call is taken to read both, as the callee may; the conditions read the record
        assertThat(records).containsExactly(true, true);
        assertThat(images).containsExactly(true, false);
    }

    @Test
    void aTemplateBeforeARecordOneDoesNotLendItItsReadingOfGroupZero() {
        // What the template before it read is its own: the reading for a record template that reads
        // only a label is told it reads no image.
        compile("""
                {"name": "records", "version": 5,
                 "source": {"buffer-size": 2000, "ignore-errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                      "name": "events"}},
                            {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]},
                                                 "mode": "records"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "people", "mode": "records",
                   "match": "path", "body": [%s]}]}
                """.formatted(label("a")));

        assertThat(images).containsExactly(false);
    }

    @Test
    void aFormatWithNoReaderIsRefusedByName() {
        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(project("\"path\"", ""))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' reads with json, which is no format this build has");
    }

    @Test
    void aParquetReadGetsItsFormatsReaderToldTheFieldsTheTemplateReads() {
        // Design 42 §9d, 2b: the fields are members of what the route reaches, each order's sku
        // and qty here, so the reader decodes the orders column and those members of it
        final List<Route> parquet = new ArrayList<>();
        final List<List<String>> parquetFields = new ArrayList<>();
        final FormatRegistry both = FormatRegistry.builder()
                .register(new FakeFormat("json", (route, named, image) -> {
                    matches.add(route);
                    return stream -> new NoRecords();
                }))
                .register(new FakeFormat("parquet", (route, named, image) -> {
                    parquet.add(route);
                    parquetFields.add(named.names());
                    return stream -> new NoRecords();
                }))
                .build();

        Shapeshifter.compile(ProjectReader.read(project("{\"format\": \"parquet\"}",
                "{\"path\": \"orders[*]\"}",
                ", \"body\": [" + label("sku") + ", " + label("qty") + "]")), FunctionRegistry.EMPTY, both);

        assertThat(parquet).containsExactly(Route.parse("orders[*]"));
        assertThat(parquetFields).containsExactly(List.of("sku", "qty"));
        assertThat(matches).isEmpty();
    }

    @Test
    void whatTheFormatsCheckRefusesIsRefusedAtCompileNamingTheTemplate() {
        // Design 50 §14, 1a: a format checks what it is given; a format that takes no route here
        final FormatRegistry routeless = FormatRegistry.builder()
                .register(new RecordFormat() {
                    @Override
                    public String name() {
                        return "json";
                    }

                    @Override
                    public StreamSource.Access access() {
                        return StreamSource.Access.FORWARD;
                    }

                    @Override
                    public boolean takesRoute() {
                        return false;
                    }

                    @Override
                    public RecordReader reader(final List<Pick> picks, final Map<String, String> options) {
                        throw new AssertionError("a refused template was given a reader");
                    }
                })
                .build();

        assertThatThrownBy(() -> Shapeshifter.compile(ProjectReader.read(project(
                JSON, "{\"path\": \"users[*]\"}", "")), FunctionRegistry.EMPTY, routeless))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' dispatches 'events', read as json, to template 'people': The json"
                            + " format takes no route, and was given users[*]");
    }

    @Test
    void aParquetReadWithOnlyJsonRegisteredIsRefusedByName() {
        assertThatThrownBy(() -> compile(project("{\"format\": \"parquet\"}", "\"path\"", "")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'source' reads with parquet, which is no format this build has");
    }

    @Test
    void theNextTemplatesLabelsAreItsOwn() {
        // A record template's open table must not stay open for the template after it.
        assertThatThrownBy(() -> compile("""
                {"name": "records", "version": 5,
                 "source": {"buffer-size": 2000, "ignore-errors": false, "encoding": "utf-8"},
                 "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                   "body": [{"read": {"format": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                      "name": "events"}},
                            {"apply-templates": {"select": {"parts": [{"capture": {"var-id": "events"}}]},
                                                 "mode": "records"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "people", "mode": "records",
                   "match": "path", "body": [%s]},
                  {"id": "00000000-0000-0000-0000-000000000003", "name": "words", "mode": "words",
                   "match": {"regex": {"pattern": "[a-z]+"}}, "body": [%s]}]}
                """.formatted(label("a"), label("b"))))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("No label 'b' in this template's match; it has no labels");
    }

    /// A reading of nothing.
    private static final class NoRecords implements Records {

        @Override
        public int next(final TypedValue[] groups) {
            return END;
        }

        @Override
        public long start() {
            return NOWHERE;
        }

        @Override
        public long end() {
            return NOWHERE;
        }

        @Override
        public String problem() {
            return null;
        }

        @Override
        public void close() {
            // Nothing held.
        }
    }
}
