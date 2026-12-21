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
import stroom.shapeshifter.engine.format.Pick;
import stroom.shapeshifter.engine.format.Projection;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.format.Routes;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.parquet.ParquetFiles.Read;

import org.apache.parquet.example.data.Group;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.hadoop.metadata.BlockMetaData;
import org.apache.parquet.hadoop.metadata.ColumnChunkMetaData;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.schema.MessageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// The Parquet reader against the [Records] contract, case by case (design 42 §9d step 2c).
class TestParquetRecords {

    private static final Path CITIES = Path.of(System.getProperty("stroom.shapeshifter.fixtures"),
            "projects", "parquet_cities", "input.bin");

    private static final MessageType PEOPLE = ParquetFiles.schema("""
            message person {
              required int64 id;
              optional binary name (STRING);
              optional group address {
                optional binary city (STRING);
              }
              optional group orders (LIST) {
                repeated group list {
                  optional group element {
                    required binary sku (STRING);
                    required int32 qty;
                  }
                }
              }
            }""");

    private static final MessageType PROFILES = ParquetFiles.schema("""
            message person {
              required int64 id;
              optional group profile {
                optional binary city (STRING);
                optional binary bio (STRING);
                optional group home {
                  optional binary street (STRING);
                  optional int32 number;
                }
              }
            }""");

    private static byte[] profiles() {
        return ParquetFiles.write(PROFILES, row -> {
            row.append("id", 1L);
            final Group profile = row.addGroup("profile");
            profile.append("city", "Leeds").append("bio", "a long story");
            profile.addGroup("home").append("street", "High Street").append("number", 5);
        });
    }

    private static byte[] people() {
        return ParquetFiles.write(PEOPLE,
                row -> {
                    row.append("id", 1L).append("name", "Ann");
                    row.addGroup("address").append("city", "Leeds");
                    final Group orders = row.addGroup("orders");
                    orders.addGroup("list").addGroup("element").append("sku", "a1").append("qty", 2);
                    orders.addGroup("list").addGroup("element").append("sku", "b2").append("qty", 5);
                },
                row -> row.append("id", 2L),
                row -> {
                    row.append("id", 3L).append("name", "Cy");
                    row.addGroup("orders").addGroup("list").addGroup("element").append("sku", "c3").append("qty", 1);
                });
    }

    @Test
    void aStructIsAskedForTheMembersReadAlone() {
        // Of profile, city and home's number; bio and home's street never decoded (design 51 M15)
        final Projection fields = Projection.record(List.of("profile"), Map.of("profile", Projection.members(Map.of(
                "city", Projection.WHOLE, "home", Projection.members(Map.of("number", Projection.WHOLE))))));
        final byte[] file = profiles();

        final List<Read> reads = ParquetFiles.read(ParquetFiles.readerOf(Route.ROOT, fields)
                .open(file, 0, file.length), 1);

        final TypedValue.Map profile = map("city", TypedValue.of("Leeds"));
        profile.put(TypedValue.of("home"), map("number", integer(5)));
        assertThat(reads.getFirst().groups()[1]).isEqualTo(profile);
    }

    /// The items a `for-each` walks (design 51 M16): each row, read whole as group 1, every column
    /// and every member of a struct, where a template's fields would ask for those it reads alone.
    @Test
    void anItemIsARowReadWhole() {
        final byte[] file = profiles();

        final List<Read> reads = ParquetFiles.read(new ParquetReader(List.of(Pick.items(Route.ROOT)))
                .open(file, 0, file.length), 1);

        final TypedValue.Map home = map("street", TypedValue.of("High Street"));
        home.put(TypedValue.of("number"), integer(5));
        final TypedValue.Map profile = map("city", TypedValue.of("Leeds"));
        profile.put(TypedValue.of("bio"), TypedValue.of("a long story"));
        profile.put(TypedValue.of("home"), home);
        final TypedValue.Map row = map("id", integer(1));
        row.put(TypedValue.of("profile"), profile);
        assertThat(reads).extracting(Read::answer).containsExactly(Records.RECORD, Records.END);
        assertThat(reads.getFirst().groups()).containsExactly(null, row);
        assertThat(new ParquetFormat().item()).isEqualTo("row");
    }

    @Test
    void aRouteIsAskedForWhatItReachesAndTheFieldsReadOfThat() {
        final Projection fields = Projection.record(List.of("home", "bio"),
                Map.of("home", Projection.members(Map.of("street", Projection.WHOLE))));
        final byte[] file = profiles();

        final List<Read> reads = ParquetFiles.read(ParquetFiles.readerOf(Route.parse("profile"), fields)
                .open(file, 0, file.length), 2);

        assertThat(reads.getFirst().groups()).containsExactly(null, map("street", TypedValue.of("High Street")), null);
    }

    @Test
    void routesWalkedAtOnceAnswerEachRecordByItsPickInTheColumnsOrder() {
        // design 51 step 4b2: each row's records at every route, each pick's fields its own
        final byte[] file = people();
        final ParquetReader reader = new ParquetReader(List.of(
                new Pick(Route.parse("orders[*]"), Projection.whole(List.of("qty", "sku")), false),
                new Pick(Route.parse("address"), Projection.whole(List.of("city")), false)));

        final List<Read> reads = ParquetFiles.read(reader.open(file, 0, file.length), 2);

        assertThat(reads).extracting(Read::answer).containsExactly(1, 0, 0, 0, Records.END);
        assertThat(reads.get(0).groups()).containsExactly(null, TypedValue.of("Leeds"), null);
        assertThat(reads.get(1).groups()).containsExactly(null, integer(2), TypedValue.of("a1"));
        assertThat(reads.get(3).groups()).containsExactly(null, integer(1), TypedValue.of("c3"));
    }

    /// Group 0 is the record itself where its pick reads it (design 52 F3): every column of the row,
    /// or every member of the struct the route reaches, its fields its members. A row has no image.
    @Test
    void aPickThatReadsItsRecordIsGivenItWholeAsGroupZero() {
        final byte[] file = people();
        final ParquetReader rows = new ParquetReader(List.of(
                new Pick(Route.ROOT, Projection.whole(List.of("name")), true, false, false, false)));
        final ParquetReader addresses = new ParquetReader(List.of(
                new Pick(Route.parse("address"), Projection.whole(List.of("city")), true, false, false, false)));

        final List<Read> row = ParquetFiles.read(rows.open(file, 0, file.length), 1);
        final List<Read> address = ParquetFiles.read(addresses.open(file, 0, file.length), 1);

        assertThat(row.getFirst().groups()[0]).isInstanceOfSatisfying(TypedValue.Map.class, record -> {
            assertThat(record.get(TypedValue.of("name"))).isEqualTo(row.getFirst().groups()[1]);
            assertThat(record.get(TypedValue.of("orders"))).isInstanceOf(TypedValue.List.class);
            assertThat(record.get(TypedValue.of("address"))).isInstanceOf(TypedValue.Map.class);
        });
        assertThat(row.getFirst().groups()[1]).isNotNull();
        assertThat(address.getFirst().groups()[0]).isInstanceOfSatisfying(TypedValue.Map.class, record ->
                assertThat(record.get(TypedValue.of("city"))).isEqualTo(TypedValue.of("Leeds")));
        assertThat(address.getFirst().groups()[1]).isEqualTo(TypedValue.of("Leeds"));
    }

    @Test
    void routesThroughOneStructAskForEachMemberTheyGoOnBy() {
        final byte[] file = profiles();
        final ParquetReader reader = new ParquetReader(List.of(
                new Pick(Route.parse("profile.home"), Projection.whole(List.of("number")), false),
                new Pick(Route.parse("profile.city"), Projection.whole(List.of()), false)));

        final List<Read> reads = ParquetFiles.read(reader.open(file, 0, file.length), 1);

        // The struct's members in the file's order: city, then home
        assertThat(reads).extracting(Read::answer).containsExactly(1, 0, Records.END);
        assertThat(reads.get(1).groups()).containsExactly(null, integer(5));
    }

    @Test
    void aListIsAskedForWhole() {
        final Projection fields = Projection.record(List.of("orders"),
                Map.of("orders", Projection.members(Map.of("sku", Projection.WHOLE))));
        final byte[] file = people();

        final List<Read> reads = ParquetFiles.read(ParquetFiles.readerOf(Route.ROOT, fields)
                .open(file, 0, file.length), 1);

        assertThat(reads.getFirst().groups()[1]).isInstanceOfSatisfying(TypedValue.List.class, orders ->
                assertThat(((TypedValue.Map) orders.get(0)).get(TypedValue.of("qty"))).isEqualTo(integer(2)));
    }

    private static TypedValue.Map map(final String key, final TypedValue value) {
        final TypedValue.Map map = new TypedValue.Map();
        map.put(TypedValue.of(key), value);
        return map;
    }

    private static TypedValue integer(final long value) {
        return new TypedValue.Integer(value);
    }

    @Test
    void theCitiesAreRowsAndTheirColumnsTheFields() throws IOException {
        final byte[] file = Files.readAllBytes(CITIES);

        final List<Read> reads = ParquetFiles.read(file, "", "city", "population", "id");

        assertThat(reads).extracting(Read::answer)
                .containsExactly(Records.RECORD, Records.RECORD, Records.RECORD, Records.END);
        assertThat(reads.get(0).groups()).containsExactly(null, TypedValue.of("London"), integer(8_900_000),
                integer(1));
        assertThat(reads.get(2).groups()).containsExactly(null, TypedValue.of("Berlin"), integer(3_700_000),
                integer(3));
        // A pick that reads no record is given no group 0, and no bytes are a row's own
        // (ruling 2), so no place
        assertThat(reads).extracting(Read::start, Read::end)
                .containsOnly(tuple(Records.NOWHERE, Records.NOWHERE));
    }

    @Test
    void aFileWithinALargerRegionIsReadWhereItLies() throws IOException {
        final byte[] file = Files.readAllBytes(CITIES);
        final byte[] buffer = new byte[file.length + 7];
        System.arraycopy(file, 0, buffer, 3, file.length);

        final Records records = ParquetFiles.readerOf(Route.ROOT, Projection.whole(List.of("city")))
                .open(buffer, 3, 3 + file.length);
        final TypedValue[] groups = new TypedValue[2];

        assertThat(records.next(groups)).isEqualTo(Records.RECORD);
        assertThat(groups[1]).isEqualTo(TypedValue.of("London"));
        records.close();
    }

    @Test
    void aNullOrAMissingColumnIsAnAbsentField() {
        assertThat(ParquetFiles.records(people(), "", "name", "nickname", "id"))
                .containsExactly(Arrays.asList(null, TypedValue.of("Ann"), null, integer(1)),
                        Arrays.asList(null, null, null, integer(2)),
                        Arrays.asList(null, TypedValue.of("Cy"), null, integer(3)));
    }

    @Test
    void aTemplateReadingNoColumnTheFileHasHasARecordForEachRow() {
        assertThat(ParquetFiles.records(people(), "", "nickname")).hasSize(3)
                .allSatisfy(groups -> assertThat(groups).containsOnlyNulls());
        assertThat(ParquetFiles.records(people(), "")).hasSize(3);
    }

    @Test
    void aStructIsAMapAndAListOfStructsAListOfMaps() {
        final List<List<TypedValue>> records = ParquetFiles.records(people(), "", "address", "orders");

        final TypedValue.Map address = new TypedValue.Map();
        address.put(TypedValue.of("city"), TypedValue.of("Leeds"));
        assertThat(records.get(0).get(1)).isEqualTo(address);
        assertThat(records.get(0).get(2)).isInstanceOfSatisfying(TypedValue.List.class, orders -> {
            assertThat(orders.size()).isEqualTo(2);
            assertThat(((TypedValue.Map) orders.get(1)).get(TypedValue.of("qty"))).isEqualTo(integer(5));
        });
        assertThat(records.get(1).get(1)).isNull();
        assertThat(records.get(1).get(2)).as("a list that is null is absent, not empty").isNull();
    }

    @Test
    void aRouteReachesWithinEachRowAsJsonsDoes() {
        // PQ1: each order of each person, its members the fields
        assertThat(ParquetFiles.records(people(), "orders[*]", "sku", "qty"))
                .containsExactly(Arrays.asList(null, TypedValue.of("a1"), integer(2)),
                        Arrays.asList(null, TypedValue.of("b2"), integer(5)),
                        Arrays.asList(null, TypedValue.of("c3"), integer(1)));
        assertThat(ParquetFiles.records(people(), "orders[1]", "sku")).extracting(groups -> groups.get(1))
                .containsExactly(TypedValue.of("b2"));
        assertThat(ParquetFiles.records(people(), "address", "city")).extracting(groups -> groups.get(1))
                .as("the row without an address has no record")
                .containsExactly(TypedValue.of("Leeds"));
        assertThat(ParquetFiles.records(people(), "orders[*].sku")).as("a record that is no struct")
                .hasSize(3);
    }

    @Test
    void aRouteThatReachesNothingGivesNoRecords() {
        assertThat(ParquetFiles.read(people(), "missing[*]", "a")).extracting(Read::answer)
                .containsExactly(Records.END);
        assertThat(ParquetFiles.records(people(), "name.first", "a")).as("a string is no struct").isEmpty();
        assertThat(ParquetFiles.records(people(), "orders[5]", "sku")).isEmpty();
    }

    @Test
    void onlyTheColumnsReadAreDecoded() throws IOException {
        // A page header in the name column, broken: reading round it is untroubled, and reading
        // it is the file unreadable where the reading is (PQ3)
        final byte[] file = people();
        final ColumnChunkMetaData name;
        try (ParquetFileReader reader = new ParquetBuffer(file, 0, file.length).open()) {
            name = reader.getFooter().getBlocks().get(0).getColumns().get(1);
        }
        assertThat(name.getPath().toDotString()).isEqualTo("name");
        for (int i = 0; i < 4; i++) {
            file[(int) name.getStartingPos() + i] = (byte) 0xFF;
        }

        assertThat(ParquetFiles.records(file, "", "id")).hasSize(3);
        assertThat(ParquetFiles.records(file, "orders[*]", "sku")).hasSize(3);
        final List<Read> reads = ParquetFiles.read(file, "", "id", "name");
        assertThat(reads).extracting(Read::answer).containsExactly(Records.UNREADABLE, Records.END);
        assertThat(reads.get(0).problem()).startsWith("the content cannot be read as Parquet: ");
    }

    @Test
    void bytesThatAreNoParquetFileAreUnreadableOnceAndThenTheEnd() {
        final byte[] notParquet = "{\"id\": 1}".getBytes(StandardCharsets.UTF_8);

        final List<Read> reads = ParquetFiles.read(notParquet, "", "id");

        assertThat(reads).extracting(Read::answer).containsExactly(Records.UNREADABLE, Records.END);
        assertThat(reads.get(0).problem())
                .startsWith("the content cannot be read as Parquet: the content is not a Parquet file");
        assertThat(reads.get(0).groups()).containsOnlyNulls();
    }

    @Test
    void aLinkageErrorIsUnreadableNotThrownThroughTheLevel() {
        // As snappy-java's native library failing to load is, the second time it is asked for
        final byte[] file = people();
        final ParquetBuffer failing = new ParquetBuffer(file, 0, file.length) {
            @Override
            ParquetFileReader open() {
                throw new NoClassDefFoundError("Could not initialize class org.xerial.snappy.Snappy");
            }
        };
        final Records records = new ParquetRecords(failing, Routes.of(List.of(Route.ROOT)),
                new Projection[]{Projection.whole(List.of("id"))});
        final TypedValue[] groups = new TypedValue[2];

        assertThat(records.next(groups)).isEqualTo(Records.UNREADABLE);
        assertThat(records.problem()).isEqualTo("the content cannot be read as Parquet: "
                                                + "Could not initialize class org.xerial.snappy.Snappy");
        assertThat(records.next(groups)).isEqualTo(Records.END);
        records.close();
    }

    @Test
    void aFileTruncatedIsUnreadable() {
        final byte[] file = people();
        final byte[] truncated = Arrays.copyOf(file, file.length - 20);

        assertThat(ParquetFiles.read(truncated, "", "id")).extracting(Read::answer)
                .containsExactly(Records.UNREADABLE, Records.END);
    }

    @Test
    void theRowGroupsAreReadInTurn() {
        final MessageType numbers = ParquetFiles.schema("message n { required int64 n; }");
        @SuppressWarnings("unchecked")
        final Consumer<Group>[] rows = new Consumer[5000];
        for (int i = 0; i < rows.length; i++) {
            final long n = i;
            rows[i] = row -> row.append("n", n);
        }
        final byte[] file = ParquetFiles.write(numbers, CompressionCodecName.UNCOMPRESSED, 4096, rows);

        final List<List<TypedValue>> records = ParquetFiles.records(file, "", "n");

        assertThat(records).hasSize(5000);
        assertThat(records).extracting(groups -> groups.get(1)).startsWith(integer(0), integer(1))
                .endsWith(integer(4999));
        assertThat(blocks(file)).as("the file has several row groups").isGreaterThan(1);
    }

    /// A bad page ends the reading after the rows before it (PQ3): the row groups before the one it
    /// is in are read whole, and then the reading is unreadable, once.
    @Test
    void aBadPageInALaterRowGroupComesAfterTheRowsBeforeIt() throws IOException {
        final MessageType numbers = ParquetFiles.schema("message n { required int64 n; }");
        @SuppressWarnings("unchecked")
        final Consumer<Group>[] rows = new Consumer[5000];
        for (int i = 0; i < rows.length; i++) {
            final long n = i;
            rows[i] = row -> row.append("n", n);
        }
        final byte[] file = ParquetFiles.write(numbers, CompressionCodecName.UNCOMPRESSED, 4096, rows);
        final long before;
        final ColumnChunkMetaData last;
        try (ParquetFileReader reader = new ParquetBuffer(file, 0, file.length).open()) {
            final List<BlockMetaData> blocks = reader.getFooter().getBlocks();
            assertThat(blocks).as("the file has several row groups").hasSizeGreaterThan(1);
            before = blocks.subList(0, blocks.size() - 1).stream().mapToLong(BlockMetaData::getRowCount).sum();
            last = blocks.getLast().getColumns().getFirst();
        }
        for (int i = 0; i < 4; i++) {
            file[(int) last.getStartingPos() + i] = (byte) 0xFF;
        }

        final List<Read> reads = ParquetFiles.read(file, "", "n");

        assertThat(reads).hasSize((int) before + 2);
        assertThat(reads.subList(0, (int) before)).extracting(Read::answer).containsOnly(Records.RECORD);
        assertThat(reads.get((int) before - 1).groups()[1]).isEqualTo(integer(before - 1));
        assertThat(reads.subList((int) before, reads.size())).extracting(Read::answer)
                .containsExactly(Records.UNREADABLE, Records.END);
    }

    @ParameterizedTest
    @EnumSource(value = CompressionCodecName.class, names = {"SNAPPY", "GZIP", "ZSTD", "LZ4_RAW"})
    void eachCodecRuledIsRead(final CompressionCodecName codec) {
        final MessageType text = ParquetFiles.schema("message t { required binary line (STRING); }");
        final String line = "the same words again and again, ".repeat(20);
        final byte[] file = ParquetFiles.write(text, codec, 1 << 20,
                row -> row.append("line", line), row -> row.append("line", line + "!"));

        assertThat(ParquetFiles.records(file, "", "line")).extracting(groups -> groups.get(1))
                .containsExactly(TypedValue.of(line), TypedValue.of(line + "!"));
    }

    @Test
    void twoReadingsOfOneReaderHoldTheirOwnPlaces() throws IOException {
        final byte[] file = Files.readAllBytes(CITIES);
        final ParquetReader reader = ParquetFiles.readerOf(Route.ROOT, Projection.whole(List.of("id")));
        final Records outer = reader.open(file, 0, file.length);
        final Records inner = reader.open(file, 0, file.length);
        final TypedValue[] groups = new TypedValue[2];

        outer.next(groups);
        inner.next(groups);
        inner.next(groups);
        assertThat(outer.next(groups)).isEqualTo(Records.RECORD);
        assertThat(groups[1]).isEqualTo(integer(2));
        outer.close();
        inner.close();
    }

    private static int blocks(final byte[] file) {
        try (ParquetFileReader reader = new ParquetBuffer(file, 0, file.length).open()) {
            return reader.getRowGroups().size();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
