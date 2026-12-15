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

package stroom.shapeshifter.engine;

import stroom.shapeshifter.config.CaptureBinding;
import stroom.shapeshifter.config.CaptureBinding.CaptureSource;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.RefExpression.RefPart;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.fixture.FixtureLedger;
import stroom.shapeshifter.engine.fixture.FixtureLedger.Fixture;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The configuration model has to carry every configuration in the corpus, losslessly.
///
/// "Parses" is too weak a claim to be worth testing: a lenient reader parses anything and
/// quietly drops what it does not understand, and the result runs, wrongly. So each configuration
/// is read, written back out, and read again, and the two models must be equal. Anything the model
/// cannot represent disappears on the way out and the second read disagrees.
///
/// The reader is also strict — an unknown field is an error — which is the other half of the
/// same argument, and is checked here directly.
class ProjectReaderTest {

    @TestFactory
    List<DynamicTest> everyConfigurationRoundTrips() {
        final List<DynamicTest> tests = new ArrayList<>();
        for (final Fixture fixture : FixtureLedger.all()) {
            // A skipped fixture is never run, and its configuration may name a match the model
            // no longer has.
            if (fixture.status() == FixtureLedger.Status.SKIPPED) {
                continue;
            }
            final String path = switch (fixture.family()) {
                case NATIVE -> "native/" + fixture.name() + "/project.json";
                case PROJECTS -> "projects/" + fixture.name() + "/project.json";
                default -> null;
            };
            if (path != null) {
                tests.add(DynamicTest.dynamicTest(fixture.id(), () -> roundTrip(path)));
            }
        }
        assertThat(tests).as("the corpus must contain configurations to check").hasSize(64);
        return tests;
    }

    private static void roundTrip(final String path) {
        final Project first = ProjectReader.read(FixtureLedger.bytes(path));
        assertThat(first.templates()).as("%s has templates", path).isNotEmpty();

        final Project second = ProjectReader.read(ProjectReader.write(first));
        assertThat(second)
                .as("%s must survive a write and a second read unchanged", path)
                .isEqualTo(first);
    }

    /// The corpus is one big regression test for the reader, but it only proves what it contains.
    /// This is the shape of the format stated directly, so a change that breaks it fails here with
    /// a name rather than in a fixture with a diff.
    @Test
    void readsTheShapesTheFormatIsMadeOf() {
        final Project project = ProjectReader.read("""
                {
                  "name": "shapes",
                  "version": 3,
                  "source": {"buffer_size": 4096, "ignore_errors": true, "encoding": "utf-8"},
                  "templates": [
                    {
                      "id": "00000000-0000-0000-0000-000000000001",
                      "name": "root",
                      "match": "source",
                      "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                    "mode": "row"}}]
                    },
                    {
                      "id": "00000000-0000-0000-0000-000000000002",
                      "name": "row",
                      "mode": "row",
                      "declarations": [{"name": "key", "type": "scalar"},
                                       {"name": "old", "type": "scalar"},
                                       {"name": "prev", "type": "scalar"}],
                      "match": {"regex": {"pattern": "^(\\\\w+)=(\\\\d+)$",
                                          "flags": {"case_insensitive": true, "dot_all": false},
                                          "advance": 1}},
                      "match_limits": {"min_match": 1, "max_match": 5, "only_match": [1, 3]},
                      "captures": [
                        {"name": "key", "select": {"group": 1}},
                        {"name": "old", "select": {"select": {"parts": [
                            {"capture": {"var_id": "prev", "group": 2}}]}}}
                      ],
                      "body": [
                        {"text": "<row>"},
                        {"if": {"test": {"and": [{"exists": {"select": {"parts": []}}},
                                                {"not": {"exists": {"select": {"parts": []}}}}]},
                                "then": [{"trim": {"select": [{"parts": [{"text": " x "}]}]}}]}}
                      ]
                    }
                  ]
                }
                """);

        assertThat(project.source().bufferSize()).isEqualTo(4096);
        assertThat(project.templates()).hasSize(2);

        // A variant with no payload is a bare string, not an empty object.
        assertThat(project.templates().getFirst().match()).isInstanceOf(MatchExpression.Source.class);

        final Template row = project.templates().get(1);
        assertThat(row.match()).isEqualTo(
                new MatchExpression.Regex("^(\\w+)=(\\d+)$", new Template.RegexFlags(true, false), 1));
        assertThat(row.matchLimits().onlyMatch()).containsExactlyInAnyOrder(1, 3);

        // A capture reference reading another template's variable rather than this match's group.
        assertThat(row.captures().get(1).select()).isEqualTo(new CaptureSource.Select(
                new RefExpression(List.of(new RefPart.Capture("prev", 2, null)))));
    }

    /// Design 51 M10: whose count `only` reads, the parent's where `of` says so, read and written
    /// back the same.
    @Test
    void matchLimitsOfTheParentsCountAreReadAndWrittenAsOfParent() {
        final Project project = ProjectReader.read("""
                {"name": "x", "version": 5, "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "t", "mode": "m",
                   "match": {"regex": {"pattern": "a"}},
                   "match_limits": {"max_match": 2, "only_match": [2, 4], "of": "parent"}}]}
                """);

        final Template.MatchLimits limits = project.templates().get(0).matchLimits();
        assertThat(limits.ofParent()).isTrue();
        assertThat(limits.onlyMatch()).containsExactlyInAnyOrder(2, 4);
        assertThat(limits.maxMatch()).isEqualTo(2);
        assertThat(ProjectReader.write(project)).contains("\"of\":\"parent\"");
        assertThat(ProjectReader.read(ProjectReader.write(project))).isEqualTo(project);
        // Its own count, the default, is written as nothing
        assertThat(ProjectReader.write(ProjectReader.read(ProjectReader.write(project).replace(
                ",\"of\":\"parent\"", "")))).doesNotContain("\"of\"");
    }

    /// An `of` names the parent or nothing, and counts the parent's matches only for an `only`.
    @Test
    void matchLimitsOfAnythingButTheParentOrOfNoOnlyAreRefused() {
        assertThatThrownBy(() -> ProjectReader.read("""
                {"name": "x", "version": 5, "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "t", "mode": "m",
                   "match": {"regex": {"pattern": "a"}}, "match_limits": {"only_match": [1], "of": "self"}}]}
                """))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("of is \"parent\"");
        assertThatThrownBy(() -> ProjectReader.read("""
                {"name": "x", "version": 5, "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "t", "mode": "m",
                   "match": {"regex": {"pattern": "a"}}, "match_limits": {"max_match": 1, "of": "parent"}}]}
                """))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("need an only");
        // A named template is offered no match, so it has no parent's match to be at
        assertThatThrownBy(() -> ProjectReader.read("""
                {"name": "x", "version": 5, "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "t",
                   "match_limits": {"only_match": [1], "of": "parent"}}]}
                """))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("called by name");
    }

    @Test
    void rejectsWhatItDoesNotUnderstand() {
        assertThatThrownBy(() -> ProjectReader.read("{"))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("not valid JSON");

        assertThatThrownBy(() -> ProjectReader.read("""
                {"name": "x", "version": 3, "templates": [], "colour": "blue"}
                """))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("Unknown field 'colour'");

        assertThatThrownBy(() -> ProjectReader.read("""
                {"name": "x", "version": 3, "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "t", "match": {"telepathy": {}}}]}
                """))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("Unknown match expression: telepathy");
    }

    /// A template's guard is gone (design 51 step 4e): its test is the conditions' now, beside the
    /// match, and a configuration that still writes one is refused rather than run unconditionally.
    @Test
    void aGuardIsRefusedAsAnUnknownField() {
        assertThatThrownBy(() -> ProjectReader.read("""
                {"name": "x", "version": 3, "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "t", "mode": "m",
                   "guard": {"exists": {"select": {"parts": [{"text": "x"}]}}},
                   "match": {"regex": {"pattern": "x"}}}]}
                """))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Unknown field 'guard' in template");
    }

    /// A scalar where a list belongs is refused by name rather than read as no entries, and a
    /// JSON null where a choice belongs means "not said", the same as absence (design 27 phase 8).
    @Test
    void refusesTheWrongShapeByNameAndReadsNullAsAbsent() {
        assertThatThrownBy(() -> ProjectReader.read("""
                {"name": "x", "version": 3, "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "t", "match": "source",
                   "match_limits": {"only_match": 3}}]}
                """))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("Expected an array for 'only_match'");

        assertThatThrownBy(() -> ProjectReader.read("""
                {"name": "x", "version": 3, "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "t",
                   "match": {"parts": {"take": 1}}}]}
                """))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("Expected an array for 'parts'");

        assertThatThrownBy(() -> ProjectReader.read("""
                {"name": "x", "version": 3, "source": {"buffer_size": "big"}, "templates": []}
                """))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining(
                        "Expected a whole number for 'buffer_size' in source, but was string");

        assertThatThrownBy(() -> ProjectReader.read("""
                {"name": 5, "version": 3, "templates": []}
                """))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("Expected text for 'name' in project, but was number");

        final Project project = ProjectReader.read("""
                {"name": "x", "version": 3, "source": {"dispatch": null}, "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "t", "match": "source"}]}
                """);
        assertThat(project.source().dispatch()).as("a null dispatch inherits").isNull();
        final Project absent = ProjectReader.read("""
                {"name": "x", "version": 3, "source": {}, "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "t", "match": "source"}]}
                """);
        assertThat(absent.source().dispatch()).as("as an absent one does").isNull();
    }

    @Test
    void carriesAReferenceExpressionsParts() {
        final Project project = ProjectReader.read("""
                {"name": "x", "version": 3, "templates": [
                  {"id": "00000000-0000-0000-0000-000000000001", "name": "t",
                   "declarations": [{"name": "heading", "type": "list"}],
                   "match": "all",
                   "body": [{"value-of": {"parts": [
                     {"text": "["},
                     {"capture": {"var_id": "heading", "group": 1,
                                  "match_index": {"index": 1, "is_offset": true}}},
                     {"text": "]"}]}}]}]}
                """);

        final OutputNode.ValueOf valueOf = (OutputNode.ValueOf) project.templates()
                .getFirst().body().getFirst();
        assertThat(valueOf.select().parts()).containsExactly(
                new RefPart.Text("["),
                new RefPart.Capture("heading", 1, new RefExpression.MatchIndex(1, true, false, null, null)),
                new RefPart.Text("]"));
    }
}
