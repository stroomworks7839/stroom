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

import stroom.shapeshifter.config.CaptureBinding;
import stroom.shapeshifter.config.Conditions;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.Instruction;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.config.Template.MatchLimits;
import stroom.shapeshifter.engine.graph.CompiledCapture;
import stroom.shapeshifter.engine.graph.CompiledCondition;
import stroom.shapeshifter.engine.graph.CompiledConditions;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledOp;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.VarName;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.text.RegexEncodings;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/// The compiler of one template at a time, in authored order: what a template alone can be wrong
/// about refused, its match compiled for each reading it is handed text in, its body, captures and
/// conditions compiled, and everything the match loop would otherwise ask the model for decided
/// once (design 29 §3.1, D51). The [Compiler] is the pipeline around it; this is the step it
/// repeats.
///
/// One instance per compile. What it compiles is collected here: the templates in authored order,
/// each one's variants for its other readings, and how often the document's template reads its
/// input.
final class TemplateCompiler {

    private final Project project;
    // Which encodings each template is handed text in, and by whom
    private final EncodingInheritance.Readings settled;
    // What each template declares it reads in, by position, or null for nothing
    private final Encoding[] declarations;
    // The encoding the project is compiled for
    private final Encoding run;
    private final MatchCompiler matches;
    private final BodyCompiler bodies;
    private final Interner names;
    // What each dispatch reads, by the reader's events it selects (design 51 M16)
    private final Reads reads;

    private final List<CompiledTemplate> templates;
    // A template handed text in more than one encoding is compiled for each: these are its
    // others, beside the one in the list every template is in, by position
    private final CompiledTemplate[][] variants;
    // How often the document template reads its group 0, the input, which a stream root that
    // reads it once is handed read once in order (design 50 Q-S1)
    private int documentReads;

    /// @param project      the configuration
    /// @param settled      which encodings each template is handed text in, settled over the
    ///                     dispatch graph
    /// @param declarations what each template declares it reads in, by position, or null
    /// @param run          the encoding the project is compiled for
    /// @param matches      the match compiler, its patterns interned
    /// @param bodies       the body compiler
    /// @param names        the compile's name table
    /// @param reads        what each dispatch reads
    TemplateCompiler(final Project project,
                     final EncodingInheritance.Readings settled,
                     final Encoding[] declarations,
                     final Encoding run,
                     final MatchCompiler matches,
                     final BodyCompiler bodies,
                     final Interner names,
                     final Reads reads) {
        this.project = project;
        this.settled = settled;
        this.declarations = declarations;
        this.run = run;
        this.matches = matches;
        this.bodies = bodies;
        this.names = names;
        this.reads = reads;
        this.templates = new ArrayList<>(declarations.length);
        this.variants = new CompiledTemplate[declarations.length][];
    }

    /// Compile the next template.
    ///
    /// @param template the template
    /// @param position its position in the project, which every template before it has compiled
    /// @throws ConfigException if anything in it cannot be compiled
    void compile(final Template template, final int position) {
        refuseCaptures(template);
        final Encoding declared = declarations[position];
        final Encoding[] readings = settled.reads()[position];
        // The run's encoding is spelt null, as a template declaring nothing always has been
        final Encoding reading = declared == null && readings[0] == run ? null : readings[0];
        final CompiledMatch match = inherited(position, declared, readings[0],
                () -> matches.compile(template, readings[0], names));
        // Its other readings' matches, compiled while the labels are the template's, which a
        // match of the same pattern in another encoding names alike
        final CompiledMatch[] others = new CompiledMatch[readings.length - 1];
        for (int i = 1; i < readings.length; i++) {
            final Encoding other = readings[i];
            others[i - 1] = inherited(position, declared, other,
                    () -> matches.compile(template, other, names));
        }
        names.scope().template(template.name());
        final CompiledOp[] body = bodies.compile(template);
        // A node a capture reads whole is said to be read by it (design 51 M15)
        names.scope().instruction("capture");
        final CompiledCapture[] captures = CaptureCompiler.compile(template.captures(), names);
        names.scope().instruction(null);
        // The conditions are decided after the match, and reads what it matched (design 51 §6.3)
        final CompiledConditions conditions = conditions(template);
        if (template.match() instanceof MatchExpression.Source) {
            documentReads = names.scope().wholeReads();
        }
        // A record match is finished last: its fields are the labels the body and captures
        // just named (design 42 §2).
        templates.add(template(template, matches.finish(template, match, names),
                body, reading, captures, conditions));
        if (others.length > 0) {
            // The same body, captures and conditions, which read values by the encodings they carry
            variants[position] = new CompiledTemplate[others.length];
            for (int i = 0; i < others.length; i++) {
                variants[position][i] = template(template, matches.finish(template, others[i], names),
                        body, readings[i + 1], captures, conditions);
            }
        }
    }

    /// The templates compiled, in authored order.
    ///
    /// @return the templates
    List<CompiledTemplate> compiled() {
        return templates;
    }

    /// Each template's compilings for the other readings it can be handed text in, by position.
    ///
    /// @return the variants, null where a template has none
    CompiledTemplate[][] variants() {
        return variants;
    }

    /// How often the document's template reads its input, its group 0.
    ///
    /// @return the count, a call counted as more than one
    int documentReads() {
        return documentReads;
    }

    /// E3: a template's declared encoding overrides the source's — for the byte form of its
    /// delimiters at compile time, and for reading its captures at run time.
    ///
    /// @param template      the template
    /// @param transcodeFrom the encoding a source decoded whole to UTF-8 is in, or null
    /// @return the override, or null when the template reads the source's encoding
    /// @throws ConfigException where the template declares an encoding it cannot read in
    static Encoding declaredEncoding(final Template template, final Encoding transcodeFrom) {
        if (template.encoding() == null) {
            return null;
        }
        Encoding declared = Encoding.fromLabel(template.encoding());
        if (declared == null) {
            throw new ConfigException("Template '" + template.name()
                                      + "' declares an unknown encoding: " + template.encoding());
        }
        if (!declared.isAvailable()) {
            // The same refusal the source encoding gets: a charset this runtime lacks is
            // refused by name, never quietly approximated by a neighbour (E22).
            throw new ConfigException("Template '" + template.name() + "' declares "
                                      + declared.label() + ", and this build has no charset for it");
        }
        if (declared == Encoding.AUTO) {
            declared = null;
        }
        if (declared != null && RegexEncodings.needsTranscode(declared)) {
            // A template shares the source's byte stream, so there is nothing it
            // could transcode alone; the stage is whole-source (design 19 phase 6).
            throw new ConfigException("Template '" + template.name() + "' declares "
                    + declared.label() + ", which is served by transcoding — declare"
                    + " it on the source, where the stream can be transcoded whole");
        }
        if (declared != null && transcodeFrom != null) {
            // E3's per-template encodings describe rows of a mixed byte stream, and a
            // transcoded source has no mixed stream left — every template sees the decoder's
            // UTF-8, so an override would compile a machine for bytes the template can never see.
            throw new ConfigException("Template '" + template.name() + "' declares "
                    + declared.label() + ", but the " + transcodeFrom.label()
                    + " source is transcoded whole to UTF-8, so no template sees "
                    + declared.label() + " bytes; remove the template encoding");
        }
        return declared;
    }

    /// A template's `conditions`, compiled (design 51 §6.3), or null where it has none: its `let`, which
    /// may neither write nor change anything, its names, which are its own, and its test. One that
    /// reads no group and no field of the item is decided before the match is tried. The document's
    /// template and a named template have no match for one to test, and are refused it.
    private CompiledConditions conditions(final Template template) {
        final Conditions conditions = template.conditions();
        if (conditions == null) {
            return null;
        }
        // A template with no match is refused one by the model
        if (template.match() instanceof MatchExpression.Source) {
            throw new ConfigException("Template '" + template.name() + "' has conditions, but it is the document's"
                                      + " template, matched once, and has no match for conditions to test");
        }
        final int groups = names.scope().groupReads();
        names.scope().instruction("conditions");
        final CompiledOp[] let = bodies.let(conditions.let());
        final VarName[] bound = new VarName[conditions.let().size()];
        for (int i = 0; i < bound.length; i++) {
            bound[i] = names.intern(((Instruction.Binding) conditions.let().get(i)).name());
        }
        final CompiledCondition test = ConditionCompiler.compile(conditions.test(), matches.patterns(), names);
        names.scope().instruction(null);
        return new CompiledConditions(let, bound, test, names.scope().groupReads() == groups);
    }

    /// A template's match compiled for an encoding, and where the encoding is one it inherits
    /// rather than declares or reads as the run's, a refusal that says so: a pattern holding a
    /// character the encoding cannot is refused as a declared template's is, but its author never
    /// wrote the encoding down, and is told where it came from and how to say otherwise.
    private CompiledMatch inherited(final int position,
                                    final Encoding declared,
                                    final Encoding reading,
                                    final Supplier<CompiledMatch> compile) {
        if (declared != null || reading == run) {
            return compile.get();
        }
        try {
            return compile.get();
        } catch (final ConfigException refused) {
            final List<String> handers = new ArrayList<>();
            for (final int hander : settled.handedBy().get(position)) {
                if (hander >= 0) {
                    handers.add("'" + project.templates().get(hander).name() + "'");
                }
            }
            throw new ConfigException(refused.getMessage() + "\n(compiled for " + reading.label()
                                      + ", which it inherits from the templates handing it text, "
                                      + String.join(", ", handers) + ": declare the template's encoding"
                                      + " to say which it reads)", refused);
        }
    }

    /// What a template's captures alone can be wrong about.
    private static void refuseCaptures(final Template template) {
        // An eater's matches do not count, so its captures would have no index to bind
        // at — and a binding would trip the first-match restart of a list (D36, §8b).
        if (template.consume() && !template.captures().isEmpty()) {
            throw new ConfigException("Template '" + template.name()
                                      + "' is marked consume but declares captures: an eater's"
                                      + " matches do not count, so there is no index to bind them at");
        }
        // Nor limits, which count matches: an eater's would count nothing
        final Template.MatchLimits limits = template.matchLimits();
        if (template.consume() && limits != null && (limits.minMatch() > 0
                || limits.maxMatch() != Template.MatchLimits.UNLIMITED || limits.onlyMatch() != null
                || limits.ofParent())) {
            throw new ConfigException("Template '" + template.name()
                                      + "' is marked consume but has match limits: an eater's matches"
                                      + " do not count, so there is nothing for them to limit");
        }
    }

    /// The match indices whose bodies run, as a sorted `int[]`, or null for all of them.
    ///
    /// The authored form is a `Set<Integer>` and stays one — the model stays the model
    /// (D35) — but `Level` tests it on **every match**, up to 569,199 times per operation
    /// on the strict Windows-event row, and a hash lookup that boxes an `Integer` to ask
    /// "is this the second match?" is the wrong shape for that. Sorted so the array is
    /// deterministic; a set's iteration order is not.
    private static int[] onlyMatch(final Template template) {
        final Set<Integer> only = template.matchLimits().onlyMatch();
        if (only == null || template.matchLimits().ofParent()) {
            return null;
        }
        return only.stream().mapToInt(Integer::intValue).sorted().toArray();
    }

    /// The parent's match indices a template is a candidate at, sorted, or null where it counts its
    /// own (design 51 M10): decided once on the way into a level, so it costs nothing per
    /// attempt. The document's template is matched once, at no parent's match, and is refused one.
    private static int[] parentOnly(final Template template) {
        final MatchLimits limits = template.matchLimits();
        if (!limits.ofParent()) {
            return null;
        }
        if (template.match() instanceof MatchExpression.Source) {
            throw new ConfigException("Template '" + template.name() + "' counts its parent's matches, but it is"
                                      + " the document's template, matched once, with no parent");
        }
        return limits.onlyMatch().stream().mapToInt(Integer::intValue).sorted().toArray();
    }

    /// Compile a template, deciding here everything the match loop would otherwise ask the
    /// authored [Template] for on every candidate, every match and every level entry
    /// (design 29 §3.1, D51). The model stays the model, carried for names, identifiers and
    /// messages; the loop reads the fields beside it.
    private CompiledTemplate template(final Template template,
                                      final CompiledMatch match,
                                      final CompiledOp[] body,
                                      final Encoding encoding,
                                      final CompiledCapture[] captures,
                                      final CompiledConditions conditions) {
        // What the template declares is what its entry pushes and its exit restores (design 35
        // §4): the slots, settled here so the run never asks the model.
        final List<VarName> declared = new ArrayList<>();
        final List<TypedValue> initial = new ArrayList<>();
        for (final Declaration declaration : template.declarations()) {
            declared.add(names.intern(declaration.name()));
            // A map declared with entries starts as that table on every entry (design 35 §5,
            // what value-map used to be); everything else starts unset.
            TypedValue start = null;
            if (!declaration.entries().isEmpty()) {
                final TypedValue.Map table = new TypedValue.Map();
                for (final Declaration.Entry entry : declaration.entries()) {
                    if (!table.contains(TypedValue.of(entry.from()))) {
                        table.put(TypedValue.of(entry.from()), TypedValue.of(entry.to()));
                    }
                }
                start = table;
            }
            initial.add(start);
        }
        // A template reached by dispatch declares its parameters on entry, each its default or
        // unset, and the apply that reached it sets those it passes (design 52 F1). One called by
        // name has them bound by its call instead, which knows what the call site supplies.
        final List<VarName> params = new ArrayList<>();
        if (!template.named()) {
            for (final Template.ParamDecl param : template.param()) {
                final VarName name = names.intern(param.name());
                params.add(name);
                declared.add(name);
                initial.add(param.defaultValue() == null ? null : TypedValue.of(param.defaultValue()));
            }
        }
        // A reader's events are the template's own, declared in place by its call (design 51
        // M16): unset on every entry, as a declaration is, so that a dispatch never reads events
        // another entry bound
        final List<VarName> readers = new ArrayList<>();
        for (final Instruction.Read read : reads.readsIn(template)) {
            if (read.name() != null) {
                readers.add(names.intern(read.name()));
            }
        }
        declared.addAll(readers);
        for (int i = 0; i < readers.size(); i++) {
            initial.add(null);
        }
        // The lists a capture fills restart at the template's first match of a sequence —
        // DS3's own rule (E19), kept as the capture's: a list declared for the run would
        // otherwise keep an earlier sequence's tail past this one's length. A scalar needs no
        // clearing, because a capture assigns it.
        final List<VarName> clear = new ArrayList<>();
        for (final CaptureBinding capture : template.captures()) {
            final VarName name = names.intern(capture.name());
            if (!(capture.select() instanceof CaptureBinding.CaptureSource.KeyValue)
                && names.typeOf(capture.name()) == Declaration.Type.LIST) {
                clear.add(name);
            }
        }
        return new CompiledTemplate(template, match, body, encoding, captures,
                template.matchLimits().maxMatch(),
                template.consume(),
                // A delimiter template's content is the field, group 1; every other template's
                // is the whole match. The group that carries the delimiter too is not it.
                template.match() instanceof MatchExpression.Delimiter ? 1 : 0,
                onlyMatch(template),
                parentOnly(template),
                conditions,
                clear.toArray(VarName[]::new),
                declared.toArray(VarName[]::new),
                initial.toArray(TypedValue[]::new),
                readers.toArray(VarName[]::new),
                params.toArray(VarName[]::new));
    }
}
