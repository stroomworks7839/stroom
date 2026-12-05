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

package stroom.shapeshifter.format.parquet;

import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.value.TypedValue;

import org.apache.parquet.column.page.PageReadStore;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.io.ColumnIOFactory;
import org.apache.parquet.io.MessageColumnIO;
import org.apache.parquet.io.RecordReader;
import org.apache.parquet.schema.MessageType;
import org.apache.parquet.schema.Type;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/// One region read as a Parquet file (design 42 §9d step 2c, rulings PQ1–PQ3): its row groups in
/// turn, each row built as a map, the route walked within it, and each value the route reaches a
/// record.
///
/// **Only what the template reads is decoded** (ruling 11's projection, which is what Parquet is
/// for). With no route, a record is a row and its fields are columns, so the columns read are the
/// fields the file has. With a route, the fields are members of what it reaches, all within the
/// column its first step names, so that column, whole, is the one read. Where nothing would be
/// read, nothing is decoded: rows with no field the file has are counted, not read, and a route
/// whose column the file has not got reaches nothing.
///
/// **A row** is a map of its columns, built by [Rows], with values spelt as [ParquetValues]
/// spells them (PQ2); a null is absent. The route walks it as JSON's walks a value: a member of a
/// struct by name, every element or one element of a list, and whatever is not the container its
/// step needs is passed over, as is a null the route reaches. A record that is not a struct has
/// no fields.
///
/// **No group 0, and no place** (ruling 2): no bytes of the file are a record's own, a row's
/// values lying in pages column by column, so group 0 is always absent and a record is located by
/// its count alone ([Records#NOWHERE]).
///
/// **What cannot be read** is [Records#UNREADABLE] once, with parquet-java's reason, and then
/// [Records#END] (PQ3): a file that is not Parquet, or whose footer cannot be read, before any
/// row; a page that cannot be decoded, a codec Stroom does not read among them, where the reading
/// is, the rows before it read. Parquet has no way to find its feet again.
final class ParquetRecords implements Records {

    private static final TypedValue.Map NO_FIELDS = new TypedValue.Map();

    private final ParquetInput file;
    private final Route.Step[] route;
    private final List<String> fields;

    /// The key of each group's field, by group number; entry 0 is null.
    private final TypedValue[] keys;

    /// The key of each member step of the route, by step; null for a list's steps.
    private final TypedValue[] members;

    /// The values the route reached in the row last read, not yet answered as records.
    private final ArrayDeque<TypedValue> reached = new ArrayDeque<>();

    private ParquetFileReader reader;
    private MessageColumnIO columns;
    private Rows rows;
    private RecordReader<TypedValue.Map> rowGroup;

    /// Rows still to read in the row group open, or in the file where none is decoded.
    private long rowsLeft;

    /// Whether the rows are counted rather than read, the template reading no column the file has.
    private boolean counted;

    private boolean done;
    private String problem;

    /// A reading of a region.
    ///
    /// @param file   the region, as the file parquet-java reads
    /// @param route  the steps from each row to its records
    /// @param fields the fields the template reads, in group order from 1
    ParquetRecords(final ParquetInput file, final Route.Step[] route, final List<String> fields) {
        this.file = file;
        this.route = route;
        this.fields = fields;
        this.keys = new TypedValue[fields.size() + 1];
        for (int i = 0; i < fields.size(); i++) {
            keys[i + 1] = TypedValue.of(fields.get(i));
        }
        this.members = new TypedValue[route.length];
        for (int i = 0; i < route.length; i++) {
            if (route[i] instanceof final Route.Step.Member member) {
                members[i] = TypedValue.of(member.name());
            }
        }
    }

    @Override
    public int next(final TypedValue[] groups) {
        if (done) {
            return END;
        }
        try {
            while (reached.isEmpty()) {
                if (!nextRow()) {
                    finish();
                    return END;
                }
            }
            fill(groups, reached.poll());
            problem = null;
            return RECORD;
        } catch (final UncheckedIOException e) {
            // The source failing to read, which is the input's failure and not the content's
            // (ParquetStream): thrown on, to end the run rather than be skipped as a bad file
            finish();
            throw e;
        } catch (final IOException | RuntimeException | LinkageError e) {
            // A codec's native library that will not load is a LinkageError, and no reason to
            // throw through the level
            problem = "the content cannot be read as Parquet: " + reason(e);
            finish();
            return UNREADABLE;
        }
    }

    @Override
    public long start() {
        return NOWHERE;
    }

    @Override
    public long end() {
        return NOWHERE;
    }

    @Override
    public String problem() {
        return problem;
    }

    @Override
    public void close() {
        finish();
    }

    // Read the next row, and what the route reaches in it; false when there are no more.
    private boolean nextRow() throws IOException {
        if (reader == null && !opened()) {
            return false;
        }
        if (counted) {
            if (rowsLeft == 0) {
                return false;
            }
            rowsLeft--;
            reached.add(NO_FIELDS);
            return true;
        }
        while (rowsLeft == 0) {
            final PageReadStore pages = reader.readNextRowGroup();
            if (pages == null) {
                return false;
            }
            rowGroup = columns.getRecordReader(pages, rows);
            rowsLeft = pages.getRowCount();
        }
        rowsLeft--;
        walk(rowGroup.read(), 0);
        return true;
    }

    // Open the file, its footer read, and ask it for the columns the template reads; false where
    // it reads none and there are no records to count.
    private boolean opened() throws IOException {
        reader = file.open();
        final MessageType schema = reader.getFooter().getFileMetaData().getSchema();
        final List<Type> read = new ArrayList<>();
        if (route.length == 0) {
            for (final String field : fields) {
                if (schema.containsField(field)) {
                    read.add(schema.getType(field));
                }
            }
            if (read.isEmpty()) {
                counted = true;
                rowsLeft = reader.getRecordCount();
                return true;
            }
        } else if (members[0] != null && schema.containsField(((Route.Step.Member) route[0]).name())) {
            read.add(schema.getType(((Route.Step.Member) route[0]).name()));
        } else {
            return false;
        }
        final MessageType requested = new MessageType(schema.getName(), read);
        reader.setRequestedSchema(requested);
        columns = new ColumnIOFactory().getColumnIO(requested, schema);
        rows = new Rows(requested);
        return true;
    }

    // Add what the route reaches from a value `step` steps along it.
    private void walk(final TypedValue value, final int step) {
        if (value == null) {
            return;
        }
        if (step == route.length) {
            reached.add(value);
            return;
        }
        if (members[step] != null) {
            if (value instanceof final TypedValue.Map struct) {
                walk(struct.get(members[step]), step + 1);
            }
        } else if (value instanceof final TypedValue.List list) {
            if (route[step] instanceof final Route.Step.Index index) {
                if (index.index() < list.size()) {
                    walk(list.get(index.index()), step + 1);
                }
            } else {
                for (int i = 0; i < list.size(); i++) {
                    walk(list.get(i), step + 1);
                }
            }
        }
    }

    // A record's fields, by name, into the groups it is handed; group 0 is never made.
    private void fill(final TypedValue[] groups, final TypedValue record) {
        Arrays.fill(groups, null);
        if (record instanceof final TypedValue.Map struct) {
            for (int group = 1; group < keys.length && group < groups.length; group++) {
                groups[group] = struct.get(keys[group]);
            }
        }
    }

    // parquet-java's words, and those of what it wraps where they add to them.
    private static String reason(final Throwable e) {
        final String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        final Throwable cause = e.getCause();
        if (cause != null && cause.getMessage() != null && !message.contains(cause.getMessage())) {
            return message + ": " + cause.getMessage();
        }
        return message;
    }

    private void finish() {
        done = true;
        reached.clear();
        if (reader != null) {
            try {
                reader.close();
            } catch (final IOException e) {
                // The records are finished, so a failure has nowhere to be said. What is held open
                // is the region's bytes, which the engine owns, or a channel on a file, which the
                // run's spill deletes as the run ends (design 50 S4)
            }
            reader = null;
        }
    }
}
