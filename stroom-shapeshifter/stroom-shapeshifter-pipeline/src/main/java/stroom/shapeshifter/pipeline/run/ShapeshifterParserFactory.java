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

import stroom.pipeline.xml.converter.ParserFactory;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.FormatRegistry;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.pipeline.doc.StroomFormats;

import org.xml.sax.XMLReader;

/// Compiles a configuration once and hands out parsers over it, the way `DS3ParserFactory`
/// does for DS3: configuration is the expensive step and a parser is cheap.
///
/// How a factory is *found* — the document type D10 promised, the chooser beside
/// `DSChooser`, the Guice binding — is phase 1's, and depends on what phase 0's build
/// check says about where this module can live.
public class ShapeshifterParserFactory implements ParserFactory {

    private final CompiledProjects compiled;

    /// A factory for a configuration that calls no function and reads no format.
    ///
    /// @param project the configuration
    public ShapeshifterParserFactory(final Project project) {
        this(project, FunctionRegistry.EMPTY, FormatRegistry.EMPTY);
    }

    /// Compile against the functions the configuration may call (design 26) and the formats it
    /// may read (design 50 §5), [StroomFormats]' under Stroom.
    ///
    /// @param project  the configuration
    /// @param registry the functions it may call
    /// @param formats  the formats it may read
    public ShapeshifterParserFactory(final Project project,
                                     final FunctionRegistry registry,
                                     final FormatRegistry formats) {
        this.compiled = new CompiledProjects(project, registry, formats);
    }

    /// Whether the configuration writes text rather than XML events (design 24): asked as
    /// processing starts, before there is any input to compile it for.
    ///
    /// @return Whether it writes text, and no structure at all. One that writes nothing is neither.
    public boolean writesText() {
        return Shapeshifter.writesText(compiled.project());
    }

    /// A parser over the pool rather than over one compiled model (design 32 §4.1).
    ///
    /// This is handed out before any byte of the input exists, so it cannot be the place a
    /// reading is chosen — the reader sniffs when a stream arrives and asks the pool then. A run
    /// still sees exactly one immutable graph; what moved is when it is picked.
    @Override
    public XMLReader getParser() {
        return new ShapeshifterReader(compiled);
    }
}
