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

package stroom.shapeshifter.client.component;

import stroom.shapeshifter.client.model.Hot;
import stroom.shapeshifter.client.model.ProjectHost;
import stroom.shapeshifter.client.model.TraceModel;
import stroom.shapeshifter.shared.ShapeshifterTrace.Capture;
import stroom.shapeshifter.shared.ShapeshifterTrace.Declared;
import stroom.shapeshifter.shared.ShapeshifterTrace.Frame;
import stroom.widget.component.client.Controller;

import com.google.inject.Inject;
import com.google.web.bindery.event.shared.EventBus;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/// The variables pane (design 18 §5.2): everything in scope at the cursor, innermost first —
/// this match's own parameters, declarations and captures, then what each ancestor brought into
/// scope, each section naming the frame that did. A parameter or a declaration is shown as it
/// stood when its match opened (design 58 Q13), a capture as it was bound. A section of an outer
/// frame is a click to that frame, where its span can be seen.
public class VariablesPaneController extends Controller {

    private VariablesPane view;

    private ProjectHost host;
    private Consumer<Boolean> onInScope = anything -> {
    };

    @Inject
    public VariablesPaneController(final EventBus eventBus) {
        super(eventBus);
    }

    /// Attaches this to a pane, e.g. one a template declares. The pane is then this
    /// controller's widget.
    ///
    /// @param view The pane.
    /// @return This, for its owner to keep.
    public VariablesPaneController attach(final VariablesPane view) {
        this.view = Objects.requireNonNull(view, "view");
        initWidget(view);
        view.setOnFrame(this::onFrame);
        view.setOnHover(this::onHover);
        return this;
    }

    public void setHost(final ProjectHost host) {
        this.host = host;
        refresh();
    }

    public void onFrame(final long frameId) {
        host.setCursor(frameId);
    }

    public void onHover(final Hot hot) {
        host.hover(hot);
    }

    public void setHot(final Hot hot) {
        view.setHot(hot);
    }

    public void refresh() {
        final TraceModel trace = host == null
                ? null
                : host.trace();
        if (trace == null) {
            view.setSections(List.of(),
                    "Every name in scope at the selected match, innermost first, after a run.");
            onInScope.accept(false);
            return;
        }
        final List<Section> sections = new ArrayList<>();
        // The pane owns a capture's colour and the content pane reads it from here, so both build
        // the same allocation rather than each generating one (design 18 §5.11.2, ruled
        // 2026-11-16). It is numbered over everything in scope, not per frame, because this pane
        // shows every frame on the path at once and a per-frame index gave two of them the same
        // hue.
        // onPath rather than inScope: this pane shows the path and nothing below it, and the path
        // is numbered first, so the subtree walk would allocate the same colours for these rows
        // and then be thrown away. With the cursor at the document that walk is the whole tree.
        final CaptureHues hues = CaptureHues.onPath(trace, host.cursor());
        final List<Long> path = trace.path(host.cursor());
        for (int i = path.size() - 1; i >= 0; i--) {
            final long id = path.get(i);
            final Frame frame = trace.frame(id);
            final List<Row> rows = new ArrayList<>();
            // What the template declares first, as a signature reads, then what its match bound
            for (final Declared name : trace.declared(id)) {
                rows.add(Row.declared(id, "$" + name.getName(), name.getType(), name.getValue(),
                        name.isParameter(), frame == null));
            }
            final List<Capture> captures = trace.captures(id);
            for (int c = 0; c < captures.size(); c++) {
                final Capture capture = captures.get(c);
                rows.add(new Row(id, c, "$" + capture.getName(), capture.getType(), capture.getValue(),
                        hues.hue(id, c), CaptureHues.variableOf(trace, id, c)));
            }
            final boolean own = id == host.cursor();
            sections.add(new Section(id, own
                    ? "This match"
                    : "Outer scope · " + trace.label(id), rows, frame == null
                    ? "the document binds nothing"
                    : "this pattern bound nothing", !own));
        }
        // Said once, not once a frame (ruled 2026-11-17). Every section carries its own "bound
        // nothing" line, which is right when another section has rows beside it and wrong when
        // none of them has: two levels of nothing stacked up read as a pane that has failed
        // rather than as a frame that genuinely binds nothing. Where there is one thing to say,
        // the pane says it once, in the line it already keeps for having nothing to show.
        final boolean binds = binds(sections);
        view.setSections(binds
                        ? sections
                        : List.of(),
                binds
                        ? null
                        : "No name is in scope at the selected match.");
        onInScope.accept(binds);
    }

    /// @param onInScope Told after every refresh whether any name is in scope at the cursor, so
    ///                  that the pane can be folded away while there is none (design 48 C6).
    public void setOnInScope(final Consumer<Boolean> onInScope) {
        this.onInScope = onInScope;
    }

    /// Whether any frame on the path bound a name. Phrased over the sections rather than the
    /// trace because it is the sections the reader sees: a frame with captures the pane did not
    /// put in a row would not be nothing to show.
    private static boolean binds(final List<Section> sections) {
        for (final Section section : sections) {
            if (!section.getRows().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public static final class Section {

        private final long frameId;
        private final String heading;
        private final List<Row> rows;
        private final String noneText;
        private final boolean link;

        public Section(final long frameId, final String heading, final List<Row> rows, final String noneText,
                       final boolean link) {
            this.frameId = frameId;
            this.heading = heading;
            this.rows = rows;
            this.noneText = noneText;
            this.link = link;
        }

        public long getFrameId() {
            return frameId;
        }

        public String getHeading() {
            return heading;
        }

        public List<Row> getRows() {
            return rows;
        }

        public String getNoneText() {
            return noneText;
        }

        /// Whether the heading is a click to the frame.
        public boolean isLink() {
            return link;
        }
    }

    public static final class Row {

        private final long frameId;
        private final int index;
        private final String name;
        private final String type;
        private final String value;
        private final String colour;
        private final String variable;
        private final String origin;

        /// A capture's row.
        ///
        /// @param frameId The frame that bound it.
        /// @param index Its index in that frame's captures.
        /// @param name Its name, as shown.
        /// @param type Its type, or null for a string.
        /// @param value Its value.
        /// @param colour Its colour.
        /// @param variable The variable it bound, as `CaptureHues.variableOf` keys it.
        public Row(final long frameId, final int index, final String name, final String type, final String value,
                   final String colour, final String variable) {
            this(frameId, index, name, type, value, colour, variable, null);
        }

        private Row(final long frameId, final int index, final String name, final String type, final String value,
                    final String colour, final String variable, final String origin) {
            this.variable = variable;
            this.frameId = frameId;
            this.index = index;
            this.name = name;
            this.type = type;
            this.value = value;
            this.colour = colour;
            this.origin = origin;
        }

        /// A parameter's or a declaration's row: no colour, since nothing in the input is its, and
        /// nothing to light.
        ///
        /// @param frameId   The frame whose template brought it into scope.
        /// @param name      Its name, as shown.
        /// @param type      Its type, or null where it was unset.
        /// @param value     What it held as the frame opened, or null where it was unset.
        /// @param parameter Whether it is a parameter.
        /// @param document  Whether the document declared it, which it did as the run began.
        /// @return The row.
        public static Row declared(final long frameId, final String name, final String type, final String value,
                                   final boolean parameter, final boolean document) {
            return new Row(frameId, -1, name, type, value, null, null, document
                    ? "Declared by the document: what it held as the run began"
                    : parameter
                            ? "A parameter: what the apply passed, or its default, as this match opened"
                            : "Declared by the template: what it held as this match opened");
        }

        /// @return Whether a capture bound it, so that its text can be lit.
        public boolean isCapture() {
            return origin == null;
        }

        /// @return Where a parameter or a declaration came from, as the row's tooltip says it;
        ///         null for a capture.
        public String getOrigin() {
            return origin;
        }

        public long getFrameId() {
            return frameId;
        }

        public int getIndex() {
            return index;
        }

        public String getName() {
            return name;
        }

        public String getType() {
            return type;
        }

        public String getValue() {
            return value;
        }

        public String getColour() {
            return colour;
        }

        /// @return The variable it bound, as `CaptureHues.variableOf` keys it.
        public String getVariable() {
            return variable;
        }
    }

}
