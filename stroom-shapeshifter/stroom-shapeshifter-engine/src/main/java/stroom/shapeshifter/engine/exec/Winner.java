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

import stroom.shapeshifter.config.Cast;
import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.engine.graph.CompiledCapture;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.VarName;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.value.Comparisons;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.format.api.Records;

/// What a winning match does (design 55 S11), whatever strategy chose it: a counted match restarts
/// its captures' lists on a first match (E19), reports what it skipped, sets the engine's counters
/// and, where it is wanted, opens its frame, binds its captures, runs its body through the body
/// interpreter and measures the output; an eater runs its body and counts nothing; a record is
/// counted and run as a byte match is, beside it. One method each for what every strategy shares,
/// so that their compiled form is one. One a run, built by [Run] and handed to its [Level] and the
/// strategies.
final class Winner {

    /// A record's content where its format has no image of it: nothing, which no body can dispatch.
    private static final TypedValue NO_IMAGE = TypedValue.utf8(new byte[0]);

    private final Instrument instrument;
    // Whether the instrument traces what the run holds (design 53 W4): only then are captures and
    // instructions reported
    private final boolean traced;
    private final MessageLog messages;
    private final VarRegistry vars;
    private final FunctionRuntime functions;
    private final FrameTrace trace;
    private final LevelReport report;
    private final Body body;

    /// What a run's winning matches do.
    ///
    /// @param body       the run's body interpreter
    /// @param instrument the run's instrument, the level's own
    /// @param messages   the run's messages
    /// @param vars       the run's variables
    /// @param functions  the run's functions
    /// @param trace      the run's frame tree
    /// @param report     what the run's levels say
    Winner(final Body body,
           final Instrument instrument,
           final MessageLog messages,
           final VarRegistry vars,
           final FunctionRuntime functions,
           final FrameTrace trace,
           final LevelReport report) {
        this.body = body;
        this.instrument = instrument;
        this.traced = instrument.traces();
        this.messages = messages;
        this.vars = vars;
        this.functions = functions;
        this.trace = trace;
        this.report = report;
    }

    /// Process a counting winner: the first-match restart of its captures' lists (E19), the skip report, the
    /// engine's counter variables, and — when the match is wanted — captures, body and
    /// instrumentation. One method because it is the hottest processing the engine does, and
    /// every dispatch mode must share its compiled form rather than carrying a copy each.
    ///
    /// @param candidate    the winner
    /// @param match        its match
    /// @param matchCount   its count, this match included
    /// @param data         the content it matched in
    /// @param cursor       where the pass started in `data`
    /// @param locateBase   the value such that `locateBase + match.matchStart()` is the
    ///                     match's absolute input offset, or [Instrument#UNLOCATABLE]
    /// @param out          where its body writes
    /// @param ignoreErrors the level's gate
    /// @param depth        the level's depth
    /// @param reportSkips whether a skipped prefix earns a report — the ordered modes say so,
    ///                     `any` never does, because DS3 gates the report on sequence order
    void processMatch(final CompiledTemplate candidate,
                      final MatchResult match,
                      final int matchCount,
                      final byte[] data,
                      final int cursor,
                      final long locateBase,
                      final Output out,
                      final boolean ignoreErrors,
                      final int depth,
                      final boolean reportSkips) {
        if (depth == 0) {
            functions.countRecord();
        }
        final Template template = candidate.template();
        if (matchCount == 1) {
            // The lists this template's captures fill restart with its first match of a
            // sequence — DS3's rule (E19), kept as the capture's own; which names are lists was
            // settled when the template compiled.
            for (final VarName name : candidate.clearNames()) {
                vars.clear(name);
            }
        }
        if (reportSkips) {
            report.skipped(template, match, data, cursor, locateBase, ignoreErrors);
        }
        vars.frames().match(matchCount);
        vars.frames().place();
        // A linear scan over an int[], not a Set.contains: this runs on every match, and the
        // set is a handful of indices at most — usually one (design 33 §11).
        final int[] onlyMatch = candidate.onlyMatch();
        boolean wanted = onlyMatch == null;
        if (!wanted) {
            for (final int only : onlyMatch) {
                if (only == matchCount) {
                    wanted = true;
                    break;
                }
            }
        }
        if (wanted) {
            runBody(candidate, match, matchCount, out, locateBase, ignoreErrors, depth);
        }
    }

    /// An eater's win: the body runs, its content empty or not — often to say what was swallowed —
    /// and nothing counts. An eater opens no frame, so what its body says is placed where it matched
    /// (design 53 W3).
    ///
    /// @param candidate    the eater
    /// @param match        its match
    /// @param out          where its body writes
    /// @param locateBase   where its match lies in the input, or [Instrument#UNLOCATABLE]
    /// @param ignoreErrors the level's gate
    /// @param depth        the level's depth
    void processEater(final CompiledTemplate candidate,
                      final MatchResult match,
                      final Output out,
                      final long locateBase,
                      final boolean ignoreErrors,
                      final int depth) {
        final TypedValue swallowed = content(candidate, match);
        final long outerPlace = messages.about(Level.locate(locateBase, match.matchStart()));
        enter(candidate);
        body.body(candidate.body(), match, 1, swallowed, out,
                locateBase, ignoreErrors, depth);
        exit(candidate);
        messages.about(outerPlace);
    }

    /// Enter a template's execution: its declarations come into being, unset (design 35 §4).
    /// Only a template that declares pays anything — the field templates of a record push
    /// nothing — and what an entry costs is an index and a few array writes per declared name.
    ///
    /// @param candidate the template entered
    void enter(final CompiledTemplate candidate) {
        if (candidate.declared().length > 0) {
            vars.push(candidate.declared(), candidate.initial());
            // Its parameters are among them, at their defaults; the apply's arguments set them
            body.bindArguments(candidate);
        }
    }

    /// Leave it: every declared name restores to what it held outside, which was unset.
    ///
    /// @param candidate the template left, the one last entered
    void exit(final CompiledTemplate candidate) {
        if (candidate.declared().length > 0) {
            vars.pop();
        }
    }

    /// The content a match hands its body: a delimiter template's is the field, group 1, and
    /// every other template's is the whole match, group 0 — the group that carries the
    /// delimiter too, which is why a delimiter's group 0 is not it. Which group that is was
    /// decided when the template compiled; the fallback to group 0 is for a match that produced
    /// no such group.
    private static TypedValue content(final CompiledTemplate candidate, final MatchResult match) {
        final int contentGroup = candidate.contentGroup();
        return match.group(contentGroup) != null ? match.group(contentGroup) : match.group(0);
    }

    /// A wanted match, its content empty or not: instrumented, its captures bound, its body run, its output measured.
    private void runBody(final CompiledTemplate candidate,
                         final MatchResult match,
                         final int matchCount,
                         final Output out,
                         final long locateBase,
                         final boolean ignoreErrors,
                         final int depth) {
        final Template template = candidate.template();
        final TypedValue content = content(candidate, match);
        final long frameId = trace.openFrame(depth, content);
        final long inputOffset = Level.locate(locateBase, match.matchStart());
        final int contentOffset = trace.contentOffset(depth, content, inputOffset);
        trace.matched(frameId, depth, candidate, match, matchCount, inputOffset,
                match.advance() - match.matchStart(), contentOffset, content);
        // Declared before the captures bind, so a template capturing a name it declares — a
        // recursive walk keeping each level's own — binds this execution's, not the outer one's.
        enter(candidate);
        if (traced) {
            body.reportDeclared(candidate, frameId);
        }
        bindCaptures(candidate, match, matchCount, frameId, content);
        final long before = out.sink().position();
        if (instrument == Instrument.NONE) {
            body.body(candidate.body(), match, matchCount, content, out,
                    locateBase, ignoreErrors, depth);
        } else {
            final long outer = trace.currentFrame();
            // Its body's messages are placed by its frame, not by an eater it runs within
            final long outerPlace = messages.about(Instrument.UNLOCATABLE);
            trace.runIn(frameId);
            if (traced) {
                body.watchedBody(candidate.body(), match, matchCount, content, out,
                        locateBase, ignoreErrors, depth, frameId);
            } else {
                body.body(candidate.body(), match, matchCount, content, out,
                        locateBase, ignoreErrors, depth);
            }
            trace.runIn(outer);
            messages.about(outerPlace);
        }
        exit(candidate);
        instrument.onOutput(frameId, template.id(), matchCount, before, out.sink().position() - before,
                out.sink().unit());
    }

    /// A record's counted match: what [#processMatch] does for a byte match, less the skip report,
    /// which a reader has no cursor to make. Written out again rather than shared so that the byte
    /// path's compiled form is the one it had.
    ///
    /// @param candidate    the template that took the record
    /// @param match        the record, as the template's groups
    /// @param matchCount   its count, this record included
    /// @param records      the reading, which says where the record lies
    /// @param inputOffset  where the record lies in the input, or [Instrument#UNLOCATABLE]
    /// @param locateBase   where what its body dispatches is placed from: the record's offset when
    ///                     its image is the input's bytes, and [Instrument#UNLOCATABLE] otherwise
    /// @param out          where its body writes
    /// @param ignoreErrors the level's gate
    /// @param depth        the level's depth
    void processRecord(final CompiledTemplate candidate,
                       final MatchResult match,
                       final int matchCount,
                       final Records records,
                       final long inputOffset,
                       final long locateBase,
                       final Output out,
                       final boolean ignoreErrors,
                       final int depth) {
        if (depth == 0) {
            functions.countRecord();
        }
        if (matchCount == 1) {
            for (final VarName name : candidate.clearNames()) {
                vars.clear(name);
            }
        }
        vars.frames().match(matchCount);
        vars.frames().place();
        final int[] onlyMatch = candidate.onlyMatch();
        boolean wanted = onlyMatch == null;
        if (!wanted) {
            for (final int only : onlyMatch) {
                if (only == matchCount) {
                    wanted = true;
                    break;
                }
            }
        }
        if (wanted) {
            runRecord(candidate, match, matchCount, records, inputOffset, locateBase, out, ignoreErrors, depth);
        }
    }

    /// A wanted record: [#runBody] for a match whose content may be absent. A record's content is
    /// its image, `image()`, which a container or a columnar file has not got (design 42 ruling 2);
    /// its body runs all the same, over its fields, where a byte match with no content has nothing
    /// to run over. The content is placed in its parent's only when it is the input's own bytes;
    /// otherwise the frame carries them.
    private void runRecord(final CompiledTemplate candidate,
                           final MatchResult match,
                           final int matchCount,
                           final Records records,
                           final long inputOffset,
                           final long locateBase,
                           final Output out,
                           final boolean ignoreErrors,
                           final int depth) {
        final Template template = candidate.template();
        final TypedValue content = image(match);
        final long frameId = trace.openFrame(depth, content);
        final int contentOffset = locateBase == Instrument.UNLOCATABLE
                ? Instrument.NOT_A_SLICE
                : trace.contentOffset(depth, content, inputOffset);
        // A record's length as the trace counts it, which no record a level offers reaches
        final int length = records.start() == Records.NOWHERE
                ? 0
                : (int) Math.min(Integer.MAX_VALUE, records.end() - records.start());
        trace.matched(frameId, depth, candidate, match, matchCount, inputOffset, length, contentOffset, content);
        enter(candidate);
        if (traced) {
            body.reportDeclared(candidate, frameId);
        }
        bindCaptures(candidate, match, matchCount, frameId, content);
        final long before = out.sink().position();
        if (instrument == Instrument.NONE) {
            body.body(candidate.body(), match, matchCount, content, out,
                    locateBase, ignoreErrors, depth);
        } else {
            final long outer = trace.currentFrame();
            // Its body's messages are placed by its frame, not by an eater it runs within
            final long outerPlace = messages.about(Instrument.UNLOCATABLE);
            trace.runIn(frameId);
            if (traced) {
                body.watchedBody(candidate.body(), match, matchCount, content, out,
                        locateBase, ignoreErrors, depth, frameId);
            } else {
                body.body(candidate.body(), match, matchCount, content, out,
                        locateBase, ignoreErrors, depth);
            }
            trace.runIn(outer);
            messages.about(outerPlace);
        }
        exit(candidate);
        instrument.onOutput(frameId, template.id(), matchCount, before, out.sink().position() - before,
                out.sink().unit());
    }

    /// A record's content: its image, or nothing where the format has none or the record is a
    /// value handed on.
    ///
    /// @param match the record, as a template's groups
    /// @return its image, or an empty one
    static TypedValue image(final MatchResult match) {
        return match.image() instanceof final TypedValue.Bytes image ? image : NO_IMAGE;
    }

    /// A wanted match's captures bound, its declarations' cast and placed: see the comment that opens it.
    ///
    /// @param compiledTemplate the template that matched
    /// @param match            its match
    /// @param matchCount       its count, this match included
    /// @param frameId          the frame it opened
    /// @param content          its content
    void bindCaptures(final CompiledTemplate compiledTemplate,
                      final MatchResult match,
                      final int matchCount,
                      final long frameId,
                      final TypedValue content) {
        // This method is kept whole, and so above the JIT's hot-method size, on purpose: inlined
        // into the level's match loop it crowds the regex match itself out of that compilation
        // ("already compiled into a big method"), which read regex_lines 20% down when the
        // key-value pair was moved out of line to let it inline (2026-09-15). TestMethodSizes
        // holds it there.
        for (final CompiledCapture capture : compiledTemplate.captures()) {
            if (capture.source() instanceof final CompiledCapture.Source.KeyValue keyValue) {
                // The pair goes into the map the capture names (design 35 §5): the key read out
                // of the data is a key, not a variable, and a later pair with the same key
                // replaces the earlier — a map has keys, not positions. The key is the bytes
                // the match holds, as a value; nothing decodes it to text on the way.
                final TypedValue key = CompiledRefs.resolveValue(keyValue.key(), match, matchCount, vars);
                if (key != null) {
                    final TypedValue value = CompiledRefs.resolveValue(keyValue.value(), match, matchCount, vars);
                    if (value != null) {
                        vars.put(capture.name(), key, cast(value, capture.as()));
                    }
                }
                continue;
            }
            // A capture is a slice of the input, stored as the match tagged it: nothing is
            // transcoded until a consumer asks for text (design 25).
            final TypedValue read = switch (capture.source()) {
                case final CompiledCapture.Source.Group group -> match.group(group.group());
                case final CompiledCapture.Source.Select select -> {
                    if (capture.target() == Declaration.Type.BYTES) {
                        // Bytes are taken as they are, a stream never read (design 50 S3) and
                        // held bytes never copied (design 51 M5); anything else is made bytes below
                        yield CompiledRefs.resolveValue(select.ref(), match, matchCount, vars);
                    }
                    final byte[] bytes = CompiledRefs.resolve(select.ref(), match, matchCount, vars);
                    yield bytes == null ? null : TypedValue.utf8(bytes);
                }
                case final CompiledCapture.Source.KeyValue ignored ->
                        throw new IllegalStateException("key-value bound above");
            };
            // Bytes are made before a trace sees them, so the trace shows what is held, not text a
            // stream never reads (S3); a cast into bytes is refused when the configuration compiles
            final TypedValue value = capture.target() == Declaration.Type.BYTES
                    ? bytes(read)
                    : cast(read, capture.as());
            if (value != null && traced) {
                // Placed when the group and the content are ranges of one array - a slice's
                // array is the level's, a copy's is its own - and the group lies within the
                // content (a delimiter's group 0 holds the delimiter its field does not).
                final int at = read instanceof final TypedValue.Bytes bytes
                        && content instanceof final TypedValue.Bytes range
                        && bytes.readArray() == range.readArray()
                        && bytes.readOffset() >= range.readOffset()
                        && bytes.readOffset() + bytes.readLength() <= range.readOffset() + range.readLength()
                        ? bytes.readOffset() - range.readOffset()
                        : Instrument.NOT_A_SLICE;
                // Bytes are shown by what they are, held or a window, never decoded whole for a
                // trace (design 51 M5): held, as a window onto the array they are in
                instrument.onCapture(frameId, compiledTemplate.template().id(), capture.name().name(),
                        capture.target() == Declaration.Type.BYTES ? window(value) : value,
                        matchCount, at, at == Instrument.NOT_A_SLICE
                                ? 0
                                : ((TypedValue.Bytes) read).readLength());
            }
            // A capture is a value source (design 35 §4): it assigns the scalar it names, or puts
            // at this match's position in the list it names. An unmatched capture — or a cast
            // that failed — is absence, assigned or appended the same way (design 25 §9, 35 §8),
            // so a name never keeps what the previous record left and positions stay aligned.
            if (capture.target() == Declaration.Type.LIST) {
                // Match numbers are 1-based positions; the list is indexed from 0 (design 35 §5).
                vars.setAt(capture.name(), matchCount - 1, value);
            } else {
                vars.set(capture.name(), value);
            }
        }
    }

    /// What a capture into bytes holds (design 51 M5): a stream or held bytes, as they are, the
    /// array a match made never copied (D37); anything else as its UTF-8 bytes. Absence stays
    /// absence.
    private static TypedValue bytes(final TypedValue value) {
        if (value == null || value instanceof TypedValue.Stream || value instanceof TypedValue.Bytes) {
            return value;
        }
        return TypedValue.utf8(value.asUtf8());
    }

    /// Bytes as a trace is shown them: a stream as it is, held bytes as a window onto their array,
    /// copying nothing, in the encoding they are text in.
    private static TypedValue window(final TypedValue value) {
        if (value instanceof final TypedValue.Bytes held) {
            return TypedValue.Stream.of(held.readArray(), held.readOffset(), held.readOffset() + held.readLength())
                    .in(held.encoding());
        }
        return value;
    }

    /// Where a value lies in a content, or [Instrument#NOT_A_SLICE]: placed when the two are
    /// ranges of one array — a slice's array is the level's, a copy's is its own — and the value
    /// lies within the content.
    ///
    /// @param value   a group or a capture
    /// @param content the frame's content
    /// @return the value's offset in the content, or [Instrument#NOT_A_SLICE]
    static int placeIn(final TypedValue value, final TypedValue content) {
        return value instanceof final TypedValue.Bytes bytes
               && content instanceof final TypedValue.Bytes range
               && bytes.readArray() == range.readArray()
               && bytes.readOffset() >= range.readOffset()
               && bytes.readOffset() + bytes.readLength() <= range.readOffset() + range.readLength()
                ? bytes.readOffset() - range.readOffset()
                : Instrument.NOT_A_SLICE;
    }

    /// The capture's declared kind, applied once at bind (design 25 §9.1, D50): the casting
    /// table's reading, absent when it has none; `string` keeps the bytes and fills their
    /// UTF-8 form now, so no consumer decodes later.
    private static TypedValue cast(final TypedValue value, final Cast as) {
        if (value == null || as == null) {
            return value;
        }
        final TypedValue cast = Comparisons.cast(value, as);
        if (as == Cast.STRING && cast instanceof final TypedValue.Bytes bytes) {
            bytes.asUtf8();
        }
        return cast;
    }
}
