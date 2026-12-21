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

package stroom.shapeshifter.pipeline.run;

import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.pipeline.doc.StroomFormats;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/// One configuration, compiled once per reading it is asked for (design 32 §4).
///
/// A compiled model carries its encoding in every pattern, delimiter and step, so it serves one
/// reading and should say which. A feed is usually uniform, so this holds one entry; a mixed one
/// holds a handful, built the first time each is seen.
///
/// **Compilation is lazy, which is a change and an improvement.** The factory used to compile
/// in its constructor, so a configuration that was never parsed with still paid for compiling.
/// Nothing is built here until a stream arrives and says what it is.
///
/// The map is keyed by the sniffed or declared encoding — *data*, which design 30 §1
/// exempts — and its lifetime is the pipeline element's rather than global, which is where a cache
/// keyed by data belongs.
///
/// ## One run at a time, and this does not enforce it
///
/// **A compiled model is not safe for two runs at once**, and that is easy to miss because
/// nothing about it looks stateful. It is: `CompiledMatch.Regex` and `Replacer` each hold a
/// `ByteMatcher` as a field — design 10's change 1, a matcher made once instead of per attempt —
/// and a matcher carries the positions and groups of the match it is running. Two runs sharing
/// one would overwrite each other's.
///
/// `Replacer`'s javadoc calls that "the graph's one-run-at-a-time contract". **What
/// enforces it is a lease, and the lease is not here.** Stroom's `AbstractDocPool` hands a
/// `StoredParserFactory` to one processing run at a time — `borrowObject` in
/// `ShapeshifterParser.createReader`, `returnObject` in a `finally` in
/// `endProcessing` — and this pool lives inside the object being leased. So exclusivity is
/// already owned, once, above.
///
/// **Which is why there are no leases here.** Nesting a second exclusivity mechanism inside
/// an existing one splits a guarantee that currently has a single owner, and a guarantee with two
/// owners is how it comes to have none. The dependency is written down instead — because a future
/// caller that holds a `CompiledProjects` somewhere longer-lived than one lease, a
/// singleton or a shared cache, would break the contract silently and at speed.
public final class CompiledProjects {

    private final Project project;
    private final FunctionRegistry registry;
    private final FormatRegistry formats;
    private final Map<Encoding, CompiledProject> byEncoding = new ConcurrentHashMap<>();

    /// A configuration to compile against the functions it may call and the formats it may read.
    ///
    /// @param project  the configuration
    /// @param registry the functions it may call
    /// @param formats  the formats it may read, [StroomFormats]' under Stroom
    public CompiledProjects(final Project project, final FunctionRegistry registry, final FormatRegistry formats) {
        this.project = Objects.requireNonNull(project, "project");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.formats = Objects.requireNonNull(formats, "formats");
    }

    /// The configuration as authored, for whatever needs to read it without running.
    public Project project() {
        return project;
    }

    /// The model compiled for a reading, building it if this is the first stream to need one.
    ///
    /// A configuration error surfaces here rather than when the factory was made, which is
    /// later than it used to be and is the price of not compiling what is never used. It is still
    /// before any byte of the input has been matched.
    public CompiledProject forEncoding(final Encoding encoding) {
        return byEncoding.computeIfAbsent(encoding,
                reading -> Shapeshifter.compile(project, registry, formats, reading));
    }

    /// How many readings have been needed, which is the number §8 says to instrument.
    public int size() {
        return byEncoding.size();
    }
}
