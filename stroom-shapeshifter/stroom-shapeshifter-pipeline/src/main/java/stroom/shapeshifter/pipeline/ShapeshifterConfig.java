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

package stroom.shapeshifter.pipeline;

import stroom.util.io.ByteSize;
import stroom.util.shared.AbstractConfig;
import stroom.util.shared.IsStroomConfig;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.Objects;

/// Stroom's configuration of the Shapeshifter engine's runs: `stroom.shapeshifter`.
@JsonPropertyOrder(alphabetic = true)
public class ShapeshifterConfig extends AbstractConfig implements IsStroomConfig {

    /// How much of one input a run copies to Stroom's temporary directory to seek in, by default:
    /// 10 GiB (design 50 Q-S3).
    static final ByteSize DEFAULT_SPILL_LIMIT = ByteSize.ofGibibytes(10);

    private final ByteSize spillLimit;

    /// The configuration with its defaults.
    public ShapeshifterConfig() {
        this.spillLimit = DEFAULT_SPILL_LIMIT;
    }

    /// The configuration as it is read.
    ///
    /// @param spillLimit how much of one input a run copies to seek in; the default where null
    @SuppressWarnings("unused")
    @JsonCreator
    public ShapeshifterConfig(@JsonProperty("spillLimit") final ByteSize spillLimit) {
        this.spillLimit = Objects.requireNonNullElse(spillLimit, DEFAULT_SPILL_LIMIT);
    }

    /// How much of one input a run copies to Stroom's temporary directory to seek in.
    ///
    /// @return the limit
    @JsonProperty("spillLimit")
    @JsonPropertyDescription("The most of one input a Shapeshifter run copies to Stroom's temporary directory "
                             + "when it must seek in an input it is handed read once in order: a document "
                             + "template that captures its input or reads it more than once, or a Parquet read. "
                             + "An input longer than this is not read, and an error says so. E.g. \"10GiB\".")
    public ByteSize getSpillLimit() {
        return spillLimit;
    }

    @Override
    public String toString() {
        return "ShapeshifterConfig{spillLimit=" + spillLimit + '}';
    }
}
