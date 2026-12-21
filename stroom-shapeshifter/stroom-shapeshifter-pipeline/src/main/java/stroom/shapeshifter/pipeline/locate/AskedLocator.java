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

/// A locator that places the innermost running match of the run it is attached to when asked,
/// and not before; attached to none, it has no position.
///
/// Under the deferred start tag, the innermost running match is the one whose emission forced
/// the tag (design 21 phase 4's rule, the same in this currency). A SAX locator answers for the
/// event being handed on, during the call that hands it on, and the match is open then and its
/// bytes held, so the answer is the one placing every event would give (design 56 L2). A run
/// whose events nobody locates places none, and one whose records are located, as Stroom's
/// splitting does, places a match once, when first asked. It is handed straight to the
/// document's handler: no handler stands between the run and it to place each event.
public final class AskedLocator implements Locator {

    private InputLocations locations;
    private InputLocations.Lines lines;

    /// A locator attached to no run.
    public AskedLocator() {
    }

    /// Point the locator at a run.
    ///
    /// @param locations the run's open matches
    /// @param lines     the run's input's lines
    public void attach(final InputLocations locations, final InputLocations.Lines lines) {
        this.locations = locations;
        this.lines = lines;
    }

    /// Point the locator at no run, letting go of the last.
    public void detach() {
        this.locations = null;
        this.lines = null;
    }

    private InputLocations.Position position() {
        return locations == null
                ? InputLocations.Position.NONE
                : locations.currentPosition(lines);
    }

    @Override
    public int getLineNumber() {
        return position().line();
    }

    @Override
    public int getColumnNumber() {
        return position().column();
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
