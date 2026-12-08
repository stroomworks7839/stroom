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

import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.engine.Message;
import stroom.shapeshifter.engine.function.FunctionDefinition;
import stroom.shapeshifter.engine.text.Encoding;

import java.util.List;
import java.util.Optional;

/// A configuration ready to run — the executable graph, and the second of the only two layers
/// there are (D35).
///
/// Its nodes own their state, so the graph executes **one run at a time** and is reused
/// sequentially — a `ByteMatcher`'s contract, one level up. Concurrency is one compiled
/// graph per instance, which compilation prices at milliseconds.
///
/// The graph also owns its **dispatch indexes**: which templates answer to a mode, and
/// which template a name means, are compile-time facts computed once at construction. Dispatch
/// reads a field; nothing filters the template list per call.
public final class CompiledProject {

    private final Project project;
    private final CompiledTemplate[] templates;
    private final Encoding encoding;

    /// The source encoding a whole-source transcode decodes from, or null for none.
    private final Encoding transcodeFrom;
    /// The registered functions the configuration calls, each once — what a run binds.
    private final List<FunctionDefinition> functions;
    private final List<Message> warnings;
    /// Whether any body carries an element, attribute or namespace instruction (design 22 phase 2).
    private final boolean structured;

    /// How a run begins and ends, settled here rather than per run (design 29 §3.5).
    private final RootPlan rootPlan;

    /// Every variable name the configuration uses, each with its slot (design 30 phase 5).
    ///
    /// This one **is** read while a record runs, and deliberately: a key-value capture
    /// takes its name from the data, so that site has a string and needs a slot. Every other
    /// name resolved when the configuration compiled. It is here because a run needs to know
    /// how many slots to allocate before it starts.
    private final Names names;

    /// Build the graph.
    ///
    /// @param project   the authored configuration
    /// @param templates its templates, compiled, in their authored order
    /// @param encoding  the encoding its input is matched in: the declared one, or UTF-8 when a
    ///                  transcode-family source is decoded first; a byte-order mark on the input
    ///                  may still override it
    /// @param transcodeFrom the source encoding a transcode-family input is decoded from, or
    ///                  null when the input is matched as it arrives
    /// @param warnings  anything worth saying that did not stop compilation
    /// @param functions the definitions the configuration calls, bound once per run
    /// @param structured whether any template writes structure, decided by the structure check
    public CompiledProject(final Project project,
                           final CompiledTemplate[] templates,
                           final Encoding encoding,
                           final Encoding transcodeFrom,
                           final List<Message> warnings,
                           final List<FunctionDefinition> functions,
                           final boolean structured,
                           final Names names,
                           final RootPlan rootPlan) {
        this.names = names;
        this.transcodeFrom = transcodeFrom;
        this.functions = List.copyOf(functions);
        this.project = project;
        this.templates = templates;
        this.encoding = encoding;
        this.warnings = List.copyOf(warnings);
        this.structured = structured;
        this.rootPlan = rootPlan;
    }

    /// Whether the configuration writes structure. A structured configuration can be run straight
    /// into an event sink; a text one must be serialised and parsed (design 20 §7, design 22
    /// phase 2).
    public boolean structured() {
        return structured;
    }

    /// How a run begins and ends: the prologue, the loop's roots and dispatch, the tails.
    public RootPlan rootPlan() {
        return rootPlan;
    }

    /// Every variable name the configuration uses, each with its slot.
    public Names names() {
        return names;
    }

    /// The authored configuration.
    public Project project() {
        return project;
    }

    /// The templates, compiled, in authored order.
    public CompiledTemplate[] templates() {
        return templates;
    }

    /// The registered functions the configuration calls (design 26 §3), each once.
    public List<FunctionDefinition> functions() {
        return functions;
    }

    /// The encoding the input stream is transcoded from before matching, or null.
    public Encoding transcodeFrom() {
        return transcodeFrom;
    }

    /// The encoding the input is matched in: the declared one, or UTF-8 when the source is transcoded first.
    public Encoding encoding() {
        return encoding;
    }

    /// Whether the project reads a binary format's records anywhere, such as Parquet's (design 50
    /// §15, Q-S5): then the input is its bytes as stored, which no encoding describes and no
    /// decoding may touch, whether the document reads them itself or a template below it reads
    /// what it is handed.
    ///
    /// @return true when any template, at any depth, reads a binary format
    public boolean readsBytes() {
        return rootPlan.readsBinary();
    }

    /// Whether the document reads the input itself as a binary format, a stream root whose own read
    /// names one (design 50 5b's review): its input is read where it lies, and a source that seeks
    /// is worth handing it. A project whose binary reads are all below its root reads its input
    /// through the window, in order, as text is read.
    ///
    /// @return true where the stream root's document reads a binary format
    public boolean documentReadsBytes() {
        return rootPlan.streamReadsBinary();
    }

    /// What makes a run of the project seek in its input, where something does (design 51 M1, step
    /// 1a). Where it is present, the input must be handed over as a source that seeks and says its
    /// length: a streamed run handed it read once, in order, is refused before it reads, with a
    /// FATAL naming the template (step 1c), and Stroom copies such an input to a file first (step
    /// 1b). Where it is empty, the input is read once, in order, whatever source it comes from.
    ///
    /// [#documentReadsBytes] is what Stroom asks today, to hand a stored part to a document that
    /// reads its input as a binary format; step 1e replaces that question with this one.
    ///
    /// @return what seeks, or empty where reading the input once, in order, is enough
    public Optional<RootPlan.Seek> seeks() {
        return Optional.ofNullable(rootPlan.seek());
    }

    /// Compilation's messages, reported at the start of every run.
    public List<Message> warnings() {
        return warnings;
    }
}
