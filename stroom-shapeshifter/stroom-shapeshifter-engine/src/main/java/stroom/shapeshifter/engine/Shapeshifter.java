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

package stroom.shapeshifter.engine;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.engine.compile.Compiler;
import stroom.shapeshifter.engine.exec.Run;
import stroom.shapeshifter.engine.exec.SpillPlace;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.StreamSource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;

/// Running a configuration over an input.
///
/// The way in. A configuration is compiled once — which is where its own errors surface — and
/// then run as many times as there are inputs.
public final class Shapeshifter {

    /// What a run the caller gives no services to may reach: nothing but where to spill, the JDK's
    /// temporary directory and a bound of 10 GiB (design 50 Q-S3), as an engine run outside Stroom
    /// is given its own; [Run] has none.
    private static final Services OWN = type -> type == SpillPlace.class ? SpillPlace.temporary() : null;

    private Shapeshifter() {
    }

    /// What a run outside Stroom is given where its caller gives it nothing: nowhere to reach but
    /// where to spill, the JDK's temporary directory and a bound of 10 GiB (design 50 Q-S3). The
    /// entry points here that take no services give it; a caller of one that does, and has none of
    /// its own, can give it too.
    ///
    /// @return the services
    public static Services ownServices() {
        return OWN;
    }

    /// Compile a configuration, so it can be run more than once without recompiling.
    ///
    /// @throws ConfigException if it cannot be compiled
    public static CompiledProject compile(final Project project) {
        return Compiler.compile(project);
    }

    /// Compile a configuration against the functions it may call (design 26): an unknown name or
    /// a wrong arity is a [ConfigException], by name.
    public static CompiledProject compile(final Project project, final FunctionRegistry registry) {
        return Compiler.compile(project, registry);
    }

    /// Compile a configuration **for a reading** (design 32): the encoding is settled against
    /// the input before anything compiles, because a compiled model carries its reading in every
    /// pattern, delimiter and step. `auto` is refused — it is an instruction, and this takes
    /// an answer.
    public static CompiledProject compile(final Project project,
                                          final FunctionRegistry registry,
                                          final Encoding source) {
        return Compiler.compile(project, registry, source);
    }

    /// Compile a configuration against the functions it may call and the formats its reads may
    /// name (design 42 §4, design 50 §15): a format with no reader registered is a
    /// [ConfigException], by name.
    ///
    /// @param project   the configuration
    /// @param functions the functions it may call
    /// @param formats   the formats its reads may name
    /// @return the graph
    public static CompiledProject compile(final Project project,
                                          final FunctionRegistry functions,
                                          final FormatRegistry formats) {
        return Compiler.compile(project, functions, formats);
    }

    /// Compile a configuration for a reading, against the functions it may call and the formats
    /// its reads may name: [#compile(Project, FunctionRegistry, Encoding)] with readers.
    ///
    /// @param project   the configuration
    /// @param functions the functions it may call
    /// @param formats   the formats its reads may name
    /// @param source    the reading the input is in; never `auto`
    /// @return the graph
    public static CompiledProject compile(final Project project,
                                          final FunctionRegistry functions,
                                          final FormatRegistry formats,
                                          final Encoding source) {
        return Compiler.compile(project, functions, formats, source);
    }

    /// Whether a configuration writes text rather than XML events (design 24), asked without
    /// compiling it: for whoever has to know before there is any input to compile it for.
    ///
    /// @param project The configuration.
    /// @return Whether some template writes text or a value, and none writes an element, an
    ///         attribute or a namespace. A configuration that writes nothing writes no text.
    public static boolean writesText(final Project project) {
        return Compiler.writesText(project);
    }

    /// Run a configuration over a stream in a mode, with the services its functions may reach
    /// (design 26 §3–4). [RunMode#PREVIEW] does not call impure functions. Memory stays
    /// bounded by the configuration's buffer size, as for the three-argument form.
    ///
    /// @return everything the engine had to say, in the order it said it
    public static List<Message> run(final CompiledProject compiled,
                                    final InputStream input,
                                    final OutputSink sink,
                                    final Instrument instrument,
                                    final RunMode mode,
                                    final Services services) {
        return Run.stream(compiled, input, sink, instrument, mode, services);
    }

    /// Run a configuration over a source in a mode, with the services its functions may reach, as
    /// over a stream: where the source seeks, a document that seeks in its input reads it where it
    /// lies, and nothing is copied to a file for it (design 50 phase 5).
    ///
    /// @param compiled   the configuration, compiled
    /// @param input      the input's bytes as stored: the run closes every reader it opens on the
    ///                   source, and whatever backs the source stays its caller's
    /// @param sink       where the output is written
    /// @param instrument what watches the run, or [Instrument#NONE]
    /// @param mode       normal, or a preview, which does not call impure functions (design 26 §4)
    /// @param services   what the functions bound to this run may reach, and where it may spill
    /// @return everything the engine had to say, in the order it said it
    public static List<Message> run(final CompiledProject compiled,
                                    final StreamSource input,
                                    final OutputSink sink,
                                    final Instrument instrument,
                                    final RunMode mode,
                                    final Services services) {
        return Run.stream(compiled, input, sink, instrument, mode, services);
    }

    /// Run a compiled configuration over a stream.
    ///
    /// Memory stays bounded by the configuration's buffer size: the input is read through a
    /// sliding window of that capacity, so a single match must fit within it — but whether a
    /// record parses never depends on where a read happened to end (E13).
    ///
    /// @return everything the engine had to say, in the order it said it
    public static List<Message> run(final CompiledProject compiled,
                                    final InputStream input,
                                    final OutputSink sink) {
        return run(compiled, input, sink, Instrument.NONE);
    }

    /// Run a compiled configuration, watching what it does.
    ///
    /// The instrument is told which template matched which bytes, what each capture held, and
    /// which part of the output came from where — enough for an editor to show a configuration
    /// working, and enough to find the template that is being tried everywhere and matching
    /// nowhere.
    ///
    /// @return everything the engine had to say, in the order it said it
    public static List<Message> run(final CompiledProject compiled,
                                    final InputStream input,
                                    final OutputSink sink,
                                    final Instrument instrument) {
        return run(compiled, input, sink, instrument, RunMode.NORMAL, OWN);
    }

    /// Run a compiled configuration over an input held whole.
    ///
    /// Some matches need the whole input addressable rather than a window onto it — an absolute
    /// seek has no meaning otherwise — and a single buffer also removes the question of whether a
    /// record was cut in half by one.
    ///
    /// @return everything the engine had to say, in the order it said it
    public static List<Message> runWhole(final CompiledProject compiled,
                                         final byte[] input,
                                         final OutputSink sink) {
        return runWhole(compiled, input, sink, Instrument.NONE);
    }

    /// Run a compiled configuration over an input held whole, watching what it does.
    ///
    /// @return everything the engine had to say, in the order it said it
    public static List<Message> runWhole(final CompiledProject compiled,
                                         final byte[] input,
                                         final OutputSink sink,
                                         final Instrument instrument) {
        return runWhole(compiled, input, sink, instrument, RunMode.NORMAL, OWN);
    }

    /// Run a compiled configuration over an input held whole, in a mode, with the services its
    /// functions may reach (design 26 §3–4) — the whole-buffer form of the six-argument `run`.
    /// [RunMode#PREVIEW] does not call impure functions.
    ///
    /// @return everything the engine had to say, in the order it said it
    public static List<Message> runWhole(final CompiledProject compiled,
                                         final byte[] input,
                                         final OutputSink sink,
                                         final Instrument instrument,
                                         final RunMode mode,
                                         final Services services) {
        return Run.whole(compiled, new ByteArrayInputStream(input), sink, instrument, mode, services);
    }
}
