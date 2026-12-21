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

import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.graph.CompiledOp;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.KeptRecord;
import stroom.shapeshifter.engine.graph.VarName;
import stroom.shapeshifter.engine.graph.WholeNode;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// The linker: gives each op that names a template, built before the template it names existed,
/// that template, once every template has compiled (design 29 §3.2). The body compiler registers
/// each such op as it builds it, and what each template's body read of its groups; [#link] then
/// resolves applies to their candidates, by reading where a template is compiled for more than
/// one, enters each apply into a mode of records by the level [RecordLevels] plans for it, and
/// binds each call to its template and the parameters the call leaves unsupplied.
///
/// One instance per compile. Linking interns the last names, a call's parameters, so it runs
/// before the name table is handed to the graph.
final class Linker {

    /// Every variable name, which a call's parameters are interned in.
    private final Interner names;

    /// The formats a reader's call may name (design 50 S7).
    private final FormatRegistry formats;

    /// The ops that cannot be finished until every template has compiled, collected as they are
    /// built (design 29 §3.2).
    ///
    /// An apply's mode and a call's name both name a template, and a body compiles before the
    /// templates it names exist. Collecting the ops here rather than walking the compiled bodies
    /// afterwards is what makes [#link] total: an op that is built is registered, so no
    /// nesting — a switch case inside a for-each inside a variable — can hide one.
    private final List<CompiledOp.Apply> applies = new ArrayList<>();
    private final List<CompiledOp.CallTemplate> calls = new ArrayList<>();

    /// The applies into a mode of records, each with what it reads or null for one handed values,
    /// in the order they were built: [#link] gives each its level (design 50 §15).
    private final Map<CompiledOp.Apply, Reads.Read> recordApplies = new LinkedHashMap<>();

    /// What each template reads of its groups, path by path, by the template (design 51 M15): the
    /// scope's, as the template's body began to compile, which its captures and conditions add to.
    private final Map<Template, FieldReads> fieldReads = new IdentityHashMap<>();

    /// The nodes the record templates build whole, and why, said once [#link] has resolved them.
    private List<WholeNode> wholeNodes = List.of();

    /// The record templates whose records are kept as they stood, and why, once [#link] has run.
    private List<KeptRecord> keptRecords = List.of();

    /// @param names   the compile's name table
    /// @param formats the formats registered with this compile
    Linker(final Interner names, final FormatRegistry formats) {
        this.names = names;
        this.formats = formats;
    }

    /// Register an apply, to be given its candidates.
    ///
    /// @param apply the apply, as built
    void apply(final CompiledOp.Apply apply) {
        applies.add(apply);
    }

    /// Register an apply into a mode of records, to be given its level as well as its candidates.
    ///
    /// @param apply the apply, already registered by [#apply]
    /// @param read  what it reads, or null where it is handed values
    void records(final CompiledOp.Apply apply, final Reads.Read read) {
        recordApplies.put(apply, read);
    }

    /// Register a call, to be given its template and parameters.
    ///
    /// @param call the call, as built
    void call(final CompiledOp.CallTemplate call) {
        calls.add(call);
    }

    /// Register what a template's body reads of its groups, which its captures and conditions
    /// go on adding to until the template is compiled.
    ///
    /// @param template the template whose body is compiling
    /// @param reads    the reads, live
    void fieldReads(final Template template, final FieldReads reads) {
        fieldReads.put(template, reads);
    }

    /// Whether an apply hands on a group of its match that is not the whole of it: the level it
    /// opens is placed by where the group lies in the match, which only a group sliced from the
    /// match's own bytes can say (design 53 step 1b's review).
    ///
    /// @return whether any compiled apply hands on such a group
    boolean handsOnGroups() {
        for (final CompiledOp.Apply apply : applies) {
            if (apply.locatable() && !apply.wholeParentContent()) {
                return true;
            }
        }
        return false;
    }

    /// Give every collected op the template or templates it names, now that all of them exist.
    ///
    /// An apply whose mode answers to nothing gets an empty list and matches nothing, and a
    /// call naming no template gets null and does nothing — both are what the lookups they
    /// replace returned.
    ///
    /// @param templates every compiled template, in authored order — which is all linking needs,
    ///                  so it is what linking is given rather than the graph they belong to
    /// @param variants  by the same position, a template's compilings for the other readings it
    ///                  can be handed text in, or null where it has none
    /// @param run       the encoding the project is compiled for
    void link(final CompiledTemplate[] templates, final CompiledTemplate[][] variants, final Encoding run) {
        // Built here and discarded here. Linking is the only thing that ever asks a compiled
        // project which templates answer to a mode or a name, and a graph that kept the indexes
        // afterwards would be carrying its own scaffolding — and inviting the reading that
        // something still looks a template up while a record is running. Nothing does.
        final Map<String, List<Integer>> byMode = new HashMap<>();
        final Map<String, CompiledTemplate> byName = new HashMap<>();
        for (int i = 0; i < templates.length; i++) {
            final CompiledTemplate template = templates[i];
            byMode.computeIfAbsent(template.template().mode(), mode -> new ArrayList<>()).add(i);
            // A duplicated name means its first bearer, as the lookup this replaces did.
            byName.putIfAbsent(template.template().name(), template);
        }
        // Text other than UTF-8 is only ever text some template reads: where none does, nothing
        // handed anywhere is converted, and no apply holds a target to compare against
        final boolean otherText = readsOtherText(templates, run) || readsOtherText(variants, run);
        for (final CompiledOp.Apply apply : applies) {
            // An apply whose mode answers to nothing gets an empty list and matches nothing.
            final List<Integer> mode = byMode.getOrDefault(apply.directive().mode(), List.of());
            final CompiledTemplate[] candidates = new CompiledTemplate[mode.size()];
            for (int i = 0; i < candidates.length; i++) {
                candidates[i] = templates[mode.get(i)];
            }
            final CompiledTemplate[][] byReading = byReading(mode, templates, variants, run);
            Encoding[] targets = null;
            if (byReading != null) {
                targets = new Encoding[byReading.length];
                for (int i = 0; i < byReading.length; i++) {
                    targets[i] = byReading[i] == null ? null : handedIn(byReading[i], run);
                }
            }
            apply.link(candidates, otherText ? handedIn(candidates, run) : null, byReading, targets);
        }
        final Projections projections = new Projections(templates, fieldReads);
        final RecordLevels levels = new RecordLevels(formats, ordering(templates));
        for (final Map.Entry<CompiledOp.Apply, Reads.Read> apply : recordApplies.entrySet()) {
            apply.getKey().linkRecords(levels.level(apply.getKey(), apply.getValue(), projections));
        }
        keptRecords = levels.kept();
        wholeNodes = projections.wholeNodes();
        for (final CompiledOp.CallTemplate call : calls) {
            final CompiledTemplate target = byName.get(call.name());
            call.link(target, target == null ? CompiledOp.EMPTY_PARAMS : params(call, target));
        }
    }

    /// A mode's candidates for each reading text handed to it can be in, indexed by the reading's
    /// ordinal (design 50's encoding review, step C): a candidate compiled for more than one
    /// reading as its variant for that one, any other as it is.
    ///
    /// @return the candidates by reading, or null where no candidate has more than one
    private static CompiledTemplate[][] byReading(final List<Integer> mode,
                                                  final CompiledTemplate[] templates,
                                                  final CompiledTemplate[][] variants,
                                                  final Encoding run) {
        final Set<Encoding> readings = EnumSet.noneOf(Encoding.class);
        for (final int index : mode) {
            if (variants[index] != null) {
                readings.add(reading(templates[index], run));
                for (final CompiledTemplate variant : variants[index]) {
                    readings.add(reading(variant, run));
                }
            }
        }
        if (readings.isEmpty()) {
            return null;
        }
        final CompiledTemplate[][] byReading = new CompiledTemplate[Encoding.values().length][];
        for (final Encoding reading : readings) {
            final CompiledTemplate[] candidates = new CompiledTemplate[mode.size()];
            for (int i = 0; i < candidates.length; i++) {
                final int index = mode.get(i);
                candidates[i] = templates[index];
                if (variants[index] != null) {
                    for (final CompiledTemplate variant : variants[index]) {
                        if (reading(variant, run) == reading) {
                            candidates[i] = variant;
                        }
                    }
                }
            }
            byReading[reading.ordinal()] = candidates;
        }
        return byReading;
    }

    /// The reading a compiled template is for, as a dispatch chooses by it.
    private static Encoding reading(final CompiledTemplate template, final Encoding run) {
        return (template.encoding() == null ? run : template.encoding()).reading();
    }

    /// Whether any variant reads text that is not UTF-8.
    private static boolean readsOtherText(final CompiledTemplate[][] variants, final Encoding run) {
        for (final CompiledTemplate[] others : variants) {
            if (others != null && readsOtherText(others, run)) {
                return true;
            }
        }
        return false;
    }

    /// Whether any template reads text that is not UTF-8: the only text a value can be in, besides
    /// the UTF-8 the engine makes, and raw, which is bytes and never converted.
    private static boolean readsOtherText(final CompiledTemplate[] templates, final Encoding run) {
        for (final CompiledTemplate template : templates) {
            final Encoding reading = template.encoding() == null ? run : template.encoding();
            if (reading != Encoding.RAW && !reading.isUtf8Compatible()) {
                return true;
            }
        }
        return false;
    }

    /// The encoding text handed to these candidates is converted to (design 50's encoding review,
    /// step C): the one they all read, or null where nothing is converted — they read raw, which is
    /// bytes and no text, or no one encoding, or there are none. Candidates reading UTF-8 and the
    /// encodings it contains read one encoding for this, UTF-8, which text in another is converted
    /// to and which those encodings' own text already is.
    private static Encoding handedIn(final CompiledTemplate[] candidates, final Encoding run) {
        Encoding reads = null;
        for (final CompiledTemplate candidate : candidates) {
            final Encoding reading = reading(candidate, run);
            final Encoding into = reading.isUtf8Compatible() ? Encoding.UTF_8 : reading;
            if (reads != null && into != reads) {
                return null;
            }
            reads = into;
        }
        return reads == Encoding.RAW ? null : reads;
    }

    /// The templates whose records keep the order their elements' children came in (design 52 G3):
    /// each that asks for children, and each that calls a template that does, or dispatches into a
    /// mode where one does, at any remove. A call runs against the caller's record, and a dispatch
    /// may hand the record on, so either asks for what the template reached asks for.
    private Set<Template> ordering(final CompiledTemplate[] templates) {
        final Map<String, List<Template>> byName = new HashMap<>();
        final Map<String, List<Template>> byMode = new HashMap<>();
        final Map<Template, Set<String>> callees = new HashMap<>();
        final Map<Template, Set<String>> modes = new HashMap<>();
        final Set<Template> ordering = new HashSet<>();
        for (final CompiledTemplate compiled : templates) {
            final Template template = compiled.template();
            byName.computeIfAbsent(template.name(), ignored -> new ArrayList<>()).add(template);
            byMode.computeIfAbsent(template.mode(), ignored -> new ArrayList<>()).add(template);
            final Set<String> called = new HashSet<>();
            final Set<String> into = new HashSet<>();
            reached(template.body(), called, into);
            callees.put(template, called);
            modes.put(template, into);
            final FieldReads read = fieldReads.get(template);
            if (read != null && read.asksChildren()) {
                ordering.add(template);
            }
        }
        boolean grew = true;
        while (grew) {
            grew = false;
            for (final Map.Entry<Template, Set<String>> caller : callees.entrySet()) {
                final Template template = caller.getKey();
                if (!ordering.contains(template)
                    && (asks(caller.getValue(), byName, ordering) || asks(modes.get(template), byMode, ordering))) {
                    ordering.add(template);
                    grew = true;
                }
            }
        }
        return ordering;
    }

    // Whether any template of the names or modes given is one that asks
    private static boolean asks(final Set<String> keys,
                                final Map<String, List<Template>> templates,
                                final Set<Template> ordering) {
        for (final String key : keys) {
            for (final Template template : templates.getOrDefault(key, List.of())) {
                if (ordering.contains(template)) {
                    return true;
                }
            }
        }
        return false;
    }

    // The templates a body calls and the modes it dispatches into, however deep
    private static void reached(final List<OutputNode> body, final Set<String> called, final Set<String> into) {
        OutputNode.walk(body, node -> {
            if (node instanceof final OutputNode.CallTemplate call) {
                called.add(call.name());
            } else if (node instanceof final OutputNode.ApplyTemplates apply) {
                into.add(apply.directive().mode());
            }
        });
    }

    /// Which parameters a call site leaves unsupplied, and their defaults encoded.
    ///
    /// A parameter the caller supplies needs nothing here — the argument binds it. One it does
    /// not needs its declared default, made once rather than per call, and a declared parameter
    /// with no default is still named so that the call shadows it and cannot read the caller's
    /// variable of the same name.
    private CompiledOp.Param[] params(final CompiledOp.CallTemplate call,
                                      final CompiledTemplate target) {
        final List<CompiledOp.Param> declared = new ArrayList<>();
        for (final Template.ParamDecl parameter : target.template().param()) {
            final VarName name = names.intern(parameter.name());
            boolean supplied = false;
            for (final CompiledOp.Arg arg : call.args()) {
                if (arg.name().equals(name)) {
                    supplied = true;
                    break;
                }
            }
            declared.add(new CompiledOp.Param(name,
                    !supplied && parameter.defaultValue() != null
                            ? TypedValue.of(parameter.defaultValue())
                            : null));
        }
        return declared.toArray(CompiledOp.EMPTY_PARAMS);
    }

    /// The nodes the record templates build whole, and why (design 51 M15), once [#link] has run.
    ///
    /// @return the nodes, template by template in authored order
    List<WholeNode> wholeNodes() {
        return wholeNodes;
    }

    /// The record templates whose records are kept as they stood, and why (design 52 §10.2, §10.3),
    /// once [#link] has run.
    ///
    /// @return the templates, each with each reason once, in the order the compile met them
    List<KeptRecord> keptRecords() {
        return keptRecords;
    }
}
