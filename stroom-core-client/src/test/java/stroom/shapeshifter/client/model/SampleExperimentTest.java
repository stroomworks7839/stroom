/*
 * Copyright 2016 Crown Copyright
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

package stroom.shapeshifter.client.model;

import stroom.shapeshifter.client.component.Regex;
import stroom.shapeshifter.config.CaptureBinding;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.config.Template.MatchLimits;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The sample's experiment is the subject's match alone, at the root, under the document's source settings. */
class SampleExperimentTest {

    @Test
    void newTemplatesDoNotSkipTheirData() {
        // D36's eater, which the dialog calls "skip data": its matches are not counted, bind
        // nothing and write nothing, so a template made as one is invisible to the navigator.
        // It is a deliberate choice, never a default.
        assertThat(Templates.create("t", null, false).consume()).isFalse();
        final Template skipper = Templates.create("skip", null, true);
        final Project project = new Project("p", 3, null, List.of(skipper), null);
        assertThat(Templates.experiment(project, skipper).templates().get(0).consume())
                .as("nor is the sample's experiment, whatever the subject is").isFalse();
    }

    @Test
    void theExperimentKeepsTheMatchAndDropsEverythingThatWouldRunOrHold() {
        final Template rich = Templates.withBody(Templates.withLimits(Templates.withCaptures(
                Templates.withDeclarations(
                        Templates.withMatch(Templates.create("kv", "fields", false),
                                new MatchExpression.Regex("(?<k>\\w+)=(?<v>\\S+)", null, 0)),
                        List.of(new Declaration("k", Declaration.Type.SCALAR, null))),
                List.of(new CaptureBinding("k", new CaptureBinding.CaptureSource.Group(1), null))),
                new MatchLimits(1, 3, null)),
                List.of(new OutputNode.Text("x")));
        final Project project = new Project("p", 3, null, List.of(rich), null);

        final Project experiment = Templates.experiment(project, rich);

        assertThat(experiment.source()).isEqualTo(project.source());
        assertThat(experiment.templates()).hasSize(1);
        final Template bare = experiment.templates().get(0);
        assertThat(bare.id()).isEqualTo(rich.id());
        assertThat(bare.match()).isEqualTo(rich.match());
        assertThat(bare.consume()).as("never skipping: skipped bytes open no frame, and frames "
                                      + "are all the sample has").isFalse();
        assertThat(bare.mode()).as("at the root, whatever mode it had").isNull();
        assertThat(bare.guard()).isNull();
        assertThat(bare.matchLimits()).as("no limits: every match").isEqualTo(new MatchLimits(0, -1, null));
        assertThat(bare.declarations()).isEmpty();
        assertThat(bare.captures()).isEmpty();
        assertThat(bare.body()).isEmpty();
        // And it is a project the reader accepts, since that is how it travels.
        assertThat(ProjectText.parse(ProjectText.print(experiment)).templates().get(0).match()).isEqualTo(rich.match());
    }

    @Test
    void aJsonMatchIsTriedWithItsRouteAndFieldsAtTheRoot() {
        // Design 42 §9c, F3: what the trial keeps of a json match is the match whole, route and
        // fields, so the records it marks are the ones the template's own route reaches
        final MatchExpression json = new MatchExpression.Native.Json(Route.parse("people[*]"), List.of("name"));
        final Template person = Templates.withBody(
                Templates.withMatch(Templates.create("person", "people", false), json),
                List.of(new OutputNode.Text("x")));
        final Project project = new Project("p", 3, null, List.of(person), null);

        final Template bare = Templates.experiment(project, person).templates().get(0);

        assertThat(bare.match()).isEqualTo(json);
        assertThat(bare.mode()).as("at the root, where the sample is the input").isNull();
        assertThat(bare.body()).isEmpty();
        assertThat(ProjectText.parse(ProjectText.print(Templates.experiment(project, person)))
                .templates().get(0).match()).isEqualTo(json);
    }
}
