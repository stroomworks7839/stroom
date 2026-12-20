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

package stroom.shapeshifter.config;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/// A whole configuration: where the data comes from, the templates that shape it, and the
/// patterns they share.
///
/// This is the authoring and serialisation model, not the execution model. It is a plain tree
/// of records with no behaviour and no framework annotations — binding lives in
/// `ProjectReader`, so the format can change hands without the model moving.
///
/// The design is XSLT's, taken deliberately: a flat list of templates, each combining a match,
/// its captures and its output, dispatched by mode and match rather than by position in a tree.
///
/// @param name      a human-readable name for the configuration
/// @param version   the format version; 3 is the template format described here, and 4 is the
///                  same format with the dispatch default flipped to strict (E20). The version
///                  no longer decides the dispatch: every configuration that is not strict says
///                  so (design/11 §10), and the version gates only the v5 substring base
/// @param source    settings for the input as a whole
/// @param templates the templates, in the order they are tried
/// @param patterns  the project's own library of pattern parts, by name, in the order defined
///                  (design 44 §3): what a `ref` node names before the standard library
///                  is tried, so a part written once is composed anywhere
public record Project(String name,
                      int version,
                      SourceConfig source,
                      List<Template> templates,
                      Map<String, PatternNode> patterns) {

    public Project {
        source = source == null ? SourceConfig.defaults() : source;
        templates = templates == null ? List.of() : List.copyOf(templates);
        patterns = patterns == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(patterns));
    }

    public Project withSource(final SourceConfig source) {
        return new Project(name, version, source, templates, patterns);
    }

    public Project withTemplates(final List<Template> templates) {
        return new Project(name, version, source, templates, patterns);
    }

    public Project withPatterns(final Map<String, PatternNode> patterns) {
        return new Project(name, version, source, templates, patterns);
    }

    /// Settings that apply to the input as a whole.
    ///
    /// @param bufferSize   the capacity of the sliding window the input is read through (E13).
    ///                     Consumed content slides out and more slides in, so this is not a
    ///                     record-size cap on the stream — but a single match must fit within
    ///                     the window, so it is the largest one match the configuration can make
    /// @param ignoreErrors suppress the root level's skip and unmatched-content reports — DS3's
    ///                     `ignoreErrors` on the `dataSplitter` element itself
    /// @param encoding     the input encoding, or `auto` for the parser element to settle it: from a
    ///                     byte-order mark, the feed's encoding or the input's first window, else
    ///                     UTF-8 (design 32)
    /// @param dispatch     the default dispatch mode for every level (D36), or null for strict.
    ///                     A migrated DS3 configuration says `lax` here, written by
    ///                     `Ds3Migration` (design/11 §10)
    /// @param strictValues warn when a non-numeric value reaches an arithmetic instruction
    ///                     (design/17 §10) — off by default, because messy data is the normal
    ///                     case; on when "why is this element empty" needs evidence
    /// @param maxSequenceEntries how many elements the run's collections may hold between them —
    ///                           design 35 §11's one counter; the key keeps design/16's name — before the run is
    ///                     stopped (design/16 §10). A configuration that accumulates nothing
    ///                     keeps the sliding window's bound exactly; one that accumulates is
    ///                     bounded by this instead, and says so
    public record SourceConfig(int bufferSize,
                               boolean ignoreErrors,
                               String encoding,
                               Dispatch dispatch,
                               boolean strictValues,
                               int maxSequenceEntries) {

        /// The buffer size a configuration gets if it does not ask for one.
        public static final int DEFAULT_BUFFER_SIZE = 20_000;

        /// The smallest buffer size: the longest byte-order mark there is, UTF-32's, so the window
        /// holds whole any mark it reads (the engine reads UTF-8's three bytes and UTF-16's two).
        /// The buffer bounds memory and decides nothing else, so a buffer this small costs only
        /// speed (design 54 Q3).
        public static final int MIN_BUFFER_SIZE = 4;

        /// How many elements the run's collections may hold between them before the run stops (design 35 §11).
        public static final int DEFAULT_MAX_SEQUENCE_ENTRIES = 100_000;

        /// The encoding label meaning "detect it".
        public static final String AUTO = "auto";

        public SourceConfig {
            encoding = encoding == null ? AUTO : encoding;
            if (bufferSize < MIN_BUFFER_SIZE) {
                throw new ConfigException("The source's buffer_size is " + bufferSize + ", but must be at least "
                                          + MIN_BUFFER_SIZE + " bytes, to hold the longest byte-order mark");
            }
            if (maxSequenceEntries <= 0) {
                throw new ConfigException(
                        "A max sequence entries must be positive: " + maxSequenceEntries);
            }
        }

        /// The settings an input gets when a configuration says nothing about it.
        public static SourceConfig defaults() {
            return new SourceConfig(DEFAULT_BUFFER_SIZE, false, AUTO, null, false,
                    DEFAULT_MAX_SEQUENCE_ENTRIES);
        }
    }
}
