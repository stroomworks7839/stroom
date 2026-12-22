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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.Dispatch;
import stroom.shapeshifter.config.Severity;
import stroom.shapeshifter.engine.function.RunMode;
import stroom.shapeshifter.engine.function.Services;
import stroom.shapeshifter.engine.graph.CompiledOp;
import stroom.shapeshifter.engine.graph.CompiledProject;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.graph.RootPlan;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.output.OutputSink;
import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.text.RegexEncodings;
import stroom.shapeshifter.engine.text.Transcode;
import stroom.shapeshifter.engine.value.ByteSource;
import stroom.shapeshifter.engine.value.EventsRefused;
import stroom.shapeshifter.engine.value.HolderRefused;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.regex.MatchLimitException;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;

/// One run of a compiled configuration over one input.
///
/// Owns what a run is, and builds it: the graph, the sink, the messages, the function runtime,
/// the variables, and the level dispatcher and the body interpreter wired to each other, and the
/// encoding in force. It
/// settles the byte-order mark, splits the document template's body around its
/// `apply-templates` — the prologue written once at the start, the tail once at the end,
/// the loop between them handing the input to the level, window by window or held whole —
/// and turns an abort into the run's last message.
public final class Run {

    private final CompiledProject compiled;
    /// The run's sink paired with what it accepts, once (design 25 §3).
    private final Output out;
    /// What a prologue or a tail works on: nothing.
    private static final TypedValue NO_CONTENT = TypedValue.utf8(new byte[0]);

    private final MessageLog messages;
    /// The functions bound to this run, and what they may reach (design 26).
    private final FunctionRuntime functions;

    /// The body interpreter, which the level hands a winning match's body to.
    private final Body body;
    /// The dispatcher of one level against one region, which the body's apply-templates hands a region to.
    private final Level level;
    /// The encoding in force: the one the graph was compiled for, settled before anything runs
    /// (design 32). A byte-order mark naming a transcode-family encoding refuses the run, and one
    /// naming anything else the graph was not compiled for is warned about ([#applyMark]).
    private final Encoding encoding;
    /// Whether the run is traced ([Instrument#traces()]): a traced root slices its groups so the
    /// trace can place captures, a whole buffer's and a window's alike.
    private final boolean watched;

    private Run(final CompiledProject compiled,
                final OutputSink sink,
                final Instrument instrument,
                final RunMode mode,
                final Services services) {
        this.compiled = compiled;
        this.out = Output.of(sink);
        this.encoding = compiled.encoding();
        this.messages = new MessageLog(instrument);
        this.messages.addAll(compiled.warnings());
        this.functions = new FunctionRuntime(compiled.functions(), mode, services, messages);
        // The level hands a winning match's body to the body, whose apply-templates hands a region
        // back to the level: built in turn, the level told its body once both exist
        final VarRegistry vars = new VarRegistry(compiled.names());
        final FrameTrace trace = new FrameTrace(instrument);
        final LevelReport report = new LevelReport(messages, encoding);
        final Matching matching = new Matching(vars, encoding);
        this.level = new Level(instrument, messages, vars, matching, trace, report);
        this.body = new Body(compiled, instrument, messages, functions, encoding, vars, level);
        this.body.walksWith(new Walks(body, vars, messages));
        final Winner winner = new Winner(body, instrument, messages, vars, functions, trace, report);
        this.level.runsWith(body, winner,
                new LaxLevel(winner, level, matching, instrument, messages, vars, trace, report),
                new RecordOffer(winner, level, body, instrument, messages, vars, trace, report));
        this.watched = keepsWindow(instrument, compiled);
        this.messages.frames(trace::currentFrame);
    }

    /// Run a compiled configuration over a stream, through the window: memory is bounded by the
    /// configuration's buffer size, and a single match must fit within it (E13, design 23). A
    /// stream root's input is never held, and a stream is read once in order: a project that seeks
    /// ([CompiledProject#seeks()]) is refused over it, before it is read (design 51 M1), and is to
    /// be run over a [StreamSource] that seeks.
    ///
    /// @param mode     normal, or a preview, which does not call impure functions (design 26 §4)
    /// @param services what the functions bound to this run may reach
    /// @return everything the engine had to say, in the order it said it
    public static List<Message> stream(final CompiledProject compiled,
                                       final InputStream input,
                                       final OutputSink sink,
                                       final Instrument instrument,
                                       final RunMode mode,
                                       final Services services) {
        return new Run(compiled, sink, instrument, mode, services).run(StreamSource.forward(input), false);
    }

    /// Run a compiled configuration over a source, through the window, as a run over a stream is: a
    /// project that seeks ([CompiledProject#seeks()]) reads the source where it lies, and is refused
    /// before it reads where the source does not seek, or does not say its length (design 51 M1):
    /// the caller makes an input seekable, the engine copies nothing. An input to be transcoded is
    /// read once in order whatever its source, since what is decoded is no longer where the source
    /// has it.
    ///
    /// @param compiled   the configuration, compiled
    /// @param input      the input's bytes as stored: the run closes every reader it opens on the
    ///                   source, and whatever backs the source stays its caller's
    /// @param sink       where the output is written
    /// @param instrument what watches the run, or [Instrument#NONE]
    /// @param mode       normal, or a preview, which does not call impure functions (design 26 §4)
    /// @param services   what the functions bound to this run may reach
    /// @return everything the engine had to say, in the order it said it
    public static List<Message> stream(final CompiledProject compiled,
                                       final StreamSource input,
                                       final OutputSink sink,
                                       final Instrument instrument,
                                       final RunMode mode,
                                       final Services services) {
        return new Run(compiled, sink, instrument, mode, services).run(input, false);
    }

    /// Run a compiled configuration over an input held whole. A match sequence's absolute seek
    /// needs it — meaningless over a window — and a whole buffer has no edge for a match to run
    /// into.
    ///
    /// @param mode     normal, or a preview, which does not call impure functions (design 26 §4)
    /// @param services what the functions bound to this run may reach
    /// @return everything the engine had to say, in the order it said it
    public static List<Message> whole(final CompiledProject compiled,
                                      final InputStream input,
                                      final OutputSink sink,
                                      final Instrument instrument,
                                      final RunMode mode,
                                      final Services services) {
        return new Run(compiled, sink, instrument, mode, services).run(StreamSource.forward(input), true);
    }

    /// Whether a run watched by an instrument keeps its window's arrays, its groups slices of them:
    /// where the instrument traces what the run holds, and where it wants only positions but the
    /// project hands on a group of a match, whose level is placed by the group's offset in the match
    /// (design 53 W4 and its review). Otherwise a run in Stroom copies its groups and holds no window
    /// but its own, as an unwatched run does.
    ///
    /// @param instrument what watches the run
    /// @param compiled   the project run
    /// @return whether the run keeps its window's arrays
    static boolean keepsWindow(final Instrument instrument, final CompiledProject compiled) {
        return instrument.traces() || instrument != Instrument.NONE && compiled.handsOnGroups();
    }

    /// A transcode-family source becomes UTF-8 bytes before the window machinery reads it (design
    /// 19 phase 6): reported by default, replaced under `ignore-errors`. Never a stream root's
    /// input, which stays as stored (design 50 Q-P9): one that reads a binary format reads bytes no
    /// encoding describes, and the compile refuses any other over a transcode-family source.
    private InputStream transcoded(final InputStream input) {
        return Transcode.wrap(input, compiled.transcodeFrom().charset(), compiled.project().source().ignoreErrors());
    }

    // Whether the input is decoded to UTF-8 before the window reads it
    private boolean transcodes() {
        return compiled.transcodeFrom() != null && compiled.rootPlan().stream() == null;
    }

    /// Run to the end, an abort included, and return everything the engine had to say. The input is
    /// a stream over its source (design 50 0c), read once in order where nothing better is handed
    /// to the run: the root reads it so, and phase 2 hands it to a configuration as a stream. An
    /// input to be transcoded is opened, decoded as it is read, and closed within the run, so a
    /// failure to read or close it is the run's last message.
    private List<Message> run(final StreamSource input, final boolean wholeBuffer) {
        // A run held whole reads its input into memory, where anything may seek in it
        if (!wholeBuffer && refusesToSeek(input)) {
            return List.copyOf(messages);
        }
        try (InputStream decoding = transcodes() ? input.open(0) : null) {
            functions.bind();
            final StreamSource read = decoding == null
                    ? input
                    : StreamSource.forward(transcoded(decoding));
            document(TypedValue.Stream.over(read), wholeBuffer);
        } catch (final IOException e) {
            // The transcoded input could not be closed, every byte read: said, as a failed read is
            messages.add(new Message(Severity.FATAL, "Reading the input failed: " + e));
        } catch (final AbortRun ignored) {
            // The fatal message is the last thing the run has to say.
        } catch (final UncheckedIOException e) {
            // The input failed mid-read. Everything already said still stands, so the failure
            // joins the messages rather than throwing them away.
            messages.add(new Message(Severity.FATAL, "Reading the input failed: " + e.getCause()));
        } catch (final OutputSink.StructureException e) {
            // A write the sink could not place — text at document level on the event sink is
            // the case — rather than a structural call, which structure() has already named.
            // The same rule as above: a misplaced write is the run's last message, not an
            // exception through the caller.
            messages.add(new Message(Severity.FATAL, "Output structure: " + e.getMessage()));
        } catch (final StreamRefused e) {
            // A stream's read the configuration asked for and cannot have (design 50 S10): the
            // run's last word, as a misplaced write is.
            messages.add(new Message(Severity.FATAL, "Reading bytes: " + e.getMessage()));
        } catch (final HolderRefused e) {
            // A stream or a collection read as a scalar, reached through data the compile does not
            // see (55/C27): the run's last word, as a refused stream's read is
            messages.add(new Message(Severity.FATAL, "Reading a value: " + e.getMessage()));
        } catch (final EventsRefused e) {
            // A reader's events read as what they are not, which a collection hid from the compile
            // (design 51 step 3c): the run's last word, as a refused stream's is
            messages.add(new Message(Severity.FATAL, "Reading a reader's events: " + e.getMessage()));
        } catch (final MatchLimitException e) {
            // A pattern run outside any level, a condition's in the document's body among them, that ran
            // out of its step budget; one in a level is said by the level, which knows its mode
            messages.add(new Message(Severity.FATAL, "A pattern ran out of steps, and the run stopped: "
                                                     + e.getMessage()));
        }
        return List.copyOf(messages);
    }

    // Whether the project seeks in an input that cannot be sought in, which a FATAL naming the
    // template says before a byte is read (design 51 M1): the caller copies, the engine does not.
    // A source that seeks and does not say its length is read once in order, as Stroom's copy and
    // the formats that seek treat it
    private boolean refusesToSeek(final StreamSource input) {
        final RootPlan.Seek seek = compiled.seeks().orElse(null);
        if (seek == null
            || (input.access() == StreamSource.Access.SEEKABLE && input.length() != StreamSource.UNKNOWN)) {
            return false;
        }
        messages.add(new Message(Severity.FATAL, seek.reason() + ", and its input is read once in order: it "
                                                 + "must be handed a source that seeks, and is not run"));
        return true;
    }

    /// The document template: its prologue, the loop over the input where its apply-templates was,
    /// its tail.
    private void document(final TypedValue.Stream input, final boolean wholeBuffer) {
        // Which template is the document, where its apply-templates sits, what the loop
        // dispatches to and under which dispatch: all settled when the project compiled, because
        // none of it depends on the input. It was re-derived per run, which is per stream in a
        // pipeline processing many (design 29 §3.5).
        final RootPlan plan = compiled.rootPlan();
        final CompiledTemplate[] roots = plan.roots();
        final Dispatch rootDispatch = plan.dispatch();
        final boolean rootIgnoreErrors = plan.ignoreErrors();

        final MatchResult nothing = MatchResult.empty();

        // The source template's execution is the run (design 35 §4): what it declares lasts
        // from before the prologues to after the tails, however the input is read.
        body.enterSource();

        // What comes before the apply-templates, with any element it sits inside opened on the
        // way down (design 21 phase 2b: `element records { apply-templates }` is the shape the
        // migration takes, and the sink's deferred start tag is what makes opening-then-looping
        // serialise as if the body had run in one piece).
        for (int i = 0; i < plan.prologues().length; i++) {
            body.body(plan.prologues()[i], nothing, 0, NO_CONTENT, out, 0L, rootIgnoreErrors,
                    0);
            if (i < plan.opened().length) {
                final CompiledOp.Element element = plan.opened()[i];
                body.structure(() -> out.sink().startElement(element.name(), element.namespace(),
                        element.omitIfEmpty()),
                        "element", element.name());
            }
        }

        if (plan.stream() != null) {
            streamRoot(plan, rootIgnoreErrors, input, wholeBuffer);
        } else {
            body.withRootArguments(plan.args(),
                    () -> dispatchInput(roots, rootDispatch, rootIgnoreErrors, input, wholeBuffer));
        }

        // And what comes after it, closing the opened elements on the way back up.
        for (int i = plan.tails().length - 1; i >= 0; i--) {
            body.body(plan.tails()[i], nothing, 0, NO_CONTENT, out, 0L, rootIgnoreErrors,
                    0);
            if (i > 0) {
                final CompiledOp.Element element = plan.opened()[i - 1];
                body.structure(out.sink()::endElement, "element", element.name());
            }
        }
        body.leaveSource();
    }

    /// A stream root (design 50 §15, Q-P8): the document's body run once over the input as a
    /// stream, its group 0. A whole-buffer run's input is held already, a stream over memory. A
    /// streamed run's is never held (3e): a document that reads it once reads it once in order
    /// (Q-S1), whatever source it comes from, one that seeks included (a stored part, design 51
    /// step 1e); any other seeks in it, and was refused before the run began where the input does
    /// not seek (design 51 M1), so it is handed the input where it lies. The bytes are as
    /// stored (Q-P9): what a byte-order mark means, or whether one is a mark at all, is the
    /// configuration's to say.
    private void streamRoot(final RootPlan plan,
                            final boolean rootIgnoreErrors,
                            final TypedValue.Stream stream,
                            final boolean wholeBuffer) {
        final CompiledTemplate document = plan.stream();
        // The stream says what its bytes are text in, the source's encoding, for a text format to
        // decode them by: they are never transcoded here
        final Encoding stored = compiled.transcodeFrom() != null ? compiled.transcodeFrom() : encoding;
        final TypedValue.Stream input;
        if (wholeBuffer) {
            // A reader of a source that holds a resource, a file's channel, is closed once read
            final byte[] all;
            try (InputStream opened = stream.open()) {
                all = InputWindow.readAll(opened);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
            input = TypedValue.Stream.of(all, 0, all.length);
        } else {
            input = stream;
        }
        body.streamRootSource(input.source());
        final int advance = input.length() == StreamSource.UNKNOWN
                ? 0
                : (int) Math.min(input.length(), Integer.MAX_VALUE);
        final MatchResult match = new MatchResult(new TypedValue[]{input.in(stored)}, advance, 0);
        level.document(document, match, out, rootIgnoreErrors);
    }

    /// Hand the input to the root level: a run over the input held whole addresses it in one piece,
    /// and any other streams it through the window (E13, design 23). The byte-order mark is read
    /// once at the front, whichever way, and counts toward every absolute offset.
    private void dispatchInput(final CompiledTemplate[] roots,
                               final Dispatch rootDispatch,
                               final boolean rootIgnoreErrors,
                               final TypedValue.Stream stream,
                               final boolean wholeBuffer) {
        // A reader of a source that holds a resource, a file's channel, is closed with the loop
        try (InputStream input = stream.open()) {
            dispatchInput(roots, rootDispatch, rootIgnoreErrors, input, wholeBuffer);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // The input, opened, handed to the root level. Any and classify are refused as the root's
    // dispatch: the input is read a buffer at a time, and the buffer bounds memory, deciding nothing
    // (design 53 W11)
    private void dispatchInput(final CompiledTemplate[] roots,
                               final Dispatch rootDispatch,
                               final boolean rootIgnoreErrors,
                               final InputStream input,
                               final boolean wholeBuffer) {
        if (wholeBuffer) {
            final byte[] all = InputWindow.readAll(input);
            final Encoding.ByteOrderMark mark = InputWindow.byteOrderMark(all, all.length);
            if (mark != null) {
                applyMark(mark);
            }
            // The mark is part of the input: absolute offsets count its bytes
            final int from = mark == null ? 0 : mark.length();
            if (from < all.length) {
                // Read once and never reused, but it is the root: the root copies (design 37 §5).
                // A watched run slices: the trace places a capture by its group's offset in the
                // content's array (design 18 §5.3), which a copy has not got
                level.dispatch(roots, all, from, all.length, out, from,
                        rootIgnoreErrors, 0, rootDispatch, watched
                                ? new ByteSource.Slicing(all)
                                : new ByteSource.Copying(all), null);
            }
        } else {
            // A watched run's window keeps what it held, so the trace can place the root's groups
            // as it does a whole buffer's (design 50 5c)
            final int bufferSize = compiled.project().source().bufferSize();
            final InputWindow window = watched
                    ? InputWindow.watched(input, bufferSize)
                    : InputWindow.open(input, bufferSize);
            if (window.mark() != null) {
                applyMark(window.mark());
            }
            level.stream(roots, window, out, rootIgnoreErrors, rootDispatch, 0);
        }
    }

    /// What a byte-order mark at the front of the input means for the run.
    ///
    /// **It no longer means a change of encoding** (design 32 phase 4). The reading was
    /// settled before the configuration compiled, and every pattern, delimiter and step carries
    /// it — so a mark cannot move a run without leaving most of the graph behind. It used to move
    /// one match kind and not the other two, which is the defect design 32 removes rather than an
    /// ability being given up.
    ///
    /// What a mark still does is get *skipped*, which the caller does with its length,
    /// and get checked. A transcode-family mark refuses the run: such a source is decoded whole to
    /// UTF-8 before the window sees it (design 19 phase 6), so a mark reaching here means the
    /// stream was not, and matching UTF-8 machines against UTF-16 bytes is worse than stopping.
    /// A mark that merely disagrees with an explicit declaration is the author's contradiction to
    /// resolve, so it is said and the declaration is kept — the run was compiled for it, and
    /// saying nothing would leave a reader wondering why their mark had no effect.
    private void applyMark(final Encoding.ByteOrderMark mark) {
        final String declared = compiled.project().source().encoding();
        final boolean undeclared = declared == null || Encoding.fromLabel(declared) == Encoding.AUTO;
        if (RegexEncodings.needsTranscode(mark.encoding())) {
            messages.add(new Message(Severity.FATAL, "The input begins with a " + mark.encoding().label()
                    + " byte-order mark, but the source "
                    + (undeclared ? "declares no encoding" : "is declared " + declared)
                    + ": declare " + mark.encoding().label()
                    + " on the source so the stream is transcoded whole"));
            throw new AbortRun();
        }
        if (mark.encoding() != encoding) {
            // What the graph was compiled for, which is always known — where a declaration is
            // not: this can be reached through the engine's own API, by a caller that settled
            // the encoding itself and settled it differently from the mark.
            messages.add(new Message(Severity.WARNING, "The input begins with a "
                    + mark.encoding().label() + " byte-order mark, but this configuration is"
                    + " compiled to read " + encoding.label()
                    + (undeclared ? "" : ", which the source declares")
                    + ": the mark is skipped and " + encoding.label() + " used. Settle the"
                    + " encoding against the input before compiling to follow the mark."));
        }
    }
}
