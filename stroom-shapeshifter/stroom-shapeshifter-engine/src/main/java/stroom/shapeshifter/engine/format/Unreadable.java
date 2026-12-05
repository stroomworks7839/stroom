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

/// One record that cannot be read, and then no more: [Records#unreadable].
final class Unreadable implements Records {

    private final String problem;
    private boolean answered;

    /// Records that answer one unreadable record, and then the end.
    ///
    /// @param problem why the stream cannot be read, said once the record is answered
    Unreadable(final String problem) {
        this.problem = problem;
    }

    @Override
    public int next(final TypedValue[] groups) {
        if (answered) {
            return END;
        }
        answered = true;
        return UNREADABLE;
    }

    @Override
    public long start() {
        return NOWHERE;
    }

    @Override
    public long end() {
        return NOWHERE;
    }

    @Override
    public String problem() {
        return answered ? problem : null;
    }

    @Override
    public void close() {
        // Nothing is held
    }
}
