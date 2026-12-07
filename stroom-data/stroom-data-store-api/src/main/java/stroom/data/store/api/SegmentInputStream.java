/*
 * Copyright 2018 Crown Copyright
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

package stroom.data.store.api;

import java.io.IOException;

/**
 * <p>
 * This class overrides {@link java.io.InputStream} and is used to read input
 * created by a {@link SegmentOutputStream}. Input can be filtered to only
 * include or exclude specific segments when read.
 * </p>
 * <p>
 * Segment numbers start at <code>0</code> with the maximum segment number being
 * <code>count() - 1</code>.
 * </p>
 */
public abstract class SegmentInputStream extends SizeAwareInputStream {

    /**
     * This method returns the total number of segments that can be read from
     * this input stream.
     *
     * @return The total number of segments that can be read from this input
     * stream.
     * @throws IOException Could be thrown when trying to determine how many segments
     *                     there are.
     */
    public abstract long count();

    /**
     * Includes a specific segment number when reading from this input stream.
     * Zero based.
     */
    public abstract void include(long segment);

    /**
     * Includes all segments when reading from this input stream. This is the
     * default behaviour if no segments are specifically included or excluded.
     */
    public abstract void includeAll();

    /**
     * Excludes a specific segment number when reading from this input stream.
     * Initially all segments are included so setting this will exclude only the
     * specified segment.
     * Zero based.
     *
     * @deprecated Doesn't seem to be used to non-test code.
     */
    @Deprecated
    public abstract void exclude(long segment);

    /**
     * Excludes all segments when reading from this input stream. It is unlikely
     * that all input should be excluded, instead this method should be used to
     * clear all includes that have been specifically set.
     *
     * @deprecated Doesn't seem to be used to non-test code.
     */
    @Deprecated
    public abstract void excludeAll();

    /// Whether this stream can be read from any place in the bytes of its included segments, by
    /// [#seek(long)]. A stream that cannot is read once, in order.
    ///
    /// @return true where [#seek(long)] and [#includedSize()] are supported
    public boolean canSeek() {
        return false;
    }

    /// How many bytes the included segments hold: the bytes this stream reads from its start to its
    /// end, which [#size()] need not be where some segments are left out.
    ///
    /// @return the included segments' bytes
    /// @throws IOException                  where the segment index cannot be read
    /// @throws UnsupportedOperationException where this stream cannot seek
    public long includedSize() throws IOException {
        throw new UnsupportedOperationException("This segment stream cannot seek");
    }

    /// Moves to a place in the bytes of the included segments, as if those bytes were one stream
    /// starting at 0, forward or back: the next read starts there. Segments cannot be included or
    /// excluded once a stream has been sought.
    ///
    /// @param position where to read next, from 0 to [#includedSize()]
    /// @throws IOException                  where the place is not within the included bytes, or
    ///                                      the data cannot be read
    /// @throws UnsupportedOperationException where this stream cannot seek
    public void seek(final long position) throws IOException {
        throw new UnsupportedOperationException("This segment stream cannot seek");
    }
}
