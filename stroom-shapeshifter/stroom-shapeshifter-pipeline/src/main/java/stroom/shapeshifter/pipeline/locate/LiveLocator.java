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

package stroom.shapeshifter.pipeline.locate;

import org.xml.sax.Locator;

/// A locator whose position is set by whoever forwards the events. The filter's events are placed
/// on the worker's thread, as they are made, and delivered on the pipeline's, after the match that
/// made them may have closed, so they cannot be placed when asked as the reader's are
/// ([AskedLocator], design 56 L2).
public final class LiveLocator implements Locator {

    private InputLocations.Position position = InputLocations.Position.NONE;

    /// Where the event being forwarded was made.
    ///
    /// @param position its place in the input
    public void at(final InputLocations.Position position) {
        this.position = position;
    }

    @Override
    public int getLineNumber() {
        return position.line();
    }

    @Override
    public int getColumnNumber() {
        return position.column();
    }

    @Override
    public String getPublicId() {
        return null;
    }

    @Override
    public String getSystemId() {
        return null;
    }
}
