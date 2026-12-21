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
import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.Condition;
import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.EngineVars;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.Kind;
import stroom.shapeshifter.engine.function.Signature;
import stroom.shapeshifter.engine.report.Message;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/// One walk over a configuration's bodies for every check that reads what they reference.
///
/// Some decide as they go — the comparison lint and the substring count need nothing but
/// the node in front of them. The rest cannot: a read in the first template may name
/// something the last one writes, a call chain may reach a template not yet seen, so reads,
/// names, collection operations and calls are collected and judged against the finished
/// configuration in [#report()].
///
/// [#visit] is deliberately **exhaustive** — no `default` arm. An
/// instruction added to the vocabulary without being considered here is a compile error
/// rather than a check that silently ignores it; that is the point, and the microseconds
/// one walk saves are incidental.
final class ReferenceCheck {

    private final Project project;
    /// The functions a call may name, whose signatures say what each argument and result is.
    private final FunctionRegistry registry;
    /// What each dispatch reads, and the names readers' events are bound to (design 51 M16).
    private final Reads dispatchReads;
    /// The name of the reader's events the apply-templates being visited dispatches, which its
    /// select alone may read; null elsewhere.
    private String dispatching;
    /// Whether the reference being visited is handed on whole, as a parameter or a value put,
    /// appended or inserted, which a reader's events may be (design 51 step 3c).
    private boolean handing;
    /// Each name a reader's events are bound to, which no declaration may also name.
    private final List<NamedUse> readerBinds = new ArrayList<>();
    /// Each read, in another template, of a name a reader's events are bound to.
    private final List<NamedUse> readersElsewhere = new ArrayList<>();
    private final List<Message> warnings;
    private final Set<String> writable = new HashSet<>();
    private final List<Read> reads = new ArrayList<>();

    /// Design 35: every name a configuration binds or reads is declared once, with a type.
    /// Declarations are collected first and judged in [#report()], because a name is
    /// declared on the template whose executions it lives for, which may be far from where
    /// it is bound.
    private final Map<String, Declaration> declarations = new HashMap<>();
    private final Map<String, String> declaredIn = new HashMap<>();
    /// Names a block declares in place — a parameter, a loop's `as` — which are
    /// declarations already, scoped to that block (design 35 §4), so no separate one is owed.
    /// Held per template, because the scope is the block: a parameter of one template says
    /// nothing about a name in another.
    private final Set<NamedUse> implicit = new HashSet<>();
    private final List<NamedUse> binds = new ArrayList<>();
    /// Names a key-value capture puts its pairs into: they must be declared as maps.
    private final List<NamedUse> mapNames = new ArrayList<>();

    private int explicitSubstringStarts;
    private String templateName;

    /// E37: the document template's body runs against no match — under design 23 the input
    /// is the windows, and the body is split around its apply-templates — so a capture read
    /// there is empty forever. The compiler can see it, so it refuses it by name, as it
    /// refuses captures on an eater; the apply-templates select is the one place a group
    /// may be named, because it is the idiom that hands the input to a mode and is not read.
    /// A named template the document template calls runs over the same no-match, so the
    /// refusal follows call-template edges from the document template (E37).
    private boolean inDocumentTemplate;
    /// Whether the document template is a stream root (design 50 Q-P8), whose body runs over the
    /// input as its group 0, which it may read there, and nothing else.
    private boolean streamRoot;
    private boolean inApplySelect;
    private final Set<String> ownCaptures = new HashSet<>();
    /// While a template's `conditions` are walked, its own captures and declarations, which are bound
    /// only once the conditions have taken the match; null elsewhere.
    private Set<String> unboundInConditions;

    // The template's own parameters while its conditions are checked: bound on entry, which is
    // after the conditions have taken the match (design 52 F1)
    private Set<String> paramsInConditions;
    /// The names the template's conditions' let binds and nothing else in the template does, which
    /// its body cannot read: they are unset once the conditions are decided (design 51 §11.4 4a).
    private final Set<String> conditionsOnly = new HashSet<>();
    /// The body reads of such a name, judged at [#report()] once every declaration is known: a
    /// name another template declares is that variable, which the let only hid while it lasted.
    private final List<NamedUse> letOnlyReads = new ArrayList<>();
    /// This template's captures that declare a kind (design 25 §9), by name.
    private final Map<String, Cast> ownCasts = new HashMap<>();
    private final List<String> documentTemplates = new ArrayList<>();
    /// The document template where it is a stream root, its group 0 the input as a stream; null
    /// where it is not.
    private String streamRootTemplate;
    /// The first read in each template of a group other than 0 or a label, which a stream root's
    /// match never fills, for the refusal that follows its calls.
    private final Map<String, String> otherThanInputByTemplate = new HashMap<>();
    private final Map<String, Set<String>> callsByTemplate = new HashMap<>();
    /// The first match read in each template, for the message that names it.
    private final Map<String, String> matchReadByTemplate = new HashMap<>();
    /// The names each template's `conditions` reads, and the names each template writes, by template,
    /// for the warning under `any` (design 51 M13); a template's own names in place are left out
    /// of both at [#report()], being no one else's.
    private final Map<String, Set<String>> conditionsReads = new HashMap<>();
    private final Map<String, Set<String>> writes = new HashMap<>();

    private final List<TypedUse> typedUses = new ArrayList<>();
    /// The uses among [#typedUses] that bind the bytes a call returns, which only a name declared
    /// bytes takes (design 51 M5).
    private final Set<TypedUse> bytesBinds = new HashSet<>();

    /// What bytes may be used for, said where a use is refused (design 50 S3, S11, design 51 M5).
    private static final String BYTES_USES = ": bytes are captured into bytes, handed to a byte mode by"
                                             + " apply-templates or to a format's call, compared with eq or ne,"
                                             + " passed to a called template's parameter, measured with size, cut"
                                             + " with slice, or read with bytes and a limit, which reads them as text"
                                             + ".";

    /// Whether the reference being read must produce text — a collection there is refused.
    private boolean asText = true;

    /// Whether the reference being read goes where bytes may: an accessor's bytes, a comparison's
    /// operand or a called template's parameter.
    private boolean bytesOk;

    /// The mode of records an apply's select is handed to with no read, where bytes may not go.
    private String handedTo;

    /// The modes whose templates are records.
    private final Set<String> recordModes;

    /// The capture whose select is being read, where bytes may be what it captures.
    private String bytesTarget;

    /// Which references are bytes, and which parameters are handed them (design 51 M5).
    private final BytesParams bytesParams;

    /// The template being walked.
    private Template template;

    /// The comparisons, judged at report where an operand is bytes: compared, never ordered or cast.
    private final List<Compared> compared = new ArrayList<>();

    private final List<CastCapture> castCaptures = new ArrayList<>();

    /// How many `for-each` bodies enclose the node being visited.
    private int iterationDepth;

    /// Whether the reference being read belongs to a sort key rather than to a body.
    private boolean inSortKey;

    /// How many `for-each-group` bodies enclose the node being visited.
    private int groupDepth;

    /// @param project       the configuration
    /// @param registry      the functions it may call
    /// @param dispatchReads what each dispatch reads, by the reader's events it selects
    /// @param bytesParams   which references are bytes, and which parameters are handed them
    /// @param recordModes   the modes whose templates are records
    /// @param warnings      where its lints are said
    ReferenceCheck(final Project project,
                   final FunctionRegistry registry,
                   final Reads dispatchReads,
                   final BytesParams bytesParams,
                   final Set<String> recordModes,
                   final List<Message> warnings) {
        this.project = project;
        this.registry = registry;
        this.dispatchReads = dispatchReads;
        this.recordModes = recordModes;
        this.warnings = warnings;
        this.bytesParams = bytesParams;
    }

    /// Note that a name is bound: a capture, a variable, a transform's target, a put into a
    /// scalar. Every such site comes through here, so the rule that a bound name is a declared
    /// name is judged once, in [#report()], against every declaration in the configuration.
    private void bind(final String name) {
        if (dispatchReads.reader(template, name) != null) {
            throw new ConfigException("Template '" + templateName + "' binds '" + name + "' again, the name it"
                    + " binds a reader's events to: a reader's events have a name of their own.");
        }
        writable.add(name);
        binds.add(new NamedUse(templateName, name));
        if (unboundInConditions == null) {
            // Bound in the body: the body's own from here
            conditionsOnly.remove(name);
        }
        writes.computeIfAbsent(templateName, ignored -> new HashSet<>()).add(name);
    }

    /// A reader's events are read whole, by name alone: as what an apply-templates selects, which
    /// dispatches them (design 51 M16), or handed on as a value is, to be dispatched where they go
    /// (step 3c). They are no text and have no members; a `for-each` walks them as the format's
    /// items (step 4f), which [#walksEvents] judges.
    private void readerEvents(final RefExpression ref) {
        final boolean whole = ref.bareName() != null;
        for (final RefExpression.RefPart part : ref.parts()) {
            if (part instanceof final RefExpression.RefPart.Capture capture && capture.varId() != null) {
                final String name = capture.varId();
                if (dispatchReads.reader(template, name) != null
                    && !(whole && (handing || name.equals(dispatching)))) {
                    throw new ConfigException("Template '" + templateName + "' reads '" + name + "', a"
                            + " reader's events, other than whole: they are dispatched by an apply-templates"
                            + " that selects them, walked by a for-each that selects them, or handed on by name"
                            + " alone, as a parameter or a value put, appended or inserted");
                }
                elsewhere(name);
            }
        }
    }

    // A name another template binds a reader's events to, read here: judged in [#report()], once
    // every template's own in-place names are known, since one this template binds is its own
    private void elsewhere(final String name) {
        if (dispatchReads.reader(template, name) == null && dispatchReads.boundBy(name) != null) {
            readersElsewhere.add(new NamedUse(templateName, name));
        }
    }

    /// A block's own declaration — a parameter, an argument, a loop's `as` — which is a
    /// declaration in place, scoped to the block (design 35 §4), so it owes no other.
    private void bindImplicit(final String name) {
        if (dispatchReads.reader(template, name) != null) {
            throw new ConfigException("Template '" + templateName + "' binds '" + name + "' in place, the name it"
                    + " binds a reader's events to: a reader's events have a name of their own.");
        }
        writable.add(name);
        implicit.add(new NamedUse(templateName, name));
        if (unboundInConditions == null) {
            // Bound again in the body, a loop's as say: the body's own from here
            conditionsOnly.remove(name);
        }
    }

    /// Whether the template declares the name in place — see [#bindImplicit].
    private boolean implicitIn(final String template, final String name) {
        return implicit.contains(new NamedUse(template, name));
    }

    /// Walk one template, once, in authored order, before [#report()]: conditions,
    /// captures, then body, which is the order that decides which of two unknown names a
    /// template reports.
    void template(final Template template) {
        this.template = template;
        templateName = template.name();
        inDocumentTemplate = template.match() instanceof MatchExpression.Source;
        streamRoot = inDocumentTemplate && RootPlanner.streamRoot(template, dispatchReads);
        if (inDocumentTemplate && !streamRoot) {
            documentTemplates.add(template.name());
        }
        if (streamRoot) {
            streamRootTemplate = template.name();
        }
        for (final Declaration declaration : template.declarations()) {
            final String before = declaredIn.putIfAbsent(declaration.name(), template.name());
            if (before != null) {
                throw new ConfigException("Template '" + template.name() + "' declares '"
                        + declaration.name() + "', which template '" + before + "' already"
                        + " declares. A name is declared once: a second declaration would be a"
                        + " second variable under the same name, and a reference could not say"
                        + " which it meant.");
            }
            declarations.put(declaration.name(), declaration);
        }
        ownCaptures.clear();
        conditionsOnly.clear();
        ownCasts.clear();
        for (final CaptureBinding capture : template.captures()) {
            ownCaptures.add(capture.name());
            if (capture.as() != null && capture.as() != Cast.STRING) {
                ownCasts.put(capture.name(), capture.as());
            }
            if (capture.as() != null) {
                castCaptures.add(new CastCapture(template.name(), capture.name()));
            }
        }
        if (template.conditions() != null) {
            // The conditions' names are their own, declared in place as a loop's are (design 51 §6.3)
            for (final OutputNode node : template.conditions().let()) {
                if (node instanceof final OutputNode.Binding binding && binding.name() != null) {
                    bindImplicit(binding.name());
                }
            }
            unboundInConditions = new HashSet<>(ownCaptures);
            for (final Declaration declaration : template.declarations()) {
                unboundInConditions.add(declaration.name());
            }
            paramsInConditions = new HashSet<>();
            for (final Template.ParamDecl param : template.param()) {
                paramsInConditions.add(param.name());
            }
            body(template.conditions().let());
            condition(template.conditions().test());
            unboundInConditions = null;
            paramsInConditions = null;
            for (final OutputNode node : template.conditions().let()) {
                if (node instanceof final OutputNode.Binding binding && binding.name() != null) {
                    conditionsOnly.add(binding.name());
                }
            }
            for (final Declaration declaration : template.declarations()) {
                conditionsOnly.remove(declaration.name());
            }
            for (final Template.ParamDecl param : template.param()) {
                conditionsOnly.remove(param.name());
            }
            conditionsOnly.removeAll(ownCaptures);
        }
        for (final CaptureBinding capture : template.captures()) {
            bind(capture.name());
            if (!(capture.select() instanceof CaptureBinding.CaptureSource.KeyValue)) {
                // A capture assigns a scalar or appends to a list (design 35 §4): into a map or a
                // set it would overwrite the collection with one value.
                typedUses.add(new TypedUse(templateName, capture.name(), "captures into",
                        Set.of(Declaration.Type.SCALAR, Declaration.Type.LIST, Declaration.Type.BYTES)));
            }
            switch (capture.select()) {
                case CaptureBinding.CaptureSource.Select select -> {
                    // A capture into bytes may capture bytes: judged at report
                    bytesTarget = capture.name();
                    read(select.select());
                    bytesTarget = null;
                }
                case CaptureBinding.CaptureSource.KeyValue keyValue -> {
                    // The pairs go into the map the capture names (design 35 §5), so every read
                    // of one is a get on a name the configuration knows, and nothing arrives
                    // from the data that a declaration did not foresee.
                    mapNames.add(new NamedUse(templateName, capture.name()));
                    read(keyValue.keyRef());
                    read(keyValue.valueRef());
                }
                case CaptureBinding.CaptureSource.Group ignored -> {
                }
                case CaptureBinding.CaptureSource.Label ignored -> {
                }
            }
        }
        for (final Template.ParamDecl declared : template.param()) {
            bindImplicit(declared.name());
        }
        body(template.body());
    }

    private void body(final List<OutputNode> body) {
        for (final OutputNode node : body) {
            visit(node);
        }
    }

    private void visit(final OutputNode node) {
        switch (node) {
            case OutputNode.Text ignored -> {
            }
            case OutputNode.ValueOf value -> read(value.select());
            // The record or a label of it, which compiling the copy checks; it names no value
            case OutputNode.Copy ignored -> {
            }
            case OutputNode.EmitError value -> read(value.message());
            case OutputNode.If value -> {
                condition(value.test());
                body(value.then());
            }
            case OutputNode.Choose value -> {
                for (final OutputNode.WhenBranch branch : value.when()) {
                    condition(branch.test());
                    body(branch.body());
                }
                body(value.otherwise());
            }
            case OutputNode.Switch value -> {
                read(value.select());
                for (final OutputNode.SwitchCase switchCase : value.cases()) {
                    body(switchCase.body());
                }
                body(value.defaultBody());
            }
            case OutputNode.ApplyTemplates value -> {
                inApplySelect = true;
                // A byte mode is handed bytes and reads a stream through a window (design 50 0c),
                // and a reader's events dispatched are read from them (§15); a mode of records
                // handed bytes otherwise is refused them
                final String mode = value.directive().mode();
                final Reads.Read dispatchRead = dispatchReads.of(template, value.directive());
                bytesOk = !recordModes.contains(mode) || dispatchRead != null;
                handedTo = bytesOk ? null : Template.modeName(mode, false);
                dispatching = dispatchRead == null ? null : dispatchRead.events();
                read(value.directive().select());
                dispatching = null;
                bytesOk = false;
                handedTo = null;
                inApplySelect = false;
                for (final OutputNode.Param param : value.directive().withParam()) {
                    writable.add(param.name());
                    final String name = param.value() == null ? null : param.value().bareName();
                    if (name != null && dispatchReads.reader(template, name) != null) {
                        throw new ConfigException("Template '" + templateName + "' hands '" + name + "', a reader's"
                                + " events, to an apply-templates as its parameter '" + param.name() + "', where"
                                + " the compile does not follow what the templates it reaches read of them: hand"
                                + " them to a call-template");
                    }
                    read(param.value());
                }
            }
            case OutputNode.CallTemplate value -> {
                callsByTemplate.computeIfAbsent(templateName, name -> new LinkedHashSet<>()).add(value.name());
                for (final OutputNode.Param param : value.withParam()) {
                    writable.add(param.name());
                    // A parameter may be handed bytes, which the called template reads as bytes
                    // (design 51 M5); a name it declares no parameter of reads them as nothing does
                    if (bytesParams.isBytes(template, param.value())
                        && !bytesParams.declares(value.name(), param.name())) {
                        throw new ConfigException("Template '" + templateName + "' hands bytes to '" + param.name()
                                + "', which template '" + value.name() + "' declares no parameter of: bytes go"
                                + " only to a parameter, which reads them as bytes.");
                    }
                    bytesOk = true;
                    handed(param.value());
                    bytesOk = false;
                }
            }
            case OutputNode.Variable value -> {
                bind(value.name());
                // A variable's body writes text, or captures into a list, a map or a set: bytes
                // are not text, and no body writes them (design 50 S3)
                typedUses.add(new TypedUse(templateName, value.name(), "writes a body into",
                        Set.of(Declaration.Type.SCALAR, Declaration.Type.LIST, Declaration.Type.MAP,
                                Declaration.Type.SET)));
                body(value.body());
            }
            case OutputNode.Element value -> body(value.body());
            case OutputNode.Attribute value -> body(value.body());
            case OutputNode.Namespace ignored -> {
            }
            // A call's arguments are values: a SEQUENCE position receives a whole collection,
            // which the function's signature settles at compile time and its casts at run time.
            case OutputNode.Call value -> call(value);
            // Tokenize with a name fills a list with the pieces (design/17 §16.4).
            case OutputNode.Tokenize value -> {
                transform(value.select(), value.name());
                if (value.name() != null) {
                    typedUses.add(new TypedUse(templateName, value.name(), "tokenizes into",
                            Set.of(Declaration.Type.LIST)));
                }
            }
            case OutputNode.Substring value -> {
                // Only an explicit start moves at the version gate; an omitted one means
                // "from the beginning" under either base (design/17 §7).
                if (value.start() != null) {
                    explicitSubstringStarts++;
                }
                transform(value.select(), value.name());
                oneValue(value.name());
            }
            case OutputNode.ParseDate value -> {
                transform(value.select(), value.name());
                oneValue(value.name());
                read(value.reference());
            }
            // Every other transform: its selects read, its name bound when it has one.
            case OutputNode.Transform value -> {
                transform(value.select(), value.name());
                oneValue(value.name());
            }
            // The mutations (design 35 §5): the target is a collection, read as one; the value
            // may be a collection too, which is how nesting is built.
            case OutputNode.Append value -> {
                target(value.target(), "appends to", Declaration.Type.LIST);
                handedValue(value.select());
            }
            case OutputNode.Insert value -> {
                target(value.target(), "inserts into", Declaration.Type.LIST);
                read(value.position());
                handedValue(value.select());
            }
            case OutputNode.Put value -> {
                if (value.key() != null) {
                    target(value.target(), "puts at a key of", Declaration.Type.LIST, Declaration.Type.MAP);
                    read(value.key());
                } else {
                    target(value.target(), "puts into", Declaration.Type.SET, Declaration.Type.SCALAR);
                    final String name = value.target().bareName();
                    if (name != null) {
                        // A put into a scalar is the assignment that binds it.
                        bind(name);
                    }
                }
                handedValue(value.select());
            }
            case OutputNode.Remove value -> {
                target(value.target(), "removes from", Declaration.Type.LIST, Declaration.Type.MAP,
                        Declaration.Type.SET);
                read(value.key());
            }
            case OutputNode.Clear value ->
                target(value.target(), "clears", Declaration.Type.LIST, Declaration.Type.MAP, Declaration.Type.SET);
            case OutputNode.ForEachGroup value -> {
                target(value.select(), "groups", Declaration.Type.LIST);
                // index() is bound while the key is resolved, so the key counts as
                // inside the iteration — but *not* yet inside the group: the key is what
                // forms it, so reading this grouping's own names there is the same
                // mistake as reading a position in a sort key.
                iterationDepth++;
                read(value.groupBy());
                groupDepth++;
                body(value.body());
                groupDepth--;
                iterationDepth--;
            }
            case OutputNode.ForEach value -> {
                final String walked = value.select().bareName();
                if (walked != null && dispatchReads.reader(template, walked) != null) {
                    walksEvents(walked, value);
                } else {
                    target(value.select(), "walks", Declaration.Type.LIST, Declaration.Type.MAP,
                            Declaration.Type.SET);
                }
                if (value.as() != null) {
                    bindImplicit(value.as());
                }
                if (value.asKey() != null) {
                    bindImplicit(value.asKey());
                }
                // The sort keys are evaluated with index() bound, so they count as inside
                // the iteration: a key reading it is correct, not the lint's hazard.
                iterationDepth++;
                inSortKey = true;
                value.sort().forEach(key -> read(key.by()));
                inSortKey = false;
                body(value.body());
                iterationDepth--;
            }
        }
    }

    /// A `for-each` over a reader's events (design 51 M16, step 4f): the format's items, read and
    /// built one at a time as the events stream, so there is no walk to sort before the first body
    /// runs.
    private void walksEvents(final String name, final OutputNode.ForEach value) {
        boundBeforeConditions(name);
        if (!value.sort().isEmpty()) {
            throw new ConfigException("Template '" + templateName + "' sorts its walk of '" + name + "', a reader's"
                    + " events, whose items are read one at a time as they stream: append them to a declared list"
                    + " and sort a walk of that.");
        }
    }

    /// A call's arguments are values, judged by the signature where the function is known (an unknown
    /// one is refused where the call compiles): bytes go only to a `BYTES` position (design 51 M5),
    /// and a `BYTES` result only to a name declared bytes, never written as text. A call to a format
    /// is a reader's (design 51 M16), whose events are judged as [#readerCall] says; a registered
    /// function that says it returns events is refused, since only a format's call returns them
    /// (M20).
    private void call(final OutputNode.Call value) {
        if (dispatchReads.isReader(value)) {
            readerCall(value);
            return;
        }
        final FunctionDefinition definition = registry.lookup(value.function());
        final Signature signature = definition == null ? null : definition.signature();
        if (signature != null && signature.result() == Kind.EVENTS) {
            throw new ConfigException("Template '" + templateName + "' calls function '" + value.function()
                    + "', which says it returns a reader's events: only a format's call returns them.");
        }
        for (int i = 0; i < value.select().size(); i++) {
            final RefExpression argument = value.select().get(i);
            final Kind kind = signature == null || i >= signature.maxArgs() ? null : signature.argKinds().get(i);
            if (kind == Kind.BYTES) {
                bytesOk = true;
                value(argument);
                bytesOk = false;
            } else {
                if (kind != null && bytesParams.isBytes(template, argument)) {
                    throw new ConfigException("Template '" + templateName + "' hands bytes to '" + value.function()
                            + "' as argument " + (i + 1) + ", which takes " + kind.name().toLowerCase(Locale.ROOT)
                            + ": bytes go only where a function takes bytes; " + (kind == Kind.SEQUENCE
                            ? "a sequence takes a name declared a list or a set"
                            : "read them with bytes and a limit to hand it text") + ".");
                }
                value(argument);
            }
        }
        final boolean bytes = signature != null && signature.result() == Kind.BYTES;
        if (value.name() != null) {
            bind(value.name());
            if (bytes) {
                final TypedUse use = new TypedUse(templateName, value.name(), "binds the bytes '" + value.function()
                        + "' returns to", Set.of(Declaration.Type.BYTES));
                typedUses.add(use);
                bytesBinds.add(use);
            } else {
                oneValue(value.name());
            }
        } else if (bytes) {
            throw new ConfigException("Template '" + templateName + "' writes what '" + value.function()
                    + "' returns, which is bytes, not text: bind it to a name declared bytes.");
        }
    }

    /// A call to a format, a reader (design 51 M16): its one argument is bytes, read as they are, and
    /// its events are bound to a name of the template's own, declared in place, which only the
    /// apply-templates that dispatches them reads.
    private void readerCall(final OutputNode.Call value) {
        bytesOk = true;
        value.select().forEach(this::value);
        bytesOk = false;
        writable.add(value.name());
        implicit.add(new NamedUse(templateName, value.name()));
        readerBinds.add(new NamedUse(templateName, value.name()));
        if (Reads.handedOn(template.body(), value.name())) {
            // Read where they are dispatched next, still told that mode's fields, but by a reader
            // made as the run goes, whose format's refusals are found then (design 51 step 3c)
            warnings.add(new Message(Severity.WARNING, "Template '" + templateName + "' calls " + value.function()
                    + " and hands its events, '" + value.name() + "', on: where they are dispatched or"
                    + " walked, a reader is made for them as the run goes, rather than when the project"
                    + " compiles."));
        } else if (!Reads.dispatched(template.body(), value.name())
                   && !Reads.iterated(template.body(), value.name())) {
            warnings.add(new Message(Severity.WARNING, "Template '" + templateName + "' calls " + value.function()
                    + " and binds its events to '" + value.name() + "', which no apply-templates in it dispatches"
                    + " and no for-each in it walks: the reader is never read."));
        }
    }

    /// A collection an operation acts on, as a reference: read as a collection rather than as
    /// text, and — when it is a bare declared name — judged against the types the operation
    /// accepts. Reached through an accessor, its type is a run-time fact (design 35 §5).
    private void target(final RefExpression ref, final String verb, final Declaration.Type... accepts) {
        if (ref.parts().size() == 1 && ref.parts().getFirst() instanceof RefExpression.RefPart.Counter counter
            && mutation(verb)) {
            // What a function answers is the engine's — group()'s members are the frame's list —
            // and a mutation of it would change what the engine says without any variable
            // changing. Read it, walk it, copy it into a declared list; do not act on it.
            throw new ConfigException("Template '" + templateName + "' " + verb + " " + counter.counter().spelling()
                    + ", which is a function, not a variable: copy it into a declared list to change it.");
        }
        if (mutation(verb) && rootedInTheMatch(ref)) {
            // A match's groups are the match's: a reader's map or list is the record it read, and
            // changing it would change the reader's (design 42 §2). A configuration changes what it
            // declared, so a mutation starts from a declared name.
            throw new ConfigException("Template '" + templateName + "' " + verb + " a group of its match,"
                    + " which is the match's, not the configuration's: a mutation starts from a declared"
                    + " name, so capture the group into one and change that.");
        }
        final String name = ref.bareName();
        if (name != null) {
            boundBeforeConditions(name);
            elsewhere(name);
        }
        final String root = declaredRoot(ref);
        if (root != null && mutation(verb)) {
            // A change through an accessor changes the declared name it starts from
            writes.computeIfAbsent(templateName, ignored -> new HashSet<>()).add(root);
        }
        if (name != null && dispatchReads.reader(template, name) != null) {
            throw new ConfigException("Template '" + templateName + "' " + verb + " '" + name + "', a reader's"
                    + " events, which are dispatched with apply-templates or walked with for-each, and are no"
                    + " collection");
        }
        if (name != null) {
            // A bare name is judged as a typed use, not read: the operation is the writer.
            typedUses.add(new TypedUse(templateName, name, verb, Set.of(accepts)));
            return;
        }
        value(ref);
    }

    // Conditions are decided before their template's captures and declarations are bound, so a read of
    // one there would be the previous match's value (design 51 §6.3)
    private void boundBeforeConditions(final String name) {
        if (unboundInConditions == null && name != null && conditionsOnly.contains(name)) {
            letOnlyReads.add(new NamedUse(templateName, name));
        }
        if (paramsInConditions != null && name != null && paramsInConditions.contains(name)) {
            throw new ConfigException("Template '" + templateName + "' reads its parameter '" + name + "' in its"
                    + " conditions, but its parameters are bound only once the conditions have taken the match,"
                    + " so it would read the caller's: test the parameter in the body, as an XSLT match pattern"
                    + " cannot read a template's parameter either");
        }
        if (unboundInConditions != null && name != null && unboundInConditions.contains(name)) {
            throw new ConfigException("Template '" + templateName + "' reads '" + name + "' in its conditions,"
                    + " but its captures and declarations are bound only once the conditions have taken the"
                    + " match, so it would read the last match's: read the group or the field itself");
        }
        if (unboundInConditions != null && name != null) {
            conditionsReads.computeIfAbsent(templateName, ignored -> new HashSet<>()).add(name);
        }
    }

    /// Whether a reference is a group of the current match, or reached from one through accessors.
    private static boolean rootedInTheMatch(final RefExpression ref) {
        if (ref == null || ref.parts().size() != 1) {
            return false;
        }
        return switch (ref.parts().getFirst()) {
            case final RefExpression.RefPart.Capture capture -> capture.varId() == null;
            case final RefExpression.RefPart.Accessor accessor -> rootedInTheMatch(accessor.of());
            case final RefExpression.RefPart.Text ignored -> false;
            case final RefExpression.RefPart.Counter ignored -> false;
        };
    }

    // The declared name a reference starts from, through any accessors, or null where it starts
    // from the match, text or a function
    private static String declaredRoot(final RefExpression ref) {
        if (ref == null || ref.parts().size() != 1) {
            return null;
        }
        return switch (ref.parts().getFirst()) {
            case final RefExpression.RefPart.Capture capture -> capture.varId();
            case final RefExpression.RefPart.Accessor accessor -> declaredRoot(accessor.of());
            case final RefExpression.RefPart.Text ignored -> null;
            case final RefExpression.RefPart.Counter ignored -> null;
        };
    }

    /// Whether a target verb changes its collection, as opposed to walking or reading it.
    private static boolean mutation(final String verb) {
        return verb.startsWith("appends") || verb.startsWith("inserts") || verb.startsWith("puts")
               || verb.startsWith("removes") || verb.startsWith("clears");
    }

    /// A reference handed on whole, which a reader's events may be (design 51 step 3c).
    private void handed(final RefExpression ref) {
        handing = true;
        read(ref);
        handing = false;
    }

    /// A reference handed on whole as a value, which may be a collection or a reader's events.
    private void handedValue(final RefExpression ref) {
        final boolean was = asText;
        asText = false;
        handed(ref);
        asText = was;
    }

    /// A reference read for its value, which may be a collection.
    private void value(final RefExpression ref) {
        final boolean was = asText;
        asText = false;
        read(ref);
        asText = was;
    }

    /// Slice and bytes read nothing but bytes (design 50 S11): a name, judged as a typed use, or a
    /// slice. Anything else is no bytes, and would read as nothing.
    private void bytesOnly(final RefExpression.RefPart.Accessor accessor) {
        final RefExpression.RefPart.Accessor.Kind kind = accessor.kind();
        if (kind != RefExpression.RefPart.Accessor.Kind.SLICE && kind != RefExpression.RefPart.Accessor.Kind.BYTES) {
            return;
        }
        final RefExpression of = accessor.of();
        final boolean bytes = of.bareName() != null
                                || (of.parts().size() == 1
                                    && of.parts().getFirst() instanceof final RefExpression.RefPart.Accessor inner
                                    && inner.kind() == RefExpression.RefPart.Accessor.Kind.SLICE);
        if (!bytes) {
            throw new ConfigException("Template '" + templateName + "' "
                    + (kind == RefExpression.RefPart.Accessor.Kind.SLICE ? "slices" : "reads bytes of")
                    + " what is not bytes: it reads a name declared bytes or a slice" + BYTES_USES);
        }
    }

    /// What each accessor reads (design 35 §5's table, design 50 S11's).
    private static Declaration.Type[] accepts(final RefExpression.RefPart.Accessor.Kind kind) {
        return switch (kind) {
            case GET -> new Declaration.Type[]{Declaration.Type.LIST, Declaration.Type.MAP};
            case SIZE -> new Declaration.Type[]{Declaration.Type.LIST, Declaration.Type.MAP,
                    Declaration.Type.SET, Declaration.Type.BYTES};
            case CONTAINS -> new Declaration.Type[]{Declaration.Type.LIST, Declaration.Type.MAP,
                    Declaration.Type.SET};
            case SLICE, BYTES -> new Declaration.Type[]{Declaration.Type.BYTES};
            case LAST, HEAD -> new Declaration.Type[]{Declaration.Type.LIST};
            case KEYS -> new Declaration.Type[]{Declaration.Type.MAP};
            // A map's members, an element's children; a list or a scalar has none (design 52 G3)
            case CHILDREN -> new Declaration.Type[]{Declaration.Type.MAP};
            case VALUES -> new Declaration.Type[]{Declaration.Type.MAP, Declaration.Type.SET};
            // A list is its entries, and one value, a map among them, is one entry (design 52 F4)
            case EACH -> new Declaration.Type[]{Declaration.Type.LIST, Declaration.Type.MAP,
                    Declaration.Type.SCALAR};
            case SUM, AVG, MIN, MAX -> new Declaration.Type[]{Declaration.Type.LIST, Declaration.Type.SET};
            // Entries as each reads them, and a scalar has no members to find by (design 52 G2)
            case FIND -> new Declaration.Type[]{Declaration.Type.LIST, Declaration.Type.MAP};
        };
    }

    /// A binder that produces one value may not name a list (design 35 §5: plain assignment to a
    /// list is a compile error). A list is filled by `append`, by a capture, or by a
    /// `variable` whose body captures into it; one value has no position to go to.
    private void oneValue(final String name) {
        if (name != null) {
            typedUses.add(new TypedUse(templateName, name, "binds one value to",
                    Set.of(Declaration.Type.SCALAR)));
        }
    }

    /// The shape almost every instruction has: some selects read, an optional name bound.
    private void transform(final List<RefExpression> select, final String name) {
        select.forEach(this::read);
        if (name != null) {
            bind(name);
        }
    }

    /// Design/17 §8's lint, decided in place: a typed literal compared against a reference known
    /// to be text is the strict rule's one foot-gun — a capture is text unless it declares a
    /// kind (design 25 §9), so the comparison is false on every record, silently — and it is
    /// statically visible, so it draws a warning (D36's tier: warnings until a lint can prove
    /// confusion rather than suspect it). The mirror image since D50 — a text literal against a
    /// capture that declares a kind — is the same foot-gun the other way round, and any other
    /// pair of kinds known to differ, `ne(position(), "1")`, is false on every record too
    /// (design 57 Q11). Where a side's kind is not known, nothing is said. Conditions also carry
    /// reads, which are collected on the same visit.
    private void condition(final Condition condition) {
        switch (condition) {
            case Condition.Compare value -> {
                // Either side may be bytes, compared as they are (design 51 M5), which is judged
                // at report, when what a parameter is handed is known
                bytesOk = true;
                if (value.left().ref() != null) {
                    read(value.left().ref());
                }
                if (value.right().ref() != null) {
                    read(value.right().ref());
                }
                bytesOk = false;
                compared.add(new Compared(template, value));
                lintKinds(value.left(), value.right());
            }
            case Condition.Matches value -> read(value.select());
            case Condition.Contains value -> read(value.select());
            case Condition.StartsWith value -> read(value.select());
            case Condition.Exists value -> read(value.select());
            case Condition.And value -> value.conditions().forEach(this::condition);
            case Condition.Or value -> value.conditions().forEach(this::condition);
            case Condition.Not value -> condition(value.condition());
            case Condition.IsFirst ignored -> positional("is-first");
            case Condition.IsLast ignored -> positional("is-last");
        }
    }

    /// E21's hazard, caught rather than rediscovered: outside an iteration nothing sets
    /// `position()`, so these read false on every record. Inside one they are exact.
    private void positional(final String spelling) {
        if (iterationDepth == 0) {
            warnings.add(new Message(Severity.WARNING, "Template '" + templateName
                    + "' tests " + spelling + " outside any for-each: nothing sets a"
                    + " position there, so it is false on every record."));
        }
    }

    /// One warning, at most, for a comparison whose two sides are of kinds known to differ: the
    /// two foot-guns design 17 §8 names in their own words, and any other pair in general ones.
    private void lintKinds(final Condition.Operand left, final Condition.Operand right) {
        final StaticKind leftKind = kindOf(left);
        final StaticKind rightKind = kindOf(right);
        if (leftKind == null || rightKind == null || leftKind == rightKind) {
            return;
        }
        if (typedLiteralAgainstText(left, right) || typedLiteralAgainstText(right, left)) {
            warnings.add(new Message(Severity.WARNING, "Template '" + templateName
                    + "' compares a typed literal against an uncast reference:"
                    + " captures are text, so this is false on every record."
                    + " Add as: \"number\" (or the intended cast) to the reference"
                    + " if a typed comparison is meant."));
            return;
        }
        final Cast declared = textAgainstDeclared(left, right);
        final Cast declaredOther = textAgainstDeclared(right, left);
        if (declared != null || declaredOther != null) {
            warnings.add(new Message(Severity.WARNING, "Template '" + templateName
                    + "' compares a text literal against a capture declared as "
                    + (declared != null ? declared : declaredOther).name().toLowerCase(Locale.ROOT)
                    + ": the kinds differ, so this is false on every record."
                    + " Read the literal with the same as, or drop the capture's."));
            return;
        }
        warnings.add(new Message(Severity.WARNING, "Template '" + templateName
                + "' compares " + leftKind.spelling + " with " + rightKind.spelling
                + ": kinds that are never equal, so this is false on every record, ne included."
                + " Read one side with as if a comparison is meant."));
    }

    /// A typed literal on one side, an uncast reference known to be text on the other.
    private boolean typedLiteralAgainstText(final Condition.Operand literalSide,
                                            final Condition.Operand refSide) {
        return literalSide.literal() != null
               && !(literalSide.literal() instanceof Condition.Literal.Text)
               && literalSide.as() == null
               && refSide.ref() != null
               && refSide.as() == null
               && refKind(refSide.ref()) == StaticKind.TEXT;
    }

    /// The kind an operand is known to have before any record is read, or null where it is not
    /// known: what its `as` reads it as, a literal's own, or its reference's.
    private StaticKind kindOf(final Condition.Operand operand) {
        if (operand.as() != null) {
            return StaticKind.of(operand.as());
        }
        if (operand.literal() != null) {
            return switch (operand.literal()) {
                case Condition.Literal.Text ignored -> StaticKind.TEXT;
                case Condition.Literal.Whole ignored -> StaticKind.NUMBER;
                case Condition.Literal.Fractional ignored -> StaticKind.NUMBER;
                case Condition.Literal.Truth ignored -> StaticKind.BOOLEAN;
            };
        }
        return refKind(operand.ref());
    }

    /// The kind a reference is known to have, or null. Known are the counters that count, a
    /// reference of text alone, and a capture of this template's text match — a regex's or a
    /// delimiter's, text unless the capture declares a kind. A pattern tree's labels may carry
    /// a binary cast, and a declared name or a parameter holds whatever it was given, so those
    /// are not known here.
    private StaticKind refKind(final RefExpression ref) {
        if (ref.parts().stream().allMatch(part -> part instanceof RefExpression.RefPart.Text)) {
            return StaticKind.TEXT;
        }
        if (ref.parts().size() != 1) {
            return null;
        }
        return switch (ref.parts().getFirst()) {
            case RefExpression.RefPart.Counter counter -> switch (counter.counter()) {
                case MATCH_COUNT, MATCH_INDEX, INDEX, POSITION, LAST, GROUP_SIZE -> StaticKind.NUMBER;
                case GROUP_KEY, GROUP, IMAGE -> null;
            };
            case RefExpression.RefPart.Capture capture -> captureKind(capture);
            default -> null;
        };
    }

    // A capture of this template's own: the kind it declares, whatever the match, since its bind
    // casts it; with none, text, where the match is one of text
    private StaticKind captureKind(final RefExpression.RefPart.Capture capture) {
        if (capture.varId() != null && ownCasts.containsKey(capture.varId())) {
            return StaticKind.of(ownCasts.get(capture.varId()));
        }
        final boolean textMatch = template.match() instanceof MatchExpression.Regex
                                  || template.match() instanceof MatchExpression.Delimiter;
        if (!textMatch) {
            return null;
        }
        if (capture.varId() == null) {
            return capture.label() == null ? StaticKind.TEXT : null;
        }
        return ownCaptures.contains(capture.varId()) ? StaticKind.TEXT : null;
    }

    /// A text literal against an uncast reference to a capture that declares a kind: the kind.
    private Cast textAgainstDeclared(final Condition.Operand literalSide,
                                     final Condition.Operand refSide) {
        return literalSide.literal() instanceof Condition.Literal.Text
               && literalSide.as() == null
               && refSide.ref() != null
               && refSide.as() == null
                ? declaredKind(refSide.ref())
                : null;
    }

    /// The kind a single-part reference to one of this template's captures declares, or null.
    private Cast declaredKind(final RefExpression ref) {
        if (ref.parts().size() == 1
            && ref.parts().getFirst() instanceof RefExpression.RefPart.Capture capture
            && capture.varId() != null) {
            return ownCasts.get(capture.varId());
        }
        return null;
    }

    private void read(final RefExpression ref) {
        if (ref == null) {
            return;
        }
        readerEvents(ref);
        for (final RefExpression.RefPart part : ref.parts()) {
            if (part instanceof final RefExpression.RefPart.Capture capture) {
                boundBeforeConditions(capture.varId());
            }
        }
        reads.add(new Read(template, ref, asText, bytesOk, bytesTarget, handedTo));
        // An accessor's collection and arguments are references of their own: the collection
        // read as one, the arguments as values.
        final boolean wasBytesOk = bytesOk;
        final String wasTarget = bytesTarget;
        final String wasHandedTo = handedTo;
        final boolean wasHanding = handing;
        bytesTarget = null;
        handedTo = null;
        // A key, a default or a length is read, not handed on, whatever its reference is
        handing = false;
        for (final RefExpression.RefPart part : ref.parts()) {
            if (part instanceof RefExpression.RefPart.Accessor accessor) {
                bytesOnly(accessor);
                // What size, slice and bytes read may be bytes (design 50 S11)
                bytesOk = accessor.kind().readsBytes();
                target(accessor.of(), accessor.kind().spelling() + " reads", accepts(accessor.kind()));
                bytesOk = false;
                if (accessor.key() != null) {
                    // A key or position is a scalar, so it is read as text is: a collection
                    // there is refused where it is written.
                    read(accessor.key());
                }
                if (accessor.orElse() != null) {
                    value(accessor.orElse());
                }
                if (accessor.length() != null) {
                    read(accessor.length());
                }
                if (accessor.value() != null) {
                    read(accessor.value());
                }
            }
        }
        bytesOk = wasBytesOk;
        bytesTarget = wasTarget;
        handedTo = wasHandedTo;
        handing = wasHanding;
        for (final RefExpression.RefPart part : ref.parts()) {
            if (part instanceof RefExpression.RefPart.Capture capture
                && (capture.varId() == null || ownCaptures.contains(capture.varId()))) {
                final String read = capture.varId() != null
                        ? "capture '" + capture.varId() + "'"
                        : capture.label() != null
                                ? "label '" + capture.label() + "'"
                                : "capture group " + capture.group();
                if (streamRoot && capture.varId() == null && (capture.label() != null || capture.group() != 0)) {
                    throw new ConfigException("Template '" + templateName + "' reads " + read
                            + ", but the document template's match is the input, its group 0, and"
                            + " holds nothing else: the reference would be empty forever.");
                }
                if (inDocumentTemplate && !streamRoot && !inApplySelect) {
                    throw new ConfigException("Template '" + templateName + "' reads " + read
                            + " in its body, but the document template has no match: its body"
                            + " runs once around the apply-templates, over no match, so the"
                            + " reference would be empty forever. Only the apply-templates"
                            + " select may name a group there.");
                }
                if (!inDocumentTemplate) {
                    matchReadByTemplate.putIfAbsent(templateName, read);
                    if (capture.varId() == null && (capture.label() != null || capture.group() != 0)) {
                        otherThanInputByTemplate.putIfAbsent(templateName, read);
                    }
                }
            }
        }
        // The functions' lints: on a function part, and on the function an index rule reads.
        for (final RefExpression.RefPart part : ref.parts()) {
            final RefExpression.MatchIndex index = switch (part) {
                case RefExpression.RefPart.Capture capture -> capture.matchIndex();
                case RefExpression.RefPart.Counter counter -> counter.matchIndex();
                case RefExpression.RefPart.Text ignored -> null;
                case RefExpression.RefPart.Accessor ignored -> null;
            };
            if (part instanceof RefExpression.RefPart.Counter counter) {
                function(counter.counter());
            }
            if (index != null && index.counter() != null) {
                function(index.counter());
            }
        }
    }

    /// One function read, wherever it sits: the hazards are about where, not about what.
    private void function(final EngineVars function) {
        if (function == EngineVars.IMAGE && inDocumentTemplate) {
            throw new ConfigException("Template '" + templateName + "' reads image() in the document, whose input"
                    + " is no match's text but group 0, read as the input is: read group 0");
        }
        if (inSortKey) {
            sortKeyPositional(function);
        }
        if (iterationDepth == 0) {
            iterationOnly(function);
        }
        if (groupDepth == 0) {
            groupOnly(function);
        }
    }

    /// A sort key decides the order, so it cannot ask where an entry will land: nothing
    /// has a position until the keys have been compared. `index()` is fine there —
    /// it names the record, which is known — and is how a key reaches a parallel list.
    private void sortKeyPositional(final EngineVars function) {
        if (function == EngineVars.POSITION || function == EngineVars.LAST) {
            warnings.add(new Message(Severity.WARNING, "Template '" + templateName
                    + "' reads " + function.spelling() + " in a sort key, which decides the order: this"
                    + " entry has no position until the keys have been compared, so this"
                    + " reads the enclosing iteration's, if there is one."));
        }
    }

    /// The grouping names carry the iteration names' hazard, outside a grouping.
    private void groupOnly(final EngineVars function) {
        if (EngineVars.GROUP_ONLY.contains(function)) {
            warnings.add(new Message(Severity.WARNING, "Template '" + templateName
                    + "' reads " + function.spelling() + " outside any for-each-group, where nothing"
                    + " sets it."));
        }
    }

    /// The same hazard the positional conditions carry, on the variables that carry it
    /// too: outside an iteration nothing sets these, and absence here is
    /// quiet — `position()` writes nothing, and an index reference falls back to
    /// the first entry, which is a wrong value rather than no value.
    private void iterationOnly(final EngineVars function) {
        if (EngineVars.ITERATION_ONLY.contains(function)) {
            warnings.add(new Message(Severity.WARNING, "Template '" + templateName
                    + "' reads " + function.spelling() + " outside any for-each, where nothing sets it."));
        }
    }

    /// What could only be decided once the whole configuration had been seen. The order is
    /// a contract, because it decides which error a doubly faulty configuration reports:
    /// the refusals first, the substring warning last.
    void report() {
        for (final NamedUse read : letOnlyReads) {
            if (!declarations.containsKey(read.name())) {
                throw new ConfigException("Template '" + read.templateName() + "' reads '" + read.name() + "' in its"
                        + " body, which only its conditions' let binds: the let's names are the conditions' own,"
                        + " unset once they are decided, so the body would read nothing. Bind it in the body"
                        + " before reading it there");
            }
        }
        // A reader's events are read in the template that binds them alone: the run's slot for a
        // name is every template's, so another reading it would be handed them (design 51 M16).
        // Said before the name is found undeclared, which it is, being the binder's own.
        for (final NamedUse read : readersElsewhere) {
            if (!implicitIn(read.templateName(), read.name())) {
                throw new ConfigException("Template '" + read.templateName() + "' reads '" + read.name()
                        + "', the name template '" + dispatchReads.boundBy(read.name()) + "' binds a"
                        + " reader's events to: they are read in the template that binds them alone.");
            }
        }
        for (final String document : documentTemplates) {
            refuseMatchReadsCalledFrom(document, document, new HashSet<>(), new StringBuilder(), matchReadByTemplate,
                    ": a call from the document template's body runs over no match, so the reference would be empty"
                    + " forever.");
        }
        if (streamRootTemplate != null) {
            refuseMatchReadsCalledFrom(streamRootTemplate, streamRootTemplate, new HashSet<>(), new StringBuilder(),
                    otherThanInputByTemplate, ": a call from the document template's body runs over its match, which"
                                              + " is the input, its group 0, and holds nothing else, so the reference"
                                              + " would be empty forever.");
        }
        {
            // Design 35's rule: a bound name is a declared name.
            for (final NamedUse bound : binds) {
                if (!declarations.containsKey(bound.name()) && !implicitIn(bound.templateName(), bound.name())) {
                    throw new ConfigException("Template '" + bound.templateName() + "' binds '"
                            + bound.name() + "', which no declaration names. Declare it, with"
                            + " its type, on the template whose executions it should live for.");
                }
            }
            for (final Read read : reads) {
                checkRead(read);
            }
            for (final CastCapture cast : castCaptures) {
                final Declaration declaration = declarations.get(cast.name());
                if (declaration != null && declaration.type() == Declaration.Type.BYTES) {
                    // Bytes are kept as they are, which a cast would make a value of another kind
                    throw new ConfigException("Template '" + cast.templateName() + "' casts its capture into '"
                            + cast.name() + "', which is declared as bytes: bytes are kept as they are, with"
                            + " nothing for a cast to convert.");
                }
            }
            for (final Compared comparison : compared) {
                comparedBytes(comparison, comparison.compare().left());
                comparedBytes(comparison, comparison.compare().right());
            }
            // A reader's events are a name of the template's own, as a loop's is (design 51 M16)
            for (final NamedUse reader : readerBinds) {
                if (declarations.containsKey(reader.name())) {
                    throw new ConfigException("Template '" + reader.templateName() + "' binds a reader's events"
                            + " to '" + reader.name() + "', which is declared: a reader's events are bound to a"
                            + " name of the template's own, which no declaration names.");
                }
            }
            // An operation that disagrees with the declared type (design 35 §5): every
            // collection operation on a bare name, judged against what the name holds.
            for (final TypedUse use : typedUses) {
                if (implicitIn(use.templateName(), use.name())) {
                    // A parameter or a loop's name is declared in place, and holds what it is handed:
                    // bytes are bound only to a name declared bytes, which the check follows (design 51 M5)
                    if (bytesBinds.contains(use)) {
                        throw new ConfigException("Template '" + use.templateName() + "' " + use.verb() + " '"
                                + use.name() + "', a parameter or a loop's name: bytes are bound only to a name"
                                + " declared bytes.");
                    }
                    continue;
                }
                declared(use.templateName(), use.name(), use.verb());
                final Declaration declaration = declarations.get(use.name());
                final Declaration.Type type = declaration != null
                        ? declaration.type()
                        : Declaration.Type.SCALAR;
                if (!use.accepts().contains(type)) {
                    throw new ConfigException("Template '" + use.templateName() + "' " + use.verb()
                            + " '" + use.name() + "', which is declared as " + aType(type) + "; that takes "
                            + use.accepts().stream().map(t -> t.name().toLowerCase(Locale.ROOT))
                                    .sorted().collect(java.util.stream.Collectors.joining(" or ")) + ".");
                }
            }
            for (final NamedUse use : mapNames) {
                requireType(use, Declaration.Type.MAP, "puts pairs into");
            }
        }
        if (project.version() < 5 && explicitSubstringStarts > 0) {
            warnings.add(new Message(Severity.WARNING, "This configuration's "
                    + explicitSubstringStarts + " substring instruction"
                    + (explicitSubstringStarts == 1 ? " reads" : "s read")
                    + " start as 0-based; version 5 reads it as 1-based. Add 1 to each start"
                    + " when bumping the version."));
        }
        DispatchChecks.lintAnyConditions(project, ownless(conditionsReads), ownless(writes), warnings);
    }

    // The names given less those each template declares in place, a parameter, a loop's `as` or a
    // conditions' let, which are its own
    private Map<String, Set<String>> ownless(final Map<String, Set<String>> byTemplate) {
        final Map<String, Set<String>> shared = new HashMap<>();
        byTemplate.forEach((name, names) -> {
            for (final String used : names) {
                if (!implicitIn(name, used)) {
                    shared.computeIfAbsent(name, ignored -> new HashSet<>()).add(used);
                }
            }
        });
        return shared;
    }

    /// E37 through call-template: a named template the document template calls, directly or
    /// through other calls, runs its body over the caller's no-match, so a match read in it is
    /// as empty as one in the document template's own body, and is refused with the chain of
    /// calls that reaches it. A template a matching template also calls is still refused —
    /// the call from the document template is empty whoever else makes it. A stream root's
    /// match holds the input, so there what is refused is a read of anything else of it.
    ///
    /// @param reads each template's first read the document's match cannot fill
    /// @param why   what the refusal says of it, after the read
    private void refuseMatchReadsCalledFrom(final String document, final String caller,
                                            final Set<String> visited, final StringBuilder chain,
                                            final Map<String, String> reads, final String why) {
        for (final String called : callsByTemplate.getOrDefault(caller, Set.of())) {
            if (!visited.add(called)) {
                continue;
            }
            final int mark = chain.length();
            chain.append(chain.isEmpty() ? " calls '" : ", which calls '").append(called).append('\'');
            final String read = reads.get(called);
            if (read != null) {
                throw new ConfigException("Template '" + document + "'" + chain + ", which reads " + read + why);
            }
            refuseMatchReadsCalledFrom(document, called, visited, chain, reads, why);
            chain.setLength(mark);
        }
    }

    /// Design/17 §10's unknown-reference refusal: a read of a name that nothing writes — no
    /// capture, no `variable`, no transform bind, no parameter — is a compile-time
    /// error naming the reference and its template. This is where typos actually are, and
    /// it costs nothing at run time; the alternative is a configuration that appears to
    /// work and quietly reads absence forever.
    private void checkRead(final Read read) {
        for (final RefExpression.RefPart part : read.ref().parts()) {
            if (part instanceof final RefExpression.RefPart.Accessor accessor
                && accessor.kind() == RefExpression.RefPart.Accessor.Kind.SLICE
                && !bytesWanted(read)) {
                // A slice is bytes, which go only where bytes are wanted (design 50 S3)
                throw new ConfigException("Template '" + read.templateName() + "' slices bytes "
                        + conditions(read) + BYTES_USES);
            }
            if (part instanceof RefExpression.RefPart.Capture capture) {
                if (capture.varId() != null) {
                    declaredAndWritten(read.templateName(), capture.varId(), "reads");
                    final Declaration declaration = declarations.get(capture.varId());
                    // A name bound in place — a loop's as, a parameter — shadows a declaration
                    // of the same name and holds a scalar, whatever the declaration says, or the
                    // bytes a call hands a parameter (design 51 M5).
                    final boolean implicit = implicitIn(read.templateName(), capture.varId());
                    final String handedBy = implicit
                            ? bytesParams.handedBy(read.templateName(), capture.varId())
                            : null;
                    final boolean bytes = implicit
                            ? handedBy != null
                            : declaration != null && declaration.type() == Declaration.Type.BYTES;
                    if (bytes && capture.matchIndex() == null && !bytesWanted(read)) {
                        // Bytes are never text, nor a value a list, a map or a call holds (S3)
                        throw new ConfigException("Template '" + read.templateName() + "' reads '"
                                + capture.varId() + "', " + (implicit
                                ? "a parameter template '" + handedBy + "' hands bytes"
                                : "which is declared as bytes") + ", "
                                + conditions(read) + BYTES_USES);
                    }
                    final boolean collection = declaration != null && declaration.type() != Declaration.Type.SCALAR
                                               && declaration.type() != Declaration.Type.BYTES && !implicit;
                    if (collection && capture.matchIndex() == null && read.asText()) {
                        // A collection has no text form, so a reference to the whole of one
                        // where text is wanted could only fail at run time. Where a value is
                        // wanted — appended, put, walked — the whole collection is the value.
                        throw new ConfigException("Template '" + read.templateName() + "' reads '"
                                + capture.varId() + "', which is declared as a "
                                + declaration.type().name().toLowerCase(Locale.ROOT)
                                + ", where text is wanted: read one entry of it with get or last.");
                    }
                    if (capture.matchIndex() != null) {
                        requireType(new NamedUse(read.templateName(), capture.varId()),
                                Declaration.Type.LIST, "indexes into");
                    }
                }
                if (capture.varId() == null && capture.label() == null && capture.group() == 0
                    && read.templateName().equals(streamRootTemplate) && !bytesWanted(read)) {
                    // A stream root's group 0 is the input, bytes over a source, which go where bytes go
                    throw new ConfigException("Template '" + read.templateName() + "' reads capture group 0, the"
                            + " input's bytes, " + conditions(read) + BYTES_USES);
                }
                if (capture.matchIndex() != null && capture.matchIndex().varRef() != null) {
                    declaredAndWritten(read.templateName(), capture.matchIndex().varRef(), "indexes by");
                }
            }
        }
    }

    /// Where bytes were read that they may not go, as a refusal says it.
    private static String conditions(final Read read) {
        if (read.handedTo() != null) {
            return "to hand to " + read.handedTo() + ", which reads records: call a format on the bytes and"
                   + " dispatch its events";
        }
        return read.asText() ? "where text is wanted" : "as a value";
    }

    /// Whether a read may produce bytes: an accessor's, a comparison's operand, a called
    /// template's parameter, or the whole select of a capture into a name declared bytes.
    private boolean bytesWanted(final Read read) {
        if (read.bytesOk() && read.ref().parts().size() == 1) {
            // Bytes are the whole of a reference: beside other parts, it is text
            return true;
        }
        final Declaration target = read.bytesTarget() == null ? null : declarations.get(read.bytesTarget());
        return target != null && target.type() == Declaration.Type.BYTES && read.ref().parts().size() == 1;
    }

    /// Design 35's two halves of an unknown reference: no declaration names it; nothing writes
    /// it. The second half is for scalars — a declared collection nothing fills is legitimately
    /// empty, and is walked zero times or sized at nothing.
    private void declaredAndWritten(final String template, final String name, final String verb) {
        declared(template, name, verb);
        final Declaration declaration = declarations.get(name);
        if (declaration != null && declaration.type() != Declaration.Type.SCALAR) {
            return;
        }
        if (!writable.contains(name)) {
            throw new ConfigException("Template '" + template + "' " + verb + " '" + name
                    + "', which nothing writes — no capture, variable, transform bind or"
                    + " parameter has that name. A misspelt name would otherwise read as absent"
                    + " for ever.");
        }
    }

    /// The first half on its own: a mutation's target owes a declaration, and is itself the writer.
    private void declared(final String template, final String name, final String verb) {
        if (!declarations.containsKey(name) && !implicitIn(template, name)) {
            throw new ConfigException("Template '" + template + "' " + verb + " '" + name
                    + "', which no declaration names. A misspelt name would otherwise read as"
                    + " absent for ever; declare it, with its type, on the template whose"
                    + " executions it should live for.");
        }
    }

    /// The declared type must be the one the operation needs; an undeclared name was refused already.
    private void requireType(final NamedUse use, final Declaration.Type type, final String verb) {
        final Declaration declaration = declarations.get(use.name());
        if (declaration != null && declaration.type() != type) {
            throw new ConfigException("Template '" + use.templateName() + "' " + verb + " '"
                    + use.name() + "' as " + aType(type) + ", but it is declared as "
                    + aType(declaration.type()) + ".");
        }
    }

    /// A declared type as a sentence says it: "a list", but "bytes".
    private static String aType(final Declaration.Type type) {
        return type == Declaration.Type.BYTES ? "bytes" : "a " + type.name().toLowerCase(Locale.ROOT);
    }

    /// Bytes compared (design 51 M5): equal or not, which reads only as far as the first byte that
    /// differs; never ordered, nor cast, which would read them whole as text.
    private void comparedBytes(final Compared comparison, final Condition.Operand operand) {
        if (!bytesParams.isBytes(comparison.template(), operand.ref())) {
            return;
        }
        final Condition.Compare.Op op = comparison.compare().op();
        if (op != Condition.Compare.Op.EQ && op != Condition.Compare.Op.NE) {
            throw new ConfigException("Template '" + comparison.template().name() + "' orders bytes with "
                    + op.name().toLowerCase(Locale.ROOT) + ": bytes compare equal or not, with eq or ne;"
                    + " read them with bytes and a limit to order them as text.");
        }
        if (operand.as() != null) {
            throw new ConfigException("Template '" + comparison.template().name() + "' casts bytes to "
                    + operand.as().name().toLowerCase(Locale.ROOT) + " in a comparison: bytes are compared as"
                    + " they are; read them with bytes and a limit to cast them.");
        }
    }

    /// A reference read, and where bytes may be what it reads (design 50 S3, design 51 M5): as an
    /// accessor's, a comparison's operand or a parameter (`bytesOk`), or as the select of a capture
    /// into the name `bytesTarget`, which is judged once every declaration is known.
    /// Bytes handed to a mode of records other than as a reader's events (`handedTo`, its name) are
    /// refused, as nothing there reads them.
    private record Read(Template template, RefExpression ref, boolean asText, boolean bytesOk,
                        String bytesTarget, String handedTo) {

        String templateName() {
            return template.name();
        }
    }

    /// A comparison, in the template it is written in.
    private record Compared(Template template, Condition.Compare compare) {

    }

    /// A capture with a cast: refused at report where its name is declared bytes.
    private record CastCapture(String templateName, String name) {

    }

    /// A use of a name, by a template.
    private record NamedUse(String templateName, String name) {

    }

    /// An operation on a collection named by a bare reference, with the types it accepts
    /// (design 35 §5): judged against the declaration in [#report()]. A collection
    /// reached through an accessor is a run-time fact and is not here.
    private record TypedUse(String templateName, String name, String verb, Set<Declaration.Type> accepts) {

    }

    /// The kinds a comparison tells apart: two of different kinds are never equal.
    private enum StaticKind {
        TEXT("text"),
        NUMBER("a number"),
        BOOLEAN("a boolean"),
        DATE("a date");

        private final String spelling;

        StaticKind(final String spelling) {
            this.spelling = spelling;
        }

        private static StaticKind of(final Cast cast) {
            return switch (cast) {
                case STRING -> TEXT;
                case NUMBER, INTEGER, DOUBLE -> NUMBER;
                case BOOLEAN -> BOOLEAN;
                case DATE -> DATE;
            };
        }
    }
}
