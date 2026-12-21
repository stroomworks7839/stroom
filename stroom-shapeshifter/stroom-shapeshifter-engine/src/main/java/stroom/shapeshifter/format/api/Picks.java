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

package stroom.shapeshifter.format.api;

import stroom.shapeshifter.config.Route;

import java.util.ArrayList;
import java.util.List;

/// A dispatch's picks as a reader reads them, unpacked once when the templates compile: each
/// pick's route, and by pick the fields read of its records and whether its records are given
/// their image, copied as they stood, and keep their children's order.
///
/// The arrays are handed over, not copied, so that a reading takes them into its own final fields
/// and reads them per record as it always did; nothing writes them once they are made.
public final class Picks {

    private final List<Route> routes;
    private final RecordFields[] fields;
    private final boolean[] images;
    private final boolean[] copies;
    private final boolean[] orders;
    private final boolean anyImage;
    private final boolean anyCopy;

    /// The picks of a dispatch, unpacked.
    ///
    /// @param picks each route, and what is read of the records at it
    public Picks(final List<Pick> picks) {
        final List<Route> each = new ArrayList<>(picks.size());
        this.fields = new RecordFields[picks.size()];
        this.images = new boolean[picks.size()];
        this.copies = new boolean[picks.size()];
        this.orders = new boolean[picks.size()];
        boolean image = false;
        boolean copy = false;
        for (int pick = 0; pick < picks.size(); pick++) {
            final Pick read = picks.get(pick);
            each.add(read.route());
            fields[pick] = RecordFields.of(read);
            images[pick] = read.image();
            copies[pick] = read.copy();
            orders[pick] = read.ordered();
            image |= images[pick];
            copy |= copies[pick];
        }
        this.routes = List.copyOf(each);
        this.anyImage = image;
        this.anyCopy = copy;
    }

    /// How many picks there are.
    ///
    /// @return the count
    public int size() {
        return fields.length;
    }

    /// Each pick's route, in pick order.
    ///
    /// @return the routes
    public List<Route> routes() {
        return routes;
    }

    /// By pick, the group of each field its templates name, and what is built of each.
    ///
    /// @return the fields, not to be written
    public RecordFields[] fields() {
        return fields;
    }

    /// By pick, whether its records are given their image.
    ///
    /// @return the answers, not to be written
    public boolean[] images() {
        return images;
    }

    /// By pick, whether its records are kept as they stood, to be copied (design 52 §10.2).
    ///
    /// @return the answers, not to be written
    public boolean[] copies() {
        return copies;
    }

    /// By pick, whether its records' elements keep the order their children came in (design 52 G3).
    ///
    /// @return the answers, not to be written
    public boolean[] orders() {
        return orders;
    }

    /// Whether any pick's records are given their image.
    ///
    /// @return true where one is
    public boolean anyImage() {
        return anyImage;
    }

    /// Whether any pick's records are copied as they stood.
    ///
    /// @return true where one is
    public boolean anyCopy() {
        return anyCopy;
    }
}
