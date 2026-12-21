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

package stroom.shapeshifter.engine.pattern;

import stroom.shapeshifter.config.RegexFlags;
import stroom.shapeshifter.engine.text.RegexEncodings;
import stroom.shapeshifter.regex.BytePattern;
import stroom.shapeshifter.regex.Encoding;
import stroom.shapeshifter.regex.Flag;
import stroom.shapeshifter.regex.PatternCompileException;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/// What a pattern would capture, without running it.
///
/// For the thing that helps somebody write a configuration: an editor offering the groups a
/// pattern defines, and saying why one will not compile as it is typed rather than when it runs.
///
/// It compiles through exactly the same path the engine does, so what it reports is what the
/// engine would do — a separate, more forgiving parser for the editor would be worse than no
/// editor support at all. Group names come from the compiled pattern itself, never from reading
/// the pattern text: the parser owns the pattern's facts and publishes them.
///
/// @param valid  whether the pattern compiles
/// @param error  why it does not, or null
/// @param groups the capture groups in order, not counting the whole match
public record PatternInfo(boolean valid, String error, List<Group> groups) {

    public PatternInfo {
        groups = groups == null ? List.of() : List.copyOf(groups);
    }

    /// One capture group.
    ///
    /// @param index its number, counting from one
    /// @param name  its name, or null if it has none
    /// @param start where its '(' is in the pattern text
    /// @param end   just past its ')'
    public record Group(int index, String name, int start, int end) {

    }

    /// Inspect a pattern, as UTF-8 — the default the encoding-aware overload generalises.
    public static PatternInfo inspect(final String pattern) {
        return inspect(pattern, Encoding.UTF_8);
    }

    /// Inspect a pattern under the encoding a label names, as an editor names it (design 59 E7).
    /// UTF-8 where it names none, an unknown one, `auto`, or one the regex library has no
    /// lowering for: the compile refuses an unknown label by name, and the transcode family is
    /// decoded to UTF-8 before any regex sees it.
    ///
    /// @param pattern the pattern
    /// @param label   the encoding's label, or null
    /// @return what the pattern is under it
    public static PatternInfo inspectAs(final String pattern, final String label) {
        final stroom.shapeshifter.engine.text.Encoding named =
                stroom.shapeshifter.engine.text.Encoding.fromLabel(label);
        if (named == null || named == stroom.shapeshifter.engine.text.Encoding.AUTO || !named.isAvailable()) {
            return inspect(pattern);
        }
        final Encoding mapped = RegexEncodings.forMatch(named);
        return mapped == null
                ? inspect(pattern)
                : inspect(pattern, mapped);
    }

    /// Inspect a pattern for an encoding, because validity is per-encoding:
    /// `\p{L}` compiles under UTF-8 and is refused under RAW, `中` under a table
    /// that cannot express it — an editor answering from the UTF-8 parse alone would call
    /// valid what the template's compile then refuses. Pass the template's mapped encoding
    /// (`RegexEncodings.forMatch`) and this reports what the engine will actually do.
    public static PatternInfo inspect(final String pattern,
                                      final Encoding encoding) {
        final BytePattern compiled;
        try {
            compiled = BytePattern.compile(pattern, EnumSet.noneOf(Flag.class), encoding);
        } catch (final PatternCompileException e) {
            return new PatternInfo(false, e.getMessage(), List.of());
        }

        // Indexed by group number, entry 0 the whole match: the library's stated contract.
        final List<String> names = compiled.groupNames();
        final List<BytePattern.GroupSpan> spans = BytePattern.groupSpans(pattern, EnumSet.noneOf(Flag.class), encoding);
        final List<Group> groups = new ArrayList<>(compiled.groupCount());
        for (int i = 1; i <= compiled.groupCount(); i++) {
            final BytePattern.GroupSpan span = spans.get(i - 1);
            groups.add(new Group(i, names.get(i), span.start(), span.end()));
        }
        return new PatternInfo(true, null, groups);
    }

    /// The engine's own account of how it would run a pattern under a template's flags — which
    /// tier, which plan — as `BytePattern.explain()` gives it, for the editor's pattern
    /// lint (design 18 §7). A pattern the flags make invalid answers with the refusal.
    public static String explain(final String pattern, final RegexFlags flags) {
        try {
            return BytePattern.compile(pattern, PatternKey.flags(flags)).explain();
        } catch (final PatternCompileException e) {
            return e.getMessage();
        }
    }
}
