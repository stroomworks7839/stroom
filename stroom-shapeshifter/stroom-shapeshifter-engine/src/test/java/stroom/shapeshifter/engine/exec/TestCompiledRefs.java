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

package stroom.shapeshifter.engine.exec;

import stroom.shapeshifter.config.Declaration;
import stroom.shapeshifter.config.RefExpression;
import stroom.shapeshifter.engine.graph.CompiledRef;
import stroom.shapeshifter.engine.graph.Names;
import stroom.shapeshifter.engine.graph.VarName;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.engine.value.TypedValue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// What a reference asks of a stream, where no configuration can yet reach it: a stream over a
/// source the run did not hand it, as design 50's phase 5 will. And an element's children (design
/// 52 G3), over element maps as the XML reader makes them.
class TestCompiledRefs {

    private static final VarName PAYLOAD = new VarName("payload", 0);
    private static final VarName MESSAGE = new VarName("message", 0);

    /// An element's attributes and its text are members, not children, and a name repeated is a
    /// child each time, each a map of one. Until the reader keeps the order they came in, they come
    /// grouped by name, as the map holds them.
    @Test
    void anElementsChildrenAreItsElementsEachRepeatedNameAChildEachTime() {
        final TypedValue.Map message = new TypedValue.Map();
        message.put(TypedValue.of("@id"), TypedValue.of("1"));
        final TypedValue.List to = new TypedValue.List();
        to.append(TypedValue.of("a"));
        to.append(TypedValue.of("c"));
        message.put(TypedValue.of("to"), to);
        final TypedValue.Map cc = new TypedValue.Map();
        cc.put(TypedValue.of("@kind"), TypedValue.of("b"));
        cc.markElement();
        message.put(TypedValue.of("cc"), cc);
        message.put(TypedValue.of("#text"), TypedValue.of("text"));
        message.markElement();

        final List<String> children = children(message);

        assertThat(children).containsExactly("to=a", "to=c", "cc={@kind=b}");
    }

    /// Where the reader kept the order they came in, an element's children come in it, each the next
    /// of its name's; a name a body has since removed, or a list it shortened, has no child there,
    /// and a copy keeps the order (design 52 G3).
    @Test
    void anElementReadInOrderHasItsChildrenInTheOrderTheyCame() {
        final TypedValue.Map message = new TypedValue.Map();
        final TypedValue to = TypedValue.of("to");
        final TypedValue cc = TypedValue.of("cc");
        final TypedValue.List tos = new TypedValue.List();
        tos.append(TypedValue.of("a"));
        tos.append(TypedValue.of("c"));
        message.put(TypedValue.of("@id"), TypedValue.of("1"));
        message.put(to, tos);
        message.put(cc, TypedValue.of("b"));
        message.cameNext(to);
        message.cameNext(cc);
        message.cameNext(to);
        message.markElement();

        assertThat(children(message)).containsExactly("to=a", "cc=b", "to=c");
        assertThat(children(message.copy())).containsExactly("to=a", "cc=b", "to=c");

        message.remove(cc);
        assertThat(children(message)).containsExactly("to=a", "to=c");
        message.put(to, TypedValue.of("a"));
        assertThat(children(message)).containsExactly("to=a");
        message.clear();
        assertThat(message.order()).isNull();
    }

    /// What a body adds to an element read in order, a member or an entry of a repeated name's list,
    /// comes after what the order says, grouped by name, as where no order was kept (design 52 G3).
    @Test
    void whatABodyAddsAfterTheReadComesAfterTheOrder() {
        final TypedValue.Map message = new TypedValue.Map();
        final TypedValue to = TypedValue.of("to");
        final TypedValue cc = TypedValue.of("cc");
        message.put(to, TypedValue.of("a"));
        message.put(cc, TypedValue.of("b"));
        message.cameNext(to);
        message.cameNext(cc);
        message.markElement();
        final TypedValue.List tos = new TypedValue.List();
        tos.append(TypedValue.of("a"));
        tos.append(TypedValue.of("d"));
        message.put(to, tos);
        message.put(TypedValue.of("bcc"), TypedValue.of("e"));
        message.put(TypedValue.of("@id"), TypedValue.of("1"));

        assertThat(children(message)).containsExactly("to=a", "cc=b", "to=d", "bcc=e");
    }

    /// An absent entry of a repeated name's list is no child, whether or not the order was kept.
    @Test
    void anAbsentEntryIsNoChildWithOrderOrWithout() {
        final TypedValue to = TypedValue.of("to");
        final TypedValue.List tos = new TypedValue.List();
        tos.append(TypedValue.of("a"));
        tos.append(null);
        tos.append(TypedValue.of("c"));
        final TypedValue.Map grouped = new TypedValue.Map();
        grouped.put(to, tos);
        grouped.markElement();
        final TypedValue.Map ordered = grouped.copy();
        ordered.cameNext(to);
        ordered.cameNext(to);
        ordered.cameNext(to);

        assertThat(children(grouped)).containsExactly("to=a", "to=c");
        assertThat(children(ordered)).containsExactly("to=a", "to=c");
    }

    /// An element of attributes and text alone has no children; a list and a text have none either.
    @Test
    void anElementOfTextAndAttributesAloneHasNoChildren() {
        final TypedValue.Map message = new TypedValue.Map();
        message.put(TypedValue.of("@id"), TypedValue.of("1"));
        message.put(TypedValue.of("#text"), TypedValue.of("text"));
        message.markElement();

        assertThat(children(message)).isEmpty();
        assertThat(resolveChildren(new TypedValue.List())).isNull();
        assertThat(resolveChildren(TypedValue.of("text"))).isNull();
    }

    /// A map no element's has its members for children, an `@` or a `#text` among them, a list one.
    @Test
    void aMapNoElementsHasItsMembersForChildren() {
        final TypedValue.Map map = new TypedValue.Map();
        map.put(TypedValue.of("@id"), TypedValue.of("1"));
        final TypedValue.List xs = new TypedValue.List();
        xs.append(TypedValue.of("2"));
        xs.append(TypedValue.of("3"));
        map.put(TypedValue.of("xs"), xs);

        assertThat(children(map)).containsExactly("@id=1", "xs=[2, 3]");
    }

    @Test
    void aStreamWhoseSourceFailsIsRefusedAsTheStreamsNotTheInputs() {
        // The review of 0b: the source's failure came out as the run's input failing
        final VarRegistry vars = new VarRegistry(new Names(Map.of(PAYLOAD.name(), PAYLOAD),
                Map.of(PAYLOAD.name(), Declaration.Type.BYTES)));
        vars.set(PAYLOAD, TypedValue.Stream.over(StreamSource.forward(new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("The source went away");
            }
        })));
        final CompiledRef bytes = new CompiledRef.Accessor(RefExpression.RefPart.Accessor.Kind.BYTES,
                new CompiledRef.RemoteVar(PAYLOAD, null), null, null, null, null, 10, true, null);

        assertThatThrownBy(() -> CompiledRefs.resolveValue(bytes, null, 1, vars))
                .isInstanceOf(StreamRefused.class)
                .hasMessage("The source went away");
    }

    // A value's children, each as its one member's name and value
    private static List<String> children(final TypedValue value) {
        final TypedValue.List list = (TypedValue.List) resolveChildren(value);
        final List<String> children = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            final TypedValue.Map child = (TypedValue.Map) list.get(i);
            assertThat(child.size()).isEqualTo(1);
            child.forEach((name, member) -> children.add(name.asString() + "=" + spelt(member)));
        }
        return children;
    }

    // A member as text, a map's and a list's entries spelt as Java spells them
    private static String spelt(final TypedValue member) {
        if (member instanceof final TypedValue.Map map) {
            final Map<String, String> entries = new LinkedHashMap<>();
            map.forEach((key, value) -> entries.put(key.asString(), spelt(value)));
            return entries.toString();
        }
        if (member instanceof final TypedValue.List list) {
            final List<String> entries = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) {
                entries.add(spelt(list.get(i)));
            }
            return entries.toString();
        }
        return member.asString();
    }

    // What children of a value held in a variable resolves to
    private static TypedValue resolveChildren(final TypedValue value) {
        final VarRegistry vars = new VarRegistry(new Names(Map.of(MESSAGE.name(), MESSAGE),
                Map.of(MESSAGE.name(), Declaration.Type.MAP)));
        vars.set(MESSAGE, value);
        final CompiledRef children = new CompiledRef.Accessor(RefExpression.RefPart.Accessor.Kind.CHILDREN,
                new CompiledRef.RemoteVar(MESSAGE, null), null, null, null, null, 0, false, null);
        return CompiledRefs.resolveValue(children, null, 1, vars);
    }
}
