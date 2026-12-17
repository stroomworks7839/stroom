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

package stroom.shapeshifter.engine.format;

import stroom.shapeshifter.engine.value.TypedValue;

/// One stream's records, as a [RecordReader] opened it, read one at a time (design 42 §3, design 50
/// §5).
///
/// Each record is at one of the reader's picks, which [#next] answers with, and fills the groups it
/// is handed: the fields of that pick at its group numbers, as plain values (a scalar as the reader
/// read it, a structured member as an engine map or list, filled all the way down), and group 0 the
/// record itself, built whole, where the pick reads it ([Pick#record]), and absent otherwise (design
/// 52 F3). A field the record has not got is an absent group. The array is the level's, as long as
/// the widest pick's groups, and is reused from one record to the next, so the reader clears what it
/// does not fill.
///
/// The record's text, its **image**, is [#image]'s: absent where the format has none, or where the
/// image would have to be made and the pick does not read it ([Pick#image]). An image that is the
/// record's own bytes is always given, since it is what places the record.
///
/// A reader never throws through the level. A record it cannot read is [#UNREADABLE], and
/// [#problem] says why.
///
/// The level closes its records when it has done with the region, however it got there: at the
/// last record, at a template's `max_match`, or by a fatal error ending the run. That is when the
/// reader lets go of what it held for the region.
public interface Records extends AutoCloseable {

    /// [#next]'s answer when a record was read at the first pick, the only one where there is one:
    /// a record at another pick is answered by that pick's index.
    int RECORD = 0;

    /// [#next]'s answer when there are no more records.
    int END = -1;

    /// [#next]'s answer for a record that could not be read; [#problem] says why. Whether the
    /// level asks for the next record after one is the level's decision, so a reader that
    /// returns this must be ready to go on past it, or return [#END] when asked again. Past it
    /// means a later record: a reader never answers for the same one twice. The level can see a
    /// reader that does only where the record has an offset ([#start]); a reader of a format
    /// with none, which answers [#NOWHERE], is trusted to move on, and one that does not reads
    /// for ever.
    int UNREADABLE = -2;

    /// [#next]'s answer for what the reader passed over between and around its records, where it
    /// was made to say so ([RecordFormat#passing], design 52 §10.3): [#verbatim] is what it passed,
    /// an element's start or end, a whole element on no route, text, a comment or an instruction,
    /// to be written as it stood, before [#next] is asked again, which may use the events again. Neither
    /// the groups nor [#start] and [#end] are read after it.
    int PASSED = -3;

    /// [#start] and [#end] for a format with no bytes that are this record: a container's, a
    /// columnar file's. Such a record is located by its count alone.
    long NOWHERE = -1;

    /// Read the next record into `groups`, whichever pick's route reaches it.
    ///
    /// @param groups the level's array, as long as the widest pick has groups plus one
    /// @return the index of the pick the record is at, from [#RECORD]; or [#END] or [#UNREADABLE],
    ///         which are below 0
    int next(TypedValue[] groups);

    /// Where the record last read begins, an unreadable one included.
    ///
    /// @return its offset from the start of the stream the reader was opened on, or [#NOWHERE]: a
    ///         `long`, since a stream read forward may pass 2 GiB (design 50 step 3a). An
    ///         unreadable record answered twice at the same offset is a reader that has stopped
    ///         moving, and the level stops reading it
    long start();

    /// Where the record last read ends.
    ///
    /// @return its end, from the start of the stream the reader was opened on, exclusive, or
    ///         [#NOWHERE]
    long end();

    /// The record last read's image, its text: its own bytes as the input holds them, or what the
    /// reader made of them where the pick reads them.
    ///
    /// @return the image, or null where there is none
    default TypedValue image() {
        return null;
    }

    /// The record last read as it stood, its events kept as it was read, where its pick is a copy's
    /// ([Pick#copy], design 52 §10.2); or what was passed, where [#next] answered [#PASSED].
    ///
    /// @return the events, or null where they were not kept, or the format keeps none
    default Verbatim verbatim() {
        return null;
    }

    /// Why the last record could not be read.
    ///
    /// @return the reason, in words for the run's messages; null if it could be read
    String problem();

    /// Records that are one record that cannot be read, and then no more: what a reader opens on a
    /// stream it cannot read at all, a stream too long to hold or a source that cannot be read.
    ///
    /// @param problem why, in words for the run's messages
    /// @return the records
    static Records unreadable(final String problem) {
        return new Unreadable(problem);
    }

    /// Let go of what was held for the region. Called once, and nothing is asked after it.
    @Override
    void close();
}
