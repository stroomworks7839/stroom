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

package stroom.shapeshifter.engine.fixture.keyvalue;

import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.RecordFields;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.TextInput;
import stroom.shapeshifter.engine.value.TypedValue;

/// A `kv` dispatch's reader: what its templates read, fixed when they compile, and a reading of its
/// own each time it is opened. It keeps nothing a reading changes.
final class KeyValueReader implements RecordReader {

    private final RecordFields fields;
    private final int limit;

    /// @param pick  what the templates read of each record
    /// @param limit the most bytes a line may be
    KeyValueReader(final Pick pick, final int limit) {
        this.fields = RecordFields.of(pick);
        this.limit = limit;
    }

    @Override
    public Records open(final TypedValue.Stream stream) {
        // Read forward, decoded to UTF-8 as it is read where it is in another encoding; opened now,
        // so a stream read once that has passed its start is refused here
        final TextInput input;
        try {
            input = TextInput.open(stream);
        } catch (final IllegalStateException e) {
            return Records.unreadable("the content cannot be read: " + e.getMessage());
        }
        // Offsets count what was read, which are the stream's own bytes only where nothing was decoded
        return new KeyValueRecords(input, fields, !stream.encoding().decodesToUtf8(), limit);
    }
}
