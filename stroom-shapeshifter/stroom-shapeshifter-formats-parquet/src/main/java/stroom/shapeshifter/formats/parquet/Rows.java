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

package stroom.shapeshifter.formats.parquet;

import stroom.shapeshifter.engine.value.TypedValue;

import org.apache.parquet.io.ParquetDecodingException;
import org.apache.parquet.io.api.Converter;
import org.apache.parquet.io.api.GroupConverter;
import org.apache.parquet.io.api.RecordMaterializer;
import org.apache.parquet.schema.GroupType;
import org.apache.parquet.schema.LogicalTypeAnnotation;
import org.apache.parquet.schema.MessageType;
import org.apache.parquet.schema.Type;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/// Each row of the columns read, built as the engine's values as parquet-java hands them over
/// (design 42 §9d step 2c): a struct a map of its fields, a list a list, a map a map, and a
/// primitive as [ParquetValues] spells it.
///
/// A field that is null is absent from its struct, and an element or a value that is null is
/// held as null in its list or map, as a failed capture's is. A field repeated without a list's
/// annotation is a list of its values, empty where it has none. A list is read in any of the
/// forms the format's rules for older writers allow, and a map's key must be a primitive, since
/// a map's keys are scalars; one that is not makes the file unreadable when it is opened.
final class Rows extends RecordMaterializer<TypedValue.Map> {

    private final Struct root;
    private TypedValue.Map row;

    /// A builder of rows of these columns.
    ///
    /// @param columns the columns read, as the file's schema has them
    Rows(final MessageType columns) {
        this.root = new Struct(columns, value -> row = (TypedValue.Map) value);
    }

    @Override
    public TypedValue.Map getCurrentRecord() {
        return row;
    }

    @Override
    public GroupConverter getRootConverter() {
        return root;
    }

    // What builds a field of this type, handing each value it builds to `into`.
    private static Converter converter(final Type type, final Consumer<TypedValue> into) {
        if (type.isPrimitive()) {
            return ParquetValues.converter(type.asPrimitiveType(), into);
        }
        final GroupType group = type.asGroupType();
        final LogicalTypeAnnotation logical = group.getLogicalTypeAnnotation();
        final boolean oneRepeated = group.getFieldCount() == 1
                                    && group.getType(0).isRepetition(Type.Repetition.REPEATED);
        if (logical instanceof LogicalTypeAnnotation.ListLogicalTypeAnnotation && oneRepeated) {
            return new ListOf(group, into);
        }
        if ((logical instanceof LogicalTypeAnnotation.MapLogicalTypeAnnotation
             || logical instanceof LogicalTypeAnnotation.MapKeyValueTypeAnnotation)
            && oneRepeated && !group.getType(0).isPrimitive()) {
            return new MapOf(group, into);
        }
        return new Struct(group, into);
    }

    /// A struct, built as a map of its fields by name.
    private static final class Struct extends GroupConverter {

        private final Consumer<TypedValue> into;
        private final Converter[] fields;
        private final TypedValue[] repeated;
        private TypedValue.Map map;

        Struct(final GroupType type, final Consumer<TypedValue> into) {
            this.into = into;
            this.fields = new Converter[type.getFieldCount()];
            this.repeated = new TypedValue[type.getFieldCount()];
            for (int i = 0; i < fields.length; i++) {
                final Type field = type.getType(i);
                final TypedValue key = TypedValue.of(field.getName());
                if (field.isRepetition(Type.Repetition.REPEATED)) {
                    repeated[i] = key;
                    fields[i] = converter(field, value -> ((TypedValue.List) map.get(key)).append(value));
                } else {
                    fields[i] = converter(field, value -> map.put(key, value));
                }
            }
        }

        @Override
        public Converter getConverter(final int fieldIndex) {
            return fields[fieldIndex];
        }

        @Override
        public void start() {
            map = new TypedValue.Map();
            for (final TypedValue key : repeated) {
                if (key != null) {
                    map.put(key, new TypedValue.List());
                }
            }
        }

        @Override
        public void end() {
            into.accept(map);
        }
    }

    /// A list, in the three-level form the format's rules give or one of the older forms they
    /// read: a repeated primitive is its elements; a repeated group of several fields, or of one
    /// named `array` or for its list (`<name>_tuple`), is a struct for each element; and any
    /// other repeated group holds the element as its one field.
    private static final class ListOf extends GroupConverter {

        private final Consumer<TypedValue> into;
        private final Converter elements;
        private TypedValue.List list;

        ListOf(final GroupType type, final Consumer<TypedValue> into) {
            this.into = into;
            final Type repeated = type.getType(0);
            if (repeated.isPrimitive() || elementIsTheGroup(type.getName(), repeated.asGroupType())) {
                this.elements = converter(repeated, value -> list.append(value));
            } else {
                this.elements = new Element(repeated.asGroupType(), value -> list.append(value));
            }
        }

        private static boolean elementIsTheGroup(final String listName, final GroupType repeated) {
            return repeated.getFieldCount() > 1
                   || repeated.getName().equals("array")
                   || repeated.getName().equals(listName + "_tuple");
        }

        @Override
        public Converter getConverter(final int fieldIndex) {
            return elements;
        }

        @Override
        public void start() {
            list = new TypedValue.List();
        }

        @Override
        public void end() {
            into.accept(list);
        }
    }

    /// The repeated group of a three-level list, holding one element, which may be null.
    private static final class Element extends GroupConverter {

        private final Consumer<TypedValue> into;
        private final Converter element;
        private TypedValue value;

        Element(final GroupType type, final Consumer<TypedValue> into) {
            this.into = into;
            this.element = converter(type.getType(0), read -> value = read);
        }

        @Override
        public Converter getConverter(final int fieldIndex) {
            return element;
        }

        @Override
        public void start() {
            value = null;
        }

        @Override
        public void end() {
            into.accept(value);
        }
    }

    /// A map, its repeated group's first field the key and its second, if it has one, the value.
    private static final class MapOf extends GroupConverter {

        private final Consumer<TypedValue> into;
        private final Entry entries;
        private TypedValue.Map map;

        MapOf(final GroupType type, final Consumer<TypedValue> into) {
            this.into = into;
            final GroupType entry = type.getType(0).asGroupType();
            if (!entry.getType(0).isPrimitive()) {
                throw new ParquetDecodingException("the map '" + type.getName() + "' has keys that are not "
                                                   + "primitive, and a map's keys are scalars");
            }
            this.entries = new Entry(entry, (key, value) -> map.put(key, value));
        }

        @Override
        public Converter getConverter(final int fieldIndex) {
            return entries;
        }

        @Override
        public void start() {
            map = new TypedValue.Map();
        }

        @Override
        public void end() {
            into.accept(map);
        }
    }

    /// One key and its value; an entry whose key is null, which the format does not allow, is
    /// passed over.
    private static final class Entry extends GroupConverter {

        private final BiConsumer<TypedValue, TypedValue> into;
        private final Converter[] parts;
        private TypedValue key;
        private TypedValue value;

        Entry(final GroupType type, final BiConsumer<TypedValue, TypedValue> into) {
            this.into = into;
            this.parts = new Converter[type.getFieldCount()];
            parts[0] = converter(type.getType(0), read -> key = read);
            if (parts.length > 1) {
                parts[1] = converter(type.getType(1), read -> value = read);
            }
            for (int i = 2; i < parts.length; i++) {
                // Fields beyond the key and value are no part of a map, and are read into nothing
                parts[i] = converter(type.getType(i), read -> { });
            }
        }

        @Override
        public Converter getConverter(final int fieldIndex) {
            return parts[fieldIndex];
        }

        @Override
        public void start() {
            key = null;
            value = null;
        }

        @Override
        public void end() {
            if (key != null) {
                into.accept(key, value);
            }
        }
    }
}
