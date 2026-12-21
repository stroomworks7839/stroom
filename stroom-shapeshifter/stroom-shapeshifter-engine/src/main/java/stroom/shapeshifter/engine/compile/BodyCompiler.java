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

import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.Codec;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.EngineFunction;
import stroom.shapeshifter.config.Instruction;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.RefExpression.RefPart;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.function.Kind;
import stroom.shapeshifter.engine.function.Purity;
import stroom.shapeshifter.engine.function.Signature;
import stroom.shapeshifter.engine.graph.CompiledOp;
import stroom.shapeshifter.engine.graph.CompiledRef;
import stroom.shapeshifter.engine.graph.Replacer;
import stroom.shapeshifter.engine.graph.VarName;
import stroom.shapeshifter.engine.pattern.PatternKey;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.Codecs;
import stroom.shapeshifter.engine.value.Comparisons;
import stroom.shapeshifter.engine.value.Dates;
import stroom.shapeshifter.engine.value.Transforms;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.api.FormatRegistry;
import stroom.shapeshifter.format.api.RecordFormat;
import stroom.shapeshifter.regex.BytePattern;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/// The compiler of bodies: every authored instruction to its compiled form, against the compile
/// context — the interned patterns a regex replace resolves against, the project whose version
/// gates decide, and the functions a call resolves in. One instance per compile; the vocabulary
/// it produces is [CompiledOp]'s, kept there beside the run that reads it (design 27 §2.3).
///
/// It emits, beside the one analysis emitting reads, which templates copy their record. An op that
/// names a template is built before the template exists, so it is registered with the [Linker],
/// which finishes it once every template has compiled.
final class BodyCompiler {

    // What a format is called with and returns, to an author a function (design 51 M20): one
    // argument, bytes, and its events
    private static final Signature FORMAT_SIGNATURE = Signature.of(Kind.EVENTS, Kind.BYTES);

    private final Map<PatternKey, BytePattern> patterns;
    private final Project project;
    private final Functions functions;

    /// Every variable name, interned as the ops that name one are built (design 30 phase 5).
    private final Interner names;

    /// The formats a read may name (design 50 S7).
    private final FormatRegistry formats;

    /// The modes whose templates are records, which an apply into enters by a level of records.
    private final Set<String> recordModes;
    /// The templates that copy their record, or call one that does, by name (design 52 §10.2).
    private final Set<String> copying;

    /// What each dispatch reads, by the reader's events it selects (design 51 M16).
    private final Reads reads;

    /// The ops that name a template, registered as they are built, to be linked once every
    /// template has compiled.
    private final Linker linker;

    // The template whose body is compiling
    private String template;
    /// The template whose body is compiling, whose readers its dispatches read with.
    private Template owner;

    /// @param patterns the project's interned patterns, already collected — a regex replace
    ///                 resolves its [BytePattern] here, once
    /// @param formats  the formats registered with this compile, which a read names
    /// @param reads    what each dispatch reads
    /// @param recordModes the modes whose templates are records
    /// @param linker   the linker each op that names a template is registered with
    BodyCompiler(final Map<PatternKey, BytePattern> patterns,
                 final Project project,
                 final Functions functions,
                 final Interner names,
                 final FormatRegistry formats,
                 final Reads reads,
                 final Set<String> recordModes,
                 final Linker linker) {
        this.patterns = patterns;
        this.project = project;
        this.functions = functions;
        this.names = names;
        this.formats = formats;
        this.recordModes = recordModes;
        this.copying = copying(project);
        this.reads = reads;
        this.linker = linker;
    }

    /// The templates that copy their record, or call, at any depth, one that does: a call runs the
    /// callee against the caller's record, so the caller's reader keeps what the callee copies.
    /// Found once, before any body compiles, so that a template that calls no copier keeps nothing.
    private static Set<String> copying(final Project project) {
        final Map<String, Set<String>> callees = new HashMap<>();
        final Set<String> copying = new HashSet<>();
        for (final Template template : project.templates()) {
            final Set<String> called = new HashSet<>();
            if (copiesOrCalls(template.body(), called) && template.name() != null) {
                copying.add(template.name());
            }
            if (template.name() != null) {
                callees.computeIfAbsent(template.name(), ignored -> new HashSet<>()).addAll(called);
            }
        }
        boolean grew = true;
        while (grew) {
            grew = false;
            for (final Map.Entry<String, Set<String>> caller : callees.entrySet()) {
                if (!copying.contains(caller.getKey())
                    && caller.getValue().stream().anyMatch(copying::contains)) {
                    copying.add(caller.getKey());
                    grew = true;
                }
            }
        }
        return copying;
    }

    // Whether a body copies, noting the templates it calls on the way
    private static boolean copiesOrCalls(final List<Instruction> body, final Set<String> called) {
        Instruction.walk(body, node -> {
            if (node instanceof final Instruction.CallTemplate call) {
                called.add(call.name());
            }
        });
        return Instruction.anyMatch(body, node -> node instanceof Instruction.Copy);
    }

    // A copy writes the template's record as it stood, or its children of a label: what a reader
    // kept of the record as it read it, which nothing built or handed on has (design 52 §10.2)
    private CompiledOp copy(final Instruction.Copy copy) {
        if (!copy.selectsTheRecordOrALabel()) {
            throw new ConfigException("Template '" + template + "' copies something other than its record: a copy "
                                      + "selects the record, group 0, or a label of it, since a value built or "
                                      + "handed on is not the node as it stood");
        }
        final MatchExpression match = owner.match();
        if (match != null && !(match instanceof MatchExpression.Path)) {
            throw new ConfigException("Template '" + template + "' copies, and matches no records: "
                                      + (match instanceof MatchExpression.Source
                                              ? "the source is the input, which is no record a reader kept"
                                              : "over bytes, the match written again is the copy"));
        }
        names.scope().copied();
        return new CompiledOp.Copy(copy.copiedLabel());
    }

    /// Compile a template's body.
    ///
    /// @param template the template, whose name each apply in the body carries
    /// @return the body compiled
    CompiledOp[] compile(final Template template) {
        this.owner = template;
        this.template = template.name();
        linker.fieldReads(template, names.scope().fieldReads());
        return compile(template.body());
    }

    /// Compile a body: one arm per instruction, so the method is as long as the vocabulary.
    private CompiledOp[] compile(final List<Instruction> body) {
        final List<CompiledOp> ops = new ArrayList<>(body.size());
        // What a node read whole is said to be read by: each instruction as it compiles, and the
        // enclosing one again once a body within it is done
        final String enclosing = names.scope().instruction(null);
        for (final Instruction node : body) {
            names.scope().instruction(spelling(node));
            final CompiledOp op = switch (node) {
                case final Instruction.Text text ->
                    new CompiledOp.Text(TypedValue.of(text.value()));
                case final Instruction.ValueOf valueOf ->
                    new CompiledOp.ValueOf(RefCompiler.compile(valueOf.select(), names));
                case final Instruction.Copy value -> copy(value);
                case final Instruction.Call value -> call(value);
                case final Instruction.Read value -> read(value);
                case final Instruction.If value -> new CompiledOp.If(
                        ConditionCompiler.compile(value.test(), patterns, names), compile(value.then()));
                case final Instruction.Choose value -> new CompiledOp.Choose(
                        value.when().stream()
                                .map(branch -> new CompiledOp.When(
                                        ConditionCompiler.compile(branch.test(), patterns, names),
                                        compile(branch.body())))
                                .toArray(CompiledOp.When[]::new),
                        compile(value.otherwise()));
                case final Instruction.Switch value -> new CompiledOp.Switch(
                        RefCompiler.compile(value.select(), names), cases(value), compile(value.defaultBody()));
                case final Instruction.ApplyTemplates apply -> {
                    // Whole-parent-content is the group-0 special case of a local group, so
                    // being a local group, or the match's image, is the whole of being
                    // locatable. A dispatch of a reader's events is placed by the bytes its call
                    // read (design 51 M16). Whether the whole content is what is handed is the
                    // run's to say: a record's group 0 is the record, not its image (design 52 F3).
                    final RefExpression select = apply.directive().select();
                    final Reads.Read read = reads.of(owner, apply.directive());
                    // A field, or a member of one, handed to a mode of records is read as that
                    // mode's templates read it (design 51 §6.7)
                    final boolean values = read == null && recordModes.contains(apply.directive().mode());
                    final CompiledOp.Apply applyOp = new CompiledOp.Apply(
                            apply.directive(),
                            values
                                    ? RefCompiler.dispatched(select, names, apply.directive().mode())
                                    : RefCompiler.compile(select, names),
                            isWholeParentContent(select),
                            isLocatable(read == null || read.bytes() == null ? select : read.bytes()),
                            Dispatch.effective(apply.directive().dispatch(), project),
                            template,
                            arguments(apply.directive().withParam()));
                    linker.apply(applyOp);
                    // The mode chooses the instruction, once, here: a level of records is entered
                    // by an instruction of its own, so the byte apply gains no test (design 42 §3).
                    // A reader hands records whatever the mode holds; a mode it reaches that holds
                    // anything else is refused once every template is known (DispatchChecks.refuseReads).
                    if (read != null || recordModes.contains(apply.directive().mode())) {
                        linker.records(applyOp, read);
                        yield new CompiledOp.ApplyRecords(applyOp);
                    }
                    if (apply.directive().copiesThrough()) {
                        // Over bytes, a catch-all template writing its match again is the copy
                        throw new ConfigException("Template '" + template + "' copies through what no template takes,"
                                                  + " into a mode of templates that match bytes: only a reader's"
                                                  + " events have a form as they stand to copy");
                    }
                    yield applyOp;
                }
                case final Instruction.EmitError value ->
                    new CompiledOp.EmitError(value.severity(), RefCompiler.compile(value.message(), names));
                case final Instruction.CallTemplate value -> {
                    final CompiledOp.CallTemplate call =
                            new CompiledOp.CallTemplate(value.name(), arguments(value.withParam()));
                    linker.call(call);
                    names.scope().called();
                    if (copying.contains(value.name())) {
                        names.scope().copied();
                    }
                    yield call;
                }
                case final Instruction.Variable value ->
                    new CompiledOp.Variable(names.intern(value.name()), compile(value.body()));
                case final Instruction.Element value -> new CompiledOp.Element(
                        value.name(), value.namespace(), value.omitIfEmpty(),
                        compile(value.body()));
                case final Instruction.Attribute value -> new CompiledOp.Attribute(
                        value.name(), value.omitIfEmpty(),
                                compile(value.body()));
                case final Instruction.Namespace value ->
                    new CompiledOp.Namespace(value.prefix(), value.uri());
                case final Instruction.Translate value -> transform(single("translate", value.select()),
                        value.name(), inputs ->
                                Transforms.translate(inputs, value.from(), value.to()));
                case final Instruction.StringJoin value -> transform(value.select(), value.name(),
                        inputs -> Transforms.stringJoin(inputs, value.separator()));
                case final Instruction.Replace value -> replace(value);
                case final Instruction.LowerCase value ->
                    transform(single("lower-case", value.select()), value.name(),
                            Transforms::lowerCase);
                case final Instruction.Decode value -> {
                    final Codec codec = value.codec();
                    if (!Codecs.isSupported(codec)) {
                        throw new ConfigException("decode: codec " + codec + " is not supported");
                    }
                    yield transform(single("decode", value.select()), value.name(),
                            inputs -> Transforms.decode(inputs, codec));
                }
                case final Instruction.UpperCase value ->
                    transform(single("upper-case", value.select()), value.name(),
                            Transforms::upperCase);
                case final Instruction.NormalizeSpace value -> transform(
                        single("normalize-space", value.select()), value.name(),
                                Transforms::normalizeSpace);
                case final Instruction.Trim value ->
                    transform(single("trim", value.select()), value.name(), Transforms::trim);
                case final Instruction.Substring value -> {
                    // The version gate (design/17 §7, ruled): 1-based from version 5,
                    // 0-based before. Dispatch had the same shape until design/11 §10 took the
                    // version out of it; this is now the only thing a version decides.
                    // A version-5 start below 1 follows XPath's rule: the window is
                    // [start, start + length) intersected with the string, so the length
                    // shrinks by the part that fell before position 1 —
                    // substring(x, 0, 3) is the first two characters, not three. An
                    // omitted start is "from the beginning" under either base.
                    int start = value.start() == null ? 0 : value.start();
                    Integer length = value.length();
                    if (project.version() >= 5 && value.start() != null) {
                        start = start - 1;
                        if (start < 0 && length != null) {
                            length = Math.max(0, length + start);
                        }
                        start = Math.max(0, start);
                    }
                    final int effectiveStart = start;
                    final Integer effectiveLength = length;
                    yield transform(single("substring", value.select()), value.name(),
                            inputs ->
                                    Transforms.substring(inputs, effectiveStart, effectiveLength));
                }
                case final Instruction.Tokenize value -> new CompiledOp.Tokenize(
                        RefCompiler.compile(single("tokenize", value.select()).getFirst(), names),
                        value.delimiter(), names.intern(value.name()));
                case final Instruction.Number value ->
                    transform(single("number", value.select()), value.name(),
                            Transforms::number);
                case final Instruction.Add value ->
                    arithmetic("add", value.select(), value.name(), Arity.AT_LEAST, 1,
                            Transforms::add);
                case final Instruction.Subtract value ->
                    arithmetic("subtract", value.select(), value.name(), Arity.EXACTLY, 2,
                            Transforms::subtract);
                case final Instruction.Multiply value ->
                    arithmetic("multiply", value.select(), value.name(), Arity.AT_LEAST, 1,
                            Transforms::multiply);
                case final Instruction.Divide value ->
                    arithmetic("divide", value.select(), value.name(), Arity.EXACTLY, 2,
                            Transforms::divide);
                case final Instruction.Mod value ->
                    arithmetic("mod", value.select(), value.name(), Arity.EXACTLY, 2,
                            Transforms::mod);
                case final Instruction.Round value ->
                    arithmetic("round", value.select(), value.name(), Arity.EXACTLY, 1,
                            Transforms::round);
                case final Instruction.Floor value ->
                    arithmetic("floor", value.select(), value.name(), Arity.EXACTLY, 1,
                            Transforms::floor);
                case final Instruction.Ceiling value ->
                    arithmetic("ceiling", value.select(), value.name(), Arity.EXACTLY, 1,
                            Transforms::ceiling);
                case final Instruction.Abs value ->
                    arithmetic("abs", value.select(), value.name(), Arity.EXACTLY, 1,
                            Transforms::abs);
                case final Instruction.StringLength value ->
                    transform(single("string-length", value.select()), value.name(),
                            Transforms::stringLength);
                case final Instruction.SubstringBefore value ->
                    transform(single("substring-before", value.select()), value.name(),
                            inputs -> Transforms.substringBefore(inputs, value.marker()));
                case final Instruction.SubstringAfter value ->
                    transform(single("substring-after", value.select()), value.name(),
                            inputs -> Transforms.substringAfter(inputs, value.marker()));
                case final Instruction.StartsWith value ->
                    transform(single("starts-with", value.select()), value.name(),
                            inputs -> Transforms.startsWith(inputs, value.prefix()));
                case final Instruction.EndsWith value ->
                    transform(single("ends-with", value.select()), value.name(),
                            inputs -> Transforms.endsWith(inputs, value.suffix()));
                case final Instruction.Contains value ->
                    transform(single("contains", value.select()), value.name(),
                            inputs -> Transforms.contains(inputs, value.substring()));
                case final Instruction.FormatNumber value -> formatNumber(value);
                case final Instruction.ParseDate value -> {
                    final Dates.Parser parser = Dates.compileParser(
                            value.pattern(), value.timezone(), value.reference() != null,
                                    "parse-date");
                    yield new CompiledOp.ParseDate(
                            RefCompiler.compile(single("parse-date", value.select()).getFirst(), names),
                            value.reference() == null ? null : RefCompiler.compile(value.reference(), names),
                            parser,
                            names.intern(value.name()));
                }
                case final Instruction.Append value -> new CompiledOp.Append(
                        RefCompiler.compile(value.target(), names), RefCompiler.compile(value.select(), names));
                case final Instruction.Insert value -> new CompiledOp.Insert(
                        RefCompiler.compile(value.target(), names), RefCompiler.compile(value.position(), names),
                        RefCompiler.compile(value.select(), names));
                case final Instruction.Put value -> new CompiledOp.Put(
                        RefCompiler.compile(value.target(), names),
                        value.key() == null ? null : RefCompiler.compile(value.key(), names),
                        RefCompiler.compile(value.select(), names),
                        declaredType(value.target()));
                case final Instruction.Remove value -> new CompiledOp.Remove(
                        RefCompiler.compile(value.target(), names), RefCompiler.compile(value.key(), names));
                case final Instruction.Clear value -> new CompiledOp.Clear(RefCompiler.compile(value.target(), names));
                case final Instruction.ForEachGroup value -> new CompiledOp.ForEachGroup(
                        RefCompiler.compile(value.select(), names),
                        value.groupBy() == null ? null : RefCompiler.compile(value.groupBy(), names),
                        compile(value.body()));
                case final Instruction.ForEach value -> new CompiledOp.ForEach(
                        RefCompiler.compile(value.select(), names), names.intern(value.as()),
                                names.intern(value.asKey()),
                        value.sort().stream()
                                .map(key ->
                                        new CompiledOp.SortKey(RefCompiler.compile(key.by(), names),
                                                key.order(), key.as()))
                                .toArray(CompiledOp.SortKey[]::new),
                        compile(value.body()));
                case final Instruction.FormatDate value -> {
                    final Dates.Formatter formatter = Dates.compileFormatter(
                            value.pattern(), value.timezone(), "format-date");
                    yield transform(single("format-date", value.select()), value.name(),
                            inputs -> {
                                if (inputs.isEmpty()) {
                                    return null;
                                }
                                // The input is an Instant or anything the date cast reads —
                                // ISO bytes pass straight through (design/17 §9.1).
                                final TypedValue instant = Comparisons.cast(inputs.getFirst(),
                                        Cast.DATE);
                                return instant == null
                                        ? null
                                        : Dates.format(formatter, (TypedValue.Instant) instant);
                            });
                }
            };
            ops.add(op);
        }
        names.scope().instruction(enclosing);
        return ops.toArray(new CompiledOp[0]);
    }

    /// A `conditions`' `let`, compiled for the template whose body was compiled last (design 51 §6.4):
    /// functions that bind a name and do nothing else. An instruction that writes or changes
    /// anything is refused, as are a transform that writes for want of a name, a read, whose
    /// events only an apply-templates dispatches or a for-each walks, and a call to an `IMPURE`
    /// function (M9, M21).
    ///
    /// @param let the `let`'s instructions
    /// @return them compiled
    CompiledOp[] let(final List<Instruction> let) {
        for (final Instruction node : let) {
            final String refused = refusedInLet(node);
            if (refused != null) {
                throw new ConfigException("Template '" + template + "' lets " + spelling(node) + " in its conditions, "
                                          + refused + ": conditions can neither write nor change anything, and their"
                                          + " let binds names with pure functions");
            }
        }
        return compile(let);
    }

    // Why an instruction may not be in the conditions' let, or null where it may
    private String refusedInLet(final Instruction node) {
        if (!(node instanceof final Instruction.Transform transform)) {
            return "which is no function";
        }
        if (transform.name() == null) {
            return "which binds no name, and so writes";
        }
        if (transform instanceof Instruction.Read) {
            return "a reader, whose events only an apply-templates dispatches or a for-each walks";
        }
        if (transform instanceof final Instruction.Call call) {
            if (!functions.registered(call.function())) {
                return null;
            }
            if (functions.resolve(call.function()).purity() == Purity.IMPURE) {
                return "calling '" + call.function() + "', which is impure";
            }
        }
        return null;
    }

    // An instruction as the configuration spells it: its kind's name in lower case, a hyphen
    // before each word after the first, as `value-of` and `apply-templates` are
    private static String spelling(final Instruction node) {
        final String kind = node.getClass().getSimpleName();
        final StringBuilder spelt = new StringBuilder(kind.length() + 4);
        for (int i = 0; i < kind.length(); i++) {
            final char c = kind.charAt(i);
            if (Character.isUpperCase(c) && i > 0) {
                spelt.append('-');
            }
            spelt.append(Character.toLowerCase(c));
        }
        return spelt.toString();
    }

    /// The declared type of a mutation's target when it is a bare name, or null when the target
    /// is reached through an accessor and its type is a run-time fact (design 35 §5: typing is
    /// one level deep).
    private Declaration.Type declaredType(final RefExpression target) {
        if (target.parts().size() == 1
            && target.parts().getFirst() instanceof RefExpression.RefPart.Capture capture
            && capture.varId() != null && capture.matchIndex() == null) {
            return names.typeOf(capture.varId());
        }
        return null;
    }

    /// A call to a registered function (design 26 §3): the name resolved now, by name; the
    /// arity checked now against the signature; a `SEQUENCE` position required to name a
    /// list, since that is what it receives. The definition is remembered so the run can bind it.
    private CompiledOp call(final Instruction.Call value) {
        // A name is a function's or a format's, never both (design 51 M20)
        if (!functions.registered(value.function()) && formats.format(value.function()) != null) {
            throw new ConfigException("Template '" + template + "' calls " + value.function()
                                      + ", which is a format: a format is read, with read, not called");
        }
        final FunctionDefinition definition = functions.resolve(value.function());
        final Signature signature = definition.signature();
        arity("Function", value.function(), value.select().size(), signature);
        final int written = value.select().size();
        final CompiledRef[] select = new CompiledRef[written];
        final VarName[] sequences = new VarName[written];
        for (int i = 0; i < written; i++) {
            final RefExpression ref = value.select().get(i);
            if (signature.argKinds().get(i) == Kind.SEQUENCE) {
                final String store = ref.parts().size() == 1
                                     && ref.parts().getFirst() instanceof final RefPart.Capture capture
                                     && capture.varId() != null
                        ? capture.varId()
                        : null;
                if (store == null) {
                    throw new ConfigException("Function '" + value.function()
                            + "': argument " + (i + 1)
                                              + " is a sequence and must name a variable,"
                                              + " whose every entry it receives");
                }
                sequences[i] = names.intern(store);
                select[i] = null;
            } else {
                sequences[i] = null;
                select[i] = RefCompiler.compile(ref, names);
            }
        }
        return new CompiledOp.CallFunction(definition, functions.slot(definition.name()),
                select, sequences, names.intern(value.name()), signature.result() == Kind.BYTES);
    }

    /// A read by a format, a reader (design 51 M16, M20, design 55 Q8): its one argument, its
    /// options checked by the format, and its encoding against what the format reads. Its events are
    /// bound to a name, which the apply-templates that dispatches them selects; the reader is made
    /// there, for the dispatch's mode, at the route its templates pick, which the format checks then.
    private CompiledOp.CallReader read(final Instruction.Read value) {
        final RecordFormat format = formats.format(value.format());
        if (format == null) {
            throw new ConfigException("Template '" + template + "' reads with " + value.format()
                                      + (functions.registered(value.format())
                    ? ", which is a function: a function is called, with call, not read"
                    : ", which is no format this build has"));
        }
        arity("Format", format.name(), value.select().size(), FORMAT_SIGNATURE);
        if (value.name() == null) {
            throw new ConfigException("Template '" + template + "' reads with " + format.name() + " and writes"
                                      + " what it returns: a reader's events are bound to a name, which an"
                                      + " apply-templates dispatches or a for-each walks");
        }
        final String refused = format.check(Route.ROOT, value.options());
        if (refused != null) {
            throw new ConfigException("Template '" + template + "' reads with " + format.name() + ": " + refused);
        }
        final Encoding encoding = value.encoding() == null ? null : readerEncoding(value, format);
        if (encoding != null && isText(value.select().getFirst())) {
            throw new ConfigException("Template '" + template + "' reads with " + format.name() + " in "
                                      + encoding.label() + " over text, which is characters already: an"
                                      + " encoding says what bytes are in, so give it over bytes, or leave"
                                      + " it out");
        }
        return new CompiledOp.CallReader(RefCompiler.compile(value.select().getFirst(), names), encoding,
                names.intern(value.name()), format, value.options());
    }

    // Whether what a read reads is text however the run goes: a literal, text joined to
    // anything, or a record's field, which its reader decoded. Anything else may be bytes, and is
    // taken to be: at run time text and bytes are one kind of value, and the read's encoding says
    // what they are in
    private boolean isText(final RefExpression select) {
        if (select.parts().size() > 1) {
            return true;
        }
        final RefExpression.RefPart part = select.parts().getFirst();
        return part instanceof RefExpression.RefPart.Text
               || (owner.match() instanceof MatchExpression.Path
                   && part instanceof final RefExpression.RefPart.Capture capture && capture.varId() == null
                   && capture.label() != null);
    }

    // The encoding a read names: a text format's, which this build can decode; a binary
    // format reads its bytes as they are, and its text by its own specification (design 51 M24)
    private Encoding readerEncoding(final Instruction.Read value, final RecordFormat format) {
        if (format.binary()) {
            throw new ConfigException("Template '" + template + "' reads with " + format.name() + " in an encoding,"
                                      + " and " + format.name() + " is binary: it reads its bytes as they are,"
                                      + " its text as its specification says");
        }
        final Encoding encoding = Encoding.fromLabel(value.encoding());
        if (encoding == null || encoding == Encoding.AUTO) {
            throw new ConfigException("Template '" + template + "' reads with " + format.name() + " in "
                                      + (encoding == null ? "an unknown encoding, " + value.encoding()
                                      : "auto, which names no encoding: leave it out to read the bytes in"
                                        + " their own"));
        }
        if (!encoding.isAvailable()) {
            throw new ConfigException("Template '" + template + "' reads with " + format.name() + " in "
                                      + encoding.label() + ", and this build has no charset for it");
        }
        return encoding;
    }

    // A call's or a read's arguments against the signature: as many as it takes, and no more
    private static void arity(final String what, final String name, final int written, final Signature signature) {
        if (written < signature.minArgs() || written > signature.maxArgs()) {
            throw new ConfigException(what + " '" + name + "' takes "
                                      + (signature.minArgs() == signature.maxArgs()
                    ? "exactly " + signature.maxArgs()
                    : signature.minArgs() + " to " + signature.maxArgs())
                                      + (signature.maxArgs() == 1 ? " argument" : " arguments")
                                      + ", but is given " + written);
        }
    }

    private CompiledOp.Transform transform(final List<RefExpression> select,
                                           final String name,
                                           final Function<List<TypedValue>, TypedValue> function) {
        return new CompiledOp.Transform(
                select.stream().map(ref -> RefCompiler.compile(ref, names)).toArray(CompiledRef[]::new),
                names.intern(name), function, null);
    }

    /// An arithmetic instruction: arity checked at compile time against the shape the
    /// operation has, and again at run time against what actually resolved — an absent input
    /// shrinks the resolved list, and §5's rule is that any absent input makes the whole
    /// result absent, so a short list is an answer, not an error.
    ///
    /// @param arity the required select count, exactly or at least: `add` and
    ///              `multiply` fold, and take `count` as a minimum
    private CompiledOp.Transform arithmetic(final String what,
                                                   final List<RefExpression> select,
                                                   final String name,
                                                   final Arity arity,
                                                   final int count,
                                                   final Function<List<TypedValue>, TypedValue> function) {
        if (arity == Arity.AT_LEAST ? select.size() < count : select.size() != count) {
            throw new ConfigException("A " + what + " takes "
                                      + (arity == Arity.AT_LEAST ? "at least " : "exactly ") + count
                                      + (count == 1 ? " select" : " selects")
                                      + ", but has " + select.size());
        }
        final int expected = select.size();
        return new CompiledOp.Transform(
                select.stream().map(ref -> RefCompiler.compile(ref, names)).toArray(CompiledRef[]::new),
                names.intern(name),
                inputs -> inputs.size() == expected ? function.apply(inputs) : null, what);
    }

    /// A format-number closes over its picture, compiled once and refused at compile time.
    private CompiledOp.Transform formatNumber(final Instruction.FormatNumber value) {
        final DecimalFormat format;
        try {
            format = new DecimalFormat(value.picture(),
                    DecimalFormatSymbols.getInstance(Locale.ROOT));
        } catch (final IllegalArgumentException e) {
            throw new ConfigException("A format-number picture will not compile: "
                                      + value.picture() + " (" + e.getMessage() + ")");
        }
        return transform(single("format-number", value.select()), value.name(),
                inputs -> Transforms.formatNumber(inputs, format));
    }

    /// Require exactly one select on a one-input transform. Only `string-join` folds a
    /// list; every other transform reads its first input, so a second one is an authoring
    /// mistake that would otherwise run and silently drop data.
    ///
    /// And so is **none**. An instruction with nothing to read produces nothing forever —
    /// the same "reads absent for ever" hazard the unknown-reference refusal exists to catch —
    /// and refusing arity here says which instruction and what is wrong, for all of them at once,
    /// where an instruction taking its one select by `getFirst()` would fail without a name.
    private static List<RefExpression> single(final String what, final List<RefExpression> select) {
        if (select.size() != 1) {
            throw new ConfigException("A " + what + " takes exactly one select, but has "
                                      + select.size()
                                      + (select.isEmpty()
                                              ? ": with nothing to read it would produce nothing"
                                              : ": only the first select would be read"));
        }
        return select;
    }

    /// A switch's branches as a table.
    ///
    /// `putIfAbsent` keeps the authored order's answer: the scan this replaces took the
    /// first case whose value matched, so a value written twice still runs the first branch.
    private Map<String, CompiledOp[]> cases(final Instruction.Switch value) {
        final Map<String, CompiledOp[]> cases = new HashMap<>();
        for (final Instruction.SwitchCase branch : value.cases()) {
            cases.putIfAbsent(branch.value(), compile(branch.body()));
        }
        return Map.copyOf(cases);
    }

    /// A regex replace closes over its compiled pattern; a literal one over its text.
    private CompiledOp replace(final Instruction.Replace value) {
        single("replace", value.select());
        if (!value.isRegex()) {
            return transform(value.select(), value.name(),
                    inputs ->
                            Transforms.replaceLiteral(inputs, value.pattern(),
                                    value.replacement()));
        }
        final BytePattern pattern = patterns.get(PatternKey.ofValue(value.pattern()));
        if (pattern == null) {
            throw new IllegalStateException("Pattern was not compiled: " + value.pattern());
        }
        // One replacer per instruction, holding its matcher and its parsed replacement, and
        // held by the op rather than closed over by one, so what the instruction runs is visible
        // on it (design 30).
        return new CompiledOp.Replace(
                value.select().stream().map(ref -> RefCompiler.compile(ref, names)).toArray(CompiledRef[]::new),
                names.intern(value.name()),
                new Replacer(pattern, value.replacement()));
    }

    /// True if an expression is exactly "group 0 of this match, whichever one that is".
    private static boolean isWholeParentContent(final RefExpression expression) {
        return expression.parts().size() == 1
               && expression.parts().getFirst() instanceof final RefPart.Capture capture
               && capture.varId() == null
               && capture.label() == null
               && capture.group() == 0
               && capture.matchIndex() == null;
    }

    /// True if an expression is one group of this match, wherever that group came from, or its
    /// image, the text the match was made of: what is found in either lies in the input where the
    /// match does.
    private static boolean isLocatable(final RefExpression expression) {
        if (expression.parts().size() != 1) {
            return false;
        }
        if (expression.parts().getFirst() instanceof final RefPart.Counter counter) {
            return counter.counter() == EngineFunction.IMAGE && counter.matchIndex() == null;
        }
        return expression.parts().getFirst() instanceof final RefPart.Capture capture
               && capture.varId() == null
               && capture.matchIndex() == null;
    }

    // A call's or an apply's `with-param`, each the parameter it binds and its value, compiled
    private CompiledOp.Arg[] arguments(final List<Instruction.Param> withParam) {
        if (withParam.isEmpty()) {
            return CompiledOp.NO_ARGS;
        }
        return withParam.stream()
                .map(param -> new CompiledOp.Arg(names.intern(param.name()),
                        RefCompiler.compile(param.value(), names),
                        names.scope().isBytes(param.value())))
                .toArray(CompiledOp.Arg[]::new);
    }

    /// How an arithmetic instruction's select count is checked.
    private enum Arity { EXACTLY, AT_LEAST }
}
