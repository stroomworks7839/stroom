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

import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.text.Encoding;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/// The encodings each template reads, where it declares none: those of the text it can be handed
/// (design 50's encoding review, step C).
///
/// A template declaring an encoding (E3) says what a row of a mixed stream is in, and what it
/// captures is text in that encoding. A template it dispatches to used to read the run's encoding
/// instead, so a UTF-8 row's "é" was two characters of ISO-8859-1 one level down. Now a template
/// that declares nothing reads what the templates handing it text read: a template is handed text
/// by the templates that apply its mode or call it by name, and the input by the run.
///
/// Which row a line is, and so which encoding a template is handed on a given line, is the data's
/// to say; which templates can hand it text is the configuration's. So what is settled here, once,
/// over the dispatch graph, is every encoding a template can be handed, and a template that can be
/// handed more than one is compiled once for each, the dispatch choosing by the encoding the value
/// carries. Nothing is converted on its way to one of them, and nothing is lost.
///
/// Raw is not passed on, being bytes and no text: a template a raw one hands a field to reads the
/// run's encoding, as it always has. The template that matches the input reads what it declares
/// or the run's encoding, and hands its mode the input as the run reads it; a record template
/// reads likewise and hands on its fields, the reader's UTF-8. Neither inherits anything.
final class EncodingInheritance {

    private EncodingInheritance() {
    }

    /// Settle what every template reads.
    ///
    /// @param templates the project's templates, in authored order
    /// @param declared  each template's declared encoding, null where it declares none, in the
    ///                  same order
    /// @param run       the encoding the project is being compiled for
    /// @param dispatchReads what each dispatch reads: one that reads hands records, not text
    /// @return the encodings each template reads, in the same order: its declaration alone, or every
    ///         encoding it can be handed, the run's first where it is one of them; and who hands
    ///         each its text
    static Readings settle(final List<Template> templates,
                           final Encoding[] declared,
                           final Encoding run,
                           final Reads dispatchReads) {
        final int count = templates.size();
        final List<List<Integer>> handedBy = handedBy(templates, dispatchReads);
        final boolean[] inherits = new boolean[count];
        // Sets of encodings are enum sets, never hashed. Hashed here, before the run, they cost
        // win_sec, a map per record, the faster of the two shapes its JIT settles into, in every
        // fork measured: by the bisection, one more kind of key at the hash call every map's
        // lookup shares (design 50 §17)
        final List<Set<Encoding>> reaching = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            final MatchExpression match = templates.get(i).match();
            inherits[i] = declared[i] == null
                          && !(match instanceof MatchExpression.Source)
                          && !(match instanceof MatchExpression.Record);
            reaching.add(inherits[i] ? EnumSet.noneOf(Encoding.class) : EnumSet.of(handsOn(match, declared[i], run)));
        }
        // The encodings that reach each template through the templates that inherit: they only
        // grow, so the passes end
        boolean grew = true;
        while (grew) {
            grew = false;
            for (int i = 0; i < count; i++) {
                if (inherits[i]) {
                    for (final int hander : handedBy.get(i)) {
                        grew |= reaching.get(i).addAll(hander < 0 ? EnumSet.of(run.reading()) : reaching.get(hander));
                    }
                }
            }
        }
        final Encoding[][] reads = new Encoding[count][];
        for (int i = 0; i < count; i++) {
            if (!inherits[i]) {
                reads[i] = new Encoding[]{Objects.requireNonNullElse(declared[i], run)};
            } else if (reaching.get(i).isEmpty()) {
                // Handed nothing, so never run but as the input's, which is the run's encoding
                reads[i] = new Encoding[]{run};
            } else {
                reads[i] = readings(reaching.get(i), run);
            }
        }
        return new Readings(reads, handedBy);
    }

    /// The encodings reaching a template as it is compiled for them: the run's spelt as the run's,
    /// and first, since the input is in it.
    private static Encoding[] readings(final Set<Encoding> reached, final Encoding run) {
        final List<Encoding> readings = new ArrayList<>(reached.size());
        if (reached.contains(run.reading())) {
            readings.add(run);
        }
        for (final Encoding encoding : reached) {
            if (encoding != run.reading()) {
                readings.add(encoding);
            }
        }
        return readings.toArray(new Encoding[0]);
    }

    /// What a template that inherits nothing hands on. The template the input matches hands it on
    /// as the run reads it, whatever it declares, since the root's templates are handed the input
    /// itself; a record template hands on its fields, which are the reader's UTF-8; any other hands
    /// on what it reads.
    private static Encoding handsOn(final MatchExpression match, final Encoding declared, final Encoding run) {
        if (match instanceof MatchExpression.Source) {
            return run.reading();
        }
        if (match instanceof MatchExpression.Record) {
            return Encoding.UTF_8;
        }
        return passedOn(Objects.requireNonNullElse(declared, run), run);
    }

    /// What a template reading an encoding hands on: raw is bytes and no text, and a field of it
    /// is read in the run's encoding.
    private static Encoding passedOn(final Encoding reading, final Encoding run) {
        return reading == Encoding.RAW ? run.reading() : reading.reading();
    }

    /// For each template, the templates that hand it text: those that apply its mode with no read
    /// (a read hands records, not text), and those that call it. -1 stands for the run,
    /// which hands the input to the root mode where no template matches the input.
    private static List<List<Integer>> handedBy(final List<Template> templates, final Reads reads) {
        final Map<String, List<Integer>> byMode = new HashMap<>();
        final Map<String, Integer> byName = new HashMap<>();
        boolean matchesInput = false;
        for (int i = 0; i < templates.size(); i++) {
            final Template template = templates.get(i);
            byMode.computeIfAbsent(template.mode(), mode -> new ArrayList<>()).add(i);
            byName.putIfAbsent(template.name(), i);
            matchesInput |= template.match() instanceof MatchExpression.Source;
        }
        final List<List<Integer>> handedBy = new ArrayList<>(templates.size());
        for (int i = 0; i < templates.size(); i++) {
            handedBy.add(new ArrayList<>());
        }
        if (!matchesInput) {
            for (final int root : byMode.getOrDefault(null, List.of())) {
                handedBy.get(root).add(-1);
            }
        }
        // One use per template, in the order given, so a use's position is its template's
        final List<TemplateUses> uses = TemplateUses.of(templates);
        for (int hander = 0; hander < uses.size(); hander++) {
            final TemplateUses use = uses.get(hander);
            for (final OutputNode.ApplyDirective apply : use.applies()) {
                if (reads.of(use.template().name(), apply) == null) {
                    for (final int handed : byMode.getOrDefault(apply.mode(), List.of())) {
                        handedBy.get(handed).add(hander);
                    }
                }
            }
            for (final String call : use.calls()) {
                final Integer called = byName.get(call);
                if (called != null) {
                    handedBy.get(called).add(hander);
                }
            }
        }
        return handedBy;
    }

    /// What [#settle] decided.
    ///
    /// @param reads    the encodings each template reads, by its position: its declaration alone,
    ///                 or every encoding it can be handed, the run's first where it is one of them
    /// @param handedBy by the same position, the positions of the templates that hand it text, -1
    ///                 standing for the run
    record Readings(Encoding[][] reads, List<List<Integer>> handedBy) {

    }
}
