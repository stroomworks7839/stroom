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

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Routes;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledOp;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.KeptRecord;
import stroom.shapeshifter.engine.graph.RecordLevel;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// The planner of record levels: for each apply into a mode of records, once the linker has given
/// it its candidates, the level it enters (design 50 §15) — the routes its templates pick, what each
/// pick reads, and the reader that hands the records — and the formats' refusals of what it asks.
/// It also says which templates' records are kept as they stood, and why (design 52 §10.2, §10.3).
///
/// One instance per link.
final class RecordLevels {

    /// The formats a reader's call may name (design 50 S7).
    private final FormatRegistry formats;

    /// The templates whose records keep their children's order (design 52 G3).
    private final Set<Template> ordering;

    /// The record templates whose records are kept as they stood, and why, as the levels are made.
    private final Set<KeptRecord> kept = new LinkedHashSet<>();

    /// @param formats  the formats registered with this compile
    /// @param ordering the templates whose records keep their children's order
    RecordLevels(final FormatRegistry formats, final Set<Template> ordering) {
        this.formats = formats;
        this.ordering = ordering;
    }

    /// A mode of records as an apply enters it: its paths' routes, each a pick (design 51 step 4b2),
    /// and at each the union of the fields its paths read, in the order they are first read,
    /// template by template, and the paths read of each (design 51 M15); each template's groups as
    /// indexes into its pick's union; and, where the apply dispatches a reader's events, the reader,
    /// told the picks, each asked for its records whole where a path at it reads group 0 (design 52
    /// F3), and for an image where one reads `image()` (design 50 §4.3).
    ///
    /// @param apply       the apply, linked to its candidates
    /// @param read        what it reads, or null where it is handed values
    /// @param projections what each candidate reads of its fields
    /// @return the level
    /// @throws ConfigException where the format refuses what the mode asks of it
    RecordLevel level(final CompiledOp.Apply apply,
                      final Reads.Read read,
                      final Projections projections) {
        final RecordFormat format = read == null ? null : formats.format(read.format());
        final boolean passes = apply.directive().copiesThrough();
        final CompiledTemplate[] candidates = apply.candidates();
        // Each route the mode's paths pick, in the order they are first picked, and what is asked of
        // it
        final Map<Route, PickPlan> routes = new LinkedHashMap<>();
        final List<PickPlan> plans = new ArrayList<>();
        final int[] at = new int[candidates.length];
        String readsAlone = null;
        int readers = 0;
        for (int i = 0; i < candidates.length; i++) {
            at[i] = Routes.NONE;
            if (!(candidates[i].match() instanceof final CompiledMatch.Path record)) {
                continue;
            }
            PickPlan plan = routes.get(record.route());
            if (plan == null) {
                // The template that first picks a route names it in a format's refusal
                plan = new PickPlan(record.route(), candidates[i].template().name(), plans.size());
                routes.put(record.route(), plan);
                plans.add(plan);
            }
            at[i] = plan.index;
            final String[] groupNames = record.groupNames();
            for (int group = 1; group < groupNames.length; group++) {
                plan.union.putIfAbsent(groupNames[group], plan.union.size() + 1);
            }
            final Projection fields = projections.fields(candidates[i]);
            for (final String field : fields.names()) {
                final Projection member = fields.member(field);
                if (member != null) {
                    plan.built.merge(field, member, Projection::union);
                }
            }
            plan.image |= record.image();
            plan.order |= ordering.contains(candidates[i].template());
            plan.record |= record.record();
            // Copying through, a record a template may leave untaken is written as it stood (design 52 §10.3)
            plan.copy |= keeps(candidates[i], passes);
            final String keeper = candidates[i].template().name();
            final String keeperId = candidates[i].template().id();
            if (record.copy()) {
                kept.add(new KeptRecord(keeper, KeptRecord.COPIES, keeperId));
            } else if (passes && mayLeave(candidates[i])) {
                kept.add(new KeptRecord(keeper, KeptRecord.passes(apply.template()), keeperId));
            }
            if (plan.copy && plan.keeper == null) {
                plan.keeper = keeper;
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
            if (at[i] != Routes.NONE && plans.get(at[i]).copy && !keeps(candidates[i], passes)) {
                kept.add(new KeptRecord(candidates[i].template().name(),
                        KeptRecord.shares(plans.get(at[i]).keeper), candidates[i].template().id()));
            }
        }
        if (plans.isEmpty()) {
            // A mode of named templates alone reads at the value it is handed, and offers its
            // records to none. Copying through, its reader is told no pick, and passes the whole of
            // what it reads
            plans.add(new PickPlan(Route.ROOT, null, 0));
        }
        int widest = 1;
        for (final PickPlan plan : plans) {
            widest = Math.max(widest, plan.union.size() + 1);
        }
        final int[][] indexes = new int[candidates.length][];
        for (int i = 0; i < candidates.length; i++) {
            if (candidates[i].match() instanceof final CompiledMatch.Path record) {
                indexes[i] = indexes(record.groupNames(), plans.get(at[i]).union, widest);
            }
        }
        final List<Route> picked = new ArrayList<>(plans.size());
        final List<String> picks = new ArrayList<>(plans.size());
        for (final PickPlan plan : plans) {
            picked.add(plan.route);
            picks.add(plan.name);
        }
        final List<Pick> made = new ArrayList<>();
        final TypedValue[][] keys = new TypedValue[plans.size()][];
        for (int pick = 0; pick < plans.size(); pick++) {
            final PickPlan plan = plans.get(pick);
            final List<String> fields = new ArrayList<>(plan.union.keySet());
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
                final String routeRefused = format.check(plan.route, read.options());
                if (routeRefused != null) {
                    throw new ConfigException("Template '" + apply.template() + "' dispatches '" + read.events()
                                              + "', read as " + read.format() + ", to template '" + plan.name
                                              + "': " + routeRefused);
                }
            }
            // A dispatch that copies through keeps every record, to write one no template takes
            made.add(new Pick(plan.route, Projection.record(fields, plan.built), plan.record,
                    plan.image, false, plan.copy, plan.order));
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

    /// The record templates whose records are kept as they stood, and why (design 52 §10.2, §10.3).
    ///
    /// @return the templates, each with each reason once, in the order the levels met them
    List<KeptRecord> kept() {
        return List.copyOf(kept);
    }

    // Whether a template keeps its records for a reason of its own: it copies them, or a dispatch
    // copying through may leave one
    private static boolean keeps(final CompiledTemplate template, final boolean passes) {
        return template.match() instanceof final CompiledMatch.Path record && record.copy()
               || passes && mayLeave(template);
    }

    // Whether a template may leave a record at its path untaken: its conditions may fail, its limit
    // be reached, or it take only the parent's matches it counts (design 51 M10)
    private static boolean mayLeave(final CompiledTemplate template) {
        return template.conditions() != null || template.maxMatch() >= 0 || template.parentOnly() != null;
    }

    // A template's groups as union groups: RecordLevel.SAME where they are the union's fields in
    // order and as many as the reading's array holds, as a mode of one template's are, so that it
    // copies nothing
    private static int[] indexes(final String[] groupNames, final Map<String, Integer> union, final int widest) {
        final int[] indexes = new int[groupNames.length];
        boolean same = groupNames.length == widest;
        for (int group = 1; group < groupNames.length; group++) {
            indexes[group] = union.get(groupNames[group]);
            same &= indexes[group] == group;
        }
        return same ? RecordLevel.SAME : indexes;
    }

    /// What one pick of a level is asked for, gathered template by template: the fields its paths
    /// read and the paths read of each, and whether any template at it asks for an image, for its
    /// children's order, for its records whole, or keeps its records as they stood.
    private static final class PickPlan {

        private final Route route;
        // The template that first picks the route, which a format's refusal names; null for the
        // pick a mode of named templates alone reads at
        private final String name;
        private final int index;
        private final Map<String, Integer> union = new LinkedHashMap<>();
        private final Map<String, Projection> built = new LinkedHashMap<>();
        private boolean image;
        private boolean order;
        private boolean record;
        private boolean copy;
        // The template that first keeps the pick's records, which a template sharing it is told of
        private String keeper;

        private PickPlan(final Route route, final String name, final int index) {
            this.route = route;
            this.name = name;
            this.index = index;
        }
    }
}
