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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.OutputNode.ApplyDirective;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.Instrument;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.OutputSink;
import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.Verbatim;
import stroom.shapeshifter.engine.function.Arguments;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.function.Kind;
import stroom.shapeshifter.engine.graph.CompiledCondition;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledOp;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.CompiledRef;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.RecordLevel;
import stroom.shapeshifter.engine.graph.VarName;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.ByteSource;
import stroom.shapeshifter.engine.value.Comparisons;
import stroom.shapeshifter.engine.value.Dates;
import stroom.shapeshifter.engine.value.EventsRefused;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.Transforms;
import stroom.shapeshifter.engine.value.TypedValue;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/// The body interpreter: what a template's body does with a match — the switch over the
/// compiled instruction vocabulary, and everything an instruction reaches for: the variable
/// registry with its scopes and declared values, the key indexes, the sequences, the
/// transforms and function calls, and `apply-templates`, which hands a region to the
/// level. One interpreter over sealed records (design 27 §2.2): the ops are the graph's
/// instruction set, and every state an instruction touches is a field of this class or of the
/// run that owns it.
final class Body {

    private final CompiledProject compiled;
    private final Instrument instrument;
    private final List<Message> messages;
    private final FunctionRuntime functions;
    private final VarRegistry vars;

    /// The arithmetic sites that have already drawn a strict_values warning this run — once
    /// per instruction site, because once per record on a million-record input is not a
    /// diagnostic, it is a flood (design/17 §10).
    private final Set<CompiledOp.Transform> warnedNumeric =
            Collections.newSetFromMap(new IdentityHashMap<>());

    /// Whether the root reads the input in pieces whose counters restart (design/16 §10).
    ///
    /// A `classify` or `any` root is dispatched chunk-at-a-time by repeated
    /// `Level.dispatch` calls, so template counters reset and a root template's declared
    /// names restore **per chunk**. An accumulation there would summarise the last chunk while
    /// presenting itself as a summary of the input — a wrong answer wearing the shape of a right
    /// one, the
    /// failure design/16 §10 refuses. A whole-buffer run takes the same code path with exactly
    /// one chunk, and is therefore fine.
    private boolean chunkedRoot;

    /// A stream root's input's source (design 50 §15): held whole, read once in order, or one that
    /// seeks, which the caller made so (design 51 M1). A stream over it, or a slice of one, lies in
    /// the input where it starts, and what is read or dispatched from it is placed there. Null for a
    /// byte root, whose input is never a stream a configuration reaches.
    private StreamSource streamRootSource;

    /// The run's encoding in force, told by the run, which a nested dispatch is handed.
    private final Encoding encoding;
    /// The readers made for events handed on, by the dispatch and then the call (design 51 step
    /// 3c): made once a run, as a reader the compile makes is once a project.
    private final Map<RecordLevel, Map<CompiledOp.CallReader, RecordReader>> handedReaders = new IdentityHashMap<>();
    /// The readers of a format's items, by the call whose events a `for-each` walks (design 51 step
    /// 4f): made the first time they are walked and kept for the run.
    private final Map<CompiledOp.CallReader, RecordReader> itemReaders = new IdentityHashMap<>();

    /// The one list every transform's inputs are resolved into; see [#inputs].
    private final ArrayList<TypedValue> scratchInputs = new ArrayList<>(4);

    /// `strict_values`, read once: a source flag, not a per-transform question.
    private final boolean strictValues;

    /// `max_sequence_entries`, likewise, read once rather than per append.
    private final int maxSequenceEntries;

    /// The level a body's `apply-templates` hands a region to. The body constructs it,
    /// because the level binds captures into this body's registry and hands winning matches
    /// back to it: the two are one run's state, and the body owns that state.
    private final Level level;

    /// The arguments of the apply whose level is dispatching, and their values, resolved in the
    /// caller's scope before it dispatched (design 52 F1): set on entry to each template it reaches
    /// that declares them. None while an apply that passes none dispatches, so that nothing
    /// tunnels to a deeper dispatch.
    private CompiledOp.Arg[] passing = CompiledOp.NO_ARGS;
    private TypedValue[] passed;

    Body(final CompiledProject compiled,
         final Instrument instrument,
         final List<Message> messages,
         final FunctionRuntime functions,
         final Encoding encoding) {
        this.compiled = compiled;
        this.vars = new VarRegistry(compiled.names());
        this.instrument = instrument;
        this.messages = messages;
        this.functions = functions;
        this.encoding = encoding;
        this.strictValues = compiled.project().source().strictValues();
        this.maxSequenceEntries = compiled.project().source().maxSequenceEntries();
        // this escapes before the constructor ends; the level's constructor only stores it,
        // and the class is final, so nothing reads through it before the run starts.
        this.level = new Level(instrument, messages, vars, functions, this);
    }

    /// The level this body applies templates through, which the run dispatches the root into.
    Level level() {
        return level;
    }

    /// The source of a stream root's input, for what is read or dispatched from it to be placed in
    /// it; set by the run before the document's body runs.
    ///
    /// @param source the input's source: memory, the input read once in order, or one that seeks
    void streamRootSource(final StreamSource source) {
        this.streamRootSource = source;
    }


    // Where a stream lies in a stream root's input: where it starts, where it is the input or a
    // slice of it; nowhere for any other
    private long placed(final boolean locatable, final TypedValue.Stream stream) {
        if (!locatable || streamRootSource == null || stream.source() != streamRootSource) {
            return Instrument.UNLOCATABLE;
        }
        return stream.source() instanceof final StreamSource.Memory memory
                ? memory.from() + stream.start()
                : stream.start();
    }

    /// Whether the root reads its input in pieces whose counters restart; set by the run before the loop.
    void chunkedRoot(final boolean chunkedRoot) {
        this.chunkedRoot = chunkedRoot;
    }

    /// Enter the source template's execution, which spans the run (design 35 §4): what it
    /// declares is declared once and lasts until [#leaveSource]. The template is found
    /// once, here, rather than carried by the plan, because the plan is about what the body
    /// around the input does and this is about what the body declares.
    void enterSource() {
        final CompiledTemplate source = source();
        if (source != null && source.declared().length > 0) {
            vars.push(source.declared(), source.initial());
        }
    }

    /// Leave it, at the end of the run.
    void leaveSource() {
        final CompiledTemplate source = source();
        if (source != null && source.declared().length > 0) {
            vars.pop();
        }
    }

    private CompiledTemplate source() {
        for (final CompiledTemplate template : compiled.templates()) {
            if (template.match() instanceof CompiledMatch.Source) {
                return template;
            }
        }
        return null;
    }

    /// Run a body against a match: the interpreter's entry, which the level and the run both
    /// call. The ten instructions hot on some row — the census's per-row arm counts (design 37
    /// §8, 7d) — dispatch here, in a loop small enough for what it calls to inline into it; the
    /// fourteen hot nowhere are behind one call, so they stop counting against its budget. A
    /// choose, an element and an attribute are hot only on one row each and their arms are
    /// calls, which keeps the dispatcher under the hot-method size.
    void body(final CompiledOp[] ops,
              final MatchResult match,
              final int matchCount,
              final TypedValue content,
              final Output out,
              final long inputBase,
              final boolean ignoreErrors,
              final int depth) {
        for (final CompiledOp op : ops) {
            switch (op) {
                case final CompiledOp.Text text -> out.write(text.value());
                case final CompiledOp.ValueOf valueOf ->
                    CompiledRefs.write(valueOf.ref(), match, matchCount, vars, out);
                case final CompiledOp.Apply apply -> {
                    if (apply.args().length == 0 && passing.length == 0) {
                        apply(apply, match, matchCount, content, out, inputBase, ignoreErrors, depth);
                    } else {
                        applyPassing(apply, false, match, matchCount, content, out, inputBase, ignoreErrors,
                                depth);
                    }
                }
                case final CompiledOp.If value -> {
                    if (test(value.test(), match, matchCount)) {
                        body(value.then(), match, matchCount, content, out,
                                inputBase, ignoreErrors, depth);
                    }
                }
                case final CompiledOp.Choose value ->
                    choose(value, match, matchCount, content, out, inputBase, ignoreErrors, depth);
                case final CompiledOp.Variable value ->
                    variable(value, match, matchCount, content, inputBase, ignoreErrors, depth);
                case final CompiledOp.Element value ->
                    element(value, match, matchCount, content, out, inputBase, ignoreErrors, depth);
                case final CompiledOp.Attribute value ->
                    attribute(value, match, matchCount, content, out, inputBase, ignoreErrors, depth);
                case final CompiledOp.Transform value ->
                    transform(value, match, matchCount, out);
                case final CompiledOp.Put value -> put(value, match, matchCount);
                default -> bodyRare(op, match, matchCount, content, out, inputBase, ignoreErrors, depth);
            }
        }
    }

    /// A watched frame's body: the same instructions, run one at a time so that what each wrote
    /// can be reported ([Instrument#onInstruction]). Only the top-level instructions are
    /// attributed - what a holder's branches wrote is the holder's - and only a watched run comes
    /// here, so the array an instruction is wrapped in costs nothing anyone measures.
    void watchedBody(final CompiledOp[] ops,
                     final MatchResult match,
                     final int matchCount,
                     final TypedValue content,
                     final Output out,
                     final long inputBase,
                     final boolean ignoreErrors,
                     final int depth,
                     final long frameId) {
        for (int i = 0; i < ops.length; i++) {
            final long before = out.sink().position();
            body(new CompiledOp[]{ops[i]}, match, matchCount, content, out, inputBase, ignoreErrors, depth);
            instrument.onInstruction(frameId, i, before, out.sink().position() - before, out.sink().unit());
        }
    }

    private void choose(final CompiledOp.Choose value,
                        final MatchResult match,
                        final int matchCount,
                        final TypedValue content,
                        final Output out,
                        final long inputBase,
                        final boolean ignoreErrors,
                        final int depth) {
        for (final CompiledOp.When branch : value.when()) {
            if (test(branch.test(), match, matchCount)) {
                body(branch.body(), match, matchCount, content, out, inputBase, ignoreErrors, depth);
                return;
            }
        }
        body(value.otherwise(), match, matchCount, content, out, inputBase, ignoreErrors, depth);
    }

    private void element(final CompiledOp.Element value,
                         final MatchResult match,
                         final int matchCount,
                         final TypedValue content,
                         final Output out,
                         final long inputBase,
                         final boolean ignoreErrors,
                         final int depth) {
        structure(() -> out.sink().startElement(value.name(), value.namespace(), value.omitIfEmpty()),
                "element", value.name());
        body(value.body(), match, matchCount, content, out, inputBase, ignoreErrors, depth);
        structure(out.sink()::endElement, "element", value.name());
    }

    private void attribute(final CompiledOp.Attribute value,
                           final MatchResult match,
                           final int matchCount,
                           final TypedValue content,
                           final Output out,
                           final long inputBase,
                           final boolean ignoreErrors,
                           final int depth) {
        structure(() -> out.sink().startAttribute(value.name(), value.omitIfEmpty()),
                "attribute", value.name());
        body(value.body(), match, matchCount, content, out, inputBase, ignoreErrors, depth);
        structure(out.sink()::endAttribute, "attribute", value.name());
    }

    /// The instructions no row is hot on.
    private void bodyRare(final CompiledOp op,
                          final MatchResult match,
                          final int matchCount,
                          final TypedValue content,
                          final Output out,
                          final long inputBase,
                          final boolean ignoreErrors,
                          final int depth) {
        switch (op) {
            case final CompiledOp.ApplyRecords value -> {
                if (value.apply().args().length == 0 && passing.length == 0) {
                    applyRecords(value.apply(), match, matchCount, content, out, inputBase, ignoreErrors, depth);
                } else {
                    applyPassing(value.apply(), true, match, matchCount, content, out, inputBase, ignoreErrors,
                            depth);
                }
            }
            case final CompiledOp.Switch value -> {
                final String selected = textOf(value.select(), match, matchCount);
                final CompiledOp[] taken = value.cases().get(selected);
                body(taken == null ? value.defaultBody() : taken, match, matchCount, content,
                        out, inputBase, ignoreErrors, depth);
            }
            case final CompiledOp.Namespace value ->
                structure(() -> out.sink().namespace(value.prefix(), value.uri()),
                        "namespace", value.prefix());
            case final CompiledOp.Copy value -> copy(value, match, out);
            case final CompiledOp.CallTemplate value ->
                callTemplate(value, match, matchCount, content, out, inputBase,
                        ignoreErrors, depth);
            case final CompiledOp.Replace value -> {
                final List<TypedValue> inputs = inputs(value.select(), match, matchCount);
                emit(inputs.isEmpty()
                                ? null
                                : TypedValue.of(value.replacer()
                                        .replace(inputs.getFirst().asString())),
                        value.name(), matchCount, out);
            }
            case final CompiledOp.CallFunction value ->
                callFunction(value, match, matchCount, out, inputBase);
            case final CompiledOp.CallReader value -> bind(value.name(), matchCount, events(value, match, matchCount));
            case final CompiledOp.Append value -> {
                final TypedValue appended = CompiledRefs.resolveValue(
                        value.select(), match, matchCount, vars);
                if (appended != null) {
                    final TypedValue.List list = listTarget(value.target(), match, matchCount, "append");
                    if (list != null) {
                        guardAccumulation(value.target());
                        final TypedValue stored = TypedValue.Collection.stored(appended);
                        list.append(stored);
                        vars.grew(1 + TypedValue.Collection.elementsOf(stored));
                        guardLive(value.target());
                    }
                }
            }
            case final CompiledOp.Insert value -> {
                final TypedValue inserted = CompiledRefs.resolveValue(
                        value.select(), match, matchCount, vars);
                final TypedValue.List list = listTarget(value.target(), match, matchCount, "insert");
                if (list != null && inserted != null) {
                    final int position = position(value.position(), match, matchCount, "insert");
                    if (position < 1 || position > list.size() + 1) {
                        fatal("insert at position " + position + " of a list of " + list.size()
                              + ": positions run from 1 to the size plus one");
                    }
                    final TypedValue stored = TypedValue.Collection.stored(inserted);
                    list.insert(position - 1, stored);
                    vars.grew(1 + TypedValue.Collection.elementsOf(stored));
                    guardLive(value.target());
                }
            }
            case final CompiledOp.Remove value -> {
                final TypedValue target = CompiledRefs.resolveValue(value.target(), match, matchCount, vars);
                final TypedValue key = CompiledRefs.resolveValue(value.key(), match, matchCount, vars);
                switch (target) {
                    case final TypedValue.List list -> {
                        final int position = position(value.key(), match, matchCount, "remove");
                        if (position >= 1 && position <= list.size()) {
                            vars.grew(-1 - TypedValue.Collection.elementsOf(list.get(position - 1)));
                            list.remove(position - 1);
                        }
                    }
                    case final TypedValue.Map map -> {
                        if (map.contains(key)) {
                            vars.grew(-1 - TypedValue.Collection.elementsOf(map.get(key)));
                            map.remove(key);
                        }
                    }
                    case final TypedValue.Set set -> {
                        if (set.contains(key)) {
                            set.remove(key);
                            vars.grew(-1);
                        }
                    }
                    case null -> {
                    }
                    default -> fatal("remove from something that is not a collection: " + describe(value.target()));
                }
            }
            case final CompiledOp.Clear value -> {
                if (CompiledRefs.resolveValue(value.target(), match, matchCount, vars)
                    instanceof final TypedValue.Collection collection) {
                    vars.grew(-collection.elements());
                    collection.clear();
                }
            }
            case final CompiledOp.Tokenize value -> {
                final TypedValue input = CompiledRefs.resolveValue(
                        value.select(), match, matchCount, vars);
                if (value.name() == null) {
                    if (input != null) {
                        // Written straight out, it keeps the joined rendering it always had.
                        out.write(Transforms.tokenize(List.of(input), value.delimiter()));
                    }
                } else {
                    // Nothing to split is the empty sequence, which a walk runs over zero
                    // times. Leaving the name alone would walk the last record's pieces.
                    bindDense(value.name(), input == null
                            ? List.of()
                            : Transforms.split(input, value.delimiter()));
                }
            }
            case final CompiledOp.ForEachGroup value ->
                forEachGroup(value, match, matchCount, content, out,
                        inputBase, ignoreErrors, depth);
            case final CompiledOp.ForEach value ->
                forEach(value, match, matchCount, content, out,
                        inputBase, ignoreErrors, depth);
            case final CompiledOp.ParseDate value -> {
                final TypedValue input = CompiledRefs.resolveValue(
                        value.select(), match, matchCount, vars);
                TypedValue result = null;
                if (input != null) {
                    // The reference is a date read like any other (design/17 §9.2): a
                    // captured field today, D10's context seam tomorrow. Absent when the
                    // pattern needs it means an absent result, never a guessed year.
                    final TypedValue reference = value.reference() == null
                            ? null
                            : Comparisons.cast(CompiledRefs.resolveValue(
                                    value.reference(), match, matchCount, vars), Cast.DATE);
                    result = Dates.parse(value.parser(), input.asString(),
                            (TypedValue.Instant) reference);
                }
                emit(result, value.name(), matchCount, out);
            }
            case final CompiledOp.EmitError value -> {
                final String text = CompiledRefs.resolveText(
                        value.message(), match, matchCount, vars);
                messages.add(new Message(value.severity(), text == null ? "" : text));
                if (value.severity() == Severity.FATAL) {
                    // The message is recorded; the run ends here (D36).
                    throw new AbortRun();
                }
            }
            case final CompiledOp.Text ignored -> throw new IllegalStateException("hot arm");
            case final CompiledOp.ValueOf ignored -> throw new IllegalStateException("hot arm");
            case final CompiledOp.Apply ignored -> throw new IllegalStateException("hot arm");
            case final CompiledOp.If ignored -> throw new IllegalStateException("hot arm");
            case final CompiledOp.Choose ignored -> throw new IllegalStateException("hot arm");
            case final CompiledOp.Variable ignored -> throw new IllegalStateException("hot arm");
            case final CompiledOp.Element ignored -> throw new IllegalStateException("hot arm");
            case final CompiledOp.Attribute ignored -> throw new IllegalStateException("hot arm");
            case final CompiledOp.Transform ignored -> throw new IllegalStateException("hot arm");
            case final CompiledOp.Put ignored -> throw new IllegalStateException("hot arm");
        }
    }

    private boolean test(final CompiledCondition condition,
                         final MatchResult match,
                         final int matchCount) {
        return ConditionEvaluator.evaluate(condition, match, matchCount, vars);
    }

    private String textOf(final CompiledRef ref, final MatchResult match, final int matchCount) {
        final String resolved = CompiledRefs.resolveText(ref, match, matchCount, vars);
        return resolved == null ? "" : resolved;
    }

    /// Call a function (design 26): the arguments resolved in the body's scope, positions kept
    /// and absence null, sequences handed over whole; the runtime makes the call and says what
    /// a skipped, failed or erroring call means; the result is written or bound like any value.
    private void callFunction(final CompiledOp.CallFunction op,
                              final MatchResult match,
                              final int matchCount,
                              final Output out,
                              final long inputBase) {
        final FunctionDefinition definition = op.definition();
        if (functions.skippedInPreview(definition)) {
            emit(null, op.name(), matchCount, out);
            return;
        }
        final List<Kind> kinds = definition.signature().argKinds();
        final int written = op.select().length;
        final List<TypedValue> values = new ArrayList<>(written);
        final List<TypedValue> raw = new ArrayList<>(written);
        final List<List<TypedValue>> sequences = new ArrayList<>(written);
        for (int i = 0; i < written; i++) {
            final VarName store = op.sequences()[i];
            if (store != null) {
                raw.add(null);
                values.add(null);
                sequences.add(entries(store));
                continue;
            }
            final TypedValue resolved = CompiledRefs.resolveValue(
                    op.select()[i], match, matchCount, vars);
            raw.add(resolved);
            values.add(resolved == null ? null : castTo(resolved, kinds.get(i)));
            sequences.add(null);
        }
        final TypedValue result = functions.invoke(op.slot(), definition.name(),
                new Arguments(values, raw, sequences),
                Level.locate(inputBase, match.matchStart()), match.advance() - match.matchStart());
        emit(op.bytes() && result != null ? bytesOf(result, definition) : result, op.name(), matchCount, out);
    }

    /// A reader's events (design 51 M16): its bytes, unread, in the encoding the call says they are
    /// in, or their own. A scalar is its UTF-8 bytes, as a bytes position takes it; a collection is
    /// kept, for the dispatch to say it has no bytes to read.
    private TypedValue events(final CompiledOp.CallReader op, final MatchResult match, final int matchCount) {
        final TypedValue resolved = CompiledRefs.resolveValue(op.bytes(), match, matchCount, vars);
        if (resolved == null) {
            return null;
        }
        final TypedValue bytes = resolved instanceof TypedValue.Collection ? resolved : castTo(resolved, Kind.BYTES);
        return new TypedValue.Events(op.encoding() == null ? bytes : retagged(bytes, op.encoding()), op);
    }

    // Bytes in the encoding a reader's call says they are in: a stream as the same window in it,
    // held bytes as the same range of their array in it, copying nothing, so that either is still
    // placed in the input where it lies
    private static TypedValue retagged(final TypedValue bytes, final Encoding encoding) {
        if (bytes instanceof final TypedValue.Stream stream) {
            return stream.in(encoding);
        }
        if (bytes instanceof final TypedValue.Bytes held) {
            return TypedValue.slice(held.readArray(), held.readOffset(), held.readOffset() + held.readLength(),
                    encoding);
        }
        return bytes;
    }

    /// A value read as a kind through the casting table (design 17 §3.1); null when it has no such reading.
    private static TypedValue castTo(final TypedValue value, final Kind kind) {
        return switch (kind) {
            case ANY, SEQUENCE, EVENTS -> value;
            // Bytes as they are; a scalar as its UTF-8 bytes; a collection has no bytes reading
            case BYTES -> TypedValue.isBytes(value) || value instanceof TypedValue.Stream
                    ? value
                    : value instanceof TypedValue.Collection ? null : TypedValue.utf8(value.asUtf8());
            case STRING -> Comparisons.cast(value, Cast.STRING);
            case NUMBER -> Comparisons.cast(value, Cast.NUMBER);
            case INTEGER -> {
                final Long whole = value.asInteger();
                yield whole == null ? null : new TypedValue.Integer(whole);
            }
            case BOOLEAN -> Comparisons.cast(value, Cast.BOOLEAN);
            case DATE -> Comparisons.cast(value, Cast.DATE);
        };
    }

    /// What a function returning bytes returned, made bytes: a scalar as its UTF-8 bytes (design 51
    /// M5). A collection breaks the function's own signature, which ends the run naming it.
    private TypedValue bytesOf(final TypedValue result, final FunctionDefinition definition) {
        final TypedValue bytes = castTo(result, Kind.BYTES);
        if (bytes == null) {
            // Only a list, a map or a set has no bytes reading
            fatal("Function '" + definition.name() + "' returns bytes, and returned a "
                  + result.getClass().getSimpleName().toLowerCase(Locale.ROOT));
        }
        return bytes;
    }

    /// Run a transform function and either write its result or bind it to a variable.
    ///
    /// An input that resolves to nothing is dropped rather than passed along as an empty
    /// string, so a function receiving two references and finding one absent sees one input, not
    /// two of which one is blank. And a function returning nothing writes nothing — which is what
    /// makes a join of no values disappear instead of leaving a stray separator.
    private void transform(final CompiledOp.Transform op,
                           final MatchResult match,
                           final int matchCount,
                           final Output out) {
        final CompiledRef[] select = op.select();
        final VarName name = op.name();
        final Function<List<TypedValue>, TypedValue> function = op.function();
        final List<TypedValue> inputs = inputs(select, match, matchCount);
        if (op.numericKind() != null && strictValues && !warnedNumeric.contains(op)) {
            // A present value with no numeric reading — a missing field is normal and stays
            // quiet; a value that is there and is not a number is the evidence strict_values
            // exists to surface (design/17 §10).
            for (final TypedValue input : inputs) {
                if (input.asNumber() == null) {
                    warnedNumeric.add(op);
                    messages.add(new Message(Severity.WARNING,
                            "strict_values: a non-numeric value reached " + op.numericKind()
                            + ": [" + preview(input) + "]"));
                    break;
                }
            }
        }
        emit(function.apply(inputs), name, matchCount, out);
    }

    /// The selects an instruction reads, resolved; an absent one contributes nothing. One list,
    /// cleared per call (design 41): a transform reads its inputs and returns a value, never the
    /// list, and nothing here re-enters a transform while one runs — so the list a transform
    /// sees is the body's one scratch list, not one allocated per instruction. The XML parse
    /// row ran two million transforms per operation, each with its own list.
    private List<TypedValue> inputs(final CompiledRef[] select,
                                    final MatchResult match,
                                    final int matchCount) {
        final List<TypedValue> inputs = scratchInputs;
        inputs.clear();
        for (final CompiledRef ref : select) {
            final TypedValue resolved = CompiledRefs.resolveValue(ref, match, matchCount, vars);
            if (resolved != null) {
                inputs.add(resolved);
            }
        }
        return inputs;
    }

    /// A short, printable slice of an offending value for the strict_values message.
    private static String preview(final TypedValue value) {
        final String text = value.asString();
        return text.length() > 40 ? text.substring(0, 40) + "…" : text;
    }

    /// Write a produced value, or bind it to a variable if the instruction named one.
    ///
    /// Naming a variable binds it, always. An instruction with nothing to say writes nothing
    /// — the "empty is absent" rule — but it must still *bind* absence, because a name left
    /// untouched is a name still holding the previous record's answer, and a reference with no
    /// index takes the latest there is (E19; design/16's iteration reads values across records).
    /// The clear is at the match index, which is how a capture that did not match already says
    /// the same thing.
    private void emit(final TypedValue value,
                      final VarName name,
                      final int matchCount,
                      final Output out) {
        if (name == null) {
            if (value != null) {
                out.write(value);
            }
        } else {
            // The typed value binds as itself — no re-encode, and the type survives to any
            // later typed read (design/17 §3.2).
            bind(name, matchCount, value);
        }
    }

    /// Bind a name to one value, absence included, or to the bytes a call returns. The compiler
    /// refuses a one-value binder on a list-declared name (design 35 §5), so the one way here with a
    /// list is a `variable` whose body wrote text rather than capturing — which has no position to
    /// go to, and stops.
    private void bind(final VarName name, final int matchCount, final TypedValue value) {
        // A name declared bytes is bound only by a call returning bytes, which the compiler requires
        final Declaration.Type type = vars.typeOf(name);
        if (type != Declaration.Type.SCALAR && type != Declaration.Type.BYTES) {
            fatal("'" + name + "' is declared as a " + vars.typeOf(name).name().toLowerCase(Locale.ROOT)
                  + ", and a variable body that writes text binds one value: append to it, or declare it a scalar");
        }
        vars.set(name, value);
    }

    /// Design/16 §10's chunked-root refusal, on the **write** rather than on every read.
    ///
    /// `append` is the only instruction whose purpose is to make a value outlive the
    /// record that produced it, so it is the accumulation, and refusing it refuses every
    /// configuration that deliberately accumulates under a root that reads in pieces. Reads are
    /// not guarded: a sequence bound and walked inside one record's body — a `tokenize`
    /// and a walk over its pieces — crosses no record boundary and cannot be summarised wrongly.
    ///
    /// What this deliberately does not cover: a list declared on a **root** template under
    /// such a root, which lives for the chunk rather than the run (design 35 §4's sharp edge),
    /// so a grouping over it presents a per-chunk answer. The declaration makes it visible to
    /// the compiler, which could warn; nothing does yet, and it is named here rather than left
    /// for someone to find.
    private void guardAccumulation(final CompiledRef target) {
        if (chunkedRoot) {
            messages.add(new Message(Severity.FATAL, "Appends to '" + describe(target) + "' under "
                    + "a classify or any root: the input is read in pieces whose counters "
                    + "restart, so the accumulation would summarise only the last piece. Use "
                    + "an ordered root dispatch, or read the input whole."));
            throw new AbortRun();
        }
    }

    /// The elements every collection in the run holds may not exceed `max_sequence_entries`
    /// between them (design 35 §11: one run-wide live-element counter), and the stop when they do.
    /// Judged after the write that grew a collection, and named for the collection that grew.
    private void guardLive(final CompiledRef target) {
        final int limit = maxSequenceEntries;
        if (vars.live() > limit) {
            messages.add(new Message(Severity.FATAL, "Collection '" + describe(target) + "' exceeded "
                    + "max_sequence_entries (" + limit + "). A truncated aggregate is a wrong "
                    + "answer rather than a partial one, so the run stops here. Raise the "
                    + "limit if the accumulation is genuinely this large."));
            throw new AbortRun();
        }
    }

    /// The list a name holds, or null when it holds nothing — or a scalar, which no walk reads.
    private TypedValue.List listOf(final VarName name) {
        return vars.get(name) instanceof final TypedValue.List list ? list : null;
    }

    /// The populated entries of a named list, in ascending position, or empty.
    private List<TypedValue> entries(final VarName name) {
        final TypedValue.List list = listOf(name);
        if (list == null) {
            return List.of();
        }
        final List<TypedValue> values = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            final TypedValue value = list.get(i);
            if (value != null) {
                values.add(value);
            }
        }
        return values;
    }

    /// Bind values as a dense list — position, with no holes.
    private void bindDense(final VarName name, final List<TypedValue> values) {
        final TypedValue.List list = new TypedValue.List();
        for (final TypedValue value : values) {
            list.append(TypedValue.Collection.stored(value));
        }
        vars.adopt(name, list);
        guardLive(new CompiledRef.RemoteVar(name, null));
    }

    /// The list a mutation's target reaches, or null with a message when it reaches something else.
    private TypedValue.List listTarget(final CompiledRef target,
                                       final MatchResult match,
                                       final int matchCount,
                                       final String what) {
        if (target instanceof final CompiledRef.RemoteVar remote && remote.matchIndex() == null
            && vars.typeOf(remote.varId()) == Declaration.Type.LIST) {
            // A declared list: the slot's own, made on first use.
            return vars.list(remote.varId());
        }
        final TypedValue reached = CompiledRefs.resolveValue(target, match, matchCount, vars);
        if (reached instanceof final TypedValue.List list) {
            return list;
        }
        if (reached == null) {
            // A nested get that found nothing: nothing to act on.
            return null;
        }
        fatal(what + " on something that is not a list: " + describe(target) + " is a "
              + (reached instanceof final TypedValue.Collection collection ? collection.kind() : "scalar"));
        return null;
    }

    /// Put: at a position of a list, under a key of a map, into a set, or into a scalar
    /// (design 35 §5). Which is the target's declared type when it is a bare name, or what is
    /// actually there when it is reached through an accessor.
    private void put(final CompiledOp.Put op, final MatchResult match, final int matchCount) {
        final TypedValue value = CompiledRefs.resolveValue(op.select(), match, matchCount, vars);
        final Declaration.Type declared = op.declared();
        if (declared == Declaration.Type.SCALAR) {
            vars.set(((CompiledRef.RemoteVar) op.target()).varId(), value);
            return;
        }
        if (declared == Declaration.Type.SET) {
            if (value instanceof final TypedValue.Collection member) {
                fatal("put into '" + describe(op.target()) + "' of a " + member.kind()
                      + ": a set member must be a scalar");
            }
            final TypedValue.Set set = vars.setOf(((CompiledRef.RemoteVar) op.target()).varId());
            if (value != null && !set.contains(value)) {
                set.add(value);
                vars.grew(1);
                guardLive(op.target());
            }
            return;
        }
        // A declared collection is the slot's own, made on its first put; anything else is
        // reached through an accessor and is whatever is there.
        final TypedValue target = op.target() instanceof final CompiledRef.RemoteVar remote
                && remote.matchIndex() == null
                ? declaredCollection(remote.varId())
                : CompiledRefs.resolveValue(op.target(), match, matchCount, vars);
        final TypedValue key = op.key() == null ? null : CompiledRefs.resolveValue(op.key(), match, matchCount, vars);
        switch (target) {
            case final TypedValue.List list -> {
                if (op.key() == null) {
                    fatal("put into a list needs a position");
                }
                final int position = position(op.key(), match, matchCount, "put");
                if (position < 1 || position > list.size()) {
                    fatal("put at position " + position + " of a list of " + list.size()
                          + ": positions run from 1 to the size; append adds one");
                }
                final TypedValue stored = TypedValue.Collection.stored(value);
                vars.grew(TypedValue.Collection.elementsOf(stored) -
                        TypedValue.Collection.elementsOf(list.get(position - 1)));
                list.put(position - 1, stored);
                guardLive(op.target());
            }
            case final TypedValue.Map map -> {
                if (op.key() == null) {
                    fatal("put into a map needs a key");
                }
                if (key == null) {
                    // A map's keys are values: an absent one could be stored but never read
                    // back, since get and contains answer absent for it (design 35 §5).
                    fatal("put into '" + describe(op.target()) + "' under an absent key: a map key must be present");
                }
                if (key instanceof final TypedValue.Collection collectionKey) {
                    fatal("put into '" + describe(op.target()) + "' under a " + collectionKey.kind()
                          + " as the key: a map key must be a scalar");
                }
                if (key instanceof TypedValue.Stream) {
                    fatal("put into '" + describe(op.target()) + "' under a stream as the key: a map key must be "
                          + "a scalar");
                }
                final TypedValue stored = TypedValue.Collection.stored(value);
                final TypedValue before = map.put(key, stored);
                vars.grew((before == null ? 1 : -TypedValue.Collection.elementsOf(before))
                          + TypedValue.Collection.elementsOf(stored));
                guardLive(op.target());
            }
            case final TypedValue.Set set -> {
                if (value instanceof final TypedValue.Collection member) {
                    fatal("put into '" + describe(op.target()) + "' of a " + member.kind()
                          + ": a set member must be a scalar");
                }
                if (value != null && !set.contains(value)) {
                    set.add(value);
                    vars.grew(1);
                    guardLive(op.target());
                }
            }
            case null -> {
            }
            default -> fatal("put into something that is not a collection: " + describe(op.target()));
        }
    }

    /// A declared collection, the slot's own, made on first use; null for a scalar or a stream.
    private TypedValue declaredCollection(final VarName name) {
        return switch (vars.typeOf(name)) {
            case LIST -> vars.list(name);
            case MAP -> vars.map(name);
            case SET -> vars.setOf(name);
            case SCALAR, BYTES -> null;
        };
    }

    /// A 1-based position, from whatever resolved; nothing readable as a number is position 0.
    private int position(final CompiledRef ref, final MatchResult match, final int matchCount, final String what) {
        final TypedValue value = CompiledRefs.resolveValue(ref, match, matchCount, vars);
        final Long whole = value == null ? null : value.asInteger();
        if (whole == null) {
            fatal(what + ": the position " + (value == null ? "is absent" : "'" + value.asString()
                    + "' is not a whole number"));
        }
        return (int) (long) whole;
    }

    /// The target as an author would recognise it, for a message.
    private static String describe(final CompiledRef target) {
        return switch (target) {
            case final CompiledRef.RemoteVar remote -> remote.varId().name();
            case final CompiledRef.Accessor accessor -> accessor.kind().spelling() + "(" + describe(accessor.of())
                    + ", …)";
            default -> target.getClass().getSimpleName();
        };
    }

    private void fatal(final String text) {
        messages.add(new Message(Severity.FATAL, text + ". The run stops here."));
        throw new AbortRun();
    }

    /// File a list's entries by key, in order of first appearance — the index a grouping is
    /// built on (design/16 §6). Keys resolve with `index()` bound, so a key can name a
    /// parallel list: "these records, by their category" is said by indexing positions rather
    /// than values.
    private Map<String, Filed> file(final TypedValue.List store,
                                    final CompiledRef groupBy,
                                    final MatchResult match,
                                    final int matchCount) {
        final Map<String, Filed> members = new LinkedHashMap<>();
        vars.frames().pushIteration();
        for (int index = 0; index < store.size(); index++) {
            final TypedValue entry = store.get(index);
            if (entry == null) {
                continue;
            }
            vars.frames().index(index + 1);
            final TypedValue key = groupBy == null
                    ? entry
                    : CompiledRefs.resolveValue(groupBy, match, matchCount, vars);
            members.computeIfAbsent(key == null ? null : key.asString(),
                    ignored -> new Filed(key, new ArrayList<>())).members().add(index + 1);
        }
        vars.frames().popIteration();
        return members;
    }

    /// One entry of an index: the key as it was read, and the 1-based positions filed under it.
    /// The key is kept as a value rather than as its identity string because a grouping binds
    /// it to `groupKey()`, where an author expects what they grouped on.
    private record Filed(TypedValue key, List<Integer> members) {

    }

    /// Group a list's entries and run the body once per group (design/16 §6).
    ///
    /// Groups form in order of first appearance — a [java.util.LinkedHashMap] built in
    /// one pass, which is the whole implementation. What is grouped is the **position set**:
    /// members are 1-based positions, answered by `group()`, so a nested walk over them can
    /// read any parallel list at the record each names. Keys are compared by string form, the
    /// same total reading an uncast ordering uses.
    ///
    /// `groupSize()` is known before the group's body opens, which is what lets an
    /// author write a count into the opening tag — the `adjacent_groups` fixture's
    /// trailing-empty-group case.
    private void forEachGroup(final CompiledOp.ForEachGroup op,
                              final MatchResult match,
                              final int matchCount,
                              final TypedValue content,
                              final Output out,
                              final long inputBase,
                              final boolean ignoreErrors,
                              final int depth) {
        if (!(CompiledRefs.resolveValue(op.select(), match, matchCount, vars) instanceof final TypedValue.List store)) {
            return;
        }
        final Map<String, Filed> members = file(store, op.groupBy(), match, matchCount);
        if (members.isEmpty()) {
            return;
        }

        // The key, the members and the size are the group frame's (design 30 phase 4; the
        // members since design 35 phase 5): group() reads them, and nothing is a name.
        vars.frames().pushGroup();
        for (final Filed group : members.values()) {
            final List<Integer> indices = group.members();
            final TypedValue.List positions = new TypedValue.List();
            for (final Integer index : indices) {
                positions.append(new TypedValue.Integer(index));
            }
            vars.frames().groupMembers(positions);
            vars.frames().groupKey(group.key());
            vars.frames().groupSize(indices.size());
            body(op.body(), match, matchCount, content, out,
                    inputBase, ignoreErrors, depth);
        }
        vars.frames().popGroup();
    }

    /// One entry of a walk: its 1-based index in the collection, its key for a map, its value.
    private record Item(int index, TypedValue key, TypedValue value) {

    }

    /// What a walk runs over: a list's populated entries, a set's members, a map's entries, in order;
    /// any other value is one entry, as XPath walks one item (design 52 F4), and an absent one none.
    private static List<Item> items(final TypedValue collection) {
        final List<Item> items = new ArrayList<>();
        switch (collection) {
            case final TypedValue.List list -> {
                for (int i = 0; i < list.size(); i++) {
                    if (list.get(i) != null) {
                        items.add(new Item(i + 1, null, list.get(i)));
                    }
                }
            }
            case final TypedValue.Set set -> {
                final TypedValue.List members = set.values();
                for (int i = 0; i < members.size(); i++) {
                    items.add(new Item(i + 1, null, members.get(i)));
                }
            }
            case final TypedValue.Map map -> {
                final TypedValue.List keys = map.keys();
                for (int i = 0; i < keys.size(); i++) {
                    items.add(new Item(i + 1, keys.get(i), map.get(keys.get(i))));
                }
            }
            case null -> {
            }
            // X2 makes a lone child the value and two a list, so a walk over a repeated child is
            // handed one value where there is one, and walks it (design 52 F4)
            default -> items.add(new Item(1, null, collection));
        }
        return items;
    }

    /// The entries in sorted order (design/16 §5) — **as positions, not as buffered
    /// output**, which is the whole reason sorting is cheap here: the values are already in
    /// memory, so ordering them reorders positions rather than deferring anything that has
    /// been written.
    ///
    /// Keys are evaluated once per entry, up front, with `index()` and the item
    /// binding in scope so a key can read the item or a parallel list at the same match.
    /// Evaluating per comparison instead would re-resolve a reference O(n log n) times.
    ///
    /// The sort is **stable**, and the list it sorts is in ascending position, so ties
    /// keep data order without an explicit tie-break — that is the same guarantee said once
    /// rather than twice.
    private List<Item> sorted(final CompiledOp.ForEach op,
                              final List<Item> items,
                              final MatchResult match,
                              final int matchCount) {
        final int keyCount = op.sort().length;
        final TypedValue[][] keys = new TypedValue[items.size()][keyCount];

        vars.push();
        declareBindings(op);
        // position() and last() are deliberately left alone here: this walk's frame binds only
        // the index, so they inherit an *enclosing* walk's position, which is a real value and
        // legitimately readable, as everywhere else in the scoping model. The compiler still
        // warns, because reading them here is far more likely to mean "this entry's position",
        // which is what does not exist.
        vars.frames().pushIteration();
        for (int i = 0; i < items.size(); i++) {
            final Item item = items.get(i);
            vars.frames().index(item.index());
            bindItem(op, item);
            for (int k = 0; k < keyCount; k++) {
                final CompiledOp.SortKey key = op.sort()[k];
                final TypedValue raw = CompiledRefs.resolveValue(
                        key.by(), match, matchCount, vars);
                // Uncast, an ordering compares string forms — the one total reading.
                keys[i][k] = Comparisons.cast(raw, key.as() == null ? Cast.STRING : key.as());
            }
        }
        vars.frames().popIteration();
        vars.pop();

        final List<Integer> order = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            order.add(i);
        }
        order.sort((left, right) -> {
            for (int k = 0; k < keyCount; k++) {
                final int comparison = compareKeys(keys[left][k], keys[right][k], op.sort()[k].order());
                if (comparison != 0) {
                    return comparison;
                }
            }
            return 0;
        });
        return order.stream().map(items::get).toList();
    }

    private void declareBindings(final CompiledOp.ForEach op) {
        if (op.as() != null) {
            vars.declare(op.as());
        }
        if (op.asKey() != null) {
            vars.declare(op.asKey());
        }
    }

    private void bindItem(final CompiledOp.ForEach op, final Item item) {
        if (op.as() != null) {
            vars.set(op.as(), item.value());
        }
        if (op.asKey() != null) {
            vars.set(op.asKey(), item.key());
        }
    }

    /// One key's comparison. **Absent sorts last in either direction** — the unparseable
    /// entries end up together at the bottom rather than migrating to the top when the order
    /// flips, which is what a reader would read as data (design/16 §5).
    private static int compareKeys(final TypedValue left,
                                   final TypedValue right,
                                   final OutputNode.Order order) {
        if (left == null || right == null) {
            return left == right ? 0 : (left == null ? 1 : -1);
        }
        final Integer comparison = Comparisons.compare(left, right);
        if (comparison == null) {
            return 0;
        }
        return order == OutputNode.Order.DESCENDING ? -comparison : comparison;
    }

    /// Walk a collection, running the body once per entry (design/16 §4, design 35 §5): a
    /// list's populated entries in ascending position, a set's members, a map's entries with
    /// the key bound too.
    ///
    /// Index and position are bound separately because they answer different questions —
    /// the index reaches sibling data at the same match, the position is what
    /// `position()` means and follows the ordering.
    ///
    /// The iteration runs in its own scope, so the bindings do not outlive it and a nested
    /// `for-each` shadows rather than overwrites the one around it. The entries are
    /// taken before the body runs, so a body that appends to what it walks terminates.
    private void forEach(final CompiledOp.ForEach op,
                         final MatchResult match,
                         final int matchCount,
                         final TypedValue content,
                         final Output out,
                         final long inputBase,
                         final boolean ignoreErrors,
                         final int depth) {
        final TypedValue walked = CompiledRefs.resolveValue(op.select(), match, matchCount, vars);
        if (walked instanceof final TypedValue.Events events) {
            forEachItem(op, events, match, matchCount, content, out, inputBase, ignoreErrors, depth);
            return;
        }
        final List<Item> items = items(walked);
        if (items.isEmpty()) {
            return;
        }
        final List<Item> order = op.sort().length == 0
                ? items
                : sorted(op, items, match, matchCount);

        vars.push();
        declareBindings(op);
        vars.frames().pushIteration();
        // Known before the first body runs, which is what makes a last-entry test cheap and
        // correct (the adjacent_groups fixture's trailing-empty-group case).
        vars.frames().last(order.size());
        for (int position = 0; position < order.size(); position++) {
            // Position follows the ordering; the index still points at the record, so a key
            // that reordered the walk does not disturb what a body reads (design/16 §5).
            final Item item = order.get(position);
            vars.frames().index(item.index());
            vars.frames().position(position + 1L);
            bindItem(op, item);
            body(op.body(), match, matchCount, content, out,
                    inputBase, ignoreErrors, depth);
        }
        vars.frames().popIteration();
        vars.pop();
    }

    /// Walk a reader's events (design 51 M16, step 4f): the format's items, each built whole and
    /// bound in turn, read one at a time as they stream, so that a file of any size is walked in
    /// what one item holds. An absent item, JSON's null, is passed over and not counted, as a
    /// list's absent entry is. How many there are is not known until the last has been read, so
    /// `last()` is absent in the walk, and it is not sorted, which the compile refuses where it
    /// follows the events here and this refuses where they were handed on. An item that cannot be
    /// read is said as a record that cannot be read is: an error under `ignore_errors`, and the run's
    /// end without it.
    private void forEachItem(final CompiledOp.ForEach op,
                             final TypedValue.Events events,
                             final MatchResult match,
                             final int matchCount,
                             final TypedValue content,
                             final Output out,
                             final long inputBase,
                             final boolean ignoreErrors,
                             final int depth) {
        final CompiledOp.CallReader call = (CompiledOp.CallReader) events.reading();
        if (op.sort().length > 0) {
            throw new EventsRefused("A for-each sorts its walk of a reader's events, read as " + call.formatName()
                                    + ", whose items are read one at a time as they stream: append them to a"
                                    + " declared list and sort a walk of that");
        }
        final TypedValue bytes = events.bytes();
        if (bytes instanceof final TypedValue.Collection collection) {
            final String said = "A for-each walks what is read as " + call.formatName() + ", and was handed a "
                                + collection.kind() + ", which has no bytes to read";
            messages.add(new Message(ignoreErrors ? Severity.ERROR : Severity.FATAL, said));
            if (!ignoreErrors) {
                throw new AbortRun();
            }
            return;
        }
        if (bytes.isEmpty()) {
            return;
        }
        final TypedValue[] groups = new TypedValue[2];
        vars.push();
        declareBindings(op);
        vars.frames().pushIteration();
        vars.frames().noLast();
        try (Records items = openItems(itemReader(call), bytes)) {
            int index = 0;
            long stalled = Records.NOWHERE;
            while (true) {
                final int read = items.next(groups);
                if (read == Records.END) {
                    break;
                }
                if (read == Records.UNREADABLE) {
                    // A reader that answers for the same place twice has stopped moving: said once,
                    // as a level says it, and the walk ends
                    if (items.start() != Records.NOWHERE && items.start() == stalled) {
                        messages.add(new Message(Severity.ERROR, "A for-each could not read past content offset "
                                                                 + stalled + " of what is read as "
                                                                 + call.formatName() + "; the walk cannot make"
                                                                 + " progress."));
                        break;
                    }
                    final String item = call.format().item();
                    final String article = "aeiou".indexOf(item.charAt(0)) < 0 ? "a " : "an ";
                    final String said = "A for-each could not read " + article + item + " of what is read as "
                                        + call.formatName() + ": " + items.problem();
                    messages.add(new Message(ignoreErrors ? Severity.ERROR : Severity.FATAL, said));
                    if (!ignoreErrors) {
                        throw new AbortRun();
                    }
                    stalled = items.start();
                    continue;
                }
                if (groups[1] == null) {
                    // An absent item, JSON's null, is not walked, as a list's absent entry is not
                    continue;
                }
                index++;
                vars.frames().index(index);
                vars.frames().position(index);
                bindItem(op, new Item(index, null, groups[1]));
                body(op.body(), match, matchCount, content, out, inputBase, ignoreErrors, depth);
            }
        }
        vars.frames().popIteration();
        vars.pop();
    }

    // The reader of a call's format's items, made the first time its events are walked
    private RecordReader itemReader(final CompiledOp.CallReader call) {
        final RecordReader known = itemReaders.get(call);
        if (known != null) {
            return known;
        }
        final RecordReader reader;
        try {
            reader = call.format().items(call.options());
        } catch (final RuntimeException e) {
            // A format's own failure, said as its refusal is: a run never throws through its caller
            throw new EventsRefused("A for-each walks a reader's events, read as " + call.formatName()
                                    + ", whose reader could not be made: " + e.getMessage());
        }
        itemReaders.put(call, reader);
        return reader;
    }

    // A reader's items opened on its bytes: a stream as it is, where it lies, and bytes held as a
    // stream over them, in the encoding they were matched in, which a text format decodes them from
    private static Records openItems(final RecordReader reader, final TypedValue bytes) {
        if (bytes instanceof final TypedValue.Stream stream) {
            return refusing(() -> reader.open(stream));
        }
        final TypedValue.Bytes content = bytes instanceof final TypedValue.Bytes held
                ? held
                : (TypedValue.Bytes) TypedValue.utf8(bytes.asUtf8());
        final int from = content.readOffset();
        return reader.open(TypedValue.Stream.of(content.readArray(), from, from + content.readLength())
                .in(content.encoding()));
    }

    // The record as it stood, or its children of a label, written as structure (design 52 §10.2).
    // The compile marks every pick a copier reads, and a reader keeps those records; a match with
    // nothing kept is no reader's record: a value built and dispatched, which the compile cannot
    // tell from events handed on, or the match of a byte template that calls a copier.
    private void copy(final CompiledOp.Copy copy, final MatchResult match, final Output out) {
        final Verbatim kept = match.verbatim();
        final String what = copy.label() == null ? "the record" : copy.label();
        if (kept == null) {
            messages.add(new Message(Severity.FATAL, "Output structure at copy '" + what
                                                     + "': this match is no record a reader read, so nothing of it"
                                                     + " was kept to copy; it is a value built and dispatched, or"
                                                     + " bytes matched"));
            throw new AbortRun();
        }
        if (copy.label() == null) {
            structure(() -> kept.writeTo(out.sink()), "copy", what);
        } else {
            structure(() -> kept.writeChildrenTo(out.sink(), copy.label()), "copy", what);
        }
    }

    /// A structural call, with the sink's refusal turned into the run's last message. The sink
    /// knows the rule (an attribute after content, a close with nothing open); the body knows
    /// which instruction broke it, and a fatal is where a misshapen document stops rather than a
    /// half-written one continuing.
    // The instruction is named in two pieces so that the message is built only when the
    // structure is actually refused. This runs on every element, attribute and namespace a body
    // writes, and the refusal is the case that does not happen.
    void structure(final Runnable call, final String kind, final String name) {
        try {
            call.run();
        } catch (final OutputSink.StructureException e) {
            messages.add(new Message(Severity.FATAL,
                    "Output structure at " + kind + " '" + name + "': " + e.getMessage()));
            throw new AbortRun();
        }
    }

    /// Bind a variable to what a nested body produces.
    ///
    /// The body runs in its own scope and into its own buffer, and what comes out depends on
    /// what it did. If it captured into the variable's name — which is what happens when the body
    /// dispatches to templates that capture — those captures are promoted whole, keeping their
    /// per-match structure so that a later reference can still ask for the third one. Otherwise
    /// the text it wrote becomes the value. If it did neither, the variable is cleared rather
    /// than left holding the previous record's value.
    private void variable(final CompiledOp.Variable value,
                          final MatchResult match,
                          final int matchCount,
                          final TypedValue content,
                          final long inputBase,
                          final boolean ignoreErrors,
                          final int depth) {
        // The name is declared over its own body, so the computation cannot read a half-built
        // value — or the outer value it is about to replace (design 35 §4).
        vars.push();
        vars.declare(value.name());

        // A variable is a value, not a document: its text is the bytes its body wrote, with no
        // serialiser's newlines or indent inside it (E41).
        final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        body(value.body(), match, matchCount, content,
                Output.of(new XmlByteSink(buffer, XmlByteSink.Layout.FAITHFUL)), inputBase,
                ignoreErrors,
                depth);

        TypedValue captured = vars.fromCurrentScope(value.name());
        if (captured instanceof final TypedValue.List list && entriesOf(list) == 0) {
            captured = null;
        }
        // Promoted whole, per-match structure kept, so a later reference can still ask for the
        // third one. It is moved out before the scope closes — the exit would otherwise park
        // and clear it (design 37 phase 2) — and adopted outside without a copy, since the
        // scope that held it has gone and nothing else refers to it.
        final TypedValue.Collection promoted = captured instanceof TypedValue.Collection
                ? vars.detach(value.name())
                : null;
        vars.pop();

        if (promoted != null) {
            vars.adopt(value.name(), promoted);
        } else if (captured != null) {
            vars.set(value.name(), captured);
        } else if (buffer.size() > 0) {
            bind(value.name(), matchCount, TypedValue.utf8(buffer.toByteArray()));
        } else {
            bind(value.name(), matchCount, null);
        }
    }

    /// How many of a list's positions hold a value.
    private static int entriesOf(final TypedValue.List list) {
        int populated = 0;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) != null) {
                populated++;
            }
        }
        return populated;
    }


    /// Invoke a template by name, with parameters and without matching anything.
    ///
    /// Parameters live in their own scope, so a call cannot leave its arguments behind for the
    /// next one. Declared parameters the caller did not supply take their defaults.
    private void callTemplate(final CompiledOp.CallTemplate value,
                              final MatchResult match,
                              final int matchCount,
                              final TypedValue content,
                              final Output out,
                              final long inputBase,
                              final boolean ignoreErrors,
                              final int depth) {
        final CompiledTemplate target = value.target();
        if (target == null) {
            return;
        }

        // Arguments resolve in the caller's scope — an argument may legitimately read the very
        // variable its parameter will shadow — and only then does the call's own scope open.
        final TypedValue[] resolved = resolve(value.args(), match, matchCount);

        // The parameters are declarations scoped to the callee's body (design 35 §4).
        vars.push();
        for (int i = 0; i < resolved.length; i++) {
            final CompiledOp.Arg arg = value.args()[i];
            vars.declare(arg.name());
            if (resolved[i] != null) {
                vars.set(arg.name(), resolved[i]);
            }
        }
        // Which parameters this site leaves unsupplied, and their defaults encoded, were
        // settled when the call was linked to its target.
        for (final CompiledOp.Param declared : value.params()) {
            vars.declare(declared.name());
            if (declared.defaultValue() != null) {
                vars.set(declared.name(), declared.defaultValue());
            }
        }
        // The names the called template's readers bind are its own, unset on every call
        for (final VarName reader : target.readers()) {
            vars.declare(reader);
        }
        body(target.body(), match, matchCount, content, out, inputBase, ignoreErrors, depth);
        vars.pop();
    }

    /// Resolve a call's or an apply's arguments in the scope they are written in. Bytes are handed
    /// on as they are, held or over a source (design 51 M5), and so are a reader's events, whatever
    /// holds them, a parameter or a collection, which only the run knows (step 3c); anything else
    /// as text.
    private TypedValue[] resolve(final CompiledOp.Arg[] args, final MatchResult match, final int matchCount) {
        final TypedValue[] resolved = new TypedValue[args.length];
        for (int i = 0; i < resolved.length; i++) {
            final CompiledOp.Arg arg = args[i];
            final TypedValue given = CompiledRefs.resolveValue(arg.value(), match, matchCount, vars);
            resolved[i] = arg.bytes() || given == null || given instanceof TypedValue.Events
                    ? given
                    : TypedValue.utf8(given.asUtf8());
        }
        return resolved;
    }

    /// Dispatch an apply that passes arguments, or one that passes none inside a dispatch that did:
    /// its arguments are in force while its level dispatches, and the outer apply's again after
    /// (design 52 F1).
    private void applyPassing(final CompiledOp.Apply op,
                              final boolean records,
                              final MatchResult match,
                              final int matchCount,
                              final TypedValue content,
                              final Output out,
                              final long inputBase,
                              final boolean ignoreErrors,
                              final int depth) {
        final CompiledOp.Arg[] outerArgs = passing;
        final TypedValue[] outerValues = passed;
        passed = resolve(op.args(), match, matchCount);
        passing = op.args();
        try {
            if (records) {
                applyRecords(op, match, matchCount, content, out, inputBase, ignoreErrors, depth);
            } else {
                apply(op, match, matchCount, content, out, inputBase, ignoreErrors, depth);
            }
        } finally {
            passing = outerArgs;
            passed = outerValues;
        }
    }

    /// Run the root level's dispatch with the arguments of the document's apply-templates in force
    /// (design 52 F1), resolved in the source template's scope once its prologue has run, as an
    /// apply in a body resolves its own before its level dispatches.
    ///
    /// @param args     the document's apply-templates' arguments
    /// @param dispatch the root level's dispatch over the input
    void withRootArguments(final CompiledOp.Arg[] args, final Runnable dispatch) {
        if (args.length == 0) {
            dispatch.run();
            return;
        }
        passed = resolve(args, MatchResult.empty(), 0);
        passing = args;
        try {
            dispatch.run();
        } finally {
            passing = CompiledOp.NO_ARGS;
            passed = null;
        }
    }

    /// Set the parameters a template reached by dispatch declares from the arguments of the apply
    /// that reached it (design 52 F1). Its entry has declared each, its default or unset; one the
    /// apply passes is set, and to nothing where the argument reads nothing, as a call's is. An
    /// argument the template does not declare is passed over, as XSLT passes it over.
    ///
    /// @param candidate the template entered
    void bindArguments(final CompiledTemplate candidate) {
        if (passing.length == 0) {
            return;
        }
        for (final VarName param : candidate.params()) {
            for (int i = 0; i < passing.length; i++) {
                if (passing[i].name().equals(param)) {
                    vars.set(param, passed[i]);
                    break;
                }
            }
        }
    }

    /// Hand some content to another set of templates.
    ///
    /// Which content is a reference, and it is usually a group of the match just made — that is
    /// how a row is broken into fields, and a field into parts. The templates that get it are the
    /// level of the named mode, dispatched as ordered choice, with the directive's
    /// `ignoreErrors` as the level's reporting gate.
    private void apply(final CompiledOp.Apply op,
                       final MatchResult match,
                       final int matchCount,
                       final TypedValue parentContent,
                       final Output out,
                       final long parentBase,
                       final boolean inheritedIgnoreErrors,
                       final int depth) {
        final ApplyDirective directive = op.directive();
        if (depth >= directive.maxDepth()) {
            tooDeep(op, match, matchCount, parentContent, inheritedIgnoreErrors, false);
            return;
        }

        // "Group 0" means the content this template is working on, which is not always group 0
        // of its match: a delimiter template's content is the field, and its group 0 carries the
        // delimiter too. Resolving group 0 here would hand the trailing separator down to the
        // child templates, which is what turns a CSV header's last column name into "what\n".
        // So the content the parent already selected is passed straight through — and whether
        // that is what the select means was decided at compile time. A record's group 0 is the
        // record itself, however the body reached it, its own or a template's it called (design
        // 52 F3).
        final TypedValue selected = op.wholeParentContent() && !match.isRecord()
                ? parentContent
                : CompiledRefs.resolveValue(op.select(), match, matchCount, vars);
        if (selected == null || selected.isEmpty()) {
            return;
        }
        // The child level runs over the content's bytes as read — a value's bytes never move,
        // so its groups are slices of them rather than copies (design 37 §5), and a binary
        // template's patterns are compiled for the bytes as they are, not a UTF-8 transcoding
        // of them (design 38). Anything that is not bytes (a number, a composite) is made whole
        // once, as UTF-8.
        final TypedValue.Bytes content;
        if (selected instanceof final TypedValue.Bytes bytes) {
            content = bytes;
        } else if (selected instanceof final TypedValue.Stream stream) {
            // Tested after bytes, so the usual content pays nothing for it (design 50 0c)
            applyStream(op, stream, out, inheritedIgnoreErrors || directive.ignoreErrors(), depth + 1);
            return;
        } else if (selected instanceof final TypedValue.Events events) {
            throw handedEvents(directive, events);
        } else {
            content = (TypedValue.Bytes) TypedValue.utf8(selected.asUtf8());
        }

        // Content converted, or handed to candidates chosen by the encoding it is in (design 50's
        // encoding review, step C), is handed out of line: a project that does neither pays this
        // test, and this method stays small enough to inline.
        if (op.hands()) {
            applyHanded(op, match, content, selected == content ? null : selected, out, parentBase,
                    inheritedIgnoreErrors, depth);
            return;
        }

        // Content taken straight from the parent, or from one of its groups, is still part of
        // the input and can be pointed at, where it lies. Content built from a variable cannot
        // be, and the level says so of every frame it opens over it (design 18 §7 G2).
        final long childBase = op.locatable() ? childBase(op, match, content, parentBase) : Instrument.UNLOCATABLE;

        // A compile-time fact read as a field: the op holds the templates its mode answers to,
        // bound when the project finished compiling (design 29 §3.2).
        final CompiledTemplate[] candidates = op.candidates();

        // A recursive apply needs no scope of its own: a level that declares its names
        // declares them again on re-entry and restores them on exit, which keeps each level's
        // own exactly where the coarse shadow over every candidate's captures used to
        // (design 35 §4).

        // DS3 inherits ignoreErrors down the tree: a level inside an ignoring container is
        // gated even when its own directive says nothing.
        final int from = content.readOffset();
        level.dispatch(candidates, content.readArray(), from, from + content.readLength(), out, childBase,
                inheritedIgnoreErrors || directive.ignoreErrors(), depth + 1, op.dispatch(), encoding,
                content.source(), selected);
    }

    /// Hand content to a byte mode whose candidates are chosen by the encoding it is in, or which
    /// read another (design 50's encoding review, step C). Where a candidate is compiled for more
    /// than one reading, text in one of them is handed to that reading's candidates as it is; any
    /// other is converted to the encoding the candidates it is handed to read. Content converted
    /// is no longer the input's, and is not placed in it.
    private void applyHanded(final CompiledOp.Apply op,
                             final MatchResult match,
                             final TypedValue.Bytes content,
                             final TypedValue value,
                             final Output out,
                             final long parentBase,
                             final boolean inheritedIgnoreErrors,
                             final int depth) {
        CompiledTemplate[] candidates = op.candidates();
        Encoding target = op.handedIn();
        final CompiledTemplate[][] byReading = op.byReading();
        if (byReading != null) {
            final int reading = reading(content.encoding());
            if (byReading[reading] != null) {
                candidates = byReading[reading];
                target = op.target(reading);
            }
        }
        final TypedValue.Bytes handed = target == null ? content : handedIn(target, content);
        final long childBase = op.locatable() && handed == content
                ? childBase(op, match, handed, parentBase)
                : Instrument.UNLOCATABLE;
        final int from = handed.readOffset();
        level.dispatch(candidates, handed.readArray(), from, from + handed.readLength(), out, childBase,
                inheritedIgnoreErrors || op.directive().ignoreErrors(), depth + 1, op.dispatch(), encoding,
                handed.source(), value != null ? value : handed);
    }

    /// The reading a value in an encoding is handed as, by its ordinal: raw is no reading, and a
    /// field of it is read in the run's encoding.
    private int reading(final Encoding tag) {
        return (tag == Encoding.RAW ? encoding : tag).reading().ordinal();
    }

    /// The candidates a stream is handed to: where a candidate is compiled for more than one
    /// reading, those for the stream's (design 50's encoding review, step C). A stream is not
    /// converted, so one in a reading no candidate is compiled for is handed to them as it is.
    private CompiledTemplate[] candidates(final CompiledOp.Apply op, final TypedValue.Stream stream) {
        final CompiledTemplate[][] byReading = op.byReading();
        if (byReading == null) {
            return op.candidates();
        }
        final CompiledTemplate[] chosen = byReading[reading(stream.encoding())];
        return chosen == null ? op.candidates() : chosen;
    }

    /// The content as the apply's candidates read it: converted where it is text in another
    /// encoding than the one they all read — a composite's, a literal's or a number's UTF-8 in a
    /// run that is not UTF-8, or a field of a row declaring its own encoding handed to a mode that
    /// reads another. Raw is bytes and no text, and is handed as it is.
    private static TypedValue.Bytes handedIn(final Encoding target, final TypedValue.Bytes content) {
        final Encoding from = content.encoding();
        if (from == target || from == Encoding.RAW
            || from.isUtf8Compatible() && target.isUtf8Compatible()) {
            return content;
        }
        return (TypedValue.Bytes) TypedValue.of(content.bytes(target), target);
    }

    /// Hand a stream to a byte mode (design 50 0c). A stream over bytes already held is
    /// dispatched where they lie, as a value's bytes are, its groups slices of them; any other is
    /// read through a window of the source's buffer size, as the input is (design 23), so memory is
    /// the window however long the stream. What is dispatched is placed in the input only where the
    /// stream is a stream root's input, or a slice of it.
    private void applyStream(final CompiledOp.Apply op,
                             final TypedValue.Stream stream,
                             final Output out,
                             final boolean ignoreErrors,
                             final int depth) {
        if (stream.source() instanceof final StreamSource.Memory memory
            && stream.length() != StreamSource.UNKNOWN) {
            final int from = memory.from() + (int) stream.start();
            level.dispatch(candidates(op, stream), memory.array(), from, from + (int) stream.length(), out,
                    placed(op.locatable(), stream), ignoreErrors, depth, op.dispatch(), encoding,
                    new ByteSource.Slicing(memory.array()), null);
            return;
        }
        if (op.dispatch() == Dispatch.CLASSIFY || op.dispatch() == Dispatch.ANY) {
            // Both read their content whole, which a stream not held is not
            throw new StreamRefused(modeName(op.directive().mode()) + " dispatches by "
                                    + op.dispatch().name().toLowerCase(java.util.Locale.ROOT)
                                    + ", which reads its content whole, and was handed " + stream
                                    + ", which is read through a window");
        }
        final InputStream reader;
        try {
            reader = new Refusing(stream.open(), stream.length());
        } catch (final IllegalStateException e) {
            // A source read once, in order, and already read past the stream's start
            throw new StreamRefused(e.getMessage());
        } catch (final UncheckedIOException e) {
            // A source failing on its way to the stream's start: the stream's failure, not the input's
            throw new StreamRefused(e.getCause().getMessage());
        }
        try (reader) {
            final InputWindow window = InputWindow.handed(reader,
                    Math.max(1, compiled.project().source().bufferSize()));
            // Placed where the window's offsets are the input's: the stream root's input whole
            final boolean root = placed(op.locatable(), stream) == 0;
            level.stream(candidates(op, stream), window, out, ignoreErrors, op.dispatch(), encoding, depth, root);
        } catch (final IOException e) {
            throw new StreamRefused(e.getMessage());
        }
    }

    /// Where handed-on content lies in the input, for the level it opens: `parentBase` plus the
    /// match's start is where the match's group 0 lies, and the content is placed from there.
    /// The parent's whole content starts where its match does. A group lies at its offset from
    /// group 0 when the two are ranges of one array; a group copied out of a window that moves
    /// has no offset to give, and is not placed rather than placed at the match's start.
    ///
    /// @param op         the apply, whose select is a local group
    /// @param match      the parent's match
    /// @param content    the bytes handed on
    /// @param parentBase where the parent's match is placed from, or [Instrument#UNLOCATABLE]
    /// @return where the content's first byte lies in the input, or [Instrument#UNLOCATABLE]
    private static long childBase(final CompiledOp.Apply op,
                                  final MatchResult match,
                                  final TypedValue.Bytes content,
                                  final long parentBase) {
        final long matchBase = Level.locate(parentBase, match.matchStart());
        if (op.wholeParentContent() || matchBase >= Instrument.UNLOCATABLE) {
            return matchBase;
        }
        return match.image() instanceof final TypedValue.Bytes whole
               && content.readArray() == whole.readArray()
               && content.readOffset() >= whole.readOffset()
               && content.readOffset() + content.readLength() <= whole.readOffset() + whole.readLength()
                ? matchBase + content.readOffset() - whole.readOffset()
                : Instrument.UNLOCATABLE;
    }

    /// Hand a mode of records its records (design 50 §15): for a reader's events, one reading of the
    /// bytes its call read, a stream as it is; otherwise the values handed, a list's elements or
    /// the one value. Either way the records are offered to the mode's templates by its strategy
    /// ([Level#offer]).
    private void applyRecords(final CompiledOp.Apply op,
                              final MatchResult match,
                              final int matchCount,
                              final TypedValue parentContent,
                              final Output out,
                              final long parentBase,
                              final boolean inheritedIgnoreErrors,
                              final int depth) {
        final ApplyDirective directive = op.directive();
        if (depth >= directive.maxDepth()) {
            tooDeep(op, match, matchCount, parentContent, inheritedIgnoreErrors, true);
            return;
        }
        final TypedValue handed = handed(op, match, matchCount, parentContent);
        // A reader's events are read as their bytes, by the reader made for this dispatch (M16)
        final TypedValue selected = handed instanceof final TypedValue.Events events ? events.bytes() : handed;
        final boolean gated = inheritedIgnoreErrors || directive.ignoreErrors();
        final RecordLevel records = op.records();
        // The mode as the level's messages name it is made only when one is said: an apply runs
        // once for every line a byte template hands on, and the name is for errors alone
        final String mode = directive.mode();
        final RecordReader reader;
        final String format;
        if (records.reader() != null) {
            reader = records.reader();
            format = records.format();
        } else if (handed instanceof final TypedValue.Events events
                   && events.reading() instanceof final CompiledOp.CallReader call) {
            // Events handed on, which the compile did not follow here: read by a reader made now,
            // told this mode's fields as one made when the project compiled is (design 51 step 3c)
            reader = handedReader(call, records, mode);
            format = call.formatName();
        } else {
            // Absent, or empty bytes: nothing to read. An empty list or map is still a value, and
            // says so by having no records or no fields.
            if (selected == null || selected instanceof final TypedValue.Bytes bytes && bytes.isEmpty()) {
                return;
            }
            if (selected instanceof final TypedValue.Stream stream) {
                throw readerHandedA(directive, stream);
            }
            if (records.passes()) {
                // A value built has no form as it stood around its records to copy
                messages.add(new Message(Severity.FATAL, modeName(mode) + " copies through what no template"
                                                         + " takes, and is handed a value built, not a reader's"
                                                         + " events: nothing around its records was kept to copy"));
                throw new AbortRun();
            }
            try (Records values = new ValueRecords(selected, records.routes(), records.keys())) {
                level.offer(op.candidates(), records, values, null, 0, out, Instrument.UNLOCATABLE, gated,
                        depth + 1, op.dispatch(), encoding, mode);
            }
            return;
        }
        // A stream is placed where it is the input's, which events handed on may be as well
        final boolean streamPlaced = op.locatable() || records.reader() == null;
        if (selected instanceof final TypedValue.Collection collection) {
            // A collection has no bytes, empty or not: said as a record that cannot be read is, an
            // error under the gate and the end of the run without it.
            final String said = modeName(mode) + " is handed what is read as " + format + ", and was"
                                + " handed a " + collection.kind() + ", which has no bytes to read";
            messages.add(new Message(gated ? Severity.ERROR : Severity.FATAL, said));
            if (!gated) {
                throw new AbortRun();
            }
            return;
        }
        if (selected == null || selected.isEmpty()) {
            return;
        }
        if (selected instanceof final TypedValue.Stream stream
            && stream.source() instanceof final StreamSource.Memory memory && stream.length() != StreamSource.UNKNOWN) {
            // A stream over bytes held is read where they lie, so that a record's image is a slice of
            // them, and placed in the input where they are a stream root's (design 50 §15); unless
            // they are text a format decodes as it reads, whose records lie in what it decoded
            final int from = memory.from() + (int) stream.start();
            final boolean asStored = !stream.encoding().decodesToUtf8();
            try (Records read = reader.open(stream)) {
                level.offer(op.candidates(), records, read, asStored ? memory.array() : null, from, out,
                        asStored ? placed(streamPlaced, stream) : Instrument.UNLOCATABLE, gated, depth + 1,
                        op.dispatch(),
                        encoding, mode);
            }
            return;
        }
        if (selected instanceof final TypedValue.Stream given) {
            // Any other stream is read as it is, placed in the input where it is the stream root's
            // or a slice of it, unless it is text decoded as it is read. A format that seeks is
            // handed it where it lies: the run was refused before it began where the input does
            // not seek (design 51 M1), and every stream is the input's or held
            final long base = given.encoding().decodesToUtf8() ? Instrument.UNLOCATABLE : placed(streamPlaced, given);
            if (given.isEmpty()) {
                // An empty stream is seen to be empty, as one held is above
                return;
            }
            try (Records read = refusing(() -> reader.open(given))) {
                level.offer(op.candidates(), records, read, null, 0, out, base, gated, depth + 1,
                        op.dispatch(), encoding, mode);
            }
            return;
        }
        final TypedValue.Bytes content = selected instanceof final TypedValue.Bytes bytes
                ? bytes
                : (TypedValue.Bytes) TypedValue.utf8(selected.asUtf8());
        // The bytes are text in the encoding they were matched in, which a text format decodes them
        // from, as it does a stream captured from them; decoded, its records lie in what it decoded
        final boolean asStored = !content.encoding().decodesToUtf8();
        final long childBase = op.locatable() && asStored
                ? childBase(op, match, content, parentBase)
                : Instrument.UNLOCATABLE;
        final int from = content.readOffset();
        final byte[] data = content.readArray();
        try (Records read = reader.open(TypedValue.Stream.of(data, from, from + content.readLength())
                .in(content.encoding()))) {
            level.offer(op.candidates(), records, read, asStored ? data : null, from, out, childBase, gated, depth + 1,
                    op.dispatch(), encoding, mode);
        }
    }

    // Events handed on to a dispatch into templates that match bytes, which the compile could not
    // see was of them (design 51 step 3c)
    private EventsRefused handedEvents(final ApplyDirective directive, final TypedValue.Events events) {
        return new EventsRefused(modeName(directive.mode()) + " matches bytes, and was handed a reader's events,"
                                 + " read as " + events.reading().formatName() + ": only record templates match"
                                 + " them");
    }

    // The reader for events handed on into a dispatch, made the first time the dispatch is handed
    // them from the call and kept for the run: told the mode's fields, which the format checks as
    // it does when the project compiles, a refusal the run's end, as nothing could see it sooner
    private RecordReader handedReader(final CompiledOp.CallReader call, final RecordLevel records, final String mode) {
        final Map<CompiledOp.CallReader, RecordReader> made =
                handedReaders.computeIfAbsent(records, level -> new IdentityHashMap<>());
        final RecordReader known = made.get(call);
        if (known != null) {
            return known;
        }
        for (final Pick pick : records.picks()) {
            final String refused = call.format().checkFields(pick.fields().names());
            if (refused != null) {
                throw new EventsRefused(modeName(mode) + " is handed a reader's events, read as " + call.formatName()
                                        + ", which refuses the fields it reads: " + refused);
            }
            // Copying through, the refusal of a format with no form as it stands says it below
            if (pick.copy() && !records.passes() && !call.format().keepsRecords()) {
                throw new EventsRefused(modeName(mode) + " is handed a reader's events, read as " + call.formatName()
                                        + ", and a template of it copies its record: " + call.formatName()
                                        + " keeps no record as it stood to copy");
            }
            final String routeRefused = call.format().check(pick.route(), call.options());
            if (routeRefused != null) {
                throw new EventsRefused(modeName(mode) + " is handed a reader's events, read as " + call.formatName()
                                        + ", which refuses the route its templates pick: " + routeRefused);
            }
        }
        final String routesRefused = records.picks().size() == 1 ? null : call.format().checkRoutes(
                records.routes().routes());
        if (routesRefused != null) {
            throw new EventsRefused(modeName(mode) + " is handed a reader's events, read as " + call.formatName()
                                    + ", which refuses the routes its templates pick: " + routesRefused);
        }
        final RecordReader reader;
        try {
            reader = records.passes()
                    ? call.format().passing(records.told(), call.options())
                    : call.format().reader(records.picks(), call.options());
        } catch (final RuntimeException e) {
            // A format's own failure, said as its refusal is: a run never throws through its caller
            throw new EventsRefused(modeName(mode) + " is handed a reader's events, read as " + call.formatName()
                                    + ", whose reader could not be made: " + e.getMessage());
        }
        if (reader == null) {
            throw new EventsRefused(modeName(mode) + " is handed a reader's events, read as " + call.formatName()
                                    + ", copying through what no template takes, and " + call.formatName()
                                    + " has no form as it stands to copy");
        }
        made.put(call, reader);
        return reader;
    }

    // What opening a stream gives, or the run's end where it cannot be read from its start: a source
    // read once, in order, and already read past it, or one failing on its way there (design 50
    // S10), as for a stream handed to a byte mode
    private static <T> T refusing(final Supplier<T> open) {
        try {
            return open.get();
        } catch (final IllegalStateException e) {
            throw new StreamRefused(e.getMessage());
        } catch (final UncheckedIOException e) {
            throw new StreamRefused(e.getCause().getMessage());
        }
    }

    /// What an apply into records is handed. The whole parent content is the frame's,
    /// as for [#apply], except where the frame has none: a reader's whose image is a value. There
    /// group 0 is read itself, as it always is in a record's template, where it is the record.
    private TypedValue handed(final CompiledOp.Apply op,
                              final MatchResult match,
                              final int matchCount,
                              final TypedValue parentContent) {
        return op.wholeParentContent() && !match.isRecord() && !parentContent.isEmpty()
                ? parentContent
                : CompiledRefs.resolveValue(op.select(), match, matchCount, vars);
    }

    /// A stream that reached a mode of records at run time other than as a reader's events, as a
    /// function's value bound to a scalar can, where the compile refuses a declared one: nothing
    /// there reads a stream.
    private static StreamRefused readerHandedA(final ApplyDirective directive, final TypedValue.Stream stream) {
        return new StreamRefused(modeName(directive.mode()) + " reads records, and was handed "
                                 + stream + ", which only a reader's call reads");
    }

    /// An apply that would go deeper than its directive's `max_depth`: the chain stops here, and
    /// says so (design 50 S19), since a chain that loops, a format's offsets pointing back at
    /// themselves, would otherwise leave output that looks whole. An error under the directive's
    /// gate as a record nothing matched is, and like one only where there is something left: a
    /// chain that ends at the limit, nothing or only whitespace to hand on, ends as it would have.
    /// Said once for each dispatch that reaches it.
    ///
    /// The limit is tested before the select, as it always was, and the select is worked out here,
    /// only where a message may be owed. A select that refuses, a stream longer than its `bytes`
    /// limit, has something it would have handed on: said as the limit, not as the refusal, which
    /// would end the run (0d's review).
    private void tooDeep(final CompiledOp.Apply op,
                         final MatchResult match,
                         final int matchCount,
                         final TypedValue parentContent,
                         final boolean inheritedIgnoreErrors,
                         final boolean toReaders) {
        if (inheritedIgnoreErrors || op.directive().ignoreErrors()) {
            return;
        }
        boolean handsOn;
        try {
            final TypedValue selected;
            if (toReaders) {
                selected = handed(op, match, matchCount, parentContent);
            } else {
                selected = op.wholeParentContent() && !match.isRecord()
                        ? parentContent
                        : CompiledRefs.resolveValue(op.select(), match, matchCount, vars);
            }
            handsOn = handsOn(selected);
        } catch (final StreamRefused e) {
            handsOn = true;
        }
        if (!handsOn) {
            return;
        }
        messages.add(new Message(Severity.ERROR, "Template '" + op.template() + "' reached apply-templates' "
                                                 + "max_depth of " + op.directive().maxDepth() + " dispatching to "
                                                 + modeName(op.directive().mode(), false)
                                                 + ": what it would have dispatched is not read"));
    }

    // Whether an apply has anything to hand on: bytes other than whitespace, as a record nothing
    // matched is judged, or any other value that is not empty
    private static boolean handsOn(final TypedValue selected) {
        if (selected instanceof final TypedValue.Bytes bytes) {
            final int from = bytes.readOffset();
            return Level.hasContent(bytes.readArray(), from, from + bytes.readLength());
        }
        return selected != null && !selected.isEmpty();
    }

    private static String modeName(final String mode) {
        return modeName(mode, true);
    }

    /// A mode as a message names it, at the start of a sentence or within one.
    ///
    /// @param mode    the mode, or null for the default one
    /// @param opening whether the name starts the sentence
    /// @return the name
    static String modeName(final String mode, final boolean opening) {
        if (mode == null) {
            return opening ? "The default mode" : "the default mode";
        }
        return (opening ? "Mode '" : "mode '") + mode + "'";
    }

    /// A stream's reader whose failures are the stream's (design 50 S10): said as a stream
    /// refused, not as the run's input failing, which is what an input read under a window says. A
    /// stream that knows its length and whose source ends before it is refused, as `bytes` refuses
    /// one, rather than read as if what came were all of it.
    static final class Refusing extends FilterInputStream {

        /// How long the stream says it is, or [StreamSource#UNKNOWN].
        private final long length;
        private long read;

        /// @param reader the stream's reader
        /// @param length how long the stream says it is, or [StreamSource#UNKNOWN]
        Refusing(final InputStream reader, final long length) {
            super(reader);
            this.length = length;
        }

        @Override
        public int read() {
            final int b;
            try {
                b = super.read();
            } catch (final IOException e) {
                throw new StreamRefused(e.getMessage());
            }
            counted(b < 0 ? -1 : 1);
            return b;
        }

        @Override
        public int read(final byte[] buffer, final int offset, final int count) {
            try {
                return counted(super.read(buffer, offset, count));
            } catch (final IOException e) {
                throw new StreamRefused(e.getMessage());
            }
        }

        // Bytes passed over are bytes of the stream: uncounted, a whole stream read past a skip
        // would be refused as short (0d's review)
        @Override
        public long skip(final long count) {
            try {
                final long skipped = super.skip(count);
                read += Math.max(0, skipped);
                return skipped;
            } catch (final IOException e) {
                throw new StreamRefused(e.getMessage());
            }
        }

        // Counts what a read gave, and at the end checks it was all the stream said it held
        private int counted(final int n) {
            if (n > 0) {
                read += n;
            } else if (n < 0 && length != StreamSource.UNKNOWN && read < length) {
                throw new StreamRefused("The stream's source ended " + read + " bytes into it, short of its "
                                        + length);
            }
            return n;
        }
    }
}
