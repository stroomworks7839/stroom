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

/// How an XML element's members are named, when the element is read as a map (design 51 X2): an
/// attribute by `@` and its name, the element's text by `#text`, and each child element by its
/// name. The XML reader names them so, and a copy, a route and `children` read them so; this is
/// the one place that says it.
public final class ElementMembers {

    /// The member an element's text is, beside its children or attributes.
    public static final String TEXT = "#text";

    private static final String ATTRIBUTE = "@";

    private ElementMembers() {
    }

    /// Whether a member is an attribute.
    ///
    /// @param name the member's name
    /// @return true where it is `@` and the attribute's name
    public static boolean isAttribute(final String name) {
        return name.startsWith(ATTRIBUTE);
    }

    /// Whether a member is a child element: neither an attribute nor the element's text.
    ///
    /// @param name the member's name
    /// @return true where it is a child's name
    public static boolean isChild(final String name) {
        return !isAttribute(name) && !TEXT.equals(name);
    }
}
