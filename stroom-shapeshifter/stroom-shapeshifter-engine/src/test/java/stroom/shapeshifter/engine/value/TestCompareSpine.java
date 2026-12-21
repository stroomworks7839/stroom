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

package stroom.shapeshifter.engine.value;

import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.Condition;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.match.MatchResult;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The comparison spine (design/17 §8), tested directly: the strict rule over every kind
/// pair, each cast succeeding and failing, the legacy aliases constructing the casts their
/// semantics always implied, and the lint firing on the one statically visible foot-gun.
class TestCompareSpine {

    private static final TypedValue BYTES = TypedValue.of("42");
    private static final TypedValue INT = new TypedValue.Integer(42);
    private static final TypedValue REAL = new TypedValue.Double(42.0);
    private static final TypedValue BOOL = new TypedValue.Bool(true);

    // -----------------------------------------------------------------------------------
    // The strict rule
    // -----------------------------------------------------------------------------------

    /// An integer and a double compare as the numbers they are, as [TypedValue#equals] has them,
    /// not with the integer rounded to a double: 2^53 + 1 is more than 2^53 as a double, and the
    /// integer 0 is equal to -0.0.
    @Test
    void anIntegerAndADoubleCompareExactly() {
        final long past = (1L << 53) + 1;
        final TypedValue.Double rounded = new TypedValue.Double((double) past);

        assertThat(Comparisons.compare(new TypedValue.Integer(past), rounded)).isPositive();
        assertThat(Comparisons.compare(rounded, new TypedValue.Integer(past))).isNegative();
        assertThat(new TypedValue.Integer(past)).isNotEqualTo(rounded);
        assertThat(Comparisons.compare(new TypedValue.Integer(0), new TypedValue.Double(-0.0))).isZero();
        assertThat(new TypedValue.Integer(0)).isEqualTo(new TypedValue.Double(-0.0));
        assertThat(Comparisons.compare(new TypedValue.Integer(2), new TypedValue.Double(2.5))).isNegative();
        assertThat(Comparisons.compare(new TypedValue.Integer(-2), new TypedValue.Double(-2.5))).isPositive();
        assertThat(Comparisons.compare(new TypedValue.Integer(3), new TypedValue.Double(3.0))).isZero();
        assertThat(Comparisons.compare(new TypedValue.Integer(Long.MAX_VALUE), new TypedValue.Double(9.3e18)))
                .isNegative();
        assertThat(Comparisons.compare(new TypedValue.Integer(Long.MIN_VALUE), new TypedValue.Double(-9.3e18)))
                .isPositive();
        assertThat(Comparisons.compare(new TypedValue.Integer(1), new TypedValue.Double(Double.NaN)))
                .isNegative();
        // The least long is a double exactly: compared and equal alike, with one hash
        final TypedValue.Integer least = new TypedValue.Integer(Long.MIN_VALUE);
        final TypedValue.Double leastReal = new TypedValue.Double(-0x1p63);
        assertThat(Comparisons.compare(least, leastReal)).isZero();
        assertThat(least).isEqualTo(leastReal).hasSameHashCodeAs(leastReal);
        assertThat(leastReal).isEqualTo(least);
        assertThat(Comparisons.compare(new TypedValue.Integer(Long.MAX_VALUE), new TypedValue.Double(0x1p63)))
                .isNegative();
        assertThat(new TypedValue.Integer(Long.MAX_VALUE)).isNotEqualTo(new TypedValue.Double(0x1p63));
    }

    @Test
    void crossKindPairsDoNotCompare() {
        // Bytes "42" against Int 42: same rendering, different kinds, no answer.
        assertThat(Comparisons.compare(BYTES, INT)).isNull();
        assertThat(Comparisons.compare(BYTES, BOOL)).isNull();
        assertThat(Comparisons.compare(INT, BOOL)).isNull();
        assertThat(Comparisons.compare(null, INT)).isNull();
        assertThat(Comparisons.compare(BYTES, null)).isNull();
    }

    @Test
    void intAgainstRealIsPromotionNotCoercion() {
        assertThat(Comparisons.compare(INT, REAL)).isZero();
        assertThat(Comparisons.compare(new TypedValue.Integer(3), new TypedValue.Double(2.5)))
                .isPositive();
    }

    @Test
    void longRangeIntegersCompareExactly() {
        // 2^53 and 2^53 + 1 collapse to one double; the Int/Int path must not go there.
        assertThat(Comparisons.compare(
                new TypedValue.Integer(9007199254740992L), new TypedValue.Integer(9007199254740993L)))
                .isNegative();
    }

    @Test
    void boolsOrderFalseBeforeTrue() {
        assertThat(Comparisons.compare(new TypedValue.Bool(false), new TypedValue.Bool(true)))
                .isNegative();
    }

    @Test
    void byteWiseStringComparisonAgreesWithDecodedComparisonOnMultiByteInput() {
        // UTF-8's unsigned byte order is code-point order; signed bytes would say é < m.
        final String[] words = {"m", "é", "😀", "a", "zz", "z", "é1", "é́"};
        for (final String a : words) {
            for (final String b : words) {
                final Integer byteWise = Comparisons.compare(TypedValue.of(a), TypedValue.of(b));
                final int codePoints = java.util.Arrays.compare(
                        a.codePoints().toArray(), b.codePoints().toArray());
                assertThat(Integer.signum(byteWise))
                        .as("'%s' vs '%s'", a, b)
                        .isEqualTo(Integer.signum(codePoints));
            }
        }
    }

    // -----------------------------------------------------------------------------------
    // The casts
    // -----------------------------------------------------------------------------------

    @Test
    void castsSucceedAndFailPerTheTable() {
        assertThat(Comparisons.cast(BYTES, Cast.NUMBER)).isEqualTo(INT);
        assertThat(Comparisons.cast(TypedValue.of("2.5"), Cast.NUMBER))
                .isEqualTo(new TypedValue.Double(2.5));
        assertThat(Comparisons.cast(TypedValue.of("n/a"), Cast.NUMBER)).isNull();
        assertThat(Comparisons.cast(TypedValue.of("true"), Cast.BOOLEAN))
                .isEqualTo(new TypedValue.Bool(true));
        assertThat(Comparisons.cast(TypedValue.of("yes"), Cast.BOOLEAN)).isNull();
        // String is the total cast: every value has a string form.
        assertThat(Comparisons.cast(INT, Cast.STRING)).isEqualTo(BYTES);
        assertThat(Comparisons.cast(null, Cast.NUMBER)).isNull();
        assertThat(Comparisons.cast(BYTES, null)).isSameAs(BYTES);
    }

    @Test
    void numberCastKeepsLongRangeIntegersWhole() {
        assertThat(Comparisons.cast(TypedValue.of("9007199254740993"), Cast.NUMBER))
                .isEqualTo(new TypedValue.Integer(9007199254740993L));
    }

    // -----------------------------------------------------------------------------------
    // The aliases, asserted at the reader
    // -----------------------------------------------------------------------------------

    private static Condition readTest(final String conditionJson) {
        final Project project = ProjectReader.read("""
                {"name": "t", "version": 4,
                 "templates": [{"id": "00000000-0000-0000-0000-000000000001", "name": "t",
                   "match": {"regex": {"pattern": "x"}}, "conditions": {"test": %s}, "body": []}]}
                """.formatted(conditionJson));
        return project.templates().getFirst().conditions().test();
    }

    // -----------------------------------------------------------------------------------
    // Absence. The old evaluator read an absent side as the empty string; the strict rule says
    // absent never compares, and since the legacy aliases went there is only the strict rule.
    // -----------------------------------------------------------------------------------

    /// Evaluate a condition as a template's conditions' test, with no match and no variables so that
    /// every reference is absent.
    ///
    /// It compiles a whole configuration to get there, rather than calling a compiler pass,
    /// because the passes are the compiler's business and only `Compiler` is its face
    /// (2026-09-10, when the compiled vocabulary moved to `graph` and the passes stopped
    /// being reachable from outside).
    ///
    /// The document template declares and writes the name these conditions read, because the
    /// compiler rightly refuses a configuration that reads a name nothing writes, and conditions may read an
    /// ancestor's variable but not their own template's captures, declarations or parameters.
    /// Neither binds it here: no run has written it and the registry is empty, so it still resolves
    /// to nothing, which is the absence every case here is about.
    private static boolean evaluate(final Condition condition) {
        final stroom.shapeshifter.config.Template conditional =
                new stroom.shapeshifter.config.Template(
                        java.util.UUID.randomUUID().toString(), "conditional", "doc", false,
                        java.util.List.of(),
                        java.util.List.of(),
                        new stroom.shapeshifter.config.MatchExpression.Regex(".*", null, 0),
                        new stroom.shapeshifter.config.Conditions(java.util.List.of(), condition),
                        new stroom.shapeshifter.config.Template.MatchLimits(0, -1, null),
                        java.util.List.of(),
                        java.util.List.of(), null, false);
        final stroom.shapeshifter.config.Project project =
                new stroom.shapeshifter.config.Project("t", 5,
                        stroom.shapeshifter.config.Project.SourceConfig.defaults(),
                        java.util.List.of(conditional, new stroom.shapeshifter.config.Template(
                                java.util.UUID.randomUUID().toString(), "document", null, false,
                                java.util.List.of(),
                                java.util.List.of(new stroom.shapeshifter.config.Declaration("missing",
                                        stroom.shapeshifter.config.Declaration.Type.SCALAR)),
                                new stroom.shapeshifter.config.MatchExpression.Source(), null,
                                new stroom.shapeshifter.config.Template.MatchLimits(0, -1, null),
                                java.util.List.of(),
                                java.util.List.of(new stroom.shapeshifter.config.Instruction.Variable("missing",
                                        java.util.List.of())),
                                null, false)), null);
        final stroom.shapeshifter.engine.graph.CompiledProject compiled =
                stroom.shapeshifter.engine.Shapeshifter.compile(project);
        return stroom.shapeshifter.engine.exec.ConditionEvaluator.evaluate(
                compiled.templates()[0].conditions().test(),
                MatchResult.empty(), 1,
                new stroom.shapeshifter.engine.exec.VarRegistry(compiled.names()));
    }

    private static final String MISSING_REF =
            "{\"parts\": [{\"capture\": {\"var-id\": \"missing\", \"group\": 0}}]}";




    @Test
    void theNewSpellingsKeepTheStrictRuleOnAbsence() {
        final Condition condition = readTest(
                "{\"ne\": {\"left\": {\"ref\": " + MISSING_REF + "}, \"right\": {\"value\": \"x\"}}}");
        assertThat(evaluate(condition)).isFalse();
    }

    // -----------------------------------------------------------------------------------
    // The lint, and the date refusal
    // -----------------------------------------------------------------------------------

    private static CompiledProject compileTest(final String conditionJson) {
        return Shapeshifter.compile(ProjectReader.read("""
                {"name": "t", "version": 4,
                 "templates": [{"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                   "match": "source",
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                             "mode": "doc"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "conditional", "mode": "doc",
                   "match": {"regex": {"pattern": "x"}}, "conditions": {"test": %s}, "body": []}]}
                """.formatted(conditionJson)));
    }

    @Test
    void typedLiteralAgainstAnUncastRefDrawsTheLint() {
        final CompiledProject compiled = compileTest(
                "{\"gt\": {\"left\": {\"ref\": {\"parts\": [{\"capture\": {\"group\": 1}}]}},"
                + " \"right\": {\"value\": 100}}}");
        assertThat(compiled.warnings())
                .anyMatch(m -> m.text().contains("typed literal against an uncast reference"));
    }

    /// A counter is a whole number, known before any record is read: a typed literal against it is
    /// no foot-gun and draws no warning, and in a body, where the match's frame is open, the
    /// comparison holds.
    @Test
    void aCounterAgainstATypedLiteralDrawsNoLintAndHolds() {
        for (final String counter : java.util.List.of("matchCount", "position")) {
            final String test = "{\"eq\": {\"left\": {\"ref\": {\"parts\": [{\"function\": {\"name\": \""
                                + counter + "\"}}]}}, \"right\": {\"value\": 1}}}";
            assertThat(compileTest(test).warnings()).as(counter)
                    .noneMatch(m -> m.text().contains("false on every record"));
        }
        final CompiledProject inBody = Shapeshifter.compile(ProjectReader.read("""
                {"name": "t", "version": 4,
                 "templates": [{"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                   "match": "source",
                   "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                             "mode": "doc"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "counted", "mode": "doc",
                   "match": {"regex": {"pattern": "x"}},
                   "body": [{"if": {"test": {"eq": {"left": {"ref": {"parts": [{"function": {"name": "matchCount"}}]}},
                                                    "right": {"value": 1}}},
                                    "then": [{"value-of": {"parts": [{"text": "hit"}]}}]}}]}]}
                """));
        assertThat(inBody.warnings()).noneMatch(m -> m.text().contains("false on every record"));
        final java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        Shapeshifter.run(inBody,
                new java.io.ByteArrayInputStream("xx".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                new stroom.shapeshifter.engine.output.XmlByteSink(output));
        assertThat(output.toString(java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("hit");
    }

    /// A declared name holds whatever it was given, which is not known before a record is read: a
    /// typed literal against it draws no warning.
    @Test
    void aDeclaredNameIsNotKnownToBeText() {
        final CompiledProject compiled = Shapeshifter.compile(ProjectReader.read("""
                {"name": "t", "version": 4,
                 "templates": [{"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                   "match": "source", "declarations": [{"name": "n", "type": "scalar"}],
                   "body": [{"variable": {"name": "n", "body": [{"text": "1"}]}},
                            {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                             "mode": "doc"}}]},
                  {"id": "00000000-0000-0000-0000-000000000002", "name": "conditional", "mode": "doc",
                   "match": {"regex": {"pattern": "x"}}, "conditions": {"test":
                     {"eq": {"left": {"ref": {"parts": [{"capture": {"var-id": "n", "group": 0}}]}},
                            "right": {"value": 1}}}}, "body": []}]}
                """));

        assertThat(compiled.warnings()).noneMatch(m -> m.text().contains("false on every record"));
    }

    /// Two kinds known to differ, neither a typed literal against text nor text against a declared
    /// capture, are never equal: the comparison is false on every record, ne included, and says so.
    @Test
    void kindsKnownToDifferDrawTheWarning() {
        final String test = "{\"ne\": {\"left\": {\"ref\": {\"parts\": [{\"function\": {\"name\":"
                            + " \"matchCount\"}}]}}, \"right\": {\"value\": \"1\"}}}";
        assertThat(compileTest(test).warnings())
                .singleElement().satisfies(m -> assertThat(m.text())
                        .contains("compares a number with text", "false on every record, ne included"));

        // A typed literal against text keeps its own words, once
        final CompiledProject typed = compileTest(
                "{\"eq\": {\"left\": {\"ref\": {\"parts\": [{\"capture\": {\"group\": 1}}]}},"
                + " \"right\": {\"value\": true}}}");
        assertThat(typed.warnings()).singleElement().satisfies(m -> assertThat(m.text())
                .contains("typed literal against an uncast reference"));

        // Two casts that differ
        final CompiledProject cast = compileTest(
                "{\"eq\": {\"left\": {\"ref\": {\"parts\": [{\"capture\": {\"group\": 1}}]}, \"as\": \"boolean\"},"
                + " \"right\": {\"value\": 1}}}");
        assertThat(cast.warnings()).singleElement().satisfies(m -> assertThat(m.text())
                .contains("compares a boolean with a number"));
    }

    @Test
    void theCastSilencesTheLint() {
        final CompiledProject compiled = compileTest(
                "{\"gt\": {\"left\": {\"ref\": {\"parts\": [{\"capture\": {\"group\": 1}}]},"
                + " \"as\": \"number\"}, \"right\": {\"value\": 100}}}");
        assertThat(compiled.warnings())
                .noneMatch(m -> m.text().contains("typed literal against an uncast reference"));
    }

    @Test
    void stringLiteralDrawsNoLint() {
        // Two untyped sides are a string comparison — the corpus's whole shape.
        final CompiledProject compiled = compileTest(
                "{\"eq\": {\"left\": {\"ref\": {\"parts\": [{\"capture\": {\"group\": 1}}]}},"
                + " \"right\": {\"value\": \"x\"}}}");
        assertThat(compiled.warnings())
                .noneMatch(m -> m.text().contains("typed literal against an uncast reference"));
    }

    @Test
    void dateCastsCompareOnTheTimelineAcrossOffsets() {
        // Phase 4 delivered the Instant: as:date now reads ISO, and two offsets of one
        // moment are equal — the offset is inert in comparison (design/17 §3).
        final TypedValue paris = Comparisons.cast(TypedValue.of("2026-08-25T10:00:00+01:00"),
                Cast.DATE);
        final TypedValue utc = Comparisons.cast(TypedValue.of("2026-08-25T09:00:00Z"), Cast.DATE);
        assertThat(Comparisons.compare(paris, utc)).isZero();
        assertThat(Comparisons.cast(TypedValue.of("not a date"), Cast.DATE)).isNull();
        // No offset, no reading: a local date-time goes through parse-date, which has a zone.
        assertThat(Comparisons.cast(TypedValue.of("2026-08-25T09:00:00"), Cast.DATE)).isNull();
    }
}
