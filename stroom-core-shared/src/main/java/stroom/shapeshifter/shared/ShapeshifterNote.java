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

package stroom.shapeshifter.shared;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Objects;

/// What the compile says a part of a template costs, where the author may not expect it (design 51
/// step 5d): a reader's events read again or decoded whole, said on the call that binds them, and a
/// node of a record built whole, or a record kept as it stood, said on the template. Not a fault:
/// the project runs as written.
@JsonInclude(Include.NON_NULL)
public class ShapeshifterNote {

    /// A reader's events read more than once, each time from their bytes (design 51 M4).
    public static final String READ_AGAIN = "READ_AGAIN";
    /// A reader that decodes every field, its items walked and each built whole (design 51 §5.4).
    public static final String DECODED_WHOLE = "DECODED_WHOLE";
    /// A node of a record built whole (design 51 M15).
    public static final String BUILT_WHOLE = "BUILT_WHOLE";
    /// A record template's records kept as they stood, their events held while each is matched, so
    /// that it can be copied (design 52 §10.2, §10.3).
    public static final String KEPT = "KEPT";

    @JsonProperty
    private final String template;
    @JsonProperty
    private final String kind;
    @JsonProperty
    private final String subject;
    @JsonProperty
    private final String said;
    @JsonProperty
    private final String why;
    @JsonProperty
    private final String templateId;

    /// @param template The template's name.
    /// @param kind     Which cost: [#READ_AGAIN], [#DECODED_WHOLE], [#BUILT_WHOLE] or [#KEPT].
    /// @param subject  What it is of: the name a reader's events are bound to, or a node's path,
    ///                 its field and members with `/` between them, empty for the record itself.
    /// @param said     The cost in a few words.
    /// @param why      Why, in words.
    /// @param templateId The template's id, which tells apart templates sharing a name.
    @JsonCreator
    public ShapeshifterNote(@JsonProperty("template") final String template,
                            @JsonProperty("kind") final String kind,
                            @JsonProperty("subject") final String subject,
                            @JsonProperty("said") final String said,
                            @JsonProperty("why") final String why,
                            @JsonProperty("templateId") final String templateId) {
        this.template = template;
        this.kind = kind;
        this.subject = subject;
        this.said = said;
        this.why = why;
        this.templateId = templateId;
    }

    /// @return The template's name.
    public String getTemplate() {
        return template;
    }

    /// @return Which cost it is.
    public String getKind() {
        return kind;
    }

    /// @return What it is of: a reader's name, or a node's path.
    public String getSubject() {
        return subject;
    }

    /// @return The cost in a few words.
    public String getSaid() {
        return said;
    }

    /// @return Why, in words.
    public String getWhy() {
        return why;
    }

    /// @return The template's id.
    public String getTemplateId() {
        return templateId;
    }

    @Override
    public boolean equals(final Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof final ShapeshifterNote that)) {
            return false;
        }
        return Objects.equals(template, that.template) && Objects.equals(kind, that.kind)
               && Objects.equals(subject, that.subject) && Objects.equals(said, that.said)
               && Objects.equals(why, that.why) && Objects.equals(templateId, that.templateId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(template, kind, subject, said, why, templateId);
    }
}
