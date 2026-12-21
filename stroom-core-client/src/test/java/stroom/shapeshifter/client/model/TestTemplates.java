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

package stroom.shapeshifter.client.model;

import stroom.shapeshifter.config.Condition;
import stroom.shapeshifter.config.Conditions;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.Declaration.Type;
import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.Instruction;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.MatchExpression.Length;
import stroom.shapeshifter.config.PatternNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.config.Template.MatchLimits;
import stroom.shapeshifter.config.Template.ParamDecl;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTemplates {

    @Test
    void everyEditOfATemplateKeepsItsConditions() {
        // The conditions had no card until design 51 step 5b, so nothing the editor does may drop it
        final Conditions conditions = new Conditions(List.of(), new Condition.Compare(Condition.Compare.Op.EQ,
                new Condition.Operand(RefExpression.group(1), null, null),
                new Condition.Operand(null, new Condition.Literal.Text("keep"), null)));
        final Template t = new Template(ProjectText.newId(), "t", null, false, null, List.of(),
                new MatchExpression.Regex("(a)", null, 0), conditions, null, null, List.of(), null, false);

        assertThat(List.of(
                Templates.withMatch(t, new MatchExpression.Regex("(b)", null, 0)),
                Templates.withDeclarations(t, List.of()),
                Templates.withCaptures(t, List.of()),
                Templates.withLet(t, List.of()),
                Templates.withLimits(t, MatchLimits.unlimited()),
                Templates.withIdentity(t, "u", "m", false, List.of(), null, false),
                Templates.withRole(t, true),
                Templates.withBody(t, List.of())))
                .extracting(Template::conditions)
                .containsOnly(conditions);
    }

    @Test
    void aMatchMadeTheDocumentsOrACallsDropsItsConditions() {
        // The compiler refuses conditions on either, and the editor has no card to clear them until 5b
        final Conditions conditions = new Conditions(List.of(), new Condition.Compare(Condition.Compare.Op.EQ,
                new Condition.Operand(RefExpression.group(1), null, null),
                new Condition.Operand(null, new Condition.Literal.Text("keep"), null)));
        final Template t = new Template(ProjectText.newId(), "t", null, false, null, List.of(),
                new MatchExpression.Regex("(a)", null, 0), conditions, null, null, List.of(), null, false);

        assertThat(Templates.withMatch(t, new MatchExpression.Source()).conditions()).isNull();
        assertThat(Templates.withMatch(t, null).conditions()).as("no match is a named template's").isNull();
    }

    /// Design 51 M10: neither the document's template nor a called one has a parent's match to
    /// count, and the model or the compiler refuses one; what is left is the template's own count.
    @Test
    void aMatchMadeTheDocumentsOrACallsDropsACountOfItsParentsMatchesAndKeepsItsOwnLimits() {
        final MatchLimits parent = new MatchLimits(1, 3, Set.of(2), true);
        final Template t = new Template(ProjectText.newId(), "t", "m", false, null, List.of(),
                new MatchExpression.Regex("(a)", null, 0), null, parent, null, List.of(), null, false);

        assertThat(Templates.withMatch(t, new MatchExpression.Source()).matchLimits())
                .isEqualTo(new MatchLimits(1, 3, null));
        assertThat(Templates.withMatch(t, null).matchLimits()).isEqualTo(new MatchLimits(1, 3, null));
        assertThat(Templates.withMatch(t, new MatchExpression.Regex("(b)", null, 0)).matchLimits())
                .isEqualTo(parent);
    }

    private static Template template(final String name, final List<Declaration> declarations) {
        return new Template(ProjectText.newId(), name, null, false, null, declarations,
                new MatchExpression.Regex("a", null, 0), null, null, null, List.of(), null, false);
    }

    /// Conditions are decided before their template's own declarations and parameters are bound,
    /// which the engine refuses them: they are offered what other templates declare, the
    /// variables of whatever dispatched the template, its let's names and the functions
    /// (design 51 §6.3, design 52 F1).
    @Test
    void conditionsAreOfferedWhatOthersDeclareNotTheirOwnTemplates() {
        final Template document = template("document", List.of(new Declaration("depth", Type.SCALAR)));
        final Template node = new Template(ProjectText.newId(), "node", null, false,
                List.of(new ParamDecl("parent", null)), List.of(new Declaration("seen", Type.SET)),
                new MatchExpression.Regex("a", null, 0),
                new Conditions(List.of(new Instruction.Variable("near", List.of())),
                        new Condition.Exists(RefExpression.group(1))),
                null, null, List.of(), null, false);
        final Project project = new Project("p", 5, null, List.of(document, node), null);

        final List<String> names = Templates.conditionNames(project, node);

        assertThat(names).startsWith("depth", "near").doesNotContain("seen", "parent")
                .contains("matchCount()", "image()");
        assertThat(Templates.conditionNames(null, node)).startsWith("near");
    }

    @Test
    void aCaptureIsOfferedTheNamesDeclaredOnOtherTemplates() {
        // Rung 5 (design 46 §6.4a): `heading` is declared on the document and bound in
        // header_column, which declares nothing — the engine accepts it, so the editor offers it.
        final Template document = template("document", List.of(new Declaration("heading", Type.LIST)));
        final Template column = template("header_column", List.of());
        final Project project = new Project("p", 5, null, List.of(document, column), null);

        assertThat(Templates.declaredNames(project, column)).containsExactly("heading");
    }

    @Test
    void theListsAreTheDeclaredNamesThatHoldAList() {
        // Rung 5: heading on the document is a list, record_body on a record is not, and a
        // set or a map has no entry a match count says
        final Template document = template("document", List.of(
                new Declaration("heading", Type.LIST), new Declaration("seen", Type.SET)));
        final Template record = template("data_record", List.of(
                new Declaration("record_body", Type.SCALAR), new Declaration("cells", Type.LIST),
                new Declaration("heading", Type.LIST)));
        final Project project = new Project("p", 5, null, List.of(document, record), null);

        assertThat(Templates.declaredLists(project, record)).containsExactly("cells", "heading");
        assertThat(Templates.declaredLists(null, null)).isEmpty();
    }

    @Test
    void aSelectNamingAListIsOfferedWhichEntryItReads() {
        final List<String> lists = List.of("heading");
        // design 44 Q14: the nth of these goes with the nth of those
        assertThat(Templates.subscriptsAfter(lists, "heading", true))
                .containsExactly("[matchCount()]", "[index()]");
        assertThat(Templates.subscriptsAfter(lists, " heading ", true))
                .containsExactly("[matchCount()]", "[index()]");
    }

    @Test
    void indexIsOfferedOnlyWhereAnIterationSetsIt() {
        // Outside one, heading[index()] would read the first entry every time
        assertThat(Templates.subscriptsAfter(List.of("heading"), "heading", false))
                .containsExactly("[matchCount()]");
    }

    @Test
    void aSelectThatIsNotAListsPlainNameIsOfferedNothing() {
        final List<String> lists = List.of("heading");
        // Says which entry already
        assertThat(Templates.subscriptsAfter(lists, "heading[matchCount()]", true)).isEmpty();
        assertThat(Templates.subscriptsAfter(lists, "heading[2]", true)).isEmpty();
        // Not a list, or not a name
        assertThat(Templates.subscriptsAfter(lists, "record_body", true)).isEmpty();
        assertThat(Templates.subscriptsAfter(lists, "$1", true)).isEmpty();
        assertThat(Templates.subscriptsAfter(lists, "head", true)).isEmpty();
        assertThat(Templates.subscriptsAfter(lists, "", true)).isEmpty();
        assertThat(Templates.subscriptsAfter(lists, null, true)).isEmpty();
        // Two names joined are not one name
        assertThat(Templates.subscriptsAfter(lists, "heading heading", true)).isEmpty();
    }

    @Test
    void anOfferedSubscriptReadsBackAsTheMatchIndexItSays() {
        // What the offer writes is what the Select's own reader takes for a match index, so
        // taking it can never leave the card unsaveable
        for (final String subscript : Templates.subscriptsAfter(List.of("heading"), "heading", true)) {
            final String spelt = "heading" + subscript;
            assertThat(Instructions.ref(Instructions.read(spelt))).as(spelt).isEqualTo(spelt);
        }
    }

    @Test
    void theTemplatesOwnNamesComeFirstAndEachNameOnce() {
        final Template document = template("document", List.of(
                new Declaration("heading", Type.LIST), new Declaration("shared", Type.SCALAR)));
        final Template record = template("data_record", List.of(
                new Declaration("record_body", Type.SCALAR), new Declaration("shared", Type.SCALAR)));
        final Project project = new Project("p", 5, null, List.of(document, record), null);

        assertThat(Templates.declaredNames(project, record))
                .containsExactly("record_body", "shared", "heading");
    }

    @Test
    void nothingDeclaredAndNothingToAskAreBothEmpty() {
        final Template bare = template("bare", List.of());

        assertThat(Templates.declaredNames(new Project("p", 5, null, List.of(bare), null), bare)).isEmpty();
        assertThat(Templates.declaredNames(null, null)).isEmpty();
    }

    @Test
    void aTitleTakenLateKeepsWhatWasDoneToTheBodyMeanwhile() {
        // Design 47 §7.8, finding 1: the title is written onto the template as it is by then
        final Template was = template("pair", List.of());
        final Template retitled = Templates.withIdentity(was, "pairs", "kv", false,
                List.of(new ParamDecl("depth", "1")), "utf-8", true);
        final Template bodyChanged = Templates.withBody(was, List.of(new Instruction.Text("<pair/>")));

        final Template taken = Templates.withIdentityOf(bodyChanged, retitled);

        assertThat(taken.name()).isEqualTo("pairs");
        assertThat(taken.mode()).isEqualTo("kv");
        assertThat(taken.param()).containsExactly(new ParamDecl("depth", "1"));
        assertThat(taken.encoding()).isEqualTo("utf-8");
        assertThat(taken.ignoreErrors()).isTrue();
        assertThat(taken.body()).isEqualTo(bodyChanged.body());
        assertThat(taken.id()).isEqualTo(was.id());
    }

    @Test
    void theRoleIsNotPartOfAnIdentity() {
        final Template was = template("pair", List.of());
        final Template advanceOnly = Templates.withRole(was, true);

        assertThat(Templates.withIdentityOf(advanceOnly, was).consume()).isTrue();
        assertThat(Templates.sameIdentity(advanceOnly, was)).isTrue();
    }

    @Test
    void anIdentityIsTheSameUntilATitleFieldChanges() {
        final Template was = template("pair", List.of());

        assertThat(Templates.sameIdentity(Templates.withBody(was, List.of(new Instruction.Text("x"))), was))
                .isTrue();
        assertThat(Templates.sameIdentity(Templates.withIdentity(was, "other", null, false, null, null,
                false), was)).isFalse();
        assertThat(Templates.sameIdentity(Templates.withIdentity(was, "pair", "kv", false, null, null,
                false), was)).isFalse();
        assertThat(Templates.sameIdentity(Templates.withIdentity(was, "pair", null, false, null, "ascii",
                false), was)).isFalse();
    }

    @Test
    void aNameIsTakenOnlyByAnotherTemplate() {
        // Design 47 §7.8, finding 4: a call names a template, so two of a name cannot be told apart
        final Template pair = template("pair", List.of());
        final Template junk = template("junk_line", List.of());
        final Project project = new Project("p", 5, null, List.of(pair, junk), null);

        assertThat(Templates.nameTaken(project, "junk_line", pair.id())).isTrue();
        assertThat(Templates.nameTaken(project, "pair", pair.id())).isFalse();
        assertThat(Templates.nameTaken(project, "pairs", pair.id())).isFalse();
        assertThat(Templates.nameTaken(project, "pair", null)).isTrue();
        assertThat(Templates.nameTaken(null, "pair", null)).isFalse();
    }

    @Test
    void aRowSaysHowManyMatchesItsLimitAllows() {
        // Design 47 §7.3, ruled 2026-11-19: what tells apart two templates with one pattern
        assertThat(Templates.limitNote(limited(new MatchLimits(0, 1, null)))).isEqualTo("first only");
        assertThat(Templates.limitNote(limited(new MatchLimits(0, 3, null)))).isEqualTo("at most 3");
        assertThat(Templates.limitNote(limited(MatchLimits.unlimited()))).isNull();
        assertThat(Templates.limitNote(limited(null))).isNull();
        // The fewest and the only matches are not how many: the strip says those
        assertThat(Templates.limitNote(limited(new MatchLimits(2, MatchLimits.UNLIMITED, Set.of(1))))).isNull();
    }

    @Test
    void aNameNoTemplateDeclaresIsOfferedToBeDeclared() {
        // Design 47 I: a variable naming record_body, which nothing declares yet
        final List<String> known = List.of("heading", "index");
        assertThat(Templates.undeclared(known, "record_body")).isTrue();
        assertThat(Templates.undeclared(known, "_x1")).isTrue();
        // Declared already, or a function: nothing to offer
        assertThat(Templates.undeclared(known, "heading")).isFalse();
        assertThat(Templates.undeclared(known, "index")).isFalse();
        // Not a name anyone could declare
        assertThat(Templates.undeclared(known, "")).isFalse();
        assertThat(Templates.undeclared(known, "1x")).isFalse();
        assertThat(Templates.undeclared(known, "a b")).isFalse();
        assertThat(Templates.undeclared(known, "$1")).isFalse();
    }

    @Test
    void declaringAScalarAddsItOnce() {
        final Template plain = template("data_record", List.of());
        final Template declared = Templates.withScalar(plain, "record_body");

        assertThat(declared.declarations()).containsExactly(new Declaration("record_body", Type.SCALAR));
        assertThat(Templates.withScalar(declared, "record_body")).isSameAs(declared);
    }

    @Test
    void aRowWhoseLimitAllowsNoMatchSaysItNeverMatches() {
        assertThat(Templates.limitNote(limited(new MatchLimits(0, 0, null)))).isEqualTo("never matches");
    }

    @Test
    void aTemplateThatEatsItsMatchesHasNoLimitToShow() {
        // The engine never applies a maximum to an eater (Level), so its role switched keeps
        // limits that say nothing about it
        final Template eater = Templates.withRole(limited(new MatchLimits(0, 1, null)), true);
        assertThat(eater.matchLimits().maxMatch()).isEqualTo(1);
        assertThat(Templates.limitNote(eater)).isNull();
    }

    /// The workbench's title bar for the conditions and limits says what they hold when folded away,
    /// and a template with neither takes every match and counts it.
    @Test
    void theConditionsAndLimitsAreSaidInALine() {
        final Template plain = limited(MatchLimits.unlimited());
        assertThat(Templates.describeConditionsAndLimits(plain)).isEqualTo("no conditions · no limits");
        assertThat(Templates.unconditional(plain)).isTrue();
        assertThat(Templates.unconditional(limited(null))).isTrue();

        final Template limitedOnly = limited(new MatchLimits(2, 5, Set.of(3)));
        assertThat(Templates.describeConditionsAndLimits(limitedOnly))
                .isEqualTo("no conditions · min 2 · max 5 · only [3]");
        assertThat(Templates.unconditional(limitedOnly)).isFalse();
        // Any one limit is a limit
        assertThat(Templates.unconditional(limited(new MatchLimits(1, MatchLimits.UNLIMITED, null)))).isFalse();
        assertThat(Templates.unconditional(limited(new MatchLimits(0, MatchLimits.UNLIMITED, Set.of(1)))))
                .isFalse();

        final Condition status = Clause.write(
                List.of(new Clause("status", Clause.Op.EQ, "400", null)), Clause.Join.ALL);
        final Template tested = Templates.withConditions(plain, new Conditions(List.of(), status));
        assertThat(Templates.describeConditionsAndLimits(tested)).isEqualTo("status eq 400 · no limits");
        assertThat(Templates.unconditional(tested)).isFalse();
    }

    /// The conditions' line names what its let binds after its test, and says a test the rows cannot
    /// spell is the workbench's to show.
    @Test
    void theConditionsLineNamesWhatTheirLetBinds() {
        final Condition prefix = Clause.write(
                List.of(new Clause("prefix", Clause.Op.EQ, "\"ab\"", null)), Clause.Join.ALL);
        final Instruction substring = new Instruction.Substring(List.of(RefExpression.group(1)), 1, 2, "prefix");
        assertThat(Templates.describeConditions(null)).isEqualTo("no conditions");
        assertThat(Templates.describeConditions(new Conditions(List.of(substring), prefix)))
                .isEqualTo("prefix eq \"ab\" (let prefix)");
        final Condition groups = new Condition.Compare(Condition.Compare.Op.EQ,
                new Condition.Operand(RefExpression.group(1), null, null),
                new Condition.Operand(RefExpression.group(2), null, null));
        assertThat(Templates.describeConditions(new Conditions(List.of(), groups)))
                .isEqualTo("conditions (see workbench)");
    }

    /// A let changed keeps its conditions' test; a template with no conditions has no let to change.
    @Test
    void aLetChangedKeepsItsConditionsTest() {
        final Condition status = Clause.write(
                List.of(new Clause("status", Clause.Op.EQ, "400", null)), Clause.Join.ALL);
        final Instruction trim = new Instruction.Trim(List.of(RefExpression.group(1)), "t");
        final Template plain = limited(MatchLimits.unlimited());
        assertThat(Templates.withLet(plain, List.of(trim))).isSameAs(plain);

        final Template tested = Templates.withLet(Templates.withConditions(plain, new Conditions(List.of(), status)),
                List.of(trim));
        assertThat(tested.conditions()).isEqualTo(new Conditions(List.of(trim), status));
        assertThat(Templates.withConditions(tested, null).conditions()).isNull();
    }

    @Test
    void limitsAreSaidInALine() {
        assertThat(Templates.describeLimits(null)).isEqualTo("no limits");
        assertThat(Templates.describeLimits(MatchLimits.unlimited())).isEqualTo("no limits");
        assertThat(Templates.describeLimits(new MatchLimits(0, 1, null))).isEqualTo("max 1");
        assertThat(Templates.describeLimits(new MatchLimits(2, MatchLimits.UNLIMITED, Set.of()))).isEqualTo("min 2");
        assertThat(Templates.describeLimits(new MatchLimits(0, 1, Set.of(2), true)))
                .isEqualTo("max 1 · only [2] of the parent's");
    }

    @Test
    void aSequenceThatMatchedNowhereIsTriedAgainOneShorterAtATime() {
        final PatternNode tree = new PatternNode.Sequence(List.of(new PatternNode.TakeWhile("[a-z]", 1, -1),
                new PatternNode.Tag(":"), new PatternNode.TakeUntil("\n", false)));
        final Template template = Templates.withMatch(limited(null), new MatchExpression.Pattern(tree));
        final Project project = new Project("p", 5, null, List.of(template), Map.of());
        final Project runs = Templates.prefixExperiment(project, template);
        // Longest first, so the first to match anywhere is the furthest the sequence got there
        assertThat(runs.templates()).extracting(Template::id)
                .containsExactly(Templates.prefixId(template, 2), Templates.prefixId(template, 1));
        final PatternNode two = ((MatchExpression.Pattern) runs.templates().get(0).match()).node();
        assertThat(PatternNodes.children(two)).hasSize(2);
        // Labelled as the whole tree is tried, so a node's stretch is under the same name
        assertThat(PatternNodes.get(two, new int[]{1}))
                .isEqualTo(new PatternNode.Labelled(new PatternNode.Tag(":"), PatternNodes.trialLabel(new int[]{1}),
                        null));
        // Only a sequence of two or more has anywhere to stop
        final Template one = Templates.withMatch(limited(null), new MatchExpression.Pattern(new PatternNode.Tag("x")));
        assertThat(Templates.prefixExperiment(project, one)).isNull();
        assertThat(Templates.prefixExperiment(project, limited(null))).isNull();
    }

    @Test
    void aTreeIsTriedWithEveryNodeLabelled() {
        final PatternNode tree = new PatternNode.Sequence(List.of(new PatternNode.Tag("a"), new PatternNode.Tag("b")));
        final Template template = Templates.withMatch(limited(null), new MatchExpression.Pattern(tree));
        final Project tried = Templates.treeExperiment(new Project("p", 5, null, List.of(template), Map.of()),
                template);
        final PatternNode node = ((MatchExpression.Pattern) tried.templates().get(0).match()).node();
        assertThat(node).isEqualTo(PatternNodes.labelEvery(tree));
    }

    private static Template limited(final MatchLimits limits) {
        return new Template(ProjectText.newId(), "t", null, false, null, List.of(),
                new MatchExpression.Regex("a", null, 0), null, limits, null, List.of(), null, false);
    }

    @Test
    void aLengthTakingAwayMoreThanNineDigitsReadsBack() {
        // 0d's review: a minus of ten digits was read back as part of the name
        assertThat(Templates.namedLength(Templates.lengthText("len", 1000000000), true))
                .isEqualTo(new Length.Label("len", 1000000000));
        assertThat(Templates.namedLength(Templates.lengthText("len", Integer.MAX_VALUE), false))
                .isEqualTo(new Length.Var("len", Integer.MAX_VALUE));
        // Past what an int holds it is no count, so the text is a name, as any other non-count is
        assertThat(Templates.namedLength("len - 2147483648", true))
                .isEqualTo(new Length.Label("len - 2147483648", 0));
    }

    @Test
    void aLengthThatCountsItsOwnHeaderIsSpeltWithWhatItTakesAway() {
        // Design 50 S16: a JPEG segment's length counts its own two bytes, and the part form
        // keeps what a length takes away, as finding 2 of 0b's review found it must
        assertThat(Templates.describe(new Length.Label("len", 2))).isEqualTo("$len - 2");
        assertThat(Templates.describe(new Length.Var("size"))).isEqualTo("$size");
        assertThat(Templates.namedLength(Templates.lengthText("len", 2), true)).isEqualTo(new Length.Label("len", 2));
        assertThat(Templates.namedLength("size", false)).isEqualTo(new Length.Var("size", 0));
        // A name may hold a minus sign and digits: only " - N", as the form spells it, is taken away.
        // 0c's review: `field-1` was read back as `field` less 1, and saved so
        assertThat(Templates.namedLength(Templates.lengthText("field-1", 0), true))
                .isEqualTo(new Length.Label("field-1", 0));
        assertThat(Templates.namedLength("my-len", true)).isEqualTo(new Length.Label("my-len", 0));
        assertThat(Templates.namedLength(Templates.lengthText("seg-2", 4), true))
                .isEqualTo(new Length.Label("seg-2", 4));
        assertThatThrownBy(() -> Templates.namedLength(" - 2", true)).isInstanceOf(ConfigException.class)
                .hasMessage("A length needs a count, a label or a variable");
    }

    // A read as its card holds it: its arguments and name are the card's, not the trial's
    private static final Instruction.Read READ = new Instruction.Read("json", List.of(RefExpression.group(2)),
            Map.of("strict", "true"), "utf-16", "people_events");

    // A dispatch of a reader's events into the mode named
    private static Instruction.ApplyDirective into(final String mode) {
        return new Instruction.ApplyDirective(Instructions.read("people_events"), mode, null,
                Instruction.ApplyDirective.DEFAULT_MAX_DEPTH, false, null);
    }

    private static Template path(final String name, final String mode, final String route) {
        return Templates.withMatch(Templates.create(name, mode, false), new MatchExpression.Path(Route.parse(route)));
    }

    @Test
    void aReaderIsTriedAsAStreamRootCallingItOnTheSampleAndDispatchingIntoItsModesOwnTemplates() {
        // Design 51 step 4b1: the mode's templates take the records, at the route their paths pick,
        // each record's groups named by the labels they read, as the compile names them
        final Template line = Templates.withBody(Templates.create("line", "lines", false), List.of());
        final Template person = path("person", "people", "people[*]");
        final Template staff = path("staff", "people", "people[*]");
        final Project project = new Project("p", 5, null, List.of(Templates.document(), line, person, staff),
                null);

        final Project trial = Templates.readExperiment(project, READ, into("people"));

        assertThat(trial.source()).isEqualTo(project.source());
        final Template document = trial.templates().get(0);
        assertThat(document.match()).isInstanceOf(MatchExpression.Source.class);
        assertThat(document.id()).isEqualTo(Templates.TRIAL_DOCUMENT_ID);
        assertThat(document.body()).hasSize(2);
        assertThat(document.body().get(0)).as("the reader on the whole sample, its events bound to the trial's name")
                .isEqualTo(new Instruction.Read("json", List.of(RefExpression.group(0)), Map.of("strict", "true"),
                        "utf-16", Templates.TRIAL_EVENTS));
        final Instruction.ApplyDirective dispatch = ((Instruction.ApplyTemplates) document.body().get(1)).directive();
        assertThat(dispatch.select()).isEqualTo(Instructions.read(Templates.TRIAL_EVENTS));
        assertThat(dispatch.mode()).isEqualTo("people");
        assertThat(dispatch.dispatch()).as("a record no template took would be said").isEqualTo(Dispatch.STRICT);
        assertThat(trial.templates()).as("every template but the project's document, for the mode's to dispatch on to")
                .containsExactly(document, line, person, staff);
        // It travels as text, and the same reader is the same text, so a trial asked again is known
        assertThat(ProjectText.print(Templates.readExperiment(project, READ, into("people"))))
                .isEqualTo(ProjectText.print(trial));
        assertThat(ProjectText.parse(ProjectText.print(trial)).templates()).isEqualTo(trial.templates());
    }

    @Test
    void aReaderIntoAModeWithNoPathTemplateYetIsTriedApart() {
        // The mode still holds the byte template the author is rewriting, which a path beside it
        // would have the compile refuse: the reader is tried in a mode of its own, its records still
        // listed where they lie, and nothing of the project's but its settings is run
        final Template line = Templates.withBody(Templates.create("line", "events", false), List.of());
        final Project project = new Project("p", 5, null, List.of(Templates.document(), line), null);

        final Project trial = Templates.readExperiment(project, READ, into("events"));

        final List<Template> templates = trial.templates();
        assertThat(templates).hasSize(2);
        final Instruction.ApplyDirective sent =
                ((Instruction.ApplyTemplates) templates.get(0).body().get(1)).directive();
        assertThat(sent.mode()).isEqualTo(Templates.TRIAL_MODE);
        final Template taker = templates.get(1);
        assertThat(taker.mode()).isEqualTo(Templates.TRIAL_MODE);
        assertThat(taker.match()).isEqualTo(new MatchExpression.Path(Route.ROOT));
        assertThat(taker.body()).isEmpty();
    }

    @Test
    void aReaderWhoseEventsNothingDispatchesTriesAPathAtTheRootAlone() {
        // The review of 3e: no dispatch is no mode, not the templates with no mode
        final Project project = new Project("p", 5, null, List.of(path("person", null, "people[*]")), null);

        final Project undispatched = Templates.readExperiment(project, READ, null);
        assertThat(undispatched.templates()).hasSize(2);
        final Template taker = undispatched.templates().get(1);
        assertThat(taker.mode()).isEqualTo(Templates.TRIAL_MODE);
        assertThat(taker.match()).isEqualTo(new MatchExpression.Path(Route.ROOT));
        assertThat(taker.body()).isEmpty();
        assertThat(((Instruction.ApplyTemplates) undispatched.templates().get(0).body().get(1)).directive().mode())
                .isEqualTo(Templates.TRIAL_MODE);
        // Into the templates with no mode, they are the mode's
        assertThat(Templates.readExperiment(project, READ, into(null)).templates()).extracting(Template::name)
                .containsExactly("document", "person");
    }

    @Test
    void aReaderIsTriedOnlyInAProject() {
        assertThatThrownBy(() -> Templates.readExperiment(null, READ, into("people")))
                .isInstanceOf(NullPointerException.class).hasMessage("A reader is tried in a project");
    }

    /// A regex is looked at under its template's encoding, else the project's (design 59 E7).
    @Test
    void aRegexIsLookedAtUnderItsTemplatesEncodingElseTheProjects() {
        final Template own = encoded("own", "raw");
        final Template auto = encoded("auto", "auto");
        final Template none = encoded("none", null);
        final Project project = new Project("p", 5,
                new Project.SourceConfig(20_000, false, "windows-1252", Dispatch.STRICT, false, 100_000),
                List.of(own, auto, none), null);

        assertThat(Templates.matchEncoding(project, own)).isEqualTo("raw");
        assertThat(Templates.matchEncoding(project, auto)).isEqualTo("windows-1252");
        assertThat(Templates.matchEncoding(project, none)).isEqualTo("windows-1252");
        // A project with no source settings has the default's, auto, which is looked at as UTF-8
        assertThat(Templates.matchEncoding(new Project("p", 5, null, List.of(none), null), none)).isEqualTo("auto");
    }

    private static Template encoded(final String name, final String encoding) {
        return new Template(ProjectText.newId(), name, null, false, null, null, new MatchExpression.Regex("a", null, 0),
                null, null, null, List.of(), encoding, false);
    }
}
