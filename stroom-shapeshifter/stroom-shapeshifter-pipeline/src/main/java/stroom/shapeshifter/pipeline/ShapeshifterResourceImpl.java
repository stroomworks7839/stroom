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

package stroom.shapeshifter.pipeline;

import stroom.docref.DocRef;
import stroom.docstore.api.DocumentResourceHelper;
import stroom.event.logging.rs.api.AutoLogged;
import stroom.event.logging.rs.api.AutoLogged.OperationType;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.PatternNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.config.Template.RegexFlags;
import stroom.shapeshifter.config.json.JsonText;
import stroom.shapeshifter.config.json.ProjectJson;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.PatternExplode;
import stroom.shapeshifter.engine.PatternInfo;
import stroom.shapeshifter.engine.PatternPrint;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.TraceRecorder;
import stroom.shapeshifter.engine.format.FormatOption;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.shared.ShapeshifterDoc;
import stroom.shapeshifter.shared.ShapeshifterFormats;
import stroom.shapeshifter.shared.ShapeshifterLibrary;
import stroom.shapeshifter.shared.ShapeshifterMessage;
import stroom.shapeshifter.shared.ShapeshifterPatternInfo;
import stroom.shapeshifter.shared.ShapeshifterPatternRequest;
import stroom.shapeshifter.shared.ShapeshifterPreviewRequest;
import stroom.shapeshifter.shared.ShapeshifterResource;
import stroom.shapeshifter.shared.ShapeshifterText;
import stroom.shapeshifter.shared.ShapeshifterTrace;
import stroom.shapeshifter.shared.ShapeshifterValidation;
import stroom.util.shared.EntityServiceException;
import stroom.util.shared.ResourceKey;

import jakarta.inject.Inject;
import jakarta.inject.Provider;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

@AutoLogged
class ShapeshifterResourceImpl implements ShapeshifterResource {

    private final Provider<ShapeshifterStore> storeProvider;
    private final Provider<DocumentResourceHelper> documentResourceHelperProvider;
    private final Provider<StroomFunctionLibrary> functionLibraryProvider;
    private final Provider<StroomFormats> formatsProvider;
    private final Provider<StreamSamples> streamSamplesProvider;
    private final Provider<UploadedSamples> uploadedSamplesProvider;

    @Inject
    ShapeshifterResourceImpl(final Provider<ShapeshifterStore> storeProvider,
                             final Provider<DocumentResourceHelper> documentResourceHelperProvider,
                             final Provider<StroomFunctionLibrary> functionLibraryProvider,
                             final Provider<StroomFormats> formatsProvider,
                             final Provider<StreamSamples> streamSamplesProvider,
                             final Provider<UploadedSamples> uploadedSamplesProvider) {
        this.storeProvider = storeProvider;
        this.documentResourceHelperProvider = documentResourceHelperProvider;
        this.functionLibraryProvider = functionLibraryProvider;
        this.formatsProvider = formatsProvider;
        this.streamSamplesProvider = streamSamplesProvider;
        this.uploadedSamplesProvider = uploadedSamplesProvider;
    }

    @Override
    public ShapeshifterDoc fetch(final String uuid) {
        return documentResourceHelperProvider.get().read(storeProvider.get(), ShapeshifterDoc.getDocRef(uuid));
    }

    @Override
    public ShapeshifterDoc update(final String uuid, final ShapeshifterDoc doc) {
        if (doc.getUuid() == null || !doc.getUuid().equals(uuid)) {
            throw new EntityServiceException("The document UUID must match the update UUID");
        }
        return documentResourceHelperProvider.get().update(storeProvider.get(), doc);
    }

    @Override
    public ShapeshifterDoc create(final String name) {
        final ShapeshifterStore store = storeProvider.get();
        final DocRef docRef = store.createDocument(name);
        return store.readDocument(docRef);
    }

    // The editor's questions (design 43 §5): pure functions of their input, over the engine's own
    // reader, compiler and pattern tools, with Stroom's functions registered so that a call to
    // one of them validates as it will run. None of them touches a document, so none is logged.

    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public ShapeshifterValidation validate(final String projectText) {
        final List<ShapeshifterMessage> messages = new ArrayList<>();
        final Project project;
        try {
            project = ProjectReader.read(projectText);
        } catch (final ConfigException e) {
            messages.add(message(Severity.FATAL, e.getMessage()));
            return new ShapeshifterValidation(false, messages, null);
        }
        final String canonical = ProjectReader.writePretty(project);
        try {
            final CompiledProject compiled = Shapeshifter.compile(project, functionLibraryProvider.get().registry(),
                    formatsProvider.get().registry());
            for (final Message warning : compiled.warnings()) {
                messages.add(message(warning.severity(), warning.text()));
            }
            return new ShapeshifterValidation(true, messages, canonical);
        } catch (final ConfigException e) {
            messages.add(message(Severity.FATAL, e.getMessage()));
            return new ShapeshifterValidation(false, messages, canonical);
        }
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public ShapeshifterPatternInfo patternInfo(final ShapeshifterPatternRequest request) {
        final PatternInfo info = PatternInfo.inspect(request.getPattern());
        final List<ShapeshifterPatternInfo.Group> groups = info.groups().stream()
                .map(group -> new ShapeshifterPatternInfo.Group(group.index(), group.name(), group.start(),
                        group.end()))
                .toList();
        final String explain = info.valid() ? PatternInfo.explain(request.getPattern(), flags(request)) : null;
        return new ShapeshifterPatternInfo(info.valid(), info.error(), groups, explain);
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public ShapeshifterText explode(final ShapeshifterPatternRequest request) {
        final PatternNode tree = PatternExplode.explode(request.getPattern(), flags(request));
        return new ShapeshifterText(JsonText.printPretty(ProjectJson.writePatternNode(tree)));
    }

    /// One record, run whole, with a recorder listening (design 43 §5): the trace the navigator
    /// reads. The sample is supplied and never kept; the run is the engine's ordinary run with an
    /// instrument, so what the trace shows is what production does (D35's decoration rule).
    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public ShapeshifterTrace preview(final ShapeshifterPreviewRequest request) {
        // Compiled first, since what the configuration reads says how much of a stream's record
        // to read: a binary format's whole, a text's as much as the viewer shows. Its messages
        // follow the sample's own, which say what the input is.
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
        final StreamSamples.Sample sample;
        try {
            sample = sampleOf(request, compiled != null && compiled.readsBytes());
        } catch (final RuntimeException e) {
            // The record could not be read - gone, or not this caller's to see. The editor shows
            // it as a message rather than an error page, since the project may still be sound.
            return new ShapeshifterTrace(false, false, "", null, List.of(), List.of(), List.of(), List.of(), List.of(),
                    List.of(), List.of(), 0, List.of(),
                    List.of(message(Severity.FATAL, "The sample could not be read: " + e.getMessage())), 0);
        }
        final byte[] input = sample.bytes();
        final List<ShapeshifterMessage> messages = new ArrayList<>();
        // What the sample was read from: a file the caller chose, or a stored record
        final String from = request.getSample() == null && request.getSampleFile() != null
                ? "file"
                : "record";
        if (sample.truncated()) {
            messages.add(message(Severity.WARNING, "The sample is the first " + input.length
                                                   + " bytes of the " + from + ", which holds more"));
        }
        if (sample.shown() < input.length) {
            messages.add(message(Severity.INFO, "The input shown is the first " + sample.shown() + " bytes of the "
                                                + input.length + " the " + from + " was run over"));
        }
        messages.addAll(compiling);
        // A binary record is run whole and shown in part: only the part shown is decoded and
        // indexed for the client, since a record read whole may be hundreds of megabytes and an
        // index of it four bytes to each of its own. Nothing in a row's frame lies in the input,
        // so no frame points past it.
        final byte[] shownInput = sample.shown() < input.length
                ? Arrays.copyOf(input, sample.shown())
                : input;
        final ShownText shown = ShownText.input(shownInput, project == null || project.source() == null
                ? null
                : project.source().encoding());
        if (compiled == null) {
            return new ShapeshifterTrace(false, true, shown.text(shownInput), null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), 0, List.of(), messages, 0,
                    shown.charset().name());
        }
        final TraceRecorder recorder = new TraceRecorder();
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final long started = System.nanoTime();
        Shapeshifter.runWhole(compiled, input, new XmlByteSink(out), recorder);
        final long runNanos = System.nanoTime() - started;
        // Every message of the run, in order, with the frame it was said in.
        for (final TraceRecorder.Said said : recorder.said()) {
            messages.add(new ShapeshifterMessage(said.message().severity().name(), said.message().text(),
                    said.frameId()));
        }
        // The client holds strings: every offset crosses the wire in characters (TraceChars).
        final TraceChars chars = new TraceChars(recorder, shownInput, shown, out.toByteArray());
        return new ShapeshifterTrace(true, true, chars.input(), chars.output(),
                chars.frames(),
                chars.captures(), chars.groups(), chars.outputs(), chars.attempts(), chars.guards(),
                chars.instructions(),
                recorder.attemptsSeen(),
                timings(recorder), messages, runNanos, shown.charset().name());
    }

    /// Lets go of a sample file the caller uploaded and has since replaced (design 50 step 4d2).
    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public void forgetSample(final ResourceKey sampleFile) {
        uploadedSamplesProvider.get().forget(sampleFile);
    }

    /// The bytes to run over: the text the caller sent, as UTF-8, or the record it named, read as
    /// it is stored, under the caller's own permissions (design 18 Q2 - the document never holds
    /// data, so the editor asks for it by location every run; design 46 §6.5 - a binary record
    /// reaches the engine as its bytes, not as text decoded and re-encoded), whole when the
    /// configuration reads a binary format.
    private StreamSamples.Sample sampleOf(final ShapeshifterPreviewRequest request, final boolean whole) {
        if (request.getSample() != null) {
            // In the charset it was shown in, where it came from a trace: a binary record's text
            // is its bytes a byte to a character, and encoded as UTF-8 would be other bytes
            final String text = request.getSample();
            return new StreamSamples.Sample(text.getBytes(ShownText.ofSample(request.getSampleEncoding(), text)),
                    false);
        }
        if (request.getSampleFile() != null) {
            // A file the caller chose, a binary format's sample (design 50 step 4d2): its bytes
            return uploadedSamplesProvider.get().read(request.getSampleFile());
        }
        if (request.getSourceLocation() == null) {
            return new StreamSamples.Sample(new byte[0], false);
        }
        return streamSamplesProvider.get().read(request.getSourceLocation(), whole);
    }

    private static List<ShapeshifterTrace.Timing> timings(final TraceRecorder recorder) {
        final List<ShapeshifterTrace.Timing> timings = new ArrayList<>();
        for (final Map.Entry<String, TraceRecorder.Timing> e : recorder.timings().entrySet()) {
            timings.add(new ShapeshifterTrace.Timing(e.getKey(), e.getValue().attempts(), e.getValue().matched(),
                    e.getValue().nanos()));
        }
        return timings;
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
    public ShapeshifterLibrary library() {
        final List<ShapeshifterLibrary.Entry> entries = new ArrayList<>();
        for (final Map.Entry<String, String> entry : PatternPrint.library().entrySet()) {
            entries.add(new ShapeshifterLibrary.Entry(entry.getKey(), entry.getValue()));
        }
        return new ShapeshifterLibrary(entries);
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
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

    @AutoLogged(OperationType.UNLOGGED)
    @Override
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

    // The client's kind of an option, named for each of the engine's so that a kind added there
    // fails to compile here until the form is told how to ask for it
    private static ShapeshifterFormats.OptionType optionType(final FormatOption.Type type) {
        return switch (type) {
            case TEXT -> ShapeshifterFormats.OptionType.TEXT;
            case INTEGER -> ShapeshifterFormats.OptionType.INTEGER;
            case BOOLEAN -> ShapeshifterFormats.OptionType.BOOLEAN;
        };
    }

    @AutoLogged(OperationType.UNLOGGED)
    @Override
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
