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
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.value.TypedValue;

import org.apache.parquet.column.page.PageReadStore;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.io.ColumnIOFactory;
import org.apache.parquet.io.MessageColumnIO;
import org.apache.parquet.io.RecordReader;
import org.apache.parquet.schema.GroupType;
import org.apache.parquet.schema.LogicalTypeAnnotation;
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
/// column its first step names, so that column is the one read. Of either, only the paths the
/// templates read are (design 51 M15): a struct is asked for the members read, each as it is read,
/// along the route and in a field, and a list or a map is read whole, its element's struct among
/// the forms the format's rules allow for older writers not to be asked for in part. Where nothing
/// would be read, nothing is decoded: rows with no field the file has are counted, not read, and a
/// route whose column the file has not got reaches nothing.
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
    private final Projection fields;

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
    /// @param fields the fields the templates name, in group order from 1, and what they read of each
    ParquetRecords(final ParquetInput file, final Route.Step[] route, final Projection fields) {
        this.file = file;
        this.route = route;
        this.fields = fields;
        final List<String> names = fields.names();
        this.keys = new TypedValue[names.size() + 1];
        for (int i = 0; i < names.size(); i++) {
            keys[i + 1] = TypedValue.of(names.get(i));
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
            for (final String field : fields.names()) {
                final Projection built = fields.member(field);
                if (built != null && schema.containsField(field)) {
                    read.add(pruned(schema.getType(field), built));
                }
            }
            if (read.isEmpty()) {
                counted = true;
                rowsLeft = reader.getRecordCount();
                return true;
            }
        } else if (members[0] != null && schema.containsField(((Route.Step.Member) route[0]).name())) {
            read.add(alongRoute(schema.getType(((Route.Step.Member) route[0]).name()), 1));
        } else {
            return false;
        }
        final MessageType requested = new MessageType(schema.getName(), read);
        reader.setRequestedSchema(requested);
        columns = new ColumnIOFactory().getColumnIO(requested, schema);
        rows = new Rows(requested);
        return true;
    }

    // The column the route's first step names, `step` steps along it: of a struct, the member the
    // next step names alone, and at the route's end the fields read; a list or a map whole, as the
    // route walks every element or one, and a struct without the member whole, reaching nothing.
    private Type alongRoute(final Type type, final int step) {
        if (step == route.length) {
            return pruned(type, fields);
        }
        if (members[step] == null || !struct(type) || !type.asGroupType().containsField(members[step].asString())) {
            return type;
        }
        final GroupType group = type.asGroupType();
        return group.withNewFields(alongRoute(group.getType(members[step].asString()), step + 1));
    }

    // What is asked for of a column: a struct's members read, each as it is read, and anything
    // else whole; a struct none of whose members read the file has is asked for whole, as a group
    // must hold a field
    private static Type pruned(final Type type, final Projection read) {
        if (read.isWhole() || !struct(type)) {
            return type;
        }
        final GroupType group = type.asGroupType();
        final List<Type> kept = new ArrayList<>();
        for (final Type field : group.getFields()) {
            final Projection member = read.member(field.getName());
            if (member != null) {
                kept.add(pruned(field, member));
            }
        }
        return kept.isEmpty() ? type : group.withNewFields(kept);
    }

    // Whether a type is a struct: a group neither a list nor a map, whose fields are its members
    private static boolean struct(final Type type) {
        if (type.isPrimitive()) {
            return false;
        }
        final LogicalTypeAnnotation logical = type.getLogicalTypeAnnotation();
        return !(logical instanceof LogicalTypeAnnotation.ListLogicalTypeAnnotation
                 || logical instanceof LogicalTypeAnnotation.MapLogicalTypeAnnotation
                 || logical instanceof LogicalTypeAnnotation.MapKeyValueTypeAnnotation);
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
                // run's caller owns (design 51 M1)
            }
            reader = null;
        }
    }
}
