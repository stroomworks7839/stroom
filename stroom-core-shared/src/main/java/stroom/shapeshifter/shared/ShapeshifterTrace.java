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

package stroom.shapeshifter.shared;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/// What one run did (design 18 §5, 43 §5): the frames as a tree by explicit parent ids, every
/// capture with its type, every output span in the sink's currency, the attempts with where they
/// were tried, per-template timing always, the messages, the input and the output. The same shape
/// in the document mount and the stepping mount.
///
/// Every offset and length is in **characters** of the text it is an offset into - the
/// input, a frame's content, the output - converted on the server from the engine's bytes, and
/// an output span's unit says so, [#CHARS]; one in `EVENTS` counts event ordinals.
@JsonInclude(Include.NON_NULL)
public class ShapeshifterTrace {

    /// The unit of an output span or instruction converted to characters of the output (design 59
    /// E15): the engine counted bytes, and the wire never does.
    public static final String CHARS = "CHARS";

    /// The content offset of a frame that is not a slice of its parent's; its bytes are in `content`.
    public static final int NOT_A_SLICE = -1;

    @JsonProperty
    private final boolean compiled;
    /// Whether the sample could be read. False is not a failed project: the configuration may be
    /// perfectly sound and the stream simply gone, or not this caller's to see. Published as its
    /// own fact rather than folded into [#compiled], so the editor can tell the author which
    /// of the two happened instead of reading it out of a message (design 44 §5j).
    @JsonProperty
    private final boolean sampleRead;
    @JsonProperty
    private final String input;
    @JsonProperty
    private final String output;
    @JsonProperty
    private final List<Frame> frames;
    @JsonProperty
    private final List<Capture> captures;
    @JsonProperty
    private final List<Group> groups;
    @JsonProperty
    private final List<OutputSpan> outputs;
    @JsonProperty
    private final List<Attempt> attempts;
    @JsonProperty
    private final List<Instruction> instructions;
    @JsonProperty
    private final long attemptsSeen;
    @JsonProperty
    private final List<Timing> timings;
    @JsonProperty
    private final List<ShapeshifterMessage> messages;
    @JsonProperty
    private final long runNanos;
    @JsonProperty
    private final String inputEncoding;
    @JsonProperty
    private final List<ShapeshifterNote> notes;
    @JsonProperty
    private final List<Declared> declared;

    /// A trace whose input is shown as UTF-8.
    public ShapeshifterTrace(final boolean compiled,
                             final boolean sampleRead,
                             final String input,
                             final String output,
                             final List<Frame> frames,
                             final List<Capture> captures,
                             final List<Group> groups,
                             final List<OutputSpan> outputs,
                             final List<Attempt> attempts,
                             final List<Instruction> instructions,
                             final long attemptsSeen,
                             final List<Timing> timings,
                             final List<ShapeshifterMessage> messages,
                             final long runNanos) {
        this(compiled, sampleRead, input, output, frames, captures, groups, outputs, attempts, instructions,
                attemptsSeen, timings, messages, runNanos, null);
    }

    /// A trace with no notes on what the project's parts cost.
    ///
    /// @param compiled      Whether the project compiled.
    /// @param sampleRead    Whether the sample could be read.
    /// @param input         The input shown.
    /// @param output        The output written, or null where nothing ran.
    /// @param frames        The matches.
    /// @param captures      What each match captured.
    /// @param groups        Each match's groups.
    /// @param outputs       Where each match's output lies.
    /// @param attempts      The tries that did not match.
    /// @param instructions  What each instruction wrote.
    /// @param attemptsSeen  How many tries there were, shown or not.
    /// @param timings       Each template's time.
    /// @param messages      What the compile and the run said.
    /// @param runNanos      How long the run took.
    /// @param inputEncoding The encoding the input is shown in.
    public ShapeshifterTrace(final boolean compiled,
                             final boolean sampleRead,
                             final String input,
                             final String output,
                             final List<Frame> frames,
                             final List<Capture> captures,
                             final List<Group> groups,
                             final List<OutputSpan> outputs,
                             final List<Attempt> attempts,
                             final List<Instruction> instructions,
                             final long attemptsSeen,
                             final List<Timing> timings,
                             final List<ShapeshifterMessage> messages,
                             final long runNanos,
                             final String inputEncoding) {
        this(compiled, sampleRead, input, output, frames, captures, groups, outputs, attempts, instructions,
                attemptsSeen, timings, messages, runNanos, inputEncoding, null, null);
    }

    /// A trace, with what the compile says the project's parts cost (design 51 step 5d).
    ///
    /// @param compiled      Whether the project compiled.
    /// @param sampleRead    Whether the sample could be read.
    /// @param input         The input shown.
    /// @param output        The output written, or null where nothing ran.
    /// @param frames        The matches.
    /// @param captures      What each match captured.
    /// @param groups        Each match's groups.
    /// @param outputs       Where each match's output lies.
    /// @param attempts      The tries that did not match.
    /// @param instructions  What each instruction wrote.
    /// @param attemptsSeen  How many tries there were, shown or not.
    /// @param timings       Each template's time.
    /// @param messages      What the compile and the run said.
    /// @param runNanos      How long the run took.
    /// @param inputEncoding The encoding the input is shown in.
    /// @param notes         What the compile says the parts cost, or null where it said nothing.
    /// @param declared      The parameters and declarations each match brought into scope, or null
    ///                      where none did.
    @JsonCreator
    public ShapeshifterTrace(@JsonProperty("compiled") final boolean compiled,
                             @JsonProperty("sampleRead") final boolean sampleRead,
                             @JsonProperty("input") final String input,
                             @JsonProperty("output") final String output,
                             @JsonProperty("frames") final List<Frame> frames,
                             @JsonProperty("captures") final List<Capture> captures,
                             @JsonProperty("groups") final List<Group> groups,
                             @JsonProperty("outputs") final List<OutputSpan> outputs,
                             @JsonProperty("attempts") final List<Attempt> attempts,
                             @JsonProperty("instructions") final List<Instruction> instructions,
                             @JsonProperty("attemptsSeen") final long attemptsSeen,
                             @JsonProperty("timings") final List<Timing> timings,
                             @JsonProperty("messages") final List<ShapeshifterMessage> messages,
                             @JsonProperty("runNanos") final long runNanos,
                             @JsonProperty("inputEncoding") final String inputEncoding,
                             @JsonProperty("notes") final List<ShapeshifterNote> notes,
                             @JsonProperty("declared") final List<Declared> declared) {
        this.compiled = compiled;
        this.sampleRead = sampleRead;
        this.input = input;
        this.output = output;
        this.frames = frames;
        this.captures = captures;
        this.groups = groups;
        this.outputs = outputs;
        this.attempts = attempts;
        this.instructions = instructions;
        this.attemptsSeen = attemptsSeen;
        this.timings = timings;
        this.messages = messages;
        this.runNanos = runNanos;
        this.inputEncoding = inputEncoding;
        this.notes = notes;
        this.declared = declared;
    }

    /// This trace, with what the compile says the project's parts cost (design 51 step 5d).
    ///
    /// @param notes The notes, or null where the project did not compile.
    /// @return The trace with them.
    public ShapeshifterTrace withNotes(final List<ShapeshifterNote> notes) {
        return new ShapeshifterTrace(compiled, sampleRead, input, output, frames, captures, groups, outputs,
                attempts, instructions, attemptsSeen, timings, messages, runNanos, inputEncoding, notes, declared);
    }

    /// This trace, with the parameters and declarations each match brought into scope (design 58
    /// Q13), which the variables pane lists beside the captures.
    ///
    /// @param declared The names, or null where none was brought into scope.
    /// @return The trace with them.
    public ShapeshifterTrace withDeclared(final List<Declared> declared) {
        return new ShapeshifterTrace(compiled, sampleRead, input, output, frames, captures, groups, outputs,
                attempts, instructions, attemptsSeen, timings, messages, runNanos, inputEncoding, notes, declared);
    }

    /// Whether the project compiled; when it did not, only the messages are meaningful.
    public boolean isCompiled() {
        return compiled;
    }

    /// Whether the sample could be read; false leaves every other field empty.
    public boolean isSampleRead() {
        return sampleRead;
    }

    public String getInput() {
        return input;
    }

    public String getOutput() {
        return output;
    }

    public List<Frame> getFrames() {
        return frames;
    }

    public List<Capture> getCaptures() {
        return captures;
    }

    public List<Group> getGroups() {
        return groups;
    }

    public List<OutputSpan> getOutputs() {
        return outputs;
    }

    public List<Attempt> getAttempts() {
        return attempts;
    }

    public List<Instruction> getInstructions() {
        return instructions;
    }

    /// How many attempts there were; the list holds up to the recorder's cap.
    public long getAttemptsSeen() {
        return attemptsSeen;
    }

    public List<Timing> getTimings() {
        return timings;
    }

    public List<ShapeshifterMessage> getMessages() {
        return messages;
    }

    public long getRunNanos() {
        return runNanos;
    }

    /// The charset the input is shown in (design 46 §6.5): the project's declared encoding, UTF-8,
    /// or ISO-8859-1 for a binary input shown a byte to a character. Text taken from the input and
    /// sent back as a sample is encoded in it, to be the bytes it was shown from. Null is UTF-8,
    /// and the client sends it so, as a sample with no encoding is written as the project declares.
    public String getInputEncoding() {
        return inputEncoding;
    }

    /// @return What the compile says the project's parts cost, or null where it did not compile or
    ///         did not say.
    public List<ShapeshifterNote> getNotes() {
        return notes;
    }

    /// @return The parameters and declarations each match's template brought into scope as the
    ///         match opened, and the document's in frame 0; null where none was.
    public List<Declared> getDeclared() {
        return declared;
    }

    /// A match: a frame, its parent by id (0 is the document), and where its content is.
    @JsonInclude(Include.NON_NULL)
    public static class Frame {

        @JsonProperty
        private final long id;
        @JsonProperty
        private final long parentId;
        @JsonProperty
        private final String templateId;
        @JsonProperty
        private final String templateName;
        @JsonProperty
        private final int matchIndex;
        @JsonProperty
        private final int depth;
        /// Where the match begins in the input, in characters, or -1 when it has no place there.
        @JsonProperty
        private final long inputOffset;
        @JsonProperty
        private final int inputLength;
        /// Where the frame's content begins in its parent's content, or [#NOT_A_SLICE].
        @JsonProperty
        private final int contentOffset;
        @JsonProperty
        private final int contentLength;
        /// The content itself, only when it is not a slice of the parent's.
        @JsonProperty
        private final String content;
        /// The charset the content is shown in, only when it is the frame's own (design 59 E14).
        @JsonProperty
        private final String contentEncoding;

        /// A frame whose content, where it is its own, is shown as UTF-8.
        public Frame(final long id,
                     final long parentId,
                     final String templateId,
                     final String templateName,
                     final int matchIndex,
                     final int depth,
                     final long inputOffset,
                     final int inputLength,
                     final int contentOffset,
                     final int contentLength,
                     final String content) {
            this(id, parentId, templateId, templateName, matchIndex, depth, inputOffset, inputLength,
                    contentOffset, contentLength, content, null);
        }

        @JsonCreator
        public Frame(@JsonProperty("id") final long id,
                     @JsonProperty("parentId") final long parentId,
                     @JsonProperty("templateId") final String templateId,
                     @JsonProperty("templateName") final String templateName,
                     @JsonProperty("matchIndex") final int matchIndex,
                     @JsonProperty("depth") final int depth,
                     @JsonProperty("inputOffset") final long inputOffset,
                     @JsonProperty("inputLength") final int inputLength,
                     @JsonProperty("contentOffset") final int contentOffset,
                     @JsonProperty("contentLength") final int contentLength,
                     @JsonProperty("content") final String content,
                     @JsonProperty("contentEncoding") final String contentEncoding) {
            this.id = id;
            this.parentId = parentId;
            this.templateId = templateId;
            this.templateName = templateName;
            this.matchIndex = matchIndex;
            this.depth = depth;
            this.inputOffset = inputOffset;
            this.inputLength = inputLength;
            this.contentOffset = contentOffset;
            this.contentLength = contentLength;
            this.content = content;
            this.contentEncoding = contentEncoding;
        }

        public long getId() {
            return id;
        }

        public long getParentId() {
            return parentId;
        }

        public String getTemplateId() {
            return templateId;
        }

        public String getTemplateName() {
            return templateName;
        }

        public int getMatchIndex() {
            return matchIndex;
        }

        public int getDepth() {
            return depth;
        }

        public long getInputOffset() {
            return inputOffset;
        }

        public int getInputLength() {
            return inputLength;
        }

        public int getContentOffset() {
            return contentOffset;
        }

        public int getContentLength() {
            return contentLength;
        }

        public String getContent() {
            return content;
        }

        /// @return The charset the frame's own content is shown in: UTF-8 where it is UTF-8, and
        ///         ISO-8859-1, a byte to a character, where it is not; null where the content is a
        ///         slice, or where the server did not say, which is UTF-8. Text taken from it and sent
        ///         back as a sample is encoded in it, to be the bytes it was shown from.
        public String getContentEncoding() {
            return contentEncoding;
        }
    }

    /// A capture as bound in a frame, with where its bytes lie in the frame's content when they
    /// are a slice of it - the tint the content pane paints (design 18 §5.3) - or
    /// [#NOT_A_SLICE] for a value read from a variable or a key-value pair.
    @JsonInclude(Include.NON_NULL)
    public static class Capture {

        @JsonProperty
        private final long frameId;
        @JsonProperty
        private final String name;
        @JsonProperty
        private final String value;
        @JsonProperty
        private final String type;
        @JsonProperty
        private final int contentOffset;
        @JsonProperty
        private final int contentLength;

        @JsonCreator
        public Capture(@JsonProperty("frameId") final long frameId,
                       @JsonProperty("name") final String name,
                       @JsonProperty("value") final String value,
                       @JsonProperty("type") final String type,
                       @JsonProperty("contentOffset") final int contentOffset,
                       @JsonProperty("contentLength") final int contentLength) {
            this.frameId = frameId;
            this.name = name;
            this.value = value;
            this.type = type;
            this.contentOffset = contentOffset;
            this.contentLength = contentLength;
        }

        public int getContentOffset() {
            return contentOffset;
        }

        public int getContentLength() {
            return contentLength;
        }

        public long getFrameId() {
            return frameId;
        }

        public String getName() {
            return name;
        }

        public String getValue() {
            return value;
        }

        public String getType() {
            return type;
        }
    }

    /// A parameter or a declaration a frame's template brought into scope as the frame opened
    /// (design 58 Q13): its name, what it held then and that value's type, both null where it was
    /// unset, and whether it is a parameter. Frame 0 is the document's. A name a capture binds is
    /// a [Capture] instead.
    @JsonInclude(Include.NON_NULL)
    public static class Declared {

        @JsonProperty
        private final long frameId;
        @JsonProperty
        private final String name;
        @JsonProperty
        private final String value;
        @JsonProperty
        private final String type;
        @JsonProperty
        private final boolean parameter;

        /// @param frameId   The frame whose template brought it into scope; 0 for the document.
        /// @param name      Its name.
        /// @param value     What it held as the frame opened, or null where it was unset.
        /// @param type      That value's type, or null where it was unset.
        /// @param parameter Whether it is a parameter.
        @JsonCreator
        public Declared(@JsonProperty("frameId") final long frameId,
                        @JsonProperty("name") final String name,
                        @JsonProperty("value") final String value,
                        @JsonProperty("type") final String type,
                        @JsonProperty("parameter") final boolean parameter) {
            this.frameId = frameId;
            this.name = name;
            this.value = value;
            this.type = type;
            this.parameter = parameter;
        }

        /// @return The frame whose template brought it into scope; 0 for the document.
        public long getFrameId() {
            return frameId;
        }

        /// @return Its name.
        public String getName() {
            return name;
        }

        /// @return What it held as the frame opened, or null where it was unset.
        public String getValue() {
            return value;
        }

        /// @return That value's type, or null where it was unset.
        public String getType() {
            return type;
        }

        /// @return Whether it is a parameter rather than a declaration.
        public boolean isParameter() {
            return parameter;
        }
    }

    /// One group of a frame's match, bound to a capture or not: its number, its name where the
    /// match names it, and where it lies in the frame's content in characters, or
    /// [#NOT_A_SLICE] for a group that did not take part or that the content does not hold.
    @JsonInclude(Include.NON_NULL)
    public static class Group {

        @JsonProperty
        private final long frameId;
        @JsonProperty
        private final int index;
        @JsonProperty
        private final String name;
        @JsonProperty
        private final int contentOffset;
        @JsonProperty
        private final int contentLength;

        @JsonCreator
        public Group(@JsonProperty("frameId") final long frameId,
                     @JsonProperty("index") final int index,
                     @JsonProperty("name") final String name,
                     @JsonProperty("contentOffset") final int contentOffset,
                     @JsonProperty("contentLength") final int contentLength) {
            this.frameId = frameId;
            this.index = index;
            this.name = name;
            this.contentOffset = contentOffset;
            this.contentLength = contentLength;
        }

        public long getFrameId() {
            return frameId;
        }

        public int getIndex() {
            return index;
        }

        public String getName() {
            return name;
        }

        public int getContentOffset() {
            return contentOffset;
        }

        public int getContentLength() {
            return contentLength;
        }
    }

    /// What a frame wrote: offset and length in characters of the output, or in events.
    @JsonInclude(Include.NON_NULL)
    public static class OutputSpan {

        @JsonProperty
        private final long frameId;
        @JsonProperty
        private final long offset;
        @JsonProperty
        private final long length;
        @JsonProperty
        private final String unit;

        @JsonCreator
        public OutputSpan(@JsonProperty("frameId") final long frameId,
                          @JsonProperty("offset") final long offset,
                          @JsonProperty("length") final long length,
                          @JsonProperty("unit") final String unit) {
            this.frameId = frameId;
            this.offset = offset;
            this.length = length;
            this.unit = unit;
        }

        public long getFrameId() {
            return frameId;
        }

        public long getOffset() {
            return offset;
        }

        public long getLength() {
            return length;
        }

        public String getUnit() {
            return unit;
        }
    }

    /// What one top-level instruction of a frame's body wrote: the instruction by its index in
    /// the template's body, and its output in characters of the output, or in events (design 18 §5.5).
    @JsonInclude(Include.NON_NULL)
    public static class Instruction {

        @JsonProperty
        private final long frameId;
        @JsonProperty
        private final int index;
        @JsonProperty
        private final long offset;
        @JsonProperty
        private final long length;
        @JsonProperty
        private final String unit;

        @JsonCreator
        public Instruction(@JsonProperty("frameId") final long frameId,
                           @JsonProperty("index") final int index,
                           @JsonProperty("offset") final long offset,
                           @JsonProperty("length") final long length,
                           @JsonProperty("unit") final String unit) {
            this.frameId = frameId;
            this.index = index;
            this.offset = offset;
            this.length = length;
            this.unit = unit;
        }

        public long getFrameId() {
            return frameId;
        }

        public int getIndex() {
            return index;
        }

        public long getOffset() {
            return offset;
        }

        public long getLength() {
            return length;
        }

        public String getUnit() {
            return unit;
        }
    }

    /// A template tried at a place in a frame's content, and whether it matched.
    @JsonInclude(Include.NON_NULL)
    public static class Attempt {

        @JsonProperty
        private final long parentFrameId;
        @JsonProperty
        private final String templateId;
        @JsonProperty
        private final boolean matched;
        @JsonProperty
        private final long inputOffset;
        @JsonProperty
        private final int contentOffset;
        @JsonProperty
        private final long nanos;

        @JsonCreator
        public Attempt(@JsonProperty("parentFrameId") final long parentFrameId,
                       @JsonProperty("templateId") final String templateId,
                       @JsonProperty("matched") final boolean matched,
                       @JsonProperty("inputOffset") final long inputOffset,
                       @JsonProperty("contentOffset") final int contentOffset,
                       @JsonProperty("nanos") final long nanos) {
            this.parentFrameId = parentFrameId;
            this.templateId = templateId;
            this.matched = matched;
            this.inputOffset = inputOffset;
            this.contentOffset = contentOffset;
            this.nanos = nanos;
        }

        public long getParentFrameId() {
            return parentFrameId;
        }

        public String getTemplateId() {
            return templateId;
        }

        public boolean isMatched() {
            return matched;
        }

        public long getInputOffset() {
            return inputOffset;
        }

        public int getContentOffset() {
            return contentOffset;
        }

        public long getNanos() {
            return nanos;
        }
    }

    /// A template's totals: every run profiles (design 18 §5.8).
    @JsonInclude(Include.NON_NULL)
    public static class Timing {

        @JsonProperty
        private final String templateId;
        @JsonProperty
        private final long attempts;
        @JsonProperty
        private final long matched;
        @JsonProperty
        private final long nanos;

        @JsonCreator
        public Timing(@JsonProperty("templateId") final String templateId,
                      @JsonProperty("attempts") final long attempts,
                      @JsonProperty("matched") final long matched,
                      @JsonProperty("nanos") final long nanos) {
            this.templateId = templateId;
            this.attempts = attempts;
            this.matched = matched;
            this.nanos = nanos;
        }

        public String getTemplateId() {
            return templateId;
        }

        public long getAttempts() {
            return attempts;
        }

        public long getMatched() {
            return matched;
        }

        public long getNanos() {
            return nanos;
        }
    }
}
