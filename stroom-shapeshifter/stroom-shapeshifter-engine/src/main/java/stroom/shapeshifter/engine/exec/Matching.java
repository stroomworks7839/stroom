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

import stroom.shapeshifter.config.BinaryCast;
import stroom.shapeshifter.engine.graph.CompiledMatch;
import stroom.shapeshifter.engine.graph.CompiledTemplate;
import stroom.shapeshifter.engine.match.BinaryCasts;
import stroom.shapeshifter.engine.match.MatchResult;
import stroom.shapeshifter.engine.match.Splitter;
import stroom.shapeshifter.engine.text.Encoding;
import stroom.shapeshifter.engine.value.ByteSource;
import stroom.shapeshifter.engine.value.TypedValue;
import stroom.shapeshifter.regex.Anchoring;
import stroom.shapeshifter.regex.ByteMatcher;

/// What a template matches (design 55 S11), and whether the end of its content decided it: a switch
/// on the template's [CompiledMatch], a regex or a pattern run by the node's own matcher, a
/// delimiter by the [Splitter], a match sequence part by part, `all` and a value taken whole. Where
/// each kind says it hit the end is beside it: the regex's in its matcher, the splitter's and a
/// sequence's in this class's own flags, which [#ranOut] reads. One a run, built by [Run] and
/// handed to its [Level] and [LaxLevel].
final class Matching {

    private final VarRegistry vars;

    /// The run's encoding in force (design 32), which each template's effective encoding is
    /// resolved against: the tag on every group it matches.
    private final Encoding encoding;

    /// Whether the last match sequence had a part short of bytes, or a pattern part whose
    /// matcher hit the end; see [#ranOut].
    private boolean partsHitEnd;

    // Where the splitter says whether the end cut short a token it tested: one array for the run
    private final boolean[] splitCutShort = new boolean[1];

    /// A run's matching.
    ///
    /// @param vars     the run's variables, which a length that names one reads
    /// @param encoding the run's encoding in force
    Matching(final VarRegistry vars, final Encoding encoding) {
        this.vars = vars;
        this.encoding = encoding;
    }

    /// A template asked for its match from the cursor: anchored there, or, in an `any` or classify
    /// level, as its pattern is anchored; each kind of match by its own method, kept small enough to
    /// inline here (design 54 B2). A lax search past the cursor is [LaxLevel]'s.
    ///
    /// @param compiledTemplate the template asked
    /// @param data             the content
    /// @param from             the cursor
    /// @param to               where the content ends
    /// @param atCursor         whether a regex asks the anchored question, not its pattern's own
    /// @param source           how a group of the data becomes a value: a copy over the window, a
    ///                         slice over a value (design 37 §5)
    /// @param value            the value the content is, or null where it is the input's
    /// @return the match, or null where there is none
    MatchResult match(final CompiledTemplate compiledTemplate,
                      final byte[] data,
                      final int from,
                      final int to,
                      final boolean atCursor,
                      final ByteSource source,
                      final TypedValue value) {
        if (from >= to) {
            return null;
        }
        return switch (compiledTemplate.match()) {
            case final CompiledMatch.Delimiter delimiter ->
                Splitter.split(data, from, to,
                    delimiter.delimiter(), delimiter.escape(),
                    delimiter.containerStart(), delimiter.containerEnd(),
                    effective(compiledTemplate), source, splitCutShort);
            case final CompiledMatch.Regex regex ->
                regexMatch(regex, data, from, to, atCursor, effective(compiledTemplate), source);
            case final CompiledMatch.Pattern pattern ->
                patternMatch(pattern, data, from, to, atCursor, effective(compiledTemplate), source, 0);
            case final CompiledMatch.Parts parts ->
                partsMatch(parts, data, from, to, effective(compiledTemplate), source);
            case final CompiledMatch.All ignored -> new MatchResult(
                    new TypedValue[]{source.slice(from, to, effective(compiledTemplate))}, to - from, 0);
            // The value whole, as it was handed: a number stays a number for its conditions and body
            case final CompiledMatch.Value taken -> taken.takes(value)
                    ? new MatchResult(new TypedValue[]{value}, to - from, 0)
                    : null;
            case final CompiledMatch.Source ignored -> null;
            case final CompiledMatch.Named ignored -> null;
            case final CompiledMatch.Path ignored -> null;
        };
    }

    /// Whether the last match() of `template` examined the end of the content it was given without
    /// ending there: a regex or pattern whose matcher reported ByteMatcher.hitEnd(), a match sequence's
    /// part short of bytes or whose pattern hit the end, or a delimited field whose escape or container
    /// token the end cut short. A match that ends at the content's end, as a delimited field without
    /// its delimiter and `all` do, the level judges by where it ends, refused or not. Read straight
    /// after the match, before anything else runs the template's matcher; only where the content is a
    /// window onto longer input does it say the answer is provisional (design 54 §5). Only for content
    /// that was not empty: match() returns at once on empty content, running nothing, and this would
    /// read the last run's flag; the stream loop never attempts on an empty window. Asked here, of the
    /// template, and not recorded by match(): the recording grew match() until regexMatch stopped
    /// inlining into it, as regexMatch's own 3d form once did (design 54 B2).
    ///
    /// @param template the template last asked
    /// @return whether its last match examined the content's end without ending there
    boolean ranOut(final CompiledTemplate template) {
        return switch (template.match()) {
            case final CompiledMatch.Delimiter ignored -> splitCutShort[0];
            case final CompiledMatch.Regex regex -> regex.matcher().hitEnd();
            case final CompiledMatch.Pattern pattern -> pattern.regex().matcher().hitEnd();
            case final CompiledMatch.Parts ignored -> partsHitEnd;
            case final CompiledMatch.All ignored -> false;
            case final CompiledMatch.Value ignored -> false;
            case final CompiledMatch.Source ignored -> false;
            case final CompiledMatch.Named ignored -> false;
            case final CompiledMatch.Path ignored -> false;
        };
    }

    private static MatchResult regexMatch(final CompiledMatch.Regex regex,
                                          final byte[] data,
                                          final int from,
                                          final int to,
                                          final boolean atCursor,
                                          final Encoding encoding,
                                          final ByteSource source) {
        // The node owns its matcher (D35) and asks the question the library's published
        // anchor fact licenses: for an input-anchored pattern the anchored and unanchored
        // questions provably agree, so the node asks the one with the bare prologue. The
        // fact's single source is the library's parser — nothing here reads pattern text.
        final ByteMatcher matcher = regex.matcher();
        final Anchoring question = atCursor ? Anchoring.ANCHORED : regex.anchoring();
        if (!matcher.match(data, from, to, question)) {
            return null;
        }
        // Each group as the source makes it: a copy over the window, a slice over a value
        // (design 37 §5, 3c). Not one span with the groups as ranges of it (3d): that read
        // win_sec −6% to −10% and log_sessions −3% against this, six rounds of six — the span
        // logic took this method from 177 to 261 bytes and it stopped inlining where it is
        // called, and a root regex's many groups became slices at sites tuned for
        // whole values. The splitter keeps the span rule, where it won. TestMethodSizes holds this
        // method, and match(), at their sizes.
        final int groupCount = regex.pattern().groupCount() + 1;
        final TypedValue[] groups = new TypedValue[groupCount];
        for (int i = 0; i < groupCount; i++) {
            if (matcher.matchedGroup(i)) {
                groups[i] = source.slice(matcher.start(i), matcher.end(i), encoding);
            }
        }

        // The cursor normally lands at the end of the match. A template can ask for the end of a
        // group instead, which is how a pattern looks further ahead than it consumes.
        int end = matcher.end();
        if (regex.advance() > 0 && regex.advance() < groupCount && matcher.matchedGroup(regex.advance())) {
            end = matcher.end(regex.advance());
        }
        return new MatchResult(groups, end - from, matcher.start() - from);
    }

    /// A pattern tree's match is the regex's (design 38 §5); what it adds is the casts on its
    /// labelled groups, applied once to the groups the match bound. A cast that does not read —
    /// the wrong width, a varint that never ends — leaves the group absent.
    ///
    /// @param positionBase what a `position` cast counts from: zero for a template's own
    ///                     pattern, and the part's offset in a match sequence, so a position is
    ///                     always from the start of the match, whichever part it sits in
    private static MatchResult patternMatch(final CompiledMatch.Pattern pattern,
                                            final byte[] data,
                                            final int from,
                                            final int to,
                                            final boolean atCursor,
                                            final Encoding encoding,
                                            final ByteSource source,
                                            final int positionBase) {
        final MatchResult match = regexMatch(pattern.regex(), data, from, to, atCursor, encoding, source);
        if (match == null || !pattern.anyCast()) {
            return match;
        }
        final ByteMatcher matcher = pattern.regex().matcher();
        final TypedValue[] groups = match.groups();
        final int start = matcher.start();
        for (int i = 1; i < groups.length; i++) {
            final BinaryCast cast = pattern.cast(i);
            if (cast != null && matcher.matchedGroup(i)) {
                groups[i] = BinaryCasts.apply(cast, groups[i], positionBase + matcher.start(i) - start);
            }
        }
        return match;
    }

    /// A match sequence (design 38 §3b), run part by part from the cursor: a pattern matches
    /// anchored where the last part ended and contributes its groups; a take consumes a length
    /// of bytes as one group; a seek moves the cursor; a read binds a value by its cast's width
    /// (design 39). A length is a number, a group already
    /// bound read as an integer, or a variable. Fewer bytes than a take or a seek asks for fails
    /// the match, which is what a truncated record should do. Nothing backtracks across parts.
    private MatchResult partsMatch(final CompiledMatch.Parts parts,
                                   final byte[] data,
                                   final int from,
                                   final int to,
                                   final Encoding encoding,
                                   final ByteSource source) {
        partsHitEnd = false;
        final TypedValue[] groups = new TypedValue[parts.groupCount() + 1];
        int cursor = from;
        for (final CompiledMatch.CompiledPart part : parts.parts()) {
            // The verbs are behind calls, and every arm yields the cursor after it, -1 or
            // BinaryCasts.TRUNCATED: the
            // loop is a dispatcher with one failure test, kept under the JIT's hot-method size
            // so it inlines into the match (design 38 §8's census of this path), and each verb
            // is a small method that inlines into it where it is hot. TestMethodSizes holds it
            // under.
            cursor = switch (part) {
                case final CompiledMatch.CompiledPart.Pattern pattern ->
                    patternPart(pattern, data, cursor, from, to, groups, encoding, source);
                case final CompiledMatch.CompiledPart.Take take -> take(take, groups, cursor, to, encoding, source);
                case final CompiledMatch.CompiledPart.Seek seek -> seek(seek, groups, cursor, from, to);
                // A literal at the cursor: the bytes compared where they lie (design 41 §6).
                case final CompiledMatch.CompiledPart.Literal literal ->
                    literal(literal, data, cursor, to, groups, encoding, source);
                // A value at the cursor, by the cast's own width, with no pattern run (design
                // 39, D56): the bytes are read where they lie.
                case final CompiledMatch.CompiledPart.Read read ->
                    BinaryCasts.read(read.cast(), data, cursor, from, to, groups, read.group());
            };
            if (cursor < 0) {
                // A part short of bytes is a miss the content's end decided
                if (cursor == BinaryCasts.TRUNCATED) {
                    partsHitEnd = true;
                }
                return null;
            }
        }
        groups[0] = source.slice(from, cursor, encoding);
        return new MatchResult(groups, cursor - from, 0);
    }

    /// The cursor after a pattern part, its groups copied into the sequence's after its offset, or -1.
    /// Whether its matcher hit the end is the sequence's, matched or not: a pattern part that ran
    /// to the end may have run further.
    private int patternPart(final CompiledMatch.CompiledPart.Pattern pattern,
                            final byte[] data,
                            final int cursor,
                            final int from,
                            final int to,
                            final TypedValue[] groups,
                            final Encoding encoding,
                            final ByteSource source) {
        final MatchResult one = patternMatch(pattern.pattern(), data, cursor, to, true, encoding, source,
                cursor - from);
        if (pattern.pattern().regex().matcher().hitEnd()) {
            partsHitEnd = true;
        }
        if (one == null) {
            return -1;
        }
        final TypedValue[] own = one.groups();
        System.arraycopy(own, 1, groups, pattern.groupOffset() + 1, own.length - 1);
        return cursor + one.advance();
    }

    /// The cursor after a literal that is there, its bytes as the label's group if it has one;
    /// [BinaryCasts#TRUNCATED] when the content ends before it does, or -1.
    private static int literal(final CompiledMatch.CompiledPart.Literal literal,
                               final byte[] data,
                               final int cursor,
                               final int to,
                               final TypedValue[] groups,
                               final Encoding encoding,
                               final ByteSource source) {
        final byte[] bytes = literal.bytes();
        // What bytes there are decide a miss; only a literal they all agree with is cut short
        final int seen = Math.min(bytes.length, to - cursor);
        for (int i = 0; i < seen; i++) {
            if (data[cursor + i] != bytes[i]) {
                return -1;
            }
        }
        if (seen < bytes.length) {
            return BinaryCasts.TRUNCATED;
        }
        if (literal.group() != 0) {
            groups[literal.group()] = source.slice(cursor, cursor + bytes.length, encoding);
        }
        return cursor + bytes.length;
    }

    /// The cursor after a take, its bytes as the part's group; [BinaryCasts#TRUNCATED] when they
    /// do not reach, or -1 when its length is absent.
    private int take(final CompiledMatch.CompiledPart.Take take,
                     final TypedValue[] groups,
                     final int cursor,
                     final int to,
                     final Encoding encoding,
                     final ByteSource source) {
        final int length = length(take.length(), groups);
        if (length < 0) {
            return -1;
        }
        if (cursor + length > to) {
            return BinaryCasts.TRUNCATED;
        }
        groups[take.group()] = source.slice(cursor, cursor + length, encoding);
        return cursor + length;
    }

    /// The cursor after a seek; [BinaryCasts#TRUNCATED] when its target lies past the content's
    /// end, or -1 when it cannot be made at all.
    private int seek(final CompiledMatch.CompiledPart.Seek seek,
                     final TypedValue[] groups,
                     final int cursor,
                     final int from,
                     final int to) {
        final int length = length(seek.length(), groups);
        final int target = seek.absolute() ? from + length : cursor + length;
        if (length < 0 || target < cursor) {
            return -1;
        }
        return target > to ? BinaryCasts.TRUNCATED : target;
    }

    /// A length at run time, or -1 when what it names is absent or not a number. A literal is
    /// its number and a cast group is already an integer, so neither boxes; only a variable
    /// takes the general reading.
    private int length(final CompiledMatch.CompiledLength length, final TypedValue[] groups) {
        final long count;
        switch (length) {
            case final CompiledMatch.CompiledLength.Literal literal -> count = literal.count();
            case final CompiledMatch.CompiledLength.Group group -> {
                if (!(groups[group.group()] instanceof final TypedValue.Integer integer)) {
                    return -1;
                }
                // A length that counts its own header has it taken away; below none, it fails
                count = integer.value() - group.minus();
            }
            case final CompiledMatch.CompiledLength.Var var -> {
                final TypedValue value = vars.get(var.name());
                final Long read = value == null ? null : value.asInteger();
                if (read == null) {
                    return -1;
                }
                count = read - var.minus();
            }
        }
        return count < 0 || count > Integer.MAX_VALUE ? -1 : (int) count;
    }

    /// The encoding a template's captured bytes are in: its own declared override (E3), else
    /// whatever the run settled on — declaration or byte-order mark.
    ///
    /// @param candidate the template
    /// @return the encoding its groups are tagged with
    Encoding effective(final CompiledTemplate candidate) {
        return Encoding.resolve(candidate.encoding(), encoding);
    }
}
