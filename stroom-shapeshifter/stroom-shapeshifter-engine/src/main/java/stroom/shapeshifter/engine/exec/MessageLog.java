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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.engine.report.Instrument;
import stroom.shapeshifter.engine.report.Message;

import java.util.ArrayList;
import java.util.Collection;
import java.util.function.LongSupplier;

/// The run's messages: the list every part of the run adds to, which a watched run also tells
/// the instrument about as each is said, with the frame open at the time
/// ([Instrument#onMessage]). An unwatched run has a list and nothing else.
final class MessageLog extends ArrayList<Message> {

    private final Instrument instrument;
    private LongSupplier frame = () -> Instrument.ROOT_FRAME;
    /// Where in the input a message said without a place is about, [Instrument#UNLOCATABLE] for
    /// the frame open to say.
    private long about = Instrument.UNLOCATABLE;

    MessageLog(final Instrument instrument) {
        this.instrument = instrument;
    }

    /// Who says which frame is open; the run's frame trace, once it exists.
    void frames(final LongSupplier frame) {
        this.frame = frame;
    }

    /// Where the messages said from here on without a place are about, until it is set again:
    /// what an eater's body says, which no frame places (design 53 W3).
    ///
    /// @param inputOffset the place in the input, or [Instrument#UNLOCATABLE] for the open frame's
    /// @return the place it replaces, for the caller to restore
    long about(final long inputOffset) {
        final long was = about;
        about = inputOffset;
        return was;
    }

    @Override
    public boolean add(final Message message) {
        return add(message, about);
    }

    /// Say something about a place in the input (design 53 W3).
    ///
    /// @param message     what is said
    /// @param inputOffset where in the input it is about, or [Instrument#UNLOCATABLE]
    /// @return true, as a list's add is
    boolean add(final Message message, final long inputOffset) {
        if (instrument != Instrument.NONE) {
            instrument.onMessage(frame.getAsLong(), message, inputOffset);
        }
        return super.add(message);
    }

    @Override
    public boolean addAll(final Collection<? extends Message> messages) {
        boolean changed = false;
        for (final Message message : messages) {
            changed |= add(message);
        }
        return changed;
    }
}
