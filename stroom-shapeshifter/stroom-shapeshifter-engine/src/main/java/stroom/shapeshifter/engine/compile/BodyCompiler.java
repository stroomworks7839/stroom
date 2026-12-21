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
import stroom.shapeshifter.config.EngineVars;
import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.RefExpression.RefPart;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Routes;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.function.Kind;
import stroom.shapeshifter.engine.function.Purity;
import stroom.shapeshifter.engine.function.Signature;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledOp;
import stroom.shapeshifter.engine.graph.CompiledRef;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.KeptRecord;
import stroom.shapeshifter.engine.graph.RecordLevel;
import stroom.shapeshifter.engine.graph.Replacer;
import stroom.shapeshifter.engine.graph.VarName;
import stroom.shapeshifter.engine.graph.WholeNode;
import stroom.shapeshifter.engine.pattern.PatternKey;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.Codecs;
import stroom.shapeshifter.engine.value.Comparisons;
import stroom.shapeshifter.engine.value.Dates;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.Transforms;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.regex.BytePattern;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/// The compiler of bodies: every authored instruction to its compiled form, against the compile
/// context — the interned patterns a regex replace resolves against, the project whose version
/// gates decide, and the functions a call resolves in. One instance per compile; the vocabulary
/// it produces is [CompiledOp]'s, kept there beside the run that reads it (design 27 §2.3).
final class BodyCompiler {

    // What a format is called with and returns, to an author a function (design 51 M20): one
    // argument, bytes, and its events
    private static final Signature FORMAT_SIGNATURE = Signature.of(Kind.EVENTS, Kind.BYTES);

    private final Map<PatternKey, BytePattern> patterns;
    private final Project project;
    private final Functions functions;

    /// Every variable name, interned as the ops that name one are built (design 30 phase 5).
    private final Interner names;

    /// The ops that cannot be finished until every template has compiled, collected as they are
    /// built (design 29 §3.2).
    ///
    /// An apply's mode and a call's name both name a template, and a body compiles before the
    /// templates it names exist. Collecting the ops here rather than walking the compiled bodies
    /// afterwards is what makes [#link] total: an op that is built is registered, so no
    /// nesting — a switch case inside a for-each inside a variable — can hide one.
    private final List<CompiledOp.Apply> applies = new ArrayList<>();
    private final List<CompiledOp.CallTemplate> calls = new ArrayList<>();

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

    /// The applies into a mode of records, each with what it reads or null for one handed values,
    /// in the order they were built: [#link] gives each its level (design 50 §15).
    private final Map<CompiledOp.Apply, Reads.Read> recordApplies = new LinkedHashMap<>();

    /// What each template reads of its groups, path by path, by the template (design 51 M15): the
    /// interner's, as the template's body began to compile, which its captures and conditions add to.
    private final Map<Template, FieldReads> fieldReads = new IdentityHashMap<>();

    /// The nodes the record templates build whole, and why, said once [#link] has resolved them.
    private List<WholeNode> wholeNodes = List.of();

    /// The record templates whose records are kept as they stood, and why, as the record levels are
    /// made (design 52 §10.2, §10.3).
    private final Set<KeptRecord> keptRecords = new LinkedHashSet<>();

    /// The formats a reader's call may name (design 50 S7).
    private final FormatRegistry formats;

    /// The modes whose templates are records, which an apply into enters by a level of records.
    private final Set<String> recordModes;
    /// The templates that copy their record, or call one that does, by name (design 52 §10.2).
    private final Set<String> copying;
    /// The templates whose records keep their children's order, found once all have compiled.
    private Set<Template> ordering = Set.of();

    /// What each dispatch reads, by the reader's events it selects (design 51 M16).
    private final Reads reads;

    /// @param patterns the project's interned patterns, already collected — a regex replace
    ///                 resolves its [BytePattern] here, once
    /// @param formats  the formats registered with this compile, which a read names
    /// @param reads    what each dispatch reads
    BodyCompiler(final Map<PatternKey, BytePattern> patterns,
                 final Project project,
                 final Functions functions,
                 final Interner names,
                 final FormatRegistry formats,
                 final Reads reads) {
        this.patterns = patterns;
        this.project = project;
        this.functions = functions;
        this.names = names;
        this.formats = formats;
        this.recordModes = recordModes(project);
        this.copying = copying(project);
        this.reads = reads;
    }

    // The template whose body is compiling
    private String template;
    /// The template whose body is compiling, whose readers its dispatches read with.
    private Template owner;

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
        ordering = ordering(templates);
        for (final Map.Entry<CompiledOp.Apply, Reads.Read> apply : recordApplies.entrySet()) {
            apply.getKey().linkRecords(recordLevel(apply.getKey(), apply.getValue(), projections));
        }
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

    /// A mode of records as an apply enters it: its paths' routes, each a pick (design 51 step 4b2),
    /// and at each the union of the fields its paths read, in the order they are first read,
    /// template by template, and the paths read of each (design 51 M15); each template's groups as
    /// indexes into its pick's union; and, where the apply dispatches a reader's events, the reader,
    /// told the picks, each asked for its records whole where a path at it reads group 0 (design 52
    /// F3), and for an image where one reads `image()` (design 50 §4.3).
    private RecordLevel recordLevel(final CompiledOp.Apply apply,
                                    final Reads.Read read,
                                    final Projections projections) {
        final RecordFormat format = read == null ? null : formats.format(read.format());
        final boolean passes = apply.directive().copiesThrough();
        final CompiledTemplate[] candidates = apply.candidates();
        // Each route the mode's paths pick, in the order they are first picked, and the template
        // that first picks it, which a format's refusal names
        final Map<Route, Integer> routes = new LinkedHashMap<>();
        final List<String> picks = new ArrayList<>();
        final List<Map<String, Integer>> unions = new ArrayList<>();
        final List<Map<String, Projection>> built = new ArrayList<>();
        final List<Boolean> images = new ArrayList<>();
        // Whether a template at each pick asks for children, its records then keeping their order
        final List<Boolean> orders = new ArrayList<>();
        final List<Boolean> records = new ArrayList<>();
        final List<Boolean> copies = new ArrayList<>();
        // The template that first keeps each pick's records, which a template sharing it is told of
        final List<String> keepers = new ArrayList<>();
        final int[] at = new int[candidates.length];
        String readsAlone = null;
        int readers = 0;
        for (int i = 0; i < candidates.length; i++) {
            at[i] = Routes.NONE;
            if (!(candidates[i].match() instanceof final CompiledMatch.Path record)) {
                continue;
            }
            final Integer known = routes.putIfAbsent(record.route(), routes.size());
            final int pick = known == null ? routes.size() - 1 : known;
            if (known == null) {
                picks.add(candidates[i].template().name());
                unions.add(new LinkedHashMap<>());
                built.add(new LinkedHashMap<>());
                images.add(false);
                orders.add(false);
                records.add(false);
                copies.add(false);
                keepers.add(null);
            }
            at[i] = pick;
            final String[] groupNames = record.groupNames();
            final Map<String, Integer> union = unions.get(pick);
            for (int group = 1; group < groupNames.length; group++) {
                union.putIfAbsent(groupNames[group], union.size() + 1);
            }
            final Projection fields = projections.fields(candidates[i]);
            for (final String field : fields.names()) {
                final Projection member = fields.member(field);
                if (member != null) {
                    built.get(pick).merge(field, member, Projection::union);
                }
            }
            images.set(pick, images.get(pick) || record.image());
            orders.set(pick, orders.get(pick) || ordering.contains(candidates[i].template()));
            records.set(pick, records.get(pick) || record.record());
            // Copying through, a record a template may leave untaken is written as it stood (design 52 §10.3)
            copies.set(pick, copies.get(pick) || keeps(candidates[i], passes));
            final String keeper = candidates[i].template().name();
            final String keeperId = candidates[i].template().id();
            if (record.copy()) {
                keptRecords.add(new KeptRecord(keeper, KeptRecord.COPIES, keeperId));
            } else if (passes && mayLeave(candidates[i])) {
                keptRecords.add(new KeptRecord(keeper, KeptRecord.passes(apply.template()), keeperId));
            }
            if (copies.get(pick) && keepers.get(pick) == null) {
                keepers.set(pick, keeper);
            }
            if (record.copy() && format != null && !format.keepsRecords()) {
                throw new ConfigException("Template '" + candidates[i].template().name() + "' copies its record, and"
                                          + " template '" + apply.template() + "' dispatches '" + read.events()
                                          + "', read as " + read.format() + ", which keeps no record as it stood"
                                          + " to copy");
            }
            if (record.copy() && format != null) {
                // Whether a copy writes an attribute is the format's to say, so judged here
                StructureCheck.copies(candidates[i].template(), format::copiesAttribute);
            }
            readsAlone = candidates[i].template().name();
            readers++;
        }
        // A reader keeps a pick's records for every template at it: one that keeps them for no reason
        // of its own is told whose they are
        for (int i = 0; i < candidates.length; i++) {
            if (at[i] != Routes.NONE && copies.get(at[i]) && !keeps(candidates[i], passes)) {
                keptRecords.add(new KeptRecord(candidates[i].template().name(),
                        KeptRecord.shares(keepers.get(at[i])), candidates[i].template().id()));
            }
        }
        final List<Route> picked = new ArrayList<>(routes.keySet());
        if (picked.isEmpty()) {
            // A mode of named templates alone reads at the value it is handed, and offers its
            // records to none
            picked.add(Route.ROOT);
            picks.add(null);
            unions.add(new LinkedHashMap<>());
            built.add(new LinkedHashMap<>());
            images.add(false);
            orders.add(false);
            records.add(false);
            // Copying through, its reader is told no pick, and passes the whole of what it reads
            copies.add(false);
        }
        int widest = 1;
        for (final Map<String, Integer> union : unions) {
            widest = Math.max(widest, union.size() + 1);
        }
        final int[][] indexes = new int[candidates.length][];
        for (int i = 0; i < candidates.length; i++) {
            if (candidates[i].match() instanceof final CompiledMatch.Path record) {
                indexes[i] = indexes(record.groupNames(), unions.get(at[i]), widest);
            }
        }
        final List<Pick> made = new ArrayList<>();
        final TypedValue[][] keys = new TypedValue[picked.size()][];
        for (int pick = 0; pick < picked.size(); pick++) {
            final List<String> fields = new ArrayList<>(unions.get(pick).keySet());
            keys[pick] = new TypedValue[fields.size() + 1];
            for (int i = 0; i < fields.size(); i++) {
                keys[pick][i + 1] = TypedValue.of(fields.get(i));
            }
            if (format != null) {
                final String refused = format.checkFields(fields);
                if (refused != null) {
                    throw new ConfigException("Template '" + apply.template() + "' dispatches '" + read.events()
                                              + "', read as " + read.format() + ": " + refused);
                }
                final String routeRefused = format.check(picked.get(pick), read.options());
                if (routeRefused != null) {
                    throw new ConfigException("Template '" + apply.template() + "' dispatches '" + read.events()
                                              + "', read as " + read.format() + ", to template '" + picks.get(pick)
                                              + "': " + routeRefused);
                }
            }
            // A dispatch that copies through keeps every record, to write one no template takes
            made.add(new Pick(picked.get(pick), Projection.record(fields, built.get(pick)), records.get(pick),
                    images.get(pick), false, copies.get(pick), orders.get(pick)));
        }
        if (format != null && picked.size() > 1) {
            final String refused = format.checkRoutes(picked);
            if (refused != null) {
                throw new ConfigException("Template '" + apply.template() + "' dispatches '" + read.events()
                                          + "', read as " + read.format() + ", to templates '"
                                          + String.join("', '", picks) + "': " + refused);
            }
        }
        RecordReader reader = null;
        if (format != null) {
            reader = passes
                    ? format.passing(RecordLevel.told(made, at, true), read.options())
                    : format.reader(made, read.options());
            if (reader == null) {
                throw new ConfigException("Template '" + apply.template() + "' dispatches '" + read.events()
                                          + "', read as " + read.format() + ", copying through what no template"
                                          + " takes, and " + read.format() + " has no form as it stands to copy");
            }
        }
        return new RecordLevel(keys, indexes, at, List.copyOf(made), Routes.of(picked),
                reader,
                format == null ? null : format.name(),
                readers == 1 ? readsAlone : null,
                format != null && format.access() == StreamSource.Access.SEEKABLE,
                passes);
    }

    /// Whether a template may leave a record at its path untaken: its conditions may fail, its limit
    /// be reached, or it take only the parent's matches it counts (design 51 M10).
    // Whether a template keeps its records for a reason of its own: it copies them, or a dispatch
    // copying through may leave one
    private static boolean keeps(final CompiledTemplate template, final boolean passes) {
        return template.match() instanceof final CompiledMatch.Path record && record.copy()
               || passes && mayLeave(template);
    }

    private static boolean mayLeave(final CompiledTemplate template) {
        return template.conditions() != null || template.maxMatch() >= 0 || template.parentOnly() != null;
    }

    /// A template's groups as union groups: [RecordLevel#SAME] where they are the union's fields in
    /// order and as many as the reading's array holds, as a mode of one template's are, so that it
    /// copies nothing.
    private static int[] indexes(final String[] groupNames, final Map<String, Integer> union, final int widest) {
        final int[] indexes = new int[groupNames.length];
        boolean same = groupNames.length == widest;
        for (int group = 1; group < groupNames.length; group++) {
            indexes[group] = union.get(groupNames[group]);
            same &= indexes[group] == group;
        }
        return same ? RecordLevel.SAME : indexes;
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
        for (final OutputNode node : body) {
            if (node instanceof final OutputNode.CallTemplate call) {
                called.add(call.name());
            } else if (node instanceof final OutputNode.ApplyTemplates apply) {
                into.add(apply.directive().mode());
            } else if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> nested : holder.bodies()) {
                    reached(nested, called, into);
                }
            }
        }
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
    private static boolean copiesOrCalls(final List<OutputNode> body, final Set<String> called) {
        boolean copies = false;
        for (final OutputNode node : body) {
            if (node instanceof OutputNode.Copy) {
                copies = true;
            } else if (node instanceof final OutputNode.CallTemplate call) {
                called.add(call.name());
            } else if (node instanceof final OutputNode.Holder holder) {
                for (final List<OutputNode> nested : holder.bodies()) {
                    copies |= copiesOrCalls(nested, called);
                }
            }
        }
        return copies;
    }

    // A copy writes the template's record as it stood, or its children of a label: what a reader
    // kept of the record as it read it, which nothing built or handed on has (design 52 §10.2)
    private CompiledOp copy(final OutputNode.Copy copy) {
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
        names.copied();
        return new CompiledOp.Copy(copy.copiedLabel());
    }

    /// The modes whose templates are records, from the model, so that an apply-templates is
    /// compiled to its instruction before the templates it names have compiled; every other mode
    /// is bytes. Whether a mode mixes them is [TemplateUses]'s to refuse.
    ///
    /// @param project the project, its templates' matches and modes as the model holds them
    /// @return each mode that holds a record template
    static Set<String> recordModes(final Project project) {
        final Set<String> modes = new HashSet<>();
        for (final Template template : project.templates()) {
            if (template.match() instanceof MatchExpression.Path) {
                modes.add(template.mode());
            }
        }
        return modes;
    }

    /// How an arithmetic instruction's select count is checked.
    private enum Arity { EXACTLY, AT_LEAST }

    /// Compile a template's body.
    ///
    /// @param template the template, whose name each apply in the body carries
    /// @return the body compiled
    CompiledOp[] compile(final Template template) {
        this.owner = template;
        this.template = template.name();
        fieldReads.put(template, names.fieldReads());
        return compile(template.body());
    }

    /// Compile a body: one arm per instruction, so the method is as long as the vocabulary.
    private CompiledOp[] compile(final List<OutputNode> body) {
        final List<CompiledOp> ops = new ArrayList<>(body.size());
        // What a node read whole is said to be read by: each instruction as it compiles, and the
        // enclosing one again once a body within it is done
        final String enclosing = names.instruction(null);
        for (final OutputNode node : body) {
            names.instruction(spelling(node));
            final CompiledOp op = switch (node) {
                case final OutputNode.Text text ->
                    new CompiledOp.Text(TypedValue.of(text.value()));
                case final OutputNode.ValueOf valueOf ->
                    new CompiledOp.ValueOf(RefCompiler.compile(valueOf.select(), names));
                case final OutputNode.Copy value -> copy(value);
                case final OutputNode.Call value -> call(value);
                case final OutputNode.If value -> new CompiledOp.If(
                        ConditionCompiler.compile(value.test(), patterns, names), compile(value.then()));
                case final OutputNode.Choose value -> new CompiledOp.Choose(
                        value.when().stream()
                                .map(branch -> new CompiledOp.When(
                                        ConditionCompiler.compile(branch.test(), patterns, names),
                                        compile(branch.body())))
                                .toArray(CompiledOp.When[]::new),
                        compile(value.otherwise()));
                case final OutputNode.Switch value -> new CompiledOp.Switch(
                        RefCompiler.compile(value.select(), names), cases(value), compile(value.defaultBody()));
                case final OutputNode.ApplyTemplates apply -> {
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
                    applies.add(applyOp);
                    // The mode chooses the instruction, once, here: a level of records is entered
                    // by an instruction of its own, so the byte apply gains no test (design 42 §3).
                    // A reader hands records whatever the mode holds; a mode it reaches that holds
                    // anything else is refused once every template is known (TemplateUses.refuseReads).
                    if (read != null || recordModes.contains(apply.directive().mode())) {
                        recordApplies.put(applyOp, read);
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
                case final OutputNode.EmitError value ->
                    new CompiledOp.EmitError(value.severity(), RefCompiler.compile(value.message(), names));
                case final OutputNode.CallTemplate value -> {
                    final CompiledOp.CallTemplate call =
                            new CompiledOp.CallTemplate(value.name(), arguments(value.withParam()));
                    calls.add(call);
                    names.called();
                    if (copying.contains(value.name())) {
                        names.copied();
                    }
                    yield call;
                }
                case final OutputNode.Variable value ->
                    new CompiledOp.Variable(names.intern(value.name()), compile(value.body()));
                case final OutputNode.Element value -> new CompiledOp.Element(
                        value.name(), value.namespace(), value.omitIfEmpty(),
                        compile(value.body()));
                case final OutputNode.Attribute value -> new CompiledOp.Attribute(
                        value.name(), value.omitIfEmpty(),
                                compile(value.body()));
                case final OutputNode.Namespace value ->
                    new CompiledOp.Namespace(value.prefix(), value.uri());
                case final OutputNode.Translate value -> transform(single("translate", value.select()),
                        value.name(), inputs ->
                                Transforms.translate(inputs, value.from(), value.to()));
                case final OutputNode.StringJoin value -> transform(value.select(), value.name(),
                        inputs -> Transforms.stringJoin(inputs, value.separator()));
                case final OutputNode.Replace value -> replace(value);
                case final OutputNode.LowerCase value ->
                    transform(single("lower-case", value.select()), value.name(),
                            Transforms::lowerCase);
                case final OutputNode.Decode value -> {
                    final Codec codec = value.codec();
                    if (!Codecs.isSupported(codec)) {
                        throw new ConfigException("decode: codec " + codec + " is not supported");
                    }
                    yield transform(single("decode", value.select()), value.name(),
                            inputs -> Transforms.decode(inputs, codec));
                }
                case final OutputNode.UpperCase value ->
                    transform(single("upper-case", value.select()), value.name(),
                            Transforms::upperCase);
                case final OutputNode.NormalizeSpace value -> transform(
                        single("normalize-space", value.select()), value.name(),
                                Transforms::normalizeSpace);
                case final OutputNode.Trim value ->
                    transform(single("trim", value.select()), value.name(), Transforms::trim);
                case final OutputNode.Substring value -> {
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
                case final OutputNode.Tokenize value -> new CompiledOp.Tokenize(
                        RefCompiler.compile(single("tokenize", value.select()).getFirst(), names),
                        value.delimiter(), names.intern(value.name()));
                case final OutputNode.Number value ->
                    transform(single("number", value.select()), value.name(),
                            Transforms::number);
                case final OutputNode.Add value ->
                    arithmetic("add", value.select(), value.name(), Arity.AT_LEAST, 1,
                            Transforms::add);
                case final OutputNode.Subtract value ->
                    arithmetic("subtract", value.select(), value.name(), Arity.EXACTLY, 2,
                            Transforms::subtract);
                case final OutputNode.Multiply value ->
                    arithmetic("multiply", value.select(), value.name(), Arity.AT_LEAST, 1,
                            Transforms::multiply);
                case final OutputNode.Divide value ->
                    arithmetic("divide", value.select(), value.name(), Arity.EXACTLY, 2,
                            Transforms::divide);
                case final OutputNode.Mod value ->
                    arithmetic("mod", value.select(), value.name(), Arity.EXACTLY, 2,
                            Transforms::mod);
                case final OutputNode.Round value ->
                    arithmetic("round", value.select(), value.name(), Arity.EXACTLY, 1,
                            Transforms::round);
                case final OutputNode.Floor value ->
                    arithmetic("floor", value.select(), value.name(), Arity.EXACTLY, 1,
                            Transforms::floor);
                case final OutputNode.Ceiling value ->
                    arithmetic("ceiling", value.select(), value.name(), Arity.EXACTLY, 1,
                            Transforms::ceiling);
                case final OutputNode.Abs value ->
                    arithmetic("abs", value.select(), value.name(), Arity.EXACTLY, 1,
                            Transforms::abs);
                case final OutputNode.StringLength value ->
                    transform(single("string-length", value.select()), value.name(),
                            Transforms::stringLength);
                case final OutputNode.SubstringBefore value ->
                    transform(single("substring-before", value.select()), value.name(),
                            inputs -> Transforms.substringBefore(inputs, value.marker()));
                case final OutputNode.SubstringAfter value ->
                    transform(single("substring-after", value.select()), value.name(),
                            inputs -> Transforms.substringAfter(inputs, value.marker()));
                case final OutputNode.StartsWith value ->
                    transform(single("starts-with", value.select()), value.name(),
                            inputs -> Transforms.startsWith(inputs, value.prefix()));
                case final OutputNode.EndsWith value ->
                    transform(single("ends-with", value.select()), value.name(),
                            inputs -> Transforms.endsWith(inputs, value.suffix()));
                case final OutputNode.Contains value ->
                    transform(single("contains", value.select()), value.name(),
                            inputs -> Transforms.contains(inputs, value.substring()));
                case final OutputNode.FormatNumber value -> formatNumber(value);
                case final OutputNode.ParseDate value -> {
                    final Dates.Parser parser = Dates.compileParser(
                            value.pattern(), value.timezone(), value.reference() != null,
                                    "parse-date");
                    yield new CompiledOp.ParseDate(
                            RefCompiler.compile(single("parse-date", value.select()).getFirst(), names),
                            value.reference() == null ? null : RefCompiler.compile(value.reference(), names),
                            parser,
                            names.intern(value.name()));
                }
                case final OutputNode.Append value -> new CompiledOp.Append(
                        RefCompiler.compile(value.target(), names), RefCompiler.compile(value.select(), names));
                case final OutputNode.Insert value -> new CompiledOp.Insert(
                        RefCompiler.compile(value.target(), names), RefCompiler.compile(value.position(), names),
                        RefCompiler.compile(value.select(), names));
                case final OutputNode.Put value -> new CompiledOp.Put(
                        RefCompiler.compile(value.target(), names),
                        value.key() == null ? null : RefCompiler.compile(value.key(), names),
                        RefCompiler.compile(value.select(), names),
                        declaredType(value.target()));
                case final OutputNode.Remove value -> new CompiledOp.Remove(
                        RefCompiler.compile(value.target(), names), RefCompiler.compile(value.key(), names));
                case final OutputNode.Clear value -> new CompiledOp.Clear(RefCompiler.compile(value.target(), names));
                case final OutputNode.ForEachGroup value -> new CompiledOp.ForEachGroup(
                        RefCompiler.compile(value.select(), names),
                        value.groupBy() == null ? null : RefCompiler.compile(value.groupBy(), names),
                        compile(value.body()));
                case final OutputNode.ForEach value -> new CompiledOp.ForEach(
                        RefCompiler.compile(value.select(), names), names.intern(value.as()),
                                names.intern(value.asKey()),
                        value.sort().stream()
                                .map(key ->
                                        new CompiledOp.SortKey(RefCompiler.compile(key.by(), names),
                                                key.order(), key.as()))
                                .toArray(CompiledOp.SortKey[]::new),
                        compile(value.body()));
                case final OutputNode.FormatDate value -> {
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
        names.instruction(enclosing);
        return ops.toArray(new CompiledOp[0]);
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
        return List.copyOf(keptRecords);
    }

    /// A `conditions`' `let`, compiled for the template whose body was compiled last (design 51 §6.4):
    /// functions that bind a name and do nothing else. An instruction that writes or changes
    /// anything is refused, as are a transform that writes for want of a name, a call to a format,
    /// whose events only an apply-templates dispatches or a for-each walks, and a call to an `IMPURE`
    /// function (M9, M21).
    ///
    /// @param let the `let`'s instructions
    /// @return them compiled
    CompiledOp[] let(final List<OutputNode> let) {
        for (final OutputNode node : let) {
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
    private String refusedInLet(final OutputNode node) {
        if (!(node instanceof final OutputNode.Transform transform)) {
            return "which is no function";
        }
        if (transform.name() == null) {
            return "which binds no name, and so writes";
        }
        if (transform instanceof final OutputNode.Call call) {
            if (!functions.registered(call.function())) {
                return formats.format(call.function()) != null
                        ? "a reader, whose events only an apply-templates dispatches or a for-each walks"
                        : null;
            }
            if (functions.resolve(call.function()).purity() == Purity.IMPURE) {
                return "calling '" + call.function() + "', which is impure";
            }
        }
        return null;
    }

    // An instruction as the configuration spells it: its kind's name in lower case, a hyphen
    // before each word after the first, as `value-of` and `apply-templates` are
    private static String spelling(final OutputNode node) {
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
    private CompiledOp call(final OutputNode.Call value) {
        // A name is a function's or a format's, never both (design 51 M20)
        if (!functions.registered(value.function())) {
            final RecordFormat format = formats.format(value.function());
            if (format != null) {
                return readerCall(value, format);
            }
        }
        final FunctionDefinition definition = functions.resolve(value.function());
        final List<String> given = new ArrayList<>();
        if (!value.options().isEmpty()) {
            given.add("options");
        }
        if (value.encoding() != null) {
            given.add("an encoding");
        }
        if (!given.isEmpty()) {
            throw new ConfigException("Template '" + template + "' gives function '" + value.function() + "' "
                                      + String.join(" and ", given)
                                      + ", which only a format's call takes");
        }
        final Signature signature = definition.signature();
        arity("Function", value, signature);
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

    /// A call to a format, a reader (design 51 M16, M20): its one argument, its options checked by the
    /// format, and its encoding against what the format reads. Its events are bound to a name, which
    /// the apply-templates that dispatches them selects; the reader is made there, for the
    /// dispatch's mode, at the route its templates pick, which the format checks then.
    private CompiledOp.CallReader readerCall(final OutputNode.Call value, final RecordFormat format) {
        arity("Format", value, FORMAT_SIGNATURE);
        if (value.name() == null) {
            throw new ConfigException("Template '" + template + "' calls " + format.name() + " and writes what it"
                                      + " returns: a reader's events are bound to a name, which an"
                                      + " apply-templates dispatches or a for-each walks");
        }
        final String refused = format.check(Route.ROOT, value.options());
        if (refused != null) {
            throw new ConfigException("Template '" + template + "' calls " + format.name() + ": " + refused);
        }
        final Encoding encoding = value.encoding() == null ? null : readerEncoding(value, format);
        if (encoding != null && isText(value.select().getFirst())) {
            throw new ConfigException("Template '" + template + "' calls " + format.name() + " with "
                                      + encoding.label() + " over text, which is characters already: an"
                                      + " encoding says what bytes are in, so give it over bytes, or leave"
                                      + " it out");
        }
        return new CompiledOp.CallReader(RefCompiler.compile(value.select().getFirst(), names), encoding,
                names.intern(value.name()), format, value.options());
    }

    // Whether what a reader's call reads is text however the run goes: a literal, text joined to
    // anything, or a record's field, which its reader decoded. Anything else may be bytes, and is
    // taken to be: at run time text and bytes are one kind of value, and the call's encoding says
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

    // The encoding a reader's call names: a text format's, which this build can decode; a binary
    // format reads its bytes as they are, and its text by its own specification (design 51 M24)
    private Encoding readerEncoding(final OutputNode.Call value, final RecordFormat format) {
        if (format.binary()) {
            throw new ConfigException("Template '" + template + "' calls " + format.name() + " with an encoding,"
                                      + " and " + format.name() + " is binary: it reads its bytes as they are,"
                                      + " its text as its specification says");
        }
        final Encoding encoding = Encoding.fromLabel(value.encoding());
        if (encoding == null || encoding == Encoding.AUTO) {
            throw new ConfigException("Template '" + template + "' calls " + format.name() + " with "
                                      + (encoding == null ? "an unknown encoding, " + value.encoding()
                                      : "auto, which names no encoding: leave it out to read the bytes in"
                                        + " their own"));
        }
        if (!encoding.isAvailable()) {
            throw new ConfigException("Template '" + template + "' calls " + format.name() + " with "
                                      + encoding.label() + ", and this build has no charset for it");
        }
        return encoding;
    }

    // A call's arguments against the signature: as many as it takes, and no more
    private static void arity(final String what, final OutputNode.Call value, final Signature signature) {
        final int written = value.select().size();
        if (written < signature.minArgs() || written > signature.maxArgs()) {
            throw new ConfigException(what + " '" + value.function() + "' takes "
                                      + (signature.minArgs() == signature.maxArgs()
                    ? "exactly " + signature.maxArgs()
                    : signature.minArgs() + " to " + signature.maxArgs())
                                      + (signature.maxArgs() == 1 ? " argument" : " arguments")
                                      + ", but the call has " + written);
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
    private CompiledOp.Transform formatNumber(final OutputNode.FormatNumber value) {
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
    private Map<String, CompiledOp[]> cases(final OutputNode.Switch value) {
        final Map<String, CompiledOp[]> cases = new HashMap<>();
        for (final OutputNode.SwitchCase branch : value.cases()) {
            cases.putIfAbsent(branch.value(), compile(branch.body()));
        }
        return Map.copyOf(cases);
    }

    /// A regex replace closes over its compiled pattern; a literal one over its text.
    private CompiledOp replace(final OutputNode.Replace value) {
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
            return counter.counter() == EngineVars.IMAGE && counter.matchIndex() == null;
        }
        return expression.parts().getFirst() instanceof final RefPart.Capture capture
               && capture.varId() == null
               && capture.matchIndex() == null;
    }

    // A call's or an apply's `with-param`, each the parameter it binds and its value, compiled
    private CompiledOp.Arg[] arguments(final List<OutputNode.Param> withParam) {
        if (withParam.isEmpty()) {
            return CompiledOp.NO_ARGS;
        }
        return withParam.stream()
                .map(param -> new CompiledOp.Arg(names.intern(param.name()),
                        RefCompiler.compile(param.value(), names),
                        names.isBytes(param.value())))
                .toArray(CompiledOp.Arg[]::new);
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
}
