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

package stroom.shapeshifter.config.json;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.config.RefExpression.RefPart.Accessor;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// `find`, the first entry of a list whose member has a value (design 52 G2): read and written as
/// `{"find": {"of": …, "key": …, "value": …}}`, its member and its value both required, and no
/// other accessor taking a value. And `bytes`, whose limit is required (design 50 S10).
class TestReferenceJson {

    private static final String FIND = "{\"parts\":[{\"find\":{\"of\":\"data\",\"key\":\"@name\","
                                       + "\"value\":\"time\"}}]}";

    /// A find reads back from its wire form, member and value as written, and writes it again.
    @Test
    void aFindIsReadAndWrittenAsItIsSpelt() {
        final RefExpression ref = ReferenceJson.readRef(JsonText.parse(FIND));

        assertThat(ref.parts()).hasSize(1);
        final Accessor find = (Accessor) ref.parts().get(0);
        assertThat(find.kind()).isEqualTo(Accessor.Kind.FIND);
        assertThat(find.key()).isEqualTo(RefExpression.text("@name"));
        assertThat(find.value()).isEqualTo(RefExpression.text("time"));
        assertThat(JsonText.print(ReferenceJson.writeRef(ref))).isEqualTo(FIND);
    }

    /// A find without its member or its value is refused, on the wire and in the model.
    @Test
    void aFindNeedsItsMemberAndItsValue() {
        assertThatThrownBy(() -> ReferenceJson.readRef(JsonText.parse(FIND.replace(",\"value\":\"time\"", ""))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Missing 'value' in find");
        assertThatThrownBy(() -> ReferenceJson.readRef(JsonText.parse(FIND.replace(",\"key\":\"@name\"", ""))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Missing 'key' in find");
        final RefExpression data = ReferenceJson.nameRef("data");
        assertThatThrownBy(() -> new Accessor(Accessor.Kind.FIND, data, RefExpression.text("@name"), null, null,
                null, null, null))
                .isInstanceOf(ConfigException.class)
                .hasMessage("find needs the value its member has");
        assertThatThrownBy(() -> Accessor.find(data, null, RefExpression.text("time")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("find needs a key");
    }

    /// A read of bytes says how many it may read at most: one without a limit is refused, rather
    /// than reading a stream of any length whole (design 50 S10).
    @Test
    void bytesAreReadOnlyWithALimit() {
        final String bytes = "{\"parts\":[{\"bytes\":{\"of\":\"payload\",\"limit\":10}}]}";

        assertThat(((Accessor) ReferenceJson.readRef(JsonText.parse(bytes)).parts().get(0)).limit()).isEqualTo(10);
        assertThatThrownBy(() -> ReferenceJson.readRef(JsonText.parse(bytes.replace(",\"limit\":10", ""))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Missing 'limit' in bytes");
    }

    /// Children are of a map alone: a key, a default or a cast with them is refused, not dropped
    /// (design 52 G3).
    @Test
    void childrenTakeNothingButWhatTheyAreOf() {
        final RefExpression ref = ReferenceJson.readRef(JsonText.parse(
                "{\"parts\":[{\"children\":{\"of\":\"message\"}}]}"));
        assertThat(((Accessor) ref.parts().get(0)).kind()).isEqualTo(Accessor.Kind.CHILDREN);
        assertThat(JsonText.print(ReferenceJson.writeRef(ref)))
                .isEqualTo("{\"parts\":[{\"children\":{\"of\":\"message\"}}]}");
        assertThatThrownBy(() -> ReferenceJson.readRef(JsonText.parse(
                "{\"parts\":[{\"children\":{\"of\":\"message\",\"key\":\"1\"}}]}")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("children takes no key");
        assertThatThrownBy(() -> ReferenceJson.readRef(JsonText.parse(
                "{\"parts\":[{\"children\":{\"of\":\"message\",\"default\":\"-\"}}]}")))
                .isInstanceOf(ConfigException.class)
                .hasMessage("children takes no default");
    }

    /// Only find takes a value: on the wire a get's value is refused, not dropped, pointing at find,
    /// and a contains, whose value is what it looks for, takes no key.
    @Test
    void noOtherAccessorTakesAValue() {
        assertThatThrownBy(() -> ReferenceJson.readRef(JsonText.parse(FIND.replace("find", "get"))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("get takes no 'value'; the first entry whose member has a value is find's");
        assertThatThrownBy(() -> ReferenceJson.readRef(JsonText.parse(FIND.replace("find", "contains"))))
                .isInstanceOf(ConfigException.class)
                .hasMessage("contains takes no 'key'");
        final RefExpression data = ReferenceJson.nameRef("data");
        for (final Accessor.Kind kind : List.of(Accessor.Kind.GET, Accessor.Kind.CONTAINS)) {
            assertThatThrownBy(() -> new Accessor(kind, data, RefExpression.text("k"), null, null, null, null,
                    RefExpression.text("v")))
                    .as(kind.spelling())
                    .isInstanceOf(ConfigException.class)
                    .hasMessage(kind.spelling() + " takes no value");
        }
    }
}
