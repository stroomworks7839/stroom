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

package stroom.shapeshifter.client.model;

import stroom.pipeline.shared.SourceLocation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TestSampleSource {

    /// Pasted text is written as the project declares, and the crumb says so (design 59 Q5).
    @Test
    void aPastedSampleSaysTheEncodingItIsWrittenIn() {
        final SampleSource pasted = SampleSource.pasted("a\nb");

        assertThat(pasted.labelUnder("windows-1252")).isEqualTo("pasted · 2 lines · as windows-1252");
        assertThat(pasted.labelUnder(" UTF-16LE ")).isEqualTo("pasted · 2 lines · as UTF-16LE");
    }

    @Test
    void aPastedSampleInUtf8OrNoEncodingSaysNothingMore() {
        final SampleSource pasted = SampleSource.pasted("a");

        assertThat(pasted.labelUnder(null)).isEqualTo("pasted · 1 line");
        assertThat(pasted.labelUnder("auto")).isEqualTo("pasted · 1 line");
        assertThat(pasted.labelUnder("UTF_8")).isEqualTo("pasted · 1 line");
        assertThat(pasted.labelUnder("utf 8")).isEqualTo("pasted · 1 line");
        assertThat(pasted.labelUnder("raw")).isEqualTo("pasted · 1 line");
        assertThat(pasted.labelUnder("")).isEqualTo("pasted · 1 line");
    }

    @Test
    void aRecordIsLabelledAsItIs() {
        final SampleSource record = SampleSource.record(SourceLocation.builder(7).build(), "FEED");

        assertThat(record.labelUnder("windows-1252")).isEqualTo(record.getLabel());
    }
}
