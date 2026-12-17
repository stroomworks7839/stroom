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

package stroom.shapeshifter.engine.graph;

/// A record template whose reader keeps each of its records as it stood, and why (design 52 §10.2,
/// §10.3): the record's events, its markup, comments and order, held for as long as it is matched,
/// so that it can be written as it was read. A reader keeps them only where the compile marks the
/// pick; the editor says where.
///
/// @param template   the record template
/// @param why        the reason in words: it copies its record, a dispatch copies through and the
///                   template may leave a record untaken, or another template at its route keeps
///                   them
/// @param templateId the template's id, which tells apart templates sharing a name
public record KeptRecord(String template, String why, String templateId) {

    /// The template copies its record, or calls a template that does.
    public static final String COPIES = "it copies its record as it stood, or calls a template that does";

    /// A template at a route another template keeps the records of: a reader keeps a route's
    /// records for every template at it.
    ///
    /// @param keeper the template whose reason keeps them
    /// @return the reason in words
    public static String shares(final String keeper) {
        return "template '" + keeper + "' keeps the records at its route, which is this one's too, and a"
               + " reader keeps a route's records for every template at it";
    }

    /// A template that may leave a record, under a dispatch that copies through.
    ///
    /// @param dispatcher the template whose dispatch copies through
    /// @return the reason in words
    public static String passes(final String dispatcher) {
        return "template '" + dispatcher + "' copies through what no template takes, and this one's conditions"
               + " or limits may leave a record untaken, which is then copied as it stood";
    }
}
