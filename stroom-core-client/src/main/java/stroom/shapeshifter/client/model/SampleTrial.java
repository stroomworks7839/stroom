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

package stroom.shapeshifter.client.model;

import stroom.shapeshifter.config.MatchExpression;
import stroom.shapeshifter.shared.ShapeshifterMessage;
import stroom.shapeshifter.shared.ShapeshifterTrace;
import stroom.shapeshifter.shared.ShapeshifterTrace.Frame;

import java.util.List;

/// What the sample page makes of a trial's trace: the subject's match alone at the root
/// (`Templates.experiment`), so every top-level frame is one of its matches, and the input is the
/// sample. Which it counts, where it marks them, what its bar says, and what it says went wrong.
public final class SampleTrial {

    private SampleTrial() {
    }

    /// Whether a match can be tried on a sample, which is text: a pattern's kinds and a delimiter.
    /// Not a path or a value, which are handed what is dispatched, nor a kind with no pattern.
    ///
    /// @param match The match.
    /// @return Whether the sample page runs it.
    public static boolean tries(final MatchExpression match) {
        return match instanceof MatchExpression.Regex || match instanceof MatchExpression.Pattern
               || match instanceof MatchExpression.Parts || match instanceof MatchExpression.Delimiter;
    }

    /// Why a match cannot be tried on a sample: a path or a value is handed records or values, and
    /// the kinds with no pattern have nothing to try.
    ///
    /// @param match The match.
    /// @return What the sample page says.
    public static String nothingToTry(final MatchExpression match) {
        if (match instanceof MatchExpression.Path) {
            return "A path match is handed the records of a reader's events dispatched, or values, never"
                   + " text: there is nothing in a sample to try it on.";
        }
        if (match instanceof MatchExpression.Value) {
            return "A value match is handed a plain value dispatched, never the sample: there is nothing in"
                   + " it to try the match on.";
        }
        return "A " + Templates.kind(match) + " match has no pattern to try against a sample.";
    }

    /// How many matches the trial found: every top-level frame, placed or not.
    ///
    /// @param frames The trace's frames.
    /// @return The count.
    public static int matches(final List<Frame> frames) {
        int matches = 0;
        for (final Frame frame : frames) {
            if (frame.getParentId() == TraceModel.ROOT) {
                matches++;
            }
        }
        return matches;
    }

    /// Where a top-level match is in the sample. A match whose content is a slice of the sample is
    /// where its content is. One that is not, a record a reader found (design 42 §9c, F3), whose
    /// content is the reader's image of it, is where it lies in the input, which at the root is
    /// the sample. A match with neither, one an `any` level found after cutting out an earlier
    /// one, has no place.
    ///
    /// @param frame A top-level frame.
    /// @return Its place, or null where it has none.
    public static Place place(final Frame frame) {
        if (frame.getContentOffset() != ShapeshifterTrace.NOT_A_SLICE) {
            return new Place(frame.getContentOffset(), frame.getContentLength(), true);
        }
        if (frame.getInputOffset() >= 0) {
            return new Place((int) frame.getInputOffset(), frame.getInputLength(), false);
        }
        return null;
    }

    /// What the sample's bar says of the trial.
    ///
    /// @param matches How many matched.
    /// @param tried   At how many places the match was tried.
    /// @param got     How far a sequence got where nothing matched, or null.
    /// @return The line.
    public static String summary(final int matches, final int tried, final String got) {
        if (got != null) {
            return "No matches · " + got;
        }
        final String where = "tried at " + tried + (tried == 1
                ? " place"
                : " places");
        if (matches == 0) {
            return "No matches · " + where;
        }
        return matches + (matches == 1
                ? " match"
                : " matches") + " · " + where;
    }

    /// What the sample's bar says of a read's trial (design 50 step 4d): how many records the read
    /// found in it.
    ///
    /// @param records How many.
    /// @return The line.
    public static String records(final int records) {
        if (records == 0) {
            return "No records";
        }
        return records + (records == 1
                ? " record"
                : " records");
    }

    /// What the sample page says went wrong: the first error the run reported, as a reader's that
    /// cannot read the sample is, followed by the warnings, such as that the sample was cut short,
    /// which can be why. Each is on a line of its own, since how a message ends is its own.
    ///
    /// @param messages The trace's messages, or null for none.
    /// @return The failure, or null where the run reported no error.
    public static String failure(final List<ShapeshifterMessage> messages) {
        if (messages == null) {
            return null;
        }
        String error = null;
        final StringBuilder warnings = new StringBuilder();
        for (final ShapeshifterMessage message : messages) {
            final String severity = message.getSeverity();
            if (error == null && ("ERROR".equals(severity) || "FATAL".equals(severity))) {
                error = message.getText();
            } else if ("WARNING".equals(severity)) {
                warnings.append("\n").append(message.getText());
            }
        }
        return error == null
                ? null
                : error + warnings;
    }

    /// Where a match is in the sample.
    ///
    /// @param from   Where it starts, in characters.
    /// @param length How long it is, in characters.
    /// @param slice  Whether its content is this stretch of the sample, so its groups can be
    ///               placed in it.
    public record Place(int from, int length, boolean slice) {

    }
}
