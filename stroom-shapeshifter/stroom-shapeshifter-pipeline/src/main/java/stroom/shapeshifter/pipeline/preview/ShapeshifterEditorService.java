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

package stroom.shapeshifter.pipeline.preview;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.PatternNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.RegexFlags;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.config.json.JsonText;
import stroom.shapeshifter.config.json.ProjectJson;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.function.Purity;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.pattern.PatternExplode;
import stroom.shapeshifter.engine.pattern.PatternInfo;
import stroom.shapeshifter.engine.pattern.PatternPrint;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.format.api.FormatOption;
import stroom.shapeshifter.format.api.FormatRegistry;
import stroom.shapeshifter.format.api.RecordFormat;
import stroom.shapeshifter.pipeline.doc.StroomFormats;
import stroom.shapeshifter.pipeline.doc.StroomFunctionLibrary;
import stroom.shapeshifter.pipeline.run.CopyPlace;
import stroom.shapeshifter.pipeline.run.ShapeshifterServices;
import stroom.shapeshifter.shared.ShapeshifterFormats;
import stroom.shapeshifter.shared.ShapeshifterFunctions;
import stroom.shapeshifter.shared.ShapeshifterLibrary;
import stroom.shapeshifter.shared.ShapeshifterMessage;
import stroom.shapeshifter.shared.ShapeshifterPatternInfo;
import stroom.shapeshifter.shared.ShapeshifterPatternRequest;
import stroom.shapeshifter.shared.ShapeshifterPreviewRequest;
import stroom.shapeshifter.shared.ShapeshifterText;
import stroom.shapeshifter.shared.ShapeshifterTrace;
import stroom.shapeshifter.shared.ShapeshifterValidation;
import stroom.util.shared.ResourceKey;

import jakarta.inject.Inject;
import jakarta.inject.Provider;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/// The editor's questions (design 43 §5), behind the resource: pure functions of their input, over
/// the engine's own reader, compiler and pattern tools, with Stroom's functions registered so that
/// a call to one of them validates as it will run, and the preview's run over a sample. None of
/// them touches a document.
class ShapeshifterEditorService {

    private final Provider<StroomFunctionLibrary> functionLibraryProvider;
    private final Provider<StroomFormats> formatsProvider;
    private final Provider<StreamSamples> streamSamplesProvider;
    private final Provider<UploadedSamples> uploadedSamplesProvider;
    private final Provider<ShapeshifterServices> servicesProvider;

    @Inject
    ShapeshifterEditorService(final Provider<StroomFunctionLibrary> functionLibraryProvider,
                              final Provider<StroomFormats> formatsProvider,
                              final Provider<StreamSamples> streamSamplesProvider,
                              final Provider<UploadedSamples> uploadedSamplesProvider,
                              final Provider<ShapeshifterServices> servicesProvider) {
        this.functionLibraryProvider = functionLibraryProvider;
        this.formatsProvider = formatsProvider;
        this.streamSamplesProvider = streamSamplesProvider;
        this.uploadedSamplesProvider = uploadedSamplesProvider;
        this.servicesProvider = servicesProvider;
    }

    /// A project read and compiled, as the editor validates it: the canonical text, the compile's
    /// warnings and the notes on what its parts cost, or why it was refused.
    ///
    /// @param projectText the project, as JSON
    /// @return the validation
    public ShapeshifterValidation validate(final String projectText) {
        final List<ShapeshifterMessage> messages = new ArrayList<>();
        final Project project;
        try {
            project = ProjectReader.read(projectText);
        } catch (final ConfigException e) {
            messages.add(message(Severity.FATAL, e.getMessage()));
            return new ShapeshifterValidation(false, messages, null, null);
        }
        final String canonical = ProjectReader.writePretty(project);
        try {
            final CompiledProject compiled = Shapeshifter.compile(project, functionLibraryProvider.get().registry(),
                    formatsProvider.get().registry());
            for (final Message warning : compiled.warnings()) {
                messages.add(message(warning.severity(), warning.text()));
            }
            return new ShapeshifterValidation(true, messages, canonical, ProjectNotes.of(compiled));
        } catch (final ConfigException e) {
            messages.add(message(Severity.FATAL, e.getMessage()));
            return new ShapeshifterValidation(false, messages, canonical, null);
        }
    }

    /// What a pattern is: whether it is valid, its groups, and how it is matched.
    ///
    /// @param request the pattern and its flags
    /// @return what it is
    public ShapeshifterPatternInfo patternInfo(final ShapeshifterPatternRequest request) {
        // Validity is per encoding: `\p{L}` is refused under RAW, a character a table cannot
        // express under that table, and the editor called both valid (design 59 E7)
        final PatternInfo info = PatternInfo.inspectAs(request.getPattern(), request.getEncoding());
        final List<ShapeshifterPatternInfo.Group> groups = info.groups().stream()
                .map(group -> new ShapeshifterPatternInfo.Group(group.index(), group.name(), group.start(),
                        group.end()))
                .toList();
        final String explain = info.valid() ? PatternInfo.explain(request.getPattern(), flags(request)) : null;
        return new ShapeshifterPatternInfo(info.valid(), info.error(), groups, explain);
    }

    /// A pattern written as a pattern tree.
    ///
    /// @param request the pattern and its flags
    /// @return the tree, as JSON
    public ShapeshifterText explode(final ShapeshifterPatternRequest request) {
        final PatternNode tree = PatternExplode.explode(request.getPattern(), flags(request));
        return new ShapeshifterText(JsonText.printPretty(ProjectJson.writePatternNode(tree)));
    }

    /// One run of the sample with a recorder listening (design 43 §5): the trace the navigator
    /// reads. The sample is supplied and never kept: text typed or pasted is run whole, and a
    /// stored record or a file chosen is run whole over its source, however long it is, and shown
    /// in part (design 50 phase 5, 5c; [PreviewRun]).
    ///
    /// @param request the project and the sample
    /// @return the trace
    public ShapeshifterTrace preview(final ShapeshifterPreviewRequest request) {
        // Compiled first: its messages follow the sample's own, which say what the input is
        final List<ShapeshifterMessage> compiling = new ArrayList<>();
        Project project = null;
        CompiledProject compiled = null;
        try {
            project = ProjectReader.read(request.getProject());
            // The compile's warnings are the run's first messages: the run says them again.
            compiled = Shapeshifter.compile(project, functionLibraryProvider.get().registry(),
                    formatsProvider.get().registry());
        } catch (final ConfigException e) {
            compiling.add(message(Severity.FATAL, e.getMessage()));
        }
        final PreviewRun run = new PreviewRun(project, compiled, compiling, servicesProvider == null
                ? CopyPlace.ALONE
                : servicesProvider.get().forPreview());
        if (request.getSample() != null) {
            // In the charset it was shown in, where it came from a trace: a binary record's text
            // is its bytes a byte to a character, and encoded as UTF-8 would be other bytes. Text
            // pasted is written as the project declares its source, so a UTF-16 project is tried
            // on UTF-16 bytes (design 59 Q5), and said where it cannot be
            final String text = request.getSample();
            final String asked = request.getSampleEncoding() != null
                    ? request.getSampleEncoding()
                    : declaredCharset(project);
            final Charset charset = ShownText.ofSample(asked, text);
            if (asked != null && !charset.name().equalsIgnoreCase(asked)
                && !charset.aliases().contains(asked)) {
                compiling.add(0, message(Severity.WARNING, "The sample cannot be written in " + asked
                                                           + ", so it is tried as UTF-8"));
            }
            return run.whole(text.getBytes(charset));
        }
        try {
            if (request.getSampleFile() != null) {
                // A file the caller chose, a binary format's sample (design 50 step 4d2)
                return run.streamed(uploadedSamplesProvider.get().read(request.getSampleFile()), "file");
            }
            if (request.getSourceLocation() == null) {
                return run.whole(new byte[0]);
            }
            // The record the caller named, read as it is stored, under the caller's own
            // permissions (design 18 Q2, design 46 §6.5), and held open for the run
            return streamSamplesProvider.get().withRecord(request.getSourceLocation(),
                    sample -> run.streamed(sample, "record"));
        } catch (final RuntimeException e) {
            if (run.started()) {
                throw e;
            }
            // The sample could not be read - gone, or not this caller's to see. The editor shows
            // it as a message rather than an error page, since the project may still be sound,
            // and what its compile said is said too
            return run.unreadable(e.getMessage());
        }
    }

    // The charset a project declares its source in, or null where it declares none a pasted
    // sample can be written in: auto, raw, or an encoding this build has no charset for
    private static String declaredCharset(final Project project) {
        if (project == null || project.source() == null) {
            return null;
        }
        final Encoding declared = Encoding.fromLabel(project.source().encoding());
        return declared == null || declared == Encoding.AUTO || declared.charset() == null
                ? null
                : declared.charset().name();
    }

    /// Lets go of a sample file the caller uploaded and has since replaced (design 50 step 4d2).
    ///
    /// @param sampleFile the file
    public void forgetSample(final ResourceKey sampleFile) {
        uploadedSamplesProvider.get().forget(sampleFile);
    }

    /// The pattern library the editor offers.
    ///
    /// @return its entries, by name
    public ShapeshifterLibrary library() {
        final List<ShapeshifterLibrary.Entry> entries = new ArrayList<>();
        for (final Map.Entry<String, String> entry : PatternPrint.library().entrySet()) {
            entries.add(new ShapeshifterLibrary.Entry(entry.getKey(), entry.getValue()));
        }
        return new ShapeshifterLibrary(entries);
    }

    /// The encodings the editor offers: the engine's, in its order, less those this build has no
    /// charset for, which the compiler refuses by name.
    ///
    /// @return their labels
    public List<String> encodings() {
        // The engine's vocabulary, in its order, less what this build has no charset for - the
        // compiler refuses those by name, so the forms should not offer them.
        final List<String> labels = new ArrayList<>();
        for (final Encoding encoding : Encoding.values()) {
            if (encoding.isAvailable()) {
                labels.add(encoding.label());
            }
        }
        return labels;
    }

    /// The formats the editor offers: the registry Stroom compiles against, so that the form offers
    /// what validate will take.
    ///
    /// @return each format and its options
    public ShapeshifterFormats formats() {
        // The registry Stroom compiles against, so the form offers what validate will take
        final FormatRegistry registry = formatsProvider.get().registry();
        final List<ShapeshifterFormats.Format> formats = new ArrayList<>();
        for (final String name : registry.names()) {
            final RecordFormat format = registry.format(name);
            final List<ShapeshifterFormats.Option> options = new ArrayList<>();
            for (final FormatOption option : format.options()) {
                options.add(new ShapeshifterFormats.Option(option.name(), optionType(option.type()), option.help()));
            }
            formats.add(new ShapeshifterFormats.Format(name, format.takesRoute(), format.binary(), options));
        }
        return new ShapeshifterFormats(formats);
    }

    /// The functions the editor offers: the registry Stroom compiles against, so that a let offers
    /// what validate will take.
    ///
    /// @return each function, by name, and whether it is impure
    public ShapeshifterFunctions functions() {
        // The registry Stroom compiles against, so a let offers what validate will take
        final List<FunctionDefinition> definitions = new ArrayList<>(
                functionLibraryProvider.get().registry().definitions());
        definitions.sort(Comparator.comparing(FunctionDefinition::name));
        final List<ShapeshifterFunctions.Function> functions = new ArrayList<>();
        for (final FunctionDefinition definition : definitions) {
            functions.add(new ShapeshifterFunctions.Function(definition.name(),
                    definition.purity() == Purity.IMPURE));
        }
        return new ShapeshifterFunctions(functions);
    }

    // The client's kind of an option, named for each of the engine's so that a kind added there
    // fails to compile here until the form is told how to ask for it
    private static ShapeshifterFormats.OptionType optionType(final FormatOption.Type type) {
        return switch (type) {
            case TEXT -> ShapeshifterFormats.OptionType.TEXT;
            case INTEGER -> ShapeshifterFormats.OptionType.INTEGER;
            case BOOLEAN -> ShapeshifterFormats.OptionType.BOOLEAN;
        };
    }

    /// A pattern tree printed as a pattern.
    ///
    /// @param request the tree, the project's named patterns, and the flags
    /// @return the pattern
    public ShapeshifterText print(final ShapeshifterPatternRequest request) {
        final PatternNode tree = ProjectJson.readPatternNode(JsonText.parse(request.getPattern()));
        final Map<String, PatternNode> patterns = request.getPatterns() == null
                ? Map.of()
                : ProjectJson.readPatterns(JsonText.parse(request.getPatterns()));
        return new ShapeshifterText(PatternPrint.print(tree, flags(request), patterns));
    }

    private static RegexFlags flags(final ShapeshifterPatternRequest request) {
        return new RegexFlags(request.isCaseInsensitive(), request.isDotAll());
    }

    private static ShapeshifterMessage message(final Severity severity, final String text) {
        return new ShapeshifterMessage(severity.name(), text);
    }
}
