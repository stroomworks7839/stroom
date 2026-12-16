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

package stroom.shapeshifter.engine.graph;

import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.OutputNode;
import stroom.shapeshifter.config.OutputNode.ApplyDirective;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.Dates;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.regex.BytePattern;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/// One instruction of a compiled body.
///
/// The authored [OutputNode] says what to do; this is the same instruction with every
/// decision that does not depend on a match already taken (D35). Literal text is bytes. A
/// reference is a [CompiledRef] that knows its strategy. A regex replace holds its
/// [BytePattern] instead of the text to look one up by. An apply knows whether its select
/// is the parent's whole content. The transform instructions collapse to one instruction
/// holding its function, parameters already bound.
///
/// Conditions are compiled too, since design 30: a `matches` test holds the pattern
/// it runs rather than the text to look one up by. Their references are not — that is E39,
/// deferred on design 29 phase 4's measurement.
///
/// **A body is a `CompiledOp[]`, and nothing may write to one.** The arrays replaced
/// `List<CompiledOp>` because the interpreter walked them per instruction through an
/// interface the JIT could not bind: `List::get`, `size` and `iterator` failed
/// to inline at hundreds of sites, the receiver profile being polluted across every `List`
/// implementation in the engine. An array load has no call in it, and design 33 §10 is the
/// measurement — it is the whole of what that design delivered.
///
/// **What it costs.** The compiler used to hand over `List.copyOf(ops)`, which was
/// immutable: a write threw. An array cannot be immutable in Java, so the guarantee is now a rule
/// rather than a type. It matters because a compiled project outlives the runs that use it and is
/// shared between them (D35) — a run that wrote into a body would be editing every later run's
/// program. Nothing writes to one, and the accessors that hand the array out are the whole surface
/// to check.
public sealed interface CompiledOp {


    /// Shared empty, for an apply whose mode no template answers.
    CompiledTemplate[] EMPTY_CANDIDATES = new CompiledTemplate[0];

    /// Shared empty, for a call whose target declares no parameters.
    CallTemplate.Param[] EMPTY_PARAMS = new CallTemplate.Param[0];

    /// No arguments: an apply or a call that passes none.
    Arg[] NO_ARGS = new Arg[0];

    /// Write a literal: a UTF-8-tagged value; the sink's encoding decides its bytes (design 25).
    record Text(TypedValue value) implements CompiledOp {

    }

    /// Write the value of a reference.
    record ValueOf(CompiledRef ref) implements CompiledOp {

    }

    /// Write the record as it stood, or its children of one name (design 52 §10.2).
    ///
    /// @param label the label whose children are copied, an attribute's with `@`; null for the
    ///              record itself
    record Copy(String label) implements CompiledOp {

    }

    /// Run a body if a condition holds.
    record If(CompiledCondition test, CompiledOp[] then) implements CompiledOp {

    }

    /// Run the first branch whose condition holds.
    record Choose(When[] when, CompiledOp[] otherwise) implements CompiledOp {

    }

    /// One branch of a [Choose].
    record When(CompiledCondition test, CompiledOp[] body) {

    }

    /// Run the branch whose value matches.
    ///
    /// @param cases      the branch each case value takes, first declaration winning where a
    ///                   value is written twice — the order the authored scan had
    /// @param defaultBody what runs when no case matches, which a select resolving to nothing
    ///                   also reaches
    record Switch(CompiledRef select,
                  Map<String, CompiledOp[]> cases,
                  CompiledOp[] defaultBody) implements CompiledOp {

    }

    final class Apply implements CompiledOp {

        private final ApplyDirective directive;
        private final CompiledRef select;
        private final boolean wholeParentContent;
        private final boolean locatable;
        private final Dispatch dispatch;
        private final String template;
        private final Arg[] args;
        private CompiledTemplate[] candidates = EMPTY_CANDIDATES;
        private Encoding handedIn;
        private CompiledTemplate[][] byReading;
        private Encoding[] targets;
        private boolean hands;
        private RecordLevel records;

        /// Match templates against some content.
        ///
        /// @param directive          the authored directive — mode, limits, gates
        /// @param select             the content reference, compiled
        /// @param wholeParentContent whether the select means "the content this template is working
        ///                           on", which is passed straight through rather than re-resolved
        /// @param locatable          whether the dispatched content is still part of the input, and
        ///                           can therefore be pointed at
        /// @param dispatch           how the dispatched level runs — the directive's word, the
        ///                           source default, or the version default, resolved once (D36)
        /// @param template           the name of the template whose body holds the apply, which a
        ///                           chain that reaches the depth limit is said by (design 50 S19)
        /// @param args               its `with-param`, each bound on entry to whichever template
        ///                           matches, where that template declares the parameter (design 52 F1)
        public Apply(final ApplyDirective directive,
              final CompiledRef select,
              final boolean wholeParentContent,
              final boolean locatable,
              final Dispatch dispatch,
              final String template,
              final Arg[] args) {
            this.directive = directive;
            this.select = select;
            this.wholeParentContent = wholeParentContent;
            this.locatable = locatable;
            this.dispatch = dispatch;
            this.template = template;
            this.args = args;
        }

        /// Bind the templates this apply dispatches to, once the whole project has compiled.
        ///
        /// A body compiles before every template exists, so the mode cannot be resolved where
        /// the op is built — which is why design 29 phase 1 left this to phase 3. The ops are
        /// collected as they are made and linked when the list is complete, rather than found
        /// again by walking the compiled bodies, so no nesting can hide one.
        ///
        /// @param candidates the templates answering the mode, in authored order
        /// @param handedIn   the encoding text handed to them is converted to, or null for none
        /// @param byReading  where a candidate is compiled for more than one reading, the
        ///                   candidates for each, by the reading's ordinal; otherwise null
        /// @param targets    by the same ordinal, the encoding text handed to those candidates is
        ///                   converted to, or null for none
        public void link(final CompiledTemplate[] candidates,
                         final Encoding handedIn,
                         final CompiledTemplate[][] byReading,
                         final Encoding[] targets) {
            this.candidates = candidates;
            this.handedIn = handedIn;
            this.byReading = byReading;
            this.targets = targets;
            this.hands = handedIn != null || byReading != null;
        }

        /// Whether handing content to the candidates takes more than handing its bytes: it is
        /// converted, or its candidates chosen by its reading (design 50's encoding review, step
        /// C). A field read, so a project that needs neither pays one test per dispatch.
        ///
        /// @return true where [#handedIn] or [#byReading] has something to say
        public boolean hands() {
            return hands;
        }

        /// The candidates for text in each reading, where a candidate is compiled for more than
        /// one: the reading's own variants, chosen by the encoding the value handed carries.
        ///
        /// @return the candidates by the reading's ordinal, null where none is compiled for it; or
        ///         null where every candidate is compiled for one reading
        public CompiledTemplate[][] byReading() {
            return byReading;
        }

        /// The encoding text handed to the candidates for a reading is converted to.
        ///
        /// @param reading the reading's ordinal
        /// @return the encoding, or null where nothing is converted
        public Encoding target(final int reading) {
            return targets[reading];
        }

        /// The encoding the candidates all read, which text handed to them in another is converted
        /// to (design 50's encoding review, step C).
        ///
        /// @return the encoding, or null where nothing is converted: the candidates read raw,
        ///         which is bytes and no text, or no one encoding, or no template in the project
        ///         reads text other than UTF-8
        public Encoding handedIn() {
            return handedIn;
        }

        /// The authored directive — mode, limits, gates.
        public ApplyDirective directive() {
            return directive;
        }

        /// The content reference, compiled.
        public CompiledRef select() {
            return select;
        }

        /// Whether the select means "the content this template is working on", which is passed
        /// straight through rather than re-resolved.
        public boolean wholeParentContent() {
            return wholeParentContent;
        }

        /// Whether the dispatched content is still part of the input, and can be pointed at.
        public boolean locatable() {
            return locatable;
        }

        /// How the dispatched level runs — the directive's word, or a default, resolved once (D36).
        public Dispatch dispatch() {
            return dispatch;
        }

        /// The name of the template whose body holds the apply.
        ///
        /// @return the template's name
        public String template() {
            return template;
        }

        /// The apply's arguments, in the order written. The compiler's array, never written.
        ///
        /// @return the arguments, [#NO_ARGS] where it passes none
        public Arg[] args() {
            return args;
        }

        /// The templates answering this apply's mode, in authored order.
        public CompiledTemplate[] candidates() {
            return candidates;
        }

        /// Bind the mode of records this apply enters, once its candidates are linked: the union
        /// of their fields, and the reader where the apply reads a format (design 50 §15).
        ///
        /// @param records the mode as a reading enters it
        public void linkRecords(final RecordLevel records) {
            this.records = records;
        }

        /// The mode of records this apply enters, where it enters one.
        ///
        /// @return the mode as a reading enters it; null for an apply into bytes
        public RecordLevel records() {
            return records;
        }

    }

    /// An apply-templates into a mode of records (design 42 §3), or one that dispatches a reader's
    /// events (design 51 M16). With no reader, its select is a value, and the level is handed the
    /// value rather than bytes, a list's elements or the one map; with one, the bytes its call
    /// read, held or a stream, are read and the level offered each record. An instruction of its
    /// own, so the byte apply gains no test.
    ///
    /// @param apply the apply as compiled and linked: its directive, select and candidates
    record ApplyRecords(Apply apply) implements CompiledOp {

    }

    /// Emit a message into the run's stream; `FATAL` aborts the run (D36).
    record EmitError(Severity severity, CompiledRef message) implements CompiledOp {

    }

    /// Invoke a template by name. The target is a field read at run time, not a search.
    final class CallTemplate implements CompiledOp {

        private final String name;
        private final Arg[] args;
        private CompiledTemplate target;
        private Param[] params = EMPTY_PARAMS;

        public CallTemplate(final String name, final Arg[] args) {
            this.name = name;
            this.args = args;
        }

        /// Bind the template this calls and work out what its parameters do here.
        ///
        /// Which parameters this call site leaves unsupplied is fixed: the target's
        /// declarations and the call's arguments are both written down. So the search through the
        /// arguments per declared parameter, and the encoding of each default, happen once — see
        /// [Param].
        ///
        /// @param target the template named, or null when the name resolves to none, which is
        ///               not an error here: the call does nothing at run time
        public void link(final CompiledTemplate target, final Param[] params) {
            this.target = target;
            this.params = params;
        }

        /// The name called, kept for diagnostics.
        public String name() {
            return name;
        }

        /// The arguments this call supplies.
        public Arg[] args() {
            return args;
        }

        /// The template called, or null when the name names none.
        public CompiledTemplate target() {
            return target;
        }

        /// The target's parameters as this call site sees them.
        public Param[] params() {
            return params;
        }
    }

    /// A called template's parameter, at one call site.
    ///
    /// @param name         the parameter, which the call always shadows
    /// @param defaultValue the value to bind, encoded once — or null when this call supplies the
    ///                     parameter itself, or the declaration has no default
    record Param(VarName name, TypedValue defaultValue) {

    }

    /// One argument of a [CallTemplate] or an [Apply].
    ///
    /// @param name  the parameter it binds
    /// @param value what it binds it to
    /// @param bytes whether the value is bytes, handed on as they are, held or over a source
    ///              (design 51 M5); a reader's events are handed on as they are too (step 3c), and
    ///              anything else as text
    record Arg(VarName name, CompiledRef value, boolean bytes) {

    }

    /// Bind a variable to what a nested body writes.
    record Variable(VarName name, CompiledOp[] body) implements CompiledOp {

    }

    /// Design 20's structural instructions, bracketing their bodies with the sink's calls.
    record Element(String name, String namespace, boolean omitIfEmpty, CompiledOp[] body)
            implements CompiledOp {

    }

    /// An attribute on the enclosing element, its value the body's text; omitted if empty when asked.
    record Attribute(String name, boolean omitIfEmpty, CompiledOp[] body) implements CompiledOp {

    }

    /// A namespace declaration on the enclosing element; a null prefix declares the default.
    record Namespace(String prefix, String uri) implements CompiledOp {

    }

    /// A call to a format, a reader (design 51 M16): its events, unread, bound to a name. The
    /// apply-templates that dispatches them reads them with the reader made for its mode, when the
    /// project compiled where the compile followed them there, or as it runs from this call's
    /// format and options where they were handed on (step 3c), at the route the mode's templates
    /// pick (design 51 step 4b).
    ///
    /// @param bytes    what the reader reads
    /// @param encoding the encoding the call says the bytes are in, or null for their own (M24)
    /// @param name     the name the events are bound to
    /// @param format   the format called
    /// @param options  the format's options, by name
    record CallReader(CompiledRef bytes,
                      Encoding encoding,
                      VarName name,
                      RecordFormat format,
                      Map<String, String> options) implements CompiledOp, TypedValue.Events.Reading {

        @Override
        public String formatName() {
            return format.name();
        }
    }

    /// A call to a registered function (design 26): `select.get(i)` is the reference at
    /// position `i`, or null where `sequences.get(i)` names the list whose entries
    /// that position receives.
    ///
    /// @param slot  where the run's bindings hold this function, so the call reads an array rather
    ///              than hashing its name
    /// @param bytes whether the function returns bytes, which its result is made, settled as the
    ///              call compiles (design 51 M5)
    record CallFunction(FunctionDefinition definition,
                        int slot,
                        CompiledRef[] select,
                        VarName[] sequences,
                        VarName name,
                        boolean bytes) implements CompiledOp {

    }

    /// Run a transform function over resolved inputs — every `translate`, `replace`,
    /// `substring` and the rest, as one instruction with its parameters already closed
    /// over. What kind it was matters at authoring time; at run time there is only "resolve the
    /// selects, apply the function, write or bind the result".
    ///
    /// @param numericKind the instruction's name when it is arithmetic — the hook for the
    ///                    `strict_values` diagnostic (design/17 §10) — or null
    record Transform(CompiledRef[] select,
                     VarName name,
                     Function<List<TypedValue>, TypedValue> function,
                     String numericKind) implements CompiledOp {

    }

    /// Parse text into an instant (design/17 §9). Its own instruction rather than a
    /// [Transform], because the reference date resolves against the match at run time —
    /// threading it through the select list would let an absent input shift positions, and a
    /// reference read as an input is a wrong date that looks right.
    ///
    /// @param reference the reference date's ref, or null; required at compile time when the
    ///                  pattern has no year
    record ParseDate(CompiledRef select,
                     CompiledRef reference,
                     Dates.Parser parser,
                     VarName name) implements CompiledOp {

    }

    /// Replace by regex (design 29 phase 3).
    ///
    /// Its own instruction rather than a [Transform], for [ParseDate]'s reason: it
    /// holds a compiled thing — a [Replacer], which is a matcher and a replacement already
    /// parsed into literals and group indices — and a `Transform` would carry it inside a
    /// closure where nothing can see it. An instruction that holds compiled state should say so.
    record Replace(CompiledRef[] select, VarName name, Replacer replacer) implements CompiledOp {

    }

    /// Add a value to a list, reached by reference (design 35 §5).
    record Append(CompiledRef target, CompiledRef select) implements CompiledOp {

    }

    /// Insert a value before a 1-based position of a list.
    record Insert(CompiledRef target, CompiledRef position, CompiledRef select) implements CompiledOp {

    }

    /// Put a value at a position of a list, under a key of a map, into a set, or into a scalar
    /// — which is the declared type's to say, settled here when the target is a declared name.
    ///
    /// @param key      the position or key, or null for a set or a scalar
    /// @param declared the target's declared type when it is a bare name, or null when the
    ///                 target is reached through an accessor and the type is a run-time fact
    record Put(CompiledRef target, CompiledRef key, CompiledRef select, Declaration.Type declared)
            implements CompiledOp {

    }

    /// Remove by position, key or member.
    record Remove(CompiledRef target, CompiledRef key) implements CompiledOp {

    }

    /// Empty a collection.
    record Clear(CompiledRef target) implements CompiledOp {

    }

    /// Walk a collection, running a body per entry (design/16 §4, design 35 §5).
    record ForEach(CompiledRef select,
                   VarName as,
                   VarName asKey,
                   SortKey[] sort,
                   CompiledOp[] body) implements CompiledOp {

    }

    /// Group a list's entries, running a body per group (design/16 §6).
    record ForEachGroup(CompiledRef select,
                        CompiledRef groupBy,
                        CompiledOp[] body) implements CompiledOp {

    }

    /// One compiled ordering key: the reference resolved once, the cast decided once.
    record SortKey(CompiledRef by, OutputNode.Order order, Cast as) {

    }

    /// Split a value. Its own instruction rather than a [Transform] because binding a
    /// name now means binding **N** values, which a transform's single result cannot do —
    /// design/17 §16.4's ruling.
    record Tokenize(CompiledRef select, String delimiter, VarName name) implements CompiledOp {

    }
}
