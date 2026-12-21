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

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.pattern.PatternCompiler;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.text.RegexEncodings;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/// Turns an authored configuration into one that can run.
///
/// Compilation is where a configuration's mistakes are found. A pattern that will not compile
/// is an error now, with the template's name attached, rather than a surprise on the ten
/// thousandth record — which is the whole reason this is a separate pass rather than something
/// the match loop does lazily.
///
/// This class is the pipeline; the passes are their own classes. In order: the source
/// encoding is settled, and a mode's records refused where they are at more than one route;
/// each template is compiled by [TemplateCompiler], which refuses what a template alone can be
/// wrong about and compiles its match by [MatchCompiler] and its body by
/// [BodyCompiler#compile]; the names templates call and apply to are collected once by
/// [TemplateUses], and [DispatchChecks] resolves them, runs D36's dispatch lint against the
/// compiled matches, and refuses what a dispatch cannot do; the body checks, [ReferenceCheck]
/// and [StructureCheck] zipped per template, run next, the reference refusals judged once every
/// template has been seen; and the [Linker] finishes what names a template, now that every
/// template exists. The order is observable, in which error a doubly faulty configuration
/// reports and in which warning comes first, and it is kept exactly.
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
        DispatchChecks.refuseRoutes(project);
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
        // Which references are bytes (design 51 M5), and which modes hold records: found once, and
        // read by the bodies' compiler and their checks alike
        final BytesParams bytesParams = BytesParams.of(project, dispatchReads);
        final Set<String> recordModes = recordModes(project);
        names.scope().bytes(bytesParams);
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
        final List<Message> warnings = new ArrayList<>();
        final Linker linker = new Linker(names, formats);
        final BodyCompiler bodies =
                new BodyCompiler(matches.patterns(), project, functions, names, formats, dispatchReads, recordModes,
                        linker);
        // What each template reads, where it declares nothing, is what it can be handed (design
        // 50's encoding review, step C): settled over the dispatch graph before any match is
        // compiled for it
        final Encoding[] declarations = new Encoding[project.templates().size()];
        for (int i = 0; i < declarations.length; i++) {
            declarations[i] = TemplateCompiler.declaredEncoding(project.templates().get(i), transcodeFrom);
        }
        final EncodingInheritance.Readings settled =
                EncodingInheritance.settle(project.templates(), declarations, encoding, dispatchReads);
        final TemplateCompiler templates = new TemplateCompiler(project, settled, declarations, encoding, matches,
                bodies, names, dispatchReads);
        for (int position = 0; position < declarations.length; position++) {
            templates.compile(project.templates().get(position), position);
        }
        final List<TemplateUses> uses = TemplateUses.of(project);
        DispatchChecks.resolveNames(project, uses);
        DispatchChecks.refuseReservedMode(uses);
        DispatchChecks.lintDispatch(project, dispatchReads, templates.compiled(), uses, warnings);
        // A reader's refusals first: a mode its events reach is refused for what the reader finds
        // there, before the mode's kinds are compared
        DispatchChecks.refuseReads(project, uses, dispatchReads, recordModes);
        DispatchChecks.refuseMixedModes(project, dispatchReads, recordModes);
        DispatchChecks.refuseDocumentCaptures(project);
        final boolean structured = bodyChecks(project, registry, dispatchReads, bytesParams, recordModes, warnings);
        // The bodies were compiled before the templates they name existed; now they do. This
        // runs before the graph is built rather than after, because linking interns the last
        // names — a call's parameters — and the table handed to the graph has to be the finished
        // one. The old order took the table first and closed it afterwards with a flag.
        // One array, built once the last template is compiled, and handed to everything that
        // holds the compiled set: the linker, the project and the root plan (design 33 §11).
        final CompiledTemplate[] compiled = templates.compiled().toArray(new CompiledTemplate[0]);
        linker.link(compiled, templates.variants(), encoding);
        return new CompiledProject(project, compiled,
                encoding, transcodeFrom, warnings, functions.used(), structured, names.names(),
                RootPlanner.plan(project, compiled, formats, templates.documentReads(), dispatchReads),
                linker.wholeNodes(), linker.keptRecords(), ReaderNotes.of(project.templates(), dispatchReads, formats),
                linker.handsOnGroups());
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
                                      final BytesParams bytesParams,
                                      final Set<String> recordModes,
                                      final List<Message> warnings) {
        final ReferenceCheck references =
                new ReferenceCheck(project, registry, reads, bytesParams, recordModes, warnings);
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

    /// The modes whose templates are records, from the model, so that an apply-templates is
    /// compiled to its instruction before the templates it names have compiled; every other mode
    /// is bytes. Whether a mode mixes them is [DispatchChecks]'s to refuse.
    ///
    /// @param project the project, its templates' matches and modes as the model holds them
    /// @return each mode that holds a record template
    private static Set<String> recordModes(final Project project) {
        final Set<String> modes = new HashSet<>();
        for (final Template template : project.templates()) {
            if (template.match() instanceof MatchExpression.Path) {
                modes.add(template.mode());
            }
        }
        return modes;
    }
}
