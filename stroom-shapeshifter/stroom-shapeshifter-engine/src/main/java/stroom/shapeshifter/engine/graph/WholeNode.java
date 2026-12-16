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

/// A node of a record that a record template has built whole, and why (design 51 M15, §6.7): a
/// reader builds of a record only the paths its templates read, and a node all the way down only
/// where something reads it whole. The compiler says where, and the editor shows it.
///
/// @param template the record template that reads the node whole
/// @param path     the node, a field and then its members, `/` between them; empty for the record
///                 itself, read whole as group 0 or read as its image
/// @param reason   why the node is built whole
/// @param why      the reason in words, naming the instruction or the mode
/// @param templateId the template's id, which tells apart templates sharing a name
public record WholeNode(String template, String path, Reason reason, String why, String templateId) {

    /// The node in words, for a message or the editor's note.
    ///
    /// @return what is built whole and why
    public String message() {
        return "Template '" + template + "' builds " + (path.isEmpty() ? "its record" : "'" + path + "'")
               + " whole: " + why;
    }

    /// Why a node is built whole.
    public enum Reason {
        /// The template reads its record's image, `image()`, which a reader of a format whose image
        /// is a serialisation makes of the whole record.
        IMAGE,
        /// The template reads its record, group 0, which is built whole (design 52 F3).
        RECORD,
        /// An instruction reads the node as a value: writes it, compares it, hands it to a
        /// function or puts it in a variable.
        VALUE,
        /// The template calls a template, which runs against its record and reads what it will.
        CALL,
        /// The node is dispatched into a mode whose templates' reads cannot be followed: one that
        /// reads its records' images, holds templates of bytes, or is reached again from itself.
        DISPATCH,
        /// The node is read by a key that is a list's position as well as a member's name.
        POSITION
    }
}
