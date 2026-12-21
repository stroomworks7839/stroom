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

package stroom.shapeshifter.engine.compile;

import stroom.shapeshifter.config.CaptureBinding;
import stroom.shapeshifter.config.Conditions;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.config.Template.MatchLimits;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledCapture;
import stroom.shapeshifter.engine.graph.CompiledCondition;
import stroom.shapeshifter.engine.graph.CompiledConditions;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledOp;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.VarName;
import stroom.shapeshifter.engine.pattern.PatternCompiler;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.text.RegexEncodings;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/// Turns an authored configuration into one that can run.
///
/// Compilation is where a configuration's mistakes are found. A pattern that will not compile
/// is an error now, with the template's name attached, rather than a surprise on the ten
/// thousandth record — which is the whole reason this is a separate pass rather than something
/// the match loop does lazily.
///
/// This class is the pipeline; the passes are their own classes. In order: the source
/// encoding is settled; each template is refused for what a template alone can be wrong about,
/// its match compiled by [MatchCompiler] and its body by [BodyCompiler#compile]; the
/// names templates call and apply to are collected once by [TemplateUses], resolved, and
/// read by D36's dispatch lint against the compiled matches; and the body checks —
/// [ReferenceCheck] and [StructureCheck], zipped per template — run last, the
/// reference refusals judged once every template has been seen. The order is observable, in
/// which error a doubly faulty configuration reports and in which warning comes first, and it
/// is kept exactly.
public final class Compiler {

    private Compiler() {
    }

    /// Compile a configuration.
    ///
    /// @throws ConfigException if anything in it cannot be compiled
    public static CompiledProject compile(final Project project) {
        return compile(project, FunctionRegistry.EMPTY);
    }

    /// Compile a configuration against the functions it may call (design 26 §3): an unknown name
    /// or a wrong arity is a [ConfigException], by name.
    ///
    /// The source's declared encoding is used, and `auto` resolves to UTF-8 — because
    /// there is no input here to look at, and design 32 §6 ruled UTF-8 the default. A caller that
    /// *has* the input should settle the encoding itself and use
    /// [#compile(Project, FunctionRegistry, Encoding)].
    public static CompiledProject compile(final Project project, final FunctionRegistry registry) {
        final Encoding declared = encoding(project.source().encoding());
        return compile(project, registry, declared == Encoding.AUTO ? Encoding.UTF_8 : declared);
    }

    /// Whether a configuration writes text rather than XML events, asked of the model without
    /// compiling it, which no reading of the input changes.
    ///
    /// @param project The configuration.
    /// @return Whether some template writes text or a value, and none writes an element, an
    ///         attribute or a namespace.
    public static boolean writesText(final Project project) {
        return StructureCheck.writesText(project);
    }

    /// Compile a configuration **for a reading** (design 32).
    ///
    /// A compiled model is compiled for one encoding: its patterns are interned under keys that
    /// carry it, its delimiters are pre-encoded. So the encoding is settled before anything here
    /// runs, and this refuses [Encoding#AUTO] rather than accepting an instruction where a
    /// reading belongs.
    ///
    /// That refusal is the invariant, not a formality: `AUTO` reaching a compiler is how
    /// a graph ends up unable to say what it was built for, which is the defect design 32 exists
    /// to remove. The orchestration resolves it — from the declaration, or by sniffing the input —
    /// and pools a model per reading it needs.
    ///
    /// @param source the reading the input is in; never `AUTO`
    public static CompiledProject compile(final Project project,
                                          final FunctionRegistry registry,
                                          final Encoding source) {
        return compile(project, registry, FormatRegistry.EMPTY, source);
    }

    /// Compile a configuration against the functions it may call and the formats it may read
    /// (design 42 §4), the source's declared encoding used as [#compile(Project, FunctionRegistry)]
    /// uses it.
    ///
    /// @param project   the configuration
    /// @param functions the functions it may call
    /// @param formats   the formats its reads may name: a format with no reader here
    ///                  is refused by name
    /// @return the graph
    /// @throws ConfigException if anything in it cannot be compiled
    public static CompiledProject compile(final Project project,
                                          final FunctionRegistry functions,
                                          final FormatRegistry formats) {
        final Encoding declared = encoding(project.source().encoding());
        return compile(project, functions, formats, declared == Encoding.AUTO ? Encoding.UTF_8 : declared);
    }

    /// Compile a configuration for a reading, against the functions it may call and the formats
    /// it may read; as [#compile(Project, FunctionRegistry, Encoding)] with readers.
    ///
    /// @param project  the configuration
    /// @param registry the functions it may call
    /// @param formats  the formats its reads may name
    /// @param source   the reading the input is in; never `AUTO`
    /// @return the graph
    /// @throws ConfigException if anything in it cannot be compiled
    public static CompiledProject compile(final Project project,
                                          final FunctionRegistry registry,
                                          final FormatRegistry formats,
                                          final Encoding source) {
        if (source == Encoding.AUTO) {
            throw new ConfigException("A configuration is compiled for a reading, and 'auto' is "
                                      + "an instruction rather than one: settle the encoding "
                                      + "against the input before compiling");
        }
        // A call names a function or a format, which no name may be both (design 51 M20); said as
        // a compile's refusals are, where the editor shows them
        try {
            formats.refuseNamesOf(name -> registry.lookup(name) != null);
        } catch (final IllegalArgumentException e) {
            throw new ConfigException(e.getMessage());
        }
        final Functions functions = new Functions(registry, formats);
        // What each dispatch reads, by the reader's events it selects (design 51 M16)
        final Reads dispatchReads = Reads.of(project.templates(), formats);
        // A mode's records are at one route, which its reader is made for (design 51 M14, step 4b)
        TemplateUses.refuseRoutes(project);
        // A transcode-family source (design 19 phase 6) is decoded whole to UTF-8 before the
        // window machinery sees it, so everything below compiles as a UTF-8 feed: delimiters,
        // patterns, capture decoding. Spans are offsets into the transcoded bytes —
        // design 19 §4.0's accepted trade for the encodings that never preserved offsets anyway.
        // A text format a reader calls decodes what it reads itself (TextInput, X6).
        final Encoding transcodeFrom = RegexEncodings.needsTranscode(source)
                ? source
                : null;
        if (transcodeFrom != null) {
            refuseStreamRoot(project, transcodeFrom, dispatchReads);
            refuseBinaryReads(project, transcodeFrom, formats, dispatchReads);
        }
        final Encoding encoding = transcodeFrom != null
                ? Encoding.UTF_8
                : source;
        // Names are interned as the graph is built, by whatever compiles a node that names a
        // variable — the same shape the match compiler interns patterns with, and no second
        // walk to keep in step with the first (design 30 §5.5).
        final Interner names = new Interner();
        names.bytes(BytesParams.of(project, dispatchReads));
        // Every declaration first (design 35 §5): what a name holds decides how a capture or a
        // bind anywhere writes it, and a template's captures may be declared by a template
        // compiled after it.
        for (final Template template : project.templates()) {
            for (final Declaration declaration : template.declarations()) {
                names.declare(declaration);
            }
        }
        PatternCompiler.refuseShadowing(project.patterns());
        final MatchCompiler matches = new MatchCompiler(project.patterns());
        final List<CompiledTemplate> templates = new ArrayList<>(project.templates().size());
        final List<Message> warnings = new ArrayList<>();

        final BodyCompiler bodies =
                new BodyCompiler(matches.patterns(), project, functions, names, formats, dispatchReads);
        // How often the document template reads its group 0, the input, which a stream root that
        // reads it once is handed read once in order (design 50 Q-S1)
        int documentReads = 0;
        // What each template reads, where it declares nothing, is what it can be handed (design
        // 50's encoding review, step C): settled over the dispatch graph before any match is
        // compiled for it
        final Encoding[] declarations = new Encoding[project.templates().size()];
        for (int i = 0; i < declarations.length; i++) {
            declarations[i] = declaredEncoding(project.templates().get(i), transcodeFrom);
        }
        final EncodingInheritance.Readings settled =
                EncodingInheritance.settle(project.templates(), declarations, encoding, dispatchReads);
        final Encoding[][] reads = settled.reads();
        // A template handed text in more than one encoding is compiled for each: these are its
        // others, beside the one in the list every template is in, by position
        final CompiledTemplate[][] variants = new CompiledTemplate[declarations.length][];
        int position = 0;
        for (final Template template : project.templates()) {
            refuseCaptures(template);
            final Encoding declared = declarations[position];
            final Encoding[] readings = reads[position];
            // The run's encoding is spelt null, as a template declaring nothing always has been
            final Encoding reading = declared == null && readings[0] == encoding ? null : readings[0];
            final CompiledMatch match = inherited(project, settled, position, declared, readings[0], encoding,
                    () -> matches.compile(template, readings[0], names));
            // Its other readings' matches, compiled while the labels are the template's, which a
            // match of the same pattern in another encoding names alike
            final CompiledMatch[] others = new CompiledMatch[readings.length - 1];
            for (int i = 1; i < readings.length; i++) {
                final Encoding other = readings[i];
                others[i - 1] = inherited(project, settled, position, declared, other, encoding,
                        () -> matches.compile(template, other, names));
            }
            names.template(template.name());
            final CompiledOp[] body = bodies.compile(template);
            // A node a capture reads whole is said to be read by it (design 51 M15)
            names.instruction("capture");
            final CompiledCapture[] captures = CaptureCompiler.compile(template.captures(), names);
            names.instruction(null);
            // The conditions are decided after the match, and reads what it matched (design 51 §6.3)
            final CompiledConditions conditions = conditions(template, bodies, matches, names);
            if (template.match() instanceof MatchExpression.Source) {
                documentReads = names.wholeReads();
            }
            // A record match is finished last: its fields are the labels the body and captures
            // just named (design 42 §2).
            templates.add(template(template, matches.finish(template, match, names),
                    body, reading, captures, conditions, names, dispatchReads));
            if (others.length > 0) {
                // The same body, captures and conditions, which read values by the encodings they carry
                variants[position] = new CompiledTemplate[others.length];
                for (int i = 0; i < others.length; i++) {
                    variants[position][i] = template(template, matches.finish(template, others[i], names),
                            body, readings[i + 1], captures, conditions, names, dispatchReads);
                }
            }
            position++;
        }
        final List<TemplateUses> uses = TemplateUses.of(project);
        TemplateUses.resolveNames(project, uses);
        TemplateUses.refuseReservedMode(uses);
        TemplateUses.lintDispatch(project, dispatchReads, templates, uses, warnings);
        // A reader's refusals first: a mode its events reach is refused for what the reader finds
        // there, before the mode's kinds are compared
        TemplateUses.refuseReads(project, uses, dispatchReads);
        TemplateUses.refuseMixedModes(project, dispatchReads);
        TemplateUses.refuseDocumentCaptures(project);
        final boolean structured = bodyChecks(project, registry, dispatchReads, warnings);
        // The bodies were compiled before the templates they name existed; now they do. This
        // runs before the graph is built rather than after, because linking interns the last
        // names — a call's parameters — and the table handed to the graph has to be the finished
        // one. The old order took the table first and closed it afterwards with a flag.
        // One array, built once the last template is compiled, and handed to everything that
        // holds the compiled set: the linker, the project and the root plan (design 33 §11).
        final CompiledTemplate[] compiled = templates.toArray(new CompiledTemplate[0]);
        bodies.link(compiled, variants, encoding);
        return new CompiledProject(project, compiled,
                encoding, transcodeFrom, warnings, functions.used(), structured, names.names(),
                RootPlanner.plan(project, compiled, formats, documentReads, dispatchReads), bodies.wholeNodes(),
                bodies.keptRecords(), ReaderNotes.of(project.templates(), dispatchReads, formats),
                bodies.handsOnGroups());
    }

    /// A template's `conditions`, compiled (design 51 §6.3), or null where it has none: its `let`, which
    /// may neither write nor change anything, its names, which are its own, and its test. One that
    /// reads no group and no field of the item is decided before the match is tried. The document's
    /// template and a named template have no match for one to test, and are refused it.
    private static CompiledConditions conditions(final Template template,
                                       final BodyCompiler bodies,
                                       final MatchCompiler matches,
                                       final Interner names) {
        final Conditions conditions = template.conditions();
        if (conditions == null) {
            return null;
        }
        // A template with no match is refused one by the model
        if (template.match() instanceof MatchExpression.Source) {
            throw new ConfigException("Template '" + template.name() + "' has conditions, but it is the document's"
                                      + " template, matched once, and has no match for conditions to test");
        }
        final int groups = names.groupReads();
        names.instruction("conditions");
        final CompiledOp[] let = bodies.let(conditions.let());
        final VarName[] bound = new VarName[conditions.let().size()];
        for (int i = 0; i < bound.length; i++) {
            bound[i] = names.intern(((OutputNode.Binding) conditions.let().get(i)).name());
        }
        final CompiledCondition test = ConditionCompiler.compile(conditions.test(), matches.patterns(), names);
        names.instruction(null);
        return new CompiledConditions(let, bound, test, names.groupReads() == groups);
    }

    /// A template's match compiled for an encoding, and where the encoding is one it inherits
    /// rather than declares or reads as the run's, a refusal that says so: a pattern holding a
    /// character the encoding cannot is refused as a declared template's is, but its author never
    /// wrote the encoding down, and is told where it came from and how to say otherwise.
    private static CompiledMatch inherited(final Project project,
                                           final EncodingInheritance.Readings settled,
                                           final int position,
                                           final Encoding declared,
                                           final Encoding reading,
                                           final Encoding run,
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

    /// E3: a template's declared encoding overrides the source's — for the byte form of its
    /// delimiters at compile time, and for reading its captures at run time.
    ///
    /// @return the override, or null when the template reads the source's encoding
    private static Encoding declaredEncoding(final Template template, final Encoding transcodeFrom) {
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

    /// Every check that reads a template body, in one walk each (E27): the reference check's
    /// walk collects and lints as it goes, the structure check's judges as it goes, zipped per
    /// template so that which error a doubly faulty template reports is decided by their order
    /// within the template, as it always was; the reference refusals are judged last, once every
    /// template has been seen.
    ///
    /// @return whether any template writes structure (design 20 §7)
    private static boolean bodyChecks(final Project project,
                                      final FunctionRegistry registry,
                                      final Reads reads,
                                      final List<Message> warnings) {
        final ReferenceCheck references = new ReferenceCheck(project, registry, reads, warnings);
        boolean structured = false;
        for (final Template template : project.templates()) {
            references.template(template);
            structured |= StructureCheck.check(template);
        }
        references.report();
        return structured;
    }

    /// The encoding a configuration's label names.
    ///
    /// An unknown name is a configuration error, and so is a known name this build has no
    /// charset for — better to say so now than to read a stream as something it is not.
    private static Encoding encoding(final String label) {
        if (label == null || label.isBlank()) {
            return Encoding.AUTO;
        }
        final Encoding encoding = Encoding.fromLabel(label);
        if (encoding == null) {
            throw new ConfigException("Unknown encoding: " + label);
        }
        if (!encoding.isAvailable()) {
            throw new ConfigException("This build has no charset for " + encoding.label());
        }
        return encoding;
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
    private static CompiledTemplate template(final Template template,
                                             final CompiledMatch match,
                                             final CompiledOp[] body,
                                             final Encoding encoding,
                                             final CompiledCapture[] captures,
                                             final CompiledConditions conditions,
                                             final Interner names,
                                             final Reads reads) {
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
        for (final OutputNode.Call call : reads.calls(template)) {
            if (call.name() != null) {
                readers.add(names.intern(call.name()));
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

    // A stream root reads the input's bytes as stored (design 50 Q-P9), and a source decoded to
    // UTF-8 first has its byte modes compiled for UTF-8: handed the stored bytes, they would match
    // nothing, and say nothing of why. One whose every apply-templates reads a format, and which
    // captures nothing, hands its input to no byte mode: a binary format reads bytes no encoding
    // describes, and a text format decodes them as the stream says they are (WholeStream)
    // A byte template that reads the input's bytes as a binary format, over a source decoded to
    // UTF-8 before it is read: what it would be handed is the decoding, which no binary file
    // survives (design 50 3f's review). A stream root that only reads is handed the bytes as
    // stored, and is not refused; one that hands them to a byte mode is, above.
    private static void refuseBinaryReads(final Project project,
                                          final Encoding transcodeFrom,
                                          final FormatRegistry formats,
                                          final Reads reads) {
        for (final Template template : project.templates()) {
            final String format = template.match() instanceof MatchExpression.Source
                    ? null
                    : RootPlanner.binaryRead(template, formats, reads);
            if (format != null) {
                throw new ConfigException("Template '" + template.name() + "' reads " + format + ", a binary "
                                          + "format, from the input's bytes, but the source is "
                                          + transcodeFrom.label() + ", which is decoded to UTF-8 before it is "
                                          + "read: it would be handed the decoding, not the bytes as stored");
            }
        }
    }

    private static void refuseStreamRoot(final Project project, final Encoding transcodeFrom, final Reads reads) {
        for (final Template template : project.templates()) {
            if (template.match() instanceof MatchExpression.Source && RootPlanner.streamRoot(template, reads)
                && !(template.captures().isEmpty() && reads.only(template, template.body()))) {
                throw new ConfigException("Template '" + template.name() + "' reads its input as a stream, its"
                                          + " bytes as stored, but the source is " + transcodeFrom.label()
                                          + ", which is decoded to UTF-8 before it is read, and every byte mode"
                                          + " compiled for that: a document that hands its input to a byte mode"
                                          + " reads it decoded");
            }
        }
    }
}
