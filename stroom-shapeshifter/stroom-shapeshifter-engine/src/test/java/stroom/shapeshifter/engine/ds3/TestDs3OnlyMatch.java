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


package stroom.shapeshifter.engine.ds3;

import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.fixture.EngineHarness;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/// DS3's `onlyMatch`, migrated and run: the parent's count it names is DS3's own (design 51 M10).
///
/// DS3 hands a node's children the place of its match among every match its level made, whichever
/// sibling made it, the same to each of its groups, and 1 at the top, where nothing has matched.
/// Each case here is one where a count of the parent template's own matches, or a frame a nested
/// level overwrote, said otherwise; the expected output is read off `DS3Parser.process`.
class TestDs3OnlyMatch {

    /// The rows' parent's place counts the header before them: the first row is the level's
    /// second match, so its words are the ones taken.
    @Test
    void theParentsPlaceCountsEveryMatchItsLevelMade() {
        final String out = run("""
                <regex pattern="^H:([^\\n]*)\\n" maxMatch="1">
                  <data name="h" value="$1"/>
                </regex>
                <regex pattern="^R:([^\\n]*)\\n">
                  <group value="$1">
                    <regex pattern="([a-z]+) ?" onlyMatch="2">
                      <data name="w" value="$1"/>
                    </regex>
                  </group>
                </regex>""", "H:x\nR:aa bb\nR:cc dd\n", 1);
        assertThat(out).contains("value=\"aa\"", "value=\"bb\"").doesNotContain("value=\"cc\"", "value=\"dd\"");
    }

    /// The second group is offered at the parent's place, not where the first group's level left
    /// the count.
    @Test
    void everyGroupOfAMatchIsAtTheSamePlace() {
        final String out = run("""
                <regex pattern="^([a-z ]+);([a-z ]+)\\n">
                  <group value="$1">
                    <regex pattern="([a-z]+) ?">
                      <data name="a" value="$1"/>
                    </regex>
                  </group>
                  <group value="$2">
                    <regex pattern="([a-z]+) ?" onlyMatch="1">
                      <data name="b" value="$1"/>
                    </regex>
                  </group>
                </regex>""", "x y z;p q\nm;n\n", 1);
        assertThat(out).contains("name=\"b\" value=\"p\"", "name=\"b\" value=\"q\"")
                .doesNotContain("name=\"b\" value=\"n\"");
    }

    /// At the top, every attempt is at the first place, so a node there that names it always runs.
    @Test
    void theTopLevelIsAtTheFirstPlace() {
        final String out = run("""
                <split delimiter="\\n" onlyMatch="1">
                  <data name="l" value="$1"/>
                </split>""", "a\nb\n");
        assertThat(out).contains("value=\"a\"", "value=\"b\"");
    }

    /// DS3 reads any number, and a place below the first is one no match is ever at: dropped, and a
    /// node that names nothing else is left out, as DS3 never tries it.
    @Test
    void placesBelowTheFirstAreDroppedAndANodeWithNoneLeftIsLeftOut() {
        final Project project = Ds3Migration.importXml(config("""
                <split delimiter="\\n">
                  <regex pattern="(\\\\w+)" onlyMatch="0,2">
                    <data name="kept" value="$1"/>
                  </regex>
                  <regex pattern="(\\\\d+)" onlyMatch="0,-1">
                    <data name="never" value="$1"/>
                  </regex>
                </split>"""));
        final List<Template> regexes = project.templates().stream()
                .filter(template -> template.match() instanceof MatchExpression.Regex)
                .toList();
        assertThat(regexes).hasSize(1);
        assertThat(regexes.getFirst().matchLimits())
                .isEqualTo(new Template.MatchLimits(0, -1, Set.of(2), true));
        // What the left-out node would have taken goes to its siblings, as in DS3
        assertThat(run("""
                <regex pattern="^(\\\\d+)\\n" onlyMatch="0">
                  <data name="never" value="$1"/>
                </regex>
                <regex pattern="^([^\\n]*)\\n">
                  <data name="line" value="$1"/>
                </regex>""", "12\nab\n"))
                .contains("name=\"line\" value=\"12\"", "name=\"line\" value=\"ab\"")
                .doesNotContain("never");
    }

    private static String config(final String expressions) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <dataSplitter xmlns="data-splitter:3" version="3.0">
                %s
                </dataSplitter>
                """.formatted(expressions);
    }

    private static String run(final String expressions, final String input) {
        return run(expressions, input, 0);
    }

    // The content of a match where the template is at none of its parent's places is reported as
    // unmatched, once for each such match, as DS3 reports it
    private static String run(final String expressions, final String input, final int unmatched) {
        final EngineHarness.Outcome outcome =
                EngineHarness.runDs3(config(expressions), input.getBytes(StandardCharsets.UTF_8));
        assertThat(outcome.messages()).hasSize(unmatched)
                .allSatisfy(message -> assertThat(message.toString()).contains("Unmatched"));
        return new String(outcome.output(), StandardCharsets.UTF_8);
    }
}
