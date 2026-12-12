/*
 * Copyright 2016-2026 Crown Copyright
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

package stroom.shapeshifter.engine;

import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.output.SaxEventSink;
import stroom.shapeshifter.engine.output.XmlByteSink;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// The instrumentation seam, and whether what it reports is true.
///
/// An interface nobody implements is easy to get wrong, because nothing notices. So this
/// implements one and checks the numbers: that a reported offset really points at the bytes that
/// matched, that a reported output range really contains what the template wrote, and that content
/// with no position in the input is reported as having none rather than as having a plausible one.
class InstrumentTest {

    private record Match(String template, String name, long offset, int length, int index, int depth) {

    }

    private record Capture(String name, String value, int index) {

    }

    private record Placed(long frame, String name, int contentOffset, int contentLength) {

    }

    private record Group(long frame, int index, String name, int contentOffset, int contentLength) {

    }

    private record Verdict(long parent, String templateId, boolean allowed) {

    }

    private record Wrote(long frame, int index, long offset, long length) {

    }

    private record SaidIn(long frame, String text) {

    }

    private record Output(int index, long offset, long length) {

    }

    private record UnitOutput(int index, long offset, long length, OutputSink.Unit unit) {

    }

    /// Keeps everything it is told, which is what an editor would do.
    private static final class Recorder implements Instrument {

        private final List<Match> matches = new ArrayList<>();
        private final List<Capture> captures = new ArrayList<>();
        private final List<Output> outputs = new ArrayList<>();
        private final List<UnitOutput> unitOutputs = new ArrayList<>();
        private final List<byte[]> unlocatable = new ArrayList<>();
        private final List<Frame> frames = new ArrayList<>();
        private final List<Long> captureFrames = new ArrayList<>();
        private final List<Placed> placed = new ArrayList<>();
        private final List<Group> groups = new ArrayList<>();
        private final List<Verdict> verdicts = new ArrayList<>();
        private final List<Wrote> wrote = new ArrayList<>();
        private final List<SaidIn> said = new ArrayList<>();
        private final List<Long> contentFrames = new ArrayList<>();
        private final List<Long> closed = new ArrayList<>();
        private final List<Attempt> tried = new ArrayList<>();
        private int attempts;

        @Override
        public void onMatch(final long frameId, final long parentFrameId, final String templateId,
                            final String templateName, final long inputOffset, final int inputLength,
                            final int contentOffset, final int contentLength, final int matchIndex,
                            final int depth) {
            matches.add(new Match(templateId, templateName, inputOffset, inputLength, matchIndex, depth));
            frames.add(new Frame(frameId, parentFrameId, templateName, contentOffset, contentLength));
        }

        @Override
        public void onCapture(final long frameId, final String templateId, final String name,
                              final TypedValue value, final int matchIndex, final int contentOffset,
                              final int contentLength) {
            captures.add(new Capture(name, value.asString(), matchIndex));
            captureFrames.add(frameId);
            placed.add(new Placed(frameId, name, contentOffset, contentLength));
        }

        @Override
        public void onGroups(final long frameId, final String templateId, final int matchIndex,
                             final String[] names, final int[] contentOffsets, final int[] contentLengths) {
            for (int i = 0; i < names.length; i++) {
                groups.add(new Group(frameId, i, names[i], contentOffsets[i], contentLengths[i]));
            }
        }

        @Override
        public void onMatchContent(final long frameId, final byte[] content) {
            unlocatable.add(content);
            contentFrames.add(frameId);
        }

        @Override
        public void onMessage(final long frameId, final Message message) {
            said.add(new SaidIn(frameId, message.text()));
        }

        @Override
        public void onGuard(final long parentFrameId, final String templateId, final boolean allowed) {
            verdicts.add(new Verdict(parentFrameId, templateId, allowed));
        }

        @Override
        public void onInstruction(final long frameId, final int index, final long outputOffset,
                                  final long outputLength, final OutputSink.Unit unit) {
            wrote.add(new Wrote(frameId, index, outputOffset, outputLength));
        }

        @Override
        public void onOutput(final long frameId, final String templateId, final int matchIndex,
                             final long outputOffset, final long outputLength, final OutputSink.Unit unit) {
            outputs.add(new Output(matchIndex, outputOffset, outputLength));
            unitOutputs.add(new UnitOutput(matchIndex, outputOffset, outputLength, unit));
            closed.add(frameId);
        }

        @Override
        public long startTiming() {
            attempts++;
            return System.nanoTime();
        }

        @Override
        public void stopTiming(final long parentFrameId, final String templateId, final long token,
                               final boolean matched, final long inputOffset, final int contentOffset) {
            assertThat(token).as("the token the engine hands back must be the one it was given").isPositive();
            tried.add(new Attempt(parentFrameId, templateId, matched, inputOffset, contentOffset));
        }
    }

    private record Frame(long id, long parent, String name, int contentOffset, int contentLength) {

    }

    private record Attempt(long parent, String templateId, boolean matched, long inputOffset, int contentOffset) {

    }

    private static final String CONFIG = """
            {
              "name": "watched", "version": 3,
              "source": {"buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
              "templates": [
                {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                 "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                               "mode": "row"}}]},
                {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                 "declarations": [{"name": "line", "type": "scalar"}],
                 "match": {"delimiter": {"delimiter": "\\n"}},
                 "captures": [{"name": "line", "select": {"group": 1}}],
                 "body": [{"value-of": {"parts": [
                   {"text": "<"}, {"capture": {"group": 1}}, {"text": ">"}]}}]}
              ]
            }
            """;

    private static Recorder watch(final String input) {
        final Recorder recorder = new Recorder();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(CONFIG)),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);
        return recorder;
    }

    @Test
    void reportsWhereInTheInputEachMatchWas() {
        final String input = "alpha\nbeta\ngamma\n";
        final Recorder recorder = watch(input);

        assertThat(recorder.matches).hasSize(3);
        // The offsets and lengths have to point at the actual bytes, so slicing the input with
        // them is the only test worth writing.
        for (final Match match : recorder.matches) {
            final String slice = input.substring((int) match.offset(), (int) (match.offset() + match.length()));
            assertThat(slice).endsWith("\n");
        }
        assertThat(input.substring(0, recorder.matches.getFirst().length())).isEqualTo("alpha\n");
        assertThat(recorder.matches.get(1).offset()).isEqualTo(6);
        assertThat(recorder.matches.get(2).offset()).isEqualTo(11);
    }

    @Test
    void numbersMatchesFromOneAndReportsDepth() {
        final Recorder recorder = watch("a\nb\n");
        assertThat(recorder.matches).extracting(Match::index).containsExactly(1, 2);
        assertThat(recorder.matches).extracting(Match::name).containsOnly("row");
        // Zero: the document template's apply-templates is the streaming loop itself rather than
        // a dispatch, so the templates it names run at the top level, not one level in.
        assertThat(recorder.matches).extracting(Match::depth).containsOnly(0);
    }

    @Test
    void reportsEveryCaptureAsItIsBound() {
        final Recorder recorder = watch("alpha\nbeta\n");
        assertThat(recorder.captures).containsExactly(
                new Capture("line", "alpha", 1),
                new Capture("line", "beta", 2));
    }

    @Test
    void reportsWhichPartOfTheOutputCameFromWhere() {
        final Recorder recorder = watch("a\nb\n");
        assertThat(recorder.outputs).hasSize(2);
        // Each record wrote "<x>", one after the other, with nothing in between.
        assertThat(recorder.outputs.getFirst()).isEqualTo(new Output(1, 0, 3));
        assertThat(recorder.outputs.get(1)).isEqualTo(new Output(2, 3, 3));
    }

    /// Rows as elements under a root the document template opens: the deferred-start shape.
    private static final String STRUCTURED = """
            {
              "name": "watched", "version": 5,
              "source": {"buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
              "templates": [
                {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "match": "source",
                 "body": [{"element": {"name": "r", "body": [
                   {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]}, "mode": "row"}}]}}]},
                {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                 "match": {"delimiter": {"delimiter": "\\n"}},
                 "body": [{"element": {"name": "x", "body": [{"value-of": {"parts": [{"capture": {"group": 1}}]}}]}}]}
              ]
            }
            """;

    private static Recorder watchStructured(final OutputSink sink) {
        final Recorder recorder = new Recorder();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read(STRUCTURED)),
                new ByteArrayInputStream("a\nb\n".getBytes(StandardCharsets.UTF_8)),
                sink, recorder);
        return recorder;
    }

    @Test
    void theByteSinkReportsBytesAndTheFirstChildsSpanBeginsWithTheParentsDeferredStartTag() {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final Recorder recorder = watchStructured(new XmlByteSink(out));
        final String text = out.toString(StandardCharsets.UTF_8);
        assertThat(text).isEqualTo("<r>\n   <x>a</x>\n   <x>b</x>\n</r>\n");
        assertThat(recorder.unitOutputs).extracting(UnitOutput::unit).containsOnly(OutputSink.Unit.BYTES);
        // Row 1's body caused "<r>" to be written, so its span starts at 0 and includes it;
        // row 2's begins where row 1's ended. The root's close is nobody's span.
        final UnitOutput first = recorder.unitOutputs.get(0);
        final UnitOutput second = recorder.unitOutputs.get(1);
        assertThat(first.offset()).isZero();
        assertThat(text.substring(0, (int) first.length())).isEqualTo("<r>\n   <x>a</x>");
        assertThat(second.offset()).isEqualTo(first.length());
        assertThat(text.substring((int) second.offset(), (int) (second.offset() + second.length())))
                .isEqualTo("\n   <x>b</x>");
    }

    @Test
    void theEventSinkReportsEventOrdinalsThatBracketTheSameElements() {
        final List<String> events = new ArrayList<>();
        final Recorder recorder = watchStructured(new SaxEventSink(new org.xml.sax.helpers.DefaultHandler() {
            @Override
            public void startDocument() {
                events.add("startDocument");
            }

            @Override
            public void startElement(final String uri, final String local, final String qName,
                                     final org.xml.sax.Attributes atts) {
                events.add("start " + qName);
            }

            @Override
            public void characters(final char[] ch, final int start, final int length) {
                events.add("chars " + new String(ch, start, length));
            }

            @Override
            public void endElement(final String uri, final String local, final String qName) {
                events.add("end " + qName);
            }

            @Override
            public void endDocument() {
                events.add("endDocument");
            }
        }));
        assertThat(recorder.unitOutputs).extracting(UnitOutput::unit).containsOnly(OutputSink.Unit.EVENTS);
        final UnitOutput first = recorder.unitOutputs.get(0);
        final UnitOutput second = recorder.unitOutputs.get(1);
        // The same rule in the other currency: row 1's span begins with the document and root
        // start its first element forced, row 2's is its own three events.
        assertThat(events.subList((int) first.offset(), (int) (first.offset() + first.length())))
                .containsExactly("startDocument", "start r", "start x", "chars a", "end x");
        assertThat(events.subList((int) second.offset(), (int) (second.offset() + second.length())))
                .containsExactly("start x", "chars b", "end x");
        assertThat(events).endsWith("end r", "endDocument");
    }

    @Test
    void countsAttemptsThatFailedAsWellAsThoseThatMatched() {
        // A template that is tried and matches nothing is invisible in the output and invisible
        // in the messages if errors are ignored. The attempt is the only trace it leaves, which
        // is why failures are reported and not just successes.
        final Recorder recorder = new Recorder();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read("""
                        {
                          "name": "never", "version": 3,
                          "source": {"buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
                          "templates": [
                            {"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                             "match": "source",
                             "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                           "mode": "row"}}]},
                            {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                             "match": {"regex": {"pattern": "^nothing here$"}},
                             "body": [{"text": "x"}]}
                          ]
                        }
                        """)),
                new ByteArrayInputStream("abc".getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);

        assertThat(recorder.matches).isEmpty();
        assertThat(recorder.attempts).isPositive();
    }

    @Test
    void saysSoWhenContentHasNoPlaceInTheInput() {
        final Recorder recorder = new Recorder();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read("""
                        {
                          "name": "from-a-variable", "version": 3,
                          "source": {"buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
                          "templates": [
                            {"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                             "match": "source",
                             "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                           "mode": "row"}}]},
                            {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                             "declarations": [{"name": "held", "type": "scalar"}],
                             "match": {"delimiter": {"delimiter": "\\n"}},
                             "captures": [{"name": "held", "select": {"group": 1}}],
                             "body": [{"apply-templates": {
                               "select": {"parts": [{"capture": {"var_id": "held", "group": 0}}]},
                               "mode": "inner"}}]},
                            {"id": "00000000-0000-0000-0000-000000000003", "name": "inner",
                             "mode": "inner", "match": "all",
                             "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}
                          ]
                        }
                        """)),
                new ByteArrayInputStream("abc\n".getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);

        // The inner template's content came out of a variable, so there is no offset that would
        // let anything find it — and a plausible-looking wrong number would be worse than none.
        assertThat(recorder.unlocatable).isNotEmpty();
        assertThat(recorder.matches)
                .filteredOn(match -> "inner".equals(match.name()))
                .allMatch(match -> match.offset() >= Instrument.UNLOCATABLE);
        // G2: the inner frame is no slice of its parent's content, so its bytes are reported,
        // against its own frame id, right after it opens; the row's content is a slice.
        final Frame row = recorder.frames.stream().filter(f -> "row".equals(f.name())).findFirst().orElseThrow();
        final Frame inner = recorder.frames.stream().filter(f -> "inner".equals(f.name())).findFirst().orElseThrow();
        assertThat(row.contentOffset()).isEqualTo(0);
        assertThat(inner.parent()).isEqualTo(row.id());
        assertThat(inner.contentOffset()).isEqualTo(Instrument.NOT_A_SLICE);
        assertThat(recorder.contentFrames).containsExactly(inner.id());
        assertThat(new String(recorder.unlocatable.getFirst(), StandardCharsets.UTF_8)).isEqualTo("abc");
    }

    @Test
    void framesAreNumberedNameTheirParentAndSliceTheDocument() {
        final Recorder recorder = watch("alpha\nbeta\n");
        // G1: two frames, numbered from one, each a child of the document.
        assertThat(recorder.frames).extracting(Frame::id).containsExactly(1L, 2L);
        assertThat(recorder.frames).extracting(Frame::parent).containsOnly(Instrument.ROOT_FRAME);
        // G2: a row's content is the field, a slice of the document at the field's offset.
        assertThat(recorder.frames.get(0).contentOffset()).isEqualTo(0);
        assertThat(recorder.frames.get(0).contentLength()).isEqualTo("alpha".length());
        assertThat(recorder.frames.get(1).contentOffset()).isEqualTo("alpha\n".length());
        assertThat(recorder.contentFrames).as("slices carry no bytes").isEmpty();
        // Captures and the closing output name the frame they belong to, and frames bracket.
        assertThat(recorder.captureFrames).containsExactly(1L, 2L);
        assertThat(recorder.closed).containsExactly(1L, 2L);
    }

    @Test
    void attemptsSayWhereTheyWereTried() {
        final Recorder recorder = watch("alpha\nbeta\n");
        // G3: every attempt at the root names the document as its parent and the offset it was
        // tried at - here the row template, tried at each field start and matching each time.
        assertThat(recorder.tried).isNotEmpty();
        assertThat(recorder.tried).extracting(Attempt::parent).containsOnly(Instrument.ROOT_FRAME);
        assertThat(recorder.tried).filteredOn(Attempt::matched)
                .extracting(Attempt::contentOffset).containsExactly(0, "alpha\n".length());
        assertThat(recorder.tried).filteredOn(Attempt::matched)
                .extracting(Attempt::inputOffset).containsExactly(0L, (long) "alpha\n".length());
    }

    @Test
    void nestedFrameSlicesItsParentNotTheDocument() {
        final Recorder recorder = new Recorder();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read("""
                        {
                          "name": "nested", "version": 3,
                          "source": {"dispatch": "lax",
                                     "buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
                          "templates": [
                            {"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                             "match": "source",
                             "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                           "mode": "row"}}]},
                            {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                             "match": {"regex": {"pattern": "[^\\n]*\\n"}},
                             "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                           "mode": "word"}}]},
                            {"id": "00000000-0000-0000-0000-000000000003", "name": "word", "mode": "word",
                             "match": {"regex": {"pattern": "[a-z]+"}},
                             "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}
                          ]
                        }
                        """)),
                new ByteArrayInputStream("ab cd\nef\n".getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);
        // Rows 1 and 4 (frames open depth-first: row, its words, the next row); words slice
        // their row, so "cd" is at 3 in its row and at 3 in the input, "ef" at 0 in its row and
        // at 6 in the input.
        assertThat(recorder.frames).extracting(Frame::name).containsExactly("row", "word", "word", "row", "word");
        assertThat(recorder.frames).extracting(Frame::parent).containsExactly(0L, 1L, 1L, 0L, 4L);
        assertThat(recorder.frames).extracting(Frame::contentOffset).containsExactly(0, 0, 3, 6, 0);
        assertThat(recorder.closed).containsExactly(2L, 3L, 1L, 5L, 4L);
        // And an attempt inside a row is placed in that row's content, with the row as parent.
        assertThat(recorder.tried).filteredOn(a -> a.parent() == 4L)
                .extracting(Attempt::contentOffset).contains(0);
    }

    private static final String PLACED = """
            {
              "name": "placed", "version": 3,
              "source": {"dispatch": "lax", "buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
              "templates": [
                {"id": "00000000-0000-0000-0000-000000000001", "name": "row",
                 "match": {"regex": {"pattern": "(?<k>[a-z]+)=(?<v>[^\\n]*)\\n"}},
                 "declarations": [{"name": "k", "type": "scalar"}, {"name": "v", "type": "scalar"}],
                 "captures": [{"name": "k", "select": {"group": 1}}, {"name": "v", "select": {"group": 2}}],
                 "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 2}}]},
                                               "mode": "word"}}]},
                {"id": "00000000-0000-0000-0000-000000000002", "name": "word", "mode": "word",
                 "match": {"regex": {"pattern": "[a-z]+"}},
                 "declarations": [{"name": "w", "type": "scalar"}],
                 "captures": [{"name": "w", "select": {"group": 0}}],
                 "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}
              ]
            }
            """;

    @Test
    void capturesArePlacedInTheirFramesContentWhereTheContentIsSliced() {
        // Whole-buffer and watched: the root slices, so the root's captures are placed in the
        // row - "k" at 0, "v" at 4 - and each word's, at depth one, in its own content: at 0.
        final Recorder recorder = new Recorder();
        Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read(PLACED)),
                "abc=de fg\n".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);
        assertThat(recorder.placed).containsExactly(
                new Placed(1, "k", 0, 3),
                new Placed(1, "v", 4, 5),
                new Placed(2, "w", 0, 2),
                new Placed(3, "w", 0, 2));
    }

    @Test
    void everyGroupOfAMatchIsReportedBoundOrNot() {
        // The same run: the row's regex has two named groups and the word's none, and each match
        // reports all of its groups - group 0 the whole content - whether or not a capture binds
        // them, placed the way captures are (design 44 §2).
        final Recorder recorder = new Recorder();
        Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read(PLACED)),
                "abc=de fg\n".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);
        assertThat(recorder.groups).containsExactly(
                new Group(1, 0, null, 0, 10),
                new Group(1, 1, "k", 0, 3),
                new Group(1, 2, "v", 4, 5),
                new Group(2, 0, null, 0, 2),
                new Group(3, 0, null, 0, 2));
    }

    @Test
    void delimiterGroupsAreTheSegmentAndTheFieldTwice() {
        // The split's three groups: the segment with its delimiter - outside the field that is
        // the frame's content, so not placed - then the raw field and the field cleaned, both the
        // whole content here.
        final Recorder recorder = new Recorder();
        Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read(CONFIG)),
                "alpha\nbeta\n".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);
        assertThat(recorder.groups).containsExactly(
                new Group(1, 0, "segment", Instrument.NOT_A_SLICE, 0),
                new Group(1, 1, "raw", 0, 5),
                new Group(1, 2, "field", 0, 5),
                new Group(2, 0, "segment", Instrument.NOT_A_SLICE, 0),
                new Group(2, 1, "raw", 0, 4),
                new Group(2, 2, "field", 0, 4));
    }

    @Test
    void treeLabelsAndPartLabelsNameTheirGroups() {
        // A pattern tree numbers its labels as parentheses; a match sequence numbers each part's
        // after the parts before it. Either way the names ride with the groups.
        final Recorder recorder = new Recorder();
        Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read("""
                        {
                          "name": "named", "version": 3,
                          "source": {"dispatch": "lax",
                                     "buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
                          "templates": [
                            {"id": "00000000-0000-0000-0000-000000000001", "name": "tree",
                             "match": {"pattern": {"sequence": [
                               {"take_while": "[a-z]", "label": "key"}, {"tag": "="},
                               {"take_while": "[0-9]", "label": "num"}, {"tag": ";"}]}},
                             "body": []},
                            {"id": "00000000-0000-0000-0000-000000000002", "name": "parts",
                             "match": {"parts": [
                               {"pattern": {"tag": "#"}},
                               {"take": {"length": 2, "label": "code"}},
                               {"pattern": {"regex": "(?<rest>[a-z]*)!"}}]},
                             "body": []}
                          ]
                        }
                        """)),
                "ab=12;#xyq!".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);
        assertThat(recorder.groups).containsExactly(
                new Group(1, 0, null, 0, 6),
                new Group(1, 1, "key", 0, 2),
                new Group(1, 2, "num", 3, 2),
                new Group(2, 0, null, 0, 5),
                new Group(2, 1, "code", 1, 2),
                new Group(2, 2, "rest", 3, 1));
    }

    @Test
    void streamedRootCapturesArePlacedAsTheirChildrensAre() {
        // A watched run's window slices its groups and keeps what it held (design 50 5c), where
        // an unwatched one copies them (design 37 §5): a root capture is placed, as a word
        // inside the value, a slice of it, is.
        final Recorder recorder = new Recorder();
        Shapeshifter.run(Shapeshifter.compile(ProjectReader.read(PLACED)),
                new ByteArrayInputStream("abc=de fg\n".getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);
        assertThat(recorder.placed).containsExactly(
                new Placed(1, "k", 0, 3),
                new Placed(1, "v", 4, 5),
                new Placed(2, "w", 0, 2),
                new Placed(3, "w", 0, 2));
    }

    @Test
    void guardVerdictsAreReportedAsALevelBeginsInItsFrame() {
        // Two row templates, one guarded on a name the source binds: the guard is read once
        // as the source's body begins dispatching, and reported against the source's frame.
        final Recorder recorder = new Recorder();
        Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read("""
                        {
                          "name": "guarded", "version": 3,
                          "source": {"dispatch": "lax",
                                     "buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
                          "templates": [
                            {"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                             "match": "source",
                             "declarations": [{"name": "flag", "type": "scalar"}],
                             "body": [{"variable": {"name": "flag", "body": [{"text": "no"}]}},
                                      {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                           "mode": "row"}}]},
                            {"id": "00000000-0000-0000-0000-000000000002", "name": "yes", "mode": "row",
                             "guard": {"eq": {"left": {"ref": {"parts": [{"capture": {"var_id": "flag", "group": 0}}]},
                                              "as": "string"},
                                              "right": {"value": "yes", "as": "string"}}},
                             "match": {"regex": {"pattern": "[^\\n]*\\n"}},
                             "body": [{"text": "Y"}]},
                            {"id": "00000000-0000-0000-0000-000000000003", "name": "any", "mode": "row",
                             "match": {"regex": {"pattern": "[^\\n]*\\n"}},
                             "body": [{"text": "A"}]}
                          ]
                        }
                        """)),
                "a\nb\n".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);
        assertThat(recorder.verdicts).containsExactly(
                new Verdict(Instrument.ROOT_FRAME, "00000000-0000-0000-0000-000000000002", false));
        assertThat(recorder.matches).extracting(Match::name).containsExactly("any", "any");
    }

    /// A guard is reported for what it said, and only where it was asked: a template not at its
    /// parent's place (design 51 M10) is no candidate, and its guard says nothing either way.
    @Test
    void aGuardIsReportedOnlyWhereItsTemplateIsAtItsParentsPlace() {
        assertThat(guardVerdicts("[1]")).containsExactly(
                new Verdict(Instrument.ROOT_FRAME, "00000000-0000-0000-0000-000000000002", true));
        assertThat(guardVerdicts("[2]")).isEmpty();
    }

    // The guard holds, the source having set the flag; the top level is at the parent's first place
    private static List<Verdict> guardVerdicts(final String only) {
        final Recorder recorder = new Recorder();
        Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read("""
                        {
                          "name": "guarded", "version": 5,
                          "source": {"dispatch": "lax",
                                     "buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
                          "templates": [
                            {"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                             "match": "source",
                             "declarations": [{"name": "flag", "type": "scalar"}],
                             "body": [{"variable": {"name": "flag", "body": [{"text": "yes"}]}},
                                      {"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                           "mode": "row"}}]},
                            {"id": "00000000-0000-0000-0000-000000000002", "name": "yes", "mode": "row",
                             "guard": {"eq": {"left": {"ref": {"parts": [{"capture": {"var_id": "flag", "group": 0}}]},
                                              "as": "string"},
                                              "right": {"value": "yes", "as": "string"}}},
                             "match": {"regex": {"pattern": "[^\\n]*\\n"}},
                             "match_limits": {"only_match": ONLY, "of": "parent"},
                             "body": [{"text": "Y"}]}
                          ]
                        }
                        """.replace("ONLY", only))),
                "a\n".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);
        return recorder.verdicts;
    }

    @Test
    void watchedFrameReportsWhatEachTopLevelInstructionWrote() {
        final Recorder recorder = new Recorder();
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read(PLACED)),
                "abc=de fg\n".getBytes(StandardCharsets.UTF_8), new XmlByteSink(out), recorder);
        // The row's one instruction is the apply-templates, whose output is its two words'
        // value-ofs; each word's one instruction wrote its two letters. Offsets are in the
        // sink's bytes, and contiguous.
        assertThat(recorder.wrote).extracting(Wrote::frame).containsExactly(2L, 3L, 1L);
        assertThat(recorder.wrote).extracting(Wrote::index).containsOnly(0);
        final Wrote first = recorder.wrote.get(0);
        final Wrote second = recorder.wrote.get(1);
        final Wrote row = recorder.wrote.get(2);
        assertThat(first.length()).isEqualTo(2);
        assertThat(second.offset()).isEqualTo(first.offset() + first.length());
        assertThat(row.offset()).isEqualTo(first.offset());
        assertThat(row.length()).isEqualTo(first.length() + second.length());
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("defg");
    }

    @Test
    void messagesAreSaidInTheFrameThatWasOpen() {
        // The row's body emits an error from inside the row's frame; the document's own
        // complaint that not everything matched is said at the root, after the frames closed.
        final Recorder recorder = new Recorder();
        Shapeshifter.runWhole(Shapeshifter.compile(ProjectReader.read("""
                        {
                          "name": "said", "version": 3,
                          "source": {"dispatch": "lax",
                                     "buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
                          "templates": [
                            {"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                             "match": "source",
                             "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                           "mode": "row"}}]},
                            {"id": "00000000-0000-0000-0000-000000000002", "name": "row", "mode": "row",
                             "match": {"regex": {"pattern": "[a-z]+\\n"}},
                             "body": [{"emit-error": {"severity": "warning",
                                                      "message": {"parts": [{"text": "said in a row"}]}}}]}
                          ]
                        }
                        """)),
                "ab\n12\n".getBytes(StandardCharsets.UTF_8),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);
        assertThat(recorder.said).extracting(SaidIn::frame).startsWith(1L);
        assertThat(recorder.said.get(0).text()).isEqualTo("said in a row");
        assertThat(recorder.said).filteredOn(m -> m.text().contains("failed to match all"))
                .extracting(SaidIn::frame).containsExactly(Instrument.ROOT_FRAME);
    }

    @Test
    void anyLevelReportsItsFramesAsBytesNotSlices() {
        final Recorder recorder = new Recorder();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read("""
                        {
                          "name": "any", "version": 3,
                          "source": {"buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8"},
                          "templates": [
                            {"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                             "match": "source",
                             "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                           "mode": "bits", "dispatch": "any"}}]},
                            {"id": "00000000-0000-0000-0000-000000000002", "name": "digits", "mode": "bits",
                             "match": {"regex": {"pattern": "[0-9]+"}},
                             "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]},
                            {"id": "00000000-0000-0000-0000-000000000003", "name": "letters", "mode": "bits",
                             "match": {"regex": {"pattern": "[a-z]+"}},
                             "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}
                          ]
                        }
                        """)),
                new ByteArrayInputStream("ab12cd".getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);
        // The working buffer compacts as templates eat, so nothing in it is a slice of the
        // document: every frame carries its bytes, and the bytes are what matched - "abcd" for
        // the letters, which never sat together in the input until the digits were eaten (D36).
        assertThat(recorder.frames).isNotEmpty();
        assertThat(recorder.frames).extracting(Frame::contentOffset).containsOnly(Instrument.NOT_A_SLICE);
        assertThat(recorder.contentFrames).containsExactlyElementsOf(
                recorder.frames.stream().map(Frame::id).toList());
        assertThat(recorder.unlocatable.stream().map(b -> new String(b, StandardCharsets.UTF_8)).toList())
                .containsExactlyInAnyOrder("12", "abcd");
    }

    @Test
    void laxMatchAfterSkippedBytesIsPlacedWhereItBegins() {
        final Recorder recorder = new Recorder();
        Shapeshifter.run(
                Shapeshifter.compile(ProjectReader.read("""
                        {
                          "name": "lax", "version": 3,
                          "source": {"buffer_size": 2000, "ignore_errors": true, "encoding": "utf-8",
                                     "dispatch": "lax"},
                          "templates": [
                            {"id": "00000000-0000-0000-0000-000000000001", "name": "source",
                             "match": "source",
                             "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                                                           "mode": "row"}}]},
                            {"id": "00000000-0000-0000-0000-000000000002", "name": "num", "mode": "row",
                             "match": {"regex": {"pattern": "[0-9]+"}},
                             "body": [{"value-of": {"parts": [{"capture": {"group": 0}}]}}]}
                          ]
                        }
                        """)),
                new ByteArrayInputStream("xx12yy345".getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(new ByteArrayOutputStream()), recorder);
        assertThat(recorder.frames).extracting(Frame::contentOffset).containsExactly(2, 6);
        assertThat(recorder.matches).extracting(Match::offset).containsExactly(2L, 6L);
        assertThat(recorder.frames).extracting(Frame::contentLength).containsExactly(2, 3);
    }

    @Test
    void watchingNothingCostsNothingAndChangesNothing() {
        final ByteArrayOutputStream watched = new ByteArrayOutputStream();
        final ByteArrayOutputStream unwatched = new ByteArrayOutputStream();
        final String input = "a\nb\n";

        Shapeshifter.run(Shapeshifter.compile(ProjectReader.read(CONFIG)),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(watched), new Recorder());
        Shapeshifter.run(Shapeshifter.compile(ProjectReader.read(CONFIG)),
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new XmlByteSink(unwatched), Instrument.NONE);

        assertThat(watched.toByteArray()).isEqualTo(unwatched.toByteArray());
        // The default does nothing, including reading the clock.
        assertThat(Instrument.NONE.startTiming()).isZero();
    }
}
