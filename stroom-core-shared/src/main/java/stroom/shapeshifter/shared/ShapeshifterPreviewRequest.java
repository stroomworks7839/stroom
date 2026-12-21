/*
 * Copyright 2016 Crown Copyright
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

package stroom.shapeshifter.shared;

import stroom.pipeline.shared.SourceLocation;
import stroom.util.shared.ResourceKey;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonProperty;

/// A project to run over a sample, once, whole, recording everything (design 43 §5). The sample is
/// supplied, never stored (design 18 Q2): either the text itself — pasted — or the record it is
/// to be read from, which the server reads from the stream store under the caller's permissions
/// (design 44 §5), or a file the caller uploaded, whose bytes are the sample (design 50 step 4d2).
/// One of them; the text wins, then the file, then the record.
@JsonInclude(Include.NON_NULL)
public class ShapeshifterPreviewRequest {

    @JsonProperty
    private final String project;
    @JsonProperty
    private final String sample;
    @JsonProperty
    private final SourceLocation sourceLocation;
    @JsonProperty
    private final String sampleEncoding;
    @JsonProperty
    private final ResourceKey sampleFile;

    public ShapeshifterPreviewRequest(final String project, final String sample) {
        this(project, sample, null, null);
    }

    public ShapeshifterPreviewRequest(final String project, final String sample, final SourceLocation sourceLocation) {
        this(project, sample, sourceLocation, null);
    }

    /// A project to run over text, or over a stored record.
    ///
    /// @param project The project, as JSON.
    /// @param sample The text, or null for the record.
    /// @param sourceLocation The record the sample is read from, or null for the text.
    /// @param sampleEncoding The charset the text is encoded in, or null for the one the project
    ///                       declares its source in (design 59 Q5).
    public ShapeshifterPreviewRequest(final String project,
                                      final String sample,
                                      final SourceLocation sourceLocation,
                                      final String sampleEncoding) {
        this(project, sample, sourceLocation, sampleEncoding, null);
    }

    /// A project to run over a file the caller uploaded (design 50 step 4d2).
    ///
    /// @param project The project, as JSON.
    /// @param sampleFile The uploaded file's key, which the server reads as the caller's.
    public ShapeshifterPreviewRequest(final String project, final ResourceKey sampleFile) {
        this(project, null, null, null, sampleFile);
    }

    @JsonCreator
    public ShapeshifterPreviewRequest(@JsonProperty("project") final String project,
                                      @JsonProperty("sample") final String sample,
                                      @JsonProperty("sourceLocation") final SourceLocation sourceLocation,
                                      @JsonProperty("sampleEncoding") final String sampleEncoding,
                                      @JsonProperty("sampleFile") final ResourceKey sampleFile) {
        this.project = project;
        this.sample = sample;
        this.sourceLocation = sourceLocation;
        this.sampleEncoding = sampleEncoding;
        this.sampleFile = sampleFile;
    }

    public String getProject() {
        return project;
    }

    public String getSample() {
        return sample;
    }

    /// The charset the sample text is to be encoded in: a trace's input encoding where the text was
    /// taken from a trace, so it is the bytes it was shown from; null for the one the project
    /// declares its source in (design 59 Q5), UTF-8 where it declares none that can write it.
    public String getSampleEncoding() {
        return sampleEncoding;
    }

    /// The file the caller uploaded whose bytes are the sample, or null for none.
    ///
    /// @return The uploaded file's key.
    public ResourceKey getSampleFile() {
        return sampleFile;
    }

    /// The record the sample is read from, or null when the sample is the text above.
    public SourceLocation getSourceLocation() {
        return sourceLocation;
    }
}
