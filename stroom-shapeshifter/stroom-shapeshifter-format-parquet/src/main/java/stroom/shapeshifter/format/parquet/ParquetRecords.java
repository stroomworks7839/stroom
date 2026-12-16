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

import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.Routes;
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
/// turn, each row built as a map, the routes walked within it at once ([Routes], design 51 step
/// 4b2), and each value a route reaches a record at that route's pick.
///
/// **Only what the template reads is decoded** (ruling 11's projection, which is what Parquet is
/// for). With no route, a record is a row and its fields are columns, so the columns read are the
/// fields the file has. With routes, the fields are members of what each reaches, all within the
/// columns their first steps name, so those columns are the ones read. Of either, only the paths the
/// templates read are (design 51 M15): a struct is asked for the members read, each as it is read,
/// along the route and in a field, and a list or a map is read whole, its element's struct among
/// the forms the format's rules allow for older writers not to be asked for in part. Where nothing
/// would be read, nothing is decoded: rows with no field the file has are counted, not read, and
/// routes whose columns the file has not got reach nothing.
///
/// **A row** is a map of its columns, built by [Rows], with values spelt as [ParquetValues]
/// spells them (PQ2); a null is absent. The routes walk it as the engine's own values are walked
/// ([Routes#walk]), the columns in the file's order: a member of a
/// struct by name, every element or one element of a list, and whatever is not the container its
/// step needs is passed over, as is a null the route reaches. A record that is not a struct has
/// no fields.
///
/// **An item**, a row a `for-each` walks (design 51 M16), is read whole, every column, and is group
/// 1.
///
/// **No image, and no place** (ruling 2): no bytes of the file are a record's own, a row's values
/// lying in pages column by column, so `image()` is always absent and a record is located by its
/// count alone ([Records#NOWHERE]). **Group 0**, where the template reads it, is the record itself,
/// every column or member, its fields its members (design 52 F3).
///
/// **What cannot be read** is [Records#UNREADABLE] once, with parquet-java's reason, and then
/// [Records#END] (PQ3): a file that is not Parquet, or whose footer cannot be read, before any
/// row; a page that cannot be decoded, a codec Stroom does not read among them, where the reading
/// is, the rows before it read. Parquet has no way to find its feet again.
final class ParquetRecords implements Records, Routes.Reached {

    private static final TypedValue.Map NO_FIELDS = new TypedValue.Map();

    private final ParquetInput file;
    private final Routes routes;
    private final Projection[] fields;
    private final boolean[] records;

    /// By pick, the key of each group's field, by group number; entry 0 is null.
    private final TypedValue[][] keys;

    /// The values the routes reached in the row last read, not yet answered as records, and the
    /// pick of each.
    private final ArrayDeque<TypedValue> reached = new ArrayDeque<>();
    private final ArrayDeque<Integer> picks = new ArrayDeque<>();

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
    /// @param routes the routes from each row to its records, by pick
    /// @param fields by pick, the fields its templates name, in group order from 1, and what they
    ///               read of each
    ParquetRecords(final ParquetInput file, final Routes routes, final Projection[] fields) {
        this(file, routes, fields, names(fields), new boolean[fields.length]);
    }

    /// A reading of a region, some of whose picks read their records whole as group 0.
    ///
    /// @param file    the region, as the file parquet-java reads
    /// @param routes  the routes from each row to its records, by pick
    /// @param fields  by pick, what is read of each record: whole where it is read as group 0
    /// @param names   by pick, the fields its templates name, in group order from 1
    /// @param records by pick, whether its records are read whole as group 0 (design 52 F3)
    ParquetRecords(final ParquetInput file,
                   final Routes routes,
                   final Projection[] fields,
                   final List<String>[] names,
                   final boolean[] records) {
        this.file = file;
        this.routes = routes;
        this.fields = fields;
        this.records = records;
        this.keys = new TypedValue[fields.length][];
        for (int pick = 0; pick < fields.length; pick++) {
            keys[pick] = new TypedValue[names[pick].size() + 1];
            for (int i = 0; i < names[pick].size(); i++) {
                keys[pick][i + 1] = TypedValue.of(names[pick].get(i));
            }
        }
    }

    // Each pick's field names, as its projection names them
    @SuppressWarnings("unchecked")
    private static List<String>[] names(final Projection[] fields) {
        final List<String>[] names = new List[fields.length];
        for (int pick = 0; pick < fields.length; pick++) {
            names[pick] = fields[pick].names();
        }
        return names;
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
            final int pick = picks.poll();
            fill(groups, reached.poll(), pick);
            problem = null;
            return pick;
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
            reached(RECORD, NO_FIELDS);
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
        routes.walk(rowGroup.read(), this);
        return true;
    }

    // Open the file, its footer read, and ask it for the columns the template reads; false where
    // it reads none and there are no records to count.
    private boolean opened() throws IOException {
        reader = file.open();
        final MessageType schema = reader.getFooter().getFileMetaData().getSchema();
        final List<Type> read = new ArrayList<>();
        final int root = routes.ends(Routes.START);
        if (root != Routes.NONE && fields[root].isWhole()) {
            // Items, rows read whole (design 51 M16): every column
            read.addAll(schema.getFields());
            if (read.isEmpty()) {
                counted = true;
                rowsLeft = reader.getRecordCount();
                return true;
            }
        } else if (root != Routes.NONE) {
            for (final String field : fields[root].names()) {
                final Projection built = fields[root].member(field);
                if (built != null && schema.containsField(field)) {
                    read.add(pruned(schema.getType(field), built));
                }
            }
            if (read.isEmpty()) {
                counted = true;
                rowsLeft = reader.getRecordCount();
                return true;
            }
        } else {
            // The columns the routes' first steps name, in the file's order
            for (final Type column : schema.getFields()) {
                final int slot = routes.slot(Routes.START, column.getName());
                if (slot != Routes.NONE) {
                    read.add(alongRoutes(column, routes.memberAt(Routes.START, slot)));
                }
            }
            if (read.isEmpty()) {
                return false;
            }
        }
        final MessageType requested = new MessageType(schema.getName(), read);
        reader.setRequestedSchema(requested);
        columns = new ColumnIOFactory().getColumnIO(requested, schema);
        rows = new Rows(requested);
        return true;
    }

    // What is asked for of a value the walk is in `state` at: where a route ends, the fields its
    // pick reads; of a struct the routes go into, the members they go on by alone, each as it is
    // asked for, in the file's order; a list or a map whole, as the routes walk every element or
    // one; and a struct with none of the members whole, reaching nothing
    private Type alongRoutes(final Type type, final int state) {
        final int pick = routes.ends(state);
        if (pick != Routes.NONE) {
            return pruned(type, fields[pick]);
        }
        if (!routes.goesIntoMembers(state) || !struct(type)) {
            return type;
        }
        final GroupType group = type.asGroupType();
        final List<Type> kept = new ArrayList<>();
        for (final Type member : group.getFields()) {
            final int slot = routes.slot(state, member.getName());
            if (slot != Routes.NONE) {
                kept.add(alongRoutes(member, routes.memberAt(state, slot)));
            }
        }
        return kept.isEmpty() ? type : group.withNewFields(kept);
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

    /// A value a route reached in the row, a record to be answered, but a null, which is no record.
    ///
    /// @param route the pick the route is
    /// @param value what it reached
    @Override
    public void reached(final int route, final TypedValue value) {
        if (value != null) {
            reached.add(value);
            picks.add(route);
        }
    }

    // A record's fields, by name, into the groups it is handed, or an item, a row read whole, as
    // group 1, a fresh map where no column was read; group 0 the record itself where its pick reads
    // it (design 52 F3), its fields then its members. A row has no image.
    private void fill(final TypedValue[] groups, final TypedValue record, final int pick) {
        Arrays.fill(groups, null);
        if (records[pick]) {
            groups[0] = record == NO_FIELDS ? new TypedValue.Map() : record;
        }
        if (fields[pick].isWhole() && !records[pick]) {
            groups[1] = record == NO_FIELDS ? new TypedValue.Map() : record;
        } else if (record instanceof final TypedValue.Map struct) {
            final TypedValue[] named = keys[pick];
            for (int group = 1; group < named.length && group < groups.length; group++) {
                groups[group] = struct.get(named[group]);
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
        picks.clear();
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
