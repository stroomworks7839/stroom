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

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// What a reader builds of a node (design 51 M15).
class TestProjection {

    private static final Projection C = Projection.members(Map.of("c", Projection.WHOLE));

    @Test
    void aRecordBuiltWholeBuildsEachFieldWhole() {
        final Projection fields = Projection.whole(List.of("a", "b"));

        assertThat(fields.isWhole()).isFalse();
        assertThat(fields.names()).containsExactly("a", "b");
        assertThat(fields.member("a")).isEqualTo(Projection.WHOLE);
        assertThat(fields.member("z")).isNull();
        assertThat(fields.paths()).containsExactly("a", "b");
    }

    @Test
    void aWholeNodesEveryMemberIsWhole() {
        assertThat(Projection.WHOLE.member("anything")).isEqualTo(Projection.WHOLE);
        assertThat(Projection.WHOLE.names()).isEmpty();
        assertThat(Projection.WHOLE.paths()).isEmpty();
        assertThat(Projection.WHOLE).hasToString("whole");
    }

    @Test
    void aRecordNamesEveryFieldAndBuildsThoseRead() {
        final Projection fields = Projection.record(List.of("a", "b"), Map.of("b", C));

        assertThat(fields.names()).containsExactly("a", "b");
        assertThat(fields.member("a")).isNull();
        assertThat(fields.member("b")).isEqualTo(C);
        assertThat(fields.paths()).containsExactly("b/c");
    }

    @Test
    void aRecordReadsNoFieldItDoesNotName() {
        assertThatThrownBy(() -> Projection.record(List.of("a"), Map.of("b", C)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A record's projection reads 'b', which is not one of its fields, [a]");
    }

    @Test
    void aNodeReadButNoneOfItsMembersEndsItsPathThere() {
        final Projection fields = Projection.record(List.of("a"), Map.of("a", Projection.members(Map.of())));

        assertThat(fields.paths()).containsExactly("a");
        assertThat(fields.member("a").isWhole()).isFalse();
    }

    @Test
    void aUnionIsWholeWhereEitherIsAndElseBothsMembers() {
        final Projection d = Projection.members(Map.of("d", Projection.WHOLE));
        final Projection left = Projection.record(List.of("a", "b"), Map.of("b", C));
        final Projection right = Projection.record(List.of("b", "e"), Map.of("b", d, "e", Projection.WHOLE));

        final Projection union = left.union(right);

        assertThat(union.names()).containsExactly("a", "b", "e");
        assertThat(union.member("a")).isNull();
        assertThat(union.member("b").names()).containsExactlyInAnyOrder("c", "d");
        assertThat(union.member("e")).isEqualTo(Projection.WHOLE);
        assertThat(C.union(Projection.WHOLE)).isEqualTo(Projection.WHOLE);
        assertThat(Projection.WHOLE.union(C)).isEqualTo(Projection.WHOLE);
    }
}
