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

package stroom.shapeshifter.regex.internal.tree;

import stroom.shapeshifter.regex.Encoding;
import stroom.shapeshifter.regex.PatternCompileException;
import stroom.shapeshifter.regex.PatternCompileException.Reason;
import stroom.shapeshifter.regex.internal.chars.ByteForm;
import stroom.shapeshifter.regex.internal.syntax.Analysis;
import stroom.shapeshifter.regex.internal.syntax.Hir;
import stroom.shapeshifter.regex.internal.tree.NodeTree.Node;
import stroom.shapeshifter.regex.internal.tree.Nodes.Accept;
import stroom.shapeshifter.regex.internal.tree.Nodes.Assert;
import stroom.shapeshifter.regex.internal.tree.Nodes.Atomic;
import stroom.shapeshifter.regex.internal.tree.Nodes.Backref;
import stroom.shapeshifter.regex.internal.tree.Nodes.Branch;
import stroom.shapeshifter.regex.internal.tree.Nodes.ByteSeq;
import stroom.shapeshifter.regex.internal.tree.Nodes.CountedClass;
import stroom.shapeshifter.regex.internal.tree.Nodes.GroupHead;
import stroom.shapeshifter.regex.internal.tree.Nodes.GroupTail;
import stroom.shapeshifter.regex.internal.tree.Nodes.Look;
import stroom.shapeshifter.regex.internal.tree.Nodes.Loop;
import stroom.shapeshifter.regex.internal.tree.Nodes.OneChar;
import stroom.shapeshifter.regex.internal.tree.Nodes.Ques;
import stroom.shapeshifter.regex.internal.tree.Nodes.RunLoop;
import stroom.shapeshifter.regex.internal.tree.Nodes.StarClass;

import java.util.BitSet;
import java.util.List;

/// The tree engine's compiler: a pattern's HIR to a chain of [Nodes], each construct a node wired
/// to its continuation, once per pattern and cold. What it builds is a [NodeTree.Compiled], which
/// [NodeTree.Machine] runs.
public final class TreeCompiler {

    private final String pattern;
    private final ByteForm form;
    private int locals;
    private int nodes;

    private TreeCompiler(final String pattern, final ByteForm form) {
        this.pattern = pattern;
        this.form = form;
    }

    /// A pattern's HIR compiled to a node chain, for the encoding it reads (design/19).
    ///
    /// @param root       the normalised pattern
    /// @param groupCount its capture groups
    /// @param pattern    the pattern's text, for messages
    /// @param encoding   the encoding the input is in, which selects the [ByteForm]
    /// @return the compiled tree
    public static NodeTree.Compiled compile(final Hir root, final int groupCount, final String pattern,
                                            final Encoding encoding) {
        final ByteForm form = ByteForm.of(encoding);
        final TreeCompiler compiler = new TreeCompiler(pattern, form);
        final Node accept = compiler.node(new Accept());
        final Node head = compiler.compile(root, accept);

        final BitSet first = Analysis.first(root);
        byte[] firstBytes = null;
        if (!Analysis.nullable(root) && !first.isEmpty()) {
            firstBytes = new byte[256];
            for (int b = first.nextSetBit(0); b >= 0; b = first.nextSetBit(b + 1)) {
                firstBytes[b] = 1;
            }
        }
        return new NodeTree.Compiled(head, groupCount, 2 * (groupCount + 1), compiler.locals,
                firstBytes, Analysis.startAnchor(root), Analysis.byteLength(root)[0],
                compiler.nodes, form);
    }

    private <T extends Node> T node(final T node) {
        nodes++;
        return node;
    }

    /// Compiles `hir` so that success flows into `next`.
    Node compile(final Hir hir, final Node next) {
        return switch (hir) {
            case Hir.Empty ignored -> next;

            case Hir.Bytes bytes -> chain(new ByteSeq(bytes.value()), next);

            case Hir.CharClass charClass -> chain(new OneChar(charClass.set(), charClass.label(), form), next);

            case Hir.Assertion assertion -> chain(new Assert(assertion.kind()), next);

            case Hir.Concat concat -> {
                Node tail = next;
                final List<Hir> items = concat.items();
                for (int i = items.size() - 1; i >= 0; i--) {
                    tail = compile(items.get(i), tail);
                }
                yield tail;
            }

            case Hir.Alt alt -> {
                final Node[] branches = new Node[alt.branches().size()];
                for (int i = 0; i < branches.length; i++) {
                    branches[i] = compile(alt.branches().get(i), next);
                }
                yield node(new Branch(branches));
            }

            case Hir.Group group -> {
                if (!group.capturing()) {
                    yield compile(group.body(), next);
                }
                final GroupTail tail = node(new GroupTail(group.index()));
                tail.next = next;
                final Node body = compile(group.body(), tail);
                final GroupHead head = node(new GroupHead(group.index()));
                head.next = body;
                yield head;
            }

            case Hir.Repeat repeat -> compileRepeat(repeat, next);

            case Hir.Backref backref -> chain(new Backref(backref.index(),
                    backref.caseInsensitive(), backref.unicode()), next);

            case Hir.Look look -> {
                final Node sub = compile(look.body(), node(new Accept()));
                final int[] bounds = Analysis.byteLength(look.body());
                if (look.behind() && bounds[1] == Analysis.UNBOUNDED_LENGTH) {
                    throw new PatternCompileException(Reason.UNSUPPORTED, pattern, -1,
                            "lookbehind has no maximum length, so there is no bound on how "
                            + "far back to try");
                }
                yield chain(new Look(sub, look.behind(), look.negated(),
                        capturesWithin(look.body()), bounds[0], bounds[1]), next);
            }

            case Hir.Atomic atomic -> chain(new Atomic(
                    compile(atomic.body(), node(new Accept())),
                    capturesWithin(atomic.body())), next);
        };
    }

    private Node compileRepeat(final Hir.Repeat repeat, final Node next) {
        Node tail = next;

        if (repeat.isUnbounded()) {
            if (repeat.body() instanceof Hir.CharClass charClass) {
                // The fast shape: a class atom carries no state, so the whole run scans
                // in a loop and backs off a character at a time — CLASS_STAR's trick,
                // available here for every class because a tree walker reads characters.
                final StarClass star = new StarClass(charClass.set(), charClass.label(), form, repeat.greedy());
                tail = chain(star, next);
                // After chain, because that is what links next — and the continuation
                // itself is already complete, being compiled before its predecessor.
                star.resolveSkip();
            } else if (!repeat.greedy() && RunLoop.unitOf(repeat.body()) != null) {
                // The line idiom, lazily: one frame for the whole loop, so a 64 KiB
                // region never reaches LOOP_DEPTH_LIMIT (design 07 Phase 2).
                final RunLoop loop = new RunLoop(RunLoop.unitOf(repeat.body()), form);
                tail = chain(loop, next);
                loop.resolveSkip();
            } else {
                // The general loop, JDK-style: the body's tail points back at the loop
                // node, which counts nothing but guards against empty iterations by
                // comparing positions through a local.
                final Loop loop = node(new Loop(locals++, repeat.greedy()));
                loop.next = next;
                loop.body = compile(repeat.body(), loop);
                tail = loop.entry();
            }
        } else if (repeat.max() > repeat.min()) {
            if (repeat.body() instanceof Hir.CharClass charClass) {
                // A bounded class repeat is StarClass with a ceiling: scan up to the
                // excess in one loop, back off a character at a time. The nested-optional
                // spelling below cost a frame per level and measured 9× slower on
                // \S{1,10} than the flat engines; this is the shape's real fix.
                tail = chain(new CountedClass(charClass.set(), charClass.label(), form,
                        repeat.max() - repeat.min(), repeat.greedy()), next);
            } else {
                // Bounded, stateful body: (max - min) nested optionals, by greediness.
                for (int i = repeat.max() - repeat.min(); i > 0; i--) {
                    final Ques ques = node(new Ques(repeat.greedy()));
                    ques.next = tail;
                    ques.body = compile(repeat.body(), tail);
                    tail = ques;
                }
            }
        }

        for (int i = 0; i < repeat.min(); i++) {
            tail = compile(repeat.body(), tail);
        }
        return tail;
    }

    /// Whether the body contains a capturing group anywhere.
    private static boolean capturesWithin(final Hir node) {
        return switch (node) {
            case Hir.Group group -> group.capturing() || capturesWithin(group.body());
            case Hir.Concat concat -> concat.items().stream()
                    .anyMatch(TreeCompiler::capturesWithin);
            case Hir.Alt alt -> alt.branches().stream().anyMatch(TreeCompiler::capturesWithin);
            case Hir.Repeat repeat -> capturesWithin(repeat.body());
            case Hir.Atomic atomic -> capturesWithin(atomic.body());
            case Hir.Look look -> capturesWithin(look.body());
            default -> false;
        };
    }

    private Node chain(final Node head, final Node next) {
        head.next = next;
        return node(head);
    }
}
