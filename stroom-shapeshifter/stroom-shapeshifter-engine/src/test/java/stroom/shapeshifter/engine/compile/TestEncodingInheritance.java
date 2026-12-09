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

import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.format.json.JsonFormat;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/// What each template reads where it declares nothing: every encoding it can be handed text in,
/// settled over the dispatch graph (design 50's encoding review, step C).
class TestEncodingInheritance {

    private static final String LATIN = "iso-8859-1";

    @Test
    void aTemplateReadsTheEncodingOfTheRowThatHandsItText() {
        assertThat(reads(LATIN, row("row", "utf-8", "inner"), plain("inner", "inner")))
                .containsEntry("row", List.of(Encoding.UTF_8))
                .containsEntry("inner", List.of(Encoding.UTF_8));
    }

    @Test
    void aTemplateHandedTwoEncodingsReadsBothTheRunsFirst() {
        assertThat(reads(LATIN, row("unicode", "utf-8", "inner"), row("latin", null, "inner"),
                plain("inner", "inner")))
                .containsEntry("inner", List.of(Encoding.LATIN_1, Encoding.UTF_8));
    }

    @Test
    void whatATemplateIsHandedItHandsOn() {
        assertThat(reads(LATIN, row("row", "utf-8", "middle"), applying("middle", "middle", "deeper"),
                plain("deeper", "deeper")))
                .containsEntry("deeper", List.of(Encoding.UTF_8));
    }

    @Test
    void aModeThatDispatchesIntoItselfIsSettled() {
        assertThat(reads(LATIN, row("row", "utf-8", "nested"), applying("nested", "nested", "nested")))
                .containsEntry("nested", List.of(Encoding.UTF_8));
    }

    @Test
    void aTemplateCalledByNameIsHandedItsCallersText() {
        final String calling = """
                {"id": "ID", "name": "row", "encoding": "utf-8", "match": {"regex": {"pattern": "x"}},
                 "body": [{"call-template": {"name": "helper"}}]}""";
        assertThat(reads(LATIN, calling, plain("helper", "helpers")))
                .containsEntry("helper", List.of(Encoding.UTF_8));
    }

    @Test
    void aRawRowsFieldIsReadInTheRunsEncoding() {
        assertThat(reads(LATIN, row("row", "raw", "inner"), plain("inner", "inner")))
                .containsEntry("row", List.of(Encoding.RAW))
                .containsEntry("inner", List.of(Encoding.LATIN_1));
    }

    @Test
    void aTemplateNothingHandsTextReadsTheRunsEncoding() {
        assertThat(reads(LATIN, row("row", "utf-8", "elsewhere"), plain("lonely", "unused")))
                .containsEntry("lonely", List.of(Encoding.LATIN_1));
    }

    @Test
    void theRootsAreHandedTheInputAsTheRunReadsItWhateverTheDocumentDeclares() {
        final String document = """
                {"id": "ID", "name": "document", "encoding": "utf-8", "match": "source",
                 "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "rows"}}]}""";
        assertThat(reads(LATIN, document, plain("row", "rows")))
                .containsEntry("document", List.of(Encoding.UTF_8))
                .containsEntry("row", List.of(Encoding.LATIN_1));
    }

    @Test
    void theRootsAreHandedTheInputByTheRunWhereNoTemplateMatchesIt() {
        final String root = """
                {"id": "ID", "name": "root", "match": {"regex": {"pattern": "x"}}, "body": []}""";
        assertThat(reads(LATIN, root, row("unicode", "utf-8", null)))
                .containsEntry("root", List.of(Encoding.LATIN_1));
    }

    @Test
    void aRecordTemplateHandsOnItsFieldsAsTheReadersUtf8() {
        final String reading = """
                {"id": "ID", "name": "row", "match": {"regex": {"pattern": "x"}},
                 "body": [{"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                    "name": "events"}},
                          {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                   "mode": "items"}}]}""";
        final String item = """
                {"id": "ID", "name": "item", "mode": "items", "match": {"record": {"fields": ["v"]}},
                 "body": [{"apply-templates": {"select": {"parts": [{"capture": {"label": "v"}}]},
                   "mode": "inner"}}]}""";
        assertThat(reads(LATIN, reading, item, plain("inner", "inner")))
                .containsEntry("item", List.of(Encoding.LATIN_1))
                .containsEntry("inner", List.of(Encoding.UTF_8));
    }

    @Test
    void aReadHandsRecordsNotText() {
        final String reading = """
                {"id": "ID", "name": "row", "encoding": "utf-8", "match": {"regex": {"pattern": "x"}},
                 "body": [{"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                                    "name": "events"}},
                          {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]},
                   "mode": "items"}}]}""";
        final String item = """
                {"id": "ID", "name": "item", "mode": "items", "match": {"record": {"fields": ["v"]}},
                 "body": []}""";
        assertThat(reads(LATIN, reading, item)).containsEntry("item", List.of(Encoding.LATIN_1));
        assertThat(handers(LATIN, reading, item)).containsEntry("item", List.of());
    }

    @Test
    void aReadersDispatchHandsRecordsNotText() {
        // Its events are records, as a read's are (design 51 step 3b)
        final String reading = """
                {"id": "ID", "name": "row", "encoding": "utf-8", "match": {"regex": {"pattern": "x"}},
                 "body": [{"call": {"function": "json", "select": [{"parts": [{"capture": {"group": 0}}]}],
                   "name": "events"}},
                  {"apply-templates": {"select": {"parts": [{"capture": {"var_id": "events"}}]}, "mode": "items"}}]}""";
        final String item = """
                {"id": "ID", "name": "item", "mode": "items", "match": {"record": {"fields": ["v"]}},
                 "body": []}""";
        assertThat(reads(LATIN, reading, item)).containsEntry("item", List.of(Encoding.LATIN_1));
        assertThat(handers(LATIN, reading, item)).containsEntry("item", List.of());
    }

    @Test
    void asciiIsAReadingOfItsOwn() {
        assertThat(reads("us-ascii", row("unicode", "utf-8", "inner"), row("plain", null, "inner"),
                plain("inner", "inner")))
                .containsEntry("inner", List.of(Encoding.ASCII, Encoding.UTF_8));
    }

    // Each template's readings by name, settled over a project of the templates given
    private static Map<String, List<Encoding>> reads(final String source, final String... templates) {
        final List<Template> list = templates(source, templates);
        final Encoding[][] reads = settle(source, list).reads();
        final Map<String, List<Encoding>> byName = new LinkedHashMap<>();
        for (int i = 0; i < reads.length; i++) {
            byName.put(list.get(i).name(), Arrays.asList(reads[i]));
        }
        return byName;
    }

    // The names of the templates that hand each template text, by its name, "the run" for the run
    private static Map<String, List<String>> handers(final String source, final String... templates) {
        final List<Template> list = templates(source, templates);
        final List<List<Integer>> handedBy = settle(source, list).handedBy();
        final Map<String, List<String>> byName = new LinkedHashMap<>();
        for (int i = 0; i < handedBy.size(); i++) {
            byName.put(list.get(i).name(), handedBy.get(i).stream()
                    .map(hander -> hander < 0 ? "the run" : list.get(hander).name())
                    .toList());
        }
        return byName;
    }

    // The templates of a configuration in the encoding given, each "ID" made an id
    private static List<Template> templates(final String source, final String... templates) {
        final List<String> numbered = new ArrayList<>();
        for (int i = 0; i < templates.length; i++) {
            numbered.add(templates[i].replace("\"ID\"",
                    "\"00000000-0000-0000-0000-%012d\"".formatted(i + 1)));
        }
        final Project project = ProjectReader.read("""
                {"name": "inheriting", "version": 5,
                 "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "%s"},
                 "templates": [%s]}
                """.formatted(source, String.join(",\n", numbered)));
        return project.templates();
    }

    // What the templates read, settled as a compile settles them, with JSON to read
    private static EncodingInheritance.Readings settle(final String source, final List<Template> list) {
        final Encoding[] declared = new Encoding[list.size()];
        for (int i = 0; i < declared.length; i++) {
            final String label = list.get(i).encoding();
            final Encoding named = label == null ? null : Encoding.fromLabel(label);
            declared[i] = named == Encoding.AUTO ? null : named;
        }
        return EncodingInheritance.settle(list, declared, Encoding.fromLabel(source),
                Reads.of(list, FormatRegistry.builder().register(new JsonFormat()).build()));
    }

    // A row of the root mode, declaring the encoding given or none, handing its group 1 to the mode
    // given, or to none
    private static String row(final String name, final String encoding, final String mode) {
        return """
                {"id": "ID", "name": "%s", %s "match": {"regex": {"pattern": "(x)"}}, "body": [%s]}"""
                .formatted(name, encoding == null ? "" : "\"encoding\": \"" + encoding + "\",",
                        mode == null ? "" : apply(mode));
    }

    // A template of the mode given that hands its whole content to another mode
    private static String applying(final String name, final String mode, final String into) {
        return """
                {"id": "ID", "name": "%s", "mode": "%s", "match": {"regex": {"pattern": "x"}}, "body": [%s]}"""
                .formatted(name, mode, apply(into));
    }

    // A template of the mode given that hands nothing on
    private static String plain(final String name, final String mode) {
        return """
                {"id": "ID", "name": "%s", "mode": "%s", "match": {"regex": {"pattern": "x"}}, "body": []}"""
                .formatted(name, mode);
    }

    private static String apply(final String mode) {
        return """
                {"apply-templates": {"select": {"parts": [{"capture": {"group": 1}}]}, "mode": "%s"}}"""
                .formatted(mode);
    }
}
