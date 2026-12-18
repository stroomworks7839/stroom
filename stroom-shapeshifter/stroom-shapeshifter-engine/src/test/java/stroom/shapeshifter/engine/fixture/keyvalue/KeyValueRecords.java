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

import stroom.shapeshifter.engine.format.RecordFields;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.TextInput;
import stroom.shapeshifter.engine.value.TypedValue;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/// One reading of `kv` text: a line at a time, each line a record, a map of its pairs, built whole.
/// What it holds is the line it is reading.
final class KeyValueRecords implements Records {

    private final TextInput input;
    /// The text read through a buffer, a line at a time.
    private final BufferedInputStream buffered;
    private final RecordFields fields;
    private final boolean placed;
    private final int limit;
    private final ByteArrayOutputStream line = new ByteArrayOutputStream();
    /// How many bytes of the text have been read, so where the next line starts.
    private long read;
    private long start = NOWHERE;
    private long end = NOWHERE;
    private String problem;
    private boolean ended;
    /// Whether the line just read was longer than the limit, and only its first bytes were kept.
    private boolean tooLong;

    /// A reading of the text a reader opened.
    ///
    /// @param input  the text, decoded to UTF-8 where it was in another encoding
    /// @param fields what the templates read of each record
    /// @param placed whether the offsets read are the stream's own, so that a record is placed by
    ///               them; false where the text was decoded, and they count the decoded bytes
    /// @param limit  the most bytes a line may be: a longer one is unreadable, not held
    KeyValueRecords(final TextInput input, final RecordFields fields, final boolean placed, final int limit) {
        this.input = input;
        this.buffered = new BufferedInputStream(input);
        this.fields = fields;
        this.placed = placed;
        this.limit = limit;
    }

    @Override
    public int next(final TypedValue[] groups) {
        problem = null;
        while (!ended) {
            final long from = read;
            if (!readLine()) {
                ended = true;
                // Text that ended where it could not be read, bytes not in its encoding or a
                // source that ended short, is a record that cannot be read, said once
                problem = input.problem();
                if (problem != null) {
                    place(from);
                    return UNREADABLE;
                }
                return END;
            }
            if (tooLong) {
                // Read past, not held: the next line can be read, so the reading goes on past it
                place(from);
                problem = "the line is more than " + limit + " bytes, the most a line may be";
                return UNREADABLE;
            }
            final String text = line.toString(StandardCharsets.UTF_8).strip();
            if (text.isEmpty()) {
                continue;
            }
            place(from);
            final TypedValue.Map pairs = new TypedValue.Map();
            for (final String pair : text.split(" +")) {
                final int equals = pair.indexOf('=');
                if (equals < 1) {
                    // This line cannot be read; the next one can, so the reading goes on past it
                    problem = "'" + pair + "' is not a key=value pair";
                    return UNREADABLE;
                }
                pairs.put(TypedValue.of(pair.substring(0, equals)), TypedValue.of(pair.substring(equals + 1)));
            }
            fill(pairs, groups);
            return RECORD;
        }
        return END;
    }

    @Override
    public long start() {
        return start;
    }

    @Override
    public long end() {
        return end;
    }

    @Override
    public String problem() {
        return problem;
    }

    @Override
    public void close() {
        input.close();
    }

    // The groups the templates read, every other one cleared: an item whole as group 1, as a
    // for-each walks it; else the record whole as group 0 where it is read, and each field its member
    private void fill(final TypedValue.Map pairs, final TypedValue[] groups) {
        Arrays.fill(groups, null);
        if (fields.item()) {
            groups[1] = pairs;
            return;
        }
        if (fields.record()) {
            groups[0] = pairs;
        }
        fields.fill(pairs, groups);
    }

    // Read the next line into `line`, without its newline: false where the text has ended before it.
    // A source that fails to read is the input's failure, not this record's, and ends the run
    private boolean readLine() {
        try {
            return readLineOrFail();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private boolean readLineOrFail() throws IOException {
        line.reset();
        tooLong = false;
        int b = buffered.read();
        if (b < 0) {
            return false;
        }
        while (b >= 0) {
            read++;
            if (b == '\n') {
                return true;
            }
            if (line.size() < limit) {
                line.write(b);
            } else {
                tooLong = true;
            }
            b = buffered.read();
        }
        return true;
    }

    // Where the record just read lies, where the offsets are the stream's
    private void place(final long from) {
        start = placed ? from : NOWHERE;
        end = placed ? read : NOWHERE;
    }
}
