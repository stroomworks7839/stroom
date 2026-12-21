/*
 * Copyright 2016 Crown Copyright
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

package stroom.shapeshifter.engine.report;

import stroom.shapeshifter.engine.output.OutputSink;
import stroom.shapeshifter.engine.value.TypedValue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// An [Instrument] that keeps everything it is told, which is what an editor wants
/// (design 18 §4, §5.8): every frame with its parent and its content's place, every capture
/// with its typed value, every output span, every attempt with where it was tried, and the
/// per-template timing that every run carries because profiling is not a separate request.
///
/// Attempts are the one thing that can grow without bound — every position times every
/// candidate — so they are kept up to a cap and counted beyond it; the timing totals count
/// them all.
///
/// A recorder made [#upTo] keeps a trace of a run over more than is shown of it (design 50 phase
/// 5, 5c): the frames that lie in the input shown, or nowhere in it, up to a cap, and what each
/// holds; the output spans and instructions that lie in the output kept; and the messages up to
/// a cap. A frame not kept takes what lies within it with it, and what is not kept is counted.
public final class TraceRecorder implements Instrument {

    /// How many attempts are kept in full; the totals in [Timing] count every one.
    public static final int ATTEMPT_CAP = 20_000;

    /// How many frames a recorder made [#upTo] keeps.
    public static final int FRAME_CAP = 100_000;

    /// How many messages a recorder made [#upTo] keeps.
    public static final int SAID_CAP = 10_000;

    private final long inputBound;
    private final long outputBound;
    private final int frameCap;
    private final int saidCap;
    // Whether any frame may be left out: one that may not keeps whatever it is told of any frame
    private final boolean bounded;
    // The frames kept, which what is said of a frame is kept for, where any may be left out
    private final Set<Long> kept = new HashSet<>();
    private long framesSeen;
    private long saidSeen;

    private final List<Frame> frames = new ArrayList<>();
    private final List<Capture> captures = new ArrayList<>();
    private final List<Declared> declared = new ArrayList<>();
    private final List<Group> groups = new ArrayList<>();
    private final List<OutputSpan> outputs = new ArrayList<>();
    private final List<Attempt> attempts = new ArrayList<>();
    private final List<Instruction> instructions = new ArrayList<>();
    private final List<Said> said = new ArrayList<>();
    private final Map<String, Timing> timings = new LinkedHashMap<>();
    private final Map<Long, byte[]> contents = new LinkedHashMap<>();
    private long attemptsSeen;

    /// A recorder that keeps everything it is told, attempts to their cap.
    public TraceRecorder() {
        this(Long.MAX_VALUE, Long.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    /// A recorder bounded as [#upTo] says, its caps given.
    ///
    /// @param inputBound  how much of the input is shown
    /// @param outputBound how much of a byte sink's output is kept
    /// @param frameCap    the most frames kept
    /// @param saidCap     the most messages kept
    TraceRecorder(final long inputBound, final long outputBound, final int frameCap, final int saidCap) {
        this.inputBound = inputBound;
        this.outputBound = outputBound;
        this.frameCap = frameCap;
        this.saidCap = saidCap;
        this.bounded = inputBound != Long.MAX_VALUE || frameCap != Integer.MAX_VALUE;
    }

    /// A recorder of a run over more than is shown of it: the frames whose input starts within the
    /// input shown, or that lie nowhere in it, up to [#FRAME_CAP]; the output spans and
    /// instructions that end within the output kept; and up to [#SAID_CAP] messages.
    ///
    /// @param inputBytes  how much of the input is shown
    /// @param outputBytes how much of a byte sink's output is kept
    /// @return the recorder
    public static TraceRecorder upTo(final long inputBytes, final long outputBytes) {
        return new TraceRecorder(inputBytes, outputBytes, FRAME_CAP, SAID_CAP);
    }

    /// A frame: a match, with where it sits in the input and in its parent's content.
    public record Frame(long id,
                        long parentId,
                        String templateId,
                        String templateName,
                        long inputOffset,
                        int inputLength,
                        int contentOffset,
                        int contentLength,
                        int matchIndex,
                        int depth) {

    }

    /// A capture bound in a frame, with its value's doc-17 type as the variable pane badges it.
    public record Capture(long frameId, String name, String value, String type, int matchIndex,
                          int contentOffset, int contentLength) {

    }

    /// A parameter or a declaration a frame's template brought into scope as the frame opened,
    /// with what it held then, or a null value and type where it was unset.
    public record Declared(long frameId, String name, String value, String type, boolean parameter) {

    }

    /// One group of a match, placed in its frame's content, named where the match names it.
    public record Group(long frameId, int index, String name, int contentOffset, int contentLength) {

    }

    public record OutputSpan(long frameId, String templateId, int matchIndex, long offset, long length,
                             OutputSink.Unit unit) {

    }

    /// Something the engine said, in the frame it was in.
    public record Said(long frameId, Message message) {

    }

    /// What the top-level instruction at an index of a frame's body wrote.
    public record Instruction(long frameId, int index, long offset, long length, OutputSink.Unit unit) {

    }

    /// An attempt to match a template at a place, and whether it did.
    public record Attempt(long parentFrameId, String templateId, boolean matched, long inputOffset,
                          int contentOffset, long nanos) {

    }

    /// A template's totals over the run: attempts, matches, time.
    public static final class Timing {

        private long attempts;
        private long matched;
        private long nanos;

        public long attempts() {
            return attempts;
        }

        public long matched() {
            return matched;
        }

        public long nanos() {
            return nanos;
        }
    }

    /// The editor's trace places what a run holds, so its run is traced.
    @Override
    public boolean traces() {
        return true;
    }

    @Override
    public void onMatch(final long frameId, final long parentFrameId, final String templateId,
                        final String templateName, final long inputOffset, final int inputLength,
                        final int contentOffset, final int contentLength, final int matchIndex,
                        final int depth) {
        framesSeen++;
        if (keeps(parentFrameId) && inInput(inputOffset) && frames.size() < frameCap) {
            if (bounded) {
                kept.add(frameId);
            }
            frames.add(new Frame(frameId, parentFrameId, templateId, templateName, inputOffset, inputLength,
                    contentOffset, contentLength, matchIndex, depth));
        }
    }

    @Override
    public void onCapture(final long frameId, final String templateId, final String name,
                          final TypedValue value, final int matchIndex, final int contentOffset,
                          final int contentLength) {
        if (!keeps(frameId)) {
            return;
        }
        captures.add(new Capture(frameId, name, shown(value), typeOf(value), matchIndex, contentOffset,
                contentLength));
    }

    @Override
    public void onDeclared(final long frameId, final String templateId, final String name,
                           final TypedValue value, final boolean parameter) {
        if (!keeps(frameId)) {
            return;
        }
        declared.add(new Declared(frameId, name, value == null
                ? null
                : shown(value), value == null
                ? null
                : typeOf(value), parameter));
    }

    // A value as the variable pane shows it. A stream is shown by what it is a window onto, never
    // read for its text (design 50 S3); a reader's events by what reads them, and a list, map or
    // set by what it holds, since none of them has a text form at all.
    private static String shown(final TypedValue value) {
        return value instanceof TypedValue.Stream
               || value instanceof TypedValue.Events
               || value instanceof TypedValue.Collection
                ? value.toString()
                : value.asString();
    }

    @Override
    public void onGroups(final long frameId, final String templateId, final int matchIndex, final String[] names,
                         final int[] contentOffsets, final int[] contentLengths) {
        if (!keeps(frameId)) {
            return;
        }
        for (int i = 0; i < names.length; i++) {
            groups.add(new Group(frameId, i, names[i], contentOffsets[i], contentLengths[i]));
        }
    }

    @Override
    public void onMatchContent(final long frameId, final byte[] content) {
        if (keeps(frameId)) {
            contents.put(frameId, content);
        }
    }

    @Override
    public long startTiming() {
        return System.nanoTime();
    }

    @Override
    public void stopTiming(final long parentFrameId, final String templateId, final long token,
                           final boolean matched, final long inputOffset, final int contentOffset) {
        final long nanos = System.nanoTime() - token;
        final Timing timing = timings.computeIfAbsent(templateId, id -> new Timing());
        timing.attempts++;
        timing.nanos += nanos;
        if (matched) {
            timing.matched++;
        }
        attemptsSeen++;
        if (attempts.size() < ATTEMPT_CAP && keeps(parentFrameId) && inInput(inputOffset)) {
            attempts.add(new Attempt(parentFrameId, templateId, matched, inputOffset, contentOffset, nanos));
        }
    }

    @Override
    public void onMessage(final long frameId, final Message message, final long inputOffset) {
        saidSeen++;
        if (said.size() < saidCap) {
            // Said in a frame not kept, it is the document's to show
            said.add(new Said(keeps(frameId) ? frameId : ROOT_FRAME, message));
        }
    }

    @Override
    public void onInstruction(final long frameId, final int index, final long outputOffset,
                              final long outputLength, final OutputSink.Unit unit) {
        if (!keeps(frameId) || !inOutput(outputOffset, outputLength, unit)) {
            return;
        }
        instructions.add(new Instruction(frameId, index, outputOffset, outputLength, unit));
    }

    @Override
    public void onOutput(final long frameId, final String templateId, final int matchIndex,
                         final long outputOffset, final long outputLength, final OutputSink.Unit unit) {
        if (!keeps(frameId) || !inOutput(outputOffset, outputLength, unit)) {
            return;
        }
        outputs.add(new OutputSpan(frameId, templateId, matchIndex, outputOffset, outputLength, unit));
    }

    // Whether what is said of a frame is kept: the document's always is, and every frame's where
    // none may be left out
    private boolean keeps(final long frameId) {
        return !bounded || frameId == ROOT_FRAME || kept.contains(frameId);
    }

    // Whether what begins at an offset of the input is in what is shown of it: anything that lies
    // nowhere in it is
    private boolean inInput(final long inputOffset) {
        return inputOffset >= UNLOCATABLE || inputOffset < inputBound;
    }

    // Whether a span of the output ends within what is kept of it: events are not bounded
    private boolean inOutput(final long offset, final long length, final OutputSink.Unit unit) {
        return inOutput(offset, length, unit, outputBound);
    }

    private static boolean inOutput(final long offset,
                                    final long length,
                                    final OutputSink.Unit unit,
                                    final long bound) {
        return unit != OutputSink.Unit.BYTES || offset + length <= bound;
    }

    /// The doc-17 type of a value, as the variable panes badge it.
    static String typeOf(final TypedValue value) {
        if (value instanceof TypedValue.Bytes) {
            return "string";
        } else if (value instanceof TypedValue.Integer) {
            return "integer";
        } else if (value instanceof TypedValue.Double) {
            return "double";
        } else if (value instanceof TypedValue.Bool) {
            return "boolean";
        } else if (value instanceof TypedValue.Instant) {
            return "instant";
        } else if (value instanceof TypedValue.List) {
            return "list";
        } else if (value instanceof TypedValue.Map) {
            return "map";
        } else if (value instanceof TypedValue.Set) {
            return "set";
        } else if (value instanceof TypedValue.Stream) {
            // One bytes type to an author, held or not (design 51 M5)
            return "bytes";
        }
        return "value";
    }

    public List<Frame> frames() {
        return Collections.unmodifiableList(frames);
    }

    public List<Capture> captures() {
        return Collections.unmodifiableList(captures);
    }

    /// @return The parameters and declarations each frame's template brought into scope.
    public List<Declared> declared() {
        return Collections.unmodifiableList(declared);
    }

    public List<Group> groups() {
        return Collections.unmodifiableList(groups);
    }

    public List<OutputSpan> outputs() {
        return Collections.unmodifiableList(outputs);
    }

    /// The attempts kept, up to the cap; [#attemptsSeen()] is how many there were.
    public List<Attempt> attempts() {
        return Collections.unmodifiableList(attempts);
    }

    public long attemptsSeen() {
        return attemptsSeen;
    }

    /// How many frames the run opened, [#frames()] being those kept.
    ///
    /// @return the frames opened
    public long framesSeen() {
        return framesSeen;
    }

    /// How many messages the run said, [#said()] being those kept.
    ///
    /// @return the messages said
    public long saidSeen() {
        return saidSeen;
    }

    /// Lets go of the spans of a byte sink's output that end past where what is kept of it was cut:
    /// kept to its bound, an output may be cut shorter still, to end where a character does.
    ///
    /// @param length how much of the output is kept
    public void outputCutAt(final long length) {
        outputs.removeIf(span -> !inOutput(span.offset(), span.length(), span.unit(), length));
        instructions.removeIf(span -> !inOutput(span.offset(), span.length(), span.unit(), length));
    }

    /// Every message of the run in order, each with its frame.
    public List<Said> said() {
        return Collections.unmodifiableList(said);
    }

    public List<Instruction> instructions() {
        return Collections.unmodifiableList(instructions);
    }

    public Map<String, Timing> timings() {
        return Collections.unmodifiableMap(timings);
    }

    /// The content of each frame that is not a slice of its parent's, by frame id.
    public Map<Long, byte[]> contents() {
        return Collections.unmodifiableMap(contents);
    }
}
