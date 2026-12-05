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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.engine.fixture.EngineHarness;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/// Binary formats read from the end (design 50 §13, S17): a configuration finds the end with
/// `size`, works out a place with `subtract`, jumps there with `slice`, reads what lies there by
/// handing the slice to a byte mode whose sequence `read`s it, and jumps back the same way. The
/// file is captured whole into a stream, held in memory, which 0c's dispatch reads where it lies:
/// by a byte template the document hands its input to, and by the document itself, the input a
/// stream root (design 50 §15, step 2b), each scenario run both ways. Each input is built here,
/// byte by byte, as its format spells it.
class TestFormatsReadFromTheEnd {

    // The document hands the whole input to the file's mode, whose one template captures it
    private static final String PROJECT = """
            {"name": "from_the_end", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "file"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "file", "mode": "file", "encoding": "raw",
               "declarations": [DECLARATIONS],
               "match": {"regex": {"pattern": "(?s).+"}},
               "captures": [{"name": "file", "select": {"group": 0}}],
               "body": BODY},
              TEMPLATES
             ]}
            """;

    // The document holds the whole input as a stream and runs the file's body itself (Q-P8)
    private static final String STREAM_ROOT = """
            {"name": "from_the_end", "version": 5,
             "source": {"buffer_size": 4096, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
               "declarations": [DECLARATIONS],
               "captures": [{"name": "file", "select": {"group": 0}}],
               "body": BODY},
              TEMPLATES
             ]}
            """;

    // E1: records, a dictionary, and the dictionary's offset as the file's last 8 bytes
    private static final String TRAILER_BODY = """
            [{"subtract": {"select": [{"parts": [{"size": {"of": "file"}}]}, {"parts": [{"text": "8"}]}],
               "name": "at"}},
             {"apply-templates": {"select": {"parts": [{"slice": {"of": "file",
               "from": {"parts": [{"capture": {"var_id": "at"}}]}, "length": 8}}]}, "mode": "trailer"}}]""";

    private static final String TRAILER_TEMPLATES = """
            {"id": "00000000-0000-0000-0000-000000000003", "name": "trailer", "mode": "trailer", "encoding": "raw",
             "declarations": [{"name": "length", "type": "scalar"}],
             "match": {"parts": [{"read": {"as": "int64le", "label": "off"}}]},
             "body": [
              {"subtract": {"select": [{"parts": [{"capture": {"var_id": "at"}}]},
                {"parts": [{"capture": {"label": "off"}}]}], "name": "length"}},
              {"apply-templates": {"select": {"parts": [{"slice": {"of": "file",
                "from": {"parts": [{"capture": {"label": "off"}}]},
                "length": {"parts": [{"capture": {"var_id": "length"}}]}}}]}, "mode": "dictionary"}},
              {"apply-templates": {"select": {"parts": [{"slice": {"of": "file", "from": 0,
                "length": {"parts": [{"capture": {"label": "off"}}]}}}]}, "mode": "records"}}]},
            {"id": "00000000-0000-0000-0000-000000000004", "name": "entry", "mode": "dictionary",
             "match": {"regex": {"pattern": "([^=\\\\n]*)=([^\\\\n]*)\\\\n"}},
             "body": [{"value-of": {"parts": [{"text": "entry "}, {"capture": {"group": 1}}, {"text": " is "},
               {"capture": {"group": 2}}, {"text": "\\n"}]}}]},
            {"id": "00000000-0000-0000-0000-000000000005", "name": "record", "mode": "records",
             "match": {"regex": {"pattern": "([^\\\\n]*)\\\\n"}},
             "body": [{"value-of": {"parts": [{"text": "record "}, {"capture": {"group": 1}}, {"text": "\\n"}]}}]}""";

    private static final String TRAILER_DECLARATIONS = """
            {"name": "file", "type": "stream"}, {"name": "at", "type": "scalar"}""";

    @ParameterizedTest
    @EnumSource(Root.class)
    void e1ATrailerLongSaysWhereTheDictionaryIs(final Root root) {
        final byte[] records = ascii("alpha\nbeta\ngamma\n");
        final byte[] dictionary = ascii("name=demo\nversion=3\n");
        final byte[] file = concat(records, dictionary, int64le(records.length));

        final EngineHarness.Outcome outcome = run(root, TRAILER_DECLARATIONS, TRAILER_BODY, TRAILER_TEMPLATES, file);

        assertThat(outcome.messages()).isEmpty();
        assertThat(text(outcome)).isEqualTo("""
                entry name is demo
                entry version is 3
                record alpha
                record beta
                record gamma
                """);
    }

    // E2: fixed-width rows whose fields are said only by the dictionary after them, each line a
    // field's name, offset and width. The dictionary is read first, into the document's declared
    // list and maps from the template it is dispatched to (G2), and the rows are then cut by them
    private static final String DICTIONARY_DECLARATIONS = """
            {"name": "file", "type": "stream"}, {"name": "at", "type": "scalar"},
            {"name": "names", "type": "list"}, {"name": "widths", "type": "list"},
            {"name": "offset_of", "type": "map"}, {"name": "width_of", "type": "map"},
            {"name": "row_width", "type": "scalar"}""";

    private static final String DICTIONARY_TEMPLATES = """
            {"id": "00000000-0000-0000-0000-000000000003", "name": "trailer", "mode": "trailer", "encoding": "raw",
             "declarations": [{"name": "length", "type": "scalar"}],
             "match": {"parts": [{"read": {"as": "int64le", "label": "off"}}]},
             "body": [
              {"subtract": {"select": [{"parts": [{"capture": {"var_id": "at"}}]},
                {"parts": [{"capture": {"label": "off"}}]}], "name": "length"}},
              {"apply-templates": {"select": {"parts": [{"slice": {"of": "file",
                "from": {"parts": [{"capture": {"label": "off"}}]},
                "length": {"parts": [{"capture": {"var_id": "length"}}]}}}]}, "mode": "dictionary"}},
              {"variable": {"name": "row_width", "body": [{"value-of": {"parts": [{"sum": {"of": "widths"}}]}}]}},
              {"apply-templates": {"select": {"parts": [{"slice": {"of": "file", "from": 0,
                "length": {"parts": [{"capture": {"label": "off"}}]}}}]}, "mode": "rows"}}]},
            {"id": "00000000-0000-0000-0000-000000000004", "name": "field", "mode": "dictionary",
             "match": {"regex": {"pattern": "([^,\\n]*),([0-9]+),([0-9]+)\\n"}},
             "captures": [{"name": "names", "select": {"group": 1}},
              {"name": "widths", "select": {"group": 3}},
              {"name": "offset_of", "select": {"key-value": {"key_ref": {"parts": [{"capture": {"group": 1}}]},
                "value_ref": {"parts": [{"capture": {"group": 2}}]}}}},
              {"name": "width_of", "select": {"key-value": {"key_ref": {"parts": [{"capture": {"group": 1}}]},
                "value_ref": {"parts": [{"capture": {"group": 3}}]}}}}],
             "body": []},
            {"id": "00000000-0000-0000-0000-000000000005", "name": "row", "mode": "rows", "encoding": "raw",
             "declarations": [{"name": "row", "type": "stream"}],
             "match": {"parts": [{"take": {"length": {"var": "row_width"}}}]},
             "captures": [{"name": "row", "select": {"group": 0}}],
             "body": [
              {"for-each": {"select": "names", "as": "name", "body": [
               {"value-of": {"parts": [{"capture": {"var_id": "name"}}, {"text": "="}]}},
               {"apply-templates": {"select": {"parts": [{"slice": {"of": "row",
                 "from": {"parts": [{"get": {"of": "offset_of", "key": {"parts": [{"capture": {"var_id": "name"}}]}}}]},
                 "length": {"parts": [{"get": {"of": "width_of",
                   "key": {"parts": [{"capture": {"var_id": "name"}}]}}}]}}}]}, "mode": "cell"}}]}},
              {"value-of": {"parts": [{"text": "\\n"}]}}]},
            {"id": "00000000-0000-0000-0000-000000000006", "name": "cell", "mode": "cell",
             "match": {"regex": {"pattern": "(?s)(.*[^ ]) *"}},
             "body": [{"value-of": {"parts": [{"capture": {"group": 1}}, {"text": ";"}]}}]}""";

    @ParameterizedTest
    @EnumSource(Root.class)
    void e2ADictionaryAtTheEndSaysHowTheRowsAtTheStartAreRead(final Root root) {
        final byte[] rows = ascii("alice  042bob    007");
        final byte[] dictionary = ascii("name,0,7\nage,7,3\n");
        final byte[] file = concat(rows, dictionary, int64le(rows.length));

        final EngineHarness.Outcome outcome = run(root, DICTIONARY_DECLARATIONS, TRAILER_BODY, DICTIONARY_TEMPLATES,
                file);

        assertThat(outcome.messages()).isEmpty();
        assertThat(text(outcome)).isEqualTo("""
                name=alice;age=042;
                name=bob;age=007;
                """);
    }

    // E3, E4: a JPEG's segments walked by their lengths, which count their own two bytes (S16),
    // to the APP1 that holds EXIF; its TIFF header says the byte order, one mode for each
    private static final String JPEG_BODY = """
            [{"apply-templates": {"select": {"parts": [{"slice": {"of": "file", "from": 2}}]},
              "mode": "segments"}}]""";

    private static final String JPEG_DECLARATIONS = """
            {"name": "file", "type": "stream"}""";

    @ParameterizedTest
    @EnumSource(Root.class)
    void e3ExifIsReadThroughItsOffsetsInALittleEndianFile(final Root root) {
        final EngineHarness.Outcome outcome = run(root, JPEG_DECLARATIONS, JPEG_BODY, exifTemplates(),
                jpeg(ByteOrder.LITTLE_ENDIAN, 0, MAKE_AT));

        assertThat(outcome.messages()).isEmpty();
        assertThat(text(outcome)).isEqualTo("""
                Make Canon
                Model EOS
                DateTimeOriginal 2026:12:04 10:00:00
                """);
    }

    @ParameterizedTest
    @EnumSource(Root.class)
    void e4ExifIsReadThroughItsOffsetsInABigEndianFile(final Root root) {
        final EngineHarness.Outcome outcome = run(root, JPEG_DECLARATIONS, JPEG_BODY, exifTemplates(),
                jpeg(ByteOrder.BIG_ENDIAN, 0, MAKE_AT));

        assertThat(outcome.messages()).isEmpty();
        assertThat(text(outcome)).isEqualTo("""
                Make Canon
                Model EOS
                DateTimeOriginal 2026:12:04 10:00:00
                """);
    }

    // E5: a ZIP's end record lies behind a comment of any length up to 65,535 bytes, so the last
    // 65,557 bytes at most are searched for its signature, and the last found wins
    private static final String ZIP_DECLARATIONS = """
            {"name": "file", "type": "stream"}, {"name": "tail", "type": "scalar"},
            {"name": "directory_at", "type": "scalar"}, {"name": "directory_size", "type": "scalar"}""";

    private static final String ZIP_BODY = """
            [{"choose": {"when": [{"test": {"gt": {
                "left": {"ref": {"parts": [{"size": {"of": "file"}}]}, "as": "integer"},
                "right": {"value": 65557}}},
               "body": [{"subtract": {"select": [{"parts": [{"size": {"of": "file"}}]}, {"parts": [{"text": "65557"}]}],
                 "name": "tail"}}]}],
              "otherwise": [{"variable": {"name": "tail", "body": [{"text": "0"}]}}]}},
             {"apply-templates": {"select": {"parts": [{"slice": {"of": "file",
               "from": {"parts": [{"capture": {"var_id": "tail"}}]}}}]}, "mode": "search"}},
             {"apply-templates": {"select": {"parts": [{"slice": {"of": "file",
               "from": {"parts": [{"capture": {"var_id": "directory_at"}}]},
               "length": {"parts": [{"capture": {"var_id": "directory_size"}}]}}}]}, "mode": "directory"}}]""";

    @ParameterizedTest
    @EnumSource(Root.class)
    void e5AZipsCentralDirectoryIsFoundFromItsEnd(final Root root) throws IOException {
        final EngineHarness.Outcome outcome = run(root, ZIP_DECLARATIONS, ZIP_BODY, zipTemplates(), zip());

        assertThat(outcome.messages()).isEmpty();
        assertThat(text(outcome)).isEqualTo("""
                entry a.txt of 5 bytes, at 0
                  its local header is in place
                entry b/c.txt of 6 bytes, at 40
                  its local header is in place
                entry d.bin of 3 bytes, at 83
                  its local header is in place
                """);
    }

    @ParameterizedTest
    @EnumSource(Root.class)
    void e7aAnIfdThatPointsAtItselfEndsAtTheDepthLimit(final Root root) {
        // IFD0's next IFD is IFD0: the chain loops, and apply-templates' depth limit ends it
        final EngineHarness.Outcome outcome = run(root, JPEG_DECLARATIONS, JPEG_BODY, exifTemplates(),
                jpeg(ByteOrder.LITTLE_ENDIAN, IFD0_AT, MAKE_AT));

        // Each turn of the loop is two levels, the IFD and its next, from four levels down where a
        // byte template captured the file: 30 turns reach the default depth of 64, and the chain
        // stops there, saying so (S19). Two IFDs stand at the limit, the looping IFD0 and the EXIF
        // IFD its pointer entry leads to, and each says so for both its dispatches. Where the
        // document holds the file, the chain starts a level higher, and the limit falls between
        // the turns: the two templates that lead to an IFD say so instead
        final String said = "Error\tTemplate '%s' reached apply-templates' max_depth of 64 dispatching to "
                            + "mode '%s': what it would have dispatched is not read";
        if (root == Root.CAPTURED) {
            assertThat(outcome.messages()).extracting(EngineHarness.Message::toString).containsExactly(
                    said.formatted("ifd_le", "entries_le"), said.formatted("ifd_le", "next_le"),
                    said.formatted("ifd_le", "entries_le"), said.formatted("ifd_le", "next_le"));
        } else {
            assertThat(outcome.messages()).extracting(EngineHarness.Message::toString).containsExactly(
                    said.formatted("exif_ifd_le", "ifd_le"), said.formatted("next_le", "ifd_le"));
        }
        assertThat(text(outcome).split("Make Canon", -1).length - 1).isEqualTo(root == Root.CAPTURED ? 30 : 31);
        assertThat(text(outcome)).startsWith("""
                Make Canon
                Model EOS
                DateTimeOriginal 2026:12:04 10:00:00
                Make Canon
                """);
    }

    @ParameterizedTest
    @EnumSource(Root.class)
    void e7bAnOffsetPastTheEndEndsTheRunSayingSo(final Root root) {
        final EngineHarness.Outcome outcome = run(root, JPEG_DECLARATIONS, JPEG_BODY, exifTemplates(),
                jpeg(ByteOrder.LITTLE_ENDIAN, 0, 1000));

        // What the value-of wrote before its read was refused stands, as a run's output does
        assertThat(text(outcome)).isEqualTo("Make ");
        assertThat(outcome.messages()).extracting(EngineHarness.Message::toString).containsExactly(
                "Fatal\tReading a stream: A stream of " + (DATE_AT + 20) + " bytes has no slice of 5 bytes from byte "
                + "1000");
    }

    @ParameterizedTest
    @EnumSource(Root.class)
    void e7cADirectoryLargerThanItsFileEndsTheRunSayingSo(final Root root) throws IOException {
        final byte[] file = zip();
        // The end record's directory size, 12 bytes into it, made larger than the file
        final int end = file.length - 22 - COMMENT.length();
        ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN).putInt(end + 12, 100_000);

        final EngineHarness.Outcome outcome = run(root, ZIP_DECLARATIONS, ZIP_BODY, zipTemplates(), file);

        assertThat(text(outcome)).isEmpty();
        assertThat(outcome.messages()).extracting(EngineHarness.Message::toString).containsExactly(
                "Fatal\tReading a stream: A stream of " + file.length + " bytes has no slice of 100000 bytes from "
                + "byte " + ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN).getInt(end + 16));
    }

    private static final String COMMENT = "twenty-byte comment!";

    /// Three stored entries and a comment, as `java.util.zip` writes them.
    private static byte[] zip() throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.setMethod(ZipOutputStream.STORED);
            stored(zip, "a.txt", ascii("hello"));
            stored(zip, "b/c.txt", ascii("world!"));
            stored(zip, "d.bin", bytes(0, 0xFF, 7));
            zip.setComment(COMMENT);
        }
        return bytes.toByteArray();
    }

    private static void stored(final ZipOutputStream zip, final String name, final byte[] content) throws IOException {
        final ZipEntry entry = new ZipEntry(name);
        final CRC32 crc = new CRC32();
        crc.update(content);
        entry.setSize(content.length);
        entry.setCompressedSize(content.length);
        entry.setCrc(crc.getValue());
        zip.putNextEntry(entry);
        zip.write(content);
        zip.closeEntry();
    }

    /// The end record's search, the central directory's entries, and each entry's local header.
    private static String zipTemplates() {
        return String.join(",",
                template("end", "search", """
                        {"parts": [{"pattern": {"tag": "PK\\u0005\\u0006"}}, {"read": "uint16le"}, {"read": "uint16le"},
                          {"read": "uint16le"}, {"read": "uint16le"}, {"read": {"as": "uint32le", "label": "size"}},
                          {"read": {"as": "uint32le", "label": "at"}}, {"read": {"as": "uint16le", "label": "comment"}},
                          {"take": {"length": {"label": "comment"}}}]}""", """
                        "captures": [{"name": "directory_at", "select": {"label": "at"}},
                          {"name": "directory_size", "select": {"label": "size"}}],""", "[]"),
                template("byte", "search", "{\"parts\": [{\"take\": 1}]}", "", "[]"),
                template("entry", "directory", """
                        {"parts": [{"pattern": {"tag": "PK\\u0001\\u0002"}}, {"read": "uint16le"}, {"read": "uint16le"},
                          {"read": "uint16le"}, {"read": "uint16le"}, {"read": "uint16le"}, {"read": "uint16le"},
                          {"read": "uint32le"}, {"read": "uint32le"}, {"read": {"as": "uint32le", "label": "size"}},
                          {"read": {"as": "uint16le", "label": "name_length"}},
                          {"read": {"as": "uint16le", "label": "extra_length"}},
                          {"read": {"as": "uint16le", "label": "comment_length"}}, {"read": "uint16le"},
                          {"read": "uint16le"}, {"read": "uint32le"}, {"read": {"as": "uint32le", "label": "local"}},
                          {"take": {"length": {"label": "name_length"}, "label": "name"}},
                          {"take": {"length": {"label": "extra_length"}}},
                          {"take": {"length": {"label": "comment_length"}}}]}""", "", """
                        [{"value-of": {"parts": [{"text": "entry "}, {"capture": {"label": "name"}}, {"text": " of "},
                           {"capture": {"label": "size"}}, {"text": " bytes, at "}, {"capture": {"label": "local"}},
                           {"text": "\\n"}]}},
                         {"apply-templates": {"select": {"parts": [{"slice": {"of": "file",
                           "from": {"parts": [{"capture": {"label": "local"}}]}, "length": 30}}]},
                           "mode": "local"}}]"""),
                template("local", "local", """
                        {"parts": [{"pattern": {"tag": "PK\\u0003\\u0004"}}, {"take": 26}]}""", "", """
                        [{"value-of": {"parts": [{"text": "  its local header is in place\\n"}]}}]"""));
    }

    // Where in the TIFF data each part lies: the header, IFD0's three entries, the EXIF IFD's one,
    // then the two values too long to lie in an entry
    private static final int IFD0_AT = 8;
    private static final int EXIF_IFD_AT = IFD0_AT + 2 + 3 * 12 + 4;
    private static final int MAKE_AT = EXIF_IFD_AT + 2 + 12 + 4;
    private static final int DATE_AT = MAKE_AT + 6;

    /// A JPEG of SOI, APP0, an APP1 holding EXIF, and a scan, in the byte order given.
    ///
    /// @param order  the TIFF data's byte order
    /// @param next   where IFD0 says the next IFD is, 0 for none
    /// @param makeAt where the Make entry says its value is
    private static byte[] jpeg(final ByteOrder order, final int next, final int makeAt) {
        final ByteBuffer tiff = ByteBuffer.allocate(DATE_AT + 20).order(order);
        tiff.put(ascii(order == ByteOrder.LITTLE_ENDIAN ? "II" : "MM")).putShort((short) 42).putInt(IFD0_AT);
        tiff.putShort((short) 3);
        entry(tiff, 271, 2, 6).putInt(makeAt);
        entry(tiff, 272, 2, 4).put(ascii("EOS\0"));
        entry(tiff, 34665, 4, 1).putInt(EXIF_IFD_AT);
        tiff.putInt(next);
        tiff.putShort((short) 1);
        entry(tiff, 36867, 2, 20).putInt(DATE_AT);
        tiff.putInt(0);
        tiff.put(ascii("Canon\0")).put(ascii("2026:12:04 10:00:00\0"));
        final byte[] exif = concat(ascii("Exif\0\0"), tiff.array());
        return concat(bytes(0xFF, 0xD8),
                segment(0xE0, concat(ascii("JFIF\0"), bytes(1, 1, 0, 0, 1, 0, 1, 0, 0))),
                segment(0xE1, exif),
                segment(0xDA, bytes(1, 1, 0, 0, 63, 0)), bytes(0x12, 0x34, 0xFF, 0x00, 0x56), bytes(0xFF, 0xD9));
    }

    // An IFD entry's tag, type and count, its value or offset for the caller to put
    private static ByteBuffer entry(final ByteBuffer tiff, final int tag, final int type, final int count) {
        return tiff.putShort((short) tag).putShort((short) type).putInt(count);
    }

    // A marker and its payload, the length big-endian and counting its own two bytes
    private static byte[] segment(final int marker, final byte[] payload) {
        return concat(bytes(0xFF, marker), ByteBuffer.allocate(2).putShort((short) (payload.length + 2)).array(),
                payload);
    }

    /// The templates that walk a JPEG to its EXIF values, the TIFF modes once for each byte order.
    private static String exifTemplates() {
        final StringBuilder templates = new StringBuilder();
        // The scan runs to the end: what follows its header is entropy-coded, not segments
        templates.append(template("scan", "segments", "{\"regex\": {\"pattern\": \"\\\\xFF\\\\xDA(?s).*\"}}", "",
                "[]"));
        templates.append(',').append(template("segment", "segments", """
                {"parts": [{"pattern": {"tag": "\\u00ff"}}, {"read": {"as": "uint8", "label": "marker"}},
                  {"read": {"as": "uint16be", "label": "len"}},
                  {"take": {"length": {"label": "len", "minus": 2}, "label": "payload"}}]}""", "", """
                [{"apply-templates": {"select": {"parts": [{"capture": {"label": "payload"}}]}, "mode": "app"}}]"""));
        templates.append(',').append(template("exif", "app",
                "{\"regex\": {\"pattern\": \"Exif\\\\x00\\\\x00((?s).*)\"}}", """
                "declarations": [{"name": "tiff", "type": "stream"}],
                "captures": [{"name": "tiff", "select": {"group": 1}}],""", """
                [{"apply-templates": {"select": {"parts": [{"capture": {"var_id": "tiff"}}]}, "mode": "tiff"}}]"""));
        templates.append(',').append(template("other_app", "app", "{\"regex\": {\"pattern\": \"(?s).+\"}}", "",
                "[]"));
        for (final ByteOrder order : new ByteOrder[]{ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN}) {
            final String o = order == ByteOrder.LITTLE_ENDIAN ? "le" : "be";
            templates.append(',').append(template("header_" + o, "tiff", ("""
                    {"parts": [{"pattern": {"tag": "%s"}}, {"read": "uint16%s"},
                      {"read": {"as": "uint32%s", "label": "ifd"}},
                      {"pattern": {"take_while": "[\\\\x00-\\\\xff]", "min": 0}}]}""").formatted(
                    order == ByteOrder.LITTLE_ENDIAN ? "II" : "MM", o, o), "", ("""
                    [{"apply-templates": {"select": {"parts": [{"slice": {"of": "tiff",
                      "from": {"parts": [{"capture": {"label": "ifd"}}]}}}]}, "mode": "ifd_%s"}}]""").formatted(o)));
            // An IFD: its count, then the entries and the next IFD's offset, cut from what follows
            templates.append(',').append(template("ifd_" + o, "ifd_" + o, ("""
                    {"parts": [{"read": {"as": "uint16%s", "label": "count"}},
                      {"pattern": {"take_while": "[\\\\x00-\\\\xff]", "min": 0, "label": "rest"}}]}""").formatted(o),
                    """
                    "declarations": [{"name": "entries_%s", "type": "stream"}, {"name": "span_%s", "type": "scalar"},
                      {"name": "chars_%s", "type": "scalar"}],
                    "captures": [{"name": "entries_%s", "select": {"label": "rest"}}],""".formatted(o, o, o, o), ("""
                    [{"multiply": {"select": [{"parts": [{"capture": {"label": "count"}}]},
                       {"parts": [{"text": "12"}]}],
                       "name": "span_%s"}},
                     {"apply-templates": {"select": {"parts": [{"slice": {"of": "entries_%s", "from": 0,
                       "length": {"parts": [{"capture": {"var_id": "span_%s"}}]}}}]}, "mode": "entries_%s"}},
                     {"apply-templates": {"select": {"parts": [{"slice": {"of": "entries_%s",
                       "from": {"parts": [{"capture": {"var_id": "span_%s"}}]}, "length": 4}}]}, "mode": "next_%s"}}]"""
                    ).formatted(o, o, o, o, o, o, o)));
            // Entries by tag: a text value too long for its entry lies at an offset into the TIFF data
            templates.append(',').append(outOfLine("make_" + o, o, tag(271, order), "Make"));
            templates.append(',').append(outOfLine("date_" + o, o, tag(36867, order), "DateTimeOriginal"));
            templates.append(',').append(template("model_" + o, "entries_" + o, ("""
                    {"parts": [{"pattern": {"tag": "%s"}}, {"read": "uint16%s"},
                      {"read": {"as": "uint32%s", "label": "count"}},
                      {"take": {"length": {"label": "count", "minus": 1}, "label": "value"}},
                      {"seek": {"length": 12, "absolute": true}}]}""").formatted(tag(272, order), o, o), "", """
                    [{"value-of": {"parts": [{"text": "Model "}, {"capture": {"label": "value"}},
                      {"text": "\\n"}]}}]"""));
            templates.append(',').append(template("exif_ifd_" + o, "entries_" + o, ("""
                    {"parts": [{"pattern": {"tag": "%s"}}, {"read": "uint16%s"}, {"read": "uint32%s"},
                      {"read": {"as": "uint32%s", "label": "at"}}]}""").formatted(tag(34665, order), o, o, o), "", ("""
                    [{"apply-templates": {"select": {"parts": [{"slice": {"of": "tiff",
                      "from": {"parts": [{"capture": {"label": "at"}}]}}}]}, "mode": "ifd_%s"}}]""").formatted(o)));
            templates.append(',').append(template("other_entry_" + o, "entries_" + o, "{\"parts\": [{\"take\": 12}]}",
                    "", "[]"));
            templates.append(',').append(template("last_" + o, "next_" + o,
                    "{\"parts\": [{\"pattern\": {\"tag\": \"\\u0000\\u0000\\u0000\\u0000\"}}]}", "", "[]"));
            templates.append(',').append(template("next_" + o, "next_" + o, ("""
                    {"parts": [{"read": {"as": "uint32%s", "label": "at"}}]}""").formatted(o), "", ("""
                    [{"apply-templates": {"select": {"parts": [{"slice": {"of": "tiff",
                      "from": {"parts": [{"capture": {"label": "at"}}]}}}]}, "mode": "ifd_%s"}}]""").formatted(o)));
        }
        return templates.toString();
    }

    // A text entry whose value lies at an offset: its count less the NUL, read within a limit
    private static String outOfLine(final String name, final String order, final String tag, final String says) {
        return template(name, "entries_" + order, ("""
                {"parts": [{"pattern": {"tag": "%s"}}, {"read": "uint16%s"},
                  {"read": {"as": "uint32%s", "label": "count"}}, {"read": {"as": "uint32%s", "label": "at"}}]}"""
                ).formatted(tag, order, order, order), "", ("""
                [{"subtract": {"select": [{"parts": [{"capture": {"label": "count"}}]}, {"parts": [{"text": "1"}]}],
                   "name": "chars_%s"}},
                 {"value-of": {"parts": [{"text": "%s "}, {"bytes": {"of": {"parts": [{"slice": {"of": "tiff",
                   "from": {"parts": [{"capture": {"label": "at"}}]},
                   "length": {"parts": [{"capture": {"var_id": "chars_%s"}}]}}}]}, "limit": 64}},
                   {"text": "\\n"}]}}]""").formatted(order, says, order));
    }

    // A tag's two bytes in the byte order given, as a pattern's tag spells them
    private static String tag(final int tag, final ByteOrder order) {
        final byte[] bytes = ByteBuffer.allocate(2).order(order).putShort((short) tag).array();
        return "\\u%04x\\u%04x".formatted(bytes[0] & 0xFF, bytes[1] & 0xFF);
    }

    private static int templates;

    // A raw template: what it is called, its mode and match, any declarations and captures, its body
    private static String template(final String name,
                                   final String mode,
                                   final String match,
                                   final String extra,
                                   final String body) {
        return """
                {"id": "00000000-0000-0000-0001-%012d", "name": "%s", "mode": "%s", "encoding": "raw",
                 %s "match": %s, "body": %s}""".formatted(++templates, name, mode, extra, match, body);
    }

    private static byte[] bytes(final int... values) {
        final byte[] bytes = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            bytes[i] = (byte) values[i];
        }
        return bytes;
    }

    private static EngineHarness.Outcome run(final Root root,
                                             final String declarations,
                                             final String body,
                                             final String templates,
                                             final byte[] input) {
        final String project = (root == Root.CAPTURED ? PROJECT : STREAM_ROOT).replace("DECLARATIONS", declarations)
                .replace("BODY", body).replace("TEMPLATES", templates);
        if (root == Root.CAPTURED) {
            return EngineHarness.runProjectWholeBuffer(project, input);
        }
        // The stream root is run streamed, and captures its input, so it is copied to seek in
        // (design 50 Q-S1), which its first message says; the rest are the reading's
        final EngineHarness.Outcome outcome = EngineHarness.runProject(project, input);
        assertThat(outcome.messages()).first().isEqualTo(new EngineHarness.Message("Info", "Template 'source' "
                + "captures its input, or reads it more than once, and its input is read once in order: "
                + input.length + " bytes were copied to a temporary file for it"));
        return new EngineHarness.Outcome(outcome.output(),
                outcome.messages().subList(1, outcome.messages().size()));
    }

    private static String text(final EngineHarness.Outcome outcome) {
        return new String(outcome.output(), StandardCharsets.UTF_8);
    }

    private static byte[] ascii(final String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] int64le(final long value) {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array();
    }

    private static byte[] concat(final byte[]... parts) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (final byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    /// How the file reaches the configuration: captured by a byte template the document hands it
    /// to, or held by the document as a stream root.
    enum Root {
        CAPTURED,
        INPUT
    }
}
